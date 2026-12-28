import { createClient } from "npm:@supabase/supabase-js@2";
// Deletes expired, unrenewed numbers from Telnyx. Irreversible.
const GRACE_HOURS = 24;
const BATCH_LIMIT = 10;
const reply = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
Deno.serve(async (req)=>{
  if (req.method !== "POST") return reply({
    error: "Method not allowed"
  }, 405);
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!supabaseUrl || !serviceKey) return reply({
    error: "Service is not configured"
  }, 503);
  const admin = createClient(supabaseUrl, serviceKey, {
      auth: {
        persistSession: false,
        autoRefreshToken: false
      }
    });
  const { data: valid } = await admin.rpc("service_verify_telnyx_renewal_cron_secret", {
    p_secret: req.headers.get("x-cron-secret") ?? ""
  });
  if (valid !== true) return reply({
    error: "Forbidden"
  }, 403);
  const apiKey = Deno.env.get("TELNYX_API_KEY");
  const enabled = Deno.env.get("TELNYX_AUTO_RELEASE_ENABLED") === "true";
  // Last day of the month (UTC): also take numbers expiring before the next hourly run,
  // so nothing expired is left when Telnyx bills on the 1st
  const now = new Date();
  const lastDay = new Date(now.getTime() + 86_400_000).getUTCDate() === 1;
  const cutoff = new Date(now.getTime() + (lastDay ? 1 : -GRACE_HOURS) * 3_600_000).toISOString();
  const statuses = [
    "active",
    "renewal_due",
    "cancelled",
    "cancel_pending"
  ];
  let query = admin.from("telnyx_numbers").select("id, phone_number, telnyx_number_id, expires_at, release_attempts").in("status", statuses).is("telnyx_released_at", null).lte("expires_at", cutoff);
  // Failed numbers back off (6h for the first 5 failures, then 24h) so they don't block the batch.
  // No cap, and no backoff on the last day of the month
  if (!lastDay) {
    const retry6h = new Date(now.getTime() - 6 * 3_600_000).toISOString();
    const retry24h = new Date(now.getTime() - 24 * 3_600_000).toISOString();
    query = query.or("release_last_attempt_at.is.null," + `and(release_attempts.lt.5,release_last_attempt_at.lt.${retry6h}),` + `and(release_attempts.gte.5,release_last_attempt_at.lt.${retry24h})`);
  }
  const { data: due, error } = await query.order("release_last_attempt_at", {
    ascending: true,
    nullsFirst: true
  }).order("expires_at").limit(BATCH_LIMIT);
  if (error) return reply({
    error: error.message
  }, 500);
  // Without the switch: report only
  if (!enabled || !apiKey) return reply({
    dry_run: true,
    would_release: due
  });
  const recordFailure = async (num, message)=>{
    const stamp = new Date().toISOString();
    const { error: trackError } = await admin.from("telnyx_numbers").update({
      release_attempts: num.release_attempts + 1,
      release_last_attempt_at: stamp,
      release_last_error: message.slice(0, 500),
      updated_at: stamp
    }).eq("id", num.id);
    if (trackError) console.error("failure tracking failed", num.id, trackError.message);
  };
  const results = [];
  for (const num of due ?? []){
    // Claim first: an extension made in the meantime fails this condition,
    // and a cancel_pending number can no longer be extended
    const { data: claimed } = await admin.from("telnyx_numbers").update({
      status: "cancel_pending",
      auto_renew: false,
      updated_at: new Date().toISOString()
    }).eq("id", num.id).in("status", statuses).is("telnyx_released_at", null).lte("expires_at", cutoff).select("id").maybeSingle();
    if (!claimed) continue;
    try {
      const res = await fetch(`https://api.telnyx.com/v2/phone_numbers/${encodeURIComponent(num.telnyx_number_id)}`, {
        method: "DELETE",
        headers: {
          Authorization: `Bearer ${apiKey}`
        },
        signal: AbortSignal.timeout(15000)
      });
      // 404: already gone. Anything else stays cancel_pending and is retried
      if (!res.ok && res.status !== 404) {
        console.error("release failed", num.phone_number, res.status, await res.text());
        await recordFailure(num, `Telnyx HTTP ${res.status}`);
        results.push({
          number: num.phone_number,
          released: false,
          http: res.status
        });
        continue;
      }
      // Marks the number released and refunds any unused paid time, in one transaction
      const { data: refunded, error: saveError } = await admin.rpc("service_telnyx_finish_release", {
        p_id: num.id
      });
      if (saveError) {
        console.error("finish release failed", num.phone_number, saveError.message);
        await recordFailure(num, saveError.message);
      }
      results.push({
        number: num.phone_number,
        released: true,
        saved: !saveError,
        refunded
      });
    } catch (err) {
      console.error("release error", num.phone_number, String(err));
      await recordFailure(num, String(err));
      results.push({
        number: num.phone_number,
        released: false
      });
    }
  }
  return reply({
    ok: true,
    results
  });
});

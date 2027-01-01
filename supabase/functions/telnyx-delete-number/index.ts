import { createClient } from "npm:@supabase/supabase-js@2";

// The owner deletes their own number from Telnyx. Irreversible.
// Body: { number_id: uuid, confirm: true }
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const reply = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...cors, "Content-Type": "application/json" },
  });
const fail = (error: string, status: number) =>
  reply({ ok: false, error, code: error }, status);

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return fail("method_not_allowed", 405);

  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const apiKey = Deno.env.get("TELNYX_API_KEY") ?? "";
  if (!url || !anonKey || !serviceKey || !apiKey) return fail("not_configured", 503);

  const authHeader = req.headers.get("Authorization") ?? "";
  const token = authHeader.replace(/^Bearer\s+/i, "");
  if (!token) return fail("unauthenticated", 401);

  const opts = { auth: { persistSession: false, autoRefreshToken: false } };
  const admin = createClient(url, serviceKey, opts);
  const userClient = createClient(url, anonKey, {
    ...opts,
    global: { headers: { Authorization: `Bearer ${token}` } },
  });

  const { data: auth } = await admin.auth.getUser(token);
  const userId = auth?.user?.id;
  if (!userId) return fail("unauthenticated", 401);

  const input = await req.json().catch(() => null);
  const id = String(input?.number_id ?? "");
  const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
  if (!uuid.test(id) || input?.confirm !== true) return fail("invalid_request", 400);

  // 1) Ownership check + claim (runs as the user so auth.uid() works)
  const { data: claim, error: claimError } = await userClient.rpc(
    "telnyx_user_delete_number",
    { p_number_id: id, p_confirm: true },
  );
  if (claimError) {
    console.error("claim failed", id, claimError.message);
    if (claimError.code === "P0002") return fail("not_found", 404);
    if (claimError.code === "P0001") return fail("not_deletable", 409);
    if (claimError.code === "42501") return fail("forbidden", 403);
    return fail("server_error", 500);
  }

  const recordFailure = async (message: string, restore: boolean) => {
    const stamp = new Date().toISOString();
    const patch: Record<string, unknown> = {
      release_attempts: claim.release_attempts + 1,
      release_last_attempt_at: stamp,
      release_last_error: message.slice(0, 500),
      updated_at: stamp,
    };
    if (restore) {
      patch.status = claim.previous_status === "cancel_pending"
        ? "active"
        : claim.previous_status;
      patch.auto_renew = claim.previous_auto_renew;
    }
    const { error } = await admin.from("telnyx_numbers").update(patch)
      .eq("id", id).eq("user_id", userId)
      .eq("status", "cancel_pending").is("telnyx_released_at", null);
    if (error) console.error("failure tracking failed", id, error.message);
  };

  // 2) Delete from Telnyx
  const endpoint = `https://api.telnyx.com/v2/phone_numbers/${
    encodeURIComponent(claim.telnyx_number_id)
  }`;
  const headers = { Authorization: `Bearer ${apiKey}` };
  try {
    const res = await fetch(endpoint, {
      method: "DELETE",
      headers,
      signal: AbortSignal.timeout(15000),
    });
    // 404: already gone
    if (!res.ok && res.status !== 404) {
      console.error("telnyx delete failed", id, res.status, await res.text());
      await recordFailure(`Telnyx HTTP ${res.status}`, true);
      return fail("delete_failed", 502);
    }
  } catch (e) {
    // Unknown outcome (timeout/network): ask Telnyx before deciding
    const check = await fetch(endpoint, {
      headers,
      signal: AbortSignal.timeout(10000),
    }).catch(() => null);
    if (check?.status !== 404) {
      const stillThere = check?.ok === true;
      await recordFailure(String(e), stillThere);
      return fail(stillThere ? "delete_failed" : "delete_unconfirmed", 502);
    }
  }

  // 3) Mark cancelled + released, and refund if eligible (one transaction)
  const { data: refunded, error: saveError } = await admin.rpc(
    "service_telnyx_user_delete",
    { p_id: id, p_user: userId },
  );
  if (saveError) {
    // Already deleted at Telnyx: stay cancel_pending, a retry finishes it
    console.error("finalize failed", id, saveError.message);
    await recordFailure(saveError.message, false);
    return fail("finalize_failed", 500);
  }

  return reply({ ok: true, number_id: id, refunded: Number(refunded ?? 0) });
});

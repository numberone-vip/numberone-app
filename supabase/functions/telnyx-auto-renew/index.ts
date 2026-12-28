import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const BATCH_LIMIT = 50;
// Matches the release grace period: a number is renewable for 24 hours after expiry.
const RENEW_WINDOW_DAYS = 1;
const TELNYX_TIMEOUT_MS = 10_000;
function jsonResponse(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
}
// Ask Telnyx for the live status of the number before renewing it.
async function fetchTelnyxNumber(telnyxId, apiKey) {
  const controller = new AbortController();
  const timer = setTimeout(()=>controller.abort(), TELNYX_TIMEOUT_MS);
  try {
    const res = await fetch(`https://api.telnyx.com/v2/phone_numbers/${encodeURIComponent(telnyxId)}`, {
      method: "GET",
      headers: {
        Authorization: `Bearer ${apiKey}`
      },
      signal: controller.signal
    });
    if (!res.ok) {
      return {
        ok: false,
        reason: `telnyx_http_${res.status}`
      };
    }
    const body = await res.json();
    const data = body?.data;
    if (!data || typeof data.status !== "string") {
      return {
        ok: false,
        reason: "telnyx_invalid_response"
      };
    }
    return {
      ok: true,
      status: data.status,
      raw: data
    };
  } catch (err) {
    const aborted = err instanceof DOMException && err.name === "AbortError";
    return {
      ok: false,
      reason: aborted ? "telnyx_timeout" : "telnyx_network_error"
    };
  } finally{
    clearTimeout(timer);
  }
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") {
    return jsonResponse({
      error: "Method not allowed"
    }, 405);
  }
  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    if (!supabaseUrl || !serviceKey) {
      return jsonResponse({
        error: "Missing server configuration"
      }, 500);
    }
    const admin = createClient(supabaseUrl, serviceKey, {
      auth: {
        persistSession: false,
        autoRefreshToken: false
      }
    });
    // 1) Cron secret, checked against Vault (single source of truth)
    const providedSecret = req.headers.get("x-cron-secret") ?? "";
    if (!providedSecret) {
      return jsonResponse({
        error: "Forbidden"
      }, 403);
    }
    const { data: valid, error: authErr } = await admin.rpc("service_verify_telnyx_renewal_cron_secret", {
      p_secret: providedSecret
    });
    if (authErr) {
      console.error("cron secret check failed", authErr.message);
      return jsonResponse({
        error: "Secret check failed"
      }, 500);
    }
    if (valid !== true) {
      return jsonResponse({
        error: "Forbidden"
      }, 403);
    }
    // 2) Safety switch: nothing is charged unless explicitly enabled
    const enabled = (Deno.env.get("TELNYX_AUTO_RENEW_ENABLED") ?? "false").toLowerCase() === "true";
    if (!enabled) {
      return jsonResponse({
        error: "Auto-renew is disabled",
        code: "disabled"
      }, 501);
    }
    // 3) Configuration
    const telnyxApiKey = Deno.env.get("TELNYX_API_KEY") ?? "";
    if (!telnyxApiKey) {
      return jsonResponse({
        error: "Missing server configuration"
      }, 500);
    }
    const now = Date.now();
    const windowStartIso = new Date(now - RENEW_WINDOW_DAYS * 24 * 60 * 60 * 1000).toISOString();
    const dueByIso = new Date(now + 24 * 60 * 60 * 1000).toISOString();
    // 4) Candidates: active, auto-renew on, due within the window
    const { data: candidates, error: listErr } = await admin.from("telnyx_numbers").select("id, user_id, phone_number, telnyx_number_id, expires_at").eq("status", "active").eq("auto_renew", true).gte("expires_at", windowStartIso).lte("expires_at", dueByIso).order("expires_at", {
      ascending: true
    }).limit(BATCH_LIMIT);
    if (listErr) {
      return jsonResponse({
        error: "Failed to load candidates",
        detail: listErr.message
      }, 500);
    }
    const results = [];
    for (const num of candidates ?? []){
      if (!num.telnyx_number_id) {
        results.push({
          id: num.id,
          phone_number: num.phone_number,
          status: "skipped",
          reason: "missing_telnyx_id"
        });
        continue;
      }
      // 5) Verify with Telnyx before touching money
      const check = await fetchTelnyxNumber(num.telnyx_number_id, telnyxApiKey);
      if (!check.ok) {
        results.push({
          id: num.id,
          phone_number: num.phone_number,
          status: "skipped",
          reason: check.reason
        });
        continue;
      }
      if (check.status !== "active") {
        results.push({
          id: num.id,
          phone_number: num.phone_number,
          status: "skipped",
          reason: `telnyx_status_${check.status}`
        });
        continue;
      }
      // 6) Deterministic idempotency key: one renewal per number per expiry date
      const idempotencyKey = `telnyx-renewal:${num.id}:${new Date(num.expires_at).toISOString()}`;
      // 7) Single source of truth for charging and extending
      const { data, error: rpcErr } = await admin.rpc("service_telnyx_renew_number", {
        p_number_id: num.id,
        p_idempotency_key: idempotencyKey,
        p_provider_status: check.status,
        p_provider_response: check.raw
      });
      if (rpcErr) {
        results.push({
          id: num.id,
          phone_number: num.phone_number,
          status: "error",
          reason: rpcErr.message
        });
        continue;
      }
      results.push({
        id: num.id,
        phone_number: num.phone_number,
        ...data
      });
    }
    return jsonResponse({
      ok: true,
      processed: results.length,
      results
    }, 200);
  } catch (err) {
    return jsonResponse({
      error: err instanceof Error ? err.message : "Unexpected error"
    }, 500);
  }
});

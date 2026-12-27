const PROJECT_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const SIP_USERNAME = Deno.env.get("BITCALL_SIP_USERNAME") ?? "";
const SIP_PASSWORD = Deno.env.get("BITCALL_SIP_PASSWORD") ?? "";
const SIP_DOMAIN = Deno.env.get("BITCALL_SIP_DOMAIN") ?? "";
const SIP_PORT_RAW = Deno.env.get("BITCALL_SIP_PORT") ?? "5060";
const HOURLY_LIMIT = 25;
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS"
};
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json",
      "Cache-Control": "no-store, max-age=0",
      Pragma: "no-cache"
    }
  });
async function audit(userId, callerSupplied, outcome, reason = null) {
  if (!PROJECT_URL || !SERVICE_KEY) throw new Error("audit_backend_unavailable");
  const response = await fetch(`${PROJECT_URL}/rest/v1/rpc/bitcall_sip_audit_gate`, {
    method: "POST",
    headers: {
      apikey: SERVICE_KEY,
      Authorization: `Bearer ${SERVICE_KEY}`,
      "Content-Type": "application/json"
    },
    body: JSON.stringify({
      p_user_id: userId,
      p_caller_id_supplied: callerSupplied,
      p_outcome: outcome,
      p_reason: reason,
      p_limit: HOURLY_LIMIT
    })
  });
  if (!response.ok) throw new Error("audit_write_failed");
  return await response.json();
}
async function restGet(path) {
  const response = await fetch(`${PROJECT_URL}/rest/v1/${path}`, {
    headers: {
      apikey: SERVICE_KEY,
      Authorization: `Bearer ${SERVICE_KEY}`
    }
  });
  if (!response.ok) throw new Error("database_lookup_failed");
  return await response.json();
}
function digits(value) {
  return value.replace(/[^0-9]/g, "").replace(/^00/, "");
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: corsHeaders
  });
  if (req.method !== "POST") return json({
    ok: false,
    error: "POST required"
  }, 405);
  if (!PROJECT_URL || !SERVICE_KEY) {
    return json({
      ok: false,
      error: "Calling service is not configured"
    }, 503);
  }
  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) {
    try {
      await audit(null, false, "rejected_auth", "missing_bearer_token");
    } catch  {}
    return json({
      ok: false,
      error: "Authentication required"
    }, 401);
  }
  let body = {};
  try {
    const parsed = await req.json();
    if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) body = parsed;
  } catch  {
    try {
      await audit(null, false, "rejected_auth", "invalid_json");
    } catch  {}
    return json({
      ok: false,
      error: "Invalid JSON body"
    }, 400);
  }
  const supplied = typeof body.caller_id === "string" && body.caller_id.trim().length > 0;
  const requestedCaller = supplied ? body.caller_id.trim() : null;
  try {
    const userResponse = await fetch(`${PROJECT_URL}/auth/v1/user`, {
      headers: {
        apikey: SERVICE_KEY,
        Authorization: authHeader
      }
    });
    if (!userResponse.ok) {
      await audit(null, supplied, "rejected_auth", "invalid_or_expired_jwt");
      return json({
        ok: false,
        error: "Invalid or expired session"
      }, 401);
    }
    const user = await userResponse.json();
    const userId = typeof user?.id === "string" ? user.id : null;
    if (!userId) {
      await audit(null, supplied, "rejected_auth", "user_id_missing");
      return json({
        ok: false,
        error: "Authentication required"
      }, 401);
    }
    const adminResponse = await fetch(`${PROJECT_URL}/auth/v1/admin/users/${encodeURIComponent(userId)}`, {
      headers: {
        apikey: SERVICE_KEY,
        Authorization: `Bearer ${SERVICE_KEY}`
      }
    });
    if (!adminResponse.ok) {
      await audit(userId, supplied, "error", "account_status_unavailable");
      return json({
        ok: false,
        error: "Unable to verify account status"
      }, 503);
    }
    const adminUser = await adminResponse.json();
    const bannedUntil = adminUser?.banned_until ? Date.parse(adminUser.banned_until) : 0;
    if (adminUser?.deleted_at || Number.isFinite(bannedUntil) && bannedUntil > Date.now()) {
      await audit(userId, supplied, "rejected_inactive", "account_inactive");
      return json({
        ok: false,
        error: "Account is inactive"
      }, 403);
    }
    const destinationRaw = typeof body.destination === "string" ? body.destination.trim() : "";
    let requiredBalance = 0.05;
    if (destinationRaw) {
      const destinationDigits = digits(destinationRaw);
      if (destinationDigits.length < 7 || destinationDigits.length > 15) {
        await audit(userId, supplied, "rejected_destination", "invalid_destination");
        return json({
          ok: false,
          error: "رقم الوجهة غير صالح"
        }, 400);
      }
      const rateRows = await restGet("bitcall_rates?select=prefix,rate_per_min");
      const matchedRate = (rateRows ?? []).filter((row)=>typeof row.prefix === "string" && destinationDigits.startsWith(row.prefix) && Number.isFinite(Number(row.rate_per_min)) && Number(row.rate_per_min) > 0).sort((a, b)=>String(b.prefix).length - String(a.prefix).length)[0];
      if (!matchedRate) {
        await audit(userId, supplied, "rejected_destination", "destination_rate_unavailable");
        return json({
          ok: false,
          error: "تعذر تحديد سعر الاتصال لهذه الوجهة"
        }, 422);
      }
      requiredBalance = Math.max(0.05, Number(matchedRate.rate_per_min) * 6 / 60);
    }
    const walletRows = await restGet(`wallets?select=balance&user_id=eq.${encodeURIComponent(userId)}&limit=1`);
    const balance = Number(walletRows?.[0]?.balance ?? 0);
    if (!Number.isFinite(balance) || balance < requiredBalance) {
      await audit(userId, supplied, "rejected_balance", "insufficient_call_balance");
      return json({
        ok: false,
        error: "رصيدك غير كافٍ لإجراء المكالمة"
      }, 402);
    }
    const sessionRows = await restGet(`bitcall_call_sessions?select=call_ref&user_id=eq.${encodeURIComponent(userId)}&settled=eq.false&limit=1`);
    if (!Array.isArray(sessionRows) || sessionRows.length === 0) {
      return json({
        ok: false,
        error: "No active call session"
      }, 403);
    }
    let callerId = null;
    if (requestedCaller) {
      const wanted = digits(requestedCaller);
      if (wanted.length < 7 || wanted.length > 15) {
        await audit(userId, true, "rejected_caller_id", "invalid_caller_id_format");
        return json({
          ok: false,
          error: "Invalid caller_id format"
        }, 400);
      }
      const numberRows = await restGet(`telnyx_numbers?select=phone_number,status,voice_enabled,expires_at&user_id=eq.${encodeURIComponent(userId)}&status=eq.active&voice_enabled=eq.true&limit=100`);
      const owned = (numberRows ?? []).find((row)=>typeof row.phone_number === "string" && digits(row.phone_number) === wanted && (!row.expires_at || Date.parse(String(row.expires_at)) > Date.now()));
      if (!owned) {
        await audit(userId, true, "rejected_caller_id", "caller_id_not_owned_or_inactive");
        return json({
          ok: false,
          error: "caller_id is not an active voice-enabled number owned by this account"
        }, 403);
      }
      callerId = String(owned.phone_number);
    }
    const port = Number(SIP_PORT_RAW);
    if (!SIP_USERNAME || !SIP_PASSWORD || !SIP_DOMAIN || !Number.isInteger(port) || port < 1 || port > 65535) {
      await audit(userId, supplied, "error", "bitcall_sip_environment_incomplete");
      return json({
        ok: false,
        error: "BitCall SIP configuration is incomplete"
      }, 503);
    }
    const gate = await audit(userId, supplied, "issued", "session_credentials_issued");
    if (!gate?.allowed) {
      return json({
        ok: false,
        code: "hourly_session_limit",
        error: "Hourly SIP session limit reached",
        limit_per_hour: HOURLY_LIMIT
      }, 429);
    }
    // SECURITY (U-1): the SIP secret is returned ONLY at top level; the duplicate nested `sip` object was removed.
    return json({
      ok: true,
      username: SIP_USERNAME,
      password: SIP_PASSWORD,
      domain: SIP_DOMAIN,
      port,
      transport: "udp",
      caller_id: callerId,
      caller_id_mode: callerId ? "custom" : "bitcall_default",
      balance_usdt: balance,
      audit_id: gate.audit_id,
      sessions_last_hour: gate.count_last_hour,
      sessions_limit_per_hour: HOURLY_LIMIT
    });
  } catch (_error) {
    return json({
      ok: false,
      error: "Unable to create SIP session securely"
    }, 503);
  }
});

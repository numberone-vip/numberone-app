import "jsr:@supabase/functions-js/edge-runtime.d.ts";
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST,OPTIONS"
};
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...cors,
      "Content-Type": "application/json"
    }
  });
const SUPABASE_URL = Deno.env.get("SUPABASE_URL");
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY");
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELNYX_CONNECTION_ID = Deno.env.get("TELNYX_CONNECTION_ID") ?? "";
const TELNYX_BASE = "https://api.telnyx.com/v2";
const FULL_NUMBER = /^\+[1-9]\d{7,14}$/;
const dbHeaders = {
  apikey: SERVICE_KEY,
  Authorization: `Bearer ${SERVICE_KEY}`,
  "Content-Type": "application/json"
};
async function db(method, path, body, prefer = "return=representation") {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/${path}`, {
    method,
    headers: {
      ...dbHeaders,
      Prefer: prefer
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(15000),
  });
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch  {
    data = null;
  }
  return {
    ok: res.ok,
    status: res.status,
    data
  };
}
async function telnyx(method, path, body) {
  let res;
  try {
    res = await fetch(TELNYX_BASE + path, {
      method,
      headers: {
        Authorization: `Bearer ${TELNYX_API_KEY}`,
        "Content-Type": "application/json",
        Accept: "application/json"
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(15000)
    });
  } catch  {
    return {
      ok: false,
      status: 0,
      text: "",
      data: null
    };
  }
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch  {
    data = null;
  }
  return {
    ok: res.ok,
    status: res.status,
    text,
    data
  };
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: cors
  });
  if (req.method !== "POST") return json(405, {
    error: "method_not_allowed"
  });
  // Authenticate the caller using the Supabase access token, never client-supplied user IDs.
  const token = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token) return json(401, {
    error: "unauthorized"
  });
  const me = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
    headers: {
      apikey: ANON_KEY,
      Authorization: `Bearer ${token}`
    },
    signal: AbortSignal.timeout(15000),
  });
  const meBody = await me.json().catch(()=>null);
  if (!me.ok || !meBody?.id) return json(401, {
    error: "unauthorized"
  });
  const userId = meBody.id;
  let body = {};
  try {
    body = await req.json();
  } catch  {
    body = {};
  }
  const requestedPhone = typeof body?.phone_number === "string" && body.phone_number.trim() !== "" ? body.phone_number.trim() : null;
  if (requestedPhone !== null && !FULL_NUMBER.test(requestedPhone)) {
    return json(400, {
      error: "invalid_phone_number"
    });
  }
  if (!TELNYX_API_KEY || !TELNYX_CONNECTION_ID) {
    return json(503, {
      error: "telnyx_not_configured"
    });
  }
  // Only an active, unexpired, voice-enabled number owned by this authenticated user is eligible.
  const nr = requestedPhone !== null ? await db("GET", `telnyx_numbers?user_id=eq.${userId}&phone_number=eq.${encodeURIComponent(requestedPhone)}&status=eq.active&voice_enabled=eq.true&select=id,phone_number,sip_credential_id,expires_at,subscription_id&limit=1`) : await db("GET", `telnyx_numbers?user_id=eq.${userId}&status=eq.active&voice_enabled=eq.true&select=id,phone_number,sip_credential_id,expires_at,subscription_id&order=created_at.desc&limit=1`);
  if (!nr.ok) return json(502, {
    error: "number_lookup_failed"
  });
  if (!nr.data?.[0]) return json(403, {
    error: requestedPhone ? "number_not_owned_or_inactive" : "no_active_voice_number"
  });
  const num = nr.data[0];
  if (num.expires_at && new Date(num.expires_at).getTime() < Date.now()) {
    return json(403, {
      error: "number_expired"
    });
  }
  // The number's subscription must also be active and unexpired (same rule as telnyx-webhook).
  if (num.subscription_id) {
    const sub = await db("GET", `subscriptions?id=eq.${encodeURIComponent(String(num.subscription_id))}&select=status,expiry_date&limit=1`);
    if (!sub.ok) return json(502, {
      error: "subscription_lookup_failed"
    });
    const s = sub.data?.[0];
    if (!s) return json(403, {
      error: "subscription_inactive"
    });
    if (String(s.status ?? "").toLowerCase() !== "active") return json(403, {
      error: "subscription_inactive"
    });
    if (s.expiry_date && Date.parse(`${s.expiry_date}T23:59:59Z`) <= Date.now()) {
      return json(403, {
        error: "subscription_expired"
      });
    }
  }
  // Require enough wallet balance for at least one billed minute before issuing credentials.
  const cfgRes = await db("GET", "telnyx_config?id=eq.true&select=voice_rate_per_min");
  const rate = Number(cfgRes.data?.[0]?.voice_rate_per_min ?? 0.05);
  const walletRes = await db("GET", `wallets?user_id=eq.${userId}&select=balance`);
  if (!walletRes.ok) return json(502, {
    error: "wallet_lookup_failed"
  });
  const balance = Number(walletRes.data?.[0]?.balance ?? 0);
  if (!(Number.isFinite(balance) && Number.isFinite(rate) && rate > 0 && balance >= rate)) {
    return json(402, {
      error: "insufficient_balance",
      message: `رصيدك غير كافٍ لإجراء مكالمة. تحتاج على الأقل دقيقة واحدة بسعر ${rate} USDT للدقيقة.`,
      voice_rate_per_min: rate,
      wallet_balance: balance
    });
  }
  // Reuse the credential bound to this number, or create one on the configured Telnyx Credential Connection.
  let credentialId = num.sip_credential_id ?? null;
  let credentialData = null;
  if (!credentialId) {
    const created = await telnyx("POST", "/telephony_credentials", {
      connection_id: TELNYX_CONNECTION_ID,
      name: `number-on-user-${userId}-number-${num.id}`
    });
    credentialData = created.data?.data ?? null;
    credentialId = credentialData?.id ? String(credentialData.id) : null;
    if (!created.ok || !credentialId) {
      return json(502, {
        error: "credential_create_failed",
        status: created.status
      });
    }
    const saved = await db("PATCH", `telnyx_numbers?id=eq.${num.id}&user_id=eq.${userId}&sip_credential_id=is.null`, {
      sip_credential_id: credentialId,
      updated_at: new Date().toISOString()
    }, "return=minimal");
    if (!saved.ok) return json(502, {
      error: "credential_link_failed"
    });
    // Resolve a concurrent first-login race by using the credential ID persisted on the number.
    const reread = await db("GET", `telnyx_numbers?id=eq.${num.id}&user_id=eq.${userId}&select=sip_credential_id`);
    credentialId = reread.data?.[0]?.sip_credential_id ?? credentialId;
  }
  // Telnyx returns generated SIP credentials on create and exposes them through retrieve for an existing credential.
  // This function does not store the SIP password. It returns it only to the authenticated owner of the number.
  // Storage in Vault is handled by telnyx-provision-sip through service_store_telnyx_sip_credentials.
  if (!credentialData?.sip_username || !credentialData?.sip_password || credentialData.id !== credentialId) {
    const fetched = await telnyx("GET", `/telephony_credentials/${encodeURIComponent(credentialId)}`);
    if (!fetched.ok) return json(502, {
      error: "credential_retrieve_failed",
      status: fetched.status
    });
    credentialData = fetched.data?.data ?? null;
  }
  const sipUsername = credentialData?.sip_username;
  const sipPassword = credentialData?.sip_password;
  if (typeof sipUsername !== "string" || !sipUsername || typeof sipPassword !== "string" || !sipPassword) {
    return json(502, {
      error: "sip_credentials_unavailable"
    });
  }
  // Keep the existing WebRTC token response for current clients while adding the SIP fields expected by Android.
  const tok = await telnyx("POST", `/telephony_credentials/${encodeURIComponent(credentialId)}/token`);
  if (!tok.ok) return json(502, {
    error: "token_issue_failed",
    status: tok.status
  });
  const jwt = typeof tok.data === "string" ? tok.data : tok.data?.data ?? tok.text.trim();
  if (!jwt || typeof jwt !== "string") return json(502, {
    error: "token_empty"
  });
  return json(200, {
    ok: true,
    sip_username: sipUsername,
    sip_password: sipPassword,
    sip_domain: "sip.telnyx.com",
    port: 5060,
    caller_id: num.phone_number,
    token: jwt,
    phone_number: num.phone_number,
    caller_id_number: num.phone_number,
    voice_rate_per_min: rate,
    wallet_balance: balance
  });
});

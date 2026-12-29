import { enforceGuard } from "../_shared/guard.ts";
// Returns a one-call account on our PBX. The Bitcall password lives only on the PBX.
// PBX_ALLOWED_USERS: comma-separated user ids for testing, or "all".
const env = (k)=>(Deno.env.get(k) ?? "").trim();
const URL_ = env("SUPABASE_URL");
const KEY = env("SUPABASE_SERVICE_ROLE_KEY");
const SECRET = env("PBX_SHARED_SECRET");
const ALLOWED = env("PBX_ALLOWED_USERS");
const DOMAIN = "sip-numberone.duckdns.org";
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS"
};
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...cors,
      "Content-Type": "application/json",
      "Cache-Control": "no-store"
    }
  });
const service = {
  apikey: KEY,
  Authorization: `Bearer ${KEY}`,
  "Content-Type": "application/json"
};
const rpc = (name, args)=>fetch(`${URL_}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: service,
    body: JSON.stringify(args),
    signal: AbortSignal.timeout(8000)
  });
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: cors
  });
  if (req.method !== "POST") return json({
    ok: false,
    error: "POST required"
  }, 405);
  if (!URL_ || !KEY) return json({
    ok: false,
    error: "Service is not configured"
  }, 503);
  try {
    const auth = req.headers.get("Authorization") ?? "";
    const who = await fetch(`${URL_}/auth/v1/user`, {
      headers: {
        apikey: KEY,
        Authorization: auth
      },
      signal: AbortSignal.timeout(8000)
    });
    if (!who.ok) return json({
      ok: false,
      error: "Authentication required"
    }, 401);
    const userId = (await who.json())?.id;
    if (!userId) return json({
      ok: false,
      error: "Authentication required"
    }, 401);
    if (SECRET.length < 32 || !(ALLOWED === "all" || ALLOWED.split(",").map((s)=>s.trim()).includes(userId))) {
      return json({
        ok: false,
        error: "خدمة الاتصال قيد الصيانة حالياً"
      }, 503);
    }
    const gateRes = await rpc("bitcall_sip_audit_gate", {
      p_user_id: userId,
      p_caller_id_supplied: false,
      p_outcome: "issued",
      p_reason: "pbx_session",
      p_limit: 25
    });
    if (!gateRes.ok) throw new Error("audit");
    if (!(await gateRes.json())?.allowed) return json({
      ok: false,
      error: "Hourly SIP session limit reached"
    }, 429);
    const begin = await rpc("service_bitcall_pbx_begin", {
      p_user: userId
    });
    if (!begin.ok) return json({
      ok: false,
      error: "No active call session"
    }, 403);
    const s = await begin.json();
    const guardUserId = typeof userId === "string" && userId ? userId : "00000000-0000-0000-0000-000000000000";
    const guardRes = await enforceGuard({
      req,
      userId: guardUserId,
      action: "sip_call_start",
      controlKey: "sip_outbound_enabled",
      destinationE164: s?.destination ?? s?.destination_e164 ?? s?.to,
      limit: 10,
      windowSeconds: 60,
      blockSeconds: 900
    });
    if (!guardRes.ok) {
      return new Response(JSON.stringify({
        error: guardRes.error
      }), {
        status: guardRes.status,
        headers: {
          "Content-Type": "application/json"
        }
      });
    }
    const password = Array.from(crypto.getRandomValues(new Uint8Array(24)), (b)=>b.toString(16).padStart(2, "0")).join("");
    const pbx = await fetch(`https://${DOMAIN}/pbx/session`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-pbx-secret": SECRET
      },
      body: JSON.stringify({
        call_ref: s.call_ref,
        password,
        destination: s.destination,
        max_seconds: s.max_seconds
      }),
      signal: AbortSignal.timeout(8000)
    });
    if (!pbx.ok) return json({
      ok: false,
      error: "Calling service is unavailable"
    }, 503);
    const { username } = await pbx.json();
    return json({
      ok: true,
      username,
      password,
      domain: DOMAIN,
      port: 5061,
      transport: "tls",
      caller_id: null,
      balance_usdt: Number(s.balance)
    });
  } catch  {
    return json({
      ok: false,
      error: "Unable to create SIP session securely"
    }, 503);
  }
});

// Deploy with verify_jwt = false. Authenticated by PBX_SHARED_SECRET.
const URL_ = Deno.env.get("SUPABASE_URL");
const KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
const SECRET = Deno.env.get("PBX_SHARED_SECRET") ?? "";
function same(a, b) {
  if (a.length !== b.length) return false;
  let d = 0;
  for(let i = 0; i < a.length; i++)d |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return d === 0;
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return new Response("method", {
    status: 405
  });
  if (!URL_ || !KEY) return new Response("not_configured", {
    status: 503
  });
  if (SECRET.length < 32 || !same(req.headers.get("x-pbx-secret") ?? "", SECRET)) {
    return new Response("unauthorized", {
      status: 401
    });
  }
  const e = await req.json().catch(()=>null);
  if (!e || ![
    "ringing",
    "answered",
    "ended"
  ].includes(e.type)) return new Response("bad request", {
    status: 400
  });
  const res = await fetch(`${URL_}/rest/v1/rpc/service_bitcall_pbx_event`, {
    method: "POST",
    headers: {
      apikey: KEY,
      Authorization: `Bearer ${KEY}`,
      "Content-Type": "application/json"
    },
    body: JSON.stringify({
      p_call_ref: e.call_ref,
      p_type: e.type,
      p_seconds: Number(e.seconds) || 0
    }),
    signal: AbortSignal.timeout(8000)
  });
  return new Response(res.ok ? "ok" : "retry", {
    status: res.ok ? 200 : 500
  });
});

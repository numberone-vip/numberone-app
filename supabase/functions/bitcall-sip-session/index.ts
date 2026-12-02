import { createClient } from "npm:@supabase/supabase-js@2";
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const MIN_BALANCE_USDT = 0.50;

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ ok: false, error: "POST required" }, 405);
  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) return json({ ok: false, error: "Authentication required" }, 401);

  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const sipUser = Deno.env.get("BITCALL_SIP_USERNAME") ?? "";
  const sipPass = Deno.env.get("BITCALL_SIP_PASSWORD") ?? "";
  const sipDomain = Deno.env.get("BITCALL_SIP_DOMAIN") ?? "";
  const sipPortRaw = Number(Deno.env.get("BITCALL_SIP_PORT") ?? "5060");
  const sipPort = Number.isInteger(sipPortRaw) && sipPortRaw > 0 ? sipPortRaw : 5060;
  if (!url || !anonKey || !serviceKey || !sipUser || !sipPass || !sipDomain) return json({ ok: false, error: "Calling is not configured" }, 503);

  const userClient = createClient(url, anonKey, { global: { headers: { Authorization: authHeader } }, auth: { persistSession: false, autoRefreshToken: false } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData?.user) return json({ ok: false, error: "Invalid session" }, 401);

  let body: { action?: string; caller_id?: string } = {};
  try { body = await req.json(); } catch {}
  if (body?.action !== "start") return json({ ok: false, error: "Unsupported action" }, 400);

  const admin = createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: wallet } = await admin.from("wallets").select("balance").eq("user_id", userData.user.id).maybeSingle();
  if (!(Number(wallet?.balance ?? 0) >= MIN_BALANCE_USDT)) return json({ ok: false, error: "Insufficient balance for a call" }, 402);

  let verifiedCallerId = "";
  const requestedCaller = (body?.caller_id ?? "").trim();
  if (requestedCaller) {
    const { data: ownedNum } = await admin.from("telnyx_numbers").select("phone_number, status, voice_enabled, expires_at").eq("user_id", userData.user.id).eq("phone_number", requestedCaller).eq("status", "active").maybeSingle();
    const notExpired = !ownedNum?.expires_at || new Date(ownedNum.expires_at).getTime() > Date.now();
    if (!ownedNum?.phone_number || !ownedNum.voice_enabled || !notExpired) return json({ ok: false, error: "Selected caller number is not active on your account" }, 403);
    verifiedCallerId = ownedNum.phone_number;
  }

  return json({ ok: true, username: sipUser, password: sipPass, domain: sipDomain, port: sipPort, callerId: verifiedCallerId });
});

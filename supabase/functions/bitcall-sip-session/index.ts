// Issues SIP login details for one outbound call. Called by the signed-in app before each call.
// The carrier password lives only in Supabase secrets; it is returned to a signed-in user with
// enough balance to start a call (or an active trial session), and never logged.
import { createClient } from "npm:@supabase/supabase-js@2";

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

// Minimum wallet balance (USDT) to start a paid call.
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
  if (!url || !anonKey || !serviceKey || !sipUser || !sipPass || !sipDomain) {
    console.error("bitcall-sip-session: missing configuration");
    return json({ ok: false, error: "Calling is not configured" }, 503);
  }

  // Verify the caller's session. The user must exist and be signed in.
  const userClient = createClient(url, anonKey, {
    global: { headers: { Authorization: authHeader } },
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ ok: false, error: "Invalid session" }, 401);

  let body: { action?: string } = {};
  try { body = await req.json(); } catch { /* empty body is handled below */ }
  if (body.action !== "start") return json({ ok: false, error: "Unsupported action" }, 400);

  // Check the balance or an active trial session server-side.
  const admin = createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: wallet, error: walletError } = await admin
    .from("wallets")
    .select("balance")
    .eq("user_id", userData.user.id)
    .maybeSingle();
  if (walletError) {
    console.error("bitcall-sip-session: wallet lookup failed", walletError.message);
    return json({ ok: false, error: "Service temporarily unavailable" }, 500);
  }
  const balance = Number(wallet?.balance ?? 0);

  if (balance < MIN_BALANCE_USDT) {
    // Allow if the user has an active unsettled trial call session started via bitcall_start_trial_call
    const { data: trialSession } = await admin
      .from("bitcall_call_sessions")
      .select("call_ref")
      .eq("user_id", userData.user.id)
      .eq("is_trial", true)
      .eq("settled", false)
      .limit(1)
      .maybeSingle();

    if (!trialSession) {
      return json({ ok: false, error: "Insufficient balance for a call" }, 402);
    }
  }

  return json({ ok: true, username: sipUser, password: sipPass, domain: sipDomain, port: sipPort });
});

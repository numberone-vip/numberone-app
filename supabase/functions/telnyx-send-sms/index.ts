import { createClient } from "npm:@supabase/supabase-js@2";
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const E164_RE = /^\+[1-9]\d{6,14}$/;
const SMS_COST_USDT = 0.05;
const MAX_PER_MINUTE = 10;

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ ok: false, error: "POST required" }, 405);
  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) return json({ ok: false, error: "Authentication required" }, 401);

  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const telnyxKey = Deno.env.get("TELNYX_API_KEY") ?? "";
  const messagingProfileId = Deno.env.get("TELNYX_MESSAGING_PROFILE_ID") ?? "";
  if (!url || !anonKey || !serviceKey || !telnyxKey) return json({ ok: false, error: "SMS service is not configured" }, 503);

  const userClient = createClient(url, anonKey, { global: { headers: { Authorization: authHeader } }, auth: { persistSession: false, autoRefreshToken: false } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData?.user) return json({ ok: false, error: "Invalid session" }, 401);
  const userId = userData.user.id;

  const body = await req.json().catch(() => ({}));
  const from = String(body?.from ?? "").trim();
  const to = String(body?.to ?? "").trim();
  const text = String(body?.text ?? "").trim();
  if (!E164_RE.test(from) || !E164_RE.test(to)) return json({ ok: false, error: "Phone numbers must be in E.164 format (e.g. +1234567890)" }, 400);
  if (!text || text.length > 1600) return json({ ok: false, error: "Message text must be between 1 and 1600 characters" }, 400);

  const admin = createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: ownedNum } = await admin.from("telnyx_numbers").select("id, phone_number, status, expires_at").eq("user_id", userId).eq("phone_number", from).eq("status", "active").maybeSingle();
  const notExpired = !ownedNum?.expires_at || new Date(ownedNum.expires_at).getTime() > Date.now();
  if (!ownedNum || !notExpired) return json({ ok: false, error: "Sender number is not active on your account" }, 403);

  const oneMinAgo = new Date(Date.now() - 60_000).toISOString();
  const { count: recentCount } = await admin.from("telnyx_outbound_messages").select("id", { count: "exact", head: true }).eq("user_id", userId).gte("created_at", oneMinAgo);
  if ((recentCount ?? 0) >= MAX_PER_MINUTE) return json({ ok: false, error: "Rate limit exceeded. Try again in a minute." }, 429);

  const { data: wallet } = await admin.from("wallets").select("balance").eq("user_id", userId).maybeSingle();
  const balance = Number(wallet?.balance ?? 0);
  if (balance < SMS_COST_USDT) return json({ ok: false, error: "Insufficient balance to send SMS" }, 402);

  const newBalance = Number((balance - SMS_COST_USDT).toFixed(4));
  const { error: debitErr } = await admin.from("wallets").update({ balance: newBalance }).eq("user_id", userId).gte("balance", SMS_COST_USDT);
  if (debitErr) return json({ ok: false, error: "Failed to debit wallet balance" }, 500);

  const { data: msgRow } = await admin.from("telnyx_outbound_messages").insert({ user_id: userId, from_number: from, to_number: to, message_text: text, state: "pending", charge_amount: SMS_COST_USDT }).select("id").single();

  const payload: Record<string, unknown> = { from, to, text };
  if (messagingProfileId) payload.messaging_profile_id = messagingProfileId;

  const telnyxRes = await fetch("https://telnyx.com", {
    method: "POST",
    headers: { "Authorization": `Bearer ${telnyxKey}`, "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
  const telnyxData = await telnyxRes.json().catch(() => ({}));

  if (!telnyxRes.ok) {
    const failMsg = telnyxData?.errors?.[0]?.detail || "Failed to send SMS via Telnyx";
    await admin.from("wallets").update({ balance }).eq("user_id", userId);
    if (msgRow?.id) await admin.from("telnyx_outbound_messages").update({ state: "failed", failure_detail: failMsg }).eq("id", msgRow.id);
    return json({ ok: false, error: failMsg }, 400);
  }

  const providerId = telnyxData?.data?.id ?? null;
  if (msgRow?.id) await admin.from("telnyx_outbound_messages").update({ state: "sent", telnyx_message_id: providerId }).eq("id", msgRow.id);
  return json({ ok: true, id: providerId });
});

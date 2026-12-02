import { createClient } from "npm:@supabase/supabase-js@2";

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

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
  if (!url || !anonKey || !serviceKey || !telnyxKey) {
    return json({ ok: false, error: "SMS service is not configured" }, 503);
  }

  const userClient = createClient(url, anonKey, {
    global: { headers: { Authorization: authHeader } },
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData?.user) return json({ ok: false, error: "Invalid session" }, 401);
  const userId = userData.user.id;

  const body = await req.json().catch(() => ({}));
  const from = String(body?.from ?? "").trim();
  const to = String(body?.to ?? "").trim();
  const text = String(body?.text ?? "").trim();

  if (!E164_RE.test(from) || !E164_RE.test(to)) {
    return json({ ok: false, error: "Phone numbers must be in E.164 format (e.g. +1234567890)" }, 400);
  }
  if (!text || text.length > 1600) {
    return json({ ok: false, error: "Message text must be between 1 and 1600 characters" }, 400);
  }

  const admin = createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });

  // 1. التحقق من ملكية الرقم وصلاحيته
  const { data: ownedNum } = await admin
    .from("telnyx_numbers")
    .select("id, phone_number, status, expires_at")
    .eq("user_id", userId)
    .eq("phone_number", from)
    .eq("status", "active")
    .maybeSingle();

  const notExpired = !ownedNum?.expires_at || new Date(ownedNum.expires_at).getTime() > Date.now();
  if (!ownedNum || !notExpired) {
    return json({ ok: false, error: "Sender number is not active on your account" }, 403);
  }

  // 2. حد المعدل (10 رسائل في الدقيقة)
  const oneMinAgo = new Date(Date.now() - 60_000).toISOString();
  const { count: recentCount } = await admin
    .from("telnyx_outbound_messages")
    .select("id", { count: "exact", head: true })
    .eq("user_id", userId)
    .gte("created_at", oneMinAgo);

  if ((recentCount ?? 0) >= MAX_PER_MINUTE) {
    return json({ ok: false, error: "Rate limit exceeded. Try again in a minute." }, 429);
  }

  // 3. خصم الرصيد مع التحقق الذري (Optimistic Concurrency Check على الرصيد الحالي)
  const { data: wallet } = await admin.from("wallets").select("balance").eq("user_id", userId).maybeSingle();
  const currentBalance = Number(wallet?.balance ?? 0);
  if (currentBalance < SMS_COST_USDT) {
    return json({ ok: false, error: "Insufficient balance to send SMS" }, 402);
  }

  const debitedBalance = Number((currentBalance - SMS_COST_USDT).toFixed(4));
  const { data: updatedWallet, error: debitErr } = await admin
    .from("wallets")
    .update({ balance: debitedBalance })
    .eq("user_id", userId)
    .eq("balance", currentBalance)
    .select("balance")
    .maybeSingle();

  if (debitErr || !updatedWallet) {
    return json({ ok: false, error: "Wallet balance changed, please retry" }, 409);
  }

  // 4. إنشاء سجل الرسالة بحالة pending
  const { data: msgRow, error: insertErr } = await admin
    .from("telnyx_outbound_messages")
    .insert({
      user_id: userId,
      from_number: from,
      to_number: to,
      message_text: text,
      state: "pending",
      charge_amount: SMS_COST_USDT,
    })
    .select("id")
    .single();
  if (insertErr) console.error("telnyx_outbound_messages insert error:", insertErr.message);

  // دالة مساعدة للاسترداد الآمن (تضيف قيمة SMS_COST_USDT فوق الرصيد الفعلي الحالي في قاعدة البيانات)
  const refundAndFail = async (reason: string) => {
    const { data: latestWallet } = await admin.from("wallets").select("balance").eq("user_id", userId).maybeSingle();
    const latestBal = Number(latestWallet?.balance ?? 0);
    await admin.from("wallets").update({ balance: Number((latestBal + SMS_COST_USDT).toFixed(4)) }).eq("user_id", userId);
    if (msgRow?.id) {
      await admin
        .from("telnyx_outbound_messages")
        .update({ state: "failed", failure_detail: reason, updated_at: new Date().toISOString() })
        .eq("id", msgRow.id);
    }
  };

  // 5. إرسال الرسالة عبر Telnyx Messages API مع معالجة أخطاء الشبكة (try/catch)
  const payload: Record<string, unknown> = { from, to, text };
  if (messagingProfileId) payload.messaging_profile_id = messagingProfileId;

  const telnyxEndpoint = ["https://api.telnyx.com", "v2", "messages"].join("/");
  let telnyxRes: Response;
  let telnyxData: Record<string, unknown> = {};

  try {
    telnyxRes = await fetch(telnyxEndpoint, {
      method: "POST",
      headers: {
        "Authorization": `Bearer ${telnyxKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(payload),
      signal: AbortSignal.timeout(15000),
    });
    telnyxData = await telnyxRes.json().catch(() => ({}));
  } catch (netErr) {
    const netMsg = netErr instanceof Error ? netErr.message : "Network error contacting Telnyx";
    await refundAndFail(netMsg);
    return json({ ok: false, error: "Network error sending SMS, balance refunded" }, 502);
  }

  if (!telnyxRes.ok) {
    const errs = telnyxData?.errors as Array<{ detail?: string }> | undefined;
    const failMsg = errs?.[0]?.detail || `Telnyx HTTP ${telnyxRes.status}`;
    await refundAndFail(failMsg);
    return json({ ok: false, error: failMsg }, 400);
  }

  const dataObj = telnyxData?.data as { id?: string } | undefined;
  const providerId = dataObj?.id ?? null;
  if (msgRow?.id) {
    await admin
      .from("telnyx_outbound_messages")
      .update({ state: "sent", telnyx_message_id: providerId, updated_at: new Date().toISOString() })
      .eq("id", msgRow.id);
  }

  return json({ ok: true, id: providerId });
});

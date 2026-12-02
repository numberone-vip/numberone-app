import { createClient } from "npm:@supabase/supabase-js@2";

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

const E164_RE = /^\+[1-9]\d{6,14}$/;
const SMS_COST_USDT = 0.35;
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

  // 2. خصم ذري + فحص حد المعدل + إنشاء سجل الرسالة في معاملة PostgreSQL واحدة
  const { data: chargeRes, error: rpcErr } = await admin.rpc("charge_telnyx_outbound_sms", {
    p_user_id: userId,
    p_from_number: from,
    p_to_number: to,
    p_message_text: text,
    p_cost: SMS_COST_USDT,
    p_max_per_min: MAX_PER_MINUTE,
  });

  if (rpcErr) {
    console.error("charge_telnyx_outbound_sms rpc error:", rpcErr.message);
    return json({ ok: false, error: "Billing service error" }, 500);
  }

  const chargeObj = Array.isArray(chargeRes) ? chargeRes[0] : chargeRes;
  if (!chargeObj?.ok) {
    const code = chargeObj?.error === "rate_limit" ? 429 : chargeObj?.error === "insufficient_balance" ? 402 : 400;
    return json({ ok: false, error: chargeObj?.message || "Unable to charge SMS" }, code);
  }

  const msgId = chargeObj.message_id as string;

  // 3. دالة استرداد ذرية (تزيد الرصيد نسبياً balance = balance + SMS_COST_USDT وتحدث حالة الرسالة)
  const atomicRefund = async (reason: string) => {
    const { error: refErr } = await admin.rpc("refund_telnyx_outbound_sms", {
      p_user_id: userId,
      p_message_id: msgId,
      p_refund_amount: SMS_COST_USDT,
      p_failure_detail: reason,
    });
    if (refErr) console.error("refund_telnyx_outbound_sms error:", refErr.message);
  };

  // 4. إرسال الرسالة عبر Telnyx Messages API مع مهلة 15 ثانية
  const payload: Record<string, unknown> = { from, to, text };
  if (messagingProfileId) payload.messaging_profile_id = messagingProfileId;

  const telnyxEndpoint = ["https://telnyx.com", "v2", "messages"].join("/");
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
    await atomicRefund(netMsg);
    return json({ ok: false, error: "Network error sending SMS, balance refunded" }, 502);
  }

  if (!telnyxRes.ok) {
    const errs = telnyxData?.errors as Array<{ detail?: string }> | undefined;
    const failMsg = errs?.[0]?.detail || `Telnyx HTTP ${telnyxRes.status}`;
    await atomicRefund(failMsg);
    return json({ ok: false, error: failMsg }, 400);
  }

  const dataObj = telnyxData?.data as { id?: string } | undefined;
  const providerId = dataObj?.id ?? null;
  await admin
    .from("telnyx_outbound_messages")
    .update({ state: "sent", telnyx_message_id: providerId, updated_at: new Date().toISOString() })
    .eq("id", msgId);

  return json({ ok: true, id: providerId });
});

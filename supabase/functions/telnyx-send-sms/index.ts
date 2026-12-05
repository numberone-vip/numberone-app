import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST,OPTIONS",
};
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });

const E164_RE = /^\+[1-9]\d{6,14}$/;
const MAX_PER_MINUTE = 10;
const TELNYX_ENDPOINT = "https://api.telnyx.com/v2/messages";

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json(405, { ok: false, error: "POST required" });

  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) return json(401, { ok: false, error: "Authentication required" });

  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const telnyxKey = Deno.env.get("TELNYX_API_KEY") ?? "";
  const messagingProfileId = Deno.env.get("TELNYX_MESSAGING_PROFILE_ID") ?? "";

  if (!url || !anonKey || !serviceKey || !telnyxKey) {
    return json(503, { ok: false, error: "SMS service is not configured" });
  }

  const userClient = createClient(url, anonKey, {
    global: { headers: { Authorization: authHeader } },
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData?.user) return json(401, { ok: false, error: "Invalid session" });
  const userId = userData.user.id;

  let body: any;
  try { body = await req.json(); } catch { return json(400, { ok: false, error: "Invalid JSON" }); }

  const from = typeof body?.from === "string" ? body.from.trim() : "";
  const to = typeof body?.to === "string" ? body.to.trim() : "";
  const messageText = typeof body?.text === "string" ? body.text.trim() : "";

  if (!E164_RE.test(from) || !E164_RE.test(to)) {
    return json(400, { ok: false, error: "Phone numbers must be in E.164 format (e.g. +1234567890)" });
  }
  if (!messageText || messageText.length > 1600) {
    return json(400, { ok: false, error: "Message text must be between 1 and 1600 characters" });
  }

  const admin = createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });

  const { data: telnyxConfig, error: configError } = await admin
    .from("telnyx_config")
    .select("outbound_sms_price")
    .eq("id", true)
    .maybeSingle();
  const smsPrice = Number(telnyxConfig?.outbound_sms_price);
  if (configError || !Number.isFinite(smsPrice) || smsPrice <= 0) {
    return json(503, { ok: false, error: "SMS pricing is not configured" });
  }

  const { data: ownedNum, error: ownedError } = await admin
    .from("telnyx_numbers")
    .select("id, phone_number, status, voice_enabled, expires_at")
    .eq("user_id", userId)
    .eq("phone_number", from)
    .eq("status", "active")
    .maybeSingle();

  if (ownedError) return json(500, { ok: false, error: "Unable to validate sender number" });
  const notExpired = !ownedNum?.expires_at || new Date(ownedNum.expires_at).getTime() > Date.now();
  if (!ownedNum || !notExpired) return json(403, { ok: false, error: "Sender number is not active on your account" });

  const { data: chargeRes, error: rpcErr } = await admin.rpc("charge_telnyx_outbound_sms", {
    p_user_id: userId, p_from_number: from, p_to_number: to, p_message_text: messageText,
    p_cost: smsPrice, p_max_per_min: MAX_PER_MINUTE,
  });
  if (rpcErr) return json(500, { ok: false, error: "Billing service error" });

  const chargeObj = Array.isArray(chargeRes) ? chargeRes[0] : chargeRes;
  if (!chargeObj?.ok) {
    const reason = String(chargeObj?.error ?? "charge_failed");
    const status = reason === "rate_limit" ? 429 : reason === "insufficient_balance" ? 402 : 400;
    return json(status, { ok: false, error: reason, message: chargeObj?.message ?? "Unable to charge SMS" });
  }

  const messageId = String(chargeObj.message_id ?? "");
  if (!messageId) return json(500, { ok: false, error: "Message reference missing" });

  const atomicRefund = async (reason: string) => {
    const { error } = await admin.rpc("refund_telnyx_outbound_sms", {
      p_user_id: userId, p_message_id: messageId, p_refund_amount: smsPrice,
      p_failure_detail: reason.slice(0, 500),
    });
    return !error;
  };

  const payload: Record<string, unknown> = { from, to, text: messageText };
  if (messagingProfileId) payload.messaging_profile_id = messagingProfileId;

  let telnyxRes: Response;
  let telnyxData: any;
  try {
    telnyxRes = await fetch(TELNYX_ENDPOINT, {
      method: "POST",
      headers: { Authorization: `Bearer ${telnyxKey}`, "Content-Type": "application/json", Accept: "application/json" },
      body: JSON.stringify(payload),
      signal: AbortSignal.timeout(15000),
    });
    const raw = await telnyxRes.text();
    try { telnyxData = raw ? JSON.parse(raw) : {}; } catch { telnyxData = {}; }
  } catch {
    await admin.from("telnyx_outbound_messages").update({
      state: "uncertain", failure_detail: "network_result_unknown", updated_at: new Date().toISOString(),
    }).eq("id", messageId).eq("user_id", userId).eq("state", "pending");
    return json(502, { ok: false, error: "SMS delivery result is uncertain; balance was not refunded", message_id: messageId, refunded: false });
  }

  if (telnyxRes.status >= 500) {
    await admin.from("telnyx_outbound_messages").update({
      state: "uncertain", failure_detail: `telnyx_server_error_${telnyxRes.status}`, updated_at: new Date().toISOString(),
    }).eq("id", messageId).eq("user_id", userId).eq("state", "pending");
    return json(502, { ok: false, error: "Telnyx result is uncertain; balance was not refunded", message_id: messageId, refunded: false });
  }

  if (!telnyxRes.ok) {
    const errors = Array.isArray(telnyxData?.errors) ? telnyxData.errors : [];
    const reason = String(errors[0]?.detail ?? `Telnyx HTTP ${telnyxRes.status}`);
    const refunded = await atomicRefund(reason);
    return json(502, { ok: false, error: reason, message_id: messageId, refunded });
  }

  const providerId = typeof telnyxData?.data?.id === "string" ? telnyxData.data.id : null;
  const { error: updateError } = await admin.from("telnyx_outbound_messages").update({
    state: "sent", telnyx_message_id: providerId, failure_detail: null, updated_at: new Date().toISOString(),
  }).eq("id", messageId).eq("user_id", userId).eq("state", "pending");

  if (updateError) {
    return json(202, { ok: true, status: "accepted_status_update_pending", message_id: messageId, id: providerId, charged: smsPrice });
  }

  return json(200, { ok: true, id: providerId, message_id: messageId, charged: smsPrice });
});

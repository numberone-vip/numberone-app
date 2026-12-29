import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type"
};
const E164 = /^\+[1-9]\d{7,14}$/;
const MAX_SEGMENTS = 10;
const MAX_TEXT_LENGTH = 1600;
function jsonResponse(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
}
// Estimate how many SMS segments Telnyx will bill for this text.
// GSM-7 allows 160 chars per single segment, 153 per part when split.
// Anything outside GSM-7 (for example Arabic) uses UCS-2: 70 and 67.
function countSegments(text) {
  const isGsm = /^[\x00-\x7F]*$/.test(text);
  const single = isGsm ? 160 : 70;
  const multi = isGsm ? 153 : 67;
  const len = [
    ...text
  ].length;
  if (len <= single) return 1;
  return Math.ceil(len / multi);
}
serve(async (req)=>{
  if (req.method === "OPTIONS") {
    return new Response("ok", {
      headers: corsHeaders
    });
  }
  try {
    const authHeader = req.headers.get("Authorization");
    if (!authHeader?.startsWith("Bearer ")) {
      return jsonResponse({
        error: "Unauthorized"
      }, 401);
    }
    const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    const telnyxApiKey = Deno.env.get("TELNYX_API_KEY") ?? "";
    const smsPrice = Number(Deno.env.get("TELNYX_SMS_PRICE") ?? "0.05");
    if (!telnyxApiKey) {
      return jsonResponse({
        error: "TELNYX_API_KEY not configured"
      }, 500);
    }
    if (!Number.isFinite(smsPrice) || smsPrice <= 0) {
      return jsonResponse({
        error: "Invalid TELNYX_SMS_PRICE"
      }, 500);
    }
    if (!supabaseUrl || !anonKey || !serviceKey) {
      return jsonResponse({
        error: "Service is not configured"
      }, 503);
    }
    const userClient = createClient(supabaseUrl, anonKey, {
      global: {
        headers: {
          Authorization: authHeader
        }
      },
      auth: {
        persistSession: false,
        autoRefreshToken: false
      }
    });
    const { data: { user }, error: authError } = await userClient.auth.getUser();
    if (authError || !user) {
      return jsonResponse({
        error: "Invalid token"
      }, 401);
    }
    const body = await req.json().catch(()=>null);
    const from = typeof body?.from === "string" ? body.from.trim() : "";
    const to = typeof body?.to === "string" ? body.to.trim() : "";
    const text = typeof body?.text === "string" ? body.text.trim() : "";
    if (!from || !to || !text) {
      return jsonResponse({
        error: "Missing from, to, or text"
      }, 400);
    }
    if (!E164.test(from) || !E164.test(to)) {
      return jsonResponse({
        error: "Invalid phone number format"
      }, 400);
    }
    if (text.length > MAX_TEXT_LENGTH) {
      return jsonResponse({
        error: "Message too long"
      }, 400);
    }
    const segments = countSegments(text);
    if (segments > MAX_SEGMENTS) {
      return jsonResponse({
        error: "Message too long"
      }, 400);
    }
    const effectiveSmsPrice = to.startsWith("+963") ? Number(Deno.env.get("TELNYX_SMS_PRICE_SYRIA") ?? "0.65") : smsPrice;
    if (!Number.isFinite(effectiveSmsPrice) || effectiveSmsPrice <= 0) {
      return jsonResponse({
        error: "Invalid TELNYX_SMS_PRICE_SYRIA"
      }, 500);
    }
    const cost = Math.round(effectiveSmsPrice * segments * 100000) / 100000;
    const admin = createClient(supabaseUrl, serviceKey, {
      auth: {
        persistSession: false,
        autoRefreshToken: false
      }
    });
    // 1) Verify sender number ownership, status and expiry
    const { data: ownedNumber, error: numErr } = await admin.from("telnyx_numbers").select("id, status, expires_at, subscription_id").eq("user_id", user.id).eq("phone_number", from).maybeSingle();
    if (numErr) {
      return jsonResponse({
        error: "Number ownership check failed"
      }, 500);
    }
    if (!ownedNumber) {
      return jsonResponse({
        error: "Forbidden sender number"
      }, 403);
    }
    if (String(ownedNumber.status ?? "").toLowerCase() !== "active") {
      return jsonResponse({
        error: "Sender number is not active"
      }, 403);
    }
    if (ownedNumber.expires_at && Date.parse(ownedNumber.expires_at) <= Date.now()) {
      return jsonResponse({
        error: "Sender number expired"
      }, 403);
    }
    // 2) Verify the number's subscription (same rule as the other voice and webhook functions)
    if (ownedNumber.subscription_id) {
      const { data: sub, error: subErr } = await admin.from("subscriptions").select("status, expiry_date").eq("id", ownedNumber.subscription_id).maybeSingle();
      if (subErr) {
        return jsonResponse({
          error: "Subscription check failed"
        }, 500);
      }
      if (!sub || String(sub.status ?? "").toLowerCase() !== "active") {
        return jsonResponse({
          error: "Subscription inactive"
        }, 403);
      }
      if (sub.expiry_date && Date.parse(`${sub.expiry_date}T23:59:59Z`) <= Date.now()) {
        return jsonResponse({
          error: "Subscription expired"
        }, 403);
      }
    }
    // 3) Atomic debit for the number of segments
    const attemptId = crypto.randomUUID();
    const { data: newBalanceAfterDebit, error: debitErr } = await admin.rpc("wallet_post_entry", {
      p_direction: "debit",
      p_transaction_type: "sms",
      p_reference_type: "telnyx_sms",
      p_reference_id: attemptId,
      p_description: "Telnyx SMS",
      p_user: user.id,
      p_amount: cost
    });
    if (debitErr) {
      const msg = debitErr.message || "Debit failed";
      const status = msg.includes("INSUFFICIENT_BALANCE") ? 402 : 409;
      return jsonResponse({
        error: msg
      }, status);
    }
    // History helpers: best effort. A history failure must never block sending or refunding.
    try {
      const { data: txn, error: txnError } = await admin.from("wallet_transactions").select("id").eq("reference_type", "telnyx_sms").eq("reference_id", attemptId).eq("transaction_type", "sms").maybeSingle();
      if (txnError) console.error("HISTORY_TXN_LOOKUP_FAILED", txnError.message);
      const { error: histErr } = await admin.from("telnyx_outbound_messages").insert({
        id: attemptId,
        user_id: user.id,
        from_number: from,
        to_number: to,
        message_text: text,
        state: "pending",
        charge_amount: cost,
        wallet_txn_id: txn?.id ?? null
      });
      if (histErr) console.error("HISTORY_INSERT_FAILED", histErr.message);
    } catch (e) {
      console.error("HISTORY_INSERT_FAILED", e instanceof Error ? e.message : String(e));
    }
    const saveState = async (state, extra = {})=>{
      try {
        const { error: histErr } = await admin.from("telnyx_outbound_messages").update({
          state,
          ...extra,
          updated_at: new Date().toISOString()
        }).eq("id", attemptId);
        if (histErr) console.error("HISTORY_UPDATE_FAILED", histErr.message);
      } catch (e) {
        console.error("HISTORY_UPDATE_FAILED", e instanceof Error ? e.message : String(e));
      }
    };
    // Refund helper: never fails silently. A failed refund is logged for manual reconciliation.
    const refund = async (reason)=>{
      const { error: refundErr } = await admin.rpc("wallet_post_entry", {
        p_direction: "credit",
        p_transaction_type: "refund",
        p_reference_type: "telnyx_sms",
        p_reference_id: attemptId,
        p_description: `Refund: ${reason}`,
        p_user: user.id,
        p_amount: cost
      });
      if (refundErr) {
        console.error("REFUND_FAILED", JSON.stringify({
          user: user.id,
          amount: cost,
          reason,
          detail: refundErr.message
        }));
        return false;
      }
      return true;
    };
    // 4) Send SMS via Telnyx. A network failure here must also trigger a refund.
    let telnyxRes;
    try {
      telnyxRes = await fetch("https://api.telnyx.com/v2/messages", {
        method: "POST",
        headers: {
          "Authorization": `Bearer ${telnyxApiKey}`,
          "Content-Type": "application/json"
        },
        body: JSON.stringify({
          from,
          to,
          text
        }),
        signal: AbortSignal.timeout(15000)
      });
    } catch (netErr) {
      await refund("telnyx_network_error");
      await saveState("uncertain", {
        failure_detail: "telnyx_network_error"
      });
      console.error("Telnyx network error", netErr instanceof Error ? netErr.message : String(netErr));
      return jsonResponse({
        error: "SMS provider unavailable, please try again"
      }, 502);
    }
    const telnyxData = await telnyxRes.json().catch(()=>({}));
    if (!telnyxRes.ok) {
      await refund("telnyx_api_error");
      await saveState("failed", {
        failure_detail: `telnyx_api_error ${telnyxRes.status}`
      });
      // Provider details stay in the server logs, not in the client response.
      console.error("Telnyx API error", telnyxRes.status, JSON.stringify(telnyxData));
      return jsonResponse({
        error: "SMS provider rejected the message"
      }, telnyxRes.status >= 400 && telnyxRes.status < 500 ? 400 : 502);
    }
    await saveState("sent", {
      telnyx_message_id: telnyxData?.data?.id ?? null,
      provider_cost: telnyxData?.data?.cost ?? null
    });
    return jsonResponse({
      ok: true,
      balance_after: newBalanceAfterDebit,
      segments,
      charged: cost,
      data: telnyxData
    }, 200);
  } catch (err) {
    console.error("telnyx-send-sms unexpected error", err instanceof Error ? err.message : String(err));
    return jsonResponse({
      error: "Unexpected error"
    }, 500);
  }
});

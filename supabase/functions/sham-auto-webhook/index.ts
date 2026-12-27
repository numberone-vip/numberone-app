// Receives MacroDroid-forwarded Sham Cash notifications, logs every call to
// public.sham_webhook_log, and matches the exact unique amount + currency.
// Only the Sham Cash "incoming transfer" notification format can credit a wallet.
import { createClient } from "npm:@supabase/supabase-js@2";
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json",
      "Connection": "keep-alive"
    }
  });
function safeEqual(a, b) {
  const enc = new TextEncoder();
  const x = enc.encode(a), y = enc.encode(b);
  let diff = x.length ^ y.length;
  for(let i = 0; i < Math.max(x.length, y.length); i++){
    diff |= (x[i] ?? 0) ^ (y[i] ?? 0);
  }
  return diff === 0;
}
/** Arabic-Indic / Persian digits -> ASCII, Arabic separators -> . and , ; strip bidi marks. */ function normalize(text) {
  return text.replace(/[\u0660-\u0669]/g, (d)=>String(d.charCodeAt(0) - 0x0660)).replace(/[\u06F0-\u06F9]/g, (d)=>String(d.charCodeAt(0) - 0x06F0)).replace(/\u066B/g, ".").replace(/\u066C/g, ",").replace(/[\u200E\u200F\u202A-\u202E\u2066-\u2069\u061C]/g, "").replace(/[\u00A0\u2007\u202F\u2009]/g, " ");
}
/** The whole text must be exactly the incoming-transfer notification (title + body). */ const SHAM_INCOMING = /^(?:(?:شام\s*كاش|sham\s*cash)\s*:?\s*)?لقد\s+وصلتك\s+حوالة\s+جديدة\s+تم\s+استلام\s+حوالة\s+بقيمة\s+(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\.[0-9]{1,2})?\s*(?:دولار|ليرة\s+سورية|ل\.?\s?س\.?|SYP|USD)\s*\.?$/iu;
const NUM = String.raw`([0-9]{1,3}(?:,[0-9]{3})+(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)(?![0-9])`;
const CURRENCY_MARKERS = {
  USD: String.raw`(?:\$|\bUSD\b|\bUS\s?\$|دولار(?:\s*أمريكي)?)`,
  SYP: String.raw`(?:\bSYP\b|ل\.?\s?س\.?|ليرة(?:\s*سورية)?)`
};
const INCOMING_KEYWORDS = /(استلام|استلمت|تم\s*استلام|وارد|واردة|مبلغ|بمبلغ|بقيمة|قيمة|إيداع|ايداع|تحويل|حوالة|received|credited|amount|deposit|transfer)/i;
const BALANCE_KEYWORDS = /(رصيد|الرصيد|balance)/i;
/** All currency-labelled amounts, scored: near an "incoming" keyword wins, near "balance" loses. */ function findAmounts(text) {
  const out = [];
  for (const currency of [
    "USD",
    "SYP"
  ]){
    const m = CURRENCY_MARKERS[currency];
    const patterns = [
      new RegExp(`${m}\\s*[:：]?\\s*${NUM}`, "giu"),
      new RegExp(`${NUM}\\s*${m}`, "giu")
    ];
    for (const re of patterns){
      let match;
      while((match = re.exec(text)) !== null){
        const amountText = match[1];
        const amount = Number(amountText.replace(/,/g, ""));
        if (!Number.isFinite(amount) || amount <= 0) continue;
        const before = text.slice(Math.max(0, match.index - 40), match.index);
        let score = 0;
        if (INCOMING_KEYWORDS.test(before)) score += 2;
        if (BALANCE_KEYWORDS.test(before)) score -= 3;
        out.push({
          amount,
          amountText,
          currency,
          index: match.index,
          score
        });
      }
    }
  }
  return out.sort((a, b)=>b.score - a.score || a.index - b.index);
}
Deno.serve(async (req)=>{
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const admin = url && serviceKey ? createClient(url, serviceKey, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  }) : null;
  const log = {};
  const finish = async (status, httpStatus, body, reason)=>{
    try {
      if (admin) {
        const { error: logError } = await admin.from("sham_webhook_log").insert({
          http_status: httpStatus,
          status,
          reason: reason ?? body?.reason ?? null,
          result: body,
          ...log
        });
        if (logError) console.error("sham_webhook_log insert failed", logError.message);
      }
    } catch (e) {
      console.error("sham_webhook_log insert failed", String(e));
    }
    console.log("sham-auto-webhook", JSON.stringify({
      status,
      reason: reason ?? body?.reason ?? null,
      amount: log.parsed_amount ?? null
    }));
    return json(body, httpStatus);
  };
  if (req.method !== "POST") return finish("rejected", 405, {
    error: "POST required"
  }, "method_not_post");
  const expectedSecret = Deno.env.get("SHAM_WEBHOOK_SECRET") ?? "";
  const providedSecret = req.headers.get("x-webhook-secret") ?? "";
  if (!expectedSecret || !safeEqual(providedSecret, expectedSecret)) {
    return finish("rejected", 401, {
      error: "Unauthorized"
    }, "unauthorized");
  }
  // Accept JSON ({text|notification|message|body, title, time}) or a plain-text body.
  const bodyText = await req.text();
  let rawText = "";
  let notificationTime = "";
  try {
    const parsed = JSON.parse(bodyText);
    const body = typeof parsed === "string" ? {
      text: parsed
    } : parsed;
    const main = String(body?.text ?? body?.notification ?? body?.message ?? body?.body ?? "").trim();
    const title = String(body?.title ?? "").trim();
    rawText = main && title && !main.includes(title) ? `${title}\n${main}` : main || title;
    // Optional: tells apart two payments whose notification text is identical.
    const time = normalize(String(body?.time ?? "")).trim();
    if (/^[0-9 :\/.\-T]{4,40}$/.test(time)) notificationTime = time;
  } catch  {
    rawText = bodyText.trim();
  }
  log.raw_text = rawText.slice(0, 8000);
  if (!rawText) return finish("rejected", 400, {
    error: "Notification text required"
  }, "empty_notification");
  if (rawText.length > 8000) return finish("manual_review", 413, {
    status: "manual_review",
    reason: "notification_too_long"
  });
  const text = normalize(rawText).trim();
  if (!SHAM_INCOMING.test(text)) {
    const status = /حوالة/.test(text) ? "manual_review" : "ignored";
    return finish(status, 200, {
      status,
      reason: "not_sham_incoming_format"
    });
  }
  const best = findAmounts(text)[0];
  if (!best) {
    return finish("ignored", 200, {
      status: "ignored",
      reason: "currency_labeled_amount_not_found"
    });
  }
  const { amount: paidAmount, currency } = best;
  log.parsed_amount = paidAmount;
  log.parsed_currency = currency;
  const notificationAt = new Date();
  // The time is part of the replay hash, so equal amounts at different times are different payments.
  const matchText = notificationTime ? `${rawText}\n@${notificationTime}` : rawText;
  log.raw_text = matchText;
  // The accepted format carries no provider ID: the unique fractional amount (e.g. 5.05) is the match key.
  if (paidAmount === Math.trunc(paidAmount)) {
    return finish("manual_review", 200, {
      status: "manual_review",
      reason: "whole_amount_without_transaction_id"
    });
  }
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(matchText));
  const hashHex = Array.from(new Uint8Array(digest)).map((b)=>b.toString(16).padStart(2, "0")).join("");
  const generatedTransactionId = "AUTO-SHAM-" + notificationAt.getTime() + "-" + hashHex.slice(0, 20);
  log.provider_transaction_id = generatedTransactionId;
  if (!admin) return finish("error", 500, {
    error: "Server misconfigured"
  }, "server_misconfigured");
  const { data, error } = await admin.rpc("sham_auto_match_and_approve_v2", {
    p_paid_amount: paidAmount,
    p_currency: currency,
    p_reference_code: null,
    p_raw_notification: matchText,
    p_sender_name: null,
    p_notification_at: notificationAt.toISOString(),
    p_generated_transaction_id: generatedTransactionId
  });
  if (error) {
    console.error("sham_auto_match_and_approve failed", error.message, error.code);
    if (error.code === "23514") {
      return finish("manual_review", 200, {
        status: "manual_review",
        reason: "provider_transaction_id_required"
      });
    }
    return finish("error", 500, {
      status: "error",
      error: "Matching failed"
    }, `rpc_error:${error.code ?? "unknown"}`);
  }
  const outcome = data;
  if (outcome?.request_id) log.request_id = outcome.request_id;
  if (outcome?.matched === true) return finish("credited", 200, {
    status: "credited",
    result: outcome
  }, "matched");
  if (outcome?.reason === "above_auto_limit" || outcome?.reason === "below_auto_minimum" || outcome?.reason === "ambiguous_exact_amount_match" || outcome?.reason === "missing_syp_usd_rate" || String(outcome?.reason ?? "").startsWith("manual_review")) {
    return finish("manual_review", 200, {
      status: "manual_review",
      result: outcome
    }, outcome?.reason);
  }
  if (outcome?.reason === "replay" || outcome?.reason === "provider_transaction_replay") {
    return finish("duplicate", 200, {
      status: "duplicate",
      result: outcome
    }, outcome?.reason);
  }
  return finish("ignored", 200, {
    status: "ignored",
    result: outcome ?? {
      reason: "no_matching_open_request"
    }
  }, outcome?.reason ?? "no_matching_open_request");
});

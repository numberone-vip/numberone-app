import "jsr:@supabase/functions-js/edge-runtime.d.ts";
// Number One: Arabic admin alerts for Telegram.
// Callers: Postgres triggers (via private.dispatch_telegram_alert) and pg_cron jobs.
// Rate limiting lives in the database (per-event cooldown + global cap); this function only formats and delivers.
const TELEGRAM_API = "https://api.telegram.org";
const TELEGRAM_MAX = 3900;
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "content-type,x-webhook-secret",
  "Access-Control-Allow-Methods": "POST,OPTIONS"
};
// Diagnostics, not errors. Must match the list in private.notify_admin_telegram_on_app_error_log().
const IGNORED_CATEGORIES = new Set([
  "PUSH_REG_OK",
  "SELF_HEAL",
  "INBOUND_BOOT",
  "INBOUND_SIP",
  "INBOUND_NET"
]);
const CATEGORY_LABELS = {
  FATAL_CRASH: "انهيار التطبيق",
  PUSH_REG_ERR: "فشل تسجيل الإشعارات",
  INBOUND_SVC: "خدمة المكالمات الواردة",
  INBOUND_INVITE: "دعوة مكالمة واردة",
  INBOUND_RING: "رنين المكالمة الواردة",
  INBOUND_ANSWER: "الرد على المكالمة الواردة",
  OUTBOUND_SIP_FAIL: "فشل مكالمة صادرة",
  CALL_REDIRECT: "تحويل المكالمة",
  BITCALL_ORDER: "طلب Bitcall",
  BITCALL_URGENT: "طلب Bitcall عاجل"
};
const PROVIDER_NAMES = {
  telnyx: "Telnyx",
  fivesim: "5sim",
  "5sim": "5sim",
  bitcall: "Bitcall"
};
function json(status, body) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
}
function safeEqual(a, b) {
  const x = new TextEncoder().encode(a);
  const y = new TextEncoder().encode(b);
  if (x.length !== y.length) return false;
  let diff = 0;
  for(let i = 0; i < x.length; i++)diff |= x[i] ^ y[i];
  return diff === 0;
}
// ---------- privacy: customer phone numbers never reach Telegram ----------
// Only phone-shaped values are masked: an international number (+963..., or 00963...) or a local
// mobile number written as 0 followed by nine digits. Other long numbers, such as provider order IDs,
// are left visible because the admin needs them to act on an alert.
const PHONE_INTERNATIONAL = /(?:\+|00)\d{9,15}\b/g;
const PHONE_LOCAL = /\b0\d{9}\b/g;
const PHONE_FORMATTED = /\+\d[\d\s().-]{7,}\d/g;
const MASK = "[رقم مخفي]";
function maskPhones(text) {
  return text.replace(PHONE_FORMATTED, MASK).replace(PHONE_INTERNATIONAL, MASK).replace(PHONE_LOCAL, MASK);
}
// Keeps only the dialing prefix and the last two digits: +963991234567 -> +9639•••••67
function maskNumber(value) {
  const digits = String(value ?? "").replace(/\D/g, "");
  if (digits.length < 7) return digits ? "••••" : "غير متوفر";
  return "+" + digits.slice(0, 4) + "•".repeat(digits.length - 6) + digits.slice(-2);
}
function clean(value, max = 600) {
  if (value === null || value === undefined) return "غير متوفر";
  const text = maskPhones(String(value).trim());
  if (!text) return "غير متوفر";
  return text.length > max ? text.slice(0, max) + "…" : text;
}
function damascusTime(value) {
  const d = value ? new Date(String(value)) : new Date();
  const date = Number.isNaN(d.getTime()) ? new Date() : d;
  const parts = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Damascus",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false
  }).formatToParts(date);
  const p = (t)=>parts.find((x)=>x.type === t)?.value ?? "";
  return `${p("year")}-${p("month")}-${p("day")} ${p("hour")}:${p("minute")} (دمشق)`;
}
function usdt(value, unit = "USDT") {
  const n = Number(value);
  return Number.isFinite(n) ? `${n.toFixed(2)} ${unit}` : "غير متوفر";
}
function providerName(raw) {
  const key = String(raw ?? "").trim().toLowerCase();
  return PROVIDER_NAMES[key] ?? (String(raw ?? "").trim() || "غير معروف");
}
const LINE = "━━━━━━━━━━━━━━━";
// ---------- message builders (plain text: no parse_mode, so no injection or escaping problems) ----------
function appErrorMessage(record) {
  const category = String(record?.category ?? "UNKNOWN").trim();
  if (IGNORED_CATEGORIES.has(category)) return null;
  const label = CATEGORY_LABELS[category];
  const critical = category === "FATAL_CRASH";
  return [
    critical ? "🚨 انهيار في التطبيق" : "⚠️ خطأ جديد في الصندوق الأسود",
    LINE,
    `🏷️ الفئة: ${category}${label ? ` (${label})` : ""}`,
    `❗ الخطأ: ${clean(record?.error_title, 250)}`,
    `📝 التفاصيل: ${clean(record?.error_detail, 1200)}`,
    `👤 المستخدم: ${clean(record?.user_email, 120)}`,
    `📱 الإصدار: ${clean(record?.app_version, 40)}`,
    `🕒 الوقت: ${damascusTime(record?.created_at)}`
  ].join("\n");
}
function providerHealthMessage(p) {
  const status = String(p?.status ?? "").toLowerCase();
  const previous = p?.previous_status ? String(p.previous_status).toLowerCase() : "";
  const name = providerName(p?.provider);
  const statusAr = {
    up: "تعمل بشكل طبيعي ✅",
    down: "متوقفة 🔴",
    degraded: "بطيئة أو غير مستقرة 🟠"
  };
  const recovered = status === "up" && previous !== "" && previous !== "up";
  const title = recovered ? `🟢 عاد المزوّد ${name} للعمل` : status === "down" ? `🔴 تعطّل المزوّد ${name}` : `🟠 مشكلة في المزوّد ${name}`;
  const lines = [
    title,
    LINE,
    `🏢 المزوّد: ${name}`,
    `📡 الحالة: ${statusAr[status] ?? clean(p?.status, 40)}`
  ];
  if (previous) lines.push(`↩️ الحالة السابقة: ${statusAr[previous] ?? clean(previous, 40)}`);
  if (p?.latency_ms !== null && p?.latency_ms !== undefined) lines.push(`⏱️ زمن الاستجابة: ${Number(p.latency_ms)} مللي ثانية`);
  if (!recovered && p?.error) lines.push(`🧾 السبب: ${clean(p.error, 400)}`);
  lines.push(`🕒 الوقت: ${damascusTime(p?.changed_at ?? p?.checked_at)}`);
  return lines.join("\n");
}
function providerBalanceMessage(p) {
  const name = providerName(p?.provider);
  const currency = String(p?.currency ?? "USD");
  const threshold = Number(p?.threshold ?? 10);
  const balance = Number(p?.balance);
  const critical = Number.isFinite(balance) && balance < threshold / 2;
  return [
    `${critical ? "🚨" : "💸"} رصيد المزوّد ${name} منخفض`,
    LINE,
    `🏢 المزوّد: ${name}`,
    `💰 الرصيد الحالي: ${usdt(balance, currency)}`,
    `🎯 حدّ التنبيه: ${usdt(threshold, currency)}`,
    `➕ الإجراء: اشحن حساب المزوّد قبل نفاد الرصيد حتى لا تتوقف الخدمة.`,
    `🔁 لن يتكرر هذا التنبيه قبل ${Number(p?.cooldown_hours ?? 12)} ساعة.`,
    `🕒 الوقت: ${damascusTime(p?.alert_at)}`
  ].join("\n");
}
// The database already builds the Arabic text for Bitcall orders; only the free-text reason line is masked.
function bitcallOrderMessage(p) {
  const raw = typeof p?.text === "string" ? p.text : "";
  if (!raw) {
    const r = p?.record ?? {};
    return [
      p?.urgent ? "🚨 طلب Bitcall يحتاج انتباهاً" : "📦 تحديث طلب Bitcall",
      LINE,
      `📦 رقم الطلب: ${clean(r.id, 80)}`,
      `🧩 الحالة: ${clean(r.status, 40)}`,
      `💰 المبلغ: ${usdt(r.amount)}`
    ].join("\n");
  }
  return raw.split("\n").map((line)=>line.startsWith("السبب:") ? "السبب: " + clean(line.slice(6), 300) : line).join("\n");
}
function bitcallZeroPriceMessage(p) {
  return [
    "🚨 مكالمة Bitcall بسعر صفر",
    LINE,
    "🏢 المزوّد: Bitcall",
    `🆔 مرجع المكالمة: ${clean(p?.call_ref, 80)}`,
    `🌍 الوجهة: ${maskNumber(p?.destination)}`,
    `💱 سعر الدقيقة: ${usdt(p?.rate_per_min)}`,
    `🏭 تكلفة المزوّد: ${usdt(p?.provider_cost)}`,
    `⏳ المدة المحاسَبة: ${Number(p?.billable_seconds ?? 0)} ثانية`,
    `💰 المبلغ المحاسَب: ${usdt(p?.billed_usdt)}`,
    "🔧 الإجراء: راجع تسعير هذه الوجهة، فالمكالمة اكتملت دون خصم من العميل.",
    `🕒 الوقت: ${damascusTime(p?.created_at)}`
  ].join("\n");
}
// The database builds the text for Telnyx renewal alerts and already masks customer numbers.
// This function only forwards it, truncated to Telegram's limit.
function telnyxRenewalAlertMessage(p) {
  const text = typeof p?.text === "string" ? p.text.trim() : "";
  return text ? text.slice(0, TELEGRAM_MAX) : null;
}
function buildMessage(payload) {
  switch(payload?.type){
    case "APP_ERROR":
      return {
        text: appErrorMessage(payload?.record ?? {}),
        reason: "category_ignored"
      };
    case "INSERT":
      if (payload?.schema === "public" && payload?.table === "app_error_logs") {
        return {
          text: appErrorMessage(payload?.record ?? {}),
          reason: "category_ignored"
        };
      }
      return {
        text: null,
        reason: "wrong_event"
      };
    case "PROVIDER_HEALTH":
      return {
        text: providerHealthMessage(payload)
      };
    case "PROVIDER_BALANCE":
      return {
        text: providerBalanceMessage(payload)
      };
    case "BITCALL_ORDER":
    case "BITCALL_URGENT":
      return {
        text: bitcallOrderMessage(payload)
      };
    case "BITCALL_ZERO_PRICE":
      return {
        text: bitcallZeroPriceMessage(payload)
      };
    case "TELNYX_RENEWAL_ALERT":
      return {
        text: telnyxRenewalAlertMessage(payload),
        reason: "empty_text"
      };
    case "TEST":
      return {
        text: `✅ اختبار الاتصال\n${LINE}\nبوت تنبيهات Number One يعمل بشكل سليم.\n🕒 ${damascusTime()}`
      };
    default:
      return {
        text: null,
        reason: "unknown_type"
      };
  }
}
// Fallback: accept the secret stored in Vault (the one the database triggers send).
async function matchesVaultSecret(secret) {
  const url = Deno.env.get("SUPABASE_URL");
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !key) return false;
  try {
    const res = await fetch(`${url}/rest/v1/rpc/verify_telegram_webhook_secret`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        apikey: key,
        Authorization: `Bearer ${key}`
      },
      body: JSON.stringify({
        p_secret: secret
      }),
      signal: AbortSignal.timeout(5000)
    });
    return res.ok && await res.json() === true;
  } catch (error) {
    console.error("Vault secret check failed", String(error));
    return false;
  }
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: corsHeaders
  });
  if (req.method !== "POST") return json(405, {
    error: "method_not_allowed"
  });
  const expectedSecret = Deno.env.get("TELEGRAM_WEBHOOK_SECRET") ?? "";
  const suppliedSecret = req.headers.get("x-webhook-secret") ?? "";
  const matchesEnv = expectedSecret !== "" && safeEqual(expectedSecret, suppliedSecret);
  if (!suppliedSecret || !matchesEnv && !await matchesVaultSecret(suppliedSecret)) {
    return json(401, {
      error: "unauthorized"
    });
  }
  const botToken = Deno.env.get("TELEGRAM_BOT_TOKEN");
  const chatId = Deno.env.get("TELEGRAM_ADMIN_CHAT_ID");
  if (!botToken || !chatId) {
    console.error("Telegram secrets are not configured");
    return json(500, {
      error: "telegram_not_configured"
    });
  }
  let payload;
  try {
    payload = await req.json();
  } catch  {
    return json(400, {
      error: "invalid_json"
    });
  }
  const built = buildMessage(payload);
  if (!built.text) return json(200, {
    ignored: true,
    reason: built.reason ?? "nothing_to_send"
  });
  const text = built.text.slice(0, TELEGRAM_MAX);
  try {
    const response = await fetch(`${TELEGRAM_API}/bot${botToken}/sendMessage`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json"
      },
      body: JSON.stringify({
        chat_id: chatId,
        text,
        disable_web_page_preview: true
      }),
      signal: AbortSignal.timeout(10000)
    });
    if (!response.ok) {
      console.error("Telegram delivery failed", {
        status: response.status
      });
      return json(502, {
        error: "telegram_delivery_failed",
        status: response.status
      });
    }
    return json(200, {
      success: true,
      type: payload?.type
    });
  } catch (error) {
    console.error("Telegram request failed", String(error));
    return json(502, {
      error: "telegram_request_failed"
    });
  }
});

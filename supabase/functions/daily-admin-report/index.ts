import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const FIVESIM_API_KEY = Deno.env.get("FIVESIM_API_KEY") ?? "";
const PROXY_SELLER_API_KEY = Deno.env.get("PROXY_SELLER_API_KEY") ?? "";
const JAP_API_KEY = Deno.env.get("JAP_API_KEY") ?? "";
const TELEGRAM_BOT_TOKEN = Deno.env.get("TELEGRAM_BOT_TOKEN") ?? "";
const TELEGRAM_ADMIN_CHAT_ID = Deno.env.get("TELEGRAM_ADMIN_CHAT_ID") ?? Deno.env.get("ADMIN_CHAT_ID") ?? "";
// 5SIM profile has no currency field; accounts are in USD unless pinned otherwise.
const FIVESIM_CURRENCY = (Deno.env.get("FIVESIM_BALANCE_CURRENCY") ?? "USD").toUpperCase();
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
function formatMoney(amount, currency) {
  if (currency === "USD") return "$" + amount.toFixed(2) + " USD";
  if (currency === "RUB") return amount.toFixed(2) + " ₽ RUB";
  return amount.toFixed(2) + " " + currency;
}
async function getBalance(url, key, defaultCurrency) {
  if (!key) return "غير متاح (مفتاح API غير مضبوط)";
  try {
    const response = await fetch(url, {
      headers: {
        Authorization: "Bearer " + key,
        Accept: "application/json"
      },
      signal: AbortSignal.timeout(15000)
    });
    const payload = await response.json().catch(()=>({}));
    if (!response.ok) return "تعذر القراءة (HTTP " + response.status + ")";
    const amount = Number(payload?.data?.balance ?? payload?.balance);
    if (!Number.isFinite(amount)) return "تعذر قراءة الرصيد";
    const currency = String(payload?.data?.currency ?? payload?.currency ?? defaultCurrency).toUpperCase();
    return formatMoney(amount, currency);
  } catch (e) {
    return "تعذر القراءة (" + String(e instanceof Error ? e.message : e).slice(0, 60) + ")";
  }
}
async function getProxySellerBalance(key) {
  if (!key) return "غير متاح (مفتاح API غير مضبوط)";
  const base = "https://proxy-seller.com/personal/api/v2/" + encodeURIComponent(key);
  const urls = [
    base + "/balance/get",
    base + "/balance"
  ];
  for (const url of urls){
    try {
      const response = await fetch(url, {
        headers: {
          Accept: "application/json"
        },
        signal: AbortSignal.timeout(15000)
      });
      if (!response.ok) continue;
      const payload = await response.json().catch(()=>({}));
      const amount = Number(payload?.data?.summ ?? payload?.summ ?? payload?.data?.balance ?? payload?.balance);
      if (Number.isFinite(amount)) return formatMoney(amount, "USD");
    } catch  {
    // try the next endpoint
    }
  }
  return "تعذر قراءة الرصيد";
}
async function getJapBalance(key) {
  if (!key) return "غير متاح (مفتاح API غير مضبوط)";
  try {
    const response = await fetch("https://justanotherpanel.com/api/v2", {
      method: "POST",
      body: new URLSearchParams({
        key,
        action: "balance"
      }),
      signal: AbortSignal.timeout(15000)
    });
    const payload = await response.json().catch(()=>({}));
    if (!response.ok) return "تعذر القراءة (HTTP " + response.status + ")";
    const amount = Number(payload?.balance);
    if (!Number.isFinite(amount)) return "تعذر قراءة الرصيد";
    return formatMoney(amount, String(payload?.currency ?? "USD").toUpperCase());
  } catch (e) {
    return "تعذر القراءة (" + String(e instanceof Error ? e.message : e).slice(0, 60) + ")";
  }
}
async function telegram(text) {
  if (!TELEGRAM_BOT_TOKEN || !TELEGRAM_ADMIN_CHAT_ID) throw new Error("Telegram bot credentials are not configured");
  const response = await fetch("https://api.telegram.org/bot" + TELEGRAM_BOT_TOKEN + "/sendMessage", {
    method: "POST",
    headers: {
      "Content-Type": "application/json"
    },
    body: JSON.stringify({
      chat_id: TELEGRAM_ADMIN_CHAT_ID,
      text,
      disable_web_page_preview: true
    }),
    signal: AbortSignal.timeout(15000)
  });
  const result = await response.json().catch(()=>({}));
  if (!response.ok || result?.ok !== true) throw new Error("Telegram API rejected the report: " + String(result?.description ?? response.status));
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json({
    ok: false,
    error: "POST required"
  }, 405);
  if (!SUPABASE_URL || !SERVICE_ROLE_KEY) return json({
    ok: false,
    error: "Supabase service configuration missing"
  }, 500);
  const admin = createClient(SUPABASE_URL, SERVICE_ROLE_KEY, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const { data: authorized, error: authError } = await admin.rpc("verify_provider_balance_cron_secret", {
    p_candidate: req.headers.get("x-cron-secret") ?? ""
  });
  if (authError || authorized !== true) return json({
    ok: false,
    error: "Unauthorized"
  }, 401);
  const { data: report, error } = await admin.rpc("telegram_admin_daily_report");
  if (error) return json({
    ok: false,
    error: "Could not build daily report: " + error.message
  }, 500);
  const [telnyxBalance, fivesimBalance, proxySellerBalance, japBalance] = await Promise.all([
    getBalance("https://api.telnyx.com/v2/balance", TELNYX_API_KEY, "USD"),
    getBalance("https://5sim.net/v1/user/profile", FIVESIM_API_KEY, FIVESIM_CURRENCY),
    getProxySellerBalance(PROXY_SELLER_API_KEY),
    getJapBalance(JAP_API_KEY)
  ]);
  const date = new Intl.DateTimeFormat("ar-SY", {
    timeZone: "Asia/Damascus",
    dateStyle: "full"
  }).format(new Date());
  const message = [
    "📊 التقرير اليومي — Number One",
    "━━━━━━━━━━━━━━━━━━",
    "📅 " + date + " (دمشق UTC+3)",
    "",
    "💰 الإيداعات المقبولة:",
    "• الإجمالي: " + Number(report?.total_accepted_deposits ?? 0).toFixed(2) + " USDT",
    "• شام كاش: " + Number(report?.sham_cash_deposits_usdt ?? 0).toFixed(2) + " USDT",
    "• USDT: " + Number(report?.usdt_deposits ?? 0).toFixed(2) + " USDT",
    "",
    "📱 الأرقام المشتراة اليوم:",
    "• شهرية (Telnyx): " + String(report?.monthly_numbers_purchased ?? 0),
    "• مؤقتة (5SIM): " + String(report?.temporary_numbers_purchased ?? 0),
    "• صافي الربح المسجل: " + Number(report?.net_profit ?? 0).toFixed(4) + " USDT",
    "",
    "👥 المستخدمون الجدد: " + String(report?.new_users ?? 0),
    "",
    "🏦 أرصدة المزوّدين:",
    "• Telnyx: " + telnyxBalance,
    "• 5SIM: " + fivesimBalance,
    "• Proxy-Seller: " + proxySellerBalance,
    "• JAP (SMM): " + japBalance
  ].join("\n");
  await telegram(message);
  return json({
    ok: true,
    sent: true,
    report,
    provider_balances: {
      telnyx: telnyxBalance,
      fivesim: fivesimBalance,
      proxy_seller: proxySellerBalance,
      jap: japBalance
    }
  });
});

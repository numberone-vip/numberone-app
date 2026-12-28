import "jsr:@supabase/functions-js/edge-runtime.d.ts";
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "https://rlxcsnposxvsyhwtmgbz.supabase.co";
const MENU_KEYBOARD = {
  keyboard: [
    [
      {
        text: "💰 أرصدة المزوّدين"
      },
      {
        text: "📊 إحصائيات اليوم"
      }
    ],
    [
      {
        text: "👥 المستخدمون والرصيد"
      },
      {
        text: "🚨 آخر الأخطاء"
      }
    ],
    [
      {
        text: "⏳ الطلبات المعلّقة"
      },
      {
        text: "🔄 مزامنة البروكسي"
      }
    ]
  ],
  resize_keyboard: true,
  is_persistent: true
};
const BUTTON_COMMANDS = {
  "💰 أرصدة المزوّدين": "/balances",
  "📊 إحصائيات اليوم": "/today",
  "👥 المستخدمون والرصيد": "/users",
  "🚨 آخر الأخطاء": "/errors",
  "⏳ الطلبات المعلّقة": "/pending",
  "🔄 مزامنة البروكسي": "/proxysync"
};
function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8"
    }
  });
}
function clean(value, max = 500) {
  const s = String(value ?? "").replace(/[\u0000-\u001F\u007F]/g, " ").trim();
  return s.length > max ? s.slice(0, max) + "…" : s;
}
function supabaseHeaders() {
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!serviceRoleKey) {
    throw new Error("SUPABASE_SERVICE_ROLE_KEY is missing from Edge Function secrets");
  }
  return {
    apikey: serviceRoleKey,
    Authorization: `Bearer ${serviceRoleKey}`,
    "Content-Type": "application/json",
    Accept: "application/json"
  };
}
async function rpc(name, args = {}) {
  const response = await fetch(`${SUPABASE_URL.replace(/\/$/, "")}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: supabaseHeaders(),
    body: JSON.stringify(args),
    signal: AbortSignal.timeout(12000)
  });
  const bodyText = await response.text();
  let body;
  try {
    body = bodyText ? JSON.parse(bodyText) : null;
  } catch  {
    body = bodyText;
  }
  if (!response.ok) {
    const message = typeof body === "object" && body !== null ? body.message ?? body.details ?? body.hint ?? body.error ?? `HTTP ${response.status}` : `HTTP ${response.status}`;
    throw new Error(clean(message, 350));
  }
  return body;
}
async function telegram(method, payload) {
  const token = Deno.env.get("TELEGRAM_BOT_TOKEN") ?? "";
  if (!token) throw new Error("Telegram bot token is not configured");
  const response = await fetch(`https://api.telegram.org/bot${token}/${method}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json"
    },
    body: JSON.stringify(payload),
    signal: AbortSignal.timeout(12000)
  });
  const result = await response.json().catch(()=>({}));
  if (!response.ok || result?.ok !== true) {
    throw new Error(clean(result?.description ?? `Telegram API HTTP ${response.status}`, 250));
  }
  return result.result;
}
function isAdminChat(chatId, senderId, expected) {
  return String(chatId ?? "") === expected && String(senderId ?? "") === expected;
}
function formatAmount(value) {
  const n = Number(value);
  return Number.isFinite(n) ? new Intl.NumberFormat("en-US", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 8
  }).format(n) : "0.00";
}
function damascusDate() {
  return new Intl.DateTimeFormat("ar-SY", {
    timeZone: "Asia/Damascus",
    dateStyle: "full",
    timeStyle: "short",
    hour12: true
  }).format(new Date());
}
async function deterministicRequestId(updateId) {
  const input = new TextEncoder().encode(`number-one-telegram-admin-add:${updateId}`);
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", input));
  const b = Array.from(digest.slice(0, 16), (x)=>x.toString(16).padStart(2, "0")).join("").split("");
  b[12] = "5";
  b[16] = (parseInt(b[16], 16) & 3 | 8).toString(16);
  const h = b.join("");
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}
async function sendMessage(chatId, text, replyMarkup) {
  await telegram("sendMessage", {
    chat_id: chatId,
    text,
    disable_web_page_preview: true,
    ...replyMarkup ? {
      reply_markup: replyMarkup
    } : {}
  });
}
async function sendDocument(chatId, filename, content) {
  const token = Deno.env.get("TELEGRAM_BOT_TOKEN") ?? "";
  if (!token) throw new Error("Telegram bot token is not configured");
  const form = new FormData();
  form.append("chat_id", chatId);
  form.append("document", new Blob([
    content
  ], {
    type: "text/csv;charset=utf-8"
  }), filename);
  const response = await fetch(`https://api.telegram.org/bot${token}/sendDocument`, {
    method: "POST",
    body: form,
    signal: AbortSignal.timeout(30000)
  });
  const result = await response.json().catch(()=>({}));
  if (!response.ok || result?.ok !== true) throw new Error(clean(result?.description ?? `Telegram sendDocument HTTP ${response.status}`, 250));
}
// ---------- live provider balances: retry + smart fallback ----------
class NonRetryable extends Error {
}
const RETRY_DELAY_MS = 500;
const MAX_RETRIES = 2; // up to 3 attempts in total per URL
async function fetchOnce(url, headers) {
  const res = await fetch(url, {
    headers: {
      Accept: "application/json",
      ...headers
    },
    signal: AbortSignal.timeout(10000)
  });
  const payload = await res.json().catch(()=>null);
  return {
    status: res.status,
    payload
  };
}
// Retries network errors, timeouts, 429 and 5xx. Never retries other 4xx (auth/bad request).
async function fetchWithRetry(url, headers) {
  let lastErr = new Error("no attempt made");
  for(let i = 0; i <= MAX_RETRIES; i++){
    if (i > 0) await new Promise((r)=>setTimeout(r, RETRY_DELAY_MS));
    try {
      const r = await fetchOnce(url, headers);
      if (r.status >= 200 && r.status < 300) return r;
      if (r.status !== 429 && r.status < 500) throw new NonRetryable("HTTP " + r.status);
      lastErr = new Error("HTTP " + r.status);
    } catch (e) {
      if (e instanceof NonRetryable) throw e;
      lastErr = e;
    }
  }
  throw lastErr;
}
// Tries each attempt in order; the first one that yields a valid number wins.
async function fetchWithFallback(attempts, defaultCurrency = "USD") {
  const errors = [];
  for(let idx = 0; idx < attempts.length; idx++){
    const a = attempts[idx];
    try {
      const r = await fetchWithRetry(a.url, a.headers ?? {});
      const raw = a.pick(r.payload);
      if (raw === undefined || raw === null || String(raw).trim() === "") throw new Error("empty balance");
      const value = Number(raw);
      if (!Number.isFinite(value)) throw new Error("invalid balance");
      return {
        value,
        label: a.label,
        fallbackUsed: idx > 0,
        currency: a.currency ? a.currency(r.payload) : defaultCurrency
      };
    } catch (e) {
      errors.push(a.label + ": " + (e instanceof Error ? e.message : String(e)));
    }
  }
  throw new Error(errors.join(" | ").slice(0, 300));
}
async function providerBalanceLine(name, fn) {
  try {
    const r = await fn();
    const note = r.fallbackUsed ? " ⚠️ مسار احتياطي" : "";
    return `• ${name}: ${formatAmount(r.value)} ${clean(r.currency, 8)}${note}`;
  } catch (e) {
    return `• ${name}: ⚠️ تعذّر الجلب (${clean(e instanceof Error ? e.message : e, 160)})`;
  }
}
async function handleBalances(chatId) {
  const telnyxKey = Deno.env.get("TELNYX_API_KEY") ?? "";
  const fivesimKey = Deno.env.get("FIVESIM_API_KEY") ?? "";
  const proxyKey = Deno.env.get("PROXY_SELLER_API_KEY") ?? "";
  const japKey = Deno.env.get("JAP_API_KEY") || Deno.env.get("SMM_API_KEY") || "";
  const fivesimCurrency = (Deno.env.get("FIVESIM_BALANCE_CURRENCY") ?? "USD").toUpperCase();
  const lines = await Promise.all([
    providerBalanceLine("Telnyx", ()=>{
      if (!telnyxKey) throw new Error("المفتاح غير مضبوط");
      return fetchWithFallback([
        {
          label: "Telnyx /v2/balance",
          url: "https://api.telnyx.com/v2/balance",
          headers: {
            Authorization: `Bearer ${telnyxKey}`
          },
          pick: (p)=>p?.data?.available_credit ?? p?.data?.balance,
          currency: (p)=>String(p?.data?.currency ?? "USD").toUpperCase()
        }
      ], "USD");
    }),
    providerBalanceLine("5sim", ()=>{
      if (!fivesimKey) throw new Error("المفتاح غير مضبوط");
      return fetchWithFallback([
        {
          label: "5SIM /v1/user/profile",
          url: "https://5sim.net/v1/user/profile",
          headers: {
            Authorization: `Bearer ${fivesimKey}`
          },
          pick: (p)=>p?.balance,
          currency: ()=>fivesimCurrency
        }
      ], fivesimCurrency);
    }),
    providerBalanceLine("Proxy-Seller", ()=>{
      if (!proxyKey) throw new Error("المفتاح غير مضبوط");
      const base = `https://proxy-seller.com/personal/api/v2/${encodeURIComponent(proxyKey)}`;
      return fetchWithFallback([
        {
          label: "Proxy-Seller /balance/get",
          url: `${base}/balance/get`,
          pick: (p)=>p?.data?.summ ?? p?.summ
        },
        {
          label: "Proxy-Seller /balance",
          url: `${base}/balance`,
          pick: (p)=>p?.data?.balance ?? p?.balance
        }
      ], "USD");
    }),
    providerBalanceLine("JAP (SMM)", async ()=>{
      if (!japKey) throw new Error("المفتاح غير مضبوط");
      const res = await fetch("https://justanotherpanel.com/api/v2", {
        method: "POST",
        body: new URLSearchParams({
          key: japKey,
          action: "balance",
          signal: AbortSignal.timeout(15000),
        }),
        signal: AbortSignal.timeout(12000)
      });
      const p = await res.json().catch(()=>null);
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const value = Number(p?.balance);
      if (!Number.isFinite(value)) throw new Error(clean(p?.error ?? "invalid balance", 120));
      return {
        value,
        label: "JAP /balance",
        fallbackUsed: false,
        currency: String(p?.currency ?? "USD").toUpperCase()
      };
    })
  ]);
  await sendMessage(chatId, [
    "💰 أرصدة المزوّدين (لحظية)",
    "━━━━━━━━━━━━━━━",
    ...lines
  ].join("\n"), MENU_KEYBOARD);
}
async function handleTodayStats(chatId) {
  const s = await rpc("telegram_admin_bot_stats_today");
  const text = [
    "📊 إحصائيات اليوم",
    "━━━━━━━━━━━━━━━",
    `📅 ${damascusDate()}`,
    `💵 المبيعات: ${formatAmount(s?.sales_usdt)} USDT`,
    `✅ الطلبات الناجحة: ${clean(s?.successful_orders ?? 0, 20)}`,
    `📈 الأرباح: ${formatAmount(s?.profit_usdt)} USDT`,
    "",
    `📡 Telnyx: ${clean(s?.telnyx?.orders ?? 0, 10)} طلب → ${formatAmount(s?.telnyx?.sales_usdt)} USDT`,
    `🌐 بروكسي: ${clean(s?.proxies?.orders ?? 0, 10)} طلب → ${formatAmount(s?.proxies?.sales_usdt)} USDT`,
    "",
    `ℹ️ ${clean(s?.note, 200)}`
  ].join("\n");
  await sendMessage(chatId, text, MENU_KEYBOARD);
}
async function handleUsers(chatId) {
  const u = await rpc("telegram_admin_users_summary");
  const text = [
    "👥 المستخدمون والرصيد",
    "━━━━━━━━━━━━━━━",
    `👤 إجمالي المستخدمين: ${clean(u?.total ?? 0, 20)}`,
    `🆕 جدد اليوم: ${clean(u?.new_today ?? 0, 20)}`,
    `💰 مجموع أرصدة المحافظ: ${formatAmount(u?.wallets_total_usdt)} USDT`
  ].join("\n");
  await sendMessage(chatId, text, MENU_KEYBOARD);
}
async function handleErrors(chatId) {
  const rows = await rpc("telegram_admin_recent_errors", {
    p_limit: 5
  });
  if (!Array.isArray(rows) || rows.length === 0) {
    await sendMessage(chatId, "✅ لا توجد أخطاء مسجلة.", MENU_KEYBOARD);
    return;
  }
  const blocks = rows.map((r, i)=>[
      `${i + 1}. 🏷️ ${clean(r.category, 40)}`,
      `   ❗ ${clean(r.error_title, 200)}`,
      `   🕒 ${new Intl.DateTimeFormat("ar-SY", {
        timeZone: "Asia/Damascus",
        dateStyle: "short",
        timeStyle: "short"
      }).format(new Date(r.created_at))}`
    ].join("\n"));
  await sendMessage(chatId, [
    "🚨 آخر 5 أخطاء",
    "━━━━━━━━━━━━━━━",
    ...blocks
  ].join("\n\n"), MENU_KEYBOARD);
}
async function handlePending(chatId) {
  const p = await rpc("telegram_admin_pending_ops");
  const proxies = Array.isArray(p?.proxies) ? p.proxies : [];
  const telnyx = Array.isArray(p?.telnyx) ? p.telnyx : [];
  const lines = [
    "⏳ الطلبات المعلّقة",
    "━━━━━━━━━━━━━━━",
    `🌐 بروكسي: ${proxies.length}`,
    ...proxies.slice(0, 10).map((x)=>`   • ${clean(x.country, 40)} ${clean(x.type, 10)} ${clean(x.days, 5)} يوم — ${formatAmount(x.price)} USDT — ${clean(x.status, 20)}`),
    `📡 Telnyx: ${telnyx.length}`,
    ...telnyx.slice(0, 10).map((x)=>`   • ${clean(x.state, 20)} — ${formatAmount(x.amount)} USDT`),
    `💳 إيداعات بانتظار المراجعة: ${clean(p?.deposits ?? 0, 10)}`
  ];
  if (proxies.length === 0 && telnyx.length === 0) lines.push("\n✅ لا توجد طلبات معلّقة بروكسي أو Telnyx.");
  lines.push("\nلمراجعة الإيداعات استخدم /deposits");
  await sendMessage(chatId, lines.join("\n"), MENU_KEYBOARD);
}
async function handleProxySync(chatId) {
  const requestId = await rpc("telegram_admin_trigger_proxy_sync");
  await sendMessage(chatId, `🔄 بدأت مزامنة أسعار البروكسي في الخلفية (طلب #${clean(requestId, 20)}).\nستصلك النتيجة عند اكتمالها أو تفشل عبر بوت الأخطاء.`, MENU_KEYBOARD);
}
async function handleMaintenance(chatId, messageText) {
  const parts = messageText.trim().split(" ").filter(Boolean);
  const mode = (parts[1] ?? "").toLowerCase();
  if (mode !== "on" && mode !== "off") {
    await sendMessage(chatId, "الصيغة: /maintenance on [رسالة الصيانة] أو /maintenance off");
    return;
  }
  const enabled = mode === "on";
  const maintenanceMessage = parts.slice(2).join(" ") || "التطبيق تحت الصيانة حالياً. يرجى المحاولة لاحقاً.";
  const result = await rpc("telegram_admin_set_maintenance", {
    p_enabled: enabled,
    p_message: enabled ? maintenanceMessage : null
  });
  await sendMessage(chatId, enabled ? "🛠️ تم تفعيل وضع الصيانة فوراً.\nالرسالة: " + clean(result?.maintenance_message, 450) : "✅ تم إيقاف وضع الصيانة وإعادة فتح التطبيق.");
}
async function handleBackup(chatId) {
  const csv = await rpc("telegram_admin_backup_csv");
  if (typeof csv !== "string" || !csv.startsWith("user_id,email,wallet_balance_usdt,active_numbers")) {
    throw new Error("Backup generator returned an invalid CSV document");
  }
  const stamp = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Damascus"
  }).format(new Date());
  await sendDocument(chatId, `number-one-backup-${stamp}.csv`, "\uFEFF" + csv);
  await sendMessage(chatId, "✅ تم إنشاء نسخة CSV وإرسالها. تحتوي ملخص المستخدمين والأرصدة والأرقام النشطة.", MENU_KEYBOARD);
}
async function handleAdd(chatId, messageText, updateId) {
  const match = messageText.trim().match(/^\/add(?:@\w+)?\s+([0-9]+(?:\.[0-9]{1,8})?)\s+([^\s]+)$/i);
  if (!match) {
    await sendMessage(chatId, "صيغة الأمر غير صحيحة.\nاستخدم:\n/add 10.50 user@example.com");
    return;
  }
  const amount = Number(match[1]);
  const email = match[2].trim().toLowerCase();
  if (!Number.isFinite(amount) || amount <= 0 || amount > 1000000 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
    await sendMessage(chatId, "المبلغ أو البريد الإلكتروني غير صالح. لم يتم إجراء أي تعديل.");
    return;
  }
  const requestId = await deterministicRequestId(updateId);
  const result = await rpc("telegram_admin_add_wallet", {
    p_email: email,
    p_amount: amount,
    p_request_id: requestId
  });
  await sendMessage(chatId, [
    "✅ تمت إضافة الرصيد بنجاح",
    `👤 المستخدم: ${clean(email, 180)}`,
    `➕ المبلغ: ${formatAmount(result?.amount_added ?? amount)} USDT`,
    `💳 الرصيد الجديد: ${formatAmount(result?.balance_after)} USDT`,
    "🧾 تم تسجيل العملية في سجل المحفظة وسجل الإدارة."
  ].join("\n"));
}
async function handleDeposits(chatId) {
  const rows = await rpc("telegram_admin_list_pending_deposits");
  if (!Array.isArray(rows) || rows.length === 0) {
    await sendMessage(chatId, "لا توجد طلبات إيداع بانتظار المراجعة حالياً.");
    return;
  }
  await sendMessage(chatId, `📥 طلبات الإيداع المعلقة: ${rows.length} (عرض حتى 15 طلباً)`);
  for (const row of rows){
    const isSham = [
      "SHAM_CASH_USD",
      "SHAM_CASH_SYP"
    ].includes(String(row.payment_method));
    const canApprove = isSham ? Boolean(row.receipt_path || row.provider_transaction_id) : Boolean(row.transaction_hash && row.verified_amount !== null && row.verified_amount !== undefined);
    const lines = [
      "🧾 طلب إيداع",
      `🆔 ${clean(row.id, 50)}`,
      `👤 ${clean(row.email || "مستخدم غير معروف", 160)}`,
      `💳 الطريقة: ${clean(row.payment_method, 50)}`,
      `💵 المبلغ المدفوع: ${formatAmount(row.paid_amount ?? row.requested_amount)} ${clean(row.currency || row.network || "USDT", 20)}`,
      `📌 الحالة: ${clean(row.status, 40)}`,
      ...row.transaction_hash ? [
        `🔗 TX: ${clean(row.transaction_hash, 100)}`
      ] : [],
      ...row.verified_amount !== null && row.verified_amount !== undefined ? [
        `✔️ المبلغ المتحقق: ${formatAmount(row.verified_amount)} USDT`
      ] : [],
      ...!canApprove ? [
        "⚠️ لا يمكن القبول قبل اكتمال بيانات التحقق/الإيصال."
      ] : []
    ];
    const buttons = [];
    if (canApprove) buttons.push({
      text: "✅ قبول",
      callback_data: `dep:approve:${row.id}`
    });
    buttons.push({
      text: "❌ رفض",
      callback_data: `dep:reject:${row.id}`
    });
    await sendMessage(chatId, lines.join("\n"), {
      inline_keyboard: [
        buttons
      ]
    });
  }
}
async function handleCallback(query, expectedChat) {
  const message = query?.message;
  const chatId = String(message?.chat?.id ?? "");
  const senderId = query?.from?.id;
  if (!isAdminChat(chatId, senderId, expectedChat)) {
    await telegram("answerCallbackQuery", {
      callback_query_id: query.id,
      text: "غير مصرح لك باستخدام هذا الزر.",
      show_alert: true
    });
    return;
  }
  const match = String(query?.data ?? "").match(/^dep:(approve|reject):([0-9a-f-]{36})$/i);
  if (!match) {
    await telegram("answerCallbackQuery", {
      callback_query_id: query.id,
      text: "زر غير صالح أو منتهي.",
      show_alert: true
    });
    return;
  }
  const action = match[1].toLowerCase();
  const requestId = match[2];
  try {
    const result = await rpc("telegram_admin_resolve_deposit", {
      p_request_id: requestId,
      p_action: action
    });
    await telegram("answerCallbackQuery", {
      callback_query_id: query.id,
      text: action === "approve" ? "تم قبول طلب الإيداع." : "تم رفض طلب الإيداع."
    });
    try {
      await telegram("editMessageReplyMarkup", {
        chat_id: chatId,
        message_id: message.message_id,
        reply_markup: {
          inline_keyboard: []
        }
      });
    } catch (e) {
      console.warn("Could not remove processed deposit buttons", clean(e, 180));
    }
    await sendMessage(chatId, [
      action === "approve" ? "✅ تمت معالجة طلب الإيداع وقبوله." : "❌ تمت معالجة طلب الإيداع ورفضه.",
      `🆔 الطلب: ${requestId}`,
      `💳 الطريقة: ${clean(result?.payment_method, 50)}`
    ].join("\n"));
  } catch (error) {
    const messageText = clean(error instanceof Error ? error.message : error, 250);
    await telegram("answerCallbackQuery", {
      callback_query_id: query.id,
      text: messageText,
      show_alert: true
    });
  }
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json({
    ok: false,
    error: "POST required"
  }, 405);
  const expectedSecret = Deno.env.get("TELEGRAM_BOT_WEBHOOK_SECRET") ?? "";
  if (!expectedSecret) return json({
    ok: false,
    error: "TELEGRAM_BOT_WEBHOOK_SECRET is not configured"
  }, 500);
  const setupSecret = req.headers.get("x-bot-setup-secret") ?? "";
  if (setupSecret && setupSecret === expectedSecret) {
    let setupPayload = {};
    try {
      setupPayload = await req.json();
    } catch  {
      return json({
        ok: false,
        error: "Invalid JSON"
      }, 400);
    }
    try {
      if (setupPayload?.action === "register_webhook") {
        const baseUrl = SUPABASE_URL.endsWith("/") ? SUPABASE_URL.slice(0, -1) : SUPABASE_URL;
        const webhookUrl = baseUrl + "/functions/v1/telegram-admin-bot";
        await telegram("setWebhook", {
          url: webhookUrl,
          secret_token: expectedSecret,
          allowed_updates: [
            "message",
            "callback_query"
          ],
          drop_pending_updates: false
        });
        const info = await telegram("getWebhookInfo", {});
        return json({
          ok: true,
          webhook_registered: true,
          url: info?.url ?? webhookUrl,
          pending_update_count: info?.pending_update_count ?? 0
        });
      }
      if (setupPayload?.action === "webhook_info") {
        const info = await telegram("getWebhookInfo", {});
        return json({
          ok: true,
          url: info?.url ?? "",
          pending_update_count: info?.pending_update_count ?? 0
        });
      }
      return json({
        ok: false,
        error: "Unknown setup action"
      }, 400);
    } catch (error) {
      return json({
        ok: false,
        error: clean(error, 300)
      }, 502);
    }
  }
  const suppliedSecret = req.headers.get("x-telegram-bot-api-secret-token") ?? "";
  if (!suppliedSecret || suppliedSecret !== expectedSecret) return json({
    ok: false,
    error: "Unauthorized"
  }, 401);
  const adminChatId = Deno.env.get("TELEGRAM_ADMIN_CHAT_ID") ?? Deno.env.get("ADMIN_CHAT_ID") ?? "";
  if (!adminChatId) return json({
    ok: false,
    error: "Admin chat is not configured"
  }, 500);
  let update;
  try {
    const raw = await req.text();
    if (raw.length > 64_000) return json({
      ok: false,
      error: "Payload too large"
    }, 413);
    update = JSON.parse(raw);
  } catch  {
    return json({
      ok: false,
      error: "Invalid JSON"
    }, 400);
  }
  try {
    if (update?.callback_query) {
      await handleCallback(update.callback_query, adminChatId);
      return json({
        ok: true
      });
    }
    const message = update?.message;
    if (!message?.text) return json({
      ok: true,
      ignored: true
    });
    const chatId = String(message.chat?.id ?? "");
    const senderId = message.from?.id;
    if (!isAdminChat(chatId, senderId, adminChatId)) {
      return json({
        ok: true,
        ignored: true,
        reason: "not_admin"
      });
    }
    let text = String(message.text).trim();
    if (BUTTON_COMMANDS[text]) text = BUTTON_COMMANDS[text];
    if (/^\/balances(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handleBalances(chatId);
    } else if (/^\/today(?:@\w+)?(?:\s|$)/i.test(text) || /^\/stats(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handleTodayStats(chatId);
    } else if (/^\/users(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handleUsers(chatId);
    } else if (/^\/errors(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handleErrors(chatId);
    } else if (/^\/pending(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handlePending(chatId);
    } else if (/^\/proxysync(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handleProxySync(chatId);
    } else if (/^\/add(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handleAdd(chatId, text, Number(update.update_id ?? 0));
    } else if (/^\/deposits(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handleDeposits(chatId);
    } else if (/^\/maintenance(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handleMaintenance(chatId, text);
    } else if (/^\/backup(?:@\w+)?(?:\s|$)/i.test(text)) {
      await handleBackup(chatId);
    } else if (/^\/(start|help|menu)(?:@\w+)?(?:\s|$)/i.test(text)) {
      await sendMessage(chatId, [
        "🤖 Number One — بوت الإدارة",
        "اضغط أحد الأزرار أسفل الشاشة للاطلاع الفوري.",
        "",
        "/add <amount> <email> — إضافة رصيد USDT",
        "/deposits — طلبات الإيداع المعلقة وأزرار المراجعة",
        "/maintenance on [رسالة] / off — الصيانة",
        "/backup — نسخة CSV للمستخدمين والأرصدة"
      ].join("\n"), MENU_KEYBOARD);
    } else {
      await sendMessage(chatId, "أمر غير معروف. استخدم الأزرار أسفل الشاشة أو /help.", MENU_KEYBOARD);
    }
    return json({
      ok: true
    });
  } catch (error) {
    console.error("Telegram admin bot update failed", clean(error, 500));
    const failedChatId = String(update?.message?.chat?.id ?? "");
    const failedSenderId = update?.message?.from?.id;
    if (failedChatId && isAdminChat(failedChatId, failedSenderId, adminChatId)) {
      try {
        await sendMessage(failedChatId, "⚠️ تعذر تنفيذ الأمر. " + clean(error, 220), MENU_KEYBOARD);
      } catch (sendError) {
        console.error("Could not send admin error reply", clean(sendError, 180));
      }
    }
    return json({
      ok: true,
      handled: false
    });
  }
});

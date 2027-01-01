import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2.45.4";
// Number One: one Telegram message per confirmed deposit, with the receipt attached.
const BOT = Deno.env.get("TELEGRAM_BOT_TOKEN") ?? "";
const CHAT = Deno.env.get("TELEGRAM_ADMIN_CHAT_ID") ?? "";
const db = createClient(Deno.env.get("SUPABASE_URL"), Deno.env.get("SUPABASE_SERVICE_ROLE_KEY"), {
  auth: {
    persistSession: false
  }
});
const BUCKET = "payment-receipts";
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
const redact = (e)=>{
  const s = e instanceof Error ? e.message : JSON.stringify(e);
  return (BOT ? s.split(BOT).join("***") : s).slice(0, 300);
};
const val = (v, max = 120)=>{
  const s = String(v ?? "").trim();
  return s ? s.slice(0, max) : "—";
};
const damascus = (v)=>new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Damascus",
    dateStyle: "short",
    timeStyle: "medium"
  }).format(new Date(v)) + " (دمشق)";
// Thrown when we cannot know whether Telegram got the message: never auto-retried.
class Uncertain extends Error {
}
function one(r, what) {
  if (r.error || !r.data) throw new Error(`${what}: ${r.error?.message ?? "not found"}`);
  return r.data;
}
async function userLines(id) {
  const { data, error } = await db.auth.admin.getUserById(id);
  if (error) throw new Error(`user: ${error.message}`);
  const u = data.user;
  const m = u?.user_metadata ?? {};
  return [
    `👤 الاسم: ${val(m.full_name ?? m.name ?? m.display_name)}`,
    `🆔 المستخدم: ${id}`,
    `📧 البريد: ${val(u?.email)}`,
    `📱 الهاتف: ${val(u?.phone || m.phone || m.phone_number)}`
  ];
}
async function build(row) {
  const foot = `🕒 التأكيد: ${damascus(row.confirmed_at)}`;
  if (row.source === "exchange") {
    const o = one(await db.from("direct_exchange_orders").select("*").eq("id", row.source_id).single(), "order");
    const text = [
      "✅ تبديل مباشر مؤكد (confirmed)",
      `🔢 رقم الطلب: ${o.id}`,
      `💳 النوع: ${o.direction === "usdt_to_sham" ? "USDT ← شام كاش" : val(o.direction)} | الشبكة: ${val(o.network)}`,
      `💰 المبلغ: ${o.amount} USDT | الرسوم: ${o.fee} | الصافي: ${o.net_amount}`,
      `💱 سعر الصرف: ${row.syp_rate ? `${row.syp_rate} SYP/USD` : "—"}`,
      ...await userLines(o.user_id),
      `🏦 الوجهة: ${val(o.destination)}`,
      `🔗 المرجع/TXID: ${val(o.reference, 100)}`,
      `📝 ملاحظات: ${val(o.admin_note, 150)}`,
      foot
    ].join("\n");
    return {
      text,
      receipt: o.receipt_path
    };
  }
  const t = one(await db.from("wallet_transactions").select("*").eq("id", row.source_id).single(), "transaction");
  let req = null;
  let txid = t.transaction_hash;
  let network = "";
  if (t.reference_type === "binance_txid") {
    txid = String(t.description).split("USDT fee deducted): ")[1] ?? txid;
    const c = await db.from("binance_deposit_credits").select("network").eq("txid", txid).maybeSingle();
    network = c.data?.network ?? "";
  } else {
    req = one(await db.from("wallet_deposit_requests").select("*").eq("id", t.reference_id).single(), "request");
    network = req.network ?? "";
  }
  const method = String(req?.payment_method ?? "");
  const syp = method === "SHAM_CASH_SYP";
  const label = syp ? "شام كاش (ليرة سورية)" : method === "SHAM_CASH_USD" ? "شام كاش (دولار)" : `USDT ${network}`.trim();
  const paid = req?.paid_amount != null && method.startsWith("SHAM") ? `${req.paid_amount} ${syp ? "SYP" : "USD"}` : `${req?.verified_amount ?? req?.requested_amount ?? "—"} USDT`;
  const ptx = String(req?.provider_transaction_id ?? "");
  const text = [
    "✅ إيداع مؤكد (confirmed)",
    `🔢 رقم الطلب: ${req?.id ?? t.id}`,
    `💳 طريقة الدفع: ${label}`,
    req ? `💵 المدفوع: ${paid}` : null,
    `💰 المضاف للمحفظة: ${t.amount} USDT`,
    syp ? `💱 سعر الصرف: ${val(row.syp_rate)} SYP/USD` : null,
    ...await userLines(t.user_id),
    `🔗 TXID: ${val(txid, 100)}`,
    ptx ? `🧾 رقم العملية: ${ptx.startsWith("AUTO-SHAM-") ? "مطابقة آلية (بدون رقم من شام كاش)" : val(ptx)}` : null,
    req?.reference_code ? `#️⃣ كود المرجع: ${val(req.reference_code)}` : null,
    `📝 ملاحظات: ${val(req?.admin_note, 150)}`,
    foot
  ].filter(Boolean).join("\n");
  return {
    text,
    receipt: req?.receipt_deleted_at ? null : req?.receipt_path ?? null
  };
}
async function tg(method, body) {
  let res;
  try {
    res = await fetch(`https://api.telegram.org/bot${BOT}/${method}`, {
      method: "POST",
      body,
      signal: AbortSignal.timeout(30000)
    });
  } catch (e) {
    throw new Uncertain(redact(e));
  }
  const out = await res.json().catch(()=>null);
  if (res.status >= 500 || res.ok && !out?.ok) throw new Uncertain(`telegram ${res.status}`);
  return {
    ok: res.ok,
    status: res.status,
    description: String(out?.description ?? ""),
    id: out?.result?.message_id,
    retryAfter: out?.parameters?.retry_after
  };
}
function form(fields) {
  const f = new FormData();
  f.set("chat_id", CHAT);
  for (const [k, v] of Object.entries(fields))f.set(k, v);
  return f;
}
async function send(row) {
  const { text, receipt } = await build(row);
  let note = "📎 لا يوجد إيصال مرفوع";
  if (receipt) {
    const { data: blob, error } = await db.storage.from(BUCKET).download(receipt);
    if (error && row.attempts < 3) throw new Error(`receipt: ${error.message}`);
    note = "⚠️ تعذّر إرفاق الإيصال، راجعه من لوحة الإدارة";
    if (blob) {
      const name = receipt.split("/").pop() || "receipt";
      const isImage = /\.(jpe?g|png|webp)$/i.test(name) && blob.size <= 10 * 1024 * 1024;
      const ways = isImage ? [
        "photo",
        "document"
      ] : [
        "document"
      ];
      for (const kind of ways){
        const f = form({
          caption: text.slice(0, 1024)
        });
        f.set(kind, blob, name);
        const r = await tg(kind === "photo" ? "sendPhoto" : "sendDocument", f);
        if (r.ok) return {
          delivery: kind,
          id: r.id
        };
        if (r.status === 429) throw Object.assign(new Error("rate limited"), {
          retryAfter: r.retryAfter
        });
      }
    }
  }
  const r = await tg("sendMessage", form({
    text: `${text}\n${note}`.slice(0, 4000)
  }));
  if (!r.ok) {
    throw Object.assign(new Error(`telegram ${r.status} ${r.description}`), {
      retryAfter: r.retryAfter
    });
  }
  return {
    delivery: "text",
    id: r.id
  };
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json(405, {
    error: "method_not_allowed"
  });
  const secret = req.headers.get("x-webhook-secret") ?? "";
  if (!secret) return json(401, {
    error: "unauthorized"
  });
  const auth = await db.rpc("verify_telegram_webhook_secret", {
    p_secret: secret
  });
  if (auth.error || auth.data !== true) return json(401, {
    error: "unauthorized"
  });
  if (!BOT || !CHAT) return json(500, {
    error: "telegram_not_configured"
  });
  const key = (await req.json().catch(()=>null))?.key;
  if (typeof key !== "string") return json(400, {
    error: "missing_key"
  });
  // Atomic claim: only one caller can move a row to "sending".
  const claim = await db.rpc("claim_deposit_notification", {
    p_key: key
  });
  if (claim.error) return json(500, {
    error: "claim_failed"
  });
  const row = claim.data?.[0];
  if (!row) return json(200, {
    skipped: true
  });
  const mark = async (patch)=>{
    const r = await db.from("telegram_deposit_outbox").update(patch).eq("notification_key", key);
    if (r.error) console.error("outbox update failed", key, r.error.message);
  };
  try {
    const sent = await send(row);
    await mark({
      status: "sent",
      sent_at: new Date().toISOString(),
      delivery: sent.delivery,
      telegram_message_id: sent.id ?? null,
      last_error: null
    });
    return json(200, {
      success: true,
      delivery: sent.delivery
    });
  } catch (e) {
    const uncertain = e instanceof Uncertain;
    const wait = e.retryAfter ?? Math.min(60 * 2 ** row.attempts, 3600);
    await mark({
      status: uncertain ? "uncertain" : "failed",
      last_error: redact(e),
      next_attempt_at: new Date(Date.now() + wait * 1000).toISOString()
    });
    console.error("deposit notification", key, uncertain ? "uncertain" : "failed", redact(e));
    return json(502, {
      error: "delivery_failed"
    });
  }
});

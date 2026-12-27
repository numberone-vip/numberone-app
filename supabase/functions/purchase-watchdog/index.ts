import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";
// Auto-Refund Watchdog (every 10 minutes).
// Telnyx: purchases stuck > 5 min are reconciled with Telnyx first: delivered if the order
//         succeeded, refunded only when Telnyx confirms no number was sold.
// 5SIM:   refund timing is unchanged (existing 20-minute job). This only logs and reports
//         those refunds and flags requests still holding money after 30 minutes.
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELEGRAM_BOT_TOKEN = Deno.env.get("TELEGRAM_BOT_TOKEN") ?? "";
const TELEGRAM_ADMIN_CHAT_ID = Deno.env.get("TELEGRAM_ADMIN_CHAT_ID") ?? "";
const TELNYX_CONNECTION_ID = (Deno.env.get("TELNYX_CONNECTION_ID") ?? "").trim() || "3102896174525318654";
const INBOUND_CALL_CONTROL_ID = (Deno.env.get("INBOUND_CALL_CONTROL_ID") ?? "").trim() || "3109789627989361853";
const TELNYX_BASE = "https://api.telnyx.com/v2";
const STALE_MINUTES = 5;
const UNCERTAIN_NO_ORDER_MINUTES = 30;
const PENDING_ALERT_MINUTES = 30;
const SKIP_ALERT_MINUTES = 15;
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
const damascus = (d = new Date())=>new Intl.DateTimeFormat("ar-SY", {
    timeZone: "Asia/Damascus",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: true
  }).format(new Date(d));
const amountText = (v)=>String(Number(Number(v ?? 0).toFixed(4))) + " USDT";
async function sendTelegram(text) {
  if (!TELEGRAM_BOT_TOKEN || !TELEGRAM_ADMIN_CHAT_ID) return false;
  for(let attempt = 1; attempt <= 2; attempt++){
    try {
      const res = await fetch("https://api.telegram.org/bot" + TELEGRAM_BOT_TOKEN + "/sendMessage", {
        method: "POST",
        headers: {
          "Content-Type": "application/json"
        },
        body: JSON.stringify({
          chat_id: TELEGRAM_ADMIN_CHAT_ID,
          text,
          disable_web_page_preview: true
        }),
        signal: AbortSignal.timeout(10000)
      });
      const r = await res.json().catch(()=>({}));
      if (res.ok && r?.ok === true) return true;
      if (!(res.status === 429 || res.status >= 500)) return false;
    } catch (_) {}
    if (attempt === 1) await new Promise((r)=>setTimeout(r, 1500));
  }
  console.error("Telegram delivery failed");
  return false;
}
async function telnyxGet(path) {
  try {
    const res = await fetch(TELNYX_BASE + path, {
      headers: {
        Authorization: "Bearer " + TELNYX_API_KEY,
        Accept: "application/json"
      },
      signal: AbortSignal.timeout(12000)
    });
    const data = await res.json().catch(()=>null);
    return {
      ok: res.ok,
      status: res.status,
      data
    };
  } catch (_) {
    return {
      ok: false,
      status: 0,
      data: null
    };
  }
}
// Same post-purchase inbound setup as telnyx-order. Never fails the delivery.
async function attachInbound(phone, telnyxNumberId, admin) {
  try {
    const p = await fetch(`${TELNYX_BASE}/phone_numbers/${encodeURIComponent(telnyxNumberId)}`, {
      method: "PATCH",
      headers: {
        Authorization: `Bearer ${TELNYX_API_KEY}`,
        "Content-Type": "application/json"
      },
      body: JSON.stringify({
        connection_id: INBOUND_CALL_CONTROL_ID
      }),
      signal: AbortSignal.timeout(10000)
    });
    if (!p.ok) {
      console.error("inbound attach failed", phone, p.status);
      return;
    }
    const { data } = await admin.from("telnyx_numbers").select("id").eq("phone_number", phone).limit(1);
    const id = data?.[0]?.id;
    if (id) {
      const sip = await fetch(`${SUPABASE_URL}/functions/v1/telnyx-provision-sip`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${SERVICE_ROLE_KEY}`,
          "Content-Type": "application/json"
        },
        body: JSON.stringify({
          number_id: id
        }),
        signal: AbortSignal.timeout(20000)
      });
      if (!sip.ok) console.error("SIP provisioning failed", phone, sip.status);
    }
  } catch (e) {
    console.error("inbound setup failed", phone, String(e));
  }
}
const REASON_AR = {
  no_telnyx_order_found: "لم يُنشأ أي طلب لدى Telnyx",
  telnyx_order_failed: "فشل الطلب لدى Telnyx",
  telnyx_order_failure: "فشل الطلب لدى Telnyx",
  telnyx_order_cancelled: "أُلغي الطلب لدى Telnyx",
  telnyx_order_canceled: "أُلغي الطلب لدى Telnyx"
};
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json({
    ok: false,
    error: "POST required"
  }, 405);
  if (!SUPABASE_URL || !SERVICE_ROLE_KEY) return json({
    ok: false,
    error: "Server configuration missing"
  }, 500);
  const admin = createClient(SUPABASE_URL, SERVICE_ROLE_KEY, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const candidate = req.headers.get("x-cron-secret") ?? "";
  const { data: authorized, error: authError } = await admin.rpc("verify_provider_balance_cron_secret", {
    p_candidate: candidate
  });
  if (authError || authorized !== true) return json({
    ok: false,
    error: "Unauthorized"
  }, 401);
  const body = await req.json().catch(()=>({}));
  const dryRun = body?.dry_run === true;
  const now = Date.now();
  const emailOf = async (uid)=>{
    const { data } = await admin.rpc("monitor_user_email", {
      p_user: uid
    });
    return typeof data === "string" && data ? data : uid;
  };
  const claim = async (key, minutes)=>{
    if (dryRun) return false;
    const { data, error } = await admin.rpc("monitor_claim_alert", {
      p_key: key,
      p_cooldown_minutes: minutes,
      p_metadata: {}
    });
    return !error && data === true;
  };
  const logEvent = async (type, entityType, id, uid, meta)=>{
    await admin.rpc("monitor_log_event", {
      p_event_type: type,
      p_entity_type: entityType,
      p_entity_id: id,
      p_target_user: uid,
      p_metadata: meta
    });
  };
  // ---------------- Telnyx ----------------
  const telnyx = [];
  if (!TELNYX_API_KEY) {
    telnyx.push({
      decision: "skip",
      reason: "telnyx_key_missing"
    });
  } else {
    const cutoff = new Date(now - STALE_MINUTES * 60_000).toISOString();
    const { data: rows, error } = await admin.from("telnyx_purchases").select("id,user_id,idempotency_key,amount,state,telnyx_order_id,phone_number,failure_detail,created_at").in("state", [
      "processing",
      "reserved",
      "failed",
      "uncertain"
    ]).lt("created_at", cutoff).order("created_at", {
      ascending: true
    }).limit(25);
    if (error) return json({
      ok: false,
      error: "Could not read purchases"
    }, 500);
    for (const row of rows ?? []){
      const ageMin = Math.floor((now - new Date(row.created_at).getTime()) / 60_000);
      const item = {
        purchase_id: row.id,
        user_id: row.user_id,
        amount: row.amount,
        state: row.state,
        age_min: ageMin
      };
      let orderId = row.telnyx_order_id ? String(row.telnyx_order_id) : null;
      let lookupOk = true;
      if (!orderId && row.idempotency_key) {
        const l = await telnyxGet(`/number_orders?filter[customer_reference]=${encodeURIComponent(row.idempotency_key)}&page[size]=10`);
        if (!l.ok) lookupOk = false;
        else {
          const found = (Array.isArray(l.data?.data) ? l.data.data : []).find((o)=>String(o?.customer_reference ?? "") === row.idempotency_key && o?.id);
          if (found?.id) orderId = String(found.id);
        }
      }
      let order = null;
      if (!lookupOk) {
        item.decision = "skip";
        item.reason = "telnyx_lookup_failed";
      } else if (!orderId) {
        if (row.state === "uncertain" && ageMin < UNCERTAIN_NO_ORDER_MINUTES) {
          item.decision = "wait";
          item.reason = "no_order_yet";
        } else {
          item.decision = "refund";
          item.reason = "no_telnyx_order_found";
        }
      } else {
        item.order_id = orderId;
        const g = await telnyxGet(`/number_orders/${encodeURIComponent(orderId)}`);
        const status = String(g.data?.data?.status ?? "").toLowerCase();
        order = g.data?.data;
        if (!g.ok) {
          item.decision = "skip";
          item.reason = "order_status_unavailable";
        } else if (status === "success") {
          const n = order?.phone_numbers?.[0];
          if (n?.id && n?.phone_number) {
            item.decision = "deliver";
            item.reason = "order_succeeded";
            item.phone = String(n.phone_number);
            item.number_id = String(n.id);
          } else {
            item.decision = "skip";
            item.reason = "order_success_missing_number";
          }
        } else if ([
          "failed",
          "failure",
          "cancelled",
          "canceled"
        ].includes(status)) {
          item.decision = "refund";
          item.reason = `telnyx_order_${status}`;
        } else {
          item.decision = "wait";
          item.reason = "order_pending";
        }
      }
      if (!dryRun) {
        const email = await emailOf(row.user_id);
        if (item.decision === "refund") {
          const { data: ok, error: rErr } = await admin.rpc("service_telnyx_refund_purchase", {
            p_purchase: row.id,
            p_reason: `auto_watchdog: ${item.reason}`
          });
          item.result = !rErr && ok === true ? "refunded" : "refund_failed";
          if (item.result === "refunded") {
            await logEvent("auto_refund", "telnyx_purchase", row.id, row.user_id, {
              provider: "telnyx",
              amount: row.amount,
              reason: item.reason,
              order_id: orderId
            });
            await sendTelegram([
              "💸 استرداد تلقائي — Telnyx",
              "━━━━━━━━━━━━━━",
              "👤 المستخدم: " + email,
              "💰 المبلغ المسترد: " + amountText(row.amount),
              "📌 السبب: " + (REASON_AR[item.reason] ?? item.reason),
              "⏱ عالق منذ: " + ageMin + " دقيقة",
              "🧾 العملية: " + row.id,
              "🕒 " + damascus()
            ].join("\n"));
          } else if (await claim(`telnyx_refund_failed:${row.id}`, 180)) {
            await sendTelegram("⚠️ تعذّر الاسترداد التلقائي لعملية Telnyx\n👤 " + email + "\n💰 " + amountText(row.amount) + "\n🧾 " + row.id + "\nتحتاج مراجعة يدوية.");
          }
        } else if (item.decision === "deliver") {
          const { data: fin, error: fErr } = await admin.rpc("complete_telnyx_purchase", {
            p_purchase: row.id,
            p_telnyx_number_id: item.number_id,
            p_phone_number: item.phone,
            p_telnyx_order_id: orderId,
            p_connection_id: TELNYX_CONNECTION_ID || null,
            p_country_code: null
          });
          item.result = !fErr && fin?.ok ? "delivered" : "deliver_failed";
          if (item.result === "delivered") {
            await attachInbound(item.phone, item.number_id, admin);
            await logEvent("auto_delivered", "telnyx_purchase", row.id, row.user_id, {
              provider: "telnyx",
              phone: item.phone,
              order_id: orderId
            });
            await sendTelegram([
              "✅ تسليم تلقائي لرقم عالق — Telnyx",
              "━━━━━━━━━━━━━━",
              "👤 المستخدم: " + email,
              "📞 الرقم: " + item.phone,
              "💰 المبلغ: " + amountText(row.amount) + " (لم يُسترد لأن الرقم سُلّم فعلاً)",
              "🧾 العملية: " + row.id,
              "🕒 " + damascus()
            ].join("\n"));
          } else if (await claim(`telnyx_deliver_failed:${row.id}`, 180)) {
            await sendTelegram("⚠️ الرقم مشترى لدى Telnyx لكن تعذّر تسليمه تلقائياً\n👤 " + email + "\n📞 " + item.phone + "\n🧾 " + row.id + "\nتحتاج مراجعة يدوية (لا تسترد المبلغ).");
          }
        } else if (item.decision === "wait" && ageMin >= PENDING_ALERT_MINUTES) {
          if (await claim(`telnyx_pending:${row.id}`, 720)) {
            await sendTelegram("⏳ عملية Telnyx معلّقة لأكثر من " + ageMin + " دقيقة\n👤 " + email + "\n💰 " + amountText(row.amount) + "\n🧾 " + row.id + "\nلم يُسترد المبلغ لأن الطلب ما زال قيد التنفيذ لدى Telnyx.");
          }
        } else if (item.decision === "skip" && ageMin >= SKIP_ALERT_MINUTES) {
          if (await claim(`telnyx_skip:${row.id}:${item.reason}`, 180)) {
            await sendTelegram("⚠️ تعذّر فحص عملية Telnyx عالقة\n👤 " + email + "\n💰 " + amountText(row.amount) + "\n🧾 " + row.id + "\nسيُعاد الفحص تلقائياً كل 10 دقائق.");
          }
        }
      }
      telnyx.push(item);
    }
  }
  // ---------------- 5SIM (report only; refund timing unchanged at 20 min) ----------------
  const { data: report, error: repErr } = await admin.rpc("monitor_fivesim_report", {
    p_dry_run: dryRun
  });
  const refunds = repErr ? [] : report?.refunds ?? [];
  const stuck = repErr ? [] : report?.stuck ?? [];
  if (!dryRun) {
    if (refunds.length > 0 && refunds.length <= 3) {
      for (const r of refunds){
        await sendTelegram([
          "💸 استرداد تلقائي — 5SIM",
          "━━━━━━━━━━━━━━",
          "👤 المستخدم: " + (r.email ?? r.user_id),
          "💰 المبلغ المسترد: " + amountText(r.amount),
          "📦 الخدمة: " + (r.service ?? "—") + " / " + (r.country ?? "—"),
          "📌 السبب: انتهت المهلة دون وصول رمز",
          "🕒 " + damascus(r.created_at)
        ].join("\n"));
      }
    } else if (refunds.length > 3) {
      const total = refunds.reduce((s, r)=>s + Number(r.amount ?? 0), 0);
      await sendTelegram("💸 استردادات تلقائية — 5SIM\n" + refunds.length + " عمليات بإجمالي " + amountText(total) + "\nالسبب: انتهاء المهلة دون وصول رمز\n🕒 " + damascus());
    }
    for (const s of stuck){
      if (await claim(`fivesim_stuck:${s.request_id}`, 360)) {
        await sendTelegram("⚠️ طلب 5SIM يحجز رصيداً منذ أكثر من 30 دقيقة دون استرداد\n👤 " + (s.email ?? s.user_id) + "\n💰 " + amountText(s.amount) + "\nالحالة: " + s.status + "\n🧾 " + s.request_id + "\nتحتاج مراجعة يدوية.");
      }
    }
  }
  return json({
    ok: true,
    dry_run: dryRun,
    checked_at: new Date().toISOString(),
    telnyx: {
      stale_after_minutes: STALE_MINUTES,
      items: telnyx
    },
    fivesim: {
      refund_cutoff_minutes: 20,
      new_refunds: refunds.length,
      stuck: stuck.length,
      error: repErr?.message ?? null
    }
  });
});

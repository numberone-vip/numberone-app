// deno-lint-ignore-file no-explicit-any
// bitcall-reconcile: cron-driven safety net for paid Bitcall eSIM and HLR orders that were not settled in time.
// Called every few minutes with the x-sync-secret header. It never double-buys:
//  - it only touches orders old enough that the live request is finished (and whose claim is stale),
//  - provider orders are adopted only when unattached to any other order (plus a unique index),
//  - refunds go through bitcall_refund_order, which is idempotent.
import { adminClient, alertAdmin, bitcallRequest, BitcallDefiniteError, CORS, json, refundOrLog } from "../_shared/bitcall.ts";
const ORDERS = "bitcall_service_orders";
const TIMEOUT_MS = 20_000;
const MIN_AGE_MS = 3 * 60_000; // live request has finished by now
const IN_FLIGHT_MS = 150_000; // a claim younger than this belongs to a running request
const ESIM_NO_PROVIDER_REFUND_MS = 10 * 60_000; // never reached the provider
const ESIM_STUCK_ALERT_MS = 6 * 3_600_000; // provider still provisioning: alert once, do not refund
const HLR_NO_JOB_REFUND_MS = 10 * 60_000; // lookup never posted / not found
const HLR_JOB_REFUND_MS = 30 * 60_000; // job exists but produced no result
const BATCH = 20;
const ALERT_MARK = "stuck_alerted";
const FAILED = new Set([
  "failed",
  "cancelled",
  "refunded"
]);
const REVIEW = new Set([
  "refund_pending",
  "requires_review"
]);
function normalizeResult(number, r) {
  const cs = String(r.connectivityStatus ?? "").toUpperCase();
  let status = "unknown";
  if (cs === "CONNECTED") status = "active";
  else if (/ABSENT|DISCONNECT|NOT_|INACTIVE|UNREACH/.test(cs)) status = "inactive";
  return {
    number,
    status,
    network: r.originalNetwork ?? r.currentNetwork ?? null,
    country: null,
    ported: typeof r.ported === "boolean" ? r.ported : null,
    roaming: typeof r.roaming === "boolean" ? r.roaming : null,
    mccmnc: r.mccmnc ?? null
  };
}
const nowIso = ()=>new Date().toISOString();
async function unattachedEsimOrders(admin, planId, sinceMs) {
  const items = await bitcallRequest("GET", "/v1/esim/orders", {
    query: {
      pageSize: 50
    },
    timeoutMs: TIMEOUT_MS
  });
  const ids = (Array.isArray(items) ? items : []).filter((o)=>o.planId === planId && Date.parse(String(o.createdAt ?? "")) >= sinceMs).map((o)=>String(o.orderId ?? o.id ?? "")).filter(Boolean);
  if (ids.length === 0) return [];
  const { data, error } = await admin.from(ORDERS).select("provider_order_id").eq("kind", "esim").in("provider_order_id", ids);
  if (error) throw new Error(`attached lookup failed: ${error.message}`);
  const attached = new Set((data ?? []).map((r)=>String(r.provider_order_id)));
  return ids.filter((id)=>!attached.has(id));
}
async function sweepEsim(admin, out) {
  const cutoff = new Date(Date.now() - MIN_AGE_MS).toISOString();
  const { data: rows, error } = await admin.from(ORDERS).select("id, user_id, product_ref, provider_order_id, status, subject, claimed_at, created_at").eq("kind", "esim").in("status", [
    "debited",
    "unknown",
    "provisioning"
  ]).lt("created_at", cutoff).order("created_at", {
    ascending: true
  }).limit(BATCH);
  if (error) {
    await alertAdmin(admin, "فشل فحص طلبات eSIM المعلقة", error.message);
    return;
  }
  for (const row of rows ?? []){
    const age = Date.now() - Date.parse(row.created_at);
    const item = {
      kind: "esim",
      order_id: row.id,
      age_min: Math.floor(age / 60_000)
    };
    try {
      if (row.claimed_at && Date.now() - Date.parse(row.claimed_at) < IN_FLIGHT_MS) {
        item.result = "in_flight";
        out.push(item);
        continue;
      }
      if (row.provider_order_id) {
        const o = await bitcallRequest("GET", `/v1/esim/orders/${encodeURIComponent(row.provider_order_id)}`, {
          timeoutMs: TIMEOUT_MS
        });
        const st = String(o.status ?? "");
        const esim = Array.isArray(o.esims) ? o.esims[0] : undefined;
        if ((st === "delivered" || st === "partially_delivered") && esim?.iccid) {
          await admin.from(ORDERS).update({
            status: "delivered",
            updated_at: nowIso()
          }).eq("id", row.id).in("status", [
            "debited",
            "unknown",
            "provisioning"
          ]);
          item.result = "delivered";
        } else if (FAILED.has(st)) {
          item.result = await refundOrLog(admin, row.id, `esim ${st}`, "esim", row.user_id) ? "refunded" : "refund_failed";
        } else {
          item.result = REVIEW.has(st) ? "review" : "provisioning";
          if (age >= ESIM_STUCK_ALERT_MS && row.subject !== ALERT_MARK) {
            await alertAdmin(admin, "طلب eSIM مدفوع ما زال قيد التجهيز عند المزود (مراجعة يدوية)", `order ${row.id} provider ${row.provider_order_id} status ${st}`, row.user_id);
            await admin.from(ORDERS).update({
              subject: ALERT_MARK
            }).eq("id", row.id);
            item.alerted = true;
          }
        }
      } else {
        const candidates = await unattachedEsimOrders(admin, row.product_ref, Date.parse(row.created_at) - 60_000);
        if (candidates.length === 1) {
          const { error: upErr } = await admin.from(ORDERS).update({
            provider_order_id: candidates[0],
            status: "provisioning",
            updated_at: nowIso()
          }).eq("id", row.id).is("provider_order_id", null);
          item.result = upErr ? "adopt_failed" : "adopted";
        } else if (candidates.length > 1) {
          item.result = "ambiguous";
          if (row.subject !== ALERT_MARK) {
            await alertAdmin(admin, "طلب eSIM بعدة مرشحين عند المزود (مراجعة يدوية)", `order ${row.id} candidates ${candidates.join(",")}`, row.user_id);
            await admin.from(ORDERS).update({
              subject: ALERT_MARK
            }).eq("id", row.id);
          }
        } else if (age >= ESIM_NO_PROVIDER_REFUND_MS) {
          item.result = await refundOrLog(admin, row.id, "esim never reached provider", "esim", row.user_id) ? "refunded" : "refund_failed";
        } else {
          item.result = "waiting";
        }
      }
    } catch (e) {
      item.result = "error_retry";
      item.error = String(e?.message ?? e).slice(0, 160);
    }
    out.push(item);
  }
}
// Accepts a job's result only when it contains a row for this exact number.
async function hlrResultByJob(jobId, number) {
  try {
    const results = await bitcallRequest("GET", `/v1/hlr/lookups/${encodeURIComponent(jobId)}/results`, {
      timeoutMs: TIMEOUT_MS
    });
    const rows = Array.isArray(results) ? results : results?.items ?? [];
    const hit = rows.find((r)=>String(r.number ?? "").replace(/^\+/, "") === number);
    return hit ? hit.result ?? hit : null;
  } catch (e) {
    if (e instanceof BitcallDefiniteError) return null; // job not found / no results yet
    throw e;
  }
}
async function hlrResultByNumber(number, sinceMs) {
  const items = await bitcallRequest("GET", "/v1/hlr/lookups", {
    query: {
      pageSize: 50
    },
    timeoutMs: TIMEOUT_MS
  });
  const recent = (Array.isArray(items) ? items : []).filter((l)=>Date.parse(String(l.createdAt ?? "")) >= sinceMs);
  for (const l of recent){
    const id = String(l.jobId ?? l.lookupId ?? l.id ?? "");
    if (!id) continue;
    const hit = await hlrResultByJob(id, number).catch(()=>null);
    if (hit) return hit;
  }
  return null;
}
async function sweepHlr(admin, out) {
  const cutoff = new Date(Date.now() - MIN_AGE_MS).toISOString();
  const { data: rows, error } = await admin.from(ORDERS).select("id, user_id, provider_order_id, subject, claimed_at, created_at").eq("kind", "hlr").in("status", [
    "debited",
    "unknown"
  ]).is("result", null).lt("created_at", cutoff).order("created_at", {
    ascending: true
  }).limit(BATCH);
  if (error) {
    await alertAdmin(admin, "فشل فحص طلبات HLR المعلقة", error.message);
    return;
  }
  for (const row of rows ?? []){
    const age = Date.now() - Date.parse(row.created_at);
    const item = {
      kind: "hlr",
      order_id: row.id,
      age_min: Math.floor(age / 60_000)
    };
    try {
      if (row.claimed_at && Date.now() - Date.parse(row.claimed_at) < IN_FLIGHT_MS) {
        item.result = "in_flight";
        out.push(item);
        continue;
      }
      let found = null;
      if (row.subject && row.provider_order_id) found = await hlrResultByJob(row.provider_order_id, row.subject);
      if (!found && row.subject) found = await hlrResultByNumber(row.subject, Date.parse(row.created_at) - 60_000);
      if (found && row.subject) {
        const { data: upd } = await admin.from(ORDERS).update({
          status: "completed",
          result: normalizeResult(row.subject, found),
          updated_at: nowIso()
        }).eq("id", row.id).in("status", [
          "debited",
          "unknown"
        ]).is("result", null).select("id");
        item.result = upd && upd.length ? "completed" : "already_settled";
      } else {
        const limitMs = row.provider_order_id ? HLR_JOB_REFUND_MS : HLR_NO_JOB_REFUND_MS;
        if (age >= limitMs) {
          item.result = await refundOrLog(admin, row.id, "hlr no result", "hlr", row.user_id) ? "refunded" : "refund_failed";
        } else {
          item.result = "waiting";
        }
      }
    } catch (e) {
      item.result = "error_retry";
      item.error = String(e?.message ?? e).slice(0, 160);
    }
    out.push(item);
  }
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: CORS
  });
  if (req.method !== "POST") return json({
    ok: false,
    code: "METHOD_NOT_ALLOWED"
  }, 405);
  const secret = req.headers.get("x-sync-secret");
  if (!secret) return json({
    ok: false,
    code: "UNAUTHORIZED"
  }, 401);
  const admin = adminClient();
  const { data: ok } = await admin.rpc("proxy_sync_secret_matches", {
    p_candidate: secret
  });
  if (ok !== true) return json({
    ok: false,
    code: "UNAUTHORIZED"
  }, 401);
  const items = [];
  try {
    await sweepEsim(admin, items);
    await sweepHlr(admin, items);
  } catch (e) {
    await alertAdmin(admin, "خطأ غير متوقع في مزامنة طلبات Bitcall", String(e?.message ?? e));
    return json({
      ok: false,
      code: "INTERNAL_ERROR",
      items
    });
  }
  return json({
    ok: true,
    checked: items.length,
    items
  });
});

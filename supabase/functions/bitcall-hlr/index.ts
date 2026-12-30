// deno-lint-ignore-file no-explicit-any
// HLR number lookup via Bitcall. Action: lookup | config. Single lookups are never re-posted.
import { adminClient, bitcallRequest, BitcallDefiniteError, BitcallUnknownOutcomeError, CORS, isGuest, json, listAll, money, refundOrLog, requireUser } from "../_shared/bitcall.ts";
import { appPriceBulk, costInUsd, getEurUsdRate, PricingError } from "../_shared/pricing.ts";
const TIMEOUT_MS = 20_000;
const PRICE_TOLERANCE = Math.max(0, Number(Deno.env.get("PRICE_TOLERANCE_PCT") ?? "10") || 0) / 100;
function isAbnormalIncrease(newPrice, oldPrice) {
  return newPrice > oldPrice * (1 + PRICE_TOLERANCE) + 1e-9;
}
const ORDERS = "bitcall_service_orders";
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
class ApiFail extends Error {
  code;
  detail;
  constructor(code, detail){
    super(code);
    this.code = code;
    this.detail = detail;
  }
}
let productCache = null;
async function resolveHlrProduct(fresh = false) {
  if (!fresh && productCache && Date.now() - productCache.at < 60 * 60_000) return productCache;
  const pinned = Deno.env.get("HLR_PRODUCT_CODE");
  const products = await listAll("/v1/hlr/products", {});
  const hlr = products.filter((p)=>String(p.category ?? "hlr") === "hlr" && p.productCode);
  const chosen = pinned ? hlr.find((p)=>p.productCode === pinned) : [
    ...hlr
  ].sort((a, b)=>(money(a.price)?.amount ?? Infinity) - (money(b.price)?.amount ?? Infinity))[0];
  if (!chosen) throw new ApiFail("PRODUCT_UNAVAILABLE", "no matching hlr product on this account (GET /v1/hlr/products)");
  const m = money(chosen.price);
  if (!m || !Number.isFinite(m.amount)) throw new ApiFail("PRODUCT_UNAVAILABLE", "hlr product has no price");
  productCache = {
    at: Date.now(),
    productCode: String(chosen.productCode),
    amount: m.amount,
    currency: m.currency
  };
  return productCache;
}
async function currentHlrPrice(admin, fresh = false) {
  const product = await resolveHlrProduct(fresh);
  const fx = await getEurUsdRate(admin);
  const costUsd = costInUsd(product.amount, product.currency, fx.rate);
  const [priceUsdt] = await appPriceBulk(admin, "hlr", [
    costUsd
  ]);
  return {
    priceUsdt,
    productCode: product.productCode
  };
}
function normalizeNumber(raw) {
  let s = raw.replace(/[\s\-().]/g, "");
  if (s.startsWith("00")) s = s.slice(2);
  if (s.startsWith("+")) s = s.slice(1);
  return /^[1-9]\d{5,14}$/.test(s) ? s : null;
}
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
// Returns a result only when exactly one matching Bitcall job is not already claimed by another order.
async function reconcile(admin, number, sinceMs, rowId) {
  const items = await bitcallRequest("GET", "/v1/hlr/lookups", {
    query: {
      pageSize: 50
    },
    timeoutMs: TIMEOUT_MS
  });
  const recent = (Array.isArray(items) ? items : []).filter((l)=>Date.parse(String(l.createdAt ?? "")) >= sinceMs);
  const matches = [];
  for (const l of recent){
    const jobId = String(l.jobId ?? l.lookupId ?? l.id ?? "");
    if (!jobId) continue;
    const results = await bitcallRequest("GET", `/v1/hlr/lookups/${encodeURIComponent(jobId)}/results`, {
      timeoutMs: TIMEOUT_MS
    }).catch(()=>null);
    const rows = Array.isArray(results) ? results : results?.items ?? [];
    const hit = rows.find((r)=>String(r.number ?? "").replace(/^\+/, "") === number);
    if (hit) matches.push({
      jobId,
      result: hit.result ?? hit
    });
  }
  const unclaimed = [];
  for (const m of matches){
    const { data } = await admin.from(ORDERS).select("id").eq("provider_order_id", m.jobId).neq("id", rowId).limit(1);
    if (!data || data.length === 0) unclaimed.push(m);
  }
  return unclaimed.length === 1 ? unclaimed[0] : null;
}
async function handleLookup(admin, userId, body) {
  const number = normalizeNumber(String(body.number ?? ""));
  const requestKey = String(body.requestKey ?? "");
  if (!number) return json({
    ok: false,
    code: "INVALID_NUMBER"
  });
  if (!UUID_RE.test(requestKey)) return json({
    ok: false,
    code: "VALIDATION_ERROR",
    detail: "requestKey"
  });
  const refund = (rowId, reason)=>refundOrLog(admin, rowId, reason, "hlr", userId);
  const pricing = await currentHlrPrice(admin, true);
  const productCode = pricing.productCode;
  const priceUsdt = pricing.priceUsdt;
  const expected = body.expectedPriceUsdt == null ? null : Number(body.expectedPriceUsdt);
  if (expected !== null && (!Number.isFinite(expected) || isAbnormalIncrease(priceUsdt, expected))) {
    return json({
      ok: false,
      code: "PRICE_CHANGED",
      newPriceUsdt: priceUsdt
    });
  }
  const { data, error } = await admin.rpc("bitcall_begin_order", {
    p_user_id: userId,
    p_kind: "hlr",
    p_request_key: requestKey,
    p_product_ref: productCode,
    p_amount: priceUsdt,
    p_description: "HLR lookup"
  });
  if (error) {
    if (String(error.message).includes("INSUFFICIENT_BALANCE")) return json({
      ok: false,
      code: "INSUFFICIENT_BALANCE"
    });
    throw new ApiFail("DB_ERROR", String(error.message));
  }
  const row = data[0];
  const rowId = row.o_order_id;
  if (row.o_result) return json({
    ok: true,
    status: "completed",
    result: row.o_result,
    charged: 0
  });
  if (row.o_status === "refunded") return json({
    ok: false,
    code: "LOOKUP_FAILED"
  });
  const sinceMs = Date.parse(String(row.o_created_at)) - 60_000;
  // Store the number on the order so bitcall-reconcile can find it later.
  await admin.from(ORDERS).update({
    subject: number
  }).eq("id", rowId);
  if (row.o_status === "unknown") {
    const found = await reconcile(admin, number, sinceMs, rowId).catch(()=>null);
    if (!found) return json({
      ok: true,
      status: "pending_verification"
    });
    const result = normalizeResult(number, found.result);
    await admin.from(ORDERS).update({
      status: "completed",
      result,
      provider_order_id: found.jobId,
      updated_at: new Date().toISOString()
    }).eq("id", rowId);
    return json({
      ok: true,
      status: "completed",
      result,
      charged: priceUsdt
    });
  }
  const recheck = await currentHlrPrice(admin, true).catch(()=>null);
  if (!recheck || isAbnormalIncrease(recheck.priceUsdt, priceUsdt)) {
    const refunded = await refund(rowId, "PRICE_CHANGED");
    return json({
      ok: false,
      code: "PRICE_CHANGED",
      newPriceUsdt: recheck?.priceUsdt ?? null,
      status: refunded ? "refunded" : "refund_pending"
    });
  }
  try {
    const job = await bitcallRequest("POST", "/v1/hlr/lookups", {
      body: {
        lookupType: "hlr-single",
        productCode,
        number
      },
      timeoutMs: TIMEOUT_MS
    });
    const jobId = String(job.jobId ?? job.lookupId ?? job.id ?? "");
    if (job.status !== "completed" || !job.result) {
      const refunded = await refund(rowId, `hlr ${job.status ?? "no_result"}`);
      return json({
        ok: false,
        code: "LOOKUP_FAILED",
        detail: `status=${job.status}`,
        status: refunded ? "refunded" : "refund_pending"
      });
    }
    const result = normalizeResult(number, job.result);
    await admin.from(ORDERS).update({
      status: "completed",
      result,
      ...jobId ? {
        provider_order_id: jobId
      } : {},
      updated_at: new Date().toISOString()
    }).eq("id", rowId);
    return json({
      ok: true,
      status: "completed",
      result,
      charged: priceUsdt
    });
  } catch (e) {
    if (e instanceof BitcallDefiniteError) {
      const refunded = await refund(rowId, e.code);
      const code = e.code === "INSUFFICIENT_BALANCE" ? "PROVIDER_FUNDS" : e.code;
      return json({
        ok: false,
        code,
        detail: e.describe(),
        status: refunded ? "refunded" : "refund_pending"
      });
    }
    if (e instanceof BitcallUnknownOutcomeError) {
      await admin.from(ORDERS).update({
        status: "unknown",
        updated_at: new Date().toISOString()
      }).eq("id", rowId);
      const found = await reconcile(admin, number, sinceMs, rowId).catch(()=>null);
      if (!found) return json({
        ok: true,
        status: "pending_verification"
      });
      const result = normalizeResult(number, found.result);
      await admin.from(ORDERS).update({
        status: "completed",
        result,
        provider_order_id: found.jobId,
        updated_at: new Date().toISOString()
      }).eq("id", rowId);
      return json({
        ok: true,
        status: "completed",
        result,
        charged: priceUsdt
      });
    }
    // Any other failure after the provider was called may have bought a lookup.
    // Never leave the order pending and never refund blindly: mark it unknown so it can be reconciled.
    console.error("bitcall-hlr post-call failure:", e?.name, e?.message);
    await admin.from(ORDERS).update({
      status: "unknown",
      updated_at: new Date().toISOString()
    }).eq("id", rowId);
    return json({
      ok: true,
      status: "pending_verification"
    });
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
  const admin = adminClient();
  const userId = await requireUser(req, admin);
  if (!userId) return json({
    ok: false,
    code: "UNAUTHENTICATED"
  }, 401);
  let body;
  try {
    body = await req.json();
  } catch  {
    return json({
      ok: false,
      code: "VALIDATION_ERROR",
      detail: "body is not JSON"
    });
  }
  try {
    if (body.action === "config") {
      const p = await currentHlrPrice(admin);
      return json({
        ok: true,
        priceUsdt: p.priceUsdt
      });
    }
    if (body.action === "lookup" && await isGuest(req, admin)) return json({
      ok: false,
      code: "GUEST_NOT_ALLOWED"
    }, 403);
    if (body.action === "lookup") return await handleLookup(admin, userId, body);
    return json({
      ok: false,
      code: "VALIDATION_ERROR",
      detail: `unknown action "${body.action}"`
    });
  } catch (e) {
    if (e instanceof ApiFail) return json({
      ok: false,
      code: e.code,
      detail: e.detail
    });
    if (e instanceof PricingError) return json({
      ok: false,
      code: e.code,
      detail: e.detail
    });
    if (e instanceof BitcallDefiniteError) return json({
      ok: false,
      code: e.code,
      detail: e.describe()
    });
    console.error("bitcall-hlr failed:", e?.name, e?.message);
    return json({
      ok: false,
      code: "INTERNAL_ERROR",
      detail: String(e?.message ?? e)
    });
  }
});

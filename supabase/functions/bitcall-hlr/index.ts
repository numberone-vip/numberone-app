
// deno-lint-ignore-file no-explicit-any
// HLR number lookup via Bitcall (https://docs.bitcall.io/openapi/hlr/lookups/createLookup).
// Action: lookup. A single lookup returns its result inline. The docs say single lookups are NOT
// deduplicated, so this function never re-posts one: on an unknown outcome it reconciles instead.
import {
  adminClient, bitcallRequest, BitcallDefiniteError, BitcallUnknownOutcomeError,
  CORS, json, listAll, money, requireUser,
} from "../_shared/bitcall.ts";
import { appPriceBulk, costInUsd, getEurUsdRate, PricingError } from "../_shared/pricing.ts";

const TIMEOUT_MS = 20_000;
// Price tolerance: a live increase up to this share of the price shown is absorbed by the server (no refusal).
// Larger increases are refused and refunded. Set PRICE_TOLERANCE_PCT to change it (default 10).
const PRICE_TOLERANCE = Math.max(0, Number(Deno.env.get("PRICE_TOLERANCE_PCT") ?? "10") || 0) / 100;
function isAbnormalIncrease(newPrice, oldPrice) {
  return newPrice > oldPrice * (1 + PRICE_TOLERANCE) + 1e-9;
}
const ORDERS = "bitcall_service_orders";
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

class ApiFail extends Error {
  constructor(public readonly code: string, public readonly detail?: string) {
    super(code);
  }
}

/** Chosen HLR product and its provider cost, cached for an hour. HLR_PRODUCT_CODE pins one; otherwise the cheapest. */
let productCache: { at: number; productCode: string; amount: number; currency: string } | null = null;
async function resolveHlrProduct(fresh = false) {
  if (!fresh && productCache && Date.now() - productCache.at < 60 * 60_000) return productCache;
  const pinned = Deno.env.get("HLR_PRODUCT_CODE");
  const products = await listAll("/v1/hlr/products", {});
  const hlr = products.filter((p: any) => String(p.category ?? "hlr") === "hlr" && p.productCode);
  const chosen = pinned
    ? hlr.find((p: any) => p.productCode === pinned)
    : [...hlr].sort((a: any, b: any) => (money(a.price)?.amount ?? Infinity) - (money(b.price)?.amount ?? Infinity))[0];
  if (!chosen) throw new ApiFail("PRODUCT_UNAVAILABLE", "no matching hlr product on this account (GET /v1/hlr/products)");
  const m = money(chosen.price);
  if (!m || !Number.isFinite(m.amount)) throw new ApiFail("PRODUCT_UNAVAILABLE", "hlr product has no price");
  productCache = { at: Date.now(), productCode: String(chosen.productCode), amount: m.amount, currency: m.currency };
  return productCache;
}

/** Live HLR sell price from current cost, FX rate and the configured profit. */
async function currentHlrPrice(admin: any, fresh = false) {
  const product = await resolveHlrProduct(fresh);
  const fx = await getEurUsdRate(admin);
  const costUsd = costInUsd(product.amount, product.currency, fx.rate);
  // Sell price from the central formula (app_price_bulk). Margins are edited in app_pricing_config.
  const [priceUsdt] = await appPriceBulk(admin, "hlr", [costUsd]);
  return { priceUsdt, productCode: product.productCode };
}

/** Accepts 6 to 15 digits after an optional +, per the createLookup schema. Returns digits only. */
function normalizeNumber(raw: string): string | null {
  let s = raw.replace(/[\s\-().]/g, "");
  if (s.startsWith("00")) s = s.slice(2);
  if (s.startsWith("+")) s = s.slice(1);
  return /^[1-9]\d{5,14}$/.test(s) ? s : null;
}

/** Turns a Bitcall lookup result into the app's shape. Fields absent from the docs are null, not guessed. */
function normalizeResult(number: string, r: any) {
  const cs = String(r.connectivityStatus ?? "").toUpperCase();
  let status: "active" | "inactive" | "unknown" = "unknown";
  if (cs === "CONNECTED") status = "active";
  else if (/ABSENT|DISCONNECT|NOT_|INACTIVE|UNREACH/.test(cs)) status = "inactive";
  return {
    number,
    status,
    network: r.originalNetwork ?? r.currentNetwork ?? null,
    country: null, // not returned by the docs' result schema; derive from mccmnc in the UI if needed
    ported: typeof r.ported === "boolean" ? r.ported : null,
    roaming: typeof r.roaming === "boolean" ? r.roaming : null,
    mccmnc: r.mccmnc ?? null,
  };
}

async function refund(admin: any, rowId: string, reason: string) {
  await admin.rpc("bitcall_refund_order", { p_order_id: rowId, p_reason: reason });
}

/** Best-effort: finds a lookup for this number created after sinceMs in the account's recent history. */
async function reconcile(number: string, sinceMs: number): Promise<any | null> {
  const items = await bitcallRequest<any[]>("GET", "/v1/hlr/lookups", { query: { pageSize: 50 }, timeoutMs: TIMEOUT_MS });
  const recent = (Array.isArray(items) ? items : []).filter((l: any) => Date.parse(String(l.createdAt ?? "")) >= sinceMs);
  for (const l of recent) {
    const id = String(l.jobId ?? l.lookupId ?? l.id ?? "");
    if (!id) continue;
    const results = await bitcallRequest<any>("GET", `/v1/hlr/lookups/${encodeURIComponent(id)}/results`, { timeoutMs: TIMEOUT_MS }).catch(() => null);
    const rows: any[] = Array.isArray(results) ? results : (results?.items ?? []);
    const hit = rows.find((r: any) => String(r.number ?? "").replace(/^\+/, "") === number);
    if (hit) return hit.result ?? hit;
  }
  return null;
}

async function handleLookup(admin: any, userId: string, body: any) {
  const number = normalizeNumber(String(body.number ?? ""));
  const requestKey = String(body.requestKey ?? "");
  if (!number) return json({ ok: false, code: "INVALID_NUMBER" });
  if (!UUID_RE.test(requestKey)) return json({ ok: false, code: "VALIDATION_ERROR", detail: "requestKey" });

  // Live price (cache bypassed). A stale or changed price is refused before any debit.
  const pricing = await currentHlrPrice(admin, true);
  const productCode = pricing.productCode;
  const priceUsdt = pricing.priceUsdt;
  const expected = body.expectedPriceUsdt == null ? null : Number(body.expectedPriceUsdt);
  if (expected !== null && (!Number.isFinite(expected) || isAbnormalIncrease(priceUsdt, expected))) {
    return json({ ok: false, code: "PRICE_CHANGED", newPriceUsdt: priceUsdt });
  }

  const { data, error } = await admin.rpc("bitcall_begin_order", {
    p_user_id: userId, p_kind: "hlr", p_request_key: requestKey,
    p_product_ref: productCode, p_amount: priceUsdt, p_description: "HLR lookup",
  });
  if (error) {
    if (String(error.message).includes("INSUFFICIENT_BALANCE")) return json({ ok: false, code: "INSUFFICIENT_BALANCE" });
    throw new ApiFail("DB_ERROR", String(error.message));
  }
  const row = data[0];
  const rowId: string = row.o_order_id;

  if (row.o_result) return json({ ok: true, status: "completed", result: row.o_result, charged: 0 });
  if (row.o_status === "refunded") return json({ ok: false, code: "LOOKUP_FAILED" });

  const sinceMs = Date.parse(String(row.o_created_at)) - 60_000;

  if (row.o_status === "unknown") {
    // Earlier attempt timed out. Reconcile only; never re-post a single lookup.
    const found = await reconcile(number, sinceMs).catch(() => null);
    if (!found) return json({ ok: true, status: "pending_verification" });
    const result = normalizeResult(number, found);
    await admin.from(ORDERS).update({ status: "completed", result, updated_at: new Date().toISOString() }).eq("id", rowId);
    return json({ ok: true, status: "completed", result, charged: priceUsdt });
  }

  // Live re-check right before the provider call. The debit is already recorded, so a change refunds it.
  const recheck = await currentHlrPrice(admin, true).catch(() => null);
  if (!recheck || isAbnormalIncrease(recheck.priceUsdt, priceUsdt)) {
    await refund(admin, rowId, "PRICE_CHANGED");
    return json({ ok: false, code: "PRICE_CHANGED", newPriceUsdt: recheck?.priceUsdt ?? null, status: "refunded" });
  }
  try {
    const job = await bitcallRequest<any>("POST", "/v1/hlr/lookups", {
      body: { lookupType: "hlr-single", productCode, number },
      timeoutMs: TIMEOUT_MS,
    });
    if (job.status !== "completed" || !job.result) {
      await refund(admin, rowId, `hlr ${job.status ?? "no_result"}`);
      return json({ ok: false, code: "LOOKUP_FAILED", detail: `status=${job.status}` });
    }
    const result = normalizeResult(number, job.result);
    await admin.from(ORDERS).update({ status: "completed", result, updated_at: new Date().toISOString() }).eq("id", rowId);
    return json({ ok: true, status: "completed", result, charged: priceUsdt });
  } catch (e) {
    if (e instanceof BitcallDefiniteError) {
      await refund(admin, rowId, e.code);
      const code = e.code === "INSUFFICIENT_BALANCE" ? "PROVIDER_FUNDS" : e.code;
      return json({ ok: false, code, detail: e.describe() });
    }
    if (e instanceof BitcallUnknownOutcomeError) {
      await admin.from(ORDERS).update({ status: "unknown", updated_at: new Date().toISOString() }).eq("id", rowId);
      const found = await reconcile(number, sinceMs).catch(() => null);
      if (!found) return json({ ok: true, status: "pending_verification" });
      const result = normalizeResult(number, found);
      await admin.from(ORDERS).update({ status: "completed", result, updated_at: new Date().toISOString() }).eq("id", rowId);
      return json({ ok: true, status: "completed", result, charged: priceUsdt });
    }
    throw e;
  }
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return json({ ok: false, code: "METHOD_NOT_ALLOWED" }, 405);

  const admin = adminClient();
  const userId = await requireUser(req, admin);
  if (!userId) return json({ ok: false, code: "UNAUTHENTICATED" }, 401);

  let body: any;
  try {
    body = await req.json();
  } catch {
    return json({ ok: false, code: "VALIDATION_ERROR", detail: "body is not JSON" });
  }

  try {
    // Live price for the app: the screen shows this value instead of a hard-coded one.
    if (body.action === "config") {
      const p = await currentHlrPrice(admin);
      return json({ ok: true, priceUsdt: p.priceUsdt });
    }
    if (body.action === "lookup") return await handleLookup(admin, userId, body);
    return json({ ok: false, code: "VALIDATION_ERROR", detail: `unknown action "${body.action}"` });
  } catch (e) {
    if (e instanceof ApiFail) return json({ ok: false, code: e.code, detail: e.detail });
    if (e instanceof PricingError) return json({ ok: false, code: e.code, detail: e.detail });
    if (e instanceof BitcallDefiniteError) return json({ ok: false, code: e.code, detail: e.describe() });
    console.error("bitcall-hlr failed:", (e as Error)?.name, (e as Error)?.message);
    return json({ ok: false, code: "INTERNAL_ERROR", detail: String((e as any)?.message ?? e) });
  }
});

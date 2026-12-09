// deno-lint-ignore-file no-explicit-any
// HLR number lookup via Bitcall (https://docs.bitcall.io/openapi/hlr/lookups/createLookup).
// Action: lookup. A single lookup returns its result inline. The docs say single lookups are NOT
// deduplicated, so this function never re-posts one: on an unknown outcome it reconciles instead.
import {
  adminClient, bitcallRequest, BitcallDefiniteError, BitcallUnknownOutcomeError,
  CORS, json, listAll, money, requireUser,
} from "../_shared/bitcall.ts";

const TIMEOUT_MS = 20_000;
const ORDERS = "bitcall_service_orders";
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

// Our selling price comes from the HLR_PRICE_USDT secret and is read on every call, so a change
// in the secret applies without redeploying the app. The client never supplies it.
// Fail closed: a missing or invalid price is an error, never a silent default.
function getPriceUsdt(): number {
  const raw = Deno.env.get("HLR_PRICE_USDT");
  const price = Number(raw);
  if (!raw || !Number.isFinite(price) || price <= 0) {
    throw new ApiFail("PRICING_NOT_CONFIGURED", "Set HLR_PRICE_USDT (a positive USDT amount) in Supabase secrets");
  }
  return price;
}

class ApiFail extends Error {
  constructor(public readonly code: string, public readonly detail?: string) {
    super(code);
  }
}

/** Product code: HLR_PRODUCT_CODE if set, otherwise the cheapest hlr product on your account. */
let productCache: string | null = null;
async function resolveProductCode(): Promise<string> {
  const fromEnv = Deno.env.get("HLR_PRODUCT_CODE");
  if (fromEnv) return fromEnv;
  if (productCache) return productCache;
  const products = await listAll("/v1/hlr/products", {});
  const hlr = products
    .filter((p: any) => String(p.category ?? "hlr") === "hlr" && p.productCode)
    .sort((a: any, b: any) => (money(a.price)?.amount ?? Infinity) - (money(b.price)?.amount ?? Infinity));
  if (!hlr.length) throw new ApiFail("PRODUCT_UNAVAILABLE", "no hlr product on this account (GET /v1/hlr/products is empty)");
  productCache = String(hlr[0].productCode);
  return productCache;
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

  const productCode = await resolveProductCode();
  const priceUsdt = getPriceUsdt();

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
    if (body.action === "config") return json({ ok: true, priceUsdt: getPriceUsdt() });
    if (body.action === "lookup") return await handleLookup(admin, userId, body);
    return json({ ok: false, code: "VALIDATION_ERROR", detail: `unknown action "${body.action}"` });
  } catch (e) {
    if (e instanceof ApiFail) return json({ ok: false, code: e.code, detail: e.detail });
    if (e instanceof BitcallDefiniteError) return json({ ok: false, code: e.code, detail: e.describe() });
    console.error("bitcall-hlr failed:", (e as Error)?.name, (e as Error)?.message);
    return json({ ok: false, code: "INTERNAL_ERROR", detail: String((e as any)?.message ?? e) });
  }
});

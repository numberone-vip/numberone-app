
// deno-lint-ignore-file no-explicit-any
// Travel eSIM via Bitcall (https://docs.bitcall.io/docs/products/esim).
// Actions: plans | buy | status. Every response is HTTP 200 with { ok, code?, detail?, ... }
// so the app decodes one shape. Upstream failures keep their real Bitcall code and fields.
import {
  adminClient, bitcallRequest, BitcallDefiniteError, BitcallUnknownOutcomeError,
  CORS, json, listAll, money, num, requireUser,
} from "../_shared/bitcall.ts";
import { appPriceBulk, costInUsd, getEurUsdRate, PricingError } from "../_shared/pricing.ts";

const TIMEOUT_MS = 20_000;
// Price tolerance: a live increase up to this share of the price shown is absorbed by the server (no refusal).
// Larger increases are refused and refunded. Set PRICE_TOLERANCE_PCT to change it (default 10).
const PRICE_TOLERANCE = Math.max(0, Number(Deno.env.get("PRICE_TOLERANCE_PCT") ?? "10") || 0) / 100;
function isAbnormalIncrease(newPrice, oldPrice) {
  return newPrice > oldPrice * (1 + PRICE_TOLERANCE) + 1e-9;
}
const PLAN_ID_RE = /^pln_[A-Za-z0-9_-]{20,128}$/; // from the createEsimOrder schema
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ORDERS = "bitcall_service_orders";

// UI region key -> how the catalog identifies it.
// Countries are matched against GET /v1/esim/countries (code + name); regions against GET /v1/esim/regions (name).
const COUNTRY_KEYS: Record<string, { codes: string[]; names: string[] }> = {
  "Turkey": { codes: ["TR"], names: ["turkey", "türkiye", "turkiye"] },
  "UAE": { codes: ["AE"], names: ["united arab emirates", "uae"] },
  "Saudi Arabia": { codes: ["SA"], names: ["saudi arabia"] },
};
const REGION_KEYS: Record<string, RegExp> = {
  "Europe": /europe/i,
  "Global": /^global/i,
};

class ApiFail extends Error {
  constructor(public readonly code: string, public readonly detail?: string) {
    super(code);
  }
}

// ------------------------------------------------------------ catalog ----

// Small in-memory cache per function instance: catalog resolution is slow and changes rarely.
let resolvedCache: { at: number; map: Record<string, { query: string; countryCodes?: string[] }> } | null = null;

/** Returns, for each UI key, the exact `region` query value the plans endpoint accepts. */
async function resolveRegionQueries(): Promise<Record<string, { query: string; countryCodes?: string[] }>> {
  if (resolvedCache && Date.now() - resolvedCache.at < 10 * 60_000) return resolvedCache.map;

  const countries = await listAll("/v1/esim/countries", {});
  const regions = await listAll("/v1/esim/regions", {});
  const map: Record<string, { query: string; countryCodes?: string[] }> = {};

  for (const [key, spec] of Object.entries(COUNTRY_KEYS)) {
    const hit = countries.find((c: any) =>
      spec.codes.includes(String(c.code ?? "").toUpperCase()) ||
      spec.names.includes(String(c.name ?? "").toLowerCase()));
    if (hit) map[key] = { query: String(hit.region ?? hit.name), countryCodes: spec.codes };
  }
  for (const [key, re] of Object.entries(REGION_KEYS)) {
    const hit = regions
      .map((r: any) => String(r.name ?? ""))
      .filter((n) => re.test(n))
      .sort((a, b) => a.length - b.length)[0];
    if (hit) map[key] = { query: hit };
  }

  resolvedCache = { at: Date.now(), map };
  return map;
}

function normPlan(p: any, priceUsdt: number) {
  const dataMb = num(p.dataMb);
  return {
    planId: String(p.planId ?? ""),
    name: String(p.name ?? p.planId ?? ""),
    region: String(p.region ?? ""),
    countryCode: String(p.countryCode ?? ""),
    countries: Array.isArray(p.countries) ? p.countries.map(String) : [],
    dataGb: p.unlimitedData ? 0 : dataMb / 1024,
    validityDays: num(p.validityDays),
    priceUsdt,
    priceCurrency: String(p.price?.currency ?? ""),
  };
}

async function listPlans(admin: any, regionKey: string) {
  const map = await resolveRegionQueries();
  const target = map[regionKey];
  if (!target) {
    const countries = await listAll("/v1/esim/countries", {}).catch(() => []);
    const regions = await listAll("/v1/esim/regions", {}).catch(() => []);
    throw new ApiFail(
      "REGION_NOT_FOUND",
      `no catalog match for "${regionKey}". regions=${regions.slice(0, 15).map((r: any) => r.name).join(" | ")}; ` +
      `countries=${countries.slice(0, 15).map((c: any) => `${c.code}:${c.name}`).join(" | ")}`,
    );
  }

  const fx = await getEurUsdRate(admin);
  const raw = await listAll("/v1/esim/plans", { region: target.query, sort: "price_asc" });
  // Provider cost -> USD at the live rate -> central sell formula (SQL), in one batch.
  const costs = raw.map((p: any) => {
    const m = money(p.price);
    if (!m || !Number.isFinite(m.amount)) throw new ApiFail("PLAN_PRICE_INVALID", "price is not a Money object");
    return costInUsd(m.amount, m.currency, fx.rate);
  });
  const prices = await appPriceBulk(admin, "esim", costs);
  const plans = raw.map((p: any, i: number) => normPlan(p, prices[i]));
  const filtered = target.countryCodes
    ? plans.filter((p) => target.countryCodes!.includes(p.countryCode) || p.countries.some((c: string) => target.countryCodes!.includes(c)))
    : plans;
  return filtered.filter((p) => p.planId);
}

// ---------------------------------------------------- provider orders ----

function parseSmdpAddress(activationCode: string): string | null {
  // Format from the docs: LPA:1$<SM-DP+ address>$<matching id>
  const parts = activationCode.split("$");
  return activationCode.startsWith("LPA:1$") && parts[1] ? parts[1] : null;
}

type Settlement =
  | { state: "delivered"; orderId: string; iccid: string; activationCode: string; smdpAddress: string | null; appleInstallUrl: string | null }
  | { state: "provisioning"; orderId: string; status: string }
  | { state: "failed"; orderId: string; status: string }
  | { state: "review"; orderId: string; status: string };

async function resolveProviderOrder(providerOrderId: string): Promise<Settlement> {
  const o = await bitcallRequest<any>("GET", `/v1/esim/orders/${encodeURIComponent(providerOrderId)}`, { timeoutMs: TIMEOUT_MS });
  const status = String(o.status ?? "");

  if (status === "delivered" || status === "partially_delivered") {
    const esim = Array.isArray(o.esims) ? o.esims[0] : undefined;
    if (esim?.iccid) {
      // The order response may already carry the credential; the profile endpoint is the documented source.
      let activationCode = String(esim.activationCode ?? "");
      let appleInstallUrl: string | null = null;
      if (!activationCode) {
        const profile = await bitcallRequest<any>("GET", `/v1/esim/profiles/${encodeURIComponent(esim.iccid)}`, { timeoutMs: TIMEOUT_MS });
        activationCode = String(profile.activationCode ?? "");
        appleInstallUrl = profile.appleInstallUrl ?? null;
      }
      return {
        state: "delivered",
        orderId: providerOrderId,
        iccid: String(esim.iccid),
        activationCode,
        smdpAddress: parseSmdpAddress(activationCode),
        appleInstallUrl,
      };
    }
  }
  if (status === "failed" || status === "cancelled" || status === "refunded") {
    return { state: "failed", orderId: providerOrderId, status };
  }
  if (status === "refund_pending" || status === "requires_review") {
    return { state: "review", orderId: providerOrderId, status };
  }
  return { state: "provisioning", orderId: providerOrderId, status };
}

async function pollUntilSettled(providerOrderId: string, budgetMs = 25_000): Promise<Settlement> {
  const deadline = Date.now() + budgetMs;
  while (true) {
    const s = await resolveProviderOrder(providerOrderId);
    if (s.state !== "provisioning" || Date.now() > deadline) return s;
    await new Promise((r) => setTimeout(r, 2_500));
  }
}

/** Finds an order created by an earlier attempt that never recorded its id. Matches on planId and time. */
async function findRecentProviderOrder(planId: string, sinceMs: number): Promise<string | null> {
  const items = await bitcallRequest<any[]>("GET", "/v1/esim/orders", { query: { pageSize: 50 }, timeoutMs: TIMEOUT_MS });
  const list = Array.isArray(items) ? items : [];
  const hit = list.find((o: any) => o.planId === planId && Date.parse(String(o.createdAt ?? "")) >= sinceMs);
  return hit ? String(hit.orderId ?? hit.id) : null;
}

// --------------------------------------------------------- our state ----

async function applySettlement(admin: any, orderRowId: string, s: Settlement) {
  const now = new Date().toISOString();
  if (s.state === "delivered") {
    await admin.from(ORDERS).update({ status: "delivered", updated_at: now }).eq("id", orderRowId);
  } else if (s.state === "failed") {
    await admin.rpc("bitcall_refund_order", { p_order_id: orderRowId, p_reason: `esim ${s.status}` });
  } else if (s.state === "review") {
    await admin.from(ORDERS).update({ status: "unknown", updated_at: now }).eq("id", orderRowId);
  } else {
    await admin.from(ORDERS).update({ status: "provisioning", updated_at: now }).eq("id", orderRowId);
  }
}

function toResponse(orderRowId: string, s: Settlement) {
  switch (s.state) {
    case "delivered":
      return {
        ok: true, status: "delivered", orderId: orderRowId, iccid: s.iccid,
        activationCode: s.activationCode, smdpAddress: s.smdpAddress, appleInstallUrl: s.appleInstallUrl,
      };
    case "provisioning":
      return { ok: true, status: "provisioning", orderId: orderRowId };
    case "review":
      return { ok: true, status: "review", orderId: orderRowId };
    case "failed":
      return { ok: false, code: "ORDER_FAILED", orderId: orderRowId, status: "refunded" };
  }
}

// ------------------------------------------------------------ handlers ----

/** Maps a Bitcall refusal to the code the app shows. Provider balance is our problem, not the user's. */
function mapProviderRefusal(e: BitcallDefiniteError): string {
  if (e.code === "INSUFFICIENT_BALANCE") return "PROVIDER_FUNDS";
  if (e.code === "PRODUCT_UNAVAILABLE") return "PRODUCT_UNAVAILABLE";
  return e.code;
}

async function handleBuy(admin: any, userId: string, body: any) {
  const planId = String(body.planId ?? "");
  const region = String(body.region ?? "");
  const requestKey = String(body.requestKey ?? "");
  const expected = num(body.expectedPriceUsdt);
  if (!PLAN_ID_RE.test(planId) || !(region in REGION_KEYS || region in COUNTRY_KEYS) || !UUID_RE.test(requestKey) || expected <= 0) {
    throw new ApiFail("VALIDATION_ERROR", "planId / region / requestKey / expectedPriceUsdt");
  }

  // Price is read from the provider now, never trusted from the client.
  const plan = (await listPlans(admin, region)).find((p) => p.planId === planId);
  if (!plan) return json({ ok: false, code: "PLAN_NOT_FOUND" });
  if (isAbnormalIncrease(plan.priceUsdt, expected)) {
    return json({ ok: false, code: "PRICE_CHANGED", newPriceUsdt: plan.priceUsdt });
  }

  const { data, error } = await admin.rpc("bitcall_begin_order", {
    p_user_id: userId, p_kind: "esim", p_request_key: requestKey,
    p_product_ref: planId, p_amount: plan.priceUsdt, p_description: `eSIM: ${plan.name}`,
  });
  if (error) {
    if (String(error.message).includes("INSUFFICIENT_BALANCE")) return json({ ok: false, code: "INSUFFICIENT_BALANCE" });
    throw new ApiFail("DB_ERROR", String(error.message));
  }
  const row = data[0];
  const rowId: string = row.o_order_id;

  if (row.o_status === "refunded") return json({ ok: false, code: "ORDER_FAILED", orderId: rowId, status: "refunded" });

  let providerId: string | null = row.o_provider_order_id ?? null;
  const sinceMs = Date.parse(String(row.o_created_at)) - 60_000;

  if (!providerId) {
    if (row.o_status === "unknown") {
      // A previous attempt timed out: reconcile only, never resend the purchase.
      providerId = await findRecentProviderOrder(planId, sinceMs).catch(() => null);
      if (!providerId) return json({ ok: true, status: "pending_verification", orderId: rowId });
    } else {
      // Debited but never placed (or placed by a crashed attempt): reconcile, then place once.
      providerId = await findRecentProviderOrder(planId, sinceMs).catch(() => null);
      if (!providerId) {
        // Live re-check at execution: the price must still equal the debited price before anything is bought.
        const live = (await listPlans(admin, region)).find((p) => p.planId === planId);
        if (!live || isAbnormalIncrease(live.priceUsdt, plan.priceUsdt)) {
          await admin.rpc("bitcall_refund_order", { p_order_id: rowId, p_reason: "PRICE_CHANGED" });
          return json({ ok: false, code: "PRICE_CHANGED", newPriceUsdt: live?.priceUsdt ?? null, orderId: rowId, status: "refunded" });
        }
        try {
          const created = await bitcallRequest<any>("POST", "/v1/esim/orders", { body: { planId }, timeoutMs: TIMEOUT_MS });
          providerId = String(created.orderId);
        } catch (e) {
          if (e instanceof BitcallDefiniteError) {
            await admin.rpc("bitcall_refund_order", { p_order_id: rowId, p_reason: e.code });
            return json({ ok: false, code: mapProviderRefusal(e), detail: e.describe(), orderId: rowId, status: "refunded" });
          }
          if (e instanceof BitcallUnknownOutcomeError) {
            await admin.from(ORDERS).update({ status: "unknown", updated_at: new Date().toISOString() }).eq("id", rowId);
            return json({ ok: true, status: "pending_verification", orderId: rowId });
          }
          throw e;
        }
      }
    }
    await admin.from(ORDERS).update({
      provider_order_id: providerId, status: "provisioning", updated_at: new Date().toISOString(),
    }).eq("id", rowId);
  }

  const settlement = await pollUntilSettled(providerId!);
  await applySettlement(admin, rowId, settlement);
  return json(toResponse(rowId, settlement));
}

async function handleStatus(admin: any, userId: string, body: any) {
  const orderId = String(body.orderId ?? "");
  if (!UUID_RE.test(orderId)) throw new ApiFail("VALIDATION_ERROR", "orderId");

  const { data: row } = await admin.from(ORDERS).select("*").eq("id", orderId).eq("user_id", userId).eq("kind", "esim").maybeSingle();
  if (!row) return json({ ok: false, code: "NOT_FOUND" });
  if (row.status === "refunded") return json({ ok: false, code: "ORDER_FAILED", orderId, status: "refunded" });
  if (!row.provider_order_id) return json({ ok: true, status: "pending_verification", orderId });

  const s = await pollUntilSettled(row.provider_order_id, 10_000);
  await applySettlement(admin, orderId, s);
  return json(toResponse(orderId, s));
}

// ----------------------------------------------------------------- serve ----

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
    switch (body.action) {
      case "plans": {
        const region = String(body.region ?? "");
        if (!(region in REGION_KEYS || region in COUNTRY_KEYS)) {
          return json({ ok: false, code: "VALIDATION_ERROR", detail: `unknown region key "${region}"` });
        }
        return json({ ok: true, plans: await listPlans(admin, region) });
      }
      case "buy":
        return await handleBuy(admin, userId, body);
      case "status":
        return await handleStatus(admin, userId, body);
      default:
        return json({ ok: false, code: "VALIDATION_ERROR", detail: `unknown action "${body.action}"` });
    }
  } catch (e) {
    if (e instanceof ApiFail) return json({ ok: false, code: e.code, detail: e.detail });
    if (e instanceof PricingError) return json({ ok: false, code: e.code, detail: e.detail });
    if (e instanceof BitcallDefiniteError) return json({ ok: false, code: mapProviderRefusal(e), detail: e.describe() });
    if (e instanceof BitcallUnknownOutcomeError) return json({ ok: false, code: "PROVIDER_TIMEOUT", detail: e.message });
    // Never log activation codes or secrets.
    console.error("bitcall-esim failed:", (e as Error)?.name, (e as Error)?.message);
    return json({ ok: false, code: "INTERNAL_ERROR", detail: String((e as any)?.message ?? e) });
  }
});

// deno-lint-ignore-file no-explicit-any
// Travel eSIM via Bitcall. Actions: plans | buy | status.
// Every response is HTTP 200 with { ok, code?, ... } so the app decodes one shape.
import {
  adminClient, bitcallRequest, BitcallDefiniteError, BitcallUnknownOutcomeError,
  CORS, json, num, requireUser,
} from "../_shared/bitcall.ts";

const TIMEOUT_MS = 20_000;
const REGIONS = new Set(["Europe", "Turkey", "UAE", "Saudi Arabia", "Global"]);
const PLAN_ID_RE = /^pln_[A-Za-z0-9_-]{8,128}$/;
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ORDERS = "bitcall_service_orders";

// ---------------------------------------------------------------- plans ----

function normPlan(p: any) {
  return {
    planId: String(p.planId ?? ""),
    name: String(p.name ?? p.title ?? p.planId ?? ""),
    region: String(p.region ?? ""),
    dataGb: num(p.dataGb ?? p.data_gb ?? p.dataGB),
    validityDays: num(p.validityDays ?? p.validity_days ?? p.days),
    // ASSUMPTION: confirm the price field name against the eSIM API reference.
    priceUsdt: num(p.priceUsdt ?? p.price ?? p.sellPrice ?? p.amount),
  };
}

async function listPlans(region: string) {
  const all: any[] = [];
  for (let page = 1; page <= 5; page++) {
    const batch = await bitcallRequest<any>("GET", "/v1/esim/plans", {
      query: { region, page, pageSize: 100 },
      timeoutMs: TIMEOUT_MS,
    });
    const items: any[] = Array.isArray(batch) ? batch : (batch.plans ?? batch.items ?? []);
    all.push(...items);
    if (items.length < 100) break;
  }
  return all.map(normPlan).filter((p) => p.planId);
}

// ------------------------------------------------------- provider orders ----

function parseSmdpAddress(activationCode: string): string | null {
  // Format: LPA:1$<SM-DP+ address>$<matching id>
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
    const iccid = o.esims?.[0]?.iccid;
    if (iccid) {
      const profile = await bitcallRequest<any>("GET", `/v1/esim/profiles/${encodeURIComponent(iccid)}`, { timeoutMs: TIMEOUT_MS });
      const activationCode = String(profile.activationCode ?? "");
      return {
        state: "delivered",
        orderId: providerOrderId,
        iccid: String(iccid),
        activationCode,
        smdpAddress: parseSmdpAddress(activationCode),
        appleInstallUrl: profile.appleInstallUrl ?? null,
      };
    }
  }
  // Nothing was delivered and Bitcall will not deliver it: refund the user.
  if (status === "failed" || status === "cancelled" || status === "refunded") {
    return { state: "failed", orderId: providerOrderId, status };
  }
  // Money is in a dispute or flagged: never refund automatically, hand to support.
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

/** Find an order placed by an earlier attempt that never recorded its id. */
async function findRecentProviderOrder(planId: string, sinceMs: number): Promise<string | null> {
  const list = await bitcallRequest<any>("GET", "/v1/esim/orders", { query: { pageSize: 20 }, timeoutMs: TIMEOUT_MS });
  const items: any[] = Array.isArray(list) ? list : (list.orders ?? list.items ?? []);
  const hit = items.find((o) => o.planId === planId && Date.parse(String(o.createdAt ?? "")) >= sinceMs);
  return hit ? String(hit.orderId ?? hit.id) : null;
}

// ------------------------------------------------------- our order state ----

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

// ------------------------------------------------------------- handlers ----

async function handleBuy(admin: any, userId: string, body: any) {
  const planId = String(body.planId ?? "");
  const region = String(body.region ?? "");
  const requestKey = String(body.requestKey ?? "");
  const expected = num(body.expectedPriceUsdt);
  if (!PLAN_ID_RE.test(planId) || !REGIONS.has(region) || !UUID_RE.test(requestKey) || expected <= 0) {
    return json({ ok: false, code: "VALIDATION_ERROR" });
  }

  // Price is read from the provider now, never trusted from the client.
  const plan = (await listPlans(region)).find((p) => p.planId === planId);
  if (!plan) return json({ ok: false, code: "PLAN_NOT_FOUND" });
  if (Math.abs(plan.priceUsdt - expected) > 0.0001) {
    return json({ ok: false, code: "PRICE_CHANGED", newPriceUsdt: plan.priceUsdt });
  }

  // Atomic: order row + wallet debit. Replays return the existing row, debit nothing.
  const { data, error } = await admin.rpc("bitcall_begin_order", {
    p_user_id: userId, p_kind: "esim", p_request_key: requestKey,
    p_product_ref: planId, p_amount: plan.priceUsdt, p_description: `eSIM: ${plan.name}`,
  });
  if (error) {
    if (String(error.message).includes("INSUFFICIENT_BALANCE")) return json({ ok: false, code: "INSUFFICIENT_BALANCE" });
    throw error;
  }
  const row = data[0];
  const rowId: string = row.o_order_id;

  if (row.o_status === "refunded") return json({ ok: false, code: "ORDER_FAILED", orderId: rowId, status: "refunded" });

  let providerId: string | null = row.o_provider_order_id ?? null;

  if (!providerId) {
    const createdAtMs = Date.parse(String(row.o_created_at)) - 60_000;

    if (row.o_status === "unknown") {
      // A previous attempt timed out. Reconcile only: never resend the purchase.
      providerId = await findRecentProviderOrder(planId, createdAtMs).catch(() => null);
      if (!providerId) return json({ ok: true, status: "pending_verification", orderId: rowId });
    } else if (!row.o_created && row.o_status !== "debited") {
      return json({ ok: true, status: "pending_verification", orderId: rowId });
    } else {
      // Debited but never placed (or placed by a crashed attempt): reconcile, then place once.
      providerId = await findRecentProviderOrder(planId, createdAtMs).catch(() => null);
      if (!providerId) {
        try {
          const created = await bitcallRequest<any>("POST", "/v1/esim/orders", { body: { planId }, timeoutMs: TIMEOUT_MS });
          providerId = String(created.orderId ?? created.id);
        } catch (e) {
          if (e instanceof BitcallDefiniteError) {
            // Bitcall refused before selling anything: refund now.
            await admin.rpc("bitcall_refund_order", { p_order_id: rowId, p_reason: e.code });
            return json({ ok: false, code: e.code === "INSUFFICIENT_BALANCE" ? "PRODUCT_UNAVAILABLE" : e.code, orderId: rowId, status: "refunded" });
          }
          if (e instanceof BitcallUnknownOutcomeError) {
            // Outcome unknown: keep the debit, mark for reconciliation, never retry the purchase.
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
  if (!UUID_RE.test(orderId)) return json({ ok: false, code: "VALIDATION_ERROR" });

  const { data: row } = await admin.from(ORDERS).select("*").eq("id", orderId).eq("user_id", userId).eq("kind", "esim").maybeSingle();
  if (!row) return json({ ok: false, code: "NOT_FOUND" });
  if (row.status === "refunded") return json({ ok: false, code: "ORDER_FAILED", orderId, status: "refunded" });
  if (row.status === "delivered" && row.provider_order_id) {
    // Delivered orders are re-read from Bitcall: the credential is never stored in our database.
    const s = await pollUntilSettled(row.provider_order_id, 10_000);
    return json(toResponse(orderId, s));
  }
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
    return json({ ok: false, code: "VALIDATION_ERROR" });
  }

  try {
    switch (body.action) {
      case "plans": {
        const region = String(body.region ?? "");
        if (!REGIONS.has(region)) return json({ ok: false, code: "VALIDATION_ERROR" });
        return json({ ok: true, plans: await listPlans(region) });
      }
      case "buy":
        return await handleBuy(admin, userId, body);
      case "status":
        return await handleStatus(admin, userId, body);
      default:
        return json({ ok: false, code: "VALIDATION_ERROR" });
    }
  } catch (e) {
    // Never log activation codes or secrets. Log only the class and code.
    console.error("bitcall-esim failed:", e instanceof BitcallDefiniteError ? e.code : (e as Error)?.name);
    if (e instanceof BitcallUnknownOutcomeError) return json({ ok: false, code: "PROVIDER_TIMEOUT" });
    return json({ ok: false, code: "INTERNAL_ERROR", detail: String((e as any)?.message ?? e) });
  }
});

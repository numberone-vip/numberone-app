// deno-lint-ignore-file no-explicit-any
// HLR number lookup via Bitcall. Action: lookup.
// Bitcall does NOT deduplicate single lookups, so this function never re-posts one.
// If the outcome is unknown it reconciles against the lookup history instead.
import {
  adminClient, bitcallRequest, BitcallDefiniteError, BitcallUnknownOutcomeError,
  CORS, json, requireUser,
} from "../_shared/bitcall.ts";

const TIMEOUT_MS = 20_000;
const ORDERS = "bitcall_service_orders";
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

// Our selling price, fixed on the server. The client never supplies it.
const PRICE_USDT = 0.05;
// ASSUMPTION: product code from the HLR docs example. Confirm it against GET /v1/hlr/products.
const PRODUCT_CODE = "hlr:V11";

function normalizeNumber(raw: string): string | null {
  let s = raw.replace(/[\s\-().]/g, "");
  if (s.startsWith("00")) s = s.slice(2);
  if (s.startsWith("+")) s = s.slice(1);
  return /^[1-9]\d{6,14}$/.test(s) ? s : null;
}

function normalizeResult(number: string, r: any) {
  const cs = String(r.connectivityStatus ?? "").toUpperCase();
  let status: "active" | "inactive" | "unknown" = "unknown";
  if (cs.includes("CONNECT") && !/NOT|DISCONNECT|ABSENT|INACTIVE/.test(cs)) status = "active";
  else if (/ABSENT|DISCONNECT|NOT|INACTIVE|UNREACH/.test(cs)) status = "inactive";

  const bool = (v: unknown) => (typeof v === "boolean" ? v : null);
  return {
    number,
    status,
    network: r.currentNetwork ?? r.originalNetwork ?? null,
    country: r.country ?? r.countryName ?? null,
    ported: bool(r.ported),
    // ASSUMPTION: roaming field name. Confirm against the HLR API reference schema.
    roaming: bool(r.roaming) ?? bool(r.isRoaming),
  };
}

async function refund(admin: any, rowId: string, reason: string) {
  await admin.rpc("bitcall_refund_order", { p_order_id: rowId, p_reason: reason });
}

async function reconcile(number: string, sinceMs: number) {
  const list = await bitcallRequest<any>("GET", "/v1/hlr/lookups", {
    query: { pageSize: 20 }, timeoutMs: TIMEOUT_MS,
  });
  const items: any[] = Array.isArray(list) ? list : (list.lookups ?? list.items ?? []);
  const hit = items.find((l) => {
    const numbers: string[] = Array.isArray(l.numbers) ? l.numbers : [l.number];
    return numbers.includes(number) && Date.parse(String(l.createdAt ?? "")) >= sinceMs;
  });
  if (!hit) return null;
  const id = hit.lookupId ?? hit.jobId ?? hit.id;
  const job = await bitcallRequest<any>("GET", `/v1/hlr/lookups/${encodeURIComponent(String(id))}`, { timeoutMs: TIMEOUT_MS });
  return job?.result ? job : null;
}

async function handleLookup(admin: any, userId: string, body: any) {
  const number = normalizeNumber(String(body.number ?? ""));
  const requestKey = String(body.requestKey ?? "");
  if (!number) return json({ ok: false, code: "INVALID_NUMBER" });
  if (!UUID_RE.test(requestKey)) return json({ ok: false, code: "VALIDATION_ERROR" });

  const { data, error } = await admin.rpc("bitcall_begin_order", {
    p_user_id: userId, p_kind: "hlr", p_request_key: requestKey,
    p_product_ref: PRODUCT_CODE, p_amount: PRICE_USDT, p_description: "HLR lookup",
  });
  if (error) {
    if (String(error.message).includes("INSUFFICIENT_BALANCE")) return json({ ok: false, code: "INSUFFICIENT_BALANCE" });
    throw error;
  }
  const row = data[0];
  const rowId: string = row.o_order_id;

  // Replay of a finished lookup: return the stored result, charge nothing.
  if (row.o_result) return json({ ok: true, status: "completed", result: row.o_result, charged: 0 });
  if (row.o_status === "refunded") return json({ ok: false, code: "LOOKUP_FAILED" });

  const sinceMs = Date.parse(String(row.o_created_at)) - 60_000;

  // A previous attempt timed out: reconcile only, never re-post a single lookup.
  if (row.o_status === "unknown") {
    const job = await reconcile(number, sinceMs).catch(() => null);
    if (!job) return json({ ok: true, status: "pending_verification" });
    const result = normalizeResult(number, job.result);
    await admin.from(ORDERS).update({ status: "completed", result, updated_at: new Date().toISOString() }).eq("id", rowId);
    return json({ ok: true, status: "completed", result, charged: PRICE_USDT });
  }

  try {
    const job = await bitcallRequest<any>("POST", "/v1/hlr/lookups", {
      body: { lookupType: "hlr-single", productCode: PRODUCT_CODE, number },
      timeoutMs: TIMEOUT_MS,
    });
    if (job.status !== "completed" || !job.result) {
      await refund(admin, rowId, `hlr ${job.status ?? "no_result"}`);
      return json({ ok: false, code: "LOOKUP_FAILED" });
    }
    const result = normalizeResult(number, job.result);
    await admin.from(ORDERS).update({ status: "completed", result, updated_at: new Date().toISOString() }).eq("id", rowId);
    return json({ ok: true, status: "completed", result, charged: PRICE_USDT });
  } catch (e) {
    if (e instanceof BitcallDefiniteError) {
      // Bitcall refused: nothing was queued or billed on its side. Refund us.
      await refund(admin, rowId, e.code);
      return json({ ok: false, code: e.code === "INSUFFICIENT_BALANCE" ? "PRODUCT_UNAVAILABLE" : e.code });
    }
    if (e instanceof BitcallUnknownOutcomeError) {
      await admin.from(ORDERS).update({ status: "unknown", updated_at: new Date().toISOString() }).eq("id", rowId);
      const job = await reconcile(number, sinceMs).catch(() => null);
      if (!job) return json({ ok: true, status: "pending_verification" });
      const result = normalizeResult(number, job.result);
      await admin.from(ORDERS).update({ status: "completed", result, updated_at: new Date().toISOString() }).eq("id", rowId);
      return json({ ok: true, status: "completed", result, charged: PRICE_USDT });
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
    return json({ ok: false, code: "VALIDATION_ERROR" });
  }

  try {
    if (body.action === "lookup") return await handleLookup(admin, userId, body);
    return json({ ok: false, code: "VALIDATION_ERROR" });
  } catch (e) {
    console.error("bitcall-hlr failed:", e instanceof BitcallDefiniteError ? e.code : (e as Error)?.name);
    return json({ ok: false, code: "INTERNAL_ERROR" });
  }
});

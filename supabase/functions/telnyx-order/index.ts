import "jsr:@supabase/functions-js/edge-runtime.d.ts";
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST,OPTIONS"
};
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...cors,
      "Content-Type": "application/json"
    }
  });
const SUPABASE_URL = Deno.env.get("SUPABASE_URL");
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY");
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELNYX_PROFILE_ID = Deno.env.get("TELNYX_MESSAGING_PROFILE_ID") ?? "";
// Optional: only sent when configured. Not required by this code path.
const TELNYX_CONNECTION_ID = (Deno.env.get("TELNYX_CONNECTION_ID") ?? "").trim() || "3102896174525318654";
const TELNYX_BASE = "https://api.telnyx.com/v2";
// Telnyx inventory lookups for Swiss local numbers can take longer than 4s; 12s avoids false timeouts.
const LOOKUP_TIMEOUT_MS = 12000;
const ORDER_TIMEOUT_MS = 20000;
const PERIOD_DAYS = 30;
// Same set as telnyx-search-numbers: instant purchase is enabled for these countries only.
const DIRECT_COUNTRIES = [
  "US",
  "CA",
  "GB",
  "AU",
  "CH"
];
const FALLBACK_COST = {
  US: 1.0,
  AU: 1.5,
  CH: 1.5
};
const FULL_NUMBER = /^\+[1-9]\d{7,14}$/;
const UPSTREAM_LIMIT = 50;
// Only numbers Telnyx says can be reserved, and not already held for our account.
// quickship is not used: it only applies to US toll-free numbers.
const RESERVABLE_FILTERS = "&filter[reservable]=true&filter[exclude_held_numbers]=true";
const AVAILABILITY_TIMEOUT_MS = 4000;
const money = (n)=>Math.round(n * 100) / 100;
// Pricing (agreed formula): see telnyx-search-numbers. Same arithmetic here so the price shown equals the price charged.
// US numbers use fixed prices (set in app_price_bulk): setup 1.00 USDT, monthly 1.50 USDT.
const DISCOUNT_BY_MONTHS = { 1: 0, 3: 10, 6: 15, 12: 20 };
const NETWORK_BUFFER_USD = Math.max(0, Number(Deno.env.get("TELNYX_NETWORK_BUFFER_USD") ?? "0") || 0);
const ceilCent = (x)=>Math.ceil(x * 100 - 1e-9) / 100;
function providerParts(n, fallback) {
  const cc = String(n?.country_code ?? "").toUpperCase();
  const smsMrc = (cc === "US" || cc === "CA") ? 0.10 : 0.0;
  const monthly = Number(n?.cost_information?.monthly_cost) + smsMrc;
  const upfront = Number(n?.cost_information?.upfront_cost);
  const m = Number.isFinite(monthly) && monthly > 0 ? monthly : fallback;
  const extra = Number.isFinite(upfront) && upfront > 0 ? Math.max(1.0, upfront) : 1.0;
  return { monthlyCost: ceilCent(m), oneTimeCost: ceilCent(extra + NETWORK_BUFFER_USD) };
}
function billUsdt(upfront, monthly, months) {
  return ceilCent(upfront + monthly * months * (1 - DISCOUNT_BY_MONTHS[months] / 100));
}
const fail = (code, message, telnyx_status = null, telnyx_detail = null)=>({
    code,
    message,
    telnyx_status,
    telnyx_detail
  });
function telnyxDetailOf(data, text) {
  const first = data?.errors?.[0];
  const d = first?.detail ?? first?.title ?? (text ? text.slice(0, 300) : null);
  return d ? String(d).slice(0, 300) : null;
}
async function call(url, init) {
  const res = await fetch(url, init);
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch  {
    data = text;
  }
  const response_headers = {};
  for (const name of [
    "content-type",
    "date",
    "x-request-id",
    "telnyx-request-id"
  ]){
    const value = res.headers.get(name);
    if (value) response_headers[name] = value;
  }
  return {
    ok: res.ok,
    status: res.status,
    data,
    raw: text,
    response_headers
  };
}
const dbHeaders = {
  apikey: SERVICE_KEY,
  Authorization: `Bearer ${SERVICE_KEY}`,
  "Content-Type": "application/json"
};
function db(method, path, body, prefer = "return=representation") {
  return call(`${SUPABASE_URL}/rest/v1/${path}`, {
    method,
    headers: {
      ...dbHeaders,
      Prefer: prefer
    },
    body: body === undefined ? undefined : JSON.stringify(body)
  });
}
function rpc(name, args) {
  return call(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: dbHeaders,
    body: JSON.stringify(args)
  });
}
// Numbers that are already owned, held or being purchased in our system.
// Fails closed: a thrown error means the check could not run and no number may be sold.
async function unavailableSet(numbers) {
  if (numbers.length === 0) return new Set();
  const r = await rpc("telnyx_unavailable_numbers", {
    p_numbers: numbers
  });
  if (!r.ok || !Array.isArray(r.data)) throw new Error(`unavailable_check_failed:${r.status}`);
  return new Set(r.data.map((row)=>String(row.phone_number)));
}
async function auditTelnyx(ctx, method, endpoint, result) {
  const order = result.data?.data ?? {};
  const orderId = endpoint.split("/number_orders/")[1]?.split(/[/?]/)[0] ?? (typeof order?.id === "string" ? order.id : null);
  const providerCostRaw = Number(order?.phone_numbers?.[0]?.cost_information?.monthly_cost ?? order?.phone_numbers?.[0]?.cost_information?.upfront_cost ?? order?.cost_information?.monthly_cost ?? order?.cost_information?.upfront_cost);
  const providerCost = Number.isFinite(providerCostRaw) && providerCostRaw > 0 ? money(providerCostRaw) : null;
  const providerStatus = String(order?.status ?? "").toLowerCase();
  const lifecycle = result.status === 0 || result.status >= 500 ? "uncertain" : !result.ok ? "failed" : [
    "success",
    "completed"
  ].includes(providerStatus) ? "completed" : [
    "failed",
    "failure",
    "cancelled",
    "canceled"
  ].includes(providerStatus) ? "failed" : "pending";
  const patch = {
    telnyx_order_id: orderId,
    event_type: ctx.eventType,
    http_method: method,
    endpoint,
    http_status: result.status,
    response_headers: result.response_headers ?? {},
    response_text: result.raw ?? "",
    response_json: result.data !== null && typeof result.data === "object" ? result.data : null,
    error_detail: result.detail ?? (lifecycle === "failed" ? providerStatus : null),
    provider_cost: providerCost,
    status: lifecycle,
    updated_at: new Date().toISOString()
  };
  for(let attempt = 0; attempt < 3; attempt++){
    try {
      const saved = ctx.auditId ? await db("PATCH", `telnyx_order_audit?id=eq.${encodeURIComponent(ctx.auditId)}`, patch, "return=minimal") : await db("POST", "telnyx_order_audit", {
        ...patch,
        purchase_id: ctx.purchaseId,
        idempotency_key: ctx.idempotencyKey
      }, "return=minimal");
      if (saved.ok) return true;
      console.error("Telnyx audit persistence failed", saved.status, saved.data);
    } catch (e) {
      console.error("Telnyx audit persistence exception", String(e));
    }
    if (attempt < 2) await new Promise((resolve)=>setTimeout(resolve, 500));
  }
  return false;
}
// A POST whose outcome is unknown (network drop after sending). Never retried or refunded automatically.
class Ambiguous extends Error {
}
// GET lookups never throw: any failure comes back as a Result so the caller can handle it per number type.
// POST (ordering) throws Ambiguous on a network failure, because the order may have been placed.
async function telnyx(method, path, body, timeoutOverrideMs, audit) {
  const timeout = timeoutOverrideMs ?? (method === "GET" ? LOOKUP_TIMEOUT_MS : ORDER_TIMEOUT_MS);
  let res;
  try {
    res = await fetch(TELNYX_BASE + path, {
      method,
      headers: {
        Authorization: `Bearer ${TELNYX_API_KEY}`,
        "Content-Type": "application/json",
        Accept: "application/json"
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(timeout)
    });
  } catch (e) {
    const timedOut = e instanceof DOMException && e.name === "TimeoutError";
    const msg = timedOut ? "telnyx_timeout" : `network_error: ${String(e instanceof Error ? e.message : e)}`;
    console.error("telnyx fetch failed", method, path.slice(0, 120), msg);
    const failed = {
      ok: false,
      status: 0,
      data: null,
      detail: msg,
      raw: "",
      response_headers: {}
    };
    if (audit) failed.audit_ok = await auditTelnyx(audit, method, path, failed);
    if (method === "POST") throw new Ambiguous(msg);
    return failed;
  }
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch  {
    data = null;
  }
  const response_headers = {};
  for (const name of [
    "content-type",
    "date",
    "x-request-id",
    "telnyx-request-id"
  ]){
    const value = res.headers.get(name);
    if (value) response_headers[name] = value;
  }
  if (!res.ok) console.error("telnyx raw error", method, path.slice(0, 120), res.status, text.slice(0, 1000));
  const result = {
    ok: res.ok,
    status: res.status,
    data,
    detail: res.ok ? null : telnyxDetailOf(data, text),
    raw: text,
    response_headers
  };
  if (audit) result.audit_ok = await auditTelnyx(audit, method, path, result);
  return result;
}
// Telnyx answers HTTP 400 "No coverage" when a number type simply has no stock in that country.
// That is an empty result, not a failure.
const isNoCoverage = (r)=>r.status === 400 && /no coverage/i.test(r.detail ?? "");
// One retry on a lookup timeout. A lookup that still times out is reported as a failure.
async function lookup(path) {
  let r = await telnyx("GET", path);
  if (!r.ok && r.detail === "telnyx_timeout") {
    console.log("lookup timed out, retrying once", path.slice(0, 120));
    r = await telnyx("GET", path);
  }
  return r;
}
function toCandidate(n, country, markup, monthlyFallback) {
  const parts = providerParts(n, monthlyFallback);
  return {
    phone_number: String(n.phone_number),
    country: country,
    parts,
    provider_cost: money(parts.monthlyCost + parts.oneTimeCost),
    customer_price: null, // set by priceCandidates()
    fallback: monthlyFallback,
    region: n?.region_information?.[0]?.region_name ?? null
  };
}
// Central SQL sell prices for a batch of parts. A one-time cost of 0 gets a sell price of 0.
// Country and role are passed so app_price_bulk can apply the fixed US prices.
async function sellParts(parts, country) {
  if (parts.length === 0) return [];
  const oneIdx = parts.map((p, i)=>(p.oneTimeCost > 0 ? i : -1)).filter((i)=>i >= 0);
  const monthly = (await rpc("app_price_bulk", {
    p_service: "telnyx_number", p_costs: parts.map((p)=>p.monthlyCost), p_country: country, p_role: "monthly"
  }));
  const upfront = (await rpc("app_price_bulk", {
    p_service: "telnyx_number", p_costs: oneIdx.map((i)=>parts[i].oneTimeCost), p_country: country, p_role: "upfront"
  }));
  if (!monthly.ok || !Array.isArray(monthly.data) || !upfront.ok || !Array.isArray(upfront.data)) throw new Error("pricing_unavailable");
  if (monthly.data.length !== parts.length || upfront.data.length !== oneIdx.length) throw new Error("pricing_unavailable");
  const out = parts.map((_, i)=>({ monthly: Number(monthly.data[i]), upfront: 0 }));
  oneIdx.forEach((i, k)=>{ out[i].upfront = Number(upfront.data[k]); });
  return out;
}
async function priceCandidates(cands, months, country) {
  if (cands.length === 0) return;
  const sold = await sellParts(cands.map((c)=>c.parts), country);
  cands.forEach((c, i)=>{
    c.monthly_usdt = sold[i].monthly;
    c.upfront_usdt = sold[i].upfront;
    c.months = months;
    c.customer_price = billUsdt(sold[i].upfront, sold[i].monthly, months);
  });
}
// Live re-read of one number right before ordering. Returns the current components and first bill, or null.
async function freshSellPrice(phone, fallback, months, country) {
  const r = await lookup(`/available_phone_numbers?filter[phone_number]=${encodeURIComponent(phone)}&filter[limit]=5${RESERVABLE_FILTERS}`);
  if (!r.ok) return null;
  const row = (Array.isArray(r.data?.data) ? r.data.data : []).find((n)=>String(n?.phone_number) === phone && n.reservable === true);
  if (!row) return null;
  try {
    const [s] = await sellParts([providerParts(row, fallback)], country);
    return { monthly: s.monthly, upfront: s.upfront, bill: billUsdt(s.upfront, s.monthly, months) };
  } catch (e) {
    console.error("fresh pricing failed", String(e));
    return null;
  }
}
// Same type rules as telnyx-search-numbers, so a number the customer saw in search is found here.
function typesFor(country) {
  if (country === "US") return [
    "local"
  ];
  return [
    "local",
    "national",
    "mobile"
  ];
}
function typeFilter(type) {
  return type ? `&filter[phone_number_type]=${type}` : "";
}
// Automatic selection: complete, reservable, unsold numbers only, so every candidate is purchasable as shown.
async function searchPool(country, markup, monthlyFallback) {
  const types = typesFor(country);
  let failed = 0;
  let lastDetail = null;
  for (const type of types){
    const r = await lookup(`/available_phone_numbers?filter[country_code]=${country}&filter[limit]=${UPSTREAM_LIMIT}${typeFilter(type)}${RESERVABLE_FILTERS}`);
    if (!r.ok) {
      if (!isNoCoverage(r)) {
        failed++;
        lastDetail = r.detail;
      }
      continue;
    }
    const raw = (r.data?.data ?? []).filter((n)=>typeof n?.phone_number === "string" && FULL_NUMBER.test(n.phone_number) && n.reservable === true);
    if (raw.length === 0) continue;
    let sold;
    try {
      sold = await unavailableSet(raw.map((n)=>String(n.phone_number)));
    } catch (e) {
      console.error("searchPool availability check failed", country, String(e));
      failed++;
      lastDetail = "availability_check_failed";
      continue;
    }
    const items = raw.filter((n)=>!sold.has(String(n.phone_number))).slice(0, 5).map((n)=>toCandidate(n, country, markup, monthlyFallback));
    if (items.length > 0) return {
      candidates: items,
      failed,
      total: types.length,
      lastDetail,
      types
    };
  }
  return {
    candidates: [],
    failed,
    total: types.length,
    lastDetail,
    types
  };
}
// Exact lookup for the number the customer picked.
// Avoids contains/starts_with filters (Telnyx trial accounts reject them with 403 code 10039).
// For Swiss numbers it first narrows by the area code (national_destination_code, the two digits after +41),
// which is a supported filter, and falls back to the plain search list. Matching is always exact.
async function findExact(country, wanted, markup, monthlyFallback) {
  const types = typesFor(country);
  const ndc = country === "CH" ? wanted.slice(3, 5) : null;
  let failed = 0;
  let lastDetail = null;
  for (const type of types){
    const plain = `/available_phone_numbers?filter[country_code]=${country}&filter[limit]=${UPSTREAM_LIMIT}${typeFilter(type)}${RESERVABLE_FILTERS}`;
    const paths = ndc ? [
      `${plain}&filter[national_destination_code]=${ndc}`,
      plain
    ] : [
      plain
    ];
    for (const path of paths){
      let r;
      try {
        r = await lookup(path);
      } catch (e) {
        console.error("findExact unexpected", type, String(e instanceof Error ? e.message : e));
        if (path === plain) {
          failed++;
          lastDetail = String(e instanceof Error ? e.message : e).slice(0, 300);
        }
        continue;
      }
      const list = Array.isArray(r.data?.data) ? r.data.data : [];
      console.log("findExact", type, path === plain ? "plain" : "ndc", r.ok, r.status, list.length);
      if (!r.ok) {
        if (path === plain && !isNoCoverage(r)) {
          failed++;
          lastDetail = r.detail;
        }
        continue;
      }
      const hit = list.filter((n)=>n?.phone_number === wanted && n.reservable === true);
      if (hit.length > 0) {
        let sold;
        try {
          sold = await unavailableSet([
            wanted
          ]);
        } catch (e) {
          console.error("findExact availability check failed", String(e));
          failed++;
          lastDetail = "availability_check_failed";
          continue;
        }
        // Already owned, held or being purchased by us: not offered.
        if (sold.has(wanted)) return {
          candidates: [],
          failed,
          total: types.length,
          lastDetail,
          types
        };
        return {
          candidates: hit.map((n)=>toCandidate(n, country, markup, monthlyFallback)),
          failed,
          total: types.length,
          lastDetail,
          types
        };
      }
    }
  }
  return {
    candidates: [],
    failed,
    total: types.length,
    lastDetail,
    types
  };
}
// Only candidates priced exactly at the reserved amount are eligible.
const PRICE_TOLERANCE = Math.max(0, Number(Deno.env.get("PRICE_TOLERANCE_PCT") ?? "10") || 0) / 100;
function isAbnormalIncrease(newPrice, oldPrice) {
  return newPrice > oldPrice * (1 + PRICE_TOLERANCE) + 1e-9;
}
async function purchaseNumber(candidates, reservedPrice, idempotencyKey, purchaseId, userId, onOrderCreated) {
  let lastRejection = null;
  for (const cand of candidates){
    // Live re-check at execution: the sell price must still equal the reserved price before any order is placed.
    const fresh = await freshSellPrice(cand.phone_number, cand.fallback, cand.months, cand.country);
    if (fresh === null) {
      return { kind: "definitive", failure: fail("price_check_failed", "Could not re-verify the Telnyx price before ordering. No charge was made; please retry.") };
    }
    if (fresh.bill !== reservedPrice) {
      if (isAbnormalIncrease(fresh.bill, reservedPrice)) {
        return { kind: "definitive", failure: fail("PRICE_CHANGED", "The price rose beyond the allowed tolerance. No charge was made; please retry.") };
      }
      if (fresh.bill > reservedPrice) {
        // Within tolerance: add the difference to the reservation so the amount equals the live bill.
        const extra = Math.round((fresh.bill - reservedPrice) * 100) / 100;
        const top = await rpc("service_telnyx_top_up_reservation", { p_purchase: purchaseId, p_extra: extra });
        if (!top.ok) {
          const code = JSON.stringify(top.data ?? "").includes("insufficient") ? "insufficient_balance" : "price_adjust_failed";
          return { kind: "definitive", failure: fail(code, "The live price is slightly higher and the wallet balance does not cover it. No charge was made.") };
        }
        reservedPrice = fresh.bill;
      }
      // A lower live price keeps the reserved amount (the customer is never charged more than the reservation).
    }
    // Record the agreed split on the purchase before ordering. The database re-checks it against the amount.
    const split = await rpc("service_telnyx_set_purchase_split", {
      p_purchase: purchaseId,
      p_upfront: fresh.upfront,
      p_monthly: fresh.monthly,
      p_months: cand.months,
      p_discount: DISCOUNT_BY_MONTHS[cand.months]
    });
    if (!split.ok) {
      return { kind: "definitive", failure: fail("split_record_failed", "The purchase split could not be recorded. No number was ordered; the reservation is refunded.") };
    }
    let r;
    try {
      const pendingAudit = await db("POST", "telnyx_order_audit", {
        purchase_id: purchaseId,
        user_id: userId,
        idempotency_key: idempotencyKey,
        phone_number: cand.phone_number,
        amount_reserved: reservedPrice,
        provider_cost: cand.provider_cost,
        status: "pending",
        event_type: "number_order.pending",
        http_method: "POST",
        endpoint: "/number_orders",
        response_headers: {},
        response_text: "",
        error_detail: null
      }, "return=representation");
      const auditId = pendingAudit.data?.[0]?.id;
      if (!pendingAudit.ok || !auditId) {
        console.error("mandatory pre-order audit insert failed", pendingAudit.status, pendingAudit.data);
        return {
          kind: "definitive",
          failure: fail("audit_preinsert_failed", "Purchase was stopped before contacting Telnyx because the mandatory audit record could not be saved.")
        };
      }
      const payload = {
        phone_numbers: [
          {
            phone_number: cand.phone_number
          }
        ],
        messaging_profile_id: TELNYX_PROFILE_ID,
        customer_reference: idempotencyKey
      };
      if (TELNYX_CONNECTION_ID) payload.connection_id = TELNYX_CONNECTION_ID;
      r = await telnyx("POST", "/number_orders", payload, undefined, {
        purchaseId,
        idempotencyKey,
        eventType: "number_order_create",
        auditId
      });
    } catch (_e) {
      return {
        kind: "uncertain",
        failure: fail("order_network_error", `The connection to Telnyx failed while ordering ${cand.phone_number}. The outcome is unknown and the amount was not refunded automatically.`)
      };
    }
    if (r.status === 0 || r.status >= 500) {
      console.error("telnyx number_orders server error", r.status, r.detail);
      return {
        kind: "uncertain",
        failure: fail("order_server_error", `Telnyx returned HTTP ${r.status} while ordering ${cand.phone_number}: ${r.detail ?? "no details"}. The outcome is unknown and the amount was not refunded automatically.`, r.status, r.detail)
      };
    }
    if (!r.ok) {
      console.error("telnyx number_orders rejected", cand.phone_number, r.status, r.detail);
      if (r.status === 409 || r.status === 422) {
        lastRejection = r;
        continue;
      }
      return {
        kind: "definitive",
        failure: fail("telnyx_order_rejected", `Telnyx rejected the order for ${cand.phone_number} (HTTP ${r.status}): ${r.detail ?? "no details"}`, r.status, r.detail)
      };
    }
    let order = r.data?.data;
    const orderId = order?.id ? String(order.id) : null;
    if (orderId && onOrderCreated) {
      try {
        await onOrderCreated(orderId, cand.phone_number);
      } catch (e) {
        console.error("early order id persistence failed", orderId, String(e));
      }
    }
    if (r.audit_ok === false) return {
      kind: "uncertain",
      order_id: orderId,
      failure: fail("audit_persistence_failed", "Telnyx response was received but audit persistence failed; purchase retained for reconciliation.", r.status, r.detail)
    };
    if (order?.status === "pending" && orderId) {
      // Four bounded polls at 2-second slots; each GET is capped at 1.8s,
      // keeping the verification window below 8 seconds.
      const pollStartedAt = Date.now();
      for(let attempt = 0; attempt < 4; attempt++){
        const targetTime = pollStartedAt + attempt * 2000;
        const waitMs = targetTime - Date.now();
        if (waitMs > 0) await new Promise((resolve)=>setTimeout(resolve, waitMs));
        const check = await telnyx("GET", `/number_orders/${encodeURIComponent(orderId)}`, undefined, 1800, {
          purchaseId,
          idempotencyKey,
          eventType: "number_order_status_poll"
        });
        if (check.audit_ok === false) return {
          kind: "uncertain",
          order_id: orderId,
          failure: fail("audit_persistence_failed", "Telnyx order status was retrieved but could not be saved to audit log.", check.status, check.detail)
        };
        if (check.ok && check.data?.data) {
          order = check.data.data;
          console.log("telnyx order poll", orderId, attempt + 1, order?.status ?? "unknown");
          if (order?.status === "success" || order?.status === "failed") break;
        } else {
          console.warn("telnyx order poll inconclusive", orderId, attempt + 1, check.status, check.detail);
        }
      }
    }
    if (order?.status !== "success") {
      const pending = order?.status === "pending";
      return {
        kind: "uncertain",
        order_id: orderId,
        failure: fail(pending ? "order_pending" : "order_not_confirmed", pending ? `Telnyx order ${orderId ?? "unknown"} is still pending for ${cand.phone_number}. The order ID was saved for reconciliation; the amount was not refunded automatically.` : `Telnyx returned order status "${order?.status ?? "unknown"}" for ${cand.phone_number}. The amount was not refunded automatically.`, r.status, null)
      };
    }
    const num = order?.phone_numbers?.[0];
    if (!num?.id || !num?.phone_number) {
      return {
        kind: "uncertain",
        order_id: orderId,
        failure: fail("order_missing_number", `Telnyx confirmed order ${orderId ?? "unknown"} but returned no number for ${cand.phone_number}. The amount was not refunded automatically.`, r.status, null)
      };
    }
    return {
      kind: "bought",
      number: {
        id: String(num.id),
        phone_number: String(num.phone_number)
      },
      order_id: orderId
    };
  }
  if (lastRejection) {
    return {
      kind: "definitive",
      failure: fail("telnyx_order_rejected", `Telnyx rejected every candidate (HTTP ${lastRejection.status}): ${lastRejection.detail ?? "no details"}`, lastRejection.status, lastRejection.detail)
    };
  }
  return {
    kind: "definitive",
    failure: fail("all_candidates_taken", "All candidate numbers were taken at Telnyx before the order could be placed. No charge was made.")
  };
}
async function setPurchase(pid, patch) {
  return db("PATCH", `telnyx_purchases?id=eq.${pid}`, {
    ...patch,
    updated_at: new Date().toISOString()
  }, "return=minimal");
}
async function handle(req) {
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: cors
  });
  if (req.method !== "POST") return json(405, {
    error: "Method not allowed. Use POST.",
    code: "method_not_allowed"
  });
  console.log("telnyx-order idempotent recovery v31 start");
  const token = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token) return json(401, {
    error: "Sign in again to continue.",
    code: "unauthorized"
  });
  const me = await call(`${SUPABASE_URL}/auth/v1/user`, {
    method: "GET",
    headers: {
      apikey: ANON_KEY,
      Authorization: `Bearer ${token}`
    }
  });
  if (!me.ok || !me.data?.id) return json(401, {
    error: "Your session has expired. Sign in again.",
    code: "unauthorized"
  });
  const userId = me.data.id;
  const testUserId = (Deno.env.get("TEST_USER_ID") ?? "").trim();
  if (testUserId && userId === testUserId) {
    return json(200, { ok: true, test_mode: true, user_id: userId, status: "TEST_SIMULATED" });
  }
  let body;
  try {
    body = await req.json();
  } catch  {
    return json(400, {
      error: "Request body is not valid JSON.",
      code: "invalid_json"
    });
  }
  const country = String(body?.p_country_code ?? "US").toUpperCase();
  const key = String(body?.p_idempotency_key ?? "");
  const wanted = body?.p_phone_number ? String(body.p_phone_number).trim() : null;
  const months = Number(body?.p_months ?? 1);
  if (!Object.prototype.hasOwnProperty.call(DISCOUNT_BY_MONTHS, String(months))) return json(400, {
    error: "Invalid number of months. Allowed: 1, 3, 6, 12.",
    code: "invalid_months"
  });
  console.log("telnyx-order input", country, wanted, key.slice(0, 12));
  if (!DIRECT_COUNTRIES.includes(country)) {
    return json(400, {
      error: "الأرقام لهذه الدولة غير متوفرة حالياً في المخزون، يرجى اختيار دولة أخرى متاحة من القائمة.",
      code: "unsupported_country"
    });
  }
  if (!/^[A-Za-z0-9_-]{8,128}$/.test(key)) return json(400, {
    error: "Invalid purchase request id.",
    code: "invalid_idempotency_key"
  });
  if (wanted !== null && !FULL_NUMBER.test(wanted)) {
    return json(400, {
      error: `Invalid phone number format: ${wanted}. Use E.164, for example +41415470444.`,
      code: "invalid_phone_number"
    });
  }
  if (!TELNYX_API_KEY || !TELNYX_PROFILE_ID) {
    return json(503, {
      error: "Telnyx is not configured on the server (missing TELNYX_API_KEY or TELNYX_MESSAGING_PROFILE_ID).",
      code: "telnyx_not_configured"
    });
  }
  const cfgRes = await db("GET", "telnyx_config?id=eq.true&select=enabled,markup_percent,monthly_price");
  const cfg = cfgRes.data?.[0];
  if (!cfg?.enabled) return json(403, {
    error: "This number offer is currently disabled.",
    code: "offer_unavailable"
  });
  const markup = Number(cfg.markup_percent ?? 100);
  const monthlyFallback = Number(cfg.monthly_price);
  if (!Number.isFinite(monthlyFallback) || monthlyFallback <= 0) return json(500, {
    error: "invalid_monthly_fallback_price",
    code: "invalid_fallback_price"
  });
  const exRes = await db("GET", `telnyx_purchases?idempotency_key=eq.${encodeURIComponent(key)}&select=id,user_id,state,phone_number,telnyx_number_id,telnyx_order_id,amount`);
  let existing = exRes.data?.[0];
  if (!existing && wanted) {
    const prior = await db("GET", `telnyx_purchases?user_id=eq.${userId}&phone_number=eq.${encodeURIComponent(wanted)}&state=eq.uncertain&select=id,user_id,state,phone_number,telnyx_number_id,telnyx_order_id,amount&order=created_at.desc&limit=1`);
    existing = prior.data?.[0];
  }
  if (existing) {
    if (existing.user_id !== userId) return json(409, {
      error: "This purchase request id belongs to another request.",
      code: "idempotency_key_conflict"
    });
    if (existing.state === "succeeded") {
      return json(200, {
        ok: true,
        duplicate: true,
        purchase_id: existing.id,
        phone_number: existing.phone_number
      });
    }
    if (existing.state === "uncertain") {
      let priorOrderId = existing.telnyx_order_id ? String(existing.telnyx_order_id) : "";
      // If the POST response was lost before the order ID was received, find the order by
      // the customer_reference sent with the original Telnyx POST.
      if (!priorOrderId) {
        const listed = await telnyx("GET", `/number_orders?filter[customer_reference]=${encodeURIComponent(key)}&page[size]=10`, undefined, undefined, {
          purchaseId: existing.id,
          idempotencyKey: key,
          eventType: "number_order_reconcile_list"
        });
        if (listed.audit_ok === false) return json(202, {
          ok: false,
          pending: true,
          code: "audit_persistence_pending",
          purchase_id: existing.id,
          refunded: false
        });
        const found = (Array.isArray(listed.data?.data) ? listed.data.data : []).find((o)=>String(o?.customer_reference ?? "") === key && o?.id);
        if (listed.ok && found?.id) {
          priorOrderId = String(found.id);
          await setPurchase(existing.id, {
            telnyx_order_id: priorOrderId
          });
        }
      }
      if (priorOrderId) {
        const priorOrder = await telnyx("GET", `/number_orders/${encodeURIComponent(priorOrderId)}`, undefined, undefined, {
          purchaseId: existing.id,
          idempotencyKey: key,
          eventType: "number_order_reconcile_get"
        });
        if (priorOrder.audit_ok === false) return json(202, {
          ok: false,
          pending: true,
          code: "audit_persistence_pending",
          purchase_id: existing.id,
          telnyx_order_id: priorOrderId,
          refunded: false
        });
        const providerOrder = priorOrder.data?.data;
        const providerStatus = String(providerOrder?.status ?? "").toLowerCase();
        if (priorOrder.ok && providerStatus === "success") {
          const n = providerOrder?.phone_numbers?.[0];
          if (!n?.id || !n?.phone_number) {
            return json(202, {
              ok: false,
              pending: true,
              code: "recovery_missing_number",
              purchase_id: existing.id,
              telnyx_order_id: priorOrderId
            });
          }
          await setPurchase(existing.id, {
            phone_number: String(n.phone_number),
            telnyx_number_id: String(n.id),
            telnyx_order_id: priorOrderId
          });
          const recovered = await rpc("complete_telnyx_purchase", {
            p_purchase: existing.id,
            p_telnyx_number_id: String(n.id),
            p_phone_number: String(n.phone_number),
            p_telnyx_order_id: priorOrderId,
            p_connection_id: TELNYX_CONNECTION_ID || null,
            p_country_code: country
          });
          if (recovered.ok) return json(200, {
            ok: true,
            recovered: true,
            ...recovered.data
          });
          console.error("purchase recovery atomic finalize failed", existing.id, recovered.data);
          return json(202, {
            ok: false,
            pending: true,
            code: "recovery_finalize_retry",
            purchase_id: existing.id,
            telnyx_order_id: priorOrderId
          });
        }
        if (priorOrder.ok && [
          "failed",
          "failure",
          "cancelled",
          "canceled"
        ].includes(providerStatus)) {
          const refunded = await rpc("service_telnyx_refund_purchase", {
            p_purchase: existing.id,
            p_reason: `telnyx_order_${providerStatus}`
          });
          if (refunded.ok && refunded.data === true) return json(409, {
            ok: false,
            code: "provider_order_failed",
            refunded: true,
            purchase_id: existing.id
          });
          return json(202, {
            ok: false,
            code: "refund_pending",
            purchase_id: existing.id
          });
        }
        return json(202, {
          ok: false,
          pending: true,
          code: "provider_order_pending",
          purchase_id: existing.id,
          telnyx_order_id: priorOrderId,
          refunded: false
        });
      }
      return json(202, {
        ok: false,
        pending: true,
        code: "provider_order_id_reconciliation_pending",
        purchase_id: existing.id,
        refunded: false
      });
    }
    return json(409, {
      error: `This purchase is already ${existing.state} and cannot be retried.`,
      code: "purchase_not_retryable",
      state: existing.state,
      purchase_id: existing.id
    });
  }
  // Price discovery at Telnyx: read-only, nothing is reserved yet.
  let candidates;
  console.log("telnyx-order step: search", wanted ?? "auto");
  if (wanted) {
    const l = await findExact(country, wanted, markup, monthlyFallback);
    console.log("telnyx-order step: search done", l.candidates.length, l.failed, l.total);
    if (l.candidates.length === 0) {
      if (l.failed === l.total) {
        return json(502, {
          error: `Could not check Telnyx inventory for ${wanted}: ${l.lastDetail ?? "unknown error"}`,
          code: "search_failed",
          telnyx_detail: l.lastDetail
        });
      }
      return json(409, {
        error: `The number ${wanted} is not in Telnyx's available inventory right now. Please choose another number.`,
        code: "number_unavailable",
        checked_types: l.types
      });
    }
    candidates = l.candidates;
    await priceCandidates(candidates, months, country);
  } else {
    const p = await searchPool(country, markup, monthlyFallback);
    if (p.candidates.length === 0) {
      if (p.failed === p.total) {
        return json(502, {
          error: `Could not check Telnyx inventory: ${p.lastDetail ?? "unknown error"}`,
          code: "search_failed",
          telnyx_detail: p.lastDetail
        });
      }
      return json(409, {
        error: `No numbers are available in ${country} right now.`,
        code: "no_numbers_available",
        checked_types: p.types
      });
    }
    candidates = p.candidates;
    await priceCandidates(candidates, months, country);
  }
  const price = candidates[0].customer_price;
  if (!(price > 0)) return json(500, {
    error: "Could not compute a valid price for this number.",
    code: "invalid_price"
  });
  console.log("telnyx-order step: reserve", price);
  const resv = await rpc("service_telnyx_reserve_wallet", {
    p_user: userId,
    p_amount: price,
    p_idempotency: key
  });
  if (!resv.ok) {
    if (String(resv.data?.message ?? "").includes("insufficient balance")) {
      return json(402, {
        error: `Insufficient wallet balance. This number costs ${price} USDT.`,
        code: "insufficient_balance",
        amount: price
      });
    }
    return json(500, {
      error: `Could not reserve funds: ${resv.data?.message ?? "unknown error"}`,
      code: "reserve_failed"
    });
  }
  const pid = String(resv.data);
  const st = await db("GET", `telnyx_purchases?id=eq.${pid}&select=state`);
  if (st.data?.[0]?.state !== "processing") {
    return json(409, {
      error: `This purchase is already ${st.data?.[0]?.state}.`,
      code: "purchase_not_retryable",
      state: st.data?.[0]?.state
    });
  }
  // Refund only for failures where Telnyx definitively did NOT create the number.
  const refund = async (f)=>{
    const r = await rpc("service_telnyx_refund_purchase", {
      p_purchase: pid,
      p_reason: `${f.code}: ${f.message}`.slice(0, 300)
    });
    const detail = f.telnyx_detail ? ` Telnyx said: ${f.telnyx_detail}` : "";
    if (!r.ok || r.data !== true) {
      await setPurchase(pid, {
        state: "uncertain",
        failure_detail: `refund_failed:${f.code}`
      });
      return json(500, {
        error: `${f.message} The refund could not be completed automatically; contact support with purchase id ${pid}.${detail}`,
        code: "refund_failed",
        purchase_id: pid,
        telnyx_status: f.telnyx_status,
        telnyx_detail: f.telnyx_detail
      });
    }
    await setPurchase(pid, {
      state: "refunded",
      failure_detail: f.code
    });
    return json(502, {
      error: `${f.message}${detail}`,
      code: f.code,
      telnyx_status: f.telnyx_status,
      telnyx_detail: f.telnyx_detail,
      refunded: true,
      purchase_id: pid
    });
  };
  console.log("telnyx-order step: order", pid);
  const outcome = await purchaseNumber(candidates.slice(0, 3), price, key, pid, userId, async (orderId, phone)=>{
    const saved = await setPurchase(pid, {
      telnyx_order_id: orderId,
      phone_number: phone
    });
    if (!saved.ok) console.error("telnyx order id save failed", pid, orderId, saved.status);
  });
  console.log("telnyx-order outcome", pid, outcome.kind, outcome.kind === "bought" ? "" : outcome.failure.code);
  if (outcome.kind === "definitive") return refund(outcome.failure);
  if (outcome.kind === "uncertain") {
    await setPurchase(pid, {
      state: "uncertain",
      telnyx_order_id: outcome.order_id ?? null,
      failure_detail: outcome.failure.code
    });
    if (outcome.failure.code === "order_pending") {
      return json(202, {
        ok: false,
        pending: true,
        error: outcome.failure.message,
        code: outcome.failure.code,
        telnyx_order_id: outcome.order_id ?? null,
        refunded: false,
        purchase_id: pid
      });
    }
    return json(502, {
      error: outcome.failure.message,
      code: outcome.failure.code,
      telnyx_status: outcome.failure.telnyx_status,
      telnyx_detail: outcome.failure.telnyx_detail,
      refunded: false,
      purchase_id: pid
    });
  }
  // Telnyx has confirmed the number. Persist provider identifiers before finalization; never refund from here.
  const num = outcome.number;
  const persisted = await setPurchase(pid, {
    state: "uncertain",
    phone_number: num.phone_number,
    telnyx_number_id: num.id,
    telnyx_order_id: outcome.order_id,
    failure_detail: "finalize_pending"
  });
  if (!persisted.ok) console.error("provider identifiers persistence failed", pid, persisted.status);
  let finalized = null;
  let lastFinalizeError = null;
  for(let attempt = 0; attempt < 3; attempt++){
    const f = await rpc("complete_telnyx_purchase", {
      p_purchase: pid,
      p_telnyx_number_id: num.id,
      p_phone_number: num.phone_number,
      p_telnyx_order_id: outcome.order_id,
      p_connection_id: TELNYX_CONNECTION_ID || null,
      p_country_code: country
    });
    if (f.ok && f.data?.ok) {
      finalized = f.data;
      break;
    }
    lastFinalizeError = f.data;
    console.error("atomic finalization retry", pid, attempt + 1, f.status, f.data);
    if (attempt < 2) await new Promise((resolve)=>setTimeout(resolve, 500));
  }
  if (!finalized) {
    await setPurchase(pid, {
      state: "uncertain",
      phone_number: num.phone_number,
      telnyx_number_id: num.id,
      telnyx_order_id: outcome.order_id,
      failure_detail: "atomic_finalize_failed"
    });
    return json(202, {
      ok: false,
      pending: true,
      error: "The number is active at Telnyx. The app will complete registration automatically; no refund or additional charge was made.",
      code: "atomic_finalize_pending",
      purchase_id: pid,
      phone_number: num.phone_number,
      telnyx_order_id: outcome.order_id
    });
  }
  return json(200, {
    ok: true,
    purchase_id: pid,
    phone_number: num.phone_number,
    subscription_id: finalized.subscription_id,
    amount_charged: finalized.amount_charged,
    expires_at: finalized.expires_at,
    recovered: false
  });
}
Deno.serve(async (req)=>{
  try {
    return await handle(req);
  } catch (e) {
    const msg = e instanceof Error ? `${e.name}: ${e.message}\n${e.stack ?? ""}` : String(e);
    console.error("telnyx-order unexpected error", msg.slice(0, 1500));
    return json(500, {
      error: `Unexpected server error: ${e instanceof Error ? e.message : String(e)}`,
      code: "internal_error"
    });
  }
});

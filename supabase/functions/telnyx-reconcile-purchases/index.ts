import "jsr:@supabase/functions-js/edge-runtime.d.ts";
// Resolves number purchases left in state 'uncertain' by telnyx-order (for example, a network drop after
// Telnyx accepted the order). For each one it asks Telnyx what really happened:
//   - Telnyx confirms the number  -> finalize the purchase (same atomic step telnyx-order uses)
//   - Telnyx reports failure      -> refund the reservation
//   - order not found             -> NEVER refunded here: reported for manual review
//   - still pending / unknown     -> left alone and reported
// Refunds happen only on an explicit failure reported by Telnyx itself, never on the absence of evidence.
// Safety rules:
//   - dry_run is the default. Nothing is changed unless the caller sends {"dry_run": false}.
//   - Only purchases older than 10 minutes are touched (the original request may still be running).
//   - Purchases whose refund already failed (failure_detail refund_failed:*) are never auto-refunded here.
//   - At most 20 purchases per run. Each purchase is handled on its own; one error does not stop the rest.
//   - Callers must send the service role key as a Bearer token.
const SUPABASE_URL = Deno.env.get("SUPABASE_URL");
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELNYX_CONNECTION_ID = (Deno.env.get("TELNYX_CONNECTION_ID") ?? "").trim() || null;
const TELNYX_BASE = "https://api.telnyx.com/v2";
const MIN_AGE_MS = 10 * 60 * 1000;
const MAX_PER_RUN = 20;
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
const dbHeaders = {
  apikey: SERVICE_KEY,
  Authorization: `Bearer ${SERVICE_KEY}`,
  "Content-Type": "application/json"
};
async function rpc(name, args) {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: dbHeaders,
    body: JSON.stringify(args),
    signal: AbortSignal.timeout(15000)
  });
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch  {
    data = text;
  }
  return {
    ok: res.ok,
    status: res.status,
    data
  };
}
// Never throws. A failed or unreadable response is reported as "unreachable", never as "not found".
async function telnyxGet(path) {
  try {
    const res = await fetch(TELNYX_BASE + path, {
      headers: {
        Authorization: `Bearer ${TELNYX_API_KEY}`,
        Accept: "application/json"
      },
      signal: AbortSignal.timeout(12000)
    });
    const text = await res.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch  {
      data = null;
    }
    return {
      ok: res.ok,
      status: res.status,
      data
    };
  } catch  {
    return {
      ok: false,
      status: 0,
      data: null
    };
  }
}
// Country from the E.164 prefix, for the finalize step. Only the countries this app sells.
function countryOf(phone) {
  if (phone.startsWith("+1")) return "US";
  if (phone.startsWith("+44")) return "GB";
  if (phone.startsWith("+61")) return "AU";
  if (phone.startsWith("+41")) return "CH";
  return null;
}
// Finds the Telnyx order for a purchase: by its stored ID, or by the customer_reference sent with the POST
// (documented filter: GET /number_orders?filter[customer_reference]=...).
// "not_found" is returned only when Telnyx answered successfully and no order carries the reference.
async function findOrder(p) {
  let orderId = p.telnyx_order_id ? String(p.telnyx_order_id) : "";
  if (!orderId) {
    const listed = await telnyxGet(`/number_orders?filter[customer_reference]=${encodeURIComponent(p.idempotency_key)}&page[size]=50`);
    if (!listed.ok || !Array.isArray(listed.data?.data)) return {
      kind: "unreachable"
    };
    const found = listed.data.data.find((o)=>String(o?.customer_reference ?? "") === p.idempotency_key && o?.id);
    if (!found) return {
      kind: "not_found"
    };
    orderId = String(found.id);
  }
  const got = await telnyxGet(`/number_orders/${encodeURIComponent(orderId)}`);
  if (!got.ok) return {
    kind: "unreachable"
  };
  const o = got.data?.data ?? {};
  const n = o?.phone_numbers?.[0];
  return {
    kind: "found",
    id: orderId,
    status: String(o?.status ?? "").toLowerCase(),
    number: n?.id && n?.phone_number ? {
      id: String(n.id),
      phone_number: String(n.phone_number)
    } : undefined
  };
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json(405, {
    error: "method_not_allowed"
  });
  if (!SUPABASE_URL || !SERVICE_KEY || !TELNYX_API_KEY) return json(503, {
    error: "not_configured"
  });
  const bearer = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (bearer !== SERVICE_KEY) return json(401, {
    error: "unauthorized"
  });
  let body = {};
  try {
    body = await req.json();
  } catch  {
    body = {};
  }
  const dryRun = body?.dry_run !== false;
  const cutoff = new Date(Date.now() - MIN_AGE_MS).toISOString();
  const listRes = await fetch(`${SUPABASE_URL}/rest/v1/telnyx_purchases?state=eq.uncertain&created_at=lt.${encodeURIComponent(cutoff)}` + `&select=id,idempotency_key,phone_number,telnyx_order_id,failure_detail,created_at&order=created_at.asc&limit=${MAX_PER_RUN}`, {
    headers: dbHeaders,
    signal: AbortSignal.timeout(15000),
  });
  if (!listRes.ok) return json(502, {
    error: "list_failed"
  });
  const purchases = await listRes.json() ?? [];
  const report = [];
  for (const p of purchases){
    const item = {
      purchase_id: p.id,
      phone_number: p.phone_number,
      failure_detail: p.failure_detail
    };
    try {
      if (String(p.failure_detail ?? "").startsWith("refund_failed")) {
        report.push({
          ...item,
          action: "skip",
          reason: "refund_previously_failed_manual_review"
        });
        continue;
      }
      const order = await findOrder(p);
      if (order.kind === "unreachable") {
        report.push({
          ...item,
          action: "skip",
          reason: "telnyx_unreachable"
        });
        continue;
      }
      if (order.kind === "not_found") {
        // Absence of evidence is not proof that no number was bought. Never refund here.
        report.push({
          ...item,
          action: "manual_review",
          reason: "order_not_found_by_reference"
        });
        continue;
      }
      if (order.status === "success" && order.number) {
        item.action = "finalize";
        item.telnyx_order_id = order.id;
        item.number = order.number.phone_number;
      } else if ([
        "failed",
        "failure",
        "cancelled",
        "canceled"
      ].includes(order.status)) {
        // Telnyx itself reports the order as failed: the only case where a refund is made automatically.
        item.action = "refund";
        item.reason = `telnyx_order_${order.status}`;
      } else {
        report.push({
          ...item,
          action: "skip",
          reason: `telnyx_status_${order.status || "unknown"}`
        });
        continue;
      }
      if (dryRun) {
        report.push({
          ...item,
          dry_run: true
        });
        continue;
      }
      if (item.action === "finalize") {
        const fin = await rpc("complete_telnyx_purchase", {
          p_purchase: p.id,
          p_telnyx_number_id: order.number.id,
          p_phone_number: order.number.phone_number,
          p_telnyx_order_id: order.id,
          p_connection_id: TELNYX_CONNECTION_ID,
          p_country_code: countryOf(order.number.phone_number)
        });
        report.push({
          ...item,
          applied: fin.ok && fin.data?.ok === true,
          detail: fin.ok ? undefined : fin.data
        });
      } else {
        const ref = await rpc("service_telnyx_refund_purchase", {
          p_purchase: p.id,
          p_reason: `reconcile:${item.reason}`.slice(0, 300)
        });
        report.push({
          ...item,
          applied: ref.ok && ref.data === true,
          detail: ref.ok ? undefined : ref.data
        });
      }
    } catch (e) {
      console.error("reconcile exception", p.id, String(e instanceof Error ? e.message : e).slice(0, 200));
      report.push({
        ...item,
        action: "error"
      });
    }
  }
  return json(200, {
    ok: true,
    dry_run: dryRun,
    examined: purchases.length,
    report
  });
});

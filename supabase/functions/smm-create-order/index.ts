import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type"
};
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const PROVIDER_TIMEOUT_MS = 15000;
function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
}
function fail(error, message, status) {
  return json({
    error,
    message
  }, status);
}
const underReview = ()=>fail("order_under_review", "Order is being verified. Do not submit it again.", 409);
// Answer for a request_id that already has a row: never debit or send again
function replay(row) {
  if (row.provider_order_id) {
    return json({
      order_id: String(row.provider_order_id),
      cost: Number(row.total_cost ?? 0),
      status: String(row.status ?? "processing")
    });
  }
  if (row.status === "failed") {
    return fail("order_rejected", "This request failed. Start a new order.", 409);
  }
  return underReview();
}
serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: corsHeaders
  });
  if (req.method !== "POST") return fail("method_not_allowed", "Only POST is allowed", 405);
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const smmApiUrl = Deno.env.get("SMM_API_URL") ?? "";
  const smmApiKey = Deno.env.get("SMM_API_KEY") ?? "";
  const testUserId = Deno.env.get("TEST_USER_ID") ?? "";
  if (!url || !anonKey || !serviceKey) {
    return fail("server_error", "Missing Supabase configuration", 500);
  }
  // 1. Authentication
  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) return fail("order_rejected", "Sign in required", 401);
  const userClient = createClient(url, anonKey, {
    global: {
      headers: {
        Authorization: authHeader
      }
    },
    auth: {
      persistSession: false
    }
  });
  const { data: userData, error: userErr } = await userClient.auth.getUser();
  if (userErr || !userData?.user?.id) return fail("order_rejected", "Sign in required", 401);
  const userId = userData.user.id;
  if (userData.user.is_anonymous === true) return fail("guest_not_allowed", "Guest accounts cannot place orders", 403);
  // 2. Input validation
  const body = await req.json().catch(()=>null);
  if (!body || typeof body !== "object") {
    return fail("invalid_request", "Invalid order payload", 400);
  }
  const serviceId = Number(body.service_id);
  const link = typeof body.link === "string" ? body.link.trim() : "";
  const quantity = Number(body.quantity);
  const requestId = typeof body.request_id === "string" ? body.request_id.trim() : "";
  if (!Number.isInteger(serviceId) || serviceId <= 0 || !link || !Number.isInteger(quantity) || quantity <= 0) {
    return fail("invalid_request", "Invalid order payload", 400);
  }
  if (!UUID_RE.test(requestId)) {
    return fail("invalid_request_id", "request_id must be a valid UUID", 400);
  }
  const admin = createClient(url, serviceKey, {
    auth: {
      persistSession: false
    }
  });
  const findExisting = ()=>admin.from("smm_orders").select("provider_order_id, total_cost, status").eq("user_id", userId).eq("request_id", requestId).maybeSingle();
  // 3. Idempotency
  const { data: existing, error: existingErr } = await findExisting();
  if (existingErr) {
    console.error("idempotency lookup failed", existingErr.message);
    return fail("service_unavailable", "Could not verify order state, try again", 503);
  }
  if (existing) return replay(existing);
  // 4. Price
  const { data: svc, error: svcErr } = await admin.from("smm_services").select("name, name_ar, sell_rate, min_qty, max_qty, is_active, admin_disabled").eq("service_id", serviceId).maybeSingle();
  if (svcErr) return fail("service_unavailable", "Service unavailable", 503);
  const rate = Number(svc?.sell_rate ?? 0);
  if (!svc || svc.is_active !== true || svc.admin_disabled === true || !Number.isFinite(rate) || rate <= 0) {
    return fail("service_not_found", "Service not found or disabled", 404);
  }
  const cost = Number((rate / 1000 * quantity).toFixed(4));
  if (quantity < Number(svc.min_qty ?? 1) || quantity > Number(svc.max_qty ?? 1000000) || !Number.isFinite(cost) || cost <= 0) {
    return fail("invalid_quantity", "Quantity out of range", 400);
  }
  const serviceName = String(svc.name_ar || svc.name || `Service #${serviceId}`);
  // 5. Test account simulation
  if (testUserId && userId === testUserId) {
    return json({
      ok: true,
      test_mode: true,
      status: "TEST_SIMULATED",
      request_id: requestId,
      service_id: serviceId,
      service_name: serviceName,
      quantity,
      cost
    });
  }
  if (!smmApiUrl || !smmApiKey) return fail("service_unavailable", "Provider not configured", 503);
  // 6. Reserve request_id BEFORE touching money (unique user_id, request_id)
  const { data: order, error: reserveErr } = await admin.from("smm_orders").insert({
    user_id: userId,
    service_id: serviceId,
    service_name: serviceName,
    link,
    quantity,
    total_cost: cost,
    status: "pending",
    request_id: requestId
  }).select("id").single();
  if (reserveErr) {
    if (reserveErr.code === "23505") {
      const { data: row } = await findExisting();
      return row ? replay(row) : underReview();
    }
    console.error("reserve failed", reserveErr.message);
    return fail("service_unavailable", "Could not create order, try again", 503);
  }
  const save = async (fields)=>{
    for(let attempt = 0; attempt < 3; attempt++){
      const { error } = await admin.from("smm_orders").update({
        ...fields,
        updated_at: new Date().toISOString()
      }).eq("id", order.id);
      if (!error) return;
      console.error("smm_orders update failed", {
        order_id: order.id,
        fields,
        reason: error.message
      });
    }
  };
  const review = async (note)=>{
    await save({
      status: "review",
      error_note: note.slice(0, 500)
    });
    return underReview();
  };
  // 7. Debit
  const { error: debitErr } = await admin.rpc("wallet_post_entry", {
    p_direction: "debit",
    p_transaction_type: "purchase",
    p_reference_type: "smm_order",
    p_reference_id: order.id,
    p_description: `SMM order ${order.id}`,
    p_user: userId,
    p_amount: cost
  });
  if (debitErr) {
    // These codes mean nothing was debited, so the reservation can be removed
    if ([
      "P0001",
      "P0002",
      "P0003"
    ].includes(debitErr.code)) {
      await admin.from("smm_orders").delete().eq("id", order.id);
      return debitErr.message.includes("INSUFFICIENT_BALANCE") ? fail("insufficient_balance", "Insufficient balance", 402) : fail("order_rejected", "Could not debit wallet", 409);
    }
    return await review(`Debit result unknown: ${debitErr.message}`);
  }
  // 8. Send to provider
  let provider = null;
  try {
    const res = await fetch(smmApiUrl, {
      method: "POST",
      body: new URLSearchParams({
        key: smmApiKey,
        action: "add",
        service: String(serviceId),
        link,
        quantity: String(quantity)
      }),
      signal: AbortSignal.timeout(PROVIDER_TIMEOUT_MS)
    });
    if (!res.ok) return await review(`Debited; provider HTTP ${res.status}`);
    provider = await res.json();
  } catch  {
    return await review("Debited; provider timeout or unreadable reply");
  }
  // Explicit rejection is the only case that is refunded automatically
  if (provider?.error && !provider.order) {
    const reason = String(provider.error);
    const { error } = await admin.rpc("wallet_post_entry", {
      p_direction: "credit",
      p_transaction_type: "refund",
      p_reference_type: "smm_order",
      p_reference_id: order.id,
      p_description: "Refund: provider rejected order",
      p_user: userId,
      p_amount: cost
    });
    if (error) return await review(`Rejected: ${reason}; refund unconfirmed (${cost})`);
    await save({
      status: "failed",
      refunded_amount: cost,
      error_note: `Provider failed: ${reason}`.slice(0, 500)
    });
    return json({
      error: "order_rejected",
      message: reason,
      refunded: true
    }, 400);
  }
  const providerOrderId = Number(provider?.order);
  if (!Number.isInteger(providerOrderId) || providerOrderId <= 0) {
    return await review("Debited; provider returned no valid order id");
  }
  // 9. Record acceptance
  await save({
    status: "processing",
    provider_order_id: providerOrderId
  });
  return json({
    ok: true,
    order_id: String(providerOrderId),
    cost,
    status: "processing"
  });
});

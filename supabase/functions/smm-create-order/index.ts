// smm-create-order
// Request body from Android SmmDataSource.kt:
//   { service_id: number, link: string, quantity: number, request_id: string }
// Secrets required:
//   SMM_API_URL, SMM_API_KEY, SUPABASE_URL, SUPABASE_ANON_KEY, SUPABASE_SERVICE_ROLE_KEY

import { createClient, SupabaseClient } from "npm:@supabase/supabase-js@2";

const PROVIDER_TIMEOUT_MS = 25_000;

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

function fail(errorCode: string, message: string, status = 400): Response {
  return json({ error: errorCode, message }, status);
}

async function fetchWithTimeout(url: string, init: RequestInit): Promise<Response> {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), PROVIDER_TIMEOUT_MS);
  try {
    return await fetch(url, { ...init, signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
}

async function computePrice(
  admin: SupabaseClient,
  serviceId: number,
  quantity: number,
): Promise<{ cost: number; name: string }> {
  const { data: svc, error } = await admin
    .from("smm_services")
    .select("name, sell_rate, min_qty, max_qty")
    .eq("service_id", serviceId)
    .maybeSingle();

  if (error || !svc) {
    throw new Error("SERVICE_UNAVAILABLE");
  }
  const minQty = Number(svc.min_qty ?? 1);
  const maxQty = Number(svc.max_qty ?? 1_000_000);
  if (quantity < minQty || quantity > maxQty) {
    throw new Error("INVALID_QUANTITY");
  }
  const rate = Number(svc.sell_rate ?? 0);
  if (!Number.isFinite(rate) || rate <= 0) {
    throw new Error("SERVICE_UNAVAILABLE");
  }
  return {
    cost: Math.round(((rate * quantity) / 1000) * 10000) / 10000,
    name: String(svc.name ?? `service ${serviceId}`),
  };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return fail("invalid_request", "Use POST", 405);

  const apiUrl = Deno.env.get("SMM_API_URL");
  const apiKey = Deno.env.get("SMM_API_KEY");
  const url = Deno.env.get("SUPABASE_URL")!;
  const anon = Deno.env.get("SUPABASE_ANON_KEY")!;
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  if (!apiUrl || !apiKey) {
    return fail("service_unavailable", "SMM provider secrets are not configured", 500);
  }

  const authHeader = req.headers.get("Authorization") ?? "";
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authHeader } } });
  const { data: userData, error: userErr } = await userClient.auth.getUser();
  if (userErr || !userData.user) return fail("order_rejected", "Sign in required", 401);
  const userId = userData.user.id;
  const testUserId = (Deno.env.get("TEST_USER_ID") ?? "").trim();
  const isTestUser = Boolean(testUserId && userId === testUserId);

  const body = await req.json().catch(() => null);
  const serviceId = Number(body?.service_id);
  const link = typeof body?.link === "string" ? body.link.trim() : "";
  const quantity = Number(body?.quantity);
  const requestId = typeof body?.request_id === "string" ? body.request_id.trim() : "";

  if (!Number.isFinite(serviceId) || serviceId <= 0 || !link || !Number.isFinite(quantity) || quantity <= 0 || requestId.length < 8) {
    return fail("invalid_request", "Invalid order payload", 400);
  }

  const admin = createClient(url, serviceKey, { auth: { persistSession: false } });

  // Idempotency check by user_id + request_id (column is total_cost, not cost)
  const { data: existing, error: existingErr } = await admin
    .from("smm_orders")
    .select("provider_order_id, total_cost, status")
    .eq("user_id", userId)
    .eq("request_id", requestId)
    .maybeSingle();
  if (existingErr) {
    console.error("idempotency lookup failed:", existingErr.message);
    return fail("service_unavailable", "Could not verify order state, try again", 503);
  }
  if (existing?.provider_order_id) {
    return json({
      order_id: String(existing.provider_order_id),
      cost: Number(existing.total_cost ?? 0),
      status: String(existing.status ?? "processing"),
    });
  }

  let cost: number;
  let serviceName: string;
  try {
    ({ cost, name: serviceName } = await computePrice(admin, serviceId, quantity));
  } catch (e) {
    const code = String((e as Error)?.message ?? "");
    if (code === "INVALID_QUANTITY") return fail("invalid_quantity", "Quantity out of range", 400);
    return fail("service_unavailable", "Service unavailable", 503);
  }

  const { error: debitErr } = await admin.rpc("debit_wallet", { p_user: userId, p_amount: cost });
  if (debitErr) {
    const msg = String(debitErr.message ?? "");
    if (msg.includes("INSUFFICIENT_BALANCE")) {
      return fail("insufficient_balance", "Insufficient balance", 402);
    }
    return fail("order_rejected", "Could not debit wallet", 409);
  }

  // Returns true only when credit_wallet actually succeeded.
  const refundWallet = async (): Promise<boolean> => {
    try {
      const { error } = await admin.rpc("credit_wallet", { p_user: userId, p_amount: cost });
      if (error) {
        console.error("credit_wallet failed:", { user_id: userId, amount: cost, reason: error.message });
        return false;
      }
      return true;
    } catch (e) {
      console.error("credit_wallet threw:", { user_id: userId, amount: cost, reason: String((e as Error)?.message ?? e) });
      return false;
    }
  };

  // Records a failed attempt. No provider_order_id on failure.
  const recordFailed = async (note: string) => {
    const { error } = await admin.from("smm_orders").upsert(
      {
        user_id: userId,
        service_id: serviceId,
        service_name: serviceName,
        link,
        quantity,
        total_cost: cost,
        status: "failed",
        request_id: requestId,
        error_note: note.slice(0, 500),
      },
      { onConflict: "user_id,request_id" },
    );
    if (error) console.error("smm_orders failed-row insert failed:", error.message);
  };

  if (isTestUser) {
    return json({
      order_id: `test-smm-${requestId.slice(0, 8)}`,
      cost,
      service_name: serviceName,
      status: "test_simulated",
      test_mode: true,
    });
  }

  // Standard SMM v2 form-encoded request
  const form = new URLSearchParams({
    key: apiKey,
    action: "add",
    service: String(serviceId),
    link,
    quantity: String(quantity),
  });

  let providerJson: any = null;
  let failStatus = 0;
  let failCode = "";
  let failReason = "";
  try {
    const res = await fetchWithTimeout(apiUrl, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: form.toString(),
    });
    providerJson = await res.json().catch(() => null);
    if (!res.ok) {
      failStatus = 502;
      failCode = "service_unavailable";
      failReason = `Provider HTTP ${res.status}`;
    } else if (!providerJson || providerJson.error || !providerJson.order) {
      failStatus = 400;
      failCode = "order_rejected";
      failReason = String(providerJson?.error ?? "Provider returned no order id");
    }
  } catch {
    failStatus = 502;
    failCode = "service_unavailable";
    failReason = "Provider timeout or unreachable";
  }

  if (failStatus) {
    const refunded = await refundWallet();
    const note = refunded
      ? `provider failed: ${failReason}`
      : `provider failed: ${failReason}; REFUND FAILED, manual credit of ${cost} USDT needed`;
    await recordFailed(note);
    return json({ error: failCode, message: failReason, refunded }, failStatus);
  }

  // Provider accepted the order: only now record it as processing.
  const orderId = String(providerJson.order);
  const { error: insertErr } = await admin.from("smm_orders").upsert(
    {
      user_id: userId,
      service_id: serviceId,
      service_name: serviceName,
      link,
      quantity,
      total_cost: cost,
      status: "processing",
      request_id: requestId,
      provider_order_id: orderId,
    },
    { onConflict: "user_id,request_id" },
  );
  if (insertErr) {
    // Order exists at provider; do not refund. Needs reconciliation.
    console.error("smm_orders insert failed after provider accepted order:", {
      provider_order_id: orderId,
      user_id: userId,
      reason: insertErr.message,
    });
    return json(
      {
        error: "order_record_failed",
        message: "Order placed at provider but not recorded; needs reconciliation",
        order_id: orderId,
        cost,
      },
      500,
    );
  }

  return json({ order_id: orderId, cost, status: "processing" });
});

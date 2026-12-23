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

async function computePriceUsdt(admin: SupabaseClient, serviceId: number, quantity: number): Promise<number> {
  const { data: svc, error } = await admin
    .from("smm_services")
    .select("sell_rate, min_qty, max_qty")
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
  return Math.round(((rate * quantity) / 1000) * 10000) / 10000;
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

  // Idempotency check by request_id + user_id
  const { data: existing } = await admin
    .from("smm_orders")
    .select("provider_order_id, cost, status")
    .eq("user_id", userId)
    .eq("request_id", requestId)
    .maybeSingle();
  if (existing?.provider_order_id) {
    return json({
      order_id: String(existing.provider_order_id),
      cost: Number(existing.cost ?? 0),
      status: String(existing.status ?? "processing"),
    });
  }

  let cost: number;
  try {
    cost = await computePriceUsdt(admin, serviceId, quantity);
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

  const refundWallet = async () => {
    try {
      const { error } = await admin.rpc("credit_wallet", { p_user: userId, p_amount: cost });
      if (error) console.error("credit_wallet failed:", error.message);
    } catch (e) {
      console.error("credit_wallet threw:", e);
    }
  };

    if (isTestUser) {
      return json({
        order_id: `test-smm-${requestId.slice(0, 8)}`,
        cost,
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
  try {
    const res = await fetchWithTimeout(apiUrl, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: form.toString(),
    });
    providerJson = await res.json().catch(() => null);
    if (!res.ok || !providerJson || providerJson.error || !providerJson.order) {
      await refundWallet();
      return fail("order_rejected", String(providerJson?.error ?? "Provider rejected order"), 502);
    }
  } catch {
    await refundWallet();
    return fail("service_unavailable", "Provider timeout or unreachable", 502);
  }

  const orderId = String(providerJson.order);
  const status = "processing";

  try {
    const { error } = await admin.from("smm_orders").insert({
    user_id: userId,
    service_id: serviceId,
    link,
    quantity,
    cost,
    status,
    request_id: requestId,
    provider_order_id: orderId,
  });
    if (error) console.error("smm_orders insert failed:", error.message);
  } catch (e) {
    console.error("smm_orders insert threw:", e);
  }

  return json({ order_id: orderId, cost, status });
});

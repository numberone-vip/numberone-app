// proxy-seller-service
// Actions:
//   { action: "catalog" }
//   { action: "buy", proxy_type: "isp" | "ipv4", country_code: string, period_days: 7|14|30|90, request_key: string }
//
// Secrets required: PROXY_SELLER_API_KEY, SUPABASE_URL, SUPABASE_ANON_KEY, SUPABASE_SERVICE_ROLE_KEY

import { createClient, SupabaseClient } from "npm:@supabase/supabase-js@2";

const PROVIDER_BASE = "https://proxy-seller.com/personal/api/v1";
const PROVIDER_TIMEOUT_MS = 25_000;

const COUNTRIES = [
  { code: "US", name: "الولايات المتحدة", flag: "🇺🇸" },
  { code: "DE", name: "ألمانيا", flag: "🇩🇪" },
  { code: "GB", name: "المملكة المتحدة", flag: "🇬🇧" },
  { code: "NL", name: "هولندا", flag: "🇳🇱" },
  { code: "FR", name: "فرنسا", flag: "🇫🇷" },
  { code: "AE", name: "الإمارات", flag: "🇦🇪" },
  { code: "TR", name: "تركيا", flag: "🇹🇷" },
  { code: "CA", name: "كندا", flag: "🇨🇦" },
];
const PROXY_TYPES = ["isp", "ipv4"] as const;
const PERIODS = [7, 14, 30, 90] as const;

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

function fail(code: string, message: string, status = 400): Response {
  return json({ ok: false, code, message }, status);
}

async function getMarkupPct(admin: SupabaseClient): Promise<number> {
  const { data, error } = await admin
    .from("app_pricing_config")
    .select("proxy_seller_markup_pct")
    .eq("singleton", true)
    .single();
  if (error || !data || data.proxy_seller_markup_pct == null) {
    throw new Error("MARKUP_MISSING");
  }
  return Number(data.proxy_seller_markup_pct);
}

async function getPrices(admin: SupabaseClient, markupPct: number) {
  const { data, error } = await admin.from("proxy_seller_base_rates").select("proxy_type, country_code, daily_rate_usdt");
  if (error) throw new Error("RATES_UNAVAILABLE");
  const prices: { proxy_type: string; country_code: string; period_days: number; price_usdt: number }[] = [];
  for (const row of data ?? []) {
    for (const days of PERIODS) {
      const base = Number(row.daily_rate_usdt) * days;
      prices.push({
        proxy_type: row.proxy_type,
        country_code: row.country_code,
        period_days: days,
        price_usdt: roundUsdt(base * (1 + markupPct / 100)),
      });
    }
  }
  return prices;
}

function roundUsdt(v: number): number {
  return Math.round(v * 100) / 100;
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

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return fail("METHOD_NOT_ALLOWED", "Use POST", 405);

  const apiKey = Deno.env.get("PROXY_SELLER_API_KEY");
  const url = Deno.env.get("SUPABASE_URL")!;
  const anon = Deno.env.get("SUPABASE_ANON_KEY")!;
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  if (!apiKey) return fail("SERVER_MISCONFIGURED", "Missing provider key", 500);

  // Identify the caller from their JWT. The service-role client is used only after this check.
  const authHeader = req.headers.get("Authorization") ?? "";
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authHeader } } });
  const { data: userData, error: userErr } = await userClient.auth.getUser();
  if (userErr || !userData.user) return fail("UNAUTHORIZED", "Sign in required", 401);
  const userId = userData.user.id;

  const admin = createClient(url, serviceKey);
  const body = await req.json().catch(() => null);
  if (!body || typeof body.action !== "string") return fail("INVALID_INPUT", "Missing action");

  let markupPct: number;
  try {
    markupPct = await getMarkupPct(admin);
  } catch {
    return fail("PRICING_UNAVAILABLE", "Pricing is temporarily unavailable", 503);
  }

  // ---------------------------------------------------------------- catalog
  if (body.action === "catalog") {
    let prices;
    try {
      prices = await getPrices(admin, markupPct);
    } catch {
      return fail("PRICING_UNAVAILABLE", "Pricing is temporarily unavailable", 503);
    }
    const { data: active, error: listErr } = await admin
      .from("static_proxy_orders")
      .select("id, ip, port_http, port_socks5, username, password, country_code, country_name, proxy_type, period_days, price_usdt, expires_at, status")
      .eq("user_id", userId)
      .eq("status", "active")
      .gt("expires_at", new Date().toISOString())
      .order("created_at", { ascending: false });
    if (listErr) return fail("DB_ERROR", "Could not load your proxies", 500);

    const { data: wallet } = await admin.from("wallets").select("balance").eq("user_id", userId).maybeSingle();

    return json({
      ok: true,
      countries: COUNTRIES,
      proxy_types: PROXY_TYPES,
      periods: PERIODS,
      prices,
      active: active ?? [],
      balance_usdt: Number(wallet?.balance ?? 0),
    });
  }

  // ---------------------------------------------------------------- buy
  if (body.action === "buy") {
    const proxyType = body.proxy_type;
    const countryCode = body.country_code;
    const periodDays = Number(body.period_days);
    const requestKey = body.request_key;

    const country = COUNTRIES.find((c) => c.code === countryCode);
    if (!PROXY_TYPES.includes(proxyType) || !country || !PERIODS.includes(periodDays as any) ||
        typeof requestKey !== "string" || requestKey.length < 8) {
      return fail("INVALID_INPUT", "Invalid proxy request");
    }

    // Price is computed on the server only. The client price is never trusted.
    const { data: rate, error: rateErr } = await admin
      .from("proxy_seller_base_rates")
      .select("daily_rate_usdt")
      .eq("proxy_type", proxyType)
      .eq("country_code", countryCode)
      .single();
    if (rateErr || !rate) return fail("PRICING_UNAVAILABLE", "No price for this selection", 404);
    const price = roundUsdt(Number(rate.daily_rate_usdt) * periodDays * (1 + markupPct / 100));

    // Idempotency: a repeated press with the same key returns the existing order instead of charging again.
    const { data: inserted, error: insErr } = await admin
      .from("static_proxy_orders")
      .insert({
        user_id: userId,
        request_key: requestKey,
        status: "pending",
        country_code: country.code,
        country_name: country.name,
        proxy_type: proxyType,
        period_days: periodDays,
        price_usdt: price,
      })
      .select("id")
      .maybeSingle();

    if (insErr || !inserted) {
      const { data: existing } = await admin
        .from("static_proxy_orders")
        .select("id, status")
        .eq("request_key", requestKey)
        .eq("user_id", userId)
        .maybeSingle();
      if (!existing) return fail("DB_ERROR", "Could not start the order", 500);
      if (existing.status === "active") return json({ ok: true, order_id: existing.id, status: "active" });
      if (existing.status === "pending") return fail("PENDING", "Order is still being processed", 409);
      return fail("ALREADY_SETTLED", "This request was already settled. Start a new purchase.", 409);
    }

    const orderId = inserted.id;
    const settleFailed = async (code: string, message: string, refund: boolean) => {
      if (refund) await admin.rpc("credit_wallet", { p_user: userId, p_amount: price });
      await admin.from("static_proxy_orders").update({ status: "failed", updated_at: new Date().toISOString() }).eq("id", orderId);
      return fail(code, message, code === "INSUFFICIENT_BALANCE" ? 402 : 502);
    };

    // Debit the wallet atomically. The DB raises INSUFFICIENT_BALANCE when funds are short.
    const { error: debitErr } = await admin.rpc("debit_wallet", { p_user: userId, p_amount: price });
    if (debitErr) {
      const insufficient = (debitErr.message ?? "").includes("INSUFFICIENT_BALANCE");
      return settleFailed(
        insufficient ? "INSUFFICIENT_BALANCE" : "WALLET_ERROR",
        insufficient ? "Insufficient balance" : "Could not debit wallet",
        false,
      );
    }

    // Request the proxy from the provider. Any failure refunds the wallet.
    let providerData: any;
    try {
      const res = await fetchWithTimeout(`${PROVIDER_BASE}/${apiKey}/order/make`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          product_type: proxyType,
          country: country.code,
          period: periodDays,
          count: 1,
        }),
      });
      const payload = await res.json().catch(() => null);
      if (!res.ok || !payload || payload.status !== "success" || !payload.data) {
        return await settleFailed("PROVIDER_ERROR", "Provider rejected the order", true);
      }
      providerData = payload.data;
    } catch {
      return await settleFailed("PROVIDER_ERROR", "Provider did not respond", true);
    }

    // Assumed response shape: data.list[0] = { ip, port_http, port_socks5, login, password }.
    const item = providerData.list?.[0];
    if (!item || !item.ip) {
      return await settleFailed("PROVIDER_ERROR", "Provider returned no proxy", true);
    }
    const expiresAt = new Date(Date.now() + periodDays * 86_400_000).toISOString();

    const { error: updErr } = await admin
      .from("static_proxy_orders")
      .update({
        status: "active",
        ip: item.ip,
        port_http: item.port_http,
        port_socks5: item.port_socks5,
        username: item.login,
        password: item.password,
        provider_order_id: String(providerData.order_id ?? ""),
        expires_at: expiresAt,
        updated_at: new Date().toISOString(),
      })
      .eq("id", orderId);
    if (updErr) {
      // The proxy exists at the provider but was not saved. Record it for manual reconciliation.
      console.error("RECONCILE_NEEDED", { orderId, providerOrder: providerData.order_id });
      return fail("RECONCILE_NEEDED", "Order received, delivery is being verified", 202);
    }

    return json({
      ok: true,
      order: {
        id: orderId,
        ip: item.ip,
        port_http: item.port_http,
        port_socks5: item.port_socks5,
        username: item.login,
        password: item.password,
        country_code: country.code,
        country_name: country.name,
        proxy_type: proxyType,
        period_days: periodDays,
        price_usdt: price,
        expires_at: expiresAt,
      },
    });
  }

  if (body.action === "check") {
    const ip = String(body.ip || "").trim();
    const port = Number(body.port || 8080);
    if (!ip || !port) {
      return json({ ok: false, alive: false, error: "INVALID_INPUT" }, 400);
    }
    const t0 = Date.now();
    try {
      const conn = await Promise.race([
        Deno.connect({ hostname: ip, port }),
        new Promise<never>((_, rej) => setTimeout(() => rej(new Error("timeout")), 4500)),
      ]);
      try { (conn as Deno.Conn).close(); } catch {}
      return json({ ok: true, alive: true, latency_ms: Date.now() - t0 });
    } catch {
      return json({ ok: true, alive: false, latency_ms: Date.now() - t0 });
    }
  }

  return fail("INVALID_INPUT", "Unknown action");
});

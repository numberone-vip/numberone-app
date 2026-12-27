import { createClient } from "npm:@supabase/supabase-js@2";
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS"
};
const json = (value, status = 200)=>new Response(JSON.stringify(value), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
const FIVE_SIM_BASE = "https://5sim.net/v1";
let runtimeFiveSimApiKey = Deno.env.get("FIVESIM_API_KEY") ?? "";
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const directAnonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const publishableKeyMap = (()=>{
  try {
    return JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
  } catch  {
    return {};
  }
})();
const SUPABASE_ANON_KEY = directAnonKey || publishableKeyMap.default || publishableKeyMap.anon || "";
const SUPABASE_SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const RENT_FALLBACK_COUNTRIES = [
  "russia",
  "england",
  "germany",
  "netherlands",
  "poland",
  "spain",
  "estonia",
  "latvia",
  "lithuania"
];
// Duration in hours for each rental product key that 5SIM uses for fixed-length hosting numbers.
const RENT_DURATION_HOURS = {
  "3hours": 3,
  "1day": 24,
  "7days": 168,
  "30days": 720
};
// Abuse guard: per-user budget for actions that make upstream 5SIM calls.
// poll / request_next_sms / cancel / latest_activation / register_device_token are NOT limited,
// because the app needs them while a purchase is in progress.
const LIMITED_ACTIONS = new Set([
  "countries",
  "prices",
  "products",
  "catalog",
  "quote",
  "purchase",
  "rent_catalog",
  "rent_countries",
  "rent_quote",
  "buy_rent"
]);
const LIMIT_PER_MINUTE = 12;
// Public catalogue actions need no session; they get a per-IP limit instead.
const ANON_LIMIT_PER_MINUTE = 30;
const anonHits = new Map();
function anonRateOk(request) {
  const ip = request.headers.get("cf-connecting-ip") ?? (request.headers.get("x-forwarded-for") ?? "unknown").split(",")[0].trim();
  const now = Date.now();
  const hits = (anonHits.get(ip) ?? []).filter((t)=>now - t < 60_000);
  if (hits.length >= ANON_LIMIT_PER_MINUTE) {
    anonHits.set(ip, hits);
    return false;
  }
  hits.push(now);
  anonHits.set(ip, hits);
  if (anonHits.size > 5000) anonHits.clear();
  return true;
}
// Short-lived cache for read-only catalogue data (5 minutes). Quotes and purchases never use it,
// so a charged price always comes from a live 5SIM price check.
const CACHE_TTL_MS = 5 * 60_000;
const CACHE_MAX_ENTRIES = 300;
const responseCache = new Map();
async function cached(key, load) {
  const hit = responseCache.get(key);
  if (hit && hit.expires > Date.now()) return hit.value;
  const value = await load();
  if (responseCache.size >= CACHE_MAX_ENTRIES) responseCache.clear();
  responseCache.set(key, {
    expires: Date.now() + CACHE_TTL_MS,
    value
  });
  return value;
}
class HttpError extends Error {
  status;
  providerStatus;
  constructor(message, status = 400, providerStatus){
    super(message);
    this.status = status;
    this.providerStatus = providerStatus;
  }
}
function requiredString(value, label) {
  if (typeof value !== "string" || !value.trim()) throw new HttpError(`${label} is required`);
  return value.trim();
}
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
function codeParam(value, label) {
  const v = requiredString(value, label);
  if (!/^[a-z0-9_-]{1,40}$/i.test(v)) throw new HttpError(`${label} is invalid`, 400);
  return v;
}
function parseRentHours(value) {
  const hours = Number(value ?? 720);
  if (hours !== 168 && hours !== 720) throw new HttpError("hours must be 168 or 720", 400);
  return hours;
}
// Live hosting products for a country. Tries the authenticated user endpoint first (with the
// server-side FIVESIM_API_KEY), then falls back to the guest endpoint. Logs a summary of all
// Category values and every non-activation entry so the real rental keys are visible in logs.
// A product is a rental when its Category is "hosting" (or, if Category is missing, its key
// is a known duration). Only entries with Qty > 0 and Price > 0 are returned.
async function rentProducts(country) {
  const suffix = `products/${encodeURIComponent(country)}/any`;
  let raw;
  let source = "user";
  try {
    raw = await providerRequest(`user/${suffix}`, true);
  } catch (error) {
    source = "guest";
    console.error("rent products: user endpoint failed, falling back to guest", error instanceof Error ? error.message : String(error));
    raw = await providerRequest(`guest/${suffix}`, false);
  }
  const entries = Object.entries(raw ?? {});
  const categoryCounts = {};
  for (const [, value] of entries){
    const category = String(value?.Category ?? "(missing)");
    categoryCounts[category] = (categoryCounts[category] ?? 0) + 1;
  }
  const nonActivation = entries.filter(([, value])=>String(value?.Category ?? "").toLowerCase() !== "activation").slice(0, 60).map(([key, value])=>[
      key,
      value?.Category ?? null,
      value?.Qty ?? null,
      value?.Price ?? null
    ]);
  console.log("rent products", JSON.stringify({
    country,
    source,
    keyCount: entries.length,
    categoryCounts,
    nonActivation
  }));
  return entries.flatMap(([key, value])=>{
    const category = String(value?.Category ?? "").toLowerCase();
    const qty = Number(value?.Qty ?? 0);
    const price = Number(value?.Price ?? 0);
    const isRent = category === "hosting" || category === "" && key in RENT_DURATION_HOURS;
    if (!isRent || !(qty > 0) || !(price > 0)) return [];
    return [
      {
        key,
        qty,
        price
      }
    ];
  });
}
// Never substitute a different provider duration: a scaled quote must not buy a shorter/longer rental.
function pickRentProduct(products, hours) {
  const exactKey = hours === 168 ? "7days" : "30days";
  const product = products.find((item)=>item.key === exactKey);
  return product ? {
    ...product,
    scale: 1
  } : null;
}
function rentPricing(product, config) {
  const basePrice = roundMoney(product.price * product.scale * config.provider_to_wallet_rate);
  return {
    base_price: basePrice,
    final_price: calculatePrice(basePrice, config)
  };
}
// Links the 5SIM order to the reservation. The number is already bought at this point, so a
// failed link is retried and never refunded.
async function attachProviderOrder(admin, userId, requestId, order) {
  let lastError = null;
  for(let attempt = 1; attempt <= 3; attempt++){
    try {
      await rpc(admin, "virtual_numbers_attach_provider_activation", {
        p_user_id: userId,
        p_request_id: requestId,
        p_provider_activation_id: order.id,
        p_provider_price: Number(order.price ?? 0),
        p_phone: order.phone,
        p_status: order.status,
        p_expires_at: order.expires ?? null
      });
      return;
    } catch (error) {
      lastError = error;
      await new Promise((resolve)=>setTimeout(resolve, 300 * attempt));
    }
  }
  console.error("CRITICAL: 5SIM order not linked", JSON.stringify({
    requestId,
    providerOrderId: order.id,
    phone: order.phone,
    error: String(lastError)
  }));
  throw new HttpError("5SIM issued the number but linking it to your request failed. Contact support with this request ID; the wallet reservation is retained.", 503);
}
function roundMoney(value) {
  return Math.round((value + Number.EPSILON) * 10000) / 10000;
}
// Price tolerance: a live increase up to this share of the price shown is absorbed by the server (no refusal).
// Larger increases are refused and refunded. Set PRICE_TOLERANCE_PCT to change it (default 10).
const PRICE_TOLERANCE = Math.max(0, Number(Deno.env.get("PRICE_TOLERANCE_PCT") ?? "10") || 0) / 100;
function isAbnormalIncrease(newPrice, oldPrice) {
  return newPrice > oldPrice * (1 + PRICE_TOLERANCE) + 1e-9;
}
// Mirrors the database pricing rule (private.virtual_number_final_price): percent or fixed margin,
// never below the base price. Quote, reservation and commit all use this same rule.
function calculatePrice(basePrice, config) {
  const markup = config.margin_mode === "fixed" ? config.margin_fixed : basePrice * (config.margin_percent / 100);
  const percentPrice = roundMoney(basePrice + markup);
  return Math.max(percentPrice, roundMoney(basePrice));
}
// Final price for a commit, computed with the pricing captured at reservation time
// (margin mode, percent and fixed amount), exactly as the database validates it.
function reservedFinalPrice(basePrice, pricing) {
  const raw = pricing.mode === "fixed" ? basePrice + pricing.fixed : basePrice * (1 + pricing.percent / 100);
  return Math.max(roundMoney(raw), roundMoney(basePrice));
}
// Pricing captured by virtual_numbers_reserve_wallet (returned in both reserve branches).
function reservationPricing(reservation) {
  return {
    mode: reservation?.margin_mode === "fixed" ? "fixed" : "percent",
    percent: Number(reservation?.margin_percent),
    fixed: Number(reservation?.margin_fixed ?? 0)
  };
}
async function providerRequest(path, authenticated = true) {
  const headers = {
    "User-Agent": "NumberOn/1.0",
    Accept: "application/json"
  };
  if (authenticated) {
    if (!runtimeFiveSimApiKey) throw new HttpError("5SIM API key is not configured in Supabase", 503);
    headers.Authorization = `Bearer ${runtimeFiveSimApiKey}`;
  }
  const response = await fetch(`${FIVE_SIM_BASE}/${path.replace(/^\//, "")}`, {
    headers,
    signal: AbortSignal.timeout(20000)
  });
  const raw = await response.text();
  let payload = raw;
  try {
    payload = raw ? JSON.parse(raw) : {};
  } catch  {}
  if (!response.ok) {
    const detail = typeof payload === "string" ? payload : JSON.stringify(payload);
    console.error("5SIM request failed", path.split("/")[0], response.status, detail.slice(0, 350));
    // A provider 401/403 means OUR key or account is misconfigured. Never return it to the app:
    // the Android client treats 401 as an expired session and signs the user out.
    if (response.status === 401 || response.status === 403) {
      throw new HttpError("Virtual number service is temporarily unavailable", 503, response.status);
    }
    // Keep the status for refund decisions (definitive 4xx vs ambiguous 5xx).
    throw new HttpError(`Virtual number provider rejected the request (${response.status})`, response.status);
  }
  return payload;
}
async function providerRequestWithRaw(path) {
  const headers = {
    "User-Agent": "NumberOn/1.0",
    Accept: "application/json"
  };
  if (!runtimeFiveSimApiKey) throw new HttpError("5SIM API key is not configured in Supabase", 503);
  headers.Authorization = "Bearer " + runtimeFiveSimApiKey;
  const cleanPath = path.startsWith("/") ? path.slice(1) : path;
  const response = await fetch(FIVE_SIM_BASE + "/" + cleanPath, {
    headers,
    signal: AbortSignal.timeout(20000)
  });
  const rawText = await response.text();
  let payload = rawText;
  try {
    payload = rawText ? JSON.parse(rawText) : {};
  } catch  {}
  if (!response.ok) {
    const detail = typeof payload === "string" ? payload : JSON.stringify(payload);
    console.error("5SIM request failed", cleanPath.split("/")[0], response.status, detail.slice(0, 350));
    if (response.status === 401 || response.status === 403) throw new HttpError("Virtual number service is temporarily unavailable", 503, response.status);
    throw new HttpError("Virtual number provider rejected the request (" + response.status + ")", response.status);
  }
  return {
    payload,
    rawResponse: typeof payload === "string" ? {
      raw_text: payload
    } : payload
  };
}
async function getPricingConfig(admin) {
  const { data, error } = await admin.rpc("virtual_numbers_get_pricing_config");
  if (error || !data) throw new HttpError(`Pricing configuration is unavailable: ${error?.message ?? "empty result"}`, 503);
  const config = Array.isArray(data) ? data[0] : data;
  if (!(Number(config.provider_to_wallet_rate) > 0)) throw new HttpError("Invalid provider-to-wallet conversion rate", 503);
  const marginMode = config.margin_mode === "fixed" ? "fixed" : "percent";
  const marginPercent = Number(config.margin_percent ?? 0);
  const marginFixed = Number(config.margin_fixed ?? 0);
  if (!Number.isFinite(marginPercent) || marginPercent < 0 || !Number.isFinite(marginFixed) || marginFixed < 0) {
    throw new HttpError("Invalid 5SIM pricing margin configuration", 503);
  }
  return {
    wallet_currency: config.wallet_currency || "USDT",
    provider_to_wallet_rate: Number(config.provider_to_wallet_rate),
    margin_mode: marginMode,
    margin_percent: marginPercent,
    margin_fixed: marginFixed
  };
}
async function requireUser(request) {
  const authorization = request.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) throw new HttpError("Authentication required", 401);
  const userClient = createClient(SUPABASE_URL, SUPABASE_ANON_KEY, {
    global: {
      headers: {
        Authorization: authorization
      }
    },
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const { data, error } = await userClient.auth.getUser();
  if (error || !data.user) throw new HttpError("Invalid or expired session", 401);
  const admin = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  return {
    user: data.user,
    admin,
    userClient
  };
}
// Returns false when the user has used up the per-minute budget. Fails closed on error.
async function withinBudget(admin, userId) {
  const { data, error } = await admin.rpc("service_consume_rate_limit", {
    p_user: userId,
    p_bucket: "fivesim-api",
    p_limit: LIMIT_PER_MINUTE,
    p_window_seconds: 60
  });
  if (error) {
    console.error("rate limit check failed", error.message);
    return false;
  }
  return data === true;
}
async function getOperatorSpeedMap(admin, countryCode, serviceCode) {
  const speedByOperator = new Map();
  let timeoutId;
  try {
    const speedRequest = admin.rpc("fivesim_operator_speed", {
      p_country: countryCode,
      p_service: serviceCode,
      p_min_samples: 20,
      p_days: 30
    });
    const timeout = new Promise((_, reject)=>{
      timeoutId = setTimeout(()=>reject(new Error("operator speed lookup timed out")), 1500);
    });
    const result = await Promise.race([
      speedRequest,
      timeout
    ]);
    if (result.error) {
      console.warn("operator speed lookup failed; using stock fallback", result.error.message);
      return speedByOperator;
    }
    for (const row of result.data ?? []){
      const operator = String(row.operator ?? "").trim().toLowerCase();
      const samples = Number(row.samples ?? 0);
      const avgSeconds = Number(row.avg_seconds);
      if (!operator || samples < 20 || !Number.isFinite(avgSeconds) || avgSeconds < 0) continue;
      speedByOperator.set(operator, avgSeconds);
    }
  } catch (error) {
    console.warn("operator speed lookup unavailable; using stock fallback", error instanceof Error ? error.message : String(error));
  } finally{
    if (timeoutId !== undefined) clearTimeout(timeoutId);
  }
  return speedByOperator;
}
// Live quote used before a purchase. Never cached.
async function quoteFor(admin, countryCode, serviceCode) {
  const [rawPrices, config] = await Promise.all([
    providerRequest(`guest/prices?country=${encodeURIComponent(countryCode)}&product=${encodeURIComponent(serviceCode)}`, false),
    getPricingConfig(admin)
  ]);
  const byCountry = rawPrices?.[countryCode];
  const byProduct = byCountry?.[serviceCode] ?? {};
  const operators = Object.entries(byProduct).flatMap(([name, data])=>{
    const raw = data;
    const successRate = Number(raw.rate);
    const availableQty = Number(raw.count ?? 0);
    const providerCost = Number(raw.cost ?? 0);
    const basePrice = roundMoney(providerCost * config.provider_to_wallet_rate);
    // Eligibility remains strictly stock + valid positive price.
    if (!(availableQty > 0) || !Number.isFinite(providerCost) || !(providerCost > 0) || !(basePrice > 0)) return [];
    return [
      {
        name,
        success_rate: Number.isFinite(successRate) ? successRate : null,
        available_qty: availableQty,
        base_price: basePrice
      }
    ];
  });
  // Speed is a secondary tie-breaker only. Failure/timeout never blocks provider prices.
  const speedByOperator = await getOperatorSpeedMap(admin, countryCode, serviceCode);
  operators.sort((a, b)=>{
    const successDifference = (b.success_rate ?? -1) - (a.success_rate ?? -1);
    if (successDifference !== 0) return successDifference;
    const speedA = speedByOperator.get(a.name.toLowerCase()) ?? Number.POSITIVE_INFINITY;
    const speedB = speedByOperator.get(b.name.toLowerCase()) ?? Number.POSITIVE_INFINITY;
    if (speedA !== speedB) return speedA - speedB;
    return b.available_qty - a.available_qty;
  });
  return {
    quote: {
      country_code: countryCode,
      service_code: serviceCode,
      currency: config.wallet_currency,
      operators
    },
    config
  };
}
async function rpc(admin, name, args) {
  const { data, error } = await admin.rpc(name, args);
  if (error) {
    console.error("RPC failed", name, error.message);
    if (error.code === "55000" && error.message?.includes("لديك طلب قيد المعالجة حالياً")) {
      throw new HttpError("لديك طلب قيد المعالجة حالياً، يرجى الانتظار أو تحديث الطلب", 409);
    }
    // Database raises user-facing messages (e.g. insufficient balance); pass only that text.
    throw new HttpError(error.message || "Service temporarily unavailable", 500);
  }
  return data;
}
function extractLatestSms(provider) {
  const candidates = [];
  const roots = [
    provider,
    provider?.data,
    provider?.result,
    provider?.activation
  ].filter(Boolean);
  for (const root of roots){
    const value = root?.sms ?? root?.messages ?? root?.inbox;
    if (Array.isArray(value)) candidates.push(...value);
    else if (value && typeof value === "object") {
      const nested = value.messages ?? value.items ?? value.data;
      if (Array.isArray(nested)) candidates.push(...nested);
      else candidates.push(value);
    } else if (typeof value === "string" && value.trim()) candidates.push({
      text: value
    });
  }
  const latest = candidates.length ? candidates[candidates.length - 1] : null;
  const firstText = (...values)=>{
    for (const value of values){
      if (typeof value === "string" && value.trim()) return value.trim();
      if (typeof value === "number" && Number.isFinite(value)) return String(value);
    }
    return null;
  };
  const text = firstText(typeof latest === "string" ? latest : null, latest?.text, latest?.message, latest?.body, latest?.content, latest?.sms_text, latest?.sms, latest?.data?.text, ...roots.flatMap((root)=>[
      root?.sms_text,
      root?.message,
      root?.text,
      root?.body
    ]));
  let code = firstText(latest?.code, latest?.otp, latest?.pin, latest?.verification_code, latest?.sms_code, latest?.data?.code, ...roots.flatMap((root)=>[
      root?.sms_code,
      root?.code,
      root?.otp,
      root?.pin,
      root?.verification_code
    ]));
  if (!code && text) {
    const match = text.match(/(?:^|\D)(\d{4,8})(?:\D|$)/);
    if (match) code = match[1];
  }
  return {
    code,
    text
  };
}
function latestSms(providerOrder) {
  return extractLatestSms(providerOrder);
}
function normalizeOrder(row, providerOrder) {
  const sms = providerOrder ? latestSms(providerOrder) : {
    code: row.sms_code ?? null,
    text: row.sms_text ?? null
  };
  return {
    activation_id: String(row.activation_id ?? row.id),
    phone: String(providerOrder?.phone ?? row.phone),
    status: String(providerOrder?.status ?? row.status ?? "PENDING"),
    sms_code: sms.code,
    sms_text: sms.text,
    expires_at: providerOrder?.expires ?? row.expires_at ?? null,
    charged_price: Number(row.charged_price ?? row.final_price ?? 0),
    base_price: Number(row.base_price ?? 0),
    product_code: String(row.product_code ?? row.service_code ?? providerOrder?.product ?? ""),
    country_code: String(row.country_code ?? providerOrder?.country ?? "")
  };
}
async function getOwnedActivation(admin, userId, activationId) {
  return await rpc(admin, "virtual_numbers_get_my_activation", {
    p_user_id: userId,
    p_activation_id: activationId
  });
}
async function reserveWallet(admin, userId, requestId, countryCode, serviceCode, operator, basePrice, finalPrice) {
  return await rpc(admin, "virtual_numbers_reserve_wallet", {
    p_user_id: userId,
    p_request_id: requestId,
    p_country_code: countryCode,
    p_service_code: serviceCode,
    p_operator: operator,
    p_base_price: basePrice,
    p_final_price: finalPrice
  });
}
// pricing is the margin captured at reservation time (see reservationPricing). The commit uses it,
// never the live setting, so an admin change made after the reservation cannot break the commit.
async function commitPurchase(admin, userId, requestId, providerOrder, countryCode, quotedBasePrice, config, pricing) {
  if (!pricing || !Number.isFinite(pricing.percent) || pricing.percent < 0 || !Number.isFinite(pricing.fixed) || pricing.fixed < 0) {
    throw new HttpError("The reserved pricing is missing; the order is held for reconciliation.", 503);
  }
  const providerPrice = Number(providerOrder.price);
  const actualBasePrice = Number.isFinite(providerPrice) && providerPrice > 0 ? roundMoney(providerPrice * config.provider_to_wallet_rate) : quotedBasePrice;
  const actualFinalPrice = reservedFinalPrice(actualBasePrice, pricing);
  const result = await rpc(admin, "virtual_numbers_commit_purchase", {
    p_user_id: userId,
    p_request_id: requestId,
    p_provider_activation_id: providerOrder.id,
    p_phone: providerOrder.phone,
    p_status: providerOrder.status,
    p_expires_at: providerOrder.expires ?? null,
    p_base_price: actualBasePrice,
    p_final_price: actualFinalPrice,
    p_country_code: countryCode,
    p_service_code: providerOrder.product,
    p_operator: providerOrder.operator ?? "any"
  });
  if (result?.manual_review === true) {
    throw new HttpError("5SIM created the activation, but the final price exceeds the reserved amount and the wallet cannot cover the difference. The order is held for support reconciliation; it will not be purchased twice.", 409);
  }
  return normalizeOrder(result, providerOrder);
}
// Builds the catalogue for the app (countries and services). Cached for 5 minutes.
async function buildCatalog(admin, requestedServiceCode) {
  const [countryMap, rawPrices, allProductsRaw, { data: configuredProducts }] = await Promise.all([
    providerRequest("guest/countries", false),
    providerRequest(requestedServiceCode ? `guest/prices?product=${encodeURIComponent(requestedServiceCode)}` : "guest/prices", false),
    providerRequest("guest/products/any/any", false).catch(()=>({})),
    admin.rpc("virtual_numbers_get_enabled_services")
  ]);
  // Restore the full 5SIM country catalog. A country is included when any
  // available product has at least one operator with count > 0 and a valid positive price.
  // No operator (including virtual34) or success-rate threshold is excluded.
  const countries = Object.entries(countryMap).flatMap(([countryCode, value])=>{
    const countryPrices = rawPrices?.[countryCode] ?? {};
    const productsToCheck = requestedServiceCode ? [
      requestedServiceCode
    ] : Object.keys(countryPrices);
    let availableServiceCount = 0;
    let bestRate = -1;
    let totalStock = 0;
    for (const productCode of productsToCheck){
      const operators = countryPrices?.[productCode] ?? {};
      let serviceAvailable = false;
      for (const raw of Object.values(operators)){
        const data = raw;
        const count = Number(data?.count ?? 0);
        const cost = Number(data?.cost ?? 0);
        const rate = Number(data?.rate);
        if (!(count > 0) || !Number.isFinite(cost) || !(cost > 0)) continue;
        serviceAvailable = true;
        totalStock += count;
        if (Number.isFinite(rate) && rate > bestRate) bestRate = rate;
      }
      if (serviceAvailable) availableServiceCount++;
    }
    if (availableServiceCount === 0 || totalStock <= 0) return [];
    const iso = Object.keys(value?.iso ?? {})[0] ?? "";
    const dialCode = Object.keys(value?.prefix ?? {})[0] ?? "";
    return [
      {
        name: String(value?.text_en ?? countryCode),
        country_code: countryCode,
        iso,
        dial_code: dialCode,
        available_services: availableServiceCount,
        best_success_rate: bestRate >= 0 ? bestRate : null,
        available_qty: totalStock
      }
    ];
  }).sort((a, b)=>b.available_services - a.available_services || b.available_qty - a.available_qty || (b.best_success_rate ?? -1) - (a.best_success_rate ?? -1) || a.name.localeCompare(b.name));
  // "hosting" (long-term rental numbers) is closed in Number One: 5SIM is activation-only,
  // so it is excluded from the service list even if the provider or the DB lists it.
  const excludedServices = new Set([
    "whatsapp",
    "paypal",
    "gmail",
    "google",
    "openai",
    "chatgpt",
    "hosting"
  ]);
  const pinned = [
    {
      code: "telegram",
      name: "Telegram"
    },
    {
      code: "facebook",
      name: "Facebook"
    },
    {
      code: "instagram",
      name: "Instagram"
    },
    {
      code: "tiktok",
      name: "TikTok"
    },
    {
      code: "snapchat",
      name: "Snapchat"
    },
    {
      code: "twitter",
      name: "X (Twitter)"
    }
  ];
  const productsByCode = new Map();
  for (const item of pinned)productsByCode.set(item.code.toLowerCase(), item);
  if (Array.isArray(configuredProducts)) {
    for (const item of configuredProducts){
      const code = String(item.code ?? "").trim().toLowerCase();
      if (code && !excludedServices.has(code)) productsByCode.set(code, {
        code,
        name: String(item.name ?? code)
      });
    }
  }
  if (allProductsRaw && typeof allProductsRaw === "object") {
    for (const key of Object.keys(allProductsRaw)){
      const code = key.trim().toLowerCase();
      if (!code || excludedServices.has(code) || productsByCode.has(code)) continue;
      const pretty = code.charAt(0).toUpperCase() + code.slice(1);
      productsByCode.set(code, {
        code,
        name: pretty
      });
    }
  }
  const products = [
    ...productsByCode.values()
  ].filter((item)=>!excludedServices.has(item.code.toLowerCase()));
  return {
    countries,
    services: products
  };
}
Deno.serve(async (request)=>{
  if (request.method === "OPTIONS") return new Response("ok", {
    headers: corsHeaders
  });
  if (request.method !== "POST") return json({
    error: "POST required"
  }, 405);
  try {
    if (!SUPABASE_URL || !SUPABASE_ANON_KEY || !SUPABASE_SERVICE_ROLE_KEY) {
      throw new HttpError("Supabase Edge Function secrets are incomplete", 503);
    }
    const PUBLIC_ACTIONS = new Set([
      "countries",
      "prices",
      "products",
      "catalog",
      "quote",
      "rent_countries",
      "rent_catalog"
    ]);
    const peekBody = await request.clone().json().catch(()=>({}));
    const isPublicAction = PUBLIC_ACTIONS.has(String(peekBody?.action ?? ""));
    let user = null;
    let admin;
    let userClient = null;
    if (isPublicAction) {
      if (!anonRateOk(request)) throw new HttpError("عدد كبير من الطلبات، يرجى الانتظار دقيقة واحدة.", 429);
      admin = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, {
        auth: {
          persistSession: false,
          autoRefreshToken: false
        }
      });
    } else {
      ({ user, admin, userClient } = await requireUser(request));
    }
    // The existing fivesim-api deployment already reads the 5SIM token from the
    // server-side FIVESIM_API_KEY secret. Keep this compatibility; never fetch it
    // through a client-callable database RPC or ship it to Android.
    if (!runtimeFiveSimApiKey) throw new HttpError("FIVESIM_API_KEY Edge Function secret is missing", 503);
    const body = await request.json();
    const action = requiredString(body.action, "action");
    // Abuse guard for actions that call 5SIM upstream.
    if (LIMITED_ACTIONS.has(action) && !isPublicAction && !await withinBudget(admin, user.id)) {
      throw new HttpError("عدد كبير من الطلبات، يرجى الانتظار دقيقة واحدة.", 429);
    }
    // 5SIM is activation-only in Number One. All hosting/rental endpoints are
    // deliberately closed; permanent monthly subscriptions belong to Telnyx.
    if (action === "buy_rent" || action === "rent" || action.startsWith("rent_")) {
      throw new HttpError("Monthly subscriptions are available exclusively through Telnyx. 5SIM supports temporary one-time activations only.", 410);
    }
    // Backwards-compatible actions from the already deployed fivesim-api v1.
    // Existing admin and catalogue clients continue to work after this function is updated.
    if (action === "countries") {
      const data = await cached("countries", ()=>providerRequest("guest/countries", false));
      return json({
        data
      });
    }
    if (action === "prices") {
      const country = body.country == null ? "" : String(body.country).trim().toLowerCase();
      const product = body.product == null ? "" : String(body.product).trim().toLowerCase();
      if (country && !/^[a-z0-9]+$/.test(country)) throw new HttpError("Invalid country", 400);
      if (product && !/^[a-z0-9_-]+$/.test(product)) throw new HttpError("Invalid product", 400);
      const query = new URLSearchParams();
      if (country) query.set("country", country);
      if (product) query.set("product", product);
      const queryString = query.toString();
      const suffix = queryString ? `?${queryString}` : "";
      const data = await cached(`prices:${queryString}`, ()=>providerRequest(`guest/prices${suffix}`, false));
      return json({
        data
      });
    }
    if (action === "products") {
      const country = requiredString(body.country, "country").toLowerCase();
      const operator = String(body.operator ?? "any").trim().toLowerCase();
      if (!/^[a-z0-9]+$/.test(country) || !/^[a-z0-9_-]+$/.test(operator)) {
        throw new HttpError("Invalid country or operator", 400);
      }
      const data = await cached(`products:${country}:${operator}`, ()=>providerRequest(`guest/products/${encodeURIComponent(country)}/${encodeURIComponent(operator)}`, false));
      return json({
        data
      });
    }
    if (action === "profile") {
      const { data: isAdmin, error: adminError } = await userClient.rpc("is_admin");
      if (adminError) throw new HttpError(`Admin check failed: ${adminError.message}`, 500);
      if (isAdmin !== true) throw new HttpError("Admin access required", 403);
      const profile = await providerRequest("user/profile", true);
      return json({
        data: {
          id: profile.id,
          balance: profile.balance,
          rating: profile.rating,
          default_country: profile.default_country,
          default_operator: profile.default_operator
        }
      });
    }
    if (action === "catalog") {
      const requestedServiceCode = typeof body.service_code === "string" ? body.service_code.trim().toLowerCase() : "";
      if (requestedServiceCode && !/^[a-z0-9_-]{1,40}$/i.test(requestedServiceCode)) {
        throw new HttpError("service_code is invalid", 400);
      }
      const catalog = await cached(`catalog:${requestedServiceCode || "all"}`, ()=>buildCatalog(admin, requestedServiceCode));
      return json(catalog);
    }
    if (action === "quote") {
      const countryCode = codeParam(body.country_code, "country_code");
      const serviceCode = codeParam(body.service_code, "service_code");
      const { quote } = await quoteFor(admin, countryCode, serviceCode);
      return json(quote);
    }
    if (action === "purchase") {
      const testUserId = (Deno.env.get("TEST_USER_ID") ?? "").trim();
      if (testUserId && user.id === testUserId) {
        return json({
          id: `test-5sim-${String(body.request_id ?? "req").slice(0, 8)}`,
          phone: "+15550000000",
          status: "TEST_SIMULATED",
          test_mode: true
        });
      }
      const countryCode = codeParam(body.country_code, "country_code");
      const serviceCode = codeParam(body.service_code, "service_code");
      const requestId = requiredString(body.request_id, "request_id");
      const requestedOperator = requiredString(body.operator, "operator");
      if (!UUID_RE.test(requestId)) throw new HttpError("request_id must be a UUID");
      const { quote, config } = await quoteFor(admin, countryCode, serviceCode);
      const available = quote.operators;
      const autoRequested = [
        "auto",
        "any"
      ].includes(requestedOperator.trim().toLowerCase());
      const chosen = autoRequested ? available[0] : available.find((item)=>item.name.toLowerCase() === requestedOperator.trim().toLowerCase());
      if (!chosen) throw new HttpError("No stock for that country, service and operator", 409);
      const finalPrice = calculatePrice(Number(chosen.base_price), config);
      // Optional: the app may send the price it showed. Any difference refuses the purchase before a reservation.
      const expectedFinal = body.expected_final_price == null ? null : Number(body.expected_final_price);
      if (expectedFinal !== null && (!Number.isFinite(expectedFinal) || isAbnormalIncrease(finalPrice, expectedFinal))) {
        return json({
          error: "PRICE_CHANGED",
          code: "PRICE_CHANGED",
          newPrice: finalPrice
        }, 409);
      }
      const reservation = await reserveWallet(admin, user.id, requestId, countryCode, serviceCode, chosen.name, Number(chosen.base_price), finalPrice);
      if (reservation?.activation) return json(reservation.activation);
      let providerOrder;
      if (reservation?.provider_order?.id) {
        // A previous attempt reached 5SIM and stored the provider order before its final DB commit.
        providerOrder = reservation.provider_order;
      } else {
        if (reservation?.should_call_provider !== true) {
          throw new HttpError("This wallet request is already reserved but has no saved 5SIM order. It was not purchased again; reconcile the pending request before retrying.", 503);
        }
        // Live re-check at execution: the provider price must still match the reserved price before buying.
        const live = await quoteFor(admin, countryCode, serviceCode);
        const liveChosen = live.quote.operators.find((item)=>item.name === chosen.name);
        const livePrice = liveChosen ? calculatePrice(Number(liveChosen.base_price), live.config) : null;
        if (livePrice === null || isAbnormalIncrease(livePrice, finalPrice)) {
          await rpc(admin, "virtual_numbers_refund_wallet", {
            p_user_id: user.id,
            p_request_id: requestId,
            p_reason: "PRICE_CHANGED"
          });
          return json({
            error: "PRICE_CHANGED",
            code: "PRICE_CHANGED",
            newPrice: livePrice
          }, 409);
        }
        try {
          providerOrder = await providerRequest(`user/buy/activation/${encodeURIComponent(countryCode)}/${encodeURIComponent(chosen.name)}/${encodeURIComponent(serviceCode)}`);
          if (!providerOrder?.id || !providerOrder?.phone) {
            // A malformed 2xx response is ambiguous: do not refund and do not retry
            // a provider purchase automatically, because 5SIM may have issued a number.
            throw new HttpError("5SIM returned an incomplete activation; reservation retained for reconciliation", 503);
          }
        } catch (error) {
          // Refund only on a definitive provider 4xx/no-number response. A network error
          // or provider 5xx has an unknown outcome: the number may already have been issued.
          if (error instanceof HttpError && (error.status >= 400 && error.status < 500 && ![
            408,
            425
          ].includes(error.status) || [
            401,
            403
          ].includes(error.providerStatus ?? 0))) {
            await rpc(admin, "virtual_numbers_refund_wallet", {
              p_user_id: user.id,
              p_request_id: requestId,
              p_reason: error.message.slice(0, 300)
            });
            throw error;
          }
          throw new HttpError("5SIM purchase outcome is not confirmed. Wallet reservation retained to prevent a duplicate purchase; reconcile this request before retrying.", 503);
        }
        await attachProviderOrder(admin, user.id, requestId, providerOrder);
      }
      // If this DB commit fails after provider success, keep the reservation pending. Refunding
      // here would give away a number already purchased from 5SIM; the request UUID is retryable.
      try {
        const normalized = await commitPurchase(admin, user.id, requestId, providerOrder, countryCode, Number(chosen.base_price), config, reservationPricing(reservation));
        return json(normalized);
      } catch (_commitError) {
        throw new HttpError("5SIM issued the number but activation persistence is pending. Retry this request or contact support; the wallet reservation has been retained.", 503);
      }
    }
    if (action === "poll" || action === "request_next_sms") {
      const activationId = requiredString(body.activation_id ?? body.rent_id, "activation_id");
      const activation = await getOwnedActivation(admin, user.id, activationId);
      if (!activation) throw new HttpError("Activation not found", 404);
      const providerResult = await providerRequestWithRaw("user/check/" + encodeURIComponent(String(activation.provider_activation_id)));
      const providerOrder = providerResult.payload;
      const { error: rawSaveError } = await admin.rpc("virtual_numbers_store_raw_response", {
        p_user_id: user.id,
        p_activation_id: activationId,
        p_raw_response: providerResult.rawResponse
      });
      if (rawSaveError) {
        console.error("5SIM raw response persistence failed", activationId, rawSaveError.message);
        throw new HttpError("Could not save the provider diagnostic response", 503);
      }
      const sms = latestSms(providerOrder);
      const providerStatus = String(providerOrder.status ?? "").toUpperCase();
      // Persist terminal provider status before refund: the refund RPC validates TIMEOUT
      // against the stored activation row and the exact raw provider response.
      const saved = await rpc(admin, "virtual_numbers_sync_activation", {
        p_user_id: user.id,
        p_activation_id: activationId,
        p_status: providerOrder.status,
        p_sms_code: sms.code,
        p_sms_text: sms.text,
        p_expires_at: providerOrder.expires ?? null
      });
      if ([
        "CANCELED",
        "CANCELLED",
        "TIMEOUT"
      ].includes(providerStatus) && !providerOrder.sms?.length) {
        try {
          await rpc(admin, "virtual_numbers_refund_wallet", {
            p_user_id: user.id,
            p_request_id: activation.request_id,
            p_reason: `5SIM activation ${providerStatus.toLowerCase()} without SMS`
          });
        } catch (refundError) {
          console.error("5SIM terminal refund pending after status sync", {
            activationId,
            requestId: activation.request_id,
            error: refundError instanceof Error ? refundError.message : String(refundError)
          });
        }
      }
      return json(normalizeOrder(saved, providerOrder));
    }
    if (action === "cancel") {
      const activationId = requiredString(body.activation_id ?? body.rent_id, "activation_id");
      const activation = await getOwnedActivation(admin, user.id, activationId);
      if (!activation) throw new HttpError("Activation not found", 404);
      const providerOrder = await providerRequest(`user/cancel/${encodeURIComponent(String(activation.provider_activation_id))}`);
      const status = String(providerOrder.status ?? "").toUpperCase();
      const hasSms = Array.isArray(providerOrder.sms) && providerOrder.sms.length > 0;
      const sms = latestSms(providerOrder);
      // Persist the confirmed CANCELED status first: the refund RPC validates a committed
      // request against the stored activation row (status CANCELED, no SMS).
      const saved = await rpc(admin, "virtual_numbers_sync_activation", {
        p_user_id: user.id,
        p_activation_id: activationId,
        p_status: providerOrder.status,
        p_sms_code: sms.code,
        p_sms_text: sms.text,
        p_expires_at: providerOrder.expires ?? null
      });
      if ((status === "CANCELED" || status === "CANCELLED") && !hasSms) {
        try {
          await rpc(admin, "virtual_numbers_refund_wallet", {
            p_user_id: user.id,
            p_request_id: activation.request_id,
            p_reason: "Activation canceled at 5SIM"
          });
        } catch (refundError) {
          // The status is already CANCELED; the scheduled sweep retries the refund every minute.
          console.error("5SIM cancel refund pending after status sync", {
            activationId,
            requestId: activation.request_id,
            error: refundError instanceof Error ? refundError.message : String(refundError)
          });
        }
      }
      return json(normalizeOrder(saved, providerOrder));
    }
    if (action === "latest_activation") {
      const activation = await rpc(admin, "virtual_numbers_get_my_latest_activation", {
        p_user_id: user.id
      });
      return json({
        activation: activation ? normalizeOrder(activation) : null
      });
    }
    if (action === "register_device_token") {
      const token = requiredString(body.fcm_token, "fcm_token");
      const platform = "android";
      // Run as the signed-in user: the RPC verifies auth.uid() = p_user_id, and auth.uid()
      // is null under the service-role client, which made every registration fail.
      await rpc(userClient, "virtual_numbers_register_fcm_token", {
        p_user_id: user.id,
        p_fcm_token: token,
        p_platform: platform
      });
      return json({
        ok: true
      });
    }
    if (action === "rent_catalog") {
      const [rawRent, config] = await Promise.all([
        providerRequest("guest/rent/countries", false),
        getPricingConfig(admin)
      ]);
      return json({
        catalog: rawRent,
        pricing: config
      });
    }
    if (action === "rent_countries") {
      // Countries with at least one in-stock rental product. Reads the unfiltered guest/prices
      // response: 5SIM rejects product-filtered calls for rental keys (400 "product is incorrect").
      // Falls back to a fixed list on provider error or when nothing is in stock.
      const rentKeys = [
        "hosting",
        "3hours",
        "1day",
        "7days",
        "30days"
      ];
      try {
        const response = await providerRequest("guest/prices", false);
        const available = new Set();
        for (const [countryCode, byProduct] of Object.entries(response ?? {})){
          for (const product of rentKeys){
            const operators = byProduct?.[product] ?? {};
            for (const data of Object.values(operators)){
              if (Number(data?.count ?? 0) > 0) {
                available.add(countryCode.trim().toLowerCase());
              }
            }
          }
        }
        const countries = [
          ...available
        ].filter((code)=>/^[a-z0-9]+$/.test(code)).sort();
        return json({
          countries: countries.length ? countries : RENT_FALLBACK_COUNTRIES
        });
      } catch (error) {
        console.error("rent_countries falling back to static list", error instanceof Error ? error.message : String(error));
        return json({
          countries: RENT_FALLBACK_COUNTRIES
        });
      }
    }
    if (action === "rent_quote") {
      const country = codeParam(body.country_code, "country_code").toLowerCase();
      const hours = parseRentHours(body.hours);
      const config = await getPricingConfig(admin);
      const chosen = pickRentProduct(await rentProducts(country), hours);
      const operators = chosen ? [
        {
          name: "any",
          ...rentPricing(chosen, config),
          available_qty: chosen.qty,
          success_rate: 98
        }
      ] : [];
      return json({
        country_code: country,
        service_code: `rent_${hours}h`,
        currency: config.wallet_currency,
        product_code: chosen?.key ?? null,
        operators
      });
    }
    if (action === "buy_rent") {
      const country = codeParam(body.country, "country").toLowerCase();
      const operator = String(body.operator ?? "any").trim().toLowerCase();
      if (operator !== "any" && operator !== "auto") throw new HttpError("operator must be any", 400);
      const hours = parseRentHours(body.hours);
      const requestId = requiredString(body.request_id, "request_id");
      if (!UUID_RE.test(requestId)) throw new HttpError("request_id must be a UUID");
      const config = await getPricingConfig(admin);
      // Same product selection and pricing as rent_quote, so the charge matches the quote.
      const chosen = pickRentProduct(await rentProducts(country), hours);
      if (!chosen) throw new HttpError("Rent unavailable for this country", 400);
      const { base_price: basePrice, final_price: finalPrice } = rentPricing(chosen, config);
      const reservation = await reserveWallet(admin, user.id, requestId, country, `rent_${hours}h`, "any", basePrice, finalPrice);
      if (reservation?.activation) return json(reservation.activation);
      let providerOrder;
      if (reservation?.provider_order?.id) {
        providerOrder = reservation.provider_order;
      } else {
        if (reservation?.should_call_provider !== true) {
          throw new HttpError("This rental request is already reserved. It was not purchased again; reconcile it before retrying.", 503);
        }
        // Live re-check at execution (same product and price rule as the quote).
        const liveRent = pickRentProduct(await rentProducts(country), hours);
        const livePrice = liveRent ? rentPricing(liveRent, config).final_price : null;
        if (livePrice === null || isAbnormalIncrease(livePrice, finalPrice)) {
          await rpc(admin, "virtual_numbers_refund_wallet", {
            p_user_id: user.id,
            p_request_id: requestId,
            p_reason: "PRICE_CHANGED"
          });
          return json({
            error: "PRICE_CHANGED",
            code: "PRICE_CHANGED",
            newPrice: livePrice
          }, 409);
        }
        try {
          providerOrder = await providerRequest(`user/buy/hosting/${encodeURIComponent(country)}/any/${encodeURIComponent(chosen.key)}`);
          if (!providerOrder?.id || !providerOrder?.phone) {
            throw new HttpError("5SIM returned an incomplete rental; reservation retained for reconciliation", 503);
          }
        } catch (error) {
          // Refund only on a definitive provider 4xx. Anything else may already have produced a rental.
          if (error instanceof HttpError && (error.status >= 400 && error.status < 500 && ![
            408,
            425
          ].includes(error.status) || [
            401,
            403
          ].includes(error.providerStatus ?? 0))) {
            await rpc(admin, "virtual_numbers_refund_wallet", {
              p_user_id: user.id,
              p_request_id: requestId,
              p_reason: error.message.slice(0, 300)
            });
            throw error;
          }
          throw new HttpError("Rental outcome is not confirmed. Wallet reservation retained to prevent a duplicate; reconcile this request before retrying.", 503);
        }
        await attachProviderOrder(admin, user.id, requestId, providerOrder);
      }
      try {
        const saved = await commitPurchase(admin, user.id, requestId, providerOrder, country, basePrice, config, reservationPricing(reservation));
        return json(saved);
      } catch (_commitError) {
        throw new HttpError("The rental was issued but saving it is pending. Retry this request or contact support; the wallet reservation has been retained.", 503);
      }
    }
    if (action === "rent_inbox") {
      // Ownership is enforced: the caller passes one of THEIR activation ids and the provider rent id
      // is resolved from that row. A guessed or foreign rent id cannot be read.
      const activationId = requiredString(body.activation_id ?? body.rent_id, "activation_id");
      const activation = await getOwnedActivation(admin, user.id, activationId);
      if (!activation?.provider_activation_id) throw new HttpError("Rental not found", 404);
      const providerResult = await providerRequestWithRaw(`user/check/${encodeURIComponent(String(activation.provider_activation_id))}`);
      const inbox = providerResult.payload;
      const { error: rawSaveError } = await admin.rpc("virtual_numbers_store_raw_response", {
        p_user_id: user.id,
        p_activation_id: activationId,
        p_raw_response: providerResult.rawResponse
      });
      if (rawSaveError) {
        console.error("5SIM rental inbox raw response persistence failed", activationId, rawSaveError.message);
      }
      const sms = latestSms(inbox);
      const saved = await rpc(admin, "virtual_numbers_sync_activation", {
        p_user_id: user.id,
        p_activation_id: activationId,
        p_status: inbox?.status ?? inbox?.data?.status ?? null,
        p_sms_code: sms.code,
        p_sms_text: sms.text,
        p_expires_at: inbox?.expires ?? inbox?.data?.expires ?? null
      });
      return json({
        data: inbox,
        activation: normalizeOrder(saved, inbox)
      });
    }
    throw new HttpError("Unsupported action", 400);
  } catch (error) {
    if (error instanceof HttpError) {
      // Log the action-level error so validation failures (e.g. a 400 on rent_quote) are visible in logs.
      console.warn("fivesim-api request rejected", error.status, error.message);
      return json({
        error: error.message
      }, error.status);
    }
    console.error("fivesim-api unexpected error", error);
    return json({
      error: "Unexpected error. Please try again."
    }, 500);
  }
});

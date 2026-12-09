import "jsr:@supabase/functions-js/edge-runtime.d.ts";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST,OPTIONS",
};

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELNYX_BASE = "https://api.telnyx.com/v2";

const PROBE_COUNTRIES = ["US", "CA", "GB", "AU", "NL", "SE", "FI", "PL", "BE", "ES", "MX", "BR", "ZA", "IE", "DK", "NO", "AT", "CH", "NZ", "PR", "CL", "CO", "PE", "IL", "HK"];
// Countries purchasable instantly on this account.
const DIRECT_COUNTRIES = ["US", "CA", "GB", "AU", "CH"];
const FALLBACK_COST: Record<string, number> = { US: 1.0, AU: 1.5, CH: 1.5 };
const FULL_NUMBER = /^\+[1-9]\d{7,14}$/;
// Database calls keep a short timeout. Telnyx inventory lookups get more time: Swiss local numbers can take longer than 4s.
const REQUEST_TIMEOUT_MS = 4000;
const LOOKUP_TIMEOUT_MS = 12000;
const UPSTREAM_LIMIT = 50;
const US_LIMIT_DEFAULT = 20;
const US_MESSAGE_AR = "الأرقام لهذه الدولة غير متوفرة حالياً في المخزون، يرجى اختيار دولة أخرى متاحة من القائمة.";
// Per-user limit on search requests (each request may run several Telnyx lookups).
const SEARCH_LIMIT_PER_MINUTE = 12;

const money = (n: number) => Math.round(n * 100) / 100;

// Pricing (agreed formula)
//   monthly_usdt = sell(monthly_cost)                              recurring, with margin
//   upfront_usdt = sell(max(0, upfront_cost - monthly_cost))       one-time, with margin (0 if none)
//   first bill   = upfront_usdt + monthly_usdt * months * (1 - discount%), rounded UP to the cent
//   renewal      = monthly_usdt only
const DISCOUNT_BY_MONTHS: Record<number, number> = { 1: 0, 3: 10, 6: 15, 12: 20 };
// Optional network/E911 allowance added to the one-time part. Default 0.
const NETWORK_BUFFER_USD = Math.max(0, Number(Deno.env.get("TELNYX_NETWORK_BUFFER_USD") ?? "0") || 0);
const ceilCent = (x: number) => Math.ceil(x * 100 - 1e-9) / 100;
type ProviderParts = { monthlyCost: number; oneTimeCost: number };
function providerParts(n: any, fallback: number): ProviderParts {
  const cc = String(n?.country_code ?? "").toUpperCase();
  const smsMrc = (cc === "US" || cc === "CA") ? 0.10 : 0.0;
  const monthly = Number(n?.cost_information?.monthly_cost) + smsMrc;
  const upfront = Number(n?.cost_information?.upfront_cost);
  const m = Number.isFinite(monthly) && monthly > 0 ? monthly : fallback;
  const extra = Number.isFinite(upfront) && upfront > 0 ? Math.max(1.0, upfront) : 1.0;
  return { monthlyCost: ceilCent(m), oneTimeCost: ceilCent(extra + NETWORK_BUFFER_USD) };
}
function billUsdt(upfront: number, monthly: number, months: number): number {
  return ceilCent(upfront + monthly * months * (1 - (DISCOUNT_BY_MONTHS[months] ?? 0) / 100));
}
// Central SQL sell prices. A one-time cost of 0 gets a sell price of 0 (no margin on nothing).
async function sellParts(parts: ProviderParts[]): Promise<{ monthly: number; upfront: number }[]> {
  if (parts.length === 0) return [];
  const oneIdx = parts.map((p, i) => (p.oneTimeCost > 0 ? i : -1)).filter((i) => i >= 0);
  const all = [...parts.map((p) => p.monthlyCost), ...oneIdx.map((i) => parts[i].oneTimeCost)];
  const values = (await rpcCall<number[]>("app_price_bulk", { p_service: "telnyx_number", p_costs: all })).map(Number);
  if (values.length !== all.length) throw new Error("pricing_unavailable");
  const out = parts.map((_, i) => ({ monthly: values[i], upfront: 0 }));
  oneIdx.forEach((i, k) => { out[i].upfront = values[parts.length + k]; });
  return out;
}
const str = (v: unknown): string => (typeof v === "string" ? v : "");

async function db(path: string) {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/${path}`, {
    headers: { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}` },
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  });
  const text = await res.text();
  let data: any = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = null; }
  return { ok: res.ok, status: res.status, data };
}

// Numbers that are already owned, held or being purchased in our system.
// Fails closed: if the check cannot run, no number is shown.
async function unavailableSet(numbers: string[]): Promise<Set<string>> {
  if (numbers.length === 0) return new Set();
  const res = await fetch(`${SUPABASE_URL}/rest/v1/rpc/telnyx_unavailable_numbers`, {
    method: "POST",
    headers: { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}`, "Content-Type": "application/json" },
    body: JSON.stringify({ p_numbers: numbers }),
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  });
  if (!res.ok) throw new Error(`unavailable_check_failed:${res.status}`);
  const rows: any = await res.json();
  return new Set((Array.isArray(rows) ? rows : []).map((r: any) => String(r.phone_number)));
}

// Returns true while the user is within the per-minute budget. Fails closed on error.
async function withinSearchBudget(userId: string): Promise<boolean> {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/rpc/service_consume_rate_limit`, {
    method: "POST",
    headers: { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}`, "Content-Type": "application/json" },
    body: JSON.stringify({ p_user: userId, p_bucket: "telnyx-search-numbers", p_limit: SEARCH_LIMIT_PER_MINUTE, p_window_seconds: 60 }),
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  });
  if (!res.ok) return false;
  return (await res.json()) === true;
}

type TelnyxResult = { ok: boolean; status: number; data: any; detail: string | null };

async function telnyxGetOnce(path: string): Promise<TelnyxResult> {
  try {
    const res = await fetch(TELNYX_BASE + path, {
      headers: { Authorization: `Bearer ${TELNYX_API_KEY}`, Accept: "application/json" },
      signal: AbortSignal.timeout(LOOKUP_TIMEOUT_MS),
    });
    const text = await res.text();
    let data: any = null;
    try { data = text ? JSON.parse(text) : null; } catch { data = null; }
    let detail: string | null = null;
    if (!res.ok) {
      const first = data?.errors?.[0];
      detail = String(first?.detail ?? first?.title ?? text.slice(0, 300)).trim() || null;
    }
    return { ok: res.ok, status: res.status, data, detail };
  } catch (e) {
    const timedOut = e instanceof DOMException && e.name === "TimeoutError";
    return { ok: false, status: 0, data: null, detail: timedOut ? "telnyx_timeout" : `network_error: ${String(e instanceof Error ? e.message : e)}` };
  }
}

// One retry on a lookup timeout.
async function telnyxGet(path: string): Promise<TelnyxResult> {
  let r = await telnyxGetOnce(path);
  if (!r.ok && r.detail === "telnyx_timeout") r = await telnyxGetOnce(path);
  return r;
}

function featureNames(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  return raw
    .map((f: any) => (typeof f === "string" ? f : f?.name))
    .filter((f: unknown): f is string => typeof f === "string" && f.length > 0);
}

type Filters = { areaCode?: string; contains?: string; numberType?: string };

// US: local only (unchanged). AU and CH: local, then national, then mobile.
// A customer-chosen number_type replaces the defaults.
function typesFor(country: string, f: Filters): string[] {
  if (f.numberType) return [f.numberType];
  if (country === "US") return ["local"];
  return ["local", "national", "mobile"];
}

// Only numbers Telnyx says can be reserved, and not already held for our account.
// quickship is not used: it only applies to US toll-free numbers and would hide every other number.
function buildQuery(country: string, type: string, f: Filters, limit: number): string {
  let q = `/available_phone_numbers?filter[country_code]=${country}&filter[limit]=${limit}&filter[reservable]=true&filter[exclude_held_numbers]=true`;
  if (type) q += `&filter[phone_number_type]=${type}`;
  if (f.areaCode) q += `&filter[national_destination_code]=${encodeURIComponent(f.areaCode)}`;
  if (f.contains) q += `&filter[phone_number][contains]=${encodeURIComponent(f.contains)}`;
  return q;
}

// Telnyx answers HTTP 400 "No coverage" when a number type has no stock in that country.
// That is an empty result for this type, not a failure.
const isNoCoverage = (r: TelnyxResult) => r.status === 400 && /no coverage/i.test(r.detail ?? "");

// Returns complete, reservable, unsold numbers from the first attempt that has any.
async function searchDirect(country: string, cap: number, f: Filters): Promise<{ items: any[]; error?: string; regulatory: boolean }> {
  const failures: string[] = [];
  let regulatory = false;
  let raw = 0;
  for (const type of typesFor(country, f)) {
    const r = await telnyxGet(buildQuery(country, type, f, UPSTREAM_LIMIT));
    if (!r.ok) {
      if (isNoCoverage(r)) continue;
      failures.push(`${type}:${r.status}:${r.detail ?? "no_detail"}`);
      if (r.status === 400 && /regulat|requirement|compliance|authori[sz]|verification/i.test(r.detail ?? "")) regulatory = true;
      continue;
    }
    const list: any[] = Array.isArray(r.data?.data) ? r.data.data : [];
    raw += list.length;
    const candidates = list.filter((n: any) =>
      typeof n?.phone_number === "string" && FULL_NUMBER.test(n.phone_number) && n.reservable === true);
    if (candidates.length === 0) continue;
    let available: any[];
    try {
      const sold = await unavailableSet(candidates.map((n: any) => n.phone_number));
      available = candidates.filter((n: any) => !sold.has(n.phone_number));
    } catch (e) {
      console.error("availability check failed", country, String(e));
      return { items: [], error: `${country}:availability_check_failed`, regulatory: false };
    }
    if (available.length > 0) return { items: available.slice(0, cap), regulatory: false };
  }
  if (failures.length) console.error(`search ${country} failed:`, failures.join(" | "));
  else console.error(`search ${country} no available numbers: raw=${raw}`);
  return { items: [], error: failures.length ? `${country}:${failures.join(" | ")}` : `${country}:no_available_numbers(raw=${raw})`, regulatory };
}

// PROBE_ALL: admin-only summary of complete numbers per country.
async function probeCountry(cc: string): Promise<{ cc: string; count: number }> {
  for (const type of ["", "local", "mobile"]) {
    const r = await telnyxGet(buildQuery(cc, type, {}, UPSTREAM_LIMIT));
    if (!r.ok) continue;
    const raw: any[] = Array.isArray(r.data?.data) ? r.data.data : [];
    const full = raw.filter((n: any) => typeof n?.phone_number === "string" && FULL_NUMBER.test(n.phone_number) && n.reservable === true);
    if (full.length > 0) return { cc, count: full.length };
  }
  return { cc, count: 0 };
}

// Margin shown to the app for display only. Null when the central row cannot be read.
async function marginForDisplay(): Promise<number | null> {
  try {
    return Number(await rpcCall<number>("app_margin_percent", { p_service: "telnyx_number" }));
  } catch {
    return null;
  }
}

// Central pricing (SQL). Fails closed: if the database cannot price, nothing is shown.
async function rpcCall<T>(name: string, body: unknown): Promise<T> {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}`, "Content-Type": "application/json" },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  });
  if (!res.ok) throw new Error(`rpc_${name}_failed:${res.status}`);
  return (await res.json()) as T;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json(405, { error: "method_not_allowed" });

  const token = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token) return json(401, { error: "unauthorized" });
  const me = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
    headers: { apikey: ANON_KEY, Authorization: `Bearer ${token}` },
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  }).catch(() => null);
  const meBody: any = me ? await me.json().catch(() => null) : null;
  if (!me?.ok || !meBody?.id) return json(401, { error: "unauthorized" });
  const userId: string = meBody.id;

  // Abuse guard: each search can trigger several paid Telnyx lookups.
  if (!(await withinSearchBudget(userId))) {
    return json(429, { error: "rate_limited", message: "عدد كبير من الطلبات، يرجى الانتظار دقيقة واحدة." });
  }

  let body: any = {};
  try { body = await req.json(); } catch { body = {}; }
  const requested = String(body?.country_code ?? "ALL").toUpperCase();

  if (requested === "PROBE_ALL") {
    const adm = await db(`admin_users?user_id=eq.${userId}&select=user_id`);
    if (!adm.data?.[0]) return json(403, { error: "admin_only" });
    if (!TELNYX_API_KEY) return json(503, { error: "telnyx_not_configured" });
    const results = await Promise.all(PROBE_COUNTRIES.map(probeCountry));
    const okOnly = results.filter((r) => r.count > 0);
    return json(200, {
      ok: true,
      probe: true,
      checked: PROBE_COUNTRIES.length,
      available_countries: okOnly.map((r) => ({ country_code: r.cc, count: r.count })),
      errors: okOnly.map((r) => `OK:${r.cc}:${r.count}`),
    });
  }

  // "ALL" means US, as before. Any country outside DIRECT_COUNTRIES gets the message, no Telnyx call.
  const country = requested === "ALL" ? "US" : requested;
  if (!DIRECT_COUNTRIES.includes(country)) {
    return json(200, {
      ok: true,
      markup_percent: await marginForDisplay(),
      coverage_checked: false,
      numbers: [],
      errors: [US_MESSAGE_AR],
      unavailable_countries: { [requested]: US_MESSAGE_AR },
    });
  }

  const limit = Math.min(Math.max(Number(body?.limit ?? US_LIMIT_DEFAULT), 1), 20);
  const filters: Filters = {};
  if (typeof body?.area_code === "string" && body.area_code.trim() !== "") {
    const ac = body.area_code.trim();
    if (!/^\d{3}$/.test(ac)) return json(400, { error: "invalid_area_code" });
    filters.areaCode = ac;
  }
  if (typeof body?.contains === "string" && body.contains.trim() !== "") {
    const ct = body.contains.trim();
    if (!/^\d{1,10}$/.test(ct)) return json(400, { error: "invalid_contains" });
    filters.contains = ct;
  }
  if (typeof body?.number_type === "string" && body.number_type.trim() !== "") {
    const nt = body.number_type.trim().toLowerCase();
    if (nt !== "local" && nt !== "toll_free" && nt !== "national" && nt !== "mobile") return json(400, { error: "invalid_number_type" });
    filters.numberType = nt;
  }

  if (!TELNYX_API_KEY) return json(503, { error: "telnyx_not_configured" });

  const cfgRes = await db("telnyx_config?id=eq.true&select=enabled,markup_percent,monthly_price");
  const c = cfgRes.data?.[0];
  if (!c?.enabled) return json(403, { error: "offer_unavailable" });
  let markup: number;
  try {
    markup = Number(await rpcCall<number>("app_margin_percent", { p_service: "telnyx_number" }));
  } catch (e) {
    console.error("pricing unavailable:", String(e));
    return json(503, { error: "pricing_unavailable" });
  }
  const monthlyFallback = Number(c.monthly_price);
  if (!Number.isFinite(monthlyFallback) || monthlyFallback <= 0) return json(500, { error: "invalid_monthly_fallback_price" });

  const s = await searchDirect(country, limit, filters);
  if (s.items.length === 0) {
    const msg = s.regulatory ? US_MESSAGE_AR : (country === "US" ? `US:${s.error ?? "no_available_numbers"}` : `${country}:${s.error ?? "no_available_numbers"}`);
    return json(200, {
      ok: true,
      markup_percent: markup,
      coverage_checked: false,
      numbers: [],
      errors: [msg],
      unavailable_countries: s.regulatory ? { [country]: US_MESSAGE_AR } : {},
    });
  }

  const parts = s.items.map((n: any) => providerParts(n, monthlyFallback));
  let sold: { monthly: number; upfront: number }[];
  try {
    sold = await sellParts(parts);
  } catch (e) {
    console.error("pricing unavailable:", String(e));
    return json(503, { error: "pricing_unavailable" });
  }
  const numbers = s.items.map((n: any, i: number) => ({
    phone_number: str(n.phone_number),
    country_code: country,
    region: str(n?.region_information?.[0]?.region_name),
    provider_cost: money(parts[i].monthlyCost + parts[i].oneTimeCost),
    monthly_usdt: sold[i].monthly,
    upfront_usdt: sold[i].upfront,
    customer_price: billUsdt(sold[i].upfront, sold[i].monthly, 1),
    features: featureNames(n.features),
  }));

  return json(200, {
    ok: true,
    markup_percent: markup,
    coverage_checked: false,
    numbers,
    errors: [],
    unavailable_countries: {},
  });
});

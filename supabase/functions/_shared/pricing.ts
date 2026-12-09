// deno-lint-ignore-file no-explicit-any
// Bitcall pricing helpers.
//
// The sell-price formula is NOT here. It lives in one place: the SQL function app_price_bulk
// (migration 20261211100000). This module only:
//   1. converts provider costs (EUR or USD) into USD using a live rate, and
//   2. asks the database for the sell prices.
// Margins, minimum profits and fees are edited in public.app_pricing_config.
import { SupabaseClient } from "https://esm.sh/@supabase/supabase-js@2.45.4";

const FX_URL = "https://api.frankfurter.app/latest?from=EUR&to=USD"; // ECB reference rates, no key
const FX_CACHE_MS = 60 * 60_000;            // refresh the live rate at most once an hour
const FX_STALE_MAX_MS = 72 * 60 * 60_000;   // a stored last-good rate is accepted for up to 72 hours
const CONFIG_TABLE = "app_pricing_config";

export class PricingError extends Error {
  constructor(public readonly code: string, public readonly detail?: string) {
    super(code);
  }
}

export interface FxQuote {
  rate: number;                              // USD per 1 EUR
  source: "live" | "cached" | "stored" | "fallback";
  asOf: string;
}

// ------------------------------------------------------------ FX rate ----

let fxCache: { at: number; quote: FxQuote } | null = null;

async function fetchLiveRate(): Promise<number> {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), 5_000);
  try {
    const res = await fetch(FX_URL, { signal: ctrl.signal });
    if (!res.ok) throw new Error(`FX HTTP ${res.status}`);
    const body = await res.json();
    const rate = Number(body?.rates?.USD);
    if (!Number.isFinite(rate) || rate <= 0 || rate > 10) throw new Error("FX rate out of range");
    return rate;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Live EUR->USD rate, in this order:
 *   1. live feed (cached for an hour in memory)
 *   2. last good rate stored in app_pricing_config, if at most 72 hours old
 *   3. FX_FALLBACK_EUR_USD secret, if set
 *   4. refuse to price (PRICING_NOT_CONFIGURED). A rate is never guessed.
 */
export async function getEurUsdRate(admin: SupabaseClient): Promise<FxQuote> {
  if (fxCache && Date.now() - fxCache.at < FX_CACHE_MS) {
    return { ...fxCache.quote, source: "cached" };
  }

  try {
    const rate = await fetchLiveRate();
    const quote: FxQuote = { rate, source: "live", asOf: new Date().toISOString() };
    fxCache = { at: Date.now(), quote };
    // Best effort: keep the last good rate for cold starts when the feed is down.
    await admin.from(CONFIG_TABLE).update({
      fx_eur_usd_last: rate, fx_fetched_at: quote.asOf, updated_at: quote.asOf,
    }).eq("singleton", true);
    return quote;
  } catch (liveErr) {
    console.error("FX live fetch failed:", (liveErr as Error)?.message);
  }

  const { data } = await admin.from(CONFIG_TABLE).select("fx_eur_usd_last, fx_fetched_at").eq("singleton", true).maybeSingle();
  if (data?.fx_eur_usd_last && data?.fx_fetched_at) {
    const age = Date.now() - Date.parse(String(data.fx_fetched_at));
    if (age <= FX_STALE_MAX_MS) {
      return { rate: Number(data.fx_eur_usd_last), source: "stored", asOf: String(data.fx_fetched_at) };
    }
  }

  const manual = Number(Deno.env.get("FX_FALLBACK_EUR_USD"));
  if (Number.isFinite(manual) && manual > 0) {
    return { rate: manual, source: "fallback", asOf: new Date().toISOString() };
  }

  throw new PricingError(
    "PRICING_NOT_CONFIGURED",
    "EUR->USD rate unavailable: live feed down, no stored rate within 72h, and FX_FALLBACK_EUR_USD not set",
  );
}

// ------------------------------------------------------------ costs ----

/** Provider Money object to USD. EUR uses the live rate; USD and USDT pass through unchanged. */
export function costInUsd(amount: number, currency: string, rate: number): number {
  const c = currency.toUpperCase();
  if (c === "USD" || c === "USDT") return amount;
  if (c === "EUR") return amount * rate;
  throw new PricingError("PRICING_NOT_CONFIGURED", `unsupported provider currency ${currency}`);
}

// ----------------------------------------------------------- prices ----

/**
 * Sell prices (USDT) for many USD costs, computed by the central SQL formula.
 * service: 'esim' | 'hlr' | 'telnyx_number' | 'telnyx_call' | 'fivesim'.
 * Fails closed: if the database cannot price, nothing is sold.
 */
export async function appPriceBulk(admin: SupabaseClient, service: string, costsUsd: number[]): Promise<number[]> {
  if (costsUsd.length === 0) return [];
  const { data, error } = await admin.rpc("app_price_bulk", { p_service: service, p_costs: costsUsd });
  if (error || !Array.isArray(data) || data.length !== costsUsd.length) {
    throw new PricingError("PRICING_NOT_CONFIGURED", `app_price_bulk(${service}) failed: ${error?.message ?? "bad response"}`);
  }
  return data.map((v: unknown) => Number(v));
}

import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const FIVESIM_API_KEY = Deno.env.get("FIVESIM_API_KEY") ?? "";
const PROXY_SELLER_API_KEY = Deno.env.get("PROXY_SELLER_API_KEY") ?? "";
// Alert thresholds per currency (provider's own currency, never mixed).
const THRESHOLDS = {
  USD: Number(Deno.env.get("BALANCE_ALERT_USD") ?? "10") || 10,
  RUB: Number(Deno.env.get("BALANCE_ALERT_RUB") ?? "1000") || 1000
};
const thresholdFor = (currency)=>THRESHOLDS[currency] ?? THRESHOLDS.USD;
// 5SIM profile has no currency field; this account is in USD.
const FIVESIM_CURRENCY = "USD";
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
// ---------- shared resilience helpers (retry + smart fallback) ----------
class NonRetryable extends Error {
}
const RETRY_DELAY_MS = 500;
const MAX_RETRIES = 2; // up to 3 attempts in total per URL
async function fetchOnce(url, headers) {
  const res = await fetch(url, {
    headers: {
      Accept: "application/json",
      ...headers
    },
    signal: AbortSignal.timeout(10000)
  });
  const payload = await res.json().catch(()=>null);
  return {
    status: res.status,
    payload
  };
}
// Retries network errors, timeouts, 429 and 5xx. Never retries other 4xx (auth/bad request).
async function fetchWithRetry(url, headers) {
  let lastErr = new Error("no attempt made");
  for(let i = 0; i <= MAX_RETRIES; i++){
    if (i > 0) await new Promise((r)=>setTimeout(r, RETRY_DELAY_MS));
    try {
      const r = await fetchOnce(url, headers);
      if (r.status >= 200 && r.status < 300) return r;
      if (r.status !== 429 && r.status < 500) throw new NonRetryable("HTTP " + r.status);
      lastErr = new Error("HTTP " + r.status);
    } catch (e) {
      if (e instanceof NonRetryable) throw e;
      lastErr = e;
    }
  }
  throw lastErr;
}
// Tries each attempt in order; the first one that yields a valid number wins.
async function fetchWithFallback(attempts, defaultCurrency = "USD") {
  const errors = [];
  for(let idx = 0; idx < attempts.length; idx++){
    const a = attempts[idx];
    try {
      const r = await fetchWithRetry(a.url, a.headers ?? {});
      const raw = a.pick(r.payload);
      if (raw === undefined || raw === null || String(raw).trim() === "") throw new Error("empty balance");
      const value = Number(raw);
      if (!Number.isFinite(value)) throw new Error("invalid balance");
      return {
        value,
        label: a.label,
        fallbackUsed: idx > 0,
        currency: a.currency ? a.currency(r.payload) : defaultCurrency
      };
    } catch (e) {
      errors.push(a.label + ": " + (e instanceof Error ? e.message : String(e)));
    }
  }
  throw new Error(errors.join(" | ").slice(0, 300));
}
// ---------- provider reads ----------
function telnyxRead() {
  if (!TELNYX_API_KEY) throw new Error("Telnyx API key is missing from Edge Function secrets");
  return fetchWithFallback([
    {
      label: "Telnyx /v2/balance",
      url: "https://api.telnyx.com/v2/balance",
      headers: {
        Authorization: "Bearer " + TELNYX_API_KEY
      },
      pick: (p)=>p?.data?.available_credit ?? p?.data?.balance,
      currency: (p)=>String(p?.data?.currency ?? "USD").toUpperCase()
    }
  ], "USD");
}
function fivesimRead() {
  if (!FIVESIM_API_KEY) throw new Error("5SIM API key is missing from Edge Function secrets");
  // 5SIM returns no currency field, so it is pinned above.
  return fetchWithFallback([
    {
      label: "5SIM /v1/user/profile",
      url: "https://5sim.net/v1/user/profile",
      headers: {
        Authorization: "Bearer " + FIVESIM_API_KEY
      },
      pick: (p)=>p?.balance,
      currency: ()=>FIVESIM_CURRENCY
    }
  ], FIVESIM_CURRENCY);
}
function proxySellerRead() {
  if (!PROXY_SELLER_API_KEY) throw new Error("Proxy-Seller API key is missing from Edge Function secrets");
  const base = "https://proxy-seller.com/personal/api/v2/" + encodeURIComponent(PROXY_SELLER_API_KEY);
  return fetchWithFallback([
    {
      label: "Proxy-Seller /balance/get",
      url: base + "/balance/get",
      pick: (p)=>p?.data?.summ ?? p?.summ
    },
    {
      label: "Proxy-Seller /balance",
      url: base + "/balance",
      pick: (p)=>p?.data?.balance ?? p?.balance
    }
  ], "USD");
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json({
    ok: false,
    error: "POST required"
  }, 405);
  if (!SUPABASE_URL || !SERVICE_ROLE_KEY) {
    return json({
      ok: false,
      error: "Supabase service configuration is missing"
    }, 500);
  }
  const admin = createClient(SUPABASE_URL, SERVICE_ROLE_KEY, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const candidate = req.headers.get("x-cron-secret") ?? "";
  const { data: authorized, error: authError } = await admin.rpc("verify_provider_balance_cron_secret", {
    p_candidate: candidate
  });
  if (authError || authorized !== true) return json({
    ok: false,
    error: "Unauthorized"
  }, 401);
  const checks = [
    {
      provider: "Telnyx",
      alertKey: "telnyx",
      read: telnyxRead
    },
    {
      provider: "5SIM",
      alertKey: "fivesim",
      read: fivesimRead
    },
    {
      provider: "Proxy-Seller",
      alertKey: "proxyseller",
      read: proxySellerRead
    }
  ];
  const results = {};
  const errors = [];
  for (const item of checks){
    try {
      const result = await item.read();
      const threshold = thresholdFor(result.currency);
      const entry = {
        balance: result.value,
        currency: result.currency,
        threshold,
        source: result.label,
        fallback_used: result.fallbackUsed
      };
      results[item.provider] = entry;
      if (result.value < threshold) {
        const { data: shouldAlert, error } = await admin.rpc("claim_provider_balance_alert", {
          p_provider: item.alertKey,
          p_balance: result.value,
          p_currency: result.currency
        });
        if (error) throw new Error("Could not apply 12-hour alert guard for " + item.provider + ": " + error.message);
        if (shouldAlert === true) entry.alert_queued = true;
        else {
          entry.alert_sent = false;
          entry.alert_suppressed = "12-hour cooldown";
        }
      } else {
        entry.alert_sent = false;
        // Sends a recovery message only if a low-balance alert is still open.
        const { data: recovered, error } = await admin.rpc("resolve_provider_balance_alert", {
          p_provider: item.alertKey,
          p_balance: result.value,
          p_currency: result.currency
        });
        if (error) console.error("Recovery alert failed", item.provider, error.message);
        else if (recovered === true) entry.recovery_queued = true;
      }
    } catch (error) {
      const message = error instanceof Error ? error.message : String(error);
      errors.push(item.provider + ": " + message);
      results[item.provider] = {
        error: message
      };
      console.error("Balance check failed", item.provider, message);
    }
  }
  return json({
    ok: errors.length === 0,
    checked_at: new Date().toISOString(),
    thresholds: THRESHOLDS,
    cooldown_hours: 12,
    results,
    errors
  }, errors.length ? 207 : 200);
});

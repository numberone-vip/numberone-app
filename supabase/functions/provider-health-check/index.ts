import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";
// Provider Health Check (every 30 minutes): Telnyx, 5SIM and Proxy-Seller.
// down = HTTP error or no answer within 10s on two attempts; slow = answer slower than 5s.
// Proxy-Seller must answer with status "success" in its JSON body, not only HTTP 200.
// Telegram alerts are sent by the provider_health_state database trigger on status changes.
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const FIVESIM_API_KEY = Deno.env.get("FIVESIM_API_KEY") ?? "";
const PROXY_SELLER_API_KEY = Deno.env.get("PROXY_SELLER_API_KEY") ?? "";
const TIMEOUT_MS = 10000;
const SLOW_MS = 5000;
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
// expectJsonSuccess: the body must be JSON with status "success" (Proxy-Seller style).
async function probeOnce(url, key, expectJsonSuccess) {
  const started = performance.now();
  try {
    const headers = {
      Accept: "application/json"
    };
    if (!expectJsonSuccess) headers.Authorization = "Bearer " + key;
    const res = await fetch(url, {
      headers,
      signal: AbortSignal.timeout(TIMEOUT_MS)
    });
    const body = expectJsonSuccess ? await res.json().catch(()=>null) : await res.arrayBuffer().catch(()=>null);
    const latency = Math.round(performance.now() - started);
    if (!res.ok) {
      const why = res.status === 401 || res.status === 403 ? "رفض مفتاح الوصول" : "استجابة غير سليمة";
      return {
        ok: false,
        latency,
        error: `${why} (HTTP ${res.status})`
      };
    }
    if (expectJsonSuccess && body?.status !== "success") {
      return {
        ok: false,
        latency,
        error: "استجابة المزوّد غير ناجحة (ربما مفتاح غير صالح)"
      };
    }
    return {
      ok: true,
      latency,
      error: null
    };
  } catch (e) {
    const latency = Math.round(performance.now() - started);
    const timeout = e instanceof DOMException && e.name === "TimeoutError";
    return {
      ok: false,
      latency,
      error: timeout ? "لا استجابة خلال 10 ثوانٍ" : "تعذّر الاتصال"
    };
  }
}
async function probe(url, key, expectJsonSuccess) {
  if (!key) return {
    status: "down",
    latency: 0,
    error: "مفتاح المزوّد غير مضبوط في الخادم"
  };
  let p = await probeOnce(url, key, expectJsonSuccess);
  if (!p.ok || p.latency > SLOW_MS) {
    await new Promise((r)=>setTimeout(r, 2000));
    const second = await probeOnce(url, key, expectJsonSuccess);
    // Keep the better of the two attempts, so one blip is never reported.
    if (second.ok && (!p.ok || second.latency < p.latency)) p = second;
    else if (!p.ok) p = second;
  }
  if (!p.ok) return {
    status: "down",
    latency: p.latency,
    error: p.error
  };
  return {
    status: p.latency > SLOW_MS ? "slow" : "up",
    latency: p.latency,
    error: null
  };
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json({
    ok: false,
    error: "POST required"
  }, 405);
  if (!SUPABASE_URL || !SERVICE_ROLE_KEY) return json({
    ok: false,
    error: "Server configuration missing"
  }, 500);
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
  const providers = [
    {
      name: "Telnyx",
      key: TELNYX_API_KEY,
      url: "https://api.telnyx.com/v2/balance",
      expectJsonSuccess: false
    },
    {
      name: "5SIM",
      key: FIVESIM_API_KEY,
      url: "https://5sim.net/v1/user/profile",
      expectJsonSuccess: false
    },
    {
      name: "Proxy-Seller",
      key: PROXY_SELLER_API_KEY,
      url: "https://proxy-seller.com/personal/api/v2/" + encodeURIComponent(PROXY_SELLER_API_KEY) + "/balance/get",
      expectJsonSuccess: true
    }
  ];
  let failed = false;
  const results = await Promise.all(providers.map(async (p)=>{
    const r = await probe(p.url, p.key, p.expectJsonSuccess);
    const { data: t, error } = await admin.rpc("monitor_health_transition", {
      p_provider: p.name,
      p_status: r.status,
      p_latency_ms: r.latency,
      p_error: r.error
    });
    if (error) {
      failed = true;
      console.error("Health state update failed", p.name, error.message);
    }
    const changed = !error && t?.changed === true;
    const previous = t?.previous ?? null;
    return {
      provider: p.name,
      status: r.status,
      latency_ms: r.latency,
      error: r.error,
      previous,
      changed,
      saved: !error
    };
  }));
  return json({
    ok: !failed,
    checked_at: new Date().toISOString(),
    slow_threshold_ms: SLOW_MS,
    timeout_ms: TIMEOUT_MS,
    results
  }, failed ? 500 : 200);
});

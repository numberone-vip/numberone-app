import { createClient } from "npm:@supabase/supabase-js@2";
// Public-functions monitor (every 5 minutes).
// Calls each public read endpoint with a real request and records up / down through
// monitor_health_transition. The provider_health_state trigger sends the Telegram alert
// only when a status changes (down, or recovered). Auth: x-cron-secret, same as other cron jobs.
// hexz-catalog is intentionally not monitored: the app does not use it.
// telnyx-voice-token has verify_jwt on, so a token-less POST is rejected by the gateway and never
// reaches the function. It is probed with OPTIONS, which the function itself answers with 200 "ok",
// so a function that fails to start is reported down. Costs nothing (no Telnyx call).
// bitcall-sip-session is intentionally not probed: every unauthenticated hit writes an audit row.
// authGated probes (bitcall-esim, bitcall-hlr, fivesim-api, proxy-seller-service): these functions
// require a logged-in user for every action, so a token-less probe gets 401 before any logic runs.
// For them a 401 means "alive and enforcing auth" and counts as up. If a function ever answers the
// token-less probe normally again, the usual body check still applies. 5xx, timeouts and non-JSON stay down.
// telnyx-numbers: number search needs a logged-in user, so its dependencies are checked directly
// (offer config, then one read-only Telnyx inventory lookup, which is free).
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TIMEOUT_MS = 25000;
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
const PROBES = [
  {
    name: "bitcall-esim",
    fn: "bitcall-esim",
    method: "POST",
    body: {
      action: "plans",
      region: "Europe"
    },
    authGated: true,
    check: (b)=>b?.ok === true ? null : `fn bitcall-esim: ${b?.code ?? "bad response"}`
  },
  {
    name: "proxy-seller-service",
    fn: "proxy-seller-service",
    method: "POST",
    body: {
      action: "catalog"
    },
    authGated: true,
    check: (b)=>b?.ok === true && Array.isArray(b?.prices) ? null : `fn proxy-seller-service: ${b?.code ?? "bad response"}`
  },
  {
    name: "bitcall-hlr",
    fn: "bitcall-hlr",
    method: "POST",
    body: {
      action: "config"
    },
    authGated: true,
    check: (b)=>b?.ok === true && typeof b?.priceUsdt === "number" ? null : `fn bitcall-hlr: ${b?.code ?? "bad response"}`
  },
  {
    name: "fivesim-api",
    fn: "fivesim-api",
    method: "POST",
    body: {
      action: "countries"
    },
    authGated: true,
    check: (b)=>b && !b.error && b.data ? null : `fn fivesim-api: ${b?.error ?? "bad response"}`
  },
  {
    name: "telnyx-voice-token",
    fn: "telnyx-voice-token",
    method: "OPTIONS",
    check: ()=>null
  }
];
async function probeOne(p) {
  const started = performance.now();
  const url = `${SUPABASE_URL}/functions/v1/${p.fn}`;
  try {
    const res = await fetch(url, {
      method: p.method,
      headers: {
        "Content-Type": "application/json",
        Accept: "application/json"
      },
      body: p.method === "POST" ? JSON.stringify(p.body ?? {}) : undefined,
      signal: AbortSignal.timeout(TIMEOUT_MS)
    });
    const latency = Math.round(performance.now() - started);
    const text = await res.text();
    if (p.method === "OPTIONS") {
      if (res.ok) return {
        status: "up",
        latency,
        error: null
      };
      return {
        status: "down",
        latency,
        error: `${p.name}: HTTP ${res.status}`
      };
    }
    let body = null;
    try {
      body = text ? JSON.parse(text) : null;
    } catch  {
      body = null;
    }
    if (res.status === 401 || body?.code === "UNAUTHENTICATED") {
      if (p.authGated) return {
        status: "up",
        latency,
        error: null
      };
      return {
        status: "down",
        latency,
        error: `${p.name}: UNAUTHENTICATED (HTTP ${res.status})`
      };
    }
    if (!res.ok) return {
      status: "down",
      latency,
      error: `${p.name}: HTTP ${res.status}`
    };
    if (body === null) return {
      status: "down",
      latency,
      error: `${p.name}: non-JSON response`
    };
    const reason = p.check(body);
    if (reason) return {
      status: "down",
      latency,
      error: reason
    };
    return {
      status: "up",
      latency,
      error: null
    };
  } catch (e) {
    const latency = Math.round(performance.now() - started);
    const timeout = e instanceof DOMException && e.name === "TimeoutError";
    return {
      status: "down",
      latency,
      error: `${p.name}: ${timeout ? "no answer within 25s" : "network error"}`
    };
  }
}
async function probeTelnyxNumbers() {
  const started = performance.now();
  const done = (error)=>({
      status: error ? "down" : "up",
      latency: Math.round(performance.now() - started),
      error: error ? `telnyx-numbers: ${error}` : null
    });
  try {
    const cfgRes = await fetch(`${SUPABASE_URL}/rest/v1/telnyx_config?id=eq.true&select=enabled,markup_percent,monthly_price`, {
      headers: {
        apikey: SERVICE_ROLE_KEY,
        Authorization: `Bearer ${SERVICE_ROLE_KEY}`
      },
      signal: AbortSignal.timeout(TIMEOUT_MS)
    });
    if (!cfgRes.ok) return done(`config query failed HTTP ${cfgRes.status}`);
    const cfg = (await cfgRes.json())?.[0];
    if (!cfg?.enabled) return done("offer disabled");
    if (!(Number(cfg.monthly_price) > 0)) return done("invalid monthly_price");
    if (!TELNYX_API_KEY) return done("TELNYX_API_KEY missing");
    const res = await fetch("https://api.telnyx.com/v2/available_phone_numbers?filter[country_code]=US&filter[phone_number_type]=local&filter[limit]=1&filter[reservable]=true", {
      headers: {
        Authorization: `Bearer ${TELNYX_API_KEY}`,
        Accept: "application/json"
      },
      signal: AbortSignal.timeout(TIMEOUT_MS)
    });
    if (!res.ok) return done(`Telnyx HTTP ${res.status}`);
    const list = (await res.json())?.data;
    return done(Array.isArray(list) && list.length > 0 ? null : "no US numbers returned");
  } catch  {
    return done("network error or timeout");
  }
}
async function withRetry(run) {
  const first = await run();
  if (first.status === "up") return first;
  await new Promise((res)=>setTimeout(res, 3000));
  return await run();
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
  let failed = false;
  const checks = [
    ...PROBES.map((p)=>({
        name: p.name,
        run: ()=>probeOne(p)
      })),
    {
      name: "telnyx-numbers",
      run: probeTelnyxNumbers
    }
  ];
  const results = await Promise.all(checks.map(async (p)=>{
    const r = await withRetry(p.run);
    const { data: t, error } = await admin.rpc("monitor_health_transition", {
      p_provider: `fn:${p.name}`,
      p_status: r.status,
      p_latency_ms: r.latency,
      p_error: r.error
    });
    if (error) {
      failed = true;
      console.error("Health state update failed", p.name, error.message);
    }
    return {
      endpoint: p.name,
      status: r.status,
      latency_ms: r.latency,
      error: r.error,
      changed: !error && t?.changed === true,
      previous: t?.previous ?? null,
      record_error: error ? error.message : null
    };
  }));
  return json({
    ok: !failed,
    checked_at: new Date().toISOString(),
    results
  }, failed ? 500 : 200);
});

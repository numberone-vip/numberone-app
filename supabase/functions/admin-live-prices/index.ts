const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const FIVESIM_KEY = Deno.env.get("FIVESIM_API_KEY") ?? "";
const TELNYX_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-cron-token",
  "Access-Control-Allow-Methods": "POST,OPTIONS"
};
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...cors,
      "Content-Type": "application/json"
    }
  });
const money = (n)=>Math.round((n + Number.EPSILON) * 10000) / 10000;
const minimumProfitSellPrice = (providerCost)=>{
  const floor = providerCost + Math.max(providerCost * 0.01, 0.01);
  return Math.ceil((floor - 1e-10) * 100) / 100;
};
const FIVE_COUNTRIES = [
  {
    code: "usa",
    label: "USA"
  },
  {
    code: "england",
    label: "UK"
  },
  {
    code: "syria",
    label: "Syria"
  },
  {
    code: "germany",
    label: "Germany"
  },
  {
    code: "netherlands",
    label: "Netherlands"
  }
];
const FIVE_PRODUCTS = [
  "whatsapp",
  "telegram"
];
const TELNYX_COUNTRIES = [
  "US",
  "CA",
  "GB"
];
// Returns "cron" for the scheduled internal call, the admin user id for an admin session, or null.
async function authorize(req) {
  const cronToken = req.headers.get("x-cron-token") ?? "";
  if (cronToken) {
    const r = await fetch(`${SUPABASE_URL}/rest/v1/rpc/admin_live_prices_cron_ok`, {
      method: "POST",
      headers: {
        apikey: SERVICE_KEY,
        Authorization: `Bearer ${SERVICE_KEY}`,
        "Content-Type": "application/json"
      },
      body: JSON.stringify({
        p_token: cronToken
      }),
      signal: AbortSignal.timeout(15000),
    });
    return r.ok && await r.json() === true ? "cron" : null;
  }
  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return null;
  const me = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
    headers: {
      apikey: ANON_KEY,
      Authorization: auth
    },
    signal: AbortSignal.timeout(15000),
  });
  if (!me.ok) return null;
  const user = await me.json();
  if (!user?.id) return null;
  const r = await fetch(`${SUPABASE_URL}/rest/v1/rpc/is_admin`, {
    method: "POST",
    headers: {
      apikey: ANON_KEY,
      Authorization: auth,
      "Content-Type": "application/json"
    },
    body: "{}",
    signal: AbortSignal.timeout(15000),
  });
  return r.ok && await r.json() === true ? user.id : null;
}
async function serviceRpc(name, args = {}) {
  const r = await fetch(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: {
      apikey: SERVICE_KEY,
      Authorization: `Bearer ${SERVICE_KEY}`,
      "Content-Type": "application/json"
    },
    body: JSON.stringify(args),
    signal: AbortSignal.timeout(15000),
  });
  if (!r.ok) throw new Error(`${name} failed: ${r.status}`);
  return r.json();
}
function applyMargin(base, cfg) {
  const markup = cfg.margin_mode === "fixed" ? Number(cfg.margin_fixed) : base * (Number(cfg.margin_percent) / 100);
  return Math.max(money(base + markup), minimumProfitSellPrice(base));
}
async function fivesimPrice(country, product, cfg) {
  const r = await fetch(`https://5sim.net/v1/guest/prices?country=${country}&product=${product}`, {
    headers: {
      Accept: "application/json",
      "User-Agent": "NumberOn/1.0"
    },
    signal: AbortSignal.timeout(15000)
  });
  const body = await r.json().catch(()=>null);
  if (!r.ok) return {
    country,
    product,
    error: `5SIM HTTP ${r.status}`
  };
  const ops = body?.[country]?.[product] ?? {};
  let best = null;
  for (const [op, d] of Object.entries(ops)){
    const cost = Number(d?.cost ?? 0), count = Number(d?.count ?? 0);
    if (count > 0 && cost > 0 && (!best || cost < best.cost)) best = {
      op,
      cost,
      count
    };
  }
  if (!best) return {
    country,
    product,
    error: "no stock"
  };
  const base = money(best.cost * Number(cfg.provider_to_wallet_rate));
  return {
    country,
    product,
    operator: best.op,
    stock: best.count,
    provider_cost: base,
    sell_price: applyMargin(base, cfg),
    currency: cfg.wallet_currency
  };
}
async function telnyxPrice(cc, markupPercent) {
  for (const type of [
    "local",
    "national"
  ]){
    const url = `https://api.telnyx.com/v2/available_phone_numbers?filter[country_code]=${cc}&filter[phone_number_type]=${type}&filter[limit]=10&filter[reservable]=true&filter[exclude_held_numbers]=true`;
    const r = await fetch(url, {
      headers: {
        Authorization: `Bearer ${TELNYX_KEY}`,
        Accept: "application/json"
      },
      signal: AbortSignal.timeout(15000)
    });
    const body = await r.json().catch(()=>null);
    if (!r.ok) {
      if (type === "national") return {
        country: cc,
        error: `Telnyx HTTP ${r.status}`
      };
      continue;
    }
    const n = (body?.data ?? []).find((x)=>Number(x?.cost_information?.monthly_cost) > 0);
    if (!n) continue;
    const monthly = money(Number(n.cost_information.monthly_cost));
    return {
      country: cc,
      type,
      number: n.phone_number,
      provider_monthly_cost: monthly,
      sell_price_monthly: Math.max(money(monthly * (1 + markupPercent / 100)), minimumProfitSellPrice(monthly)),
      currency: n.cost_information.currency ?? "USD"
    };
  }
  return {
    country: cc,
    error: "no reservable number with cost"
  };
}
// Stores the latest snapshot. Each row is keyed by (service, country, app), so a refresh overwrites it.
async function saveSnapshot(rows) {
  if (rows.length === 0) return null;
  const r = await fetch(`${SUPABASE_URL}/rest/v1/admin_live_prices_cache?on_conflict=service_type,country,app`, {
    method: "POST",
    headers: {
      apikey: SERVICE_KEY,
      Authorization: `Bearer ${SERVICE_KEY}`,
      "Content-Type": "application/json",
      Prefer: "resolution=merge-duplicates,return=minimal"
    },
    body: JSON.stringify(rows),
    signal: AbortSignal.timeout(15000),
  });
  return r.ok ? null : `cache save failed: ${r.status}`;
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: cors
  });
  if (req.method !== "POST") return json(405, {
    error: "POST required"
  });
  if (!SUPABASE_URL || !ANON_KEY || !SERVICE_KEY) return json(503, {
    error: "Supabase secrets missing"
  });
  const caller = await authorize(req);
  if (!caller) return json(403, {
    error: "Admin access required"
  });
  const errors = [];
  const cfgRaw = await serviceRpc("virtual_numbers_get_pricing_config");
  const cfg = Array.isArray(cfgRaw) ? cfgRaw[0] : cfgRaw;
  if (!cfg || !cfg.margin_mode || cfg.provider_to_wallet_rate == null) {
    return json(503, {
      error: "Pricing config is missing"
    });
  }
  const tcfgRes = await fetch(`${SUPABASE_URL}/rest/v1/telnyx_config?id=eq.true&select=markup_percent`, {
    headers: {
      apikey: SERVICE_KEY,
      Authorization: `Bearer ${SERVICE_KEY}`
    },
    signal: AbortSignal.timeout(10000)
  });
  const markup = Number((await tcfgRes.json())?.[0]?.markup_percent ?? 150);
  if (!FIVESIM_KEY) errors.push("FIVESIM_API_KEY is not set");
  if (!TELNYX_KEY) errors.push("TELNYX_API_KEY is not set");
  const fivesimTasks = FIVE_COUNTRIES.flatMap((c)=>FIVE_PRODUCTS.map((p)=>fivesimPrice(c.code, p, cfg).then((r)=>({
          label: c.label,
          ...r
        })).catch((e)=>({
          label: c.label,
          country: c.code,
          product: p,
          error: String(e)
        }))));
  const telnyxTasks = TELNYX_COUNTRIES.map((cc)=>telnyxPrice(cc, markup).catch((e)=>({
        country: cc,
        error: String(e)
      })));
  const [fivesim, telnyx] = await Promise.all([
    Promise.all(fivesimTasks),
    Promise.all(telnyxTasks)
  ]);
  const now = new Date().toISOString();
  const rows = [];
  for (const f of fivesim){
    if (f.error) continue;
    rows.push({
      service_type: "temp_number_5sim",
      country: f.country,
      app: f.product,
      provider_cost: f.provider_cost,
      sell_price: f.sell_price,
      currency: f.currency ?? "USDT",
      detail: {
        operator: f.operator,
        stock: f.stock,
        label: f.label
      },
      updated_at: now
    });
  }
  for (const t of telnyx){
    if (t.error) continue;
    rows.push({
      service_type: "telnyx_monthly_number",
      country: t.country,
      app: "",
      provider_cost: t.provider_monthly_cost,
      sell_price: t.sell_price_monthly,
      currency: "USDT",
      detail: {
        number: t.number,
        type: t.type
      },
      updated_at: now
    });
  }
  const saveError = await saveSnapshot(rows);
  if (saveError) errors.push(saveError);
  return json(200, {
    generated_at: now,
    triggered_by: caller === "cron" ? "scheduler" : "admin",
    saved_rows: saveError ? 0 : rows.length,
    fivesim_margin: {
      mode: cfg.margin_mode,
      percent: cfg.margin_percent,
      fixed: cfg.margin_fixed
    },
    telnyx_markup_percent: markup,
    fivesim,
    telnyx,
    errors
  });
});

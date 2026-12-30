// proxy-seller-service
// User actions (Bearer JWT): catalog | buy | check
// Cron actions (x-sync-secret): sync_reference | reconcile
// Sale price = the higher of cost * (1 + proxy_seller_markup_pct / 100) and cost + proxy_seller_min_profit_usdt.
// Secrets: PROXY_SELLER_API_KEY, SUPABASE_URL, SUPABASE_ANON_KEY, SUPABASE_SERVICE_ROLE_KEY
import { createClient } from "npm:@supabase/supabase-js@2";
const PROVIDER_BASE = "https://proxy-seller.com/personal/api/v2";
const PROVIDER_TIMEOUT_MS = 25_000;
const RECONCILE_BUDGET_MS = 90_000;
const COUNTRIES = [
  {
    code: "US",
    a3: "USA",
    name: "الولايات المتحدة",
    flag: "🇺🇸"
  },
  {
    code: "DE",
    a3: "DEU",
    name: "ألمانيا",
    flag: "🇩🇪"
  },
  {
    code: "GB",
    a3: "GBR",
    name: "المملكة المتحدة",
    flag: "🇬🇧"
  },
  {
    code: "NL",
    a3: "NLD",
    name: "هولندا",
    flag: "🇳🇱"
  },
  {
    code: "FR",
    a3: "FRA",
    name: "فرنسا",
    flag: "🇫🇷"
  },
  {
    code: "AE",
    a3: "ARE",
    name: "الإمارات",
    flag: "🇦🇪"
  },
  {
    code: "TR",
    a3: "TUR",
    name: "تركيا",
    flag: "🇹🇷"
  },
  {
    code: "CA",
    a3: "CAN",
    name: "كندا",
    flag: "🇨🇦"
  }
];
const PROXY_TYPES = [
  "isp",
  "ipv4"
];
const PERIODS = [
  7,
  14,
  30,
  90
];
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type"
};
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
const fail = (code, message, status = 400)=>json({
    ok: false,
    code,
    message
  }, status);
const roundUsdt = (v)=>Math.round(v * 100) / 100;
const salePrice = (cost, pct, minProfit)=>roundUsdt(Math.max(Number(cost) * (1 + pct / 100), Number(cost) + minProfit));
// Never throws. payload is null on network error, timeout or non-JSON (outcome unknown).
async function provider(apiKey, path, body) {
  try {
    const res = await fetch(`${PROVIDER_BASE}/${encodeURIComponent(apiKey)}${path}`, {
      method: body ? "POST" : "GET",
      headers: {
        Accept: "application/json",
        "Content-Type": "application/json"
      },
      body: body ? JSON.stringify(body) : undefined,
      signal: AbortSignal.timeout(PROVIDER_TIMEOUT_MS)
    });
    return await res.json().catch(()=>null);
  } catch  {
    return null;
  }
}
const providerErrors = (p)=>p === null ? "no response" : (p?.errors ?? []).map((e)=>e?.message).join("; ").slice(0, 200) || "unknown error";
async function countryId(apiKey, type, a3) {
  const ref = await provider(apiKey, `/reference/list/${type}`);
  const items = ref?.data?.items ?? ref?.data?.[type];
  const c = (items?.country ?? []).find((x)=>x?.alpha3 === a3 || x?.id === a3);
  return c?.id ?? null;
}
function orderBody(type, cid, periodId, goal) {
  return {
    sectionCode: type,
    countryId: cid,
    periodId,
    quantity: 1,
    paymentId: "balance",
    customTargetName: goal || "Other"
  };
}
async function report(admin, title, detail, userId = null) {
  console.error(title, detail);
  await admin.rpc("log_service_error", {
    p_category: "PROXY_SELLER",
    p_title: title,
    p_detail: detail,
    p_user_id: userId
  });
}
// Activates a paid order once the provider lists its proxy. Returns the saved row, or null if not ready.
async function deliver(admin, apiKey, order) {
  const list = await provider(apiKey, `/proxy/list/${order.proxy_type}?orderId=${encodeURIComponent(order.provider_order_id)}`);
  const item = list?.status === "success" ? (list.data?.items ?? []).find((x)=>x?.ip || x?.ip_only) : null;
  if (!item) return null;
  const { data, error } = await admin.from("static_proxy_orders").update({
    status: "active",
    ip: item.ip_only ?? item.ip,
    port_http: item.port_http,
    port_socks5: item.port_socks ?? item.port_socks5,
    username: item.login,
    password: item.password,
    expires_at: new Date(Date.now() + order.period_days * 86_400_000).toISOString(),
    updated_at: new Date().toISOString()
  }).eq("id", order.id).eq("status", "pending").select("*").maybeSingle();
  if (error) await report(admin, "تعذّر حفظ البروكسي المسلَّم", `order ${order.id}: ${error.message}`, order.user_id);
  return data;
}
// Refreshes provider cost per combination using order/calc (a dry run, spends nothing).
async function syncReference(admin, apiKey) {
  const { data: rows, error } = await admin.from("proxy_seller_prices").select("proxy_type, country_code, period_days, period_id, goal");
  if (error) return fail("DB_ERROR", error.message, 500);
  const ids = new Map();
  let updated = 0;
  const problems = [];
  const started = Date.now();
  // Oldest runs may be cut off; 30-day rows first so the common choice is always refreshed.
  const ordered = (rows ?? []).sort((a, b)=>Number(b.period_days === 30) - Number(a.period_days === 30));
  for (const r of ordered){
    if (Date.now() - started > 100_000) break;
    const country = COUNTRIES.find((c)=>c.code === r.country_code);
    if (!country) continue;
    const k = `${r.proxy_type}:${country.a3}`;
    if (!ids.has(k)) ids.set(k, await countryId(apiKey, r.proxy_type, country.a3));
    const cid = ids.get(k);
    if (cid == null) {
      problems.push(`${k}: country not found`);
      continue;
    }
    const calc = await provider(apiKey, "/order/calc", orderBody(r.proxy_type, cid, r.period_id, r.goal));
    const cost = Number(calc?.data?.total);
    if (calc?.status !== "success" || !(cost > 0)) {
      problems.push(`${k}:${r.period_id}: ${providerErrors(calc)}`);
      continue;
    }
    const { error: uErr } = await admin.from("proxy_seller_prices").update({
      cost_usdt: cost,
      updated_at: new Date().toISOString()
    }).match({
      proxy_type: r.proxy_type,
      country_code: r.country_code,
      period_days: r.period_days
    });
    if (uErr) problems.push(uErr.message);
    else updated++;
  }
  const unique = [
    ...new Set(problems)
  ].slice(0, 10);
  if (updated === 0 && unique.length) await report(admin, "فشلت مزامنة أسعار البروكسي", unique.join(" | "));
  return json({
    ok: updated > 0,
    updated,
    total: rows?.length ?? 0,
    problems: unique
  });
}
// Finishes paid orders. Never moves money: unknown outcomes go to the admin.
async function reconcile(admin, apiKey) {
  const cutoff = new Date(Date.now() - 2 * 60_000).toISOString();
  const { data: rows, error } = await admin.from("static_proxy_orders").select("*").eq("status", "pending").lt("created_at", cutoff).order("created_at").limit(200);
  if (error) return fail("DB_ERROR", error.message, 500);
  // Random order, so a run cut short by the time budget never starves the same orders.
  const queue = [
    ...rows ?? []
  ];
  for(let i = queue.length - 1; i > 0; i--){
    const j = Math.floor(Math.random() * (i + 1));
    [queue[i], queue[j]] = [
      queue[j],
      queue[i]
    ];
  }
  const started = Date.now();
  let delivered = 0;
  let review = 0;
  for (const o of queue){
    if (o.provider_order_id) {
      if (Date.now() - started > RECONCILE_BUDGET_MS) continue;
      if (await deliver(admin, apiKey, o)) {
        delivered++;
        continue;
      }
    }
    if (Date.now() - new Date(o.created_at).getTime() > 15 * 60_000) {
      review++;
      await report(admin, "طلب بروكسي معلّق يحتاج مراجعة", `order ${o.id} provider ${o.provider_order_id ?? "unknown"}`, o.user_id);
    }
  }
  return json({
    ok: true,
    pending: queue.length,
    delivered,
    review
  });
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: corsHeaders
  });
  if (req.method !== "POST") return fail("METHOD_NOT_ALLOWED", "Use POST", 405);
  const apiKey = Deno.env.get("PROXY_SELLER_API_KEY");
  const url = Deno.env.get("SUPABASE_URL");
  const anon = Deno.env.get("SUPABASE_ANON_KEY");
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!apiKey) return fail("SERVER_MISCONFIGURED", "Missing provider key", 500);
  const admin = createClient(url, serviceKey);
  const syncSecret = req.headers.get("x-sync-secret");
  if (syncSecret !== null) {
    const { data: matches } = await admin.rpc("proxy_sync_secret_matches", {
      p_candidate: syncSecret
    });
    if (matches !== true) return fail("UNAUTHORIZED", "Bad secret", 401);
    const cron = await req.json().catch(()=>null);
    if (cron?.action === "sync_reference") return await syncReference(admin, apiKey);
    if (cron?.action === "reconcile") return await reconcile(admin, apiKey);
    return fail("INVALID_INPUT", "Unknown action");
  }
  // Identify the caller from their JWT. The service-role client is used only after this check.
  const authHeader = req.headers.get("Authorization") ?? "";
  const userClient = createClient(url, anon, {
    global: {
      headers: {
        Authorization: authHeader
      }
    }
  });
  const { data: userData, error: userErr } = await userClient.auth.getUser();
  if (userErr || !userData.user) return fail("UNAUTHORIZED", "Sign in required", 401);
  const userId = userData.user.id;
  const body = await req.json().catch(()=>null);
  if (!body || typeof body.action !== "string") return fail("INVALID_INPUT", "Missing action");
  const pricing = async ()=>{
    const { data, error } = await admin.from("app_pricing_config").select("proxy_seller_markup_pct, proxy_seller_min_profit_usdt").eq("singleton", true).single();
    if (error || data?.proxy_seller_markup_pct == null) return null;
    return {
      pct: Number(data.proxy_seller_markup_pct),
      minProfit: Number(data.proxy_seller_min_profit_usdt ?? 0)
    };
  };
  // ---------------------------------------------------------------- catalog
  if (body.action === "catalog") {
    const cfg = await pricing();
    const { data: rows, error: rowErr } = await admin.from("proxy_seller_prices").select("proxy_type, country_code, period_days, cost_usdt");
    if (cfg === null || rowErr) return fail("PRICING_UNAVAILABLE", "Pricing is temporarily unavailable", 503);
    const prices = (rows ?? []).filter((r)=>Number(r.cost_usdt) > 0).map((r)=>({
        proxy_type: r.proxy_type,
        country_code: r.country_code,
        period_days: r.period_days,
        price_usdt: salePrice(r.cost_usdt, cfg.pct, cfg.minProfit)
      }));
    const { data: active, error: listErr } = await admin.from("static_proxy_orders").select("id, ip, port_http, port_socks5, username, password, country_code, country_name, proxy_type, period_days, price_usdt, expires_at, status").eq("user_id", userId).eq("status", "active").gt("expires_at", new Date().toISOString()).order("created_at", {
      ascending: false
    });
    if (listErr) return fail("DB_ERROR", "Could not load your proxies", 500);
    const { data: wallet } = await admin.from("wallets").select("balance").eq("user_id", userId).maybeSingle();
    return json({
      ok: true,
      countries: COUNTRIES.map(({ code, name, flag })=>({
          code,
          name,
          flag
        })),
      proxy_types: PROXY_TYPES,
      periods: PERIODS,
      prices,
      active: active ?? [],
      balance_usdt: Number(wallet?.balance ?? 0)
    });
  }
  // ---------------------------------------------------------------- buy
  if (body.action === "buy" && userData.user.is_anonymous === true) return fail("guest_not_allowed", "Guest accounts cannot buy proxies", 403);
  if (body.action === "buy") {
    const proxyType = body.proxy_type;
    const periodDays = Number(body.period_days);
    const requestKey = body.request_key;
    const country = COUNTRIES.find((c)=>c.code === body.country_code);
    if (!PROXY_TYPES.includes(proxyType) || !country || !PERIODS.includes(periodDays) || typeof requestKey !== "string" || requestKey.length < 8) {
      return fail("INVALID_INPUT", "Invalid proxy request");
    }
    const { data: existing } = await admin.from("static_proxy_orders").select("id, status").eq("request_key", requestKey).eq("user_id", userId).maybeSingle();
    if (existing) {
      if (existing.status === "active") return json({
        ok: true,
        order_id: existing.id,
        status: "active"
      });
      if (existing.status === "pending") return fail("PENDING", "Order is still being processed", 409);
      return fail("ALREADY_SETTLED", "This request was already settled. Start a new purchase.", 409);
    }
    // Price is computed on the server only. The client price is never trusted.
    const cfg = await pricing();
    const { data: combo } = await admin.from("proxy_seller_prices").select("period_id, goal, cost_usdt").match({
      proxy_type: proxyType,
      country_code: country.code,
      period_days: periodDays
    }).maybeSingle();
    if (cfg === null || !combo || !(Number(combo.cost_usdt) > 0)) return fail("PRICING_UNAVAILABLE", "No price for this selection", 404);
    const price = salePrice(combo.cost_usdt, cfg.pct, cfg.minProfit);
    // Dry run first, so a rejected request never touches the wallet.
    const cid = await countryId(apiKey, proxyType, country.a3);
    if (cid == null) return fail("PROVIDER_ERROR", "Country is unavailable", 502);
    const request = orderBody(proxyType, cid, combo.period_id, combo.goal);
    const calc = await provider(apiKey, "/order/calc", request);
    if (calc?.status !== "success") {
      await report(admin, "المزوّد رفض فحص طلب البروكسي", providerErrors(calc), userId);
      return fail("PROVIDER_ERROR", "Provider rejected the order", 502);
    }
    // Never sell below today's provider cost.
    if (Number(calc.data?.total) > price) {
      await report(admin, "تكلفة المزوّد أعلى من سعر البيع", `${proxyType} ${country.code} ${periodDays}d cost ${calc.data.total} price ${price}`, userId);
      return fail("PRICING_UNAVAILABLE", "Price is being updated", 503);
    }
    const { data: order, error: insErr } = await admin.from("static_proxy_orders").insert({
      user_id: userId,
      request_key: requestKey,
      status: "pending",
      country_code: country.code,
      country_name: country.name,
      proxy_type: proxyType,
      period_days: periodDays,
      price_usdt: price
    }).select("*").maybeSingle();
    if (insErr || !order) return fail("DB_ERROR", "Could not start the order", 500);
    const refund = async (reason)=>{
      const { error } = await admin.rpc("static_proxy_refund_order", {
        p_order: order.id,
        p_reason: reason
      });
      if (error) await report(admin, "فشل استرداد طلب بروكسي", `order ${order.id}: ${error.message}`, userId);
    };
    const { error: debitErr } = await admin.rpc("static_proxy_reserve_wallet", {
      p_order: order.id
    });
    if (debitErr) {
      await refund("reserve_failed");
      return (debitErr.message ?? "").includes("INSUFFICIENT_BALANCE") ? fail("INSUFFICIENT_BALANCE", "Insufficient balance", 402) : fail("WALLET_ERROR", "Could not debit wallet", 502);
    }
    const made = await provider(apiKey, "/order/make", request);
    if (made && made.status !== "success") {
      await refund("provider_rejected");
      await report(admin, "المزوّد رفض طلب البروكسي", providerErrors(made), userId);
      return fail("PROVIDER_ERROR", "Provider rejected the order", 502);
    }
    const providerOrderId = made?.data?.orderId;
    if (!providerOrderId) {
      // The provider may have charged us, so no automatic refund.
      await report(admin, "نتيجة طلب البروكسي غير معروفة", `order ${order.id}`, userId);
      return fail("PENDING", "Order is being verified", 202);
    }
    order.provider_order_id = String(providerOrderId);
    const { error: saveErr } = await admin.from("static_proxy_orders").update({
      provider_order_id: order.provider_order_id
    }).eq("id", order.id);
    if (saveErr) await report(admin, "تعذّر حفظ رقم طلب المزوّد", `order ${order.id} provider ${providerOrderId}`, userId);
    const saved = await deliver(admin, apiKey, order);
    if (!saved) return fail("PENDING", "Order placed, proxy is being prepared", 202);
    const { request_key: _k, user_id: _u, provider_order_id: _p, ...publicOrder } = saved;
    return json({
      ok: true,
      order: publicOrder
    });
  }
  // ---------------------------------------------------------------- check
  if (body.action === "check") {
    const ip = String(body.ip || "").trim();
    const port = Number(body.port || 8080);
    if (!ip || !Number.isInteger(port) || port < 1 || port > 65535) return json({
      ok: false,
      alive: false,
      error: "INVALID_INPUT"
    }, 400);
    const { data: owned } = await admin.from("static_proxy_orders").select("id").eq("user_id", userId).eq("ip", ip).eq("status", "active").gt("expires_at", new Date().toISOString()).maybeSingle();
    if (!owned) return fail("FORBIDDEN", "Not your proxy", 403);
    const t0 = Date.now();
    let timer;
    try {
      const conn = await Promise.race([
        Deno.connect({
          hostname: ip,
          port
        }),
        new Promise((_, rej)=>{
          timer = setTimeout(()=>rej(new Error("timeout")), 4500);
        })
      ]);
      try {
        conn.close();
      } catch  {}
      return json({
        ok: true,
        alive: true,
        latency_ms: Date.now() - t0
      });
    } catch  {
      return json({
        ok: true,
        alive: false,
        latency_ms: Date.now() - t0
      });
    } finally{
      if (timer !== undefined) clearTimeout(timer);
    }
  }
  return fail("INVALID_INPUT", "Unknown action");
});

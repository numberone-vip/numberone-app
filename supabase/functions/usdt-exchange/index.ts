import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.45.4";
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type"
};
function ok(data = {}) {
  return new Response(JSON.stringify({
    ok: true,
    ...data
  }), {
    status: 200,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
}
function fail(code, extra = {}) {
  return new Response(JSON.stringify({
    ok: false,
    code,
    ...extra
  }), {
    status: 200,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
}
async function binanceSignedRequest(method, path, params) {
  const apiKey = Deno.env.get("BINANCE_API_KEY") ?? "";
  const apiSecret = Deno.env.get("BINANCE_API_SECRET") ?? "";
  if (!apiKey || !apiSecret) {
    throw new Error("BINANCE_NOT_CONFIGURED");
  }
  const query = new URLSearchParams({
    ...Object.fromEntries(Object.entries(params).map(([k, v])=>[
        k,
        String(v)
      ])),
    timestamp: String(Date.now())
  }).toString();
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(apiSecret), {
    name: "HMAC",
    hash: "SHA-256"
  }, false, [
    "sign"
  ]);
  const sigBuf = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(query));
  const signature = Array.from(new Uint8Array(sigBuf)).map((b)=>b.toString(16).padStart(2, "0")).join("");
  const url = `https://api.binance.com${path}?${query}&signature=${signature}`;
  const res = await fetch(url, {
    method,
    headers: {
      "X-MBX-APIKEY": apiKey
    },
    signal: AbortSignal.timeout(15000)
  });
  const text = await res.text();
  let json = {};
  try {
    json = JSON.parse(text);
  } catch  {
    throw new Error(`BINANCE_HTTP_${res.status}`);
  }
  if (!res.ok) {
    const msg = !Array.isArray(json) && typeof json?.msg === "string" ? json.msg : `HTTP_${res.status}`;
    throw new Error(msg);
  }
  return json;
}
serve(async (req)=>{
  if (req.method === "OPTIONS") {
    return new Response("ok", {
      headers: corsHeaders
    });
  }
  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    const syncSecret = req.headers.get("x-sync-secret") ?? "";
    const expectedSyncSecret = Deno.env.get("PROXY_SYNC_SECRET") ?? "";
    const isSyncAuthorized = Boolean(expectedSyncSecret) && syncSecret === expectedSyncSecret;
    const authHeader = req.headers.get("Authorization") ?? "";
    if (!authHeader && !isSyncAuthorized) return fail("UNAUTHORIZED");
    // Client scoped to the caller JWT (for auth + user-scoped RPCs)
    const userClient = createClient(supabaseUrl, anonKey, {
      global: {
        headers: {
          Authorization: authHeader
        }
      }
    });
    const { data: userData, error: userErr } = isSyncAuthorized ? {
      data: {
        user: null
      },
      error: null
    } : await userClient.auth.getUser();
    if (!isSyncAuthorized && (userErr || !userData?.user)) return fail("UNAUTHORIZED");
    const userId = userData?.user?.id ?? null;
    if (!isSyncAuthorized && !userId) return fail("UNAUTHORIZED");
    // Service-role client for privileged usdt_* RPCs
    const adminClient = createClient(supabaseUrl, serviceKey);
    const body = await req.json().catch(()=>({}));
    const action = String(body?.action ?? "").trim();
    // 1) config (overview)
    if (action === "config") {
      const { data: cfg, error: cfgErr } = await userClient.rpc("usdt_exchange_public_config");
      if (cfgErr || !cfg) return fail("NO_CONFIG");
      const { data: orders } = await userClient.rpc("usdt_exchange_my_orders", {
        p_limit: 20
      });
      const { data: summary } = await userClient.rpc("wallet_get_my_summary");
      const balance = Array.isArray(summary) && summary.length > 0 ? Number(summary[0]?.balance ?? 0) : 0;
      return ok({
        config: cfg,
        balance_usdt: balance,
        orders: Array.isArray(orders) ? orders : []
      });
    }
    // 2) order_status
    if (action === "order_status") {
      const orderId = String(body?.order_id ?? "").trim();
      if (!orderId) return fail("INVALID_ORDER_ID");
      const { data: orders, error } = await userClient.rpc("usdt_exchange_my_orders", {
        p_limit: 50
      });
      if (error || !Array.isArray(orders)) return fail("NOT_FOUND");
      const found = orders.find((o)=>String(o?.id) === orderId);
      if (!found) return fail("NOT_FOUND");
      return ok({
        order: found
      });
    }
    // 3) sell_create
    if (action === "sell_create") {
      const amount = Number(body?.amount);
      const network = String(body?.network ?? "").trim().toUpperCase();
      if (!userId) return fail("UNAUTHORIZED");
      if (!Number.isFinite(amount) || amount <= 0) return fail("INVALID_AMOUNT");
      if (!network) return fail("INVALID_NETWORK");
      const { data: rows, error } = await adminClient.rpc("usdt_sell_create", {
        p_user_id: userId,
        p_amount: amount,
        p_network: network
      });
      if (error || !Array.isArray(rows) || rows.length === 0) {
        return fail("SELL_CREATE_FAILED", {
          detail: error?.message ?? "EMPTY"
        });
      }
      const row = rows[0];
      // Fetch deposit address for the chosen network from get_payment_config
      const { data: payCfg } = await userClient.rpc("get_payment_config");
      const address = payCfg?.binance_addresses?.[network] ?? payCfg?.addresses?.[network] ?? payCfg?.[network] ?? "";
      return ok({
        order_id: String(row.o_order_id),
        network,
        address: String(address),
        amount_to_send: Number(row.o_amount_to_send),
        credit_usdt: Number(row.o_credit),
        expires_at: String(row.o_expires_at)
      });
    }
    // 4) buy
    if (action === "buy") {
      const amount = Number(body?.amount);
      const network = String(body?.network ?? "").trim().toUpperCase();
      const address = String(body?.address ?? "").trim();
      const requestKey = String(body?.request_key ?? "").trim();
      if (!userId) return fail("UNAUTHORIZED");
      if (!Number.isFinite(amount) || amount <= 0 || !network || !address || !requestKey) {
        return fail("INVALID_PARAMS");
      }
      const { data: beginRows, error: beginErr } = await adminClient.rpc("usdt_buy_begin", {
        p_user_id: userId,
        p_amount: amount,
        p_network: network,
        p_address: address,
        p_request_key: requestKey
      });
      if (beginErr || !Array.isArray(beginRows) || beginRows.length === 0) {
        return fail("BUY_BEGIN_FAILED", {
          detail: beginErr?.message ?? "EMPTY"
        });
      }
      const b = beginRows[0];
      const orderId = String(b.o_order_id);
      const totalDebit = Number(b.o_total ?? 0);
      // Idempotent duplicate request
      if (!b.o_created) {
        return ok({
          order_id: orderId,
          status: String(b.o_status ?? "processing"),
          total_debit_usdt: totalDebit,
          txid: null
        });
      }
      const { data: claimed } = await adminClient.rpc("usdt_buy_claim", {
        p_order_id: orderId,
        p_stale_seconds: 150
      });
      if (!claimed) {
        return ok({
          order_id: orderId,
          status: "processing",
          total_debit_usdt: totalDebit,
          txid: null
        });
      }
      try {
        const withdrawRes = await binanceSignedRequest("POST", "/sapi/v1/capital/withdraw/apply", {
          coin: "USDT",
          network: network === "TRC20" ? "TRX" : network === "BEP20" ? "BSC" : network,
          address,
          amount: amount.toFixed(6),
          withdrawOrderId: orderId
        });
        const providerRef = String(withdrawRes?.id ?? "");
        await adminClient.rpc("usdt_buy_mark", {
          p_order_id: orderId,
          p_status: "processing",
          p_provider_ref: providerRef || null,
          p_txid: null,
          p_actual_fee: null,
          p_note: "submitted_to_binance"
        });
        return ok({
          order_id: orderId,
          status: "processing",
          total_debit_usdt: totalDebit,
          txid: null
        });
      } catch (wErr) {
        const msg = wErr instanceof Error ? wErr.message : String(wErr);
        if (msg === "BINANCE_NOT_CONFIGURED") {
          await adminClient.rpc("usdt_buy_refund", {
            p_order_id: orderId,
            p_reason: msg
          });
          return fail("BINANCE_NOT_CONFIGURED");
        }
        await adminClient.rpc("usdt_buy_refund", {
          p_order_id: orderId,
          p_reason: msg
        });
        return fail("WITHDRAW_FAILED");
      }
    }
    // 5) sell_check
    if (action === "sell_check") {
      const orderId = String(body?.order_id ?? "").trim();
      const txid = String(body?.txid ?? "").trim();
      if (!orderId) return fail("INVALID_ORDER_ID");
      // If no txid submitted yet, return current status
      if (!txid) {
        const { data: orders } = await userClient.rpc("usdt_exchange_my_orders", {
          p_limit: 50
        });
        const found = Array.isArray(orders) ? orders.find((o)=>String(o?.id) === orderId) : null;
        return ok({
          status: String(found?.status ?? "awaiting_deposit"),
          credit_usdt: found?.credit_usdt ?? null
        });
      }
      // Check Binance deposit history for matching txId
      let deposits = [];
      try {
        const res = await binanceSignedRequest("GET", "/sapi/v1/capital/deposit/hisrec", {
          coin: "USDT",
          txId: txid
        });
        deposits = Array.isArray(res) ? res : [];
      } catch (dErr) {
        const msg = dErr instanceof Error ? dErr.message : String(dErr);
        return fail(msg === "BINANCE_NOT_CONFIGURED" ? "BINANCE_NOT_CONFIGURED" : "DEPOSIT_CHECK_FAILED");
      }
      const match = deposits.find((d)=>String(d?.txId ?? "").trim().toLowerCase() === txid.toLowerCase() && Number(d?.status) === 1);
      if (!match) {
        return ok({
          status: "awaiting_deposit",
          credit_usdt: null
        });
      }
      const { data: claimed } = await adminClient.rpc("usdt_claim_txid", {
        p_txid: txid,
        p_source: "usdt_sell",
        p_ref: orderId
      });
      if (!claimed) {
        return fail("TXID_ALREADY_USED");
      }
      const depositId = String(match?.id ?? match?.txId ?? txid);
      const depositAmount = Number(match?.amount ?? 0);
      const depositTime = match?.insertTime ? new Date(Number(match.insertTime)).toISOString() : null;
      const { data: credited } = await adminClient.rpc("usdt_sell_credit", {
        p_order_id: orderId,
        p_txid: txid,
        p_deposit_id: depositId,
        p_deposit_amount: depositAmount,
        p_deposit_time: depositTime
      });
      if (!credited) return fail("CREDIT_FAILED");
      return ok({
        status: "credited",
        credit_usdt: depositAmount
      });
    }
    return fail("UNKNOWN_ACTION");
  } catch (err) {
    const message = err instanceof Error ? err.message : JSON.stringify(err);
    return fail("INTERNAL_ERROR", {
      detail: message
    });
  }
});

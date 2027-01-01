import { createClient } from "npm:@supabase/supabase-js@2";
// verify-binance-deposit (rebuilt)
// Customer flow: POST { request_id, tx_id | txId } with the customer's session token.
// 1) The request must belong to the caller, be an open USDT deposit request, and be on a supported network.
// 2) The deposit must appear in the Binance account history with the same txId, the same network,
//    status = success, and the exact requested amount.
// 3) Credit goes through the same database functions as verify-usdt-deposit (idempotent, fee deducted there).
// Binance history is account-wide, so a txId alone never credits anyone: it must match the caller's own request.
//
// NOTE: BINANCE_NETWORK below is still an assumption pending verification against a real Binance
// deposit history record (see the code review notes). If Binance's actual `network` field differs
// from the values listed, matching deposits will silently keep returning "not_found" forever.
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS"
};
const reply = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const SUPPORTED_NETWORKS = [
  "BEP20",
  "TRC20",
  "ERC20",
  "POLYGON"
];
const MAX_BODY_LEN = 2000;
// Binance's own network names for each of our networks. Assumption: verify these against a real
// Binance deposit history record before going live.
const BINANCE_NETWORK = {
  BEP20: [
    "BSC",
    "BNB"
  ],
  TRC20: [
    "TRX"
  ],
  ERC20: [
    "ETH"
  ],
  POLYGON: [
    "MATIC",
    "POL"
  ]
};
const round8 = (n)=>Math.round(n * 1e8) / 1e8;
const normTxId = (v)=>String(v ?? "").trim().split(":")[0].toLowerCase().replace(/^0x/, "");
// Maps a wallet_attach_matched_deposit failure to a message that matches its real cause,
// instead of always assuming the transaction hash is taken by another request.
function attachFailureReply(message, requestAgeMs) {
  const msg = message ?? "";
  if (/already linked to another request/i.test(msg)) {
    return reply({
      status: "txid_in_use",
      message: "رقم العملية مرتبط بطلب آخر. تواصل مع الدعم."
    }, 409);
  }
  if (requestAgeMs > 24 * 60 * 60 * 1000) {
    return reply({
      status: "request_expired",
      message: "انتهت صلاحية طلب الإيداع (24 ساعة). أنشئ طلباً جديداً."
    }, 409);
  }
  return reply({
    status: "deposit_request_not_open",
    message: "لم يعد هذا الطلب قابلاً للتحديث. حدّث الصفحة أو أنشئ طلباً جديداً."
  }, 409);
}
async function hmacHex(secret, data) {
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(secret), {
    name: "HMAC",
    hash: "SHA-256"
  }, false, [
    "sign"
  ]);
  const buf = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(data));
  return Array.from(new Uint8Array(buf)).map((b)=>b.toString(16).padStart(2, "0")).join("");
}
// Reads the account's USDT deposit history from Binance. Throws on transport or HTTP errors.
async function fetchBinanceDeposits() {
  const apiKey = Deno.env.get("BINANCE_API_KEY") ?? "";
  const apiSecret = Deno.env.get("BINANCE_API_SECRET") ?? "";
  if (!apiKey || !apiSecret) throw new Error("binance_not_configured");
  const params = new URLSearchParams({
    coin: "USDT",
    recvWindow: "5000",
    timestamp: String(Date.now())
  });
  const signature = await hmacHex(apiSecret, params.toString());
  const res = await fetch(`https://api.binance.com/sapi/v1/capital/deposit/hisrec?${params}&signature=${signature}`, {
    headers: {
      "X-MBX-APIKEY": apiKey
    },
    signal: AbortSignal.timeout(15000)
  });
  if (!res.ok) throw new Error(`binance_http_${res.status}`);
  const data = await res.json();
  if (!Array.isArray(data)) throw new Error("binance_bad_response");
  return data;
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: corsHeaders
  });
  if (req.method !== "POST") return reply({
    error: "method_not_allowed"
  }, 405);
  try {
    const authHeader = req.headers.get("Authorization") ?? "";
    if (!authHeader.startsWith("Bearer ")) return reply({
      error: "unauthorized"
    }, 401);
    const url = Deno.env.get("SUPABASE_URL");
    let publishableKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
    try {
      const rawPub = Deno.env.get("SUPABASE_PUBLISHABLE_KEYS");
      if (rawPub) publishableKey = JSON.parse(rawPub)?.default ?? publishableKey;
    } catch  {}
    let secretMap = null;
    try {
      const rawSec = Deno.env.get("SUPABASE_SECRET_KEYS");
      if (rawSec) secretMap = JSON.parse(rawSec);
    } catch  {}
    const serviceKey = secretMap?.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const userClient = createClient(url, publishableKey, {
      global: {
        headers: {
          Authorization: authHeader
        }
      },
      auth: {
        persistSession: false,
        autoRefreshToken: false
      }
    });
    const { data: userData, error: userErr } = await userClient.auth.getUser(authHeader.slice(7));
    if (userErr || !userData.user) return reply({
      error: "unauthorized"
    }, 401);
    const userId = userData.user.id;
    if (userData.user.is_anonymous === true) return reply({
      error: "guest_not_allowed",
      message: "هذه الخدمة للحسابات المسجّلة فقط."
    }, 403);
    const admin = createClient(url, serviceKey, {
      auth: {
        persistSession: false,
        autoRefreshToken: false
      }
    });
    const { data: allowed, error: rateErr } = await admin.rpc("service_consume_rate_limit", {
      p_user: userId,
      p_bucket: "verify-binance-deposit",
      p_limit: 10,
      p_window_seconds: 60
    });
    if (rateErr) throw rateErr;
    if (allowed !== true) return reply({
      status: "rate_limited",
      message: "محاولات كثيرة، يرجى الانتظار دقيقة ثم المحاولة مجدداً."
    }, 429);
    const rawBody = await req.text();
    if (rawBody.length > MAX_BODY_LEN) return reply({
      error: "invalid_json"
    }, 400);
    let body;
    try {
      body = JSON.parse(rawBody);
    } catch  {
      return reply({
        error: "invalid_json"
      }, 400);
    }
    const requestId = String(body?.request_id ?? "");
    if (!UUID.test(requestId)) return reply({
      error: "invalid_request_id"
    }, 400);
    // Accept both spellings: the app sends txId, the earlier contract used tx_id.
    const txId = normTxId(body?.tx_id ?? body?.txId);
    if (!/^[0-9a-f]{64}$/.test(txId)) return reply({
      status: "txid_invalid",
      message: "رقم العملية (TXID) غير صالح."
    }, 400);
    // The request must belong to the caller and be an open USDT deposit on a supported network.
    const { data: request, error: reqErr } = await userClient.from("wallet_deposit_requests").select("id,user_id,requested_amount,currency,network,payment_method,status,transaction_hash,created_at").eq("id", requestId).eq("user_id", userId).maybeSingle();
    if (reqErr) throw reqErr;
    if (!request) return reply({
      error: "deposit_request_not_found"
    }, 404);
    if (request.status === "credited") return reply({
      status: "already_credited",
      amount: Number(request.requested_amount),
      currency: "USDT"
    });
    const network = String(request.network ?? "");
    const curr = String(request.currency ?? "").trim().toUpperCase();
    if (curr && curr !== "USDT" || !SUPPORTED_NETWORKS.includes(network) || request.payment_method !== "USDT_" + network) {
      return reply({
        error: "unsupported_method"
      }, 400);
    }
    if (request.status !== "pending" && request.status !== "submitted") return reply({
      error: "deposit_request_not_open"
    }, 409);
    if (request.status === "submitted" && normTxId(request.transaction_hash) !== txId) {
      return reply({
        status: "txid_mismatch",
        message: "هذا الطلب مرتبط برقم عملية آخر."
      }, 409);
    }
    const requestAgeMs = Date.now() - new Date(request.created_at).getTime();
    let deposits;
    try {
      deposits = await fetchBinanceDeposits();
    } catch (e) {
      console.error("binance unavailable", e.message);
      return reply({
        status: "relay_unavailable",
        message: "تعذّر الوصول إلى Binance الآن، حاول لاحقاً."
      }, 502);
    }
    const allowedNetworks = BINANCE_NETWORK[network] ?? [];
    const match = deposits.find((d)=>normTxId(d?.txId) === txId && Number(d?.status) === 1 && allowedNetworks.includes(String(d?.network ?? "").toUpperCase()));
    if (!match) {
      return reply({
        status: "not_found",
        message: "لم تظهر العملية بعد أو لا تطابق الشبكة. أعد المحاولة بعد دقائق."
      });
    }
    const received = Number(match.amount);
    const requested = Number(request.requested_amount);
    if (!Number.isFinite(received) || round8(received) !== round8(requested)) {
      return reply({
        status: "not_verified",
        message: `المبلغ المستلم لا يطابق المبلغ المطلوب (${requested} USDT). يحتاج الطلب مراجعة من الدعم.`
      });
    }
    if (request.status === "pending") {
      const { error: attachErr } = await admin.rpc("wallet_attach_matched_deposit", {
        p_request_id: requestId,
        p_transaction_hash: txId
      });
      if (attachErr) {
        console.error("attach failed", attachErr.message);
        return attachFailureReply(attachErr.message, requestAgeMs);
      }
    }
    const { data: credited, error: creditErr } = await admin.rpc("wallet_apply_verified_deposit", {
      p_request_id: requestId,
      p_transaction_hash: txId,
      p_verified_amount: received,
      p_binance_deposit_id: `binance:${txId}`
    });
    if (creditErr) {
      console.error("credit failed", creditErr.message);
      const { data: current } = await admin.from("wallet_deposit_requests").select("status").eq("id", requestId).maybeSingle();
      if (current?.status === "credited") return reply({
        status: "already_credited",
        amount: requested,
        currency: "USDT"
      });
      return reply({
        status: "not_verified",
        message: "تعذّر إضافة الإيداع الآن. تواصل مع الدعم مع رقم الطلب؛ لن يُضاف الرصيد مرتين."
      });
    }
    if (credited !== true) return reply({
      status: "already_credited",
      amount: requested,
      currency: "USDT"
    });
    const { data: fee } = await admin.rpc("app_deposit_fee");
    return reply({
      status: "credited",
      amount: requested,
      fee: Number(fee ?? 0.1),
      credited_usdt: round8(requested - Number(fee ?? 0.1)),
      currency: "USDT",
      network
    });
  } catch (error) {
    console.error("verify-binance-deposit error", error);
    return reply({
      error: "internal_error",
      message: "تعذّر التحقق مؤقتاً، يرجى المحاولة لاحقاً."
    }, 500);
  }
});

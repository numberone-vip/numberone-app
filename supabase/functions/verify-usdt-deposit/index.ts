import { createClient } from "npm:@supabase/supabase-js@2";
// verify-usdt-deposit
// Customer flow: POST { request_id, tx_id } with the customer's session token.
// The request carries its own network (BEP20 | TRC20 | ERC20 | POLYGON), set when the request was created.
// 1) Only the customer's own USDT deposit request on a supported network is accepted, and only while it is open.
// 2) The transaction is checked on the relay (HMAC-signed) on that same network.
// 3) state=completed + exact amount  -> credited through wallet_apply_verified_deposit (fee deducted there).
//    state=pending                   -> request is attached (submitted) and stays waiting; check again later.
//    state=not_found                 -> still waiting; the customer can press "refresh" later.
// Crediting is idempotent: the database refuses a second credit for the same request or transaction.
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
const normTx = (v)=>String(v ?? "").trim().toLowerCase().replace(/^0x/, "");
const round8 = (n)=>Math.round(n * 1e8) / 1e8;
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
// Calls the relay for one network. Throws on transport or HTTP errors; the caller maps them to a retryable answer.
async function relayVerify(txId, network) {
  const base = (Deno.env.get("RELAY_URL") ?? "").replace(/\/+$/, "");
  const secret = (Deno.env.get("RELAY_SECRET") ?? "").trim();
  if (!base || !secret) throw new Error("relay_not_configured");
  const body = JSON.stringify({
    txId,
    network
  });
  const ts = Date.now();
  const sig = await hmacHex(secret, `${ts}.${body}`);
  const res = await fetch(`${base}/verify-deposit`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Relay-Timestamp": String(ts),
      "X-Relay-Signature": sig
    },
    body,
    signal: AbortSignal.timeout(15000)
  });
  if (!res.ok) throw new Error(`relay_http_${res.status}`);
  const data = await res.json();
  if (!data || data.ok !== true) throw new Error("relay_bad_response");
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
      p_bucket: "verify-usdt-deposit",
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
    const txId = normTx(body?.tx_id);
    if (!/^[0-9a-f]{64}$/.test(txId)) return reply({
      status: "txid_invalid",
      message: "رقم العملية (TXID) يجب أن يكون 64 حرفاً سداسياً عشرياً."
    }, 400);
    // The request must belong to the caller (RLS-checked client) and be a USDT deposit on a supported network.
    const { data: req1, error: reqErr } = await userClient.from("wallet_deposit_requests").select("id,user_id,requested_amount,currency,network,payment_method,status,transaction_hash,created_at").eq("id", requestId).eq("user_id", userId).maybeSingle();
    if (reqErr) throw reqErr;
    if (!req1) return reply({
      error: "deposit_request_not_found"
    }, 404);
    if (req1.status === "credited") return reply({
      status: "already_credited",
      amount: Number(req1.requested_amount),
      currency: "USDT"
    });
    const network = String(req1.network ?? "");
    const curr = String(req1.currency ?? "").trim().toUpperCase();
    if (curr && curr !== "USDT" || !SUPPORTED_NETWORKS.includes(network) || req1.payment_method !== "USDT_" + network) {
      return reply({
        error: "unsupported_method"
      }, 400);
    }
    if (req1.status !== "pending" && req1.status !== "submitted") return reply({
      error: "deposit_request_not_open"
    }, 409);
    if (req1.status === "submitted" && normTx(req1.transaction_hash) !== txId) {
      return reply({
        status: "txid_mismatch",
        message: "هذا الطلب مرتبط برقم عملية آخر. أنشئ طلباً جديداً إذا أرسلت عملية مختلفة."
      }, 409);
    }
    const requestAgeMs = Date.now() - new Date(req1.created_at).getTime();
    // Step 1: ask the relay about this exact transaction on the request's network.
    let relay;
    try {
      relay = await relayVerify(txId, network);
    } catch (e) {
      console.error("relay unavailable", e.message);
      return reply({
        status: "relay_unavailable",
        message: "تعذّر التحقق من الشبكة الآن، يرجى المحاولة بعد قليل."
      }, 502);
    }
    if (relay.state === "not_found") {
      if (req1.status === "pending") {
        return reply({
          status: "not_found",
          message: "لم تظهر العملية على الشبكة بعد. أعد المحاولة بعد دقائق."
        });
      }
      return reply({
        status: "pending",
        message: "العملية مُستلمة وبانتظار ظهورها على الشبكة. سنتحقق منها تلقائياً."
      });
    }
    if (relay.state === "pending") {
      if (req1.status === "pending") {
        const { error: attachErr } = await admin.rpc("wallet_attach_matched_deposit", {
          p_request_id: requestId,
          p_transaction_hash: txId
        });
        if (attachErr) {
          console.error("attach failed", attachErr.message);
          return attachFailureReply(attachErr.message, requestAgeMs);
        }
      }
      return reply({
        status: "pending",
        message: "العملية بانتظار التأكيد على الشبكة. تحقق مجدداً بعد قليل."
      });
    }
    if (relay.state !== "completed") {
      return reply({
        status: "not_verified",
        message: "تعذّر تأكيد العملية. تواصل مع الدعم مع رقم الطلب."
      });
    }
    // completed: the transaction must match this TXID and the exact requested amount.
    const received = Number(relay.amount);
    const requested = Number(req1.requested_amount);
    if (normTx(relay.txId) !== txId) {
      return reply({
        status: "not_verified",
        message: "بيانات العملية المُعادة لا تطابق رقم العملية المُرسل."
      });
    }
    if (!Number.isFinite(received) || round8(received) !== round8(requested)) {
      return reply({
        status: "not_verified",
        message: `المبلغ المستلم لا يطابق المبلغ المطلوب (${requested} USDT). يحتاج الطلب مراجعة من الدعم.`
      });
    }
    // Attach first if the request is still pending (wallet_apply_verified_deposit only credits submitted requests).
    if (req1.status === "pending") {
      const { error: attachErr } = await admin.rpc("wallet_attach_matched_deposit", {
        p_request_id: requestId,
        p_transaction_hash: txId
      });
      if (attachErr) {
        console.error("attach failed", attachErr.message);
        return attachFailureReply(attachErr.message, requestAgeMs);
      }
    }
    // Credit: the database deducts the deposit fee, checks the hash, and refuses duplicates.
    const { data: credited, error: creditErr } = await admin.rpc("wallet_apply_verified_deposit", {
      p_request_id: requestId,
      p_transaction_hash: txId,
      p_verified_amount: received,
      p_binance_deposit_id: `relay:${txId}`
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
      }, 200);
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
    console.error("verify-usdt-deposit error", error);
    return reply({
      error: "internal_error",
      message: "تعذّر التحقق مؤقتاً، يرجى المحاولة لاحقاً."
    }, 500);
  }
});

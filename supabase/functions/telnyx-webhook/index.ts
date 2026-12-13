import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { importPKCS8, SignJWT } from "npm:jose@5.9.6";
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "content-type,telnyx-signature-ed25519,telnyx-timestamp,x-telnyx-signature-ed25519,x-telnyx-timestamp",
  "Access-Control-Allow-Methods": "POST,OPTIONS"
};
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...cors,
      "Content-Type": "application/json"
    }
  });
const PUBLIC_KEY = Deno.env.get("TELNYX_PUBLIC_KEY") ?? "";
const WEBHOOK_TOKEN = Deno.env.get("TELNYX_WEBHOOK_TOKEN") ?? "";
const SUPABASE_URL = Deno.env.get("SUPABASE_URL");
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
const SERVICE_ACCOUNT_JSON = Deno.env.get("FCM_SERVICE_ACCOUNT_JSON") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELNYX_CONNECTION_ID = (Deno.env.get("TELNYX_CONNECTION_ID") ?? "").trim() || "3102896174525318654";
const dbHeaders = {
  apikey: SERVICE_KEY,
  Authorization: `Bearer ${SERVICE_KEY}`,
  "Content-Type": "application/json"
};
async function db(method, path, body, prefer = "return=representation") {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/${path}`, {
    method,
    headers: {
      ...dbHeaders,
      Prefer: prefer
    },
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch  {
    data = null;
  }
  return {
    ok: res.ok,
    status: res.status,
    data
  };
}
function b64(s) {
  return Uint8Array.from(atob(s), (c)=>c.charCodeAt(0));
}
async function verifySignature(pub, sig, ts, body) {
  const key = await crypto.subtle.importKey("raw", b64(pub), {
    name: "Ed25519"
  }, false, [
    "verify"
  ]);
  return crypto.subtle.verify({
    name: "Ed25519"
  }, key, b64(sig), new TextEncoder().encode(`${ts}|${body}`));
}
function safeEqual(a, b) {
  const ea = new TextEncoder().encode(a);
  const eb = new TextEncoder().encode(b);
  if (ea.length !== eb.length) return false;
  let diff = 0;
  for(let i = 0; i < ea.length; i++)diff |= ea[i] ^ eb[i];
  return diff === 0;
}
async function authorize(req, body) {
  const sig = req.headers.get("telnyx-signature-ed25519") ?? req.headers.get("x-telnyx-signature-ed25519");
  const ts = req.headers.get("telnyx-timestamp") ?? req.headers.get("x-telnyx-timestamp");
  const hasAnySignatureHeader = Boolean(sig || ts);
  // Prefer Telnyx's native signature when signature headers are supplied.
  // A bad/partial signature never falls back to token authentication.
  if (PUBLIC_KEY && hasAnySignatureHeader) {
    if (!sig || !ts) {
      console.warn("telnyx webhook auth rejected", {
        reason: "invalid_signature_missing_header_pair"
      });
      return {
        ok: false,
        status: 401,
        error: "invalid_signature"
      };
    }
    if (!/^\d+$/.test(ts)) {
      console.warn("telnyx webhook auth rejected", {
        reason: "invalid_signature_timestamp_format"
      });
      return {
        ok: false,
        status: 401,
        error: "invalid_signature"
      };
    }
    if (Math.abs(Date.now() / 1000 - Number(ts)) > 300) {
      console.warn("telnyx webhook auth rejected", {
        reason: "invalid_signature_stale_timestamp"
      });
      return {
        ok: false,
        status: 401,
        error: "invalid_signature"
      };
    }
    let valid = false;
    try {
      valid = await verifySignature(PUBLIC_KEY, sig, ts, body);
    } catch  {
      console.warn("telnyx webhook auth rejected", {
        reason: "invalid_signature_verification_error"
      });
      valid = false;
    }
    if (!valid) {
      console.warn("telnyx webhook auth rejected", {
        reason: "invalid_signature_verification_failed"
      });
      return {
        ok: false,
        status: 401,
        error: "invalid_signature"
      };
    }
    return {
      ok: true,
      mode: "signature"
    };
  }
  // Token authentication is also supported when Telnyx sends no signature
  // headers, including when TELNYX_PUBLIC_KEY is configured.
  if (!WEBHOOK_TOKEN || WEBHOOK_TOKEN.length < 32) {
    console.error("telnyx webhook auth unavailable", {
      reason: "webhook_token_not_configured_or_too_short"
    });
    return {
      ok: false,
      status: 500,
      error: "webhook_not_configured"
    };
  }
  // Preferred: a header (x-webhook-token, or Authorization: Bearer <token>). Not written to URL logs.
  // Temporary fallback: ?token= in the URL, kept only until the Telnyx webhook URL is switched over.
  const headerToken = req.headers.get("x-webhook-token")
    ?? (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  const queryToken = new URL(req.url).searchParams.get("token") ?? "";
  const provided = headerToken || queryToken;
  if (!headerToken && queryToken) {
    console.warn("telnyx webhook: token sent in URL (deprecated, migrate to header)");
  }
  if (!provided || !safeEqual(provided, WEBHOOK_TOKEN)) {
    console.warn("telnyx webhook auth rejected", {
      reason: "invalid_token"
    });
    return {
      ok: false,
      status: 401,
      error: "invalid_token"
    };
  }
  return {
    ok: true,
    mode: "token"
  };
}
function firstPhone(v) {
  if (typeof v === "string") return v;
  if (Array.isArray(v)) return firstPhone(v[0]);
  if (v && typeof v === "object" && typeof v.phone_number === "string") return v.phone_number;
  return undefined;
}
function callSeconds(p) {
  const direct = Number(p.duration_seconds);
  if (Number.isFinite(direct) && direct >= 0) return Math.floor(direct);
  const s = Date.parse(p.start_time ?? "");
  const e = Date.parse(p.end_time ?? "");
  if (Number.isFinite(s) && Number.isFinite(e) && e > s) return Math.floor((e - s) / 1000);
  return 0;
}
async function inboundGate(to) {
  const nr = await db("GET", `telnyx_numbers?phone_number=eq.${encodeURIComponent(to)}&select=status,expires_at,subscription_id&limit=1`);
  if (!nr.ok) return "error";
  const num = nr.data?.[0];
  if (!num) return "routable";
  if (String(num.status ?? "").toLowerCase() !== "active") return "blocked";
  if (num.expires_at && Date.parse(num.expires_at) <= Date.now()) return "blocked";
  if (num.subscription_id) {
    const sub = await db("GET", `subscriptions?id=eq.${encodeURIComponent(String(num.subscription_id))}&select=status,expiry_date&limit=1`);
    if (!sub.ok) return "error";
    const s = sub.data?.[0];
    if (s) {
      if (String(s.status ?? "").toLowerCase() !== "active") return "blocked";
      if (s.expiry_date && Date.parse(`${s.expiry_date}T23:59:59Z`) <= Date.now()) return "blocked";
    }
  }
  return "routable";
}
// ---- FCM (same method as five-sim-push: HTTP v1 with the service account) ----
let fcmCache = null;
async function fcmAccess() {
  if (fcmCache && fcmCache.exp > Date.now() + 60_000) return fcmCache;
  const account = JSON.parse(SERVICE_ACCOUNT_JSON);
  const key = await importPKCS8(String(account.private_key).replace(/\\n/g, "\n"), "RS256");
  const assertion = await new SignJWT({
    scope: "https://www.googleapis.com/auth/firebase.messaging"
  }).setProtectedHeader({
    alg: "RS256",
    typ: "JWT"
  }).setIssuer(account.client_email).setSubject(account.client_email).setAudience("https://oauth2.googleapis.com/token").setIssuedAt().setExpirationTime("1h").sign(key);
  const r = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded"
    },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion
    })
  });
  const payload = await r.json();
  if (!r.ok || !payload.access_token) throw new Error("fcm_oauth_failed");
  fcmCache = {
    token: payload.access_token,
    exp: Date.now() + 55 * 60_000,
    projectId: account.project_id
  };
  return fcmCache;
}
// Sends a data message to every registered device of the user. Never throws; returns counts.
async function pushSms(userId, sender, text, phone, subscriptionId) {
  if (!SERVICE_ACCOUNT_JSON) return {
    sent: 0,
    reason: "fcm_not_configured"
  };
  const tokensRes = await db("POST", "rpc/virtual_numbers_get_user_fcm_tokens", {
    p_user_id: userId
  });
  const tokens = (Array.isArray(tokensRes.data) ? tokensRes.data : []).map((r)=>typeof r === "string" ? r : r?.fcm_token ?? r?.token).filter((t)=>typeof t === "string" && t.length > 0);
  if (tokens.length === 0) return {
    sent: 0,
    reason: "no_devices"
  };
  let access;
  try {
    access = await fcmAccess();
  } catch (e) {
    console.error("fcm auth failed", String(e));
    return {
      sent: 0,
      reason: "fcm_auth_failed"
    };
  }
  // Body: sender number + message text. Truncated to keep the push small.
  const preview = text.length > 160 ? `${text.slice(0, 157)}...` : text;
  const title = "رسالة SMS جديدة";
  const body = `${sender}: ${preview}`;
  let sent = 0;
  for (const token of tokens){
    const r = await fetch(`https://fcm.googleapis.com/v1/projects/${access.projectId}/messages:send`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${access.token}`,
        "Content-Type": "application/json"
      },
      body: JSON.stringify({
        message: {
          token,
          data: {
            title,
            body,
            phone,
            sender,
            subscription_id: subscriptionId,
            type: "telnyx_sms"
          },
          android: {
            priority: "high"
          }
        }
      })
    });
    if (r.ok) sent++;
    else console.error("fcm send failed", r.status);
  }
  return {
    sent,
    reason: sent === tokens.length ? "ok" : "partial"
  };
}
const TELNYX_BASE = "https://api.telnyx.com/v2";
const SIP_DOMAIN = "sip.telnyx.com";

async function telnyxCall(method: string, path: string, body?: unknown) {
  const res = await fetch(`${TELNYX_BASE}${path}`, {
    method,
    headers: { Authorization: `Bearer ${TELNYX_API_KEY}`, "Content-Type": "application/json", Accept: "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(10000)
  });
  let data: any = null;
  try { data = await res.json(); } catch { data = null; }
  return { ok: res.ok, status: res.status, data };
}

// The SIP username is the one Telnyx generated for the credential bound to this number.
async function sipUsernameFor(phone: string): Promise<{ username?: string; reason?: string }> {
  const nr = await db("GET", `telnyx_numbers?phone_number=eq.${encodeURIComponent(phone)}&select=sip_credential_id&limit=1`);
  const credId = nr.data?.[0]?.sip_credential_id;
  if (!credId) return { reason: "no_sip_credential" };
  const c = await telnyxCall("GET", `/telephony_credentials/${encodeURIComponent(String(credId))}`);
  const username = c.data?.data?.sip_username;
  if (!c.ok || typeof username !== "string" || !username) return { reason: "credential_lookup_failed" };
  return { username };
}

// Runs after the webhook has already returned 200, so Telnyx does not retry it.
// Answers the call, then transfers it to the user's SIP credential. The app wakes from the
// FCM push and registers on SIP; the transfer is retried until it succeeds or the deadline passes.
async function routeIncomingCall(callControlId: string, username: string) {
  const id = encodeURIComponent(callControlId);
  const answer = await telnyxCall("POST", `/calls/${id}/actions/answer`, {});
  if (!answer.ok) {
    console.error("inbound answer failed", answer.status);
    return;
  }
  const deadline = Date.now() + 25_000;
  while (Date.now() < deadline) {
    const t = await telnyxCall("POST", `/calls/${id}/actions/transfer`, {
      to: `sip:${username}@${SIP_DOMAIN}`,
      timeout_secs: 30
    });
    if (t.ok) return;
    await new Promise((r) => setTimeout(r, 2000));
  }
  console.warn("inbound transfer gave up, hanging up", callControlId);
  await telnyxCall("POST", `/calls/${id}/actions/hangup`, {});
}

async function rejectIncomingCall(callControlId: string) {
  await telnyxCall("POST", `/calls/${encodeURIComponent(callControlId)}/actions/reject`, { cause: "CALL_REJECTED" });
}

function inBackground(task: Promise<unknown>) {
  task.catch((e) => console.error("background call routing error", String(e)));
  // deno-lint-ignore no-explicit-any
  const er = (globalThis as any).EdgeRuntime;
  if (er && typeof er.waitUntil === "function") er.waitUntil(task);
}

Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: cors
  });
  if (req.method !== "POST") return json(405, {
    error: "method_not_allowed"
  });
  const body = await req.text();
  const auth = await authorize(req, body);
  if (!auth.ok) return json(auth.status, {
    error: auth.error
  });
  let obj;
  try {
    obj = JSON.parse(body);
  } catch  {
    return json(400, {
      error: "invalid_json"
    });
  }
  const event = obj.data ?? obj;
  const eventId = event.id ?? obj.id;
  const eventType = event.event_type ?? obj.event_type ?? "unknown";
  if (!eventId) return json(400, {
    error: "missing_event_id"
  });
  const ins = await db("POST", "telnyx_webhook_events", {
    event_id: eventId,
    event_type: eventType,
    payload: obj
  }, "return=minimal");
  if (ins.status === 409) {
    const prev = await db("GET", `telnyx_webhook_events?event_id=eq.${encodeURIComponent(eventId)}&select=processed`);
    // Call events are never re-routed: a retry of a call that is already being routed is ignored.
    if (prev.data?.[0]?.processed || String(eventType).startsWith("call.")) return json(200, {
      received: true,
      duplicate: true
    });
  } else if (!ins.ok) {
    return json(500, {
      error: "event_persistence_failed"
    });
  }
  let push = null;
  let inbound = null;
  if ([
    "number_order.complete",
    "number_order.failed",
    "number.order.status.update"
  ].includes(eventType)) {
    const payload = event.payload ?? event;
    const orderId = String(payload?.id ?? payload?.order_id ?? payload?.number_order_id ?? "");
    if (!orderId) return json(400, {
      error: "number_order_event_missing_order_id"
    });
    const purchases = await db("GET", `telnyx_purchases?telnyx_order_id=eq.${encodeURIComponent(orderId)}&select=id,user_id,amount,idempotency_key,phone_number,telnyx_number_id,telnyx_order_id,state&limit=1`);
    if (!purchases.ok) return json(500, {
      error: "purchase_lookup_failed"
    });
    const purchase = purchases.data?.[0] ?? null;
    const eventFailed = eventType === "number_order.failed" || [
      "failed",
      "failure",
      "cancelled",
      "canceled"
    ].includes(String(payload?.status ?? "").toLowerCase());
    const eventComplete = eventType === "number_order.complete" || String(payload?.status ?? "").toLowerCase() === "success";
    const providerCostRaw = Number(payload?.phone_numbers?.[0]?.cost_information?.monthly_cost ?? payload?.phone_numbers?.[0]?.cost_information?.upfront_cost ?? payload?.cost_information?.monthly_cost ?? payload?.cost_information?.upfront_cost);
    const providerCost = Number.isFinite(providerCostRaw) && providerCostRaw > 0 ? providerCostRaw : null;
    const auditRows = await db("GET", `telnyx_order_audit?telnyx_order_id=eq.${encodeURIComponent(orderId)}&select=id&order=created_at.desc&limit=1`);
    if (!auditRows.ok) return json(500, {
      error: "audit_lookup_failed"
    });
    const auditId = auditRows.data?.[0]?.id;
    const auditPatch = {
      purchase_id: purchase?.id ?? undefined,
      user_id: purchase?.user_id ?? undefined,
      telnyx_order_id: orderId,
      phone_number: purchase?.phone_number ?? firstPhone(payload?.phone_numbers),
      provider_cost: providerCost,
      status: eventFailed ? "failed" : eventComplete ? "completed" : "pending",
      event_type: eventType,
      response_json: obj,
      error_detail: eventFailed ? String(payload?.failure_reason ?? payload?.detail ?? "Telnyx order failed").slice(0, 1000) : null,
      updated_at: new Date().toISOString()
    };
    if (auditId) {
      const saved = await db("PATCH", `telnyx_order_audit?id=eq.${encodeURIComponent(auditId)}`, auditPatch, "return=minimal");
      if (!saved.ok) return json(500, {
        error: "audit_update_failed"
      });
    } else {
      const saved = await db("POST", "telnyx_order_audit", {
        ...auditPatch,
        idempotency_key: purchase?.idempotency_key ?? null,
        amount_reserved: purchase?.amount ?? null
      }, "return=minimal");
      if (!saved.ok) return json(500, {
        error: "audit_insert_failed"
      });
    }
    if (eventFailed) {
      if (purchase && [
        "processing",
        "uncertain"
      ].includes(String(purchase.state))) {
        const refunded = await db("POST", "rpc/service_telnyx_refund_purchase", {
          p_purchase: purchase.id,
          p_reason: `telnyx_webhook_failed:${String(payload?.failure_reason ?? payload?.detail ?? "provider_failed").slice(0, 220)}`
        });
        if (!refunded.ok || refunded.data !== true) return json(500, {
          error: "provider_failed_refund_pending",
          purchase_id: purchase.id
        });
      }
    } else if (eventComplete && purchase && purchase.state !== "succeeded") {
      if (!TELNYX_API_KEY) return json(503, {
        error: "telnyx_api_not_configured"
      });
      let providerResponse;
      try {
        providerResponse = await fetch(`https://api.telnyx.com/v2/number_orders/${encodeURIComponent(orderId)}`, {
          method: "GET",
          headers: {
            Authorization: `Bearer ${TELNYX_API_KEY}`,
            Accept: "application/json"
          },
          signal: AbortSignal.timeout(10000)
        });
      } catch (e) {
        console.error("webhook provider verification network failure", orderId, String(e));
        return json(503, {
          error: "provider_verification_unavailable"
        });
      }
      const providerText = await providerResponse.text();
      let providerBody = null;
      try {
        providerBody = providerText ? JSON.parse(providerText) : null;
      } catch  {}
      if (!providerResponse.ok) return json(503, {
        error: "provider_verification_failed",
        http_status: providerResponse.status
      });
      const providerOrder = providerBody?.data ?? {};
      if (String(providerOrder.status ?? "").toLowerCase() !== "success") return json(503, {
        error: "provider_order_not_yet_successful",
        provider_status: providerOrder.status ?? null
      });
      const number = providerOrder?.phone_numbers?.[0];
      if (!number?.id || !number?.phone_number) return json(503, {
        error: "provider_order_missing_number"
      });
      const actualRaw = Number(number?.cost_information?.monthly_cost ?? number?.cost_information?.upfront_cost ?? providerOrder?.cost_information?.monthly_cost ?? providerOrder?.cost_information?.upfront_cost);
      const actualCost = Number.isFinite(actualRaw) && actualRaw > 0 ? actualRaw : null;
      const verifiedPatch = {
        status: "completed",
        telnyx_order_id: orderId,
        phone_number: String(number.phone_number),
        provider_cost: actualCost,
        response_json: providerBody,
        http_status: providerResponse.status,
        updated_at: new Date().toISOString()
      };
      if (auditId) {
        const updated = await db("PATCH", `telnyx_order_audit?id=eq.${encodeURIComponent(auditId)}`, verifiedPatch, "return=minimal");
        if (!updated.ok) return json(500, {
          error: "audit_provider_verification_update_failed"
        });
      }
      const country = String(number.phone_number).startsWith("+44") ? "GB" : String(number.phone_number).startsWith("+61") ? "AU" : String(number.phone_number).startsWith("+41") ? "CH" : String(number.phone_number).startsWith("+1") ? "US" : null;
      const completed = await db("POST", "rpc/complete_telnyx_purchase", {
        p_purchase: purchase.id,
        p_telnyx_number_id: String(number.id),
        p_phone_number: String(number.phone_number),
        p_telnyx_order_id: orderId,
        p_connection_id: TELNYX_CONNECTION_ID || null,
        p_country_code: country
      });
      if (!completed.ok || !completed.data?.ok) return json(500, {
        error: "atomic_purchase_completion_failed"
      });
      console.log("number order recovered by webhook", orderId, purchase.id, number.phone_number);
    }
  }
  if (eventType === "message.received") {
    const payload = event.payload ?? event;
    const to = firstPhone(payload.to);
    const from = String(firstPhone(payload.from) ?? "Telnyx");
    const text = String(payload.text ?? payload.body ?? "");
    if (to) {
      const gate = await inboundGate(to);
      if (gate === "error") return json(500, {
        error: "inbound_gate_failed"
      });
      if (gate === "blocked") {
        // Expired/cancelled number: not delivered, no notification, no push. Event is still marked processed below.
        inbound = "blocked_inactive_number";
        console.log("inbound SMS not routed: number inactive or expired", to);
      } else {
        const proc = await db("POST", "rpc/process_telnyx_inbound_sms", {
          p_event_id: eventId,
          p_to_number: to,
          p_from_number: from,
          p_message_text: text
        });
        if (!proc.ok) return json(500, {
          error: "sms_processing_failed"
        });
        if (proc.data?.routed && proc.data?.inserted && proc.data?.user_id && proc.data?.subscription_id) {
          inbound = "routed";
          const notif = await db("POST", "rpc/service_notify_user", {
            p_user: proc.data.user_id,
            p_type: "sms",
            p_title: "رسالة SMS جديدة",
            p_body: `وصلت رسالة جديدة إلى رقمك ${to.startsWith("+") ? "\u200E" + to : to}`,
            p_payload: {
              subscription_id: proc.data.subscription_id,
              source: "telnyx"
            }
          });
          if (!notif.ok) console.error("notify failed for event", eventId);
          try {
            push = await pushSms(proc.data.user_id, from, text, to, String(proc.data.subscription_id));
          } catch (e) {
            console.error("push error", String(e));
            push = {
              sent: 0,
              reason: "push_error"
            };
          }
        }
      }
    }
  }
  if (eventType === "call.initiated") {
    const payload = event.payload ?? event;
    if (String(payload.direction ?? "").toLowerCase() === "incoming") {
      const to = firstPhone(payload.to) ?? "";
      const from = firstPhone(payload.from) ?? "";
      const callId = String(payload.call_control_id ?? "");
      const nr = await db("GET", `telnyx_numbers?phone_number=eq.${encodeURIComponent(to)}&select=user_id&limit=1`);
      const userId = nr.data?.[0]?.user_id;
      if (userId && callId && (await inboundGate(to)) === "routable") {
        const cfg = await db("GET", "telnyx_config?id=eq.true&select=voice_rate_per_min");
        const rate = Number(cfg.data?.[0]?.voice_rate_per_min ?? 0.05);
        const w = await db("GET", `wallets?user_id=eq.${userId}&select=balance`);
        const balance = Number(w.data?.[0]?.balance ?? 0);
        if (Number.isFinite(rate) && rate > 0 && balance >= rate) {
          const sip = await sipUsernameFor(to);
          if (!sip.username) {
            inbound = `blocked_${sip.reason}`;
            inBackground(rejectIncomingCall(callId));
          } else {
            try {
              push = await pushIncomingCall(userId, from, to, callId);
            } catch (e) {
              console.error("call push error", String(e));
              push = { sent: 0, reason: "push_error" };
            }
            if (push.sent > 0) {
              inbound = "routing_to_sip";
              inBackground(routeIncomingCall(callId, sip.username));
            } else {
              // No device to ring: reject now instead of letting the caller wait.
              inbound = `blocked_${push.reason}`;
              inBackground(rejectIncomingCall(callId));
            }
          }
        } else {
          inbound = "blocked_insufficient_balance";
          inBackground(rejectIncomingCall(callId));
        }
      } else {
        inbound = "blocked_or_unknown_number";
        if (callId) inBackground(rejectIncomingCall(callId));
      }
    }
  }
  if (eventType === "call.hangup") {
    const payload = event.payload ?? event;
    const from = firstPhone(payload.from);
    const to = firstPhone(payload.to) ?? "";
    const callId = payload.call_control_id;
    const seconds = callSeconds(payload);
    if (from && callId) {
      const ch = await db("POST", "rpc/charge_telnyx_voice_call", {
        p_call_control_id: callId,
        p_from_number: from,
        p_to_number: to,
        p_duration_seconds: seconds
      });
      if (!ch.ok) {
        const msg = String(ch.data?.message ?? "");
        if (msg.includes("number not found")) {
          console.error("voice charge skipped: unknown caller", from, callId);
        } else {
          return json(500, {
            error: "voice_charge_failed"
          });
        }
      }
    }
  }
  const marked = await db("PATCH", `telnyx_webhook_events?event_id=eq.${encodeURIComponent(eventId)}`, {
    processed: true,
    processed_at: new Date().toISOString()
  }, "return=minimal");
  if (!marked.ok) return json(500, {
    error: "event_mark_processed_failed"
  });
  return json(200, {
    received: true,
    auth_mode: auth.mode,
    inbound,
    push
  });
});


async function pushIncomingCall(userId: string, from: string, to: string, callId: string) {
  if (!SERVICE_ACCOUNT_JSON) return { sent: 0, reason: "fcm_not_configured" };
  const tokensRes = await db("POST", "rpc/virtual_numbers_get_user_fcm_tokens", { p_user_id: userId });
  const tokens = (Array.isArray(tokensRes.data) ? tokensRes.data : [])
    .map((r: any) => typeof r === "string" ? r : r?.fcm_token ?? r?.token)
    .filter((t: any) => typeof t === "string" && t.length > 0);
  if (tokens.length === 0) return { sent: 0, reason: "no_devices" };
  let access;
  try { access = await fcmAccess(); } catch { return { sent: 0, reason: "fcm_auth_failed" }; }
  let sent = 0;
  for (const token of tokens) {
    const r = await fetch(`https://fcm.googleapis.com/v1/projects/${access.projectId}/messages:send`, {
      method: "POST",
      headers: { Authorization: `Bearer ${access.token}`, "Content-Type": "application/json" },
      body: JSON.stringify({ message: { token,
        data: { type: "incoming_call", from: String(from ?? ""), phone: String(to ?? ""), call_id: String(callId ?? "") },
        android: { priority: "high", ttl: "30s" } } })
    });
    if (r.ok) sent++; else console.error("fcm call push failed", r.status);
  }
  return { sent, reason: sent === tokens.length ? "ok" : "partial" };
}

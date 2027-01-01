// deno-lint-ignore-file no-explicit-any
// Shared helpers for the Bitcall business-service edge functions.
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.45.4";
const BITCALL_BASE = Deno.env.get("BITCALL_API_BASE") ?? "https://api.bitcall.io";
export const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-sync-secret",
  "Access-Control-Allow-Methods": "POST, OPTIONS"
};
export function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...CORS,
      "Content-Type": "application/json"
    }
  });
}
/** Bitcall answered with a definite refusal (4xx). */ export class BitcallDefiniteError extends Error {
  httpStatus;
  code;
  fields;
  constructor(httpStatus, code, fields = [], message){
    super(message ?? code);
    this.httpStatus = httpStatus;
    this.code = code;
    this.fields = fields;
  }
  describe() {
    const f = this.fields.length ? ` fields=${this.fields.join(",")}` : "";
    return `HTTP ${this.httpStatus} ${this.code}${f}: ${this.message}`;
  }
}
/** Timeout, network drop or 5xx: outcome unknown. */ export class BitcallUnknownOutcomeError extends Error {
}
export async function bitcallRequest(method, path, opts = {}) {
  const keyId = Deno.env.get("BITCALL_KEY_ID");
  const secret = Deno.env.get("BITCALL_API_SECRET");
  if (!keyId || !secret) {
    throw new BitcallDefiniteError(500, "CONFIG_MISSING", [], "BITCALL_KEY_ID / BITCALL_API_SECRET not set");
  }
  let url = BITCALL_BASE + path;
  if (opts.query) {
    const qs = new URLSearchParams(Object.entries(opts.query).filter(([, v])=>v !== undefined && v !== null && v !== "").map(([k, v])=>[
        k,
        String(v)
      ]));
    const s = qs.toString();
    if (s) url += "?" + s;
  }
  const headers = {
    "x-key-id": keyId,
    "x-api-secret": secret
  };
  if (opts.body !== undefined) headers["Content-Type"] = "application/json";
  const ctrl = new AbortController();
  const timer = setTimeout(()=>ctrl.abort(), opts.timeoutMs ?? 20_000);
  let res;
  try {
    res = await fetch(url, {
      method,
      headers,
      body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
      signal: ctrl.signal
    });
  } catch (e) {
    throw new BitcallUnknownOutcomeError(String(e));
  } finally{
    clearTimeout(timer);
  }
  const text = await res.text();
  let parsed = {};
  try {
    parsed = text ? JSON.parse(text) : {};
  } catch  {
    parsed = {};
  }
  if (res.ok) return parsed?.data ?? parsed;
  const err = parsed?.error ?? {};
  const code = String(err.code ?? `HTTP_${res.status}`);
  const fields = Array.isArray(err.fields) ? err.fields.map((x)=>String(x?.path ?? x?.field ?? x)) : [];
  if (res.status >= 500) {
    throw new BitcallUnknownOutcomeError(`HTTP ${res.status} ${code}`);
  }
  throw new BitcallDefiniteError(res.status, code, fields, String(err.message ?? ""));
}
export function adminClient() {
  return createClient(Deno.env.get("SUPABASE_URL"), Deno.env.get("SUPABASE_SERVICE_ROLE_KEY"), {
    auth: {
      persistSession: false
    }
  });
}
/** Sends an admin alert (Telegram via log_service_error). Never throws. */ export async function alertAdmin(admin, title, detail, userId) {
  try {
    await admin.rpc("log_service_error", {
      p_category: "BITCALL",
      p_title: title,
      p_detail: detail.slice(0, 900),
      p_user_id: userId ?? null
    });
  } catch (e) {
    console.error("alertAdmin failed", String(e?.message ?? e));
  }
}
/**
 * Refunds a Bitcall order through bitcall_refund_order (idempotent) and checks the result.
 * A failure is logged and alerted for manual review. Never throws. Returns true only when confirmed.
 */ export async function refundOrLog(admin, orderId, reason, service, userId) {
  let detail = "";
  try {
    const { data, error } = await admin.rpc("bitcall_refund_order", {
      p_order_id: orderId,
      p_reason: reason
    });
    if (!error && data === true) return true;
    detail = error ? `rpc error: ${error.message}` : `rpc returned ${JSON.stringify(data)}`;
  } catch (e) {
    detail = `exception: ${String(e?.message ?? e)}`;
  }
  console.error("bitcall refund failed", service, orderId, detail);
  try {
    await admin.from("app_error_logs").insert({
      user_id: userId ?? null,
      category: "BITCALL_REFUND",
      error_title: `تعذّر استرداد طلب ${service === "esim" ? "eSIM" : "HLR"} (مراجعة يدوية)`,
      error_detail: `order ${orderId} reason ${reason}: ${detail}`.slice(0, 900)
    });
  } catch (e) {
    console.error("app_error_logs insert failed", String(e?.message ?? e));
  }
  return false;
}

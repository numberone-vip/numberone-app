// deno-lint-ignore-file no-explicit-any
// Shared helpers for the Bitcall business-service edge functions.
// Auth per https://docs.bitcall.io/docs/authentication: two headers, x-key-id and x-api-secret.
// Secrets live only in Supabase secrets and never reach the Android app.
import { createClient, SupabaseClient } from "https://esm.sh/@supabase/supabase-js@2.45.4";

const BITCALL_BASE = Deno.env.get("BITCALL_API_BASE") ?? "https://api.bitcall.io";

export const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS, "Content-Type": "application/json" },
  });
}

/** Bitcall answered with a definite refusal (4xx). Nothing was bought, so a refund is safe. */
export class BitcallDefiniteError extends Error {
  constructor(
    public readonly httpStatus: number,
    public readonly code: string,
    public readonly fields: string[] = [],
    message?: string,
  ) {
    super(message ?? code);
  }

  describe(): string {
    const f = this.fields.length ? ` fields=${this.fields.join(",")}` : "";
    return `HTTP ${this.httpStatus} ${this.code}${f}: ${this.message}`;
  }
}

/** Timeout, network drop or 5xx: outcome unknown. Never resend, never refund blindly. */
export class BitcallUnknownOutcomeError extends Error {}

export async function bitcallRequest<T = any>(
  method: "GET" | "POST",
  path: string,
  opts: { body?: unknown; query?: Record<string, string | number>; timeoutMs?: number } = {},
): Promise<T> {
  const keyId = Deno.env.get("BITCALL_KEY_ID");
  const secret = Deno.env.get("BITCALL_API_SECRET");
  if (!keyId || !secret) {
    throw new BitcallDefiniteError(500, "CONFIG_MISSING", [], "BITCALL_KEY_ID / BITCALL_API_SECRET not set");
  }

  let url = BITCALL_BASE + path;
  if (opts.query) {
    const qs = new URLSearchParams(
      Object.entries(opts.query)
        .filter(([, v]) => v !== undefined && v !== null && v !== "")
        .map(([k, v]) => [k, String(v)]),
    );
    const s = qs.toString();
    if (s) url += "?" + s;
  }

  const headers: Record<string, string> = { "x-key-id": keyId, "x-api-secret": secret };
  if (opts.body !== undefined) headers["Content-Type"] = "application/json";

  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), opts.timeoutMs ?? 20_000);
  let res: Response;
  try {
    res = await fetch(url, {
      method,
      headers,
      body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
      signal: ctrl.signal,
    });
  } catch (e) {
    throw new BitcallUnknownOutcomeError(String(e));
  } finally {
    clearTimeout(timer);
  }

  const text = await res.text();
  let parsed: any = {};
  try {
    parsed = text ? JSON.parse(text) : {};
  } catch {
    parsed = {};
  }

  if (res.ok) return (parsed?.data ?? parsed) as T;

  const err = parsed?.error ?? {};
  const code = String(err.code ?? `HTTP_${res.status}`);
  const fields: string[] = Array.isArray(err.fields)
    ? err.fields.map((x: any) => String(x?.path ?? x?.field ?? x))
    : [];
  if (res.status >= 500) {
    throw new BitcallUnknownOutcomeError(`HTTP ${res.status} ${code}`);
  }
  throw new BitcallDefiniteError(res.status, code, fields, String(err.message ?? ""));
}

export function adminClient(): SupabaseClient {
  return createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, {
    auth: { persistSession: false },
  });
}

export async function requireUser(req: Request, admin: SupabaseClient): Promise<string | null> {
  const token = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token) return null;
  const { data, error } = await admin.auth.getUser(token);
  if (error || !data.user) return null;
  return data.user.id;
}

export const num = (v: unknown): number => {
  const n = Number(v);
  return Number.isFinite(n) ? n : 0;
};

export function money(v: any): { amount: number; currency: string } | null {
  if (v && typeof v === "object" && "amount" in v) {
    return { amount: Number(v.amount), currency: String(v.currency ?? "").toUpperCase() };
  }
  if (typeof v === "number") return { amount: v, currency: "" };
  return null;
}

export async function listAll(path: string, query: Record<string, string | number>, maxPages = 10): Promise<any[]> {
  const out: any[] = [];
  for (let page = 1; page <= maxPages; page++) {
    const items = await bitcallRequest<any[]>("GET", path, { query: { ...query, page, pageSize: 200 } });
    const arr = Array.isArray(items) ? items : [];
    out.push(...arr);
    if (arr.length < 200) break;
  }
  return out;
}

/**
 * Refunds a Bitcall order through bitcall_refund_order and checks the result.
 * Any failure (RPC error, false result, exception) is written to app_error_logs for admin review.
 * Never throws. Returns true only when the refund RPC confirmed it.
 */
export async function refundOrLog(
  admin: SupabaseClient, orderId: string, reason: string, service: "esim" | "hlr", userId?: string,
): Promise<boolean> {
  let detail = "";
  try {
    const { data, error } = await admin.rpc("bitcall_refund_order", { p_order_id: orderId, p_reason: reason });
    if (!error && data === true) return true;
    detail = error ? `rpc error: ${error.message}` : `rpc returned ${JSON.stringify(data)}`;
  } catch (e) {
    detail = `exception: ${String((e as any)?.message ?? e)}`;
  }
  console.error("bitcall refund failed", service, orderId, detail);
  try {
    await admin.from("app_error_logs").insert({
      user_id: userId ?? null,
      category: "BITCALL_REFUND",
      error_title: `تعذّر استرداد طلب ${service === "esim" ? "eSIM" : "HLR"} (مراجعة يدوية)`,
      error_detail: `order ${orderId} reason ${reason}: ${detail}`.slice(0, 900),
    });
  } catch (e) {
    console.error("app_error_logs insert failed", String((e as any)?.message ?? e));
  }
  return false;
}

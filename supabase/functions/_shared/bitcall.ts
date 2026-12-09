// deno-lint-ignore-file no-explicit-any
// Shared helpers for the Bitcall business-service edge functions.
// Auth per https://docs.bitcall.io/docs/authentication: two headers, x-key-id and x-api-secret.
// Secrets live only in Supabase secrets and never reach the Android app.
import { createClient, SupabaseClient } from "https://esm.sh/@supabase/supabase-js@2.45.4";

// Gateway base URL from the Bitcall docs (curl and SDK examples use https://api.bitcall.io).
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

  /** Short, non-sensitive text that the app can display for debugging. */
  describe(): string {
    const f = this.fields.length ? ` fields=${this.fields.join(",")}` : "";
    return `HTTP ${this.httpStatus} ${this.code}${f}: ${this.message}`;
  }
}

/**
 * Timeout, network drop or 5xx: the purchase may or may not have happened.
 * Callers must NOT resend a purchase and must NOT refund blindly. Reconcile instead.
 */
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

  // Docs: every error is { error: { code, message, requestId, fields? } }.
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

/** Returns the caller's user id from the bearer token, or null when unauthenticated. */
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

/** Reads a Bitcall Money object { amount, currency }. Returns null when the shape is not a money object. */
export function money(v: any): { amount: number; currency: string } | null {
  if (v && typeof v === "object" && "amount" in v) {
    return { amount: Number(v.amount), currency: String(v.currency ?? "").toUpperCase() };
  }
  if (typeof v === "number") return { amount: v, currency: "" };
  return null;
}

/** Walks every page of a Bitcall list endpoint. Stops on a short page. */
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

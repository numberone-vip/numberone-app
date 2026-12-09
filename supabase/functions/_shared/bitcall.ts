// deno-lint-ignore-file no-explicit-any
// Shared helpers for the Bitcall business-service edge functions.
// Secrets (BITCALL_KEY_ID, BITCALL_API_SECRET) live only in Supabase secrets.
// They never reach the Android app.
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

/** Bitcall answered and refused: nothing was bought, so the wallet can be refunded safely. */
export class BitcallDefiniteError extends Error {
  constructor(public readonly httpStatus: number, public readonly code: string, message?: string) {
    super(message ?? code);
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
    throw new BitcallDefiniteError(500, "CONFIG_MISSING", "Bitcall credentials are not configured");
  }

  let url = BITCALL_BASE + path;
  if (opts.query) {
    const qs = new URLSearchParams(Object.entries(opts.query).map(([k, v]) => [k, String(v)]));
    url += "?" + qs.toString();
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

  if (res.status >= 500) throw new BitcallUnknownOutcomeError(`HTTP ${res.status}`);
  if (!res.ok) {
    throw new BitcallDefiniteError(res.status, parsed?.error?.code ?? `HTTP_${res.status}`, parsed?.error?.message);
  }
  return (parsed?.data ?? parsed) as T;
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

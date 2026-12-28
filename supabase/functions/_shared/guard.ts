import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

export function adminClient() {
  const url = Deno.env.get("SUPABASE_URL")!;
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  return createClient(url, key, { auth: { persistSession: false } });
}

export async function sha256Hex(input: string): Promise<string> {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(input));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

export function extractIp(req: Request): string {
  const xff = req.headers.get("x-forwarded-for") || "";
  return xff.split(",")[0].trim() || req.headers.get("x-real-ip") || "unknown";
}

export async function writeAuditLog(params: {
  userId: string;
  action: string;
  targetRef?: string | null;
  ip?: string;
  status: "allowed" | "blocked" | "error";
  metadata?: Record<string, unknown>;
}) {
  const db = adminClient();
  const ipHash = params.ip ? await sha256Hex(params.ip) : null;
  await db.from("audit_logs").insert({
    user_id: params.userId,
    action: params.action,
    target_ref: params.targetRef ?? null,
    ip_hash: ipHash,
    status: params.status,
    metadata: params.metadata ?? {},
  });
}

export async function enforceGuard(params: {
  req: Request;
  userId: string;
  action: string;
  controlKey: string;
  destinationE164?: string;
  limit: number;
  windowSeconds: number;
  blockSeconds?: number;
}): Promise<{ ok: true } | { ok: false; status: number; error: string }> {
  const db = adminClient();
  const ip = extractIp(params.req);

  const { data: hold } = await db
    .from("account_holds")
    .select("reason, held_until")
    .eq("user_id", params.userId)
    .maybeSingle();

  if (hold && (!hold.held_until || new Date(hold.held_until) > new Date())) {
    await writeAuditLog({
      userId: params.userId,
      action: params.action,
      targetRef: params.destinationE164 ?? null,
      ip,
      status: "blocked",
      metadata: { reason: "account_hold", detail: hold.reason },
    });
    return { ok: false, status: 403, error: "Account is temporarily suspended" };
  }

  const { data: ctrl } = await db
    .from("security_controls")
    .select("enabled, config")
    .eq("key", params.controlKey)
    .maybeSingle();

  if (ctrl && ctrl.enabled === false) {
    await writeAuditLog({
      userId: params.userId,
      action: params.action,
      targetRef: params.destinationE164 ?? null,
      ip,
      status: "blocked",
      metadata: { reason: "kill_switch", controlKey: params.controlKey },
    });
    return { ok: false, status: 503, error: "Service temporarily disabled" };
  }

  const blockedPrefixes: string[] = Array.isArray(ctrl?.config?.blocked_prefixes)
    ? ctrl.config.blocked_prefixes
    : [];
  if (params.destinationE164) {
    const clean = params.destinationE164.replace(/[^\d+]/g, "");
    if (blockedPrefixes.some((p) => clean.startsWith(p))) {
      await writeAuditLog({
        userId: params.userId,
        action: params.action,
        targetRef: clean,
        ip,
        status: "blocked",
        metadata: { reason: "blocked_prefix" },
      });
      return { ok: false, status: 403, error: "Destination prefix is blocked" };
    }
  }

  const bucketKey = `${params.action}:${params.userId}`;
  const { data: rl, error: rlErr } = await db.rpc("consume_rate_limit", {
    p_key: bucketKey,
    p_limit: params.limit,
    p_window_seconds: params.windowSeconds,
    p_block_seconds: params.blockSeconds ?? 900,
  });

  const row = Array.isArray(rl) ? rl[0] : rl;
  if (rlErr || !row?.allowed) {
    await writeAuditLog({
      userId: params.userId,
      action: params.action,
      targetRef: params.destinationE164 ?? null,
      ip,
      status: "blocked",
      metadata: { reason: "rate_limit", blocked_until: row?.blocked_until ?? null },
    });
    return { ok: false, status: 429, error: "Too many requests" };
  }

  await writeAuditLog({
    userId: params.userId,
    action: params.action,
    targetRef: params.destinationE164 ?? null,
    ip,
    status: "allowed",
    metadata: { remaining: row.remaining },
  });

  return { ok: true };
}

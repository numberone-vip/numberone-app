// DRAFT. NOT DEPLOYED. Service-role only. Stores SIP credentials for an owned number so the
// inbound SIP engine can read them through get_my_telnyx_sip_credentials.
// Does NOT touch telnyx-voice-token (outbound custom-number path).
// Required env: SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, TELNYX_API_KEY, TELNYX_CONNECTION_ID.
// Invoke with the service role key as the Bearer token: POST { "number_id": "<uuid>" }.

import "jsr:@supabase/functions-js/edge-runtime.d.ts";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELNYX_CONNECTION_ID = (Deno.env.get("TELNYX_CONNECTION_ID") ?? "").trim();
const TELNYX_BASE = "https://api.telnyx.com/v2";

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

const dbHeaders = { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}`, "Content-Type": "application/json" };

async function telnyx(method: "GET" | "POST", path: string, body?: unknown) {
  const res = await fetch(TELNYX_BASE + path, {
    method,
    headers: { Authorization: `Bearer ${TELNYX_API_KEY}`, "Content-Type": "application/json", Accept: "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(15000),
  });
  const text = await res.text();
  let data: any = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = null; }
  return { ok: res.ok, status: res.status, data };
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json(405, { error: "method_not_allowed" });
  if (!SUPABASE_URL || !SERVICE_KEY || !TELNYX_API_KEY) return json(503, { error: "not_configured" });
  const bearer = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (bearer !== SERVICE_KEY) return json(401, { error: "unauthorized" });

  let body: any = {};
  try { body = await req.json(); } catch { return json(400, { error: "invalid_json" }); }
  const numberId = String(body?.number_id ?? "");
  if (!/^[0-9a-f-]{36}$/i.test(numberId)) return json(400, { error: "invalid_number_id" });

  const rowRes = await fetch(
    `${SUPABASE_URL}/rest/v1/telnyx_numbers?id=eq.${numberId}&select=id,phone_number,sip_credential_id,status,voice_enabled`,
    { headers: dbHeaders },
  );
  const row = ((await rowRes.json()) as any[])?.[0];
  if (!row) return json(404, { error: "number_not_found" });
  if (row.status !== "active" || row.voice_enabled !== true) return json(409, { error: "number_not_active_voice" });

  // Reuse the credential already linked to the number. Create one only if none exists.
  let credentialId: string | null = row.sip_credential_id ?? null;
  if (!credentialId) {
    if (!TELNYX_CONNECTION_ID) return json(503, { error: "connection_not_configured" });
    const created = await telnyx("POST", "/telephony_credentials", {
      connection_id: TELNYX_CONNECTION_ID,
      name: `inbound-number-${row.id}`,
    });
    credentialId = created.data?.data?.id ? String(created.data.data.id) : null;
    if (!created.ok || !credentialId) return json(502, { error: "credential_create_failed", status: created.status });
  }

  const fetched = await telnyx("GET", `/telephony_credentials/${encodeURIComponent(credentialId)}`);
  if (!fetched.ok) return json(502, { error: "credential_retrieve_failed", status: fetched.status });
  const cred = fetched.data?.data ?? {};
  const username = typeof cred.sip_username === "string" ? cred.sip_username : "";
  const password = typeof cred.sip_password === "string" ? cred.sip_password : "";
  if (!username || password.length < 16) return json(502, { error: "sip_credentials_unavailable" });

  // Stored through the existing service function: the password goes to Vault, never to a plain column.
  const stored = await fetch(`${SUPABASE_URL}/rest/v1/rpc/service_store_telnyx_sip_credentials`, {
    method: "POST",
    headers: dbHeaders,
    body: JSON.stringify({
      p_number_id: row.id,
      p_sip_username: username,
      p_sip_password: password,
      p_sip_domain: "sip.telnyx.com",
      p_sip_credential_id: credentialId,
    }),
  });
  if (!stored.ok) return json(502, { error: "store_failed", status: stored.status });

  // Never return the password or log it.
  return json(200, { ok: true, number_id: row.id, sip_username: username });
});

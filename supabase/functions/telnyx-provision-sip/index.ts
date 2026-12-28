import "jsr:@supabase/functions-js/edge-runtime.d.ts";
const SUPABASE_URL = Deno.env.get("SUPABASE_URL");
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELNYX_CONNECTION_ID = (Deno.env.get("TELNYX_CONNECTION_ID") ?? "").trim();
const TELNYX_BASE = "https://api.telnyx.com/v2";
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
const dbHeaders = {
  apikey: SERVICE_KEY,
  Authorization: `Bearer ${SERVICE_KEY}`,
  "Content-Type": "application/json"
};
async function telnyx(method, path, body) {
  const res = await fetch(TELNYX_BASE + path, {
    method,
    headers: {
      Authorization: `Bearer ${TELNYX_API_KEY}`,
      "Content-Type": "application/json",
      Accept: "application/json"
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(15000)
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
// Provisions one number. Returns a result object; never throws and never returns the password.
async function provisionOne(row) {
  let credentialId = row.sip_credential_id ?? null;
  let createdHere = false;
  if (!credentialId) {
    if (!TELNYX_CONNECTION_ID) return {
      id: row.id,
      phone_number: row.phone_number,
      ok: false,
      error: "connection_not_configured"
    };
    const created = await telnyx("POST", "/telephony_credentials", {
      connection_id: TELNYX_CONNECTION_ID,
      name: `inbound-number-${row.id}`
    });
    credentialId = created.data?.data?.id ? String(created.data.data.id) : null;
    if (!created.ok || !credentialId) return {
      id: row.id,
      phone_number: row.phone_number,
      ok: false,
      error: "credential_create_failed",
      status: created.status
    };
    createdHere = true;
  }
  const fetched = await telnyx("GET", `/telephony_credentials/${encodeURIComponent(credentialId)}`);
  if (!fetched.ok) {
    if (createdHere) await telnyx("DELETE", `/telephony_credentials/${encodeURIComponent(credentialId)}`);
    return {
      id: row.id,
      phone_number: row.phone_number,
      ok: false,
      error: "credential_retrieve_failed",
      status: fetched.status
    };
  }
  const cred = fetched.data?.data ?? {};
  const username = typeof cred.sip_username === "string" ? cred.sip_username : "";
  const password = typeof cred.sip_password === "string" ? cred.sip_password : "";
  if (!username || password.length < 16) {
    if (createdHere) await telnyx("DELETE", `/telephony_credentials/${encodeURIComponent(credentialId)}`);
    return {
      id: row.id,
      phone_number: row.phone_number,
      ok: false,
      error: "sip_credentials_unavailable"
    };
  }
  const stored = await fetch(`${SUPABASE_URL}/rest/v1/rpc/service_store_telnyx_sip_credentials`, {
    method: "POST",
    headers: dbHeaders,
    body: JSON.stringify({
      p_number_id: row.id,
      p_sip_username: username,
      p_sip_password: password,
      p_sip_domain: "sip.telnyx.com",
      p_sip_credential_id: credentialId
    }),
    signal: AbortSignal.timeout(15000),
  });
  if (!stored.ok) {
    // The database refuses a second credential for a number that already has one. Remove the one this call created,
    // so nothing is left orphaned at Telnyx.
    if (createdHere) await telnyx("DELETE", `/telephony_credentials/${encodeURIComponent(credentialId)}`);
    return {
      id: row.id,
      phone_number: row.phone_number,
      ok: false,
      error: "store_failed",
      status: stored.status
    };
  }
  return {
    id: row.id,
    phone_number: row.phone_number,
    ok: true,
    sip_username: username
  };
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json(405, {
    error: "method_not_allowed"
  });
  if (!SUPABASE_URL || !SERVICE_KEY || !TELNYX_API_KEY) return json(503, {
    error: "not_configured"
  });
  const bearer = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (bearer !== SERVICE_KEY) return json(401, {
    error: "unauthorized"
  });
  let body = {};
  try {
    body = await req.json();
  } catch  {
    body = {};
  }
  const single = body?.number_id !== undefined && body?.number_id !== null && body?.number_id !== "";
  if (single) {
    const numberId = String(body.number_id);
    if (!UUID.test(numberId)) return json(400, {
      error: "invalid_number_id"
    });
    const rowRes = await fetch(`${SUPABASE_URL}/rest/v1/telnyx_numbers?id=eq.${numberId}&select=id,phone_number,sip_credential_id,status,voice_enabled`, {
      headers: dbHeaders,
      signal: AbortSignal.timeout(15000),
    });
    const row = (await rowRes.json())?.[0];
    if (!row) return json(404, {
      error: "number_not_found"
    });
    if (row.status !== "active" || row.voice_enabled !== true) return json(409, {
      error: "number_not_active_voice"
    });
    const r = await provisionOne(row);
    return json(r.ok ? 200 : 502, {
      ok: r.ok,
      number_id: row.id,
      sip_username: r.sip_username,
      error: r.error
    });
  }
  // Bulk mode (no number_id, or {"all": true}): every active voice number that has no SIP username yet.
  const listRes = await fetch(`${SUPABASE_URL}/rest/v1/telnyx_numbers?status=eq.active&voice_enabled=eq.true&sip_username=is.null&select=id,phone_number,sip_credential_id&order=created_at.asc&limit=200`, {
    headers: dbHeaders,
    signal: AbortSignal.timeout(15000),
  });
  if (!listRes.ok) return json(502, {
    error: "list_failed",
    status: listRes.status
  });
  const rows = await listRes.json() ?? [];
  // Sequential on purpose: keeps Telnyx rate limits safe and makes failures easy to read.
  const results = [];
  for (const row of rows){
    try {
      results.push(await provisionOne(row));
    } catch (e) {
      results.push({
        id: row.id,
        phone_number: row.phone_number,
        ok: false,
        error: "exception"
      });
      console.error("bulk provision exception", row.id, String(e instanceof Error ? e.message : e).slice(0, 200));
    }
  }
  const okCount = results.filter((r)=>r.ok).length;
  return json(200, {
    ok: okCount === results.length,
    processed: results.length,
    provisioned: okCount,
    failed: results.length - okCount,
    results
  });
});

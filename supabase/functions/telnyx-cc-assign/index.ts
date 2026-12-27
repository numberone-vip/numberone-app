import "jsr:@supabase/functions-js/edge-runtime.d.ts";
// One-press switch for the TEST number only. No inputs.
// 1) finds or creates the Call Control application (webhook = telnyx-webhook)
// 2) points +15642228694 at it
// 3) verifies; on ANY failure it restores the previous connection automatically.
// Outbound SIP credentials and the connection 3102896174525318654 are not modified.
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELNYX = "https://api.telnyx.com/v2";
const TEST_NUMBER = "+15642228694";
const TEST_TELNYX_NUMBER_ID = "3106150256656516365";
const APP_NAME = "inbound-call-control-webhook";
const WEBHOOK_URL = "https://rlxcsnposxvsyhwtmgbz.supabase.co/functions/v1/telnyx-webhook";
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
async function telnyx(method, path, body) {
  const r = await fetch(TELNYX + path, {
    method,
    headers: {
      Authorization: `Bearer ${TELNYX_API_KEY}`,
      "Content-Type": "application/json",
      Accept: "application/json"
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(15000)
  });
  const text = await r.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch  {
    data = null;
  }
  return {
    ok: r.ok,
    status: r.status,
    data
  };
}
async function readConnection() {
  const r = await telnyx("GET", `/phone_numbers/${TEST_TELNYX_NUMBER_ID}`);
  if (!r.ok) return null;
  return r.data?.data?.connection_id ? String(r.data.data.connection_id) : null;
}
async function getOrCreateApp() {
  const list = await telnyx("GET", "/call_control_applications?page[size]=100");
  if (!list.ok) throw new Error(`list_failed:${list.status}`);
  const found = (list.data?.data ?? []).find((a)=>a?.application_name === APP_NAME);
  if (found?.id) return String(found.id);
  const created = await telnyx("POST", "/call_control_applications", {
    application_name: APP_NAME,
    webhook_event_url: WEBHOOK_URL,
    webhook_api_version: "2",
    active: true
  });
  if (!created.ok || !created.data?.data?.id) throw new Error(`create_failed:${created.status}`);
  return String(created.data.data.id);
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json(405, {
    error: "method_not_allowed"
  });
  if (!SERVICE_KEY || !TELNYX_API_KEY) return json(503, {
    error: "not_configured"
  });
  const bearer = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (bearer !== SERVICE_KEY) return json(401, {
    error: "unauthorized"
  });
  const before = await readConnection();
  if (!before) return json(502, {
    error: "read_failed",
    note: "No change made."
  });
  let appId;
  try {
    appId = await getOrCreateApp();
  } catch (e) {
    return json(502, {
      error: "app_unavailable",
      detail: String(e instanceof Error ? e.message : e),
      previous_connection_id: before,
      changed: false
    });
  }
  if (before === appId) return json(200, {
    ok: true,
    changed: false,
    message: "already_on_call_control",
    application_id: appId
  });
  const patched = await telnyx("PATCH", `/phone_numbers/${TEST_TELNYX_NUMBER_ID}`, {
    connection_id: appId
  });
  const after = patched.ok ? await readConnection() : null;
  if (patched.ok && after === appId) {
    return json(200, {
      ok: true,
      changed: true,
      application_id: appId,
      previous_connection_id: before,
      current_connection_id: after
    });
  }
  // Automatic rollback: restore the previous connection, then verify.
  const rb = await telnyx("PATCH", `/phone_numbers/${TEST_TELNYX_NUMBER_ID}`, {
    connection_id: before
  });
  const restored = rb.ok ? await readConnection() : null;
  return json(502, {
    ok: false,
    changed: false,
    error: "assign_failed_rolled_back",
    patch_status: patched.status,
    detail: patched.data?.errors?.[0]?.detail ?? null,
    rolled_back: restored === before,
    current_connection_id: restored
  });
});

import "jsr:@supabase/functions-js/edge-runtime.d.ts";
// Admin helper. Creates (or reuses) a Telnyx Call Control Application that points to telnyx-webhook.
// It does NOT change any phone number or connection. Assigning a number is a separate, explicit action.
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const APP_NAME = "inbound-call-control-webhook";
const WEBHOOK_URL = "https://rlxcsnposxvsyhwtmgbz.supabase.co/functions/v1/telnyx-webhook";
const TELNYX = "https://api.telnyx.com/v2";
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
  // Reuse an existing app with the same name so repeated calls never create duplicates.
  const list = await telnyx("GET", "/call_control_applications?page[size]=100");
  if (!list.ok) return json(502, {
    error: "list_failed",
    status: list.status
  });
  const existing = (list.data?.data ?? []).find((a)=>a?.application_name === APP_NAME);
  if (existing) {
    return json(200, {
      ok: true,
      created: false,
      application_id: String(existing.id),
      webhook_event_url: existing.webhook_event_url
    });
  }
  const created = await telnyx("POST", "/call_control_applications", {
    application_name: APP_NAME,
    webhook_event_url: WEBHOOK_URL,
    webhook_api_version: "2",
    active: true
  });
  if (!created.ok) return json(502, {
    error: "create_failed",
    status: created.status,
    detail: created.data?.errors?.[0]?.detail ?? null
  });
  return json(200, {
    ok: true,
    created: true,
    application_id: String(created.data?.data?.id),
    webhook_event_url: WEBHOOK_URL
  });
});

import "jsr:@supabase/functions-js/edge-runtime.d.ts";
// Finds and removes Telnyx SIP credentials created by this app that no phone number points to anymore.
// Safety rules:
//   - dry_run is the default. Nothing is deleted unless the caller sends {"dry_run": false}.
//   - Only credentials on our connection, with our name prefixes, are candidates.
//   - Anything referenced by telnyx_numbers is never touched.
//   - Credentials younger than 24 hours are skipped (a number may be provisioning right now).
//   - At most 50 deletions per run. The listing must be complete, or nothing is deleted.
//   - Callers must send the service role key as a Bearer token (same rule as telnyx-provision-sip).
const SUPABASE_URL = Deno.env.get("SUPABASE_URL");
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const TELNYX_API_KEY = Deno.env.get("TELNYX_API_KEY") ?? "";
const TELNYX_CONNECTION_ID = (Deno.env.get("TELNYX_CONNECTION_ID") ?? "").trim();
const TELNYX_BASE = "https://api.telnyx.com/v2";
const NAME_PREFIXES = [
  "inbound-number-",
  "number-on-user-"
];
const MIN_AGE_MS = 24 * 60 * 60 * 1000;
const MAX_DELETE = 50;
const PAGE_SIZE = 100;
const MAX_PAGES = 50;
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
const dbHeaders = {
  apikey: SERVICE_KEY,
  Authorization: `Bearer ${SERVICE_KEY}`
};
async function telnyx(method, path) {
  const res = await fetch(TELNYX_BASE + path, {
    method,
    headers: {
      Authorization: `Bearer ${TELNYX_API_KEY}`,
      Accept: "application/json"
    },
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
// Returns every credential on our connection, or null if the listing is incomplete.
async function listAllCredentials() {
  const all = [];
  for(let page = 1; page <= MAX_PAGES; page++){
    const r = await telnyx("GET", `/telephony_credentials?page[size]=${PAGE_SIZE}&page[number]=${page}`);
    if (!r.ok || !Array.isArray(r.data?.data)) return null;
    all.push(...r.data.data);
    const totalPages = Number(r.data?.meta?.total_pages ?? 0);
    if (totalPages === 0 || page >= totalPages) {
      return all.filter((c)=>String(c?.connection_id ?? "") === TELNYX_CONNECTION_ID);
    }
  }
  return null; // more pages than we are willing to read: treat as incomplete
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json(405, {
    error: "method_not_allowed"
  });
  if (!SUPABASE_URL || !SERVICE_KEY || !TELNYX_API_KEY || !TELNYX_CONNECTION_ID) {
    return json(503, {
      error: "not_configured"
    });
  }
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
  const dryRun = body?.dry_run !== false; // anything other than an explicit false stays a dry run
  // 1) Credentials that a number still uses (never delete these)
  const linkedRes = await fetch(`${SUPABASE_URL}/rest/v1/telnyx_numbers?select=sip_credential_id&sip_credential_id=not.is.null`, {
    headers: dbHeaders,
    signal: AbortSignal.timeout(15000),
  });
  if (!linkedRes.ok) return json(502, {
    error: "linked_lookup_failed"
  });
  const linked = new Set((await linkedRes.json()).map((r)=>String(r.sip_credential_id)));
  // 2) Full listing from Telnyx
  const all = await listAllCredentials();
  if (all === null) return json(502, {
    error: "telnyx_listing_incomplete",
    deleted: 0
  });
  // 3) Candidates: our names, not linked, old enough, with a usable creation time
  const now = Date.now();
  const candidates = all.filter((c)=>{
    const name = String(c?.name ?? "");
    if (!NAME_PREFIXES.some((p)=>name.startsWith(p))) return false;
    if (linked.has(String(c?.id ?? ""))) return false;
    const created = Date.parse(String(c?.created_at ?? ""));
    if (!Number.isFinite(created)) return false;
    return now - created >= MIN_AGE_MS;
  }).map((c)=>({
      id: String(c.id),
      name: String(c.name),
      created_at: String(c.created_at)
    }));
  if (dryRun) {
    return json(200, {
      ok: true,
      dry_run: true,
      total_on_connection: all.length,
      linked: linked.size,
      candidates
    });
  }
  // 4) Delete, capped and sequential
  const batch = candidates.slice(0, MAX_DELETE);
  const results = [];
  for (const c of batch){
    const r = await telnyx("DELETE", `/telephony_credentials/${encodeURIComponent(c.id)}`);
    const ok = r.ok || r.status === 404; // 404: already gone
    results.push({
      id: c.id,
      deleted: ok,
      status: r.status
    });
    if (!ok) console.error("orphan credential delete failed", c.id, r.status);
  }
  return json(200, {
    ok: true,
    dry_run: false,
    candidates: candidates.length,
    attempted: batch.length,
    deleted: results.filter((r)=>r.deleted).length,
    remaining: Math.max(0, candidates.length - batch.length),
    results
  });
});

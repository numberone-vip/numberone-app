import "jsr:@supabase/functions-js/edge-runtime.d.ts";
// Call forwarding and CNAM for a Telnyx number.
// Order of operations (the database never records a change Telnyx did not confirm):
//   1. Authenticate the caller from their session token.
//   2. Check the number belongs to the caller and is active.
//   3. Validate the feature and its value.
//   4. Apply the change at Telnyx and require a successful response.
//   5. Only then record the new state in telnyx_number_features.
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS"
};
const TELNYX_BASE = "https://api.telnyx.com/v2";
const E164 = /^\+[1-9]\d{7,14}$/;
const CNAM_RE = /^[A-Za-z0-9 .\-]{1,15}$/;
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...CORS,
      "Content-Type": "application/json"
    }
  });
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: CORS
  });
  if (req.method !== "POST") return json(405, {
    error: "method_not_allowed"
  });
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const telnyxKey = Deno.env.get("TELNYX_API_KEY") ?? "";
  if (!supabaseUrl || !anonKey || !serviceKey) return json(503, {
    error: "not_configured"
  });
  // 1) Authenticate
  const authHeader = req.headers.get("Authorization") ?? "";
  const userClient = createClient(supabaseUrl, anonKey, {
    global: {
      headers: {
        Authorization: authHeader
      }
    },
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const { data: { user }, error: authErr } = await userClient.auth.getUser();
  if (authErr || !user) return json(401, {
    error: "unauthorized"
  });
  if (user.is_anonymous === true) return json(403, {
    error: "guest_not_allowed"
  });
  // 3a) Parse and validate the request shape
  let body;
  try {
    body = await req.json();
  } catch  {
    return json(400, {
      error: "invalid_json"
    });
  }
  const numberId = typeof body?.number_id === "string" ? body.number_id : "";
  const feature = body?.feature;
  const enabled = body?.enabled;
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(numberId)) return json(400, {
    error: "invalid_number_id"
  });
  if (feature !== "forwarding" && feature !== "cnam") return json(400, {
    error: "invalid_feature"
  });
  if (typeof enabled !== "boolean") return json(400, {
    error: "invalid_enabled"
  });
  // 3b) Validate the value only when the feature is being turned on
  let value = null;
  if (enabled) {
    const raw = typeof body?.value === "string" ? body.value.trim() : "";
    if (feature === "forwarding") {
      if (!E164.test(raw)) return json(400, {
        error: "invalid_forwarding_number"
      });
      value = raw;
    } else {
      if (!CNAM_RE.test(raw)) return json(400, {
        error: "invalid_cnam_text"
      });
      value = raw;
    }
  }
  // 2) Ownership and status (service role, after the caller is authenticated)
  const admin = createClient(supabaseUrl, serviceKey, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const { data: num, error: numErr } = await admin.from("telnyx_numbers").select("id, user_id, status, telnyx_number_id").eq("id", numberId).maybeSingle();
  if (numErr) return json(502, {
    error: "number_lookup_failed"
  });
  if (!num || num.user_id !== user.id) return json(404, {
    error: "number_not_found"
  });
  if (num.status !== "active") return json(409, {
    error: "number_not_active"
  });
  if (!num.telnyx_number_id) return json(409, {
    error: "number_not_linked_to_provider"
  });
  if (!telnyxKey) return json(503, {
    error: "telnyx_not_configured"
  });
  // 4) Apply at Telnyx. A non-2xx response or a network failure stops here: nothing is recorded.
  const telnyxBody = feature === "forwarding" ? {
    call_forwarding: {
      call_forwarding_enabled: enabled,
      forwards_to: enabled ? value : "",
      forwarding_type: "always"
    }
  } : {
    cnam_listing: {
      cnam_listing_enabled: enabled,
      cnam_listing_details: enabled ? value : ""
    }
  };
  let telnyxRes;
  try {
    telnyxRes = await fetch(`${TELNYX_BASE}/phone_numbers/${encodeURIComponent(num.telnyx_number_id)}/voice`, {
      method: "PATCH",
      headers: {
        Authorization: `Bearer ${telnyxKey}`,
        "Content-Type": "application/json",
        Accept: "application/json"
      },
      body: JSON.stringify(telnyxBody),
      signal: AbortSignal.timeout(12000)
    });
  } catch (e) {
    console.error("telnyx feature update network error", feature, String(e instanceof Error ? e.message : e).slice(0, 200));
    return json(502, {
      error: "provider_unavailable",
      message: "The provider did not respond. Nothing was changed; please try again."
    });
  }
  if (!telnyxRes.ok) {
    const detail = (await telnyxRes.text()).slice(0, 300);
    console.error("telnyx feature update rejected", feature, telnyxRes.status, detail);
    return json(502, {
      error: "provider_rejected",
      message: "The provider rejected the change. Nothing was changed."
    });
  }
  // 5) Record the confirmed state
  const saved = await fetch(`${supabaseUrl}/rest/v1/telnyx_number_features?on_conflict=number_id,feature`, {
    method: "POST",
    headers: {
      apikey: serviceKey,
      Authorization: `Bearer ${serviceKey}`,
      "Content-Type": "application/json",
      Prefer: "resolution=merge-duplicates,return=minimal"
    },
    body: JSON.stringify({
      number_id: num.id,
      feature,
      enabled,
      value,
      updated_at: new Date().toISOString()
    }),
    signal: AbortSignal.timeout(15000)
  });
  if (!saved.ok) {
    // Telnyx already changed; the record is behind. Report it so the state can be corrected, never hide it.
    console.error("feature state save failed after provider change", num.id, feature, saved.status);
    return json(500, {
      error: "state_save_failed",
      message: "The provider was updated but saving the state failed. Please contact support."
    });
  }
  return json(200, {
    ok: true,
    number_id: num.id,
    feature,
    enabled,
    value
  });
});

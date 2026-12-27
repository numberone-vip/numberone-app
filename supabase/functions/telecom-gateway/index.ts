import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST,OPTIONS"
};
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...cors,
      "Content-Type": "application/json"
    }
  });
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
// Maps errors raised by user_extend_telnyx_number (SQLSTATE codes) to HTTP statuses.
function rpcErrorResponse(error) {
  const code = String(error.code ?? "");
  const message = String(error.message ?? "");
  if (code === "42501") return json(401, {
    error: message
  });
  if (code === "22023") return json(400, {
    error: message
  });
  if (code === "P0002") return json(404, {
    error: message
  });
  if (code === "P0001") {
    if (message.includes("15 ثانية")) return json(429, {
      error: message
    });
    if (message.includes("رصيد")) return json(402, {
      error: message
    });
    return json(409, {
      error: message
    });
  }
  console.error("extend_number rpc failed:", code, message);
  return json(500, {
    error: "Failed to extend number"
  });
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: cors
  });
  if (req.method !== "POST") return json(405, {
    error: "Method not allowed"
  });
  if (!SUPABASE_URL || !ANON_KEY || !SERVICE_KEY) {
    return json(500, {
      error: "Server configuration missing"
    });
  }
  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) return json(401, {
    error: "Unauthorized"
  });
  // The user-scoped client forwards the JWT, so auth.uid() inside the RPC is the caller.
  const userClient = createClient(SUPABASE_URL, ANON_KEY, {
    global: {
      headers: {
        Authorization: authHeader
      }
    }
  });
  const { data: userData, error: authErr } = await userClient.auth.getUser();
  if (authErr || !userData?.user) return json(401, {
    error: "Invalid session"
  });
  const userId = userData.user.id;
  let body = {};
  try {
    body = await req.json();
  } catch  {
    return json(400, {
      error: "Invalid JSON body"
    });
  }
  const action = String(body.action ?? "").trim();
  if (action === "get_sip_lines") {
    const admin = createClient(SUPABASE_URL, SERVICE_KEY);
    const { data: numbers, error } = await admin.from("telnyx_numbers").select("id, phone_number, sip_username, sip_domain, sip_credential_id, sip_password_secret_id, voice_enabled, status, expires_at, sip_provisioned_at").eq("user_id", userId).eq("status", "active");
    if (error) {
      console.error("get_sip_lines error:", error.message);
      return json(500, {
        error: "Failed to load SIP lines"
      });
    }
    const lines = (numbers ?? []).filter((n)=>Boolean(n.phone_number)).map((n)=>({
        number_id: String(n.id ?? ""),
        phone_number: String(n.phone_number ?? ""),
        sip_username: n.sip_username ? String(n.sip_username) : null,
        sip_domain: String(n.sip_domain ?? "sip.telnyx.com"),
        sip_credential_id: n.sip_credential_id ? String(n.sip_credential_id) : null,
        sip_password_secret_id: n.sip_password_secret_id ? String(n.sip_password_secret_id) : null,
        voice_enabled: Boolean(n.voice_enabled),
        status: String(n.status ?? "active"),
        expires_at: n.expires_at ?? null,
        sip_provisioned_at: n.sip_provisioned_at ?? null
      }));
    return json(200, {
      lines
    });
  }
  if (action === "extend_number") {
    const numberId = String(body.number_id ?? "").trim();
    const months = Number(body.months ?? 0);
    if (!numberId || ![
      1,
      3,
      6,
      12
    ].includes(months)) {
      return json(400, {
        error: "Invalid number_id or months (allowed: 1, 3, 6, 12)"
      });
    }
    // Single atomic DB function: locks the number and wallet, charges, extends,
    // writes the ledger and syncs subscriptions. All-or-nothing.
    const { data, error } = await userClient.rpc("user_extend_telnyx_number", {
      p_number_id: numberId,
      p_months: months
    });
    if (error) return rpcErrorResponse(error);
    return json(200, data);
  }
  return json(400, {
    error: `Unknown action: ${action}`
  });
});

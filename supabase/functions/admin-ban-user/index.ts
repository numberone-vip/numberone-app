import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST,OPTIONS"
};
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...cors,
      "Content-Type": "application/json",
      "Cache-Control": "no-store"
    }
  });
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const BAN_DURATION = "876000h"; // about 100 years: effectively a permanent ban until lifted
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: cors
  });
  if (req.method !== "POST") return json(405, {
    error: "POST required"
  });
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !anonKey || !serviceKey) return json(503, {
    error: "Service is not configured"
  });
  const authHeader = req.headers.get("Authorization") ?? "";
  if (!/^bearer\s+\S+$/i.test(authHeader)) return json(401, {
    error: "Authentication required"
  });
  // Caller identity comes from the verified JWT, never from the request body.
  const userClient = createClient(url, anonKey, {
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
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData?.user) return json(401, {
    error: "Invalid or expired session"
  });
  const callerId = userData.user.id;
  const { data: isAdmin, error: adminError } = await userClient.rpc("is_admin");
  if (adminError) return json(500, {
    error: "Admin check failed"
  });
  if (isAdmin !== true) {
    console.warn("ADMIN_DENIED", {
      callerId
    });
    return json(403, {
      error: "Admin access required"
    });
  }
  let body;
  try {
    body = await req.json();
  } catch  {
    return json(400, {
      error: "Invalid JSON"
    });
  }
  const targetId = typeof body?.user_id === "string" ? body.user_id.trim() : "";
  if (!UUID_RE.test(targetId)) return json(400, {
    error: "user_id must be a UUID"
  });
  if (typeof body?.ban !== "boolean") return json(400, {
    error: "ban must be true or false"
  });
  if (targetId === callerId) return json(400, {
    error: "You cannot ban your own account"
  });
  const admin = createClient(url, serviceKey, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const { data: targetUser, error: lookupError } = await admin.auth.admin.getUserById(targetId);
  if (lookupError || !targetUser?.user) return json(404, {
    error: "User not found"
  });
  // Admins cannot ban other admins.
  if (body.ban === true) {
    const { data: targetAdmin, error: targetAdminError } = await admin.from("admin_users").select("user_id").eq("user_id", targetId).maybeSingle();
    if (targetAdminError) return json(500, {
      error: "Admin lookup failed"
    });
    if (targetAdmin) return json(403, {
      error: "Cannot ban another admin"
    });
  }
  // Audit first, written as the caller so the admin_log_action check applies.
  // If the audit write fails, the account status is not changed.
  const { error: logError } = await userClient.rpc("admin_log_action", {
    p_action: body.ban ? "user_ban" : "user_unban",
    p_target_id: targetId,
    p_details: body.ban ? "account banned" : "account unbanned"
  });
  if (logError) {
    console.error("AUDIT_LOG_FAILED", {
      callerId,
      targetId
    });
    return json(500, {
      error: "Audit log failed; account status not changed"
    });
  }
  const { data: updated, error: updateError } = await admin.auth.admin.updateUserById(targetId, {
    ban_duration: body.ban ? BAN_DURATION : "none"
  });
  if (updateError) {
    console.error("BAN_UPDATE_FAILED", {
      callerId,
      targetId,
      ban: body.ban
    });
    return json(502, {
      error: "Could not update account status"
    });
  }
  return json(200, {
    ok: true,
    user_id: targetId,
    banned: body.ban,
    banned_until: body.ban ? updated?.user?.banned_until ?? null : null
  });
});

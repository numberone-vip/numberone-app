import { createClient } from "npm:@supabase/supabase-js@2";
const SUPABASE_URL = Deno.env.get("SUPABASE_URL");
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY");
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST,OPTIONS"
};
const json = (status, body)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...cors,
      "Content-Type": "application/json"
    }
  });
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: cors
  });
  if (req.method !== "POST") return json(405, {
    error: "Method not allowed"
  });
  if (!SUPABASE_URL || !ANON_KEY || !SERVICE_KEY) return json(503, {
    error: "Service is not configured"
  });
  const token = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token) return json(401, {
    error: "Unauthorized"
  });
  const userClient = createClient(SUPABASE_URL, ANON_KEY, {
    global: {
      headers: {
        Authorization: `Bearer ${token}`
      }
    },
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const { data: me, error: meErr } = await userClient.auth.getUser(token);
  if (meErr || !me?.user) return json(401, {
    error: "Unauthorized"
  });
  const admin = createClient(SUPABASE_URL, SERVICE_KEY, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const { data: isAdmin, error: adminErr } = await admin.from("admin_users").select("user_id").eq("user_id", me.user.id).maybeSingle();
  if (adminErr) return json(500, {
    error: "Admin check failed"
  });
  if (!isAdmin) return json(403, {
    error: "Forbidden: admin only"
  });
  let body;
  try {
    body = await req.json();
  } catch  {
    return json(400, {
      error: "Invalid JSON"
    });
  }
  const newPassword = String(body?.new_password ?? "");
  const targetId = body?.user_id ? String(body.user_id).trim() : null;
  const targetEmail = body?.email ? String(body.email).trim().toLowerCase() : null;
  if (newPassword.length < 8) return json(400, {
    error: "Password must be at least 8 characters"
  });
  if (!targetId && !targetEmail) return json(400, {
    error: "Provide user_id or email"
  });
  if (targetId && !UUID.test(targetId)) return json(400, {
    error: "Invalid user_id"
  });
  let userId = targetId;
  if (!userId) {
    const { data: foundId, error: lookupErr } = await admin.rpc("admin_find_user_id_by_email", {
      p_email: targetEmail
    });
    if (lookupErr) return json(500, {
      error: "Lookup failed"
    });
    if (!foundId) return json(404, {
      error: "User not found"
    });
    userId = String(foundId);
  }
  // The target must exist before anything is written.
  const { data: targetUser, error: targetUserErr } = await admin.auth.admin.getUserById(userId);
  if (targetUserErr || !targetUser?.user) return json(404, {
    error: "User not found"
  });
  // Admin accounts (including the caller's own) cannot be changed from this endpoint.
  const { data: targetIsAdmin, error: targetErr } = await admin.from("admin_users").select("user_id").eq("user_id", userId).maybeSingle();
  if (targetErr) return json(500, {
    error: "Target check failed"
  });
  if (targetIsAdmin) return json(403, {
    error: "Admin accounts cannot be changed from this panel"
  });
  // Audit first, as 'pending'. If it cannot be written, the password is not changed.
  const { data: logRow, error: logErr } = await admin.from("admin_password_reset_log").insert({
    admin_id: me.user.id,
    target_user_id: userId,
    status: "pending"
  }).select("id").single();
  if (logErr || !logRow) {
    console.error("audit log insert failed; password not changed", logErr?.message);
    return json(500, {
      error: "Audit log unavailable; password was not changed"
    });
  }
  const { error: updErr } = await admin.auth.admin.updateUserById(userId, {
    password: newPassword
  });
  if (updErr) {
    // Keep the attempt in the log, marked as failed. Do not delete it.
    const { error: markErr } = await admin.from("admin_password_reset_log").update({
      status: "failed",
      error: updErr.message.slice(0, 300)
    }).eq("id", logRow.id);
    if (markErr) console.error("could not mark reset as failed", logRow.id, markErr.message);
    return json(500, {
      error: "Password update failed"
    });
  }
  // Sign the user out everywhere so existing sessions stop working.
  let sessionsRevoked = true;
  const { error: signOutErr } = await admin.auth.admin.signOut(userId, "global");
  if (signOutErr) {
    sessionsRevoked = false;
    console.error("session revoke failed", userId, signOutErr.message);
  }
  const { error: successErr } = await admin.from("admin_password_reset_log").update({
    status: "success",
    error: sessionsRevoked ? null : "sessions not revoked"
  }).eq("id", logRow.id);
  if (successErr) console.error("could not mark reset as success", logRow.id, successErr.message);
  return json(200, {
    ok: true,
    user_id: userId,
    sessions_revoked: sessionsRevoked
  });
});

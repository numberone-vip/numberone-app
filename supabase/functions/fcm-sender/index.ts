import { createClient } from "npm:@supabase/supabase-js@2";
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
const b64url = (data)=>{
  const bytes = typeof data === "string" ? new TextEncoder().encode(data) : data;
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
};
async function accessToken(account) {
  const now = Math.floor(Date.now() / 1000);
  const unsigned = b64url(JSON.stringify({
    alg: "RS256",
    typ: "JWT"
  })) + "." + b64url(JSON.stringify({
    iss: account.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600
  }));
  const pem = account.private_key.replace(/-----[^-]+-----|\s/g, "");
  const key = await crypto.subtle.importKey("pkcs8", Uint8Array.from(atob(pem), (c)=>c.charCodeAt(0)), {
    name: "RSASSA-PKCS1-v1_5",
    hash: "SHA-256"
  }, false, [
    "sign"
  ]);
  const signature = new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned)));
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: unsigned + "." + b64url(signature)
    }),
    signal: AbortSignal.timeout(10000)
  });
  if (!res.ok) throw new Error("google_auth_failed_" + res.status);
  return (await res.json()).access_token;
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json({
    error: "method_not_allowed"
  }, 405);
  const db = createClient(Deno.env.get("SUPABASE_URL"), Deno.env.get("SUPABASE_SERVICE_ROLE_KEY"), {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const { data: ok } = await db.rpc("verify_fcm_sender_secret", {
    p_secret: req.headers.get("x-webhook-secret") ?? ""
  });
  if (ok !== true) return json({
    error: "unauthorized"
  }, 401);
  const input = await req.json().catch(()=>({}));
  try {
    const account = JSON.parse(Deno.env.get("FCM_SERVICE_ACCOUNT_JSON") ?? "null");
    if (!account?.project_id) return json({
      error: "fcm_account_missing"
    }, 500);
    const bearer = await accessToken(account);
    // Dry run unless the caller explicitly sends {"send": true}: checks the account, claims nothing.
    if (input.send !== true) return json({
      dry_run: true,
      google_auth: "ok"
    });
    const { data: events, error } = await db.rpc("fcm_claim_recent_notification_events", {
      p_limit: 50,
      p_max_age_minutes: 60
    });
    if (error) return json({
      error: "claim_failed",
      detail: error.message
    }, 500);
    let sent = 0;
    let failed = 0;
    for (const event of events ?? []){
      let delivered = false;
      let lastError = "recipient_has_no_registered_devices";
      try {
        const { data: tokens, error: tokenError } = await db.rpc("virtual_numbers_get_user_fcm_tokens", {
          p_user_id: event.user_id
        });
        if (tokenError) lastError = "token_lookup_failed";
        const data = {};
        for (const [k, v] of Object.entries(event.payload ?? {})){
          if (v === null || k === "from" || k === "message_type" || /^(google|gcm)/.test(k)) continue;
          data[k] = typeof v === "string" ? v : JSON.stringify(v);
        }
        // event_type decides how the app shows it; sms and calls stay data-only.
        const visible = [
          "deposit",
          "offer",
          "system"
        ].includes(event.event_type);
        if (visible) data.type = event.event_type;
        else data.type ??= event.event_type;
        data.title = event.title ?? "";
        data.body = event.body ?? "";
        data.event_id = event.id;
        const notification = visible ? {
          title: data.title,
          body: data.body
        } : undefined;
        for (const row of tokens ?? []){
          const res = await fetch(`https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`, {
            method: "POST",
            headers: {
              Authorization: `Bearer ${bearer}`,
              "Content-Type": "application/json"
            },
            body: JSON.stringify({
              message: {
                token: row.fcm_token,
                data,
                notification,
                android: {
                  priority: "HIGH"
                }
              }
            }),
            signal: AbortSignal.timeout(10000)
          });
          if (res.ok) {
            delivered = true;
            continue;
          }
          const detail = await res.text();
          lastError = `fcm_${res.status}`;
          if (detail.includes("UNREGISTERED")) await db.rpc("fcm_remove_invalid_token", {
            p_fcm_token: row.fcm_token
          });
        }
      } catch (e) {
        lastError = String(e);
      }
      await db.rpc("fcm_finish_notification_event", {
        p_event_id: event.id,
        p_status: delivered ? "sent" : "failed",
        p_error: delivered ? null : lastError
      });
      delivered ? sent++ : failed++;
    }
    return json({
      claimed: events?.length ?? 0,
      sent,
      failed
    });
  } catch (e) {
    console.error("fcm-sender failed", String(e));
    return json({
      error: String(e)
    }, 500);
  }
});

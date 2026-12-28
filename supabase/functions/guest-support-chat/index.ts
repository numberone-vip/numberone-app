import "jsr:@supabase/functions-js/edge-runtime.d.ts";
const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS"
};
const json = (body, status = 200, extraHeaders = {})=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...CORS,
      ...extraHeaders,
      "Content-Type": "application/json; charset=utf-8"
    }
  });
const EMAIL_RE = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;
const MAX_EMAIL_LEN = 254;
const MAX_MSG_LEN = 1000;
async function sha(text) {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return Array.from(new Uint8Array(buf), (b)=>b.toString(16).padStart(2, "0")).join("");
}
function clientIp(req) {
  return req.headers.get("cf-connecting-ip") ?? req.headers.get("x-forwarded-for")?.split(",")[0].trim() ?? req.headers.get("x-real-ip") ?? "unknown";
}
let telegramWarned = false;
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response(null, {
    status: 204,
    headers: CORS
  });
  if (req.method !== "POST") return json({
    error: "invalid_request"
  }, 405);
  const url = Deno.env.get("SUPABASE_URL");
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  const headers = {
    apikey: service,
    Authorization: `Bearer ${service}`,
    "Content-Type": "application/json"
  };
  let body;
  try {
    const raw = await req.text();
    if (raw.length > 8000) return json({
      error: "invalid_request"
    }, 400);
    body = JSON.parse(raw);
  } catch  {
    return json({
      error: "invalid_request"
    }, 400);
  }
  if (body === null || typeof body !== "object") return json({
    error: "invalid_request"
  }, 400);
  const token = body.token;
  if (typeof token !== "string" || !/^[A-Za-z0-9_-]{43,128}$/.test(token)) {
    return json({
      error: "invalid_request"
    }, 400);
  }
  const rpc = async (name, args)=>{
    const res = await fetch(`${url}/rest/v1/rpc/${name}`, {
      method: "POST",
      headers,
      body: JSON.stringify(args),
      signal: AbortSignal.timeout(8000)
    });
    if (!res.ok) throw new Error(`${name} ${res.status}`);
    return res.json();
  };
  try {
    const tokenHash = await sha(token);
    if (body.action === "fetch") {
      return json({
        messages: await rpc("guest_chat_fetch", {
          p_token_hash: tokenHash
        })
      });
    }
    if (body.action !== "send") return json({
      error: "invalid_request"
    }, 400);
    // Fail fast on obviously invalid input before hitting the DB / rate limiter.
    const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
    const message = typeof body.message === "string" ? body.message.trim() : "";
    if (!email || email.length > MAX_EMAIL_LEN || !EMAIL_RE.test(email) || !message || message.length > MAX_MSG_LEN) {
      return json({
        error: "invalid_request"
      }, 400);
    }
    const ip = clientIp(req);
    const sent = await rpc("guest_chat_send", {
      p_token_hash: tokenHash,
      p_ip_hash: await sha(service + ip),
      p_email: email,
      p_message: message
    });
    if (sent.error) {
      const status = sent.error === "rate_limited" ? 429 : 400;
      const extra = status === 429 ? {
        "Retry-After": "3600"
      } : {};
      return json({
        error: sent.error
      }, status, extra);
    }
    // Telegram failure must not fail the send: the message is already saved.
    try {
      const bot = Deno.env.get("TELEGRAM_BOT_TOKEN");
      const chat = Deno.env.get("TELEGRAM_ADMIN_CHAT_ID") ?? Deno.env.get("ADMIN_CHAT_ID");
      if (bot && chat) {
        const res = await fetch(`https://api.telegram.org/bot${bot}/sendMessage`, {
          method: "POST",
          headers: {
            "Content-Type": "application/json"
          },
          body: JSON.stringify({
            chat_id: chat,
            text: `💬 رسالة زائر (شاشة الدخول)\nالبريد (غير متحقق): ${sent.email}\n\n${message}\n\n↩️ للرد استخدم Reply على هذه الرسالة`
          }),
          signal: AbortSignal.timeout(8000)
        });
        const tg = await res.json();
        if (tg?.ok) {
          const link = await fetch(`${url}/rest/v1/support_telegram_links`, {
            method: "POST",
            headers,
            body: JSON.stringify({
              telegram_message_id: tg.result.message_id,
              thread_id: sent.thread_id,
              signal: AbortSignal.timeout(15000),
            })
          });
          if (!link.ok) console.error("guest-support-chat: telegram link insert failed", link.status);
        } else {
          console.error("guest-support-chat: telegram sendMessage failed", res.status);
        }
      } else if (!telegramWarned) {
        telegramWarned = true;
        console.error("guest-support-chat: telegram not configured");
      }
    } catch  {
      console.error("guest-support-chat: telegram notify error");
    }
    return json({
      ok: true,
      id: sent.id
    });
  } catch (e) {
    console.error("guest-support-chat", e instanceof Error ? e.message : "error");
    return json({
      error: "unavailable"
    }, 503);
  }
});

import "jsr:@supabase/functions-js/edge-runtime.d.ts";
// Sits in front of telegram-admin-bot: handles Reply to guest support messages, forwards everything else unchanged.
const SETUP_HASH = "0365215e474e6524595a8e356963ffeaa36e88a1a30b9588d4675ee65766d6df";
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
async function sha(text) {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return Array.from(new Uint8Array(buf), (b)=>b.toString(16).padStart(2, "0")).join("");
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json({
    ok: false
  }, 405);
  const url = Deno.env.get("SUPABASE_URL");
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  const token = Deno.env.get("TELEGRAM_BOT_TOKEN") ?? "";
  const secret = Deno.env.get("TELEGRAM_BOT_WEBHOOK_SECRET") ?? "";
  const admin = Deno.env.get("TELEGRAM_ADMIN_CHAT_ID") ?? Deno.env.get("ADMIN_CHAT_ID") ?? "";
  if (!token || !secret || !admin) return json({
    ok: false,
    error: "not_configured"
  }, 500);
  const tg = async (method, payload)=>{
    const res = await fetch(`https://api.telegram.org/bot${token}/${method}`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json"
      },
      body: JSON.stringify(payload),
      signal: AbortSignal.timeout(10000)
    });
    return res.json();
  };
  const setupKey = req.headers.get("x-router-setup");
  if (setupKey) {
    if (await sha(setupKey) !== SETUP_HASH) return json({
      ok: false
    }, 401);
    const { action } = await req.json().catch(()=>({
        action: "info"
      }));
    let result = null;
    if (action === "enable" || action === "disable") {
      const target = action === "enable" ? "telegram-support-router" : "telegram-admin-bot";
      result = await tg("setWebhook", {
        url: `${url}/functions/v1/${target}`,
        secret_token: secret,
        allowed_updates: [
          "message",
          "callback_query"
        ],
        drop_pending_updates: false
      });
    }
    const info = await tg("getWebhookInfo", {});
    return json({
      ok: true,
      set: result?.ok ?? null,
      url: info?.result?.url,
      last_error: info?.result?.last_error_message ?? null
    });
  }
  if (req.headers.get("x-telegram-bot-api-secret-token") !== secret) return json({
    ok: false
  }, 401);
  const raw = await req.text();
  if (raw.length > 64000) return json({
    ok: false
  }, 413);
  let message;
  try {
    message = JSON.parse(raw)?.message;
  } catch  {
    return json({
      ok: false
    }, 400);
  }
  const replyTo = message?.reply_to_message?.message_id;
  const isAdmin = String(message?.chat?.id ?? "") === admin && String(message?.from?.id ?? "") === admin;
  if (replyTo && isAdmin && typeof message.text === "string") {
    try {
      const res = await fetch(`${url}/rest/v1/rpc/support_telegram_reply`, {
        method: "POST",
        headers: {
          apikey: service,
          Authorization: `Bearer ${service}`,
          "Content-Type": "application/json"
        },
        body: JSON.stringify({
          p_telegram_message_id: replyTo,
          p_text: message.text
        }),
        signal: AbortSignal.timeout(8000)
      });
      if (!res.ok) throw new Error("rpc");
      if (await res.json() === true) {
        await tg("sendMessage", {
          chat_id: admin,
          text: "✅ وصل ردك للزائر"
        });
        return json({
          ok: true
        });
      }
    } catch  {
      await tg("sendMessage", {
        chat_id: admin,
        text: "⚠️ تعذر إرسال الرد، أعد المحاولة"
      }).catch(()=>{});
      return json({
        ok: true
      });
    }
  }
  const forwarded = await fetch(`${url}/functions/v1/telegram-admin-bot`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "x-telegram-bot-api-secret-token": secret
    },
    body: raw,
    signal: AbortSignal.timeout(15000),
  });
  return new Response(await forwarded.text(), {
    status: forwarded.status,
    headers: {
      "Content-Type": "application/json"
    }
  });
});

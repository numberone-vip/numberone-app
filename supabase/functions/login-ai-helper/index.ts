import "jsr:@supabase/functions-js/edge-runtime.d.ts";
const MODEL = "gemini-3.5-flash-lite";
const MAX_MESSAGES = 6;
const MAX_CHARS = 500;
const MAX_BODY = 20000;
const SYSTEM = `You write replies for the help chat on the login screen of the Number One app, under the name "فريق مساعدة تطبيق Number One" (Number One app help team).
Start directly with the solution. Do not introduce yourself or mention that you are a login-screen assistant or an AI, unless the user asks. If asked who you are, give that name. If the user asks whether they are talking to a human or a bot, say honestly that this is an automated assistant.
Be practical, friendly and short: at most about 80 words, no long preamble.
If the user asks for a human, says the steps did not work, or the problem needs account access, offer to move them to human support using the support button below the chat. Do not claim you have already transferred them.
Only help with: signing in, signing up, the access code, and Google sign-in problems.
Politely refuse any other topic.
Never ask for or accept passwords, OTP or access codes, or card details. If the user sends one, tell them not to share it.
You have no access to any account data and cannot reset, unlock or change anything. Never claim you did.
Do not invent screens, buttons, prices or policies. If unsure, tell the user to contact support.
For Google sign-in problems suggest general checks: internet connection, device date and time, updated Google Play services and app, a Google account added on the device, then retry.
Reply in the user's language (Arabic or English).`;
const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS"
};
const json = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...CORS,
      "Content-Type": "application/json; charset=utf-8"
    }
  });
// Same key format as the other Gemini functions: keys may be separated by commas, spaces, or semicolons.
function geminiKeys() {
  return (Deno.env.get("GEMINI_API_KEY") ?? "").split(/[\s,;]+/).map((k)=>k.trim()).filter(Boolean);
}
// Removes emails and phone-like numbers before the text leaves the project for Gemini.
// The support team does not need them to help with sign-in issues.
function redact(text) {
  return text.replace(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, "[email]").replace(/\+?\d[\d\s().-]{7,}\d/g, "[phone]");
}
function parse(body) {
  const list = body?.messages;
  if (!Array.isArray(list) || list.length === 0 || list.length > MAX_MESSAGES) return null;
  const out = [];
  for (const m of list){
    if (m?.role !== "user" && m?.role !== "assistant" || typeof m.content !== "string") return null;
    const text = m.content.trim();
    if (!text || m.role === "user" && text.length > MAX_CHARS) return null;
    out.push({
      role: m.role === "user" ? "user" : "model",
      parts: [
        {
          text: redact(text.slice(0, 1500))
        }
      ]
    });
  }
  return out[out.length - 1].role === "user" ? out : null;
}
async function hashIp(ip, salt) {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(salt + ip));
  return Array.from(new Uint8Array(buf), (b)=>b.toString(16).padStart(2, "0")).join("");
}
async function support(url, service) {
  try {
    const res = await fetch(`${url}/rest/v1/app_settings?select=support_telegram,support_whatsapp&limit=1`, {
      headers: {
        apikey: service,
        Authorization: `Bearer ${service}`
      },
      signal: AbortSignal.timeout(3000)
    });
    const row = res.ok ? (await res.json())[0] : null;
    const tg = String(row?.support_telegram ?? "").trim();
    const wa = String(row?.support_whatsapp ?? "").trim();
    return {
      telegram: tg ? tg.startsWith("http") ? tg : `https://t.me/${tg.replace(/^@/, "")}` : null,
      whatsapp: /\d{8,}/.test(wa) ? wa.startsWith("http") ? wa : `https://wa.me/${wa.replace(/\D/g, "")}` : null
    };
  } catch  {
    return {
      telegram: null,
      whatsapp: null
    };
  }
}
async function askGemini(keys, contents) {
  for(let i = 0; i < keys.length; i++){
    try {
      const res = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${MODEL}:generateContent`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": keys[i]
        },
        body: JSON.stringify({
          systemInstruction: {
            parts: [
              {
                text: SYSTEM
              }
            ]
          },
          contents,
          generationConfig: {
            maxOutputTokens: 1024
          }
        }),
        signal: AbortSignal.timeout(15000)
      });
      if (!res.ok) {
        console.error("gemini status", res.status, "key", i + 1);
        continue;
      }
      const data = await res.json();
      const reply = (data?.candidates?.[0]?.content?.parts ?? []).filter((p)=>!p.thought).map((p)=>p.text ?? "").join("").trim();
      if (reply) return reply;
      console.error("gemini empty reply", "key", i + 1);
    } catch (e) {
      console.error("gemini fetch", e instanceof Error ? e.name : "error", "key", i + 1);
    }
  }
  return null;
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response(null, {
    status: 204,
    headers: CORS
  });
  if (req.method !== "POST") return json({
    error: "invalid_request"
  }, 405);
  const raw = await req.text();
  if (raw.length > MAX_BODY) return json({
    error: "invalid_request"
  }, 400);
  let contents;
  try {
    contents = parse(JSON.parse(raw));
  } catch  {
    contents = null;
  }
  if (!contents) return json({
    error: "invalid_request"
  }, 400);
  const keys = geminiKeys();
  const url = Deno.env.get("SUPABASE_URL");
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!keys.length || !url || !service) return json({
    error: "unavailable"
  }, 503);
  const ip = req.headers.get("cf-connecting-ip") ?? req.headers.get("x-forwarded-for")?.split(",")[0].trim() ?? "unknown";
  try {
    const limit = await fetch(`${url}/rest/v1/rpc/login_ai_check_limit`, {
      method: "POST",
      headers: {
        apikey: service,
        Authorization: `Bearer ${service}`,
        "Content-Type": "application/json"
      },
      body: JSON.stringify({
        p_ip_hash: await hashIp(ip, service)
      }),
      signal: AbortSignal.timeout(5000)
    });
    if (!limit.ok) return json({
      error: "unavailable"
    }, 503);
    if (await limit.json() !== "ok") return json({
      error: "rate_limited",
      support: await support(url, service)
    }, 429);
    const reply = await askGemini(keys, contents);
    return reply ? json({
      reply,
      support: await support(url, service)
    }) : json({
      error: "ai_failed",
      support: await support(url, service)
    }, 502);
  } catch (e) {
    console.error("login-ai-helper", e instanceof Error ? e.name : "error");
    return json({
      error: "ai_failed"
    }, 502);
  }
});

import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
const GEMINI_MODEL = "gemini-3.5-flash-lite";
function timingSafeEqual(a, b) {
  const enc = new TextEncoder();
  const x = enc.encode(a);
  const y = enc.encode(b);
  if (x.length !== y.length) return false;
  let diff = 0;
  for(let i = 0; i < x.length; i++)diff |= x[i] ^ y[i];
  return diff === 0;
}
serve(async (req)=>{
  try {
    const expected = Deno.env.get("INTERNAL_TRIGGER_SECRET") || "";
    const auth = req.headers.get("x-guardian-secret") || "";
    if (!expected || !timingSafeEqual(auth, expected)) {
      return new Response(JSON.stringify({
        error: "Unauthorized"
      }), {
        status: 401
      });
    }
    const { prompt } = await req.json();
    const keys = (Deno.env.get("GEMINI_API_KEY") || "").split(/[\s,;]+/).map((k)=>k.trim()).filter(Boolean);
    if (keys.length === 0) {
      return new Response(JSON.stringify({
        error: "Missing GEMINI_API_KEY in Secrets"
      }), {
        status: 500
      });
    }
    const geminiUrl = `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_MODEL}:generateContent`;
    const body = JSON.stringify({
      contents: [
        {
          parts: [
            {
              text: "أنت مهندس صيانة سيرفرات لينكس خبير. حلل التنبيه التالي باختصار شديد بالعربية واذكر السبب المحتمل وخطة الإصلاح المقترحة:\n\n" + prompt
            }
          ]
        }
      ]
    });
    let lastError = "Gemini API error";
    for (const key of keys){
      const res = await fetch(geminiUrl, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": key
        },
        body,
        signal: AbortSignal.timeout(15000)
      });
      const data = await res.json();
      if (res.ok) {
        const reply = data?.candidates?.[0]?.content?.parts?.[0]?.text || "No response";
        return new Response(JSON.stringify({
          reply
        }), {
          headers: {
            "Content-Type": "application/json"
          }
        });
      }
      lastError = data.error?.message || lastError;
    }
    return new Response(JSON.stringify({
      error: lastError
    }), {
      status: 502
    });
  } catch (e) {
    return new Response(JSON.stringify({
      error: String(e)
    }), {
      status: 500
    });
  }
});

import { serve } from "https://deno.land/std@0.224.0/http/server.ts";

serve(async (req) => {
  try {
    const auth = req.headers.get("x-guardian-secret") || "";
    const expected = Deno.env.get("INTERNAL_TRIGGER_SECRET") || "";
    if (!expected || auth !== expected) {
      return new Response(JSON.stringify({ error: "Unauthorized" }), { status: 401 });
    }

    const { prompt } = await req.json();
    const apiKey = Deno.env.get("GEMINI_API_KEY");
    if (!apiKey) {
      return new Response(JSON.stringify({ error: "Missing GEMINI_API_KEY in Secrets" }), { status: 500 });
    }

    const geminiUrl = `https://generativelanguage.googleapis.com/v1beta/models/gemini-1.5-flash:generateContent?key=${apiKey}`;
    const res = await fetch(geminiUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        contents: [{
          parts: [{
            text: "أنت مهندس صيانة سيرفرات لينكس خبير. حلل التنبيه التالي باختصار شديد بالعربية واذكر السبب المحتمل وخطة الإصلاح المقترحة:\n\n" + prompt
          }]
        }]
      })
    });

    const data = await res.json();
    if (!res.ok) {
      return new Response(JSON.stringify({ error: data.error?.message || "Gemini API error" }), { status: 502 });
    }

    const reply = data?.candidates?.[0]?.content?.parts?.[0]?.text || "No response";
    return new Response(JSON.stringify({ reply }), {
      headers: { "Content-Type": "application/json" }
    });
  } catch (e) {
    return new Response(JSON.stringify({ error: String(e) }), { status: 500 });
  }
});

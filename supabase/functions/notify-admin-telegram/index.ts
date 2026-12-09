import "jsr:@supabase/functions-js/edge-runtime.d.ts";

const ALLOWED_CATEGORIES = new Set([
  "FATAL_CRASH",
  "SELF_HEAL",
  "PUSH_REG_ERR",
  "INBOUND_SVC",
  "INBOUND_RING",
  "INBOUND_ANSWER",
  "BITCALL_ORDER",
  "BITCALL_URGENT",
]);

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "content-type,x-webhook-secret",
  "Access-Control-Allow-Methods": "POST,OPTIONS",
};

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json",
    },
  });
}

function safeEqual(a: string, b: string): boolean {
  const x = new TextEncoder().encode(a);
  const y = new TextEncoder().encode(b);
  if (x.length !== y.length) return false;
  let diff = 0;
  for (let i = 0; i < x.length; i++) diff |= x[i] ^ y[i];
  return diff === 0;
}

function clean(value: unknown, max = 1200): string {
  if (value === null || value === undefined) return "غير متوفر";
  const result = String(value).trim();
  return result.length > max ? result.slice(0, max) + "…" : result || "غير متوفر";
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }
  if (req.method !== "POST") return json(405, { error: "method_not_allowed" });

  const expectedSecret = Deno.env.get("TELEGRAM_WEBHOOK_SECRET") ?? "";
  const suppliedSecret = req.headers.get("x-webhook-secret") ?? "";
  if (!expectedSecret || !suppliedSecret || !safeEqual(expectedSecret, suppliedSecret)) {
    return json(401, { error: "unauthorized" });
  }

  const botToken = Deno.env.get("TELEGRAM_BOT_TOKEN");
  const chatId = Deno.env.get("TELEGRAM_ADMIN_CHAT_ID");
  if (!botToken || !chatId) {
    console.error("Telegram secrets are not configured");
    return json(500, { error: "telegram_not_configured" });
  }

  let payload: any;
  try {
    payload = await req.json();
  } catch {
    return json(400, { error: "invalid_json" });
  }

  if (payload?.type !== "INSERT" || payload?.schema !== "public" || payload?.table !== "app_error_logs") {
    return json(200, { ignored: true, reason: "wrong_event" });
  }

  const record = payload?.record ?? {};
  const category = clean(record.category, 100);
  if (!ALLOWED_CATEGORIES.has(category)) {
    return json(200, { ignored: true, reason: "category_not_allowed" });
  }

  const message = [
    "🚨 Number One — تنبيه خطأ مهم",
    "",
    `Category: ${category}`,
    `Error: ${clean(record.error_title)}`,
    `Details: ${clean(record.error_detail, 1400)}`,
    `User: ${clean(record.user_email, 250)}`,
  ].join("\n");

  const text = message.slice(0, 3900);

  try {
    const telegramResponse = await fetch(
      `https://telegram.org{botToken}/sendMessage`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          chat_id: chatId,
          text,
          disable_web_page_preview: true,
        }),
        signal: AbortSignal.timeout(10000),
      },
    );

    if (!telegramResponse.ok) {
      console.error("Telegram delivery failed", { status: telegramResponse.status });
      return json(502, { error: "telegram_delivery_failed" });
    }
    return json(200, { success: true, category });
  } catch (error) {
    console.error("Telegram request failed", String(error));
    return json(502, { error: "telegram_request_failed" });
  }
});

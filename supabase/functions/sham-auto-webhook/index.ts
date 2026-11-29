import { createClient } from "npm:@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-webhook-secret, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...corsHeaders, "Content-Type": "application/json" } });

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "POST required" }, 405);

  try {
    const expectedSecret = Deno.env.get("SHAM_WEBHOOK_SECRET") ?? "";
    const providedSecret = req.headers.get("x-webhook-secret") ?? "";
    if (!expectedSecret || providedSecret !== expectedSecret) {
      return json({ error: "Unauthorized webhook" }, 401);
    }

    const body = await req.json();
    const rawText = String(body.text ?? body.notification ?? "").trim();
    if (!rawText) return json({ error: "Notification text required" }, 400);

    // Extract numeric amount (supports commas like 145,350 or decimals like 10.37)
    const nums = Array.from(rawText.matchAll(/([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\.([0-9]+))?/g))
      .map((m) => Number(m[0].replace(/,/g, "")))
      .filter((n) => Number.isFinite(n) && n > 0);

    if (nums.length === 0) return json({ status: "ignored", reason: "No amount found in notification" });

    const isUsd = /\$|USD|دولار/i.test(rawText);
    const amount = nums[0];

    const url = Deno.env.get("SUPABASE_URL") ?? "";
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    const admin = createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });

    const { data, error } = await admin.rpc("sham_auto_match_and_approve", {
      p_paid_amount: amount,
      p_currency: isUsd ? "USD" : "SYP",
      p_raw_notification: rawText.slice(0, 500),
    });

    if (error) return json({ status: "error", message: error.message }, 500);
    return json({ status: "ok", result: data });
  } catch (e) {
    return json({ error: String(e) }, 500);
  }
});

import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-cron-secret",
};

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

serve(async (req) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  try {
    const cronSecret = Deno.env.get("CRON_SECRET") ?? "";
    const providedSecret = req.headers.get("x-cron-secret") ?? "";

    if (!cronSecret || providedSecret !== cronSecret) {
      return jsonResponse({ error: "Forbidden" }, 403);
    }

    const enabled = (Deno.env.get("TELNYX_AUTO_RENEW_ENABLED") ?? "false").toLowerCase() === "true";
    if (!enabled) {
      return jsonResponse(
        { error: "telnyx-auto-renew disabled; set TELNYX_AUTO_RENEW_ENABLED=true when ready" },
        501,
      );
    }

    const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    const renewPrice = Number(Deno.env.get("TELNYX_RENEW_PRICE") ?? "1.00");

    if (!Number.isFinite(renewPrice) || renewPrice <= 0) {
      return jsonResponse({ error: "Invalid TELNYX_RENEW_PRICE" }, 500);
    }

    const admin = createClient(supabaseUrl, serviceKey);
    const nowIso = new Date().toISOString();

    const { data: dueNumbers, error: listErr } = await admin
      .from("telnyx_numbers")
      .select("id, user_id, phone_number, expires_at")
      .eq("auto_renew", true)
      .lte("expires_at", nowIso)
      .limit(50);

    if (listErr) {
      return jsonResponse({ error: "Failed to load due numbers", detail: listErr.message }, 500);
    }

    const results: Array<{ id: string; phone_number: string; status: string; error?: string }> = [];

    for (const num of dueNumbers ?? []) {
      const { error: debitErr } = await admin.rpc("debit_wallet", {
        p_user: num.user_id,
        p_amount: renewPrice,
      });

      if (debitErr) {
        results.push({
          id: num.id,
          phone_number: num.phone_number,
          status: "skipped",
          error: debitErr.message,
        });
        continue;
      }

      const nextExpiry = new Date(Date.now() + 30 * 24 * 60 * 60 * 1000).toISOString();
      const { error: updateErr } = await admin
        .from("telnyx_numbers")
        .update({ expires_at: nextExpiry })
        .eq("id", num.id);

      if (updateErr) {
        await admin.rpc("credit_wallet", {
          p_user: num.user_id,
          p_amount: renewPrice,
        });
        results.push({
          id: num.id,
          phone_number: num.phone_number,
          status: "refunded",
          error: updateErr.message,
        });
        continue;
      }

      results.push({
        id: num.id,
        phone_number: num.phone_number,
        status: "renewed",
      });
    }

    return jsonResponse({ ok: true, processed: results.length, results }, 200);
  } catch (err) {
    return jsonResponse(
      { error: err instanceof Error ? err.message : "Unexpected error" },
      500,
    );
  }
});

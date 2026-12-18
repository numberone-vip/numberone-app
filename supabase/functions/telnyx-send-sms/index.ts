import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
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
    const authHeader = req.headers.get("Authorization");
    if (!authHeader?.startsWith("Bearer ")) {
      return jsonResponse({ error: "Unauthorized" }, 401);
    }

    const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    const telnyxApiKey = Deno.env.get("TELNYX_API_KEY") ?? "";
    const smsPrice = Number(Deno.env.get("TELNYX_SMS_PRICE") ?? "0.05");

    if (!telnyxApiKey) {
      return jsonResponse({ error: "TELNYX_API_KEY not configured" }, 500);
    }

    if (!Number.isFinite(smsPrice) || smsPrice <= 0) {
      return jsonResponse({ error: "Invalid TELNYX_SMS_PRICE" }, 500);
    }

    const userClient = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: authHeader } },
    });
    const { data: { user }, error: authError } = await userClient.auth.getUser();
    if (authError || !user) {
      return jsonResponse({ error: "Invalid token" }, 401);
    }

    const body = await req.json().catch(() => null);
    const from = typeof body?.from === "string" ? body.from.trim() : "";
    const to = typeof body?.to === "string" ? body.to.trim() : "";
    const text = typeof body?.text === "string" ? body.text.trim() : "";

    if (!from || !to || !text) {
      return jsonResponse({ error: "Missing from, to, or text" }, 400);
    }

    const admin = createClient(supabaseUrl, serviceKey);

    // 1) Verify sender number ownership
    const { data: ownedNumber, error: numErr } = await admin
      .from("telnyx_numbers")
      .select("id")
      .eq("user_id", user.id)
      .eq("phone_number", from)
      .maybeSingle();

    if (numErr) {
      return jsonResponse({ error: "Number ownership check failed" }, 500);
    }
    if (!ownedNumber) {
      return jsonResponse({ error: "Forbidden sender number" }, 403);
    }

    // 2) Atomic debit from wallets.balance
    const { data: newBalanceAfterDebit, error: debitErr } = await admin.rpc("debit_wallet", {
      p_user: user.id,
      p_amount: smsPrice,
    });

    if (debitErr) {
      const msg = debitErr.message || "Debit failed";
      const status = msg.includes("INSUFFICIENT_BALANCE") ? 402 : 409;
      return jsonResponse({ error: msg }, status);
    }

    // 3) Send SMS via Telnyx
    const telnyxRes = await fetch("https://api.telnyx.com/v2/messages", {
      method: "POST",
      headers: {
        "Authorization": `Bearer ${telnyxApiKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ from, to, text }),
    });

    const telnyxData = await telnyxRes.json().catch(() => ({}));

    if (!telnyxRes.ok) {
      // 4) Refund on Telnyx failure
      await admin.rpc("credit_wallet", {
        p_user: user.id,
        p_amount: smsPrice,
      });

      return jsonResponse(
        { error: "Telnyx API error", detail: telnyxData },
        telnyxRes.status >= 400 && telnyxRes.status < 600 ? telnyxRes.status : 502,
      );
    }

    return jsonResponse(
      {
        ok: true,
        balance_after: newBalanceAfterDebit,
        data: telnyxData,
      },
      200,
    );
  } catch (err) {
    return jsonResponse(
      { error: err instanceof Error ? err.message : "Unexpected error" },
      500,
    );
  }
});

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
    const sessionFee = Number(Deno.env.get("BITCALL_SIP_SESSION_FEE") ?? "0.02");
    const sipDomain = (Deno.env.get("BITCALL_SIP_DOMAIN") ?? "").trim();

    if (!Number.isFinite(sessionFee) || sessionFee <= 0) {
      return jsonResponse({ error: "Invalid BITCALL_SIP_SESSION_FEE" }, 500);
    }

    if (!sipDomain) {
      return jsonResponse({ error: "BITCALL_SIP_DOMAIN not configured" }, 501);
    }

    const userClient = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: authHeader } },
    });
    const { data: { user }, error: authError } = await userClient.auth.getUser();
    if (authError || !user) {
      return jsonResponse({ error: "Invalid token" }, 401);
    }

    const body = await req.json().catch(() => null);
    const destination =
      typeof body?.destination === "string"
        ? body.destination.trim()
        : typeof body?.to === "string"
        ? body.to.trim()
        : "";

    if (!destination) {
      return jsonResponse({ error: "Missing destination" }, 400);
    }

    const admin = createClient(supabaseUrl, serviceKey);

    const { data: newBalanceAfterDebit, error: debitErr } = await admin.rpc("debit_wallet", {
      p_user: user.id,
      p_amount: sessionFee,
    });

    if (debitErr) {
      const msg = debitErr.message || "Debit failed";
      const status = msg.includes("INSUFFICIENT_BALANCE") ? 402 : 409;
      return jsonResponse({ error: msg }, status);
    }

    const sessionId = crypto.randomUUID();
    const expiresAt = new Date(Date.now() + 5 * 60 * 1000).toISOString();

    return jsonResponse(
      {
        ok: true,
        session_id: sessionId,
        sip_domain: sipDomain,
        destination,
        expires_at: expiresAt,
        balance_after: newBalanceAfterDebit,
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

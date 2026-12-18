import { createClient } from "jsr:@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });

  try {
    const authHeader = req.headers.get("Authorization") ?? "";
    const supabaseUrl = Deno.env.get("SUPABASE_URL")!;
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY")!;
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
    const telnyxKey = Deno.env.get("TELNYX_API_KEY") ?? "";

    const userClient = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: authHeader } },
    });
    const { data: { user }, error: authErr } = await userClient.auth.getUser();
    if (authErr || !user) {
      return new Response(JSON.stringify({ error: "Unauthorized" }), { status: 401, headers: corsHeaders });
    }

    const body = await req.json();
    const { number_id, feature, enabled, value } = body ?? {};
    if (!number_id || !feature || typeof enabled !== "boolean") {
      return new Response(JSON.stringify({ error: "Missing parameters" }), { status: 400, headers: corsHeaders });
    }

    const { data: rpcRes, error: rpcErr } = await userClient.rpc("user_toggle_telnyx_feature", {
      p_number_id: number_id,
      p_feature: feature,
      p_enabled: enabled,
      p_value: value ?? null,
    });
    if (rpcErr) {
      return new Response(JSON.stringify({ error: rpcErr.message }), { status: 400, headers: corsHeaders });
    }

    // Apply provider configuration on Telnyx API if provider_number_id exists
    const admin = createClient(supabaseUrl, serviceKey);
    const { data: numRow } = await admin
      .from("telnyx_numbers")
      .select("provider_number_id, phone_number")
      .eq("id", number_id)
      .single();

    if (telnyxKey && numRow?.provider_number_id) {
      const pid = numRow.provider_number_id;
      if (feature === "forwarding") {
        await fetch(`https://api.telnyx.com/v2/phone_numbers/${encodeURIComponent(pid)}/voice`, {
          method: "PATCH",
          headers: { Authorization: `Bearer ${telnyxKey}`, "Content-Type": "application/json" },
          body: JSON.stringify({
            call_forwarding: {
              call_forwarding_enabled: enabled,
              forwards_to: enabled && value ? String(value).trim() : "",
              forwarding_type: "always",
            },
          }),
        }).catch(() => {});
      } else if (feature === "cnam") {
        await fetch(`https://api.telnyx.com/v2/phone_numbers/${encodeURIComponent(pid)}/voice`, {
          method: "PATCH",
          headers: { Authorization: `Bearer ${telnyxKey}`, "Content-Type": "application/json" },
          body: JSON.stringify({
            cnam_listing: {
              cnam_listing_enabled: enabled,
              cnam_listing_details: enabled && value ? String(value).trim().slice(0, 15) : "",
            },
          }),
        }).catch(() => {});
      }
    }

    return new Response(JSON.stringify({ ok: true, ...rpcRes }), {
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  } catch (e) {
    return new Response(JSON.stringify({ error: String(e?.message ?? e) }), {
      status: 500,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  }
});


import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-webhook-secret"
};
function jsonResponse(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
}
serve(async (req)=>{
  if (req.method === "OPTIONS") {
    return new Response("ok", {
      headers: corsHeaders
    });
  }
  try {
    const webhookSecret = Deno.env.get("FIVE_SIM_WEBHOOK_SECRET") ?? Deno.env.get("CRON_SECRET") ?? "";
    const providedSecret = req.headers.get("x-webhook-secret") ?? "";
    const same = (a, b)=>{
      if (a.length !== b.length) return false;
      let d = 0;
      for(let i = 0; i < a.length; i++)d |= a.charCodeAt(i) ^ b.charCodeAt(i);
      return d === 0;
    };
    if (!webhookSecret || !same(providedSecret, webhookSecret)) {
      return jsonResponse({
        error: "Forbidden"
      }, 403);
    }
    const body = await req.json().catch(()=>null);
    const activationId = typeof body?.activation_id === "string" ? body.activation_id.trim() : typeof body?.id === "string" || typeof body?.id === "number" ? String(body.id).trim() : "";
    const status = typeof body?.status === "string" ? body.status.trim().toUpperCase() : "";
    const smsCode = typeof body?.sms_code === "string" ? body.sms_code.trim() : "";
    if (!activationId || !status) {
      return jsonResponse({
        error: "Missing activation_id or status"
      }, 400);
    }
    const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    if (!supabaseUrl || !serviceKey) return jsonResponse({
      error: "Service is not configured"
    }, 503);
    const admin = createClient(supabaseUrl, serviceKey, {
      auth: {
        persistSession: false,
        autoRefreshToken: false
      }
    });
    const { error: insertErr } = await admin.from("five_sim_push_events").insert({
      activation_id: activationId,
      status,
      sms_code: smsCode,
      payload: body
    });
    if (insertErr) {
      // Duplicate event (unique violation 23505) -> acknowledge idempotently
      if (insertErr.code === "23505") {
        return jsonResponse({
          ok: true,
          status: "duplicate_ignored",
          activation_id: activationId
        }, 200);
      }
      return jsonResponse({
        error: "Failed to record webhook event",
        detail: insertErr.message
      }, 500);
    }
    return jsonResponse({
      ok: true,
      status: "recorded",
      activation_id: activationId
    }, 200);
  } catch (err) {
    return jsonResponse({
      error: err instanceof Error ? err.message : "Unexpected error"
    }, 500);
  }
});

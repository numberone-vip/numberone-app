import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST,OPTIONS",
};

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...cors, "Content-Type": "application/json" },
  });

const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: cors });
  }
  if (req.method !== "POST") {
    return json(405, { error: "Method not allowed" });
  }

  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) {
    return json(401, { error: "Unauthorized" });
  }

  const userClient = createClient(SUPABASE_URL, ANON_KEY, {
    global: { headers: { Authorization: authHeader } },
  });
  const { data: userData, error: authErr } = await userClient.auth.getUser();
  if (authErr || !userData?.user) {
    return json(401, { error: "Invalid session" });
  }

  const userId = userData.user.id;
  const admin = createClient(SUPABASE_URL, SERVICE_KEY);

  let body: Record<string, unknown> = {};
  try {
    body = await req.json();
  } catch {
    return json(400, { error: "Invalid JSON body" });
  }

  const action = String(body.action ?? "").trim();

  // 1) جلب خطوط SIP النشطة للمستخدم
  if (action === "get_sip_lines") {
    const { data: orders, error } = await admin
      .from("orders")
      .select("id, metadata, status, created_at")
      .eq("user_id", userId)
      .eq("status", "active");

    if (error) {
      return json(500, { error: "Failed to load SIP lines" });
    }

    const lines = (orders ?? [])
      .map((o: any) => {
        const m = o.metadata ?? {};
        return {
          phone_number: String(m.phone_number ?? ""),
          sip_username: String(m.sip_username ?? ""),
          sip_password: String(m.sip_password ?? ""),
          sip_domain: String(m.sip_domain ?? "sip.telnyx.com"),
        };
      })
      .filter((l: any) => l.phone_number && l.sip_username && l.sip_password);

    return json(200, { lines });
  }

  // 2) تمديد صلاحية رقم
  if (action === "extend_number") {
    const numberId = String(body.number_id ?? "").trim();
    const months = Number(body.months ?? 0);

    if (!numberId || ![1, 3, 6, 12].includes(months)) {
      return json(400, { error: "Invalid number_id or months (allowed: 1, 3, 6, 12)" });
    }

    const { data: order, error: orderErr } = await admin
      .from("orders")
      .select("id, user_id, metadata, status")
      .eq("id", numberId)
      .eq("user_id", userId)
      .single();

    if (orderErr || !order) {
      return json(404, { error: "Number order not found" });
    }

    const meta = (order.metadata ?? {}) as Record<string, unknown>;
    const monthlyPrice = Number(meta.monthly_price ?? 0);
    if (!Number.isFinite(monthlyPrice) || monthlyPrice <= 0) {
      return json(400, { error: "Number pricing unavailable" });
    }

    const discount = months === 3 ? 10 : months === 6 ? 15 : months === 12 ? 20 : 0;
    const cost = Math.round(monthlyPrice * months * (100 - discount)) / 100;

    // خصم الرصيد وتحديث الطلب وتسجيل العملية والتدقيق
    const { data: wallet, error: wErr } = await admin
      .from("wallets")
      .select("balance")
      .eq("user_id", userId)
      .single();

    if (wErr || !wallet || Number(wallet.balance) < cost) {
      return json(402, { error: "Insufficient balance" });
    }

    const newBalance = Number(wallet.balance) - cost;
    const currentExpiry = meta.expires_at ? new Date(String(meta.expires_at)) : new Date();
    const baseDate = currentExpiry > new Date() ? currentExpiry : new Date();
    baseDate.setMonth(baseDate.getMonth() + months);
    const newExpiry = baseDate.toISOString();

    await admin.from("wallets").update({ balance: newBalance }).eq("user_id", userId);
    await admin
      .from("orders")
      .update({ status: "active", metadata: { ...meta, expires_at: newExpiry } })
      .eq("id", order.id);

    await admin.from("transactions").insert({
      user_id: userId,
      amount: -cost,
      type: "number_extension",
      description: `Extended number for ${months} month(s)`,
    });

    await admin.from("audit_logs").insert({
      actor_id: userId,
      action: "extend_number",
      target_id: order.id,
      details: { months, discount_percent: discount, charged: cost, new_expires_at: newExpiry },
    });

    return json(200, {
      number_id: order.id,
      months,
      discount_percent: discount,
      charged: cost,
      new_balance: newBalance,
      new_expires_at: newExpiry,
    });
  }

  return json(400, { error: `Unknown action: ${action}` });
});

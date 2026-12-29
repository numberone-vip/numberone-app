// proxy-seller-late-scan: detects proxies delivered by the provider AFTER the order was refunded.
// Read-only for orders and wallets. Writes only to audit_logs (once per order) and alerts the admin.
import { createClient } from "npm:@supabase/supabase-js@2";
const PROVIDER_BASE = "https://proxy-seller.com/personal/api/v2";
const PROVIDER_TIMEOUT_MS = 15_000;
const LATE_WINDOW_MS = 7 * 86_400_000;
const RUN_BUDGET_MS = 90_000;
const LATE_EVENT = "late_delivery_after_refund";
const ERROR_CATEGORY = "PROXY_SELLER";
function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
}
async function reportError(admin, title, detail, userId = null) {
  try {
    await admin.rpc("log_service_error", {
      p_category: ERROR_CATEGORY,
      p_title: title,
      p_detail: detail,
      p_user_id: userId
    });
  } catch (e) {
    console.error("log_service_error failed", String(e));
  }
}
async function providerList(apiKey, proxyType, providerOrderId) {
  const ctrl = new AbortController();
  const timer = setTimeout(()=>ctrl.abort(), PROVIDER_TIMEOUT_MS);
  try {
    const res = await fetch(`${PROVIDER_BASE}/${encodeURIComponent(apiKey)}/proxy/list/${proxyType}?orderId=${encodeURIComponent(providerOrderId)}`, {
      method: "GET",
      headers: {
        Accept: "application/json"
      },
      signal: ctrl.signal
    });
    const payload = await res.json().catch(()=>null);
    if (!payload || payload.status !== "success" || !Array.isArray(payload.data?.items)) {
      return {
        ok: false,
        items: []
      };
    }
    return {
      ok: true,
      items: payload.data.items
    };
  } catch  {
    return {
      ok: false,
      items: []
    };
  } finally{
    clearTimeout(timer);
  }
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return json({
    ok: false,
    code: "METHOD_NOT_ALLOWED"
  }, 405);
  const syncSecret = req.headers.get("x-sync-secret") ?? "";
  const apiKey = Deno.env.get("PROXY_SELLER_API_KEY") ?? "";
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !serviceKey || !apiKey) return json({
    ok: false,
    code: "SERVER_MISCONFIGURED"
  }, 500);
  const admin = createClient(url, serviceKey, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  try {
    if (!syncSecret) return json({
      ok: false,
      code: "UNAUTHORIZED"
    }, 401);
    const { data: matches } = await admin.rpc("proxy_sync_secret_matches", {
      p_candidate: syncSecret
    });
    if (matches !== true) return json({
      ok: false,
      code: "UNAUTHORIZED"
    }, 401);
    const since = new Date(Date.now() - LATE_WINDOW_MS).toISOString();
    const { data: failed, error: readErr } = await admin.from("static_proxy_orders").select("id, user_id, proxy_type, provider_order_id, price_usdt").eq("status", "failed").not("provider_order_id", "is", null).gt("created_at", since).order("created_at", {
      ascending: false
    }).limit(200);
    if (readErr) {
      await reportError(admin, "فشل فحص التسليم المتأخر", readErr.message);
      return json({
        ok: false,
        code: "READ_FAILED"
      }, 500);
    }
    const candidates = failed ?? [];
    if (candidates.length === 0) return json({
      ok: true,
      checked: 0,
      alerted: 0,
      items: []
    });
    // Skip orders already logged so each order is alerted once.
    const ids = candidates.map((r)=>r.id);
    const { data: logged } = await admin.from("audit_logs").select("order_id").eq("event_type", LATE_EVENT).in("order_id", ids);
    const done = new Set((logged ?? []).map((r)=>r.order_id));
    const todo = candidates.filter((r)=>!done.has(r.id));
    // Shuffle so a run cut short by the time budget never starves the same orders.
    for(let i = todo.length - 1; i > 0; i--){
      const j = Math.floor(Math.random() * (i + 1));
      [todo[i], todo[j]] = [
        todo[j],
        todo[i]
      ];
    }
    const items = [];
    let alerted = 0;
    const started = Date.now();
    for (const row of todo){
      if (Date.now() - started > RUN_BUDGET_MS) break;
      const out = {
        order_id: row.id
      };
      const list = await providerList(apiKey, row.proxy_type, row.provider_order_id);
      if (!list.ok) {
        out.result = "lookup_failed_retry";
        items.push(out);
        continue;
      }
      const item = list.items.find((x)=>x?.ip || x?.ip_only) ?? null;
      if (!item) {
        out.result = "not_delivered";
        items.push(out);
        continue;
      }
      // Insert once: a repeated run hits the unique key and inserts nothing.
      const { data: inserted, error: insErr } = await admin.from("audit_logs").upsert({
        event_type: LATE_EVENT,
        order_id: row.id,
        user_id: row.user_id,
        provider_order_id: row.provider_order_id,
        details: {
          price_usdt: row.price_usdt,
          proxy_type: row.proxy_type,
          ip: item.ip_only ?? item.ip,
          note: "Provider delivered after the order was refunded. Verify with provider and reconcile manually."
        }
      }, {
        onConflict: "event_type,order_id",
        ignoreDuplicates: true
      }).select("id");
      if (insErr) {
        out.result = "log_failed_retry";
        out.error = insErr.message;
        items.push(out);
        continue;
      }
      if (inserted && inserted.length > 0) {
        alerted++;
        await reportError(admin, "تسليم متأخر لطلب تم استرداده (مراجعة يدوية مع المزود)", `order ${row.id} provider ${row.provider_order_id}`, row.user_id);
        out.result = "alerted";
      } else {
        out.result = "already_logged";
      }
      items.push(out);
    }
    return json({
      ok: true,
      checked: items.length,
      alerted,
      items
    });
  } catch (e) {
    const msg = e instanceof Error ? e.message : String(e);
    await reportError(admin, "خطأ في فحص التسليم المتأخر", msg.slice(0, 900));
    return json({
      ok: false,
      code: "INTERNAL"
    }, 500);
  }
});

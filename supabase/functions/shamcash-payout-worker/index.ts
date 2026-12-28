import { createClient } from "npm:@supabase/supabase-js@2";
const PAYOUT_SECRET = Deno.env.get("PAYOUT_SECRET");
const STUCK_MINUTES = 15;
const TABLE = "shamcash_payout_queue";
function safeEqual(a, b) {
  const enc = new TextEncoder();
  const x = enc.encode(a), y = enc.encode(b);
  let diff = x.length ^ y.length;
  for (let i = 0; i < Math.max(x.length, y.length); i++) diff |= (x[i] ?? 0) ^ (y[i] ?? 0);
  return diff === 0;
}
function reply(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json"
    }
  });
}
Deno.serve(async (req)=>{
  if (req.method !== "POST") return reply({
    error: "Method not allowed"
  }, 405);
  if (!PAYOUT_SECRET || !safeEqual(req.headers.get("X-Payout-Secret") ?? "", PAYOUT_SECRET)) {
    return reply({
      error: "Unauthorized"
    }, 401);
  }
  try {
    const body = await req.json().catch(()=>null);
    const url = Deno.env.get("SUPABASE_URL");
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!url || !serviceKey) throw new Error("Missing Supabase configuration");
    const db = createClient(url, serviceKey, {
      auth: {
        persistSession: false,
        autoRefreshToken: false
      }
    });
    const orderId = body?.exchange_order_id;
    switch(body?.action){
      case "claim_next":
        {
          // Retry if another worker takes the same row first
          for(let attempt = 0; attempt < 5; attempt++){
            const { data: next, error } = await db.from(TABLE).select("id").eq("status", "ready_for_payout").order("created_at", {
              ascending: true
            }).limit(1).maybeSingle();
            if (error) throw error;
            if (!next) return reply({
              status: "no_orders"
            });
            const { data: claimed, error: claimError } = await db.from(TABLE).update({
              status: "processing"
            }).eq("id", next.id).eq("status", "ready_for_payout").select("id, exchange_order_id, user_id, recipient_shamcash_account, amount_syp").maybeSingle();
            if (claimError) throw claimError;
            if (claimed) return reply({
              status: "claimed",
              order: claimed
            });
          }
          return reply({
            status: "claim_failed"
          });
        }
      case "confirm_sent":
        {
          const txId = String(body?.provider_tx_id ?? "").trim();
          if (!orderId || !txId) {
            return reply({
              error: "exchange_order_id and provider_tx_id required"
            }, 400);
          }
          const { data: updated, error } = await db.from(TABLE).update({
            status: "completed",
            provider_tx_id: txId
          }).eq("exchange_order_id", orderId).eq("status", "processing").select("id").maybeSingle();
          if (error?.code === "23505") {
            return reply({
              error: "provider_tx_id already used"
            }, 409);
          }
          if (error) throw error;
          if (!updated) {
            // Same confirmation sent twice is a success, not a failure
            const { data: row, error: readError } = await db.from(TABLE).select("status, provider_tx_id").eq("exchange_order_id", orderId).maybeSingle();
            if (readError) throw readError;
            if (row?.status !== "completed" || row.provider_tx_id !== txId) {
              return reply({
                error: "Order not in processing state",
                current: row?.status ?? null
              }, 409);
            }
          }
          return reply({
            status: "completed",
            exchange_order_id: orderId,
            provider_tx_id: txId
          });
        }
      // Only when it is certain that no money was sent
      case "mark_failed":
        {
          if (!orderId) return reply({
            error: "exchange_order_id required"
          }, 400);
          const { data: updated, error } = await db.from(TABLE).update({
            status: "failed"
          }).eq("exchange_order_id", orderId).eq("status", "processing").select("id").maybeSingle();
          if (error) throw error;
          if (!updated) return reply({
            error: "Order not in processing state"
          }, 409);
          console.warn("payout failed", orderId, body?.reason);
          return reply({
            status: "failed",
            exchange_order_id: orderId
          });
        }
      // For manual review. Never re-queued automatically.
      case "list_stuck":
        {
          const cutoff = new Date(Date.now() - STUCK_MINUTES * 60_000).toISOString();
          const { data, error } = await db.from(TABLE).select("exchange_order_id, amount_syp, updated_at").eq("status", "processing").lt("updated_at", cutoff);
          if (error) throw error;
          return reply({
            orders: data
          });
        }
      default:
        return reply({
          error: "Invalid action"
        }, 400);
    }
  } catch (error) {
    console.error("shamcash-payout-worker error", error);
    return reply({
      error: "Internal server error"
    }, 500);
  }
});

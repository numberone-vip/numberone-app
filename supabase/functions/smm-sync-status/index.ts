import { createClient } from 'npm:@supabase/supabase-js@2';
const db = createClient(Deno.env.get('SUPABASE_URL'), Deno.env.get('SUPABASE_SERVICE_ROLE_KEY'));
const map = {
  'pending': 'processing',
  'processing': 'processing',
  'in progress': 'in_progress',
  'completed': 'completed',
  'partial': 'partial',
  'canceled': 'canceled',
  'cancelled': 'canceled'
};
// smm_refund_order accepts 'partial_refund' (not 'partial') as the partial-refund status.
const refundStatusFor = (status)=>status === 'partial' ? 'partial_refund' : status;
Deno.serve(async (req)=>{
  const { data: ok } = await db.rpc('smm_check_cron', {
    p_secret: req.headers.get('x-cron-secret') ?? ''
  });
  if (ok !== true) return Response.json({
    error: 'unauthorized'
  }, {
    status: 401
  });
  const key = Deno.env.get('JAP_API_KEY') || Deno.env.get('SMM_API_KEY');
  if (!key) return Response.json({
    error: 'missing_key'
  }, {
    status: 500
  });
  const { data: orders, error } = await db.from('smm_orders').select('id,provider_order_id,quantity,total_cost').in('status', [
    'processing',
    'in_progress'
  ]).not('provider_order_id', 'is', null).order('updated_at').limit(500);
  if (error) return Response.json({
    error: error.message
  }, {
    status: 500
  });
  let updated = 0;
  const providerFailures = [];
  for(let i = 0; i < (orders ?? []).length; i += 100){
    const chunk = orders.slice(i, i + 100);
    const ids = chunk.map((o)=>o.provider_order_id).join(',');
    let res;
    let raw;
    try {
      res = await fetch('https://justanotherpanel.com/api/v2', {
        method: 'POST',
        body: new URLSearchParams({
          key,
          action: 'status',
          orders: ids
        }),
        signal: AbortSignal.timeout(30000)
      });
      raw = await res.text();
    } catch (e) {
      const reason = String(e?.message ?? e);
      console.error('JAP request failed', {
        batch_start: i,
        batch_size: chunk.length,
        reason
      });
      providerFailures.push({
        batch_start: i,
        status_code: null,
        reason: reason.slice(0, 200)
      });
      continue; // skip this batch, keep processing the rest
    }
    let data = null;
    let parseError = false;
    try {
      data = JSON.parse(raw);
    } catch  {
      parseError = true;
    }
    if (!res.ok || parseError) {
      console.error('JAP bad response', {
        batch_start: i,
        status_code: res.status,
        parse_error: parseError,
        raw_preview: raw.slice(0, 200)
      });
      providerFailures.push({
        batch_start: i,
        status_code: res.status,
        parse_error: parseError,
        raw_preview: raw.slice(0, 200)
      });
      continue; // skip this batch, keep processing the rest
    }
    for (const o of chunk){
      try {
        const s = data?.[String(o.provider_order_id)];
        const status = map[String(s?.status ?? '').toLowerCase()];
        if (!status) continue;
        const remains = s.remains == null ? null : Number(s.remains);
        const { error: updErr } = await db.from('smm_orders').update({
          start_count: s.start_count == null || s.start_count === '' ? null : Number(s.start_count),
          remains,
          updated_at: new Date().toISOString(),
          ...status === 'canceled' || status === 'partial' ? {} : {
            status
          }
        }).eq('id', o.id);
        if (updErr) throw updErr;
        if (status === 'canceled') {
          const { error: refErr } = await db.rpc('smm_refund_order', {
            p_order: o.id,
            p_status: refundStatusFor(status)
          });
          if (refErr) throw refErr;
        }
        if (status === 'partial') {
          const part = Math.min(Math.max(remains ?? 0, 0), o.quantity) / o.quantity;
          const { error: refErr } = await db.rpc('smm_refund_order', {
            p_order: o.id,
            p_status: refundStatusFor(status),
            p_amount: Math.floor(Number(o.total_cost) * part * 10000) / 10000
          });
          if (refErr) throw refErr;
        }
        updated++;
      } catch (e) {
        console.error('order update failed', {
          order_id: o.id,
          provider_order_id: o.provider_order_id,
          reason: String(e?.message ?? e)
        });
      }
    }
  }
  const { error: stuckErr } = await db.from('smm_orders').update({
    status: 'review',
    error_note: 'stuck pending'
  }).eq('status', 'pending').lt('created_at', new Date(Date.now() - 600000).toISOString());
  if (stuckErr) console.error('stuck pending update failed', {
    reason: stuckErr.message
  });
  return Response.json({
    updated,
    provider_failures: providerFailures
  });
});

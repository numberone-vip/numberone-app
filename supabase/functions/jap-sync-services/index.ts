import { createClient } from 'npm:@supabase/supabase-js@2';
const db = createClient(Deno.env.get('SUPABASE_URL'), Deno.env.get('SUPABASE_SERVICE_ROLE_KEY'));
const MARKUP = 2;
const TELEGRAM_REGULAR_PER_KIND = 12;
// If a sync would switch off more than this share of the currently active services, it stops and alerts.
const MAX_DEACTIVATE_SHARE = 0.2;
const platforms = [
  [
    'telegram',
    'تيليغرام',
    /telegram/i
  ],
  [
    'instagram',
    'إنستغرام',
    /instagram/i
  ],
  [
    'tiktok',
    'تيك توك',
    /tik\s?tok/i
  ],
  [
    'youtube',
    'يوتيوب',
    /youtube/i
  ],
  [
    'facebook',
    'فيسبوك',
    /facebook/i
  ]
];
const kinds = [
  [
    /follower/i,
    'متابعين'
  ],
  [
    /subscriber/i,
    'مشتركين'
  ],
  [
    /member/i,
    'أعضاء'
  ],
  [
    /reaction/i,
    'تفاعلات'
  ],
  [
    /like/i,
    'إعجابات'
  ],
  [
    /view/i,
    'مشاهدات'
  ],
  [
    /share/i,
    'مشاركات'
  ],
  [
    /comment/i,
    'تعليقات'
  ],
  [
    /watch/i,
    'ساعات مشاهدة'
  ],
  [
    /save/i,
    'حفظ المنشور'
  ]
];
// Default sell price for a provider rate (same rule as before: rate x 2, rounded up to 4 decimals).
const defaultSell = (rate)=>Math.ceil(rate * MARKUP * 10000 - 1e-6) / 10000;
async function alertAdmin(title, detail) {
  try {
    await db.rpc('log_service_error', {
      p_category: 'SMM_SYNC',
      p_title: title,
      p_detail: detail.slice(0, 900),
      p_user_id: null
    });
  } catch (e) {
    console.error('alert failed', String(e?.message ?? e));
  }
}
Deno.serve(async (req)=>{
  const { data: ok } = await db.rpc('smm_check_cron', {
    p_secret: req.headers.get('x-cron-secret') ?? ''
  });
  if (ok !== true) return Response.json({
    error: 'unauthorized'
  }, {
    status: 401
  });
  const key = Deno.env.get('JAP_API_KEY');
  if (!key) return Response.json({
    error: 'missing_key'
  }, {
    status: 500
  });
  const res = await fetch('https://justanotherpanel.com/api/v2', {
    method: 'POST',
    body: new URLSearchParams({
      key,
      action: 'services'
    }),
    signal: AbortSignal.timeout(60000)
  });
  const list = await res.json();
  if (!Array.isArray(list)) return Response.json({
    error: 'provider_error'
  }, {
    status: 502
  });
  // Current state, read before anything is written.
  const { data: existingRows, error: readErr } = await db.from('smm_services').select('service_id, sell_rate, sell_rate_is_custom, is_active');
  if (readErr) return Response.json({
    error: 'read_failed',
    detail: readErr.message
  }, {
    status: 500
  });
  const existing = new Map();
  for (const r of existingRows ?? [])existing.set(Number(r.service_id), r);
  const started = new Date().toISOString();
  const rows = [];
  const taken = {};
  list.sort((a, b)=>Number(a.rate) - Number(b.rate));
  for (const s of list){
    const p = platforms.find((x)=>x[2].test(`${s.category} ${s.name}`));
    const rate = Number(s.rate);
    if (!p || s.type !== 'Default' || !(rate > 0)) continue;
    const refill = s.refill === true;
    const known = (kinds.find((k)=>k[0].test(s.name)) ?? kinds.find((k)=>k[0].test(s.category)))?.[1];
    if (!refill) {
      if (p[0] !== 'telegram' || !known) continue;
      taken[known] = (taken[known] ?? 0) + 1;
      if (taken[known] > TELEGRAM_REGULAR_PER_KIND) continue;
    }
    const id = Number(s.service);
    const prev = existing.get(id);
    // A hand-set price is kept as is; only services on the default price follow the provider rate.
    const sellRate = prev?.sell_rate_is_custom === true ? Number(prev.sell_rate) : defaultSell(rate);
    const kind = known ?? 'تفاعل';
    rows.push({
      service_id: id,
      name: s.name,
      name_ar: `${kind} ${p[1]} (#${s.service})`,
      platform: p[0],
      category: kind,
      provider_rate: rate,
      sell_rate: sellRate,
      min_qty: Number(s.min),
      max_qty: Number(s.max),
      refill,
      cancel: !!s.cancel,
      is_active: true,
      synced_at: started
    });
  }
  if (!rows.length) return Response.json({
    error: 'no_matching_services'
  }, {
    status: 502
  });
  // Services that would be switched off by this sync: active before, absent from this run.
  const syncedIds = new Set(rows.map((r)=>Number(r.service_id)));
  const prevActiveIds = [
    ...existing.entries()
  ].filter(([, v])=>v.is_active === true).map(([id])=>id);
  const toDeactivate = prevActiveIds.filter((id)=>!syncedIds.has(id));
  const blocked = prevActiveIds.length > 0 && toDeactivate.length > prevActiveIds.length * MAX_DEACTIVATE_SHARE;
  for(let i = 0; i < rows.length; i += 500){
    const { error } = await db.from('smm_services').upsert(rows.slice(i, i + 500));
    if (error) return Response.json({
      error: error.message
    }, {
      status: 500
    });
  }
  if (blocked) {
    await alertAdmin('تم إيقاف تعطيل الخدمات في مزامنة JAP', `سيتم تعطيل ${toDeactivate.length} من ${prevActiveIds.length} خدمة فعالة (أكثر من ${MAX_DEACTIVATE_SHARE * 100}%). الخدمات لم تُعطّل، راجع القائمة عند المزود قبل إعادة المزامنة.`);
  } else if (toDeactivate.length > 0) {
    const { error } = await db.from('smm_services').update({
      is_active: false
    }).in('service_id', toDeactivate);
    if (error) return Response.json({
      error: error.message
    }, {
      status: 500
    });
  }
  // Change summary: only services whose price or active state changed.
  const priceChanged = [];
  const activated = [];
  const added = [];
  for (const r of rows){
    const id = Number(r.service_id);
    const prev = existing.get(id);
    if (!prev) {
      added.push(id);
      continue;
    }
    if (Math.abs(Number(prev.sell_rate) - Number(r.sell_rate)) > 1e-9) priceChanged.push(id);
    if (prev.is_active !== true) activated.push(id);
  }
  const deactivatedIds = blocked ? [] : toDeactivate;
  const sample = (ids)=>ids.slice(0, 15).join(', ') || '-';
  if (!blocked && (priceChanged.length || activated.length || added.length || deactivatedIds.length)) {
    await alertAdmin('ملخص مزامنة خدمات JAP', [
      `سعر متغيّر: ${priceChanged.length} (${sample(priceChanged)})`,
      `مفعّلة الآن: ${activated.length} (${sample(activated)})`,
      `خدمات جديدة: ${added.length} (${sample(added)})`,
      `معطّلة: ${deactivatedIds.length} (${sample(deactivatedIds)})`
    ].join('\n'));
  }
  return Response.json({
    total: list.length,
    synced: rows.length,
    deactivated: deactivatedIds.length,
    blocked,
    price_changed: priceChanged.length,
    activated: activated.length,
    added: added.length
  });
});

import { createClient } from 'npm:@supabase/supabase-js@2';
const SUPABASE_URL = Deno.env.get('SUPABASE_URL');
const SERVICE_KEY = Deno.env.get('SUPABASE_SERVICE_ROLE_KEY') || '';
const db = createClient(SUPABASE_URL, SERVICE_KEY, {
  auth: {
    persistSession: false
  }
});
/* ---------- Key rotation: GEMINI_API_KEY may hold several keys ---------- */ const GEMINI_KEYS = (Deno.env.get('GEMINI_API_KEY') || '').split(/[\s,;]+/).map((k)=>k.trim()).filter(Boolean);
const ROTATE_ON = new Set([
  429,
  401,
  403
]);
const DIMS = 768;
const MODELS = [
  'text-embedding-004',
  'gemini-embedding-001'
];
/* ---------- التفويض: ثلاثة مسارات فقط، كلها تتحقق من الهوية بشكل فعلي ---------- */ // verify_jwt is off because the database trigger calls this function with an internal secret
// (not a JWT), so the gateway JWT check would reject it. Every path is checked below instead.
async function authorize(req) {
  const token = (req.headers.get('authorization') || '').replace(/^Bearer\s+/i, '').trim();
  if (!token) return {
    ok: false
  };
  // 1) مفتاح الخدمة نفسه (مطابقة مباشرة فقط، بدون قراءة أي حقل من التوكن)
  if (SERVICE_KEY && token === SERVICE_KEY) return {
    ok: true,
    by: 'service_role'
  };
  // 2) السر الداخلي المستخدم من تريغر قاعدة البيانات notify_kb_embed
  const { data: internal, error: internalErr } = await db.rpc('kb_is_internal_token', {
    p_token: token
  });
  if (internalErr) return {
    ok: false
  };
  if (internal === true) return {
    ok: true,
    by: 'internal_sql'
  };
  // 3) مستخدم مسجّل يثبت أنه مسؤول عبر is_admin() (الخادم يتحقق من التوقيع)
  const { data: u, error: userErr } = await db.auth.getUser(token);
  if (userErr || !u?.user) return {
    ok: false
  };
  const userClient = createClient(SUPABASE_URL, SERVICE_KEY, {
    global: {
      headers: {
        Authorization: `Bearer ${token}`
      }
    },
    auth: {
      persistSession: false
    }
  });
  const { data: adm, error: admErr } = await userClient.rpc('is_admin');
  if (admErr || adm !== true) return {
    ok: false
  };
  return {
    ok: true,
    by: 'admin'
  };
}
/* يجرّب المفاتيح واحداً تلو الآخر، ويتجاوز المفتاح عند 429/401/403 */ async function embedWithRotation(text, taskType) {
  if (!GEMINI_KEYS.length) throw new Error('GEMINI_API_KEY is empty');
  const errors = [];
  for (const model of MODELS){
    for(let i = 0; i < GEMINI_KEYS.length; i++){
      try {
        // The key goes in a header, never in the URL, so it cannot end up in request logs.
        const res = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${model}:embedContent`, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'x-goog-api-key': GEMINI_KEYS[i]
          },
          body: JSON.stringify({
            model: `models/${model}`,
            content: {
              parts: [
                {
                  text
                }
              ]
            },
            taskType,
            outputDimensionality: DIMS
          })
,
    signal: AbortSignal.timeout(15000)
});
        if (res.ok) {
          const data = await res.json();
          const values = data?.embedding?.values ?? [];
          if (values.length === DIMS) return {
            values,
            model,
            keyIndex: i + 1
          };
          errors.push(`${model}#${i + 1}: bad dims ${values.length}`);
          break;
        }
        errors.push(`${model}#${i + 1}: http ${res.status}`);
        if (ROTATE_ON.has(res.status)) continue;
        break; // 400/404: النموذج غير متاح، جرّب التالي
      } catch (e) {
        errors.push(`${model}#${i + 1}: ${String(e?.message ?? e)}`);
      }
    }
  }
  throw new Error(errors.join(' | ') || 'embedding failed');
}
export function articleText(a) {
  return [
    a.title,
    (a.keywords ?? []).join(', '),
    a.content
  ].filter(Boolean).join('\n');
}
async function embedOne(a) {
  const { values, model, keyIndex } = await embedWithRotation(articleText(a), 'RETRIEVAL_DOCUMENT');
  const { error } = await db.from('support_knowledge_base').update({
    embedding: JSON.stringify(values),
    embedding_model: model,
    embedded_at: new Date().toISOString()
  }).eq('id', a.id);
  if (error) throw new Error(error.message);
  return {
    id: a.id,
    ok: true,
    model,
    key_index: keyIndex
  };
}
const json = (b, s = 200)=>new Response(JSON.stringify(b), {
    status: s,
    headers: {
      'Content-Type': 'application/json'
    }
  });
Deno.serve(async (req)=>{
  if (req.method !== 'POST') return json({
    error: 'method not allowed'
  }, 405);
  const auth = await authorize(req);
  if (!auth.ok) return json({
    error: 'unauthorized'
  }, 401);
  let body = {};
  try {
    body = await req.json();
  } catch  {}
  let query = db.from('support_knowledge_base').select('id,title,keywords,content');
  if (body.article_id) query = query.eq('id', body.article_id);
  else if (body.all === true) query = query.eq('is_active', true);
  else return json({
    error: 'article_id or all:true required'
  }, 400);
  const { data, error } = await query;
  if (error) return json({
    error: error.message
  }, 500);
  const results = [];
  for (const a of data ?? []){
    try {
      results.push(await embedOne(a));
    } catch (e) {
      results.push({
        id: a.id,
        ok: false,
        error: String(e?.message ?? e).slice(0, 500)
      });
    }
  }
  return json({
    authorized_by: auth.by,
    processed: results.length,
    keys_available: GEMINI_KEYS.length,
    results
  });
});

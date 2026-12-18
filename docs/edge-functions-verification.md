# توثيق نشر والتحقق من Edge Functions

- المشروع: `numberone-vip/numberone-app` (الفرع `lof`)
- مشروع Supabase: `rlxcsnposxvsyhwtmgbz`
- النشر: `deploy-bitcall-backend.yml` مع `--no-verify-jwt` على `bitcall-esim` و`bitcall-hlr` (التشغيل `50361732390`).
- `bitcall-esim` و`bitcall-hlr`: محميتان داخلياً بـ `requireUser` (`401 UNAUTHENTICATED` بدون جلسة، و`200 VALIDATION_ERROR` على `{}` مع `Bearer` صالح).
- `five-sim-push`: ترفض السر الخاطئ بـ `403 Forbidden`، وتُسجّل السر الصحيح بـ `200 recorded` وتمنع التكرار بـ `200 duplicate_ignored` عبر `public.five_sim_push_events`.

# التقرير الشامل للتدقيق الكامل ومقارنة قاعدة البيانات — Number One

نُفِّذت هذه المراجعة استجابةً للقضية رقم 67 في `numberone-vip/numberone-app`.
نطاق الفحص: مجلدات `app/` (تطبيق أندرويد Kotlin/Jetpack Compose)، و`supabase/` (الهجرات، ودوال Edge، والإعدادات)، و`backend/` (عقد الواجهة الخلفية)، و`.github/workflows/` (سلاسل CI/CD).
التاريخ: 2026-12-06 · الإصدار الحالي: `1.9.37` (versionCode 97).

> منهجية مهمة: التقرير يعتمد على (1) قراءة كاملة لشيفرة المستودع، و(2) تقارير الفحص المباشر السابقة المحفوظة داخل المستودع نفسه (`SUPABASE_LIVE_DRIFT_REPORT.md` بتاريخ 2026-11-21 و`ADMIN_LIVE_ALIGNMENT_REPORT.md`) التي فحصت قاعدة البيانات الحية للإنتاج (`rlxcsnposxvsyhwtmgbz`) بالقراءة فقط. لم يُنفَّذ أي DDL أو تعديل على قاعدة بيانات الإنتاج خلال هذا التدقيق.

---

## 1) ملخص تنفيذي

| الخطورة | العدد | خلاصة |
|---|---|---|
| حرجة (Critical) | 3 | تاريخ هجرات غير قابل لإعادة البناء، ملفات دوال Edge ثنائية تُحجب الشيفرات المصدرية، هجرات معلَّقة لم تُطبَّق على الإنتاج |
| عالية (High) | 4 | رسم Sham Cash غير مطبَّق آلياً، رسم الإيداع غير معلن للمستخدم، ملف APK منشور في المستودع، قصّ مبلغ الإيداع خلف الدالة |
| متوسطة (Medium) | 5 | سياسات RLS ناقصة على `app_settings`، دالة إيداع قديمة مفتوحة، مراجعات SQL معلّقة متناقضة، حجب الهجرات اللاحقة لملف هجرة قديم، كشف أعطال Edge بسبب أخطاء JSON |
| منخفضة (Low) | 5 | تحسينات صلاحيات، تحديثات اعتماديات، توثيق، تنظيف مهملات، أسماء غير متسقة |

لا يوجد تسريب لسرّ خدمة (service role) أو مفتاح 5SIM أو مفتاح Telnyx في الشيفرة؛ المفتاح المضمّن في التطبيق هو مفتاح قابل للنشر (publishable) وهو أمر مقصود، والحد الفاصل هو RLS. أبرز خطر فعلي هو عدم قابلية إعادة بناء قاعدة البيانات من المستودع وحده.

---

## 2) مقارنة قاعدة البيانات: `supabase/` مقابل الشيفرة والحالة الحية

### 2.1 انزياح سجل الهجرات (Critical)

سجل الهجرات على قاعدة البيانات الحية يحتوي **41 إدخالاً**، بينما مجلد `supabase/migrations/` يحتوي **6 ملفات فقط**:

- `20261120150000_add_virtual_numbers_5sim.sql`
- `20261121120000_admin_wallet_adjust.sql`
- `20261122100000_admin_wallet_ledger.sql`
- `20261122110000_draft_orders_txid_unique.sql`
- `20261122120000_admin_reset_subscription_access.sql`
- `20261202_update_telnyx_rates.sql`
- `20261205120000_virtual_numbers_latest_activation_filter.sql`

هجرات حية معروفة غير موجودة كمصدر فردي في المستودع (موثقة في `SUPABASE_LIVE_DRIFT_REPORT.md`):

- `20261120181738_add_virtual_numbers_5sim` (لاحظ اختلاف الطابع الزمني عن الملف المحلي `20261120150000`)
- `20261120182503_enable_pg_cron_pg_net_for_five_sim_push`
- `20261120234505_number_one_pricing_and_manual_service_wallet`
- `20261120234607_number_one_fivesim_attempt_pricing_hardening`
- `20261120234722_number_one_fix_sql_special_expressions`
- `20261120234901_number_one_services_admin_read_policy`

**المخاطر:**
- تشغيل `supabase db push` أو إعادة بناء بيئة جديدة من هذا المستودع سينتج مخططاً مختلفاً عن الإنتاج (أعمدة ودوال ناقصة).
- ملف `20261120150000_add_virtual_numbers_5sim.sql` ليس مطابقاً للحالة الحية: الجدول الحي `private.virtual_number_requests` يضم عمود `margin_percent_at_purchase`، والحي يضم جدول `private.virtual_number_request_attempts`، وتعريفات `virtual_numbers_reserve_wallet` و`virtual_numbers_commit_purchase` الحية تتضمن تتبّع المحاولات وحجز الهامش وقت الحجز — ولا شيء من ذلك في الملف المحلي.
- **عمود `is_hidden`:** الهجرة `20261205120000_virtual_numbers_latest_activation_filter.sql` تشير إلى `private.virtual_number_activations.is_hidden` دون أن يضيف هذا العمود أي هجرة في المستودع؛ يُرجَّح أنه أُضيف مباشرة على الحي. بدون توثيقه ستُفشل إعادة البناء عند تنفيذ الدالة.

**الإصلاح المطلوب:** استخدام `supabase/scripts/EXPORT_LIVE_SCHEMA.sql` لتصدير المخطط الحي كاملاً، وتوليد هجرة baseline موحّدة، ثم مطابقة الطوابع الزمنية قبل أي `db push`.

### 2.2 هجرات معلَّفة ولم تُطبَّق على الحي (Critical)

حسب `ADMIN_LIVE_ALIGNMENT_REPORT.md`، هذه الملفات موجودة في المستودع ولم تُطبَّق بعد على الإنتاج (ما لم يتغير ذلك بعد 2026-11-21):

- `20261121120000_admin_wallet_adjust.sql` — دوال `admin_adjust_wallet_balance` و`admin_list_admin_ids`
- `20261122100000_admin_wallet_ledger.sql` — `admin_list_wallet_transactions`
- `20261122110000_draft_orders_txid_unique.sql` — فهرس فريد لمرجع المعاملة على `public.orders`
- `20261122120000_admin_reset_subscription_access.sql` — `admin_reset_subscription_access`

التطبيق يستدعي هذه الدوال فعلاً (انظر 2.3)، لذا إن لم تُطبَّق بعد فكل مسار «ضبط المحفظة» و«سجل الحركات» و«تصفير كود الوصول» في شاشة المدير سيفشل بخطأ `function not found`. يجب التحقق من حالة الحي أولاً ثم تطبيقها أو إزالة الاستدعاء.

### 2.3 مطابقة استدعاءات RPC بين التطبيق وقاعدة البيانات

جرد كامل لاستدعاءات RPC من طبقة البيانات في التطبيق (`app/src/main/java/.../data/remote/`):

| RPC المستدعى من التطبيق | الحالة في الحي (حسب تقارير الفحص) | ملاحظة |
|---|---|---|
| `admin_update_payment_config` | مطابق بعد التصحيح | التطبيق يستخدم الآن `p_binance_address` و`p_sham_cash_account` فقط |
| `admin_upsert_service` | مطابق بعد التصحيح | حُذف `p_country` غير المدعوم، والمعرّف نصّ |
| `admin_add_subscription_for_user` | مطابق بعد التصحيح | استُبدلت `admin_assign_subscription` غير الموجودة |
| `admin_adjust_wallet_balance` / `admin_list_admin_ids` / `admin_list_wallet_transactions` / `admin_reset_subscription_access` | تعتمد على هجرات معلّقة (2.2) | قد تفشل إن لم تُطبَّق |
| `wallet_create_deposit_request_v2` | موجود | تُنشئ مبلغاً فريداً (base + لاحقة 4 منازل) |
| `wallet_create_deposit_request` (الإصدار الأول) | **ما زال مفتوحاً لأي مستخدم** | انظر 3.2 |
| `wallet_submit_deposit_tx` / `wallet_get_my_deposit_requests` / `wallet_get_my_summary` / `wallet_get_my_transactions` | موجودة | — |
| `wallet_create_sham_cash_topup_request` / `wallet_submit_sham_cash_topup_receipt` / `wallet_get_my_sham_cash_topups` | موجودة | الـ wrapper العام يستدعي الدالة الخاصة ثم قد يعتمد تلقائياً |
| `sham_auto_match_and_approve` | تُستدعى من Edge Function `sham-auto-webhook` فقط | تتطلب المرجع + المبلغ + العملة معاً |
| `apply_referral_code` / `get_my_referral_stats` / `get_or_create_my_referral_code` | موجودة | — |
| `get_or_claim_welcome_gift` | موجودة | — |
| `get_my_notifications` / `mark_my_notification_read` / `mark_all_my_notifications_read` / `count_my_unread_notifications` | موجودة | — |
| `get_payment_config` | موجودة | تقرأ من `app_settings` |
| `is_admin` | موجودة | تُستخدم للبوابة الأمامية فقط؛ التخويل الحقيقي داخل كل دالة |
| `create_order` / `submit_order_payment` / `submit_my_order_review` / `get_subscription` / `get_my_subscription_by_id` | موجودة | — |
| `transfer_wallet_balance` | موجودة | تحويل بين المحافظ مع قفل الصف |
| `get_telnyx_offer` / `get_user_telnyx_activity` / `admin_list_telnyx_overview` / `admin_update_telnyx_config` | موجودة | — |
| `check_email_available` | ملفها في `supabase/optional/check_email_available.sql` (غير هجرة) | التطبيق يتعامل مع غيابها بلباقة (اختيارية) |
| `bitcall_quote` | تُستدعى من التطبيق | يجب التحقق من وجودها على الحي (لم تُوثَّق في تقارير الحي) |

دوال تخدمها دوال Edge بصلاحية `service_role` (غير قابلة للاستدعاء المباشر من العملاء — سليم):

- `virtual_numbers_reserve_wallet`, `virtual_numbers_attach_provider_activation`, `virtual_numbers_commit_purchase`, `virtual_numbers_refund_wallet`, `virtual_numbers_get_my_activation`, `virtual_numbers_sync_activation`, `virtual_numbers_get_my_latest_activation`, `virtual_numbers_register_fcm_token`, `virtual_numbers_get_active_for_push`, `virtual_numbers_get_pricing_config`, `virtual_numbers_get_enabled_services`, `virtual_numbers_get_user_fcm_tokens`, `virtual_numbers_refund_stale_reservations`, `virtual_numbers_store_raw_response`
- `fcm_claim_notification_events`, `fcm_finish_notification_event`, `fcm_remove_invalid_token`, `five_sim_push_acquire_lock`, `five_sim_push_release_lock`
- `service_consume_rate_limit`, `service_verify_telnyx_renewal_cron_secret`, `service_telnyx_renew_number`, `service_queue_telnyx_expiry_notifications`, `service_telnyx_refund_purchase`, `service_telnyx_reserve_wallet`, `complete_telnyx_purchase`, `telnyx_unavailable_numbers`
- `charge_telnyx_outbound_sms`, `refund_telnyx_outbound_sms` (مع وصول مباشر لجداول `telnyx_config` و`telnyx_numbers` و`telnyx_outbound_messages`)
- `wallet_apply_verified_deposit`, `wallet_attach_matched_deposit` (الأخيرة `service_role` حصراً في الملف المطبَّق)

**فجوة توثيقية:** `bitcall_quote` ودوال `complete_telnyx_purchase` والـ RPCs الخاصة بـ Bitcall/SIP لا تقابلها هجرات في المستودع ولا توثيق في `backend/SUPABASE_VIRTUAL_NUMBERS.md`؛ أضِفها إلى الهجرة الأساسية (baseline) عند إنشائها.

### 2.4 حالة RLS والصلاحيات

سليم (مؤكد بالفحص الحي السابق):
- جداول `private.*` الخمس للأرقام الافتراضية: RLS مفعّل بلا سياسات، و`REVOKE ALL` من `public, anon, authenticated` — إغلاق افتراضي صحيح.
- `wallets`, `wallet_transactions`, `wallet_deposit_requests`: سياسات تحصر القراءة/الكتابة في صاحب الحساب.
- `telnyx_config`: بلا سياسات = مغلقة تماماً أمام العملاء.
- دوال المدير الثلاث: `anon` ممنوع، `authenticated` مسموح مع تحقق `private.is_admin()` داخل الدالة.

ملاحظات:
- `public.app_settings` — RLS مفعّل بلا سياسات. الوصول المقصود يمر عبر `get_payment_config` (security definer). سليم تصميمياً لكنه يظهر كتحذير في المستشار؛ وثِّق ذلك أو أضف سياسة قراءة مقيدة.
- `pg_net` مثبّت في `public` (تحذير مستشار) — أعد تثبيته في `extensions`.
- حماية كلمات المرور المسرّبة (leaked-password protection) معطّلة في إعدادات Auth — فعّلها.

### 2.5 تناقض رسوم Telnyx في الهجرات (Medium)

- `20261202_update_telnyx_rates.sql` يضبط `voice_rate_per_min = 0.70`.
- افتراضي واجهة التطبيق (`TelnyxGateway.kt`) هو `0.05` حتى تصل البيانات من `get_telnyx_offer`.
- القيم الحية تُقرأ من الجدول، فلا خطأ وظيفي، لكن وجود قيم متضاربة في المستودع يربك المراجعة. وثّق القيمة المرجعية في ملف واحد.

---

## 3) تدقيق التطبيق (`app/`)

### 3.1 إعدادات الاتصال والسرور

- `SupabaseClientProvider.kt` يضمّن المفتاح القابل للنشر (`sb_publishable_...`) — **مقبول**؛ الحد الأمني هو RLS وليس سرية المفتاح. رابط المشروع مطابق للمشروع الحي.
- لا يوجد `google-services.json` في الشيفرة (مستثنى في `.gitignore`، ويُستعاد في CI من `GOOGLE_SERVICES_JSON_BASE64`). سليم.
- لا يوجد أي مفتاح 5SIM أو Telnyx أو Binance في شيفرة العميل. سليم.

### 3.2 تدفقات المحفظة والإيداع (حسب `AUDIT_DEPOSITS_PRICING_AR.md` — لا تزال قائمة)

- **عالية:** رسم Binance الفعلي في `wallet_apply_verified_deposit` ليس 0.50 ثابتاً؛ يُقصّ المبلغ المضاف لعدد صحيح فيساوٍ الرسم الفعلي بين 0.50 و1.50. قرار مطلوب: ثابت أم مقصود.
- **عالية:** اعتماد Sham Cash بالدولار يدوي؛ شاشة المدير تستدعي `admin_approve_sham_cash_topup` بدل `admin_approve_deposit_request` فلا يُطرح الرسم آلياً.
- **عالية (قانونياً):** لا نصّ في التطبيق يُعلن رسم الإيداع قبل التأكيد.
- **متوسطة:** `wallet_create_deposit_request` (الإصدار الأول) ما زال قابلاً للتنفيذ من أي مستخدم مسجّل — يُفضّل `REVOKE` بعد التأكد من تحول كل النسخ إلى v2.
- **متوسطة:** الموافقة اليدوية بلا حد أقصى لكل عملية ولا موافقة ثانية.

### 3.3 مسار الأرقام الافتراضية 5SIM

- التسعير يُحسب في Edge Function من إعدادات الخادم، والتطبيق لا يرسل سعراً نهائياً — سليم.
- عقد الواجهة الموثّق في `backend/SUPABASE_VIRTUAL_NUMBERS.md` (أفعال catalog/quote/purchase/poll/request_next_sms/cancel/latest_activation/register_device_token) يطابق المصدر المعبأ في `supabase/functions/fivesim-api/index.ts`.
- الهجرة `20261205120000_...` تقصر نافذة «أحدث تنشيط» إلى 20 دقيقة مع إخفاء `is_hidden` — تحسين سلوكي سليم، لكن عمود `is_hidden` بلا هجرة مصدرية (انظر 2.1).

### 3.4 مسار Telnyx

- التطبيق يقرأ `get_telnyx_offer` والقيم الافتراضية معقولة للعرض فقط.
- شراء Telnyx يتم عبر `telnyx-order` Edge Function مع `service_telnyx_reserve_wallet` / `complete_telnyx_purchase` / `service_telnyx_refund_purchase` — الحجز والاسترداد عبر الخادم حصراً، سليم.
- استدعاءات صادرة: `telnyx-send-sms` يخصم ويسترد عبر `charge_telnyx_outbound_sms` / `refund_telnyx_outbound_sms` مباشرة من الجداول — تأكد أن هذه الدوال `security definer` بصلاحية `service_role` فقط.

### 3.5 واجهات المستخدم والتجربة

- شاشة المدير خمسية التبويبات (نظرة عامة، خدمات، طلبات، Sham Cash، مستخدمون) مع بطاقة ملخص مالي — متسقة مع دوال `admin_list_*`.
- `PaymentConfig.SHAM_CASH_ACCOUNT` فارغ عمداً حتى لا يُعرض حساب خاطئ — يجب ملؤه قبل الإصدار القادم إن كان مسار Sham Cash فعّالاً.
- `FeatureFlags.PROMO_CODES = false` — صحيح؛ `validate_promo_code` يعرض خصماً فقط دون تطبيقه فعلياً، وإظهاره كان سيضلّل المستخدم.
- التعريب (`values-ar/strings.xml` و`Translations.kt`) شامل، والخطوط Inter بخمسة أوزان — ضمن حد الأوزان المسموح.

### 3.6 نقطة انتباه أمنية في الاختبارات

اختبارات الوحدة تغطي: ErrorMapper وErrorPresentation وAppLog وSessionEvents وAdminRepositoryImpl وVirtualNumberRepositoryImpl وLogin/Admin/Feedback ViewModels — تغطية جيدة للطبقات الحرجة، ولا توجد اختبارات لمسار الدفع نفسه (تحسين مقترح).

---

## 4) تدقيق دوال Edge (`supabase/functions/`) — الخلفية

### 4.1 ملفات مصدر ثنائية مضغوطة (Critical — قابلية الصيانة)

سبعة من تسعة مصادر ليست نصاً عادياً بل حزم `ESZIP2` ثنائية (ملف واحد لكل دالة، بعضها ~8.9MB):

- `fivesim-api/index.ts`, `five-sim-push/index.ts`, `telnyx-send-sms/index.ts`, `verify-binance-deposit/index.ts`, `bitcall-sip-session/index.ts`, `telnyx-auto-renew/index.ts`, `telnyx-order/index.ts`

النتيجة: استحالة مراجعة الشيفرة أو فروقاتها (diff) من المستودع، وكل تعديل مستقبلي سيتطلب سحب المصدر من الحي يدوياً. النصّان الصريحان فقط: `sham-auto-webhook` و`telnyx-webhook` (وكلاهما جودة عالية: تحقق سرّ بزمن ثابت في الأول، وتحقق توقيع/رمز Telnyx في الثاني).

**الإصلاح:** استخراج المصدر النصي من الحي (`supabase functions download` أو نسخ من لوحة التحكم) وإعادة كتابة الملفات كنصّ، ثم نشر حصراً عبر CLI.

### 4.2 المصادقة والتخويل لكل دالة

| الدالة | المصادقة | الحكم |
|---|---|---|
| `fivesim-api` | `verify_jwt = true` + إعادة تحقق داخلية | سليم |
| `verify-binance-deposit` | `verify_jwt = true` + تحقق جلسة المستخدم قبل ربط الإيداع | سليم |
| `five-sim-push` | `verify_jwt = false` + سرّ cron خاص `FIVE_SIM_PUSH_CRON_SECRET` | سليم |
| `sham-auto-webhook` | `verify_jwt = false` + سرّ مشترك `SHAM_WEBHOOK_SECRET` بمقارنة زمن-ثابت، تحليل مرجع `NO-XXXX` ومبالغ مرشحة والسؤال للقاعدة | سليم؛ الأفضل لاحقاً تعقيد الـ regex بحدود |
| `telnyx-webhook` | توقيع Telnyx (Ed25519) + رمز webhook | سليم |
| `telnyx-auto-renew` | `service_verify_telnyx_renewal_cron_secret` | سليم بشرط وجود السرّ |
| `telnyx-order` / `telnyx-send-sms` / `bitcall-sip-session` | `verify_jwt = true` (حسب config القديم) | **تنبيه:** `supabase/config.toml` لا يذكر سوى 4 دوال؛ أضف جدولاً لكل دالة مع `verify_jwt` الصريح حتى لا يُنشر أي دالة بالإعدادات الافتراضية |

### 4.3 صلابة الأخطاء (Medium)

- `sham-auto-webhook`: أخطاء RPC تُعاد كـ 500 فدافع الإعادة قد يكرر الإرسال؛ النتيجة آمنة لأن الدالة الداخلية عديمة الأثر المزدوج (replay-safe عبر `replay`)، لكن الأفضل إرجاع 200 مع `status:"error"` للنتائج غير المؤقتة.
- تحليل مبالغ Sham Cash: يُرفض النص متعدد المبالغ (ambiguous_multiple_amounts) — سلوك حذر وسليم.

### 4.4 الأسرار المستخدمة (لا تظهر في الشيفرة، يجب توفرها في لوحة الأسرار)

`FIVESIM_API_KEY`, `TELNYX_API_KEY`, `TELNYX_CONNECTION_ID`, `TELNYX_PUBLIC_KEY`, `TELNYX_WEBHOOK_TOKEN`, `FIVE_SIM_PUSH_CRON_SECRET`, `SHAM_WEBHOOK_SECRET`, `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`. تحقق من ضبطها كلها قبل الإصدار القادم.

---

## 5) تدقيق CI/CD (`.github/workflows/`)

### 5.1 `unit-tests.yml` — سليم
تشغيل على كل push/PR، JDK 17، كاش Gradle، مهلة 30 دقيقة، ملخص نتائج Python، رفع تقارير. جيد.

### 5.2 `build-debug-test.yml` — سليم
يدوي فقط (workflow_dispatch)، يبني debug APK ويجري اختبارات الوحدة. لا أخطاء.

### 5.3 `build-release.yml` — إجراءات تحتاج تحسين (Medium/High)

سليم: استرجاع `google-services.json` والـ keystore من أسرار GitHub، تشغيل اختبارات قبل البناء، مزامنة `docs/version.json` آلياً من Gradle.

الملاحظات:
- **عالية:** `docs/NumberOne.apk` (5.8MB) ملتزم في المستودع، وكل إصدار يضيف تحديداً جديداً عبر `git push` — تضخّم المستودع بلا حاجة؛ الأفضل النشر عبر Releases أو Pages بدون تاريخ APKs.
- **متوسطة:** `git reset --soft origin/main` قبل الالتزام يلغي الالتزامات غير المدفوعة وقتها — سلوك هش إن تزامن دفع مطور؛ استخدم مسار عمل Pages منفصلاً.
- **متوسطة:** الإصدار يُبنى على push إلى `main` مباشرة — يُفضّل الربط بوسم `v*` لتقليل الإصدارات العارضة.
- **منخفضة:** `python3` مستخدم دون تثبيت صريح (متوفر على عدّاءات ubuntu، مقبول).

### 5.4 غياب فحوص قاعدة البيانات في CI (Medium)

لا يوجد أي workflow يتحقق من صحة ملفات SQL (`sqlfluff` أو تشغيل هجرات على Postgres مؤقت عبر `supabase db reset` في CI أو حاوية postgres). إضافة خطوة بسيطة تكشف أخطاء الصياغة قبل الوصول للإنتاج.

---

## 6) سجل النتائج الكامل حسب الخطورة

### حرجة (Critical)

| # | النتيجة | الموقع | الإجراء |
|---|---|---|---|
| C1 | سجل الهجرات الحية (41) أكبر بكثير من المستودع (6)؛ إعادة البناء من المستودع ستنتج مخططاً خاطئاً | `supabase/migrations/` | إنشاء هجرة baseline من `EXPORT_LIVE_SCHEMA.sql` ومطابقة الطوابع الزمنية قبل أي `db push` |
| C2 | المصدر المعبأ لسبع دوال Edge ثنائي (ESZIP2) — لا مراجعة ولا فرق (diff) ممكن | `supabase/functions/*/index.ts` | استخراج المصدر النصي من الحي وإعادة الالتزام به |
| C3 | هجرات المدير الأربع (`admin_wallet_adjust`, `admin_wallet_ledger`, `draft_orders_txid_unique`, `admin_reset_subscription_access`) معلّقة ولم تُطبَّق (حسب آخر فحص) والتطبيق يستدعيها | `supabase/migrations/` | التحقق من الحي ثم تطبيقها أو تعليق الاستدعاءات |

### عالية (High)

| # | النتيجة | الموقع | الإجراء |
|---|---|---|---|
| H1 | رسم Sham Cash بالدولار لا يُطرح آلياً؛ يعتمد على تذكّر المدير | شاشة المدير → `admin_approve_sham_cash_topup` | احسب المبلغ المعتمد على الخادم من المبلغ المدفوع فقط |
| H2 | رسم الإيداع (Binance) غير معلن للمستخدم قبل التأكيد | شاشات الإيداع | أظهر «المبلغ الذي سيصل» قبل التأكيد |
| H3 | الرسم الفعلي لإيداع Binance يتراوح 0.50–1.50 بسبب القصّ — غير مطابق للمعلن | `wallet_apply_verified_deposit` | قرار: إزالة القصّ أو إعلانه |
| H4 | APK بثبات ملتزم في المستودع مع تضخم متراكم | `docs/NumberOne.apk` | انقل النشر إلى Releases |

### متوسطة (Medium)

| # | النتيجة | الموقع | الإجراء |
|---|---|---|---|
| M1 | عمود `is_hidden` وجدول المحاولات و`margin_percent_at_purchase` غير موثقة بهجرة مصدرية | `20261205120000_...sql`, `20261120150000_...sql` | ضمّنها في الـ baseline |
| M2 | دالة الإيداع القديمة `wallet_create_deposit_request` مفتوحة لأي مستخدم | الحي | `REVOKE` بعد التأكد من التحول للإصدار الثاني |
| M3 | `PENDING_REVIEW_config_services_subscriptions.sql` متناقض (نص كود وصول عادي مقابل `access_code_hash`) ومعلّق دون حسم | `supabase/optional/` | احسم: طبّق المعدَّل أو احذفه |
| M4 | `supabase/config.toml` يذكر 4 دوال فقط من 9؛ الدوال الأخرى ستنشر بالإعدادات الافتراضية | `supabase/config.toml` | أضف جدولاً لكل دالة مع `verify_jwt` صريح |
| M5 | لا فحص SQL في CI | `.github/workflows/` | أضف خطوة تدقيق SQL |

إضافة متوسطة: تضارب قيمة `voice_rate_per_min` (0.70 في الهجرة مقابل 0.05 افتراضي الواجهة) — توثيق مرجع واحد.

### منخفضة (Low)

| # | النتيجة | الإجراء |
|---|---|---|
| L1 | `pg_net` في `public` | أعد تثبيته في `extensions` |
| L2 | حماية كلمات المرور المسرّبة معطّلة | فعّلها في إعدادات Auth |
| L3 | `check_email_available` غير هجرة رسمية | ضمّها للهجرات أو وثّقها كاختيارية |
| L4 | `HARDEN_VIRTUAL_NUMBER_RPC_ACL_REVIEW_ONLY.sql` معلّق | طبّقه بعد التحقق (الحي مقيّد لـ `service_role` أصلاً) |
| L5 | `PaymentConfig.SHAM_CASH_ACCOUNT` فارغ | املأه قبل تفعيل المسار، أو أبقِ إخفاءه مقصوداً وموثقاً |

### ما ثبت وسلمته المراجعة

- تسلسل المحفظة (`wallets` + `wallet_transactions`) مع `balance_after` وقفل الصف والأقفال الاستشارية (advisory locks) في مسار 5SIM — تصميم متين ضد التكرار.
- عديم التأثير المزدوج (idempotency) في `admin_adjust_wallet_balance` (فحص `reference_id` قبل التنفيذ) و`sham_auto_match_and_approve` (كشف replay).
- أكواد الوصول للخدمات تُخزَّن هشاً SHA-256 فقط، ولا نص عادي.
- فصل `private` عن `public` مع `REVOKE` صريح و`search_path = ''` في كل الدوال المكتوبة — يجنب ثغرات search_path.
- التحقق الحدي في دوال Edge (جلسة المستخدم، سرّ cron، توقيع Telnyx، سرّ webhook بزمن ثابت).
- CI يشغّل اختبارات الوحدة قبل بناء الإصدار، و`version.json` يتزامن آلياً.

---

## 7) خطة الإصلاح المقترحة (للـ Pull Request القادم)

1. **الأساس أولاً:** تصدير المخطط الحي بـ `EXPORT_LIVE_SCHEMA.sql`، توليد هجرة baseline تشمل كل الدوال والأعمدة اليتيمة (`is_hidden`, `margin_percent_at_purchase`, جدول المحاولات، `bitcall_*`, دوال Telnyx).
2. **حسم المعلّق:** التحقق من حالة الهجرات الأربع المعلّقة على الحي، ثم تطبيقها أو حذف استدعائها من التطبيق.
3. **مصادر دوال Edge نصياً:** استخراج المصادر السبعة من الحي والالتزام بها، وإكمال `config.toml` بجدول لكل دالة.
4. **تسعير موحّد:** قرار الرسم الواحد (مدفوع → معتمد على الخادم) وتطبيقه على المسارات الثلاثة وإعلانه في الواجهة.
5. **تنظيف:** إلغاء الدالة القديمة، نقل APK إلى Releases، تحديث Telnyx rate المرجعي، تثبيت فحص SQL في CI.

---

*انتهى التقرير — وُلِّد استجابة للقضية #67. جميع الفحوص على قاعدة بيانات الإنتاج كانت بالقراءة فقط عبر تقارير الفحص الموثقة داخل المستودع، ولم يُعدَّل أي شيء في الإنتاج.*

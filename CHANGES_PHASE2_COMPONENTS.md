# المرحلة 2: المكونات المشتركة

## التعديلات
- `core/theme/Color.kt`: إضافة رموز مسماة لألوان الحالة (نجاح/تحذير/خطر لكل وضع) ولون النص الداكن على الذهبي. القيم مطابقة للقيم السابقة بالضبط.
- `core/components/NumberOneComponents.kt`: الدوال `successColor` و`warningColor` و`dangerColor` و`ToneButton` تستخدم الرموز بدل الأرقام الثابتة. لا تغيير مرئي.
- حذف `core/components/CommonComponents.kt` لأن دوالّه الأربع (`NumberOneLoading` و`NumberOneError` و`NumberOneSectionTitle` و`NumberOneInfoRow`) غير مستخدمة في أي مكان.

## ما لم يتغير (بشكل مقصود)
- توقيعات كل الدوال المستخدمة في الشاشات، فلا تنكسر أي شاشة.
- نظام الترجمة `Translations.kt`.
- المنطق والوظائف.

## ما تبقّى من الألوان الثابتة (للمراحل القادمة)
- `presentation/screens/auth/AuthComponents.kt`: 15 موضعاً.
- `PaymentComponents.kt`: ألوان علامتي Binance وSham Cash التجارية (مقصودة).
- شاشات متفرقة: نحو 5 مواضع.

## التحقق
- توازن الأقواس لا يعطي نتيجة نظيفة في ثلاثة ملفات بسبب أقواس داخل النصوص، وهي مطابقة للنسخة الأصلية بالعدد نفسه.
- لا توجد مراجع متبقية للملف المحذوف.
- لم يُنفذ `assembleDebug` لعدم توفر Android SDK. يجب تشغيله قبل الدمج.

package com.numberone.numberone.data.remote.calls

import com.numberone.numberone.core.error.AppLocale

/** رسالة قصيرة للمستخدم بدل الخطأ التقني (بدون روابط أو ترويسات) */
internal fun callErrorMessage(raw: String?): String {
    val text = raw.orEmpty()
    val server = Regex("\"error\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)
    val e = (server ?: text.substringBefore("URL:")).trim()
    val l = e.lowercase()
    fun say(ar: String, en: String) = if (AppLocale.isArabic) ar else en
    return when {
        "no active call session" in l -> say("لم تُفتح جلسة الاتصال، حاول مرة أخرى.", "The call session did not open, please try again.")
        "hourly" in l -> say("وصلت للحد المسموح من المحاولات، حاول بعد ساعة.", "Hourly limit reached, try again later.")
        "authentication" in l || "expired session" in l -> say("انتهت الجلسة، سجّل الدخول من جديد.", "Session expired, please sign in again.")
        "inactive" in l -> say("الحساب غير مفعّل.", "This account is inactive.")
        "caller_id" in l -> say("رقم المتصل المختار غير متاح.", "The selected caller number is unavailable.")
        "رصيدك" in e || "رقم الوجهة" in e || "سعر الاتصال" in e || "الخادم" in e -> e
        "486" in l || "busy" in l -> say("الرقم مشغول.", "The number is busy.")
        "timed out" in l || "unable to resolve" in l || "failed to connect" in l || "connection" in l ->
            say("تعذّر الاتصال، تحقق من الإنترنت أو أوقف الـ VPN.", "Connection failed. Check your internet or turn off the VPN.")
        else -> say("الخدمة غير متاحة حالياً، حاول لاحقاً.", "Calling is unavailable right now, try later.")
    }
}

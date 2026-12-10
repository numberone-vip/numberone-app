package com.numberone.numberone.core.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object ErrorSanitizer {
    fun toArabicMessage(throwable: Throwable?, fallback: String = "تعذّر إتمام العملية، يرجى المحاولة مرة أخرى."): String {
        return toArabicMessage(throwable?.message, fallback)
    }

    fun toArabicMessage(raw: String?, fallback: String = "تعذّر إتمام العملية، يرجى المحاولة مرة أخرى."): String {
        if (raw.isNullOrBlank()) return fallback
        var clean: String = raw
        for (marker in listOf("\nCode:", "Code:", "\nHint:", "Hint:", "\nDetails:", "Details:", "\nURL:", "URL:")) {
            clean = clean.substringBefore(marker)
        }
        clean = clean.trim()

        val extracted = runCatching {
            val start = clean.indexOf('{')
            val end = clean.lastIndexOf('}')
            if (start != -1 && end > start) {
                val obj = Json.parseToJsonElement(clean.substring(start, end + 1)).jsonObject
                obj["message"]?.jsonPrimitive?.content
                    ?: obj["error"]?.jsonPrimitive?.content
                    ?: obj["msg"]?.jsonPrimitive?.content
            } else null
        }.getOrNull() ?: clean

        val lower = extracted.lowercase()
        return when {
            extracted.any { it in '\u0600'..'\u06FF' } && !lower.contains("http") && !lower.contains("code:") -> extracted
            "insufficient_balance" in lower || "insufficient wallet" in lower || "insufficient balance" in lower ->
                "رصيد محفظتك غير كافٍ لإتمام هذه العملية، يرجى شحن الرصيد أولاً."
            "number_not_found" in lower || "not found" in lower ->
                "البيانات أو الرقم المطلوب غير موجود."
            "unauthorized" in lower || "jwt" in lower || "not authenticated" in lower || "sign in" in lower ->
                "انتهت جلسة تسجيل الدخول، يرجى إعادة فتح التطبيق."
            "price_changed" in lower ->
                "تغيّر السعر للتو لدى المزوّد، يرجى تحديث الصفحة والمحاولة مجدداً."
            "product_unavailable" in lower || "price_not_available" in lower || "unavailable" in lower ->
                "هذه الباقة غير متوفرة حالياً، يرجى اختيار باقة أو دولة أخرى."
            "timeout" in lower || "unable to resolve host" in lower || "failed to connect" in lower || "network" in lower ->
                "تعذّر الاتصال بالخادم، تحقق من اتصال الإنترنت وحاول مجدداً."
            "invalid" in lower || "missing parameters" in lower || "22p02" in lower ->
                "البيانات المدخلة غير صحيحة، يرجى التحقق والمحاولة مجدداً."
            else -> fallback
        }
    }
}

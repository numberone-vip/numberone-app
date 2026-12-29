package com.numberone.numberone.config

object LedgerTextSanitizer {
    private val providerRegex = Regex(
        """(?i)\b(telnyx|bitcall|proxy-?seller|waha|5sim|smm)\b"""
    )

    fun sanitizeUserDescription(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return "عملية مالية"

        val lower = text.lowercase()
        return when {
            "reconcile" in lower && "smm" in lower -> "تسوية فروقات رصيد الخدمات"
            "telnyx" in lower && ("call" in lower || "voice" in lower) -> "مكالمة صوتية دولية"
            "bitcall" in lower -> "مكالمة صوتية"
            "esim" in lower -> "باقة eSIM"
            "proxy" in lower -> "خدمة بروكسي"
            else -> text
                .replace(providerRegex, "")
                .replace(Regex("""\([^)]*->[^)]*\)"""), "")
                .replace(Regex("""\s{2,}"""), " ")
                .trim(' ', '-', '•', ':')
                .ifEmpty { "عملية مالية" }
        }
    }
}

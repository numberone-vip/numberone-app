package com.numberone.numberone.core.diagnostics

object DiagnosticsRedactor {
    private val bearerRegex = Regex("""(?i)(bearer\s+)[A-Za-z0-9\-._~+/]+=*""")
    private val jwtRegex = Regex("""eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
    private val secretKeyRegex = Regex("""(?i)(api[_-]?key|token|secret|password|authorization|apikey)\s*[:=]\s*[^\s,;"]+""")
    private val phoneRegex = Regex("""\+?\d{8,15}""")

    fun redact(input: String?): String {
        if (input.isNullOrBlank()) return ""
        return input
            .replace(bearerRegex, "$1[REDACTED]")
            .replace(jwtRegex, "[JWT_REDACTED]")
            .replace(secretKeyRegex, "$1=[REDACTED]")
            .replace(phoneRegex, "[PHONE_REDACTED]")
            .take(1200)
    }
}

package com.numberone.numberone.core.log

/**
 * Minimal logging facade. Errors that are intentionally swallowed must go through here
 * so they are visible in logcat instead of disappearing silently.
 *
 * Never pass tokens, passwords or request bodies as [message].
 * Exception messages are sanitized before they are printed: URLs, bearer tokens, JWTs,
 * API keys, credential parameters, e-mail addresses and phone numbers are redacted.
 */
object AppLog {
    enum class Level { WARN, ERROR }

    private const val MAX_DETAIL_CHARS = 300

    private val URL_REGEX = Regex("""https?://[^\s"'<>)]+""")
    private val BEARER_REGEX = Regex("""(?i)bearer\s+[A-Za-z0-9._\-]+""")
    private val JWT_REGEX = Regex("""eyJ[A-Za-z0-9_\-]*\.[A-Za-z0-9_\-]*\.[A-Za-z0-9_\-]*""")
    private val SUPABASE_KEY_REGEX = Regex("""sb_(publishable|secret)_[A-Za-z0-9_\-]+""")
    private val CREDENTIAL_PARAM_REGEX = Regex(
        """(?i)(token|apikey|api_key|password|passwd|secret|access_token|refresh_token|authorization)(["']?\s*[:=]\s*["']?)[^\s"',}&]+"""
    )
    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val PHONE_REGEX = Regex("""\+?\d{7,}""")

    /** Removes secrets and personal data from free text. Safe to call on any string. */
    fun sanitize(text: String?): String? {
        if (text == null) return null
        var s = text
        s = URL_REGEX.replace(s, "[url]")
        s = BEARER_REGEX.replace(s, "Bearer [redacted]")
        s = JWT_REGEX.replace(s, "[jwt]")
        s = SUPABASE_KEY_REGEX.replace(s, "[key]")
        s = CREDENTIAL_PARAM_REGEX.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + "[redacted]" }
        s = EMAIL_REGEX.replace(s, "[email]")
        s = PHONE_REGEX.replace(s) { m -> "***" + m.value.takeLast(4) }
        return if (s.length > MAX_DETAIL_CHARS) s.take(MAX_DETAIL_CHARS) + "…" else s
    }

    @Volatile
    var sink: (Level, String, String, Throwable?) -> Unit = { level, tag, message, t ->
        val detail = t?.let { ":: ${it::class.simpleName}: ${sanitize(it.message)}" } ?: ""
        System.err.println("[$level][$tag] ${sanitize(message)}$detail")
    }

    fun warn(tag: String, message: String, t: Throwable? = null) = sink(Level.WARN, tag, message, t)
    fun error(tag: String, message: String, t: Throwable? = null) = sink(Level.ERROR, tag, message, t)


    fun redact(raw: String?): String? {
        if (raw == null) return null
        var s = raw
        s = BEARER_REGEX.replace(s, "Bearer [redacted]")
        s = JWT_REGEX.replace(s, "[jwt]")
        s = SUPABASE_KEY_REGEX.replace(s, "[key]")
        s = CREDENTIAL_PARAM_REGEX.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + "[redacted]" }
        s = EMAIL_REGEX.replace(s, "[email]")
        s = PHONE_REGEX.replace(s) { m -> "***" + m.value.takeLast(4) }
        return s
    }
}

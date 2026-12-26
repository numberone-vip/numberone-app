package com.numberone.numberone.core.error

import com.numberone.numberone.core.localization.AppLanguage
import com.numberone.numberone.core.localization.AppStrings
import kotlinx.serialization.SerializationException
import io.ktor.client.plugins.ClientRequestException
import java.io.IOException

/**
 * App-wide language flag used when producing user-facing text outside Compose.
 * MainActivity keeps it in sync with the language the user selected.
 */
object AppLocale {
    /** True while Arabic is the selected UI language (driven by AppStrings). */
    val isArabic: Boolean get() = AppStrings.language == AppLanguage.ARABIC
}

/**
 * Single entry point for turning throwables into user-facing messages.
 *
 * - [classify] is pure: no locale, no Android. It is what unit tests exercise.
 * - [toUserMessage] keeps the historical signature used by existing callers.
 * Raw URLs, headers, JSON bodies and stack traces are never returned to the UI.
 */
object ErrorMapper {

    fun classify(error: Throwable?): AppError {
        if (error == null) return AppError.Unknown
        if (error is AppException) return error.error
        if (error is UserFacingException) return AppError.Localized(error.message.orEmpty())
        // Real HTTP 401 is the authoritative session-expiry signal.
        if (isHttp401(error)) return AppError.SessionExpired

        val raw = stripTechnical(error.message.orEmpty())
        val lower = raw.lowercase()

        return when {
            error is SerializationException -> AppError.ServerResponse
            error is IOException -> AppError.Network
            // Messages written in Arabic by this app (validation) are already user-facing.
            containsArabic(raw) -> AppError.Localized(raw)
            "no stock" in lower || "out of stock" in lower -> AppError.NoStock
            "insufficient" in lower -> AppError.InsufficientBalance
            "payment not confirmed" in lower || "reconcil" in lower ||
                "persistence is pending" in lower || "retained" in lower -> AppError.PendingReview
            "already used with different" in lower -> AppError.DuplicateRequest
            "still pending" in lower -> AppError.PendingOrderExists
            "pending payment order" in lower -> AppError.PendingOrderExists
            "too many orders" in lower -> AppError.TooManyPendingOrders
            "cannot accept payment" in lower -> AppError.OrderExpired
            "activation not found" in lower -> AppError.NotFound
            "wallet not found" in lower -> AppError.WalletMissing
            "service not found" in lower || "price is unavailable" in lower -> AppError.ServiceUnavailable
            "order_under_review" in lower -> AppError.OrderUnderReview
            "order_rejected" in lower -> AppError.OrderRejected
            "receipt file not found" in lower -> AppError.ReceiptMissing
            "payment is not configured" in lower -> AppError.PaymentUnavailable
            "failed (4" in lower -> AppError.ProviderUnavailable
            "invalid login" in lower || "invalid_credentials" in lower -> AppError.InvalidCredentials
            "email not confirmed" in lower -> AppError.EmailNotConfirmed
            "already registered" in lower || "already exists" in lower || "user_already_exists" in lower ->
                AppError.EmailAlreadyRegistered
            ("weak" in lower && "password" in lower) || "password should" in lower -> AppError.WeakPassword
            "rate limit" in lower || "too many" in lower || "over_request_rate_limit" in lower -> AppError.RateLimited
            "jwt" in lower || "not authenticated" in lower || "refresh_token" in lower ||
                "invalid or expired session" in lower || "authentication required" in lower -> AppError.SessionExpired
            "at least 2" in lower || "minimum deposit" in lower || "must be at least" in lower -> AppError.Localized(
                if (AppLocale.isArabic) "الحد الأدنى للإيداع هو 2.00 USDT (أو ما يعادله بالليرة السورية)."
                else "Minimum deposit is 2.00 USDT (or equivalent in SYP)."
            )
            "already used" in lower || "duplicate transaction" in lower || "duplicate reference" in lower -> AppError.Localized(
                if (AppLocale.isArabic) "رقم العملية أو الإيصال مستخدم مسبقاً في طلب آخر."
                else "This transaction ID or receipt has already been used."
            )
            "expired" in lower && "deposit" in lower -> AppError.Localized(
                if (AppLocale.isArabic) "انتهت صلاحية طلب الإيداع، يُرجى إنشاء طلب جديد."
                else "This deposit request has expired. Please create a new one."
            )
            "amount" in lower && ("invalid" in lower || "positive" in lower || "greater than" in lower) -> AppError.Localized(
                if (AppLocale.isArabic) "المبلغ المُدخل غير صالح، يُرجى إدخال مبلغ صحيح."
                else "Invalid amount entered. Please enter a valid amount."
            )
            "rejection reason" in lower || "between 3 and 500" in lower -> AppError.Localized(if (AppLocale.isArabic) "أدخل سبب الرفض (3 أحرف على الأقل)" else "Rejection reason must be 3–500 characters")
            else -> AppError.Unknown
        }
    }

    fun toUserMessage(error: Throwable?): String = classify(error).message(AppLocale.isArabic)

    /** Keeps only the server's own message: drops request URL, headers and JSON wrapper. */
    fun stripTechnical(raw: String): String {
        val server = Regex("\"(?:error|message)\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1)
        return (server ?: raw.substringBefore("URL:").substringBefore("Headers:")).trim()
    }

    private fun isHttp401(error: Throwable): Boolean =
        error is ClientRequestException && error.response.status.value == 401

    private fun containsArabic(text: String): Boolean = text.any { it in '\u0600'..'\u06FF' }
}

package com.numberone.numberone.core.util

import java.util.Locale

/**
 * Money text with a fixed decimal point. Locale.US keeps "0.25" in every language, so Arabic
 * locales never show a comma or Arabic-Indic digits in amounts and fees.
 */
object MoneyFormat {
    /** Two decimals, for balances, fees and normal amounts: 0.25, 12.00, 1234.50. */
    fun usdt(value: Double): String = String.format(Locale.US, "%.2f", value)

    /**
     * Up to four decimals with trailing zeros removed. Only for unique deposit amounts
     * (for example 15.0437), which would be rounded away by the two-decimal format.
     */
    fun usdtExact(value: Double): String =
        String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')

    fun safeUsdt(value: Any?, decimals: Int = 2): String {
        val num = when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull() ?: 0.0
            else -> 0.0
        }
        val pattern = if (decimals == 4) "%.4f" else "%.2f"
        val out = String.format(Locale.US, pattern, num)
        return if (decimals == 4) out.trimEnd('0').trimEnd('.') else out
    }
}

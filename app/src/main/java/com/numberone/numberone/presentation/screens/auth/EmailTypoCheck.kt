package com.numberone.numberone.presentation.screens.auth

/** Common mistyped email domains and their correct versions. */
private val DOMAIN_FIXES = mapOf(
    "gmial.com" to "gmail.com",
    "gmai.com" to "gmail.com",
    "gmal.com" to "gmail.com",
    "gmail.co" to "gmail.com",
    "gmaill.com" to "gmail.com",
    "gmil.com" to "gmail.com",
    "hotmial.com" to "hotmail.com",
    "hotmal.com" to "hotmail.com",
    "hotmail.co" to "hotmail.com",
    "yahooo.com" to "yahoo.com",
    "yaho.com" to "yahoo.com",
    "outlok.com" to "outlook.com"
)

/**
 * Returns the corrected address when the domain looks like a common typo, otherwise null.
 * It only suggests; the user decides whether to accept it.
 */
fun suggestEmailFix(email: String): String? {
    val trimmed = email.trim()
    val at = trimmed.lastIndexOf('@')
    if (at <= 0 || at == trimmed.length - 1) return null
    val domain = trimmed.substring(at + 1).lowercase()
    val fixed = DOMAIN_FIXES[domain] ?: return null
    return trimmed.substring(0, at + 1) + fixed
}

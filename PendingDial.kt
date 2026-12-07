package com.numberone.numberone.core.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Holds a number received from a tel: link until the Calls tab consumes it. */
object PendingDial {
    private val _number = MutableStateFlow<String?>(null)
    val number: StateFlow<String?> = _number.asStateFlow()

    fun offer(raw: String) {
        normalize(raw)?.let { _number.value = it }
    }

    fun consume() {
        _number.value = null
    }

    /**
     * Keeps digits and a leading "+", drops spaces, dashes, brackets and
     * ";ext=" parameters, and turns an international "00" prefix into "+".
     */
    fun normalize(raw: String): String? {
        val core = raw.substringBefore(';').trim()
        val digits = core.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        val result = when {
            core.startsWith("+") -> "+$digits"
            digits.startsWith("00") -> "+" + digits.drop(2)
            else -> digits
        }
        return result.take(18)
    }
}

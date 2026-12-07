package com.numberone.numberone.calls.inbound

/**
 * Feature flag for inbound voice calls on owned Telnyx numbers.
 *
 * Off by default. While this is false, no inbound SIP registration is made, no service is
 * started and no inbound UI is composed, so outbound calling behaves exactly as before.
 *
 * To test inbound calls, set [ENABLED_IN_BUILD] to true in an internal test build only, and
 * set it back to false before any release build.
 */
object InboundCallFeature {
    const val ENABLED_IN_BUILD: Boolean = false

    fun isEnabled(): Boolean = ENABLED_IN_BUILD
}

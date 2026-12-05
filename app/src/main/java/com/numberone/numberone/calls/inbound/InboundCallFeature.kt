package com.numberone.numberone.calls.inbound

/**
 * Feature flag for inbound voice calls on owned Telnyx numbers.
 *
 * Off by default. While this is false, no inbound SIP registration is made and no inbound
 * code path runs, so outbound calling behaves exactly as before.
 *
 * Turn it on only for internal test builds, after the inbound engine has been tested on a
 * real device against a provisioned number.
 */
object InboundCallFeature {
    const val ENABLED_IN_BUILD: Boolean = false

    fun isEnabled(): Boolean = ENABLED_IN_BUILD
}

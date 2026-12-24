package com.numberone.numberone.calls.inbound

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
private data class InboundLineRow(
    @SerialName("phone_number") val phoneNumber: String = "",
    @SerialName("sip_username") val sipUsername: String = "",
    @SerialName("sip_password") val sipPassword: String = "",
    @SerialName("sip_domain") val sipDomain: String = "sip.telnyx.com",
)

/**
 * v2 architecture: SIP credentials are no longer fetched via legacy RPC.
 * Returns empty until telecom-gateway exposes an authenticated SIP lines endpoint.
 */
object InboundNumbersRepository {
    suspend fun lines(): List<InboundSipEngine.Line> = emptyList()
}

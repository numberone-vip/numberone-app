package com.numberone.numberone.calls.inbound

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider
import com.numberone.numberone.data.remote.supabase.rpcDecode
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
private data class InboundLineRow(
    @SerialName("phone_number") val phoneNumber: String = "",
    @SerialName("sip_username") val sipUsername: String = "",
    @SerialName("sip_password") val sipPassword: String = "",
    @SerialName("sip_domain") val sipDomain: String = "sip.telnyx.com",
)

/** Loads the SIP identity of the signed-in user's active numbers. The server filters the rows. */
object InboundNumbersRepository {
    suspend fun lines(): List<InboundSipEngine.Line> {
        val rows = SupabaseClientProvider.client.postgrest
            .rpcDecode<List<InboundLineRow>>("get_my_telnyx_sip_credentials")
        return rows
            .filter { it.sipUsername.isNotBlank() && it.sipPassword.isNotBlank() && it.phoneNumber.isNotBlank() }
            .map {
                InboundSipEngine.Line(
                    phoneNumber = it.phoneNumber,
                    username = it.sipUsername,
                    password = it.sipPassword,
                    domain = it.sipDomain.ifBlank { "sip.telnyx.com" },
                )
            }
    }
}

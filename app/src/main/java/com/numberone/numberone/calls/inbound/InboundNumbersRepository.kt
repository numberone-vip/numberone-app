package com.numberone.numberone.calls.inbound

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider
import io.github.jan.supabase.functions.functions
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
private data class InboundLineRow(
    @SerialName("phone_number") val phoneNumber: String = "",
    @SerialName("sip_username") val sipUsername: String = "",
    @SerialName("sip_password") val sipPassword: String = "",
    @SerialName("sip_domain") val sipDomain: String = "sip.telnyx.com",
)

@Serializable
private data class SipLinesResponse(
    val lines: List<InboundLineRow> = emptyList(),
)

/**
 * v2 architecture: fetches authenticated SIP lines from telecom-gateway.
 */
object InboundNumbersRepository {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun lines(): List<InboundSipEngine.Line> = runCatching {
        val resp = SupabaseClientProvider.client.functions.invoke(
            function = "telecom-gateway",
            body = buildJsonObject { put("action", "get_sip_lines") },
        )
        val parsed = json.decodeFromString<SipLinesResponse>(resp.bodyAsText())
        parsed.lines
            .filter { it.sipUsername.isNotBlank() && it.sipPassword.isNotBlank() && it.phoneNumber.isNotBlank() }
            .map {
                InboundSipEngine.Line(
                    phoneNumber = it.phoneNumber,
                    username = it.sipUsername,
                    password = it.sipPassword,
                    domain = it.sipDomain.ifBlank { "sip.telnyx.com" },
                )
            }
    }.getOrDefault(emptyList())
}

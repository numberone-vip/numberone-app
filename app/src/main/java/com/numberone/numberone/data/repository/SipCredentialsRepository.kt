package com.numberone.numberone.data.repository

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import io.github.jan.supabase.functions.functions
import io.ktor.client.call.body
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class SipCredentials(
    val username: String,
    val password: String,
    val domain: String,
    val port: Int = 5060,
    val callerId: String? = null,
) {
    override fun toString(): String = "SipCredentials(username=$username, domain=$domain, port=$port, callerId=$callerId, password=***)"
}

@Serializable
private data class SipSessionResponse(
    val ok: Boolean = false,
    val username: String? = null,
    val sip_username: String? = null,
    val sipUsername: String? = null,
    val password: String? = null,
    val sip_password: String? = null,
    val sipPassword: String? = null,
    val domain: String? = null,
    val sip_domain: String? = null,
    val sipDomain: String? = null,
    val port: Int? = null,
    val sip_port: Int? = null,
    val callerId: String? = null,
    val caller_id: String? = null,
    val phone_number: String? = null,
    val error: String? = null,
    val message: String? = null,
)

class SipCredentialsRepository {
    private val supabase = SupabaseClientProvider.client

    suspend fun fetch(callerId: String = "", destination: String = ""): Result<SipCredentials> = runCatching {
        val cleanCaller = callerId.trim()
        val isCustomNumber = cleanCaller.isNotBlank()
        val targetFunction = if (isCustomNumber) "telnyx-voice-token" else "bitcall-sip-session"

        val response = supabase.functions.invoke(
            function = targetFunction,
            body = buildJsonObject {
                put("provider", if (isCustomNumber) "telnyx" else "bitcall")
                if (isCustomNumber) {
                    put("caller_id", cleanCaller)
                    put("callerId", cleanCaller)
                    put("phone_number", cleanCaller)
                } else {
                    // Required by bitcall-sip-session: the destination is priced and checked against the real balance.
                    put("destination", destination.trim())
                }
            }
        ).body<SipSessionResponse>()

        val username = listOf(response.sip_username, response.sipUsername, response.username)
            .firstOrNull { !it.isNullOrBlank() }?.trim()
        val password = listOf(response.sip_password, response.sipPassword, response.password)
            .firstOrNull { !it.isNullOrBlank() }?.trim()
        val domain = listOf(response.sip_domain, response.sipDomain, response.domain)
            .firstOrNull { !it.isNullOrBlank() }?.trim()
            ?: if (isCustomNumber) "sip.telnyx.com" else null

        if (username.isNullOrBlank() || password.isNullOrBlank() || domain.isNullOrBlank()) {
            val reason = response.error?.takeIf { it.isNotBlank() }
                ?: response.message?.takeIf { it.isNotBlank() }
                ?: "Calling is unavailable right now"
            error(reason)
        }

        val resolvedPort = response.sip_port ?: response.port ?: 5060
        val resolvedCaller = listOf(cleanCaller, response.caller_id, response.callerId, response.phone_number)
            .firstOrNull { !it.isNullOrBlank() }?.trim()

        SipCredentials(
            username = username,
            password = password,
            domain = domain,
            port = resolvedPort,
            callerId = resolvedCaller
        )
    }
}

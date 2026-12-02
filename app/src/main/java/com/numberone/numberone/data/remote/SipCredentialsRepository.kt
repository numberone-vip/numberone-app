package com.numberone.numberone.data.remote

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
    val password: String? = null,
    val domain: String? = null,
    val port: Int? = null,
    val callerId: String? = null,
    val error: String? = null,
)

class SipCredentialsRepository {
    private val supabase = SupabaseClientProvider.client

    suspend fun fetch(callerId: String = ""): Result<SipCredentials> = runCatching {
        val response = supabase.functions.invoke(
            function = "bitcall-sip-session",
            body = buildJsonObject {
                put("action", "start")
                if (callerId.isNotBlank()) put("caller_id", callerId.trim())
            },
        ).body<SipSessionResponse>()
        val username = response.username
        val password = response.password
        val domain = response.domain
        require(response.ok && !username.isNullOrBlank() && !password.isNullOrBlank() && !domain.isNullOrBlank()) {
            response.error ?: "Calling is unavailable right now"
        }
        SipCredentials(username, password, domain, response.port ?: 5060, response.callerId?.takeIf { it.isNotBlank() })
    }
}

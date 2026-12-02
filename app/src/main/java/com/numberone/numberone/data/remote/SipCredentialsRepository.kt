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
    val caller_id: String? = null,
    val from: String? = null,
    val error: String? = null,
    val message: String? = null,
)

class SipCredentialsRepository {
    private val supabase = SupabaseClientProvider.client

    suspend fun fetch(callerId: String = ""): Result<SipCredentials> = runCatching {
        val cleanCaller = callerId.trim()

        val response = supabase.functions.invoke(
            function = "bitcall-sip-session",
            body = buildJsonObject {
                put("provider", "bitcall")
                if (cleanCaller.isNotBlank()) {
                    put("caller_id", cleanCaller)
                    put("from", cleanCaller)
                    put("callerId", cleanCaller)
                }
            }
        ).body<SipSessionResponse>()

        val username = response.username?.trim()
        val password = response.password?.trim()
        val domain = response.domain?.trim()

        require(!username.isNullOrBlank() && !password.isNullOrBlank() && !domain.isNullOrBlank()) {
            response.error ?: response.message ?: "Calling is unavailable right now"
        }

        val resolvedCaller = listOf(response.caller_id, response.from, response.callerId, cleanCaller)
            .firstOrNull { !it.isNullOrBlank() }?.trim()

        SipCredentials(
            username = username,
            password = password,
            domain = domain,
            port = response.port ?: 5060,
            callerId = resolvedCaller
        )
    }
}

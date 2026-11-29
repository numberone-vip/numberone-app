package com.numberone.numberone.data.remote

import io.github.jan.supabase.functions.functions
import io.ktor.client.call.body
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Short-lived SIP login for one call. Issued by the server only after it checks the signed-in
 * user's balance. The password is never written to logs or to persistent storage.
 */
data class SipCredentials(
    val username: String,
    val password: String,
    val domain: String,
    val port: Int = 5060,
) {
    override fun toString(): String = "SipCredentials(username=$username, domain=$domain, port=$port, password=***)"
}

@Serializable
private data class SipSessionResponse(
    val ok: Boolean = false,
    val username: String? = null,
    val password: String? = null,
    val domain: String? = null,
    val port: Int? = null,
    val error: String? = null,
)

class SipCredentialsRepository {
    private val supabase = SupabaseClientProvider.client

    /** Requests credentials for one outbound call from the `bitcall-sip-session` Edge Function. */
    suspend fun fetch(): Result<SipCredentials> = runCatching {
        val response = supabase.functions.invoke(
            function = "bitcall-sip-session",
            body = buildJsonObject { put("action", "start") },
        ).body<SipSessionResponse>()
        val username = response.username
        val password = response.password
        val domain = response.domain
        require(response.ok && !username.isNullOrBlank() && !password.isNullOrBlank() && !domain.isNullOrBlank()) {
            response.error ?: "Calling is unavailable right now"
        }
        SipCredentials(username, password, domain, response.port ?: 5060)
    }
}

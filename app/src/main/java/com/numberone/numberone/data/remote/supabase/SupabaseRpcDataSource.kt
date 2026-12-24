package com.numberone.numberone.data.remote.supabase

import com.numberone.numberone.domain.model.SmsMessage
import com.numberone.numberone.domain.model.Subscription
import io.github.jan.supabase.functions.functions
import io.ktor.client.call.body
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class SupabaseRpcDataSource {

    private val supabase = SupabaseClientProvider.client

    @Serializable
    private data class GatewayRpcEnvelope(
        @SerialName("ok") val ok: Boolean? = null,
        @SerialName("subscription") val subscription: JsonElement? = null,
        @SerialName("messages") val messages: JsonElement? = null
    )

    suspend fun getSubscriptionById(subscriptionId: String): Subscription? {
        val cleanId = subscriptionId.trim()
        require(cleanId.isNotBlank()) { "Subscription ID cannot be empty." }
        val env = SupabaseClientProvider.withAuth {
            supabase.functions.invoke(
                function = "orders-gateway",
                body = buildJsonObject {
                    put("action", "get_subscription_by_id")
                    put("subscription_id", cleanId)
                }
            ).body<GatewayRpcEnvelope>()
        }
        val raw = env.subscription?.toString() ?: return null
        if (raw.isBlank() || raw == "null") return null
        return runCatching { rpcJson.decodeFromString<Subscription>(raw) }.getOrNull()
    }

    suspend fun getSubscription(accessCode: String): Subscription? {
        val cleanCode = accessCode.trim()
        require(cleanCode.isNotBlank()) { "Access code cannot be empty." }
        val env = SupabaseClientProvider.withAuth {
            supabase.functions.invoke(
                function = "orders-gateway",
                body = buildJsonObject {
                    put("action", "get_subscription")
                    put("access_code", cleanCode)
                }
            ).body<GatewayRpcEnvelope>()
        }
        val raw = env.subscription?.toString() ?: return null
        if (raw.isBlank() || raw == "null") return null
        return runCatching { rpcJson.decodeFromString<Subscription>(raw) }.getOrNull()
    }

    suspend fun getMySms(accessCode: String): List<SmsMessage> {
        val cleanCode = accessCode.trim()
        require(cleanCode.isNotBlank()) { "Access code cannot be empty." }
        val env = SupabaseClientProvider.withAuth {
            supabase.functions.invoke(
                function = "telecom-gateway",
                body = buildJsonObject {
                    put("action", "messages")
                    put("access_code", cleanCode)
                }
            ).body<GatewayRpcEnvelope>()
        }
        val raw = env.messages?.toString() ?: return emptyList()
        return runCatching { rpcJson.decodeFromString<List<SmsMessage>>(raw) }.getOrDefault(emptyList())
    }
}

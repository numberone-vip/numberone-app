package com.numberone.numberone.data.remote.supabase

import com.numberone.numberone.domain.model.*
import io.github.jan.supabase.functions.functions
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable private data class UnreadCountResponse(val count: Int = 0)
@Serializable private data class NotificationsResponse(val notifications: List<AppNotification> = emptyList())
@Serializable private data class OkResponse(val ok: Boolean = false)
@Serializable private data class MarkAllReadResponse(val updated: Int = 0)
@Serializable private data class ReferralCodeResponse(val code: String = "")

class SupabaseEngagementDataSource {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun countUnreadNotifications(): Int = runCatching {
        val resp = SupabaseClientProvider.client.functions.invoke(
            function = "engagement-gateway",
            body = buildJsonObject { put("action", "count_unread") },
        )
        json.decodeFromString<UnreadCountResponse>(resp.bodyAsText()).count
    }.getOrDefault(0)

    suspend fun getMyNotifications(limit: Int = 50): List<AppNotification> = runCatching {
        val resp = SupabaseClientProvider.client.functions.invoke(
            function = "engagement-gateway",
            body = buildJsonObject {
                put("action", "get_my_notifications")
                put("limit", limit)
            },
        )
        json.decodeFromString<NotificationsResponse>(resp.bodyAsText()).notifications
    }.getOrDefault(emptyList())

    suspend fun markNotificationRead(notificationId: String): Boolean = runCatching {
        val resp = SupabaseClientProvider.client.functions.invoke(
            function = "engagement-gateway",
            body = buildJsonObject {
                put("action", "mark_read")
                put("notification_id", notificationId)
            },
        )
        json.decodeFromString<OkResponse>(resp.bodyAsText()).ok
    }.getOrDefault(false)

    suspend fun markAllNotificationsRead(): Int = runCatching {
        val resp = SupabaseClientProvider.client.functions.invoke(
            function = "engagement-gateway",
            body = buildJsonObject { put("action", "mark_all_read") },
        )
        json.decodeFromString<MarkAllReadResponse>(resp.bodyAsText()).updated
    }.getOrDefault(0)

    suspend fun getOrCreateMyReferralCode(): String {
        val resp = SupabaseClientProvider.client.functions.invoke(
            function = "engagement-gateway",
            body = buildJsonObject { put("action", "get_or_create_referral_code") },
        )
        return json.decodeFromString<ReferralCodeResponse>(resp.bodyAsText()).code
    }

    suspend fun applyReferralCode(code: String): Boolean {
        val resp = SupabaseClientProvider.client.functions.invoke(
            function = "engagement-gateway",
            body = buildJsonObject {
                put("action", "apply_referral_code")
                put("code", code)
            },
        )
        return json.decodeFromString<OkResponse>(resp.bodyAsText()).ok
    }

    suspend fun validatePromoCode(code: String, amount: Double): PromoValidationResult {
        val resp = SupabaseClientProvider.client.functions.invoke(
            function = "engagement-gateway",
            body = buildJsonObject {
                put("action", "validate_promo")
                put("code", code)
                put("amount", amount)
            },
        )
        return json.decodeFromString<PromoValidationResult>(resp.bodyAsText())
    }

    suspend fun submitOrderReview(orderId: String, rating: Int, text: String?): Boolean {
        val resp = SupabaseClientProvider.client.functions.invoke(
            function = "engagement-gateway",
            body = buildJsonObject {
                put("action", "submit_order_review")
                put("order_id", orderId)
                put("rating", rating)
                text?.let { put("text", it) }
            },
        )
        return json.decodeFromString<OkResponse>(resp.bodyAsText()).ok
    }
}

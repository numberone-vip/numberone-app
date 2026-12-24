package com.numberone.numberone.data.remote.supabase
import com.numberone.numberone.domain.model.*
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class SupabaseEngagementDataSource {
    suspend fun countUnreadNotifications(): Int = 0

    suspend fun getNotifications(limit: Int = 50): List<AppNotification> = emptyList()

    suspend fun markNotificationRead(notificationId: String): Boolean = false

    suspend fun markAllNotificationsRead(): Int = 0

    suspend fun getOrCreateMyReferralCode(): String = ""

    suspend fun applyReferralCode(code: String): Boolean = false

    suspend fun validatePromoCode(code: String, amount: Double): PromoValidationResult =
        PromoValidationResult(
            valid = false,
            discountAmount = 0.0,
            finalAmount = amount,
            message = "Promo validation unavailable in v2"
        )

    suspend fun submitOrderReview(orderId: String, rating: Int, text: String?): Boolean = false
}

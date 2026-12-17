package com.numberone.numberone.domain.model

import kotlinx.serialization.Serializable

/** Domain model for an SMM service/package */
@Serializable
data class SmmService(
    val serviceId: Long,
    val name: String,
    val rate: Double,
    val minQuantity: Int,
    val maxQuantity: Int,
    val platform: String,
    val refill: Boolean,
)

/** Domain model for an SMM order */
@Serializable
data class SmmOrder(
    val id: String,
    val serviceName: String,
    val quantity: Int,
    val totalCost: Double,
    val status: String,
    val remains: Long? = null,
)

/** Request to create a new SMM order */
@Serializable
data class SmmOrderRequest(
    val serviceId: Long,
    val link: String,
    val quantity: Int,
    val requestId: String,
)

/** Response for creating an SMM order */
@Serializable
data class SmmOrderResponse(
    val ok: Boolean,
    val order: SmmOrder? = null,
    val error: String? = null,
    val code: String? = null,
    val message: String? = null,
)

/** Platform identifiers */
object SmmPlatform {
    const val TELEGRAM = "telegram"
    const val INSTAGRAM = "instagram"
    const val TIKTOK = "tiktok"
    const val YOUTUBE = "youtube"
    const val FACEBOOK = "facebook"
}

/** Order status values */
object SmmOrderStatus {
    const val COMPLETED = "completed"
    const val IN_PROGRESS = "in_progress"
    const val PARTIAL = "partial"
    const val CANCELED = "canceled"
    const val FAILED = "failed"
    const val REVIEW = "review"
    const val PENDING = "pending"
}

package com.numberone.numberone.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Models for the virtual-card feature. They mirror virtual_card_orders, virtual_cards and the
// ads_funding_packages table, plus the two Edge Function responses. Unknown fields are ignored by the decoder.

/** A purchasable ads-funding package (ads_funding_packages, readable while active). */
@Serializable
data class VirtualCardPackage(
    @SerialName("balance_usd") val balanceUsd: Double = 0.0,
    @SerialName("price_usd") val priceUsd: Double = 0.0,
    @SerialName("is_active") val isActive: Boolean = true
)

/** A card order. It never carries a full card number or a PIN; card_number is a 4-digit mask. */
@Serializable
data class VirtualCardOrder(
    @SerialName("id") val id: String = "",
    @SerialName("card_tier") val cardTier: String = "",
    @SerialName("card_balance_usd") val cardBalanceUsd: Double = 0.0,
    @SerialName("price_paid_usd") val pricePaidUsd: Double = 0.0,
    @SerialName("status") val status: String = "pending",
    @SerialName("card_number") val cardNumber: String? = null,
    @SerialName("expiry_date") val expiryDate: String? = null,
    @SerialName("admin_note") val adminNote: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)

/** An issued (or being issued) card. card_number is a mask. provider_card_id is set only for automatic issuance. */
@Serializable
data class VirtualCard(
    @SerialName("id") val id: String = "",
    @SerialName("card_label") val cardLabel: String? = null,
    @SerialName("card_number") val cardNumber: String? = null,
    @SerialName("exp_month") val expMonth: String? = null,
    @SerialName("exp_year") val expYear: String? = null,
    @SerialName("provider_card_id") val providerCardId: String? = null,
    @SerialName("status") val status: String = "pending",
    @SerialName("created_at") val createdAt: String? = null
)

/** Response of issue-virtual-card. [status] is the card or order status, [reason] explains a pending result. */
@Serializable
data class IssueResult(
    @SerialName("status") val status: String? = null,
    @SerialName("reason") val reason: String? = null,
    @SerialName("error") val error: String? = null
)

/**
 * Card secrets returned by get-virtual-card-details. Only ever kept in memory while the reveal
 * dialog is open. Never stored, logged, or passed to any other component.
 */
@Serializable
data class CardSecrets(
    @SerialName("card_number") val cardNumber: String? = null,
    @SerialName("cvv") val cvv: String? = null,
    @SerialName("expiration_date") val expirationDate: String? = null,
    @SerialName("error") val error: String? = null,
    @SerialName("code") val code: String? = null
)

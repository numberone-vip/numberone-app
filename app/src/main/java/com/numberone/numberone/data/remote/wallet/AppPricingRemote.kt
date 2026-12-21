package com.numberone.numberone.data.remote.wallet

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Fees the app shows before a deposit or transfer. Read from public.app_pricing_config through
 * app_pricing_public(). The defaults are only used if the read fails; the server value wins.
 */
@Serializable
data class AppFees(
    @SerialName("deposit_fee_usdt") val depositFeeUsdt: Double = 0.10,
    @SerialName("transfer_fee_usdt") val transferFeeUsdt: Double = 0.25,
    @SerialName("min_deposit_usd") val minDepositUsd: Double = 5.0,
)

/** Full central pricing row. Admins only (admin_app_pricing_get / admin_set_app_pricing). */
@Serializable
data class AppPricingFull(
    @SerialName("fivesim_profit_percent") val fivesimProfitPercent: Double = 20.0,
    @SerialName("fivesim_min_profit_usdt") val fivesimMinProfitUsdt: Double = 0.20,
    @SerialName("telnyx_number_profit_percent") val telnyxNumberProfitPercent: Double = 20.0,
    @SerialName("telnyx_number_min_profit_usdt") val telnyxNumberMinProfitUsdt: Double = 0.20,
    @SerialName("telnyx_call_profit_percent") val telnyxCallProfitPercent: Double = 20.0,
    @SerialName("telnyx_call_min_profit_usdt") val telnyxCallMinProfitUsdt: Double = 0.20,
    @SerialName("telnyx_call_cost_per_min_usd") val telnyxCallCostPerMinUsd: Double? = null,
    @SerialName("esim_profit_percent") val esimProfitPercent: Double = 20.0,
    @SerialName("esim_min_profit_usdt") val esimMinProfitUsdt: Double = 0.20,
    @SerialName("hlr_profit_percent") val hlrProfitPercent: Double = 20.0,
    @SerialName("hlr_min_profit_usdt") val hlrMinProfitUsdt: Double = 0.20,
    @SerialName("deposit_fee_usdt") val depositFeeUsdt: Double = 0.10,
    @SerialName("transfer_fee_usdt") val transferFeeUsdt: Double = 0.25,
    @SerialName("min_deposit_usd") val minDepositUsd: Double = 5.0,
    @SerialName("fx_eur_usd_last") val fxEurUsdLast: Double? = null,
    @SerialName("fx_fetched_at") val fxFetchedAt: String? = null,
)

/** Fields an admin can change. Null fields are left unchanged on the server. */
@Serializable
data class AppPricingPatch(
    val fivesimProfitPercent: Double? = null,
    val fivesimMinProfitUsdt: Double? = null,
    val telnyxNumberProfitPercent: Double? = null,
    val telnyxNumberMinProfitUsdt: Double? = null,
    val telnyxCallProfitPercent: Double? = null,
    val telnyxCallMinProfitUsdt: Double? = null,
    val esimProfitPercent: Double? = null,
    val esimMinProfitUsdt: Double? = null,
    val hlrProfitPercent: Double? = null,
    val hlrMinProfitUsdt: Double? = null,
    val depositFeeUsdt: Double? = null,
    val transferFeeUsdt: Double? = null,
    val minDepositUsd: Double? = null,
)

object AppPricingRemote {
    private val supabase = SupabaseClientProvider.client

    /** Fees for the deposit and transfer screens. Any signed-in user may call this. */
    suspend fun fees(): AppFees =
        supabase.postgrest.rpc("app_pricing_public").decodeAs<AppFees>()

    /** Full settings. Only admins; the server rejects everyone else. */
    suspend fun adminGet(): AppPricingFull =
        supabase.postgrest.rpc("admin_app_pricing_get").decodeAs<AppPricingFull>()

    /** Partial update. Only the fields that are not null are sent and changed. */
    suspend fun adminSet(patch: AppPricingPatch): AppPricingFull {
        val body: JsonObject = buildJsonObject {
            patch.fivesimProfitPercent?.let { put("fivesim_profit_percent", it) }
            patch.fivesimMinProfitUsdt?.let { put("fivesim_min_profit_usdt", it) }
            patch.telnyxNumberProfitPercent?.let { put("telnyx_number_profit_percent", it) }
            patch.telnyxNumberMinProfitUsdt?.let { put("telnyx_number_min_profit_usdt", it) }
            patch.telnyxCallProfitPercent?.let { put("telnyx_call_profit_percent", it) }
            patch.telnyxCallMinProfitUsdt?.let { put("telnyx_call_min_profit_usdt", it) }
            patch.esimProfitPercent?.let { put("esim_profit_percent", it) }
            patch.esimMinProfitUsdt?.let { put("esim_min_profit_usdt", it) }
            patch.hlrProfitPercent?.let { put("hlr_profit_percent", it) }
            patch.hlrMinProfitUsdt?.let { put("hlr_min_profit_usdt", it) }
            patch.depositFeeUsdt?.let { put("deposit_fee_usdt", it) }
            patch.transferFeeUsdt?.let { put("transfer_fee_usdt", it) }
            patch.minDepositUsd?.let { put("min_deposit_usd", it) }
        }
        return supabase.postgrest.rpc("admin_set_app_pricing", buildJsonObject { put("p_patch", body) })
            .decodeAs<AppPricingFull>()
    }
}

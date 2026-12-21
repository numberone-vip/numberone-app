package com.numberone.numberone.data.remote.wallet

import com.numberone.numberone.data.remote.supabase.rpcRaw

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.*

/** One row of the latest virtual-number sales, with its profit. */
data class RecentNumberSale(val createdAt: String, val email: String, val providerCost: Double, val charged: Double, val profit: Double)

/** Finance figures from admin_finance_overview(). Every value is computed on the server. */
data class AdminFinanceOverview(
    val usersBalances: Double,
    val depositsTotal: Double,
    val depositsCount: Int,
    val depositFeeEstimate: Double,
    val callsRevenue: Double,
    val callsCount: Int,
    val noAnswerFees: Double,
    val numbersRevenue: Double,
    val numbersProviderCost: Double,
    val numbersProfit: Double,
    val numbersCount: Int,
    val recent: List<RecentNumberSale>,
)

object AdminFinanceRemote {
    suspend fun fetch(): AdminFinanceOverview {
        val raw = SupabaseClientProvider.client.postgrest.rpcRaw("admin_finance_overview", buildJsonObject {})
        val o = Json.parseToJsonElement(raw).jsonObject
        fun d(key: String) = o[key]?.jsonPrimitive?.doubleOrNull ?: 0.0
        fun i(key: String) = o[key]?.jsonPrimitive?.intOrNull ?: 0
        val recent = (o["recent_numbers"] as? JsonArray).orEmpty().map { el ->
            val r = el.jsonObject
            RecentNumberSale(
                createdAt = r["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                email = r["email"]?.jsonPrimitive?.contentOrNull ?: "—",
                providerCost = r["base_price"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                charged = r["charged_price"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                profit = r["profit"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            )
        }
        return AdminFinanceOverview(
            usersBalances = d("users_balances_total"),
            depositsTotal = d("deposits_total"),
            depositsCount = i("deposits_count"),
            depositFeeEstimate = d("deposit_fee_estimate"),
            callsRevenue = d("calls_revenue"),
            callsCount = i("calls_count"),
            noAnswerFees = d("no_answer_fees"),
            numbersRevenue = d("numbers_revenue"),
            numbersProviderCost = d("numbers_provider_cost"),
            numbersProfit = d("numbers_profit"),
            numbersCount = i("numbers_count"),
            recent = recent,
        )
    }
}

package com.numberone.numberone.data.remote.wallet

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import io.github.jan.supabase.functions.functions
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private const val USDT_FUNCTION = "usdt-exchange"

data class UsdtConfig(
    val buyEnabled: Boolean,
    val sellEnabled: Boolean,
    val buyMarginPct: Double,
    val sellMarginPct: Double,
    val feeTrc20: Double,
    val feeBep20: Double,
    val buyMin: Double,
    val buyMax: Double,
    val sellMin: Double,
    val sellMax: Double,
    val sellTtlMinutes: Int,
)

data class UsdtOrder(
    val id: String,
    val side: String,
    val network: String,
    val status: String,
    val amountUsdt: Double,
    val totalDebitUsdt: Double?,
    val creditUsdt: Double?,
    val txid: String?,
    val expiresAt: String?,
    val createdAt: String,
)

data class UsdtOverview(val config: UsdtConfig, val balanceUsdt: Double, val orders: List<UsdtOrder>)

data class UsdtSellTicket(
    val orderId: String,
    val network: String,
    val address: String,
    val amountToSend: Double,
    val creditUsdt: Double,
    val expiresAt: String,
)

data class UsdtBuyOutcome(val orderId: String, val status: String, val totalDebit: Double, val txid: String?)

data class UsdtSellStatus(val status: String, val creditUsdt: Double?)

sealed interface UsdtResult<out T> {
    data class Ok<T>(val value: T) : UsdtResult<T>
    data class Fail(val code: String) : UsdtResult<Nothing>
}

/** Client for the usdt-exchange edge function. Every server answer is HTTP 200 with { ok, code? }. */
object UsdtExchangeRemote {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun call(body: JsonObject): JsonObject? = try {
        val response = SupabaseClientProvider.client.functions.invoke(function = USDT_FUNCTION, body = body)
        json.parseToJsonElement(response.bodyAsText()).jsonObject
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.dbl(key: String): Double = this[key]?.jsonPrimitive?.doubleOrNull ?: 0.0
    private fun JsonObject.dblOrNull(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
    private fun JsonObject.bool(key: String): Boolean = this[key]?.jsonPrimitive?.booleanOrNull ?: false

    private fun failOf(root: JsonObject?): UsdtResult.Fail =
        UsdtResult.Fail(root?.str("code") ?: "NETWORK")

    private fun parseConfig(c: JsonObject) = UsdtConfig(
        buyEnabled = c.bool("buy_enabled"),
        sellEnabled = c.bool("sell_enabled"),
        buyMarginPct = c.dbl("buy_margin_pct"),
        sellMarginPct = c.dbl("sell_margin_pct"),
        feeTrc20 = c.dbl("fee_trc20_usdt"),
        feeBep20 = c.dbl("fee_bep20_usdt"),
        buyMin = c.dbl("buy_min_usdt"),
        buyMax = c.dbl("buy_max_usdt"),
        sellMin = c.dbl("sell_min_usdt"),
        sellMax = c.dbl("sell_max_usdt"),
        sellTtlMinutes = c["sell_order_ttl_minutes"]?.jsonPrimitive?.intOrNull ?: 120,
    )

    private fun parseOrder(o: JsonObject) = UsdtOrder(
        id = o.str("id") ?: "",
        side = o.str("side") ?: "",
        network = o.str("network") ?: "",
        status = o.str("status") ?: "",
        amountUsdt = o.dbl("amount_usdt"),
        totalDebitUsdt = o.dblOrNull("total_debit_usdt"),
        creditUsdt = o.dblOrNull("credit_usdt"),
        txid = o.str("txid"),
        expiresAt = o.str("expires_at"),
        createdAt = o.str("created_at") ?: "",
    )

    suspend fun overview(): UsdtResult<UsdtOverview> {
        val root = call(buildJsonObject { put("action", "config") })
        if (root == null || !root.bool("ok")) return failOf(root)
        val cfg = root["config"]?.jsonObject ?: return UsdtResult.Fail("NO_CONFIG")
        val orders = runCatching { root["orders"]?.jsonArray?.map { parseOrder(it.jsonObject) } }.getOrNull() ?: emptyList()
        return UsdtResult.Ok(UsdtOverview(parseConfig(cfg), root.dbl("balance_usdt"), orders))
    }

    suspend fun buy(amount: Double, network: String, address: String, requestKey: String): UsdtResult<UsdtBuyOutcome> {
        val root = call(buildJsonObject {
            put("action", "buy")
            put("amount", amount)
            put("network", network)
            put("address", address)
            put("request_key", requestKey)
        })
        if (root == null || !root.bool("ok")) return failOf(root)
        return UsdtResult.Ok(
            UsdtBuyOutcome(
                orderId = root.str("order_id") ?: "",
                status = root.str("status") ?: "processing",
                totalDebit = root.dbl("total_debit_usdt"),
                txid = root.str("txid"),
            )
        )
    }

    suspend fun orderStatus(orderId: String): UsdtResult<UsdtOrder> {
        val root = call(buildJsonObject { put("action", "order_status"); put("order_id", orderId) })
        if (root == null || !root.bool("ok")) return failOf(root)
        val o = root["order"]?.jsonObject ?: return UsdtResult.Fail("NOT_FOUND")
        return UsdtResult.Ok(parseOrder(o))
    }

    suspend fun sellCreate(amount: Double, network: String): UsdtResult<UsdtSellTicket> {
        val root = call(buildJsonObject {
            put("action", "sell_create")
            put("amount", amount)
            put("network", network)
        })
        if (root == null || !root.bool("ok")) return failOf(root)
        return UsdtResult.Ok(
            UsdtSellTicket(
                orderId = root.str("order_id") ?: "",
                network = root.str("network") ?: network,
                address = root.str("address") ?: "",
                amountToSend = root.dbl("amount_to_send"),
                creditUsdt = root.dbl("credit_usdt"),
                expiresAt = root.str("expires_at") ?: "",
            )
        )
    }

    suspend fun sellCheck(orderId: String, txid: String?): UsdtResult<UsdtSellStatus> {
        val root = call(buildJsonObject {
            put("action", "sell_check")
            put("order_id", orderId)
            if (!txid.isNullOrBlank()) put("txid", txid.trim())
        })
        if (root == null || !root.bool("ok")) return failOf(root)
        return UsdtResult.Ok(UsdtSellStatus(root.str("status") ?: "awaiting_deposit", root.dblOrNull("credit_usdt")))
    }
}

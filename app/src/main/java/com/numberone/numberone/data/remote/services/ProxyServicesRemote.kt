package com.numberone.numberone.data.remote.services

import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

import io.github.jan.supabase.functions.functions
import io.ktor.client.statement.bodyAsText
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

private const val PROXY_FUNCTION = "proxy-seller-service"

data class ProxyCountry(val code: String, val name: String, val flag: String)

data class ProxyPrice(
    val proxyType: String,
    val countryCode: String,
    val periodDays: Int,
    val priceUsdt: Double,
)

data class ProxyOrder(
    val id: String,
    val ip: String,
    val portHttp: Int,
    val portSocks5: Int,
    val username: String,
    val password: String,
    val countryCode: String,
    val countryName: String,
    val proxyType: String,
    val periodDays: Int,
    val priceUsdt: Double,
    val expiresAt: String?,
) {
    /** Format the user asked for: ip:port:user:pass, per protocol. */
    fun httpLine(): String = "$ip:$portHttp:$username:$password"
    fun socks5Line(): String = "$ip:$portSocks5:$username:$password"
}

data class ProxyCatalog(
    val countries: List<ProxyCountry>,
    val prices: List<ProxyPrice>,
    val active: List<ProxyOrder>,
    val balanceUsdt: Double,
)

sealed class ProxyBuyResult {
    data class Success(val order: ProxyOrder) : ProxyBuyResult()
    data class Failure(val code: String, val message: String) : ProxyBuyResult()
}

object ProxyServicesRemote {
    private val json = Json { ignoreUnknownKeys = true }

    /** Fresh per purchase attempt. Reuse it on retry of the same attempt, so the server never double-charges. */
    fun newRequestKey(): String = UUID.randomUUID().toString()

    suspend fun catalog(): ProxyCatalog {
        val root = call(buildJsonObject { put("action", "catalog") })
        val countries = root["countries"]?.jsonArray?.map {
            val o = it.jsonObject
            ProxyCountry(o.str("code"), o.str("name"), o.str("flag"))
        } ?: emptyList()
        val prices = root["prices"]?.jsonArray?.map {
            val o = it.jsonObject
            ProxyPrice(o.str("proxy_type"), o.str("country_code"), o.int("period_days"), o.dbl("price_usdt"))
        } ?: emptyList()
        val active = root["active"]?.jsonArray?.map { parseOrder(it.jsonObject) } ?: emptyList()
        val balance = root["balance_usdt"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        return ProxyCatalog(countries, prices, active, balance)
    }

    suspend fun buy(proxyType: String, countryCode: String, periodDays: Int, requestKey: String): ProxyBuyResult {
        val root = call(buildJsonObject {
            put("action", "buy")
            put("proxy_type", proxyType)
            put("country_code", countryCode)
            put("period_days", periodDays)
            put("request_key", requestKey)
        })
        val ok = root["ok"]?.jsonPrimitive?.boolean ?: false
        return if (ok && root["order"] != null) {
            val orderObj = root["order"]?.jsonObject
            if (orderObj != null) {
                ProxyBuyResult.Success(parseOrder(orderObj))
            } else {
                ProxyBuyResult.Failure(
                    code = root["code"]?.jsonPrimitive?.contentOrNull ?: "UNKNOWN",
                    message = root["message"]?.jsonPrimitive?.contentOrNull ?: "Invalid order format",
                )
            }
        } else {
            ProxyBuyResult.Failure(
                code = root["code"]?.jsonPrimitive?.contentOrNull ?: "UNKNOWN",
                message = root["message"]?.jsonPrimitive?.contentOrNull ?: "",
            )
        }
    }

    private fun parseOrder(o: JsonObject) = ProxyOrder(
        id = o.str("id"),
        ip = o.str("ip"),
        portHttp = o.int("port_http"),
        portSocks5 = o.int("port_socks5"),
        username = o.str("username"),
        password = o.str("password"),
        countryCode = o.str("country_code"),
        countryName = o.str("country_name"),
        proxyType = o.str("proxy_type"),
        periodDays = o.int("period_days"),
        priceUsdt = o.dbl("price_usdt"),
        expiresAt = o["expires_at"]?.jsonPrimitive?.contentOrNull,
    )

    private suspend fun call(body: JsonObject): JsonObject {
        val response = SupabaseClientProvider.client.functions.invoke(function = PROXY_FUNCTION, body = body)
        return json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    private fun JsonObject.str(key: String): String = this[key]?.jsonPrimitive?.contentOrNull ?: ""
    private fun JsonObject.int(key: String): Int = this[key]?.jsonPrimitive?.intOrNull ?: 0
    private fun JsonObject.dbl(key: String): Double = this[key]?.jsonPrimitive?.doubleOrNull ?: 0.0

    suspend fun checkProxy(ip: String, port: Int): Result<Pair<Boolean, Long>> = runCatching {
        val resp = SupabaseClientProvider.client.functions.invoke("proxy-seller-service") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("action", "check")
                put("ip", ip)
                put("port", port)
            })
        }
        val root = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        val alive = root["alive"]?.jsonPrimitive?.booleanOrNull == true
        val ms = root["latency_ms"]?.jsonPrimitive?.longOrNull ?: 0L
        Pair(alive, ms)
    }

}

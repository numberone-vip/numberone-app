package com.numberone.numberone.data.remote.services
import io.github.jan.supabase.auth.auth
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import java.util.UUID

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider
import com.numberone.numberone.domain.model.SmmOrder
import com.numberone.numberone.domain.model.SmmService
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.Serializable

/**
 * SMM Data Source implementation that uses Supabase client.
 * All network calls go through authenticated Supabase functions.
 */
class SmmDataSource : SmmGateway {

    private val supabase = SupabaseClientProvider.client

    @Serializable
    private data class ServiceResponse(
        val service_id: Long,
        val name_ar: String,
        val sell_rate: Double,
        val min_qty: Int,
        val max_qty: Int,
        val platform: String,
        val refill: Boolean,
    )

    @Serializable
    private data class OrderResponse(
        val id: String,
        val service_name: String,
        val quantity: Int,
        val total_cost: Double,
        val status: String,
        val remains: Long? = null,
    )

    override suspend fun getServices(): List<SmmService> =
        SupabaseClientProvider.withAuth {
            val result = supabase.postgrest.from("smm_services")
                .select(
                    columns = Columns.list(
                        "service_id", "name_ar", "sell_rate", "min_qty", "max_qty", "platform", "refill"
                    )
                ) {
                    order(column = "refill", order = Order.DESCENDING)
                    order(column = "sell_rate", order = Order.ASCENDING)
                    order(column = "service_id", order = Order.ASCENDING)
                }
                .decodeList<ServiceResponse>()

            result.map { service ->
                SmmService(
                    serviceId = service.service_id,
                    name = service.name_ar,
                    rate = service.sell_rate,
                    minQuantity = service.min_qty,
                    maxQuantity = service.max_qty,
                    platform = service.platform,
                    refill = service.refill,
                )
            }
        }

    override suspend fun getOrders(limit: Int?): List<SmmOrder> =
        SupabaseClientProvider.withAuth {
            val result = supabase.postgrest.from("smm_orders")
                .select(
                    columns = Columns.list(
                        "id", "service_name", "quantity", "total_cost", "status", "remains"
                    )
                ) {
                    order(column = "created_at", order = Order.DESCENDING)
                    limit?.let { limit(it.toLong()) }
                }
                .decodeList<OrderResponse>()

            result.map { order ->
                SmmOrder(
                    id = order.id,
                    serviceName = order.service_name,
                    quantity = order.quantity,
                    totalCost = order.total_cost,
                    status = order.status,
                    remains = order.remains,
                )
            }
        }

    override suspend fun createOrder(
        serviceId: Long,
        link: String,
        quantity: Int,
        requestId: String,
    ): SmmOrder = SupabaseClientProvider.withAuth {
        val currentUserId = supabase.auth.currentUserOrNull()?.id
            ?: throw SmmException.OrderRejected("User not authenticated")

        val requestUuid = runCatching { UUID.fromString(requestId.trim()).toString() }
            .getOrElse { UUID.randomUUID().toString() }

        val params = buildJsonObject {
            put("p_user", currentUserId)
            put("p_service", serviceId)
            put("p_link", link.trim())
            put("p_qty", quantity)
            put("p_request", requestUuid)
        }

        val payload: JsonElement = try {
            supabase.postgrest.rpc(
                function = "smm_reserve_order",
                parameters = params,
            ).decodeAs<JsonElement>()
        } catch (e: Exception) {
            val msg = e.message ?: "RPC smm_reserve_order failed"
            val lower = msg.lowercase()
            throw when {
                "insufficient" in lower || "balance" in lower -> SmmException.InsufficientBalance(msg)
                "quantity" in lower || "qty" in lower || "min" in lower || "max" in lower -> SmmException.InvalidQuantity(msg)
                "inactive" in lower || "unavailable" in lower || "not found" in lower -> SmmException.ServiceUnavailable(msg)
                else -> SmmException.OrderRejected(msg)
            }
        }

        val obj: JsonObject = when (payload) {
            is JsonObject -> payload
            else -> throw SmmException.Unknown("Unexpected smm_reserve_order response")
        }

        val errCode = obj["error"]?.jsonPrimitive?.contentOrNull
            ?: obj["code"]?.jsonPrimitive?.contentOrNull
        if (errCode != null) {
            val errMsg = obj["message"]?.jsonPrimitive?.contentOrNull ?: errCode
            throw when (errCode) {
                "insufficient_balance" -> SmmException.InsufficientBalance(errMsg)
                "invalid_quantity" -> SmmException.InvalidQuantity(errMsg)
                "order_rejected" -> SmmException.OrderRejected(errMsg)
                "service_unavailable" -> SmmException.ServiceUnavailable(errMsg)
                else -> SmmException.Unknown(errMsg)
            }
        }

        val orderObj = obj["order"]?.jsonObject ?: obj
        val orderId = orderObj["id"]?.jsonPrimitive?.contentOrNull
            ?: orderObj["order_id"]?.jsonPrimitive?.contentOrNull
            ?: requestUuid
        val serviceName = orderObj["service_name"]?.jsonPrimitive?.contentOrNull ?: ""
        val totalCost = orderObj["total_cost"]?.jsonPrimitive?.doubleOrNull
            ?: orderObj["charge"]?.jsonPrimitive?.doubleOrNull
            ?: orderObj["amount"]?.jsonPrimitive?.doubleOrNull
            ?: 0.0
        val status = orderObj["status"]?.jsonPrimitive?.contentOrNull ?: "pending"
        val remainsLong = orderObj["remains"]?.jsonPrimitive?.longOrNull ?: quantity.toLong()

        SmmOrder(
            id = orderId,
            serviceName = serviceName,
            quantity = quantity,
            totalCost = totalCost,
            status = status,
            remains = remainsLong,
        )
    }

    override suspend fun refundOrder(
        orderId: String,
        status: String,
        amount: Double,
    ): Boolean = SupabaseClientProvider.withAuth {
        val params = buildJsonObject {
            put("p_order", orderId.trim())
            put("p_status", status.trim())
            put("p_amount", amount)
        }
        val payload: JsonElement = supabase.postgrest.rpc(
            function = "smm_refund_order",
            parameters = params,
        ).decodeAs<JsonElement>()

        when (payload) {
            is JsonObject -> {
                val errCode = payload["error"]?.jsonPrimitive?.contentOrNull
                    ?: payload["code"]?.jsonPrimitive?.contentOrNull
                if (errCode != null) {
                    val errMsg = payload["message"]?.jsonPrimitive?.contentOrNull ?: errCode
                    throw SmmException.OrderRejected(errMsg)
                }
                payload["ok"]?.toString()?.toBooleanStrictOrNull() ?: true
            }
            else -> payload.toString().toBooleanStrictOrNull() ?: true
        }
    }
}


sealed class SmmException(message: String) : Exception(message) {
    data class InsufficientBalance(val detail: String) : SmmException(detail)
    data class InvalidQuantity(val detail: String) : SmmException(detail)
    data class OrderRejected(val detail: String) : SmmException(detail)
    data class ServiceUnavailable(val detail: String) : SmmException(detail)
    data class Unknown(val detail: String) : SmmException(detail)
}

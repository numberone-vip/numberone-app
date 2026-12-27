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
import io.github.jan.supabase.functions.functions
import io.ktor.client.statement.bodyAsText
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
        supabase.auth.currentUserOrNull()?.id
            ?: throw SmmException.OrderRejected("User not authenticated")

        val requestUuid = runCatching { java.util.UUID.fromString(requestId.trim()).toString() }
            .getOrElse { java.util.UUID.randomUUID().toString() }

        val body = buildJsonObject {
            put("service_id", serviceId)
            put("link", link.trim())
            put("quantity", quantity)
            put("request_id", requestUuid)
        }

        val response = try {
            supabase.functions.invoke(
                function = "smm-create-order",
                body = body,
            )
        } catch (e: SmmException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: "Edge function smm-create-order failed"
            val lower = msg.lowercase()
            throw when {
                "order_under_review" in lower -> SmmException.UnderReview(msg)
                "insufficient" in lower || "balance" in lower -> SmmException.InsufficientBalance(msg)
                "quantity" in lower || "qty" in lower || "min" in lower || "max" in lower -> SmmException.InvalidQuantity(msg)
                "service_unavailable" in lower || "service unavailable" in lower -> SmmException.ServiceUnavailable(msg)
                else -> SmmException.OrderRejected(msg)
            }
        }

        val rawBody = response.bodyAsText()
        val payload: JsonElement = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(rawBody)
        }.getOrElse {
            if (rawBody.contains("order_under_review")) throw SmmException.UnderReview("طلبك قيد المراجعة، لا تعد إرساله.")
            throw SmmException.Unknown("Invalid response from smm-create-order")
        }

        val obj: JsonObject = payload as? JsonObject
            ?: throw SmmException.Unknown("Unexpected smm-create-order response")

        val errCode = obj["error"]?.jsonPrimitive?.contentOrNull
            ?: obj["code"]?.jsonPrimitive?.contentOrNull
        if (errCode != null) {
            val errMsg = obj["message"]?.jsonPrimitive?.contentOrNull ?: errCode
            throw when (errCode) {
                "insufficient_balance" -> SmmException.InsufficientBalance(errMsg)
                "invalid_quantity" -> SmmException.InvalidQuantity(errMsg)
                "service_unavailable" -> SmmException.ServiceUnavailable(errMsg)
                "order_under_review" -> SmmException.UnderReview(errMsg)
                "order_rejected", "invalid_request", "order_record_failed" -> SmmException.OrderRejected(errMsg)
                else -> SmmException.Unknown(errMsg)
            }
        }

        val orderId = obj["order_id"]?.jsonPrimitive?.contentOrNull
            ?: obj["id"]?.jsonPrimitive?.contentOrNull
            ?: requestUuid
        val serviceName = obj["service_name"]?.jsonPrimitive?.contentOrNull ?: ""
        val totalCost = obj["cost"]?.jsonPrimitive?.doubleOrNull
            ?: obj["total_cost"]?.jsonPrimitive?.doubleOrNull
            ?: 0.0
        val status = obj["status"]?.jsonPrimitive?.contentOrNull ?: "processing"

        SmmOrder(
            id = orderId,
            serviceName = serviceName,
            quantity = quantity,
            totalCost = totalCost,
            status = status,
            remains = quantity.toLong(),
        )
    }

    }


sealed class SmmException(message: String) : Exception(message) {
    data class InsufficientBalance(val detail: String) : SmmException(detail)
    data class InvalidQuantity(val detail: String) : SmmException(detail)
    data class OrderRejected(val detail: String) : SmmException(detail)
    data class ServiceUnavailable(val detail: String) : SmmException(detail)
    data class UnderReview(val detail: String) : SmmException(detail)
    data class Unknown(val detail: String) : SmmException(detail)
}

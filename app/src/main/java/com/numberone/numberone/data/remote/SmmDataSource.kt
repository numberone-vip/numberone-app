package com.numberone.numberone.data.remote
import io.github.jan.supabase.postgrest.postgrest

import com.numberone.numberone.data.remote.SupabaseClientProvider
import com.numberone.numberone.domain.model.SmmOrder
import com.numberone.numberone.domain.model.SmmService
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.Postgrest
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * SMM Data Source implementation that uses Supabase client.
 * All network calls go through authenticated Supabase functions.
 */
class SmmDataSource : SmmGateway {
    
    private val supabase = SupabaseClientProvider.client
    private val json = Json { ignoreUnknownKeys = true }
    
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
    
    @Serializable
    private data class CreateOrderRequest(
        val service_id: Long,
        val link: String,
        val quantity: Int,
        val request_id: String,
    )
    
    @Serializable
    private data class CreateOrderResponse(
        val ok: Boolean,
        val order: OrderResponse? = null,
        val error: String? = null,
        val code: String? = null,
        val message: String? = null,
    )
    
    override suspend fun getServices(): List<SmmService> = 
        SupabaseClientProvider.withAuth {
            val result = supabase.postgrest.from("smm_services")
                .select(
                    "service_id", "name_ar", "sell_rate", "min_qty", "max_qty", "platform", "refill"
                )
                .order(
                    column = "refill",
                    ascending = false,
                    nullsFirst = false
                )
                .order(
                    column = "sell_rate",
                    ascending = true,
                    nullsFirst = false
                )
                .order(
                    column = "service_id",
                    ascending = true,
                    nullsFirst = false
                )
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
            val query = supabase.postgrest.from("smm_orders")
                .select(
                    "id", "service_name", "quantity", "total_cost", "status", "remains"
                )
                .order(
                    column = "created_at",
                    ascending = false,
                    nullsFirst = false
                )
            
            limit?.let { query.limit(it) }
            
            val result = query.decodeList<OrderResponse>()
            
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
        val request = CreateOrderRequest(
            service_id = serviceId,
            link = link,
            quantity = quantity,
            request_id = requestId,
        )
        
        val response = supabase.functions.invoke(function = "smm-create-order") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body<CreateOrderResponse>()
        
        if (response.ok && response.order != null) {
            val order = response.order
            SmmOrder(
                id = order.id,
                serviceName = order.service_name,
                quantity = order.quantity,
                totalCost = order.total_cost,
                status = order.status,
                remains = order.remains,
            )
        } else {
            // Map error codes to appropriate exceptions
            val errorMessage = response.error ?: response.message ?: "Unknown error"
            val errorCode = response.code ?: "UNKNOWN"
            throw when (errorCode) {
                "insufficient_balance" -> SmmException.InsufficientBalance(errorMessage)
                "invalid_quantity" -> SmmException.InvalidQuantity(errorMessage)
                "order_rejected" -> SmmException.OrderRejected(errorMessage)
                "service_unavailable" -> SmmException.ServiceUnavailable(errorMessage)
                else -> SmmException.Unknown(errorMessage)
            }
        }
    }
    
    /** Custom exceptions for SMM operations */
    sealed class SmmException(message: String) : Exception(message) {
        data class InsufficientBalance(val detail: String) : SmmException(detail)
        data class InvalidQuantity(val detail: String) : SmmException(detail)
        data class OrderRejected(val detail: String) : SmmException(detail)
        data class ServiceUnavailable(val detail: String) : SmmException(detail)
        data class Unknown(val detail: String) : SmmException(detail)
    }
}

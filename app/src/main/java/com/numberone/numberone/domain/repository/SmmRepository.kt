package com.numberone.numberone.domain.repository

import com.numberone.numberone.domain.model.SmmOrder
import com.numberone.numberone.domain.model.SmmService

/** Repository interface for SMM (Social Media Marketing) services */
interface SmmRepository {
    
    /** Loads available SMM services with optional platform filter */
    suspend fun getServices(platform: String? = null): Result<List<SmmService>>
    
    /** Loads user's SMM orders with optional limit */
    suspend fun getOrders(limit: Int? = null): Result<List<SmmOrder>>
    
    /** Creates a new SMM order */
    suspend fun createOrder(
        serviceId: Long,
        link: String,
        quantity: Int,
        requestId: String,
    ): Result<SmmOrder>
    
    /** Generates a unique request ID for order creation */
    fun newRequestId(): String

    /** Refunds an SMM order */
    suspend fun refundOrder(
        orderId: String,
        status: String,
        amount: Double,
    ): Result<Boolean>
}

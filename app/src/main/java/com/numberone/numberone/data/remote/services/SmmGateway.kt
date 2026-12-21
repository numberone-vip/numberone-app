package com.numberone.numberone.data.remote.services

import com.numberone.numberone.domain.model.SmmOrder
import com.numberone.numberone.domain.model.SmmService

/** Gateway interface for SMM data operations */
interface SmmGateway {
    
    /** Loads available SMM services */
    suspend fun getServices(): List<SmmService>
    
    /** Loads user's SMM orders */
    suspend fun getOrders(limit: Int? = null): List<SmmOrder>
    
    /** Creates a new SMM order */
    suspend fun createOrder(
        serviceId: Long,
        link: String,
        quantity: Int,
        requestId: String,
    ): SmmOrder

    /** Refunds an SMM order via RPC */
    suspend fun refundOrder(
        orderId: String,
        status: String,
        amount: Double,
    ): Boolean
}

package com.numberone.numberone.data.repository

import com.numberone.numberone.core.error.AppException
import com.numberone.numberone.core.error.ErrorMapper
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.data.remote.SmmDataSource
import com.numberone.numberone.data.remote.SmmGateway
import com.numberone.numberone.domain.model.SmmOrder
import com.numberone.numberone.domain.model.SmmService
import com.numberone.numberone.domain.repository.SmmRepository
import kotlinx.coroutines.CancellationException
import java.util.UUID
import javax.inject.Inject

/**
 * Repository implementation for SMM operations.
 * Handles errors and provides a clean Result-based API.
 */
class SmmRepositoryImpl @Inject constructor(
    private val gateway: SmmGateway = SmmDataSource(),
) : SmmRepository {
    
    override suspend fun getServices(platform: String?): Result<List<SmmService>> = guard {
        val services = gateway.getServices()
        // Filter by platform if specified
        platform?.let { 
            return@guard services.filter { it.platform == platform }
        }
        services
    }
    
    override suspend fun getOrders(limit: Int?): Result<List<SmmOrder>> = guard {
        gateway.getOrders(limit)
    }
    
    override suspend fun createOrder(
        serviceId: Long,
        link: String,
        quantity: Int,
        requestId: String,
    ): Result<SmmOrder> = guard {
        gateway.createOrder(serviceId, link, quantity, requestId)
    }
    
    override fun newRequestId(): String = UUID.randomUUID().toString()
    
    /**
     * Runs one backend call and wraps any failure as a typed [AppException].
     * The UI turns it into text via ErrorMapper. Cancellation is rethrown so that a
     * leaving screen stops its polling immediately.
     */
    private suspend fun <T> guard(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: SmmDataSource.SmmException) {
        // Map known SMM exceptions to appropriate error codes
        val errorType = when (e) {
            is SmmDataSource.SmmException.InsufficientBalance -> ErrorMapper.Code.INSUFFICIENT_BALANCE
            is SmmDataSource.SmmException.InvalidQuantity -> ErrorMapper.Code.INVALID_INPUT
            is SmmDataSource.SmmException.OrderRejected -> ErrorMapper.Code.ORDER_REJECTED
            is SmmDataSource.SmmException.ServiceUnavailable -> ErrorMapper.Code.SERVICE_UNAVAILABLE
            is SmmDataSource.SmmException.Unknown -> ErrorMapper.Code.UNKNOWN
        }
        AppLog.warn(TAG, "SMM call failed", e)
        Result.failure(AppException(errorType, e))
    } catch (e: Throwable) {
        AppLog.warn(TAG, "SMM call failed", e)
        Result.failure(AppException(ErrorMapper.classify(e), e))
    }
    
    private companion object {
        const val TAG = "SmmRepository"
    }
}

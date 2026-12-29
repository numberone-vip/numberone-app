package com.numberone.numberone.data.repository

import com.numberone.numberone.core.diagnostics.ConflictForensicsEngine
import android.os.SystemClock
import com.numberone.numberone.core.error.AppException
import com.numberone.numberone.core.error.ErrorMapper
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.data.remote.services.SmmGateway
import com.numberone.numberone.domain.model.SmmOrder
import com.numberone.numberone.domain.model.SmmService
import com.numberone.numberone.domain.repository.SmmRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Repository implementation for SMM operations.
 * Handles errors and provides a clean Result-based API.
 * The gateway is passed in through the constructor.
 */
class SmmRepositoryImpl(
    private val gateway: SmmGateway,
) : SmmRepository {

    private val servicesCacheMutex = Mutex()
    @Volatile private var cachedServices: List<SmmService>? = null
    @Volatile private var cachedServicesAtMs: Long = 0L

    override suspend fun getServices(platform: String?): Result<List<SmmService>> = guard {
        val now = SystemClock.elapsedRealtime()
        val current = cachedServices
        val services = if (current != null && (now - cachedServicesAtMs) < SERVICES_CACHE_TTL_MS) {
            current
        } else {
            servicesCacheMutex.withLock {
                val recheck = cachedServices
                val recheckNow = SystemClock.elapsedRealtime()
                if (recheck != null && (recheckNow - cachedServicesAtMs) < SERVICES_CACHE_TTL_MS) {
                    recheck
                } else {
                    try {
                        gateway.getServices().also { fresh ->
                            cachedServices = fresh
                            cachedServicesAtMs = SystemClock.elapsedRealtime()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        recheck ?: throw e
                    }
                }
            }
        }
        if (platform == null) services else services.filter { it.platform == platform }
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
        val traceId = ConflictForensicsEngine.newTraceId("smm")
        if (!ConflictForensicsEngine.guardDoubleAction("smm_create_order", "$serviceId:$link:$quantity", traceId = traceId)) {
            return Result.failure(IllegalStateException("طلب مكرر قيد المعالجة"))
        }
        gateway.createOrder(serviceId, link, quantity, requestId)
        ConflictForensicsEngine.markWriteCommitted("smm_orders")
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
    } catch (e: Throwable) {
        AppLog.warn(TAG, "SMM call failed", e)
        Result.failure(AppException(ErrorMapper.classify(e), e))
    }

    private companion object {
        const val TAG = "SmmRepository"
        const val SERVICES_CACHE_TTL_MS = 5L * 60L * 1000L // 5 minutes
    }

}

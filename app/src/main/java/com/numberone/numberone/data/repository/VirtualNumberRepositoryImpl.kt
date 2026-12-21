package com.numberone.numberone.data.repository

import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.error.AppException
import com.numberone.numberone.core.error.ErrorMapper
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.data.remote.services.FiveSimDataSource
import com.numberone.numberone.data.remote.services.FiveSimGateway
import com.numberone.numberone.domain.model.VirtualNumberCatalog
import com.numberone.numberone.domain.model.VirtualNumberOrder
import com.numberone.numberone.domain.model.VirtualNumberQuote
import com.numberone.numberone.domain.repository.VirtualNumberRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

class VirtualNumberRepositoryImpl(
    private val source: FiveSimGateway = FiveSimDataSource()
) : VirtualNumberRepository {

    /**
     * Repository-owned scope. A shared read keeps running even when the caller that started it
     * leaves its screen, so the other waiting callers still receive the result.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Reads currently in flight, keyed by request. Entries are removed as soon as they finish. */
    private val inFlight = ConcurrentHashMap<String, Deferred<*>>()

    override suspend fun catalog(serviceCode: String?): Result<VirtualNumberCatalog> = guard {
        singleFlight("catalog:${serviceCode.orEmpty()}", LIVE_TIMEOUT_MS) { source.catalog(serviceCode) }
    }

    override suspend fun rentCountries(): Result<List<String>> = guard {
        singleFlight("rentCountries", LIVE_TIMEOUT_MS) { source.rentCountries() }
    }

    override suspend fun quote(countryCode: String, serviceCode: String): Result<VirtualNumberQuote> = guard {
        require(countryCode.isNotBlank() && serviceCode.isNotBlank()) { tr("اختر الدولة والخدمة") }
        singleFlight("quote:$countryCode:$serviceCode", LIVE_TIMEOUT_MS) { source.quote(countryCode, serviceCode) }
    }

    override suspend fun purchase(
        countryCode: String,
        serviceCode: String,
        operator: String,
        requestId: String
    ): Result<VirtualNumberOrder> = guard {
        require(countryCode.isNotBlank() && serviceCode.isNotBlank() && operator.isNotBlank()) {
            tr("اختر الدولة والخدمة والمشغّل")
        }
        require(UUID_REGEX.matches(requestId)) { tr("معرّف طلب غير صالح") }
        // Mutation: never shared or deduplicated here. The requestId makes retries idempotent on the server.
        source.purchase(countryCode, serviceCode, operator, requestId)
    }

    override suspend fun poll(activationId: String): Result<VirtualNumberOrder> = guard {
        require(activationId.isNotBlank()) { tr("معرّف التفعيل مطلوب") }
        // Polling gets the tight 12 s budget: a stalled poll must release its slot quickly.
        singleFlight("poll:$activationId", POLL_TIMEOUT_MS) { source.poll(activationId) }
    }

    override suspend fun latestActivation(): Result<VirtualNumberOrder?> = guard {
        singleFlight("latestActivation", LIVE_TIMEOUT_MS) { source.latestActivation() }
    }

    override suspend fun requestNextSms(activationId: String): Result<VirtualNumberOrder> = guard {
        require(activationId.isNotBlank()) { tr("معرّف التفعيل مطلوب") }
        source.requestNextSms(activationId)
    }

    override suspend fun rentQuote(countryCode: String, hours: Int): Result<VirtualNumberQuote> = guard {
        singleFlight("rentQuote:$countryCode:$hours", LIVE_TIMEOUT_MS) { source.rentQuote(countryCode, hours) }
    }

    override suspend fun purchaseRent(countryCode: String, hours: Int, requestId: String): Result<VirtualNumberOrder> = guard {
        // Mutation: not deduplicated. The requestId keeps a retry from charging twice.
        source.buyRent(countryCode, hours, requestId)
    }

    override suspend fun cancel(activationId: String): Result<VirtualNumberOrder> = guard {
        require(activationId.isNotBlank()) { tr("معرّف التفعيل مطلوب") }
        source.cancel(activationId)
    }

    override suspend fun registerDeviceToken(token: String): Result<Unit> = guard {
        require(token.isNotBlank()) { tr("رمز الجهاز غير صالح") }
        source.registerDeviceToken(token)
    }

    /**
     * Single-flight read. While a request with [key] is running, every caller awaits the same
     * network call instead of starting another one. Nothing is cached: once the call finishes,
     * the entry is removed, so the next caller always gets live data from the server.
     *
     * The call is capped at [timeoutMs]. A timeout surfaces as a normal network failure
     * (SocketTimeoutException), not as a cancellation, so screens do not stop their loops by mistake.
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> singleFlight(key: String, timeoutMs: Long, block: suspend () -> T): T {
        val candidate = scope.async(start = CoroutineStart.LAZY) {
            try {
                withTimeout(timeoutMs) { block() }
            } catch (e: TimeoutCancellationException) {
                throw SocketTimeoutException("virtual number request timed out")
            }
        }
        val existing = inFlight.putIfAbsent(key, candidate)
        val deferred: Deferred<T> = if (existing == null) {
            candidate.invokeOnCompletion { inFlight.remove(key, candidate) }
            candidate.start()
            candidate
        } else {
            candidate.cancel()
            existing as Deferred<T>
        }
        // Awaiting only suspends this caller. Cancelling this caller does not cancel the shared request.
        return deferred.await()
    }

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
        AppLog.warn(TAG, "virtual number call failed", e)
        Result.failure(AppException(ErrorMapper.classify(e), e))
    }

    private companion object {
        const val TAG = "VirtualNumber"
        /** Budget for active-number polling. */
        const val POLL_TIMEOUT_MS = 12_000L
        /** Budget for catalog and quote reads. Slow networks need more than 20 s for the full country list. */
        const val LIVE_TIMEOUT_MS = 35_000L
        val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}


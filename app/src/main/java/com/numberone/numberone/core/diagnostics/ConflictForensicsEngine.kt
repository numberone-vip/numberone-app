package com.numberone.numberone.core.diagnostics

import android.os.SystemClock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class ForensicsConflictKind {
    AUTH_401_WITHOUT_SIGNOUT,
    DOUBLE_ACTION_RACE,
    STALE_READ_AFTER_WRITE,
    PROTECTED_ROUTE_NO_SESSION,
    NAV_LOOP_OR_STUCK_STACK,
    DEEP_LINK_AUTH_DRIFT,
    INIT_DUPLICATE_CONFLICT,
    R8_SCHEMA_MISMATCH
}

data class ForensicEvidence(
    val traceId: String,
    val elapsedMs: Long,
    val kind: ForensicsConflictKind,
    val source: String,
    val detail: String
)

object ConflictForensicsEngine {
    private const val MAX_BUFFER = 160
    private const val CIRCUIT_MAX_FAILS = 3

    private val lock = Any()
    private val buffer = ArrayDeque<ForensicEvidence>(MAX_BUFFER)

    private val reentrancyGuard = ThreadLocal.withInitial { false }
    private val circuitTripped = AtomicBoolean(false)
    private val engineInternalErrors = AtomicInteger(0)
    private val eventsInCurrentSec = AtomicInteger(0)
    private val currentSecBucket = AtomicLong(0L)

    private val lastActionFingerprint = ConcurrentHashMap<String, Pair<String, Long>>()
    private val lastWriteTimestamp = ConcurrentHashMap<String, Long>()

    private val pending401TraceId = AtomicLong(0L)
    private var active401Trace: String? = null
    private var active401ElapsedMs: Long = 0L
    private var signOutObservedAfter401: Boolean = false

    private var lastRoute: String? = null
    private var lastRouteElapsedMs: Long = 0L
    private var routeRepeatCount: Int = 0

    fun newTraceId(prefix: String = "tr"): String =
        "$prefix-${UUID.randomUUID().toString().take(8)}"

    private fun allowBudget(): Boolean {
        if (circuitTripped.get()) return false
        val sec = SystemClock.elapsedRealtime() / 1000L
        if (currentSecBucket.getAndSet(sec) != sec) {
            eventsInCurrentSec.set(1)
            return true
        }
        return eventsInCurrentSec.incrementAndGet() <= 40
    }

    private fun safePush(evidence: ForensicEvidence) {
        if (reentrancyGuard.get() || !allowBudget()) return
        reentrancyGuard.set(true)
        try {
            val cleanDetail = DiagnosticsRedactor.redact(evidence.detail)
            val item = evidence.copy(detail = cleanDetail)
            synchronized(lock) {
                if (buffer.size >= MAX_BUFFER) buffer.removeFirst()
                buffer.addLast(item)
            }
            runCatching {
                AppBlackBox.record(
                    category = "forensics_${item.kind.name.lowercase()}",
                    rawTitle = "[${item.traceId}] ${item.source}",
                    rawDetail = item.detail
                )
            }.onFailure {
                if (engineInternalErrors.incrementAndGet() >= CIRCUIT_MAX_FAILS) {
                    circuitTripped.set(true)
                }
            }
        } finally {
            reentrancyGuard.set(false)
        }
    }

    fun recordApiResult(
        traceId: String,
        source: String,
        httpCode: Int?,
        hasSessionToken: Boolean,
        detail: String
    ) {
        val now = SystemClock.elapsedRealtime()
        if (httpCode == 401) {
            synchronized(lock) {
                active401Trace = traceId
                active401ElapsedMs = now
                signOutObservedAfter401 = false
                pending401TraceId.incrementAndGet()
            }
            safePush(
                ForensicEvidence(
                    traceId = traceId,
                    elapsedMs = now,
                    kind = ForensicsConflictKind.AUTH_401_WITHOUT_SIGNOUT,
                    source = source,
                    detail = "HTTP 401 detected (hasSessionToken=$hasSessionToken): $detail"
                )
            )
        } else if (httpCode != null && httpCode in 200..299 && !hasSessionToken) {
            safePush(
                ForensicEvidence(
                    traceId = traceId,
                    elapsedMs = now,
                    kind = ForensicsConflictKind.DEEP_LINK_AUTH_DRIFT,
                    source = source,
                    detail = "HTTP $httpCode received without active session token: $detail"
                )
            )
        }
    }

    fun markSignOutTriggered(source: String = "AppNavGraph.signOutToLogin") {
        val now = SystemClock.elapsedRealtime()
        val traceToLog: String
        synchronized(lock) {
            signOutObservedAfter401 = true
            traceToLog = active401Trace ?: newTraceId("auth")
            active401Trace = null
        }
        runCatching {
            AppBlackBox.record(
                category = "forensics_auth_recovery",
                rawTitle = "[$traceToLog] $source",
                rawDetail = "signOutToLogin observed at elapsed=${now}ms"
            )
        }
    }

    fun verify401Recovery(windowMs: Long = 2500L) {
        val now = SystemClock.elapsedRealtime()
        val snapshot: Pair<String, Long>?
        synchronized(lock) {
            val tr = active401Trace
            snapshot = if (tr != null && !signOutObservedAfter401 && (now - active401ElapsedMs) >= windowMs) {
                tr to (now - active401ElapsedMs)
            } else null
        }
        if (snapshot != null) {
            safePush(
                ForensicEvidence(
                    traceId = snapshot.first,
                    elapsedMs = now,
                    kind = ForensicsConflictKind.AUTH_401_WITHOUT_SIGNOUT,
                    source = "401Watchdog",
                    detail = "401 remained unrecovered for ${snapshot.second}ms without signOutToLogin()"
                )
            )
        }
    }

    fun guardDoubleAction(
        key: String,
        payloadFingerprint: String,
        windowMs: Long = 1500L,
        traceId: String = newTraceId("act")
    ): Boolean {
        val now = SystemClock.elapsedRealtime()
        val prev = lastActionFingerprint[key]
        lastActionFingerprint[key] = payloadFingerprint to now
        if (prev != null && prev.first == payloadFingerprint && (now - prev.second) in 1..windowMs) {
            safePush(
                ForensicEvidence(
                    traceId = traceId,
                    elapsedMs = now,
                    kind = ForensicsConflictKind.DOUBLE_ACTION_RACE,
                    source = key,
                    detail = "Duplicate action within ${now - prev.second}ms for identical payload"
                )
            )
            return false
        }
        return true
    }

    fun markWriteCommitted(entityKey: String) {
        lastWriteTimestamp[entityKey] = SystemClock.elapsedRealtime()
    }

    fun verifyReadAfterWrite(
        entityKey: String,
        isStaleOrContradictory: Boolean,
        detail: String,
        traceId: String = newTraceId("rw")
    ) {
        val writeAt = lastWriteTimestamp[entityKey] ?: return
        val now = SystemClock.elapsedRealtime()
        if (isStaleOrContradictory && (now - writeAt) <= 15_000L) {
            safePush(
                ForensicEvidence(
                    traceId = traceId,
                    elapsedMs = now,
                    kind = ForensicsConflictKind.STALE_READ_AFTER_WRITE,
                    source = entityKey,
                    detail = "Read ${now - writeAt}ms after write conflicted: $detail"
                )
            )
        }
    }

    fun onRouteTransition(route: String?, isAuthenticated: Boolean, isDeepLink: Boolean = false) {
        if (route.isNullOrBlank()) return
        val now = SystemClock.elapsedRealtime()
        val traceId = newTraceId("nav")

        if (!isAuthenticated && route != "login" && !route.startsWith("auth")) {
            val kind = if (isDeepLink) {
                ForensicsConflictKind.DEEP_LINK_AUTH_DRIFT
            } else {
                ForensicsConflictKind.PROTECTED_ROUTE_NO_SESSION
            }
            safePush(
                ForensicEvidence(
                    traceId = traceId,
                    elapsedMs = now,
                    kind = kind,
                    source = "AppNavGraph",
                    detail = "Route '$route' entered with authenticated=false (deepLink=$isDeepLink)"
                )
            )
        }

        if (route == lastRoute && (now - lastRouteElapsedMs) in 1..1200L) {
            routeRepeatCount++
            if (routeRepeatCount >= 3) {
                safePush(
                    ForensicEvidence(
                        traceId = traceId,
                        elapsedMs = now,
                        kind = ForensicsConflictKind.NAV_LOOP_OR_STUCK_STACK,
                        source = "AppNavGraph",
                        detail = "Route '$route' repeated $routeRepeatCount times within 1.2s"
                    )
                )
            }
        } else {
            routeRepeatCount = 1
        }
        lastRoute = route
        lastRouteElapsedMs = now
    }

    fun verifyR8Schemas(vararg classNames: String) {
        val now = SystemClock.elapsedRealtime()
        val missing = classNames.filter { name ->
            runCatching { Class.forName(name) }.isFailure
        }
        if (missing.isNotEmpty()) {
            safePush(
                ForensicEvidence(
                    traceId = newTraceId("r8"),
                    elapsedMs = now,
                    kind = ForensicsConflictKind.R8_SCHEMA_MISMATCH,
                    source = "R8Guard",
                    detail = "Missing/stripped classes after minification: ${missing.joinToString()}"
                )
            )
        }
    }

    fun snapshotJson(packageName: String, versionCode: Long): String {
        val items = synchronized(lock) { buffer.toList() }
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        val body = items.joinToString(",") {
            """{"traceId":"${esc(it.traceId)}","elapsedMs":${it.elapsedMs},"kind":"${it.kind.name}","src":"${esc(it.source)}","detail":"${esc(it.detail)}"}"""
        }
        return """{"pkg":"${esc(packageName)}","versionCode":$versionCode,"circuitTripped":${circuitTripped.get()},"internalErrors":${engineInternalErrors.get()},"count":${items.size},"evidence":[$body]}"""
    }
}

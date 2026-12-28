@file:OptIn(io.github.jan.supabase.annotations.SupabaseInternal::class)

package com.numberone.numberone.data.remote.supabase

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.ConnectionPool
import okhttp3.Protocol
import java.util.concurrent.TimeUnit

/** Shared Supabase client configured for the connected Number One project. */
object SupabaseClientProvider {
    private const val SUPABASE_URL = "https://rlxcsnposxvsyhwtmgbz.supabase.co"
    // A Supabase publishable key is intended for use in client applications. RLS remains the security boundary.
    private const val SUPABASE_PUBLISHABLE_KEY = "sb_publishable_0JRFmUNoVPY-SJjde4UmRg_MiFs94lD"

    /**
     * Connect budget. 5 s was too tight for slow networks and VPNs, which made lists look empty.
     * 15 s still fails a dead network quickly while letting a slow handshake finish.
     */
    private const val CONNECT_TIMEOUT_MS = 15_000L
    /**
     * Upper bound for a whole request. Kept above the longest screen-level timeout (55 s for wallet
     * purchases) so a slow but valid purchase is not cut off by the transport layer.
     */
    private const val REQUEST_TIMEOUT_MS = 55_000L

    val client: SupabaseClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        createSupabaseClient(
            supabaseUrl = SUPABASE_URL,
            supabaseKey = SUPABASE_PUBLISHABLE_KEY
        ) {
            // OkHttp negotiates HTTP/2 over TLS (ALPN) and reuses warm connections. Each request then
            // skips the TLS handshake that a fresh connection would pay for.
            httpEngine = OkHttp.create {
                config {
                    protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                    // Keep up to 8 idle connections alive for 5 minutes, so consecutive requests reuse them.
                    connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
                    retryOnConnectionFailure(true)
                    connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                }
            }
            httpConfig {
                install(HttpTimeout) {
                    connectTimeoutMillis = CONNECT_TIMEOUT_MS
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                    socketTimeoutMillis = REQUEST_TIMEOUT_MS
                }
            }
            install(Auth) {
                autoLoadFromStorage = true
                alwaysAutoRefresh = true
                // The server issues Google / email-link sessions as implicit tokens in the URL fragment
                // (numberone://login-callback#access_token=...), so the client must use the same flow.
                flowType = FlowType.IMPLICIT
                scheme = "numberone"
                host = "login-callback"
            }
            install(Postgrest)
            install(Storage)
            install(Realtime)
            install(Functions)
        }
    }

    /**
     * Runs a Supabase call with a valid session attached.
     *
     * Stored sessions load asynchronously: a request started before that finishes would go out as a
     * guest and be rejected. This restores the session first, and if the server still rejects the
     * token (expired or 401), refreshes it once and retries. Other errors are rethrown unchanged.
     */
    suspend fun <T> withAuth(block: suspend () -> T): T {
        ensureSessionLoaded()
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isAuthFailure(e)) throw e
            runCatching { client.auth.refreshCurrentSession() }
            block()
        }
    }

    private suspend fun ensureSessionLoaded() {
        if (client.auth.currentUserOrNull() != null && client.auth.currentAccessTokenOrNull() == null) {
            runCatching { client.auth.refreshCurrentSession() }
        }
    }

    private fun isAuthFailure(e: Exception): Boolean {
        val m = e.message.orEmpty().lowercase()
        return "401" in m || "jwt" in m || "expired" in m || "unauthorized" in m || "invalid token" in m
    }
}

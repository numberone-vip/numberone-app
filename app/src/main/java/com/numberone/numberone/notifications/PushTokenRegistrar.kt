package com.numberone.numberone.notifications

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.numberone.numberone.core.diagnostics.AppBlackBox
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider
import com.numberone.numberone.di.AppContainer
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Sends this device's FCM token to the backend for the signed-in user.
 *
 * Safe to call at any time: it does nothing when Firebase is not configured or not yet
 * initialized, bounds the wait for a token, and never throws into the UI.
 *
 * Telemetry policy: temporary network conditions are logged locally only and are never
 * sent to the admin Telegram channel; only persistent failures are reported.
 */
object PushTokenRegistrar {

    private const val TOKEN_TIMEOUT_MS = 10_000L
    private const val PREFS = "push_token"
    private const val KEY_PENDING_TOKEN = "pending_fcm_token"

    /** Variant for call sites without an Activity context (sign-in, app startup). */
    suspend fun registerCurrent(): Unit = registerCurrent(AppContainer.applicationContext())

    suspend fun registerCurrent(context: Context) {
        try {
            val appContext = context.applicationContext
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                if (shouldRecordNotInit(appContext)) {
                    AppBlackBox.record(
                        "PUSH_REG_ERR",
                        "firebase_not_initialized",
                        "no FirebaseApp instance (google-services.json / init)"
                    )
                }
                return
            }
            val fresh = fetchToken()
            if (fresh == null) {
                AppLog.warn("Push", "FirebaseMessaging token null or timed out")
            } else {
                savePending(appContext, fresh)
            }
            uploadPending(appContext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Firebase unavailable or delayed: never crash, but record why.
            AppLog.warn("Push", "push registration skipped", e)
        }
    }

    /** Called on FCM token refresh: keep the token locally, upload it if a session exists. */
    suspend fun onTokenRefreshed(context: Context, token: String) {
        val appContext = context.applicationContext
        savePending(appContext, token)
        uploadPending(appContext)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun savePending(context: Context, token: String) {
        prefs(context).edit().putString(KEY_PENDING_TOKEN, token).apply()
    }

    /**
     * Sends the locally saved token only when a signed-in session exists, so no request
     * goes to the server without a session (avoids 401). A token that is not yet uploaded
     * stays saved and is sent on the next call (sign-in, Home visit, or token refresh).
     */
    private suspend fun uploadPending(context: Context) {
        val token = prefs(context).getString(KEY_PENDING_TOKEN, null)?.takeIf { it.isNotBlank() } ?: return
        if (SupabaseClientProvider.client.auth.currentUserOrNull() == null) {
            // Expected state before sign-in: local log only, nothing is sent to Telegram.
            AppLog.warn("Push", "token kept locally until sign-in")
            return
        }
        AppContainer.virtualNumberRepository.registerDeviceToken(token)
            .onSuccess {
                AppLog.warn("Push", "token_registered")
                // Clear only if no newer token was saved while uploading.
                if (prefs(context).getString(KEY_PENDING_TOKEN, null) == token) {
                    prefs(context).edit().remove(KEY_PENDING_TOKEN).apply()
                }
            }
            .onFailure {
                AppLog.warn("Push", "device token registration failed", it)
                // Temporary network trouble is retried automatically; report only persistent failures.
                if (!isTransientNetworkError(it)) {
                    AppBlackBox.record(
                        "PUSH_REG_ERR",
                        "upload_failed",
                        AppLog.sanitize(it.message) ?: it.javaClass.simpleName
                    )
                }
            }
    }

    /** True for connectivity problems that resolve on their own (no DNS, timeout, dropped connection). */
    private fun isTransientNetworkError(t: Throwable): Boolean {
        var current: Throwable? = t
        var depth = 0
        while (current != null && depth < 8) {
            if (current is java.io.IOException) return true
            val msg = current.message.orEmpty().lowercase()
            if (TRANSIENT_MARKERS.any { msg.contains(it) }) return true
            current = current.cause?.takeIf { it !== current }
            depth++
        }
        return false
    }

    private val TRANSIENT_MARKERS = listOf(
        "timeout", "timed out", "unable to resolve host", "failed to connect",
        "network", "connection reset", "connection abort", "no address associated"
    )

    private suspend fun fetchToken(): String? = withTimeoutOrNull(TOKEN_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            try {
                FirebaseMessaging.getInstance().token
                    .addOnSuccessListener { token -> if (continuation.isActive) continuation.resume(token) }
                    .addOnFailureListener { if (continuation.isActive) continuation.resume(null) }
            } catch (e: Throwable) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    private fun shouldRecordNotInit(context: Context): Boolean {
        val prefs = context.getSharedPreferences("push_registrar_guards", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong("last_not_init_ts", 0L)
        val cooldownMs = 6L * 60L * 60L * 1000L
        if (now - last < cooldownMs) return false
        prefs.edit().putLong("last_not_init_ts", now).apply()
        return true
    }
}

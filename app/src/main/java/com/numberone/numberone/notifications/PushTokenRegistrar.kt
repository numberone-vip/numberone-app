package com.numberone.numberone.notifications

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.core.diagnostics.AppBlackBox
import com.numberone.numberone.data.remote.SupabaseClientProvider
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
 */
object PushTokenRegistrar {

    private const val TOKEN_TIMEOUT_MS = 10_000L
    private const val PREFS = "push_token"
    private const val KEY_PENDING_TOKEN = "pending_fcm_token"

    /** Variant for call sites without an Activity context (sign-in, app startup). */
    suspend fun registerCurrent(): Unit = registerCurrent(AppContainer.applicationContext())

    suspend fun registerCurrent(context: Context) {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) return
            fetchToken()?.let { savePending(context, it) }
            uploadPending(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Firebase unavailable or delayed: never crash, but record why.
            AppLog.warn("Push", "push registration skipped", e)
            AppBlackBox.record("PUSH_REG_ERR", "fetch_token_failed", e.message)
        }
    }

    /** Called on FCM token refresh: keep the token locally, upload it if a session exists. */
    suspend fun onTokenRefreshed(context: Context, token: String) {
        savePending(context, token)
        uploadPending(context)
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
            AppLog.warn("Push", "token kept locally until sign-in")
            return
        }
        AppContainer.virtualNumberRepository.registerDeviceToken(token)
            .onSuccess {
                // Clear only if no newer token was saved while uploading.
                if (prefs(context).getString(KEY_PENDING_TOKEN, null) == token) {
                    prefs(context).edit().remove(KEY_PENDING_TOKEN).apply()
                }
            }
            .onSuccess { AppBlackBox.record("PUSH_REG_OK", "token_registered", "len=\${token.length}") }
            .onFailure { AppLog.warn("Push", "device token registration failed", it); AppBlackBox.record("PUSH_REG_ERR", "api_register_failed", it.message) }
    }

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
}

package com.numberone.numberone.calls.inbound

import android.content.Context
import androidx.compose.runtime.Composable

/**
 * Full-screen intent is no longer requested. Incoming calls use a heads-up notification instead,
 * so the app never forces a full-screen permission on the user.
 */
object FullScreenIntentPermission {
    fun isGranted(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = true

    fun openSettings(@Suppress("UNUSED_PARAMETER") context: Context) = Unit
}

/** Kept so existing screens still compile. It renders nothing, so no permission card appears. */
@Composable
fun FullScreenIntentNotice() = Unit

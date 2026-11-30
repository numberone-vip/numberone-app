package com.numberone.numberone.core.util

import android.content.Context
import android.provider.Settings

/** Stable per-device identifier used to enforce the one-time free trial. Empty if unavailable. */
object DeviceId {
    fun get(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
}

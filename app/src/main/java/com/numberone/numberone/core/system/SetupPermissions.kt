package com.numberone.numberone.core.system

import android.Manifest
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Special system screens that cannot be granted with a plain runtime-permission dialog. */
enum class SetupStep { BATTERY, OVERLAY, FULL_SCREEN, CALL_REDIRECTION }

/** Current state of the setup items shown by the one-tap setup wizard. */
data class SetupStatus(
    val standardGranted: Boolean,
    val batteryUnrestricted: Boolean,
    val overlayAllowed: Boolean,
    val fullScreenAllowed: Boolean,
    val callRedirectionHeld: Boolean
) {
    val allDone: Boolean
        get() = standardGranted && batteryUnrestricted && callRedirectionHeld

    /** Special steps still missing, in the order they should be opened. */
    fun missingSteps(): List<SetupStep> = buildList {
        if (!batteryUnrestricted) add(SetupStep.BATTERY)
        if (!callRedirectionHeld) add(SetupStep.CALL_REDIRECTION)
    }
}

object SetupPermissions {

    /** Runtime permissions requested in one batch: microphone, contacts and, on Android 13+, notifications. */
    val standardPermissions: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS)
        }

    fun read(context: Context): SetupStatus {
        val standard = standardPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        val battery = context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true
        // Overlay and full-screen intent are no longer requested. Incoming calls use a heads-up notification.
        val overlay = true
        val fullScreen = true
        val redirect = Build.VERSION.SDK_INT < 29 ||
            context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION) == true
        return SetupStatus(
            standardGranted = standard,
            batteryUnrestricted = battery,
            overlayAllowed = overlay,
            fullScreenAllowed = fullScreen,
            callRedirectionHeld = redirect
        )
    }

    /** Opens the "Display over other apps" page for this app (one tap in the setup card). */
    fun overlaySettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))

    fun fullScreenSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
            data = Uri.parse("package:${context.packageName}")
        }
}

/**
 * Setup status that refreshes every time the screen comes back to the foreground,
 * so a card or a row flips to a check mark as soon as the user returns from system settings.
 */
@Composable
fun rememberSetupStatus(): MutableState<SetupStatus> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val status = remember { mutableStateOf(SetupPermissions.read(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                status.value = SetupPermissions.read(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return status
}


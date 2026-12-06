package com.numberone.numberone.calls.inbound

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.numberone.numberone.core.components.NOButton
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.localization.tr

/** Full-screen intent permission: required on Android 14+ for incoming calls to open over the lock screen. */
object FullScreenIntentPermission {

    /** True below Android 14, where the permission is granted with the app. */
    fun isGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        return checkGranted34(context)
    }

    @RequiresApi(34)
    private fun checkGranted34(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    /** Opens the screen where the user can allow full-screen notifications for this app. */
    fun openSettings(context: Context) {
        val intent = Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT")
            .setData(Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (!opened) {
            // Fallback for devices without the dedicated screen: open the app's settings page.
            val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(details) }
        }
    }
}

/**
 * Warning card shown only when the full-screen permission is missing (Android 14+).
 * It re-checks when the user comes back from settings, so it disappears once allowed.
 */
@Composable
fun FullScreenIntentNotice() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(FullScreenIntentPermission.isGranted(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = FullScreenIntentPermission.isGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (granted) return

    NOCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                tr("فعّل عرض المكالمات الواردة فوق الشاشة"),
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                tr("حتى تظهر المكالمة الواردة بملء الشاشة حتى لو التطبيق مغلق، فعّل إذن الإشعار بملء الشاشة لـ Number One."),
                style = MaterialTheme.typography.bodySmall
            )
            NOButton(
                text = tr("فتح الإعدادات"),
                onClick = { FullScreenIntentPermission.openSettings(context) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

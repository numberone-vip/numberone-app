package com.numberone.numberone.calls.inbound

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.numberone.numberone.core.diagnostics.AppBlackBox
import com.numberone.numberone.core.localization.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Keeps the app alive while an inbound call rings or is connected, and shows the
 * full-screen incoming-call notification. When "display over other apps" is granted,
 * it also opens the call screen directly, which Samsung devices on Android 14+ need.
 * It stops by itself once the call has ended.
 */
class InboundCallService : Service() {
    private var scope: CoroutineScope? = null
    private var sawCall = false
    private var lastLaunchedCallId: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()

        // Android requires startForeground() within 5 seconds of startForegroundService().
        // It is called on every start, including ACTION_END. If it fails (for example the
        // phone-call foreground permission is missing), stop instead of crashing the app.
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        }.isSuccess
        AppBlackBox.record(
            "INBOUND_SVC",
            if (started) "foreground_ok" else "foreground_failed",
            "action=${intent?.action ?: "none"}"
        )
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_END) {
            InboundCallController.endCurrent()
            stopSelf()
            return START_NOT_STICKY
        }

        if (scope == null) {
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            scope = sc
            // Safety net: if no INVITE arrives in time, do not keep the notification forever.
            sc.launch {
                delay(NO_CALL_TIMEOUT_MS)
                if (!sawCall) {
                    AppBlackBox.record("INBOUND_SVC", "no_invite_timeout", "no INVITE within ${NO_CALL_TIMEOUT_MS}ms")
                    stopSelf()
                }
            }
            sc.launch {
                // StateFlow emits its current value first, so a call that arrived before
                // the service started is also handled here.
                InboundCallController.incoming.collect { call ->
                    if (call != null) {
                        sawCall = true
                        if (call.callId != lastLaunchedCallId) {
                            lastLaunchedCallId = call.callId
                            openCallScreen()
                        }
                    } else if (sawCall) {
                        AppBlackBox.record("INBOUND_SVC", "call_gone_stopping", "incoming state cleared")
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    /**
     * Opens the call screen directly. Background activity starts are blocked on Android 10+
     * unless the app can draw over other apps, so this only runs when that permission is on.
     * Otherwise the full-screen notification is the path that opens the screen.
     */
    private fun openCallScreen() {
        if (!Settings.canDrawOverlays(this)) {
            AppBlackBox.record("INBOUND_SVC", "overlay_missing", "direct launch skipped, relying on full-screen intent")
            return
        }
        runCatching {
            startActivity(
                Intent(this, InboundCallActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
            )
            AppBlackBox.record("INBOUND_SVC", "direct_launch_ok", "callId=${lastLaunchedCallId}")
        }.onFailure {
            AppBlackBox.record("INBOUND_SVC", "direct_launch_failed", it.message ?: "unknown")
        }
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        // Channel importance cannot be raised on an existing channel, and Samsung devices may
        // keep a silenced copy of the old one. Remove the old channel and use a new ID.
        if (manager.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        }
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                tr("المكالمات الواردة"),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = tr("إشعارات المكالمات الواردة على أرقامك")
                setSound(null, null) // the ringtone is played by the controller
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(true)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openScreen = PendingIntent.getActivity(
            this,
            REQ_FULL_SCREEN,
            Intent(this, InboundCallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val answer = actionIntent(InboundCallActionReceiver.ACTION_ANSWER, REQ_ANSWER)
        val decline = actionIntent(InboundCallActionReceiver.ACTION_DECLINE, REQ_DECLINE)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle(tr("مكالمة واردة"))
            .setContentText(tr("اضغط للرد"))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openScreen)
            .setFullScreenIntent(openScreen, true)
            .addAction(0, tr("رفض"), decline)
            .addAction(0, tr("رد"), answer)
            .build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            this,
            requestCode,
            Intent(this, InboundCallActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    companion object {
        /** New channel ID: the old "inbound_calls" channel may have been created at a lower importance. */
        const val CHANNEL_ID = "inbound_calls_v2"
        private const val LEGACY_CHANNEL_ID = "inbound_calls"
        const val NOTIFICATION_ID = 7101
        /** Intent action that ends the service (sent when the server reports the call ended). */
        const val ACTION_END = "com.numberone.numberone.inbound.END"
        /** How long to wait for an INVITE before giving up and removing the notification. */
        const val NO_CALL_TIMEOUT_MS = 20_000L
        private const val REQ_FULL_SCREEN = 1
        private const val REQ_ANSWER = 2
        private const val REQ_DECLINE = 3

        /**
         * Starts the service for a ringing call. Returns false when Android refuses the start
         * (background restrictions), so the caller can record it instead of crashing.
         */
        fun start(context: Context): Boolean = runCatching {
            context.startForegroundService(Intent(context, InboundCallService::class.java))
        }.isSuccess
    }
}

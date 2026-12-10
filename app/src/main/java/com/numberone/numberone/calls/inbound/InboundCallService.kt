package com.numberone.numberone.calls.inbound

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.numberone.numberone.core.diagnostics.AppBlackBox
import com.numberone.numberone.core.localization.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles an inbound call while it rings or is connected, and shows the full-screen
 * incoming-call notification. It runs in the foreground when Android allows it, and
 * falls back to a plain high-priority notification when it does not.
 * It stops by itself once the call has ended.
 */
class InboundCallService : Service() {
    private var scope: CoroutineScope? = null
    private var sawCall = false
    private var lastLaunchedCallId: String? = null
    private var isForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        // The service now owns the notification, so drop any service-less watcher.
        fallbackJob?.cancel()
        fallbackJob = null

        // Every startForegroundService() call expects a startForeground() attempt.
        val promoted = promoteToForeground(intent?.action)

        if (intent?.action == ACTION_END) {
            InboundCallController.endCurrent()
            cancelNotification(this)
            stopSelf()
            return START_NOT_STICKY
        }

        // A failed re-promotion does not remove an existing foreground state.
        if (!promoted && !isForeground) postNotification(this)

        if (scope == null) startWatching()
        return START_NOT_STICKY
    }

    private fun promoteToForeground(action: String?): Boolean {
        val candidates = foregroundTypes(this)
        if (candidates.isEmpty()) {
            AppBlackBox.record("INBOUND_SVC", "foreground_no_eligible_type", "action=${action ?: "none"}")
            return false
        }
        val notification = buildNotification(this)
        for (type in candidates) {
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
                isForeground = true
                AppBlackBox.record("INBOUND_SVC", "foreground_ok", "type=$type action=${action ?: "none"}")
                return true
            } catch (e: SecurityException) {
                recordFailure(type, action, e)
            } catch (e: IllegalStateException) {
                // Includes ForegroundServiceStartNotAllowedException (API 31+).
                recordFailure(type, action, e)
            } catch (e: IllegalArgumentException) {
                // The type is not declared in the manifest.
                recordFailure(type, action, e)
            }
        }
        return false
    }

    private fun recordFailure(type: Int, action: String?, e: Exception) {
        AppBlackBox.record(
            "INBOUND_SVC",
            "foreground_failed",
            "type=$type action=${action ?: "none"} ${e.javaClass.simpleName}: ${e.message}"
        )
    }

    private fun startWatching() {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = sc
        // Safety net: if no INVITE arrives in time, do not keep the notification forever.
        sc.launch {
            delay(NO_CALL_TIMEOUT_MS)
            if (!sawCall) {
                AppBlackBox.record("INBOUND_SVC", "no_invite_timeout", "no INVITE within ${NO_CALL_TIMEOUT_MS}ms")
                cancelNotification(this@InboundCallService)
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
                    }
                } else if (sawCall) {
                    AppBlackBox.record("INBOUND_SVC", "call_gone_stopping", "incoming state cleared")
                    cancelNotification(this@InboundCallService)
                    stopSelf()
                }
            }
        }
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        if (InboundCallController.incoming.value == null) {
            cancelNotification(this)
        } else if (!isForeground) {
            // Android may destroy a background service while the call is still there.
            watchWithoutService(applicationContext)
        }
        super.onDestroy()
    }

    companion object {
        /** New channel ID: the old "inbound_calls" channel may have been created at a lower importance. */
        const val CHANNEL_ID = "inbound_calls_v3"
        private const val LEGACY_CHANNEL_ID = "inbound_calls"
        const val NOTIFICATION_ID = 7101
        /** Intent action that ends the service (sent when the server reports the call ended). */
        const val ACTION_END = "com.numberone.numberone.inbound.END"
        /** How long to wait for an INVITE before giving up and removing the notification. */
        const val NO_CALL_TIMEOUT_MS = 20_000L
        private const val REQ_FULL_SCREEN = 1
        private const val REQ_ANSWER = 2
        private const val REQ_DECLINE = 3

        private var fallbackJob: Job? = null

        /**
         * Starts handling a ringing call. Returns true when either the service started
         * or the fallback notification was posted.
         */
        fun start(context: Context): Boolean {
            val app = context.applicationContext
            ensureChannel(app)
            // Without an eligible type, startForegroundService() would end in a crash.
            if (foregroundTypes(app).isNotEmpty()) {
                try {
                    app.startForegroundService(Intent(app, InboundCallService::class.java))
                    return true
                } catch (e: SecurityException) {
                    AppBlackBox.record("INBOUND_SVC", "start_refused", "${e.javaClass.simpleName}: ${e.message}")
                } catch (e: IllegalStateException) {
                    AppBlackBox.record("INBOUND_SVC", "start_refused", "${e.javaClass.simpleName}: ${e.message}")
                }
            }
            val posted = postNotification(app)
            if (posted) watchWithoutService(app)
            return posted
        }

        /**
         * Foreground types the app may use now, best first.
         * MICROPHONE can still be refused from the background; the caller handles that.
         */
        private fun foregroundTypes(context: Context): List<Int> {
            // Before API 29 the type is ignored.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return listOf(0)

            fun granted(permission: String) =
                ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

            val api34 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            val types = mutableListOf<Int>()

            val isDefaultDialer =
                context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage == context.packageName
            if (!api34 ||
                (granted(Manifest.permission.FOREGROUND_SERVICE_PHONE_CALL) &&
                    (granted(Manifest.permission.MANAGE_OWN_CALLS) || isDefaultDialer))
            ) {
                types += ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                granted(Manifest.permission.RECORD_AUDIO) &&
                (!api34 || granted(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE))
            ) {
                types += ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            return types
        }

        /** Same lifetime rules as the service, for when no service could be started. */
        private fun watchWithoutService(context: Context) {
            fallbackJob?.cancel()
            fallbackJob = CoroutineScope(Dispatchers.Main).launch {
                val call = withTimeoutOrNull(NO_CALL_TIMEOUT_MS) {
                    InboundCallController.incoming.first { it != null }
                }
                if (call != null) {
                    InboundCallController.incoming.first { it == null }
                }
                cancelNotification(context)
            }
        }

        @SuppressLint("MissingPermission")
        private fun postNotification(context: Context): Boolean {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) {
                AppBlackBox.record("INBOUND_SVC", "notify_blocked", "notifications disabled")
                return false
            }
            return try {
                manager.notify(NOTIFICATION_ID, buildNotification(context))
                AppBlackBox.record("INBOUND_SVC", "fallback_notification", "posted")
                true
            } catch (e: SecurityException) {
                AppBlackBox.record("INBOUND_SVC", "notify_failed", e.message ?: "unknown")
                false
            }
        }

        private fun cancelNotification(context: Context) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            // Channel importance cannot be raised on an existing channel, and Samsung devices may
            // keep a silenced copy of the old one. Remove the old channel and use a new ID.
            if (manager.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
                // Deleting a channel used by a foreground service throws SecurityException.
                runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
            }
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    tr("المكالمات الواردة"),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = tr("إشعارات المكالمات الواردة على أرقامك")
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    enableVibration(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setBypassDnd(true)
                }
                manager.createNotificationChannel(channel)
            }
        }

        /**
         * Heads-up call notification. It shows the caller and the number that was dialled, with Answer and
         * Decline. Nothing forces a full-screen screen: Answer and a tap on the card open the call screen directly.
         */
        private fun buildNotification(context: Context): Notification {
            val openScreen = PendingIntent.getActivity(
                context,
                REQ_FULL_SCREEN,
                Intent(context, InboundCallActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            // An activity PendingIntent is allowed to open the screen straight from the notification button.
            val answer = PendingIntent.getActivity(
                context,
                REQ_ANSWER,
                Intent(context, InboundCallActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(InboundCallActivity.EXTRA_AUTO_ANSWER, true),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val decline = actionIntent(context, InboundCallActionReceiver.ACTION_DECLINE, REQ_DECLINE)
            val call = InboundCallController.incoming.value
            val caller = call?.fromNumber?.takeIf { it.isNotBlank() } ?: tr("مكالمة واردة")
            val dialled = call?.phoneNumber?.takeIf { it.isNotBlank() }

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(context.applicationInfo.icon)
                .setContentTitle(caller)
                .setContentText(dialled?.let { tr("مكالمة واردة إلى ") + it } ?: tr("اضغط للرد"))
                .setSubText(tr("NUMBER ONE"))
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(openScreen)
                .addAction(0, tr("رفض"), decline)
                .addAction(0, tr("رد"), answer)
                .build()
        }

        private fun actionIntent(context: Context, action: String, requestCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(context, InboundCallActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
    }
}


package com.numberone.numberone.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.numberone.numberone.core.localization.tr

/**
 * Keeps an active call alive while the screen is off or the app is in the background.
 * It holds the microphone foreground type, a partial wake lock and audio focus.
 * It does NOT touch billing, ringing or navigation; those stay in the call flow.
 */
class CallForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var focusRequest: AudioFocusRequest? = null
    private var modeChanged = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        Log.i(TAG, "audio focus changed: $change")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            releaseAll()
            stopSelf()
            return START_NOT_STICKY
        }
        val destination = intent?.getStringExtra(EXTRA_DESTINATION).orEmpty()
        ensureChannel()
        val notification = buildNotification(destination)
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isActive = true
        acquireWakeLock()
        requestFocus()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseAll()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NumberOne:call").apply {
            setReferenceCounted(false)
            acquire(MAX_CALL_WAKE_MS)
        }
    }

    private fun requestFocus() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        runCatching {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            modeChanged = true
        }
        if (focusRequest != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusRequest = request
        am.requestAudioFocus(request)
    }

    private fun releaseAll() {
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        runCatching {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
            if (modeChanged) am.mode = AudioManager.MODE_NORMAL
        }
        focusRequest = null
        modeChanged = false
        isActive = false
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, tr("المكالمات الجارية"), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
        }
    }

    private fun buildNotification(destination: String): Notification {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val contentIntent = launch?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val text = if (destination.isNotBlank()) "${tr("مكالمة مع")} $destination" else tr("مكالمة جارية")
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle(tr("مكالمة جارية"))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)
            .build()
    }

    companion object {
        fun requestStop(context: Context) {
            val intent = Intent(context.applicationContext, CallForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.applicationContext.startService(intent)
        }

        /** True while an outbound call holds this service. */
        @Volatile var isActive: Boolean = false
            private set

        private const val TAG = "CallForegroundService"
        private const val ACTION_STOP = "com.numberone.numberone.calls.STOP"
        private const val EXTRA_DESTINATION = "destination"
        private const val CHANNEL_ID = "ongoing_calls"
        private const val NOTIFICATION_ID = 4107
        private const val MAX_CALL_WAKE_MS = 4L * 60L * 60L * 1000L

        /** Call when a call starts. Safe to call from the foreground. */
        fun start(context: Context, destination: String) {
            val intent = Intent(context, CallForegroundService::class.java)
                .putExtra(EXTRA_DESTINATION, destination)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        /** Call when the call ends, whatever the reason. */
        fun stop(context: Context) {
            val intent = Intent(context, CallForegroundService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }
}

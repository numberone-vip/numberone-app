package com.numberone.audio

import android.content.Context
import android.media.AudioFocusRequest
import android.os.Handler
import android.os.Looper
import com.numberone.telemetry.AppErrorLogger
import java.util.concurrent.atomic.AtomicBoolean

class CallAudioBridge(
    private val context: Context,
    private val supabaseUrl: String,
    private val bearerTokenProvider: () -> String,
    private val userIdProvider: () -> String?,
    private val userEmailProvider: () -> String?,
    private val hasActiveCallProvider: () -> Boolean,
    private val releaseSipAndWebRtcMediaProvider: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioFocusRequested = AtomicBoolean(false)
    private val appVersion = AppErrorLogger.currentAppVersion(context)

    private val controller = AudioSelfHealController(
        context = context,
        appVersion = appVersion,
        hasActiveCall = hasActiveCallProvider,
        isAudioFocusRequestedProvider = { audioFocusRequested.get() },
        releaseSipAndWebRtcMedia = releaseSipAndWebRtcMediaProvider,
        logSelfHeal = { category, title, detail, deviceInfo, ver ->
            AppErrorLogger.logAsync(
                supabaseUrl = supabaseUrl,
                anonOrAccessToken = bearerTokenProvider(),
                userId = userIdProvider(),
                userEmail = userEmailProvider(),
                category = category,
                errorTitle = title,
                errorDetail = detail,
                appVersion = ver,
                deviceInfo = deviceInfo
            )
        }
    )

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            controller.tryHealIfStuck()
            mainHandler.postDelayed(this, AudioSelfHealController.BASE_INTERVAL_MS)
        }
    }

    fun onAudioFocusAcquired(request: AudioFocusRequest?) {
        audioFocusRequested.set(true)
        controller.setFocusRequest(request)
    }

    fun onAudioFocusReleased() {
        audioFocusRequested.set(false)
        controller.setFocusRequest(null)
    }

    fun startWatchdog() {
        mainHandler.removeCallbacks(watchdogRunnable)
        mainHandler.postDelayed(watchdogRunnable, AudioSelfHealController.BASE_INTERVAL_MS)
    }

    fun stopWatchdog() {
        mainHandler.removeCallbacks(watchdogRunnable)
    }

    fun triggerImmediateCheckIfSafe() {
        controller.tryHealIfStuck()
    }
}

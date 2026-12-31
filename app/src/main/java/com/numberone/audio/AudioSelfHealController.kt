package com.numberone.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger

class AudioSelfHealController(
    private val context: Context,
    private val appVersion: String,
    private val hasActiveCall: () -> Boolean,
    private val isAudioFocusRequestedProvider: () -> Boolean,
    private val releaseSipAndWebRtcMedia: () -> Unit,
    private val logSelfHeal: (
        category: String,
        title: String,
        detail: String,
        deviceInfo: String,
        appVersion: String
    ) -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val consecutiveFailures = AtomicInteger(0)

    @Volatile
    private var nextAllowedResetElapsedMs: Long = 0L

    @Volatile
    private var currentBackoffMs: Long = BASE_INTERVAL_MS

    private var focusRequest: AudioFocusRequest? = null

    fun setFocusRequest(request: AudioFocusRequest?) {
        this.focusRequest = request
    }

    fun tryHealIfStuck(nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        if (nowElapsedMs < nextAllowedResetElapsedMs) return

        val mode = audioManager.mode
        if (mode == AudioManager.MODE_NORMAL) {
            consecutiveFailures.set(0)
            currentBackoffMs = BASE_INTERVAL_MS
            return
        }

        val focusRequested = isAudioFocusRequestedProvider()
        if (hasActiveCall()) {
            scheduleBackoff(
                mode = mode,
                reason = "activeCall=true, audioFocusRequested=$focusRequested",
                nowElapsedMs = nowElapsedMs,
                countAsFailure = false
            )
            return
        }

        val abandonedFocus = abandonAudioFocusSafely()
        var mediaReleased = false
        val mediaError = try {
            releaseSipAndWebRtcMedia()
            mediaReleased = true
            null
        } catch (t: Throwable) {
            "${t.javaClass.simpleName}:${t.message ?: "release_failed"}"
        }

        val resetSucceeded = try {
            audioManager.mode = AudioManager.MODE_NORMAL
            audioManager.mode == AudioManager.MODE_NORMAL
        } catch (_: Throwable) {
            false
        }

        val deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL}|API=${Build.VERSION.SDK_INT}"
        val reason = buildString {
            append("activeCall=false")
            append(", audioFocusRequested=").append(focusRequested)
            append(", abandonedFocus=").append(abandonedFocus)
            append(", mediaReleased=").append(mediaReleased)
            if (mediaError != null) append(", mediaError=").append(mediaError)
        }

        if (resetSucceeded && mediaReleased) {
            consecutiveFailures.set(0)
            currentBackoffMs = BASE_INTERVAL_MS
            nextAllowedResetElapsedMs = nowElapsedMs + BASE_INTERVAL_MS

            logSelfHeal(
                "SELF_HEAL",
                "audio_mode_reset",
                "Recovered stuck audio mode ($mode) back to MODE_NORMAL\nreason=$reason\nDevice: $deviceInfo",
                deviceInfo,
                appVersion
            )
        } else {
            scheduleBackoff(
                mode = mode,
                reason = reason,
                nowElapsedMs = nowElapsedMs,
                countAsFailure = true
            )
        }
    }

    private fun abandonAudioFocusSafely(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
                audioManager.abandonAudioFocusRequest(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun scheduleBackoff(
        mode: Int,
        reason: String,
        nowElapsedMs: Long,
        countAsFailure: Boolean
    ) {
        val failures = if (countAsFailure) consecutiveFailures.incrementAndGet() else consecutiveFailures.get()
        currentBackoffMs = if (failures >= 2) {
            (currentBackoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        } else {
            BASE_INTERVAL_MS
        }
        nextAllowedResetElapsedMs = nowElapsedMs + currentBackoffMs

        if (countAsFailure && (failures == 1 || failures % 3 == 0)) {
            val deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL}|API=${Build.VERSION.SDK_INT}"
            logSelfHeal(
                "SELF_HEAL",
                "audio_mode_reset_backoff",
                "Failed to reset audio mode ($mode); failures=$failures, next_wait_ms=$currentBackoffMs\nreason=$reason\nDevice: $deviceInfo",
                deviceInfo,
                appVersion
            )
        }
    }

    companion object {
        const val BASE_INTERVAL_MS = 20_000L
        const val MAX_BACKOFF_MS = 300_000L
    }
}

package com.numberone.numberone.core.diagnostics

import android.content.Context
import android.media.AudioManager
import com.numberone.numberone.calls.inbound.InboundCallController
import com.numberone.numberone.data.remote.OutboundCallBusy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

object SelfHealingEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watchdogJob: Job? = null

    fun start(context: Context) {
        if (watchdogJob?.isActive == true) return
        val appContext = context.applicationContext

        watchdogJob = scope.launch {
            while (isActive) {
                delay(20_000L)

                // 1. Auto-recover stuck audio mode when no call is active
                val outboundActive = OutboundCallBusy.active
                val inboundActive = InboundCallController.incomingCall.value != null
                if (!outboundActive && !inboundActive) {
                    healStuckAudioMode(appContext)
                }

                // 2. Auto-flush queued blackbox logs when network recovers
                AppBlackBox.flushPendingLogs()
            }
        }
    }

    private fun healStuckAudioMode(context: Context) {
        runCatching {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audioManager != null && audioManager.mode != AudioManager.MODE_NORMAL) {
                val stuckMode = audioManager.mode
                audioManager.mode = AudioManager.MODE_NORMAL
                audioManager.isSpeakerphoneOn = false
                AppBlackBox.record(
                    "SELF_HEAL",
                    "audio_mode_reset",
                    "Recovered stuck audio mode ($stuckMode) back to MODE_NORMAL"
                )
            }
        }
    }

    fun stop() {
        watchdogJob?.cancel()
        watchdogJob = null
    }
}

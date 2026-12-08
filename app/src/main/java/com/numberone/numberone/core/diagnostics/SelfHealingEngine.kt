package com.numberone.numberone.core.diagnostics

import android.content.Context
import android.media.AudioManager
import com.numberone.numberone.calls.inbound.InboundCallController
import com.numberone.numberone.calls.inbound.InboundCallFeature
import com.numberone.numberone.data.remote.OutboundCallBusy
import com.numberone.numberone.notifications.PushTokenRegistrar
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
    private var tickCount = 0
    private var incomingStuckTicks = 0

    fun start(context: Context) {
        if (watchdogJob?.isActive == true) return
        val appContext = context.applicationContext

        watchdogJob = scope.launch {
            while (isActive) {
                delay(20_000L)
                tickCount++

                val outboundActive = OutboundCallBusy.active
                val inboundCall = InboundCallController.incoming.value
                val inboundActive = inboundCall != null

                // 1. تحرير وضع الصوت العالق تلقائياً
                if (!outboundActive && !inboundActive) {
                    healStuckAudioMode(appContext)
                }

                // 2. تنظيف حالة الرنين العالقة لأكثر من 60 ثانية (3 دورات)
                if (inboundActive) {
                    incomingStuckTicks++
                    if (incomingStuckTicks >= 3) {
                        runCatching { InboundCallController.endCurrent() }
                        incomingStuckTicks = 0
                        AppBlackBox.record("SELF_HEAL", "stale_incoming_cleared", "Cleared stuck incoming call > 60s")
                    }
                } else {
                    incomingStuckTicks = 0
                }

                // 3. إعادة إنعاش تسجيل SIP تلقائياً إذا انقطع في الخلفية (كل 40 ثانية)
                if (tickCount % 2 == 0 && InboundCallFeature.isEnabled() && !outboundActive && !inboundActive) {
                    if (!InboundCallController.registered.value) {
                        runCatching {
                            InboundCallController.start(appContext)
                            AppBlackBox.record("SELF_HEAL", "sip_auto_reconnected", "Triggered SIP re-registration from watchdog")
                        }
                    }
                }

                // 4. محاولة إعادة مزامنة توكن الإشعارات كل دقيقتين (6 دورات) لضمان وصول FCM
                if (tickCount % 6 == 0) {
                    runCatching { PushTokenRegistrar.registerCurrent(appContext) }
                }

                // 5. تفريغ سجلات الأخطاء المعلقة إلى Supabase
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

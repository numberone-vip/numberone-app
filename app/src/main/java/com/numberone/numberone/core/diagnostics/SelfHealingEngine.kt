package com.numberone.numberone.core.diagnostics

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import com.numberone.audio.AudioSelfHealController
import com.numberone.numberone.calls.CallForegroundService
import com.numberone.numberone.calls.inbound.InboundCallController
import com.numberone.numberone.calls.inbound.InboundCallFeature
import com.numberone.numberone.data.remote.calls.OutboundCallBusy
import com.numberone.numberone.notifications.PushTokenRegistrar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

object SelfHealingEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watchdogJob: Job? = null
    private var tickCount = 0
    private var incomingStuckTicks = 0
    private var lastIncomingCallId: String? = null

    val audioResetCount = AtomicInteger(0)
    val staleClearedCount = AtomicInteger(0)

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
                val serviceActive = runCatching { CallForegroundService.isActive }.getOrDefault(false)

                // 1. تحرير وضع الصوت العالق تلقائياً
                if (!outboundActive && !inboundActive && !serviceActive) {
                    healStuckAudioMode(appContext)
                }

                // 2. تنظيف حالة الرنين العالقة لنفس المكالمة لأكثر من 60 ثانية (3 دورات)
                if (inboundCall != null) {
                    val callId = runCatching { inboundCall.callId }.getOrNull()
                    if (callId != null && callId == lastIncomingCallId) {
                        incomingStuckTicks++
                    } else {
                        lastIncomingCallId = callId
                        incomingStuckTicks = 1
                    }
                    if (incomingStuckTicks >= 3) {
                        runCatching { InboundCallController.endCurrent() }
                        staleClearedCount.incrementAndGet()
                        incomingStuckTicks = 0
                        lastIncomingCallId = null
                        AppBlackBox.record(
                            "SELF_HEAL",
                            "stale_incoming_cleared",
                            "Cleared stuck incoming call > 60s (total=${staleClearedCount.get()})"
                        )
                    }
                } else {
                    incomingStuckTicks = 0
                    lastIncomingCallId = null
                }

                // 3. إعادة إنعاش تسجيل SIP تلقائياً إذا انقطع في الخلفية (كل 40 ثانية)
                if (tickCount % 2 == 0 && hasActiveSession(appContext) && InboundCallFeature.isEnabled() && !outboundActive && !inboundActive) {
                    runCatching {
                        InboundCallController.start(appContext)
                    }
                }

                // 4. محاولة إعادة مزامنة توكن الإشعارات كل 10 دقائق (30 دورة) لتفادي الضغط
                if (tickCount % 30 == 0 && hasActiveSession(appContext)) {
                    runCatching { PushTokenRegistrar.registerCurrent(appContext) }
                }

                // 5. تفريغ سجلات الأخطاء المعلقة إلى Supabase
                AppBlackBox.flushPendingLogs()
            }
        }
    }

    private var audioController: AudioSelfHealController? = null

    
    private fun hasActiveSession(context: android.content.Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences("auth_session_hint", android.content.Context.MODE_PRIVATE)
        return prefs.getBoolean("has_session", false)
    }

private fun ensureAudioController(context: Context): AudioSelfHealController {
        return audioController ?: AudioSelfHealController(
            context = context.applicationContext,
            appVersion = runCatching {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pInfo.longVersionCode else @Suppress("DEPRECATION") pInfo.versionCode.toLong()
                "${pInfo.versionName ?: "unknown"} ($code)"
            }.getOrDefault("unknown"),
            hasActiveCall = {
                OutboundCallBusy.active ||
                    InboundCallController.incoming.value != null ||
                    runCatching { CallForegroundService.isActive }.getOrDefault(false)
            },
            isAudioFocusRequestedProvider = {
                runCatching { CallForegroundService.isActive }.getOrDefault(false)
            },
            releaseSipAndWebRtcMedia = {
                runCatching { CallForegroundService.requestStop(context.applicationContext) }
            },
            logSelfHeal = { category, title, detail, _, _ ->
                if (title == "audio_mode_reset") {
                    audioResetCount.incrementAndGet()
                }
                AppBlackBox.record(category, title, detail)
            }
        ).also { audioController = it }
    }

    private fun healStuckAudioMode(context: Context) {
        runCatching {
            ensureAudioController(context).tryHealIfStuck(SystemClock.elapsedRealtime())
        }
    }

    fun stop() {
        watchdogJob?.cancel()
        watchdogJob = null
    }
}

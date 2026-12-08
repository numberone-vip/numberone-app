package com.numberone.numberone.calls.inbound

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.SystemClock
import com.numberone.numberone.core.diagnostics.AppBlackBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns the inbound call lifecycle for the app process.
 * Everything here is a no-op while [InboundCallFeature.isEnabled] is false.
 */
object InboundCallController {

    /** What the overlay shows. [connected] turns true after the caller's ACK. */
    data class Ui(
        val callId: String,
        val phoneNumber: String,
        val fromNumber: String,
        val connected: Boolean,
        /** [SystemClock.elapsedRealtime] at the moment of answering; 0 while ringing. */
        val connectedAtMs: Long = 0L,
        val muted: Boolean = false,
        val speakerOn: Boolean = false,
    )

    private val _incoming = MutableStateFlow<Ui?>(null)
    val incoming: StateFlow<Ui?> = _incoming.asStateFlow()

    private val lock = Any()
    private var engine: InboundSipEngine? = null
    private var scope: CoroutineScope? = null
    private var appContext: Context? = null
    private var ringtone: Ringtone? = null

    /**
     * Reports whether an outbound call is active. While it returns true, an incoming INVITE is
     * answered with 486 Busy. Defaults to false; the outbound side can set it with
     * [setOutboundBusyProvider]. Audio mode is deliberately not used for this check, because a
     * stale audio mode from any app would reject every incoming call.
     */
    @Volatile private var outboundBusy: () -> Boolean = { false }

    fun setOutboundBusyProvider(provider: () -> Boolean) {
        outboundBusy = provider
    }

    private val listener = object : InboundSipEngine.Listener {
        override fun onRegistration(phoneNumber: String, registered: Boolean, detail: String?) {
            AppBlackBox.record("INBOUND_SIP", "reg=$registered ($phoneNumber)", detail)
        }

        override fun onIncoming(call: InboundSipEngine.InboundCall) {
            AppBlackBox.record(
                "INBOUND_RING",
                "onIncoming",
                "callId=${call.callId} from=${call.fromNumber} outboundBusy=${outboundBusy()} appCtx=${appContext != null}"
            )
            engine?.muted = false // the engine is reused, so mute must not carry over
            _incoming.value = Ui(call.callId, call.phoneNumber, call.fromNumber, connected = false)
            val app = appContext
            if (app == null) {
                AppBlackBox.record("INBOUND_RING", "no_app_context", "callId=${call.callId}")
                return
            }
            startRingtone(app)
            // Without this, a backgrounded app never shows the call: the service posts the
            // full-screen incoming-call notification. Android may refuse the start from the
            // background; both outcomes are recorded.
            val started = InboundCallService.start(app)
            AppBlackBox.record(
                "INBOUND_SVC",
                if (started) "service_start_ok" else "service_start_refused",
                "callId=${call.callId}"
            )
        }

        override fun onConnected(callId: String) {
            _incoming.value?.takeIf { it.callId == callId }?.let {
                _incoming.value = it.copy(connected = true)
            }
            stopRingtone()
        }

        override fun onEnded(callId: String, reason: String) {
            if (_incoming.value?.callId == callId) {
                _incoming.value = null
                stopRingtone()
                setInCommunication(false)
            }
        }
    }

    /** Starts registration for the signed-in user's numbers. Safe to call more than once. */
    fun start(context: Context) {
        if (!InboundCallFeature.isEnabled()) return
        synchronized(lock) {
            if (engine != null) return
            val app = context.applicationContext
            appContext = app
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = sc
            val eng = InboundSipEngine(sc, listener) { outboundBusy() }
            engine = eng
            sc.launch {
                val lines = runCatching { InboundNumbersRepository.lines() }.getOrDefault(emptyList())
                AppBlackBox.record(
                    "INBOUND_BOOT",
                    "lines_count=${lines.size}",
                    lines.joinToString { "${it.phoneNumber}@${it.domain}" }
                )
                if (lines.isNotEmpty()) eng.start(lines)
            }
        }
    }

    /** Stops registration and clears any ringing call. Call on sign-out. */
    fun stop() {
        val hadCall = _incoming.value != null
        synchronized(lock) {
            engine?.stop()
            engine = null
            scope?.cancel()
            scope = null
        }
        stopRingtone()
        _incoming.value = null
        if (hadCall) setInCommunication(false)
    }

    /** Answers the ringing call with instant 0ms UI feedback. */
    fun accept() {
        val current = _incoming.value
        AppBlackBox.record(
            "INBOUND_ANSWER",
            "accept_begin",
            "callId=${current?.callId} connected=${current?.connected} engine=${engine != null}"
        )
        if (current == null) {
            AppBlackBox.record("INBOUND_ANSWER", "accept_no_call", "no ringing call in state")
            return
        }
        val eng = engine
        if (eng == null) {
            AppBlackBox.record("INBOUND_ANSWER", "accept_no_engine", "callId=${current.callId}")
            return
        }
        if (current.connected) {
            AppBlackBox.record("INBOUND_ANSWER", "accept_already_connected", "callId=${current.callId}")
            return
        }
        // استجابة فورية للواجهة والصوت قبل إرسال إشارة الشبكة
        stopRingtone()
        _incoming.value = current.copy(connected = true, connectedAtMs = SystemClock.elapsedRealtime())
        setInCommunication(true)

        val jobScope = scope ?: CoroutineScope(Dispatchers.IO)
        jobScope.launch(Dispatchers.IO) {
            val result = runCatching { eng.accept(current.callId) }
            val ok = result.getOrDefault(false)
            AppBlackBox.record(
                "INBOUND_ANSWER",
                if (ok) "accept_ok" else "accept_failed",
                "callId=${current.callId} error=${result.exceptionOrNull()?.message ?: "none"}"
            )
            if (!ok) {
                _incoming.value = null
                setInCommunication(false)
            }
        }
    }

    /** Declines the ringing call with instant 0ms UI dismissal. */
    fun decline() {
        val current = _incoming.value ?: return
        // The notification keeps its Decline button after answering; it must send BYE then.
        if (current.connected) {
            hangup()
            return
        }
        stopRingtone()
        _incoming.value = null
        setInCommunication(false)
        val eng = engine ?: return
        val jobScope = scope ?: CoroutineScope(Dispatchers.IO)
        jobScope.launch(Dispatchers.IO) {
            runCatching { eng.decline(current.callId) }
        }
    }

    /** Ends whatever call is shown: declines it if still ringing, hangs up if connected. */
    fun endCurrent() {
        val current = _incoming.value ?: return
        if (current.connected) hangup() else decline()
    }

    /** Ends an answered call with instant 0ms UI dismissal. */
    fun hangup() {
        val current = _incoming.value ?: return
        stopRingtone()
        _incoming.value = null
        setInCommunication(false)
        val eng = engine ?: return
        val jobScope = scope ?: CoroutineScope(Dispatchers.IO)
        jobScope.launch(Dispatchers.IO) {
            runCatching { eng.hangup(current.callId) }
        }
    }

    /** Mutes or unmutes the microphone of the answered call. */
    fun toggleMute() {
        val current = _incoming.value?.takeIf { it.connected } ?: return
        val eng = engine ?: return
        val muted = !current.muted
        eng.muted = muted
        _incoming.update { if (it?.callId == current.callId) it.copy(muted = muted) else it }
    }

    /** Switches the answered call between the loudspeaker and the default route. */
    fun toggleSpeaker() {
        val current = _incoming.value?.takeIf { it.connected } ?: return
        val on = !current.speakerOn
        if (!routeToSpeaker(on)) return
        _incoming.update { if (it?.callId == current.callId) it.copy(speakerOn = on) else it }
    }

    private fun routeToSpeaker(on: Boolean): Boolean {
        val ctx = appContext ?: return false
        return runCatching {
            val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (on) {
                    val speaker = audio.availableCommunicationDevices
                        .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    speaker != null && audio.setCommunicationDevice(speaker)
                } else {
                    audio.clearCommunicationDevice()
                    true
                }
            } else {
                @Suppress("DEPRECATION")
                audio.isSpeakerphoneOn = on
                true
            }
        }.getOrDefault(false)
    }

    private fun startRingtone(context: Context) {
        stopRingtone()
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val r = RingtoneManager.getRingtone(context, uri) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) r.isLooping = true
            r.play()
            ringtone = r
        }
    }

    private fun stopRingtone() {
        runCatching { ringtone?.stop() }
        ringtone = null
    }

    private fun setInCommunication(on: Boolean) {
        val ctx = appContext ?: return
        runCatching {
            val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.mode = if (on) AudioManager.MODE_IN_COMMUNICATION else AudioManager.MODE_NORMAL
        }
        routeToSpeaker(false)
    }
}

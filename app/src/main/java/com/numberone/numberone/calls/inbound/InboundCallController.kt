package com.numberone.numberone.calls.inbound

import android.content.Context
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    )

    private val _incoming = MutableStateFlow<Ui?>(null)
    val incoming: StateFlow<Ui?> = _incoming.asStateFlow()

    private val lock = Any()
    private var engine: InboundSipEngine? = null
    private var scope: CoroutineScope? = null
    private var appContext: Context? = null
    private var ringtone: Ringtone? = null

    private val listener = object : InboundSipEngine.Listener {
        override fun onRegistration(phoneNumber: String, registered: Boolean, detail: String?) {
            // Registration status is internal for now; the overlay only reacts to calls.
        }

        override fun onIncoming(call: InboundSipEngine.InboundCall) {
            _incoming.value = Ui(call.callId, call.phoneNumber, call.fromNumber, connected = false)
            appContext?.let { startRingtone(it) }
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
            val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = sc
            val eng = InboundSipEngine(sc, listener) { audio.mode != AudioManager.MODE_NORMAL }
            engine = eng
            sc.launch {
                val lines = runCatching { InboundNumbersRepository.lines() }.getOrDefault(emptyList())
                if (lines.isNotEmpty()) eng.start(lines)
            }
        }
    }

    /** Stops registration and clears any ringing call. Call on sign-out. */
    fun stop() {
        synchronized(lock) {
            engine?.stop()
            engine = null
            scope?.cancel()
            scope = null
        }
        stopRingtone()
        _incoming.value = null
        appContext?.let { setInCommunication(false) }
    }

    /** Answers the ringing call. The caller must have the microphone permission. */
    fun accept() {
        val current = _incoming.value ?: return
        val eng = engine ?: return
        if (current.connected) return
        val ok = runCatching { eng.accept(current.callId) }.getOrDefault(false)
        if (ok) {
            stopRingtone()
            setInCommunication(true)
        }
    }

    /** Declines the ringing call with 603. */
    fun decline() {
        val current = _incoming.value ?: return
        runCatching { engine?.decline(current.callId) }
        stopRingtone()
        _incoming.value = null
    }

    /** Ends whatever call is shown: declines it if still ringing, hangs up if connected. */
    fun endCurrent() {
        val current = _incoming.value ?: return
        if (current.connected) hangup() else decline()
    }

    /** Ends an answered call. */
    fun hangup() {
        val current = _incoming.value ?: return
        runCatching { engine?.hangup(current.callId) }
        stopRingtone()
        _incoming.value = null
        setInCommunication(false)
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
            audio.isSpeakerphoneOn = false
        }
    }
}

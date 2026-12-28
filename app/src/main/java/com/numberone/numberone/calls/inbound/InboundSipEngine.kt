package com.numberone.numberone.calls.inbound
import com.numberone.numberone.core.diagnostics.AppBlackBox

import com.numberone.numberone.calls.audio.RtpJitterBuffer
import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.media.MediaRecorder
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * Inbound SIP engine: one TLS registration per owned number, then answers incoming INVITEs.
 *
 * Independent from [com.numberone.numberone.data.remote.calls.BitcallSipEngine]; the outbound
 * engine is not touched. Only runs when [InboundCallFeature.isEnabled] is true.
 *
 * Protocol behaviour:
 * - REGISTER over TLS (5061) with MD5 digest; refreshed every 500 s; re-registers with backoff.
 * - Incoming INVITE: 100 Trying, 180 Ringing, then 200 OK with an SDP answer on accept,
 *   or 603 Decline, 486 Busy Here, 480 on ring timeout, 487 when the caller cancels.
 * - Media is G.711 (PCMU or PCMA), taken from the caller's offer.
 * - BYE from either side is answered and ends the call. Calls are free for the customer.
 */
class InboundSipEngine(
    private val scope: CoroutineScope,
    private val listener: Listener,
    private val isBusy: () -> Boolean,
    /** Needed to watch network changes (Wi-Fi, mobile data, VPN). Without it, no watcher runs. */
    private val appContext: Context? = null,
) {
    interface Listener {
        fun onRegistration(phoneNumber: String, registered: Boolean, detail: String?)
        fun onIncoming(call: InboundCall)
        fun onConnected(callId: String)
        fun onEnded(callId: String, reason: String)
    }

    /** One owned number's SIP identity, as returned by get_my_telnyx_sip_credentials. */
    data class Line(
        val phoneNumber: String,
        val username: String,
        val password: String,
        val domain: String,
    )

    data class InboundCall(val callId: String, val phoneNumber: String, val fromNumber: String)

    private enum class Phase { RINGING, ANSWERING, ACTIVE, ENDED }

    private class Registration(val line: Line) {
        @Volatile var wanted = true
        @Volatile var socket: SSLSocket? = null
        @Volatile var registered = false
        @Volatile var localIp = ""
        @Volatile var localPort = 0
        @Volatile var publicIp = ""
        @Volatile var publicPort = 0
        @Volatile var cseq = 1
        @Volatile var authAttempts = 0
        val fromTag = Random.nextInt(100000, 999999).toString()
        val callId = "${UUID.randomUUID()}@numberone-inbound"
        var refreshJob: Job? = null
        var keepAliveJob: Job? = null
        /** Wakes the reconnect loop early, for example when the network changes. */
        val wake = Channel<Unit>(Channel.CONFLATED)
        @Volatile var backoffMs = RECONNECT_MIN_MS
    }

    private class Session(
        val reg: Registration,
        val invite: SipMessage,
        val callId: String,
        val toTag: String,
    ) {
        @Volatile var phase: Phase = Phase.RINGING
        @Volatile var remoteIp = ""
        @Volatile var remotePort = 0
        @Volatile var payloadType = 0
        @Volatile var ackReceived = false
        @Volatile var localCseq = 1
        @Volatile var rtp: DatagramSocket? = null
        @Volatile var timeoutJob: Job? = null
        @Volatile var ackWaitJob: Job? = null
        /** Where RTP is sent. Starts at the SDP address and follows the source of received packets (symmetric RTP). */
        @Volatile var mediaAddr: InetAddress? = null
        @Volatile var mediaPort = 0
        @Volatile var lastRtpSentMs = 0L
        val mediaJobs = mutableListOf<Job>()
        /** Audio objects built while ringing; a media loop takes ownership when it starts. */
        var preparedRecord: AudioRecord? = null
        var preparedTrack: AudioTrack? = null
        val live: Boolean get() = phase == Phase.ANSWERING || phase == Phase.ACTIVE
    }

    private val registrations = mutableListOf<Registration>()
    private val sessions = ConcurrentHashMap<String, Session>()
    private val writeLock = Any()
    private val inviteLock = Any()
    @Volatile var muted: Boolean = false
    @Volatile private var netCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var netKey = ""
    @Volatile private var netJob: Job? = null

    // ---------------------------------------------------------------- lifecycle

    fun start(lines: List<Line>) {
        stop()
        lines.take(MAX_LINES).forEach { line ->
            val reg = Registration(line)
            synchronized(registrations) { registrations += reg }
            scope.launch(Dispatchers.IO) { runRegistration(reg) }
        }
        startNetworkWatch()
    }

    fun stop() {
        stopNetworkWatch()
        val regs = synchronized(registrations) {
            val copy = registrations.toList()
            registrations.clear()
            copy
        }
        regs.forEach { reg ->
            reg.wanted = false
            reg.wake.trySend(Unit)
            reg.refreshJob?.cancel()
            reg.keepAliveJob?.cancel()
            closeQuietly(reg.socket)
        }
        sessions.values.toList().forEach { terminate(it, "engine_stopped") }
    }

    /** Accepts a ringing call. Returns false if the call is no longer ringing or media cannot start. */
    fun accept(callId: String): Boolean {
        val s = sessions[callId] ?: return false
        if (s.phase != Phase.RINGING) return false
        return try {
            s.timeoutJob?.cancel()
            s.phase = Phase.ANSWERING
            val rtp = DatagramSocket()
            s.rtp = rtp
            val sdp = buildAnswerSdp(s.reg.localIp, rtp.localPort, s.payloadType)
            reply(s.reg, s.invite, 200, "OK", s.toTag, sdp, "application/sdp", contact = true)
            s.ackWaitJob = scope.launch(Dispatchers.IO) {
                delay(ACK_WAIT_MS)
                if (!s.ackReceived) terminate(s, "no_ack")
            }
            // Open the audio now instead of waiting for the ACK round trip.
            startMedia(s)
            true
        } catch (e: Exception) {
            terminate(s, "accept_failed")
            false
        }
    }

    /** Rejects a ringing call with 603 Decline. */
    fun decline(callId: String): Boolean {
        val s = sessions[callId] ?: return false
        if (s.phase != Phase.RINGING) return false
        return try {
            reply(s.reg, s.invite, 603, "Decline", s.toTag)
            terminate(s, "declined")
            true
        } catch (e: Exception) {
            terminate(s, "decline_failed")
            true
        }
    }

    /** Ends a call from our side: decline when ringing, BYE when answered. */
    fun hangup(callId: String): Boolean {
        val s = sessions[callId] ?: return false
        return when (s.phase) {
            Phase.RINGING -> decline(callId)
            Phase.ANSWERING, Phase.ACTIVE -> {
                runCatching { sendBye(s) }
                terminate(s, "hangup_local")
                true
            }
            Phase.ENDED -> false
        }
    }

    // ---------------------------------------------------------------- registration

    private suspend fun runRegistration(reg: Registration) {
        while (reg.wanted) {
            try {
                connect(reg)
                reg.backoffMs = RECONNECT_MIN_MS
                sendRegister(reg, null, 401)
                startRefresh(reg)
                startKeepAlive(reg)
                readLoop(reg)
            } catch (e: Exception) {
                // Connection failures fall through to the reconnect below.
            }
            reg.registered = false
            listener.onRegistration(reg.line.phoneNumber, false, "connection_lost")
            reg.refreshJob?.cancel()
            reg.keepAliveJob?.cancel()
            closeQuietly(reg.socket)
            reg.socket = null
            sessions.values.filter { it.reg === reg }.forEach { terminate(it, "registration_lost") }
            if (!reg.wanted) break
            // Wait for the backoff, or reconnect at once if the network changed in the meantime.
            withTimeoutOrNull(reg.backoffMs) { reg.wake.receive() }
            reg.backoffMs = (reg.backoffMs * 2).coerceAtMost(RECONNECT_MAX_MS)
        }
    }

    private fun connect(reg: Registration) {
        val raw = Socket()
        val ssl: SSLSocket = try {
            raw.connect(InetSocketAddress(reg.line.domain, TLS_PORT), CONNECT_TIMEOUT_MS)
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            (factory.createSocket(raw, reg.line.domain, TLS_PORT, true) as SSLSocket).also { tls ->
                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                tls.startHandshake()
            }
        } catch (e: Exception) {
            // The TLS socket wraps this one, so closing the raw socket releases the descriptor.
            // Without this, every failed reconnect attempt leaks a file descriptor.
            runCatching { raw.close() }
            throw e
        }
        ssl.soTimeout = 0
        reg.localIp = ssl.localAddress.hostAddress ?: ""
        reg.localPort = ssl.localPort
        reg.publicIp = ""
        reg.publicPort = 0
        // A fresh connection starts a fresh authentication, so the retry budget starts over too.
        reg.authAttempts = 0
        reg.socket = ssl
    }

    private fun sendRegister(reg: Registration, challenge: String?, status: Int) {
        val cseq = ++reg.cseq
        val uri = "sip:${reg.line.domain}"
        val user = reg.line.username
        val auth = challenge?.let { digestHeader(reg, it, status, "REGISTER", uri) }
        // Contact uses the public address Telnyx saw (Via received/rport) once known; otherwise the local address.
        val contactIp = if (reg.publicIp.isNotEmpty()) reg.publicIp else reg.localIp
        val contactPort = if (reg.publicPort > 0) reg.publicPort else reg.localPort
        val text = buildString {
            append("REGISTER $uri SIP/2.0\r\n")
            append("Via: SIP/2.0/TLS ${reg.localIp}:${reg.localPort};rport;branch=z9hG4bK${digits()}\r\n")
            append("Max-Forwards: 70\r\n")
            append("From: <sip:$user@${reg.line.domain}>;tag=${reg.fromTag}\r\n")
            append("To: <sip:$user@${reg.line.domain}>\r\n")
            append("Call-ID: ${reg.callId}\r\n")
            append("CSeq: $cseq REGISTER\r\n")
            append("Contact: <sip:$user@$contactIp:$contactPort;transport=tls>\r\n")
            append("X-Telnyx-Username: $user\r\n")
            append("Expires: $REGISTER_EXPIRES_S\r\n")
            auth?.let { append("$it\r\n") }
            append("User-Agent: NumberOne\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
        write(reg.socket, text)
    }

    private fun startRefresh(reg: Registration) {
        reg.refreshJob?.cancel()
        reg.refreshJob = scope.launch(Dispatchers.IO) {
            while (reg.wanted) {
                delay(REFRESH_MS)
                if (!reg.wanted) break
                runCatching { sendRegister(reg, null, 401) }
            }
        }
    }

    private fun startKeepAlive(reg: Registration) {
        reg.keepAliveJob?.cancel()
        reg.keepAliveJob = scope.launch(Dispatchers.IO) {
            while (reg.wanted) {
                delay(KEEPALIVE_MS)
                if (!reg.wanted) break
                runCatching { write(reg.socket, "\r\n\r\n") }
            }
        }
    }

    private fun readLoop(reg: Registration) {
        val sock = reg.socket ?: throw IOException("no socket")
        val input = BufferedInputStream(sock.getInputStream())
        while (reg.wanted) {
            val msg = readSip(input) ?: throw IOException("connection closed")
            if (msg.statusCode != null) handleResponse(reg, msg) else handleRequest(reg, msg)
        }
    }

    private fun handleResponse(reg: Registration, msg: SipMessage) {
        val code = msg.statusCode ?: return
        if (msg.cseqMethod != "REGISTER") return
        when {
            code == 200 -> {
                reg.authAttempts = 0
                reg.registered = true
                listener.onRegistration(reg.line.phoneNumber, true, null)
            }
            (code == 401 || code == 407) && reg.authAttempts < 2 -> {
                // First challenge: learn our public address from Via (received / rport) before answering.
                captureReceivedAddress(reg, msg)
                reg.authAttempts++
                val challenge = msg.header(if (code == 407) "proxy-authenticate" else "www-authenticate").orEmpty()
                sendRegister(reg, challenge, code)
            }
            code == 401 || code == 407 -> {
                // Authentication retries are used up: report it clearly and let the reconnect loop try again.
                reg.registered = false
                listener.onRegistration(reg.line.phoneNumber, false, "auth_failed_$code")
                throw IOException("auth rejected $code after ${reg.authAttempts} attempts")
            }
            code >= 300 -> {
                reg.registered = false
                listener.onRegistration(reg.line.phoneNumber, false, "SIP $code")
                throw IOException("register rejected $code")
            }
        }
    }

        /** Reads received= and rport= from the top Via of a response and stores them as this device's public address. */
    private fun captureReceivedAddress(reg: Registration, msg: SipMessage) {
        val via = msg.allHeaders("via").firstOrNull() ?: return
        val received = Regex("""received=([0-9A-Fa-f:.]+)""").find(via)?.groupValues?.get(1)
        val rport = Regex("""rport=(\d+)""").find(via)?.groupValues?.get(1)?.toIntOrNull()
        if (!received.isNullOrEmpty()) reg.publicIp = received
        if (rport != null && rport > 0) reg.publicPort = rport
    }

    // ---------------------------------------------------------------- requests

    private fun handleRequest(reg: Registration, msg: SipMessage) {
        when (msg.method.uppercase()) {
            "INVITE" -> onInvite(reg, msg)
            "ACK" -> onAck(msg)
            "CANCEL" -> onCancel(reg, msg)
            "BYE" -> onBye(reg, msg)
            "OPTIONS", "NOTIFY", "MESSAGE", "INFO" -> reply(reg, msg, 200, "OK", null)
            else -> reply(reg, msg, 501, "Not Implemented", null)
        }
    }

    
    private val endedLock = Any()
    private val recentEndedCallIds = LinkedHashMap<String, Long>()
    private val ENDED_CALL_DEDUP_MS = 20_000L

    private fun markCallEnded(callId: String) {
        if (callId.isBlank()) return
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(endedLock) {
            recentEndedCallIds[callId] = now
            val it = recentEndedCallIds.entries.iterator()
            while (it.hasNext()) {
                if (now - it.next().value > ENDED_CALL_DEDUP_MS) it.remove()
            }
        }
    }

    private fun isRecentlyEnded(callId: String): Boolean {
        if (callId.isBlank()) return false
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(endedLock) {
            val ts = recentEndedCallIds[callId] ?: return false
            if (now - ts > ENDED_CALL_DEDUP_MS) {
                recentEndedCallIds.remove(callId)
                return false
            }
            return true
        }
    }

    private fun onInvite(reg: Registration, msg: SipMessage) {
        AppBlackBox.record("INBOUND_INVITE", "invite_received", maskPhoneNumbers(msg.header("from")))
        val callId = msg.header("call-id").orEmpty()
        if (callId.isEmpty()) {
            reply(reg, msg, 400, "Bad Request", null)
            return
        }
        // A retransmitted INVITE for a call we already track is ignored.
        if (isRecentlyEnded(callId)) {
            AppBlackBox.record("INBOUND_INVITE", "duplicate_after_end", callId)
            reply(reg, msg, 486, "Busy Here", null)
            return
        }
        if (sessions.containsKey(callId)) return
        if (isBusy()) {
            reply(reg, msg, 486, "Busy Here", null)
            return
        }
        val remote = parseRemoteMedia(msg.body)
        if (remote == null) {
            reply(reg, msg, 488, "Not Acceptable Here", null)
            return
        }
        val toTag = Random.nextInt(100000, 999999).toString()
        val s = Session(reg, msg, callId, toTag)
        s.remoteIp = remote.first
        s.remotePort = remote.second
        s.payloadType = remote.third
        // One answered call may have one waiting call. Anything beyond that is busy.
        var isWaiting = false
        val admitted = synchronized(inviteLock) {
            val others = sessions.values.toList()
            val free = others.isEmpty() || (others.size == 1 && others[0].live)
            if (free) {
                isWaiting = others.isNotEmpty()
                sessions[callId] = s
            }
            free
        }
        if (!admitted) {
            reply(reg, msg, 486, "Busy Here", null)
            return
        }

        reply(reg, msg, 100, "Trying", null)

        // The microphone is not started here: nothing is captured before the user answers.
        if (!isWaiting) scope.launch(Dispatchers.IO) { prepareAudio(s) }
        s.timeoutJob = scope.launch(Dispatchers.IO) {
            delay(RING_TIMEOUT_MS)
            if (s.phase == Phase.RINGING) {
                reply(s.reg, s.invite, 480, "Temporarily Unavailable", s.toTag)
                terminate(s, "no_answer")
            }
        }
        try {
            listener.onIncoming(InboundCall(callId, reg.line.phoneNumber, userPart(msg.header("from").orEmpty())))
        } finally {
            reply(reg, msg, 180, "Ringing", toTag)
        }
    }

    private fun onAck(msg: SipMessage) {
        val s = sessions[msg.header("call-id").orEmpty()] ?: return
        if (s.phase != Phase.ANSWERING) return
        s.ackReceived = true
        s.ackWaitJob?.cancel()
        s.phase = Phase.ACTIVE
        listener.onConnected(s.callId)
    }

    private fun onCancel(reg: Registration, msg: SipMessage) {
        reply(reg, msg, 200, "OK", null)
        val s = sessions[msg.header("call-id").orEmpty()] ?: return
        if (s.phase == Phase.RINGING) {
            reply(s.reg, s.invite, 487, "Request Terminated", s.toTag)
            terminate(s, "caller_cancelled")
        }
    }

    private fun onBye(reg: Registration, msg: SipMessage) {
        reply(reg, msg, 200, "OK", null)
        sessions[msg.header("call-id").orEmpty()]?.let { terminate(it, "remote_hangup") }
    }

    private fun sendBye(s: Session) {
        val cseq = ++s.localCseq
        val target = remoteContact(s.invite) ?: "sip:${userPart(s.invite.header("from").orEmpty())}@${s.reg.line.domain}"
        val text = buildString {
            append("BYE $target SIP/2.0\r\n")
            append("Via: SIP/2.0/TLS ${s.reg.localIp}:${s.reg.localPort};rport;branch=z9hG4bK${digits()}\r\n")
            append("Max-Forwards: 70\r\n")
            append("From: ${withTag(s.invite.header("to").orEmpty(), s.toTag)}\r\n")
            append("To: ${s.invite.header("from").orEmpty()}\r\n")
            append("Call-ID: ${s.callId}\r\n")
            append("CSeq: $cseq BYE\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
        write(s.reg.socket, text)
    }

    // ---------------------------------------------------------------- responses

    /**
     * Sends a response that mirrors the request's Via, From, To, Call-ID and CSeq.
     * [toTag] is added to To when the response starts a dialog (180, 200 and 4xx/6xx to INVITE).
     */
    private fun reply(
        reg: Registration,
        req: SipMessage,
        code: Int,
        reason: String,
        toTag: String?,
        body: String = "",
        contentType: String? = null,
        contact: Boolean = false,
    ) {
        val toRaw = req.header("to").orEmpty()
        val toValue = if (toTag != null) withTag(toRaw, toTag) else toRaw
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val text = buildString {
            append("SIP/2.0 $code $reason\r\n")
            req.allHeaders("via").forEach { append("Via: $it\r\n") }
            req.header("from")?.let { append("From: $it\r\n") }
            append("To: $toValue\r\n")
            req.header("call-id")?.let { append("Call-ID: $it\r\n") }
            req.header("cseq")?.let { append("CSeq: $it\r\n") }
            if (contact) append("Contact: <sip:${reg.line.username}@${reg.localIp}:${reg.localPort};transport=tls>\r\n")
            if (contentType != null && bodyBytes.isNotEmpty()) append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n\r\n")
            append(body)
        }
        write(reg.socket, text)
    }

    // ---------------------------------------------------------------- media

    private fun startMedia(s: Session) {
        val rtp = s.rtp ?: return
        val addr = try {
            InetAddress.getByName(s.remoteIp)
        } catch (e: Exception) {
            terminate(s, "bad_media_address")
            return
        }
        s.mediaAddr = addr
        s.mediaPort = s.remotePort
        s.mediaJobs += scope.launch(Dispatchers.IO) { sendRtpLoop(s, rtp, s.payloadType) }
        s.mediaJobs += scope.launch(Dispatchers.IO) { receiveRtpLoop(s, rtp, s.payloadType) }
        s.mediaJobs += scope.launch(Dispatchers.IO) { rtpKeepAliveLoop(s, rtp, s.payloadType) }
    }

    private fun prepareAudio(s: Session) {
        val record = createRecord()
        val track = createTrack()
        synchronized(s) {
            if (s.phase == Phase.ENDED) {
                record?.release()
                track?.release()
                return
            }
            if (s.preparedRecord == null && s.mediaJobs.isEmpty()) s.preparedRecord = record else record?.release()
            if (s.preparedTrack == null && s.mediaJobs.isEmpty()) s.preparedTrack = track else track?.release()
            Unit
        }
    }

    /** Returns null when the microphone permission is missing or the device refuses. */
    @SuppressLint("MissingPermission")
    private fun createRecord(): AudioRecord? = runCatching {
        val min = AudioRecord.getMinBufferSize(8000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(640)
        val record = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 8000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min)
        if (record.state == AudioRecord.STATE_INITIALIZED) record else { record.release(); null }
    }.getOrNull()

    private fun createTrack(): AudioTrack? = runCatching {
        val min = AudioTrack.getMinBufferSize(8000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(640)
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(8000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(min).setTransferMode(AudioTrack.MODE_STREAM).build()
    }.getOrNull()

    /** Turns on the device's echo canceller, noise suppressor and gain control where available. */
    private fun enableVoiceEffects(sessionId: Int): List<AudioEffect> {
        val effects = listOfNotNull(
            runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(sessionId) else null }.getOrNull(),
            runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(sessionId) else null }.getOrNull(),
            runCatching { if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(sessionId) else null }.getOrNull(),
        )
        effects.forEach { runCatching { it.setEnabled(true) } }
        AppBlackBox.record("INBOUND_AUDIO", "voice_effects", effects.joinToString { it.javaClass.simpleName })
        return effects
    }

    private fun sendRtpLoop(s: Session, rtp: DatagramSocket, pt: Int) {
        val rec = synchronized(s) { s.preparedRecord.also { s.preparedRecord = null } } ?: createRecord() ?: return
        val effects = enableVoiceEffects(rec.audioSessionId)
        runCatching { rec.startRecording() }
        val pcm = ShortArray(160)
        val pkt = ByteArray(172)
        pkt[0] = 0x80.toByte()
        pkt[1] = pt.toByte()
        val ssrc = Random.nextInt()
        pkt[8] = (ssrc shr 24).toByte(); pkt[9] = (ssrc shr 16).toByte(); pkt[10] = (ssrc shr 8).toByte(); pkt[11] = ssrc.toByte()
        var seq = Random.nextInt(1, 30000)
        var ts = 0
        try {
            while (s.live) {
                var got = 0
                while (got < 160) {
                    val r = rec.read(pcm, got, 160 - got)
                    if (r < 0) { got = -1; break }
                    got += r
                }
                if (got < 0) break
                pkt[2] = (seq shr 8).toByte(); pkt[3] = seq.toByte()
                pkt[4] = (ts shr 24).toByte(); pkt[5] = (ts shr 16).toByte(); pkt[6] = (ts shr 8).toByte(); pkt[7] = ts.toByte()
                for (i in 0 until 160) {
                    pkt[12 + i] = if (muted) silenceFor(pt) else encode(pt, pcm[i])
                }
                val dst = s.mediaAddr
                if (dst != null) {
                    runCatching { rtp.send(DatagramPacket(pkt, pkt.size, dst, s.mediaPort)) }
                    s.lastRtpSentMs = System.currentTimeMillis()
                }
                seq = (seq + 1) and 0xFFFF
                ts += 160
            }
        } finally {
            effects.forEach { runCatching { it.release() } }
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
    }

    private fun receiveRtpLoop(s: Session, rtp: DatagramSocket, pt: Int) {
        val track = synchronized(s) { s.preparedTrack.also { s.preparedTrack = null } } ?: createTrack() ?: return
        runCatching { track.play() }
        runCatching { rtp.soTimeout = 200 }
        val rcvBuf = ByteArray(512)
        val outPcm = ShortArray(512)
        val jitter = RtpJitterBuffer()
        val lastPcm = ShortArray(160)
        try {
            while (s.live) {
                try {
                    val p = DatagramPacket(rcvBuf, rcvBuf.size)
                    rtp.receive(p)
                    if (p.length < 12) continue
                    val version = (rcvBuf[0].toInt() shr 6) and 0x03
                    if (version != 2) continue
                    val csrcCount = rcvBuf[0].toInt() and 0x0F
                    val payloadOffset = 12 + 4 * csrcCount
                    if (p.length <= payloadOffset) continue
                    if ((rcvBuf[1].toInt() and 0x7F) != pt) continue
                    // Symmetric RTP: follow the address the audio really comes from (NAT or VPN rebinding).
                    val src: InetAddress? = p.address
                    if (src != null && p.port > 0 && (s.mediaAddr != src || s.mediaPort != p.port)) {
                        s.mediaAddr = src
                        s.mediaPort = p.port
                    }
                    val seqNo = ((rcvBuf[2].toInt() and 0xFF) shl 8) or (rcvBuf[3].toInt() and 0xFF)
                    for (frame in jitter.push(seqNo, rcvBuf.copyOfRange(payloadOffset, p.length))) {
                        if (frame == null) {
                            track.write(lastPcm, 0, lastPcm.size)
                        } else {
                            val n = frame.size.coerceAtMost(outPcm.size)
                            for (k in 0 until n) outPcm[k] = decode(pt, frame[k])
                            track.write(outPcm, 0, n)
                            System.arraycopy(outPcm, 0, lastPcm, 0, minOf(n, lastPcm.size))
                        }
                    }
                } catch (_: SocketTimeoutException) {
                } catch (_: SocketException) {
                    break
                }
            }
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    /** RTP keep-alive: a silence packet whenever nothing has been sent for a while, so NAT and VPN mappings stay open. */
    private suspend fun rtpKeepAliveLoop(s: Session, rtp: DatagramSocket, pt: Int) {
        val pkt = ByteArray(172)
        pkt[0] = 0x80.toByte()
        pkt[1] = pt.toByte()
        java.util.Arrays.fill(pkt, 12, pkt.size, silenceFor(pt))
        while (s.live) {
            delay(RTP_KEEPALIVE_MS)
            if (!s.live) break
            if (System.currentTimeMillis() - s.lastRtpSentMs < RTP_KEEPALIVE_MS) continue
            val dst = s.mediaAddr ?: continue
            runCatching { rtp.send(DatagramPacket(pkt, pkt.size, dst, s.mediaPort)) }
            s.lastRtpSentMs = System.currentTimeMillis()
        }
    }

    private fun buildAnswerSdp(ip: String, port: Int, pt: Int): String = listOf(
        "v=0",
        "o=NumberOne ${Random.nextInt(100000, 999999)} 1 IN IP4 $ip",
        "s=NumberOne Call",
        "c=IN IP4 $ip",
        "t=0 0",
        "m=audio $port RTP/AVP $pt",
        if (pt == 8) "a=rtpmap:8 PCMA/8000" else "a=rtpmap:0 PCMU/8000",
        "a=ptime:20",
        "a=sendrecv",
        "",
    ).joinToString("\r\n")

    // ---------------------------------------------------------------- end of call

    private fun terminate(s: Session, reason: String) {
        synchronized(s) {
            if (s.phase == Phase.ENDED) return
            s.phase = Phase.ENDED
            runCatching { s.preparedRecord?.release() }
            runCatching { s.preparedTrack?.release() }
            s.preparedRecord = null
            s.preparedTrack = null
        }
        s.timeoutJob?.cancel()
        s.ackWaitJob?.cancel()
        s.mediaJobs.forEach { it.cancel() }
        runCatching { s.rtp?.close() }
        markCallEnded(s.callId)
            sessions.remove(s.callId)
        listener.onEnded(s.callId, reason)
    }

    // ---------------------------------------------------------------- network changes

    /**
     * Watches every network, including VPN tunnels. When the default network or its addresses
     * change (Wi-Fi to mobile data, VPN on or off), every line re-registers at once.
     */
    private fun startNetworkWatch() {
        val cm = appContext?.getSystemService(ConnectivityManager::class.java) ?: return
        netKey = currentNetworkKey(cm)
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build() // No NOT_VPN capability on purpose: VPN networks must be included.
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetworkEvent(cm)
            override fun onLost(network: Network) = onNetworkEvent(cm)
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = onNetworkEvent(cm)
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = onNetworkEvent(cm)
        }
        netCallback = callback
        runCatching { cm.registerNetworkCallback(request, callback) }
    }

    private fun stopNetworkWatch() {
        val callback = netCallback ?: return
        netCallback = null
        netJob?.cancel()
        val cm = appContext?.getSystemService(ConnectivityManager::class.java)
        runCatching { cm?.unregisterNetworkCallback(callback) }
    }

    private fun onNetworkEvent(cm: ConnectivityManager) {
        netJob?.cancel()
        netJob = scope.launch(Dispatchers.IO) {
            // Events come in bursts while a network comes up, so act once the burst settles.
            delay(NETWORK_DEBOUNCE_MS)
            val key = currentNetworkKey(cm)
            if (key == netKey) return@launch
            netKey = key
            AppBlackBox.record("INBOUND_NET", "network_changed", key)
            reconnectAll()
        }
    }

    /** Identifies the default network, whether a VPN carries it, and its addresses. */
    private fun currentNetworkKey(cm: ConnectivityManager): String {
        val active = cm.activeNetwork
        val vpn = active?.let { cm.getNetworkCapabilities(it) }
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val addresses = active?.let { cm.getLinkProperties(it) }
            ?.linkAddresses?.joinToString(",") { it.address.hostAddress.orEmpty() }.orEmpty()
        return "net=${active?.networkHandle}|vpn=$vpn|ip=$addresses"
    }

    /** Drops every live registration socket so each line re-registers over the new route at once. */
    private fun reconnectAll() {
        val regs = synchronized(registrations) { registrations.toList() }
        regs.forEach { reg ->
            if (!reg.wanted) return@forEach
            reg.registered = false
            reg.backoffMs = RECONNECT_MIN_MS
            reg.refreshJob?.cancel()
            reg.keepAliveJob?.cancel()
            closeQuietly(reg.socket) // The read loop fails and the reconnect loop takes over.
            reg.wake.trySend(Unit)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun write(socket: Socket?, text: String) {
        val sock = socket ?: return
        val bytes = text.toByteArray(Charsets.UTF_8)
        synchronized(writeLock) {
            sock.getOutputStream().apply { write(bytes); flush() }
        }
    }

    private fun closeQuietly(socket: Socket?) {
        runCatching { socket?.close() }
    }

    private fun withTag(header: String, tag: String): String =
        if (header.contains("tag=")) header else "$header;tag=$tag"

    private fun userPart(header: String): String =
        Regex("""sip:([^@>;]+)@""").find(header)?.groupValues?.get(1) ?: "unknown"

    private fun remoteContact(msg: SipMessage): String? =
        msg.header("contact")?.let { Regex("<([^>]+)>").find(it)?.groupValues?.get(1) }

    private fun digits(): String = Random.nextInt(1000000, 9999999).toString()

    /** Builds the Authorization (401) or Proxy-Authorization (407) header for an MD5 challenge. */
    private fun digestHeader(reg: Registration, challenge: String, status: Int, method: String, uri: String): String {
        val realm = param(challenge, "realm") ?: reg.line.domain
        val nonce = param(challenge, "nonce").orEmpty()
        val opaque = param(challenge, "opaque")
        val qop = Regex("""(?<![A-Za-z])qop="?([^"]*)"?""").find(challenge)
            ?.groupValues?.get(1)
            ?.split(',')
            ?.map { it.trim() }
            ?.firstOrNull { it == "auth" }
        val ha1 = md5("${reg.line.username}:$realm:${reg.line.password}")
        val ha2 = md5("$method:$uri")
        val cnonce = Random.nextBytes(8).joinToString("") { "%02x".format(it) }
        val nc = "00000001"
        val response = if (qop != null) md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else md5("$ha1:$nonce:$ha2")
        val parts = mutableListOf(
            "Digest username=\"${reg.line.username}\"",
            "realm=\"$realm\"",
            "nonce=\"$nonce\"",
            "uri=\"$uri\"",
            "response=\"$response\"",
            "algorithm=MD5",
        )
        if (qop != null) {
            parts += "qop=$qop"
            parts += "nc=$nc"
            parts += "cnonce=\"$cnonce\""
        }
        if (opaque != null) parts += "opaque=\"$opaque\""
        val name = if (status == 407) "Proxy-Authorization" else "Authorization"
        return "$name: ${parts.joinToString(", ")}"
    }

    private fun param(challenge: String, name: String): String? =
        Regex("""(?<![A-Za-z])$name="([^"]*)"""").find(challenge)?.groupValues?.get(1)

    // ---------------------------------------------------------------- framing

    private class SipMessage(
        val startLine: String,
        val headers: List<Pair<String, String>>,
        val body: String,
    ) {
        val statusCode: Int? = if (startLine.startsWith("SIP/2.0 ") && startLine.length >= 11) startLine.substring(8, 11).toIntOrNull() else null
        val method: String = if (statusCode == null) startLine.substringBefore(' ') else ""
        val cseqMethod: String = header("cseq")?.trim()?.split(Regex("\\s+"))?.getOrNull(1).orEmpty()

        fun header(name: String): String? = headers.firstOrNull { it.first == name }?.second
        fun allHeaders(name: String): List<String> = headers.filter { it.first == name }.map { it.second }
    }

    /** Reads one SIP message: start line, headers, then exactly Content-Length body bytes. */
    private fun readSip(input: InputStream): SipMessage? {
        var first = readLine(input) ?: return null
        while (first.isEmpty()) first = readLine(input) ?: return null // skip keep-alive CRLFs
        val headers = mutableListOf<Pair<String, String>>()
        while (true) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            headers += normalizeHeaderName(line.substring(0, idx).trim()) to line.substring(idx + 1).trim()
        }
        val length = headers.firstOrNull { it.first == "content-length"}?.second?.toIntOrNull() ?: 0
        if (length < 0 || length > 65536) return null
        val body = if (length == 0) "" else {
            val bytes = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(bytes, read, length - read)
                if (n < 0) return null
                read += n
            }
            String(bytes, Charsets.UTF_8)
        }
        return SipMessage(first, headers, body)
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    /** Expands compact SIP header names (RFC 3261 §7.3.3) to their long form, lowercased. */
    private fun normalizeHeaderName(raw: String): String = when (raw.lowercase()) {
        "v"-> "via"
        "f"-> "from"
        "t"-> "to"
        "i"-> "call-id"
        "m"-> "contact"
        "l"-> "content-length"
        "c"-> "content-type"
        else -> raw.lowercase()
    }


    /** Returns (address, port, payloadType) for the first supported audio codec in the answer. */
    private fun parseRemoteMedia(sdp: String): Triple<String, Int, Int>? {
        if (sdp.isBlank()) return null
        val ip = Regex("""c=IN IP4 ([0-9.]+)""").find(sdp)?.groupValues?.get(1) ?: return null
        val m = Regex("""m=audio (\d+) RTP/AVP ([0-9 ]+)""").find(sdp) ?: return null
        val port = m.groupValues[1].toIntOrNull() ?: return null
        val pts = m.groupValues[2].trim().split(' ').mapNotNull { it.toIntOrNull() }
        val pt = pts.firstOrNull { it == 0 || it == 8 } ?: return null
        if (port <= 0) return null
        return Triple(ip, port, pt)
    }


    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }


    // ---------------------------------------------------------------- G.711

    private fun encode(pt: Int, sample: Short): Byte = if (pt == 8) linearToAlaw(sample) else linearToUlaw(sample)
    private fun decode(pt: Int, b: Byte): Short = if (pt == 8) alawToLinear(b) else ulawToLinear(b)
    private fun silenceFor(pt: Int): Byte = if (pt == 8) 0xD5.toByte() else 0xFF.toByte()

    // G.711 μ-law (PCMU), ITU-T reference algorithm.

    private fun linearToUlaw(sample: Short): Byte {
        var s = sample.toInt()
        val sign = (s shr 8) and 0x80
        if (sign != 0) s = -s
        if (s > 32635) s = 32635
        s += 0x84
        var exp = 7
        var mask = 0x4000
        while ((s and mask) == 0 && exp > 0) { exp--; mask = mask shr 1 }
        val mant = (s shr (exp + 3)) and 0x0F
        return (sign or (exp shl 4) or mant).inv().toByte()
    }

    private fun ulawToLinear(u: Byte): Short {
        val v = u.toInt().inv() and 0xFF
        val sign = v and 0x80
        val exp = (v shr 4) and 0x07
        val mant = v and 0x0F
        var s = ((mant shl 3) + 0x84) shl exp
        s -= 0x84
        return (if (sign != 0) -s else s).toShort()
    }

    // G.711 A-law (PCMA), ITU-T reference algorithm.

    private fun linearToAlaw(pcm: Short): Byte {
        var s = pcm.toInt() shr 3
        val mask: Int
        if (s >= 0) {
            mask = 0xD5
        } else {
            mask = 0x55
            s = -s - 1
        }
        val segEnd = intArrayOf(0x1F, 0x3F, 0x7F, 0xFF, 0x1FF, 0x3FF, 0x7FF, 0xFFF)
        var seg = 8
        for (i in segEnd.indices) if (s <= segEnd[i]) { seg = i; break }
        if (seg >= 8) return (0x7F xor mask).toByte()
        var aval = seg shl 4
        aval = if (seg < 2) aval or ((s shr 1) and 0x0F) else aval or ((s shr seg) and 0x0F)
        return (aval xor mask).toByte()
    }

    private fun alawToLinear(a: Byte): Short {
        val v = (a.toInt() and 0xFF) xor 0x55
        var t = (v and 0x0F) shl 4
        val seg = (v and 0x70) shr 4
        when (seg) {
            0 -> t += 8
            1 -> t += 0x108
            else -> { t += 0x108; t = t shl (seg - 1) }
        }
        return (if ((v and 0x80) != 0) t else -t).toShort()
    }

    companion object {
        private const val TLS_PORT = 5061
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val REGISTER_EXPIRES_S = 600
        private const val REFRESH_MS = 500_000L
        private const val KEEPALIVE_MS = 20_000L
        private const val RING_TIMEOUT_MS = 60_000L
        private const val ACK_WAIT_MS = 32_000L
        private const val RECONNECT_MIN_MS = 5_000L
        private const val RECONNECT_MAX_MS = 60_000L
        private const val MAX_LINES = 5
        private const val RTP_KEEPALIVE_MS = 15_000L
        private const val NETWORK_DEBOUNCE_MS = 300L
    }
}

/** Hides phone numbers in diagnostic text, keeping only the last four digits. */
private val PHONE_NUMBER_PATTERN = Regex("""\+?\d{6,}""")

internal fun maskPhoneNumbers(text: String?): String? =
    text?.let { PHONE_NUMBER_PATTERN.replace(it) { m -> "***" + m.value.takeLast(4) } }


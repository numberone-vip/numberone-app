package com.numberone.numberone.data.remote.calls

import com.numberone.numberone.data.repository.SipCredentials
import com.numberone.numberone.data.repository.SipCredentialsRepository

import com.numberone.numberone.calls.audio.RtpJitterBuffer
import com.numberone.numberone.core.diagnostics.AppBlackBox
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.ToneGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * SIP-over-TCP voice engine for outbound calls.
 *
 * Credentials are never stored here. The caller obtains a short-lived [SipCredentials] from the
 * server for each call (see [SipCredentialsRepository]) and passes them to [startCall].
 *
 * Protocol behaviour:
 * - SIP messages are framed by Content-Length, so split or merged TCP reads are handled.
 * - MD5 digest authentication supports qop=auth, and gives up after two challenges.
 * - Remote BYE is answered with 200 OK. Local hang-up sends BYE when answered, CANCEL when ringing.
 * - DTMF is sent in-dialog as SIP INFO (application/dtmf-relay).
 * - RTP payload type (PCMU/PCMA) is taken from the negotiated answer, not assumed.
 * - Every call has its own session object, so audio threads from an old call cannot run into a new one.
 */
class BitcallSipEngine {

    enum class CallState { IDLE, DIALING, RINGING, CONNECTED, ENDED, ERROR }

    /** Give up if the callee never answers and the network sends no final response. */
    private val INVITE_TIMEOUT_MS = 45_000L
    /** Send a silence packet when nothing has gone out for this long, to keep NAT and VPN mappings open. */
    private val RTP_KEEPALIVE_MS = 15_000L

    val muted = AtomicBoolean(false)

    @Volatile private var session: CallSession? = null
    private var toneGen: ToneGenerator? = null
    @Volatile private var ringJob: Job? = null
    private val ringLock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendLock = Any()

    private class CallSession(val target: String, val creds: SipCredentials, val callId: String) {
        @Volatile var active = true
        @Volatile var answered = false
        @Volatile var provisionalSeen = false
        @Volatile var sock: Socket? = null
        @Volatile var media: DatagramSocket? = null
        @Volatile var job: Job? = null
        @Volatile var localIp = ""
        @Volatile var localSipPort = 0
        @Volatile var remoteTag = ""
        @Volatile var remoteContact = ""
        @Volatile var inviteBranch = ""
        @Volatile var cseq = 1
        @Volatile var authAttempts = 0
        @Volatile var payloadType = 0
        @Volatile var mediaStarted = false
        @Volatile var lastSipStatus: String = ""
        @Volatile var activeTransport: String = "TLS"
        /** Where RTP is sent. Starts at the SDP address and follows the source of received packets (symmetric RTP). */
        @Volatile var mediaAddr: InetAddress? = null
        @Volatile var mediaPort = 0
        @Volatile var lastRtpSentMs = 0L
        val localTag = Random.nextInt(100000, 999999).toString()
    }

    /** Starts an outbound call. [onState] is invoked on the main thread. */
        fun playKeyTone(d: String) { val t = when(d){"0"->ToneGenerator.TONE_DTMF_0;"1"->ToneGenerator.TONE_DTMF_1;"2"->ToneGenerator.TONE_DTMF_2;"3"->ToneGenerator.TONE_DTMF_3;"4"->ToneGenerator.TONE_DTMF_4;"5"->ToneGenerator.TONE_DTMF_5;"6"->ToneGenerator.TONE_DTMF_6;"7"->ToneGenerator.TONE_DTMF_7;"8"->ToneGenerator.TONE_DTMF_8;"9"->ToneGenerator.TONE_DTMF_9;"*"->ToneGenerator.TONE_DTMF_S;"#"->ToneGenerator.TONE_DTMF_P;else->return}; ioScope.launch { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 85).apply { startTone(t, 110); kotlinx.coroutines.delay(140); release() } } } }
    fun playHangupTone() { ioScope.launch { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 95).apply { startTone(ToneGenerator.TONE_PROP_BEEP2, 260); kotlinx.coroutines.delay(300); release() } } } }
    fun startCall(
        targetNumber: String,
        creds: SipCredentials,
        scope: CoroutineScope,
        onState: (CallState, String?) -> Unit,
    ) {
        stopCall()
        val target = targetNumber.filter { it.isDigit() }
        if (target.length !in 6..20) {
            scope.launch(Dispatchers.Main) { onState(CallState.ERROR, "invalid number") }
            return
        }
        val s = CallSession(target, creds, "${UUID.randomUUID()}@numberone")
        session = s
        s.job = scope.launch(Dispatchers.IO) { runCall(s, scope, onState) }
    }

    /** Ends the current call. Sends BYE when answered, CANCEL while ringing, so the carrier stops billing. */
    fun stopCall() {
        val s = session ?: return
        session = null
        s.active = false
        stopRing(); playHangupTone()
        s.job?.cancel()
        ioScope.launch {
            try {
                if (s.answered) {
                    sendBye(s)
                } else {
                    cancelInvite(s)
                }
                delay(1500)
            } catch (_: Exception) {
                // The socket may already be gone; closing it below is enough.
            } finally {
                                    runCatching { s.sock?.close() }
                runCatching { s.media?.close() }
            }
        }
    }

    /** Sends one DTMF digit in-dialog. Ignored unless the call is answered. */
    fun sendDtmf(digit: String) { playKeyTone(digit);
        val s = session ?: return
        if (!s.answered || digit.length != 1 || digit !in "0123456789*#") return
        ioScope.launch {
            runCatching {
                val cseq = ++s.cseq
                val uri = remoteUri(s)
                val body = "Signal=$digit\r\nDuration=250\r\n"
                send(s, buildString {
                    append("INFO $uri SIP/2.0\r\n")
                    append(viaLine(s, "z9hG4bK${branchSuffix()}"))
                    append("Max-Forwards: 70\r\n")
                    append("From: ${fromHeader(s)}\r\n")
                    append("To: ${toHeader(s, s.remoteTag)}\r\n")
                    append("Call-ID: ${s.callId}\r\n")
                    append("CSeq: $cseq INFO\r\n")
                    append("Content-Type: application/dtmf-relay\r\n")
                    append("Content-Length: ${body.toByteArray().size}\r\n\r\n")
                    append(body)
                })
            }
        }
    }

    // ---------------------------------------------------------------- call flow

    private suspend fun runCall(s: CallSession, scope: CoroutineScope, onState: (CallState, String?) -> Unit) {
        try {
            val serverAddr = InetAddress.getByName(s.creds.domain)
            s.localIp = DatagramSocket().use { probe ->
                probe.connect(serverAddr, s.creds.port)
                probe.localAddress?.hostAddress ?: "0.0.0.0"
            }
            val isTelnyx = s.creds.port == 5061 || s.creds.domain.contains("telnyx", ignoreCase = true)
            val sock: Socket = if (isTelnyx) {
                try {
                    val ssl = javax.net.ssl.SSLSocketFactory.getDefault().createSocket() as javax.net.ssl.SSLSocket
                    ssl.connect(InetSocketAddress(s.creds.domain, 5061), 6000)
                    ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    ssl.startHandshake()
                    s.activeTransport = "TLS"
                    ssl
                } catch (_: Throwable) {
                    s.activeTransport = "TCP"
                    Socket().apply { connect(InetSocketAddress(serverAddr, 5060), 8000) }
                }
            } else {
                s.activeTransport = "TCP"
                Socket().apply { connect(InetSocketAddress(serverAddr, s.creds.port), 8000) }
            }
            sock.soTimeout = 0 // blocking reads; stopCall() closes the socket to end them
            val media = DatagramSocket().apply { soTimeout = 200 }
            s.sock = sock
            s.media = media
            s.localSipPort = sock.localPort

            val sdp = buildSdp(s.localIp, media.localPort)
            s.inviteBranch = "z9hG4bK${branchSuffix()}"
            emitState(s, onState, CallState.DIALING)
            send(s, buildInvite(s, sdp, null))
            // Watchdog: a silent network must not leave the screen ringing forever.
            scope.launch(Dispatchers.IO) {
            delay(INVITE_TIMEOUT_MS)
            if (s.active && !s.answered) {
                s.active = false
                stopRing()
                cancelInvite(s)
                delay(1500)
                runCatching { s.sock?.close() }
                emitState(s, onState, CallState.ERROR, "no answer")
                }
            }

            val input = BufferedInputStream(sock.getInputStream())
            while (true) {
                val msg = readSip(input) ?: break
                if (msg.statusCode != null) {
                    handleResponse(s, msg, sdp, serverAddr, scope, onState)
                } else {
                    handleRequest(s, msg)
                    if (msg.method == "BYE") {
                        s.active = false
                        emitState(s, onState, CallState.ENDED)
                        break
                    }
                }
            }
            if (s.active) {
                // Socket closed by the network or the carrier without a BYE.
                s.active = false
                if (s.answered) emitState(s, onState, CallState.ENDED)
                else emitState(s, onState, CallState.ERROR, "connection closed before answer (last: ${s.lastSipStatus.ifBlank { "none" }})")
            }
        } catch (e: Exception) {
            if (s.active) {
                s.active = false
                val rawMsg = e.message.orEmpty()
                val friendly = if (rawMsg.contains("failed to connect", ignoreCase = true) ||
                    rawMsg.contains("timed out", ignoreCase = true) ||
                    rawMsg.contains("Unable to resolve host", ignoreCase = true) ||
                    rawMsg.contains("ECONNREFUSED", ignoreCase = true) ||
                    rawMsg.contains("ENETUNREACH", ignoreCase = true)
                ) {
                    "تعذّر الاتصال بالخادم — يُرجى إيقاف الـ VPN أو التحقق من اتصال الإنترنت ثم المحاولة مجدداً."
                } else {
                    rawMsg.ifBlank { "تعذّر إتمام المكالمة، حاول مرة أخرى." }
                }
                emitState(s, onState, CallState.ERROR, CallFailureReason.NET_PREFIX + friendly)
            }
        }
    }

    private suspend fun handleResponse(
        s: CallSession,
        msg: SipMessage,
        sdp: String,
        serverAddr: InetAddress,
        scope: CoroutineScope,
        onState: (CallState, String?) -> Unit,
    ) {
        val code = msg.statusCode ?: return
    s.lastSipStatus = "$code"
        val method = msg.cseqMethod
        if (method != "INVITE") return
        if (code in 100..199) s.provisionalSeen = true // answers to our BYE/INFO/CANCEL need no action
        // A call already closed (timeout, hang-up, error) must not start media or report CONNECTED.
        if (!s.active) {
            msg.header("to")?.let { to ->
                Regex("tag=([^;>\\s]+)").find(to)?.groupValues?.get(1)?.let { s.remoteTag = it }
            }
            if (code >= 300) {
                runCatching { send(s, buildAck(s, inviteUri(s), s.cseq, msg.header("to").orEmpty(), s.inviteBranch)) }
                // 487 is the expected reply to our own CANCEL, so it is not a failure worth recording.
                if (code != 487) {
                    AppBlackBox.record(
                        "OUTBOUND_SIP_FAIL",
                        "LATE_SIP_$code",
                        "late final response after call closed | dest=${CallFailureReason.maskNumber(s.target)} | transport=${s.activeTransport}"
                    )
                }
                return
            }
            if (code in 200..299) {
                msg.header("contact")?.let { c ->
                    Regex("<([^>]+)>").find(c)?.groupValues?.get(1)?.let { s.remoteContact = it }
                }
                val isTelnyx = s.creds.domain.contains("telnyx", ignoreCase = true)
                val ackTarget = if (isTelnyx) inviteUri(s) else s.remoteContact.ifBlank { inviteUri(s) }
                runCatching { send(s, buildAck(s, ackTarget, s.cseq, msg.header("to").orEmpty(), "z9hG4bK${branchSuffix()}")) }
                runCatching { sendBye(s) }
            }
            return
        }

        val cseqHeader = msg.header("cseq").orEmpty()
        val isInviteResp = cseqHeader.endsWith("INVITE", ignoreCase = true)
        if (!isInviteResp) return

        msg.header("to")?.let { to -> Regex("""tag=([^;>\s]+)""").find(to)?.groupValues?.get(1)?.let { s.remoteTag = it } }

        when {
            code in 100..199 -> {
                if (code == 180 || code == 183) {
                    val remote = parseRemoteMedia(msg.body)
                    // Early media (183 or 180 with SDP): the network's own audio is used, so no local tone.
                    if (remote != null && !s.mediaStarted) {
                        startMedia(s, scope, InetAddress.getByName(remote.first), remote.second, remote.third)
                    }
                    val earlyMedia = s.mediaStarted
                    // A real 180 Ringing without early audio: play the local ringback until answered.
                    if ((code == 180 || code == 183) && ringJob?.isActive != true) startRing()
                    emitState(s, onState, CallState.RINGING)
                }
            }
            (code == 401 || code == 407) && s.authAttempts < 2 -> {
                // ACK the challenge, then resend the INVITE with credentials and a new branch.
                send(s, buildAck(s, inviteUri(s), s.cseq, msg.header("to").orEmpty(), s.inviteBranch))
                s.authAttempts++
                val challenge = msg.header(if (code == 407) "proxy-authenticate" else "www-authenticate").orEmpty()
                s.lastSipStatus = "$code challenge: ${msg.header(if (code == 407) "proxy-authenticate" else "www-authenticate").orEmpty().take(160)}"
                val authHeader = digestHeader(s, challenge, code, inviteUri(s))
                s.inviteBranch = "z9hG4bK${branchSuffix()}"
                s.cseq += 1
                s.lastSipStatus = "sent INVITE auth: " + authHeader.replace(Regex("response=\"[^\"]*\""), "response=\"***\"").take(300)
                send(s, buildInvite(s, sdp, authHeader))
            }
            code in 200..299 -> {
                msg.header("contact")?.let { c -> Regex("""<([^>]+)>""").find(c)?.groupValues?.get(1)?.let { s.remoteContact = it } }
                val isTelnyx = s.creds.domain.contains("telnyx", ignoreCase = true)
                val ackTarget = if (isTelnyx) inviteUri(s) else s.remoteContact.ifBlank { inviteUri(s) }
                send(s, buildAck(s, ackTarget, s.cseq, msg.header("to").orEmpty(), "z9hG4bK${branchSuffix()}"))
                if (!s.answered) {
                    s.answered = true
                    stopRing()
                    val remote = parseRemoteMedia(msg.body)
                    if (remote != null) startMedia(s, scope, InetAddress.getByName(remote.first), remote.second, remote.third)
                    emitState(s, onState, CallState.CONNECTED)
                }
            }
            code >= 300 -> {
                // Non-2xx final response: the INVITE transaction requires an ACK (same branch).
                send(s, buildAck(s, inviteUri(s), s.cseq, msg.header("to").orEmpty(), s.inviteBranch))
                s.active = false
                stopRing()
                emitState(s, onState, CallState.ERROR, "SIP $code")
            }
        }
    }

    private suspend fun emitState(
        s: CallSession,
        onState: (CallState, String?) -> Unit,
        state: CallState,
        detail: String? = null,
    ) {
        // Local ringback ends as soon as the far end rings, answers, or the call closes.
        if (state == CallState.CONNECTED || state == CallState.ENDED || state == CallState.ERROR) stopRing()
        withContext(Dispatchers.Main) { if (session === s) onState(state, detail) }
    }

    private suspend fun handleRequest(s: CallSession, msg: SipMessage) {
        if (msg.method == "ACK") return
        // Echo Via, From, To, Call-ID and CSeq exactly as received (RFC 3261 §8.2.6.2).
        send(s, buildString {
            append("SIP/2.0 200 OK\r\n")
            msg.allHeaders("via").forEach { append("Via: $it\r\n") }
            msg.header("from")?.let { append("From: $it\r\n") }
            msg.header("to")?.let { append("To: $it\r\n") }
            msg.header("call-id")?.let { append("Call-ID: $it\r\n") }
            msg.header("cseq")?.let { append("CSeq: $it\r\n") }
            append("Content-Length: 0\r\n\r\n")
        })
    }

    private fun sendBye(s: CallSession) {
        val cseq = ++s.cseq
        send(s, buildString {
            append("BYE ${remoteUri(s)} SIP/2.0\r\n")
            append(viaLine(s, "z9hG4bK${branchSuffix()}"))
            append("Max-Forwards: 70\r\n")
            append("From: ${fromHeader(s)}\r\n")
            append("To: ${toHeader(s, s.remoteTag)}\r\n")
            append("Call-ID: ${s.callId}\r\n")
            append("CSeq: $cseq BYE\r\n")
            append("Content-Length: 0\r\n\r\n")
        })
    }

    private fun sendCancel(s: CallSession) {
        send(s, buildString {
            append("CANCEL ${inviteUri(s)} SIP/2.0\r\n")
            append(viaLine(s, s.inviteBranch)) // CANCEL reuses the INVITE branch
            append("Max-Forwards: 70\r\n")
            append("From: ${fromHeader(s)}\r\n")
            append("To: ${toHeader(s, "")}\r\n")
            append("Call-ID: ${s.callId}\r\n")
            append("CSeq: ${s.cseq} CANCEL\r\n")
            append("Content-Length: 0\r\n\r\n")
        })
    }

        private suspend fun cancelInvite(s: CallSession) {
        if (s.inviteBranch.isEmpty()) return
        val deadline = System.currentTimeMillis() + 1000
        while (!s.provisionalSeen && !s.answered && System.currentTimeMillis() < deadline) {
            delay(50)
        }
        if (s.answered) {
            runCatching { sendBye(s) }
            return
        }
        runCatching { sendCancel(s) }
        if (transport(s).equals("UDP", ignoreCase = true)) {
            delay(80)
            runCatching { sendCancel(s) }
        }
    }

// ---------------------------------------------------------------- messages

    private fun buildInvite(s: CallSession, sdp: String, authHeader: String?): String = buildString {
        append("INVITE ${inviteUri(s)} SIP/2.0\r\n")
        append(viaLine(s, s.inviteBranch))
        append("Max-Forwards: 70\r\n")
        append("From: ${fromHeader(s)}\r\n")
        append("To: <${inviteUri(s)}>\r\n")
        append("Call-ID: ${s.callId}\r\n")
        append("CSeq: ${s.cseq} INVITE\r\n")
        append("Contact: <sip:${s.creds.username}@${s.localIp}:${s.localSipPort};transport=${transport(s).lowercase()}>\r\n")
    if (s.creds.domain.contains("telnyx", ignoreCase = true)) { append("X-Telnyx-Username: ${s.creds.username}\r\n") }
        s.creds.callerId?.takeIf { it.isNotBlank() }?.let { cid ->
            append("P-Preferred-Identity: <sip:${cid}@${s.creds.domain}>\r\n")
        }
        authHeader?.let { append("$it\r\n") }
        append("User-Agent: NumberOne\r\n")
        append("Content-Type: application/sdp\r\n")
        append("Content-Length: ${sdp.toByteArray().size}\r\n\r\n")
        append(sdp)
    }

    private fun buildAck(s: CallSession, requestUri: String, cseq: Int, toHeaderRaw: String, branch: String): String =
        buildString {
            append("ACK $requestUri SIP/2.0\r\n")
            append(viaLine(s, branch))
            append("Max-Forwards: 70\r\n")
            append("From: ${fromHeader(s)}\r\n")
            append("To: $toHeaderRaw\r\n")
            append("Call-ID: ${s.callId}\r\n")
            append("CSeq: $cseq ACK\r\n")
            append("Content-Length: 0\r\n\r\n")
        }

    private fun transport(s: CallSession) = s.activeTransport

private fun viaLine(s: CallSession, branch: String) =
    "Via: SIP/2.0/${transport(s)} ${s.localIp}:${s.localSipPort};rport;branch=$branch\r\n"

    private fun fromHeader(s: CallSession): String {
        val user = s.creds.callerId?.takeIf { it.isNotBlank() } ?: s.creds.username
        return "<sip:$user@${s.creds.domain}>;tag=${s.localTag}"
    }

    private fun toHeader(s: CallSession, tag: String) =
        "<${inviteUri(s)}>"+ if (tag.isNotEmpty()) ";tag=$tag" else ""

    private fun inviteUri(s: CallSession) = "sip:${s.target}@${s.creds.domain}"

    private fun remoteUri(s: CallSession) = s.remoteContact.ifBlank { inviteUri(s) }

    private fun branchSuffix() = Random.nextInt(1000000, 9999999).toString()

    private fun buildSdp(localIp: String, rtpPort: Int): String = listOf(
        "v=0",
        "o=NumberOne ${Random.nextInt(100000, 999999)} 1 IN IP4 $localIp",
        "s=NumberOne Call",
        "c=IN IP4 $localIp",
        "t=0 0",
        "m=audio $rtpPort RTP/AVP 0 8",
        "a=rtpmap:0 PCMU/8000",
        "a=rtpmap:8 PCMA/8000",
        "a=ptime:20",
        "a=sendrecv",
        "",
    ).joinToString("\r\n")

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

    /** Builds the Authorization / Proxy-Authorization header for an MD5 challenge. */
    private fun digestHeader(s: CallSession, challenge: String, status: Int, uri: String): String {
        val realm = param(challenge, "realm") ?: s.creds.domain
        val nonce = param(challenge, "nonce").orEmpty()
        val opaque = param(challenge, "opaque")
        // The server may offer several qop values; we only implement "auth".
        val qop = Regex("""(?<![A-Za-z])qop="?([^"]*)"?""").find(challenge)
            ?.groupValues?.get(1)
            ?.split(',')
            ?.map { it.trim() }
            ?.firstOrNull { it == "auth"}
        val ha1 = md5("${s.creds.username}:$realm:${s.creds.password}")
        val ha2 = md5("INVITE:$uri")
        val cnonce = Random.nextBytes(8).joinToString("") { "%02x".format(it) }
        val nc = "00000001"
        val response = if (qop != null) md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else md5("$ha1:$nonce:$ha2")
        val parts = mutableListOf(
            "Digest username=\"${s.creds.username}\"",
            "realm=\"$realm\"",
            "nonce=\"$nonce\"",
            "uri=\"$uri\"",
            "response=\"$response\"",
            "algorithm=MD5",
        )
        if (qop != null) { parts += "qop=$qop"; parts += "nc=$nc"; parts += "cnonce=\"$cnonce\""}
        if (opaque != null) parts += "opaque=\"$opaque\""
        val name = if (status == 407) "Proxy-Authorization" else "Authorization"
        return "$name: ${parts.joinToString(", ")}"
    }

    private fun param(challenge: String, name: String): String? =
        Regex("""(?<![A-Za-z])$name="([^"]*)"""").find(challenge)?.groupValues?.get(1)

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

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
        "t"-> " to"
        "i"-> "call-id"
        "m"-> "contact"
        "l"-> "content-length"
        "c"-> "content-type"
        else -> raw.lowercase()
    }

    // ---------------------------------------------------------------- transport

    private fun send(s: CallSession, message: String) {
        val socket = s.sock ?: return
        val bytes = message.toByteArray(Charsets.UTF_8)
        synchronized(sendLock) {
            socket.getOutputStream().apply { write(bytes); flush() }
        }
    }

    // ---------------------------------------------------------------- ringback

    private fun startRing() {
        stopRing()
        ringJob = ioScope.launch {
            while (kotlin.coroutines.coroutineContext[Job]?.isActive == true) {
                synchronized(ringLock) {
                    runCatching {
                        if (toneGen == null) {
                            toneGen = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 95)
                        }
                        toneGen?.startTone(ToneGenerator.TONE_SUP_RINGTONE, 3000)
                    }
                }
                delay(3500)
            }
        }
    }

    private fun stopRing() {
        ringJob?.cancel()
        ringJob = null
        synchronized(ringLock) {
            runCatching { toneGen?.stopTone(); toneGen?.release() }
            toneGen = null
        }
    }

    // ---------------------------------------------------------------- media

    private fun startMedia(s: CallSession, scope: CoroutineScope, addr: InetAddress, port: Int, payloadType: Int) {
        if (s.mediaStarted) return
        val media = s.media ?: return
        s.mediaStarted = true
        s.payloadType = payloadType
        s.mediaAddr = addr
        s.mediaPort = port
        scope.launch(Dispatchers.IO) { sendRtp(s, media, payloadType) }
        scope.launch(Dispatchers.IO) { receiveRtp(s, media, payloadType) }
        scope.launch(Dispatchers.IO) { rtpKeepAlive(s, media, payloadType) }
    }

    private fun sendRtp(s: CallSession, media: DatagramSocket, pt: Int) {
        val minRec = AudioRecord.getMinBufferSize(8000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(640)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 8000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minRec)
        }.getOrNull() ?: return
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
            while (s.active) {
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
                    pkt[12 + i] = if (muted.get()) silenceFor(pt) else encode(pt, pcm[i])
                }
                val dst = s.mediaAddr
                if (dst != null) {
                    // 160 samples at 8 kHz = 20 ms; 12-byte header + 160 bytes = 172 bytes, well under the MTU.
                    runCatching { media.send(DatagramPacket(pkt, pkt.size, dst, s.mediaPort)) }
                    s.lastRtpSentMs = System.currentTimeMillis()
                }
                seq = (seq + 1) and 0xFFFF
                ts += 160
            }
        } finally {
            runCatching { rec.stop(); rec.release() }
        }
    }

    private fun receiveRtp(s: CallSession, media: DatagramSocket, pt: Int) {
        val minPlay = AudioTrack.getMinBufferSize(8000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(640)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(8000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(minPlay).setTransferMode(AudioTrack.MODE_STREAM).build()
        }.getOrNull() ?: return
        runCatching { track.play() }
        val rcvBuf = ByteArray(512)
        val outPcm = ShortArray(512)
        val jitter = RtpJitterBuffer()
        val lastPcm = ShortArray(160)
        try {
            while (s.active) {
                try {
                    val p = DatagramPacket(rcvBuf, rcvBuf.size)
                    media.receive(p)
                    if (p.length < 12) continue
                    val version = (rcvBuf[0].toInt() shr 6) and 0x03
                    if (version != 2) continue
                    val csrcCount = rcvBuf[0].toInt() and 0x0F
                    val payloadOffset = 12 + 4 * csrcCount
                    if (p.length <= payloadOffset) continue
                    // Ignore packets for a codec other than the one negotiated.
                    if ((rcvBuf[1].toInt() and 0x7F) != pt) continue
                    // Symmetric RTP: follow the address the audio really comes from (NAT or VPN rebinding).
                    val src: InetAddress? = p.address
                    if (src != null && p.port > 0 && (s.mediaAddr != src || s.mediaPort != p.port)) {
                        s.mediaAddr = src
                        s.mediaPort = p.port
                    }
            if (!s.answered) stopRing()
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
            } catch (_: java.net.SocketTimeoutException) {
            } catch (_: java.net.SocketException) {
                break
            }
            }
        } finally {
            runCatching { track.stop(); track.release() }
        }
    }

    /** RTP keep-alive: silence whenever nothing was sent for a while, so NAT and VPN mappings stay open. */
    private suspend fun rtpKeepAlive(s: CallSession, media: DatagramSocket, pt: Int) {
        val pkt = ByteArray(172)
        pkt[0] = 0x80.toByte()
        pkt[1] = pt.toByte()
        java.util.Arrays.fill(pkt, 12, pkt.size, silenceFor(pt))
        while (s.active) {
            delay(RTP_KEEPALIVE_MS)
            if (!s.active) break
            if (System.currentTimeMillis() - s.lastRtpSentMs < RTP_KEEPALIVE_MS) continue
            val dst = s.mediaAddr ?: continue
            runCatching { media.send(DatagramPacket(pkt, pkt.size, dst, s.mediaPort)) }
            s.lastRtpSentMs = System.currentTimeMillis()
        }
    }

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
}


/**
 * Turns the engine's raw failure detail into a stable, privacy-safe reason.
 * Destination numbers are never returned from here; logs only ever carry masked numbers.
 */
object CallFailureReason {
    /** Prefix the engine uses for network failures, so they are never confused with SIP codes. */
    const val NET_PREFIX = "NET:"
    /** Prefix for failures while fetching SIP credentials from the server (set by CallEngine). */
    const val CREDS_PREFIX = "CREDS:"

    private val SIP_CODE = Regex("""\b([1-6]\d{2})\b""")
    private val PHONE_LIKE = Regex("""\+?\d{6,}""")

    /** Masks a phone number for logs: keeps only the last two digits. */
    fun maskNumber(number: String): String =
        if (number.length <= 2) "**" else "*".repeat(number.length - 2) + number.takeLast(2)

    /** Masks any phone-like digit run that appears inside free text. */
    fun scrub(text: String): String = PHONE_LIKE.replace(text) { maskNumber(it.value) }

    /** Short code used as the AppBlackBox title, so each distinct failure is stored separately. */
    fun code(detail: String?): String = when {
        detail.isNullOrBlank() -> "UNKNOWN"
        detail.startsWith(NET_PREFIX) -> "NET_FAIL"
        detail.startsWith(CREDS_PREFIX) -> "CREDS_FETCH"
        detail.startsWith("SIP ") -> "SIP " + detail.removePrefix("SIP ").trim()
        detail == "no answer" -> "NO_ANSWER"
        detail.startsWith("connection closed") -> {
            val last = SIP_CODE.find(detail.substringAfter("last:", ""))?.groupValues?.get(1)
            if (last != null) "CLOSED_AFTER_SIP_$last" else "CLOSED_BEFORE_ANSWER"
        }
        detail == "invalid number" -> "INVALID_NUMBER"
        else -> "ERROR"
    }

    /** Human-readable reason stored in hangup_reason. Contains no destination number. */
    fun describe(detail: String?): String = when {
        detail.isNullOrBlank() -> "سبب غير معروف"
        detail.startsWith(NET_PREFIX) -> "تعذّر الاتصال بالشبكة"
        detail.startsWith(CREDS_PREFIX) -> "فشل الحصول على بيانات الاتصال من الخادم"
        detail.startsWith("SIP ") -> when (val c = detail.removePrefix("SIP ").trim()) {
            "402" -> "رفض المزوّد: SIP 402 (الدفع مطلوب)"
            "403" -> "رفض المزوّد: SIP 403 (ممنوع)"
            "404" -> "رفض المزوّد: SIP 404 (الوجهة غير موجودة)"
            "480" -> "الطرف الآخر غير متاح: SIP 480"
            "486" -> "الخط مشغول: SIP 486"
            "503" -> "خدمة المزوّد غير متاحة: SIP 503"
            else -> "رفض المزوّد: SIP $c"
        }
        detail == "no answer" -> "لم يُجب الطرف الآخر (انتهت المهلة)"
        detail.startsWith("connection closed") -> {
            val last = SIP_CODE.find(detail.substringAfter("last:", ""))?.groupValues?.get(1)
            if (last != null) "انقطع الاتصال قبل الرد (آخر رد: SIP $last)" else "انقطع الاتصال قبل الرد"
        }
        detail == "invalid number" -> "رقم غير صالح"
        else -> "فشل غير متوقع في الاتصال"
    }

    /** Text for the user: the network prefix is removed so callErrorMessage sees the friendly message. */
    fun userText(detail: String?): String? = detail?.removePrefix(NET_PREFIX)

    /**
     * Records a failed outbound call in AppBlackBox under OUTBOUND_SIP_FAIL.
     * The destination is masked and the raw detail is scrubbed of phone-like digits.
     */
    fun log(detail: String?, destination: String, elapsedSec: Int) {
        AppBlackBox.record(
            "OUTBOUND_SIP_FAIL",
            code(detail),
            buildString {
                append(describe(detail))
                append(" | raw=").append(scrub(detail.orEmpty()).take(200))
                append(" | dest=").append(maskNumber(destination))
                append(" | elapsed=").append(elapsedSec).append("s")
            }
        )
    }
}

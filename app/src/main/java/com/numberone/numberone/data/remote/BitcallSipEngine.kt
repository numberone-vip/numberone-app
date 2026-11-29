package com.numberone.numberone.data.remote

import android.media.*
import kotlinx.coroutines.*
import java.net.*
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

class BitcallSipEngine(
    private val domain: String = "gateway.bitcall.io",
    private val username: String = "amarb03606",
    private val password: String = "Saae9191"
) {
    enum class CallState { IDLE, DIALING, RINGING, CONNECTED, ENDED, ERROR }

    private var socket: Socket? = null
    private var rtpSocket: DatagramSocket? = null
    private var job: Job? = null
    private var toneGen: ToneGenerator? = null
    private fun startRing() { stopRing(); runCatching { toneGen = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 80).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) } } }
    private fun stopRing() { runCatching { toneGen?.stopTone(); toneGen?.release() }; toneGen = null }
    private val running = AtomicBoolean(false)
    val muted = AtomicBoolean(false)

    private var callId = ""
    private var localTag = ""
    private var remoteTag = ""
    private var remoteContact = ""
    private var cseq = 1
    private var lastInviteSdp = ""
    private var lastTarget = ""
    private var remoteRtpIp = ""
    private var remoteRtpPort = 0

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun computeDigest(method: String, uri: String, realm: String, nonce: String): String {
        val ha1 = md5("$username:$realm:$password")
        val ha2 = md5("$method:$uri")
        return md5("$ha1:$nonce:$ha2")
    }

    private fun buildSdp(localIp: String, rtpPort: Int): String = listOf(
        "v=0",
        "o=NumberOne 123456 654321 IN IP4 $localIp",
        "s=NumberOne Call",
        "c=IN IP4 $localIp",
        "t=0 0",
        "m=audio $rtpPort RTP/AVP 0 8",
        "a=rtpmap:0 PCMU/8000",
        "a=rtpmap:8 PCMA/8000",
        "a=ptime:20",
        "a=sendrecv",
        ""
    ).joinToString("\r\n")

    fun startCall(targetNumber: String, scope: CoroutineScope, onState: (CallState, String?) -> Unit) {
        stopCall()
        running.set(true)
        lastTarget = targetNumber.removePrefix("+")
        callId = "${UUID.randomUUID()}@numberone"
        localTag = Random.nextInt(100000, 999999).toString()
        remoteTag = ""
        cseq = 1

        job = scope.launch(Dispatchers.IO) {
            try {
                val serverAddr = InetAddress.getByName(domain)
                val probe = DatagramSocket().apply { connect(serverAddr, 5060) }
                val localIp = probe.localAddress?.hostAddress ?: "0.0.0.0"
                probe.close()

                val sipSock = Socket().apply { connect(InetSocketAddress(serverAddr, 5060), 6000); soTimeout = 1500 }
                val mediaSock = DatagramSocket().apply { soTimeout = 200 }
                socket = sipSock
                rtpSocket = mediaSock

                val localSipPort = sipSock.localPort
                val localRtpPort = mediaSock.localPort
                lastInviteSdp = buildSdp(localIp, localRtpPort)

                fun sendSip(msg: String) {
                    val bytes = msg.toByteArray(Charsets.UTF_8)
                    sipSock.getOutputStream().apply { write(bytes); flush() }
                }

                fun invitePacket(authHeader: String? = null): String {
                    val uri = "sip:$lastTarget@$domain"
                    val branch = "z9hG4bK${Random.nextInt(1000000, 9999999)}"
                    return buildString {
                        append("INVITE $uri SIP/2.0\r\n")
                        append("Via: SIP/2.0/TCP $localIp:$localSipPort;rport;branch=$branch\r\n")
                        append("Max-Forwards: 70\r\n")
                        append("From: <sip:$username@$domain>;tag=$localTag\r\n")
                        append("To: <$uri>\r\n")
                        append("Call-ID: $callId\r\n")
                        append("CSeq: $cseq INVITE\r\n")
                        append("Contact: <sip:$username@$localIp:$localSipPort>\r\n")
                        if (authHeader != null) append("$authHeader\r\n")
                        append("Content-Type: application/sdp\r\n")
                        append("Content-Length: ${lastInviteSdp.toByteArray().size}\r\n\r\n")
                        append(lastInviteSdp)
                    }
                }

                withContext(Dispatchers.Main) { onState(CallState.DIALING, null) }
                sendSip(invitePacket())

                val buf = ByteArray(4096)
                var mediaStarted = false
                while (running.get()) {
                    try {
                        val n = sipSock.getInputStream().read(buf)
                        if (n <= 0) break
                        val resp = String(buf, 0, n, Charsets.UTF_8)
                        val firstLine = resp.lineSequence().firstOrNull().orEmpty()
                        val toMatch = Regex("(?i)^To:.*?;tag=([^;\\r\\n]+)", RegexOption.MULTILINE).find(resp)
                        if (toMatch != null) remoteTag = toMatch.groupValues[1].trim()
                        val contactMatch = Regex("(?i)^Contact:\\s*<([^>]+)>", RegexOption.MULTILINE).find(resp)
                        if (contactMatch != null) remoteContact = contactMatch.groupValues[1].trim()

                        when {
                            resp.contains("180 ") || resp.contains("183 ") -> {
                                val sIp = Regex("c=IN IP4 ([0-9.]+)").find(resp)?.groupValues?.get(1)
                                val sPt = Regex("m=audio ([0-9]+)").find(resp)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                                if (!sIp.isNullOrBlank() && sPt > 0 && !mediaStarted) { mediaStarted = true; launchRtpAudio(mediaSock, InetAddress.getByName(sIp), sPt) }
                                withContext(Dispatchers.Main) { if (!mediaStarted) startRing(); onState(CallState.RINGING, null) }
                            }
                            firstLine.contains("401") || firstLine.contains("407") -> {
                                val isProxy = firstLine.contains("407")
                                val hdrName = if (isProxy) "Proxy-Authorization" else "Authorization"
                                val realm = Regex("realm=\"([^\"]+)\"").find(resp)?.groupValues?.get(1) ?: domain
                                val nonce = Regex("nonce=\"([^\"]+)\"").find(resp)?.groupValues?.get(1).orEmpty()
                                val uri = "sip:$lastTarget@$domain"
                                val ackBranch = "z9hG4bK${Random.nextInt(1000000, 9999999)}"
                                val toTagPart = if (remoteTag.isNotEmpty()) ";tag=$remoteTag" else ""
                                sendSip("ACK $uri SIP/2.0\r\nVia: SIP/2.0/TCP $localIp:$localSipPort;rport;branch=$ackBranch\r\nMax-Forwards: 70\r\nFrom: <sip:$username@$domain>;tag=$localTag\r\nTo: <$uri>$toTagPart\r\nCall-ID: $callId\r\nCSeq: $cseq ACK\r\nContent-Length: 0\r\n\r\n")
                                cseq++
                                val digest = computeDigest("INVITE", uri, realm, nonce)
                                val auth = "$hdrName: Digest username=\"$username\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$digest\", algorithm=MD5"
                                sendSip(invitePacket(auth))
                            }
                            resp.contains("200 OK") && resp.contains("INVITE") -> {
                                stopRing()
                                val uri = remoteContact.ifBlank { "sip:$lastTarget@$domain" }
                                val ackBranch = "z9hG4bK${Random.nextInt(1000000, 9999999)}"
                                val toTagPart = if (remoteTag.isNotEmpty()) ";tag=$remoteTag" else ""
                                sendSip("ACK $uri SIP/2.0\r\nVia: SIP/2.0/TCP $localIp:$localSipPort;rport;branch=$ackBranch\r\nMax-Forwards: 70\r\nFrom: <sip:$username@$domain>;tag=$localTag\r\nTo: <sip:$lastTarget@$domain>$toTagPart\r\nCall-ID: $callId\r\nCSeq: $cseq ACK\r\nContent-Length: 0\r\n\r\n")
                                remoteRtpIp = Regex("c=IN IP4 ([0-9.]+)").find(resp)?.groupValues?.get(1) ?: serverAddr.hostAddress.orEmpty()
                                remoteRtpPort = Regex("m=audio ([0-9]+)").find(resp)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                                withContext(Dispatchers.Main) { onState(CallState.CONNECTED, null) }
                                if (!mediaStarted && remoteRtpPort > 0) {
                                    mediaStarted = true
                                    launchRtpAudio(mediaSock, InetAddress.getByName(remoteRtpIp), remoteRtpPort)
                                }
                            }
                            firstLine.startsWith("BYE ") -> {
                                running.set(false)
                                withContext(Dispatchers.Main) { onState(CallState.ENDED, null) }
                            }
                            firstLine.startsWith("SIP/2.0 4") || firstLine.startsWith("SIP/2.0 5") || firstLine.startsWith("SIP/2.0 6") -> {
                                running.set(false)
                                withContext(Dispatchers.Main) { onState(CallState.ERROR, firstLine.removePrefix("SIP/2.0 ")) }
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    running.set(false)
                    withContext(Dispatchers.Main) { onState(CallState.ERROR, e.message ?: "SIP Error") }
                }
            }
        }
    }

    private fun CoroutineScope.launchRtpAudio(mediaSock: DatagramSocket, dstAddr: InetAddress, dstPort: Int) {
        launch(Dispatchers.IO) {
            val minRec = AudioRecord.getMinBufferSize(8000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(640)
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 8000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minRec)
            }.getOrNull() ?: return@launch
            runCatching { rec.startRecording() }
            val pcm = ShortArray(160)
            val pkt = ByteArray(172)
            pkt[0] = 0x80.toByte(); pkt[1] = 0x00.toByte()
            val ssrc = Random.nextInt()
            pkt[8] = (ssrc shr 24).toByte(); pkt[9] = (ssrc shr 16).toByte(); pkt[10] = (ssrc shr 8).toByte(); pkt[11] = ssrc.toByte()
            var seq = Random.nextInt(1, 30000)
            var ts = 0
            try {
                while (running.get()) {
                    val read = rec.read(pcm, 0, 160)
                    if (read == 160) {
                        pkt[2] = (seq shr 8).toByte(); pkt[3] = seq.toByte()
                        pkt[4] = (ts shr 24).toByte(); pkt[5] = (ts shr 16).toByte(); pkt[6] = (ts shr 8).toByte(); pkt[7] = ts.toByte()
                        for (i in 0 until 160) pkt[12 + i] = if (muted.get()) 0xFF.toByte() else linearToUlaw(pcm[i])
                        runCatching { mediaSock.send(DatagramPacket(pkt, pkt.size, dstAddr, dstPort)) }
                        seq++; ts += 160
                    }
                }
            } finally {
                runCatching { rec.stop(); rec.release() }
            }
        }
        launch(Dispatchers.IO) {
            val minPlay = AudioTrack.getMinBufferSize(8000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(640)
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(8000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(minPlay).setTransferMode(AudioTrack.MODE_STREAM).build()
            }.getOrNull() ?: return@launch
            runCatching { track.play() }
            val rcvBuf = ByteArray(512)
            val outPcm = ShortArray(256)
            try {
                while (running.get()) {
                    try {
                        val p = DatagramPacket(rcvBuf, rcvBuf.size)
                        mediaSock.receive(p)
                        if (p.length > 12) {
                            val samples = (p.length - 12).coerceAtMost(256)
                            for (i in 0 until samples) outPcm[i] = ulawToLinear(rcvBuf[12 + i])
                            track.write(outPcm, 0, samples)
                        }
                    } catch (_: SocketTimeoutException) {}
                }
            } finally {
                runCatching { track.stop(); track.release() }
            }
        }
    }

    fun sendDtmf(digit: String) {}

    fun stopCall() {
        running.set(false)
        stopRing()
        runCatching { socket?.close() }
        runCatching { rtpSocket?.close() }
        socket = null; rtpSocket = null
        job?.cancel(); job = null
    }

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
}

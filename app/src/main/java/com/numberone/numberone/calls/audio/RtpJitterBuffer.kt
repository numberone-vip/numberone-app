package com.numberone.numberone.calls.audio

/**
 * Reorders incoming RTP audio by sequence number and conceals lost frames.
 *
 * Playout starts once [prefill] packets have arrived. A missing frame is reported as null
 * once [maxDepth] newer packets are waiting, so the caller can repeat the last frame
 * instead of stalling. Late duplicates are dropped.
 */
class RtpJitterBuffer(
    private val prefill: Int = 3,
    private val maxDepth: Int = 6
) {
    private val packets = HashMap<Int, ByteArray>()
    private var next = -1
    private var started = false

    /** Adds one packet and returns the frames ready to play, in order. A null entry means "lost". */
    fun push(seq: Int, payload: ByteArray): List<ByteArray?> {
        val out = ArrayList<ByteArray?>()
        if (next < 0) next = seq
        val diff = signed16(seq - next)
        if (diff < -RESYNC_WINDOW || diff > RESYNC_WINDOW) {
            // Large jump: the sender restarted the stream. Begin again.
            packets.clear()
            next = seq
            started = false
        } else if (diff < 0) {
            return out // already played or concealed
        }
        packets[seq] = payload
        if (!started) {
            if (packets.size < prefill) return out
            started = true
        }
        while (true) {
            val p = packets.remove(next)
            if (p != null) {
                out.add(p)
                next = inc(next)
            } else if (packets.size >= maxDepth) {
                out.add(null)
                next = inc(next)
            } else {
                break
            }
        }
        return out
    }

    private fun inc(v: Int): Int = (v + 1) and 0xFFFF

    private fun signed16(d: Int): Int {
        val v = d and 0xFFFF
        return if (v >= 0x8000) v - 0x10000 else v
    }

    private companion object {
        const val RESYNC_WINDOW = 1000
    }
}

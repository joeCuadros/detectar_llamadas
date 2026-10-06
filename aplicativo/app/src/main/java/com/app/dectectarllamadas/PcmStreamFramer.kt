package com.app.dectectarllamadas

/** RFCOMM is a stream. Retain at most one bounded wire frame, resync on junk. */
internal class PcmStreamFramer {
    private val buffer = ByteArray(504)
    private var size = 0
    var discardedBytes = 0L; private set
    fun feed(input: ByteArray, count: Int = input.size): List<ByteArray> {
        require(count in 0..input.size)
        val result = mutableListOf<ByteArray>()
        for (i in 0 until count) {
            buffer[size++] = input[i]
            while (size >= 4) {
                val magic = buffer[0] == 80.toByte() && buffer[1] == 67.toByte() && buffer[2] == 77.toByte() && buffer[3] == 49.toByte()
                if (!magic) { discard(); continue }
                if (size < 24) break
                fun u16(at: Int) = (buffer[at].toInt() and 255) or ((buffer[at + 1].toInt() and 255) shl 8)
                val length = u16(18)
                val flags = (20..23).fold(0L) { value, at -> value or ((buffer[at].toLong() and 255) shl (8 * (at - 20))) }
                val valid = u16(16) == 8000 && length <= 480 && length % 2 == 0 &&
                    ((flags == 0L && length > 0) || ((flags == 1L || flags == 2L) && length == 0))
                if (!valid) { discard(); continue }
                if (size < 24 + length) break
                result.add(buffer.copyOfRange(0, size))
                size = 0
                break
            }
        }
        return result
    }
    private fun discard() {
        buffer.copyInto(buffer, 0, 1, size)
        size--; discardedBytes++
    }
}

/** Pure deadlines: heartbeat liveness never extends a call's PCM deadline. */
internal class PcmStreamDeadlines(start: Long) {
    private var lastWire = start
    private var lastPcm: Long? = null
    private var warned = false
    fun received(now: Long, pcm: Boolean) { lastWire = now; warned = false; if (pcm) lastPcm = now }
    fun recordingExpired(now: Long): Boolean = lastPcm?.let { now - it >= 1500 } ?: false
    fun recordingClosed() { lastPcm = null }
    fun connectionWarning(now: Long): Boolean {
        if (now-lastWire < 5000 || warned) return false
        warned = true; return true
    }
    fun connectionExpired(now: Long) = now - lastWire >= 12000
}

internal object BluetoothAccess {
    fun requiredPermission(api: Int) = if (api >= 31) "android.permission.BLUETOOTH_CONNECT" else "android.permission.BLUETOOTH"
    /** No name guessing when several paired ESP32 devices are present. */
    fun selectAddress(candidates: List<String>, selected: String?): String? =
        selected?.takeIf { it in candidates } ?: candidates.singleOrNull()
}

/** Count wire consumption separately from PCM: local firmware writes are not peer delivery. */
internal class PcmStreamTelemetry {
    var rawBytes = 0L; private set
    var controls = 0L; private set
    var packets = 0L; private set
    var pcmBytes = 0L; private set
    fun read(count: Int) { require(count >= 0); rawBytes += count }
    fun accepted(chunk: PcmChunk) {
        if (chunk.heartbeat || chunk.endSession) controls++
        else { packets++; pcmBytes += chunk.pcm.size }
    }
}

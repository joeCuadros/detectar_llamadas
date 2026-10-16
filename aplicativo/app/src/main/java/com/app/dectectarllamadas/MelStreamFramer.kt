package com.app.dectectarllamadas

/** Bounded RFCOMM framing for CRC-protected MEL1; any other magic (legacy PCM1/VAD1, junk) is discarded byte by byte. */
internal class MelStreamFramer {
    private val buffer = ByteArray(952)
    private var size = 0
    var discardedBytes = 0L; private set
    fun feed(input: ByteArray, count: Int = input.size): List<ByteArray> {
        require(count in 0..input.size)
        val frames = mutableListOf<ByteArray>()
        for (i in 0 until count) {
            buffer[size++] = input[i]
            while (size >= 4) {
                val mel = buffer[0] == 77.toByte() && buffer[1] == 69.toByte() && buffer[2] == 76.toByte() && buffer[3] == 49.toByte()
                if (!mel) { discard(); continue }
                if (size < 32) break
                if (!MelTransport.validHeader(buffer)) { discard(); continue }
                val length = MelTransport.u16(buffer, 20)
                if (size < 32 + length) break
                val wire = buffer.copyOfRange(0, size)
                if (!MelTransport.validCrc(wire)) { discard(); continue }
                frames.add(wire); size = 0; break
            }
        }
        return frames
    }
    private fun discard() { buffer.copyInto(buffer, 0, 1, size); size--; discardedBytes++ }
}

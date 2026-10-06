package com.app.dectectarllamadas

/** Bounded mixed-version RFCOMM framing: legacy PCM1 and CRC-protected MEL1. */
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
                val pcm = buffer[0] == 80.toByte() && buffer[1] == 67.toByte() && buffer[2] == 77.toByte() && buffer[3] == 49.toByte()
                val vad = buffer[0] == 86.toByte() && buffer[1] == 65.toByte() && buffer[2] == 68.toByte() && buffer[3] == 49.toByte()
                if (!mel && !pcm && !vad) { discard(); continue }
                val header = if (mel || vad) 32 else 24
                if (size < header) break
                val length = MelTransport.u16(buffer, if (mel || vad) 20 else 18)
                val valid = if (mel) MelTransport.validHeader(buffer) else if(vad) VadTransport.validHeader(buffer) else {
                    val flags = MelTransport.u32(buffer,20)
                    MelTransport.u16(buffer,16) == 8000 && length <= 480 && length%2 == 0 &&
                        ((flags == 0L && length > 0) || ((flags == 1L || flags == 2L) && length == 0))
                }
                if (!valid) { discard(); continue }
                if (size < header+length) break
                val wire = buffer.copyOfRange(0,size)
                if (mel && !MelTransport.validCrc(wire)) { discard(); continue }
                if (vad && VadTransport.decode(wire)==null) { discard(); continue }
                frames.add(wire); size = 0; break
            }
        }
        return frames
    }
    private fun discard() { buffer.copyInto(buffer,0,1,size); size--; discardedBytes++ }
}

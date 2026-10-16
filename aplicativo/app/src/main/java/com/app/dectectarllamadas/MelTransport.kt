package com.app.dectectarllamadas

import java.util.zip.CRC32

internal data class MelPacket(val boot: Long, val session: Long, val offset: Long,
    val frames: Int, val flags: Int, val quantized: ByteArray) {
    val heartbeat get() = flags == 2
    val endSession get() = flags == 1
    val segmentStart get() = flags == 4
}

internal object MelTransport {
    fun u16(a: ByteArray, i: Int) = (a[i].toInt() and 255) or ((a[i+1].toInt() and 255) shl 8)
    fun u32(a: ByteArray, i: Int) = (0..3).fold(0L) { v, n -> v or ((a[i+n].toLong() and 255) shl (8*n)) }
    fun validHeader(a: ByteArray): Boolean {
        if (a.size < 32 || !a.copyOfRange(0,4).contentEquals(byteArrayOf(77,69,76,49))) return false
        val count = u16(a,18); val length = u16(a,20); val codec = a[22].toInt() and 255
        val flags = u16(a,24)
        return u16(a,16) == 8000 && a[23] == 80.toByte() && u16(a,26) == 1 && length <= 920 &&
            if (flags == 1 || flags == 2) count == 0 && length == 0 && codec == 1
            else (flags == 0 || flags == 4) && count in 1..8 && length > 0 && codec in 1..3
    }
    fun validCrc(a: ByteArray): Boolean {
        if (!validHeader(a) || a.size != 32 + u16(a,20)) return false
        val crc = CRC32().apply { update(a,0,28); update(a,32,a.size-32) }
        return crc.value == u32(a,28)
    }
    fun decode(a: ByteArray): MelPacket? {
        if (!validCrc(a)) return null
        return try {
            val frames = u16(a,18)
            val payload = a.copyOfRange(32,a.size)
            val q = if (frames == 0) ByteArray(0) else decodePayload(a[22].toInt() and 255, frames, payload)
            MelPacket(u32(a,4),u32(a,8),u32(a,12),frames,u16(a,24),q)
        } catch (_: IllegalArgumentException) { null }
    }
    fun decodePayload(codec: Int, frames: Int, payload: ByteArray): ByteArray {
        require(frames in 1..8)
        val out = ByteArray(frames * 80)
        if (codec == 1) { require(payload.size == out.size); return payload.copyOf() }
        val bits: Bits
        var shift = 0
        if (codec == 2) {
            require(payload.size >= 80)
            payload.copyInto(out,0,0,80)
            bits = Bits(payload,80)
            for (i in 80 until out.size) {
                val nibble = bits.take(4)
                val value = if (nibble == 8) bits.take(8)
                    else (out[i-80].toInt() and 255) + if (nibble >= 9) nibble-16 else nibble
                require(value in 0..255); out[i] = value.toByte()
            }
        } else {
            require(codec == 3 && payload.isNotEmpty())
            val meta = payload[0].toInt() and 255
            // bits 5-6: coarse quantization shift (0..2), bit 7 reserved.
            require(meta and 128 == 0)
            val mode = meta and 3; val k = (meta ushr 2) and 7; shift = (meta ushr 5) and 3
            require(shift <= 2)
            bits = Bits(payload,1)
            for (i in out.indices) {
                val col = i % 80
                val left = if (col > 0) out[i-1].toInt() and 255 else 0
                val up = if (i >= 80) out[i-80].toInt() and 255 else 0
                val upperLeft = if (i >= 80 && col > 0) out[i-81].toInt() and 255 else 0
                val gradient = left + up - upperLeft
                val pred = when (mode) {
                    0 -> left; 1 -> up; 2 -> gradient.coerceIn(0,255)
                    else -> listOf(left,up,gradient).sorted()[1]
                }
                var quotient = 0
                while (quotient < 15 && bits.take(1) == 1) quotient++
                val value = if (quotient == 15) bits.take(8) else {
                    val zigzag = (quotient shl k) or bits.take(k)
                    pred + if (zigzag and 1 == 0) zigzag/2 else -(zigzag+1)/2
                }
                require(value in 0..255); out[i] = value.toByte()
            }
        }
        bits.finish()
        if (shift > 0) for (i in out.indices) out[i] = minOf((out[i].toInt() and 255) shl shift, 255).toByte()
        return out
    }
    private class Bits(val data: ByteArray, start: Int) {
        var bit = start*8
        fun take(count: Int): Int {
            require(bit+count <= data.size*8)
            var value = 0
            repeat(count) { n -> value = value or (((data[bit/8].toInt() ushr (bit%8)) and 1) shl n); bit++ }
            return value
        }
        fun finish() {
            require((bit+7)/8 == data.size)
            while (bit < data.size*8) require(take(1) == 0)
        }
    }
}

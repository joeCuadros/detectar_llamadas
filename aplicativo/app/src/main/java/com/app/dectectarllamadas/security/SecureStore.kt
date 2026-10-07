package com.app.dectectarllamadas.security

/** Small key/value store for secrets. The Android implementation encrypts every value. */
interface SecureStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
    fun clear()
}

internal object Hex {
    private const val DIGITS = "0123456789abcdef"
    fun encode(bytes: ByteArray): String = buildString(bytes.size * 2) {
        bytes.forEach { b -> append(DIGITS[(b.toInt() shr 4) and 0xF]); append(DIGITS[b.toInt() and 0xF]) }
    }
    /** Returns null for odd length or non-hex input. */
    fun decodeOrNull(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        val out = ByteArray(text.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(text[i * 2], 16)
            val lo = Character.digit(text[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
    fun decode(text: String): ByteArray = requireNotNull(decodeOrNull(text)) { "invalid hex" }
}

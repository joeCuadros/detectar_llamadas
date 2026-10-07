package com.app.dectectarllamadas.security

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * PBKDF2WithHmacSHA256 password hashing. Encoded as `pbkdf2-sha256$<iterations>$<saltHex>$<hashHex>`.
 *
 * The derivation is implemented over `HmacSHA256` because the platform `SecretKeyFactory`
 * algorithm only exists from API 26 and minSdk is 24. Unit tests check it against RFC 7914
 * and the JVM `PBKDF2WithHmacSHA256` provider.
 */
class PasswordHasher(
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val random: SecureRandom = SecureRandom(),
) {
    fun hash(password: CharArray): String {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val derived = pbkdf2(password, salt, iterations, KEY_BYTES)
        return listOf(PREFIX, iterations.toString(), Hex.encode(salt), Hex.encode(derived)).joinToString("$")
    }

    fun verify(password: CharArray, encoded: String): Boolean {
        val parts = encoded.split("$")
        if (parts.size != 4 || parts[0] != PREFIX) return false
        val rounds = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return false
        val salt = Hex.decodeOrNull(parts[2])?.takeIf { it.isNotEmpty() } ?: return false
        val expected = Hex.decodeOrNull(parts[3])?.takeIf { it.isNotEmpty() } ?: return false
        return constantTimeEquals(pbkdf2(password, salt, rounds, expected.size), expected)
    }

    companion object {
        const val DEFAULT_ITERATIONS = 120_000
        private const val SALT_BYTES = 16
        private const val KEY_BYTES = 32
        private const val PREFIX = "pbkdf2-sha256"

        /** RFC 8018 PBKDF2 with HMAC-SHA256 as the PRF. */
        fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int, keyLength: Int): ByteArray {
            val passwordBytes = String(password).toByteArray(Charsets.UTF_8)
            // HMAC keys may be empty; SecretKeySpec refuses empty arrays, so pad a zero byte
            // (HMAC zero-pads short keys, so the result is identical).
            val mac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(if (passwordBytes.isEmpty()) ByteArray(1) else passwordBytes, "HmacSHA256"))
            }
            passwordBytes.fill(0)
            val hLen = mac.macLength
            val blocks = (keyLength + hLen - 1) / hLen
            val out = ByteArray(keyLength)
            for (block in 1..blocks) {
                mac.update(salt)
                mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
                var u = mac.doFinal()
                val t = u.copyOf()
                repeat(iterations - 1) {
                    u = mac.doFinal(u)
                    for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
                }
                val offset = (block - 1) * hLen
                System.arraycopy(t, 0, out, offset, minOf(hLen, keyLength - offset))
            }
            return out
        }

        fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
            var diff = a.size xor b.size
            for (i in 0 until maxOf(a.size, b.size)) {
                diff = diff or ((a.getOrElse(i) { 0 }.toInt()) xor (b.getOrElse(i) { 0 }.toInt()))
            }
            return diff == 0
        }
    }
}

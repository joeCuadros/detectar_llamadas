package com.app.dectectarllamadas.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class PasswordHasherTest {
    private val fast = PasswordHasher(iterations = 1_000)

    @Test fun defaultIterationsMeetTheMinimum() {
        assertTrue(PasswordHasher.DEFAULT_ITERATIONS >= 120_000)
        assertTrue(PasswordHasher().hash("Prueba1234".toCharArray()).contains("\$${PasswordHasher.DEFAULT_ITERATIONS}\$"))
    }

    @Test fun derivationMatchesRfc7914Vector() {
        // RFC 7914 section 11: PBKDF2-HMAC-SHA256, P="passwd", S="salt", c=1, dkLen=64.
        val expected = Hex.decode(
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc" +
                "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783")
        assertArrayEquals(expected, PasswordHasher.pbkdf2("passwd".toCharArray(), "salt".toByteArray(), 1, 64))
    }

    @Test fun derivationMatchesPlatformPbkdf2WithHmacSha256() {
        val salt = ByteArray(16) { it.toByte() }
        val platform = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec("Prueba1234".toCharArray(), salt, 2_000, 256)).encoded
        assertArrayEquals(platform, PasswordHasher.pbkdf2("Prueba1234".toCharArray(), salt, 2_000, 32))
    }

    @Test fun verifiesOnlyTheOriginalPassword() {
        val encoded = fast.hash("Prueba1234".toCharArray())
        assertTrue(fast.verify("Prueba1234".toCharArray(), encoded))
        assertFalse(fast.verify("Prueba12345".toCharArray(), encoded))
        assertFalse(fast.verify("".toCharArray(), encoded))
    }

    @Test fun usesARandomSixteenByteSaltPerHash() {
        val a = fast.hash("Prueba1234".toCharArray())
        val b = fast.hash("Prueba1234".toCharArray())
        assertNotEquals(a, b)
        assertEquals(32, a.split("\$")[2].length)
    }

    @Test fun malformedEncodingNeverVerifies() {
        assertFalse(fast.verify("x".toCharArray(), "garbage"))
        assertFalse(fast.verify("x".toCharArray(), "pbkdf2-sha256\$abc\$00\$00"))
    }

    @Test fun constantTimeEqualsComparesContentAndLength() {
        assertTrue(PasswordHasher.constantTimeEquals(byteArrayOf(1, 2), byteArrayOf(1, 2)))
        assertFalse(PasswordHasher.constantTimeEquals(byteArrayOf(1, 2), byteArrayOf(1, 3)))
        assertFalse(PasswordHasher.constantTimeEquals(byteArrayOf(1, 2), byteArrayOf(1, 2, 3)))
    }
}

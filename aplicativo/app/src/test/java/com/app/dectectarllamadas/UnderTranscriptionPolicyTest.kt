package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.UnderTranscriptionPolicy
import com.app.dectectarllamadas.asr.WhisperResult
import org.junit.Assert.*
import org.junit.Test

class UnderTranscriptionPolicyTest {
    @Test fun wordCountIgnoresPunctuationOnlyTokens() {
        assertEquals(0,UnderTranscriptionPolicy.wordCount("  "))
        assertEquals(1,UnderTranscriptionPolicy.wordCount(" Gracias. "))
        assertEquals(3,UnderTranscriptionPolicy.wordCount("Hola, ¿qué tal? ..."))
    }
    @Test fun retriesOnlyLongNonQuietWindowsWithTooFewWords() {
        // 30 s: under 7.5 words is suspicious.
        assertTrue(UnderTranscriptionPolicy.shouldRetry(3000,"Gracias.",false))
        assertFalse(UnderTranscriptionPolicy.shouldRetry(3000,"uno dos tres cuatro cinco seis siete ocho",false))
        assertFalse(UnderTranscriptionPolicy.shouldRetry(3000,"Gracias.",true))
        // Under 10 s is never retried, even when empty.
        assertFalse(UnderTranscriptionPolicy.shouldRetry(999,"",false))
        assertTrue(UnderTranscriptionPolicy.shouldRetry(1000,"",false))
        assertFalse(UnderTranscriptionPolicy.shouldRetry(1000,"tres palabras más",false))
    }
    @Test fun acceptsRetryOnlyWhenItAddsWordsWithoutLooping() {
        val first = WhisperResult("Gracias.")
        val better = WhisperResult("buenas tardes le llamo del banco por su cuenta")
        assertSame(better,UnderTranscriptionPolicy.choose(1000,first,better))
        // More than 4 words/s is treated as a decoder loop.
        val loop = WhisperResult((1..41).joinToString(" ") { "sí" })
        assertSame(first,UnderTranscriptionPolicy.choose(1000,first,loop))
        assertSame(first,UnderTranscriptionPolicy.choose(1000,first,WhisperResult("Gracias")))
        assertSame(first,UnderTranscriptionPolicy.choose(1000,first,WhisperResult("")))
        val forty = WhisperResult((1..40).joinToString(" ") { "sí" })
        assertSame(forty,UnderTranscriptionPolicy.choose(1000,first,forty))
    }
}

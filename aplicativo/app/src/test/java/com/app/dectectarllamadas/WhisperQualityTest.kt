package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.WhisperResult
import org.junit.Assert.*
import org.junit.Test

class WhisperQualityTest {
    @Test fun diagnosticsDoNotAlterTextAndEmptyTokensRemainUnknown() {
        val text = "No estoy solicitando dinero ni contraseñas"
        assertEquals(text,WhisperResult(text,3,-0.75,0.1).text)
        val empty = WhisperResult("")
        assertEquals(0,empty.textTokenCount); assertNull(empty.meanTextLogProb); assertNull(empty.noSpeechProb)
    }
    @Test fun invalidQualityCannotProduceNonfiniteJsonOrFakeZeroTokenMean() {
        val cases = listOf<() -> WhisperResult>(
            { WhisperResult("x",1,Double.NaN) }, { WhisperResult("x",1,Double.POSITIVE_INFINITY) },
            { WhisperResult("x",0,-1.0) }, { WhisperResult("x",1,-1.0,Double.NaN) },
            { WhisperResult("x",1,-1.0,1.1) }, { WhisperResult("x",-1) })
        for(make in cases) {
            try { make(); fail("Invalid quality accepted") } catch (_: IllegalArgumentException) { }
        }
    }
}

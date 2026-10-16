package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.BluetoothGapAdvisor
import com.app.dectectarllamadas.asr.MelEvent
import com.app.dectectarllamadas.asr.MelSession
import org.junit.Assert.*
import org.junit.Test

class BluetoothGapAdvisorTest {
    private val key = MelSession(1,2)
    private fun gap(offset: Long?, end: Long?) = MelEvent.Incomplete(key,"hueco/reinicio de características",offset,end)

    @Test fun hintAppearsOnlyAfterCumulativeGapExceedsTwoSeconds() {
        val advisor = BluetoothGapAdvisor()
        advisor.onEvent(MelEvent.Started(key))
        assertFalse(advisor.onEvent(gap(0,8000)))
        assertFalse(advisor.onEvent(gap(10000,18000))) // exactly 16000 samples: not above 2 s
        assertFalse(advisor.active)
        assertEquals("Conectado",advisor.decorate("Conectado"))
        assertTrue(advisor.onEvent(gap(20000,20001)))
        assertTrue(advisor.active)
        assertFalse(advisor.onEvent(gap(30000,90000))) // already shown: no new transition
        assertEquals("${BluetoothGapAdvisor.HINT} · Conectado",advisor.decorate("Conectado"))
    }

    @Test fun pausesAndUnknownRangesDoNotCount() {
        val advisor = BluetoothGapAdvisor()
        repeat(10) { advisor.onEvent(gap(640,640)) } // pause boundary: zero-length
        advisor.onEvent(gap(null,null)); advisor.onEvent(gap(5000,null)); advisor.onEvent(gap(9000,1000))
        assertFalse(advisor.active)
    }

    @Test fun manySmallGapsAddUp() {
        val advisor = BluetoothGapAdvisor()
        repeat(12) { advisor.onEvent(gap(it*10000L,it*10000L+1400)) } // 12 x 175 ms = 2.1 s
        assertTrue(advisor.active)
    }

    @Test fun newCallResetsHint() {
        val advisor = BluetoothGapAdvisor()
        advisor.onEvent(gap(0,40000)); assertTrue(advisor.active)
        advisor.onEvent(MelEvent.Started(MelSession(1,3)))
        assertFalse(advisor.active)
        assertFalse(advisor.onEvent(gap(0,16000)))
        assertTrue(advisor.onEvent(gap(20000,20080)))
    }

    @Test fun hintCopyIsTheAgreedNeutralSpanish() {
        assertEquals("Bluetooth se cortó durante la llamada. Si usas WhatsApp con Wi-Fi, cambia a datos móviles o a Wi-Fi de 5 GHz.",
            BluetoothGapAdvisor.HINT)
    }
}

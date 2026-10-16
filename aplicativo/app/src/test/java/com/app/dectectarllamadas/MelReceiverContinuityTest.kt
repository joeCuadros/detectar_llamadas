package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import org.junit.Assert.*
import org.junit.Test

class MelReceiverContinuityTest {
    private fun packet(offset:Long,session:Long=1,flags:Int=0)=
        MelPacket(7,session,offset,if(flags==1 || flags==2)0 else 8,flags,
            if(flags==1 || flags==2)ByteArray(0) else ByteArray(640) { 96 })

    @Test fun timeoutFlushesRealPrefixOnceWithoutEosAndResumesSameIdentity() {
        val events=mutableListOf<MelEvent>();val a=MelSessionAssembler(events::add)
        assertTrue(a.accept(packet(0,flags=4)))
        a.pause("timeout");a.pause("timeout")
        assertEquals(1,events.filterIsInstance<MelEvent.Window>().size)
        assertTrue(events.filterIsInstance<MelEvent.Ended>().isEmpty())
        assertEquals(1,events.filterIsInstance<MelEvent.Incomplete>().size)
        assertTrue(a.accept(packet(640)))
        assertTrue(a.accept(packet(1280,flags=1)))
        val finals=events.filterIsInstance<MelEvent.Window>().filterNot { it.provisional }
        assertEquals(listOf(0L,640L),finals.map { it.offset })
        assertEquals(listOf(8,8),finals.map { it.realFrames })
        assertEquals(1,events.filterIsInstance<MelEvent.Started>().size)
        assertTrue(events.filterIsInstance<MelEvent.Ended>().single().incomplete)
    }

    @Test fun socketRejoinPreservesPrefixAndMarksActualGapWithoutGenerationInvalidation() {
        val events=mutableListOf<MelEvent>();val a=MelSessionAssembler(events::add)
        a.accept(packet(0,flags=4));a.pause("socket interruption")
        assertTrue(a.accept(packet(8000)))
        a.accept(packet(8640,flags=1))
        val gap=events.filterIsInstance<MelEvent.Incomplete>().last()
        assertEquals(640L,gap.offset);assertEquals(8000L,gap.endOffset)
        assertTrue(events.filterIsInstance<MelEvent.Discontinuity>().isEmpty())
        assertEquals(listOf(0L,8000L),events.filterIsInstance<MelEvent.Window>().map { it.offset })
        assertEquals(16L,a.receivedFrames)
    }

    @Test fun duplicateAndRetiredSessionRemainRejectedAcrossPause() {
        val events=mutableListOf<MelEvent>();val a=MelSessionAssembler(events::add)
        a.accept(packet(0,flags=4));a.pause("timeout")
        assertFalse(a.accept(packet(0)))
        assertTrue(a.accept(packet(640)))
        assertTrue(a.accept(packet(0,session=2,flags=4)))
        assertFalse(a.accept(packet(1280,session=1)))
        assertEquals(2,events.filterIsInstance<MelEvent.Started>().size)
        assertEquals(24L,a.receivedFrames)
    }

    @Test fun heartbeatDuringPauseDoesNotOpenOrEndCallAndRealEosStillClosesOnce() {
        val events=mutableListOf<MelEvent>();val a=MelSessionAssembler(events::add)
        a.accept(packet(0,flags=4));a.pause("timeout")
        repeat(3) { assertTrue(a.accept(packet(640,flags=2))) }
        assertEquals(1,events.filterIsInstance<MelEvent.Window>().size)
        assertTrue(events.filterIsInstance<MelEvent.Ended>().isEmpty())
        assertTrue(a.accept(packet(640,flags=1)))
        a.close(true);a.pause("timeout")
        assertFalse(a.accept(packet(640)))
        assertEquals(1,events.filterIsInstance<MelEvent.Ended>().size)
    }

    @Test fun partialGapBeforeTimeoutPreservesBothRealRanges() {
        val events=mutableListOf<MelEvent>();val a=MelSessionAssembler(events::add)
        a.accept(packet(0,flags=4));a.accept(packet(8000));a.pause("timeout")
        // The same-session gap is bridged; pause flushes one window spanning it.
        val window=events.filterIsInstance<MelEvent.Window>().single()
        assertEquals(0L,window.offset); assertEquals(16,window.realFrames); assertEquals(8640L,window.endOffset)
        assertTrue(events.filterIsInstance<MelEvent.Ended>().isEmpty())
    }
    @Test fun eosAfterMissingSourcePreservesRealPrefixAndOnlyMarksMissingRange() {
        val events=mutableListOf<MelEvent>();val a=MelSessionAssembler(events::add)
        a.accept(packet(0,flags=4))
        assertTrue(a.accept(packet(8000,flags=1)))
        assertEquals(8,events.filterIsInstance<MelEvent.Window>().single().realFrames)
        val missing=events.filterIsInstance<MelEvent.Incomplete>().single()
        assertEquals(640L,missing.offset);assertEquals(8000L,missing.endOffset)
        assertTrue(events.filterIsInstance<MelEvent.Discontinuity>().isEmpty())
        assertTrue(events.filterIsInstance<MelEvent.Ended>().single().incomplete)
    }
}

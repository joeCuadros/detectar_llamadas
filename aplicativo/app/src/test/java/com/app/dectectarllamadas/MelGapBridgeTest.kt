package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelEvent
import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.asr.MelSessionAssembler
import org.junit.Assert.*
import org.junit.Test

/** Same-session feature gaps are marked incomplete but bridged inside the current window. */
class MelGapBridgeTest {
    private fun block(offset: Long, q: Int = 100, frames: Int = 8, flags: Int = 0) =
        MelPacket(123,7,offset,frames,flags,ByteArray(frames*80) { q.toByte() })
    private fun eos(offset: Long) = MelPacket(123,7,offset,0,1,ByteArray(0))
    private fun recorder(): Pair<MutableList<MelEvent>,MelSessionAssembler> {
        val events = mutableListOf<MelEvent>(); return events to MelSessionAssembler { events.add(it) }
    }

    @Test fun gapInsideWindowEmitsIncompleteButNoWindowUntilEnd() {
        val (events,a) = recorder()
        assertTrue(a.accept(block(0,flags=4)))
        assertTrue(a.accept(block(8000)))
        val gap = events.filterIsInstance<MelEvent.Incomplete>().single()
        assertEquals(640L,gap.offset); assertEquals(8000L,gap.endOffset)
        assertTrue(events.filterIsInstance<MelEvent.Window>().isEmpty())
        // A segment restart at the expected offset is also bridged.
        assertTrue(a.accept(block(8640,flags=4)))
        assertEquals(2,events.filterIsInstance<MelEvent.Incomplete>().size)
        assertTrue(events.filterIsInstance<MelEvent.Window>().isEmpty())
        assertTrue(a.accept(eos(9280)))
        assertEquals(1,events.filterIsInstance<MelEvent.Window>().size)
        assertTrue(events.filterIsInstance<MelEvent.Ended>().single().incomplete)
    }

    @Test fun windowSpanningGapReportsFirstFrameOffsetAndRealEnd() {
        val (events,a) = recorder()
        a.accept(block(16000,q=100,flags=4))
        a.accept(block(40000,q=120))
        a.accept(eos(40640))
        val w = events.filterIsInstance<MelEvent.Window>().single()
        assertFalse(w.provisional)
        assertEquals(16000L,w.offset); assertEquals(16,w.realFrames); assertEquals(40640L,w.endOffset)
        // Concatenated real frames only: no synthetic padding for the 23360 missing samples.
        val raw = FloatArray(16*80) { if (it < 640) 100/16f-10f else 120/16f-10f }
        assertArrayEquals(MelSessionAssembler.normalize(raw,16),w.mel,0f)
    }

    @Test fun burstOfTwelveGapsDoesNotProducePerGapFinals() {
        val (events,a) = recorder()
        var offset = 0L
        repeat(400) { n ->
            if (n in 1..12) offset += 640 // drop one 8-frame block before each of the first 12 sends
            assertTrue(a.accept(block(offset,flags=if(n==0)4 else 0)))
            offset += 640
        }
        a.accept(eos(offset))
        assertEquals(12,events.filterIsInstance<MelEvent.Incomplete>().size)
        val finals = events.filterIsInstance<MelEvent.Window>().filter { !it.provisional }
        // Same as a contiguous 3200-frame call: one commit and one EOS tail.
        assertEquals(listOf(2000,1200),finals.map { it.realFrames })
        assertEquals(listOf(500,1000,2000),events.filterIsInstance<MelEvent.Window>().filter { it.provisional }.map { it.realFrames })
        assertEquals(finals[0].endOffset,finals[1].offset)
        assertEquals(offset,finals[1].endOffset)
    }

    @Test fun commitAtWindowLimitKeepsPerFrameOffsetsAcrossGap() {
        val (events,a) = recorder()
        var offset = 0L
        repeat(187) { n -> a.accept(block(offset,flags=if(n==0)4 else 0)); offset += 640 }
        a.accept(block(offset,frames=4)); offset += 320 // 1500 frames
        assertEquals(120000L,offset)
        offset += 8000 // 1 s gap
        repeat(200) { a.accept(block(offset)); offset += 640 } // 1600 frames
        assertEquals(256000L,offset)
        a.accept(eos(offset))
        val windows = events.filterIsInstance<MelEvent.Window>()
        val provisional = windows.filter { it.provisional }
        assertEquals(listOf(500,1000,2000),provisional.map { it.realFrames })
        assertEquals(listOf(0L,0L,0L),provisional.map { it.offset })
        assertEquals(listOf(40000L,80000L,168000L),provisional.map { it.endOffset })
        val finals = windows.filter { !it.provisional }
        assertEquals(listOf(2000,1100),finals.map { it.realFrames })
        assertEquals(listOf(0L,168000L),finals.map { it.offset })
        assertEquals(listOf(168000L,256000L),finals.map { it.endOffset })
        assertEquals(1,events.filterIsInstance<MelEvent.Incomplete>().size)
    }

    @Test fun pauseStillFlushesBufferedPrefix() {
        val (events,a) = recorder()
        a.accept(block(0,flags=4)); a.accept(block(8000)); a.pause("timeout")
        val w = events.filterIsInstance<MelEvent.Window>().single()
        assertEquals(0L,w.offset); assertEquals(16,w.realFrames); assertEquals(8640L,w.endOffset)
    }

    @Test fun windowConstructorKeepsContiguousDefaultEnd() {
        val w = MelEvent.Window(MelSession(1,2),800,10,FloatArray(0),false)
        assertEquals(1600L,w.endOffset)
        assertEquals(5000L,MelEvent.Window(MelSession(1,2),800,10,FloatArray(0),false,true,5000).endOffset)
    }
}

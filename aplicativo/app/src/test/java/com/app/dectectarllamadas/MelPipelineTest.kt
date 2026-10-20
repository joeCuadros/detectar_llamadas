package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelEvent
import com.app.dectectarllamadas.asr.MelSessionAssembler
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32

class MelPipelineTest {
    @Test fun progressiveSnapshotsAreCumulativeAndFinalMatchesFullMatrix() {
        val events = mutableListOf<MelEvent>(); val a = MelSessionAssembler { events.add(it) }
        val raw = FloatArray(3000*80) { i -> ((i%80)+80)/16f-10f }
        repeat(375) { n -> a.accept(MelPacket(123,7,n*640L,8,if(n==0)4 else 0,
            ByteArray(640) { i -> ((i%80)+80).toByte() })) }
        a.close(false)
        val windows = events.filterIsInstance<MelEvent.Window>()
        assertEquals(listOf(500,1000,2000,3000),windows.map { it.realFrames })
        assertEquals(listOf(true,true,true,false),windows.map { it.provisional })
        assertTrue(windows.all { it.offset == 0L })
        for(w in windows) assertArrayEquals(MelSessionAssembler.normalize(raw,w.realFrames),w.mel,0f)
        for(b in 0 until 80) for(f in 0 until 1000)
            assertEquals(windows[1].mel[b*3000+f],windows[3].mel[b*3000+f],0f)
        assertEquals(1,events.filterIsInstance<MelEvent.Ended>().size)
    }
    private fun wire(q: ByteArray = ByteArray(80), offset: Int = 0, session: Int = 7, flags: Int = 4): ByteArray {
        val frames = if (flags == 1 || flags == 2) 0 else q.size/80
        val data = if (frames == 0) ByteArray(0) else q
        val bytes = ByteArray(32+data.size)
        val h = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        h.put(byteArrayOf(77,69,76,49)); h.putInt(123); h.putInt(session); h.putInt(offset)
        h.putShort(8000); h.putShort(frames.toShort()); h.putShort(data.size.toShort()); h.put(1); h.put(80)
        h.putShort(flags.toShort()); h.putShort(1); h.putInt(0); h.put(data)
        val crc = CRC32().apply { update(bytes,0,28); update(bytes,32,data.size) }
        h.putInt(28,crc.value.toInt()); return bytes
    }
    @Test fun sharedCodec3GoldensDecodeExactly() {
        val json = javaClass.getResourceAsStream("/asr/codec3-goldens.json")!!.bufferedReader().readText()
        var cases = 0
        for (block in json.split("\"name\":").drop(1)) {
            fun field(name: String) = Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(block)!!.groupValues[1]
            val expected = Base64.getDecoder().decode(field("q_base64"))
            val bytes = Base64.getDecoder().decode(field("wire_base64"))
            assertArrayEquals(expected,MelTransport.decode(bytes)!!.quantized)
            cases++
        }
        assertTrue(cases >= 4)
    }
    @Test fun fragmentedCoalescedCorruptAndJunkResync() {
        val good = wire(ByteArray(160) { it.toByte() })
        val corrupt = good.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() }
        val framer = MelStreamFramer()
        val input = byteArrayOf(12,34,56)+corrupt+good+wire(flags=2)
        val result = input.flatMap { framer.feed(byteArrayOf(it)) }
        assertEquals(2,result.size); assertArrayEquals(good,result[0]); assertTrue(framer.discardedBytes > 0)
        assertEquals(2,MelStreamFramer().feed(good+wire(flags=1,offset=160)).size)
    }
    @Test fun legacyPcmAndVadFramesAreDiscardedWithoutMelMutation() {
        val first = wire(ByteArray(80) { 3 })
        val second = wire(offset = 80)
        val pcm = ByteArray(28).also { "PCM1".toByteArray().copyInto(it); it[16] = 0x40; it[17] = 0x1f; it[18] = 4 }
        val vad = ByteArray(40).also { "VAD1".toByteArray().copyInto(it); it[16] = 0x40; it[17] = 0x1f; it[20] = 8 }
        val original = first.copyOf()
        val framer = MelStreamFramer()
        val frames = (first + pcm + vad + second).flatMap { framer.feed(byteArrayOf(it)) }
        assertEquals(2, frames.size)
        assertArrayEquals(original, frames[0]); assertArrayEquals(second, frames[1])
        assertEquals((pcm.size + vad.size).toLong(), framer.discardedBytes)
    }
    @Test fun rejectBoundsWrongProfileFlagsAndCrc() {
        val good = wire()
        for (index in listOf(16,18,20,22,23,24,26,28)) {
            val bad = good.copyOf().also { it[index] = (it[index].toInt() xor 127).toByte() }
            assertNull(MelTransport.decode(bad))
        }
        assertNull(MelTransport.decode(good.copyOf(good.size-1)))
        assertEquals(0,MelStreamFramer().feed(ByteArray(100000) { 77 }).size)
    }
    @Test fun riceAndDeltaRejectTruncationExtraPaddingAndInvalidMetadata() {
        for (payload in listOf(byteArrayOf(224.toByte()),byteArrayOf(0),ByteArray(82))) {
            try { MelTransport.decodePayload(3,1,payload); fail("Must reject invalid Rice") }
            catch (_: IllegalArgumentException) { }
        }
        try { MelTransport.decodePayload(2,2,ByteArray(80)); fail("Must reject truncated delta") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun deltaHappyPathAndOutOfRangeAreStrict() {
        val payload = ByteArray(80) { 100 } + ByteArray(40) { 0x11 }
        val decoded = MelTransport.decodePayload(2,2,payload)
        assertTrue(decoded.take(80).all { it == 100.toByte() })
        assertTrue(decoded.drop(80).all { it == 101.toByte() })
        try { MelTransport.decodePayload(2,2,ByteArray(80)+ByteArray(40) { 0x99.toByte() }); fail("Negative q rejected") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun layoutNormalizationAndPadding() {
        val raw = FloatArray(160) { -10f }.also { it[1] = 2f; it[80] = -5f }
        val mel = MelSessionAssembler.normalize(raw,2)
        assertEquals(1.5f,mel[3000],0f)
        assertEquals(-0.25f,mel[1],0f)
        assertEquals(-0.5f,mel[2],0f) // Padding clamp max2-8=-6, then(+4)/4.
        assertEquals(-0.5f,mel[0],0f)
    }
    @Test fun heartbeatDoesNotActivateSessionAndEosDoesNotFlushTwice() {
        val events = mutableListOf<MelEvent>()
        val a = MelSessionAssembler { events.add(it) }
        assertTrue(a.accept(MelTransport.decode(wire(flags=2))!!)); assertTrue(events.isEmpty())
        repeat(25) { n -> assertTrue(a.accept(MelPacket(123,7,n*320L,4,if(n==0)4 else 0,ByteArray(320) { 96 }))) }
        assertTrue(a.accept(MelPacket(123,7,8000,0,1,ByteArray(0))))
        assertEquals(1,events.filterIsInstance<MelEvent.Window>().size)
        assertFalse(a.accept(MelPacket(123,7,8000,0,1,ByteArray(0))))
        assertFalse(a.accept(MelPacket(123,6,8000,0,1,ByteArray(0))))
        assertFalse(a.accept(MelPacket(123,7,8000,1,0,ByteArray(80))))
        assertEquals(1,events.filterIsInstance<MelEvent.Ended>().size)
    }
    @Test fun gapsResetOverlapNeverSynthesizeMissingFramesAndOldSessionRejected() {
        val events = mutableListOf<MelEvent>(); val a = MelSessionAssembler { events.add(it) }
        a.accept(MelPacket(123,7,0,8,4,ByteArray(640)))
        a.accept(MelPacket(123,7,8000,8,0,ByteArray(640)))
        assertEquals(0,events.filterIsInstance<MelEvent.Discontinuity>().size)
        assertEquals(1,events.filterIsInstance<MelEvent.Incomplete>().size)
        a.close(true)
        // The gap is bridged inside the window: one final with the real source span.
        val window=events.filterIsInstance<MelEvent.Window>().single()
        assertEquals(16,window.realFrames); assertEquals(0L,window.offset); assertEquals(8640L,window.endOffset)
        assertTrue(a.accept(MelPacket(123,8,0,1,4,ByteArray(80))))
        assertFalse(a.accept(MelPacket(123,7,0,1,4,ByteArray(80))))
    }
    @Test fun thirtySecondWindowsAndEosTailUseTrueDuration() {
        val events = mutableListOf<MelEvent>(); val a = MelSessionAssembler { events.add(it) }
        val blockCount = (MelSessionAssembler.WINDOW_FRAMES+104)/8
        repeat(blockCount) { n -> a.accept(MelPacket(123,7,n*640L,8,if(n==0)4 else 0,ByteArray(640) { 100 })) }
        a.accept(MelPacket(123,7,blockCount*640L,0,1,ByteArray(0)))
        val windows = events.filterIsInstance<MelEvent.Window>().filter { !it.provisional }
        assertEquals(listOf(2000,1104),windows.map { it.realFrames })
        assertEquals(240000,windows[0].mel.size)
        assertFalse(events.filterIsInstance<MelEvent.Ended>().single().incomplete)
    }
    @Test fun everyEosTailIsCoveredByDisjointBoundedFinalRanges() {
        for (total in listOf(1,69,99,100,3000,3069,5712,5999,6000,6001)) {
            val events = mutableListOf<MelEvent>(); val assembler = MelSessionAssembler { events.add(it) }
            val raw = FloatArray(total*80) { i -> (96+(i/80)%32+(i%80)%8)/16f-10f }
            var offset = 0
            while(offset < total) {
                val count = minOf(8,total-offset)
                val q = ByteArray(count*80) { i -> (96+(offset+i/80)%32+(i%80)%8).toByte() }
                assertTrue(assembler.accept(MelPacket(123,7,offset*80L,count,if(offset==0)4 else 0,q)))
                offset += count
            }
            assertTrue(assembler.accept(MelPacket(123,7,total*80L,0,1,ByteArray(0))))
            val windows = events.filterIsInstance<MelEvent.Window>()
            assertTrue("No superseded full provisional: total=$total",windows.none { it.provisional && it.realFrames==3000 })
            val finals = windows.filter { !it.provisional }
            if(total==3000) assertEquals(listOf(3000),finals.map { it.realFrames })
            if(total==5712) assertEquals(listOf(2000,2000,1712),finals.map { it.realFrames })
            var covered = 0
            for (w in finals) {
                assertEquals("total=$total",covered*80L,w.offset)
                assertTrue(w.realFrames in 1..3000)
                val expected = raw.copyOfRange(covered*80,(covered+w.realFrames)*80)
                assertArrayEquals(MelSessionAssembler.normalize(expected,w.realFrames),w.mel,0f)
                covered += w.realFrames
            }
            assertEquals(total,covered)
            assertFalse(events.filterIsInstance<MelEvent.Ended>().single().incomplete)
            assertTrue(events.filterIsInstance<MelEvent.Incomplete>().isEmpty())
            if(total==3069) assertEquals(listOf(2000,1069),finals.map { it.realFrames })
        }
    }
    @Test fun fullBufferWaitsForDelayedEosWithoutSchedulingFullProvisional() {
        val events = mutableListOf<MelEvent>(); val assembler = MelSessionAssembler { events.add(it) }
        val raw = FloatArray(3000*80) { (100+(it%80)%8)/16f-10f }
        repeat(375) { n ->
            assertTrue(assembler.accept(MelPacket(123,7,n*640L,8,if(n==0)4 else 0,
                ByteArray(640) { (100+(it%80)%8).toByte() })))
        }
        // No time-based inference: until another real frame or EOS arrives,
        // the bounded full buffer remains unchanged. Heartbeats are not EOS.
        val before = events.size
        assertEquals(listOf(500,1000,2000),events.filterIsInstance<MelEvent.Window>().map { it.realFrames })
        repeat(3) { assertTrue(assembler.accept(MelPacket(123,7,240000,0,2,ByteArray(0)))) }
        assertEquals(before,events.size)
        assertEquals(3000L,assembler.receivedFrames)
        assertTrue(assembler.accept(MelPacket(123,7,240000,0,1,ByteArray(0))))
        val final = events.filterIsInstance<MelEvent.Window>().single { !it.provisional }
        assertEquals(3000,final.realFrames); assertEquals(0L,final.offset)
        assertEquals(240000L,final.endOffset)
        assertArrayEquals(MelSessionAssembler.normalize(raw,3000),final.mel,0f)
        assertFalse(events.filterIsInstance<MelEvent.Ended>().single().incomplete)
    }
    @Test fun gapAfterFullWindowCommitsPrefixAndBridgesRealContext() {
        val events = mutableListOf<MelEvent>(); val assembler = MelSessionAssembler { events.add(it) }
        repeat(375) { n -> assembler.accept(MelPacket(123,7,n*640L,8,if(n==0)4 else 0,ByteArray(640) { 100 })) }
        assembler.accept(MelPacket(123,7,241600,1,0,ByteArray(80) { 120 }))
        assembler.accept(MelPacket(123,7,241680,0,1,ByteArray(0)))
        val finals = events.filterIsInstance<MelEvent.Window>().filter { !it.provisional }
        // The post-gap frame overflows the 3000-frame buffer: commit the usual
        // 2000-frame prefix and keep 1000 real pre-gap frames as context. The
        // gap is bridged, never padded: the tail ends at the real last frame.
        assertEquals(listOf(0L,160000L),finals.map { it.offset })
        assertEquals(listOf(2000,1001),finals.map { it.realFrames })
        assertEquals(listOf(160000L,241680L),finals.map { it.endOffset })
        assertArrayEquals(MelSessionAssembler.normalize(FloatArray(2000*80) { 100/16f-10f },2000),
            finals[0].mel,0f)
        assertArrayEquals(MelSessionAssembler.normalize(FloatArray(1001*80) { if (it < 1000*80) 100/16f-10f else 120/16f-10f },1001),
            finals[1].mel,0f)
        assertEquals(3001L,assembler.receivedFrames)
        assertTrue(events.filterIsInstance<MelEvent.Ended>().single().incomplete)
        assertTrue(events.filterIsInstance<MelEvent.Discontinuity>().isEmpty())
        val gap=events.filterIsInstance<MelEvent.Incomplete>().single()
        assertEquals(240000L,gap.offset);assertEquals(241600L,gap.endOffset)
    }
}

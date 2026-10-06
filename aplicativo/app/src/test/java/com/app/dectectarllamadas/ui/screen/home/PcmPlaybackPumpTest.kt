package com.app.dectectarllamadas.ui.screen.home

import org.junit.Assert.*
import org.junit.Test

class PcmPlaybackPumpTest {
    @Test fun sevenChunksCannotFillPausedBufferBeforePlay() {
        var playing = false
        var buffered = 0
        var playCalls = 0
        val pump = PcmPlaybackPump({ playing=true; playCalls++ }, { _, _, n ->
            check(playing) { "Would block on paused AudioTrack" }
            buffered += n
            if (!playing && buffered > 4000) error("Deadlock")
            n
        })
        repeat(7) { assertEquals(640, pump.write(ByteArray(640),0,640)) }
        assertEquals(1,playCalls)
        assertEquals(4480L,pump.submittedBytes)
    }
    @Test fun partialAndZeroWritesDoNotSkipOrDuplicateAudio() {
        val source=byteArrayOf(1,2,3,4,5,6)
        val sink=mutableListOf<Byte>()
        val responses=ArrayDeque(listOf(0,2,4))
        val pump=PcmPlaybackPump({}, { data, offset, count ->
            val n=responses.removeFirst()
            require(n<=count)
            sink.addAll(data.copyOfRange(offset,offset+n).toList())
            n
        })
        var offset=0
        repeat(3) { offset+=pump.write(source,offset,source.size-offset) }
        assertArrayEquals(source,sink.toByteArray())
        assertEquals(6L,pump.submittedBytes)
    }
    @Test(expected=IllegalStateException::class) fun errorsAreNotCountedAsSubmittedSamples() {
        PcmPlaybackPump({}, { _,_,_-> -3 }).write(ByteArray(2),0,2)
    }
    @Test(expected=IllegalStateException::class) fun permanentBackpressureFailsInsteadOfPlayingForever() {
        var now=0L
        val pump=PcmPlaybackPump({}, { _,_,_->0 }, { now })
        pump.write(ByteArray(2),0,2)
        now=2000
        pump.write(ByteArray(2),0,2)
    }
}

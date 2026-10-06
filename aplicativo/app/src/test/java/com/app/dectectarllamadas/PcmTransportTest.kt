package com.app.dectectarllamadas

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class PcmTransportTest {
    private fun frame(session: Int = 1, offset: Int = 0, boot: Int = 42, rate: Int = 8000): ByteArray =
        ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
            .put(byteArrayOf(80,67,77,49)).putInt(boot).putInt(session).putInt(offset)
            .putShort(rate.toShort()).putShort(4).putInt(0).put(byteArrayOf(1,2,3,4)).array()
    @Test fun headerIsNotSavedAsAudio() {
        val chunk = PcmTransport().accept(frame())!!
        assertArrayEquals(byteArrayOf(1,2,3,4), chunk.pcm)
        assertTrue(chunk.newSession)
    }
    @Test fun missingSamplesPreserveTimelineWithoutRepeatingOldAudio() {
        val receiver = PcmTransport()
        receiver.accept(frame())
        assertEquals(3, receiver.accept(frame(offset=5))!!.missingSamples)
        assertEquals(3L, receiver.lostSamples)
        assertNull(receiver.accept(frame(offset=5)))
        assertNull(receiver.accept(frame(offset=2)))
    }
    @Test fun changingSessionSplitsAndDelayedOldSessionIsRejected() {
        val receiver = PcmTransport()
        receiver.accept(frame())
        assertTrue(receiver.accept(frame(session=2))!!.newSession)
        assertNull(receiver.accept(frame(offset=2)))
        assertTrue(receiver.accept(frame(boot=43))!!.newSession)
    }
    @Test fun largeGapDoesNotAllocateUnboundedSilence() {
        val receiver = PcmTransport()
        receiver.accept(frame())
        val chunk = receiver.accept(frame(offset=800000))!!
        assertTrue(chunk.newSession)
        assertEquals(0, chunk.missingSamples)
    }
    @Test fun rejectsUnsupportedRateAndMalformedFrames() {
        val receiver = PcmTransport()
        assertNull(receiver.accept(frame(rate=16000)))
        assertNull(receiver.accept(frame().copyOf(27)))
        assertNull(receiver.accept(byteArrayOf(1)))
        assertNotNull(receiver.accept(byteArrayOf(1,2)))
        receiver.accept(frame())
        assertNull(receiver.accept(byteArrayOf(1,2)))
    }
    @Test fun oldWorkerCannotCleanUpRestartedReceiver() {
        val ownership = ReceiverOwnership()
        val old = ownership.start()
        ownership.invalidate()
        val fresh = ownership.start()
        assertFalse(ownership.owns(old))
        assertTrue(ownership.owns(fresh))
    }
    @Test fun partialRecordingsAreHiddenAndNamesNeverTruncateAnExistingFile() {
        val directory = Files.createTempDirectory("pcm-test").toFile()
        try {
            val first = RecordingFiles.create(directory)
            first.writeBytes(byteArrayOf(1,2))
            val second = RecordingFiles.create(directory)
            assertNotEquals(first.name, second.name)
            assertEquals(0, directory.listFiles { _, n -> n.endsWith(".pcm") }!!.size)
            val published = RecordingFiles.publish(first)
            assertArrayEquals(byteArrayOf(1,2), published.readBytes())
            assertFalse(first.exists())
            assertTrue(second.exists())
        } finally { directory.deleteRecursively() }
    }

    @Test fun quietShortFramedSessionIsPublishedOnStop() {
        val dir = Files.createTempDirectory("quiet-pcm").toFile()
        val published = mutableListOf<java.io.File>()
        try {
            val recorder = PcmSessionRecorder(dir) { file, _ -> published.add(file) }
            recorder.accept(PcmChunk(byteArrayOf(0,0,1,0), true, 0))
            assertTrue(published.isEmpty())
            recorder.close("stop")
            assertEquals(1, published.size)
            assertArrayEquals(byteArrayOf(0,0,1,0), published.single().readBytes())
            recorder.close("stop-again")
            assertEquals(1, published.size)
        } finally { dir.deleteRecursively() }
    }
    @Test fun actualRecorderSavesFullSessionIncludingGapsAndSeparatesSessions() {
        val dir = Files.createTempDirectory("session-pcm").toFile()
        val published = mutableListOf<java.io.File>()
        try {
            val transport = PcmTransport()
            val recorder = PcmSessionRecorder(dir) { file, _ -> published.add(file) }
            recorder.accept(transport.accept(frame())!!)
            recorder.accept(transport.accept(frame(offset=4))!!)
            recorder.accept(transport.accept(frame(session=2))!!)
            recorder.close("no-packets")
            assertEquals(2, published.size)
            assertArrayEquals(byteArrayOf(1,2,3,4,0,0,0,0,1,2,3,4), published[0].readBytes())
            assertArrayEquals(byteArrayOf(1,2,3,4), published[1].readBytes())
        } finally { dir.deleteRecursively() }
    }
}

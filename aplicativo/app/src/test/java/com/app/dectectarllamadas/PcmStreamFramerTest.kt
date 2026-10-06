package com.app.dectectarllamadas

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class PcmStreamFramerTest {
    private fun frame(flags: Int = 0, session: Int = 1, offset: Int = 0, payload: ByteArray = byteArrayOf(1, 2, 3, 4)): ByteArray =
        ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(byteArrayOf(80, 67, 77, 49)).putInt(42).putInt(session).putInt(offset)
            .putShort(8000).putShort(payload.size.toShort()).putInt(flags).put(payload).array()
    @Test fun splitAtEveryByteAndCoalescedFramesPreserveWire() {
        val first = frame(); val second = frame(offset = 2)
        val framer = PcmStreamFramer()
        val result = (first + second).flatMap { framer.feed(byteArrayOf(it)) }
        assertEquals(2, result.size)
        assertArrayEquals(first, result[0]); assertArrayEquals(second, result[1])
        assertEquals(2, PcmStreamFramer().feed(first + second).size)
    }
    @Test fun junkOversizedOddUnknownFlagsResyncWithoutUnboundedAllocation() {
        val oversized = frame(payload = ByteArray(482))
        val odd = frame(payload = ByteArray(3))
        val framer = PcmStreamFramer()
        val result = framer.feed(ByteArray(10000) + oversized + odd + frame(flags = 7) + frame())
        assertEquals(1, result.size)
        assertArrayEquals(frame(), result.single())
        assertTrue(framer.discardedBytes > 10000)
    }
    @Test fun eosSavesTrailingLossAndRejectsOldSessionControls() {
        val dir = Files.createTempDirectory("spp-recorder").toFile()
        try {
            val receiver = PcmTransport(); val recorder = PcmSessionRecorder(dir)
            recorder.accept(receiver.accept(frame())!!)
            assertNull(receiver.accept(frame(flags = 1, session = 2, offset = 5, payload = byteArrayOf())))
            val eos = receiver.accept(frame(flags = 1, offset = 5, payload = byteArrayOf()))!!
            assertTrue(eos.endSession); assertEquals(3L, receiver.lostSamples)
            recorder.accept(eos)
            val files = dir.listFiles()!!
            assertEquals(1, files.size); assertTrue(files.single().name.endsWith(".pcm"))
            assertEquals(10L, files.single().length())
            assertNull(receiver.accept(frame(offset = 5)))
            assertTrue(receiver.accept(frame(session = 2))!!.newSession)
        } finally { dir.deleteRecursively() }
    }
    @Test fun heartbeatsNeverExtendRecordingDeadlineAndLostEosFinalizesQuietShortPcm() {
        val deadlines = PcmStreamDeadlines(0)
        deadlines.received(100, true); deadlines.received(1500, false)
        assertFalse(deadlines.recordingExpired(1599)); assertTrue(deadlines.recordingExpired(1600))
        deadlines.recordingClosed(); assertFalse(deadlines.recordingExpired(9000))
        assertFalse(deadlines.connectionExpired(13499)); assertTrue(deadlines.connectionExpired(13500))
        val dir = Files.createTempDirectory("spp-timeout").toFile()
        try {
            val recorder = PcmSessionRecorder(dir)
            recorder.accept(PcmTransport().accept(frame(payload = ByteArray(2)))!!)
            recorder.close("no-pcm")
            assertEquals(2L, dir.listFiles()!!.single().length())
        } finally { dir.deleteRecursively() }
    }
    @Test fun permissionAndSelectionNeverNeedScanOrGuessDuplicateDevice() {
        assertEquals("android.permission.BLUETOOTH_CONNECT", BluetoothAccess.requiredPermission(31))
        assertEquals("android.permission.BLUETOOTH", BluetoothAccess.requiredPermission(30))
        assertNull(BluetoothAccess.selectAddress(listOf("one", "two"), null))
        assertNull(BluetoothAccess.selectAddress(listOf("one", "two"), "gone"))
        assertEquals("two", BluetoothAccess.selectAddress(listOf("one", "two"), "two"))
        assertEquals("one", BluetoothAccess.selectAddress(listOf("one"), null))
    }
    @Test fun telemetrySeparatesHeartbeatWireFromPcmAndControls() {
        val telemetry = PcmStreamTelemetry(); val receiver = PcmTransport()
        val heartbeat = frame(flags=2, payload=byteArrayOf())
        val pcm = frame(); val eos = frame(flags=1, offset=2, payload=byteArrayOf())
        val framer = PcmStreamFramer()
        for (wire in listOf(heartbeat, pcm, eos)) {
            telemetry.read(wire.size)
            framer.feed(wire).forEach { telemetry.accepted(receiver.accept(it)!!) }
        }
        assertEquals(76L, telemetry.rawBytes)
        assertEquals(2L, telemetry.controls)
        assertEquals(1L, telemetry.packets)
        assertEquals(4L, telemetry.pcmBytes)
    }

    @Test fun channelSoftPauseResumesAndHardDeadlineCannotExtendWithoutValidWire() {
        val timer = PcmStreamDeadlines(100)
        assertFalse(timer.connectionWarning(5099)); assertTrue(timer.connectionWarning(5100))
        assertFalse(timer.connectionWarning(6000)); assertFalse(timer.connectionExpired(12099))
        assertTrue(timer.connectionExpired(12100))
        timer.received(6000, false)
        assertFalse(timer.connectionWarning(10999)); assertTrue(timer.connectionWarning(11000))
        assertFalse(timer.connectionExpired(17999)); assertTrue(timer.connectionExpired(18000))
    }
    @Test fun eosAndTwoCallsNeverRequireChannelClosureOrMixSessions() {
        val dir = Files.createTempDirectory("spp-two-calls").toFile()
        try {
            val receiver = PcmTransport(); val recorder = PcmSessionRecorder(dir)
            val timer = PcmStreamDeadlines(0)
            recorder.accept(receiver.accept(frame())!!); timer.received(10, true)
            recorder.accept(receiver.accept(frame(flags=1, offset=2, payload=byteArrayOf()))!!)
            timer.received(20, false); timer.recordingClosed()
            assertFalse(timer.connectionExpired(12019))
            assertNull(receiver.accept(frame(flags=1, offset=2, payload=byteArrayOf())))
            assertNull(receiver.accept(frame(offset=2))) /* old call cannot append */
            recorder.accept(receiver.accept(frame(session=2, payload=byteArrayOf(5,6)))!!)
            timer.received(30, true)
            assertFalse(timer.connectionExpired(12029))
            recorder.accept(receiver.accept(frame(flags=1, session=2, offset=1, payload=byteArrayOf()))!!)
            val saved = dir.listFiles()!!.map { it.readBytes().toList() }
            assertEquals(2, saved.size)
            assertTrue(saved.contains(listOf<Byte>(1,2,3,4)))
            assertTrue(saved.contains(listOf<Byte>(5,6)))
        } finally { dir.deleteRecursively() }
    }

}

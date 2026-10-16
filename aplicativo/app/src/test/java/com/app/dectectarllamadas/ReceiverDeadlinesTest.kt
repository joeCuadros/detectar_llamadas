package com.app.dectectarllamadas

import org.junit.Assert.*
import org.junit.Test

class ReceiverDeadlinesTest {
    @Test fun channelSoftPauseResumesAndHardDeadlineCannotExtendWithoutValidWire() {
        val timer = ReceiverDeadlines(100)
        assertFalse(timer.connectionWarning(5099)); assertTrue(timer.connectionWarning(5100))
        assertFalse(timer.connectionWarning(6000)); assertFalse(timer.connectionExpired(12099))
        assertTrue(timer.connectionExpired(12100))
        timer.received(6000)
        assertFalse(timer.connectionWarning(10999)); assertTrue(timer.connectionWarning(11000))
        assertFalse(timer.connectionExpired(17999)); assertTrue(timer.connectionExpired(18000))
    }
    @Test fun melPauseOutlastsTheEsp32CongestionBuffer() {
        // The ESP32 buffers ~3.2 s of features during SPP congestion; a shorter
        // pause would split the call although no feature frame was lost.
        assertFalse(ReceiverDeadlines.melPaused(lastMel = null, now = 99_999))
        assertFalse(ReceiverDeadlines.melPaused(lastMel = 1000, now = 6999))
        assertTrue(ReceiverDeadlines.melPaused(lastMel = 1000, now = 7000))
    }
    @Test fun heartbeatsKeepChannelAliveAcrossCalls() {
        val timer = ReceiverDeadlines(0)
        timer.received(10); timer.received(20)
        assertFalse(timer.connectionExpired(12019)); assertTrue(timer.connectionExpired(12020))
        timer.received(13000)
        assertFalse(timer.connectionExpired(24999)); assertTrue(timer.connectionExpired(25000))
    }
    @Test fun telemetryCountsRawBytesAndRejectsNegativeReads() {
        val telemetry = ReceiverTelemetry()
        telemetry.read(40); telemetry.read(0); telemetry.read(36)
        assertEquals(76L, telemetry.rawBytes)
        assertThrows(IllegalArgumentException::class.java) { telemetry.read(-1) }
    }
    @Test fun permissionAndSelectionNeverNeedScanOrGuessDuplicateDevice() {
        assertEquals("android.permission.BLUETOOTH_CONNECT", BluetoothAccess.requiredPermission(31))
        assertEquals("android.permission.BLUETOOTH", BluetoothAccess.requiredPermission(30))
        assertNull(BluetoothAccess.selectAddress(listOf("one", "two"), null))
        assertNull(BluetoothAccess.selectAddress(listOf("one", "two"), "gone"))
        assertEquals("two", BluetoothAccess.selectAddress(listOf("one", "two"), "two"))
        assertEquals("one", BluetoothAccess.selectAddress(listOf("one"), null))
    }
    @Test fun ownershipInvalidatesOlderGenerations() {
        val ownership = ReceiverOwnership()
        val first = ownership.start(); assertTrue(ownership.owns(first))
        val second = ownership.start(); assertFalse(ownership.owns(first)); assertTrue(ownership.owns(second))
        ownership.invalidate(); assertFalse(ownership.owns(second))
    }
}

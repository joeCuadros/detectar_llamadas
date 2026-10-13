package com.app.dectectarllamadas.history

import com.app.dectectarllamadas.alert.AlertEvent
import com.app.dectectarllamadas.alert.AlertLevel
import com.app.dectectarllamadas.alert.AlertRecipient
import com.app.dectectarllamadas.call.CallDirection
import com.app.dectectarllamadas.call.CallOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallHistoryTrackerTest {
    private class MemoryStorage : HistoryStorage {
        var text: String? = null
        var writes = 0
        override fun read(): String? = text
        override fun write(text: String) { this.text = text; writes++ }
    }

    private var now = 1_000L
    private var origin: CallOrigin? = CallOrigin("51987654321", 900, CallDirection.INCOMING, active = true)
    private val storage = MemoryStorage()
    private val repo = CallHistoryRepository(storage)
    private val tracker = CallHistoryTracker(repo, clock = { now }, origin = { origin },
        transcriptFor = { boot, session -> "Llamada_${boot}_${session}_x.txt" })
    private val rosa = AlertRecipient("Rosa", "hija", "51911111111")

    private fun only() = repo.records.value.single()

    @Test fun beginCreatesARecordWithCallerAndInitialGreen() {
        tracker.begin(4, 7)
        val r = only()
        assertEquals("mel-4-7", r.id)
        assertEquals(CallHistoryTracker.sessionKey(4, 7), r.id)
        assertEquals("51987654321", r.callerNumber)
        assertEquals(CallDirection.INCOMING, r.direction)
        assertEquals(listOf(LightChange(1_000, HistoryLight.GREEN, emptyList())), r.lightChanges)
        assertFalse(r.finalized)
    }

    @Test fun inactiveOriginIsNotAttributedToTheCall() {
        origin = origin!!.copy(active = false)
        tracker.begin(4, 7)
        assertNull(only().callerNumber)
    }

    @Test fun recordsOnlyChangesOfLightOrPatterns() {
        tracker.begin(4, 7)
        val writes = storage.writes
        now = 2_000; tracker.onLight(HistoryLight.GREEN, emptyList())
        assertEquals(writes, storage.writes)
        now = 3_000; tracker.onLight(HistoryLight.RED, listOf("REMOTE_ACCESS_PRESSURE"))
        now = 4_000; tracker.onLight(HistoryLight.RED, listOf("REMOTE_ACCESS_PRESSURE"))
        now = 5_000; tracker.onLight(HistoryLight.RED, listOf("REMOTE_ACCESS_PRESSURE", "CREDENTIAL_HARVEST"))
        assertEquals(listOf(1_000L, 3_000L, 5_000L), only().lightChanges.map { it.atMillis })
        assertEquals(HistoryLight.RED, only().finalLight)
    }

    @Test fun lightBeforeAnyCallIsIgnored() {
        tracker.onLight(HistoryLight.RED, emptyList())
        assertTrue(repo.records.value.isEmpty())
    }

    @Test fun callerNumberArrivingLaterIsFilledIn() {
        origin = null
        tracker.begin(4, 7)
        origin = CallOrigin("51987654321", 900, CallDirection.INCOMING, active = true)
        tracker.onLight(HistoryLight.YELLOW, listOf("PAYMENT_PRESSURE"))
        assertEquals("51987654321", only().callerNumber)
    }

    @Test fun alertEventsAreAttachedToTheirOwnCall() {
        tracker.begin(4, 7)
        tracker.onAlert(AlertEvent.Delivery("mel-4-7", AlertLevel.RED, rosa, 2_000, 2, 2, null))
        tracker.onAlert(AlertEvent.Delivery("mel-4-7", AlertLevel.RED, rosa.copy(name = "Juan"), 2_500, 1, 3, "caído"))
        tracker.onAlert(AlertEvent.Delivery("mel-4-7", AlertLevel.RED, rosa.copy(name = "Ana"), 2_600, 0, 1, "sin red"))
        tracker.onAlert(AlertEvent.Skipped("mel-4-7", AlertLevel.YELLOW, 1_500, "Falta la API key"))
        tracker.onAlert(AlertEvent.Skipped("service-1", AlertLevel.RED, 1_500, "ignorado"))
        val r = only()
        assertEquals(listOf(AlertOutcome.SENT, AlertOutcome.PARTIAL, AlertOutcome.FAILED), r.alerts.map { it.outcome })
        assertEquals(listOf(HistoryLight.RED, HistoryLight.RED, HistoryLight.RED), r.alerts.map { it.level })
        assertEquals("caído", r.alerts[1].error)
        assertEquals("Falta la API key", r.alertSkipped)
    }

    @Test fun endMarksTheEndAndIncompleteCoverageButKeepsTrackingLateLights() {
        tracker.begin(4, 7)
        now = 60_000; tracker.end(4, 7, incomplete = true)
        now = 65_000; tracker.onLight(HistoryLight.RED, listOf("CREDENTIAL_HARVEST"))
        val r = only()
        assertEquals(60_000L, r.endedAt)
        assertTrue(r.coverageIncomplete)
        assertEquals(HistoryLight.RED, r.finalLight)
        assertFalse(r.finalized)
    }

    @Test fun endForAnotherSessionIsIgnored() {
        tracker.begin(4, 7)
        tracker.end(4, 8, incomplete = false)
        assertNull(only().endedAt)
    }

    @Test fun newCallFinalizesThePreviousOne() {
        tracker.begin(4, 7)
        now = 30_000; tracker.begin(4, 8)
        val (second, first) = repo.records.value
        assertEquals("mel-4-8", second.id)
        assertTrue(first.finalized)
        assertEquals(30_000L, first.endedAt)
        assertEquals("Llamada_4_7_x.txt", first.transcriptFile)
        assertFalse(second.finalized)
    }

    @Test fun sameSessionAgainIsANoOp() {
        tracker.begin(4, 7)
        now = 9_000; tracker.begin(4, 7)
        assertEquals(1, repo.records.value.size)
        assertFalse(only().finalized)
    }

    @Test fun finishFinalizesTheOpenCall() {
        tracker.begin(4, 7)
        now = 50_000; tracker.markIncomplete()
        now = 70_000; tracker.finish()
        val r = only()
        assertTrue(r.finalized)
        assertTrue(r.coverageIncomplete)
        assertEquals(70_000L, r.endedAt)
        assertEquals("Llamada_4_7_x.txt", r.transcriptFile)
        tracker.onLight(HistoryLight.RED, emptyList())
        assertEquals(1, only().lightChanges.size)
    }
}

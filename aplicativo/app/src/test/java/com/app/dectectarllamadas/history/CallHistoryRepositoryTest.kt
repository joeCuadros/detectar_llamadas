package com.app.dectectarllamadas.history

import com.app.dectectarllamadas.call.CallDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallHistoryRepositoryTest {
    private class MemoryStorage(var text: String? = null) : HistoryStorage {
        var writes = 0
        override fun read(): String? = text
        override fun write(text: String) { this.text = text; writes++ }
    }

    private val storage = MemoryStorage()

    private fun record(id: String, startedAt: Long, boot: Long? = 1, session: Long? = startedAt) = CallRecord(
        id = id, boot = boot, session = session, startedAt = startedAt, endedAt = null,
        callerNumber = "51987654321", direction = CallDirection.INCOMING,
        lightChanges = listOf(LightChange(startedAt, HistoryLight.GREEN, emptyList())))

    @Test fun closeInterruptedFinalizesOpenRecordsAtTheirLastKnownMoment() {
        val repo = CallHistoryRepository(storage)
        repo.begin(record("old", 1_000).copy(lightChanges = listOf(
            LightChange(1_000, HistoryLight.GREEN, emptyList()), LightChange(5_000, HistoryLight.RED, listOf("PAYMENT_PRESSURE")))))
        repo.begin(record("done", 2_000).copy(endedAt = 3_000, finalized = true))
        repo.begin(record("live", 9_000))
        assertEquals(1, repo.closeInterrupted(exceptId = "live"))
        val old = repo.get("old")!!
        assertTrue(old.finalized)
        assertEquals(5_000L, old.endedAt)
        assertEquals(3_000L, repo.get("done")!!.endedAt)
        assertFalse(repo.get("live")!!.finalized)
    }

    @Test fun beginAppendsNewestFirstAndPersists() {
        val repo = CallHistoryRepository(storage)
        repo.begin(record("a", 1_000))
        repo.begin(record("b", 2_000))
        assertEquals(listOf("b", "a"), repo.records.value.map { it.id })
        assertEquals(listOf("b", "a"), CallHistoryRepository(storage).records.value.map { it.id })
    }

    @Test fun beginWithAnExistingIdKeepsTheOriginal() {
        val repo = CallHistoryRepository(storage)
        repo.begin(record("a", 1_000))
        repo.begin(record("a", 5_000))
        assertEquals(1_000, repo.records.value.single().startedAt)
    }

    @Test fun updateTransformsOneRecordAndIgnoresUnknownIds() {
        val repo = CallHistoryRepository(storage)
        repo.begin(record("a", 1_000))
        assertTrue(repo.update("a") { it.copy(endedAt = 9_000, finalized = true) })
        assertFalse(repo.update("zzz") { it.copy(endedAt = 1) })
        val stored = CallHistoryRepository(storage).records.value.single()
        assertEquals(9_000L, stored.endedAt)
        assertTrue(stored.finalized)
    }

    @Test fun unchangedUpdateDoesNotWrite() {
        val repo = CallHistoryRepository(storage)
        repo.begin(record("a", 1_000))
        val writes = storage.writes
        repo.update("a") { it }
        assertEquals(writes, storage.writes)
    }

    @Test fun keepsOnlyTheNewestRecords() {
        val repo = CallHistoryRepository(storage, maxRecords = 3)
        (1..5).forEach { repo.begin(record("c$it", it * 1_000L)) }
        assertEquals(listOf("c5", "c4", "c3"), repo.records.value.map { it.id })
    }

    @Test fun deleteRemovesOneRecord() {
        val repo = CallHistoryRepository(storage)
        repo.begin(record("a", 1_000)); repo.begin(record("b", 2_000))
        repo.delete("a")
        assertEquals(listOf("b"), CallHistoryRepository(storage).records.value.map { it.id })
    }

    @Test fun fullRecordSurvivesARoundTrip() {
        val full = record("mel-1-7", 1_000).copy(
            endedAt = 61_000,
            callerNumber = null,
            direction = null,
            lightChanges = listOf(LightChange(1_000, HistoryLight.GREEN, emptyList()),
                LightChange(30_000, HistoryLight.RED, listOf("REMOTE_ACCESS_PRESSURE", "CREDENTIAL_HARVEST"))),
            alerts = listOf(AlertAttempt("Rosa", "51911111111", HistoryLight.RED, 31_000, AlertOutcome.SENT, null),
                AlertAttempt("Juan \"J\"", "51922222222", HistoryLight.RED, 32_000, AlertOutcome.FAILED, "sin red")),
            alertSkipped = "Falta la API key",
            transcriptFile = "Llamada_1_7_abcd.txt",
            coverageIncomplete = true, finalized = true, imported = false)
        CallHistoryRepository(storage).begin(full)
        assertEquals(full, CallHistoryRepository(storage).records.value.single())
    }

    @Test fun corruptOrMissingStorageReadsAsEmptyAndBadEntriesAreSkipped() {
        assertTrue(CallHistoryRepository(MemoryStorage("not json")).records.value.isEmpty())
        val throwing = object : HistoryStorage {
            override fun read(): String? = throw IllegalStateException("key lost")
            override fun write(text: String) = Unit
        }
        assertTrue(CallHistoryRepository(throwing).records.value.isEmpty())
        val mixed = MemoryStorage("""{"version":1,"calls":[{"id":"ok","startedAt":5},{"broken":true}]}""")
        val only = CallHistoryRepository(mixed).records.value.single()
        assertEquals("ok", only.id)
        assertEquals(HistoryLight.UNKNOWN, only.finalLight)
        assertNull(only.callerNumber)
    }

    @Test fun importsTranscriptFilesWithoutARecord() {
        val repo = CallHistoryRepository(storage)
        repo.begin(record("mel-1-7", 1_000, boot = 1, session = 7))
        val imported = repo.importTranscripts(listOf(
            TranscriptFileInfo("Llamada_1_7_aaaa.txt", 2_000, "Whisper base/es; incompleta=false; final=true"),
            TranscriptFileInfo("Llamada_2_3_bbbb.txt", 50_000, "Whisper base/es; incompleta=true; final=true"),
            TranscriptFileInfo("Llamada_2_3_bbbb.txt.part", 50_000, ""),
            TranscriptFileInfo("notas.txt", 60_000, ""),
        ))
        assertEquals(1, imported)
        val record = repo.records.value.first()
        assertEquals("file-Llamada_2_3_bbbb.txt", record.id)
        assertEquals(2L, record.boot); assertEquals(3L, record.session)
        assertEquals(50_000, record.startedAt)
        assertEquals(HistoryLight.UNKNOWN, record.finalLight)
        assertTrue(record.imported); assertTrue(record.finalized); assertTrue(record.coverageIncomplete)
        assertEquals("Llamada_2_3_bbbb.txt", record.transcriptFile)
        // Idempotent.
        assertEquals(0, repo.importTranscripts(listOf(TranscriptFileInfo("Llamada_2_3_bbbb.txt", 50_000, ""))))
    }

    @Test fun importRespectsTheBoundAndPrefersNewestFiles() {
        val repo = CallHistoryRepository(storage, maxRecords = 2)
        repo.importTranscripts((1..5).map { TranscriptFileInfo("Llamada_9_${it}_x.txt", it * 1_000L, "") })
        assertEquals(listOf(5L, 4L), repo.records.value.map { it.session })
    }

    @Test fun derivedLightsUseTheWorstLevelAndWhenItWasFirstReached() {
        val r = record("a", 0).copy(lightChanges = listOf(LightChange(0, HistoryLight.GREEN, emptyList()),
            LightChange(10, HistoryLight.RED, listOf("PAYMENT_PRESSURE")),
            LightChange(20, HistoryLight.RED, listOf("PAYMENT_PRESSURE", "CREDENTIAL_HARVEST")),
            LightChange(30, HistoryLight.YELLOW, listOf("CREDENTIAL_HARVEST"))))
        assertEquals(HistoryLight.YELLOW, r.finalLight)
        assertEquals(HistoryLight.RED, r.maxLight)
        assertEquals(10L, r.maxLightAt)
        assertEquals(listOf("PAYMENT_PRESSURE", "CREDENTIAL_HARVEST"), r.patterns)
    }
}

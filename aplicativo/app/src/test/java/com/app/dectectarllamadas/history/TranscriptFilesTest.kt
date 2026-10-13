package com.app.dectectarllamadas.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TranscriptFilesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun parsesBootAndSessionFromTheFileName() {
        assertEquals(12L to 345L, TranscriptFiles.parseName("Llamada_12_345_ab12cd34.txt"))
        assertNull(TranscriptFiles.parseName("Llamada_12_345_ab12cd34.txt.part"))
        assertNull(TranscriptFiles.parseName("ASR_metrics_x.jsonl"))
        assertNull(TranscriptFiles.parseName("Llamada_x_1_a.txt"))
    }

    @Test fun splitsMetadataLineFromBody() {
        val parsed = TranscriptFiles.parseContent(
            "Whisper base/es; mel externo; beam=5; incompleta=true; final=true; provisional=false\nHola.\nSu clave.")
        assertTrue(parsed.incomplete)
        assertEquals("Hola.\nSu clave.", parsed.body)
        val plain = TranscriptFiles.parseContent("Hola sin metadatos")
        assertFalse(plain.incomplete)
        assertEquals("Hola sin metadatos", plain.body)
    }

    @Test fun sentencesDropMarkersAndSplitAtSentenceEnds() {
        val body = "Buenas tardes. Le llamo del banco?\n[PROVISIONAL 3000 ms; recalculable]\n  necesito su clave  \n[Incompleta: gap]\n"
        assertEquals(listOf("Buenas tardes.", "Le llamo del banco?", "necesito su clave"), TranscriptFiles.sentences(body))
        assertTrue(TranscriptFiles.hasGaps(body))
        assertFalse(TranscriptFiles.hasGaps("Hola."))
    }

    @Test fun findsTheNewestFileForASessionAndListsOnlyTranscripts() {
        val dir = folder.newFolder("transcripts")
        val old = dir.resolve("Llamada_1_2_aaaa.txt").apply { writeText("x"); setLastModified(1_000_000) }
        val new = dir.resolve("Llamada_1_2_bbbb.txt").apply { writeText("Whisper ; incompleta=false\nhola"); setLastModified(2_000_000) }
        dir.resolve("Llamada_1_2_cccc.txt.part").writeText("x")
        dir.resolve("Llamada_1_3_dddd.txt").writeText("y")
        assertEquals(new.name, TranscriptFiles.find(dir, 1, 2)?.name)
        assertNull(TranscriptFiles.find(dir, 9, 9))
        val infos = TranscriptFiles.list(dir).sortedBy { it.name }
        assertEquals(listOf(old.name, new.name, "Llamada_1_3_dddd.txt"), infos.map { it.name })
        assertEquals("Whisper ; incompleta=false", infos[1].firstLine)
        assertTrue(TranscriptFiles.list(folder.root.resolve("missing")).isEmpty())
    }

    @Test fun deleteRemovesEveryFileOfTheSession() {
        val dir = folder.newFolder("transcripts")
        dir.resolve("Llamada_1_2_aaaa.txt").writeText("x")
        dir.resolve("Llamada_1_2_bbbb.txt").writeText("x")
        dir.resolve("Llamada_1_3_cccc.txt").writeText("x")
        TranscriptFiles.deleteSession(dir, 1, 2, null)
        assertEquals(listOf("Llamada_1_3_cccc.txt"), dir.list()!!.toList())
        TranscriptFiles.deleteSession(dir, null, null, "Llamada_1_3_cccc.txt")
        assertTrue(dir.list()!!.isEmpty())
    }
}

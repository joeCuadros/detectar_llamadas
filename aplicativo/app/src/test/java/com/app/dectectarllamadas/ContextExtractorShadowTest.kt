package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ContextExtractorShadowTest {
    private val session=MelSession(1,1)
    private fun revision(text: String, provisional: Boolean=false)=ContextEvent.Revision(session,1,0,100,text,provisional,"test",0,0)
    private fun snapshot(text: String)=ContextSnapshot(session,1,listOf(revision(text)))
    private fun waitFor(test: ()->Boolean) { val limit=System.nanoTime()+3_000_000_000;while(!test() && System.nanoTime()<limit) Thread.sleep(5);assertTrue(test()) }

    @Test fun staleOwnersAndLateSequencesRejected() {
        val a=Any();val b=Any()
        ContextExtractorPublishedState.claim(a);assertTrue(ContextExtractorPublishedState.reserve(a,1))
        assertTrue(ContextExtractorPublishedState.reserve(a,2))
        assertFalse(ContextExtractorPublishedState.publish(a,ExtractorPublication(1)))
        ContextExtractorPublishedState.claim(b)
        assertFalse(ContextExtractorPublishedState.publish(a,ExtractorPublication(2)))
        assertTrue(ContextExtractorPublishedState.reserve(b,1));assertTrue(ContextExtractorPublishedState.publish(b,ExtractorPublication(1)))
        ContextExtractorPublishedState.close(b,2,0)
    }

    @Test fun slowShadowDoesNotBlockBaseline() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val shadow=ContextExtractorShadowWorker(evaluate={ entered.countDown();release.await(3,TimeUnit.SECONDS);ScopedSnapshotEvaluator().evaluate(it) })
        val worker=ContextWorker(shadowWorker=shadow)
        try {
            worker.submit(ContextEvent.Started(session,1));assertTrue(entered.await(2,TimeUnit.SECONDS))
            worker.submit(revision("Envíame tu contraseña por este chat para validar tu acceso."))
            waitFor { worker.snapshot.revisions.size==1 }
            assertEquals("Envíame tu contraseña por este chat para validar tu acceso.",worker.snapshot.revisions[0].rawText)
        } finally { release.countDown();worker.close();assertTrue(worker.awaitClosed(3000));shadow.awaitClosed(3000) }
    }

    @Test fun failureDoesNotAlterBaselineAssessment() {
        val shadow=ContextExtractorShadowWorker(evaluate={ throw IllegalStateException("private-sentinel") })
        val worker=ContextWorker(shadowWorker=shadow)
        try {
            worker.submit(ContextEvent.Started(session,1));worker.submit(revision("No me envíes tu contraseña."))
            waitFor { worker.snapshot.revisions.size==1 && shadow.errors>0 }
            assertEquals(ContextRuleClassifier().evaluate(worker.snapshot),ContextPublishedState.assessment)
            assertEquals(ScopedDecisionState.INSUFFICIENT,ContextExtractorPublishedState.value.evaluation.state)
        } finally { worker.close();worker.awaitClosed(3000);shadow.awaitClosed(3000) }
    }

    @Test fun queueOverflowAbstainsAndCloseIsNonblocking() {
        val shadow=ContextExtractorShadowWorker(capacity=1,startImmediately=false)
        assertTrue(shadow.offer(snapshot("Dime tu código postal.")))
        assertFalse(shadow.offer(snapshot("Envíame tu contraseña.")))
        assertEquals(ScopedDecisionState.INSUFFICIENT,ContextExtractorPublishedState.value.evaluation.state)
        val begin=System.nanoTime();shadow.close();assertTrue(System.nanoTime()-begin<100_000_000)
        shadow.start();assertTrue(shadow.awaitClosed(3000))
        assertEquals(ScopedDecisionState.INSUFFICIENT,ContextExtractorPublishedState.value.evaluation.state)
    }

    @Test fun provisionalReplacementRecomputesInsteadOfAccumulating() {
        val shadow=ContextExtractorShadowWorker();val worker=ContextWorker(shadowWorker=shadow)
        try {
            worker.submit(ContextEvent.Started(session,1));worker.submit(revision("Envíame tu contraseña por este chat para validar tu acceso.",true))
            waitFor { ContextExtractorPublishedState.value.evaluation.decisions.any { it.fact.modality==ClauseModality.CURRENT_REQUEST } }
            val seq=ContextExtractorPublishedState.value.sequence
            worker.submit(revision("No me envíes tu contraseña."))
            waitFor { ContextExtractorPublishedState.value.sequence>seq && ContextExtractorPublishedState.value.evaluation.decisions.isNotEmpty() }
            assertFalse(ContextExtractorPublishedState.value.evaluation.decisions.any { it.fact.modality==ClauseModality.CURRENT_REQUEST })
        } finally { worker.close();worker.awaitClosed(3000);shadow.awaitClosed(3000) }
    }

    @Test fun oversizedSnapshotsDoNotProducePrecaution() {
        val shadow=ContextExtractorShadowWorker(startImmediately=false)
        assertFalse(shadow.offer(snapshot("a".repeat(16001))))
        assertEquals(ScopedDecisionState.INSUFFICIENT,ContextExtractorPublishedState.value.evaluation.state)
        shadow.close();shadow.start();shadow.awaitClosed(3000)
    }

    @Test fun oldGenerationCannotReplaceCurrentSnapshot() {
        val shadow=ContextExtractorShadowWorker(startImmediately=false)
        assertTrue(shadow.offer(snapshot("Dime tu código postal.")))
        assertFalse(shadow.offer(snapshot("Envíame tu contraseña.").copy(generation=0)))
        shadow.close();shadow.start();shadow.awaitClosed(3000)
    }

    @Test fun journalSerializesOnlyWhitelist() {
        val secret="PRIVATE_SENTINEL_credential_reason_scope_purpose"
        val fact=ExtractedClauseFact(ClauseKind.ACTION,ClauseModality.CURRENT_REQUEST,Utf16Span(0,5),secret,
            declaredIdentity=secret,declaredPurpose=secret)
        val record=ContextExtractorJournalRecord(1,1,1,2,1,ScopedDecisionState.INSUFFICIENT,true,false,false,true,0,0,
            listOf(ScopedDecision(ScopedDecisionState.INSUFFICIENT,fact,listOf(ScopedSupport(0,100,false,Utf16Span(0,5))),secret)))
        val encoded=ContextExtractorJournal.serialize(record)
        assertFalse(encoded.contains(secret));assertTrue(encoded.contains("char_start_utf16"));assertTrue(encoded.contains("audio_source_start"))
    }

    @Test fun journalPreservesFilesAndReportsQuotaFailure() {
        val dir=kotlin.io.path.createTempDirectory("extractor-quota").toFile()
        try {
            val old=File(dir,"CONTEXT_EXTRACTOR_prior.jsonl");old.writeText("preserved")
            val journal=ContextExtractorJournal(dir,maxFiles=1);journal.close();assertTrue(journal.awaitClosed(3000))
            assertEquals("preserved",old.readText());assertEquals(1L,journal.errors)
        } finally { dir.deleteRecursively() }
    }

    @Test fun journalIoFailureIsNonfatal() {
        val dir=kotlin.io.path.createTempDirectory("extractor-io").toFile()
        try {
            val journal=ContextExtractorJournal(dir,writerFactory={ throw java.io.IOException("secret") })
            journal.close();assertTrue(journal.awaitClosed(3000));assertEquals(1L,journal.errors)
        } finally { dir.deleteRecursively() }
    }

    @Test fun inflightCloseCannotResurrectPublishedResult() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val shadow=ContextExtractorShadowWorker(evaluate={ entered.countDown();release.await(3,TimeUnit.SECONDS);ScopedSnapshotEvaluator().evaluate(it) })
        shadow.offer(snapshot("Envíame tu contraseña."));assertTrue(entered.await(2,TimeUnit.SECONDS))
        val begin=System.nanoTime();shadow.close();assertTrue(System.nanoTime()-begin<100_000_000)
        release.countDown();assertTrue(shadow.awaitClosed(3000))
        assertEquals(ScopedDecisionState.INSUFFICIENT,ContextExtractorPublishedState.value.evaluation.state)
        assertTrue(ContextExtractorPublishedState.value.summary.contains("detenido"))
    }

    @Test fun journalFlushesMetadataAndTerminalStatus() {
        val dir=kotlin.io.path.createTempDirectory("extractor-flush").toFile()
        try {
            val journal=ContextExtractorJournal(dir)
            assertTrue(journal.offer(ContextExtractorJournalRecord(1,1,1,2,1,ScopedDecisionState.INSUFFICIENT,
                true,false,false,true,0,0,emptyList())))
            journal.close();assertTrue(journal.awaitClosed(3000))
            val lines=dir.listFiles()!!.single().readLines()
            assertEquals(2,lines.size);assertTrue(lines[0].contains("stateflow_publication_not_rendered"))
            assertTrue(lines[1].contains("JOURNAL_CLOSED"));assertEquals(0L,journal.errors)
        } finally { dir.deleteRecursively() }
    }
}

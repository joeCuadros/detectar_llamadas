package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ContextDecisionWriterTest {
    private val session=MelSession(71,72)
    private fun directory()=Files.createTempDirectory("context-metadata-test").toFile()
    private fun waitFor(f:()->Boolean) {
        val deadline=System.nanoTime()+3_000_000_000
        while(!f() && System.nanoTime()<deadline) Thread.sleep(5)
        assertTrue(f())
    }
    private fun event(raw:String,p:Boolean)=ContextEvent.Revision(session,1,0,80000,raw,p,"synthetic",1,2)
    private fun record()=ContextDecisionRecord(ContextDecisionEvent.REVISION,10,20,5,3,71,72,1,0,80000,true,
        ContextRevisionOperation.FINAL,ContextRisk.INSUFFICIENT,ContextSufficiency.PARTIAL,false,false,false,
        listOf(ContextFactType.SENSITIVE_MENTION),listOf(ContextFactType.ACTION_UNRESOLVED),emptyList(),false,true,0)
    @Test fun workerJournalRecordsRevisionRetractionWithoutRawSecretsOrReasons() {
        val dir=directory(); val journal=ContextDecisionWriter(dir); val worker=ContextWorker(decisionWriter=journal)
        try {
            worker.submit(ContextEvent.Started(session,1))
            worker.submit(event("Es urgente. Dígame su contraseña SENTINEL_PRIVATE_4321.",true))
            worker.submit(event("No solicito dinero ni contraseñas.",false))
            worker.submit(ContextEvent.Ended(session,1,false)); worker.submit(ContextEvent.Drained(session,1))
            waitFor { worker.snapshot.resultsComplete }
        } finally { worker.close(); assertTrue(worker.awaitClosed(3000)); assertTrue(journal.awaitClosed(3000)) }
        val text=dir.listFiles()!!.single().readText()
        assertFalse(text.contains("SENTINEL_PRIVATE")); assertFalse(text.contains("contraseña"))
        assertTrue(text.contains("REPLACE_PROVISIONAL")); assertTrue(text.contains("NO_INDICATIONS"))
        assertTrue(text.contains("\"classifier_ns\":")); assertTrue(text.contains("JOURNAL_CLOSED"))
        assertTrue(text.contains("stateflow_publication_not_rendered"))
        assertTrue(text.contains("\"publication_accepted\":true"))
    }
    @Test fun oldOwnerComputationIsJournaledAsRejectedNotAsPublished() {
        val dir=directory(); val journal=ContextDecisionWriter(dir)
        val old=ContextWorker(startImmediately=false,decisionWriter=journal)
        val current=ContextWorker()
        try {
            old.submit(ContextEvent.Started(session,1)); old.submit(event("Dígame su contraseña.",false))
            old.submit(ContextEvent.Ended(session,1,false)); old.submit(ContextEvent.Drained(session,1)); old.start()
            waitFor { old.snapshot.resultsComplete }
            assertEquals(ContextRisk.INSUFFICIENT,ContextPublishedState.assessment.risk)
        } finally {
            old.close(); assertTrue(old.awaitClosed(3000)); assertTrue(journal.awaitClosed(3000))
            current.close(); assertTrue(current.awaitClosed(3000))
        }
        val text=dir.listFiles()!!.single().readText()
        assertTrue(text.contains("\"publication_accepted\":false"))
        assertFalse(text.contains("\"publication_accepted\":true"))
    }
    @Test fun byteQuotaDropsRecordsButPersistsTerminalCounts() {
        val dir=directory(); val writer=ContextDecisionWriter(dir,capacity=128,maxBytes=1024)
        repeat(200) { writer.offer(record()) }
        writer.close(); assertTrue(writer.awaitClosed(3000))
        val file=dir.listFiles()!!.single()
        assertTrue(file.length()<=1024); assertTrue(writer.drops>0)
        assertTrue(file.readText().contains("\"drops\":${writer.drops}"))
    }
    @Test fun diskFailureIsNonfatalToContextEvaluation() {
        val writer=ContextDecisionWriter(directory(),writerFactory={ throw java.io.IOException("PRIVATE_ERROR") })
        val worker=ContextWorker(decisionWriter=writer)
        try {
            worker.submit(ContextEvent.Started(session,1)); worker.submit(event("Hoy compré pan.",false))
            worker.submit(ContextEvent.Ended(session,1,false)); worker.submit(ContextEvent.Drained(session,1))
            waitFor { worker.snapshot.resultsComplete }
            waitFor { writer.errors>0 }
            // Ledger snapshot becomes visible before assessAndRecord publishes it.
            // Disk failure is independent; it is not a publication barrier.
            val expected=ContextRuleClassifier().evaluate(worker.snapshot)
            waitFor { ContextPublishedState.assessment==expected }
            assertEquals(ContextRisk.NO_INDICATIONS,ContextPublishedState.assessment.risk)
            assertTrue(worker.decisionJournalErrors>0)
        } finally { worker.close(); assertTrue(worker.awaitClosed(3000)); assertTrue(writer.awaitClosed(3000)) }
    }
    @Test fun fileQuotaPreservesEarlierJournal() {
        val dir=directory(); val earlier=File(dir,"CONTEXT_DECISIONS_prior.jsonl"); earlier.writeText("preserve")
        val writer=ContextDecisionWriter(dir,maxFiles=1)
        writer.close(); assertTrue(writer.awaitClosed(3000))
        assertEquals(1,writer.errors); assertEquals("preserve",earlier.readText())
        assertEquals(1,dir.listFiles()!!.size)
    }
    @Test fun offerAndCloseDoNotWaitForBlockedDiskThread() {
        val gate=CountDownLatch(1); val entered=CountDownLatch(1); val dir=directory()
        val writer=ContextDecisionWriter(dir,capacity=1,writerFactory={ f ->
            entered.countDown(); check(gate.await(3,TimeUnit.SECONDS)); f.bufferedWriter()
        })
        assertTrue(entered.await(3,TimeUnit.SECONDS))
        assertTrue(writer.offer(record())); assertFalse(writer.offer(record()))
        writer.close(); assertFalse(writer.offer(record()))
        gate.countDown(); assertTrue(writer.awaitClosed(3000)); assertEquals(2,writer.drops)
    }
}

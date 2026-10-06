package com.app.dectectarllamadas.context

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.app.dectectarllamadas.asr.MelSession
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Idle, synthetic context only: excludes HFP, ASR, audio, UI and live-alert latency. */
@RunWith(AndroidJUnit4::class)
class ContextProgressionSmokeTest {
    @Test fun unresolvedActionAndPrivateJournalDoNotInventRequest() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        val directory=File(app.cacheDir,"context-journal-smoke-${UUID.randomUUID()}")
        val journal=ContextDecisionWriter(directory)
        val worker=ContextWorker(decisionWriter=journal); val session=MelSession(777,888)
        fun revision(t:String,p:Boolean)=ContextEvent.Revision(session,1,0,80000,t,p,"synthetic",1,2)
        fun waitFor(check:()->Boolean) {
            val end=System.nanoTime()+3_000_000_000
            while(!check() && System.nanoTime()<end) Thread.sleep(5)
            assertTrue(check())
        }
        try {
            worker.submit(ContextEvent.Started(session,1))
            worker.submit(revision("Soy del banco. Es urgente. Hablamos de su contraseña PRIVATE_SENTINEL_9876.",true))
            waitFor { ContextPublishedState.assessment.candidates.any { it.type==ContextFactType.ACTION_UNRESOLVED } }
            val a=ContextPublishedState.assessment
            assertEquals(ContextRisk.INSUFFICIENT,a.risk)
            assertFalse(a.observedFacts.any { it.type==ContextFactType.CREDENTIAL_REQUEST })
            worker.submit(revision("No solicito dinero ni contraseñas.",false))
            worker.submit(ContextEvent.Ended(session,1,false)); worker.submit(ContextEvent.Drained(session,1))
            waitFor { ContextPublishedState.assessment.risk==ContextRisk.NO_INDICATIONS }
        } finally {
            worker.close(); assertTrue(worker.awaitClosed(3000)); assertTrue(journal.awaitClosed(3000))
        }
        val text=directory.listFiles()!!.single().readText()
        assertTrue(text.contains("ACTION_UNRESOLVED")); assertTrue(text.contains("REPLACE_PROVISIONAL"))
        assertTrue(text.contains("JOURNAL_CLOSED")); assertTrue(text.contains("stateflow_publication_not_rendered"))
        assertFalse(text.contains("PRIVATE_SENTINEL")); assertFalse(text.contains("contraseña"))
        assertEquals(0L,journal.errors)
    }
    @Test fun uncertainImperativeWarnsConservativelyAndRetracts() {
        val session=MelSession(111,222); val classifier=ContextRuleClassifier(); val ledger=ContextLedger()
        fun revision(t: String,p: Boolean)=ContextEvent.Revision(session,1,0,80000,t,p,"synthetic",1,2)
        ledger.accept(ContextEvent.Started(session,1))
        val literal="Soy del banco. Es urgente. Lígame su clave bancaria."
        ledger.accept(revision(literal,true))
        val a=classifier.evaluate(ledger.snapshot)
        assertEquals(ContextRisk.INDICATIONS,a.risk)
        assertEquals(literal,a.candidates.single().rawText)
        assertFalse(a.observedFacts.any { it.type==ContextFactType.CREDENTIAL_REQUEST })
        ledger.accept(revision("No solicito dinero ni contraseñas.",false))
        ledger.accept(ContextEvent.Ended(session,1,false)); ledger.accept(ContextEvent.Drained(session,1))
        assertEquals(ContextRisk.NO_INDICATIONS,classifier.evaluate(ledger.snapshot).risk)
        assertTrue(classifier.evaluate(ledger.snapshot).candidates.isEmpty())
    }
    @Test fun syntheticIncrementalRetractionCandidateGapAndIdleTiming() {
        val session=MelSession(321,654)
        val classifier=ContextRuleClassifier()
        val ledger=ContextLedger()
        fun revision(text: String, i: Int=0, provisional: Boolean=false) = ContextEvent.Revision(
            session,1,i*80000L,(i+1)*80000L,text,provisional,"synthetic",1,2)
        ledger.accept(ContextEvent.Started(session,1))
        ledger.accept(revision("Soy del banco."))
        assertEquals(ContextRisk.INSUFFICIENT,classifier.evaluate(ledger.snapshot).risk)
        assertEquals(1,classifier.evaluate(ledger.snapshot).observedFacts.size)
        ledger.accept(revision("Es urgente.",1))
        ledger.accept(revision("Dígame su contraseña.",2,true))
        assertEquals(ContextRisk.INDICATIONS,classifier.evaluate(ledger.snapshot).risk)
        ledger.accept(revision("No necesito que me envíes tu contraseña.",2))
        ledger.accept(ContextEvent.Ended(session,1,false)); ledger.accept(ContextEvent.Drained(session,1))
        assertEquals(ContextRisk.NO_INDICATIONS,classifier.evaluate(ledger.snapshot).risk)
        val candidate=ContextSnapshot(session,1,revisions=listOf(
            revision("Soy del banco. Es urgente. Dígame la contra señas.")),ended=true,resultsComplete=true)
        assertEquals(ContextRisk.INSUFFICIENT,classifier.evaluate(candidate).risk)
        assertEquals(1,classifier.evaluate(candidate).candidates.size)
        assertFalse(classifier.evaluate(candidate).observedFacts.any { it.type==ContextFactType.CREDENTIAL_REQUEST })
        val connected=ContextSnapshot(session,1,revisions=listOf(
            revision("Soy del banco. Es urgente."),revision("Dígame su contraseña.",1)),ended=true,resultsComplete=true)
        assertEquals(ContextRisk.ELEVATED,classifier.evaluate(connected).risk)
        val gap=connected.copy(incomplete=true,unknownRanges=listOf(
            ContextEvent.Unknown(session,1,"synthetic gap",offset=80000,endOffset=80000)))
        assertEquals(ContextRisk.INDICATIONS,classifier.evaluate(gap).risk)
        assertEquals(ContextSufficiency.INCOMPLETE,classifier.evaluate(gap).sufficiency)
        repeat(30) { classifier.evaluate(connected) }
        val durations=LongArray(200) {
            val start=System.nanoTime(); val result=classifier.evaluate(connected)
            assertEquals(ContextRisk.ELEVATED,result.risk)
            System.nanoTime()-start
        }.sorted()
        Log.i("ContextProgressionProbe","scope=idle_synthetic_context_only revisions=2 warmup=30 count=200 p50_ns=${durations[99]} p95_ns=${durations[189]}")
    }
}

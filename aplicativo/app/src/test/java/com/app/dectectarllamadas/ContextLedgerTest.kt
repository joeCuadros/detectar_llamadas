package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import org.junit.Assert.*
import org.junit.Test

class ContextLedgerTest {
    private val session=MelSession(1,2)
    private fun revision(end: Long,text: String="raw",provisional: Boolean=true,offset: Long=0,generation: Long=1) =
        ContextEvent.Revision(session,generation,offset,end,text,provisional,"fixture",10,20)
    private fun ledger(maxRevisions: Int=64,maxTextChars: Int=16000) = ContextLedger(maxRevisions,maxTextChars).apply {
        accept(ContextEvent.Started(session,1))
    }
    @Test fun growingRevisionsAreOneObservationAndRawTextIsUnchanged() {
        val l=ledger(); l.accept(revision(80000,"first")); l.accept(revision(160000,"second"));
        l.accept(revision(240000,"  contra señal  ",false))
        assertEquals(1,l.snapshot.revisions.size); assertEquals("  contra señal  ",l.snapshot.revisions.single().rawText)
        assertFalse(l.snapshot.pendingProvisional)
    }
    @Test fun finalMayShrinkAndNextWindowIsDisjoint() {
        val l=ledger(); l.accept(revision(240000)); l.accept(revision(160000,"final",false))
        l.accept(revision(240000,"tail",false,160000))
        assertEquals(listOf("final","tail"),l.snapshot.revisions.map { it.rawText })
        assertFalse(l.snapshot.incomplete)
    }
    @Test fun overlapRejectedRatherThanDoubleCounted() {
        val l=ledger(); l.accept(revision(160000,"final",false)); l.accept(revision(240000,offset=80000))
        assertEquals(1,l.snapshot.revisions.size); assertTrue(l.snapshot.incomplete)
    }
    @Test fun endBeforeNativeFinalDoesNotCompleteResults() {
        val l=ledger(); l.accept(revision(80000)); l.accept(ContextEvent.Ended(session,1,false))
        assertTrue(l.snapshot.ended); assertFalse(l.snapshot.resultsComplete)
        l.accept(revision(160000,"final",false)); assertFalse(l.snapshot.resultsComplete)
        l.accept(ContextEvent.Drained(session,1)); assertTrue(l.snapshot.resultsComplete)
    }
    @Test fun staleGenerationAndSessionNeverContaminateNewCall() {
        val l=ledger(); l.accept(ContextEvent.Started(MelSession(1,3),2)); l.accept(revision(80000))
        l.accept(ContextEvent.Ended(session,1,false)); assertTrue(l.snapshot.revisions.isEmpty()); assertFalse(l.snapshot.ended)
        l.accept(ContextEvent.Started(session,1)); assertEquals(MelSession(1,3),l.snapshot.session)
    }
    @Test fun discontinuityDropsProvisionalAndAcceptsNewGeneration() {
        val l=ledger(); l.accept(revision(80000)); l.accept(ContextEvent.Unknown(session,2,"gap",true))
        l.accept(revision(160000,generation=1)); assertTrue(l.snapshot.revisions.isEmpty())
        l.accept(revision(240000,"after",false,160000,2)); assertEquals("after",l.snapshot.revisions.single().rawText)
        assertTrue(l.snapshot.incomplete)
    }
    @Test fun sessionResetClearsPreviousEvidenceAndUnknown() {
        val l=ledger(); l.accept(revision(80000)); l.unknown("gap"); l.accept(ContextEvent.Started(MelSession(2,1),2))
        assertTrue(l.snapshot.revisions.isEmpty()); assertFalse(l.snapshot.incomplete)
    }
    @Test fun boundedTextAndHistoryAreExplicitlyIncomplete() {
        val l=ledger(1,4); l.accept(revision(80,"123456",false)); assertEquals("1234",l.snapshot.revisions.single().rawText)
        l.accept(revision(160,"xx",false,80)); assertEquals(1,l.snapshot.revisions.size)
        assertTrue(l.snapshot.unknownReasons.contains("context_history_truncated")); assertTrue(l.snapshot.incomplete)
    }
    @Test fun closeRejectsFurtherEventsAndDoesNotPretendDrained() {
        val l=ledger(); l.close(); l.accept(revision(80)); assertTrue(l.snapshot.closed)
        assertTrue(l.snapshot.incomplete); assertTrue(l.snapshot.revisions.isEmpty())
    }
    @Test fun boundedWorkerClosesWithoutStrandingThread() {
        val worker=ContextWorker(1,4)
        worker.submit(ContextEvent.Started(session,1))
        repeat(10000) { worker.submit(revision(80,"long text")) }
        worker.close(); assertTrue(worker.awaitClosed(2000)); assertFalse(worker.submit(revision(80)))
        assertTrue(worker.snapshot.closed)
    }
    @Test fun queueOverflowIsExplicitEvenIfAnEndMarkerWasDropped() {
        val worker=ContextWorker(1,4,startImmediately=false)
        assertTrue(worker.submit(ContextEvent.Started(session,1)))
        assertFalse(worker.submit(ContextEvent.Ended(session,1,false)))
        worker.start()
        val deadline=System.nanoTime()+2_000_000_000L
        while(!worker.snapshot.incomplete && System.nanoTime()<deadline) Thread.sleep(1)
        assertTrue(worker.snapshot.incomplete)
        assertTrue(worker.snapshot.unknownReasons.contains("context_queue_overflow"))
        assertFalse(worker.snapshot.ended); assertFalse(worker.snapshot.resultsComplete)
        worker.close(); assertTrue(worker.awaitClosed(2000))
    }
    @Test fun emptyTextIsUnknownAndSkippedRangesKeepProvenance() {
        val l=ledger(); l.accept(revision(80,"",false))
        l.accept(ContextEvent.Unknown(session,1,"quiet_window",offset=80,endOffset=160))
        assertTrue(l.snapshot.incomplete)
        assertEquals(80L,l.snapshot.unknownRanges.single().offset)
    }
}

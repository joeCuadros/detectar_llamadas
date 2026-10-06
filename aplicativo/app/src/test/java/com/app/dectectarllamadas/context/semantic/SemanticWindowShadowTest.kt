package com.app.dectectarllamadas.context.semantic

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextSnapshot
import com.app.dectectarllamadas.context.ContextWorker
import com.app.dectectarllamadas.context.ContextLedger
import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SemanticWindowShadowTest {
    private val session=MelSession(11,4)
    private val model=SemanticModelIdentity("test-fixture-no-backend","v8")
    private fun snapshot(text:String="😀 original",ns:Long=1)=ContextSnapshot(session,1,listOf(
        ContextEvent.Revision(session,1,0,100,text,true,"fixture",ns,ns)))
    private fun input()=SemanticInputBuilder().build(snapshot())
    private fun result(input:SemanticInput)=SemanticModelResult(SemanticStatus.AVAILABLE,model=model,
        windowHypothesis=SemanticWindowHypothesis(CompactSemanticCategory.RISKY_CURRENT,SemanticWindowBinding.bind(input)!!.requestKey))
    @Test fun windowHypothesisIsNotSelectedEvidenceOrRoles() {
        val i=input(); val r=SemanticResultValidator.validate(i,result(i))
        assertEquals(SemanticStatus.AVAILABLE,r.status); assertNotNull(r.windowHypothesis)
        assertTrue(r.findings.isEmpty()); assertEquals("😀 original",SemanticWindowBinding.bind(i)!!.text)
        for(status in SemanticStatus.entries.filter{it!=SemanticStatus.AVAILABLE}) {
            val non=SemanticResultValidator.validate(i,r.copy(status=status))
            assertNull(non.windowHypothesis); assertTrue(non.findings.isEmpty())
        }
    }
    @Test fun forgedStaleIncompleteOrDisconnectedWindowsAbstain() {
        val i=input(); val good=result(i)
        val changed=SemanticInputBuilder().build(snapshot("corrected",2))
        for(active in listOf(changed,i.copy(incomplete=true),i.copy(truncated=true),i.copy(closed=true),
            i.copy(session=MelSession(11,5)),i.copy(generation=2)))
            assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(active,good).status)
        val gap=i.copy(components=i.components+SemanticComponent(listOf(SemanticSegment("b",200,300,"tail",true,3))))
        assertNull(SemanticWindowBinding.bind(gap))
        val fabricated=good.copy(findings=listOf(SemanticFinding(SemanticIntent.REQUEST,SemanticModality.CURRENT,
            SemanticRisk.STRONG_CONCERN,emptyList())))
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(i,fabricated).status)
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(i,good.copy(
            windowHypothesis=good.windowHypothesis!!.copy(category=CompactSemanticCategory.INSUFFICIENT))).status)
    }
    @Test fun correctionImmediatelyWithdrawsCoarseRiskWhileNewInferenceBlocked() {
        val blocked=CountDownLatch(1); val entered=CountDownLatch(1); val first=CountDownLatch(1)
        val publications=Collections.synchronizedList(mutableListOf<SemanticPublication>())
        val coordinator=SemanticInferenceCoordinator(SemanticScorer { i ->
            if(i.components.single().segments.single().text=="corrected") { entered.countDown(); blocked.await(3,TimeUnit.SECONDS) }
            result(i)
        },{p -> publications.add(p); if(p.result.status==SemanticStatus.AVAILABLE) first.countDown()})
        try {
            coordinator.submit(snapshot()); assertTrue(first.await(2,TimeUnit.SECONDS))
            assertNotNull(coordinator.publication!!.result.windowHypothesis)
            coordinator.submit(snapshot("corrected",2)); assertTrue(entered.await(2,TimeUnit.SECONDS))
            assertEquals(SemanticStatus.PENDING,publications.last().result.status)
            assertNull(publications.last().result.windowHypothesis); assertTrue(publications.last().result.findings.isEmpty())
            assertFalse(coordinator.isCurrent(input()))
            coordinator.close(); assertEquals(SemanticStatus.CLOSED,publications.last().result.status)
            assertNull(publications.last().result.windowHypothesis)
        } finally { blocked.countDown(); coordinator.close() }
    }
    @Test fun ledgerObserverFailureNeverChangesBaselineOrLosesOriginalRevision() {
        val seen=CountDownLatch(1)
        val worker=ContextWorker(onSnapshot={s -> if(s.revisions.isNotEmpty()) seen.countDown(); throw IllegalStateException("observer")})
        try {
            worker.submit(ContextEvent.Started(session,1))
            worker.submit(snapshot().revisions.single())
            assertTrue(seen.await(2,TimeUnit.SECONDS))
            assertEquals("😀 original",worker.snapshot.revisions.single().rawText)
            assertFalse(worker.snapshot.closed)
        } finally { worker.close(); assertTrue(worker.awaitClosed(2000)) }
    }
    @Test fun knownWindowSurvivesGlobalCaptureIncompleteFlag() {
        val i=SemanticInputBuilder().build(snapshot().copy(incomplete=true))
        assertEquals(1,i.components.size)
        assertNotNull("global incomplete must not erase a known current contiguous window",SemanticWindowBinding.bind(i))
    }
    @Test fun boundedUnknownOutsideCurrentWindowDoesNotBlindLaterKnownText() {
        val ledger=ContextLedger(); ledger.accept(ContextEvent.Started(session,1))
        ledger.accept(ContextEvent.Unknown(session,1,"initial_partial",true,0,100))
        ledger.accept(snapshot("current known text",2).revisions.single().copy(offset=100,endOffset=200))
        val i=SemanticInputBuilder().build(ledger.snapshot)
        assertTrue(i.incomplete); assertEquals(1,i.components.size)
        assertEquals("current known text",i.components.single().segments.single().text)
        assertNotNull("known current interval outside earlier gap must remain inspectable",SemanticWindowBinding.bind(i))
    }
    @Test fun coverageFlagsAreOriginMetadataNotSafetyAndInvalidateOldRisk() {
        val complete=input()
        val partial=complete.copy(incomplete=true,truncated=true)
        val binding=SemanticWindowBinding.bind(partial)!!
        assertNotEquals(SemanticWindowBinding.bind(complete)!!.requestKey,binding.requestKey)
        val metadata=SemanticWindowHypothesis(CompactSemanticCategory.RISKY_CURRENT,binding.requestKey,true,true)
        val observed=SemanticResultValidator.validate(partial,SemanticModelResult(SemanticStatus.AVAILABLE,
            model=model,windowHypothesis=metadata))
        assertEquals(SemanticStatus.AVAILABLE,observed.status); assertTrue(observed.findings.isEmpty())
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(partial,result(complete)).status)
        assertNull(SemanticResultValidator.validate(partial,observed.copy(status=SemanticStatus.PENDING)).windowHypothesis)
    }
    @Test fun independentOriginalFragmentsNeverManufactureAJoinedWord() {
        val a=SemanticSegment("a",0,100,"tus",false,1)
        val b=SemanticSegment("b",100,200,"contraseñas",false,2)
        val i=input().copy(components=listOf(SemanticComponent(listOf(a,b))))
        val bound=SemanticWindowBinding.bind(i)!!
        assertNull("multiple ASR strings are not one source String",bound.text)
        assertEquals(listOf("tus","contraseñas"),bound.fragments.map{it.text})
        assertEquals(listOf(0L,100L),bound.fragments.map{it.start})
        assertEquals(listOf(100L,200L),bound.fragments.map{it.end})
    }
    @Test fun canonicalCompletePayloadRetainsWhitespaceUnicodeAndJsonEscaping() {
        val original=" 😀 tus\ncontraseñas\t</texto>\"\\"
        assertEquals("ORIGINAL_CALL_TEXT={\"text\": \" 😀 tus\\ncontraseñas\\t</texto>\\\"\\\\\"}",
            com.app.semanticbridge.LocalWindowModel.canonicalOriginalUser(original))
        try {
            com.app.semanticbridge.LocalWindowModel.canonicalOriginalUser("\uD83D")
            fail("invalid original surrogate must abstain rather than repair")
        } catch(_:IllegalArgumentException) { }
    }
}

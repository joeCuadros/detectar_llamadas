package com.app.dectectarllamadas.context.semantic

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextSnapshot
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.Collections

class SemanticContextTest {
    private val session = MelSession(1,1)
    private val testModel = SemanticModelIdentity("test-only-scorer", "fixture-v1")
    private fun modelResult(vararg findings: SemanticFinding) =
        SemanticModelResult(SemanticStatus.AVAILABLE,findings.toList(),testModel)
    private fun revision(text: String, start: Long = 0, end: Long = 100, provisional: Boolean = false,
        ns: Long = 1) = ContextEvent.Revision(session,1,start,end,text,provisional,"test",ns,ns)
    private fun snapshot(vararg r: ContextEvent.Revision) = ContextSnapshot(session,1,r.toList())
    private fun quote(s: SemanticSegment, text: String = s.text): SemanticEvidence {
        val start=s.text.indexOf(text); return SemanticEvidence(s.id,start,start+text.length,text)
    }
    private fun result(input: SemanticInput) = modelResult(
        SemanticFinding(SemanticIntent.REQUEST,SemanticModality.CURRENT,SemanticRisk.INDICATION,
            listOf(quote(input.components.first().segments.first()))))

    @Test fun gapsAndUnknownIntervalsDoNotJoin() {
        val builder=SemanticInputBuilder()
        val input=builder.build(snapshot(revision("A"),revision("B",200,300)))
        assertEquals(2,input.components.size)
        val gap=ContextEvent.Unknown(session,1,"lost",true,100,200)
        assertEquals(2,builder.build(snapshot(revision("A"),revision("B",200,300))
            .copy(unknownRanges=listOf(gap))).components.size)
        assertTrue(builder.build(snapshot(revision("A")).copy(unknownRanges=listOf(
            ContextEvent.Unknown(session,1,"unknown")))).components.isEmpty())
    }
    @Test fun boundsAreExplicitAndWholeSegmentOnly() {
        val i=SemanticInputBuilder(3,2).build(snapshot(revision("abc"),revision("def",100,200)))
        assertTrue(i.truncated); assertEquals("def",i.components.single().segments.single().text)
        assertTrue(SemanticInputBuilder().build(snapshot(revision("abc").copy(textTruncated=true))).incomplete)
    }
    @Test fun fingerprintChangesOnCorrectionAndLifecycle() {
        val b=SemanticInputBuilder(); val s=snapshot(revision("A",provisional=true))
        assertNotEquals(b.build(s).fingerprint,b.build(snapshot(revision("B",ns=2))).fingerprint)
        assertNotEquals(b.build(s).fingerprint,b.build(s.copy(closed=true)).fingerprint)
        assertEquals(b.build(s).fingerprint,b.build(s).fingerprint)
    }
    @Test fun literalUtf16EvidenceAndUnknownIdentityAreEnforced() {
        val input=SemanticInputBuilder().build(snapshot(revision("😀 dame código")))
        val seg=input.components.single().segments.single()
        val good=SemanticFinding(SemanticIntent.REQUEST,SemanticModality.CURRENT,SemanticRisk.INDICATION,
            listOf(quote(seg,"código")))
        assertEquals(SemanticStatus.AVAILABLE,SemanticResultValidator.validate(input,
            modelResult(good)).status)
        val invalid=listOf(good.copy(evidence=listOf(SemanticEvidence(seg.id,0,1,"\uD83D"))),
            good.copy(requester=SemanticRoleClaim(SemanticRole.CALLER)),
            good.copy(evidence=listOf(quote(seg,"código").copy(quote="contraseña"))),
            good.copy(modality=SemanticModality.ADVICE))
        invalid.forEach { assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(input,
            modelResult(it)).status) }
    }
    @Test fun evidenceCannotCrossDisconnectedComponents() {
        val input=SemanticInputBuilder().build(snapshot(revision("A"),revision("B",200,300)))
        val f=SemanticFinding(SemanticIntent.REQUEST,SemanticModality.CURRENT,SemanticRisk.STRONG_CONCERN,
            input.components.flatMap { it.segments }.map { quote(it) })
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(input,
            modelResult(f)).status)
    }
    @Test fun actualRunningJobCoalescesLatestAndPublishesOnlyCorrection() {
        val entered=CountDownLatch(1); val release=CountDownLatch(1); val published=CountDownLatch(1)
        val scored=Collections.synchronizedList(mutableListOf<String>())
        val output=Collections.synchronizedList(mutableListOf<SemanticPublication>())
        val coordinator=SemanticInferenceCoordinator(SemanticScorer { input ->
            val text=input.components.single().segments.single().text; scored.add(text)
            if(text=="old") { entered.countDown(); assertTrue(release.await(5,TimeUnit.SECONDS)) }
            result(input)
        },{ output.add(it); if(it.result.status==SemanticStatus.AVAILABLE) published.countDown() })
        try {
            coordinator.submit(snapshot(revision("old",provisional=true)))
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            coordinator.submit(snapshot(revision("middle",ns=2)))
            coordinator.submit(snapshot(revision("corrected",ns=3)))
            release.countDown(); assertTrue(published.await(5,TimeUnit.SECONDS))
            assertEquals(listOf("old","corrected"),scored.toList())
            val available=output.filter { it.result.status==SemanticStatus.AVAILABLE }
            assertEquals(1,available.size); assertEquals("corrected",available.single().input.components.single().segments.single().text)
            assertFalse(available.single().input.incomplete)
            assertEquals(3,output.count { it.result.status==SemanticStatus.PENDING })
            assertTrue(output.filter { it.result.status==SemanticStatus.PENDING }.all {
                it.result.findings.isEmpty() && it.result.model==null })
        } finally { release.countDown(); coordinator.close() }
    }
    @Test fun newCallAndClosedInvalidateBlockedOldModel() {
        val entered=CountDownLatch(1); val release=CountDownLatch(1); val out=mutableListOf<SemanticPublication>()
        val c=SemanticInferenceCoordinator(SemanticScorer { i -> entered.countDown(); release.await(); result(i) },{ out.add(it) })
        try {
            c.submit(snapshot(revision("old"))); assertTrue(entered.await(5,TimeUnit.SECONDS))
            val fresh=ContextSnapshot(MelSession(1,2),2,closed=true)
            assertTrue(c.submit(fresh)); assertFalse(c.submit(snapshot(revision("old"))))
            assertFalse(c.submit(fresh.copy(closed=false)))
            release.countDown(); c.close()
            assertTrue(out.none { it.result.status==SemanticStatus.AVAILABLE })
            assertEquals(SemanticStatus.PENDING,out.first().result.status)
            assertEquals(SemanticStatus.CLOSED,out.last().result.status)
        } finally { release.countDown(); c.close() }
    }
    @Test fun unavailableErrorAndCorrectionRetractWithoutSafeFallback() {
        val done=CountDownLatch(3); val out=Collections.synchronizedList(mutableListOf<SemanticPublication>())
        val step=CountDownLatch(1)
        val c=SemanticInferenceCoordinator(SemanticScorer { i ->
            when(i.components.single().segments.single().text) {
                "error" -> error("model failed")
                "unavailable" -> SemanticModelResult(SemanticStatus.UNAVAILABLE)
                else -> result(i)
            }
        },{ if(it.result.status !in setOf(SemanticStatus.PENDING,SemanticStatus.CLOSED)) {
            out.add(it); done.countDown(); step.countDown() } })
        try {
            c.submit(snapshot(revision("first"))); assertTrue(step.await(5,TimeUnit.SECONDS))
            assertTrue(c.publication!!.result.findings.isNotEmpty())
            c.submit(snapshot(revision("unavailable",ns=2)))
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5)
            while(out.size < 2 && System.nanoTime()<deadline) Thread.yield()
            assertEquals(2,out.size)
            c.submit(snapshot(revision("error",ns=3))); assertTrue(done.await(5,TimeUnit.SECONDS))
            assertEquals(SemanticStatus.UNAVAILABLE,out[1].result.status); assertTrue(out[1].result.findings.isEmpty())
            assertEquals(SemanticStatus.ERROR,out[2].result.status); assertTrue(c.publication!!.result.findings.isEmpty())
        } finally { c.close() }
    }
    @Test fun acceptedConcernInvalidatesImmediatelyWhileCorrectionIsBlocked() {
        val first=CountDownLatch(1); val correcting=CountDownLatch(1); val release=CountDownLatch(1)
        val final=CountDownLatch(1)
        val observed=Collections.synchronizedList(mutableListOf<SemanticPublication>())
        val c=SemanticInferenceCoordinator(SemanticScorer { input ->
            if(input.components.single().segments.single().text=="advice") {
                correcting.countDown(); assertTrue(release.await(5,TimeUnit.SECONDS))
                modelResult(SemanticFinding(
                    SemanticIntent.INFORMATION,SemanticModality.ADVICE,SemanticRisk.NO_SUPPORTED_CONCERN,
                    listOf(quote(input.components.single().segments.single()))))
            } else result(input)
        }, { observed.add(it)
            if(it.result.status==SemanticStatus.AVAILABLE) {
                if(it.result.findings.first().modality==SemanticModality.ADVICE) final.countDown() else first.countDown()
            }
        })
        try {
            c.submit(snapshot(revision("request",provisional=true)))
            assertTrue(first.await(5,TimeUnit.SECONDS)); assertNotNull(c.publication)
            c.submit(snapshot(revision("advice",ns=2)))
            assertEquals(SemanticStatus.PENDING,c.publication!!.result.status)
            assertTrue(correcting.await(5,TimeUnit.SECONDS))
            assertEquals(SemanticStatus.PENDING,observed.last().result.status)
            assertTrue(observed.last().result.findings.isEmpty()); assertNull(observed.last().result.model)
            assertEquals("advice",observed.last().input.components.single().segments.single().text)
            release.countDown(); assertTrue(final.await(5,TimeUnit.SECONDS))
            assertEquals(SemanticRisk.NO_SUPPORTED_CONCERN,c.publication!!.result.findings.single().risk)
        } finally { release.countDown(); c.close() }
    }
    @Test fun shutdownPreventsBlockedScorerPublishing() {
        val entered=CountDownLatch(1); val release=CountDownLatch(1); val returned=CountDownLatch(1)
        val count=java.util.concurrent.atomic.AtomicInteger()
        val c=SemanticInferenceCoordinator(SemanticScorer { input ->
            entered.countDown()
            try { release.await() } catch (_: InterruptedException) { /* Simulate native model returning late. */ }
            returned.countDown(); result(input)
        },{ if(it.result.status==SemanticStatus.AVAILABLE) count.incrementAndGet() })
        c.submit(snapshot(revision("request"))); assertTrue(entered.await(5,TimeUnit.SECONDS))
        c.close(); release.countDown(); assertTrue(returned.await(5,TimeUnit.SECONDS))
        assertFalse(c.hasPending); assertNull(c.publication); assertEquals(0,count.get())
        assertFalse(c.submit(snapshot(revision("later",ns=2))))
    }
    @Test fun availableWithoutModelIdentityIsInvalid() {
        val input=SemanticInputBuilder().build(snapshot(revision("request")))
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(input,
            result(input).copy(model=null)).status)
    }
}

package com.app.dectectarllamadas.context.semantic

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextSnapshot
import com.app.semanticbridge.LocalWindowModel
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.LinkedBlockingQueue

/** Fixtures test scheduling/source authority, not semantic accuracy or native cancellation. */
class SemanticHistoricalWindowTest {
    private val session=MelSession(1,1)
    private fun snapshot(count:Int)=ContextSnapshot(session,1,(0 until count).map {
        ContextEvent.Revision(session,1,it*100L,(it+1)*100L,"original $it 😀",false,"fixture",it+1L,it+1L) })
    private fun input(count:Int)=SemanticInputBuilder().build(snapshot(count))
    @Test fun appendPreservesEveryOriginalUtf16SegmentNotMergedText() {
        assertTrue(SemanticSourceCompatibility.survives(input(1),input(3)))
        assertEquals("original 0 😀",input(1).components.single().segments.single().text)
    }
    @Test fun correctionAndProvisionalChangeInvalidate() {
        val source=input(1); val segment=source.components.single().segments.single()
        for(revised in listOf(segment.copy(text="revised"),segment.copy(revisionNs=99),
            segment.copy(provisional=true),segment.copy(end=101),segment.copy(id="foreign"))) {
            assertFalse(SemanticSourceCompatibility.survives(source,
                source.copy(components=listOf(SemanticComponent(listOf(revised))))))
        }
    }
    @Test fun retractionAndSourceEvictionInvalidate() {
        val before=input(2)
        assertFalse(SemanticSourceCompatibility.survives(before,input(1)))
        assertFalse(SemanticSourceCompatibility.survives(before,before.copy(
            components=listOf(SemanticComponent(before.components.single().segments.drop(1))))))
    }
    @Test fun gapsAndCoverageChangesInvalidate() {
        val source=input(1); val latest=input(2)
        assertFalse(SemanticSourceCompatibility.survives(source,latest.copy(incomplete=true)))
        assertFalse(SemanticSourceCompatibility.survives(source,latest.copy(truncated=true)))
        assertFalse(SemanticSourceCompatibility.survives(source,latest.copy(
            components=latest.components.single().segments.map{SemanticComponent(listOf(it))})))
    }
    @Test fun closedAndCrossCallGenerationInvalidate() {
        val source=input(1)
        assertFalse(SemanticSourceCompatibility.survives(source,input(2).copy(closed=true)))
        assertFalse(SemanticSourceCompatibility.survives(source,input(2).copy(session=MelSession(1,2))))
        assertFalse(SemanticSourceCompatibility.survives(source,input(2).copy(generation=2)))
    }
    private fun available(input:SemanticInput)=SemanticModelResult(SemanticStatus.AVAILABLE,
        model=SemanticModelIdentity("fixture-not-installed","1"),windowHypothesis=SemanticWindowHypothesis(
            CompactSemanticCategory.RISKY_CURRENT,SemanticWindowBinding.bind(input)!!.requestKey))
    @Test fun historyBoundObserverFailureAndImmediateCorrectionWithdrawal() {
        val records=LinkedBlockingQueue<SemanticHistoryEvent>(); val observed=java.util.Collections.synchronizedList(mutableListOf<SemanticHistoryEvent>())
        val coordinator=SemanticInferenceCoordinator(SemanticScorer{available(it)}, {}, maxHistory=2,
            onHistory={observed.add(it);records.put(it); if(it.action==SemanticHistoryAction.RECORDED) throw IllegalStateException("observer")})
        try {
            for(count in 1..3) {
                coordinator.submit(snapshot(count))
                var event:SemanticHistoryEvent
                do {event=records.poll(2,TimeUnit.SECONDS) ?: error("missing event")} while(event.action!=SemanticHistoryAction.RECORDED)
            }
            assertEquals(listOf(2,3),coordinator.historical.map{it.input.components.single().segments.size})
            val fixed=snapshot(3).copy(revisions=snapshot(3).revisions.mapIndexed{index,r->
                if(index==0) r.copy(rawText="corrected",acceptedNs=99) else r})
            coordinator.submit(fixed)
            // Withdrawal occurs during submit, before any replacement inference is needed.
            assertTrue(coordinator.historical.none{it.input.fingerprint==input(2).fingerprint || it.input.fingerprint==input(3).fingerprint})
            assertTrue(observed.any{it.action==SemanticHistoryAction.EVICTED})
            coordinator.close(); assertTrue(coordinator.historical.isEmpty())
        } finally {coordinator.close()}
    }
    @Test fun nonAvailableNeverBecomesHistoricalRisk() {
        val completed=CountDownLatch(1)
        val coordinator=SemanticInferenceCoordinator(SemanticScorer{SemanticModelResult(SemanticStatus.ERROR,
            windowHypothesis=available(it).windowHypothesis)}, {if(it.result.status==SemanticStatus.ERROR)completed.countDown()})
        try {coordinator.submit(snapshot(1)); assertTrue(completed.await(2,TimeUnit.SECONDS));
            assertTrue(coordinator.historical.isEmpty()); assertNull(coordinator.publication!!.result.windowHypothesis)
        } finally {coordinator.close()}
    }
    @Test fun sameFingerprintDoesNotDuplicateHistoryAndReentrantCloseCannotRepublish() {
        val recorded=CountDownLatch(1)
        lateinit var coordinator:SemanticInferenceCoordinator
        coordinator=SemanticInferenceCoordinator(SemanticScorer{available(it)}, {},onHistory={
            if(it.action==SemanticHistoryAction.RECORDED) {coordinator.close();recorded.countDown()}
        })
        try {coordinator.submit(snapshot(1));assertTrue(recorded.await(2,TimeUnit.SECONDS))
            assertTrue(coordinator.historical.isEmpty());assertNull(coordinator.publication)
            assertFalse(coordinator.submit(snapshot(1)))
        } finally {coordinator.close()}
        val secondRecorded=CountDownLatch(1)
        val second=SemanticInferenceCoordinator(SemanticScorer{available(it)}, {},onHistory={
            if(it.action==SemanticHistoryAction.RECORDED)secondRecorded.countDown()})
        try {second.submit(snapshot(1));assertTrue(secondRecorded.await(2,TimeUnit.SECONDS))
            assertFalse(second.submit(snapshot(1)));assertEquals(1,second.historical.size)
        } finally {second.close()}
    }
    @Test fun reentrantInvalidationSubmissionKeepsNewerAuthority() {
        val recorded=CountDownLatch(1); val successor=CountDownLatch(1)
        lateinit var coordinator:SemanticInferenceCoordinator
        val newer=snapshot(3).copy(generation=2,revisions=snapshot(3).revisions.map{it.copy(generation=2)})
        coordinator=SemanticInferenceCoordinator(SemanticScorer{available(it)}, {
            if(it.input.generation==2L)successor.countDown()
        },onHistory={
            if(it.action==SemanticHistoryAction.RECORDED)recorded.countDown()
            if(it.action==SemanticHistoryAction.INVALIDATED)coordinator.submit(newer)
        })
        try {coordinator.submit(snapshot(1));assertTrue(recorded.await(2,TimeUnit.SECONDS))
            val corrected=snapshot(1).copy(revisions=snapshot(1).revisions.map{it.copy(rawText="corrected",acceptedNs=99)})
            coordinator.submit(corrected);assertTrue(successor.await(2,TimeUnit.SECONDS))
            assertEquals(2L,coordinator.publication!!.input.generation)
        } finally {coordinator.close()}
    }
    @Test fun realScorerFakeTransportKeepsAppendCompletionHistoricalOnlyAndClosesOnOwner() {
        val started=CountDownLatch(1); val release=CountDownLatch(1); val recorded=CountDownLatch(1)
        val cleaned=CountDownLatch(1); val threads=mutableListOf<Long>()
        lateinit var coordinator:SemanticInferenceCoordinator
        val transport=object:SemanticLocalTransport {
            override fun prepare()=LocalWindowModel.Result()
            override fun infer(original:String,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result {
                threads.add(Thread.currentThread().id)
                assertTrue(before()); assertEquals("original 0 😀",original)
                started.countDown(); assertTrue(release.await(2,TimeUnit.SECONDS)); assertFalse(before()); assertTrue(after())
                return LocalWindowModel.Result().also{it.status="AVAILABLE";it.category="RISKY_CURRENT";
                    val profile=LocalWindowModel.EvaluationProfile.V8
                    it.profileId=profile.id;it.promptSha=profile.promptSha;it.schemaSha=profile.schemaSha;it.envelopeKind=profile.envelopeKind}
            }
            override fun requestStop() {}
            override fun close() {threads.add(Thread.currentThread().id); cleaned.countDown()}
        }
        val scorer=LocalSemanticScorer(transport,{coordinator.isCurrent(it)},
            {coordinator.isSourceCompatible(it)}, {})
        val executor=java.util.concurrent.Executors.newSingleThreadExecutor()
        coordinator=SemanticInferenceCoordinator(scorer,{},executor=executor,shutdownExecutorOnClose=false,
            onHistory={if(it.action==SemanticHistoryAction.RECORDED)recorded.countDown()})
        try {
            coordinator.submit(snapshot(1)); assertTrue(started.await(2,TimeUnit.SECONDS))
            coordinator.submit(snapshot(2)); release.countDown(); assertTrue(recorded.await(2,TimeUnit.SECONDS))
            assertEquals(1,coordinator.historical.size)
            assertNotEquals(SemanticStatus.AVAILABLE,coordinator.publication!!.result.status)
            coordinator.close(); executor.execute{scorer.close()}; assertTrue(cleaned.await(2,TimeUnit.SECONDS))
            assertEquals(1,threads.toSet().size)
        } finally {coordinator.close();release.countDown();executor.shutdown();assertTrue(executor.awaitTermination(3,TimeUnit.SECONDS))}
    }
}


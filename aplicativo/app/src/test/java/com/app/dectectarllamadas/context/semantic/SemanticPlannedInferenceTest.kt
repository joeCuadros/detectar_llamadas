package com.app.dectectarllamadas.context.semantic

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextSnapshot
import com.app.semanticbridge.LocalWindowModel
import com.app.semanticbridge.LocalWindowModel.EvaluationProfile
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.LinkedBlockingQueue

/** Pipeline/source-scope fixtures only: no model accuracy, phone inference or installed backend claim. */
class SemanticPlannedInferenceTest {
    private val profile=EvaluationProfile.V12
    private fun input(n:Int=4)=SemanticInput(MelSession(1,1),1,"parent-$n",
        listOf(SemanticComponent((0 until n).map{SemanticSegment("s$it",it*100L,(it+1)*100L,
            if(it==0)"solicitud inicial 😀" else "fragmento $it",false,it+1L)})),false,false,false)
    private fun available()=LocalWindowModel.Result().also {it.status="AVAILABLE";it.category="RISKY_CURRENT";
        it.profileId=profile.id;it.promptSha=profile.promptSha;it.schemaSha=profile.schemaSha;it.envelopeKind=profile.envelopeKind}
    private fun overflow()=LocalWindowModel.Result().also {it.status="UNKNOWN";it.reason="context_overflow";
        it.inputFailure=LocalWindowModel.InputFailure.CONTEXT_OVERFLOW;it.profileId=profile.id;it.promptSha=profile.promptSha;
        it.schemaSha=profile.schemaSha;it.envelopeKind=profile.envelopeKind}
    private class Transport(val handler:(Array<String>,Boolean,()->Boolean,()->Boolean)->LocalWindowModel.Result):SemanticLocalTransport {
        val originals=mutableListOf<List<String>>()
        override fun prepare()=LocalWindowModel.Result()
        override fun infer(original:String,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result=error("flatten forbidden")
        override fun inferFragments(originals:Array<String>,incomplete:Boolean,truncated:Boolean,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result {
            this.originals.add(originals.toList());return handler(originals,truncated,before,after)
        }
        override fun requestStop(){}
        override fun close(){}
    }
    @Test fun onlyTypedInputOverflowRetriesOnceWithExactWholeSuffixAndExplicitOmissions() {
        var count=0;val t=Transport{_,_,before,after->assertTrue(before());assertTrue(after());if(count++==0)overflow() else available()}
        val parent=input();val result=LocalSemanticScorer(t,{true},{true},{},profile).score(parent)
        assertEquals(2,t.originals.size);assertEquals(parent.components.single().segments.map{it.text},t.originals[0])
        assertEquals(parent.components.single().segments.drop(2).map{it.text},t.originals[1])
        val plan=result.windowPlan!!;assertEquals(1,plan.attempt);assertEquals(2,plan.omissions.single().originals.size)
        assertTrue(plan.selectedBinding.input.truncated);assertFalse(plan.wholeCallConclusionAllowed)
        assertEquals(SemanticStatus.AVAILABLE,SemanticResultValidator.validate(parent,result,0).status)
        assertNotEquals(SemanticWindowBinding.bind(parent,profile)!!.requestKey,result.windowHypothesis!!.requestKey)
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(parent,result,99).status)
    }
    @Test fun noRetryOnReasonStringOnlyErrorsCancellationOutputCapOrInsufficient() {
        for(raw in listOf(LocalWindowModel.Result().also{it.reason="context_overflow"},LocalWindowModel.Result().also{it.status="UNKNOWN";it.reason="input_context_overflow";it.inputFailure=LocalWindowModel.InputFailure.NONE},
            LocalWindowModel.Result().also{it.status="ERROR"},LocalWindowModel.Result().also{it.status="CLOSED"},
            available().also{it.category="INSUFFICIENT"},LocalWindowModel.Result().also{it.reason="output_cap"})) {
            val t=Transport{_,_,_,_->raw};LocalSemanticScorer(t,{true},{true},{},profile).score(input());assertEquals(1,t.originals.size)
        }
    }
    @Test fun twoOverflowsNeverThirdAttemptAndSingleNewestIsUnknownNotOldContextFallback() {
        val t=Transport{_,_,_,_->overflow()};val result=LocalSemanticScorer(t,{true},{true},{},profile).score(input())
        assertEquals(2,t.originals.size);assertEquals("RETRY_EXHAUSTED",result.unknownReason);assertEquals(profile,result.evaluationProfile)
        val single=Transport{_,_,_,_->overflow()};val one=LocalSemanticScorer(single,{true},{true},{},profile).score(input(1))
        assertEquals(1,single.originals.size);assertEquals("NEWEST_FRAGMENT_OVERSIZE",one.unknownReason)
    }
    @Test fun authorityAdvanceOrShutdownBeforeRetryStopsSecondSend() {
        for(closed in listOf(false,true)) {
            var current=true;val t=Transport{_,_,_,_->current=false;overflow()}
            val result=LocalSemanticScorer(t,{current},{true},{},profile).score(input())
            assertEquals(1,t.originals.size);assertEquals(SemanticStatus.UNKNOWN,result.status)
            assertEquals("authority_changed",result.unknownReason)
        }
    }
    @Test fun newestComponentSelectedNeverJoinsAcrossGapAndUnicodeBoundariesRemainOriginal() {
        val parent=input(2).copy(components=listOf(SemanticComponent(listOf(input(2).components.single().segments[0])),
            SemanticComponent(listOf(SemanticSegment("new",300,400,"tus",false,3),SemanticSegment("new2",400,500,"contraseñas 😀",false,4)))),incomplete=true)
        val t=Transport{_,truncated,_,_->assertTrue(truncated);available()};val result=LocalSemanticScorer(t,{true},{true},{},profile).score(parent)
        assertEquals(listOf("tus","contraseñas 😀"),t.originals.single());assertEquals(1,result.windowPlan!!.omissions.size)
        assertEquals(SemanticWindowOmissionReason.COMPONENT_EXCLUDED,result.windowPlan!!.omissions.single().reason)
        assertEquals(SemanticStatus.AVAILABLE,SemanticResultValidator.validate(parent,result,0).status)
        assertTrue(result.findings.isEmpty());assertFalse(result.windowPlan!!.wholeCallConclusionAllowed)
    }
    @Test fun forgedPlanWrongProfileFlagsSourceAndOmissionsReject() {
        val parent=input();val plan=SemanticWindowPlanner.retry(SemanticWindowPlanner.first(parent,4,profile).plan!!,
            SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW,parent,4).plan!!
        val result=SemanticModelResult(SemanticStatus.AVAILABLE,model=SemanticModelIdentity("fixture","1"),
            windowHypothesis=SemanticWindowHypothesis(CompactSemanticCategory.RISKY_CURRENT,plan.selectedBinding.requestKey,false,true,profile),
            evaluationProfile=profile,windowPlan=plan)
        assertEquals(SemanticStatus.AVAILABLE,SemanticResultValidator.validate(parent,result,4).status)
        val forged=SemanticWindowPlan(4,parent,plan.selectedBinding,emptyList(),1)
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(parent,result.copy(windowPlan=forged),4).status)
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(parent.copy(incomplete=true),result,4).status)
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(parent,result.copy(evaluationProfile=EvaluationProfile.V8),4).status)
    }
    @Test fun selectedHistoryPresenceInvalidatesCorrectionsGapEvictionFlagsAndNewSession() {
        val parent=input();val plan=SemanticWindowPlanner.retry(SemanticWindowPlanner.first(parent,0,profile).plan!!,
            SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW,parent,0).plan!!
        assertTrue(SemanticWindowPlanner.selectedOriginalsStillPresent(plan,input(5)))
        val segments=input(5).components.single().segments
        for(changed in listOf(input(5).copy(components=listOf(SemanticComponent(segments.map{if(it.id=="s2")it.copy(text="correction")else it}))),
            input(5).copy(components=listOf(SemanticComponent(segments.drop(3)))),input(5).copy(incomplete=true),
            input(5).copy(closed=true),input(5).copy(session=MelSession(1,2)),
            input(5).copy(components=listOf(SemanticComponent(segments.take(3)),SemanticComponent(segments.drop(3).map{it.copy(start=it.start+1,end=it.end+1)})))) )
            assertFalse(SemanticWindowPlanner.selectedOriginalsStillPresent(plan,changed))
    }
    private fun snapshot(n:Int)=ContextSnapshot(MelSession(1,1),1,(0 until n).map{
        ContextEvent.Revision(MelSession(1,1),1,it*100L,(it+1)*100L,"original $it 😀",false,"fixture",it+1L,it+1L)})
    @Test fun realCoordinatorHandsSelectedSuffixCompletionToHistoryOnlyAfterAppend() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1);var calls=0
        val t=Transport{_,_,before,after->assertTrue(before());val i=calls++;when(i){0->overflow();1->{entered.countDown();assertTrue(release.await(3,TimeUnit.SECONDS));assertTrue(after());available()};else->LocalWindowModel.Result()}}
        lateinit var c:SemanticInferenceCoordinator
        val scorer=LocalSemanticScorer(t,{c.isCurrent(it)},{c.isSourceCompatible(it)},{},profile)
        val records=LinkedBlockingQueue<SemanticHistoryEvent>();c=SemanticInferenceCoordinator(scorer,{},onHistory={records.put(it)})
        try {c.submit(snapshot(4));assertTrue(entered.await(3,TimeUnit.SECONDS));c.submit(snapshot(5));release.countDown()
            val recorded=records.poll(3,TimeUnit.SECONDS)!!;assertEquals(SemanticHistoryAction.RECORDED,recorded.action)
            assertEquals(2,recorded.entry.result.windowPlan!!.selectedOriginals.size)
            assertNotEquals(SemanticStatus.AVAILABLE,c.publication!!.result.status)
            assertEquals(1,c.historical.size)
        } finally{release.countDown();c.close()}
    }
    @Test fun actualBlockedCorrectionAndClosedCoordinatorNeverPublishHistoricalRisk() {
        for(close in listOf(false,true)) {
            val entered=CountDownLatch(1);val release=CountDownLatch(1);val finished=CountDownLatch(1);var calls=0
            val t=Transport{_,_,before,after->val index=calls++;when(index){
                0->overflow()
                1->{assertTrue(before());entered.countDown();assertTrue(release.await(3,TimeUnit.SECONDS));
                    assertFalse(after());finished.countDown();available()}
                else->LocalWindowModel.Result()
            }}
            lateinit var coordinator:SemanticInferenceCoordinator
            val scorer=LocalSemanticScorer(t,{coordinator.isCurrent(it)},{coordinator.isSourceCompatible(it)},{},profile)
            val owner=java.util.concurrent.Executors.newSingleThreadExecutor()
            coordinator=SemanticInferenceCoordinator(scorer,{},executor=owner,shutdownExecutorOnClose=false)
            try {
                coordinator.submit(snapshot(4));assertTrue(entered.await(3,TimeUnit.SECONDS))
                if(close)coordinator.close() else {
                    val original=snapshot(4);coordinator.submit(original.copy(revisions=original.revisions.map{
                        if(it.offset==200L)it.copy(rawText="corrected text",acceptedNs=99)else it}))
                    assertEquals(SemanticStatus.PENDING,coordinator.publication!!.result.status)
                }
                release.countDown();assertTrue(finished.await(3,TimeUnit.SECONDS))
                owner.submit{}.get(3,TimeUnit.SECONDS) // owner completed late-result processing, not merely transport return
                assertTrue(coordinator.historical.isEmpty())
                assertNotEquals(SemanticStatus.AVAILABLE,coordinator.publication?.result?.status)
            } finally {release.countDown();coordinator.close();owner.shutdownNow()}
        }
    }
    @Test fun typedOverflowFromForeignProfileNeverRetries() {
        val t=Transport{_,_,_,_->overflow().also{it.promptSha="0".repeat(64)}}
        assertEquals(SemanticStatus.INVALID_RESULT,LocalSemanticScorer(t,{true},{true},{},profile).score(input()).status)
        assertEquals(1,t.originals.size)
    }
    @Test fun journalPlanMetadataHasOriginalHashesButNeverRawTextOrWholeCallSafety() {
        val plan=SemanticWindowPlanner.first(input(),3,profile).plan!!;val fields=plan.journalFields()
        assertFalse(fields.values.any{it.toString().contains("solicitud inicial")});assertEquals(false,fields["whole_call_conclusion_allowed"])
        assertEquals("parent-4",fields["parent_authority_fingerprint"]);assertEquals(plan.selectedBinding.requestKey,fields["selected_request_key"])
    }
}

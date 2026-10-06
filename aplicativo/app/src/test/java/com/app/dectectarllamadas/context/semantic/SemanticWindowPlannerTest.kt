package com.app.dectectarllamadas.context.semantic

import com.app.dectectarllamadas.asr.MelSession
import com.app.semanticbridge.LocalWindowModel.EvaluationProfile
import org.junit.Assert.*
import org.junit.Test

class SemanticWindowPlannerTest {
    private val profile = EvaluationProfile.V14
    private fun segment(i: Int, start: Long = i * 10L) =
        SemanticSegment("id$i",start,start+10,"original $i 😀",false,i.toLong())
    private fun input(n: Int = 5) = SemanticInput(MelSession(1,1),1,"source-fingerprint",
        listOf(SemanticComponent((0 until n).map { segment(it) })),false,false,false)
    private fun plan(source: SemanticInput = input()) = SemanticWindowPlanner.first(source,7,profile).plan!!
    @Test fun exactWholeOriginalsAndSelectedScope() {
        val source=input(); val p=plan(source)
        assertEquals(source.components.single().segments,p.selectedOriginals)
        assertSame(source.components.single().segments[0],p.selectedOriginals[0])
        assertEquals(0L,p.scopeStart); assertEquals(50L,p.scopeEnd)
        assertEquals(source.fingerprint,p.parentAuthorityFingerprint)
        assertFalse(p.wholeCallConclusionAllowed); assertTrue(p.omissions.isEmpty())
    }
    @Test fun latestComponentNeverJoinsGap() {
        val source=input(2).copy(components=listOf(input(2).components.single(),
            SemanticComponent(listOf(segment(8,80),segment(9,90)))))
        val p=plan(source)
        assertEquals(listOf("id8","id9"),p.selectedOriginals.map { it.id })
        assertEquals(SemanticWindowOmissionReason.COMPONENT_EXCLUDED,p.omissions.single().reason)
        assertEquals(source.components.first().segments,p.omissions.single().originals)
        assertTrue(p.selectedBinding.input.truncated); assertFalse(p.selectedBinding.input.incomplete)
    }
    @Test fun overflowRetriesOnceDropsOldestHalfNeverNewest() {
        val source=input(); val p=plan(source)
        val retry=SemanticWindowPlanner.retry(p,SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW,source,7).plan!!
        assertEquals(listOf("id3","id4"),retry.selectedOriginals.map { it.id })
        assertSame(p.selectedOriginals.last(),retry.selectedOriginals.last())
        assertEquals(1,retry.attempt); assertNotEquals(p.selectedBinding.requestKey,retry.selectedBinding.requestKey)
        assertEquals(p.selectedOriginals.take(3),retry.omissions.single().originals)
        assertEquals(SemanticWindowOmissionReason.MODEL_BUDGET_OMITTED,retry.omissions.single().reason)
        assertEquals(SemanticPlanUnknown.RETRY_EXHAUSTED,
            SemanticWindowPlanner.retry(retry,SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW,source,7).unknown)
    }
    @Test fun singleOverflowIsTypedUnknownNoOldWindowFallback() {
        val source=input(1); val p=plan(source)
        assertEquals(SemanticPlanUnknown.NEWEST_FRAGMENT_OVERSIZE,
            SemanticWindowPlanner.retry(p,SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW,source,7).unknown)
    }
    @Test fun nonInputFailuresNeverRetry() {
        val source=input(); val p=plan(source)
        SemanticWindowFailure.entries.filter { it != SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW }.forEach {
            assertEquals(SemanticPlanUnknown.NOT_RETRYABLE,SemanticWindowPlanner.retry(p,it,source,7).unknown)
        }
    }
    @Test fun authorityAppendSequenceChangeAndCorrectionAbortEvenWithSameFingerprint() {
        val source=input(); val p=plan(source)
        val revised=source.copy(components=listOf(SemanticComponent(source.components.single().segments.mapIndexed { i,s ->
            if(i==4) s.copy(text="corrected") else s })))
        for(current in listOf(input(6),revised,source.copy(incomplete=true),source.copy(closed=true))) {
            assertEquals(SemanticPlanUnknown.AUTHORITY_CHANGED,
                SemanticWindowPlanner.retry(p,SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW,current,7).unknown)
        }
        assertFalse(SemanticWindowPlanner.authorityIsCurrent(p,source,8))
        assertTrue(SemanticWindowPlanner.authorityIsCurrent(p,source,7))
    }
    @Test fun stableIdsDoNotHideChangedProvenanceOrSourceGaps() {
        val source=input(2); val p=plan(source); val originals=p.selectedOriginals
        for(changed in listOf(originals.last().copy(revisionNs=90),originals.last().copy(provisional=true),
            originals.last().copy(text="different"),originals.last().copy(start=11,end=21))) {
            val current=source.copy(components=listOf(SemanticComponent(listOf(originals.first(),changed))))
            assertFalse(SemanticWindowPlanner.selectedOriginalsStillPresent(p,current))
        }
        val gap=source.copy(components=originals.map { SemanticComponent(listOf(it)) })
        assertFalse(SemanticWindowPlanner.selectedOriginalsStillPresent(p,gap))
    }
    @Test fun historicalPresenceIsNotCurrentAuthorityOrWholeCallSafety() {
        val source=input(2); val p=plan(source); val appended=input(3)
        assertTrue(SemanticWindowPlanner.selectedOriginalsStillPresent(p,appended))
        assertFalse(SemanticWindowPlanner.authorityIsCurrent(p,appended,7))
        assertFalse(p.wholeCallConclusionAllowed)
        assertFalse(SemanticWindowPlanner.selectedOriginalsStillPresent(p,source.copy(incomplete=true)))
    }
    @Test fun callerListsCannotMutateFrozenPlan() {
        val mutable=mutableListOf(segment(0),segment(1))
        val components=mutableListOf(SemanticComponent(mutable))
        val source=input(2).copy(components=components); val p=plan(source)
        mutable.clear(); components.clear()
        assertEquals(2,p.selectedOriginals.size); assertEquals(2,p.parentAuthority.components.single().segments.size)
        assertEquals(listOf("id0","id1"),p.selectedOriginals.map { it.id })
    }
    @Test fun inheritedFlagsRemainAmbiguousNotInventedCaptureReasons() {
        val p=plan(input(2).copy(incomplete=true,truncated=true))
        assertTrue(p.selectedBinding.input.incomplete); assertTrue(p.selectedBinding.input.truncated)
        assertTrue(p.omissions.isEmpty()) // Parent flags do NOT identify known omitted originals.
    }
    @Test fun malformedOrderingAndDuplicateIdsFailClosed() {
        assertEquals(SemanticPlanUnknown.INVALID_SOURCE,SemanticWindowPlanner.first(input(),-1,profile).unknown)
        val source=input(2)
        val malformed=source.copy(components=listOf(SemanticComponent(listOf(segment(0),segment(0)))))
        assertEquals(SemanticPlanUnknown.INVALID_SOURCE,SemanticWindowPlanner.first(malformed,7,profile).unknown)
    }
    @Test fun selectedBindingChangesForSameIdsWithDifferentProvenance() {
        val source=input(2); val p=plan(source)
        val changed=source.copy(components=listOf(SemanticComponent(source.components.single().segments.map {
            it.copy(revisionNs=it.revisionNs+100)
        }))) // Deliberately same fingerprint and IDs: binding still hashes actual provenance.
        val revised=plan(changed)
        assertEquals(p.parentAuthorityFingerprint,revised.parentAuthorityFingerprint)
        assertNotEquals(p.selectedBinding.requestKey,revised.selectedBinding.requestKey)
        assertFalse(SemanticWindowPlanner.authorityIsCurrent(p,changed,7))
    }
    @Test fun blankReplayBodiesAreNotValidSemanticSources() {
        val source=input(1).copy(components=listOf(SemanticComponent(listOf(segment(0).copy(text=" ")))))
        assertEquals(SemanticPlanUnknown.INVALID_SOURCE,SemanticWindowPlanner.first(source,7,profile).unknown)
    }
}

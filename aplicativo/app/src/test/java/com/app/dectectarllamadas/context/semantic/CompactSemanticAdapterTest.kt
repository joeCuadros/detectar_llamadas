package com.app.dectectarllamadas.context.semantic

import com.app.dectectarllamadas.asr.MelSession
import org.junit.Assert.*
import org.junit.Test

class CompactSemanticAdapterTest {
    private val model=SemanticModelIdentity("declared-test-fixture-only","1")
    private fun segment(id:String="s", text:String="original", start:Long=0, end:Long=100) =
        SemanticSegment(id,start,end,text,true,12)
    private fun input(vararg components:SemanticComponent) =
        SemanticInput(MelSession(1,2),3,"fingerprint",components.toList(),false,false,false)
    private fun one(text:String="original")=input(SemanticComponent(listOf(segment(text=text))))
    private fun adapt(i:SemanticInput, ids:List<Int>, category:CompactSemanticCategory=CompactSemanticCategory.RISKY_CURRENT):CompactSemanticAssessment {
        val w=CompactSemanticAdapter.window(i)!!
        return CompactSemanticAdapter.adapt(w,i,w.requestKey,CompactSemanticOutput(category,ids),model)
    }
    @Test fun riskIsOnlyIndicationWithUnknownRolesAndWholeOriginalUtf16() {
        val text="😀 contraseña\r\nno corregida"
        val result=adapt(one(text),listOf(0))
        assertEquals(SemanticStatus.AVAILABLE,result.result.status)
        val support=result.supports.single()
        assertEquals(text,support.originalText); assertEquals(text.length,support.utf16End)
        assertEquals(0,support.utf16Start); assertEquals(CompactSupportGranularity.WHOLE_ORIGINAL_SEGMENT,support.granularity)
        assertTrue(support.provisional); assertEquals(12L,support.revisionNs)
        val f=result.result.findings.single()
        assertEquals(SemanticRisk.INDICATION,f.risk); assertEquals(SemanticIntent.UNKNOWN,f.intent)
        assertEquals(SemanticModality.CURRENT,f.modality)
        listOf(f.requester,f.actor,f.beneficiary).forEach { assertEquals(SemanticRole.UNKNOWN,it.role); assertTrue(it.evidence.isEmpty()) }
        assertEquals(SemanticPurpose.UNKNOWN,f.purpose.purpose)
        assertEquals(text,f.evidence.single().quote)
    }
    @Test fun malformedIdsAbstainWithoutAnyFindings() {
        for(ids in listOf(emptyList(),listOf(-1),listOf(1),listOf(0,0),List(9){0})) {
            val result=adapt(one(),ids)
            assertEquals(SemanticStatus.INVALID_RESULT,result.result.status)
            assertTrue(result.supports.isEmpty()); assertTrue(result.result.findings.isEmpty()); assertNull(result.category)
        }
        for(category in listOf(CompactSemanticCategory.ORDINARY,CompactSemanticCategory.PROTECTIVE_OR_REPORTED))
            assertEquals(SemanticStatus.INVALID_RESULT,adapt(one(),emptyList(),category).result.status)
        val many=input(SemanticComponent((0..8).map { segment("s$it","x",it*100L,(it+1)*100L) }))
        assertEquals(SemanticStatus.INVALID_RESULT,adapt(many,(0..8).toList()).result.status)
    }
    @Test fun oldResultsCannotCrossRevisionFingerprintCallGenerationOrLifecycle() {
        val i=one(); val w=CompactSemanticAdapter.window(i)!!
        val changedText=i.copy(components=listOf(SemanticComponent(listOf(segment(text="corrected")))))
        val changedRevision=i.copy(components=listOf(SemanticComponent(listOf(segment().copy(revisionNs=13)))))
        for(active in listOf(changedText,changedRevision,i.copy(fingerprint="new"),i.copy(generation=4),
            i.copy(session=MelSession(2,2)),i.copy(closed=true),i.copy(incomplete=true),i.copy(truncated=true))) {
            assertEquals(SemanticStatus.INVALID_RESULT,CompactSemanticAdapter.adapt(w,active,w.requestKey,
                CompactSemanticOutput(CompactSemanticCategory.RISKY_CURRENT,listOf(0)),model).result.status)
        }
        assertEquals(SemanticStatus.INVALID_RESULT,CompactSemanticAdapter.adapt(w,i,"foreign",
            CompactSemanticOutput(CompactSemanticCategory.RISKY_CURRENT,listOf(0)),model).result.status)
    }
    @Test fun zeroBasedAliasesPreserveDisconnectedComponentsAndNeverCombineTheirSupport() {
        val i=input(SemanticComponent(listOf(segment("a"))),SemanticComponent(listOf(segment("b","B",200,300))))
        val w=CompactSemanticAdapter.window(i)!!
        assertEquals(listOf(0,1),w.aliases.map{it.id}); assertEquals(listOf(0,1),w.aliases.map{it.component})
        assertEquals(SemanticStatus.INVALID_RESULT,adapt(i,listOf(0,1)).result.status)
        val separate=adapt(i,listOf(1)); assertEquals("B",separate.supports.single().originalText)
        assertEquals(200L,separate.supports.single().sourceStart)
        val fakeJoined=input(SemanticComponent(i.components.flatMap{it.segments}))
        assertNull(CompactSemanticAdapter.window(fakeJoined))
    }
    @Test fun ordinaryAndProtectiveDoNotClaimSafetyOrInferAdviceRoles() {
        for(category in listOf(CompactSemanticCategory.ORDINARY,CompactSemanticCategory.PROTECTIVE_OR_REPORTED)) {
            val result=adapt(one(),listOf(0),category)
            assertEquals(category,result.category); assertEquals(SemanticStatus.AVAILABLE,result.result.status)
            assertTrue(result.result.findings.isEmpty()); assertEquals("original",result.supports.single().originalText)
        }
        val unknown=adapt(one(),listOf(0),CompactSemanticCategory.INSUFFICIENT)
        assertEquals(SemanticStatus.UNKNOWN,unknown.result.status); assertTrue(unknown.result.findings.isEmpty())
    }
    @Test fun incompleteSessionSixOutputCanAbstainWithNoSupport() {
        val result=adapt(one("[Incompleta: inicio parcial]"),emptyList(),CompactSemanticCategory.INSUFFICIENT)
        assertEquals(SemanticStatus.UNKNOWN,result.result.status)
        assertEquals(CompactSemanticCategory.INSUFFICIENT,result.category)
        assertTrue(result.supports.isEmpty()); assertTrue(result.result.findings.isEmpty())
        val i=one(); val w=CompactSemanticAdapter.window(i)!!
        assertEquals(SemanticStatus.INVALID_RESULT,CompactSemanticAdapter.adapt(w,i,w.requestKey,
            CompactSemanticOutput(CompactSemanticCategory.INSUFFICIENT,emptyList()),model.copy(name="")).result.status)
    }
    @Test fun windowBoundsContinuityAndModelIdentityAreValidated() {
        assertNull(CompactSemanticAdapter.window(one().copy(session=null)))
        assertNull(CompactSemanticAdapter.window(one("x".repeat(12001))))
        assertNull(CompactSemanticAdapter.window(input(SemanticComponent(listOf(segment(),segment())))))
        val i=one(); val w=CompactSemanticAdapter.window(i)!!
        assertEquals(SemanticStatus.INVALID_RESULT,CompactSemanticAdapter.adapt(w,i,w.requestKey,
            CompactSemanticOutput(CompactSemanticCategory.INSUFFICIENT,listOf(0)),model.copy(name="")).result.status)
        assertEquals(w.requestKey,CompactSemanticAdapter.window(i)!!.requestKey)
    }
    @Test fun contiguousMultipleSupportsRetainOriginalSegmentsNotInventedJoining() {
        val i=input(SemanticComponent(listOf(segment("a","A"),segment("b","B",100,200))))
        val result=adapt(i,listOf(1,0))
        assertEquals(listOf("B","A"),result.supports.map{it.originalText})
        assertEquals(listOf("b","a"),result.result.findings.single().evidence.map{it.segmentId})
        assertEquals(SemanticStatus.AVAILABLE,result.result.status)
    }
    @Test fun changedAliasMappingCannotReuseAValidHostRequestKey() {
        val i=one(); val w=CompactSemanticAdapter.window(i)!!
        val forged=CompactSemanticWindow(w.input,listOf(w.aliases.single().copy(source=segment(text="invented"))),w.requestKey)
        assertEquals(SemanticStatus.INVALID_RESULT,CompactSemanticAdapter.adapt(forged,i,w.requestKey,
            CompactSemanticOutput(CompactSemanticCategory.RISKY_CURRENT,listOf(0)),model).result.status)
    }
}

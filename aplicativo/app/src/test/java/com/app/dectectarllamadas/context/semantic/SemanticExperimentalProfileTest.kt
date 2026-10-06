package com.app.dectectarllamadas.context.semantic

import com.app.semanticbridge.LocalWindowModel
import com.app.semanticbridge.LocalWindowModel.EvaluationProfile
import org.junit.Assert.*
import org.junit.Test

/** Registry/serialization/transport fixture tests, not model quality or activation. */
class SemanticExperimentalProfileTest {
    private fun input()=SemanticInput(com.app.dectectarllamadas.asr.MelSession(1,1),1,"fixture",
        listOf(SemanticComponent(listOf(SemanticSegment("a",0,100,"tus",false,1),
            SemanticSegment("b",100,200,"contraseñas 😀",false,2)))),true,false,false)
    @Test fun registryRejectsUnknownHashesAndProfilesAreDistinct() {
        for(p in EvaluationProfile.entries) {
            assertTrue(p.hashesMatch(p.promptSha,p.schemaSha))
            assertFalse(p.hashesMatch("0".repeat(64),p.schemaSha))
            assertFalse(p.hashesMatch(p.promptSha,"0".repeat(64)))
        }
        assertEquals(EvaluationProfile.entries.size,EvaluationProfile.entries.map{SemanticWindowBinding.bind(input(),it)!!.requestKey}.distinct().size)
    }
    @Test fun canonicalFragmentsPreserveWhitespaceUnicodeControlsAndWordBoundaries() {
        val originals=arrayOf("tus","contraseñas 😀\u2028\u2029<>&\n\t\u0001","\n","")
        val actual=LocalWindowModel.canonicalFragmentsUser(originals,true,false)
        assertEquals("ORIGINAL_KNOWN_WINDOW_JSON={\"fragments\": [\"tus\", \"contraseñas 😀\u2028\u2029<>&\\n\\t\\u0001\", \"\\n\", \"\"], \"capture_incomplete\": true, \"window_truncated\": false}",actual)
        assertFalse(actual.contains("tuscontraseñas"))
        assertTrue(actual.contains("\u2028"))
    }
    @Test fun brokenUnicodeAndUnboundedFragmentsAreRejectedNotRepaired() {
        for(parts in listOf(arrayOf("\uD800"),emptyArray(),arrayOf("x".repeat(12001)))) {
            try {LocalWindowModel.canonicalFragmentsUser(parts,false,false);fail("invalid source accepted")}
            catch(_:IllegalArgumentException){}
        }
    }
    @Test fun validatorBindsEvaluationProfileAndCoverageNotDefaultV8() {
        val input=input(); val profile=EvaluationProfile.V12; val key=SemanticWindowBinding.bind(input,profile)!!.requestKey
        val result=SemanticModelResult(SemanticStatus.AVAILABLE,model=SemanticModelIdentity("fixture","1"),
            windowHypothesis=SemanticWindowHypothesis(CompactSemanticCategory.RISKY_CURRENT,key,true,false,profile),evaluationProfile=profile)
        assertEquals(SemanticStatus.AVAILABLE,SemanticResultValidator.validate(input,result).status)
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(input,result.copy(evaluationProfile=EvaluationProfile.V8)).status)
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(input.copy(truncated=true),result).status)
        val corrected=input.copy(components=listOf(SemanticComponent(input.components.single().segments.map{it.copy(revisionNs=99)})))
        assertEquals(SemanticStatus.INVALID_RESULT,SemanticResultValidator.validate(corrected,result).status)
    }
    @Test fun experimentalScorerUsesEveryOriginalAndRejectsForeignHashOrCategory() {
        val input=input();var mismatch=false;var category="RISKY_CURRENT"; val profile=EvaluationProfile.V12
        val transport=object:SemanticLocalTransport {
            override fun prepare()=LocalWindowModel.Result()
            override fun infer(original:String,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result=error("must not flatten")
            override fun inferFragments(originals:Array<String>,incomplete:Boolean,truncated:Boolean,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result {
                assertArrayEquals(arrayOf("tus","contraseñas 😀"),originals);assertTrue(incomplete);assertFalse(truncated)
                assertTrue(before());assertTrue(after())
                return LocalWindowModel.Result().also{it.status="AVAILABLE";it.category=category;it.profileId=profile.id;
                    it.promptSha=if(mismatch)"0".repeat(64) else profile.promptSha;it.schemaSha=profile.schemaSha;it.envelopeKind=profile.envelopeKind}
            }
            override fun requestStop(){}
            override fun close(){}
        }
        val scorer=LocalSemanticScorer(transport,{true},{true},{},profile)
        val result=scorer.score(input)
        assertEquals(SemanticStatus.AVAILABLE,result.status);assertTrue(result.findings.isEmpty())
        assertEquals(profile,result.windowHypothesis!!.profile)
        mismatch=true;assertEquals(SemanticStatus.INVALID_RESULT,scorer.score(input).status)
        mismatch=false;category="CONFIRMED_FRAUD";assertEquals(SemanticStatus.INVALID_RESULT,scorer.score(input).status)
        // Production/default profile still abstains on this same fragmented/incomplete source.
        assertEquals(SemanticStatus.UNKNOWN,LocalSemanticScorer(transport,{true},{true},{}).score(input).status)
    }
}

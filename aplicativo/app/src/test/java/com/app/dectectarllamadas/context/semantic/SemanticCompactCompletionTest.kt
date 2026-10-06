package com.app.dectectarllamadas.context.semantic

import com.app.semanticbridge.LocalWindowModel
import com.app.semanticbridge.LocalWindowModel.CompletionEvidence
import com.app.semanticbridge.LocalWindowModel.EvaluationProfile
import org.junit.Assert.*
import org.junit.Test

/** Source-derived restricted-path guards; no observed native EOT or on-device execution claim. */
class SemanticCompactCompletionTest {
    @Test fun boundedPositiveCountersCertifyOnlySameRestrictedFreshConversation() {
        val conversation=Any()
        assertEquals(CompletionEvidence.NORMAL,LocalWindowModel.boundedCompletion(conversation,conversation,true,2,500))
        assertEquals(CompletionEvidence.NORMAL,LocalWindowModel.boundedCompletion(conversation,conversation,true,63,2047))
    }
    @Test fun eitherRealCapOrMissingCountersRejectsEvenValidCode() {
        val conversation=Any()
        for((decoded,kv) in listOf(64 to 500,2 to 2048,65 to 2050,0 to 500,2 to 0,-1 to 500,2 to -1)) {
            val evidence=LocalWindowModel.boundedCompletion(conversation,conversation,true,decoded,kv)
            assertNotEquals(CompletionEvidence.NORMAL,evidence)
            assertNull(LocalWindowModel.scalarCategory("2",evidence))
            assertNull(LocalWindowModel.jsonStringCategory("\"RISKY_CURRENT\"",evidence))
        }
    }
    @Test fun foreignMeasurementUnsupportedConfigOrStaleFreshnessRejects() {
        val a=Any();val b=Any()
        assertEquals(CompletionEvidence.UNVERIFIED,LocalWindowModel.boundedCompletion(a,b,true,2,500))
        assertEquals(CompletionEvidence.UNVERIFIED,LocalWindowModel.boundedCompletion(a,a,false,2,500))
        assertEquals(CompletionEvidence.UNVERIFIED,LocalWindowModel.boundedCompletion(null,null,true,2,500))
    }
    @Test fun v15OnlyFullQuotedEnumMapsAndNumericObjectsExtrasAreRejected() {
        for(category in listOf("ORDINARY","PROTECTIVE_OR_REPORTED","RISKY_CURRENT","INSUFFICIENT"))
            assertEquals(category,LocalWindowModel.jsonStringCategory(" \r\n\"$category\"\t",CompletionEvidence.NORMAL))
        for(raw in listOf("2","ORDINARY","'ORDINARY'","{\"category\":\"ORDINARY\"}","[\"ORDINARY\"]",
            "\"ordinary\"","\"ORDINARY\" true","\"ORDINARY\"\"ORDINARY\"","\u00a0\"ORDINARY\"","\"ORDINARY\"\u2028","\"FRAUD_CONFIRMED\""))
            assertNull(raw,LocalWindowModel.jsonStringCategory(raw,CompletionEvidence.NORMAL))
    }
    @Test fun strictJsonEquivalentEscapesAreDecodedWithoutNormalizingUnknownValues() {
        assertEquals("RISKY_CURRENT",LocalWindowModel.jsonStringCategory("\"\\u0052ISKY_CURRENT\"",CompletionEvidence.NORMAL))
        assertEquals("ORDINARY",LocalWindowModel.jsonStringCategory("\"ORD\\u0049NARY\"",CompletionEvidence.NORMAL))
        for(raw in listOf("\"\\uD800\"","\"\\uDC00\"","\"\\uD800\\u0041\"","\"\\uZZZZ\"","\"\\u005\"",
            "\"RISKY_CURRENT\\q\"","\"RISKY_CURRENT\n\"","\"\\uD83D\\uDE00\"","\"RІSKY_CURRENT\"","\"RISKY_CURRENT\\u0000\""))
            assertNull(raw,LocalWindowModel.jsonStringCategory(raw,CompletionEvidence.NORMAL))
    }
    @Test fun v15FrozenIdentityAndFragmentEnvelopeRemainDistinctFromEarlierProfiles() {
        assertEquals("c52a8d794f548850bd48d7176d00a42f2c9ec5ed7ea6525a0e3ef9212355fda6",EvaluationProfile.V15.promptSha)
        assertEquals("c91a40965fc95fbbd4a47d120d529242764e27494750236a311508dfadc21ed5",EvaluationProfile.V15.schemaSha)
        assertEquals(EvaluationProfile.V12.envelopeKind,EvaluationProfile.V15.envelopeKind)
        assertTrue(EvaluationProfile.V15.requiresBoundedCompletion())
        assertFalse(EvaluationProfile.V12.requiresBoundedCompletion())
        assertFalse(EvaluationProfile.V15.hashesMatch(EvaluationProfile.V15.promptSha,EvaluationProfile.V12.schemaSha))
    }
    @Test fun staleCompletionFromTransportRemainsUnknownEvenWithValidFormatCertificate() {
        val profile=EvaluationProfile.V15;var current=true
        val input=SemanticInput(com.app.dectectarllamadas.asr.MelSession(1,1),1,"fixture",
            listOf(SemanticComponent(listOf(SemanticSegment("a",0,100,"original",false,1)))),false,false,false)
        val transport=object:SemanticLocalTransport {
            override fun prepare()=LocalWindowModel.Result()
            override fun infer(original:String,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result=error("wrong profile")
            override fun inferFragments(originals:Array<String>,incomplete:Boolean,truncated:Boolean,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result {
                assertTrue(before());current=false;assertFalse(after())
                return LocalWindowModel.Result().also{it.status="AVAILABLE";it.category="RISKY_CURRENT";it.normalCompletionCertified=true;
                    it.profileId=profile.id;it.promptSha=profile.promptSha;it.schemaSha=profile.schemaSha;it.envelopeKind=profile.envelopeKind}
            }
            override fun requestStop(){}
            override fun close(){}
        }
        val result=LocalSemanticScorer(transport,{current},{current},{},profile).score(input)
        assertEquals(SemanticStatus.UNKNOWN,result.status);assertNull(result.windowHypothesis)
    }
    @Test fun scorerRechecksRealCapsAndEvidenceEvenIfTransportClaimsNormal() {
        val profile=EvaluationProfile.V15;var decoded=2;var kv=500;var evidence="SOURCE_DERIVED_BOUNDED_NORMAL_STOP"
        val input=SemanticInput(com.app.dectectarllamadas.asr.MelSession(1,1),1,"fixture",
            listOf(SemanticComponent(listOf(SemanticSegment("a",0,100,"original",false,1)))),false,false,false)
        val transport=object:SemanticLocalTransport {
            override fun prepare()=LocalWindowModel.Result()
            override fun infer(original:String,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result=error("wrong profile")
            override fun inferFragments(originals:Array<String>,incomplete:Boolean,truncated:Boolean,before:()->Boolean,after:()->Boolean)=
                LocalWindowModel.Result().also{it.status="AVAILABLE";it.category="RISKY_CURRENT";it.normalCompletionCertified=true;
                    it.decodeTokens=decoded;it.finalKvTokens=kv;it.completionEvidence=evidence;
                    it.profileId=profile.id;it.promptSha=profile.promptSha;it.schemaSha=profile.schemaSha;it.envelopeKind=profile.envelopeKind}
            override fun requestStop(){}
            override fun close(){}
        }
        val scorer=LocalSemanticScorer(transport,{true},{true},{},profile)
        assertEquals(SemanticStatus.AVAILABLE,scorer.score(input).status)
        decoded=64;assertEquals(SemanticStatus.UNKNOWN,scorer.score(input).status)
        decoded=2;kv=2048;assertEquals(SemanticStatus.UNKNOWN,scorer.score(input).status)
        kv=500;evidence="observed_EOT";assertEquals(SemanticStatus.UNKNOWN,scorer.score(input).status)
    }
}

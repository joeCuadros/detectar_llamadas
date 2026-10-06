package com.app.dectectarllamadas.context.semantic

import com.app.semanticbridge.LocalWindowModel
import com.app.semanticbridge.LocalWindowModel.CompletionEvidence
import com.app.semanticbridge.LocalWindowModel.EvaluationProfile
import org.junit.Assert.*
import org.junit.Test

/** Syntax/termination fixtures only; no claim of actual native EOS or model accuracy. */
class SemanticScalarProfileTest {
    @Test fun onlyExactAsciiCodeWithJsonWhitespaceMapsCategories() {
        val categories=listOf("ORDINARY","PROTECTIVE_OR_REPORTED","RISKY_CURRENT","INSUFFICIENT")
        for(code in 0..3) {
            assertEquals(categories[code],LocalWindowModel.scalarCategory(code.toString(),CompletionEvidence.NORMAL))
            assertEquals(categories[code],LocalWindowModel.scalarCategory(" \t\r\n$code \n",CompletionEvidence.NORMAL))
        }
    }
    @Test fun stringsDecimalsObjectsExtraDigitsNonAsciiWhitespaceAndUnicodeCodesRejected() {
        val invalid=listOf("", " ", "\"2\"", "2.0", "+2", "-0", "02", "2e0", "{\"category\":2}",
            "[2]", "2 0", "2true", "true", "null", "4", "２", "٢", "\u00a02", "2\u2028", "\u000b2", "2\u0000")
        for(raw in invalid)assertNull(raw,LocalWindowModel.scalarCategory(raw,CompletionEvidence.NORMAL))
    }
    @Test fun permittedDigitAtCapOrUnknownTerminationNeverAccepted() {
        for(code in 0..3) for(state in listOf(CompletionEvidence.OUTPUT_CAP,CompletionEvidence.CONTEXT_CAP,CompletionEvidence.UNVERIFIED))
            assertNull(LocalWindowModel.scalarCategory(code.toString(),state))
    }
    @Test fun registryUsesDistinctScalarSchemaAndPreservesEarlierProfiles() {
        assertEquals("52e2a5f7b441f9df749710022829990e3c51b16d9ed42f54c090df2d39fb1576",EvaluationProfile.V14.schemaSha)
        assertEquals("39cc5718b1dc41ad8261cd70e3d1b1de89c724c28c5432c97e4d45172e740ee3",EvaluationProfile.V14.promptSha)
        assertEquals(LocalWindowModel.SCHEMA_SHA,EvaluationProfile.V8.schemaSha)
        assertEquals(LocalWindowModel.SCHEMA_SHA,EvaluationProfile.V10.schemaSha)
        assertEquals(LocalWindowModel.SCHEMA_SHA,EvaluationProfile.V12.schemaSha)
        assertFalse(EvaluationProfile.V14.hashesMatch(EvaluationProfile.V14.promptSha,EvaluationProfile.V12.schemaSha))
        assertEquals(EvaluationProfile.V12.envelopeKind,EvaluationProfile.V14.envelopeKind)
    }
    @Test fun scalarInsufficientOrUncertifiedNativeCompletionDoesNotPublishHypothesis() {
        val profile=EvaluationProfile.V14;var certified=false;var category="RISKY_CURRENT"
        val input=SemanticInput(com.app.dectectarllamadas.asr.MelSession(1,1),1,"scalar-fixture",
            listOf(SemanticComponent(listOf(SemanticSegment("a",0,100,"texto original",false,1)))),false,false,false)
        val transport=object:SemanticLocalTransport {
            override fun prepare()=LocalWindowModel.Result()
            override fun infer(original:String,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result=error("wrong envelope")
            override fun inferFragments(originals:Array<String>,incomplete:Boolean,truncated:Boolean,before:()->Boolean,after:()->Boolean)=
                LocalWindowModel.Result().also{it.status="AVAILABLE";it.category=category;it.normalCompletionCertified=certified;
                    it.decodeTokens=2;it.finalKvTokens=500;it.completionEvidence="SOURCE_DERIVED_BOUNDED_NORMAL_STOP";
                    it.profileId=profile.id;it.promptSha=profile.promptSha;it.schemaSha=profile.schemaSha;it.envelopeKind=profile.envelopeKind}
            override fun requestStop(){}
            override fun close(){}
        }
        val scorer=LocalSemanticScorer(transport,{true},{true},{},profile)
        val unverified=scorer.score(input);assertEquals(SemanticStatus.UNKNOWN,unverified.status);assertNull(unverified.windowHypothesis)
        certified=true;category="INSUFFICIENT"
        val insufficient=scorer.score(input);assertEquals(SemanticStatus.UNKNOWN,insufficient.status);assertNull(insufficient.windowHypothesis)
    }
}

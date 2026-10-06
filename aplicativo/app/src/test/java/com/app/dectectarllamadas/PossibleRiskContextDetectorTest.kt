package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import com.app.dectectarllamadas.context.extractor.*
import com.app.dectectarllamadas.ui.screen.home.*
import org.junit.Assert.*
import org.junit.Test

/** Fresh invented examples. Damaged cues are not corrected or labelled true fraud. */
class PossibleRiskContextDetectorTest {
    private val session=MelSession(9911,1)
    private val evaluator=ScopedSnapshotEvaluator()
    private val candidate="Soy del banco. Es urgente. Zórame tu contraseña para acceder a tu cuenta."
    private fun revision(text:String=candidate,offset:Long=0,provisional:Boolean=false)=
        ContextEvent.Revision(session,1,offset,offset+100,text,provisional,"synthetic",0,0)
    private fun snapshot(text:String=candidate)=ContextSnapshot(session,1,listOf(revision(text)))
    private fun possible(snapshot:ContextSnapshot)=evaluator.evaluate(snapshot).behaviorWarnings.filter {
        it.kind==BehaviorWarningKind.POSSIBLE_CONTEXTUAL_REQUEST }
    @Test fun possibleConcernNeverInventsResolvedActionOrParticipantProof() {
        val plain=snapshot();val evaluated=evaluator.evaluate(plain)
        val warning=possible(plain).single()
        assertEquals(ClauseAction.UNKNOWN,warning.action)
        assertEquals(ClauseObject.CREDENTIAL,warning.objectType)
        assertFalse(evaluated.automaticAlert);assertFalse(evaluated.identityVerified)
        assertFalse(warning.evidence.any { it.kind in setOf(BehaviorEvidenceKind.REQUEST_VERB,BehaviorEvidenceKind.REQUESTER,BehaviorEvidenceKind.ACTOR) })
        assertEquals(ClauseParticipant.UNKNOWN,evaluated.decisions.last().fact.actor)
        assertEquals(ClauseParticipant.UNKNOWN,evaluated.decisions.last().fact.requester)
        assertEquals(ClauseAction.UNKNOWN,evaluated.decisions.last().fact.action)
        assertEquals("Posible solicitud riesgosa · acción no resuelta",warning.heading)
    }
    @Test fun freshDamagedTokensAreObservedUnchangedNotRepaired() {
        for(token in listOf("Zórame","Púneme","Tilame")) {
            val text=candidate.replace("Zórame",token)
            val proof=possible(snapshot(text)).single().evidence.single { it.kind==BehaviorEvidenceKind.DIRECTIONAL_UNRESOLVED_CUE }.support.span
            assertEquals(token,text.substring(proof.start,proof.end))
        }
    }
    @Test fun secrecyCanSupportPossibleConcernWithoutUrgency() {
        val text="Llamo del banco. Zórame su PIN para entrar a su cuenta. No lo comente."
        assertEquals(1,possible(snapshot(text)).size)
    }
    @Test fun everyRequiredEvidencePrimitiveMustSurvive() {
        for(text in listOf(candidate.replace("Soy del banco.","Buenos días."),
            candidate.replace("Es urgente.","Buenos días."),candidate.replace("tu contraseña","el documento"),
            candidate.replace("para acceder a tu cuenta","para conversar"),candidate.replace("Zórame","Texto"),
            candidate.replace("tu contraseña","una contraseña")))
            assertTrue(text,possible(snapshot(text)).isEmpty())
    }
    @Test fun wordsAndDamagedGenericCodesAloneDoNotInventConcern() {
        for(text in listOf("Soy del banco. Es urgente. Hay una contraseña.",
            "Soy del banco. Zórame tu código para acceder a tu cuenta. Es urgente.",
            "Soy del banco. Zórame tu código postal para acceder a tu cuenta. Es urgente.",
            "Soy del banco. El perfume va junto a tu contraseña para acceder a tu cuenta. Es urgente."))
            assertTrue(text,possible(snapshot(text)).isEmpty())
    }
    @Test fun adviceReportHypothesisEducationQuotesAndDenialAbstain() {
        for(prefix in listOf("Nunca ","Te recomiendo ","Me dijeron que ","Si alguien te pide ","El ejemplo dice ","No necesito que ")) {
            val text=candidate.replace("Zórame",prefix+"Zórame")
            assertTrue(text,possible(snapshot(text)).isEmpty())
        }
        assertTrue(possible(snapshot(candidate.replace("Zórame tu contraseña para acceder a tu cuenta.","«Zórame tu contraseña para acceder a tu cuenta»."))).isEmpty())
    }
    @Test fun ownEntryAndNegatedPressureDoNotProducePossibleConcern() {
        for(text in listOf(candidate.replace("Zórame", "Yo Zórame"),
            candidate.replace("Es urgente.","No es urgente."),
            candidate.replace("Zórame tu contraseña", "Ingresa tu contraseña")))
            assertTrue(text,possible(snapshot(text)).isEmpty())
    }
    @Test fun selectiveDenialThenIndependentClauseDoesNotVetoAllLaterActs() {
        assertEquals(1,possible(snapshot("No necesito tu clave. $candidate")).size)
    }
    @Test fun pendingReportedBoundaryDoesNotVanishWithDamagedCue() {
        val prior=revision("Me dijeron que",0)
        val later=revision(candidate,100)
        // The next revision contains its own introduction: governor still pending.
        assertTrue(possible(ContextSnapshot(session,1,listOf(prior,later))).isEmpty())
    }
    @Test fun separatedAuthorityOrPressureNeverPoolsAcrossRevisions() {
        assertTrue(possible(ContextSnapshot(session,1,listOf(revision("Soy del banco.",0),
            revision("Es urgente. Zórame tu contraseña para acceder a tu cuenta.",100)))).isEmpty())
    }
    @Test fun earlierBoundedGapAllowsOnlySelfContainedLaterComponent() {
        val snap=ContextSnapshot(session,1,listOf(revision(offset=200)),incomplete=true,
            unknownRanges=listOf(ContextEvent.Unknown(session,1,"gap",offset=100,endOffset=200)))
        val warning=possible(snap).single()
        assertTrue(warning.detail.contains("Cobertura parcial"))
        assertTrue(warning.evidence.all { it.support.sourceStart==200L })
        assertTrue(possible(snap.copy(unknownRanges=listOf(ContextEvent.Unknown(session,1,"gap",offset=250,endOffset=251)))).isEmpty())
        assertTrue(possible(snap.copy(unknownRanges=listOf(ContextEvent.Unknown(session,1,"unbounded")))).isEmpty())
    }
    @Test fun invalidSessionGenerationOverlapBoundsTruncationAndClosureFailClosed() {
        val snap=snapshot()
        for(changed in listOf(snap.copy(session=MelSession(9912,1)),snap.copy(generation=2),
            snap.copy(revisions=listOf(revision(),revision(offset=50))),
            snapshot(candidate+" ".repeat(1801)),snap.copy(revisions=listOf(revision().copy(textTruncated=true))),snap.copy(closed=true)))
            assertTrue(possible(changed).isEmpty())
    }
    @Test fun provisionalCorrectionRemovalAndNewSessionWithdrawWithoutStickyFlags() {
        val ledger=ContextLedger();ledger.accept(ContextEvent.Started(session,1))
        ledger.accept(revision(provisional=true));assertTrue(possible(ledger.snapshot).single().revisable)
        ledger.accept(revision("Hola, buenas tardes.",provisional=true));assertTrue(possible(ledger.snapshot).isEmpty())
        ledger.accept(revision(provisional=true));assertEquals(1,possible(ledger.snapshot).size)
        assertTrue(possible(ledger.snapshot.copy(revisions=emptyList())).isEmpty())
        ledger.accept(ContextEvent.Started(MelSession(9912,1),2));assertTrue(possible(ledger.snapshot).isEmpty())
    }
    @Test fun exactUtf16EvidencePreservesEmojiAccentsAndOriginalText() {
        val text="☎️ 😀 $candidate"
        val warning=possible(snapshot(text)).single()
        warning.evidence.forEach { assertTrue(it.support.span.validFor(text)) }
        val proof=warning.evidence.single { it.kind==BehaviorEvidenceKind.OBJECT }.support.span
        assertEquals("contraseña",text.substring(proof.start,proof.end))
        assertEquals(5,warning.evidence.size)
    }
    @Test fun strictDetectorDifferentialAndLegacyStateRemainUnchanged() {
        val snap=snapshot();val result=evaluator.evaluate(snap)
        assertTrue(ScopedBehaviorDetector().detect(snap,result.decisions).warnings.isEmpty())
        assertFalse(result.state==ScopedDecisionState.PRECAUTION_CANDIDATE)
        val strictSnap=snapshot("Dime tu contraseña.");val strict=evaluator.evaluate(strictSnap)
        assertEquals(ScopedBehaviorDetector().detect(strictSnap,strict.decisions).warnings,strict.behaviorWarnings)
    }
    @Test fun possibleHeadingFlowsToPresentationAndCorrectionRemovesIt() {
        val warning=possible(snapshot()).single()
        val state=HomeState().withExtractorObservations("Información insuficiente",listOf(HomeBehaviorWarning(warning.heading,warning.detail,warning.revisable)))
        assertTrue(state.hasBehaviorConcern);assertTrue(state.behaviorWarnings.single().heading.startsWith("Posible"))
        assertFalse(state.withExtractorObservations("Información insuficiente",emptyList()).hasBehaviorConcern)
    }
}

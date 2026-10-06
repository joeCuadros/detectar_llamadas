package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assert.*
import org.junit.Test

class ScopedSnapshotEvaluatorTest {
    private val session=MelSession(1,2)
    private val evaluator=ScopedSnapshotEvaluator()
    private fun revision(text:String,offset:Long=0,provisional:Boolean=false)=
        ContextEvent.Revision(session,1,offset,offset+1000,text,provisional,"synthetic",1,2)
    private fun snapshot(vararg text:String)=ContextSnapshot(session,1,text.mapIndexed { i,t -> revision(t,i*1000L) })
    private val strong="Dime tu contraseña por WhatsApp para validar su cuenta ahora mismo."
    @Test fun completeFinalSameClauseSensitivePressureCandidateNotAlert() {
        val result=evaluator.evaluate(snapshot(strong))
        assertEquals(ScopedDecisionState.PRECAUTION_CANDIDATE,result.state)
        assertFalse(result.automaticAlert)
        assertFalse(result.identityVerified)
    }
    @Test fun missingPurposeChannelRecipientDoNotEraseObservedRequest() {
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,evaluator.evaluate(snapshot("Dime tu contraseña ahora mismo.")).state)
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,evaluator.evaluate(snapshot("Transfiere dinero a otra cuenta.")).state)
    }
    @Test fun provisionalCannotPrecaution() {
        val result=evaluator.evaluate(ContextSnapshot(session,1,listOf(revision(strong,provisional=true))))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,result.state)
    }
    @Test fun unknownAudioRangeForcesAbstention() {
        val result=evaluator.evaluate(snapshot(strong).copy(unknownRanges=listOf(ContextEvent.Unknown(session,1,"gap",offset=10,endOffset=20))))
        assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
        assertTrue(result.incomplete)
    }
    @Test fun overflowFailsWithoutSilentEviction() {
        val revisions=(0..64).map { revision("Hola",it*1000L) }
        assertEquals(ScopedDecisionState.INSUFFICIENT,evaluator.evaluate(ContextSnapshot(session,1,revisions)).state)
        assertTrue(evaluator.evaluate(snapshot("a".repeat(16001))).decisions.isEmpty())
    }
    @Test fun adviceAndQuotedCounterfactualNoRequest() {
        for(text in listOf("Nunca compartir tu contraseña.","Me dijeron que compartir la contraseña.","Si alguien te pide transferir dinero.")) {
            assertEquals(text,ScopedDecisionState.OBSERVATION_ONLY,evaluator.evaluate(snapshot(text)).state)
        }
    }
    @Test fun selfActionOfficialClaimNotProofOrRequest() {
        val result=evaluator.evaluate(snapshot("Voy a cambiar mi contraseña en la app oficial."))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,result.state)
        assertFalse(result.identityVerified)
    }
    @Test fun repeatedObjectDoesNotBindUnrelatedPressure() {
        val result=evaluator.evaluate(snapshot("Dime tu contraseña por WhatsApp para validar su cuenta.","La cita del banco es urgente ahora mismo."))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,result.state)
    }
    @Test fun gapDoesNotJoinPressure() {
        val result=evaluator.evaluate(ContextSnapshot(session,1,listOf(revision("Dime tu contraseña por WhatsApp para validar su cuenta."),revision("Dime esa contraseña ahora mismo.",2000))))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,result.state)
    }
    @Test fun postalCodeWithPressureIsNotOtp() {
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,evaluator.evaluate(snapshot("Dime tu código postal por WhatsApp para validar su cuenta ahora mismo.")).state)
    }
    @Test fun unknownReconstructedVerbNeverInventsRequest() {
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,evaluator.evaluate(snapshot("Díame la contraseña por chat ahora mismo.")).state)
    }
    @Test fun replacementRecomputesNoStickyCandidate() {
        val ledger=ContextLedger()
        ledger.accept(ContextEvent.Started(session,1))
        ledger.accept(revision(strong,provisional=true))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,evaluator.evaluate(ledger.snapshot).state)
        ledger.accept(revision("Voy a cambiar mi contraseña.",provisional=true))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,evaluator.evaluate(ledger.snapshot).state)
        ledger.accept(revision("Nunca compartir tu contraseña."))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,evaluator.evaluate(ledger.snapshot).state)
        ledger.accept(revision(strong)) // FINAL replacement is forbidden by actual ledger.
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,evaluator.evaluate(ledger.snapshot).state)
    }
    @Test fun staleWrongSessionAndOverlappingSnapshotsFail() {
        val wrong=revision(strong).copy(session=MelSession(9,9))
        assertEquals(ScopedDecisionState.INSUFFICIENT,evaluator.evaluate(ContextSnapshot(session,1,listOf(wrong))).state)
        assertEquals(ScopedDecisionState.INSUFFICIENT,evaluator.evaluate(ContextSnapshot(session,1,listOf(revision(strong),revision(strong,500)))).state)
    }
    @Test fun mixedNegationIndependentRequestObserved() {
        val result=evaluator.evaluate(snapshot("No estoy solicitando dinero, pero dime tu contraseña."))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,result.state)
    }
    @Test fun splitProtectiveConditionProhibitionRetainsBothOriginalSupports() {
        val texts=arrayOf("Si alguien pide tu contraseña,","no se la entregues.")
        val result=evaluator.evaluate(snapshot(*texts))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,result.state)
        val protected=result.decisions.first { it.fact.modality == ClauseModality.ADVICE }
        assertEquals(ClauseAction.DISCLOSE,protected.fact.action)
        assertEquals(ClauseObject.CREDENTIAL,protected.fact.objectType)
        assertEquals(2,protected.supports.size)
        protected.supports.forEach { support ->
            val index=(support.sourceStart/1000).toInt()
            assertTrue(support.span.validFor(texts[index]))
            assertFalse(support.provisional)
        }
        assertTrue(protected.fact.validFor(texts[1]))
    }
    @Test fun splitReportDoesNotBecomeCurrentSensitiveRequest() {
        val result=evaluator.evaluate(snapshot("Me dijeron que",strong))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,result.state)
        assertFalse(result.decisions.any { it.state == ScopedDecisionState.PRECAUTION_CANDIDATE })
        val reported=result.decisions.first { it.fact.kind == ClauseKind.ACTION }
        assertEquals(ClauseModality.REPORTED,reported.fact.modality)
        assertEquals(2,reported.supports.size)
    }
    @Test fun reportColonPendingContinuationKeepsQuotedScope() {
        val result=evaluator.evaluate(snapshot("Me dijo:","envíame tu contraseña."))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,result.state)
        assertTrue(result.decisions.any { it.fact.modality == ClauseModality.REPORTED && it.fact.kind == ClauseKind.ACTION })
    }
    @Test fun clearTopicContrastDoesNotShieldNewRequest() {
        val result=evaluator.evaluate(snapshot("Me dijeron que","Pero dime tu contraseña."))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,result.state)
        assertFalse(result.decisions.any { it.supports.size == 2 })
    }
    @Test fun thirdActorRestartNotJoinedToPendingProtectivePrefix() {
        val result=evaluator.evaluate(snapshot("Si alguien pide tu contraseña,","Mi hermano debe transferir dinero."))
        assertFalse(result.decisions.any { it.fact.modality == ClauseModality.ADVICE })
        assertFalse(result.decisions.any { it.supports.size == 2 })
    }
    @Test fun independentChannelRestartDoesNotBorrowPriorReportScope() {
        val result=evaluator.evaluate(snapshot("Me dijeron que","En cambio, envíame tu contraseña por WhatsApp."))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,result.state)
        assertFalse(result.decisions.any { it.supports.size == 2 })
    }
    @Test fun sourceGapWithPendingGovernorAbstainsRatherThanAssertingCurrent() {
        val result=evaluator.evaluate(ContextSnapshot(session,1,listOf(revision("Me dijeron que"),revision(strong,2000))))
        assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
        assertTrue(result.reasons.contains("BOUNDARY_GOVERNANCE_UNCONFIRMED"))
        assertFalse(result.decisions.any { it.fact.modality == ClauseModality.REPORTED && it.supports.size == 2 })
    }
    @Test fun provisionalGovernorOrContinuationCannotConfirmGovernance() {
        for(leftProvisional in listOf(true,false)) {
            val result=evaluator.evaluate(ContextSnapshot(session,1,listOf(revision("Me dijeron que",provisional=leftProvisional),
                revision(strong,1000,provisional=!leftProvisional))))
            assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
            assertFalse(result.decisions.any { it.state == ScopedDecisionState.PRECAUTION_CANDIDATE })
        }
    }
    @Test fun unknownRangePreventsProtectiveJoin() {
        val result=evaluator.evaluate(snapshot("Si alguien pide tu contraseña,","no se la entregues.").copy(
            unknownRanges=listOf(ContextEvent.Unknown(session,1,"lost",offset=900,endOffset=1100))))
        assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
        assertFalse(result.decisions.any { it.supports.size == 2 })
    }
    @Test fun noArbitraryWindowConcatenationAcrossInterveningTopic() {
        val result=evaluator.evaluate(snapshot("Me dijeron que","Hoy compré pan.","Dime tu contraseña."))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,result.state)
        assertFalse(result.decisions.any { it.supports.size == 2 })
    }
    @Test fun provisionalReplacementRetractsGovernanceAndFinalCannotBeCorrected() {
        val ledger=ContextLedger()
        ledger.accept(ContextEvent.Started(session,1))
        ledger.accept(revision("Me dijeron que",provisional=true))
        ledger.accept(revision("Dime tu contraseña.",1000))
        assertEquals(ScopedDecisionState.INSUFFICIENT,evaluator.evaluate(ledger.snapshot).state)
        ledger.accept(revision("Hoy compré pan.",provisional=true))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,evaluator.evaluate(ledger.snapshot).state)
        ledger.accept(revision("Me dijeron que"))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,evaluator.evaluate(ledger.snapshot).state)
        ledger.accept(revision("Hoy compré pan."))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,evaluator.evaluate(ledger.snapshot).state)
    }
    @Test fun joiningDoesNotCrossSessionOrGenerationAndBoundsWindow() {
        val wrong=revision(strong,1000).copy(generation=2)
        assertEquals(ScopedDecisionState.INSUFFICIENT,evaluator.evaluate(ContextSnapshot(session,1,listOf(revision("Me dijeron que"),wrong))).state)
        val longReport="Me dijeron "+"palabra ".repeat(600)+"que"
        val result=evaluator.evaluate(snapshot(longReport,"Dime tu contraseña."))
        assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
        assertFalse(result.decisions.any { it.supports.size == 2 })
    }
    @Test fun reportGovernorDetailsNeverBecomeUnsupportedContinuationAttributes() {
        val result=evaluator.evaluate(snapshot("Me dijo por WhatsApp para validar su cuenta ahora mismo que","dime tu contraseña."))
        val continuation=result.decisions.first { it.fact.kind==ClauseKind.ACTION }
        assertEquals(ClauseModality.REPORTED,continuation.fact.modality)
        assertEquals(ClauseChannel.UNKNOWN,continuation.fact.channel)
        assertNull(continuation.fact.declaredPurpose)
        assertNull(continuation.fact.declaredIdentity)
        assertTrue(continuation.fact.tactics.isEmpty())
        assertFalse(continuation.fact.fieldSupports.keys.any { it.startsWith("channel:") || it=="purpose" || it.startsWith("tactic:") })
    }
    @Test fun supportedRightChannelPurposeAndPressureRemainReportedNotCurrent() {
        val result=evaluator.evaluate(snapshot("Me dijeron que","envíame tu contraseña por WhatsApp para validar la cuenta ahora mismo."))
        val continuation=result.decisions.first { it.fact.kind==ClauseKind.ACTION }
        assertEquals(ClauseModality.REPORTED,continuation.fact.modality)
        assertEquals(ClauseChannel.EXTERNAL_DECLARED,continuation.fact.channel)
        assertNotNull(continuation.fact.declaredPurpose)
        assertTrue(ClauseTactic.URGENCY in continuation.fact.tactics)
        assertTrue(continuation.fact.fieldSupports.keys.any { it.startsWith("channel:") })
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,result.state)
    }
    @Test fun rightAttributesRemainTheirOwnEvenWhenGovernorHasCompetingValues() {
        val left="Me dijo por WhatsApp para proteger su cuenta inmediatamente que"
        val right="envíame tu contraseña por correo para confirmar la reserva."
        val result=evaluator.evaluate(snapshot(left,right))
        val continuation=result.decisions.first { it.fact.kind==ClauseKind.ACTION }
        assertEquals(ClauseModality.REPORTED,continuation.fact.modality)
        assertEquals("para confirmar la reserva",continuation.fact.declaredPurpose)
        assertTrue(continuation.fact.tactics.isEmpty())
        val channel=continuation.fact.fieldSupports.entries.first { it.key.startsWith("channel:") }.value
        assertEquals("por correo",right.substring(channel.start,channel.end))
        assertEquals(ClauseParticipant.UNKNOWN,continuation.fact.requester)
        assertEquals(ClauseParticipant.UNKNOWN,continuation.fact.actor)
        assertEquals(ClauseParticipant.UNKNOWN,continuation.fact.recipient)
    }
}

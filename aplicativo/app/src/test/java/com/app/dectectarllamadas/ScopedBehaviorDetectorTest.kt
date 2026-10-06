package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assert.*
import org.junit.Test

class ScopedBehaviorDetectorTest {
    @Test fun laterObstructionDoesNotOverwritePrimaryRemoteRequestAction() {
        val result=evaluator.evaluate(snapshot("Activa el acceso remoto y no consultes al técnico."))
        assertEquals(ClauseAction.AUTHORIZE,result.decisions.single().fact.action)
        assertTrue(result.behaviorWarnings.any { it.kind==BehaviorWarningKind.REMOTE_CONTROL_PRESSURE })
        val obstruction=evaluator.evaluate(snapshot("No consultes al soporte."))
        assertEquals(ClauseAction.AVOID_VERIFY,obstruction.decisions.single().fact.action)
    }
    @Test fun disclosureEncliticsAndIndirectRequestsKeepLiteralSupports() {
        for(text in listOf("Compárteme tu contraseña.","Facilíteme su PIN.","Dicta el OTP recibido.",
            "Entrégame la clave.","Necesito que me dictes tu contraseña.",
            "Es preciso que nos compartas el código de autenticación.","Hace falta que me entregues tu PIN.")) {
            val result=evaluator.evaluate(snapshot(text))
            val warning=result.behaviorWarnings.single { it.kind==BehaviorWarningKind.SENSITIVE_DISCLOSURE }
            warning.evidence.forEach { assertTrue(it.support.span.validFor(text)) }
            assertFalse(result.automaticAlert)
        }
    }
    @Test fun extendedDisclosureNegationReportAndHypothesisStillAbstain() {
        for(text in listOf("No necesito que me dictes tu contraseña.",
            "No te estoy pidiendo que me envíes tu contraseña.",
            "Nunca me dictes tu contraseña.","Me dijeron que necesito que me dictes tu contraseña.",
            "El ejemplo dice «compárteme tu contraseña».","Si alguien te pide que me dictes tu PIN."))
            assertTrue(text,evaluator.evaluate(snapshot(text)).behaviorWarnings.isEmpty())
    }
    @Test fun extendedMoneyAndRemoteFormsRequireOwnPressureAndExternalMoneyChannel() {
        for(text in listOf("Envía dinero a esta billetera externa ahora mismo.",
            "Deposita dinero a otra cuenta inmediatamente.","Transfiere saldo a mi cuenta en los próximos dos minutos."))
            assertTrue(text,evaluator.evaluate(snapshot(text)).behaviorWarnings.any { it.kind==BehaviorWarningKind.PAYMENT_PRESSURE })
        for(text in listOf("Activa el acceso remoto y no consultes al técnico.",
            "Instala control remoto y no verifiques el origen.","Autorízame el acceso remoto inmediatamente."))
            assertTrue(text,evaluator.evaluate(snapshot(text)).behaviorWarnings.any { it.kind==BehaviorWarningKind.REMOTE_CONTROL_PRESSURE })
        for(text in listOf("Deposita dinero a otra cuenta.","Activa acceso remoto.",
            "No quiero que instales acceso remoto inmediatamente.","Me dijeron «activa acceso remoto inmediatamente».",
            "Envía dinero inmediatamente.","Envía dinero a otra cuenta, no es urgente."))
            assertTrue(text,evaluator.evaluate(snapshot(text)).behaviorWarnings.isEmpty())
    }
    private val session=MelSession(8200,1)
    private val evaluator=ScopedSnapshotEvaluator()
    private val coercion="Envíame tu glifo antes de dos minutos o perderás el acceso."
    private fun revision(text:String,offset:Long=0,provisional:Boolean=false)=ContextEvent.Revision(session,1,offset,offset+100,text,provisional,"synthetic",0,0)
    private fun snapshot(vararg text:String)=ContextSnapshot(session,1,text.mapIndexed { i,t -> revision(t,i*100L) })
    @Test fun coercionWithUnknownObjectIsVisibleDespiteInsufficientState() {
        val result=evaluator.evaluate(snapshot(coercion))
        assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
        val warning=result.behaviorWarnings.single { it.kind==BehaviorWarningKind.COERCIVE_REQUEST }
        assertEquals(ClauseObject.UNKNOWN,warning.objectType)
        assertTrue(warning.detail.contains("no reconocido"))
        assertFalse(result.automaticAlert)
        assertFalse(result.identityVerified)
        assertFalse(warning.revisable)
        assertTrue(warning.evidence.any { it.kind==BehaviorEvidenceKind.REQUESTER })
        assertTrue(warning.evidence.any { it.kind==BehaviorEvidenceKind.ACTOR })
        warning.evidence.forEach { assertTrue(it.support.span.validFor(coercion)) }
    }
    @Test fun deadlineAndConsequenceMustBothBelongToSameClause() {
        for(text in listOf("Envíame tu glifo antes de dos minutos.","Envíame tu glifo o perderás el acceso.",
            "Envíame tu glifo antes de dos minutos. Perderás el acceso."))
            assertFalse(evaluator.evaluate(snapshot(text)).behaviorWarnings.any { it.kind==BehaviorWarningKind.COERCIVE_REQUEST })
    }
    @Test fun genericUrgencyWithoutDeadlineDoesNotInventCoercion() {
        assertTrue(evaluator.evaluate(snapshot("Envíame tu glifo inmediatamente o perderás el acceso.")).behaviorWarnings.isEmpty())
    }
    @Test fun locallyNegatedDeadlineOrConsequenceDoesNotInventCoercion() {
        for(text in listOf(
            "Envíame tu correo cuando puedas, no en dos minutos, porque no perderás tu acceso.",
            "Envíame tu glifo no antes de dos minutos o perderás el acceso.",
            "Envíame tu glifo antes de dos minutos porque no perderás tu acceso.",
            "Envíame tu glifo antes de dos minutos porque nunca perderás tu acceso.",
            "Envíame tu glifo antes de dos minutos porque no se bloqueará tu cuenta."
        )) assertFalse(text,evaluator.evaluate(snapshot(text)).behaviorWarnings.any { it.kind==BehaviorWarningKind.COERCIVE_REQUEST })
    }
    @Test fun positiveDeadlineAfterNegatedDeadlineKeepsOnlyPositiveEvidence() {
        val text="Envíame tu glifo no en dos minutos sino en tres minutos o perderás el acceso."
        val warning=evaluator.evaluate(snapshot(text)).behaviorWarnings.single { it.kind==BehaviorWarningKind.COERCIVE_REQUEST }
        val span=warning.evidence.single { it.kind==BehaviorEvidenceKind.DEADLINE }.support.span
        assertEquals("en tres minutos",text.substring(span.start,span.end))
    }
    @Test fun boundedDeadlineExcludesYearAndExtremeTime() {
        for(time in listOf("un año","999 minutos")) assertTrue(evaluator.evaluate(snapshot("Envíame tu glifo antes de $time o perderás el acceso.")).behaviorWarnings.isEmpty())
    }
    @Test fun sensitiveRequestNeedsNeitherInventedPurposeNorChannel() {
        val result=evaluator.evaluate(snapshot("Dime tu contraseña."))
        assertEquals(ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED,result.state)
        assertEquals(BehaviorWarningKind.SENSITIVE_DISCLOSURE,result.behaviorWarnings.single().kind)
        assertNull(result.decisions.single().fact.declaredPurpose)
        assertEquals(ClauseChannel.UNKNOWN,result.decisions.single().fact.channel)
    }
    @Test fun selfEntryPostalReferenceGenericCodeNotSensitiveDisclosure() {
        for(text in listOf("Introduce tu clave en la app oficial.","Dime tu código postal.","Dime el número de referencia.","Dime el código."))
            assertTrue(text,evaluator.evaluate(snapshot(text)).behaviorWarnings.isEmpty())
    }
    @Test fun adviceNegationReportHypothesisNeverGenerateBehaviorWarning() {
        for(text in listOf("Nunca envíame tu contraseña antes de dos minutos o perderás el acceso.",
            "No me envíes tu contraseña antes de dos minutos o perderás el acceso.",
            "Me dijeron «envíame tu contraseña antes de dos minutos o perderás el acceso».",
            "Si alguien te pide enviar tu contraseña antes de dos minutos o perderás el acceso."))
            assertTrue(text,evaluator.evaluate(snapshot(text)).behaviorWarnings.isEmpty())
    }
    @Test fun confirmedAndUnconfirmedReportedBoundaryNeverLeakWarning() {
        assertTrue(evaluator.evaluate(snapshot("Me dijeron que",coercion)).behaviorWarnings.isEmpty())
        val gap=ContextSnapshot(session,1,listOf(revision("Me dijeron que"),revision(coercion,200)))
        assertTrue(evaluator.evaluate(gap).behaviorWarnings.isEmpty())
    }
    @Test fun cleanLaterRequestIsNotSuppressedByEarlierUnresolvedClause() {
        val result=evaluator.evaluate(snapshot("Necesitas proteger tu cuenta.",coercion))
        assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
        assertTrue(result.behaviorWarnings.any { it.kind==BehaviorWarningKind.COERCIVE_REQUEST })
    }
    @Test fun provisionalWarningIsRevisableAndReplacementRetractsIt() {
        val ledger=ContextLedger();ledger.accept(ContextEvent.Started(session,1))
        ledger.accept(revision(coercion,provisional=true))
        assertTrue(evaluator.evaluate(ledger.snapshot).behaviorWarnings.single().revisable)
        ledger.accept(revision("Nunca compartir tu contraseña.",provisional=true))
        assertTrue(evaluator.evaluate(ledger.snapshot).behaviorWarnings.isEmpty())
    }
    @Test fun ownUnknownSourceRangeTruncationAndClosedSnapshotSuppressWarnings() {
        val plain=snapshot(coercion)
        assertTrue(evaluator.evaluate(plain.copy(unknownRanges=listOf(ContextEvent.Unknown(session,1,"lost",offset=0,endOffset=100)))).behaviorWarnings.isEmpty())
        assertTrue(evaluator.evaluate(plain.copy(revisions=listOf(revision(coercion).copy(textTruncated=true)))).behaviorWarnings.isEmpty())
        assertTrue(evaluator.evaluate(plain.copy(closed=true)).behaviorWarnings.isEmpty())
    }
    @Test fun earlierUnknownRangeDoesNotEraseCleanLaterLocalWarning() {
        val result=evaluator.evaluate(snapshot("Hola.",coercion).copy(incomplete=true,
            unknownRanges=listOf(ContextEvent.Unknown(session,1,"lost",offset=0,endOffset=50))))
        assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
        assertTrue(result.behaviorWarnings.any { it.kind==BehaviorWarningKind.COERCIVE_REQUEST })
    }
    @Test fun paymentPressureRequiresTransferExternalChannelAndOwnPressure() {
        assertTrue(evaluator.evaluate(snapshot("Transfiere tu dinero a otra cuenta inmediatamente.")).behaviorWarnings.any { it.kind==BehaviorWarningKind.PAYMENT_PRESSURE })
        assertTrue(evaluator.evaluate(snapshot("Transfiere tu dinero inmediatamente.")).behaviorWarnings.isEmpty())
        assertTrue(evaluator.evaluate(snapshot("Transfiere tu dinero a otra cuenta.","Ahora mismo." )).behaviorWarnings.isEmpty())
    }
    @Test fun remoteControlPressureNotOrdinaryInstallation() {
        assertTrue(evaluator.evaluate(snapshot("Autoriza el acceso remoto inmediatamente.")).behaviorWarnings.any { it.kind==BehaviorWarningKind.REMOTE_CONTROL_PRESSURE })
        assertTrue(evaluator.evaluate(snapshot("Instala la aplicación inmediatamente.")).behaviorWarnings.isEmpty())
    }
    @Test fun locallyNegatedPressureDoesNotWarnForPaymentOrRemoteAccess() {
        for(text in listOf("Transfiere dinero a otra cuenta, no es urgente.",
            "Autoriza acceso remoto, no es urgente.",
            "Transfiere tu dinero a otra cuenta, nunca es urgente.",
            "Autoriza el acceso remoto, tampoco es urgente."))
            assertTrue(text,evaluator.evaluate(snapshot(text)).behaviorWarnings.isEmpty())
        assertTrue(evaluator.evaluate(snapshot("Transfiere dinero a otra cuenta, es urgente.")).behaviorWarnings.any { it.kind==BehaviorWarningKind.PAYMENT_PRESSURE })
        assertTrue(evaluator.evaluate(snapshot("Autoriza acceso remoto, es urgente.")).behaviorWarnings.any { it.kind==BehaviorWarningKind.REMOTE_CONTROL_PRESSURE })
    }
    @Test fun regularDisclosureVerbFamiliesAndTheirNegations() {
        for(verb in listOf("Comunícame","Proporcióname","Indícame","Entrégame","Pásame","Díctame"))
            assertTrue(verb,evaluator.evaluate(snapshot("$verb tu contraseña.")).behaviorWarnings.any { it.kind==BehaviorWarningKind.SENSITIVE_DISCLOSURE })
        for(verb in listOf("comuniques","proporciones","indiques","entregues","pases","dictes"))
            assertTrue(verb,evaluator.evaluate(snapshot("No me $verb tu contraseña.")).behaviorWarnings.isEmpty())
    }
}

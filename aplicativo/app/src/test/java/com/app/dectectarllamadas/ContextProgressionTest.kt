package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import org.junit.Assert.*
import org.junit.Test

/** Development contracts for an untrained shadow baseline, not held-out fraud accuracy. */
class ContextProgressionTest {
    private val session=MelSession(123,456)
    private val classifier=ContextRuleClassifier()
    private fun revision(text: String, index: Int=0, provisional: Boolean=false) =
        ContextEvent.Revision(session,1,index*80000L,(index+1)*80000L,text,provisional,"synthetic",1,2)
    private fun snapshot(vararg text: String) = ContextSnapshot(session,1,
        revisions=text.mapIndexed { i,t -> revision(t,i) },ended=true,resultsComplete=true)

    @Test fun partialFactsConvergeOnlyWithExplicitConnectedFinalRequest() {
        val one=classifier.evaluate(snapshot("Soy del banco.").copy(ended=false,resultsComplete=false))
        assertEquals(ContextRisk.INSUFFICIENT,one.risk)
        assertEquals(listOf(ContextFactType.DECLARED_IDENTITY),one.observedFacts.map { it.type })
        assertTrue(one.evidence.isEmpty())
        assertEquals(ContextSufficiency.PARTIAL,one.sufficiency)
        val two=classifier.evaluate(snapshot("Soy del banco.","Es urgente.").copy(ended=false,resultsComplete=false))
        assertEquals(ContextRisk.INSUFFICIENT,two.risk)
        val three=classifier.evaluate(snapshot("Soy del banco.","Es urgente.","Dígame su contraseña."))
        assertEquals(ContextRisk.ELEVATED,three.risk)
        assertEquals(ContextSufficiency.CONVERGENT,three.sufficiency)
        assertEquals(ContextActor.ADDRESSEE,three.observedFacts.single { it.type==ContextFactType.CREDENTIAL_REQUEST }.actor)
        assertTrue(three.reasons.single().contains("intervalo conectado"))
    }

    @Test fun candidateCannotBecomeCredentialOrEscalateWithAuthorityAndPressure() {
        listOf("contra señas","con las señas","contra señal").forEach { alias ->
            val raw="Soy del banco. Es urgente. Dígame la $alias."
            val a=classifier.evaluate(snapshot(raw))
            assertEquals(raw,ContextRisk.INSUFFICIENT,a.risk)
            assertFalse(a.observedFacts.any { it.type==ContextFactType.CREDENTIAL_REQUEST })
            assertEquals(raw,a.candidates.single().rawText)
            assertEquals(ContextFactStrength.WEAK_CANDIDATE,a.candidates.single().strength)
        }
    }

    @Test fun gapCannotCombineSupportButIndependentClearEvidenceSurvivesWarning() {
        val gap=ContextEvent.Unknown(session,1,"synthetic gap",offset=80000,endOffset=80000)
        val split=classifier.evaluate(snapshot("Soy del banco. Es urgente.","Dígame su contraseña.")
            .copy(unknownRanges=listOf(gap),incomplete=true))
        assertEquals(ContextRisk.INDICATIONS,split.risk)
        assertEquals(ContextSufficiency.INCOMPLETE,split.sufficiency)
        val clear=classifier.evaluate(snapshot("Soy del banco. Es urgente. Dígame su contraseña.")
            .copy(unknownRanges=listOf(gap.copy(offset=90000,endOffset=100000)),incomplete=true))
        assertEquals(ContextRisk.ELEVATED,clear.risk)
        assertEquals(ContextSufficiency.INCOMPLETE,clear.sufficiency)
        assertTrue(clear.summary.contains("Captura incompleta"))
        val internal=classifier.evaluate(snapshot("Soy del banco. Es urgente. Dígame su contraseña.")
            .copy(unknownRanges=listOf(gap.copy(offset=40000,endOffset=40000)),incomplete=true))
        assertEquals(ContextRisk.INDICATIONS,internal.risk)
        assertEquals(ContextSufficiency.INCOMPLETE,internal.sufficiency)
    }

    @Test fun provisionalThenRevisionRetractsFactsRatherThanAccumulatesVotes() {
        val ledger=ContextLedger(); ledger.accept(ContextEvent.Started(session,1))
        ledger.accept(revision("Soy del banco. Envíe el código inmediatamente.",provisional=true))
        assertEquals(ContextRisk.INDICATIONS,classifier.evaluate(ledger.snapshot).risk)
        ledger.accept(revision("No necesito que me envíes tu contraseña. Hoy compré pan."))
        ledger.accept(ContextEvent.Ended(session,1,false)); ledger.accept(ContextEvent.Drained(session,1))
        val a=classifier.evaluate(ledger.snapshot)
        assertEquals(ContextRisk.NO_INDICATIONS,a.risk)
        assertTrue(a.observedFacts.isEmpty()); assertTrue(a.candidates.isEmpty())
    }

    @Test fun sourceBoundsAndGenerationPreventUnboundedSupportAccumulation() {
        val four=classifier.evaluate(snapshot("Soy del banco.","Es urgente.","Hoy es lunes.","Dígame su contraseña."))
        assertEquals(ContextRisk.INDICATIONS,four.risk)
        val generation=classifier.evaluate(snapshot("Soy del banco. Es urgente.","Dígame su contraseña.")
            .let { it.copy(revisions=listOf(it.revisions[0],it.revisions[1].copy(generation=2))) })
        assertEquals(ContextRisk.INDICATIONS,generation.risk)
        val chars=classifier.evaluate(snapshot("Soy del banco. Es urgente. "+"a".repeat(1780),"Dígame su contraseña."))
        assertEquals(ContextRisk.INDICATIONS,chars.risk)
    }

    @Test fun legitimateReportsSelfActionsAndNegatedSupportDoNotConverge() {
        val texts=listOf(
            "Necesito cambiar mi contraseña en la aplicación.",
            "Necesito recuperar mi clave.",
            "No necesito que me envíes tu contraseña.",
            "Soy del banco. Pague la factura en la aplicación oficial.",
            "Soy del banco. Dígame el código de referencia del pedido.",
            "Me pidió mi contraseña inmediatamente.",
            "Ejemplo: soy del banco, dígame su contraseña inmediatamente.",
            "Si alguien le pide dinero no lo envíe.")
        texts.forEach { assertEquals(it,ContextRisk.NO_INDICATIONS,classifier.evaluate(snapshot(it)).risk) }
        val safePayment=classifier.evaluate(snapshot(texts[3]))
        assertTrue(safePayment.observedFacts.any { it.type==ContextFactType.DECLARED_PAYMENT_CONTEXT })
        assertFalse(safePayment.observedFacts.any { it.type==ContextFactType.MONEY_REQUEST })
        val denied=classifier.evaluate(snapshot("No soy del banco. No es urgente. Dígame su contraseña."))
        assertEquals(ContextRisk.INDICATIONS,denied.risk)
        assertFalse(denied.observedFacts.any { it.type==ContextFactType.DECLARED_IDENTITY || it.type==ContextFactType.PRESSURE })
    }

    @Test fun noiseAndIncompleteCoverageNeverBecomeLegitimacyOrRepairedFacts() {
        val noisy=classifier.evaluate(snapshot("Soy del banco... contra señas [ruido]"))
        assertEquals(ContextRisk.INSUFFICIENT,noisy.risk)
        assertTrue(noisy.observedFacts.isEmpty())
        val a=classifier.evaluate(snapshot("Hoy compré pan.").copy(incomplete=true))
        assertEquals(ContextRisk.INSUFFICIENT,a.risk)
        assertEquals(ContextSufficiency.INCOMPLETE,a.sufficiency)
        assertTrue(a.summary.contains("No determina legitimidad"))
    }
}

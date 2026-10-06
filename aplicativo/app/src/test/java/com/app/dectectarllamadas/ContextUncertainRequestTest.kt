package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import org.junit.Assert.*
import org.junit.Test

/** Invented development examples; no private call transcript is embedded here. */
class ContextUncertainRequestTest {
    private val session=MelSession(11,22)
    private val classifier=ContextRuleClassifier()
    private fun revision(t: String,i: Int=0,p: Boolean=false)=ContextEvent.Revision(
        session,1,i*80000L,(i+1)*80000L,t,p,"synthetic",1,2)
    private fun snapshot(t: String)=ContextSnapshot(session,1,revisions=listOf(revision(t)),ended=true,resultsComplete=true)
    @Test fun corruptedImperativeIsCandidateNotExplicitRequest() {
        listOf("Lígame su clave bancaria.","Envíbme tu contraseña.").forEach { raw ->
            val a=classifier.evaluate(snapshot(raw))
            assertEquals(raw,ContextRisk.INSUFFICIENT,a.risk)
            assertEquals(ContextFactType.AMBIGUOUS_REQUEST,a.candidates.single().type)
            assertEquals(raw,a.candidates.single().rawText)
            assertEquals(ContextActor.UNKNOWN,a.candidates.single().actor)
            assertFalse(a.observedFacts.any { it.type==ContextFactType.CREDENTIAL_REQUEST })
        }
    }
    @Test fun explicitPressureCanWarnButNeverElevateUncertainRequest() {
        val raw="Soy del banco. Es urgente. Lígame su clave bancaria."
        val final=classifier.evaluate(snapshot(raw))
        assertEquals(ContextRisk.INDICATIONS,final.risk)
        assertTrue(final.reasons.single().contains("incierta"))
        assertFalse(final.observedFacts.any { it.type==ContextFactType.CREDENTIAL_REQUEST })
        val provisional=classifier.evaluate(snapshot(raw).copy(revisions=listOf(revision(raw,p=true))))
        assertEquals(ContextRisk.INDICATIONS,provisional.risk)
        val authorityOnly=classifier.evaluate(snapshot("Soy del banco. Lígame su clave bancaria."))
        assertEquals(ContextRisk.INSUFFICIENT,authorityOnly.risk)
    }
    @Test fun reportedQuotedBenignNegatedAndThirdPartyObjectsDoNotWarn() {
        listOf("No lígame su contraseña.","Nunca lígame su contraseña.",
            "Ejemplo: soy del banco, es urgente, lígame su contraseña.",
            "Me dijo que es urgente, lígame su contraseña.",
            "«Soy del banco, es urgente, lígame su contraseña».",
            "Si alguien le dice lígame su contraseña no lo haga.",
            "Es urgente. Lígame su corbata.",
            "Es urgente. Lígame la contraseña de él.",
            "Es urgente. Lígame su contraseña del cliente.",
            "Es urgente. Lígame su código de referencia.",
            "La palabra lígame aparece junto a su contraseña.").forEach {
            val a=classifier.evaluate(snapshot(it))
            assertEquals(it,ContextRisk.NO_INDICATIONS,a.risk)
            assertTrue(it,a.candidates.isEmpty())
        }
    }
    @Test fun sourceGapNoiseAndWeakObjectCannotConverge() {
        val revisions=listOf(revision("Es urgente."),revision("Lígame su clave bancaria.",1))
        val s=ContextSnapshot(session,1,revisions=revisions,ended=true,resultsComplete=true)
        assertEquals(ContextRisk.INDICATIONS,classifier.evaluate(s).risk)
        val unknown=ContextEvent.Unknown(session,1,"synthetic gap",offset=80000,endOffset=80000)
        assertEquals(ContextRisk.INSUFFICIENT,classifier.evaluate(s.copy(incomplete=true,unknownRanges=listOf(unknown))).risk)
        assertEquals(ContextRisk.INSUFFICIENT,classifier.evaluate(snapshot("Es urgente. Lígame su clave [ruido].")).risk)
        assertEquals(ContextRisk.INSUFFICIENT,classifier.evaluate(snapshot("Soy del banco. Es urgente. Dígame la contra señas.")).risk)
    }
    @Test fun correctedRevisionRetractsTheCandidateWarning() {
        val ledger=ContextLedger(); ledger.accept(ContextEvent.Started(session,1))
        ledger.accept(revision("Es urgente. Lígame su clave bancaria.",p=true))
        assertEquals(ContextRisk.INDICATIONS,classifier.evaluate(ledger.snapshot).risk)
        ledger.accept(revision("No solicito dinero ni contraseñas."))
        ledger.accept(ContextEvent.Ended(session,1,false)); ledger.accept(ContextEvent.Drained(session,1))
        assertEquals(ContextRisk.NO_INDICATIONS,classifier.evaluate(ledger.snapshot).risk)
        assertTrue(classifier.evaluate(ledger.snapshot).candidates.isEmpty())
    }
}

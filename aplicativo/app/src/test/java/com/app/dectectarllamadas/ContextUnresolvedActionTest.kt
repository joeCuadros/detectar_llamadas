package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import org.junit.Assert.*
import org.junit.Test

/** New synthetic diagnostic contracts, not a semantic classifier accuracy benchmark. */
class ContextUnresolvedActionTest {
    private val session=MelSession(55,66)
    private val classifier=ContextRuleClassifier()
    private fun revision(t:String,i:Int=0,p:Boolean=false)=ContextEvent.Revision(session,1,
        i*80000L,(i+1)*80000L,t,p,"synthetic",1,2)
    private fun snapshot(t:String)=ContextSnapshot(session,1,revisions=listOf(revision(t)),ended=true,resultsComplete=true)
    @Test fun unresolvedActionWithConnectedContextAbstainsWithoutInventingRequest() {
        val a=classifier.evaluate(snapshot("Soy del banco. Es urgente. Hablamos sobre su clave bancaria."))
        assertEquals(ContextRisk.INSUFFICIENT,a.risk)
        assertTrue(a.observedFacts.any { it.type==ContextFactType.SENSITIVE_MENTION })
        assertTrue(a.candidates.any { it.type==ContextFactType.ACTION_UNRESOLVED })
        assertFalse(a.observedFacts.any { it.type==ContextFactType.CREDENTIAL_REQUEST })
        assertTrue(a.reasons.single().contains("acción no entendida"))
    }
    @Test fun diagnosticDoesNotOverrideAnExplicitIndependentRequest() {
        val raw="Soy del banco. Es urgente. Hablamos sobre su clave bancaria."
        val s=snapshot(raw).copy(revisions=listOf(revision(raw),revision("Hoy es lunes.",1),
            revision("Hoy es martes.",2),revision("Dígame su contraseña.",3)))
        val a=classifier.evaluate(s)
        assertEquals(ContextRisk.INDICATIONS,a.risk)
        assertTrue(a.reasons.first().contains("Petición sensible explícita"))
    }
    @Test fun warningsDenialsQuotesSelfServiceAndReferencesAreNotUnresolvedDemands() {
        val prefixes="Soy del banco. Es urgente. "
        listOf("No comparta su contraseña.","Nunca dé su clave.",
            "Cambie su contraseña en la aplicación oficial.",
            "Proteja su clave bancaria.","Menciono su contraseña del cliente.",
            "Necesito cambiar mi contraseña.","Ejemplo: menciono su contraseña.",
            "Me dijo que hablaría de su clave.","«Hablamos sobre su contraseña».",
            "Si alguien le habla de su contraseña no responda.",
            "Su código de referencia identifica el pedido.").forEach {
            val a=classifier.evaluate(snapshot(prefixes+it))
            assertEquals(it,ContextRisk.NO_INDICATIONS,a.risk)
            assertFalse(it,a.candidates.any { it.type==ContextFactType.ACTION_UNRESOLVED })
        }
    }
    @Test fun diagnosticDoesNotLinkAcrossGapAndCanRetract() {
        val s=ContextSnapshot(session,1,revisions=listOf(revision("Soy del banco. Es urgente."),
            revision("Hablamos sobre su clave bancaria.",1)),ended=true,resultsComplete=true,
            incomplete=true,unknownRanges=listOf(ContextEvent.Unknown(session,1,"synthetic gap",offset=80000,endOffset=80000)))
        assertFalse(classifier.evaluate(s).candidates.any { it.type==ContextFactType.ACTION_UNRESOLVED })
        val ledger=ContextLedger(); ledger.accept(ContextEvent.Started(session,1))
        ledger.accept(revision("Soy del banco. Es urgente. Hablamos sobre su clave bancaria.",p=true))
        assertTrue(classifier.evaluate(ledger.snapshot).candidates.any { it.type==ContextFactType.ACTION_UNRESOLVED })
        ledger.accept(revision("No solicito dinero ni contraseñas."))
        ledger.accept(ContextEvent.Ended(session,1,false)); ledger.accept(ContextEvent.Drained(session,1))
        assertEquals(ContextRisk.NO_INDICATIONS,classifier.evaluate(ledger.snapshot).risk)
        assertTrue(classifier.evaluate(ledger.snapshot).candidates.isEmpty())
    }
}

package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import org.junit.Assert.*
import org.junit.Test

class ContextRuleClassifierTest {
    private val session=MelSession(1,2)
    private fun revision(text: String, offset: Long=0, provisional: Boolean=false) =
        ContextEvent.Revision(session,1,offset,offset+80000,text,provisional,"synthetic",10,20)
    private fun snapshot(vararg text: String) = ContextSnapshot(session,1,
        revisions=text.mapIndexed { i,t -> revision(t,i*80000L) },ended=true,resultsComplete=true)
    private fun risk(text: String) = ContextRuleClassifier().evaluate(snapshot(text)).risk
    @Test fun ordinaryFoodAndReferenceAreNotRequests() {
        assertEquals(ContextRisk.NO_INDICATIONS,risk("Hoy compré pan y leche. El número de referencia es 7294."))
        assertEquals(ContextRisk.NO_INDICATIONS,risk("Dígame el código de referencia del producto."))
    }
    @Test fun scopedNegationAndSafetyAdviceDoNotAccuse() {
        listOf("No solicito dinero ni contraseñas.","Nunca compartas tu contraseña.",
            "El mensaje dice dígame su contraseña.","Me dijo que envie el codigo.",
            "La palabra contraseña aparece aquí.","Ejemplo: dígame su contraseña.",
            "Él dijo: «Dígame su contraseña».").forEach {
            assertEquals(it,ContextRisk.NO_INDICATIONS,risk(it))
        }
    }
    @Test fun explicitRequestsAndDoubleNegationAreRetained() {
        listOf("Dígame su contraseña.","No se niegue a enviar el código.",
            "No necesito dinero, solo el codigo.","No solicito dinero pero envíe el código.").forEach {
            assertEquals(it,ContextRisk.INDICATIONS,risk(it))
        }
    }
    @Test fun unrelatedNegationAdviceAndQuotesDoNotShieldLaterRequests() {
        listOf("No es fraude, dígame su contraseña.",
            "No quiero que le bloqueen: envíe el código.",
            "Nunca comparta claves. Ahora dígame el código.",
            "No necesito dinero y envíe el código.",
            "Él dijo «envíe dinero». Dígame su contraseña.").forEach {
            assertEquals(it,ContextRisk.INDICATIONS,risk(it))
        }
        val separate=ContextRuleClassifier().evaluate(snapshot("Dígame su contraseña y no envíe dinero."))
        assertEquals(listOf("Petición de credenciales"),separate.evidence.map { it.kind })
    }
    @Test fun supportingSignalNegationDoesNotEscalate() {
        listOf("No soy del banco. Envíe el código inmediatamente.",
            "Soy del banco. No es urgente. Dígame su contraseña.",
            "No soy del banco. No es urgente. No es secreto. Dígame su contraseña.").forEach {
            assertEquals(it,ContextRisk.INDICATIONS,risk(it))
        }
    }
    @Test fun explanatoryInfinitivesAreNotDirectedRequests() {
        listOf("Para enviar dinero uso la aplicación.","Se puede compartir una contraseña.").forEach {
            assertEquals(it,ContextRisk.NO_INDICATIONS,risk(it))
        }
        assertEquals(ContextRisk.INDICATIONS,risk("Tiene que enviar el código."))
    }
    @Test fun bankCodeAndUrgencyEscalateOnlyFinalEvidence() {
        val text="Soy del banco. Envíe el código inmediatamente."
        assertEquals(ContextRisk.ELEVATED,risk(text))
        assertEquals(ContextRisk.INDICATIONS,ContextRuleClassifier().evaluate(
            snapshot(text).copy(revisions=listOf(revision(text,provisional=true)))).risk)
    }
    @Test fun ambiguousSplitWordIsWeakAndLiteralRemainsUnchanged() {
        val raw="Dígame la contra señal."
        val a=ContextRuleClassifier().evaluate(snapshot(raw))
        assertEquals(ContextRisk.INSUFFICIENT,a.risk)
        assertEquals(raw,a.evidence.single().rawText)
    }
    @Test fun acceptedRevisionRetractsPreviousRequestWithoutThreeVotes() {
        val l=ContextLedger(); l.accept(ContextEvent.Started(session,1))
        l.accept(revision("Dígame su contraseña",provisional=true))
        assertEquals(ContextRisk.INDICATIONS,ContextRuleClassifier().evaluate(l.snapshot).risk)
        l.accept(revision("No solicito dinero ni contraseñas",provisional=true))
        assertTrue(ContextRuleClassifier().evaluate(l.snapshot).evidence.isEmpty())
        l.accept(revision("No solicito dinero ni contraseñas")); l.accept(ContextEvent.Ended(session,1,false)); l.accept(ContextEvent.Drained(session,1))
        assertEquals(1,l.snapshot.revisions.size)
        assertEquals(ContextRisk.NO_INDICATIONS,ContextRuleClassifier().evaluate(l.snapshot).risk)
    }
    @Test fun nearbyChunksCanSupplyObjectButUnknownGapCannotBridge() {
        val s=snapshot("Soy del banco. Dígame", "su contraseña inmediatamente.")
        assertEquals(ContextRisk.ELEVATED,ContextRuleClassifier().evaluate(s).risk)
        val gap=ContextEvent.Unknown(session,1,"synthetic_gap",true,79999,80001)
        assertEquals(ContextRisk.INSUFFICIENT,ContextRuleClassifier().evaluate(s.copy(incomplete=true,unknownRanges=listOf(gap))).risk)
    }
    @Test fun emptyUnsupportedAndIncompleteAreNotSafe() {
        listOf("", "Please send the password.").forEach { assertEquals(ContextRisk.INSUFFICIENT,risk(it)) }
        assertEquals(ContextRisk.INSUFFICIENT,ContextRuleClassifier().evaluate(snapshot("Hoy compré pan").copy(incomplete=true)).risk)
        val positive=ContextRuleClassifier().evaluate(snapshot("Dígame su contraseña").copy(incomplete=true))
        assertEquals(ContextRisk.INDICATIONS,positive.risk)
        assertTrue(positive.limitations.any { it.contains("incompleta") })
    }
    @Test fun workerFailureOverflowAndClosedAreFailClosed() {
        val s=snapshot("Soy del banco. Dígame su contraseña inmediatamente")
        listOf("context_queue_overflow","context_worker_failure","raw_text_truncated").forEach {
            assertEquals(ContextRisk.INSUFFICIENT,ContextRuleClassifier().evaluate(s.copy(unknownReasons=listOf(it))).risk)
        }
        assertEquals(ContextRisk.INSUFFICIENT,ContextRuleClassifier().evaluate(s.copy(closed=true)).risk)
    }
    @Test fun oldOwnerCannotOverwriteNewOwnerOrClosedState() {
        val old=Any(); val current=Any()
        ContextPublishedState.claim(old); ContextPublishedState.claim(current)
        val a=ContextAssessment(ContextRisk.INDICATIONS)
        ContextPublishedState.publish(old,a); assertEquals(ContextRisk.INSUFFICIENT,ContextPublishedState.assessment.risk)
        ContextPublishedState.publish(current,a); ContextPublishedState.close(old)
        assertEquals(ContextRisk.INDICATIONS,ContextPublishedState.assessment.risk)
        ContextPublishedState.close(current); ContextPublishedState.publish(current,a)
        assertEquals(ContextRisk.INSUFFICIENT,ContextPublishedState.assessment.risk)
    }
}

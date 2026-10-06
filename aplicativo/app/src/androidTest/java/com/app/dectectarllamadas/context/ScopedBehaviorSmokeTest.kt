package com.app.dectectarllamadas.context

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScopedBehaviorSmokeTest {
    @Test fun expandedDirectIndirectPaymentRemoteAndNegativeFamiliesOnAndroid() {
        fun evaluate(text:String):ScopedEvaluation {
            val session=MelSession(8203,1)
            return ScopedSnapshotEvaluator().evaluate(ContextSnapshot(session,1,listOf(
                ContextEvent.Revision(session,1,0,100,text,false,"synthetic",0,0))))
        }
        for(text in listOf("Compárteme tu contraseña.","Necesito que me dictes tu PIN.",
            "Envía dinero a esta billetera externa ahora mismo.","Activa el acceso remoto y no consultes al técnico.")) {
            val result=evaluate(text)
            assertTrue(text,result.behaviorWarnings.isNotEmpty())
            assertFalse(result.automaticAlert)
        }
        for(text in listOf("No te estoy pidiendo que me envíes tu contraseña.",
            "Me dijeron «compárteme tu contraseña».","Nunca me dictes tu PIN.",
            "Activa el acceso remoto, no es urgente."))
            assertTrue(text,evaluate(text).behaviorWarnings.isEmpty())
    }
    @Test fun negatedDeadlineAndConsequenceAreNotCoerciveOnAndroid() {
        val text="Envíame tu correo cuando puedas, no en dos minutos, porque no perderás tu acceso."
        val session=MelSession(8202,1)
        val revision=ContextEvent.Revision(session,1,0,100,text,false,"synthetic",0,0)
        val result=ScopedSnapshotEvaluator().evaluate(ContextSnapshot(session,1,listOf(revision)))
        assertFalse(result.behaviorWarnings.any { it.kind==BehaviorWarningKind.COERCIVE_REQUEST })
        assertFalse(result.automaticAlert)
    }
    @Test fun unknownRequestedObjectCoercionIsVisibleAndSyntheticIdleTimings() {
        val text="Envíame tu glifo antes de dos minutos o perderás el acceso."
        val session=MelSession(8201,1)
        val revision=ContextEvent.Revision(session,1,0,100,text,false,"synthetic",0,0)
        val snapshot=ContextSnapshot(session,1,listOf(revision))
        val evaluator=ScopedSnapshotEvaluator()
        val result=evaluator.evaluate(snapshot)
        assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
        val warning=result.behaviorWarnings.single { it.kind==BehaviorWarningKind.COERCIVE_REQUEST }
        assertEquals(ClauseObject.UNKNOWN,warning.objectType)
        assertFalse(result.automaticAlert)
        warning.evidence.forEach { assertTrue(it.support.span.validFor(text)) }
        repeat(5) { evaluator.evaluate(snapshot) }
        val samples=LongArray(30) { val begin=System.nanoTime();evaluator.evaluate(snapshot);System.nanoTime()-begin }.sorted()
        Log.i("BehaviorSmoke","behavior_idle_p50_ns=${samples[15]} behavior_idle_p95_ns=${samples[28]} workload=one_synthetic_unknown_object_coercion warm_not_cold_not_live_not_e2e")
    }
}

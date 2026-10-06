package com.app.dectectarllamadas.context

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.app.dectectarllamadas.asr.MelSession
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic-only idle rule timing: no microphone, calls, cloud, VAD or Whisper invocation. */
@RunWith(AndroidJUnit4::class)
class ContextRulesSmokeTest {
    private val session=MelSession(123,456)
    private fun revision(text: String, provisional: Boolean) = ContextEvent.Revision(
        session,1,0,80000,text,provisional,"synthetic",1,2)
    private fun waitFor(check: () -> Boolean) {
        val deadline=System.nanoTime()+3_000_000_000L
        while(!check() && System.nanoTime()<deadline) Thread.sleep(5)
        assertTrue("Synthetic worker state timed out",check())
    }
    @Test fun syntheticReplaceRetractAndIdleRuleTiming() {
        val worker=ContextWorker()
        try {
            worker.submit(ContextEvent.Started(session,1))
            worker.submit(revision("Dígame su contraseña",true))
            waitFor { ContextPublishedState.assessment.risk==ContextRisk.INDICATIONS }
            worker.submit(revision("No solicito dinero ni contraseñas",false))
            worker.submit(ContextEvent.Ended(session,1,false)); worker.submit(ContextEvent.Drained(session,1))
            waitFor { ContextPublishedState.assessment.risk==ContextRisk.NO_INDICATIONS }
            assertEquals(1,worker.snapshot.revisions.size)
            val classifier=ContextRuleClassifier()
            // Fixed bounded synthetic workload, not a model accuracy benchmark or concurrent ASR latency.
            val snapshot=ContextSnapshot(session,1,revisions=(0 until 16).map { i ->
                revision("Soy del banco. Envíe el código inmediatamente.",false).copy(
                    offset=i*80000L,endOffset=(i+1)*80000L)
            },ended=true,resultsComplete=true)
            repeat(30) { classifier.evaluate(snapshot) }
            val durations=LongArray(200) {
                val start=System.nanoTime(); val result=classifier.evaluate(snapshot)
                assertEquals(ContextRisk.ELEVATED,result.risk)
                System.nanoTime()-start
            }.sorted()
            Log.i("ContextRulesProbe","scope=idle_synthetic_rules_only revisions=16 warmup=30 count=200 p50_ns=${durations[99]} p95_ns=${durations[189]}")
        } finally { worker.close(); assertTrue(worker.awaitClosed(3000)) }
        assertEquals(ContextRisk.INSUFFICIENT,ContextPublishedState.assessment.risk)
    }
}

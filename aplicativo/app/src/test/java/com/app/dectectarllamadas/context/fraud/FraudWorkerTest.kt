package com.app.dectectarllamadas.context.fraud

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextSnapshot
import com.app.dectectarllamadas.context.ContextWorker
import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class FraudWorkerTest {
    private val session=MelSession(1,1)
    private val fraudText="Le habla el área de seguridad del banco. Su cuenta será bloqueada hoy, dígame el código que le llegó."
    private fun revision(text: String, provisional: Boolean=false)=ContextEvent.Revision(session,1,0,100,text,provisional,"test",0,0)
    private fun snapshot(text: String)=ContextSnapshot(session,1,listOf(revision(text)))
    private fun waitFor(test: ()->Boolean) { val limit=System.nanoTime()+3_000_000_000;while(!test() && System.nanoTime()<limit) Thread.sleep(5);assertTrue(test()) }
    private fun fraudWarningPublished()=FraudPublishedState.value.evaluation.behaviorWarnings.any { it.kind==BehaviorWarningKind.CONTEXTUAL_FRAUD_PATTERN }

    @Test fun staleOwnersAndLateSequencesRejected() {
        val a=Any();val b=Any()
        FraudPublishedState.claim(a);assertTrue(FraudPublishedState.reserve(a,1))
        assertTrue(FraudPublishedState.reserve(a,2))
        assertFalse(FraudPublishedState.publish(a,FraudPublication(1)))
        FraudPublishedState.claim(b)
        assertFalse(FraudPublishedState.publish(a,FraudPublication(2)))
        assertTrue(FraudPublishedState.reserve(b,1));assertTrue(FraudPublishedState.publish(b,FraudPublication(1)))
        FraudPublishedState.close(b,2,0)
        assertTrue(FraudPublishedState.value.stopped)
    }

    @Test fun defaultEvaluationIsEmptyAndFraudWarningIsFirst() {
        val fraud=FraudWorker();val worker=ContextWorker(fraudWorker=fraud)
        try {
            worker.submit(ContextEvent.Started(session,1));worker.submit(revision(fraudText))
            waitFor { fraudWarningPublished() }
            val published=FraudPublishedState.value
            assertEquals(BehaviorWarningKind.CONTEXTUAL_FRAUD_PATTERN,published.evaluation.behaviorWarnings.first().kind)
            assertTrue(published.evaluation.decisions.isEmpty())
            assertNotEquals(FraudTrafficLight.GREEN,published.trafficLight)
            assertTrue(published.fraudPatterns.isNotEmpty())
        } finally { worker.close();worker.awaitClosed(3000);fraud.awaitClosed(3000) }
    }

    @Test fun customEvaluationWarningsFollowTheFraudWarning() {
        val extra=ScopedBehaviorWarning(BehaviorWarningKind.PAYMENT_PRESSURE,"extra","detail",false,
            ClauseAction.UNKNOWN,ClauseObject.UNKNOWN,emptyList())
        val fraud=FraudWorker(evaluate={ FraudWorker.empty().copy(behaviorWarnings=listOf(extra)) })
        try {
            assertTrue(fraud.offer(snapshot(fraudText)))
            waitFor { fraudWarningPublished() }
            val warnings=FraudPublishedState.value.evaluation.behaviorWarnings
            assertEquals(BehaviorWarningKind.CONTEXTUAL_FRAUD_PATTERN,warnings.first().kind)
            assertEquals(extra,warnings[1])
        } finally { fraud.close();fraud.awaitClosed(3000) }
    }

    @Test fun slowEvaluationDoesNotBlockLedger() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val fraud=FraudWorker(evaluate={ entered.countDown();release.await(3,TimeUnit.SECONDS);FraudWorker.empty() })
        val worker=ContextWorker(fraudWorker=fraud)
        try {
            worker.submit(ContextEvent.Started(session,1));assertTrue(entered.await(2,TimeUnit.SECONDS))
            worker.submit(revision("Envíame tu contraseña por este chat para validar tu acceso."))
            waitFor { worker.snapshot.revisions.size==1 }
            assertEquals("Envíame tu contraseña por este chat para validar tu acceso.",worker.snapshot.revisions[0].rawText)
        } finally { release.countDown();worker.close();assertTrue(worker.awaitClosed(3000));fraud.awaitClosed(3000) }
    }

    @Test fun evaluationFailureAbstainsButStillPublishesFraudEvidence() {
        val fraud=FraudWorker(evaluate={ throw IllegalStateException("private-sentinel") })
        val worker=ContextWorker(fraudWorker=fraud)
        try {
            worker.submit(ContextEvent.Started(session,1));worker.submit(revision(fraudText))
            waitFor { worker.snapshot.revisions.size==1 && fraud.errors>0 && fraudWarningPublished() }
            assertEquals(fraudText,worker.snapshot.revisions[0].rawText)
            assertEquals(ScopedDecisionState.INSUFFICIENT,FraudPublishedState.value.evaluation.state)
            assertTrue(FraudPublishedState.value.evaluation.incomplete)
        } finally { worker.close();worker.awaitClosed(3000);fraud.awaitClosed(3000) }
    }

    @Test fun queueOverflowAbstainsAndCloseIsNonblocking() {
        val fraud=FraudWorker(capacity=1,startImmediately=false)
        assertTrue(fraud.offer(snapshot("Dime tu código postal.")))
        assertFalse(fraud.offer(snapshot("Envíame tu contraseña.")))
        assertEquals(ScopedDecisionState.INSUFFICIENT,FraudPublishedState.value.evaluation.state)
        assertEquals(FraudTrafficLight.GREEN,FraudPublishedState.value.trafficLight)
        val begin=System.nanoTime();fraud.close();assertTrue(System.nanoTime()-begin<100_000_000)
        fraud.start();assertTrue(fraud.awaitClosed(3000))
        assertTrue(FraudPublishedState.value.stopped)
    }

    @Test fun oversizedSnapshotsAreRejected() {
        val fraud=FraudWorker(startImmediately=false)
        assertFalse(fraud.offer(snapshot("a".repeat(16001))))
        assertEquals(ScopedDecisionState.INSUFFICIENT,FraudPublishedState.value.evaluation.state)
        fraud.close();fraud.start();fraud.awaitClosed(3000)
    }

    @Test fun oldGenerationCannotReplaceCurrentSnapshot() {
        val fraud=FraudWorker(startImmediately=false)
        assertTrue(fraud.offer(snapshot("Dime tu código postal.")))
        assertFalse(fraud.offer(snapshot("Envíame tu contraseña.").copy(generation=0)))
        fraud.close();fraud.start();fraud.awaitClosed(3000)
    }

    @Test fun inflightCloseCannotResurrectPublishedResult() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val fraud=FraudWorker(evaluate={ entered.countDown();release.await(3,TimeUnit.SECONDS);FraudWorker.empty() })
        fraud.offer(snapshot(fraudText));assertTrue(entered.await(2,TimeUnit.SECONDS))
        val begin=System.nanoTime();fraud.close();assertTrue(System.nanoTime()-begin<100_000_000)
        release.countDown();assertTrue(fraud.awaitClosed(3000))
        assertTrue(FraudPublishedState.value.stopped)
        assertEquals(FraudTrafficLight.GREEN,FraudPublishedState.value.trafficLight)
        assertFalse(fraudWarningPublished())
    }
}

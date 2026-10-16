package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import com.app.dectectarllamadas.context.fraud.FraudPublication
import com.app.dectectarllamadas.context.fraud.FraudPublishedState
import com.app.dectectarllamadas.context.fraud.FraudTrafficLight
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Publisher contract tests; no Android Main/UI timing or ASR speed claim. */
class PublishedStateFlowTest {
    private fun red(sequence: Long)=FraudPublication(sequence,trafficLight=FraudTrafficLight.RED)

    @Test fun fraudPublicationWakesIndependentObserversWithoutPolling() = runBlocking {
        val owner=Any(); FraudPublishedState.claim(owner)
        val one=async(start=CoroutineStart.UNDISPATCHED) {
            withTimeout(2000) { FraudPublishedState.updates.drop(1).first() }
        }
        val two=async(start=CoroutineStart.UNDISPATCHED) {
            withTimeout(2000) { FraudPublishedState.updates.drop(1).first() }
        }
        val value=red(1)
        assertTrue(FraudPublishedState.reserve(owner,1)); FraudPublishedState.publish(owner,value)
        assertEquals(value,one.await()); assertEquals(value,two.await())
        assertEquals(value,FraudPublishedState.value)
        FraudPublishedState.close(owner,2,0)
    }

    @Test fun lateObserverGetsLatestAndCancelledObserverStops() = runBlocking {
        val owner=Any(); FraudPublishedState.claim(owner)
        val value=red(1)
        FraudPublishedState.reserve(owner,1); FraudPublishedState.publish(owner,value)
        assertEquals(value,FraudPublishedState.updates.first())
        val seen=mutableListOf<FraudPublication>()
        val observer=launch(start=CoroutineStart.UNDISPATCHED) {
            FraudPublishedState.updates.collect { seen += it }
        }
        observer.cancelAndJoin()
        FraudPublishedState.close(owner,2,0); yield()
        assertEquals(listOf(value),seen)
    }

    @Test fun supersededAndClosedOwnersCannotReplaceObservableSnapshot() = runBlocking {
        val old=Any();val current=Any()
        FraudPublishedState.claim(old);FraudPublishedState.claim(current)
        assertFalse(FraudPublishedState.reserve(old,1))
        FraudPublishedState.publish(old,red(1))
        assertEquals(FraudPublication(),FraudPublishedState.updates.value)
        FraudPublishedState.reserve(current,1)
        FraudPublishedState.publish(current,red(1));FraudPublishedState.close(old,2,0)
        assertEquals(red(1),FraudPublishedState.updates.value)
        FraudPublishedState.close(current,2,0)
        val stopped=FraudPublishedState.updates.value
        assertTrue(stopped.stopped)
        FraudPublishedState.publish(current,red(2))
        assertEquals(stopped,FraudPublishedState.updates.first())
    }

    @Test fun asrWorkerPublishesRecognizerResultWithoutUiTimer() = runBlocking {
        val root=Files.createTempDirectory("asr-published-flow").toFile()
        root.resolve("models").mkdir();root.resolve("models/ggml-base.bin").writeText("synthetic fixture")
        val closed=CountDownLatch(1)
        val worker=WhisperAsrWorker(root) { object:FeatureRecognizer {
            override fun transcribe(mel:FloatArray,realFrames:Int)="synthetic ui revision"
            override fun close() { closed.countDown() }
        } }
        try {
            val result=async(start=CoroutineStart.UNDISPATCHED) {
                withTimeout(4000) { WhisperAsrWorker.statusUpdates.first { it.text=="synthetic ui revision" } }
            }
            val session=MelSession(991,992)
            worker.accept(MelEvent.Started(session))
            worker.accept(MelEvent.Window(session,0,1000,FloatArray(240000),false))
            assertEquals("synthetic ui revision",result.await().text)
            assertEquals(WhisperAsrWorker.status,WhisperAsrWorker.statusUpdates.value)
        } finally {
            worker.close();assertTrue(closed.await(4,TimeUnit.SECONDS));root.deleteRecursively()
        }
    }
}

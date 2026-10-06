package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import com.app.dectectarllamadas.context.*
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
    @Test fun contextPublicationWakesIndependentObserversWithoutPolling() = runBlocking {
        val owner=Any(); ContextPublishedState.claim(owner)
        val one=async(start=CoroutineStart.UNDISPATCHED) {
            withTimeout(2000) { ContextPublishedState.assessmentUpdates.drop(1).first() }
        }
        val two=async(start=CoroutineStart.UNDISPATCHED) {
            withTimeout(2000) { ContextPublishedState.assessmentUpdates.drop(1).first() }
        }
        val value=ContextAssessment(ContextRisk.INDICATIONS)
        ContextPublishedState.publish(owner,value)
        assertEquals(value,one.await()); assertEquals(value,two.await())
        assertEquals(value,ContextPublishedState.assessment)
        ContextPublishedState.close(owner)
    }

    @Test fun lateObserverGetsLatestAndCancelledObserverStops() = runBlocking {
        val owner=Any(); ContextPublishedState.claim(owner)
        val value=ContextAssessment(ContextRisk.INDICATIONS)
        ContextPublishedState.publish(owner,value)
        assertEquals(value,ContextPublishedState.assessmentUpdates.first())
        val seen=mutableListOf<ContextAssessment>()
        val observer=launch(start=CoroutineStart.UNDISPATCHED) {
            ContextPublishedState.assessmentUpdates.collect { seen += it }
        }
        observer.cancelAndJoin()
        ContextPublishedState.close(owner); yield()
        assertEquals(listOf(value),seen)
    }

    @Test fun supersededAndClosedOwnersCannotReplaceObservableSnapshot() = runBlocking {
        val old=Any();val current=Any()
        ContextPublishedState.claim(old);ContextPublishedState.claim(current)
        val value=ContextAssessment(ContextRisk.INDICATIONS)
        ContextPublishedState.publish(old,value)
        assertEquals(ContextAssessment(),ContextPublishedState.assessmentUpdates.value)
        ContextPublishedState.publish(current,value);ContextPublishedState.close(old)
        assertEquals(value,ContextPublishedState.assessmentUpdates.value)
        ContextPublishedState.close(current)
        val stopped=ContextPublishedState.assessmentUpdates.value
        ContextPublishedState.publish(current,value)
        assertEquals(stopped,ContextPublishedState.assessmentUpdates.first())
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

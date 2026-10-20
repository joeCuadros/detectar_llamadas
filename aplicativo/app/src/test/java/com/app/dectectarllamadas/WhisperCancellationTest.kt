package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import com.app.dectectarllamadas.context.ContextWorker
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** In-flight provisionals are never cancelled by newer windows; only stale generations are. */
class WhisperCancellationTest {
    // Provisional mel differs from the final's so a final is a real re-run,
    // not the identical-window reuse path (covered by WhisperReuseTest).
    private fun window(frames: Int, provisional: Boolean, offset: Long = 0) =
        MelEvent.Window(MelSession(1,1),offset,frames,FloatArray(240000) { if(provisional) 0.1f else 0f },false,provisional)
    private fun root(): File = Files.createTempDirectory("whisper-schedule").toFile().also {
        it.resolve("models").mkdirs(); it.resolve("models/ggml-base.bin").writeText("fixture")
    }
    private fun metrics(root: File, lines: Int): String {
        val deadline = System.currentTimeMillis()+3000
        var saved = ""
        while(System.currentTimeMillis()<deadline) {
            saved = root.resolve("diagnostics").listFiles()?.joinToString("\n") { it.readText() } ?: ""
            if(saved.lines().count { it.contains("\"job_id\"") }>=lines) break
            Thread.sleep(10)
        }
        return saved
    }
    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis()+5000
        while(!condition()) { assertTrue("timeout: ${WhisperAsrWorker.status}",System.currentTimeMillis()<deadline); Thread.sleep(10) }
    }
    @Test fun pauseAndGapPreservePendingAndActiveFinalsAndExactContextUnknownRange() {
        val root = root()
        val provisionalEntered = CountDownLatch(1); val releaseProvisional = CountDownLatch(1)
        val finalEntered = CountDownLatch(1); val releaseFinal = CountDownLatch(1)
        val closed = CountDownLatch(1); val cancellationCount = AtomicLong(0)
        val context = ContextWorker()
        val worker = WhisperAsrWorker(root,context) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = error("Cancellable adapter expected")
            override fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
                return when(jobId) {
                    1L -> {
                        provisionalEntered.countDown(); check(releaseProvisional.await(5,TimeUnit.SECONDS))
                        WhisperResult("provisional-text")
                    }
                    2L -> {
                        finalEntered.countDown(); check(releaseFinal.await(5,TimeUnit.SECONDS))
                        WhisperResult("before-gap")
                    }
                    3L -> WhisperResult("after-gap")
                    else -> error("Unexpected duplicate work")
                }
            }
            override fun cancelThrough(jobId: Long) { cancellationCount.incrementAndGet() }
            override fun close() { closed.countDown() }
        } }
        try {
            val session = MelSession(1,1)
            worker.accept(MelEvent.Started(session))
            worker.accept(window(1000,true)); assertTrue(provisionalEntered.await(5,TimeUnit.SECONDS))
            worker.accept(window(1000,false)) // Pause flush queues the real prefix final behind the provisional.
            worker.accept(MelEvent.Incomplete(session,"pause",80000,80000))
            assertEquals(0L,cancellationCount.get())
            releaseProvisional.countDown()
            assertTrue(finalEntered.await(5,TimeUnit.SECONDS))
            worker.accept(MelEvent.Incomplete(session,"source_gap",80000,160000))
            worker.accept(window(200,false,160000))
            worker.accept(MelEvent.Ended(session,true))
            // Neither pause nor actual gap invalidates queued/active real finals.
            assertEquals(0L,cancellationCount.get())
            releaseFinal.countDown()
            val deadline = System.currentTimeMillis()+5000
            while(!context.snapshot.resultsComplete && System.currentTimeMillis()<deadline) Thread.sleep(10)
            assertTrue(context.snapshot.resultsComplete)
            assertTrue(context.snapshot.incomplete)
            assertEquals(1L,context.snapshot.generation)
            assertEquals(listOf(0L to 80000L,160000L to 176000L),
                context.snapshot.revisions.map { it.offset to it.endOffset })
            assertTrue(context.snapshot.revisions.none { it.provisional })
            assertTrue(context.snapshot.unknownRanges.any { it.reason=="pause" && it.offset==80000L && it.endOffset==80000L })
            assertTrue(context.snapshot.unknownRanges.any { it.reason=="source_gap" && it.offset==80000L && it.endOffset==160000L })
            val text = WhisperAsrWorker.status.text
            assertEquals(1,Regex("before-gap").findAll(text).count())
            assertEquals(1,Regex("after-gap").findAll(text).count())
            assertFalse(text.contains("provisional-text"))
            assertEquals(0L,cancellationCount.get())
        } finally {
            releaseProvisional.countDown(); releaseFinal.countDown(); worker.close()
            assertTrue(closed.await(5,TimeUnit.SECONDS)); context.close(); assertTrue(context.awaitClosed(5000))
            root.deleteRecursively()
        }
    }
    @Test fun inFlightProvisionalCompletesAndPublishesWhenNewerProvisionalArrives() {
        val root = root(); val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val cancellations = AtomicLong(0)
        val context = ContextWorker()
        val worker = WhisperAsrWorker(root,context) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = error("Cancellable adapter expected")
            override fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
                if(realFrames==500) { entered.countDown(); check(release.await(5,TimeUnit.SECONDS)) }
                return WhisperResult("snapshot $realFrames")
            }
            override fun cancelThrough(jobId: Long) { cancellations.incrementAndGet() }
            override fun close() { closed.countDown() }
        } }
        try {
            worker.accept(MelEvent.Started(MelSession(1,1)))
            worker.accept(window(500,true)); assertTrue(entered.await(5,TimeUnit.SECONDS))
            worker.accept(window(1000,true))
            assertEquals(0L,cancellations.get())
            release.countDown()
            await { WhisperAsrWorker.status.text.contains("snapshot 1000") }
            val first = metrics(root,2).lines().single { it.contains("\"frames\":500,") }
            assertTrue(first.contains("\"accepted\":true")); assertTrue(first.contains("\"cancelled\":false"))
            assertEquals(0L,cancellations.get())
        } finally {
            release.countDown(); worker.close(); assertTrue(closed.await(5,TimeUnit.SECONDS))
            context.close(); assertTrue(context.awaitClosed(5000)); root.deleteRecursively()
        }
    }
    @Test fun newestPendingProvisionalReplacesOlderPendingOne() {
        val root = root(); val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val calls = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = error("Cancellable adapter expected")
            override fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
                calls.add(realFrames)
                if(calls.size==1) { entered.countDown(); check(release.await(5,TimeUnit.SECONDS)) }
                return WhisperResult("snapshot $realFrames")
            }
            override fun close() { closed.countDown() }
        } }
        try {
            worker.accept(MelEvent.Started(MelSession(1,1)))
            worker.accept(window(500,true)); assertTrue(entered.await(5,TimeUnit.SECONDS))
            worker.accept(window(1000,true))
            worker.accept(window(2000,true))
            worker.accept(window(1500,true)) // An older snapshot never replaces a newer pending one.
            release.countDown()
            await { WhisperAsrWorker.status.text.contains("snapshot 2000") }
            Thread.sleep(100)
            assertEquals(listOf(500,2000),calls.toList())
        } finally { release.countDown(); worker.close(); assertTrue(closed.await(5,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
    @Test fun newerWindowProvisionalReplacesPendingProvisionalOfOlderWindow() {
        val root = root(); val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val calls = java.util.Collections.synchronizedList(mutableListOf<Long>())
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = error("Cancellable adapter expected")
            override fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
                calls.add(jobId)
                if(calls.size==1) { entered.countDown(); check(release.await(5,TimeUnit.SECONDS)) }
                return WhisperResult("job $jobId")
            }
            override fun close() { closed.countDown() }
        } }
        try {
            worker.accept(MelEvent.Started(MelSession(1,1)))
            worker.accept(window(2000,false)); assertTrue(entered.await(5,TimeUnit.SECONDS))
            worker.accept(window(1000,true,160000))
            worker.accept(window(500,true,320000))
            release.countDown()
            await { WhisperAsrWorker.status.text.contains("job 3") }
            Thread.sleep(100)
            assertEquals(listOf(1L,3L),calls.toList())
        } finally { release.countDown(); worker.close(); assertTrue(closed.await(5,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
    @Test fun finalRunsAfterInFlightProvisionalAndSupersedesOnlyThePendingOne() {
        val root = root(); val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val cancellations = AtomicLong(0)
        val calls = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = error("Cancellable adapter expected")
            override fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
                calls.add(realFrames)
                if(realFrames==1000) { entered.countDown(); check(release.await(5,TimeUnit.SECONDS)) }
                return WhisperResult(if(realFrames==2500) "final-only" else "snapshot $realFrames")
            }
            override fun cancelThrough(jobId: Long) { cancellations.incrementAndGet() }
            override fun close() { closed.countDown() }
        } }
        try {
            worker.accept(MelEvent.Started(MelSession(1,1)))
            worker.accept(window(1000,true)); assertTrue(entered.await(5,TimeUnit.SECONDS))
            worker.accept(window(2000,true))
            worker.accept(window(2500,false)); worker.accept(MelEvent.Ended(MelSession(1,1),false))
            assertEquals(0L,cancellations.get())
            release.countDown()
            await { WhisperAsrWorker.status.message.contains("final disponible") }
            assertEquals("final-only",WhisperAsrWorker.status.text)
            assertFalse(WhisperAsrWorker.status.incomplete)
            assertEquals(listOf(1000,2500),calls.toList())
            val saved = metrics(root,2)
            assertFalse(saved.contains("\"cancelled\":true")); assertFalse(saved.contains("\"failed\":true"))
            assertFalse(saved.contains("final-only"))
        } finally { release.countDown(); worker.close(); assertTrue(closed.await(5,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
    @Test fun discontinuityStillCancelsStaleInFlightProvisional() {
        val root = root(); val entered = CountDownLatch(1); val abort = CountDownLatch(1); val closed = CountDownLatch(1)
        val cancelledId = AtomicLong(0)
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = error("Cancellable adapter expected")
            override fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
                if(jobId==1L) {
                    entered.countDown(); check(abort.await(5,TimeUnit.SECONDS))
                    throw WhisperInferenceCancelledException("stale generation")
                }
                return WhisperResult("after discontinuity")
            }
            override fun cancelThrough(jobId: Long) { cancelledId.set(jobId); abort.countDown() }
            override fun close() { closed.countDown() }
        } }
        try {
            val session = MelSession(1,1)
            worker.accept(MelEvent.Started(session))
            worker.accept(window(1000,true)); assertTrue(entered.await(5,TimeUnit.SECONDS))
            worker.accept(MelEvent.Discontinuity(session,"reset"))
            assertEquals(1L,cancelledId.get())
            worker.accept(window(500,false,400000))
            await { WhisperAsrWorker.status.text.contains("after discontinuity") }
            assertTrue(metrics(root,2).contains("\"cancelled\":true"))
        } finally { abort.countDown(); worker.close(); assertTrue(closed.await(5,TimeUnit.SECONDS)); root.deleteRecursively() }
    }

    @Test fun newerWindowDoesNotCancelAnActiveFinal() {
        val root = root()
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val cancellations = AtomicLong(0)
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int): String {
                if(realFrames==2000) { entered.countDown(); check(release.await(5,TimeUnit.SECONDS)) }
                return "retained-final"
            }
            override fun cancelThrough(jobId: Long) { cancellations.incrementAndGet() }
            override fun close() { closed.countDown() }
        } }
        try {
            worker.accept(MelEvent.Started(MelSession(1,1)))
            worker.accept(window(2000,false)); assertTrue(entered.await(5,TimeUnit.SECONDS))
            worker.accept(window(1000,true,160000))
            assertEquals(0L,cancellations.get())
        } finally { release.countDown(); worker.close(); assertTrue(closed.await(5,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
}

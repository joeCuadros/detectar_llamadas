package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import com.app.dectectarllamadas.context.ContextWorker
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class WhisperCancellationTest {
    // Provisional mel differs from the final's so superseding is a real cancellation,
    // not the identical-window reuse path (covered by WhisperReuseTest).
    private fun window(frames: Int, provisional: Boolean, offset: Long = 0) =
        MelEvent.Window(MelSession(1,1),offset,frames,FloatArray(240000) { if(provisional) 0.1f else 0f },false,provisional)
    @Test fun pauseAndGapPreservePendingAndActiveFinalsAndExactContextUnknownRange() {
        val root = Files.createTempDirectory("whisper-pause-gap").toFile()
        root.resolve("models").mkdirs(); root.resolve("models/ggml-base.bin").writeText("fixture")
        val provisionalEntered = CountDownLatch(1); val abortProvisional = CountDownLatch(1)
        val finalEntered = CountDownLatch(1); val releaseFinal = CountDownLatch(1)
        val closed = CountDownLatch(1); val cancellationCount = AtomicLong(0)
        val context = ContextWorker()
        val worker = WhisperAsrWorker(root,context) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = error("Cancellable adapter expected")
            override fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
                return when(jobId) {
                    1L -> {
                        provisionalEntered.countDown(); check(abortProvisional.await(5,TimeUnit.SECONDS))
                        throw WhisperInferenceCancelledException("pause final superseded provisional")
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
            worker.accept(window(1000,false)) // Pause flush queues real prefix final, cancels old provisional.
            worker.accept(MelEvent.Incomplete(session,"pause",80000,80000))
            // Hold old inference until after pause: proves its successor final
            // survives while still pending, rather than relying on scheduling luck.
            assertEquals(1L,cancellationCount.get())
            abortProvisional.countDown()
            assertTrue(finalEntered.await(5,TimeUnit.SECONDS))
            worker.accept(MelEvent.Incomplete(session,"source_gap",80000,160000))
            worker.accept(window(200,false,160000))
            worker.accept(MelEvent.Ended(session,true))
            // Neither pause nor actual gap invalidates queued/active real finals.
            assertEquals(1L,cancellationCount.get())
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
            assertEquals(1L,cancellationCount.get())
        } finally {
            abortProvisional.countDown(); releaseFinal.countDown(); worker.close()
            assertTrue(closed.await(5,TimeUnit.SECONDS)); context.close(); assertTrue(context.awaitClosed(5000))
            root.deleteRecursively()
        }
    }
    @Test fun supersededProvisionalIsCancelledWithoutPublishingPartialTextOrQualityFailure() {
        val root = Files.createTempDirectory("whisper-cancel").toFile()
        root.resolve("models").mkdirs(); root.resolve("models/ggml-base.bin").writeText("fixture")
        val entered = CountDownLatch(1); val abort = CountDownLatch(1); val closed = CountDownLatch(1)
        val cancelledId = AtomicLong(0)
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = "final-only"
            override fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
                if(realFrames==1000) {
                    entered.countDown(); check(abort.await(5,TimeUnit.SECONDS))
                    throw WhisperInferenceCancelledException("superseded")
                }
                check(jobId>cancelledId.get())
                return WhisperResult("final-only")
            }
            override fun cancelThrough(jobId: Long) { cancelledId.set(jobId); abort.countDown() }
            override fun close() { closed.countDown() }
        } }
        try {
            worker.accept(MelEvent.Started(MelSession(1,1)))
            worker.accept(window(1000,true)); assertTrue(entered.await(5,TimeUnit.SECONDS))
            worker.accept(window(2000,false)); worker.accept(MelEvent.Ended(MelSession(1,1),false))
            val deadline = System.currentTimeMillis()+5000
            while(!WhisperAsrWorker.status.message.contains("final disponible") && System.currentTimeMillis()<deadline)
                Thread.sleep(10)
            assertEquals("final-only",WhisperAsrWorker.status.text)
            assertFalse(WhisperAsrWorker.status.incomplete)
            assertTrue(cancelledId.get()>0)
            val metricsDeadline = System.currentTimeMillis()+3000
            var saved = ""
            while(System.currentTimeMillis()<metricsDeadline) {
                saved = root.resolve("diagnostics").listFiles()?.joinToString("\n") { it.readText() } ?: ""
                if(saved.lines().count { it.contains("\"job_id\"") }>=2) break
                Thread.sleep(10)
            }
            assertTrue(saved.contains("\"cancelled\":true"))
            assertFalse(saved.contains("\"failed\":true"))
            assertFalse(saved.contains("final-only"))
        } finally { worker.close(); assertTrue(closed.await(5,TimeUnit.SECONDS)); root.deleteRecursively() }
    }

    @Test fun newerWindowDoesNotCancelAnActiveFinal() {
        val root = Files.createTempDirectory("whisper-final-guard").toFile()
        root.resolve("models").mkdirs(); root.resolve("models/ggml-base.bin").writeText("fixture")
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

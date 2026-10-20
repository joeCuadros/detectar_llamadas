package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class WhisperWorkerTest {
    @Test fun provisionalRevisionsReplaceAndFinalCommitsOnlyOnce() {
        val root = Files.createTempDirectory("whisper-progress").toFile()
        root.resolve("models").mkdir(); root.resolve("models/ggml-tiny.bin").writeText("fixture")
        val closed = CountDownLatch(1)
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = "revision $realFrames"
            override fun close() { closed.countDown() }
        } }
        try {
            val key = MelSession(2,1); worker.accept(MelEvent.Started(key))
            for(frames in listOf(1000,2000)) {
                worker.accept(MelEvent.Window(key,0,frames,FloatArray(240000),false,true))
                await { WhisperAsrWorker.status.text.contains("revision $frames") }
                assertTrue(WhisperAsrWorker.status.message.contains("PROVISIONAL"))
            }
            assertFalse(WhisperAsrWorker.status.text.contains("revision 1000"))
            worker.accept(MelEvent.Window(key,0,3000,FloatArray(240000),false))
            worker.accept(MelEvent.Ended(key,false))
            await { root.resolve("transcripts").listFiles()?.any { it.extension=="txt" && runCatching { it.readText().contains("final=true") }.getOrDefault(false) } == true }
            val text = WhisperAsrWorker.status.text
            assertEquals("revision 3000",text); assertFalse(WhisperAsrWorker.status.incomplete)
            worker.accept(MelEvent.Window(key,0,3000,FloatArray(240000),false))
            assertEquals(text,WhisperAsrWorker.status.text)
        } finally { worker.close(); assertTrue(closed.await(4,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
    @Test fun cumulativePendingCoalescesToFinalAndEosDoesNotCancelIt() = boundedProgression(false)
    @Test fun twoPendingFinalsSurviveEosWithoutOmittingTail() = boundedProgression(true)
    private fun boundedProgression(collision: Boolean) {
        val root = Files.createTempDirectory("whisper-coalesce").toFile()
        root.resolve("models").mkdir(); root.resolve("models/ggml-tiny.bin").writeText("fixture")
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val calls = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int): String {
                calls.add(realFrames)
                if(calls.size==1) { entered.countDown(); assertTrue(release.await(4,TimeUnit.SECONDS)) }
                return "revision $realFrames"
            }
            override fun transcribeDetailed(mel: FloatArray,realFrames: Int) =
                WhisperResult(transcribe(mel,realFrames),realFrames/100,-0.25,0.05)
            override fun close() { closed.countDown() }
        } }
        try {
            val key = MelSession(3,1); worker.accept(MelEvent.Started(key))
            worker.accept(MelEvent.Window(key,0,1000,FloatArray(240000),false,true))
            assertTrue(entered.await(4,TimeUnit.SECONDS))
            worker.accept(MelEvent.Window(key,0,2000,FloatArray(240000),false,true))
            worker.accept(MelEvent.Window(key,0,3000,FloatArray(240000),false))
            worker.accept(MelEvent.Window(key,240000,1000,FloatArray(240000),false,true))
            assertFalse(WhisperAsrWorker.status.incomplete) // A skipped provisional is not lost final evidence.
            if(collision) worker.accept(MelEvent.Window(key,240000,500,FloatArray(240000),false))
            worker.accept(MelEvent.Ended(key,false)); release.countDown()
            await { root.resolve("transcripts").listFiles()?.any { it.extension=="txt" && runCatching { it.readText().contains("final=true") }.getOrDefault(false) } == true }
            assertEquals(if(collision) listOf(1000,3000,500) else listOf(1000,3000),calls.toList())
            assertTrue(WhisperAsrWorker.status.text.contains("revision 3000"))
            assertFalse(WhisperAsrWorker.status.text.contains("revision 1000"))
            assertFalse(WhisperAsrWorker.status.incomplete)
            if(collision) assertTrue(WhisperAsrWorker.status.text.contains("revision 500"))
            await { root.resolve("diagnostics").listFiles()?.any { it.extension=="jsonl" && it.readText().contains("\"is_provisional\":false") } == true }
            val metrics = root.resolve("diagnostics").listFiles()!!.single { it.extension=="jsonl" }.readText()
            assertTrue(metrics.contains("\"is_provisional\":true")); assertTrue(metrics.contains("\"revision_frames\":3000"))
            assertTrue(metrics.contains("\"quality_calibrated\":false"))
            assertTrue(metrics.contains("\"mean_text_logprob\":-0.25"))
            assertTrue(metrics.contains("\"no_speech_prob_max\":null"))
            assertTrue(metrics.contains("\"no_speech_available\":false"))
            assertTrue(metrics.contains("unavailable_multitoken_prompt_logits"))
            assertTrue(metrics.contains("\"text_token_count\":30"))
            assertTrue(WhisperAsrWorker.status.message.contains("calidad no validada"))
        } finally { release.countDown(); worker.close(); assertTrue(closed.await(4,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
    @Test fun redistributionReplacesLongerInFlightProvisionalWithDisjointFinals() {
        val root = Files.createTempDirectory("whisper-tail").toFile()
        root.resolve("models").mkdir(); root.resolve("models/ggml-tiny.bin").writeText("fixture")
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val calls = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int): String {
                calls.add(realFrames)
                if(calls.size==1) { entered.countDown(); assertTrue(release.await(4,TimeUnit.SECONDS)) }
                return if(realFrames==3000) "OBSOLETE OVERLAPPING TEXT" else "range $realFrames"
            }
            override fun close() { closed.countDown() }
        } }
        try {
            val key = MelSession(4,1); worker.accept(MelEvent.Started(key))
            worker.accept(MelEvent.Window(key,0,3000,FloatArray(240000),false,true))
            assertTrue(entered.await(4,TimeUnit.SECONDS))
            worker.accept(MelEvent.Window(key,0,2000,FloatArray(240000),false))
            worker.accept(MelEvent.Window(key,160000,1069,FloatArray(240000),false))
            worker.accept(MelEvent.Ended(key,false)); release.countDown()
            await { root.resolve("transcripts").listFiles()?.any { it.extension=="txt" && runCatching { it.readText().contains("final=true") }.getOrDefault(false) } == true }
            assertEquals(listOf(3000,2000,1069),calls.toList())
            assertEquals("range 2000\nrange 1069",WhisperAsrWorker.status.text)
            assertFalse(WhisperAsrWorker.status.incomplete)
            await { root.resolve("diagnostics").listFiles()?.any { it.extension=="jsonl" && it.readText().contains("\"source_end_offset\":245520") } == true }
            val metrics = root.resolve("diagnostics").listFiles()!!.single { it.extension=="jsonl" }.readText()
            // The in-flight provisional finishes and is published; the disjoint finals replace it.
            assertFalse(metrics.contains("\"cancelled\":true"))
            assertTrue(metrics.contains("replace_provisional"))
            assertTrue(metrics.contains("commit_disjoint_prefix"))
        } finally { release.countDown(); worker.close(); assertTrue(closed.await(4,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
    @Test fun thirdPendingFinalOverloadIsExplicitAndBounded() {
        val root = Files.createTempDirectory("whisper-overload").toFile()
        root.resolve("models").mkdir(); root.resolve("models/ggml-tiny.bin").writeText("fixture")
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val calls = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int): String {
                calls.add(realFrames)
                if(calls.size==1) { entered.countDown(); assertTrue(release.await(4,TimeUnit.SECONDS)) }
                return "range $realFrames"
            }
            override fun close() { closed.countDown() }
        } }
        try {
            val key=MelSession(5,1); worker.accept(MelEvent.Started(key))
            worker.accept(MelEvent.Window(key,0,1000,FloatArray(240000),false,true)); assertTrue(entered.await(4,TimeUnit.SECONDS))
            worker.accept(MelEvent.Window(key,0,2000,FloatArray(240000),false))
            worker.accept(MelEvent.Window(key,160000,2000,FloatArray(240000),false))
            worker.accept(MelEvent.Window(key,320000,69,FloatArray(240000),false))
            worker.accept(MelEvent.Ended(key,false)); release.countDown()
            await { root.resolve("transcripts").listFiles()?.any { it.extension=="txt" && runCatching { it.readText().contains("final=true") }.getOrDefault(false) } == true }
            assertEquals(listOf(1000,2000,2000),calls.toList())
            assertTrue(WhisperAsrWorker.status.incomplete)
            assertTrue(WhisperAsrWorker.status.text.contains("offset=320000"))
            assertTrue(WhisperAsrWorker.status.text.contains("690 ms"))
        } finally { release.countDown(); worker.close(); assertTrue(closed.await(4,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
    private fun window(session: MelSession) = MelEvent.Window(session,0,100,FloatArray(240000),false)
    private fun await(predicate: () -> Boolean) {
        val end = System.nanoTime()+TimeUnit.SECONDS.toNanos(4)
        while (!predicate() && System.nanoTime()<end) Thread.sleep(10)
        assertTrue("Worker condition deadline: ${WhisperAsrWorker.status}",predicate())
    }
    @Test fun eosPreservesPendingResultAndCloseOccursOnOwnerThread() {
        val root = Files.createTempDirectory("whisper-worker").toFile()
        root.resolve("models").mkdir(); root.resolve("models/ggml-tiny.bin").writeText("fixture")
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val worker = WhisperAsrWorker(root) {
            object : FeatureRecognizer {
                override fun transcribe(mel: FloatArray,realFrames: Int): String {
                    assertEquals("WhisperFeatures",Thread.currentThread().name)
                    entered.countDown(); assertTrue(release.await(4,TimeUnit.SECONDS)); return "prueba española"
                }
                override fun close() { assertEquals("WhisperFeatures",Thread.currentThread().name); closed.countDown() }
            }
        }
        try {
            val key = MelSession(1,1)
            worker.accept(MelEvent.Started(key)); worker.accept(window(key))
            assertTrue(entered.await(4,TimeUnit.SECONDS))
            worker.accept(MelEvent.Incomplete(key,"cola final corta"))
            worker.accept(MelEvent.Ended(key,false)); release.countDown()
            await { WhisperAsrWorker.status.text.contains("prueba") }
            await { root.resolve("transcripts").listFiles()?.any { it.name.startsWith("Llamada_1_1_") && it.extension == "txt" && it.readText().contains("final=true") } == true }
            assertTrue(WhisperAsrWorker.status.incomplete)
            assertTrue(WhisperAsrWorker.status.text.contains("cola final corta"))
            await { root.resolve("diagnostics").listFiles()?.any { it.extension == "jsonl" && it.readText().endsWith("\n") } == true }
            val metrics = root.resolve("diagnostics").listFiles()!!.single { it.extension == "jsonl" }.readText()
            assertTrue(metrics.contains("\"frames\":100"));assertTrue(metrics.contains("\"accepted\":true"))
            assertTrue(metrics.contains("not_end_to_end"));assertFalse(metrics.contains("prueba española"))
            assertTrue(metrics.contains("\"mean_text_logprob\":null")) // Legacy recognizer default adapter remains valid.
        } finally { release.countDown(); worker.close(); assertTrue(closed.await(4,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
    @Test fun modelChoiceUsesBaseOnlyWhenPresentAndNamesTinyFallback() {
        val root = Files.createTempDirectory("whisper-models").toFile()
        try {
            root.resolve("models").mkdir()
            root.resolve("models/ggml-tiny.bin").writeText("fixture")
            assertEquals("tiny",WhisperModels.select(root).name)
            root.resolve("models/ggml-base.bin").writeText("fixture")
            assertEquals("base",WhisperModels.select(root).name)
            assertEquals("ggml-base.bin",WhisperModels.select(root).file.name)
        } finally { root.deleteRecursively() }
    }
    @Test fun newCallKeepsPreviousFinalInItsOwnCallAndPendingQueueIsBounded() {
        val root = Files.createTempDirectory("whisper-worker").toFile()
        root.resolve("models").mkdir(); root.resolve("models/ggml-tiny.bin").writeText("fixture")
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val count = AtomicInteger()
        val worker = WhisperAsrWorker(root) {
            object : FeatureRecognizer {
                override fun transcribe(mel: FloatArray,realFrames: Int): String {
                    val n = count.incrementAndGet()
                    if (n == 1) { entered.countDown(); assertTrue(release.await(4,TimeUnit.SECONDS)) }
                    return if(n==1) "OLD PRIVATE RESULT" else "new result"
                }
                override fun transcribeDetailed(mel: FloatArray,realFrames: Int) =
                    WhisperResult(transcribe(mel,realFrames),1,-0.5,0.2)
                override fun close() { closed.countDown() }
            }
        }
        try {
            val old = MelSession(1,1); val current = MelSession(1,2)
            worker.accept(MelEvent.Started(old)); worker.accept(window(old)); assertTrue(entered.await(4,TimeUnit.SECONDS))
            worker.accept(MelEvent.Started(current))
            worker.accept(window(current)); worker.accept(window(current))
            assertFalse(WhisperAsrWorker.status.incomplete) // Duplicate pending range is not lost evidence.
            release.countDown(); await { WhisperAsrWorker.status.text.contains("new result") }
            assertFalse(WhisperAsrWorker.status.text.contains("OLD PRIVATE RESULT"))
            assertEquals(2,count.get())
            // The previous call's final is not lost: it is saved in that call's own transcript.
            await { root.resolve("transcripts").listFiles()?.any { it.name.startsWith("Llamada_1_1_") &&
                runCatching { it.readText().contains("OLD PRIVATE RESULT") }.getOrDefault(false) } == true }
        } finally { release.countDown(); worker.close(); assertTrue(closed.await(4,TimeUnit.SECONDS)); root.deleteRecursively() }
    }
}

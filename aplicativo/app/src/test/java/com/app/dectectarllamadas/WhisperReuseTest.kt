package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class WhisperReuseTest {
    private fun root(): File = Files.createTempDirectory("whisper-reuse").toFile().also {
        it.resolve("models").mkdir(); it.resolve("models/ggml-tiny.bin").writeText("fixture")
    }
    private fun mel(seed: Float) = FloatArray(240000) { (it % 97) * 0.01f + seed }
    private fun finalSaved(root: File, text: String) = root.resolve("transcripts").listFiles()?.any {
        it.extension == "txt" && runCatching { it.readText().let { t -> t.contains("final=true") && t.contains(text) } }.getOrDefault(false)
    } == true
    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 4000
        while (!condition()) { assertTrue("timeout", System.currentTimeMillis() < deadline); Thread.sleep(10) }
    }

    @Test fun identicalFinalReusesCompletedProvisional() {
        val dir = root(); val calls = AtomicInteger()
        val worker = WhisperAsrWorker(dir) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray, realFrames: Int) = "texto ${calls.incrementAndGet()}"
            override fun close() {}
        } }
        try {
            val key = MelSession(11, 1); worker.accept(MelEvent.Started(key))
            val m = mel(0f)
            worker.accept(MelEvent.Window(key, 0, 2000, m, false, true))
            await { WhisperAsrWorker.status.text.contains("texto 1") }
            worker.accept(MelEvent.Window(key, 0, 2000, m.copyOf(), false))
            worker.accept(MelEvent.Ended(key, false))
            await { finalSaved(dir, "texto 1") }
            assertEquals(1, calls.get())
        } finally { worker.close(); dir.deleteRecursively() }
    }

    @Test fun differentAudioIsTranscribedAgain() {
        val dir = root(); val calls = AtomicInteger()
        val worker = WhisperAsrWorker(dir) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray, realFrames: Int) = "texto ${calls.incrementAndGet()}"
            override fun close() {}
        } }
        try {
            val key = MelSession(11, 2); worker.accept(MelEvent.Started(key))
            worker.accept(MelEvent.Window(key, 0, 2000, mel(0f), false, true))
            await { WhisperAsrWorker.status.text.contains("texto 1") }
            worker.accept(MelEvent.Window(key, 0, 2000, mel(0.5f), false))
            worker.accept(MelEvent.Ended(key, false))
            await { finalSaved(dir, "texto 2") }
            assertEquals(2, calls.get())
        } finally { worker.close(); dir.deleteRecursively() }
    }

    @Test fun identicalInFlightProvisionalIsNotCancelledAndPromoted() {
        val dir = root(); val calls = AtomicInteger()
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val worker = WhisperAsrWorker(dir) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray, realFrames: Int): String {
                val n = calls.incrementAndGet()
                if (n == 1) { entered.countDown(); assertTrue(release.await(4, TimeUnit.SECONDS)) }
                return "texto $n"
            }
            override fun close() {}
        } }
        try {
            val key = MelSession(11, 3); worker.accept(MelEvent.Started(key))
            val m = mel(0f)
            worker.accept(MelEvent.Window(key, 0, 2000, m, false, true))
            assertTrue(entered.await(4, TimeUnit.SECONDS))
            worker.accept(MelEvent.Window(key, 0, 2000, m.copyOf(), false))
            worker.accept(MelEvent.Ended(key, false))
            release.countDown()
            await { finalSaved(dir, "texto 1") }
            assertEquals(1, calls.get())
        } finally { worker.close(); dir.deleteRecursively() }
    }
}

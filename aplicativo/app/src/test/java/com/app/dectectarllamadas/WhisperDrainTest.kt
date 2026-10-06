package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WhisperDrainTest {
    @Test fun stopDrainsPendingFinalBeforeClosing() {
        val root = Files.createTempDirectory("whisper-drain").toFile()
        root.resolve("models").mkdir(); root.resolve("models/ggml-tiny.bin").writeText("fixture")
        val release = CountDownLatch(1); val closed = CountDownLatch(1)
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray, realFrames: Int): String {
                assertTrue(release.await(4, TimeUnit.SECONDS)); return "final $realFrames"
            }
            override fun close() { closed.countDown() }
        } }
        try {
            val key = MelSession(9, 1); worker.accept(MelEvent.Started(key))
            worker.accept(MelEvent.Window(key, 0, 1500, FloatArray(240000), false))
            worker.accept(MelEvent.Ended(key, true))
            Thread { Thread.sleep(300); release.countDown() }.start()
            assertTrue(worker.closeAfterDrain(5000))
            assertTrue(WhisperAsrWorker.status.text.contains("final 1500"))
            assertTrue(closed.await(4, TimeUnit.SECONDS))
        } finally { worker.close(); root.deleteRecursively() }
    }

    @Test fun drainGivesUpAfterTimeoutAndStillCloses() {
        val root = Files.createTempDirectory("whisper-drain-timeout").toFile()
        root.resolve("models").mkdir(); root.resolve("models/ggml-tiny.bin").writeText("fixture")
        val never = CountDownLatch(1); val closed = CountDownLatch(1)
        val worker = WhisperAsrWorker(root) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray, realFrames: Int): String { never.await(2, TimeUnit.SECONDS); return "late" }
            override fun close() { closed.countDown() }
        } }
        try {
            val key = MelSession(9, 2); worker.accept(MelEvent.Started(key))
            worker.accept(MelEvent.Window(key, 0, 1500, FloatArray(240000), false))
            assertFalse(worker.closeAfterDrain(300))
            assertTrue(closed.await(4, TimeUnit.SECONDS))
        } finally { never.countDown(); worker.close(); root.deleteRecursively() }
    }
}

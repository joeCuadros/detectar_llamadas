package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WhisperChainedSessionTest {
    private fun root(): File = Files.createTempDirectory("whisper-chain").toFile().also {
        it.resolve("models").mkdir(); it.resolve("models/ggml-tiny.bin").writeText("fixture")
    }
    private fun finalSaved(root: File, session: Long, text: String) = root.resolve("transcripts").listFiles()?.any {
        it.name.startsWith("Llamada_5_${session}_") &&
            runCatching { it.readText().let { t -> t.contains("final=true") && t.contains(text) } }.getOrDefault(false)
    } == true
    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5000
        while (!condition()) { assertTrue("timeout", System.currentTimeMillis() < deadline); Thread.sleep(10) }
    }

    @Test fun newCallWaitsForThePreviousCallsPendingFinal() {
        val dir = root()
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val worker = WhisperAsrWorker(dir) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray, realFrames: Int): String {
                if (realFrames == 1726) { entered.countDown(); assertTrue(release.await(4, TimeUnit.SECONDS)); return "final de L" }
                return "texto M $realFrames"
            }
            override fun close() {}
        } }
        try {
            val l = MelSession(5, 5); val m = MelSession(5, 6)
            worker.accept(MelEvent.Started(l))
            worker.accept(MelEvent.Window(l, 0, 1726, FloatArray(240000) { 0.2f }, false))
            worker.accept(MelEvent.Ended(l, false))
            assertTrue(entered.await(4, TimeUnit.SECONDS))
            // The next call starts while L's final is still being transcribed.
            worker.accept(MelEvent.Started(m))
            worker.accept(MelEvent.Window(m, 0, 800, FloatArray(240000) { 0.4f }, false))
            worker.accept(MelEvent.Ended(m, false))
            release.countDown()
            await { finalSaved(dir, 5, "final de L") }
            await { finalSaved(dir, 6, "texto M 800") }
        } finally { worker.close(); dir.deleteRecursively() }
    }
}

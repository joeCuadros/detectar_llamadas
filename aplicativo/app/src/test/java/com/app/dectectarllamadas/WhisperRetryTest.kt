package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Finals that come back nearly empty are decoded once more with timestamps. */
class WhisperRetryTest {
    private fun root(): File = Files.createTempDirectory("whisper-retry").toFile().also {
        it.resolve("models").mkdir(); it.resolve("models/ggml-tiny.bin").writeText("fixture")
    }
    private fun await(condition: () -> Boolean) {
        val end = System.nanoTime()+TimeUnit.SECONDS.toNanos(4)
        while (!condition() && System.nanoTime()<end) Thread.sleep(10)
        assertTrue("timeout: ${WhisperAsrWorker.status}",condition())
    }
    private fun metricLines(root: File, count: Int): List<String> {
        await { (root.resolve("diagnostics").listFiles()?.sumOf { f -> f.readLines().count { it.contains("\"job_id\"") } } ?: 0) >= count }
        return root.resolve("diagnostics").listFiles()!!.flatMap { it.readLines() }.filter { it.contains("\"job_id\"") }
    }
    private fun recognizer(first: String, retry: String, timestamped: MutableList<Int>) = object : FeatureRecognizer {
        override fun transcribe(mel: FloatArray,realFrames: Int) = first
        override fun transcribeTimestamped(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
            timestamped.add(realFrames); return WhisperResult(retry)
        }
        override fun close() {}
    }
    private val longer = "buenas tardes le llamo del banco por un movimiento en su cuenta"

    @Test fun underTranscribedFinalIsRetriedWithTimestamps() {
        val dir = root(); val timestamped = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val worker = WhisperAsrWorker(dir) { recognizer("Gracias.",longer,timestamped) }
        try {
            val key = MelSession(21,1); worker.accept(MelEvent.Started(key))
            worker.accept(MelEvent.Window(key,0,3000,FloatArray(240000),false))
            worker.accept(MelEvent.Ended(key,false))
            await { WhisperAsrWorker.status.text == longer }
            assertEquals(listOf(3000),timestamped.toList())
            val line = metricLines(dir,1).single()
            assertTrue(line.contains("\"timestamp_retry\":true")); assertTrue(line.contains("\"timestamp_retry_accepted\":true"))
        } finally { worker.close(); dir.deleteRecursively() }
    }
    @Test fun loopingRetryIsRejectedAndFirstTextKept() {
        val dir = root(); val timestamped = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val loop = (1..200).joinToString(" ") { "sí" }
        val worker = WhisperAsrWorker(dir) { recognizer("Gracias.",loop,timestamped) }
        try {
            val key = MelSession(21,2); worker.accept(MelEvent.Started(key))
            worker.accept(MelEvent.Window(key,0,3000,FloatArray(240000),false))
            worker.accept(MelEvent.Ended(key,false))
            await { WhisperAsrWorker.status.message.contains("final disponible") }
            assertEquals("Gracias.",WhisperAsrWorker.status.text)
            assertEquals(1,timestamped.size)
            val line = metricLines(dir,1).single()
            assertTrue(line.contains("\"timestamp_retry\":true")); assertTrue(line.contains("\"timestamp_retry_accepted\":false"))
        } finally { worker.close(); dir.deleteRecursively() }
    }
    @Test fun provisionalsAndWellCoveredFinalsAreNeverRetried() {
        val dir = root(); val timestamped = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val worker = WhisperAsrWorker(dir) { object : FeatureRecognizer {
            override fun transcribe(mel: FloatArray,realFrames: Int) = if(realFrames==3000) "Gracias." else longer
            override fun transcribeTimestamped(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult {
                timestamped.add(realFrames); return WhisperResult(longer)
            }
            override fun close() {}
        } }
        try {
            val key = MelSession(21,3); worker.accept(MelEvent.Started(key))
            worker.accept(MelEvent.Window(key,0,3000,FloatArray(240000),false,true))
            await { WhisperAsrWorker.status.text.contains("Gracias.") }
            worker.accept(MelEvent.Window(key,0,2000,FloatArray(240000) { 0.3f },false))
            worker.accept(MelEvent.Ended(key,false))
            await { WhisperAsrWorker.status.message.contains("final disponible") }
            assertEquals(longer,WhisperAsrWorker.status.text)
            assertTrue(timestamped.isEmpty())
            assertTrue(metricLines(dir,2).all { it.contains("\"timestamp_retry\":false") })
        } finally { worker.close(); dir.deleteRecursively() }
    }
}

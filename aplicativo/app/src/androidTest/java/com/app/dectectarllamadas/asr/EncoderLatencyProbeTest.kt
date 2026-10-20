package com.app.dectectarllamadas.asr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.LongBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Local feasibility probe: int8 sentence-encoder latency on this phone, alone and while Whisper runs.
 * Models (.onnx) are pushed manually to files/bench; token ids are synthetic (timing only, no quality claim).
 */
class EncoderLatencyProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val bench = File(instrumentation.targetContext.filesDir, "bench")

    @Test fun encoderLatencyAloneAndUnderWhisperLoad() {
        val models = bench.listFiles { f -> f.name.endsWith(".onnx") }?.sortedBy { it.name }.orEmpty()
        assumeTrue("push models to files/bench first", models.isNotEmpty())
        val env = OrtEnvironment.getEnvironment()
        val report = JSONObject().put("cores_online", Runtime.getRuntime().availableProcessors())
        val rows = JSONArray()
        for (model in models) {
            for (threads in listOf(1, 2, 4)) {
                val before = Debug.getNativeHeapAllocatedSize()
                val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) }
                val loadStart = SystemClock.elapsedRealtimeNanos()
                env.createSession(model.absolutePath, options).use { session ->
                    val loadMs = (SystemClock.elapsedRealtimeNanos() - loadStart) / 1e6
                    val heapMb = (Debug.getNativeHeapAllocatedSize() - before) / 1e6
                    for (length in listOf(32, 64, 128)) {
                        val alone = measure(env, session, length)
                        rows.put(row(model, threads, length, "alone", alone).put("load_ms", loadMs).put("native_heap_mb", heapMb))
                    }
                    val (underLoad, whisperMs) = underWhisper { measure(env, session, 64, runs = 60) }
                    rows.put(row(model, threads, 64, "with_whisper", underLoad).put("whisper_ms_mean", whisperMs))
                }
            }
        }
        val (_, whisperAloneMs) = underWhisper { emptyList<Double>() }
        report.put("whisper_alone_ms_mean", whisperAloneMs).put("rows", rows)
        File(bench, "encoder-latency.json").writeText(report.toString(1))
        instrumentation.sendStatus(0, Bundle().apply { putString("encoder_latency", report.toString()) })
    }

    private fun row(model: File, threads: Int, length: Int, mode: String, ms: List<Double>) = JSONObject()
        .put("model", model.nameWithoutExtension).put("threads", threads).put("tokens", length).put("mode", mode)
        .put("p50_ms", percentile(ms, 0.5)).put("p90_ms", percentile(ms, 0.9)).put("runs", ms.size)

    private fun measure(env: OrtEnvironment, session: OrtSession, length: Int, warmup: Int = 3, runs: Int = 20): List<Double> {
        val shape = longArrayOf(1, length.toLong())
        val ids = LongArray(length) { if (it == 0) 0L else 1000L + (it * 37 % 20000) }
        val ones = LongArray(length) { 1L }
        val zeros = LongArray(length)
        val times = ArrayList<Double>()
        repeat(warmup + runs) { i ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape).use { a ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(ones), shape).use { b ->
                    OnnxTensor.createTensor(env, LongBuffer.wrap(zeros), shape).use { c ->
                        val start = SystemClock.elapsedRealtimeNanos()
                        session.run(mapOf("input_ids" to a, "attention_mask" to b, "token_type_ids" to c)).close()
                        if (i >= warmup) times += (SystemClock.elapsedRealtimeNanos() - start) / 1e6
                    }
                }
            }
        }
        return times
    }

    /** Runs production-profile Whisper on a 30 s window in a loop while [block] executes. */
    private fun <T> underWhisper(block: () -> T): Pair<T, Double> {
        val selected = WhisperModels.select(instrumentation.targetContext.filesDir, true)
        val profile = WhisperRuntimeProfile.parse("profile=base-cpu-8").forHardware(WhisperNative.cpuThreadCapacity())
        val handle = WhisperNative.open(selected.file.absolutePath)
        val running = AtomicBoolean(true); val total = AtomicLong(); val count = AtomicLong()
        val mel = MelSessionAssembler.normalize(FloatArray(80 * 3000) { (it % 97) / 40f - 6f }, 3000)
        val worker = thread(name = "whisper-load") {
            while (running.get()) {
                val start = SystemClock.elapsedRealtimeNanos()
                WhisperNative.transcribeMelConfigured(handle, mel, 3000, 3000, profile.effectiveThreads)
                total.addAndGet(SystemClock.elapsedRealtimeNanos() - start); count.incrementAndGet()
            }
        }
        try {
            SystemClock.sleep(1500)
            val result = block()
            // Whisper windows take seconds: keep it running until at least two full calls are timed.
            while (count.get() < 2) SystemClock.sleep(100)
            return result to total.get() / count.get() / 1e6
        } finally { running.set(false); worker.join(); WhisperNative.close(handle) }
    }

    private fun percentile(values: List<Double>, q: Double): Double {
        if (values.isEmpty()) return Double.NaN
        val sorted = values.sorted()
        return sorted[((sorted.size - 1) * q).toInt()]
    }
}

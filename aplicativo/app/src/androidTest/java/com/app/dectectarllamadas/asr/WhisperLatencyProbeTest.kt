package com.app.dectectarllamadas.asr

import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.app.dectectarllamadas.MelStreamFramer
import com.app.dectectarllamadas.MelTransport
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.ceil

/** Explicit private local MEL fixture experiment. No microphone, call, network or production changes.
 * Reports idle native invocation time, NOT speech-to-alert/live streaming latency.
 * Reduced audio context is experimental: quality must be evaluated against the same fixture.
 */
class WhisperLatencyProbeTest {
    @Test fun configuredProductionPathRejectsInvalidThreadsBeforeInference() {
        val capacity = WhisperNative.cpuThreadCapacity()
        require(capacity in 1..8)
        for (threads in listOf(0,9,capacity+1)) {
            try {
                WhisperNative.transcribeMelConfigured(0,FloatArray(240000),3000,100,threads)
                fail("Unsafe production thread count accepted")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun configuredProductionPathAcceptsHardwareBoundedEightThreadRequest() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val selected = WhisperModels.select(instrumentation.targetContext.filesDir,true)
        val profile = WhisperRuntimeProfile.parse("profile=base-cpu-8")
            .forHardware(WhisperNative.cpuThreadCapacity())
        val handle = WhisperNative.open(selected.file.absolutePath)
        try {
            val mel = MelSessionAssembler.normalize(FloatArray(80 * 100) { -10f },100)
            val result = WhisperNative.transcribeMelConfigured(handle,mel,3000,100,profile.effectiveThreads)
            require(result.textTokenCount >= 0)
            assertNull(result.noSpeechProb)
            instrumentation.sendStatus(0,Bundle().apply {
                putString("production_profile",profile.name)
                putInt("production_requested_threads",profile.requestedThreads)
                putInt("production_effective_threads",profile.effectiveThreads)
                putInt("production_audio_context",1500); putInt("production_beam",5)
                putBoolean("production_quality_validated",false)
            })
        } finally { WhisperNative.close(handle) }
    }

    @Test fun failedBenchmarkModelInitializationDoesNotReturnUsableHandle() {
        val root = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        val missing = File(root, "models/__latency_missing_model__.bin")
        require(!missing.exists())
        for (flash in listOf(false, true)) {
            try {
                val unexpected = WhisperNative.openBenchmark(missing.absolutePath, flash)
                if (unexpected != 0L) WhisperNative.close(unexpected)
                fail("Missing benchmark model accepted")
            } catch (_: IllegalStateException) { /* No registry handle was returned. */ }
        }
    }

    @Test fun invalidTuningIsRejectedBeforeHandleLookupOrInference() {
        val mel = FloatArray(80 * 3000)
        val invalid = listOf(
            Triple(4, 100, 1000), // context would skip part of the real source
            Triple(0, 1500, 1000), Triple(9, 1500, 1000),
            Triple(4, -1, 1000), Triple(4, 1501, 1000),
            Triple(4, 499, 1000), Triple(4, 1500, 0), Triple(4, 1500, 3001),
        )
        var rejected = 0
        for ((threads, context, frames) in invalid) {
            try {
                // Handle 0 cannot reach a model. IllegalArgumentException proves
                // validation precedes lookup (which would throw IllegalStateException).
                WhisperNative.transcribeMelBenchmarkTuned(0, mel, 3000, frames, 5, threads, context)
                fail("Malformed tuning accepted")
            } catch (_: IllegalArgumentException) { rejected++ }
        }
        assertEquals(invalid.size, rejected)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putInt("invalid_tuning_rejected", rejected)
            putInt("invalid_tuning_model_inferences", 0)
        })
    }

    @Test fun benchmarkExplicitLocalMelFixture() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        fun integer(key: String, default: Int) = args.getString(key)?.toInt() ?: default
        val fixtureName = args.getString("fixtureName") ?: "latency-prefix.f32"
        require(fixtureName in setOf("latency-prefix.f32", "latency-window.f32", "latency-tail.f32", "latency-stream.mel1"))
        val modelName = args.getString("modelName") ?: "base"
        require(modelName in setOf("tiny", "base", "base-q5_1", "base-q8_0", "small", "small-q5_1"))
        val label = args.getString("runLabel") ?: "idle-probe"
        require(label.matches(Regex("[A-Za-z0-9_-]{1,48}")))
        val realFrames = integer("realFrames", 1000)
        val startFrame = integer("startFrame", 0)
        val beam = integer("decoderBeam", 5)
        val threads = integer("threads", 4)
        val audioContext = integer("audioContext", 0)
        val flashArgument = args.getString("flashAttention") ?: "false"
        require(flashArgument in setOf("false", "true"))
        val flashAttention = flashArgument == "true"
        val productionArgument = args.getString("productionConfigured") ?: "false"
        require(productionArgument in setOf("false", "true"))
        val productionConfigured = productionArgument == "true"
        val cancelableArgument = args.getString("productionCancelable") ?: "false"
        require(cancelableArgument in setOf("false", "true"))
        val productionCancelable = cancelableArgument == "true"
        require(!productionCancelable || productionConfigured)
        val repeats = integer("repeats", 3)
        val warmups = integer("warmups", 1)
        // Explicit experiment only: no automatic oversubscription. Default remains 4.
        require(realFrames in 1..3000 && beam in setOf(1, 3, 5) && threads in 1..8)
        require(startFrame in 0..11999)
        require(audioContext in 0..1500 && (audioContext == 0 || 2 * audioContext >= realFrames))
        require(!productionConfigured || (modelName == "base" && audioContext == 0 && beam == 5 && !flashAttention)) {
            "Production profile requires original base, full context, beam 5 and flash attention disabled"
        }
        require(repeats in 1..5 && warmups in 0..2)
        val directory = File(instrumentation.targetContext.filesDir, "whisper-smoke")
        val fixture = File(directory, fixtureName)
        val wireFixture = fixtureName == "latency-stream.mel1"
        require(fixture.isFile && if (wireFixture) fixture.length() in 32..(4L * 1024 * 1024)
            else fixture.length() == 80L * 3000 * 4)
        require(wireFixture || startFrame == 0) { "Float fixture already selects its source span" }
        val bytes = fixture.readBytes()
        val fixtureSha = sha256(bytes)
        val mel = if (wireFixture) selectOriginalWireMel(bytes, startFrame, realFrames) else {
            FloatArray(80 * 3000).also {
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it)
            }
        }
        require(mel.all { it.isFinite() })
        val normalizedBytes = ByteBuffer.allocate(mel.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        normalizedBytes.asFloatBuffer().put(mel)
        val normalizedSha = sha256(normalizedBytes.array())
        val model = File(instrumentation.targetContext.filesDir, "models/ggml-$modelName.bin")
        require(model.isFile && model.length() in 1..(1024L * 1024 * 1024)) {
            "Provision the explicitly selected bounded local model"
        }
        val modelDigest = MessageDigest.getInstance("SHA-256")
        // Streaming provenance hash, outside native timing; never materialize full model bytes.
        model.inputStream().buffered(65536).use { input ->
            val chunk = ByteArray(65536)
            while (true) {
                val count = input.read(chunk)
                if (count < 0) break
                if (count > 0) modelDigest.update(chunk, 0, count)
            }
        }
        val modelSha = modelDigest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val output = File(directory, "latency-results.jsonl")
        // Never overwrite an earlier experiment, and never grow an unbounded private log.
        require(!output.exists() || output.length() <= 2L * 1024 * 1024)
        val loadStarted = SystemClock.elapsedRealtimeNanos()
        val effectiveThreads = if (productionConfigured) minOf(threads,WhisperNative.cpuThreadCapacity()) else threads
        val handle = if (productionConfigured) WhisperNative.open(model.absolutePath)
            else WhisperNative.openBenchmark(model.absolutePath, flashAttention)
        val loadMs = (SystemClock.elapsedRealtimeNanos() - loadStarted) / 1_000_000.0
        val measured = mutableListOf<Double>()
        try {
            output.appendText(JSONObject().apply {
                put("event", "run_start"); put("label", label); put("model", modelName)
                put("model_sha256", modelSha); put("model_bytes", model.length())
                put("fixture", fixtureName); put("fixture_sha256", fixtureSha)
                put("original_source_sha256", fixtureSha); put("start_frame", startFrame)
                put("normalized_matrix_sha256", normalizedSha)
                put("real_frames", realFrames); put("padded_frames", 3000)
                put("beam", beam); put("threads", threads); put("audio_context", audioContext)
                put("requested_threads",threads); put("effective_threads",effectiveThreads)
                put("execution_path",if (productionCancelable) "production_cancelable"
                    else if (productionConfigured) "production_configured" else "benchmark_tuned")
                put("timing_reset_scope",if (productionConfigured) "none_cumulative_per_operation_means" else "per_benchmark_invocation")
                put("flash_attention", flashAttention); put("backend", "CPU")
                put("effective_audio_context", if (audioContext == 0) 1500 else audioContext)
                put("model_load_ms", loadMs); put("warmups", warmups); put("repeats", repeats)
                put("timing_scope", "idle_native_invocation_not_live_alert")
                put("quality_validated", false)
            }.toString() + "\n")
            repeat(warmups + repeats) { index ->
                val started = SystemClock.elapsedRealtimeNanos()
                val result = if (productionCancelable) WhisperNative.transcribeMelCancelable(
                    handle,mel,3000,realFrames,effectiveThreads,index+1L,false)
                else if (productionConfigured) WhisperNative.transcribeMelConfigured(
                    handle,mel,3000,realFrames,effectiveThreads)
                else WhisperNative.transcribeMelBenchmarkTuned(
                    handle, mel, 3000, realFrames, beam, threads, audioContext)
                val elapsedMs = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
                val nativeAverages = WhisperNative.benchmarkTimings(handle)
                require(nativeAverages.size == 5 && nativeAverages.all { it.isFinite() && it >= 0 })
                val warmup = index < warmups
                if (!warmup) measured.add(elapsedMs)
                assertNull(result.noSpeechProb)
                require(result.text.length <= 65536) { "Unexpectedly large private result" }
                output.appendText(JSONObject().apply {
                    put("event", "inference"); put("label", label); put("index", index)
                    put("warmup", warmup); put("native_invocation_ms", elapsedMs)
                    put("text", result.text); put("text_token_count", result.textTokenCount)
                    put("mean_text_log_prob", result.meanTextLogProb ?: JSONObject.NULL)
                    put("no_speech_prob", JSONObject.NULL)
                    // Means per upstream operation/call. Do NOT sum as total inference time.
                    put("native_sample_mean_ms", nativeAverages[0])
                    put("native_encode_mean_ms", nativeAverages[1])
                    put("native_decode_mean_ms", nativeAverages[2])
                    put("native_batch_decode_mean_ms", nativeAverages[3])
                    put("native_prompt_mean_ms", nativeAverages[4])
                }.toString() + "\n")
            }
        } finally { WhisperNative.close(handle) }
        val sorted = measured.sorted()
        fun percentile(p: Double) = sorted[(ceil(p * sorted.size).toInt() - 1).coerceAtLeast(0)]
        val p50 = percentile(0.5)
        val p95 = percentile(0.95) // With 3 samples this is max, not a reliable population estimate.
        output.appendText(JSONObject().apply {
            put("event", "run_summary"); put("label", label); put("count", measured.size)
            put("p50_ms", p50); put("p95_ms", p95); put("all_under_5000_ms", measured.all { it <= 5000 })
            put("quality_validated", false); put("live_latency_validated", false)
        }.toString() + "\n")
        instrumentation.sendStatus(0, Bundle().apply {
            // Metadata only. Transcripts remain in app-private storage for local evaluation.
            putString("latency_run_label", label); putInt("latency_count", measured.size)
            putDouble("latency_idle_native_p50_ms", p50); putDouble("latency_idle_native_p95_ms", p95)
            putInt("latency_beam", beam); putInt("latency_threads", threads)
            putInt("latency_audio_context", audioContext); putInt("latency_real_frames", realFrames)
            putBoolean("latency_flash_attention", flashAttention)
            putBoolean("latency_production_configured",productionConfigured)
            putBoolean("latency_production_cancelable",productionCancelable)
            putInt("latency_effective_threads",effectiveThreads)
            putBoolean("latency_quality_validated", false); putBoolean("latency_live_validated", false)
        })
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** Decode existing transport, select original q8 logs, apply exactly the production normalization.
     * No waveform reconstruction, resampling, interpolation or alternative feature frontend.
     */
    private fun selectOriginalWireMel(bytes: ByteArray, startFrame: Int, realFrames: Int): FloatArray {
        val framer = MelStreamFramer()
        val wires = framer.feed(bytes)
        require(framer.discardedBytes == 0L && wires.sumOf { it.size.toLong() } == bytes.size.toLong()) {
            "Fixture contains corrupt/truncated/unframed data"
        }
        val packets = wires.map { MelTransport.decode(it) ?: error("Fixture is not CRC-valid MEL1") }
        val source = packets.filterNot { it.heartbeat }
        require(source.size >= 2 && source.first().segmentStart && source.first().offset == 0L)
        require(source.last().endSession && source.count { it.endSession } == 1)
        val identity = source.first().let { MelSession(it.boot, it.session) }
        require(source.all { MelSession(it.boot, it.session) == identity }) { "Mixed source identities" }
        val total = source.sumOf { it.frames }
        require(total in 1..12000 && startFrame.toLong() + realFrames <= total)
        val logs = FloatArray(total * 80)
        var frame = 0
        var expectedOffset = 0L
        var ended = false
        var incomplete = false
        val contract = MelSessionAssembler { event ->
            when (event) {
                is MelEvent.Discontinuity, is MelEvent.Incomplete -> incomplete = true
                is MelEvent.Ended -> { ended = true; incomplete = incomplete || event.incomplete }
                else -> Unit
            }
        }
        for ((index, packet) in source.withIndex()) {
            require(contract.accept(packet)) { "Production assembler rejected fixture" }
            if (packet.endSession) {
                require(kotlin.math.abs(packet.offset - expectedOffset) <= 80L) { "EOS source gap" }
            } else {
                require(packet.offset == expectedOffset && (index == 0 || !packet.segmentStart)) {
                    "Fixture has gap or feature restart"
                }
                require(packet.quantized.size == packet.frames * 80)
                for (i in packet.quantized.indices)
                    logs[frame * 80 + i] = (packet.quantized[i].toInt() and 255) / 16f - 10f
                frame += packet.frames
                expectedOffset += packet.frames * 80L
            }
        }
        require(frame == total && ended && !incomplete) { "Fixture has incomplete source session" }
        val selected = logs.copyOfRange(startFrame * 80, (startFrame + realFrames) * 80)
        return MelSessionAssembler.normalize(selected, realFrames)
    }
}

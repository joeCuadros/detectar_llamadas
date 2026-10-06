package com.app.dectectarllamadas.asr

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import com.app.dectectarllamadas.MelStreamFramer
import com.app.dectectarllamadas.MelTransport
import android.os.Bundle
import android.os.SystemClock
import java.text.Normalizer

/** Explicit local fixture only. No microphone, network or call access. */
class WhisperNativeSmokeTest {
    @Test fun pacedProgressiveReplayProducesProvisionalBeforeEosAndOneFinal() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val root = instrumentation.targetContext.filesDir
        require(File(root,"models/ggml-base.bin").isFile) { "Provision base for progressive replay" }
        val fixture = File(root,"whisper-smoke/accuracy30-stream.mel1")
        require(fixture.length() in 32..1048576) { "Provision bounded progressive wire fixture" }
        val packets = MelStreamFramer().feed(fixture.readBytes()).map {
            MelTransport.decode(it) ?: error("Invalid progressive wire fixture")
        }
        require(packets.last().endSession && packets.sumOf { it.frames } == 2917)
        val beforeMetrics = File(root,"diagnostics").listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val beforeTranscripts = File(root,"transcripts").listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val emitted = mutableListOf<MelEvent.Window>()
        val worker = WhisperAsrWorker(root)
        val assembler = MelSessionAssembler { event ->
            if(event is MelEvent.Window) emitted.add(event)
            worker.accept(event)
        }
        var firstProvisionalMs = -1L
        var eosMs = -1L
        var started = 0L
        fun observe() {
            val status = WhisperAsrWorker.status
            if(firstProvisionalMs < 0 && status.text.contains("[PROVISIONAL") &&
                status.text.substringAfterLast("]").isNotBlank())
                firstProvisionalMs = SystemClock.elapsedRealtime()-started
        }
        try {
            val readyDeadline = SystemClock.elapsedRealtime()+30000
            while(!WhisperAsrWorker.status.message.contains("Whisper listo") && SystemClock.elapsedRealtime()<readyDeadline)
                SystemClock.sleep(10)
            assertTrue("Base worker not ready",WhisperAsrWorker.status.message.contains("Whisper listo"))
            started = SystemClock.elapsedRealtime()
            val firstOffset = packets.first { it.frames>0 }.offset
            for(packet in packets) {
                if(packet.heartbeat) continue
                // Replay when the complete packet's source frames have arrived.
                val target = started+(packet.offset-firstOffset+packet.frames*80L)/8
                while(SystemClock.elapsedRealtime()<target) { observe(); SystemClock.sleep(10) }
                observe()
                if(packet.endSession) eosMs = SystemClock.elapsedRealtime()-started
                assertTrue("Fixture discontinuity/rejection",assembler.accept(packet))
            }
            assertTrue("No nonempty provisional before EOS",firstProvisionalMs in 1 until eosMs)
            org.junit.Assert.assertEquals(listOf(1000,2000,2917),emitted.map { it.realFrames })
            org.junit.Assert.assertEquals(listOf(true,true,false),emitted.map { it.provisional })
            assertTrue("Cumulative source changed",emitted.all { it.offset==firstOffset })
            val finalDeadline = SystemClock.elapsedRealtime()+90000
            while(!WhisperAsrWorker.status.message.contains("Transcripción final disponible") && SystemClock.elapsedRealtime()<finalDeadline)
                SystemClock.sleep(10)
            val status = WhisperAsrWorker.status
            assertTrue("Final not complete",status.message.contains("Transcripción final disponible") && !status.incomplete && !status.busy)
            assertTrue("Provisional leaked into final",!status.text.contains("[PROVISIONAL") && status.text.isNotBlank())
            val phrase = InstrumentationRegistry.getArguments().getString("expectedPhrase") ?: "no estoy solicitando dinero ni contraseñas"
            assertTrue("Critical negation phrase absent",words(status.text).joinToString(" ").contains(words(phrase).joinToString(" ")))
            var metrics: File? = null
            var transcript: File? = null
            val publicationDeadline = SystemClock.elapsedRealtime()+10000
            while(SystemClock.elapsedRealtime()<publicationDeadline) {
                metrics = File(root,"diagnostics").listFiles()?.singleOrNull { it.name !in beforeMetrics && it.name.startsWith("ASR_metrics_") && it.extension=="jsonl" }
                transcript = File(root,"transcripts").listFiles()?.singleOrNull { it.name !in beforeTranscripts && it.extension=="txt" }
                if(metrics?.readText()?.contains("\"is_provisional\":false") == true && transcript?.readText()?.contains("final=true") == true) break
                SystemClock.sleep(10)
            }
            val rows = requireNotNull(metrics).readLines().map { org.json.JSONObject(it) }
            val finals = rows.filter { !it.getBoolean("is_provisional") }
            org.junit.Assert.assertEquals(1,finals.size)
            assertTrue("Final inference suppressed",finals.single().getBoolean("accepted"))
            assertTrue("Job failed",rows.none { it.getBoolean("failed") })
            assertTrue("Metrics leaked transcript",rows.none { it.has("text") || it.has("transcript") || it.has("mel") })
            assertTrue("Revision offsets changed",rows.all { it.getLong("source_window")==firstOffset })
            val saved = requireNotNull(transcript).readText()
            assertTrue("Final publication provisional",saved.lineSequence().first().contains("provisional=false") && saved.lineSequence().first().contains("final=true"))
            org.junit.Assert.assertEquals("Duplicated provisional/final content",status.text,saved.substringAfter('\n'))
            val reference = InstrumentationRegistry.getArguments().getString("expectedText") ?: ""
            instrumentation.sendStatus(0,Bundle().apply {
                putLong("asr_first_provisional_capture_plus_compute_ms",firstProvisionalMs)
                putLong("asr_eos_capture_ms",eosMs)
                putLong("asr_final_capture_plus_compute_ms",SystemClock.elapsedRealtime()-started)
                putInt("asr_executed_jobs",rows.size); putInt("asr_final_jobs",finals.size)
                putInt("asr_final_frames",finals.single().getInt("frames"))
                if(reference.isNotBlank()) {
                    val ref = words(reference); val hyp = words(status.text)
                    putInt("asr_reference_words",ref.size)
                    putFloat("asr_normalized_wer",distance(ref,hyp).toFloat()/maxOf(1,ref.size))
                    putFloat("asr_numeric_equivalent_wer",distance(numericEquivalent(ref),numericEquivalent(hyp)).toFloat()/maxOf(1,ref.size))
                }
            })
        } finally { worker.close() }
    }
    private fun modelFile(root: File): File {
        val name = InstrumentationRegistry.getArguments().getString("modelName") ?: "tiny"
        require(name in listOf("tiny","base","small","small-q5_1"))
        return File(root,"models/ggml-$name.bin").also { require(it.isFile) }
    }
    private fun words(text: String) = Normalizer.normalize(text.lowercase(),Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"),"").replace(Regex("[^\\p{L}\\p{N}]+")," ").trim().split(Regex("\\s+"))
        .filter { it.isNotEmpty() }.take(500)
    private fun numericEquivalent(tokens: List<String>): List<String> {
        // Evaluation-only declared equivalence. Never passed to the model.
        val mapping = mapOf("4" to "cuatro","7" to "siete","2" to "dos","9" to "nueve","10" to "diez")
        return tokens.map { mapping[it] ?: it }
    }
    private fun distance(reference: List<String>, actual: List<String>): Int {
        var row = IntArray(actual.size+1) { it }
        for ((i,r) in reference.withIndex()) {
            val next = IntArray(actual.size+1); next[0] = i+1
            for ((j,a) in actual.withIndex()) next[j+1] = minOf(next[j]+1,row[j+1]+1,row[j]+if(r==a)0 else 1)
            row = next
        }
        return row.last()
    }
    private fun measured(handle: Long, mel: FloatArray, realFrames: Int, label: String): String {
        val args = InstrumentationRegistry.getArguments()
        val reference = args.getString("expectedText") ?: "Esta es una prueba de reconocimiento de voz en español. El dispositivo procesa las características y el teléfono reconoce las palabras."
        val decoderBeam = args.getString("decoderBeam")?.toInt() ?: 5
        require(decoderBeam in listOf(1,3,5))
        val start = SystemClock.elapsedRealtime()
        val quality = if(args.containsKey("decoderBeam"))
            WhisperNative.transcribeMelBenchmark(handle,mel,3000,realFrames,decoderBeam)
        else if(args.getString("detailedResult") == "true")
            WhisperNative.transcribeMelDetailed(handle,mel,3000,realFrames) else null
        val text = quality?.text ?: WhisperNative.transcribeMel(handle,mel,3000,realFrames)
        val elapsed = SystemClock.elapsedRealtime()-start
        InstrumentationRegistry.getInstrumentation().sendStatus(0,Bundle().apply {
            putString("asr_fixture",label); putString("asr_model",args.getString("modelName") ?: "tiny")
            putLong("asr_inference_ms",elapsed)
            putInt("asr_decoder_beam",decoderBeam)
            quality?.let {
                assertTrue("Invalid text-token count",it.textTokenCount>=0)
                assertTrue("Nonfinite mean",it.meanTextLogProb==null || it.meanTextLogProb.isFinite())
                assertTrue("Nonfinite no-speech",it.noSpeechProb==null || it.noSpeechProb.isFinite())
                org.junit.Assert.assertNull("Invalid pinned upstream no-speech must be unavailable",it.noSpeechProb)
                putInt("asr_text_token_count",it.textTokenCount)
                it.meanTextLogProb?.let { value -> putDouble("asr_mean_text_logprob",value) }
                it.noSpeechProb?.let { value -> putDouble("asr_no_speech_prob_max",value) }
                putBoolean("asr_quality_calibrated",false)
                putBoolean("asr_no_speech_available",false)
            }
            if (reference.isNotBlank()) {
                val refWords = words(reference); val hypWords = words(text)
                val edits = distance(refWords,hypWords)
                putInt("asr_reference_words",refWords.size); putInt("asr_word_edits",edits)
                putFloat("asr_normalized_wer",edits.toFloat()/maxOf(1,refWords.size))
                val numericEdits = distance(numericEquivalent(refWords),numericEquivalent(hypWords))
                putInt("asr_numeric_word_edits",numericEdits)
                putFloat("asr_numeric_equivalent_wer",numericEdits.toFloat()/maxOf(1,refWords.size))
            }
            putFloat("asr_rtf",elapsed.toFloat()/(realFrames*10))
        })
        val phrase = args.getString("expectedPhrase")
        if (!phrase.isNullOrBlank()) assertTrue("Required reference phrase absent",
            words(text).joinToString(" ").contains(words(phrase).joinToString(" ")))
        return text // Never print fixture text or transcripts into logcat.
    }
    @Test fun decodesWireIntoIdenticalMelThenSpanish() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val root = instrumentation.targetContext.filesDir
        val stream = File(root,"whisper-smoke/stream.mel1").readBytes()
        val fixture = File(root,"whisper-smoke/mel.f32").readBytes()
        val events = mutableListOf<MelEvent>()
        val assembler = MelSessionAssembler { events.add(it) }
        val framer = MelStreamFramer()
        for (block in stream.asList().chunked(137)) {
            for (wire in framer.feed(block.toByteArray())) {
                val packet = MelTransport.decode(wire) ?: error("Invalid wire fixture")
                check(assembler.accept(packet))
            }
        }
        val window = events.filterIsInstance<MelEvent.Window>().single()
        assertTrue(events.filterIsInstance<MelEvent.Ended>().single().incomplete.not())
        val expected = ByteBuffer.wrap(fixture).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        for (i in window.mel.indices) org.junit.Assert.assertEquals(expected.get(),window.mel[i],1e-6f)
        val handle = WhisperNative.open(modelFile(root).absolutePath)
        try {
            val text = measured(handle,window.mel,window.realFrames,"MEL1-codec-to-mel")
            assertTrue("Synthetic Spanish transcription lacks known word",text.contains("prueba",ignoreCase=true))
        } finally { WhisperNative.close(handle) }
    }
    @Test fun decodesExternalMelAndEnforcesLifecycle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val root = instrumentation.targetContext.filesDir
        val model = modelFile(root)
        val fixtureName = args.getString("fixtureName") ?: "mel.f32"
        require(fixtureName in listOf("mel.f32","accuracy20.f32","accuracy30.f32",
            "replay-received.f32","replay-float.f32","replay-official.f32"))
        val replayOutputName = args.getString("replayOutputName")
        // Explicit local evaluation artifact only; names cannot escape fixture folder.
        require(replayOutputName == null || replayOutputName in listOf(
            "received-window0","received-window1","float-window0","float-window1",
            "official-window0","official-window1"))
        if(replayOutputName != null) require(fixtureName == "replay-${replayOutputName.substringBefore("-window")}.f32") {
            "Replay output label must match fixture profile"
        }
        val fixture = File(root, "whisper-smoke/$fixtureName")
        require(model.isFile && fixture.isFile) { "Provision model and synthetic mel fixture before this test" }
        val realFrames = args.getString("realFrames")?.toInt() ?: 1000
        val expected = args.getString("expectedWord") ?: ""
        val bytes = fixture.readBytes()
        require(bytes.size == 80 * 3000 * 4)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val mel = FloatArray(80 * 3000)
        buffer.get(mel)
        val handle = WhisperNative.open(model.absolutePath)
        assertTrue(handle > 0)
        try {
            val text = measured(handle,mel,realFrames,"direct-mel")
            if(replayOutputName != null) {
                File(root,"whisper-smoke/replay-$replayOutputName.txt").writeText(text,Charsets.UTF_8)
            }
            assertTrue("External mel produced no text", text.isNotBlank())
            if (expected.isNotBlank()) assertTrue("Synthetic fixture word absent", text.contains(expected, ignoreCase = true))
            val malformed = mel.copyOf().also { it[0] = Float.NaN }
            try {
                WhisperNative.transcribeMel(handle, malformed, 3000, realFrames)
                fail("Nonfinite input must be rejected")
            } catch (_: IllegalArgumentException) { }
            try {
                WhisperNative.transcribeMelBenchmark(handle,mel,3000,realFrames,2)
                fail("Invalid benchmark decoder must be rejected")
            } catch (_: IllegalArgumentException) { }
        } finally {
            WhisperNative.close(handle)
            WhisperNative.close(handle)
        }
        try {
            WhisperNative.transcribeMel(handle, mel, 3000, realFrames)
            fail("Closed handle must be rejected")
        } catch (_: IllegalStateException) { }
    }
}

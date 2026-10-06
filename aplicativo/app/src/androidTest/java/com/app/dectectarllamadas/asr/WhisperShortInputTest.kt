package com.app.dectectarllamadas.asr

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Native duration contract only; no microphone, calls, private fixture or accuracy claim. */
class WhisperShortInputTest {
    @Test fun oneToNinetyNineRealFramesAreAcceptedWithoutInventingDuration() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val model = WhisperModels.select(instrumentation.targetContext.filesDir)
        val handle = WhisperNative.open(model.file.absolutePath)
        try {
            // Raw silence normalized with Whisper's real-frame frontend contract.
            // Decoder may legitimately return no words for a 10 ms input.
            for(frames in listOf(1,9,69,99,100)) {
                val mel = MelSessionAssembler.normalize(FloatArray(frames*80) { -10f },frames)
                val result = WhisperNative.transcribeMelDetailed(handle,mel,3000,frames)
                assertTrue(result.textTokenCount >= 0)
                assertNull(result.noSpeechProb)
                instrumentation.sendStatus(0,Bundle().apply {
                    putInt("short_input_actual_frames",frames)
                    putInt("short_input_duration_ms",frames*10)
                    putInt("short_input_text_tokens",result.textTokenCount)
                    putBoolean("short_input_native_success",true)
                    putBoolean("quality_validated",false)
                })
            }
            for(frames in listOf(0,3001)) {
                try {
                    WhisperNative.transcribeMelDetailed(handle,FloatArray(240000),3000,frames)
                    fail("Invalid duration must be rejected: $frames")
                } catch (_: IllegalArgumentException) { }
            }
        } finally { WhisperNative.close(handle) }
    }
}

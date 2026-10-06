package com.app.dectectarllamadas.context.semantic

import androidx.test.platform.app.InstrumentationRegistry
import com.app.semanticbridge.LocalWindowModel
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Actual mixed-package JNI/linkage checks, no call/audio capture or fraud warnings. */
class LocalSemanticRuntimeTest {
    @Test fun runtimeLinkageWithWhisperAndOnnx() {
        System.loadLibrary("call_whisper")
        assertNotNull(ai.onnxruntime.OrtEnvironment.getEnvironment())
        System.loadLibrary("litertlm_jni")
        assertTrue(LocalWindowModel.configurationSmoke())
    }
    @Test fun missingModelIsExplicitUnavailableNeverSafe() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        fun asset(path:String)=context.assets.open(path).use{it.readBytes().toString(Charsets.UTF_8)}
        val prompt=asset("semantic/v8-prompt.txt"); val schema=asset("semantic/v8-schema.json")
        val sha=MessageDigest.getInstance("SHA-256").digest(prompt.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
        assertEquals(LocalWindowModel.PROMPT_SHA,sha)
        LocalWindowModel(context,File(context.cacheDir,"missing-semantic-model-${System.nanoTime()}"),prompt,schema).use { runtime ->
            val result=runtime.prepare()
            assertEquals("UNAVAILABLE",result.status); assertNull(result.category)
            assertEquals("model_missing_or_size",result.reason)
            runtime.requestStop()
        }
    }
}

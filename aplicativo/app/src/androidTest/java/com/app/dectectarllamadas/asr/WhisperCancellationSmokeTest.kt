package com.app.dectectarllamadas.asr

import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Local existing model and synthetic MEL only. No calls, microphone, network or transcript logs. */
class WhisperCancellationSmokeTest {
    @Test fun invalidCancellableJobOrThreadIsRejectedBeforeHandleLookup() {
        val capacity = WhisperNative.cpuThreadCapacity()
        val mel = FloatArray(240000)
        for ((jobId,threads) in listOf(0L to 1, -1L to 1, 1L to 0, 1L to (capacity+1))) {
            try {
                WhisperNative.transcribeMelCancelable(0,mel,3000,100,threads,jobId,false)
                fail("Invalid cancellable parameters accepted")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun cancelBeforeNativeStartPersistsAndDoesNotPoisonNewerJob() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val model = WhisperModels.select(instrumentation.targetContext.filesDir,true)
        val handle = WhisperNative.open(model.file.absolutePath)
        val threads = minOf(8,WhisperNative.cpuThreadCapacity())
        val mel = MelSessionAssembler.normalize(FloatArray(80*100) { -10f },100)
        try {
            assertTrue(WhisperNative.cancelThrough(handle,1))
            try { WhisperNative.transcribeMelCancelable(handle,mel,3000,100,threads,1,false); fail("Pre-start cancellation lost") }
            catch (_: WhisperInferenceCancelledException) { }
            assertEquals(0L,WhisperNative.lastAbortObservedJob(handle)) // Pre-start guard, not upstream callback.
            val next = WhisperNative.transcribeMelCancelable(handle,mel,3000,100,threads,2,false)
            assertNull(next.noSpeechProb)
            assertTrue(next.textTokenCount>=0)
        } finally { WhisperNative.close(handle) }
        assertFalse(WhisperNative.cancelThrough(handle,3))
    }

    @Test fun upstreamCpuAbortCallbackInterruptsInferenceWithoutInferenceMutexWait() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val model = WhisperModels.select(instrumentation.targetContext.filesDir,true)
        val handle = WhisperNative.open(model.file.absolutePath)
        val threads = minOf(8,WhisperNative.cpuThreadCapacity())
        val mel = MelSessionAssembler.normalize(FloatArray(80*2000) { -8f },2000)
        val entered = CountDownLatch(1)
        val outcome = AtomicReference<Throwable?>()
        val job = thread(name="WhisperAbortSmoke") {
            try { entered.countDown(); WhisperNative.transcribeMelCancelable(handle,mel,3000,2000,threads,10,false) }
            catch (error: Throwable) { outcome.set(error) }
        }
        try {
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            SystemClock.sleep(250) // Existing base full encoder runs substantially longer on target CPU.
            val started = SystemClock.elapsedRealtime()
            assertTrue(WhisperNative.cancelThrough(handle,10))
            val cancellationCallMs = SystemClock.elapsedRealtime()-started
            job.join(15000)
            assertFalse("Inference failed to cooperate",job.isAlive)
            assertTrue("Cancellation returned partial output or ordinary failure",outcome.get() is WhisperInferenceCancelledException)
            assertEquals("Cancellation did not reach upstream callback",10L,WhisperNative.lastAbortObservedJob(handle))
            val abortToReturnMs = SystemClock.elapsedRealtime()-started
            // Reuse the exact same native state after a real in-graph abort.
            // The new positive ID must not inherit either cancellation or partial segments.
            val nextMel = MelSessionAssembler.normalize(FloatArray(80*100) { -10f },100)
            val recovered = WhisperNative.transcribeMelCancelable(handle,nextMel,3000,100,threads,11,false)
            assertNull(recovered.noSpeechProb)
            assertTrue(recovered.textTokenCount>=0)
            assertEquals("New job inherited stale callback cancellation",10L,WhisperNative.lastAbortObservedJob(handle))
            instrumentation.sendStatus(0,Bundle().apply {
                putBoolean("upstream_abort_callback_observed",true)
                putLong("cancel_request_call_ms",cancellationCallMs)
                putLong("cancel_request_to_native_return_ms",abortToReturnMs)
                putBoolean("same_handle_job_after_real_abort_completed",true)
                putBoolean("five_second_target_validated",false)
            })
        } finally {
            WhisperNative.cancelThrough(handle,10)
            job.join(15000)
            WhisperNative.close(handle)
        }
    }
}

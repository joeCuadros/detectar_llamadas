package com.app.dectectarllamadas.asr

/** CPU-only multilingual 80-band Whisper, Spanish. Invoke on a dedicated worker, never the main thread.
 * Input is already-normalized, mel-major [80][3000] Whisper log-mel, not PCM/MFCC.
 * Native registry serializes lifecycle/inference even if callers race.
 */
object WhisperNative {
    init { System.loadLibrary("call_whisper") }

    external fun open(modelPath: String): Long
    /** CPU graph experiment only. Does not change production open(); no silent fallback. */
    external fun openBenchmark(modelPath: String, flashAttention: Boolean): Long
    /** v1.7.6 averages per operation, NOT additive stage totals:
     * sample, encode, decode, batch-decode, prompt. Tuned benchmark resets each invocation.
     */
    external fun benchmarkTimings(handle: Long): DoubleArray
    /** Safe native hardware capacity capped at eight; no model is opened. */
    external fun cpuThreadCapacity(): Int
    /** Production CPU profile: full context, beam 5, unchanged Spanish decoder. */
    external fun transcribeMelConfigured(handle: Long, melMajor: FloatArray,
        paddedFrames: Int, realFrames: Int, effectiveThreads: Int): WhisperResult
    /** Positive monotonically increasing IDs per engine; pre-start cancellation persists.
     * timestamps=false is the production decode; true is the under-transcription retry only. */
    external fun transcribeMelCancelable(handle: Long, melMajor: FloatArray,
        paddedFrames: Int, realFrames: Int, effectiveThreads: Int, jobId: Long, timestamps: Boolean): WhisperResult
    /** Lock-free wrt inference; closed handles return false. Never resets the cancellation watermark. */
    external fun cancelThrough(handle: Long, jobId: Long): Boolean
    /** Diagnostic job ID actually observed by the upstream abort callback; no private content. */
    external fun lastAbortObservedJob(handle: Long): Long
    external fun transcribeMel(
        handle: Long,
        melMajor: FloatArray,
        paddedFrames: Int,
        realFrames: Int,
    ): String
    external fun transcribeMelDetailed(handle: Long, melMajor: FloatArray,
        paddedFrames: Int, realFrames: Int): WhisperResult
    /** Explicit offline benchmark only. Production detailed method remains beam 5. */
    external fun transcribeMelBenchmark(handle: Long, melMajor: FloatArray,
        paddedFrames: Int, realFrames: Int, decoderBeam: Int): WhisperResult
    /** Offline experiment only: reduced encoder context may degrade recognition.
     * audioContext=0 keeps upstream default; otherwise 1..1500, with 2*context >= realFrames.
     * Explicit benchmark threads are bounded to 1..8; legacy/default production remains maximum 4.
     * Opt-in production profiles use the separate configured method, never this benchmark entry point.
     * No production caller uses these tuning overrides. Existing JNI entry points are unchanged.
     */
    external fun transcribeMelBenchmarkTuned(handle: Long, melMajor: FloatArray,
        paddedFrames: Int, realFrames: Int, decoderBeam: Int,
        threads: Int, audioContext: Int): WhisperResult
    external fun close(handle: Long)
}

class WhisperInferenceCancelledException(message: String) : RuntimeException(message)

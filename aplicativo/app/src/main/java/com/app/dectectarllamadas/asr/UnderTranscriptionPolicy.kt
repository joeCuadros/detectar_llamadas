package com.app.dectectarllamadas.asr

/** With no_timestamps whisper sometimes returns one short phrase ("Gracias.") for a full speech
 * window; a timestamped re-decode recovers it. Offline (8 real calls) this rule cut WER 36.3% -> 30.4%
 * with one retry. Always-timestamps loops on other windows, so the retry is only taken when it adds
 * words without exceeding a plausible speech rate. Pure: no native or worker state. */
internal object UnderTranscriptionPolicy {
    /** 10 s: shorter windows legitimately hold a few words. */
    const val MIN_FRAMES = 1000
    private const val MIN_WORDS_PER_SECOND = 0.25
    private const val MAX_WORDS_PER_SECOND = 4.0
    private val whitespace = Regex("\\s+")
    fun wordCount(text: String) = text.trim().split(whitespace).count { w -> w.any { it.isLetterOrDigit() } }
    private fun seconds(realFrames: Int) = realFrames/100.0
    fun shouldRetry(realFrames: Int, text: String, quiet: Boolean) = !quiet && realFrames >= MIN_FRAMES &&
        wordCount(text) < MIN_WORDS_PER_SECOND*seconds(realFrames)
    fun choose(realFrames: Int, first: WhisperResult, retry: WhisperResult): WhisperResult {
        val words = wordCount(retry.text)
        return if (words <= MAX_WORDS_PER_SECOND*seconds(realFrames) && words > wordCount(first.text)) retry else first
    }
}

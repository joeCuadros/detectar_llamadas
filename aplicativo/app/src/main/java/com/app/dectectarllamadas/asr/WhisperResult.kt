package com.app.dectectarllamadas.asr

/** Decoder diagnostics, never a calibrated probability that the transcript is correct.
 * Count/mean include only non-special text tokens with finite plog.
 * noSpeechProb is unavailable (null) on pinned v1.7.6's multi-token prompt
 * path because upstream reads an unfilled/stale logit row. No decoder gating
 * or transcript is changed by this metadata restriction.
 */
data class WhisperResult(val text: String, val textTokenCount: Int = 0,
    val meanTextLogProb: Double? = null, val noSpeechProb: Double? = null) {
    init {
        require(textTokenCount >= 0)
        require(meanTextLogProb == null || (textTokenCount > 0 && meanTextLogProb.isFinite()))
        require(noSpeechProb == null || (noSpeechProb.isFinite() && noSpeechProb in 0.0..1.0))
    }
}

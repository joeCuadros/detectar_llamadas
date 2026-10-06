# Uncalibrated decoder quality

One inference returns unchanged text and diagnostics through `WhisperResult`.
`transcribeMel` remains available; production uses `transcribeMelDetailed` with
the same parameters, native owner and mutex. No model, beam, prompt, silence
gate, transport, window or generation policy changes.

* `textTokenCount`: token IDs below end-of-text (excluding special/timestamp
  tokens) with finite `plog`.
* `meanTextLogProb`: arithmetic mean over these tokens, or null for zero tokens.
  This is our text-token mean, not the internal decoder average or a calibrated
  probability that the transcript is correct.
* `noSpeechProb`: unavailable/null for this pinned multi-token prompt path:
  upstream reads an unfilled/stale prompt-logit row. This metadata restriction
  does not modify upstream decoding or skip logic. Never used by us to delete speech.

ASR JSONL records `quality_calibrated=false`, `text_token_count`,
`mean_text_logprob`, `no_speech_prob_max` alongside generation, revision and
accepted/suppressed flags. Unknown values are null, never NaN or fake confidence.
`no_speech_available=false` and `quality_source` identify the affected pinned
path. Historical raw no-speech values are invalid; see the source audit document.
Status only says `calidad no validada`; there are no new thresholds/percentages.
Existing fake recognizers use a default detailed adapter with unknown metadata.
DTO validation rejects nonfinite values. No timestamps or entropy are claimed.
Upstream private entropy measures repeated token IDs, not vocabulary uncertainty.

Instrumentation direct fixture test accepts `detailedResult=true` to exercise
JNI construction and report numeric diagnostics from one inference without
logging transcript content. Runtime JNI validation remains a device test.

Device A/B exposed a crucial limitation: small-q5_1 returned only an introduction
(13 tokens) with a higher mean plog (-0.2571) than the fuller base result
(61 tokens, -0.5651). No-speech was similarly low for both. Therefore a better
mean plog or low no-speech is NOT evidence of transcript accuracy/completeness;
neither can justify an automatic confidence gate.

## Explicit experimental decoder benchmark

`transcribeMelBenchmark(..., decoderBeam)` accepts only 1, 3 or 5. Instrumentation
argument `decoderBeam=1|3|5` selects it and returns detailed diagnostics from
that one inference. 1 uses GREEDY best_of=1; 3/5 use BEAM width 3/5. Production
methods keep BEAM 5. No global mutable decoder switch exists. Spanish,
suppress_nst=true, temperature=0, temperature_inc=0, no-context and the full
80x3000 encoder context are unchanged; audio_ctx is not truncated. There is no
new prompt or silence gate. Results are experiments, not production selection.

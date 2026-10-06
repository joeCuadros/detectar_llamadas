# No-speech score audit — pinned whisper.cpp1.7.6

## Conclusion

Current `no_speech_prob_max` is **not a validated speech/no-speech diagnostic**.
On freshly initialized multilingual Spanish contexts, source inspection explains
the observed near-uniform `~1.928e-5` across speech, silence, noise and models:
the no-speech extraction reads a prompt-logit row that was not copied out of
the decoder. This is an accidental uniform/stale-row result, not an intentional
model confidence placeholder and not evidence that silence is speech.
Do not display it as a speech probability or use it for an automatic gate.
`quality_calibrated=false` alone does not establish that the raw value is valid.

CodeGraph was consulted first. The ignored vendored dependency is not indexed,
so the exact cached upstream source was inspected directly. No app/native
dependency was edited and no CPU inference was performed for this audit.

## Exact source path

Primary source: [whisper.cpp v1.7.6](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/src/whisper.cpp).
Cached source: `aplicativo/app/.cxx/Debug/3i305s5w/arm64-v8a/_deps/whisper_source-src/src/whisper.cpp`.

1. **L544–555, `whisper_batch_prep_legacy`:** initializes every
   `batch.logits[i]=0`, then sets only `batch.logits[n_tokens-1]=1`.
2. **L6941–6964:** multilingual Spanish transcription initializes SOT,
   language and transcribe tokens; `no_timestamps=true` adds NOTIMESTAMPS.
   With `no_context=true`, there is no past-text prefix: the initial prompt has
   four tokens and SOT is row0, not the last row.
3. **L7117–7120:** prepares that batch and invokes `whisper_decode_internal`.
4. **L2965–2971:** resizes `wstate.logits` to `n_tokens*n_vocab`, but skips
   copying any tensor row whose `batch.logits[i]==0`. Thus only row3 is copied.
   Fresh vector elements in row0 are zero; reused storage can retain older values.
5. **L7125–7133:** no-speech calls `whisper_compute_logprobs(state->logits,
   n_logits,...)` and `whisper_compute_probs(...)`, then selects the NOSPEECH ID.
   Those helpers iterate the **first** `n_logits` entries: row0, not copied row3.
   The log-prob helper also takes its maximum over the complete vector
   (L6113), while summing only the first row; this does not restore missing data.
6. **L7612/L7657:** copies `state->no_speech_prob` into output segments;
   **L8027–8032** getters return it unchanged. Taking a maximum across segments
   cannot repair invalid input values.

Uniform softmax over an unfilled zero row yields `1/51865≈1.928e-5`
(or `1/51866` for a different vocabulary size), with small float rounding
variation. Existing fresh-process logs agree with this mechanism. Source-level
inspection establishes the missing-copy path; a dedicated isolated instrumented
A/B remains necessary to verify repaired values and reused-context behavior.

## What is NOT the cause

* No-speech extraction occurs **before** `whisper_process_logits` filtering
  (L7136 onward), so `suppress_nst=true` is not the source of this uniform score.
* Temperature0, beam width and the external-mel `full(nullptr,0)` path do not
  change that prompt-row selection. PCM and external mel share this decoder path.
* Ordinary token probabilities use the selected last-row offset
  `decoder.i_batch*n_logits` (L6170), so this audit does not show that all token
  `plog` values are placeholders. Their correctness probabilities remain uncalibrated.
* With a reused context, the skipped row may be stale instead of exactly zero.
  A nonuniform value alone therefore does not demonstrate a valid no-speech score.

## Minimal future validation, not implemented here

Metadata-only correction applied: our JNI now returns null for this field,
the worker reports null/unavailable with a source reason, and the host probe
does the same. Mean text-token plog remains available and uncalibrated. Historical
JSON hypotheses, timings and raw scores are preserved: their no-speech values
must be regarded as invalid under this audit, not silently rewritten.
No upstream decoding, fallback, transcript or skip behavior was patched.

First expose this score as unavailable/invalid for the affected pinned path,
preserving historical raw values with an explicit validity reason. In an
isolated dependency experiment, copy the initial SOT row before softmax;
do **not** merely select the last prompt row, which predicts text after the task
prefix and is not the intended SOT no-speech distribution. Check a fresh and a
reused context on speech/silence/noise with both PCM and supplied mel, and inspect
decoder side effects before adopting a patch: upstream also uses the score in
fallback/skip logic (L7528/L7558). Correcting it may alter transcripts. No new
confidence threshold, speech deletion, calibrated percentage or model promotion
is justified by this audit.

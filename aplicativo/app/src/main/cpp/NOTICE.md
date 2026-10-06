# Native speech dependency

`whisper.cpp` v1.7.6 (including bundled ggml) is fetched from the official
ggml-org repository; archive SHA256:
`166140e9a6d8a36f787a2bd77f8f44dd64874f12dd8359ff7c1f4f9acb86202e`.
Upstream MIT license remains in fetched source `LICENSE`; an exact copy is
included in the APK assets as `whisper.cpp.txt` (from `cpp/licenses`).
Source: https://github.com/ggml-org/whisper.cpp/tree/v1.7.6

CMake fetches source only during a first configure. Cached builds can run offline.
The model is separate, outside the APK and Git, provisioned explicitly with
`tools/download-whisper-model.ps1 -Model tiny|base`. The official converted
multilingual tiny identity is SHA1 `bd577a113a864445d4c299885e0cb97d4ba92b5f`;
base is `465707469ff3a37a2b9b8d8f89f2f99de7299dac`. The app prefers base if
provisioned and otherwise explicitly labels the tiny fallback in UI/transcripts.
Source and model provenance: https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/models/README.md

The JNI accepts normalized mel-major 80 x 3000 values. Only 10..3000 real frames
are decoded; timestamps, waveform VAD and PCM frontend are disabled. Handles are
registry IDs, not pointers; a per-engine mutex serializes inference and close.
Neither input features nor transcripts are written to system logs.
Decoding uses Spanish beam search 5, temperature 0 without sampling fallback,
non-speech-token suppression, and no script/fraud-vocabulary prompt. This is an
accuracy candidate, not a proven WER improvement; device latency must be measured.
Instrumentation accepts `modelName=tiny|base` and reports numeric normalized WER,
inference time and RTF on synthetic fixtures without logging transcript content.
Numeric-equivalent WER is separate from unchanged standard normalized WER and
only maps 4/cuatro, 7/siete, 2/dos, 9/nueve, 10/diez. An optional `expectedPhrase`
assertion tests retained context, and reference text is never a decoding prompt.
Thirty-second (3000-frame) non-overlapping windows match Whisper's trained context
and amortize the fixed encoder cost. Samsung A71 measured base-beam 11.309 s for
a 9.33 s fixture (RTF 1.212), making 10 s cadence unsafe. A separate local synthetic
29.17 s script benchmark retained all 60 words with base-beam, whereas a 20 s cut
lost part of a negation phrase (3.33% normalized WER). These are fixture results,
not guarantees for live calls. Final context waits up to 30 s plus inference;
low-latency overlap/local-agreement streaming remains future work. JNI stays
80 x 3000, true duration separate from padding; both models use this window.
Sub-second final tails are
still omitted but now explicitly mark incomplete without canceling valid queued
inference. Overlap/context/VAD/resampling improvements require separate evidence.

Debug APKs compile native kernels with `-O3`, without fast-math or NDEBUG,
while keeping Android debugging and portable ARMv8-a. Before this option the
actual Debug compile commands had no optimization flags (Clang defaults to
`-O0`), and two synthetic device smoke tests took 122.124 s total. The optimized
build requires the same-fixture device A/B measurement; performance improvement
is not claimed solely from compiler settings. CPU ISA variants remain disabled.

Progressive ASR now recalculates cumulative 10 s and 20 s provisional snapshots
inside each unchanged 30 s source context, then commits exactly one final result
at 30 s or EOS (minimum 1 s). Provisional text is labeled and replaced, not
appended as evidence. First update requires 10 s capture plus queue/inference;
this is not a 3 s latency guarantee or LocalAgreement implementation. Context
across 30 s boundaries and overlap remain unsupported. One pending snapshot is
bounded: newer cumulative revisions coalesce; pending finals take priority.
A second final is rejected explicitly with omitted offset/duration and an
incomplete marker while preserving the older queued final. EOS does not cancel
valid queued work. Diagnostic job metrics include provisional/revision/window
identifiers and exclude capture latency from queue/inference durations.

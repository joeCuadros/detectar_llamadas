# VAD1 Android: compatibility SHADOW, not ASR gating

The receiver keeps MEL1→Whisper unchanged. VAD1 is a separate lossy waveform sidechannel **only for Silero**; it is never passed to PCM recording, MEL assembly or Whisper. No silence/score closes a call. Heartbeats do not start sessions or replace MEL identity. Results are uncalibrated annotations, not fraud/voice guarantees.

## Protocol

32-byte LE header: `VAD1`, bootu32@4/sessionu32@8/source8koffsetu32@12/rateu16@16=8000/countu16@18/lengthu16@20/codec@22=1/channels@23=1/flagsu16@24/versionu16@26=1/CRC32@28. CRC covers bytes0..27 + payload32..end; malformed packets are rejected before VAD.

Data flags0, count1..240; payload first predictorLE16/indexu8(0..88)/reserved0, followed by count−1 standard IMA ADPCM nibbles LSB first. Unused high nibble is zero. Length `4+count/2`. Each block independently decodable; predictor and initial index travel with the block. EOS1/HB2 require count0/length0. PCM1 remains PCM16; MEL1 Rice compresses features, not audio. This adds transport bandwidth: count240 VAD1 is156bytes/30ms (~5.2kB/s) before RFCOMM overhead, alongside MEL1. Actual DSP/link headroom must be measured.

## Lifecycles and isolation

CRC/framing/short bounded ADPCM decode happen at reception; inference/model loading/disk do not. Worker queue32 packets, exclusive model owner, CPU1thread, 256sample chunks/context32/state2×1×128. Model asset hash pinned `1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3`. Each owned tensor/result/session closes; global OrtEnvironment is not closed.

Boot/session/sourceoffset preserved. Duplicates/retired sessions rejected; gaps are UNKNOWN, **not zeros**. Pending buffers/state reset on discontinuity, reconnect/new worker or queue epoch invalidation. Overflow drops old pending work and cancels late scores; UNKNOWN diagnostics and counters identify it. EOS partial is zero-padded only for model decision, recording its actual span/padding. Session transition may invalidate old queued EOS: this is incomplete/UNKNOWN, not success. Backend failure is isolated from MEL receiver/ASR. No score changes MEL contents, normalization, decoder or window boundaries.

Diagnostics callback only offers into a bounded128queue; independent disk thread caps each JSONL file2MiB. Disk errors/drops cannot block receiver/inference. `observed_watermark` is present only for scored validated observed spans, UNKNOWN has null. Boot/session/source spans, epoch and MEL identity match are recorded. `mel_identity_matched` is a contemporaneous comparison, **not** full frame alignment or a guarantee that data arrived synchronously. Receiver status logs drops/failures/disk errors; no UI change.

## Tests/build

JVM tests cover IMA vector, CRC, bytewise mixed framing/resync without MEL mutation, unknown gaps/padding, session reset/retired data, heartbeat/silence and bounded overflow/late-result cancellation. Instrumentation `officialModelZeroChunkAndResetGolden` checks five official host zero-chunk scores and reset on real Android ORT. Private call replay is optional and **not stored in tracked assets**: `privateAdpcmReplayAgainstHostGolden` needs relative app-private `vadWirePath`/`vadExpectedPath` arguments. Canonical paths must remain inside filesDir; sizes≤4MiB. Expected JSON: `{model_sha256,samples,scores:[{start,end,score,paddedSamples,kind}]}`. Model runs only on ADPCM-decoded waveform; compare each host golden score≤1e−4 and exact spans/padding. Reports only counts/diff/time, no waveform/transcript. Without args replay is skipped, not reported as a real-call pass.

Dependency `com.microsoft.onnxruntime:onnxruntime-android:1.27.0`; official model/LICENSE/provenance supplied by coordinator under `app/src/main/assets/vad`. SDK37/NDK27.1.12297006/CMake3.22.1, configured Gradle/JDK are required. Coordinator owns builds/install/device validation; no model downloading or device operations by this agent. JVM success does not prove link/runtime performance. Production gating requires diverse-corpus recall/negation coverage, ADPCM-vs-original VAD comparison, load/link/CPU budgets and model-runtime device proof first.

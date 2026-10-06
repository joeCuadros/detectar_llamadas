# Local alignment diagnostics

The receiver offers validated MEL1 packets to a separate disk actor; no disk I/O
or ASR inference runs in the SPP receive thread. It copies at most one bounded
packet per offer. Data queue32, reserved EOS queue4, eight live session records,
sixteen retired keys; sequence numbers preserve data-before-EOS across queues.

Files are private app storage `files/diagnostics/MEL_boot_session_unique.mel1`
plus JSON metadata. Wire bytes (header, CRC, codec, quantized matrix, offsets and
EOS) are preserved exactly; heartbeat is excluded, gaps are never filled. Limits
are 4 MiB and 120 source seconds per call, reserving EOS space. `.part` becomes
published output after EOS or asynchronous shutdown. Missing EOS, dropped offers,
source gaps, initial partial capture, caps or disk errors mark incomplete. The
raw file is diagnostic features, not an audio recording; no fake PCM is created.
Disk errors are reported as numeric counters without payload or transcripts.

`ASR_metrics_unique.jsonl` is written exclusively by the inference owner, capped
at 256 KiB. Records contain model/session/generation, source offset, real frame
count, monotonic submitted/start/end time, queue/inference milliseconds, accepted
or outdated/error state. They do NOT contain recognized text or feature values.
Reported queue/inference time starts after a window is assembled: it excludes
the 30-second capture window and roughly100 source-sample frontend lookahead,
and must not be labeled end-to-end alert latency. Diagnostic failures cannot
stop ASR. These local artifacts are not uploaded automatically.

Align host USB PCM by boot/session/source offsets, not Windows wall-clock file
timestamps. Replay only CRC-valid packets and inspect metadata before evaluating
WER. An incomplete diagnostic capture is not proof of transport loss: separately
check writer drops, source gaps and actual transport telemetry.

## Progressive paced instrumentation

Run only `WhisperNativeSmokeTest#pacedProgressiveReplayProducesProvisionalBeforeEosAndOneFinal`
with no active service/call. Provision `files/models/ggml-base.bin` and
`files/whisper-smoke/accuracy30-stream.mel1` (2917 real frames, codec3 + EOS,
SHA256 e0eca9dcd96cde362440dd00b05653d6272f6b05b4beeba08c36e4ae894a7f50).
The test replays locally according to source offset/duration (~80 ms packets),
through the actual assembler and real native-backed worker. It requires a
nonempty provisional before EOS and exactly one accepted final with the critical
negation phrase, checking stored final text against UI text without duplicates.
Optional `expectedText` enables separate standard/numeric-equivalent WER; it is
reference-only, never a decoding prompt. `expectedPhrase` overrides the assertion.
Reported first/final timing includes simulated capture plus compute, unlike the
worker's per-job queue/inference metrics. Status output contains numeric values
only; transcript text remains local. This is not a live Bluetooth/jitter test.

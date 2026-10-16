# Local ASR CPU probe

`tools/asr_host_probe.cpp` benchmarks normalized mel directly, without PCM
frontend, network, GPU, device access or transcript stdout. Source is pinned
whisper.cpp **1.7.6**, cached from the official archive SHA256
`166140e9a6d8a36f787a2bd77f8f44dd64874f12dd8359ff7c1f4f9acb86202e`.
Existing WSL Release static libraries live under
`firmware/build/whisper-host-smoke/build/whisper-build`. Their CMake cache reports
version1.7.6 and CUDA/OpenMP OFF. No package installation is required.

## Build in WSL Debian

From `/mnt/d/proyectos/proyecto/detectar_llamadas`:

```sh
src=aplicativo/app/.cxx/Debug/3i305s5w/arm64-v8a/_deps/whisper_source-src
libs=firmware/build/whisper-host-smoke/build/whisper-build
out=firmware/build/asr-benchmark-20261004/host
mkdir -p "$out"
c++ -O3 -std=c++17 tools/asr_host_probe.cpp -I "$src/include" -I "$src/ggml/include" \
  "$libs/src/libwhisper.a" "$libs/ggml/src/libggml.a" -ldl \
  "$libs/ggml/src/libggml-cpu.a" "$libs/ggml/src/libggml-base.a" \
  -lm -pthread -o "$out/asr_host_probe"
```

## Contract

```sh
asr_host_probe MODEL MEL_F32 BANDS REAL_FRAMES BEAM OUTPUT_JSON
```

* Input: little-endian float32, normalized mel-major `[80|128][3000]`.
* Bands80/128, realFrames1..3000, beam1/3/5; exact byte count, full read and
  finite values required. The loaded model must match bands and be multilingual.
* 1=GREEDY best_of1;3/5=BEAMwidth. Spanish, suppress_nst=true, temperature0,
  temperature_inc0, no_context=true, no timestamps/VAD, audio_ctx override0.
  All3000 input frames are retained; real duration is separate from padding.
* JSON local output contains text, dimensions, compatibility, load/inference
  milliseconds, peak/loaded RSS KiB and uncalibrated quality diagnostics. The
  token mean excludes special/timestamp IDs and nonfinite `plog`; no-speech is
  maximum valid segment probability, nullable without a segment.
* Output is `.part` then POSIX rename. Stdout contains status/inference time only.
  Exit0=success,1=validated input/model/inference failure (JSON reason),
  2=usage,3=output publication failure.
* RSS is Linux process memory, not Android memory; isolated one-process-per-case
  runs are necessary. Host latency is not mobile latency or live-call latency.

## Initial checks

Ignored `host/smoke-tiny-beam5.json` successfully decoded the existing synthetic
Spanish 933-frame fixture. Tests rejected truncated float data, nonfinite mel,
beam2, corrupt model header and128-band input against an80-band model. Outputs
are under the ignored benchmark folder, not Git. Fixture/model identities and
reference scoring belong to the corpus manifest/evaluator; the probe does not
invent WER for approximate real-call references or treat token mean as accuracy.

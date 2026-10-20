# On-device small LLMs (<= ~2B) on Android CPU as a Spanish "scam intent judge"

Scope note: almost all published phone numbers are from FLAGSHIP SoCs (Snapdragon 8 Gen 3 / 8 Elite, S24/S25/S26 Ultra). I found NO primary measured llama.cpp or LiteRT-LM number for a Snapdragon 7-series or Dimensity 7xxx/8xxx phone with a 1B-class model. Every latency below carries its device class; mid-range estimates are explicitly marked as inferences.

## 1. Candidate models and Spanish / multilingual quality

### Takeaway
Among <=1.2B models, LFM2-700M/1.2B and Qwen3-1.7B have the best published multilingual scores; Gemma 3 1B and Llama 3.2 1B are weaker on multilingual knowledge (MMMLU ~34-38), and Gemma 3 270M has no published multilingual scores at all. No Spanish-specific per-language numbers were found for any of these small models; Salamandra-2B and Qwen2.5-1.5B are cited by La Leaderboard as best "resource-constrained" options for Spanish.

### Cited Findings
- LFM2 tech report, Table 6 (internal harness): MMMLU / MGSM / IFEval / MMLU — LFM2-350M 37.99 / 29.52 / 65.12 / 43.43; LFM2-700M 43.28 / 45.36 / 72.23 / 49.90; LFM2-1.2B 46.73 / 55.04 / 74.89 / 55.23; Qwen3-0.6B 30.84 / 41.28 / 64.24 / 44.93; Qwen3-1.7B 46.51 / 66.56 / 73.98 / 59.11; Llama-3.2-1B 38.15 / 29.12 / 52.39 / 46.60; Gemma-3-1B 34.43 / 43.60 / 62.90 / 40.08 (vendor-run evaluation; treat as favourable to LFM2) — [LFM2 Technical Report, arXiv 2511.23404](https://arxiv.org/html/2511.23404v1)
- Same report, Table 7: SmolLM3-3B 50.02 MMMLU / 68.72 MGSM / 72.44 IFEval; LFM2-2.6B 55.39 / 74.32 / 79.56 — [arXiv 2511.23404](https://arxiv.org/html/2511.23404v1)
- LFM2 family: dense 350M, 700M, 1.2B, 2.6B; 32K context; 10-12T pretraining tokens; deployment via ExecuTorch, llama.cpp, vLLM — [arXiv 2511.23404 abstract](https://arxiv.org/abs/2511.23404)
- LFM2-1.2B card lists Spanish as an officially supported language; pretraining mix ~75% English, 20% multilingual, 5% code; Liquid advises against knowledge-intensive or programming tasks — [LFM2-1.2B model card](https://huggingface.co/LiquidAI/LFM2-1.2B/blob/26bb21ffbfe2d9527e007758ddddb3700955d2af/README.md)
- Gemma 3 270M IT: HellaSwag 37.7, PIQA 66.2, ARC-c 28.2, WinoGrande 52.3, BBH 26.7, IFEval 51.2; no multilingual results reported for 270M. Gemma 3 1B IT: IFEval 80.2, Global-MMLU-Lite 34.2, WMT24++ 35.9; 1B PT XQuAD 43.9. Training data covers "over 140 languages"; 32K context — [google/gemma-3-270m model card](https://huggingface.co/google/gemma-3-270m)
- Gemma 3 270M: ~170M embedding params + ~100M transformer params, 256k vocabulary, QAT INT4 checkpoints released (Aug 14 2025) — secondary report of Google announcement: [innovatopia.jp](https://innovatopia.jp/ai/ai-news/63229/)
- Synaptics positions Gemma 3 270M as engineered for well-defined tasks like text classification and data extraction (marketing claim, not a measurement) — [Synaptics gemma-3-270m-torq](https://huggingface.co/Synaptics/gemma-3-270m-torq)
- La Leaderboard (Spanish varieties / languages of Spain & LatAm): top-10 dominated by larger models (Gemma-2-9B, Llama-3.1-8B); "for resource-constrained settings, Salamandra-2B and Qwen-2.5-1.5B offer the best performance" (snippet; full tables not extracted) — [La Leaderboard, arXiv 2507.00999](https://arxiv.org/pdf/2507.00999)
- Salamandra 2B is BSC's lightweight model "designed for lightweight deployment on commodity hardware"; instruct variants tuned on public instruction data — [Salamandra Technical Report, arXiv 2502.08489](https://arxiv.org/pdf/2502.08489.pdf); [BSC-LT/salamandra-2b](https://huggingface.co/BSC-LT/salamandra-2b)
- Aitana-2B-S card reports base Salamandra-2B normalized Spanish score ~0.150 (base model, lm-eval-harness; low in absolute terms) — [Aitana-2B-S](https://friendli.ai/models/gplsi/Aitana-2B-S-base)

### Inferences
- For Spanish + noisy ASR input, the realistic quality tier for zero-shot judgment is LFM2-1.2B ≈ Qwen3-1.7B > LFM2-700M > Gemma 3 1B ≈ Llama 3.2 1B > Qwen3-0.6B/LFM2-350M > Gemma 3 270M. Sub-1B models should not be trusted zero-shot; they need fine-tuning.
- Salamandra-2B is attractive for Spanish but at ~2B params its CPU speed will be in the Qwen3-1.7B class (slowest of the shortlist), and it has no first-party LiteRT conversion I found.

### Gaps
- No per-language Spanish scores (e.g., Spanish MMLU slice, Spanish classification) for Gemma 3 270M/1B, Qwen3 0.6B/1.7B, LFM2, SmolLM2/3, Granite small. La Leaderboard numeric tables could not be extracted (PDF compressed).
- No data on robustness of any of these models to ~30% WER Spanish transcripts.
- Granite small (IBM Granite 3.x/4 micro/nano) and SmolLM2 Spanish data not researched in this pass.

## 2. Android runtimes and measured speed / memory

### Takeaway
LiteRT-LM (Google) and llama.cpp are the two mature CPU paths. On a flagship CPU (S24/S25 Ultra) Gemma 3 1B INT4 does ~140-380 tok/s prefill and ~33-55 tok/s decode at ~1 GB RSS; LFM2-350M does ~1,070 tok/s prefill / ~194 tok/s decode in llama.cpp Q4_0 on S25. Gemini Nano via ML Kit Prompt API is device-restricted (flagships, mostly 2025+), foreground-only and quota-limited — unusable for a background call-screening service.

### Cited Findings
LiteRT-LM / MediaPipe (Gemma 3 1B, Samsung S24 Ultra = flagship Snapdragon 8 Gen 3, CPU via XNNPACK 4 threads, cache warm):
- dynamic_int4 (block 128), ctx 1280: prefill 138 tok/s, decode 50 tok/s, TTFT 2.33 s, CPU RSS 982 MB — [litert-community/Gemma3-1B-IT](https://huggingface.co/litert-community/Gemma3-1B-IT)
- dynamic_int4 QAT, ctx 2048: prefill 322, decode 47, RSS 1,138 MB, model 529 MB (MediaPipe); via LiteRT-LM: prefill 379, decode 55, RSS 1,009 MB — [Gemma3-1B-IT card](https://huggingface.co/litert-community/Gemma3-1B-IT)
- dynamic_int8, ctx 1280: prefill 177, decode 33, RSS 1,341 MB, model 1,005 MB; fp32 baseline: 49 / 10 tok/s, RSS 4,123 MB — [Gemma3-1B-IT card](https://huggingface.co/litert-community/Gemma3-1B-IT)
- Longer context costs: int4 block128 at ctx 4096 drops to 87 prefill / 37 decode — [Gemma3-1B-IT card](https://huggingface.co/litert-community/Gemma3-1B-IT)
- GPU (S24 Ultra) int4 QAT: prefill 2,585 tok/s, decode 56; NPU (S25 Ultra) a16w4: prefill 5,836, decode 85 — [Gemma3-1B-IT card](https://huggingface.co/litert-community/Gemma3-1B-IT)
- LiteRT-LM supported-model table (CPU prefill/decode tok/s): Gemma3-1B 177/33 (S24 Ultra, 1,005 MB); Gemma-3n-E2B 111/16 (S24 Ultra, 2,965 MB file); Qwen2.5-1.5B 298/34 (S25 Ultra, 1,598 MB); Qwen2.5-0.5B 251/30 (S24 Ultra, 521 MB); Qwen3-0.6B 165/9 (Vivo X300 Pro, 586 MB — anomalously slow decode); FunctionGemma (270M) 2,238/154 (S25 Ultra, 289 MB); Gemma4-E2B 557/47 CPU on S26 Ultra, peak CPU mem 1,733 MB, file 2.58 GB — [LiteRT-LM overview](https://developers.google.com/edge/litert-lm/overview)
- LiteRT-LM supports CPU/GPU on Android; NPU on Android; models in `.litertlm` format from HF LiteRT Community — [LiteRT-LM overview](https://developers.google.com/edge/litert-lm/overview); [LiteRT-LM Android guide](https://developers.google.com/edge/litert-lm/android)

llama.cpp (Q4_0, batch 1, Samsung Galaxy S25 = flagship Snapdragon 8 Elite; prefill 1K / decode at 1K context):
- LFM2-350M 1,067 / 194.1; LFM2-700M 522 / 104.2; LFM2-1.2B 335 / 69.8; Qwen3-0.6B 318 / 76.7; Qwen3-1.7B 140 / 39.7; Llama-3.2-1B 229 / 54.6; Gemma-3-1B 377 / 67.5; SmolLM3-3B 98 / 26.1 — [LFM2 Technical Report Table 2](https://arxiv.org/html/2511.23404v1)
- At 4K context on the same device prefill drops (e.g., Qwen3-0.6B 136, Gemma-3-1B 295, LFM2-350M 657) — [arXiv 2511.23404](https://arxiv.org/html/2511.23404v1)

Other / mid-range:
- Unverified vendor-blog estimates for 1B Q4_K_M (~800 MB) in llama.cpp: Snapdragon 7 Gen 3 18-25 tok/s CPU decode, 7+ Gen 3 22-28, 6 Gen 3 12-18; no methodology — treat as rough — [Ertas.ai blog](https://www.ertas.ai/blog/llm-android-benchmarks-snapdragon-tensor)
- Generic guide: 2021-era 6 GB phone runs 1-3B quantized at 3-6 tok/s in llama.cpp (no chipset named) — [insiderllm.com](https://insiderllm.com/guides/run-llms-old-phones-mobile-inference/)
- Qualcomm GENIE (NPU, not llama.cpp): Llama 3.2 1B 4-bit ~33.7 tok/s on Snapdragon 8 Elite — [qualcomm/Llama-v3.2-1B-Instruct](https://huggingface.co/qualcomm/Llama-v3.2-1B-Instruct)
- Measurement study on COTS devices (llama.cpp): prefill is driven by big cores; on Snapdragon 8 Gen 3 adding two little cores slowed inference; little cores generally reduce decode speed; Dimensity 9300 (all-big-core) benefits from all cores; going from 64 to 512 prompt tokens cut prefill throughput >10% on most non-Apple devices — [Understanding LLMs in Your Pockets, arXiv 2410.03613](https://arxiv.org/html/2410.03613)
- Prefill is 88.3%-98.8% of total latency on mobile CPU for several tasks — [Fast On-device LLM Inference with NPUs, arXiv 2407.05858](https://arxiv.org/pdf/2407.05858)

ML Kit GenAI / Gemini Nano:
- Prompt API status: Beta (structured output: Alpha; prefix caching: Experimental). Alpha announced Oct 30 2025; Nano built on Gemma 3n architecture — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai); [Android Developers Blog](https://android-developers.googleblog.com/2025/10/ml-kit-genai-prompt-api-alpha-release.html)
- Prompt API devices: Pixel 9/10/11, Galaxy S26 series, Z Fold7/8, Xiaomi 14T Pro/15/15T/15 Ultra/17/17 Ultra, POCO F7 Ultra/F8/X7 Pro/X8 Pro, OnePlus 13/15, Honor Magic 7/8, vivo X200/X300, OPPO Find X8/X9 etc. — essentially flagships/upper-mid 2025+ — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai)
- "GenAI API inference is permitted only when the app is the top foreground application"; background use including foreground services returns BACKGROUND_USE_BLOCKED; per-app inference quota (BUSY) and daily battery quota (PER_APP_BATTERY_USE_QUOTA_EXCEEDED); page does not list supported languages — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai)

### Inferences
- Mid-range CPU (e.g., Snapdragon 7 Gen 1-3 / Dimensity 7xxx with 1-4 A7xx big cores vs flagship X4/Oryon cores) should be roughly 2-4x slower than the S24/S25 flagship numbers in prefill (prefill is compute bound and big-core count bound). This is an estimate, not a measurement.
- ML Kit Prompt API is ruled out for this use case: call screening runs while the dialer (not our app) is foreground, and the API blocks background/foreground-service use; device list excludes most mid-range phones.
- ExecuTorch and MLC LLM were not quantified in this pass; LFM2 explicitly ships ExecuTorch support.

### Gaps
- No primary measured number for any 1B model on Snapdragon 7-series / Dimensity mid-range phone with llama.cpp or LiteRT-LM. Recommend running `llama-bench -p 512 -n 8` on the target Xiaomi.
- No Gemma 3 270M CPU number on Android found directly (FunctionGemma 270M, 2,238/154 on S25 Ultra, is the closest proxy, same architecture).
- Spanish support in Gemini Nano Prompt API not documented on the overview page.

## 3. Feasibility math: 300-600 token prompt + short label, concurrent with whisper.cpp

### Takeaway
Latency is dominated by prefill. On a flagship CPU, a 500-token window costs ~0.5 s (LFM2-350M) to ~1.5-3.6 s (Gemma 3 1B INT4) to ~3.6 s (Qwen3-1.7B); on a mid-range phone expect roughly 2-4x that, i.e. ~1-2 s for 350M-class and ~4-12 s for 1B-class — workable only if judged every ~10-30 s and NOT concurrently with whisper.cpp decoding. CPU contention is the main risk: a concurrent ~300% CPU workload cut llama.cpp decode >90% in a measurement study.

### Cited Findings (inputs to the math)
- Flagship prefill rates: LFM2-350M 1,067 tok/s, Gemma-3-1B 377, Qwen3-0.6B 318, Llama-3.2-1B 229, Qwen3-1.7B 140 (llama.cpp Q4_0, S25) — [arXiv 2511.23404](https://arxiv.org/html/2511.23404v1); Gemma 3 1B LiteRT CPU 138-379 tok/s (S24 Ultra) — [Gemma3-1B-IT card](https://huggingface.co/litert-community/Gemma3-1B-IT)
- Concurrent YOLOv11n workload (~300% CPU) caused decode throughput to drop by >90% at 8 threads; a background music app reduced available RAM by several hundred MB and cut decode >10% when all cores used — [arXiv 2410.03613](https://arxiv.org/html/2410.03613)
- Thermal: on Xiaomi 14 Pro (Snapdragon 8 Gen 3) prime-core frequency fell to nearly half by the 99th round of sustained inference; temperature 34°C -> ~42°C; starting warm (>35°C) lowers performance — [arXiv 2410.03613](https://arxiv.org/html/2410.03613)
- Throttling anecdote: Llama 3.2 1B Q4 on Snapdragon 8 Elite 37.58 tok/s cool -> 25.31 tok/s warm (secondary source) — [buildmvpfast.com](https://www.buildmvpfast.com/blog/on-device-llm-mobile-llama-ios-android-2026)
- Memory: Gemma 3 1B INT4 ~1.0-1.15 GB CPU RSS; INT8 ~1.3-1.5 GB — [Gemma3-1B-IT card](https://huggingface.co/litert-community/Gemma3-1B-IT); Qwen2.5-0.5B LiteRT file 521 MB, FunctionGemma 270M 289 MB — [LiteRT-LM overview](https://developers.google.com/edge/litert-lm/overview)
- Gemma 3 270M INT4: 25 conversations used 0.75% battery on Pixel 9 Pro (secondary report of Google claim; conditions unknown) — [innovatopia.jp](https://innovatopia.jp/ai/ai-news/63229/)
- LiteRT-LM `engine.initialize()` "can take ... up to 10 seconds" — load once per call, not per window — [LiteRT-LM Android guide](https://developers.google.com/edge/litert-lm/android)

### Inferences (worked numbers; 500-token prompt, ~3 output tokens)
- Flagship (S25-class) llama.cpp Q4_0: LFM2-350M 500/1067 ≈ 0.47 s; Qwen3-0.6B ≈ 1.6 s; Gemma-3-1B ≈ 1.3 s; Llama-3.2-1B ≈ 2.2 s; LFM2-1.2B ≈ 1.5 s; Qwen3-1.7B ≈ 3.6 s. Decode of 3 tokens adds <0.1 s for all.
- Mid-range (Snapdragon 7-class), assuming 2-4x slower (unmeasured): 350M ≈ 1-2 s; 0.6B ≈ 3-6 s; 1B ≈ 3-9 s; 1.7B ≈ 7-15 s, before contention with whisper.cpp.
- Memory budget on 4-6 GB phone: whisper.cpp base (~150-200 MB class) + 270M-600M INT4 LLM (~0.3-0.6 GB) fits comfortably; a 1B INT4 (~1 GB RSS) fits but raises LMK (low-memory-killer) risk on 4 GB devices; Gemma 3n E2B (~2-3 GB file) is not advisable.
- Concurrency: whisper.cpp and llama.cpp both want the big cores. Schedule the judge between ASR windows (serialize), cap LLM threads to big-core count, or use incremental prefill (append new transcript tokens to the KV cache instead of re-prefilling the full 500 tokens each window — reduces per-window cost to ~50-150 new tokens).
- Thermal: a 10-30 minute call with continuous ASR plus periodic LLM bursts will hit sustained-throttling territory (~0.5x clocks per the Xiaomi 14 Pro trace).

### Gaps
- No measurement of whisper.cpp + llama.cpp running concurrently on a phone.
- No mid-range thermal traces for LLM workloads.

## 4. Small LLM classifiers vs fine-tuned encoders; LoRA; structured output

### Takeaway
Literature consistently finds fine-tuned small models (BERT-scale encoders or small LLMs) beat zero/few-shot LLMs on classification, and fine-tuned encoders remain highly competitive with fine-tuned small LLMs at far lower cost. A LoRA-fine-tuned Gemma 3 270M reached 95% on a Japanese news-classification task vs 95.7% for EmbeddingGemma-300M + LoRA (single informal run) — i.e., no accuracy advantage from the generative model. For the judge role, constrain output to a single label token (grammar or logit scoring) rather than free generation.

### Cited Findings
- Zero/few-shot LLMs perform well below smaller models fine-tuned on full training sets across 16 datasets — [Language Models for Text Classification: Is In-Context Learning Enough?, arXiv 2403.17661](https://arxiv.org/pdf/2403.17661)
- Smaller fine-tuned LLMs outperform zero-shot ChatGPT and Claude Opus on sentiment, emotion, party-position tasks — [Fine-Tuned 'Small' LLMs (Still) Significantly Outperform Zero-Shot Generative AI Models, arXiv 2406.08660](https://arxiv.org/html/2406.08660v2)
- 2025 study systematically compares fine-tuned BERT-like models vs LLM internal-state probing and zero-shot on six hard tasks (numbers not extracted) — [Do BERT-Like Bidirectional Models Still Perform Better..., arXiv 2505.18215](https://arxiv.org/pdf/2505.18215)
- Zero-shot LLMs often match/surpass fine-tuned BERT on parliamentary/news text, but fine-tuned BERT-like models judged more practical due to predictable outputs, faster inference, lower cost — [arXiv 2511.07989 (via papers.cool)](https://papers.cool/arxiv/2511.07989)
- Related work "consistently finds fine-tuned models such as RoBERTa outperforming LLMs on text classification" — [Poodle, arXiv 2512.05525](https://arxiv.org/pdf/2512.05525)
- Practitioner blog (not peer-reviewed): DistilBERT 92.43% beat 80-106B base LLMs (~88%); fine-tuned Qwen3-14B 93.4% — [orq.ai blog](https://orq.ai/blog/can-a-14b-model-match-a-100b-model-we-fine-tuned-8-models-to-find-out)
- Gemma 3 270M + Unsloth fine-tune on livedoor news classification: accuracy 95%; EmbeddingGemma-300m + LoRA: 95.7% (same author, single run) — [Zenn (piment) 1](https://zenn.dev/piment/articles/c0b594492a4deb); [Zenn (piment) 2](https://zenn.dev/piment/articles/926a73b12b5844)
- Gemma 270M/1B QLoRA fine-tunes train in ~10-15 min on free Colab T4 — [Codecademy guide](https://www.codecademy.com/article/how-to-fine-tune-google-gemma-270m-with-unsloth-and-qlora)
- ML Kit Prompt API structured output is only Alpha — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai)
- llama.cpp supports GBNF grammars to constrain generation (e.g., to a fixed label set) — [llama.cpp grammars README](https://github.com/ggml-org/llama.cpp/blob/master/grammars/README.md)

### Inferences
- Best accuracy/latency trade-off for this project is likely a fine-tuned multilingual encoder (or EmbeddingGemma 300M + head; LiteRT lists EmbeddingGemma 2 Text 270M at 165 MB — [LiteRT-LM overview](https://developers.google.com/edge/litert-lm/overview)) trained on ASR-noised Spanish scam transcripts, rather than a generative judge. Encoders do one bidirectional pass with no decode loop.
- If a generative LLM is used, fine-tune (LoRA) Gemma 3 270M / Qwen3-0.6B / LFM2-350M on labeled noisy transcripts and score label-token logits after a single prefill (e.g., P("fraude") vs P("normal")) — this yields a calibrated probability, avoids parsing failures, and makes decode cost ~0. Zero-shot 1B-class judges should be expected to be unreliable in Spanish with 30% WER.
- Training data should include synthetic WER noise matching whisper base Spanish errors.

### Gaps
- No published Spanish scam/vishing classification benchmark with small LLMs or encoders found in this pass.
- No measured accuracy gap between label-logit scoring and generation for <1B models.

## 5. LiteRT-LM / MediaPipe pitfalls on non-Pixel (e.g., Xiaomi) devices

### Takeaway
No Xiaomi-specific LiteRT-LM bug report was found. Documented failure points are: GPU backend needs explicit `uses-native-library` entries for libOpenCL.so / libvndksupport.so, NPU needs vendor libs + nativeLibraryDir, initialization can take ~10 s, model must be `.litertlm` (not legacy `.task`/GGUF), and "Failed to create engine" regressions occur during delegate/compilation. The CPU backend is the safest first target.

### Cited Findings
- GPU backend: app "needs to request the depending native libraries explicitly" — `<uses-native-library android:name="libvndksupport.so" required="false"/>` and `libOpenCL.so` in the manifest — [LiteRT-LM Android guide](https://developers.google.com/edge/litert-lm/android)
- NPU: "you might need to specify the directory containing the NPU libraries" (`context.applicationInfo.nativeLibraryDir`) — [LiteRT-LM Android guide](https://developers.google.com/edge/litert-lm/android)
- `engine.initialize()` up to ~10 s; must run off UI thread; optional writable cacheDir improves 2nd load; errors surface as `LiteRtLmJniException` / `IllegalStateException` / async `onError` — [LiteRT-LM Android guide](https://developers.google.com/edge/litert-lm/android)
- Gradle artifact `com.google.ai.edge.litertlm:litertlm-android`; models are `.litertlm` files from HF LiteRT Community — [LiteRT-LM Android guide](https://developers.google.com/edge/litert-lm/android)
- Reported regression: Gemma-4-E4B-it "Failed to create engine" on mobile, believed to fail during model compilation or NPU/GPU delegate assignment; LiteRT team requesting hardware details on GitHub — [Google AI Developers Forum](https://discuss.ai.google.dev/t/regression-gemma-4-e4b-it-cannot-initialize-on-mobile-litert-engine-error/138016)
- Gemma 3n E2B file is ~2.97 GB and Gemma 4 E2B 2.58 GB — large for 4-6 GB phones running ASR too — [LiteRT-LM overview](https://developers.google.com/edge/litert-lm/overview)

### Inferences
- Likely causes of "never ran" on the Xiaomi (unverified): selecting GPU backend without the OpenCL manifest entries (MIUI/HyperOS vendor partition restrictions on libOpenCL access), choosing a model too large for available RAM (3n/E2B), wrong file format (.task vs .litertlm vs runtime version mismatch), model stored in assets (needs to be a file path on disk), or blocking init on the main thread. Recommend CPU backend + Gemma 3 1B/270M `.litertlm` int4 first, log `LiteRtLmJniException` messages.
- llama.cpp (pure CPU NEON, GGUF) has fewer vendor-driver dependencies and is the lower-risk path, and the project already ships whisper.cpp (same ggml stack).

### Gaps
- No GitHub issue found mentioning Xiaomi/MIUI/HyperOS specifically; search google-ai-edge/LiteRT-LM issues with the exact error string from the earlier attempt.

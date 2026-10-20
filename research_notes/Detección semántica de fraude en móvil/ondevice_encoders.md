# Small multilingual/Spanish text encoders for on-device (Android, CPU) fraud-intent classification of call-transcript fragments

Scope note: research done 2026-10-20 with about 20 search/fetch calls. Several items users usually expect (per-model phone latency for MiniLM/e5 in ms, MMTEB Spanish per-model scores) are **not published** in citable form; these are listed as gaps. Numbers marked "inference" are my arithmetic or estimates, not measurements.

## Candidates and specs (params, Spanish quality, zero-shot / NLI accuracy)

### Takeaway
For Spanish plus a hard CPU budget, the realistic shortlist is: **multilingual-e5-small** or **paraphrase-multilingual-MiniLM-L12-v2** (about 0.1B params, 384-d, mostly vocabulary embeddings) for embeddings and SetFit; **EmbeddingGemma-300m** as the best-quality small multilingual embedder, with an official LiteRT build and measured phone numbers; and **mDeBERTa-v3-base-xnli** (0.3B, XNLI-es 83.2%) or **multilingual-MiniLMv2-L6-mnli-xnli** (0.1B, XNLI-es 74.8%) for NLI zero-shot. BGE-M3, jina-v3 and LaBSE are about 0.47 to 0.57B, which is too heavy to run next to whisper.cpp. Spanish-only BERTs (BETO, RoBERTa-BNE, RoBERTuito, BERTIN) are about 108-124M but are not sentence encoders out of the box; they need supervised fine-tuning.

### Cited Findings
**Embedding models**
- EmbeddingGemma-300m: 308M params in total, about 100M in the transformer and about 200M in the embedding table. It is trained on 100+ languages, has a 2K-token context, 768-d output with Matryoshka truncation to 512/256/128, and Google says it runs on "less than 200MB of RAM with quantization". Google calls it the highest-ranking open multilingual embedder under 500M params on MTEB, but gives no numeric rank — [Google Developers Blog](https://developers.googleblog.com/en/introducing-embeddinggemma/)
- EmbeddingGemma MTEB Multilingual v2 mean(task): 61.15 at 768d, 60.71 at 512d, 59.68 at 256d, 58.23 at 128d. QAT checkpoints: Q8_0 60.93, Q4_0 60.62, mixed int4/int8 60.69, so quantization costs less than 0.6 points. It does not support float16 activations (use fp32/bf16). License: Gemma terms (gated on HF) — [HF model card](https://huggingface.co/google/embeddinggemma-300m)
- multilingual-e5 (mE5) small/base/large are initialized from multilingual MiniLM, xlm-roberta-base and xlm-roberta-large. Pretraining used 1B multilingual text pairs plus supervised fine-tuning. Scores (small / base / large): MIRACL nDCG@10 avg of 16 languages 60.8 / 62.3 / 66.5; MTEB English avg 57.9 / 59.5 / 61.5; Tatoeba bitext (112 languages) 64.2 / 68.1 / 75.7; BUCC 93.2 / 98.1 / 98.6 — [mE5 technical report, arXiv 2402.05672](https://arxiv.org/html/2402.05672v1)
- In a Spanish classification comparison, multilingual-e5-base averages 0.685 vs 0.671 for jina-es-base and leads on the Spanish MTOP and MASSIVE intent tasks. MassiveScenarioClassification (es): e5-base 0.715 vs jina-es 0.712 — [Jina bilingual embeddings paper, arXiv 2402.17016](https://arxiv.org/pdf/2402.17016)
- paraphrase-multilingual-MiniLM-L12-v2: "0.1B params", 384-d, max sequence length 128, 50 languages, BERT with mean pooling. The card has no benchmark numbers — [HF model card](https://huggingface.co/sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2)
- Snowflake arctic-embed-m-v2.0: 113M non-embedding params, 768-d (256 with MRL truncation), 74 languages, Apache-2.0. Retrieval nDCG@10: MTEB-R 0.554, CLEF 0.534, MIRACL 0.592. Comparisons: mE5-base (86M non-embedding) 0.489/0.432/0.608; gte-multilingual-base 0.511/0.479/0.621; BGE-M3 (303M non-embedding) 0.488/0.410/0.678; mE5-large 0.514/0.431/0.651. Truncating to 256d keeps 99% of the medium model's MTEB-R — [Arctic-Embed 2.0 paper, arXiv 2412.04506](https://arxiv.org/html/2412.04506); [HF card](https://huggingface.co/Snowflake/snowflake-arctic-embed-m-v2.0)
- jina-embeddings-v3: 570M params, 8192 tokens, task LoRAs. The vendor claims it beats multilingual-e5-large-instruct on multilingual tasks — [Jina announcement](https://jina.ai/en-US/news/jina-embeddings-v3-a-frontier-multilingual-embedding-model/). Third-party pages list its weights as CC BY-NC 4.0 and BGE-M3 as MIT, about 568M params, 1024-d, 8192 context, with dense, sparse and multi-vector outputs — [comparison page](https://learn.engineering.vips.edu/compare/bge-m3-vs-jina-embeddings-v3)
- MMTEB notes that English-only MiniLM models (all-MiniLM-L6/L12) perform poorly on non-English languages, and that multilingual-e5-large-instruct generally leads on lower-resource languages — [MMTEB, arXiv 2502.13595](https://arxiv.org/pdf/2502.13595)

**NLI zero-shot models**
- mDeBERTa-v3-base-xnli-multilingual-nli-2mil7: 0.3B params, MIT license. Trained on 2.73M multilingual NLI pairs (26 languages) plus the XNLI validation set, 3.29M pairs in total. XNLI accuracy is **es 0.832**, en 0.871, de 0.824, fr 0.823. Throughput: es 1446 texts/s on an A100 — [HF card](https://huggingface.co/MoritzLaurer/mDeBERTa-v3-base-xnli-multilingual-nli-2mil7)
- multilingual-MiniLMv2-L6-mnli-xnli: about 0.1B params, 6 layers, MIT license. XNLI accuracy is **es 0.748**, and throughput is about 6,000 texts/s on an A100 (roughly 4x mDeBERTa). The author recommends it for "highest inference speed" — [HF card](https://huggingface.co/MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli)

**Spanish-only encoders**
- Sizes: RoBERTuito 108M (30K vocab), BETO 108M (30K), BERTIN 124M (50K), RoBERTa-BNE 124M (30K) — [RoBERTuito paper, arXiv 2111.09453](https://arxiv.org/pdf/2111.09453)
- RoBERTuito beats BETO, BERTIN and RoBERTa-BNE on Spanish social-media tasks (hate, sentiment, emotion, irony). Averages: best variant 0.699, RoBERTa-BNE 0.673, BERTIN 0.667, BETO-cased 0.665 — [pysentimiento/robertuito](https://github.com/pysentimiento/robertuito)
- On a Spanish SentEval-style suite, raw (not sentence-tuned) models score low on NLI-es (RoBERTa-BNE 40.60, BETO 46.39), which shows that vanilla MLM encoders make poor sentence embeddings without contrastive tuning — [Evaluation Benchmarks for Spanish Sentence Representations, arXiv 2204.07571](https://arxiv.org/pdf/2204.07571)
- BERTIN was evaluated against BETO and RoBERTa-BNE on XNLI, PAWS-X, NER and POS. The exact XNLI numbers are in its Table 2, which I did not retrieve — [BERTIN paper, arXiv 2207.06814](https://arxiv.org/pdf/2207.06814); MarIA/RoBERTa-BNE paper — [arXiv 2107.07253](https://arxiv.org/pdf/2107.07253)

### Inferences
- In multilingual MiniLM, mE5-small and paraphrase-multilingual-MiniLM, most of the "0.1B" parameters are the 250K-token vocabulary table (250K x 384 ≈ 96M). The transformer itself is about 21M, so compute per token is tiny. Int8 file size is about 115-120MB, and fp32 is about 470MB. Pruning the vocabulary to Spanish tokens could shrink the files a lot. (Arithmetic from the architecture; not measured.)
- mDeBERTa-v3-base also has a large vocabulary (about 250K) plus about 86M backbone params. NLI zero-shot needs **one forward pass per candidate label** (premise + hypothesis), so 6 fraud intents means about 6x the cost of one embedding pass. That is a poor fit next to whisper.cpp unless the label count is small or the model is the MiniLMv2-L6 NLI variant.
- For Spanish intent classification, mE5 has the best Spanish-specific citable evidence (MTOP/MASSIVE es). EmbeddingGemma has the best overall multilingual MTEB among models under 500M, plus official mobile tooling.

### Gaps
- No per-language (Spanish) MMTEB scores per model were extracted. The live leaderboard (https://huggingface.co/spaces/mteb/leaderboard) needs to be filtered by "spa" manually.
- I did not verify LaBSE (commonly cited at about 471M) or the exact mE5-small param count (commonly cited at about 118M) from primary sources in this session.
- I did not retrieve the XNLI-es numbers for BETO, BNE and BERTIN, or a DistilBETO card.

## Mobile runtimes and measured latency on phones

### Takeaway
The only rigorous, published phone CPU numbers for a modern multilingual embedder are for **EmbeddingGemma via LiteRT on a Samsung S25 Ultra: 66 ms at 256 tokens on CPU (XNNPACK, 4 threads), 110 MB RSS, 179 MB .tflite**. No primary-source Android CPU latency exists for mE5-small or multilingual MiniLM, so these must be benchmarked in-house. Their compute is about 5x smaller than EmbeddingGemma's transformer, which suggests a few ms to about 20 ms per short sentence on a mid-range CPU (estimate).

### Cited Findings
- **EmbeddingGemma LiteRT benchmarks (Samsung S25 Ultra, mixed int4/int8)**. CPU (XNNPACK, 4 threads): 256 tokens, 66 ms inference, 17.6 ms init, 110 MB RSS, 179 MB model; 512 tokens, 169 ms, 123 MB; 1024 tokens, 549 ms; 2048 tokens, 2455 ms. GPU: 64 ms at 256 tokens with 762 MB RSS and 1175 ms init. NPU: 7.8 ms at 256 tokens with 224 MB RSS. Integration paths: LiteRT semantic_similarity sample and the Google AI Edge RAG library (Maven), with the SentencePiece tokenizer — [litert-community/embeddinggemma-300m](https://huggingface.co/litert-community/embeddinggemma-300m)
- MediaPipe Text Embedder lists EmbeddingGemma 300m (mixed int4/int8) at **200 ms** CPU and Universal Sentence Encoder (fp32) at **10 ms**, both measured on a Samsung S26 Ultra CPU with 4 threads. It runs on Android, iOS, Web and Python. The page does not document custom or multilingual models — [MediaPipe Text Embedder guide](https://developers.google.com/edge/mediapipe/solutions/text/text_embedder). An older version of the guide reported USE at 18.21 ms on a Pixel 6 CPU (via search snippet). **Conflict:** 200 ms (MediaPipe) vs 66 ms at 256 tokens (LiteRT card) for EmbeddingGemma. The sequence length or pipeline probably differs; the MediaPipe page does not state it.
- Qualcomm AI Hub MiniLM-v2 (all-MiniLM-L6-v2, 22.7M, 128 tokens) runs in about 1.23 ms on Snapdragon 8 Gen 3, 2.54 ms on 8 Gen 1 and 0.87 ms on 8 Elite. These are **NPU** numbers for an English model, and the AI Hub pages give conflicting "supported" status — [Qualcomm HF card](https://huggingface.co/qualcomm/MiniLM-v2); [AI Hub](https://aihub.qualcomm.com/models/minilm_v2)
- ONNX Runtime mobile guidance: for quantized models, start with the CPU EP. NNAPI and CoreML performance is device- and model-specific — [ORT mobile docs](https://onnxruntime.ai/docs/tutorials/mobile)
- On Android, dynamically quantized models can sharply increase latency on NPUs because of CPU fallbacks at each precision change. INT8 on multi-core CPU ran 13.4 ms vs 61.2 ms for FP32 (ResNet50, so this only gives the typical INT8 speedup) — [arXiv 2511.13453](https://arxiv.org/pdf/2511.13453)
- Ready-made ONNX exports exist: [Xenova/multilingual-e5-small](https://huggingface.co/Xenova/multilingual-e5-small) (Transformers.js ONNX, with quantized variants) and a mirror with fp32/fp16/int8 (dynamic) pooled mE5-small ONNX ([usama99athar/multilingual-embedders-onnx-coreml](https://huggingface.co/usama99athar/multilingual-embedders-onnx-coreml)). Neither publishes timings.
- Weak source: a DEV post reports DistilBERT ONNX int8 latency dropping from 52.73 to 23.58 ms on unspecified "standard CPU" hardware (not a phone) — [DEV Community](https://dev.to/shalinibhavi525sudo/i-took-a-255mb-bert-model-and-shrank-it-by-748-using-onnx-it-now-runs-offline-on-any-phone-4ej2)

### Inferences
- Scaling estimate (not measured): EmbeddingGemma's transformer (about 100M) takes 66 ms for 256 tokens on a flagship CPU with 4 threads. A call-transcript fragment is about 20-50 tokens, and attention cost grows superlinearly with length, so EmbeddingGemma should take roughly 10-25 ms per fragment on a flagship and roughly 2-4x that on a mid-range phone (A76/A78-class big cores). mE5-small and multilingual MiniLM-L12 (about 21M backbone) should be about 3-5x cheaper again.
- Coexisting with whisper.cpp: give the encoder 1-2 threads and run it on finished ASR segments, not every partial. Peak RSS is about 110 MB for EmbeddingGemma on LiteRT CPU and an estimated 150-250 MB for an int8 mE5-small ONNX session. Both fit in 4-6 GB beside a whisper base/small model.
- Runtimes: LiteRT has first-party EmbeddingGemma artifacts and benchmarks. ONNX Runtime (CPU EP + XNNPACK, int8 dynamic) is the path of least resistance for any HF sentence-transformer (mE5, MiniLM, arctic). ExecuTorch has no encoder-specific benchmarks in my sources. MediaPipe Text Classifier/Embedder only ships USE/BERT/EmbeddingGemma by default, and custom multilingual support is undocumented.

### Gaps
- No primary-source measured Android CPU ms for multilingual-e5-small, paraphrase-multilingual-MiniLM-L12-v2, or mDeBERTa (ONNX int8 or TFLite).
- No ExecuTorch numbers for BERT-class encoders were found.
- No mid-range device (e.g., Snapdragon 7-series or Dimensity 7xxx) benchmarks were found; all published numbers are flagship.
- Unresolved: the 200 ms vs 66 ms conflict for EmbeddingGemma CPU.

## Techniques: SetFit, embedding + LR, prototypes, NLI templates, ASR noise, open-set

### Takeaway
The cheapest robust design is one embedding pass per fragment. Classify it with a light head (logistic regression or SetFit head) trained on a few dozen labeled Spanish examples per intent. Add cosine similarity to intent prototypes, with a threshold for open-set "unknown". SetFit is the documented few-shot method and works multilingually by swapping in a multilingual ST body. NLI zero-shot is a bootstrapping fallback because its cost scales with the number of labels.

### Cited Findings
- SetFit contrastively fine-tunes a Sentence Transformer on a small number of text pairs, then trains a classification head. It needs no prompts or verbalizers, is competitive with PEFT/PET at far fewer params, trains an order of magnitude faster, and works multilingually "by simply switching the ST body" — [SetFit, arXiv 2209.11055](https://arxiv.org/abs/2209.11055)
- SetFit's multilingual experiments (MARC) use paraphrase-multilingual-mpnet-base-v2 with N=8 per class. SetFit outperforms FINETUNE and ADAPET in all settings (each, en, all), and the best average comes from training on English only (per-language MAE values in Table 4 not retrieved) — [SetFit paper PDF](https://arxiv.org/pdf/2209.11055)
- With 8 labeled examples per class on Customer Reviews, SetFit is competitive with RoBERTa-Large fine-tuned on the full 3k set — [HF SetFit blog](https://huggingface.co/blog/setfit)
- mE5 models expect "query: "/"passage: " prefixes, and EmbeddingGemma uses task prompts (see the model cards). This matters for prototype similarity — [mE5 report](https://arxiv.org/html/2402.05672v1); [EmbeddingGemma card](https://huggingface.co/google/embeddinggemma-300m)
- NLI zero-shot quality in Spanish is bounded by XNLI-es: 83.2% for mDeBERTa and 74.8% for MiniLMv2-L6 — [mDeBERTa card](https://huggingface.co/MoritzLaurer/mDeBERTa-v3-base-xnli-multilingual-nli-2mil7); [MiniLMv2 card](https://huggingface.co/MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli)

### Inferences
- A SetFit model's deployed artifact is just the fine-tuned ST body plus a logistic-regression head. It exports to ONNX like any sentence-transformer, so on-device cost equals one embedding pass.
- Spanish hypothesis template for NLI: "Esta persona está {pidiendo datos bancarios / amenazando / haciéndose pasar por un banco}." Templates should be in Spanish, because the NLI training data includes Spanish. This needs validation; no source compared es vs en templates.
- Open-set: use the max cosine to class prototypes (the mean of SetFit-tuned embeddings) and a calibrated threshold to emit "unknown/benign". Keep a benign-call class with many negatives, because base rates are heavily skewed toward benign.
- ASR noise: augment SetFit training pairs with whisper-transcribed (not clean) text, disfluencies, missing punctuation and digit/word variants. Aggregate over a sliding window of 2-3 segments rather than single fragments.

### Gaps
- No source found that quantifies the robustness of these encoders to ASR noise in Spanish.
- No source found benchmarking open-set intent detection with mE5 or EmbeddingGemma.
- No SetFit results specific to Spanish intent were found; the multilingual MARC results are sentiment and MAE.

## Practical Android repos and examples (Kotlin)

### Takeaway
The working off-the-shelf options are shubham0204/Sentence-Embeddings-Android (ONNX Runtime with a Rust HF tokenizer and a Kotlin suspend API) and Google's LiteRT semantic-similarity sample plus the AI Edge RAG SDK for EmbeddingGemma. Neither ships a multilingual-e5 example, but the shubham0204 library accepts any ONNX sentence-transformer whose input/output tensor names you configure.

### Cited Findings
- shubham0204/Sentence-Embeddings-Android: runs ONNX via ONNX Runtime and builds an HF `tokenizer.json` tokenizer in Rust (`rs-hf-tokenizer`). Kotlin `SentenceEmbedding.init(modelFilepath, tokenizerBytes, useTokenTypeIds, outputTensorName, useFP16, useXNNPack)` and `encode()` returns a `FloatArray`. Listed models are all-minilm-l6-v2, bge-small-en-v1.5 and snowflake-arctic-embed-s, and others can be added by inspecting tensor names. A Model2Vec static-embedding module is included. No latency or size numbers are given — [GitHub](https://github.com/shubham0204/Sentence-Embeddings-Android)
- The author reports an app download size of about 112 MB including the all-MiniLM-L6-v2 ONNX model — [HF forum thread](https://discuss.huggingface.co/t/on-device-sentence-embeddings-with-all-minilm-l6-v2-in-android/94841)
- EmbeddingGemma on Android: LiteRT `litert-samples/compiled_model_api/semantic_similarity` and Google AI Edge RAG library (`ai-edge-apis/local_agents/rag`, Maven) — [litert-community card](https://huggingface.co/litert-community/embeddinggemma-300m)
- MediaPipe Text Embedder has an Android API (Kotlin/Java) with built-in USE and EmbeddingGemma — [MediaPipe guide](https://developers.google.com/edge/mediapipe/solutions/text/text_embedder)

### Inferences
- For mE5-small, use the shubham0204 library (or ORT Android `onnxruntime-android` directly) with the Xenova ONNX export, `useTokenTypeIds` per export, mean pooling and L2 normalization. Note the 250K-vocab tokenizer.json is about 17 MB (typical for XLM-R tokenizers; not verified here).
- Model2Vec static embeddings (in the same repo) cost microseconds per fragment. They could serve as a pre-filter before the full encoder, but their Spanish quality is not evaluated here.

### Gaps
- No public Kotlin example was found for mDeBERTa NLI zero-shot on Android.
- No public Kotlin example was found specifically for Spanish fraud or intent classification.

# Academic methods for detecting scam / vishing calls from transcripts (2021-2026)

Scope note: Searches done on 2026-10-20. Several key sources are 2026 arXiv preprints (IDs 26xx.xxxxx), which are recent and mostly not peer reviewed. Peer-review status is flagged per item: [PR] = peer reviewed venue, [PRE] = preprint.

## Q1. Which approaches exist and how do they compare (keyword, classic ML, fine-tuned encoders, embeddings, NLI, LLM prompting, fine-tuned small LLMs, multi-agent, intent modeling)?

### Takeaway
In-distribution, almost everything scores 95-100% (TF-IDF+LinearSVC 99.6%, KoBERT 98.5-99.6%, fine-tuned Llama3-8B 99-100%), so in-distribution accuracy says little. Under hard negatives, paraphrasing, or time shift, fine-tuned encoders and TF-IDF degrade sharply. Two things hold up better: LLMs prompted with explicit expert criteria or rules, and small LLMs fine-tuned with criteria in the prompt. For per-turn screening, a LoRA-tuned 4B model read as a calibrated probability, and a fine-tuned ModernBERT encoder, both reach about 94-97% AUROC.

### Cited Findings
**Classic ML / TF-IDF**
- [PRE] Li et al. (Universiti Sains Malaysia), "Talking Like a Phisher: LLM-Based Attacks on Voice Phishing Classifiers", arXiv:2507.16291 (Jul 2025). Data: balanced KorCCViD v1.3 subset (609 vishing + 609 non-vishing; 779/195/244 split). TF-IDF over MeCab tokens with 10 classifiers. Clean accuracy: LinearSVC 0.9959, LogisticRegression 0.9918, RandomForest 0.9877. After GPT-4o paraphrasing/obfuscation: LinearSVC 0.7800, LogReg 0.7635, GradientBoosting 0.6453 (-30.96 pts), RandomForest 0.9589 (most robust). Mean accuracy fell from 97.66% to 81.35% (Wilcoxon p=0.00098). The authors attribute the drop to TF-IDF's reliance on token occurrence and transcript length. They did not test semantic/transformer classifiers. — [arXiv html](https://arxiv.org/html/2507.16291)
- [PRE] Traister et al. (scam.ai), "Anatomy of a Scam Call", arXiv:2608.24127 (2026). On 10,211 real inbound US scam/spam calls (913 h, 330,956 turns), a TF-IDF + logistic regression model "matches or beats" LoRA-fine-tuned Qwen2.5-0.5B/1.5B at every prefix length for predicting whether a call will reach a sensitive-information request. The authors say a linear model is small enough (a few MB) for a handset or carrier switch. — [arXiv html](https://arxiv.org/html/2608.24127)

**Fine-tuned encoders (KoBERT / RoBERTa / BERT / ModernBERT)**
- [PR, Korean journal] Boussougou & Park, KoBERT on KorCCVi (KIPS Trans. Software & Data Eng., 2022): 99.60% test accuracy, best of the ML/DL models benchmarked. — [koreascience PDF](https://koreascience.or.kr/article/JAKO202231363557673.pdf); [lab page](https://dblab.tfg-seasea.duckdns.org/news)
- [PRE] Sim & Kim, arXiv:2506.06180 (Jun 2025): KoBERT reached 98.52% on the normal test set but only **56.25%** on an adversarial set of 58 everyday conversations that are easily confused with VP. — [arXiv html](https://arxiv.org/html/2506.06180)
- [PR] Ma, Su, Huang, Kai, "Detecting Continuously Evolving Scam Calls under Limited Annotation: A LLM-Augmented Expert Rule Framework", Findings of EMNLP 2025, pp. 5047-5068 (Sun Yat-sen Univ. + China Mobile). Train and test sets come from different time periods with drifted narratives. Fine-tuned Chinese RoBERTa F1: SynthScamCall 0.178, RealScamCall 0.009. Domain adaptation (BERT-AT, BERT-AT+ELS, AdSPT) reached at most 0.225 / 0.078. The same models scored 0.759-0.902 (synth) and 0.890-0.927 (real) F1 when tested on the training period (Table 6). — [ACL Anthology PDF](https://aclanthology.org/2025.findings-emnlp.270.pdf)
- [PRE] Ren et al. (scam.ai), "Open-Jev Judgments on CallScreenBench", arXiv:2609.23959 (2026). ModernBERT-large: 93.8% AUROC, 88.9% accuracy, 29.7 ms p50. With auxiliary heads: 94.8% AUROC. 100% of legitimate-call decisions correct. — [arXiv html](https://arxiv.org/html/2609.23959v1)

**LLM prompting (zero/few-shot, CoT, criteria/rules)**
- [PRE] Sim & Kim 2506.06180, Korean, 1,377 transcripts (219 real VP from the FSS/KBS, 35 human-written VP, 1,065 non-VP, plus 58 adversarial). GPT-4o with expert criteria ("Cri") reached 99.26-100% on the normal set and 99.11% on the adversarial set (block length 1500). GPT-4o with CoT only: 85.71-91.96% adversarial. Combining CoT with criteria hurt (76.79-89.29%). Accuracy is the only metric reported. — [arXiv html](https://arxiv.org/html/2506.06180)
- [PR] Ma et al. EMNLP-F 2025: a hierarchical few-shot prompting pipeline. A cheap LLM pre-filters calls by scam type (>90% recall, keeps roughly 6-30% of calls). A large LLM then applies expert scam rules (discrimination), checks against "normal call" rules to remove false positives (reflection), and summarizes. F1 with Qwen-long: SynthScamCall 0.852, RealScamCall 0.466. Plain few-shot SP/PS/CoT reached 0.58-0.73 (synth) and 0.10-0.14 (real). The reflection step adds precision (+~0.3 vs other prompting). In the ablation, removing reflection drops F1 0.852→0.803 and 0.466→0.384. DeepSeek-R1 brought no gain at much higher latency. — [ACL Anthology PDF](https://aclanthology.org/2025.findings-emnlp.270.pdf)
- [PR] Wu, Su, Yu, Liang, Huang, "Targeting the Needle, Ignoring the Haystack: Anchoring Crucial Cues for Scam Call Detection via an LLM-Assisted Classifier", Findings of ACL 2026, pp. 20497-20513. Stage 1 detects which expert-derived "Semantic Primitives" (interpretable fraud-tactic cues) appear in a transcript. Stage 2 combines them logically into a verdict. The authors claim better robustness and efficiency than baselines under shifting service contexts. Supervised models are said to overfit to surface "background stories". Exact numbers were not retrieved. — [ACL Anthology](https://aclanthology.org/2026.findings-acl.1025/)
- [PR] TeleAntiFraud-28k (ACM MM 2025), Mandarin, ASR + LLM fraud-detection F1: DeepSeek-R1 79.25, Qwen2.5-72B 51.44, GPT-4o 50.00, GLM4-9B 46.91, DeepSeek-V3 14.62. General LLMs vary widely and are often poor on this task. — [arXiv html](https://arxiv.org/html/2503.24115v4)
- [PRE] CallScreenBench: zero-shot Qwen3-4B 69.1% AUROC / 55.1% accuracy. An LLM judge (MiniMax-M3) reached 94.7% AUROC but got only 82.3% of legitimate decisions right, at ~1.9 s per call to the API. A discrete yes/no judge got only .823 AUROC. — [arXiv html](https://arxiv.org/html/2609.23959v1)

**Fine-tuned small LLMs**
- [PRE] Sim & Kim 2506.06180: Llama-3-Korean-Bllossom-8B, LoRA r=8, 8-bit, 5 epochs. Fine-tuned with criteria: 98.89-100% normal and 87.50-94.64% adversarial (best 94.64% at block 500, 4.47 pts below GPT-4o-Cri). The base model without fine-tuning gets 40-83% (plain). The authors conclude that "incorporating human expert knowledge into the prompt is more effective than using the CoT technique" for small LMs. — [arXiv html](https://arxiv.org/html/2506.06180)
- [PRE] CallScreenBench JevLite: Qwen3-4B LoRA, 3-seed ensemble, reading one calibrated probability from a single forward pass. 97.4% AUROC, 92.7% accuracy, ECE 5.2%, 64.5 ms p50 on an RTX 3090. Readout ablation on the same model: parsed generated label .875 AUROC, verbalized confidence .914, label-token probability .950, typed-decision readout .972, classification head .962. Robustness: swapping answer-option order flipped 2.6% of decisions, and paraphrasing the question flipped 5.2%. — [arXiv html](https://arxiv.org/html/2609.23959v1)
- [PRE] ScriptMind (arXiv:2601.13581): 571 Korean phone-scam cases expanded into 22,712 scammer-sequence instances. A fine-tuned 11B model "outperformed GPT-4o by 13%" (metric unspecified in the abstract). A search snippet says zero-shot baselines mislabel legitimate law-enforcement calls as scams. — [arXiv abs](https://arxiv.org/abs/2601.13581)
- [PR] TeleAntiFraud-28k: AntiFraud-Qwen2-Audio (7B, fine-tuned with slow-thinking rationales) fraud F1 84.78. — [arXiv html](https://arxiv.org/html/2503.24115v4)

**Multi-agent / agentic**
- [PRE] Adnan, Manjunath, Khare, "An Explainable Agentic System for Detection of Conversational Scams with Summary-Based Memory", arXiv:2607.11707 (2026). Covers text-chat scams, not voice. Seven agents, with an investigator that keeps a rolling conversation summary. Backend DeepSeek-V3.1 671B. ConScamBench-278 (128 scam / 150 non-scam, 8 categories): accuracy 97.8%, recall 98.4%, FPR 2.7%. FPR on scam-adjacent benign stress test: 6.6%. A non-agentic LLM classifier got 94.5% recall / 6.7% FPR. A recent-window (k=6) baseline got only 60.9% recall. Summary memory used 22.6x fewer tokens than full history. — [arXiv html](https://arxiv.org/html/2607.11707v2)

**Embedding similarity / zero-shot NLI**
- No scam-call paper evaluating sentence-embedding similarity or NLI zero-shot classifiers was found. A general 2026 benchmark blog (not peer reviewed, not scam-specific) reports that embedding models give the best accuracy/efficiency trade-off among zero-shot classifiers (NLI, embeddings, rerankers, LLMs). — [Hugging Face blog](https://huggingface.co/blog/aarabil/btzsc-benchmark)

### Inferences
- Lexical classifiers (current lexicon, TF-IDF) score close to 100% in-distribution but lose 20-30 pts under paraphrase. KoBERT drops to 56% on hard negatives. Fine-tuned RoBERTa collapses under narrative drift. The consistent winner is explicit **expert criteria/rules (fraud tactics) as the decision basis**, not surface topic. That suggests the app's semantic layer should detect tactic primitives (authority impersonation, urgency, request for codes/PIN/transfer, secrecy, account "safe" transfer) and combine them. Simply swapping keywords for a topic classifier is unlikely to help.
- The ModernBERT-sized encoder (~94% AUROC) versus 4B LLM (~97%) gap on CallScreenBench is modest. An encoder-size model per tactic or primitive is the most plausible fit for an offline Android budget.
- Hard negatives (legit bank or police calls, everyday talk that looks like VP) are the main failure point for every method. Any training or eval set must include them.

### Gaps
- No paper directly compares sentence-embedding similarity or NLI zero-shot against fine-tuned encoders on scam calls.
- Precision, recall, and F1 are missing for Sim & Kim (accuracy only).
- Exact numbers for the ACL 2026 Semantic Primitives paper were not retrieved.
- A 2025 Applied Sciences multimodal KoBERT + audio paper was seen but its numbers were not verified. — [ResearchGate](https://www.researchgate.net/publication/396719855_A_Multimodal_Voice_Phishing_Detection_System_Integrating_Text_and_Audio_Analysis)

## Q2. Which papers evaluate on held-out scam categories or new scripts? What worked best?

### Takeaway
True category-held-out evaluation is rare. The strongest evidence is temporal or narrative drift (EMNLP-F 2025) and adversarial or paraphrased sets (Sim & Kim 2025; Li et al. 2025). In all of them, rule- or criteria-guided LLM reasoning generalizes and fine-tuned classifiers do not. Several 2026 benchmarks explicitly say whole-category hold-out is still future work.

### Cited Findings
- [PR] EMNLP-F 2025 (Ma et al.): Period-1 → Period-2 drift. Fine-tuned BERT F1 0.927 → 0.006 on real data. The rule-guided LLM held 0.466 F1 on RealScamCall (vs ≤0.146 for other prompting). A one-shot test on a *new scam type* ("fake advertising to entice purchase/event") needed only new expert rules. The rule method judged correctly where CoT latched onto "fake product advertising". Adding more normal-call rules steadily increases F1 (Fig. 6). The synthesized dataset is public: github.com/WsgDcb/SynthCallScam_Dataset. — [ACL PDF](https://aclanthology.org/2025.findings-emnlp.270.pdf)
- [PR] ACL-F 2026 (Wu et al.): Semantic Primitives are presented specifically as robust to "shifting service contexts". — [ACL Anthology](https://aclanthology.org/2026.findings-acl.1025/)
- [PRE] Sim & Kim 2025: the adversarial set gives criteria-prompted GPT-4o 99.11% and fine-tuned Llama3-8B with criteria 94.64%, versus KoBERT 56.25%. — [arXiv html](https://arxiv.org/html/2506.06180)
- [PRE] CallScreenBench: test scenarios are new instances of archetypes seen in training. Holding out whole archetypes is listed as future work. Fine-tuning helped on unseen extraction-style questions but not on unseen judgment-style questions (urgency, sympathy). — [arXiv html](https://arxiv.org/html/2609.23959v1)
- [PRE] Anatomy of a Scam Call: the split is caller-disjoint, not type-disjoint. Roughly 30 recycled opening scripts account for most traffic. — [arXiv html](https://arxiv.org/html/2608.24127)
- [PR] TeleAntiFraud-28k test uses the same 7 fraud types as train. Its follow-up TeleAntiFraud 2.0 (arXiv:2609.18748, [PRE]) is designed to be "refreshable" and tests separation from near-domain lawful calls. — [arXiv html](https://arxiv.org/html/2503.24115v4); [TeleAntiFraud 2.0](https://arxiv.org/pdf/2609.18748)
- [PR, INTERSPEECH 2026] Lee et al., arXiv:2609.07079 (audio, cross-domain). Trained on actor-scripted recordings, tested on real criminal calls. Domain-invariant prosodic features: F1 69.5% zero-shot, 71.0% at 5-shot. HuBERT 5-shot: 94.2%. wav2vec2.0 5-shot: 90.2% (precision 99.4%). — [arXiv abs](https://arxiv.org/abs/2609.07079)

### Inferences
- For a Spanish app with few labels and evolving scripts, the evidence favors a design built from **expert rules/criteria plus normal-call counter-rules** (reflection), so that new scams are added by editing rules, not retraining. The counter-rule idea (e.g., "real bank calls never ask for the SMS code") is cheap to port to a small model.
- Synthetic (actor or LLM-written) training data transfers imperfectly to real calls (69.5% zero-shot in audio). A handful of real samples helps a lot (5-shot → 94%).

### Gaps
- No paper found with a strict leave-one-category-out protocol on call transcripts and reported numbers.

## Q3. Early detection (after N turns/seconds) and streaming

### Takeaway
Early detection is feasible. On text, real-call escalation is predictable at 0.72 AUROC from line 1 and 0.87 by line 8. On synthetic text, a 4B judge reaches 85.4% accuracy after the first caller turn and 92.7% after the second. In audio, AUROC reaches 0.95 at 10 s. Summary-based memory beats a fixed recent window.

### Cited Findings
- [PRE] Anatomy of a Scam Call: TF-IDF+LR, caller-disjoint 1,276-call test. AUROC 0.72 (line 1), 0.78 (line 3), 0.87 (line 8); AP 0.36→0.58. Fine-tuned Qwen2.5-1.5B edges ahead only at k=3 (AP 0.46 vs 0.43) and ends at 0.82 AUROC. Scam-type probe accuracy is 60% from line 1 and 72% by line 3 (baseline 49.7%). Labels are automated "silver" labels. — [arXiv html](https://arxiv.org/html/2608.24127)
- [PRE] CallScreenBench: a turn-end decision every turn. A "hang up after 2 consecutive high-P(scam) turns" rule ended 40/52 scam calls and 0 legitimate calls. — [arXiv html](https://arxiv.org/html/2609.23959v1)
- [PRE] StreamFraudNet (Vo et al., arXiv:2609.20223), audio-only, frozen Wav2Vec2 + BiLSTM, 2 s chunks. Synthetic English (1,600 dialogues, Edge-TTS): AUROC 0.9532 at 10 s, 0.9842 at 20 s, 0.9959 at 60 s. On Mandarin TeleAntiFraud-28K, full call: accuracy 0.7131, AUROC 0.81. Window scores often track literal keywords (e.g., "social security number") rather than persistent intent. — [arXiv html](https://arxiv.org/html/2609.20223)
- [PRE] Agentic summary memory (2607.11707): mean detection turn 5.17 on ConScamBench. Removing the summary increases detection turn from 9.06 to 13.84 on LoveFraud02. A recent-window k=6 baseline gets only 60.9% recall. — [arXiv html](https://arxiv.org/html/2607.11707v2)
- [PRE] PreScam benchmark (arXiv:2605.12243): 11,573 multi-turn conversations built from BBB Scam Tracker reports, for predicting scam progression from early messages (numbers not retrieved). — [arXiv html](https://arxiv.org/html/2605.12243v1)

### Inferences
- Use cumulative or summary state across the call, not just the last N seconds. Short windows lose recall.
- Use consecutive-window confirmation (k≥2) before alerting, to suppress false positives.

### Gaps
- No text paper measured detection delay relative to fraud onset on real ASR transcripts.

## Q4. Robustness to ASR errors

### Takeaway
Almost no scam-specific study measures transcript-WER sensitivity. The one direct comparison (TeleAntiFraud) finds ASR text about as good as audio once fine-tuned (fraud F1 71.3 vs 69.3). General SLU work shows BERT degrades as ASR noise rises.

### Cited Findings
- [PR] TeleAntiFraud-28k, Qwen2-Audio variants: ASR-text-only fine-tune averages 73.58 F1 (fraud 71.27) vs audio without thinking 73.93 (fraud 69.32). Audio with slow-thinking rationales averages 83.00 (fraud 84.78). The gain comes from rationale training, not from audio. The data come from real call transcripts with TTS-regenerated audio. — [arXiv html](https://arxiv.org/html/2503.24115v4)
- [PR] ASR-GLUE (2021): BERT-family NLU performance falls as ASR noise rises, while humans are less affected. — [arXiv](https://arxiv.org/pdf/2108.13048)
- [PRE] StreamFraudNet sidesteps ASR entirely but does not test ASR noise. — [arXiv html](https://arxiv.org/html/2609.20223)
- [PRE] Anatomy of a Scam Call used speech-to-text but reports no engine or WER. — [arXiv html](https://arxiv.org/html/2608.24127)

### Inferences
- With ~30% WER Spanish, train or validate on the app's own ASR output (or simulated ASR noise) rather than clean text. Prefer tactic-level cues that survive word substitutions (several redundant phrasings per tactic, subword or char n-gram tokenization) over single exact keywords.

### Gaps
- No paper found that trains scam classifiers on noise-augmented or phonetic features, or that reports accuracy versus WER curves.

## Q5. Spanish / multilingual; Korean, Chinese, Japanese, Indian datasets

### Takeaway
No Spanish or Portuguese scam-call transcript dataset or detection study was found. The literature is dominated by Korean (KorCCVi, FSS-derived) and Chinese (TeleAntiFraud, RealScamCall) data, with growing English synthetic benchmarks. Arabic (ASLC-448) and Turkish (100 calls) are small exceptions.

### Cited Findings
- Korean: KorCCVi has about 6,005 rows (v1.3), ~20,857 (v2/2.1), and ~18,646 (v3). An augmented v2 release on IEEE DataPort (back-translation via EN/ZH/JA + SMOTE; 2,927 originals, 695 vishing) supports an IEEE Access 2025 paper. — [IEEE DataPort](https://ieee-dataport.org/documents/korean-voice-phishing-detection-dataset-multilingual-back-translation-and-smote); [lab](https://dblab.tfg-seasea.duckdns.org/software)
- [PR] LREC 2026, "Towards Safer Calls for Everyone: Designing a Benchmark Dataset for Evaluating Voice Phishing Detection Models" (Korean; pp. 7391-7404). Reports low accuracy of open LMs on topic classification and dialogue-structure recognition regardless of model size (per search snippet; page 404 on fetch). — [ACL Anthology preview](https://preview.aclanthology.org/ingest-lrec/2026.lrec-main.585/)
- Chinese: TeleAntiFraud-28k (28,511 pairs, 307 h, ACM MM 2025) and TeleAntiFraud 2.0 [PRE]; RealScamCall (private) / SynthScamCall (public) from EMNLP-F 2025. — [TeleAntiFraud](https://arxiv.org/html/2503.24115v4); [EMNLP-F](https://aclanthology.org/2025.findings-emnlp.270.pdf)
- English: BothBosu Scam Dialogue (1,600 synthetic; used by StreamFraudNet). CallScreenBench (synthetic). Anatomy of a Scam Call (10,211 real US calls). ConScamBench-278 (chat). — [StreamFraudNet](https://arxiv.org/html/2609.20223); [CallScreenBench](https://arxiv.org/html/2609.23959v1)
- Arabic: ASLC-448, 448 conversations covering 9 dialects. — [Mendeley Data](https://data.mendeley.com/datasets/p384bgyzz3/4)
- Multilingual robocalls [PRE, arXiv:2606.31790]: international robocall scam clusters are in English, Hindi, and Spanish (loan/debt scams most common). — [arXiv](https://arxiv.org/html/2606.31790v1)
- Turkish [PRE, arXiv:2606.24523]: a 100-call audio scam dataset. Notes that prior work is mostly English/Chinese and relies on edited transcripts. — [arXiv](https://arxiv.org/pdf/2606.24523)
- Spanish speech forensics, deepfake-oriented rather than scam content: HISPASpoof. — [arXiv](https://arxiv.org/pdf/2509.09155)

### Inferences
- A Spanish system will likely need (a) translated or adapted rule sets from the Korean and Chinese work, plus (b) a small, locally collected or synthesized Spanish set with hard negatives (real bank and courier calls). Multilingual encoders are the realistic backbone.

### Gaps
- No Spanish, Latin American, or Portuguese vishing transcript corpus or evaluation found. No Japanese- or Indian-specific call-transcript benchmark found (only the Hindi robocall clusters).

## Q6. On-device / quantized results (latency, memory)

### Takeaway
Hard on-phone numbers for scam-call transcript classification are almost absent. The closest results are a linear TF-IDF model (a few MB) matching small LLMs, ModernBERT at ~30 ms and Qwen3-4B at ~65 ms on a desktop GPU, and a 4-bit 160M model at 168 MB for text fraud on phones. Industry is converging on a two-stage design: a cheap screen followed by an LLM confirm.

### Cited Findings
- [PRE] Anatomy of a Scam Call: TF-IDF+LR matches Qwen2.5-0.5B/1.5B LoRA and fits in "a few megabytes". — [arXiv html](https://arxiv.org/html/2608.24127)
- [PRE] CallScreenBench: ModernBERT-large 29.7 ms; Qwen3-4B LoRA 64.5 ms p50 / 110.5 ms p95 (RTX 3090, not phone). — [arXiv html](https://arxiv.org/html/2609.23959v1)
- [PR] RANLP 2025 (text fraud, Android/iOS): fine-tuned 4-bit Llama-160M-Chat reached 99.47% accuracy with a 168 MB footprint and ran efficiently on modern smartphones. Not call transcripts. — [ACL Anthology PDF](https://aclanthology.org/2025.ranlp-1.126.pdf)
- [PRE] StreamFraudNet (audio): 0.95M trainable head on a 94M frozen encoder. CPU RTF 0.044-0.084 on Apple M2 and 0.16-0.42 on an Intel i5. Not tested on phones. — [arXiv html](https://arxiv.org/html/2609.20223)
- [PRE] Sim & Kim: LoRA with 8-bit quantization on Llama3-8B; no inference cost reported. — [arXiv html](https://arxiv.org/html/2506.06180)
- [PR] EMNLP-F 2025: a cheap pre-filter LLM (ERNIE-speed) removes most normal calls before the large LLM. — [ACL PDF](https://aclanthology.org/2025.findings-emnlp.270.pdf)
- (News, not academic) Google DeepMind + GovTech Singapore (Oct 2026): an on-device Gemma scam detector with a lightweight classifier first and a fine-tuned Gemma confirming on a larger conversation snapshot. — [Unite.AI](https://www.unite.ai/google-deepmind-and-govtech-unveil-on-device-scam-detection-model/)
- [PRE] A related search snippet reports that untuned quantized 0.6-4B models over-flag (one checkpoint flagged 18/19 legitimate callers as scams). Source paper: arXiv:2610.25458 (not fetched directly). — [arXiv](https://arxiv.org/html/2610.25458)

### Inferences
- For an offline Android app, the evidence points to: a cheap always-on stage (the current lexicon, or a TF-IDF/char-n-gram linear model trained on ASR-noisy Spanish), then a small multilingual encoder (e.g., a MiniLM, DistilBERT, or ModernBERT-class model, quantized) scoring tactic primitives over the cumulative transcript, then rule combination with normal-call counter-rules. Untuned small LLMs should not be used zero-shot: they over-flag, and zero-shot Qwen3-4B gets 69% AUROC.

### Gaps
- No measured phone latency, RAM, or battery figures for any scam-call transcript classifier. No Spanish on-device evaluation.

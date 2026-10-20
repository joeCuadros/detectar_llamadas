# Datasets, synthetic data, evaluation protocols, LatAm scam taxonomy and open-source repos for semantic scam-call detection (Spanish focus)

Research date: 2026-10-20. Search snippets were cross-checked against primary pages where possible (HF card for BothBosu, arXiv abstracts for TeleAntiFraud 2.0 / ConScamBench / scam-baiting, IJCAI page for ICFD-31k). Items not opened directly are marked "(snippet only)".

## 1. Public datasets of scam / vishing call transcripts (any language) — is anything in Spanish?

### Takeaway
No public Spanish scam-call transcript dataset was found. Usable resources are Korean (KorCCVi, real transcripts, NC license), Chinese (TeleAntiFraud-28k / 2.0, mostly synthetic + TTS), English synthetic (BothBosu/scam-dialogue, Apache-2.0), Indian (ICFD-31k, synthetic, streaming labels) plus small Vietnamese/Turkish/Arabic sets. Spanish text resources are limited to phishing email (SpaPhish) and possibly SMS (Smishing-4C, language unconfirmed); benign Spanish telephone corpora exist (LDC CallHome/CallFriend) for negatives.

### Cited Findings
**Korean (real transcripts)**
- KorCCVi / KorCCViD (Soongsil University DB Lab): described as first labeled Korean voice-phishing transcript dataset; versions v1.3 (~6,005 rows), v2.1 (~20,857), v3 (~18,646); a multimodal audio line with 1,417 calls (706 vishing / 711 non-vishing), 39,429 utterance segments, 66.9 h at 16 kHz mono — [DB Lab software page](https://dblab.tfg-seasea.duckdns.org/software) (snippet only)
- KorCCVi v2 augmented release on IEEE DataPort: 2,927 original samples (695 vishing / 2,232 non-vishing) + ~3,502 augmented via multilingual back-translation (EN/ZH/JA) and SMOTE; Nov 2024; license CC BY-NC-SA 4.0; DOI 10.21227/163c-0542; reported F1 98.91% (back-translated), 98.14% (original) — [IEEE DataPort](https://ieee-dataport.org/documents/korean-voice-phishing-detection-dataset-multilingual-back-translation-and-smote) (snippet only)
- Vishing labels are "genuine transcripts of voice phishing scams"; non-vishing are normal phone conversations — [IEEE DataPort node](https://ieee-dataport.org/node/14055) (snippet only)
- Code + KorCCVi 2,927 entries + KoBERT/CNN/LSTM baselines on GitHub — [kimdesok/Text-classification-of-voice-phishing-transcipts](https://github.com/kimdesok/Text-classification-of-voice-phishing-transcipts) (snippet only; license not verified)

**Chinese (telecom fraud)**
- TeleAntiFraud-28k (arXiv 2503.24115, Mar 2025): 28,511 speech-text pairs built from anonymized real call recordings (ASR'd), LLM self-instruction and multi-agent adversarial synthesis; TTS audio; tasks: scenario classification, fraud detection, fraud-type classification; TeleAntiFraud-Bench; repo https://github.com/JimmyMa99/TeleAntiFraud — [arXiv](https://arxiv.org/pdf/2503.24115)
- TeleAntiFraud 2.0 (arXiv 2609.18748): monthly frozen evaluation sets, each 900 Chinese calls (600 fraud / 300 near-domain non-fraud), built from online fraud-case abstracts → profile-grounded scenarios → mixed-tree generation → role-matched speech; data/code at anonymous.4open.science (no dataset license stated) — [arXiv abstract](https://arxiv.org/abs/2609.18748)
- Vishing-Tactics-Bench (arXiv 2609.07151) builds on TeleAntiFraud-28k to forecast exploitation trajectories — [arXiv](https://arxiv.org/pdf/2609.07151) (snippet only)

**English**
- BothBosu/scam-dialogue (HF): ~1,600 dialogues (1.28k train / 320 test), binary label, Apache-2.0, English, synthetic via meta-llama-3-70b-instruct; scam types: SSN, refund, tech-support impersonation, reward/gift-card; non-scam: delivery confirmation, genuine insurance sales, telemarketing, wrong number — [HF dataset card](https://huggingface.co/datasets/BothBosu/scam-dialogue)
- Kaggle scam/non-scam call conversation dataset of 800 conversations, CC BY-NC-ND 4.0 (used by hatim00101/bert-scam-classifier) — [HF model card](https://huggingface.co/hatim00101/bert-scam-classifier) (snippet only)
- Another Kaggle transcript set of 358 calls used in — [sarnsrun/Call-Transcript-Scam-Detection](https://github.com/sarnsrun/Call-Transcript-Scam-Detection) (snippet only)
- Scam-baiting YouTube calls: scripted scam progressions and social-engineering stages extracted; authors note they are not true scammer–victim calls; no dataset release mentioned on abstract page — [arXiv 2307.01965](https://arxiv.org/abs/2307.01965); a snippet elsewhere reports 341 transcripts / 90 h — [researchbank.ac.nz](https://www.researchbank.ac.nz/server/api/core/bitstreams/30f64218-7cb7-485a-82cb-7a4347802537/content) (snippet only)
- "Anatomy of a Scam Call": analysis of 10,000 real scam and spam calls (arXiv 2608.24127) — [tldr.takara.ai](https://tldr.takara.ai/p/2608.24127) (snippet only; availability unknown)
- ConScamBench-278: "initial public multi-category benchmark for conversational scam detection spanning eight scam types"; includes 18 LLM-generated adversarial conversations alongside real transcripts; 97.8% accuracy reported; no download link on abstract page — [arXiv 2607.11707](https://arxiv.org/abs/2607.11707)
- COVA-X: 10,985 synthetic conversations across eight elder-targeted scam categories (multi-turn smishing) — [arXiv 2606.06879](https://arxiv.org/pdf/2606.06879) (snippet only); related synthetic conversational smishing dataset — [arXiv 2604.11752](https://arxiv.org/pdf/2604.11752) (snippet only)

**Other languages**
- ICFD-31k (IJCAI 2026, India): >31,000 systematically generated conversational transcripts, 10 fraud umbrellas (financial impersonation … job scams), final verdict + chunk-level streaming labels + "slow-thinking" rationales, RoBERTa M1 (non-streaming) / M2 (streaming), human Kappa 0.534; no license stated; code https://github.com/SPELLAILab/ICFD-31k — [IJCAI proceedings](https://www.ijcai.org/proceedings/2026/786)
- Vietnamese deepfake voice + scam call dataset (human + AI speech; scam vs non-scam text classification) — [HF vietkemmai/Data_voice_AI_human_scam](https://huggingface.co/datasets/vietkemmai/Data_voice_AI_human_scam) (snippet only)
- Turkish: first public multimodal set, 100 aligned audio–transcript pairs scam/benign — via [search results on arXiv/catalyzex](https://www.catalyzex.com/author/Arda%20Eren) (snippet only; exact paper not opened)
- Arabic ASLC-448: 448 conversations, 9 dialects, TTS audio, scam/legit labels — [Tassnim-Marzougui/vishing_project](https://github.com/Tassnim-Marzougui/vishing_project) (snippet only)
- Multiclass scam classification dataset on HF with sparse card — [Shade63/scam-classification-multiclass](https://huggingface.co/datasets/Shade63/scam-classification-multiclass) (snippet only)

**Spanish (text, transferable)**
- SpaPhish: 1,395 Spanish emails (731 phishing / 664 legitimate), 2014–2025, 47 variables, persuasion-tactic annotations by 3 annotators with justifications; Mendeley Data v3 (Jan 2026) + Data in Brief — [Mendeley Data](https://data.mendeley.com/datasets/hz2d6gz7pc); [TU Delft](https://research.tudelft.nl/en/datasets/spaphish-a-spanish-dataset-for-phishing-and-psychological-pattern/)
- Smishing-4C (SEPLN 2024, Universidad de León / INCIBE): multi-class smishing dataset; language not confirmed in snippets — [SEPLN paper](https://besaya.infor.uva.es/sepln24/paper06.pdf); [Univ. León portal](https://portalcientifico.unileon.es/documentos/677243af2feafa4dfe15bf0e)
- Benign Spanish telephone conversations (negatives only, LDC licensed, not free): CallHome Spanish 120 calls; HUB5 Spanish 106 calls — [LDC CallHome Spanish](https://catalog.ldc.upenn.edu/docs/LDC96T17/); [LDC HUB5](https://catalog.ldc.upenn.edu/LDC98S70); CallFriend Spanish (TalkBank, 60 calls per dialect group) — [TalkBank](https://ca.talkbank.org/access/CallFriend/spa.html)

### Inferences
- For Spanish, the realistic path is: translate/adapt (not just MT) KorCCVi, TeleAntiFraud, BothBosu, ICFD-31k scam structure into Peruvian Spanish + generate new LatAm-specific scenarios; use CallFriend/CallHome (where license permits) plus own synthetic near-domain legitimate calls as negatives.
- KorCCVi is the only sizeable real-scam text source; its NC-SA license blocks commercial redistribution of derived models/data — check before shipping in an app.
- BothBosu (Apache-2.0) is the most permissive but topic-separated negatives make it easy; per TeleAntiFraud 2.0 it will overstate accuracy.

### Gaps
- No Spanish (or Portuguese) scam-call transcript corpus found in HF/Kaggle/arXiv searches.
- Licenses of ICFD-31k, TeleAntiFraud repos, ConScamBench and the GitHub repos were not verified.
- Smishing-4C language and availability not confirmed.

## 2. Synthetic scam-conversation generation with LLMs, QC, and ASR-noise simulation

### Takeaway
Established recipes: seed scenarios (from real case abstracts or taxonomies) → LLM multi-agent role-play (scammer/victim) → variant expansion → human/LLM vetting → TTS → ASR to get realistic transcript noise. TeleAntiFraud is the reference pipeline (real-call ASR + LLM self-instruct + adversarial multi-agent + TTS); TeleAntiFraud 2.0 adds profile-grounded scenarios and near-domain "sibling" negatives sharing the same context.

### Cited Findings
- ScamGPT-J: GPT-4 created 90 seed conversations in 4 categories (authority, job, love, investment), GPT-3.5 generated 10 variants each (names, styles changed); manual vetting discarded/corrected unrealistic outputs — [arXiv 2412.13528](https://arxiv.org/pdf/2412.13528); framework follow-up "Anticipate, Simulate, Reason" — [arXiv 2507.17543](https://arxiv.org/pdf/2507.17543)
- TeleAntiFraud-28k: ASR of real call audio into left/right channel text preserving speech patterns while anonymizing; TTS regenerates voice for normal and fraud calls; multi-agent adversarial synthesis simulates emerging tactics via predefined scenarios and fraud typologies — [arXiv 2503.24115](https://arxiv.org/pdf/2503.24115)
- TeleAntiFraud 2.0: fraud-case abstracts → profile-grounded scenarios → mixed-tree generation (fraud and non-fraud paths share context) → role-matched speech — [arXiv 2609.18748](https://arxiv.org/abs/2609.18748)
- BothBosu: single LLM (Llama-3-70B-instruct) generation of both classes — [HF](https://huggingface.co/datasets/BothBosu/scam-dialogue)
- ICFD-31k: systematically generated transcripts with human-in-the-loop evaluation (Kappa 0.534 — modest annotation agreement) — [IJCAI](https://www.ijcai.org/proceedings/2026/786)
- COVA-X regenerated its pipeline to address contamination and label mismatch — [arXiv 2606.06879](https://arxiv.org/pdf/2606.06879) (snippet only)
- LLM rewriting of real vishing scripts (prompt engineering + semantic obfuscation, 4 commercial LLMs) dropped KorCCViD-trained classifier accuracy by up to ~31% (GPT-4o) while keeping high BERTScore; <9 s/query — [arXiv 2507.16291](https://arxiv.org/abs/2507.16291) — useful both as augmentation and as adversarial test generator.
- Back-translation augmentation (EN/ZH/JA) outperformed SMOTE on KorCCVi — [IEEE DataPort](https://ieee-dataport.org/documents/korean-voice-phishing-detection-dataset-multilingual-back-translation-and-smote) (snippet only)

### Inferences
- Recommended QC: (a) label-consistency check by a second LLM judge + human spot audit; (b) dedup/near-dup filtering (embedding similarity) to avoid template leakage between train/test; (c) generate near-domain legitimate siblings (real bank calls, real courier, real family emergencies) from the same scenario seeds.
- ASR noise: run generated Spanish dialogues through TTS (multiple voices, 8 kHz telephone codec, background noise) then the same on-device ASR the app uses, so training transcripts carry the app's actual error profile. Cheaper alternative: phonetic/text-level noise (homophone substitution, dropped function words, no punctuation, number-word variants) — inferred; no paper found that benchmarks this specifically for scam detection.

### Gaps
- No paper found that quantifies detection degradation from ASR errors (WER sweeps) for scam detection.
- No Spanish synthetic scam-dialogue generator/repo found.

## 3. Evaluation protocols for generalization to unseen schemes; metrics

### Takeaway
Leave-one-scam-family-out on conversations is not reported in found literature (only in LOKI for search queries). TeleAntiFraud 2.0 introduces temporal/monthly frozen splits and shows that near-domain negatives collapse Macro-F1 from perfect to 0.65–0.68. LLMs reportedly generalize to unseen scams better than fine-tuned models. Adversarial LLM rewrites cut accuracy up to 31%.

### Cited Findings
- LOKI: each fold holds out one scam category, trains on the rest — leave-one-category-out protocol (search-query domain) — [arXiv 2509.12181](https://arxiv.org/pdf/2509.12181)
- TeleAntiFraud 2.0: monthly frozen sets (audio, labels, prompts, manifests, provenance) so new scam patterns don't overwrite older tests; three classifiers hit perfect Macro-F1 vs unrelated negatives but 0.65–0.68 vs near-domain sibling negatives; calls for "collapse-aware reporting" (class-prior shortcuts, prediction collapse, snapshot sensitivity) — [arXiv 2609.18748](https://arxiv.org/abs/2609.18748)
- "Measuring and Evaluating the Performance of Generative AI Models for Scam Detection": LLMs generalize better to unseen scams than fine-tuned models; releases real-world scam benchmark — [arXiv 2607.17353](https://arxiv.org/abs/2607.17353) (snippet only)
- Adversarial robustness test: LLM-obfuscated vishing scripts — [arXiv 2507.16291](https://arxiv.org/abs/2507.16291)
- Streaming evaluation: ICFD-31k chunk-level labels with separate streaming model — enables measuring detection at partial call — [IJCAI](https://www.ijcai.org/proceedings/2026/786)
- ConScamBench note: no established open benchmark for multi-turn conversational scam detection existed at time of writing — [arXiv 2607.11707](https://arxiv.org/pdf/2607.11707) (snippet only)

### Inferences (proposed protocol for this project)
- Splits: (1) leave-one-family-out (LOFO) across the Peru taxonomy in §4; (2) temporal split (train on schemes documented ≤ date X, test on later-reported variants from news/police alerts); (3) generator-out split (train on dialogues from LLM A, test on LLM B and on human-written scripts) to avoid style leakage; (4) near-domain negatives in every test set (real bank fraud-alert call, real courier, real relative calling for money).
- Red-teaming: recruit people (Peruvian Spanish speakers) to write/act new scripts without seeing training data; record → on-device ASR → evaluate.
- Metrics: recall (TPR) at fixed low FPR (e.g., 1% and 0.1% on benign calls, since false alarms on normal calls are costly); PR-AUC; time-to-detection (seconds or turns until score crosses threshold, median and P90), and % detected before the "ask" (code/OTP/transfer request); calibration (ECE); per-family recall table; report class prior and check for collapse as TeleAntiFraud 2.0 recommends.

### Gaps
- No found conversational benchmark with LOFO results or with time-to-detection metrics reported.

## 4. Taxonomy of phone scams in Peru / Latin America 2023–2026 and frequency

### Takeaway
Official per-modality frequency rankings for phone scams in Peru were not found; available evidence is aggregate counts (cybercrime, extortion, estafa) plus modality descriptions in police/bank/press alerts. Core Peruvian telephone families: falso funcionario/asesor bancario (operación sospechosa, cambio de clave, pedido de OTP), Yape/Plin (falso soporte, falso Yape, comprobantes falsos, falsos bonos), falso familiar/"hijo en apuros", extorsión telefónica (very high and rising), suplantación de autoridades (juez/secretaria judicial, funcionario tributario, Indecopi, Sutran), inversión/trabajo falso, premios/bonos. Mexico highlights fake criminal-group calls and secuestro virtual; Argentina/Chile highlight fake bank employees and "cuento del tío".

### Cited Findings
**Peru – volumes**
- Cybercrime complaints rose from 19,101 (2021) to 44,703 (2025); 68.88% of computer-crime complaints Jan–Sep 2025 were fraude informático (Fiscalía) — [La República 2026](https://larepublica.pe/politica/2026/05/03/ciberdelincuencia-aumento-134-en-los-ultimos-5-anos-en-peru-ciberdelitos-hnews-286779)
- Sidpol: 8,485 estafas in Q1 2026; estafa is the 2nd most frequent crime after robo/hurto (police) — [RPP](https://rpp.pe/peru/actualidad/aumentan-los-delitos-de-estafa-conoce-cuales-son-las-modalidades-mas-usadas-y-como-protegerte-noticia-1503748) (snippet only)
- Extortion: 26,585 complaints in 2025 vs 22,361 in 2024 (~+19%), Sidpol to 31-Dec-2025; Lima Metropolitana 11,192, La Libertad 4,400, Piura 2,842 — [El Búho fact-check](https://elbuho.pe/?p=434899); Jan–May 2025 +22.5% YoY — [Caretas](https://caretas.pe/?p=753252); other outlets give different 2024 figures (19,711) — [El Tiempo](https://eltiempo.pe/nacional/delito-en-peru-crecio-700-de-10-denuncias-diarias-en-2019-a-69-en-2025/) (conflict noted)
- Asbanc emergency line: account blocking avoided ~S/96M losses Jul 2024–Jul 2025; unrecognized operations are the main complaint, ~40% after phone/card theft; three main tactics: urgency ("tu cuenta será bloqueada"), impersonating known entities, offering incentives — [Gestión](https://gestion.pe/tu-dinero/fraude-digital-amenaza-cuentas-de-ahorro-por-s-257-millones-por-donde-atacan-delincuentes-noticia/)
- PNP received ~40 fraude informático complaints per day — [Panamericana](https://panamericana.pe/24horas/nacionales/340757-pnp-recibe-40-denuncias-dia-fraude-informatico) (snippet only, date unverified)

**Peru – modalities**
- Vishing: calls impersonating banks to obtain transfer confirmation keys (PNP, 2022) — [Peru21](https://peru21.pe/cheka/estafas-digitales-como-evitar-ser-victima-de-fraudes-financieros-20230316174034/) (snippet only)
- Fake tax officials offering bonos/subsidios (Mininter 2022) — [Peru21](https://peru21.pe/lima/cuidado-con-estas-tres-formas-te-pueden-estafar-desde-tu-celular-o-tarjeta-de-credito/) (snippet only)
- Fake Yape cloned apps sold S/10–20 rising to S/200 (Kaspersky, Aug 2024) — [Panamericana](https://panamericana.pe/tecnologia/420578-cuidado-falso-yape-estafadores-aplicativo-clonado-robar)
- Fake Yape/Plin support on social media asking for keys/codes; fake bank official claiming "operación sospechosa" to make victim dictate data — [Modelo.pe](https://modelo.pe/denuncia-por-estafa-del-falso-soporte-de-yape-o-plin-en-redes-sociales/)
- Fake judge / "secretaria judicial" asking S/900 via Plin — [LP Derecho](https://lpderecho.pe/cuidado-nueva-modalidad-de-estafa-en-la-que-usan-la-identidad-de-un-juez/)
- Fake "Bono Yape" links May 2025; BCP confirmed no campaign — [El Tiempo](https://eltiempo.pe/bonos-y-subsidios/todos-buscan-el-bono-yape-mayo-2025-pero-debes-tener-cuidado-con-falsos-link-de-consulta-con-dni/)
- WhatsApp "hijo en apuros" and "llamada silenciosa" in 2025 — [El Comercio](https://elcomercio.pe/noticias/fraudes/) (snippet only)
- Robocalling as first step of more complex schemes; 27% of spam calls are fraud — [La República 2026](https://larepublica.pe/politica/2026/05/03/ciberdelincuencia-aumento-134-en-los-ultimos-5-anos-en-peru-ciberdelitos-hnews-286779) (snippet only)
- Fake Yape, nonexistent travel tickets, investment scams (2024) — [El Comercio](https://elcomercio.pe/noticias/estafas/3/) (snippet only)
- Indecopi (Mar 2026): impersonation in virtual hearings; never asks for confidential info or app installs by phone/WhatsApp — [Gestión](https://gestion.pe/noticias/estafa/) (snippet only); Sutran (Jun 2026) fake fines by email/QR — same source; SUNAT warns it never asks payment into personal accounts (2020) — [SUNAT](https://www.sunat.gob.pe/salaprensa/2020/agosto/NotaPrensaN0802020.doc)
- Claro Perú note on "tramitadores" scams (Jan 2026) — [Claro PDF](https://asistencia.claro.com.pe/portal/pe-2020/recursos_contenido/claro-home/97688baa-d7cc-4836-90d1-489ce1bb6cda-NP_Tramitadores_Estafas_01.26.pdf) (not opened)

**Latin America**
- Mexico (Consejo Ciudadano): calls from supposed criminal-group members are half of national cases seeking legal support; secuestro virtual + threats + sextortion + derecho de piso together <30%; also "llamadas del reclusorio"; app "No Más Extorsiones" blocks ~190k numbers — [Quadratín](https://mexico.quadratin.com.mx/cuestion-de-confianza-salvador-guerrero-chipres-126/) (date unclear); secuestro virtual = convince victim a relative is kidnapped, no physical retention — [ADN40](https://www.adn40.mx/seguridad/2026-03-24/ssc-captura-grupo-extorsionadores-secuestradores-virtuales-cdmx); variant via video call isolating victim — [Diario de Yucatán](https://www.yucatan.com.mx/merida/2025/11/06/alerta-por-intento-de-secuestro-virtual-en-merida-asi-operan-las-extorsiones-telefonicas.html)
- Argentina: retiree lost USD 35,000 to fake bank employees (May 2025) — [Diario de Cuyo](https://www.diariodecuyo.com.ar/policiales/una-jubilada-fue-estafada-en-35-mil-dolares-por-falsos-empleados-bancarios-1735762.html); fake Telefónica customer service to take Banco Nación loan — [Diario Jornada](https://www.diariojornada.com.ar/404708/policiales/dos_audiencias_por_estafas)
- Chile and Argentina most affected in region; Chile scams tripled H1 2024 vs 2023 — [BioCatch LatAm 2024](https://ebizlatam.com/wp-content/uploads/2024/10/Biocatch-Indepth-Fraudreport-Latam-2024.pdf) (snippet only); Chile Poder Judicial (Jul–Aug 2025) warns of callers posing as judges/officials who then hijack WhatsApp via verification codes — [CNN Chile](https://www.cnnchile.com/pais/poder-judicial-alerta-nueva-estafa-telefonica-se-hacen-pasar-por-ministros-o-funcionarios-y-luego-secuestran-tu-whatsapp_20250725/)
- Prison-originated phone scams with double-digit growth in Argentina, Colombia, Mexico, Brazil over 3 years — [Delfino CR](https://delfino.cr/2025/04/estafas-telefonicas-desde-prisiones-causan-perdidas-millonarias-en-latinoamerica)
- Costa Rica OIJ: spoofed OIJ numbers in bank-scam attempts; 6 most-used modalities, 2025 up to 30,000 complaints — [El Observador](https://observador.cr/oij-identifica-las-6-modalidades-mas-utilizadas-para-estafas-informaticas-2025-cerraria-con-hasta-30-000-denuncias/)
- Kaspersky Who Calls: 11% of unwanted LatAm calls were scam attempts, mainly bank fraud and deceptive promotions — [Enter.co](https://www.enter.co/?p=580777) (snippet only)

### Inferences (proposed coverage taxonomy, families for LOFO)
1. Falso funcionario/asesor bancario (operación sospechosa, bloqueo, cambio de clave/tarjeta, pedido de OTP/token, "anule la compra")
2. Billeteras digitales Yape/Plin (falso soporte, devolución por "yapeo equivocado", falso bono)
3. Falso familiar / hijo en apuros / accidente / detenido
4. Secuestro virtual y extorsión (amenaza de grupo criminal, cobro de cupo, "llamada del penal")
5. Suplantación de autoridad (juez/Poder Judicial, fiscal/policía, SUNAT, Indecopi, Sutran/MTC)
6. Premios, sorteos, bonos del Estado
7. Inversión / cripto / trabajo falso (tareas, likes)
8. Préstamos falsos / gota a gota (cobro adelantado)
9. Falso delivery/courier/paquete retenido (aduanas)
10. Falsa empresa de telecom/servicios (operador, luz, agua) para datos o crédito
11. Robo de cuenta WhatsApp por código de verificación
- Frequency ordering cannot be stated from official sources; press and Asbanc signals suggest bank impersonation and extortion are the highest-impact telephone families in Peru.

### Gaps
- No official 2025–2026 per-modality ranking from DIVINDAT, SBS, OSIPTEL or Indecopi found; SBS/OSIPTEL pages were not reached in searches.
- No Colombia/Chile official per-modality statistics found (only press/BioCatch).

## 5. Open-source repos for scam-call detection or on-device Android text classification

### Takeaway
Only small, mostly student/prototype repos exist; none in Spanish. The best references are the Thai end-to-end app (STT + PhayaThaiBERT), the Korean KorCCVi baselines, TeleAntiFraud and ICFD-31k code. Google's on-device Scam Detection (Gemini Nano) is the product reference but is closed source.

### Cited Findings
- psrisuphan/scam-call-alert (Thai): speech-to-text → transcript classified scam/not → warning; PhayaThaiBERT; trained on simulated, MT-translated dialogues; author calls it prototype — [GitHub](https://github.com/psrisuphan/scam-call-alert) (snippet only)
- kimdesok/Text-classification-of-voice-phishing-transcipts (Korean, KoBERT + CNN/LSTM baselines, KorCCVi) — [GitHub](https://github.com/kimdesok/Text-classification-of-voice-phishing-transcipts)
- sarnsrun/Call-Transcript-Scam-Detection (English, 358 Kaggle calls, LSTM → transformers) — [GitHub](https://github.com/sarnsrun/Call-Transcript-Scam-Detection)
- Tassnim-Marzougui/vishing_project (Arabic ASLC-448, baselines) — [GitHub](https://github.com/Tassnim-Marzougui/vishing_project)
- aryanguleria100/spam-call-detector — [GitHub](https://github.com/aryanguleria100/spam-call-detector) (not opened)
- EstAlvB/Phishing-Detection-with-BERT — [GitHub](https://github.com/EstAlvB/Phishing-Detection-with-BERT) (not opened; language unknown)
- JimmyMa99/TeleAntiFraud (Chinese, audio-text) — [arXiv 2503.24115](https://arxiv.org/pdf/2503.24115); SPELLAILab/ICFD-31k (RoBERTa streaming) — [IJCAI](https://www.ijcai.org/proceedings/2026/786)
- Google Pixel Scam Detection: on-device; Gemini Nano on Pixel 9, other ML models on older Pixels; audio processed ephemerally, nothing stored or sent — [Help Net Security](https://www.helpnetsecurity.com/2024/11/14/android-scam-detection/); [Android Authority](https://www.androidauthority.com/pixel-scam-detection-rollout-3499163/); Samsung Galaxy S26 US rollout — [ProPakistani](https://propakistani.pk/2026/08/18/googles-ai-scam-detection-is-coming-to-more-android-phones/)
- Mexico "No Más Extorsiones" number-blocklist app (not semantic) — [Quadratín](https://mexico.quadratin.com.mx/cuestion-de-confianza-salvador-guerrero-chipres-126/)

### Inferences
- Reusable code pattern: streaming chunk classifier (ICFD-31k M2 style) on top of on-device ASR; multilingual small encoders (e.g., mDeBERTa/XLM-R distilled) are the likely Spanish base — not verified in sources here.

### Gaps
- Licenses, activity (last commit) and model sizes of listed repos were not verified (pages not opened).
- No open-source Android app doing semantic scam detection in Spanish found.

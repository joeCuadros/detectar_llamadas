# Commercial and industry on-device scam detection from call content (2023-2026)

## How does Google Pixel / Android "Scam Detection" for calls work?

### Takeaway
Google's call Scam Detection runs AI on the phone over live call audio and conversation, looking for speech patterns tied to fraud: bank impersonation, gift-card payment, requests for PINs or passwords. It started as a 2024 US-English beta. In that beta, Gemini Nano ran on Pixel 9 and smaller classic ML models ran on Pixel 6 and later; Gemini Nano tested better, so Google scaled it up. By February 2026 it was available on Pixels in 12 countries, **including Spain and Mexico**, and was coming to the Samsung Galaxy S26 (US). It is off by default, never runs on calls with contacts, and plays a beep to the other party. Google has published no accuracy, false-positive, latency or memory figures.

### Cited Findings
- Previewed at I/O, May 2024: Gemini Nano, the smallest Gemini, runs fully on-device and listens for "conversation patterns commonly associated with scams". Examples given: a caller posing as a bank representative, requests for gift cards, requests for PINs or passwords. The feature was announced as opt-in. — [TechCrunch](https://techcrunch.com/2024/05/14/google-will-use-gemini-to-detect-scams-during-calls)
- March 4, 2025 post. The limited beta ran Gemini Nano on Pixel 9 and "smaller, robust on-device machine-learning models" on Pixel 6 and later. Gemini Nano performed better in testing, so the beta expanded to all English-speaking Pixel 9+ users in the US. — [Google blog, Mar 2025](https://blog.google/security/new-ai-powered-scam-detection-features/) (also at [security.googleblog.com](https://security.googleblog.com/2025/03/new-ai-powered-scam-detection-features.html))
- Warnings and controls, from the same Mar 2025 post:
  - The user gets audio and haptic alerts plus an on-screen warning that the call may be a scam. Google's example is a caller pushing gift-card payment for a fake delivery.
  - The user can dismiss the warning or end the call.
  - The feature runs only on calls that could be scams, never on calls with contacts.
  - A beep sounds at the start of the call and periodically during it, so the other party is notified.
  - It is off by default and can be disabled for one call or for all calls.
  
  — [Google blog, Mar 2025](https://blog.google/security/new-ai-powered-scam-detection-features/)
- Privacy: audio is processed ephemerally. No audio or transcript is recorded, stored on the device, or sent to Google or third parties. — [Google blog, Mar 2025](https://blog.google/security/new-ai-powered-scam-detection-features/)
- Training and threat intelligence: Google worked with financial institutions worldwide to learn which scams their customers face most. It saw text scams that start harmless and gradually escalate to data theft, fund transfers, or moves to other apps, and spoofed calls that impersonate trusted companies. — [Google blog, Mar 2025](https://blog.google/security/new-ai-powered-scam-detection-features/)
- Feb 25, 2026 post:
  - Scam Detection for calls "alerts users when a caller's speech patterns are commonly linked to fraud". It runs on Gemini's on-device model, and conversations are not stored or shared.
  - Pixel availability: US, UK, Australia, Canada, France, Germany, India, Ireland, Italy, Japan, **Mexico, Spain**.
  - It is expanding to other manufacturers, starting with the Samsung Galaxy S26 in the US.
  - It remains off by default and never runs on contacts.
  - Android's overall defenses handle more than 10 billion suspected malicious calls and messages a month. That figure covers spam blocking generally, not Scam Detection specifically.
  
  — [Google blog, Feb 2026](https://blog.google/security/staying-one-step-ahead-strengthening-androids-lead-in-scam-protection/)
- Google funded a Leviathan Security Group comparison of Pixel 9 Pro, iPhone 16 Pro, Samsung S24+ and Xiaomi 14 Ultra; the Pixel scored highest. This is vendor-funded and is not an accuracy metric. — [Google blog, Mar 2025](https://blog.google/security/new-ai-powered-scam-detection-features/)
- Google Messages Scam Detection, the text sibling of the call feature:
  - **Mar 2025.** On-device models analyze SMS, MMS and RCS conversations, not just single messages. They catch scams that look harmless at first and flag suspicious patterns as later messages arrive. The feature is on by default for non-contacts. Reporting a conversation shares only the sender and recent messages. Launch was English-only, in the US, UK and Canada. — [Google blog, Mar 2025](https://blog.google/security/new-ai-powered-scam-detection-features/)
  - **Feb 2026.** The feature reached more than 20 countries, with languages including English, Arabic, French, German, Portuguese and **Spanish**. On the newest flagships (US/CA/UK) it uses Gemini's on-device model to analyze conversations more finely. Examples are job scams and pig-butchering scams, where trust is built slowly before an investment request. — [Google blog, Feb 2026](https://blog.google/security/staying-one-step-ahead-strengthening-androids-lead-in-scam-protection/)
  - **Oct 2026.** An opt-in "enhanced protection mode" in Messages combines on-device Gemini Nano with cloud Gemini on Private AI Compute. It looks for slowly developing scams "not just keyword matches". On-device Gemini Nano also checks unfamiliar links using real-time web signals. Other new call features: a shield against malicious call forwarding, a warning when the user dials MMI forwarding codes, and bank-call verification with partner banks, where spoofed bank caller IDs are hung up automatically. Notification-based scam alerts are expanding to Motorola, Xiaomi, OnePlus, OPPO and vivo. — [Android Headlines, Oct 15 2026](https://www.androidheadlines.com/2026/10/google-adds-ai-scam-defenses-to-android.html), a secondary source.
- Precedent from Chrome: Enhanced Protection gives Gemini Nano the page content and asks it for security signals, including the page's intent. This is the same "on-device LLM as intent classifier" pattern. — [summary of press coverage, ppc.land](https://ppc.land/google-uses-ai-to-fight-scammers/)

### Inferences
- Google moved from small, task-specific ML models to an on-device LLM because the LLM did better in its own tests. This is evidence that semantic intent reasoning generalizes better than narrow classifiers. Google shows no numbers, so the size of the gain is unknown.
- The product design keeps false positives low with structural gates before any modeling: skip contacts, stay opt-in, show a dismissable warning rather than blocking the call. A small app can copy these gates directly, using a contacts whitelist, analysis only for unknown numbers, and warnings that never act on the call.
- Messages' explicit framing of conversation-level analysis that escalates over time suggests the call model also judges the whole conversation trajectory rather than single utterances.
- Spanish call detection is live in Spain and Mexico on Pixel by Feb 2026, so Google's on-device model handles Spanish speech. Google does not say which ASR it uses.

### Gaps
- No public figures on precision, recall, false-positive rate, time-to-warning, model size or memory, or which ASR runs underneath. I found no Google technical paper describing the call model.
- Whether the Pixel 6–8 "smaller ML models" are still in use, and what their architecture is, is not disclosed.
- The Pixel help-center page could not be fetched (404), so requirements per language were not verified.

## Which other vendors and carriers analyze call CONTENT, on-device or in the cloud, and with what model and reported accuracy?

### Takeaway
South Korea is the most advanced deployment outside Google. Samsung (One UI 8, Korea), KT (Whowho app), SK Telecom (A.dot) and LG U+ (ixi-O) all run on-device analysis of live call content. They report accuracy around 90–97%, but only the companies themselves report it, and none defines the metric. Chinese OEMs (Huawei HarmonyOS 6, Xiaomi HyperOS 2) market scenario-based anti-fraud for calls with little technical detail. Western security vendors (Hiya, Truecaller, McAfee, Norton, Bitdefender) mostly detect synthetic voices or analyze pasted text, not live conversation semantics; Hiya AI Phone is the exception. Apple does not analyze call content for scams. No Spanish or Latin American carrier was found doing content analysis.

### Cited Findings
- **Samsung (Korea).**
  - "Voice Phishing Suspected Call Alert" in the One UI 8 Phone app uses on-device AI to analyze calls with unknown numbers in real time. It has two alert levels, "Suspicion" and "Warning", and nothing leaves the device.
  - It was trained on data from the Korean National Police Agency and the National Forensic Service. It is Korea-only.
  
  — [SamMobile, Aug 2025](https://www.sammobile.com/news/samsung-details-voice-phishing-protection-galaxy-phones/); [Android Authority](https://www.androidauthority.com/samsung-voice-phishing-detection-one-ui-8-3584801/)
  - Early reports disagree on whether it worked on outgoing or incoming calls. — [PhoneArena](https://www.phonearena.com/news/your-galaxy-might-soon-warn-you-about-voice-phishing-and-samsungs-ai-is-already-testing-it_id173026); [Android Authority](https://www.androidauthority.com/samsung-voice-phishing-detection-one-ui-8-3584801/)
  - The alert is on by default on One UI 8.0+, with about 84% adoption by April 2026. — [Edaily, Jun 2026](https://en.edaily.co.kr/news/eda202606165255)
  - The Warning level uses sound and vibration. — [BigGo Finance, Feb 2026](https://finance.biggo.com/news/zMwaUJwBe-PiouNmN7YF)
- **KT.**
  - "AI Voice Phishing Detection Service 2.0" (July 2025) combines context and conversation detection, speaker recognition against voiceprints of real scammers supplied by the National Forensic Service, and detection of deep or synthetic voices.
  - It runs on-device with no server connection, under a regulatory sandbox, through the "whowho" app on Galaxy S23 and newer, on any carrier.
  - H1 2025: about 14.6M calls analyzed, 91.6% accuracy, an estimated ₩71B in prevented damage. The target is more than 95% accuracy.
  
  — [Financial News, Jul 2025](https://en.fnnews.com/news/202507290951429524); [The Pickool](https://www.thepickool.com/kt-launches-ai-voice-phishing-detection-with-speaker-id/)
  - Full year 2025: about 3,000 attempts blocked out of more than 46.8M calls; accuracy rose from 90.3% in Q1 to 97.2% in Q4. The detector checks against "learned voice phishing scenarios". — [BigGo Finance, Feb 2026](https://finance.biggo.com/news/zMwaUJwBe-PiouNmN7YF), a secondary source. The metric is undefined.
- **SK Telecom (A.dot Phone).** It analyzes call content in real time against suspicious keywords and conversation patterns, on-device. The learning model is updated as new scam techniques appear. Two levels, "Suspicious" and "Danger", are shown with pop-up, sound and vibration. Direct detection of a scammer's voice is planned. — [BigGo Finance, Feb 2026](https://finance.biggo.com/news/zMwaUJwBe-PiouNmN7YF)
- **LG U+ (ixi-O).**
  - The on-device AI call agent analyzes the ongoing conversation and warns about phishing; this is separate from spam blocking. "Anti-DeepVoice" was trained on more than 3,000 hours of voice data. — [Korea Times, Nov 2024](https://www.koreatimes.co.kr/business/tech-science/20241107/lg-uplus-rolls-out-call-assistant-ai-service-ixi-o); [Korea Tech Today](https://koreatechtoday.com/lg-uplus-launches-world-s-first-on-device-ai-to-fight-deepfake-voice-scams/)
  - A GSMA case study reports 95% detection accuracy with a "highly lightweight, quantized model architecture" and about 5,500 detections a month. I could only read this through search snippets; the page returned 403. — [GSMA case study](https://www.gsma.com/solutions-and-impact/technologies/security/scams/gsma_study/real-time-on-device-vishing-detection-anti-deepvoice-protection/)
  - Caveat: a December 2025 incident exposed call details of 36 subscribers to 101 other users through a server cache error. That shows some call data was held on servers, contrary to the on-device claims. — [Korea Times, Dec 2025](https://www.koreatimes.co.kr/business/tech-science/20251210/lg-uplus-call-breach-puts-on-device-ai-security-claims-under-scrutiny)
- **Korean government.** On Feb 12, 2026, the Ministry of Science and ICT promoted all four services. A shared "AI-based Voice Phishing Joint Response Platform" for real-time data sharing is planned for 2026–2027. — [BigGo Finance](https://finance.biggo.com/news/zMwaUJwBe-PiouNmN7YF); [Star News Korea](https://www.starnewskorea.com/en/business-life/2026/02/12/2026021214210282736)
- **Huawei (HarmonyOS 6).**
  - For calls from unknown numbers, the system identifies fraud risk "based on call information" across **7 typical scenarios**, such as fake order-brushing rebates and fake flight-change refunds. There is also family anti-fraud protection. — [Huawei HarmonyOS 6 official page](https://consumer.huawei.com/cn/harmonyos-6/)
  - Media report that AI call anti-fraud identified 7 kinds of scam scripts, with 8.93M scam detections and 5.25M face-swap detections. — [HarmonyOS dev community](https://harmonyosdev.csdn.net/6a22a35a662f9a54cb7a013e.html); [china.com](https://m.tech.china.com/redian/2025/1121/112025_1769012.html)
  - Claims of ">92% recognition" and "millisecond" on-device detection come from a marketing-style article and are unverified. — [Sina](https://k.sina.com.cn/article_7879923925_1d5ae18d506801lwe2.html?from=tech)
- **Xiaomi (HyperOS 2.0).** An "AI Anti-Fraud" toggle under Security claims to detect fraudulent calls and face-swapped video calls. The method is not described. — [Huawei Central](https://www.huaweicentral.com/hyperos-2-0-prioritize-user-security-with-ai-anti-fraud-feature/)
- **Hiya AI Phone.** It continuously analyzes call audio in real time with models trained to detect scam language and other indicators. It also detects AI-generated or AI-modified voices, and alerts with vibration and an on-screen warning. Data is said to stay encrypted on the device. — [Hiya blog](https://blog.hiya.com/ai-deepfakes-pose-a-threat-but-the-hiya-ai-phone-app-fights-back); [Help Net Security](https://www.helpnetsecurity.com/?p=321792). The deepfake-accuracy claims (">99%") are vendor or secondary and unverified. — [Hiya AI Voice](https://www.hiya.com/products/ai-voice)
- **Truecaller "AI Call Scanner"** (May 2024, US, Premium, Android). The user taps a button during the call, and a model decides whether the voice is human or AI-generated within seconds. It judges voice authenticity, not what is said. — [CXO Digital Pulse press release](https://www.cxodigitalpulse.com/introducing-the-worlds-first-ai-call-scanner-by-truecaller-the-fastest-most-accurate-ai-voice-scam-detection-system)
- **Apple (iOS 26).** Call Screening answers unknown callers, asks for their name and reason, and transcribes the reply, but it does not judge scam intent; a human still decides. — [9to5Mac, Jun 2025](https://9to5mac.com/2025/06/13/security-bite-apples-new-ios-26-spam-tools-will-make-scammers-cry/); [Hiya blog](https://blog.hiya.com/what-you-need-to-know-about-apples-ios-26-call-screening)
- **McAfee Scam Detector, Norton Genie, Bitdefender Scamio.** These are chatbots and checkers for pasted text, screenshots or links, not live call analysis. In a Jan 2026 KSL test using a text description of a call, all flagged the scam, but only Norton and McAfee gave clear warnings; Scamio hedged. — [KSL Investigates](https://www.ksl.com/article/news/ksl-investigates/we-tested4popularscamdetection-apps-hereswhatactually-worked/51589869); [Norton Genie](https://us.norton.com/products/genie-scam-detector)
- **Taiwan.** Chunghwa Telecom and Far EasTone use number- and volume-based blocking. Far EasTone uses Azure OpenAI for numbers and messages. Warnings are played on +8869 international calls, introduced July 2023, after which those calls fell about 90%. I found no live conversation analysis. — [GASA](https://gasa.org/knowledge-base/blog/international-fraud-call-alert-service-to-fight-against-cross-border-scam-phone-calls); [Taiwan News](https://www.taiwannews.com.tw/en/news/6152886)
- **Spain and Latin America.** Telefónica is reported to be building real-time detection of deepfake voices; the source is secondary and unverified. Pepephone uses Hiya's engine to rate calls (2022, number reputation). Liberty Latin America (Puerto Rico) uses Hiya Protect network blocking (2023). None of these analyze conversation content. — [iPhoneWorld](https://www.iphoneworld.com.es/la-tecnologia-espanola-y-google-se-alian-con-la-ia-para-frenar-el-fraude-telefonico-y-los-timos-de-voz/); [BusinessWire 2022](https://www.businesswire.com/news/home/20220803005246/es); [BusinessWire 2023](https://www.businesswire.com/news/home/20231114055080/es)

### Inferences
- The Korean stack is the clearest template: on-device conversation and context classification, plus voiceprint matching against known scammers, plus synthetic-voice detection, two warning levels, and models refreshed as new schemes appear. Government-supplied labeled scam audio from police and forensics agencies is a key advantage a small app lacks.
- Huawei uses a closed set of scenario classes (7 scripts). This suggests at least some deployed systems classify into named scam types rather than doing open-ended reasoning, which generalizes less well to unseen schemes.
- The ~90–97% "accuracy" figures cannot be compared across vendors or to a precision/recall target, because no source defines them. KT's numbers imply roughly 3,000 blocks in 46.8M calls, so scam prevalence is around 0.006%. At that prevalence, even a small false-positive rate dominates, which is why every vendor uses gating and soft warnings.

### Gaps
- No vendor published model architecture, parameter count, ASR engine, memory or latency. The GSMA LG U+ page (403) may hold more detail.
- Tencent's anti-fraud products (Tencent Mobile Manager and similar), OPPO/vivo call anti-fraud, and O2 "Daisy" were not researched within the tool budget. Daisy is a scam-baiting decoy, not a detector; this is from memory and was not verified here.
- I found no reliable source for any Mexican or Spanish carrier doing call-content analysis, or for Spanish support in Samsung's or the Korean carriers' features (they appear Korean-only).

## What signals and intents do these systems flag, and how do they generalize to new scam scripts?

### Takeaway
Publicly named signals are consistent across vendors: impersonation of a bank, company or authority; urgency; requests for unusual payment (gift cards, transfers); requests for secrets (PINs, passwords, codes); and escalation toward moving money or moving to another app. Generalization to new scripts is pursued by modeling whole-conversation trajectories with an LLM (Google), by continuous model updates fed by threat intelligence (SKT, KT, Google's bank partners), and by adding voice-identity signals that don't depend on the script (KT and LG U+ voiceprints and deepfake detection).

### Cited Findings
- Google's examples: a caller posing as a bank, requests for gift cards, requests for PINs or passwords. — [TechCrunch](https://techcrunch.com/2024/05/14/google-will-use-gemini-to-detect-scams-during-calls)
- Google's example of payment pressure: gift-card payment for a fake package delivery. Patterns observed with banks: conversations that start harmless and escalate, impersonation of trusted companies through spoofed calls, and pushes to move to other apps. — [Google blog, Mar 2025](https://blog.google/security/new-ai-powered-scam-detection-features/)
- Google Messages (2026): "subtle patterns" in job and pig-butchering scams with gradual manipulation; the enhanced mode explicitly goes "not just keyword matches". — [Google blog, Feb 2026](https://blog.google/security/staying-one-step-ahead-strengthening-androids-lead-in-scam-protection/); [Android Headlines](https://www.androidheadlines.com/2026/10/google-adds-ai-scam-defenses-to-android.html)
- SKT combines "suspicious keywords and conversation patterns" and updates its model as new techniques appear. KT matches "learned voice phishing scenarios" and voiceprints of reported criminals. — [BigGo Finance](https://finance.biggo.com/news/zMwaUJwBe-PiouNmN7YF)
- Huawei: seven named scam scenarios. — [Huawei HarmonyOS 6](https://consumer.huawei.com/cn/harmonyos-6/)
- Research context: TeleAntiFraud-28k, a Mandarin dataset of 28,511 audio-text pairs. It was built from ASR transcripts of real calls, TTS regeneration for privacy, LLM self-instruction, and multi-agent adversarial synthesis, and a fine-tuned Qwen2-Audio-7B was trained on it. The authors note limited coverage of emerging tactics. — [arXiv 2503.24115](https://arxiv.org/abs/2503.24115); [GitHub](https://github.com/JimmyMa99/TeleAntiFraud)

### Inferences
- For unseen schemes, the transferable abstraction is intent and tactic labels rather than scheme names: authority impersonation, urgency or threat, a request for credentials or one-time codes, a request for money or unusual payment, secrecy ("don't tell anyone"), and a push to switch channel or install an app. These hold across scripts. Google's escalation framing argues for accumulating evidence across the call rather than per-sentence matching.
- Synthesizing adversarial scam dialogues with LLMs (as in TeleAntiFraud) is a plausible way for a small team to cover new Spanish schemes without real recordings.

### Gaps
- No vendor discloses its taxonomy of intents or how quickly model updates follow new schemes.

## How do they handle ASR errors, time-to-warning, false-positive control and user warnings?

### Takeaway
Vendors disclose almost nothing about ASR robustness or latency. False positives are controlled through product design rather than published thresholds: opt-in or default gating, skipping contacts, analyzing only unknown or suspected calls, graded warnings, and dismissable alerts that never block the call. Research shows a recall-versus-timeliness trade-off for warnings.

### Cited Findings
- Google gates analysis to calls that could be scams, never contacts, and makes it off by default. Warnings are dismissable alerts with audio and haptics, and the user can disable the feature per call. — [Google blog, Mar 2025](https://blog.google/security/new-ai-powered-scam-detection-features/)
- Samsung and SKT both use two warning levels (Suspicion/Warning, Suspicious/Danger), and the higher level escalates to sound and vibration. — [BigGo Finance](https://finance.biggo.com/news/zMwaUJwBe-PiouNmN7YF); [SamMobile](https://www.sammobile.com/news/samsung-details-voice-phishing-protection-galaxy-phones/)
- Google Messages lets users dismiss, or report and block. Reports share only limited data. — [Google blog, Mar 2025](https://blog.google/security/new-ai-powered-scam-detection-features/)
- An academic study of LLM real-time detection on call transcripts ("It Warned Me Just at the Right Moment", Feb 2025) examines "a trade-off between recall and timeliness" and refines the method to improve precision. The abstract alone is all I could read. — [arXiv 2502.03964](https://arxiv.org/abs/2502.03964)
- Streaming research: StreamFraudNet (arXiv 2609.20223) makes a first prediction after 10 seconds of audio and updates every 2 seconds, with ROC-AUC 0.9953 on a controlled English benchmark. I only saw the search snippet, so this is unverified. — [arXiv 2609.20223](https://arxiv.org/html/2609.20223). A Turkish study found that transcript inputs beat raw audio for scam detection; also snippet only. — [arXiv 2606.24523](https://arxiv.org/pdf/2606.24523)
- Privacy-preserving designs: MASK proposes modular sanitization of transcripts for phone scam detection. — [arXiv 2510.18493](https://arxiv.org/pdf/2510.18493)

### Inferences
Design lessons for a small Android app with offline Spanish whisper.cpp transcripts:
1. Copy the structural gates: analyze only non-contact and unknown numbers, and keep warnings soft, graded and dismissable.
2. Use graded levels, for example "suspicion" and then "warning", and escalate only when signals accumulate across windows. This tolerates individual ASR errors.
3. Separate a cheap always-on lexical or embedding layer from a heavier semantic judge on intent categories. This is what Google's LLM and SKT's keyword-plus-pattern mix imply. On mid-range devices the judge would be a small quantized model, as LG U+ describes; Google's Pixel 6–8 ran small ML models, not an LLM.
4. Score the conversation trajectory (escalation toward payment, codes or channel switch), not single phrases.
5. Accept that the first reliable warning likely comes tens of seconds in, and measure recall against time-to-warning explicitly.
6. Keep audio and transcripts ephemeral, as Google does, to match privacy expectations.

### Gaps
- No product publishes how it copes with ASR word errors, what its warning latency is, how much memory it uses, or its false-positive rate. Those numbers must come from the app's own evaluation.

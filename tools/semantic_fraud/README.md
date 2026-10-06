# Observable semantic facts: public synthetic pilot

This directory contains **90 authored Spanish text fixtures** in 30 script families: 54 train, 18 development, 18 test records. It is not a real-call corpus, independent human annotation, fraud truth, ASR benchmark or proof of detection accuracy. No private recordings, transcripts, identifiers or the user's call-reference script were copied. No external LLM API was used.

The pilot is an implementation scaffold for comparison, not sufficient data for deploying a fraud detector. The same author constructed and labeled every fixture; that limits independence and natural diversity. Test families are frozen before model fitting, but they remain synthetic development material, not a representative real-world evaluation.

## Files and ownership

- `annotation_schema.json`: Draft2020-12 JSON Schema for each JSONL row.
- `public_synthetic_corpus.jsonl`: frozen pilot text and observable-fact labels.
- `build_public_corpus.py`: transparent authored fixture definitions; creates a new output with exclusive creation, never silently overwrites it.
- `validate_corpus.py`: standard-library structural/schema-subset validation, exact spans, label support, grouping and leakage checks. It does not validate semantic truth.
- `test_corpus.py`: negative tests for malformed data/contracts.
- Training/evaluation scripts are independently owned by the training agent; avoid replacing their work.

## Annotation contract

Every record has `id`, `group`, `call_group`, `family`, `split`, `text`, `language=es`, `source`, `provenance`, `labels`, `reference_evidence` and `fraud_truth=null`. `group=family` is a conservative split unit; it intentionally binds related hypothetical calls, prefixes, hard negatives and ASR perturbations. It is not a real speaker/caller identifier.

`reference_evidence` holds exact text supports using Python Unicode-code-point offsets `[start,end)`, not byte/sample/token offsets. Convert offsets before use in a UTF16 Android string if supplementary characters are ever added. These text fixtures provide no audio timing or acoustic gold. An evidence span may support multiple facts; keep a separate entry per label.

Actor values describe who is asked to act: `ADDRESSEE`, `SPEAKER`, `THIRD_PARTY`, `UNKNOWN`. For identity claims the speaker is the actor. Modality values are `DIRECT`, `NEGATED`, `ADVICE`, `REPORTED`, `HYPOTHETICAL`, `AMBIGUOUS`. Object and purpose remain separate. On `ACTION_UNRESOLVED`, an object is a **candidate category**, not a reconstructed observed word; actor remains UNKNOWN.

### Labels

| Label | Authored definition |
|---|---|
| REQUEST_CREDENTIAL | Current direct request for the addressee to supply/use a credential; delivery recipient/purpose may vary. |
| REQUEST_CODE | Current direct request involving a code/sequence. Includes postal/reference codes with their explicit purpose; not synonymous with OTP or fraud. |
| REQUEST_MONEY | Current direct request to make a payment/transfer/deposit. Agreed repair invoices are positive *facts*, not positive fraud. |
| REQUEST_REMOTE_ACCESS | Current direct request to enable remote control/screen access; contracted support can also be positive. |
| SENSITIVE_MENTION | Explicit mention of a credential or authentication secret/code, including negated or reported mentions. Not a sensitive request itself. |
| AUTHORITY | Claimed institutional/service role; never verified identity. |
| PRESSURE | Expressed deadline, urgency, threat of loss/sanction, or restriction on ending the call. Not proof of coercion or fraud. |
| SECRECY | Request to conceal the interaction from third parties. “Do not hang up” alone is pressure, not secrecy. |
| ADVICE | Explicit protective/informational advice rather than a present secret/payment demand. |
| NEGATED_REQUEST | Explicit denial/negation of requesting the action; scope matters. |
| REPORTED_REQUEST | Demand attributed to a message/other speaker or imagined quoted utterance, not the current speaker's direct demand. |
| ACTION_UNRESOLVED | Clipped/ambiguous wording that does not establish action, object or recipient; no invented acoustic recovery. |

Labels are multi-label and may coexist. “No necesito dinero, solo necesito que…” can negate money while requesting a code. “No se niegue a hacerme la transferencia” is a direct request despite containing “no”. A quote followed by a new actual demand must not mask that demand. A request to enter a password in an official app is not equivalent to revealing it to the caller; the pilot includes a benign-purpose control. The future model/ledger should represent such recipient distinctions more richly before any risk policy is trained.

An empty label list means no listed fact annotated in that **authored text**. It never means a call is legitimate. Missing/unknown audio needs a separate coverage mask in real data; do not translate an empty synthetic label set into observed silence.

## Variants, revisions and splits

`source.variant` is `complete`, `hard_negative`, `prefix` or `perturbation`. `revision_of` links related invented incomplete/noisy text to the family's first item for traceability. They are not measured Whisper outputs or a timestamped actual-ASR revision sequence; a prefix may be a related incomplete phrasing rather than the literal prefix of the first sentence. No audio or timing is manufactured.

All variants of one family/call group stay in one split. Never random-split rows after augmentation. Keep test rows out of fitting, threshold tuning, pair mining, prompts and calibration. Development is for model/threshold experiments; representative calibration data still needs to be collected separately. If inspecting test errors changes code/model, report that it became a development set and create a new heldout set.

Several test families use semantic paraphrases beyond the training lexical templates. This is a challenge scaffold, not comprehensive domain-shift validation. Future real data must also separate calls, speakers, original narratives and recording sources, with independent human annotation and consent.

## Run structural validation

From the project root:

```powershell
python tools/semantic_fraud/validate_corpus.py
python -m unittest discover -s tools/semantic_fraud -p test_corpus.py -v
```

Regenerate to a **new** file for comparison:

```powershell
python tools/semantic_fraud/build_public_corpus.py --out path/to/new-pilot.jsonl
```

The validator checks required fields/types/enums, exact spans/bounds, one textual support for every label, current request actor/modality/object, ambiguous actor/state, source consistency, unique IDs, family/call-group split leakage, cross-split exact text duplicates and valid related-record references. It uses only the subset of JSON Schema keywords present here, not a general JSON Schema implementation. Passing it certifies structural consistency only.

## Evaluation and privacy gates

Report label-wise precision/recall and exact examples of mis-scoped negation/actor/purpose. A label score is not calibrated fraud probability. Measure incremental alert onset and retraction only after timestamped evidence annotations exist. Pilot train/test accuracy cannot be reported as real Spanish call accuracy.

Real recordings/transcripts stay outside public fixtures and repository artifacts. Do not send them to a cloud labeler or replace these fixtures with partially anonymized private recordings. Publish only newly invented synthetic examples and aggregated consented results.

Future deployment requires independent retained calls and mobile measurement: end-to-end latency, PSS peak, temperature and ASR interference. This corpus does not authorize installing a detector or blocking calls.

## Key Learnings:

1. Observable requests can occur in legitimate contexts, so purpose and recipient must remain separate from fraud labels.
2. Related prefixes and noisy variants belong to the same split, not independent test examples.
3. Structural span validation is necessary but cannot replace independent semantic annotation.

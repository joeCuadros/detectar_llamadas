"""Offline, bounded SetFit pilot. Synthetic observable facts, NOT fraud probability."""
import os
for key in ('OMP_NUM_THREADS', 'MKL_NUM_THREADS', 'OPENBLAS_NUM_THREADS'):
    os.environ[key] = '1'
os.environ.update(HF_HUB_OFFLINE='1', TRANSFORMERS_OFFLINE='1', HF_HUB_DISABLE_TELEMETRY='1', TOKENIZERS_PARALLELISM='false')
import argparse
import hashlib
import importlib.metadata
import json
from pathlib import Path
import random
import re
import time
import unicodedata

LABELS = ['REQUEST_CREDENTIAL', 'REQUEST_CODE', 'REQUEST_MONEY', 'REQUEST_REMOTE_ACCESS', 'SENSITIVE_MENTION', 'AUTHORITY', 'PRESSURE', 'SECRECY', 'ADVICE', 'NEGATED_REQUEST', 'REPORTED_REQUEST', 'ACTION_UNRESOLVED']
MODALITIES = ['CURRENT_REQUEST', 'ADVICE', 'NEGATED_REQUEST', 'REPORTED_REQUEST', 'ACTION_UNRESOLVED', 'OTHER']

def modality_class(labels):
    """Intent-only contrastive target; original 12-label classifier remains unchanged.

    Requests involving different objects intentionally share CURRENT_REQUEST.
    Priority resolves rows containing more than one modality deterministically.
    This is an experimental objective, not a claim of fraud or actor certainty.
    """
    labels = set(labels)
    if labels.intersection(LABELS[:4]): return 0
    for index, name in enumerate(MODALITIES[1:-1], 1):
        if name in labels: return index
    return len(MODALITIES) - 1

def train_modality_phases(trainer, model, texts, original_targets, modalities):
    # Public SetFit 1.2.0 phase API: integer targets require scalar sampling.
    strategy = model.multi_target_strategy
    try:
        model.multi_target_strategy = None
        trainer.train_embeddings(texts, modalities)
    finally:
        model.multi_target_strategy = strategy
    trainer.train_classifier(texts, original_targets)

def sha(path):
    h = hashlib.sha256()
    with Path(path).open('rb') as f:
        for chunk in iter(lambda: f.read(1048576), b''): h.update(chunk)
    return h.hexdigest()

def fold(text):
    return ' '.join(''.join(c for c in unicodedata.normalize('NFD', text.lower()) if not unicodedata.combining(c)).split())

def load_corpus(path, *, required_splits=('train', 'dev', 'test')):
    required_splits = set(required_splits)
    if required_splits not in ({'train', 'dev'}, {'train', 'dev', 'test'}): raise ValueError('Invalid partition policy')
    path = Path(path)
    if path.stat().st_size > 2 * 1024 * 1024: raise ValueError('Corpus exceeds 2 MiB pilot bound')
    rows = [json.loads(x) for x in path.read_text(encoding='utf-8-sig').splitlines() if x.strip()]
    if not 1 <= len(rows) <= 1000: raise ValueError('Corpus must contain 1..1000 rows')
    ids, groups, texts = set(), {}, {}
    for row in rows:
        if row['id'] in ids: raise ValueError('Duplicate id')
        ids.add(row['id'])
        if row['split'] not in ('train', 'dev', 'test'): raise ValueError('Invalid split')
        if row.get('fraud_truth') is not None or row['provenance']['real_call']: raise ValueError('Only public synthetic facts permitted')
        if not set(row['labels']) <= set(LABELS): raise ValueError('Unknown label')
        for field in ('group', 'family', 'call_group'):
            key = (field, row[field])
            if key in groups and groups[key] != row['split']: raise ValueError('Grouped split leakage: ' + repr(key))
            groups[key] = row['split']
        text = fold(row['text'])
        if text in texts and texts[text] != row['split']: raise ValueError('Identical text leaks across splits')
        texts[text] = row['split']
        spans = row['reference_evidence']
        if {s['label'] for s in spans} != set(row['labels']): raise ValueError('Label without textual evidence')
        for s in spans:
            if row['text'][s['start']:s['end']] != s['text']: raise ValueError('Invalid evidence span')
    if {r['split'] for r in rows} != required_splits: raise ValueError('Exact nonempty required partitions missing')
    return rows

def check_coverage(rows, tokenizer):
    # Fail closed: never silently truncate a request at the end of a clause.
    counts = {r['id']: len(tokenizer(r['text'], truncation=False, add_special_tokens=True)['input_ids']) for r in rows}
    overflow = {k:v for k,v in counts.items() if v > 128}
    if overflow: raise ValueError('128-token coverage exceeded; curate whole-clause windows with evidence before training: ' + json.dumps(overflow))
    return {'policy': 'reject_overflow_no_truncation', 'limit_including_special_tokens': 128, 'max_tokens': max(counts.values()), 'truncated_rows': 0, 'token_counts': counts}

def write_json(path, value):
    Path(path).write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

def verify_receipt(receipt_path):
    receipt = json.loads(Path(receipt_path).read_text(encoding='utf-8-sig'))
    if receipt['repo'] != 'sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2' or not re.fullmatch('[0-9a-f]{40}', receipt['revision']): raise ValueError('Wrong model/revision')
    model_path = Path(receipt['snapshot_path']).resolve()
    if not model_path.is_dir(): raise ValueError('Local model missing')
    for file in receipt['files']:
        p = (model_path / file['name']).resolve()
        if not p.is_relative_to(model_path) or sha(p) != file['sha256']: raise ValueError('Model file hash mismatch')
    if not receipt['files']: raise ValueError('Empty model hash receipt')
    return receipt, model_path

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--corpus', required=True); p.add_argument('--model-receipt', required=True); p.add_argument('--output', required=True)
    p.add_argument('--seed', type=int, default=42); p.add_argument('--steps', type=int, default=16); p.add_argument('--max-seconds', type=int, default=600)
    p.add_argument('--class-weight', choices=('none', 'balanced'), default='none', help='Predeclared train-only imbalance treatment; does not change threshold')
    p.add_argument('--pair-objective', choices=('shared-label', 'modality-v1'), default='shared-label', help='Contrastive objective only; head always learns original 12 observable labels')
    p.add_argument('--development-only', action='store_true', help='Explicit train/dev corpus; no held-out test is fabricated')
    args = p.parse_args()
    if not 1 <= args.steps <= 64 or not 30 <= args.max_seconds <= 900: p.error('Steps 1..64; deadline 30..900 seconds')
    out = Path(args.output).resolve()
    if out.exists() and any(out.iterdir()): raise ValueError('Output must be new/empty (no overwrite)')
    out.mkdir(parents=True, exist_ok=True)
    started = time.monotonic()
    import numpy as np
    import torch
    from datasets import Dataset
    from sentence_transformers import SentenceTransformer
    from sklearn.linear_model import LogisticRegression
    from sklearn.multiclass import OneVsRestClassifier
    from setfit import SetFitModel, Trainer, TrainingArguments
    from transformers import TrainerCallback
    torch.set_num_threads(1); torch.set_num_interop_threads(1)
    random.seed(args.seed); np.random.seed(args.seed); torch.manual_seed(args.seed)
    torch.use_deterministic_algorithms(True)
    receipt, model_path = verify_receipt(args.model_receipt)
    rows = load_corpus(args.corpus, required_splits=('train', 'dev') if args.development_only else ('train', 'dev', 'test'))
    body = SentenceTransformer(str(model_path), device='cpu', local_files_only=True, trust_remote_code=False)
    body.max_seq_length = 128
    coverage = check_coverage(rows, body.tokenizer)
    train = [r for r in rows if r['split'] == 'train']
    y = np.array([[int(label in r['labels']) for label in LABELS] for r in train])
    unsupported = [label for i,label in enumerate(LABELS) if len(set(y[:,i])) != 2]
    if unsupported: raise ValueError('Training labels lack positive/negative support: ' + repr(unsupported))
    class_weight = None if args.class_weight == 'none' else 'balanced'
    frozen_head = OneVsRestClassifier(LogisticRegression(random_state=args.seed, max_iter=1000, class_weight=class_weight))
    frozen_head.fit(body.encode([r['text'] for r in train], batch_size=8, show_progress_bar=False), y)
    # Local-only trusted artifact for matched frozen-control sequence evaluation.
    # Never load a downloaded/untrusted pickle; consumers verify the receipt hash.
    import joblib
    joblib.dump(frozen_head, out/'frozen-head.joblib')
    frozen_scores = {}
    for split in ('dev', 'test'):
        subset = [r for r in rows if r['split'] == split]
        if not subset: continue
        scores = frozen_head.predict_proba(body.encode([r['text'] for r in subset], batch_size=8, show_progress_bar=False))
        frozen_scores.update({r['id']:scores[i].tolist() for i,r in enumerate(subset)})
    write_json(out/'frozen-encoder-scores.json', {'threshold':0.5, 'training_only':True, 'scores':frozen_scores})
    model = SetFitModel(model_body=body, model_head=OneVsRestClassifier(LogisticRegression(random_state=args.seed, max_iter=1000, class_weight=class_weight)), multi_target_strategy='one-vs-rest', labels=LABELS)
    class Deadline(TrainerCallback):
        def on_step_begin(self, args_, state, control, **kwargs):
            if time.monotonic() - started > args.max_seconds: raise TimeoutError('Pilot training deadline exceeded; no completed model receipt')
    training_args = TrainingArguments(output_dir=str(out/'checkpoints'), batch_size=8, num_epochs=1, max_steps=args.steps, num_iterations=5, max_length=128, seed=args.seed, report_to='none', save_strategy='no', eval_strategy='no', show_progress_bar=False)
    trainer = Trainer(model=model, args=training_args, train_dataset=Dataset.from_dict({'text': [r['text'] for r in train], 'label': y.tolist()}), callbacks=[Deadline()])
    modality_targets = [modality_class(r['labels']) for r in train]
    if args.pair_objective == 'modality-v1':
        train_modality_phases(trainer, model, [r['text'] for r in train], y.tolist(), modality_targets)
    else:
        trainer.train()
    model.save_pretrained(str(out/'model'))
    artifact_hashes = {str(f.relative_to(out/'model')):sha(f) for f in sorted((out/'model').rglob('*')) if f.is_file()}
    write_json(out/'train-label-support.json', {'class_weight':args.class_weight, 'threshold':0.5, 'support':{label:{'positive':int(y[:,i].sum()), 'negative':int(len(y)-y[:,i].sum())} for i,label in enumerate(LABELS)}, 'selected_using':'train support only; previous exposed test is exploratory, new held-out human-reviewed test required'})
    write_json(out/'pair-objective.json', {'name':args.pair_objective, 'modality_v1_priority':MODALITIES, 'class_counts':{name:modality_targets.count(i) for i,name in enumerate(MODALITIES)}, 'classifier_labels':LABELS, 'positive_semantics':'same scalar modality, regardless of object' if args.pair_objective=='modality-v1' else 'any shared observable label', 'limitations':['mixed clauses collapse to highest-priority modality', 'object discrimination left to original multilabel head', 'development iteration; no newly independent test']})
    write_json(out/'training-receipt.json', {'schema_version':1, 'method':'SetFit contrastive body + one-vs-rest logistic head', 'score_semantics':'uncalibrated observable-fact classifier score; NOT fraud probability', 'model_source':receipt, 'corpus_sha256':sha(args.corpus), 'seed':args.seed, 'steps_requested':args.steps, 'class_weight':args.class_weight, 'pair_objective':args.pair_objective, 'pair_objective_sha256':sha(out/'pair-objective.json'), 'train_positive_support':{label:int(y[:,i].sum()) for i,label in enumerate(LABELS)}, 'steps_completed':trainer.st_trainer.state.global_step, 'frozen_scores_sha256':sha(out/'frozen-encoder-scores.json'), 'cpu_threads':1, 'elapsed_seconds':time.monotonic()-started, 'coverage':coverage, 'labels':LABELS, 'split_counts':{s:sum(r['split']==s for r in rows) for s in ('train','dev','test')}, 'training_ids':[r['id'] for r in train], 'artifact_sha256':artifact_hashes, 'versions':{x:importlib.metadata.version(x) for x in ('setfit','sentence-transformers','transformers','torch','scikit-learn','datasets')}, 'limitations':['synthetic unreviewed pilot; no real-world fraud accuracy', 'no threshold calibration; fixed 0.5', 'grouped small sample does not establish robustness']})
    training_receipt_path = out/'training-receipt.json'
    completed_receipt = json.loads(training_receipt_path.read_text(encoding='utf-8'))
    completed_receipt['frozen_head_sha256'] = sha(out/'frozen-head.joblib')
    completed_receipt['evaluation_partition_policy'] = 'development_only_no_heldout_test' if args.development_only else 'train_dev_test'
    write_json(training_receipt_path, completed_receipt)
    print(json.dumps({'completed':True, 'elapsed_seconds':time.monotonic()-started, 'output':str(out)}))

if __name__ == '__main__': main()

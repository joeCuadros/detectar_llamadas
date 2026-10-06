"""Bounded local TF-IDF control. Window hypotheses, NOT fraud or scoped facts.

Train/dev only on already-exposed authored v2 data. Word + character features do
not rewrite the input or recover inaudible words. JSON export is an experiment,
not an Android runtime or deployment approval.
"""
import argparse
import hashlib
import importlib.metadata
import json
from pathlib import Path
import time

from train_pilot import LABELS, MODALITIES, load_corpus, modality_class, sha
from evaluate_pilot import lexical, metrics


def validate_text(text):
    if type(text) is not str or not text.strip() or len(text) > 4096:
        raise ValueError('bounded nonempty text required; no truncation')
    return text


def vectorizer():
    from sklearn.feature_extraction.text import TfidfVectorizer
    from sklearn.pipeline import FeatureUnion
    return FeatureUnion([
        ('word', TfidfVectorizer(ngram_range=(1, 2), max_features=5000, strip_accents=None)),
        ('char', TfidfVectorizer(analyzer='char_wb', ngram_range=(3, 5), max_features=5000, strip_accents=None)),
    ])


def train(rows):
    import numpy as np
    from sklearn.linear_model import LogisticRegression
    from sklearn.multiclass import OneVsRestClassifier
    train_rows = [r for r in rows if r['split'] == 'train']
    if not train_rows or any(r['split'] not in ('train', 'dev') for r in rows):
        raise ValueError('explicit train/dev only required')
    texts = [validate_text(r['text']) for r in train_rows]
    y = np.array([[int(label in r['labels']) for label in LABELS] for r in train_rows])
    modalities = np.array([modality_class(r['labels']) for r in train_rows])
    if any(len(set(y[:, col])) != 2 for col in range(len(LABELS))):
        raise ValueError('every label needs positive and negative training support')
    if set(modalities) != set(range(len(MODALITIES))):
        raise ValueError('all six modalities need training support')
    features = vectorizer(); x = features.fit_transform(texts)
    def head():
        return OneVsRestClassifier(LogisticRegression(C=1.0, class_weight='balanced',
                random_state=42, max_iter=1000, solver='liblinear'))
    labels = head().fit(x, y)
    modality = head().fit(x, modalities)
    return features, labels, modality


def export_model(features, labels, modality, corpus_sha):
    def head(value):
        return {'classes': value.classes_.tolist(),
                'coefficients': [e.coef_[0].tolist() for e in value.estimators_],
                'intercepts': [float(e.intercept_[0]) for e in value.estimators_]}
    blocks = []
    for name, value in features.transformer_list:
        blocks.append({'name': name, 'analyzer': value.analyzer,
                       'ngram_range': list(value.ngram_range),
                       'lowercase': True, 'strip_accents': None,
                       'token_pattern': value.token_pattern,
                       'norm': value.norm, 'sublinear_tf': value.sublinear_tf,
                       'vocabulary': {key:int(index) for key,index in value.vocabulary_.items()}, 'idf': value.idf_.tolist()})
    return {'schema': 'tfidf_observable_control_v1', 'corpus_sha256': corpus_sha,
            'labels': LABELS, 'modalities': MODALITIES, 'feature_blocks': blocks,
            'label_head': head(labels), 'modality_head': head(modality),
            'label_decoding': 'independent_sigmoid_threshold_0.5_uncalibrated',
            'modality_decoding': 'ovr_sigmoid_normalized_argmax_uncalibrated',
            'capabilities': {'fraud_probability': False, 'semantic_spans': False,
                             'actor_recipient_purpose': False, 'automatic_alert': False,
                             'Android_tokenizer_parity': False},
            'unicode_preprocessing': 'sklearn_python_unicode_lowercase_no_accent_folding_no_text_repair'}


def exported_scores(x, exported):
    """Parity check of numerical head ONLY; not portable tokenizer validation."""
    import numpy as np
    def score(head, normalize):
        logits = x @ np.asarray(head['coefficients']).T + np.asarray(head['intercepts'])
        # Stable sigmoid for finite logits without overflow warnings.
        probs = np.exp(-np.logaddexp(0, -logits))
        if normalize: probs = probs / probs.sum(axis=1, keepdims=True)
        if not np.isfinite(probs).all(): raise ValueError('nonfinite exported scores')
        return probs
    return score(exported['label_head'], False), score(exported['modality_head'], True)


def main():
    import numpy as np
    from sklearn.metrics import classification_report
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--corpus', required=True)
    p.add_argument('--output-dir', required=True)
    p.add_argument('--cross-corpus')
    p.add_argument('--challenge')
    args = p.parse_args()
    output = Path(args.output_dir)
    if output.exists(): p.error('fresh output directory required')
    rows = load_corpus(args.corpus, required_splits=('train', 'dev'))
    # Predeclared v2 scaffold only; do not silently change training partitions.
    counts = {split: sum(r['split'] == split for r in rows) for split in ('train', 'dev')}
    if counts != {'train': 384, 'dev': 128}: raise ValueError('expected grouped v2 384/128 scaffold')
    begin = time.perf_counter(); features, labels, modality = train(rows)
    training_seconds = time.perf_counter() - begin
    exported = export_model(features, labels, modality, sha(args.corpus))
    results = {}
    def evaluate(name, subset):
        truth = np.array([[int(label in r['labels']) for label in LABELS] for r in subset])
        modal_truth = np.array([modality_class(r['labels']) for r in subset])
        started = time.perf_counter()
        x = features.transform([validate_text(r['text']) for r in subset])
        label_scores, modal_scores = labels.predict_proba(x), modality.predict_proba(x)
        elapsed = time.perf_counter() - started
        a, b = exported_scores(x, exported)
        if not np.allclose(a, label_scores, atol=1e-12) or not np.allclose(b, modal_scores, atol=1e-12):
            raise ValueError('JSON numerical export parity failed')
        results[name] = {'scope': 'already_exposed_synthetic_development_not_heldout',
            'model': metrics(subset, truth, (label_scores >= .5).astype(int)),
            'lexical_control_not_android': metrics(subset, truth, np.asarray([lexical(r['text']) for r in subset])),
            'modality_report': classification_report(modal_truth, modal_scores.argmax(axis=1),
                                    labels=list(range(6)), target_names=MODALITIES, output_dict=True, zero_division=0),
            'feature_and_prediction_batch_seconds': elapsed,
            'head_export_max_absolute_error': float(max(np.abs(a-label_scores).max(), np.abs(b-modal_scores).max())),
            'rows': [{'id': r['id'], 'scores': {label:float(label_scores[i,j]) for j,label in enumerate(LABELS)},
                      'modality_scores': {label:float(modal_scores[i,j]) for j,label in enumerate(MODALITIES)}} for i,r in enumerate(subset)]}
    evaluate('v2_dev', [r for r in rows if r['split'] == 'dev'])
    if args.cross_corpus:
        other = load_corpus(args.cross_corpus)
        evaluate('cross_v1_exposed_dev', [r for r in other if r['split'] == 'dev'])
    if args.challenge:
        challenge_sha = sha(args.challenge)
        if challenge_sha != 'eeddf581646e81b2e1d7a8288ba5c0dc674d10434c47e35b03c9c2db715e5046':
            raise ValueError('predeclared frozen challenge hash mismatch')
        challenges = [json.loads(line) for line in Path(args.challenge).read_text(encoding='utf-8-sig').splitlines() if line.strip()]
        text_matrix = features.transform([validate_text(row['text']) for row in challenges])
        cs, ms = labels.predict_proba(text_matrix), modality.predict_proba(text_matrix)
        # Predeclared narrow proxy; no pressure/role/purpose features magically added.
        proxy = (cs[:,:4] >= .5).any(axis=1) & (ms.argmax(axis=1) == 0)
        expected = np.array([row['expected_behavior_concern'] for row in challenges])
        results['frozen_behavior_challenge'] = {
            'sha256': challenge_sha, 'scope': 'normative_synthetic_unreviewed_development_not_fraud_truth',
            'mapping': 'argmax_current_request_and_any_four_sensitive_request_labels_at_fixed_0.5_narrow_proxy_not_complete_behavior_classifier',
            'confusion': {'tp':int((proxy & expected).sum()), 'fp':int((proxy & ~expected).sum()), 'fn':int((~proxy & expected).sum()), 'tn':int((~proxy & ~expected).sum())},
            'unsupported_targets': ['actor_recipient_binding', 'coercion_with_unknown_object', 'avoiding_verification_without_sensitive_request', 'clause_level_hypothetical_scope'],
            'rows': [{'id':row['id'], 'expected_behavior_concern':bool(expected[i]),
                      'expected_modality':row['modality'], 'predicted_modality':MODALITIES[int(ms[i].argmax())],
                      'narrow_mapped_candidate':bool(proxy[i]),
                      'scores':{label:float(cs[i,j]) for j,label in enumerate(LABELS)},
                      'modality_scores':{label:float(ms[i,j]) for j,label in enumerate(MODALITIES)}} for i,row in enumerate(challenges)]}
    output.mkdir()
    for name, value in [('model.json', exported), ('evaluation.json', results)]:
        with (output/name).open('x', encoding='utf-8') as f: json.dump(value,f,ensure_ascii=False,indent=2)
    receipt = {'source_sha256': sha(__file__), 'corpus_sha256': sha(args.corpus),
               'cross_corpus_sha256': sha(args.cross_corpus) if args.cross_corpus else None,
               'packages': {name:importlib.metadata.version(name) for name in ('numpy','scikit-learn','scipy')},
               'counts': counts, 'challenge_sha256': sha(args.challenge) if args.challenge else None, 'training_seconds': training_seconds,
               'features': len(features.get_feature_names_out()),
               'model_sha256': sha(output/'model.json'), 'model_bytes': (output/'model.json').stat().st_size,
               'scope': 'development_control_no_winner_no_fraud_accuracy_no_mobile_measurement'}
    with (output/'receipt.json').open('x', encoding='utf-8') as f:json.dump(receipt,f,indent=2)
    print(json.dumps(receipt,indent=2))

if __name__ == '__main__':main()


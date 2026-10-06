"""Offline GLiNER2.5 learned span probe; NOT an alert or semantic adjudicator.

Quality mode requires a hash-bound human semantic review receipt. Returned spans
are uncalibrated extraction candidates, not confirmed participants or purposes.
All annotation text/results must remain local. No cloud API is imported.
"""
import argparse
from contextlib import ExitStack
from copy import deepcopy
import hashlib
import importlib.metadata
import json
import math
import os
from pathlib import Path
import time
from unittest.mock import patch

MODEL_REPO = 'fastino/gliner2.5-multi-v1'
MODEL_REVISION = '2ca71aafb3446d9014e1c55c7ff51c9bc7209c47'
REPO_REVISION = '55656fbfa01d3d4a77485e1a1eeeaf682990ccdf'
FIELDS = {
    'speaker': 'Persona o identidad que habla o solicita, solo si está expresada en el texto',
    'actor': 'Persona expresada que ejecutaría la acción solicitada o relatada, no confundir con quien habla ni inferir roles ausentes',
    'action': 'Acción que se solicita, aconseja, niega o relata, con su verbo y negación',
    'object': 'Objeto concreto de la acción: dinero, credencial, información o dispositivo',
    'recipient': 'Destinatario expresado que recibe dinero, información o acceso',
    'purpose': 'Finalidad declarada literalmente para esa acción, no inferir intención verdadera',
    'modality': 'Palabras que indican petición actual, consejo, negación, relato, hipótesis o incertidumbre',
    'tactics': 'Palabras explícitas de urgencia, amenaza, recompensa, autoridad, secreto o aislamiento',
}
SCHEMA = {'interaction': [f'{name}::str::{description}' for name, description in FIELDS.items()]}


def file_sha(path):
    with Path(path).open('rb') as handle:
        return hashlib.file_digest(handle, 'sha256').hexdigest()


def validate_review_gate(rows, corpus_path, receipt):
    if receipt.get('corpus_sha256') != file_sha(corpus_path):
        raise ValueError('human review corpus hash mismatch')
    approvals = receipt.get('items')
    if type(approvals) is not list or len(approvals) != len(rows):
        raise ValueError('every reference item requires approval')
    ids = {row['id']: row['review_hash'] for row in rows}
    if len(ids) != len(rows): raise ValueError('duplicate reference ids')
    seen = set()
    for item in approvals:
        if type(item) is not dict or item.get('id') not in ids or item['id'] in seen:
            raise ValueError('unknown/duplicate approval')
        seen.add(item['id'])
        if item.get('review_hash') != ids[item['id']] or item.get('decision') != 'APPROVED' or item.get('review_scope') != 'semantic_fields_only':
            raise ValueError('missing semantic human approval')
    responses = receipt.get('human_response_ids')
    if type(responses) is not list or not responses or any(type(value) is not str or not value.strip() or len(value) > 256 for value in responses) or len(set(responses)) != len(responses):
        raise ValueError('actual human response reference required')


def validate_candidates(text, result):
    """Validate every span literally. Missing fields remain UNKNOWN, no guessing."""
    # Official boundary engine omits record keys when decoded instances are empty.
    # Empty output is absence of candidates, never evidence of safety/legitimacy.
    if type(result) is dict and not result:
        return [{field: {'status': 'UNKNOWN', 'candidates': []} for field in FIELDS}]
    if type(result) is not dict or set(result) != {'interaction'} or type(result['interaction']) is not list:
        raise ValueError('unexpected extraction result schema')
    records = []
    for record in result['interaction']:
        if type(record) is not dict or set(record) - set(FIELDS):
            raise ValueError('unknown extraction field')
        normalized = {}
        for field in FIELDS:
            item = record.get(field)
            if item in (None, [], ''):
                normalized[field] = {'status': 'UNKNOWN', 'candidates': []}
                continue
            items = item if type(item) is list else [item]
            candidates = []
            for span in items:
                if type(span) is not dict or set(span) != {'text', 'start', 'end', 'confidence'}:
                    raise ValueError('literal span and score required')
                start, end, score = span['start'], span['end'], span['confidence']
                if type(start) is not int or type(end) is not int or not 0 <= start < end <= len(text):
                    raise ValueError('invalid character span')
                if type(span['text']) is not str or text[start:end] != span['text'] or not span['text'].strip():
                    raise ValueError('span is not literal support')
                if type(score) not in (int, float) or not 0 <= score <= 1 or not math.isfinite(score):
                    raise ValueError('finite uncalibrated score required')
                candidates.append(deepcopy(span))
            normalized[field] = {'status': 'UNCONFIRMED_MODEL_CANDIDATE', 'candidates': candidates}
        records.append(normalized)
    return records


def verify_model_receipt(receipt):
    if receipt.get('repo') != MODEL_REPO or receipt.get('revision') != MODEL_REVISION:
        raise ValueError('wrong pinned public model')
    root = Path(receipt['snapshot_path']).resolve()
    if not root.is_dir() or not receipt.get('files'): raise ValueError('missing local model')
    for item in receipt['files']:
        path = (root / item['name']).resolve()
        if not path.is_relative_to(root) or file_sha(path) != item['sha256']:
            raise ValueError('local model hash mismatch')
    config = json.loads((root / 'encoder_config/config.json').read_text())
    if config.get('model_type') != 'deberta-v2' or config.get('auto_map'):
        raise ValueError('only built-in local DebertaV2 permitted')
    return root


def load_local_model(root):
    os.environ.update(HF_HUB_OFFLINE='1', TRANSFORMERS_OFFLINE='1', HF_HUB_DISABLE_TELEMETRY='1', TOKENIZERS_PARALLELISM='false')
    import torch
    from gliner2 import AutoExtractor
    from transformers import AutoConfig, AutoModel, AutoTokenizer
    torch.set_num_threads(1)
    # Upstream2.0.0 hardcodes True and rejects the public trust_remote_code arg.
    # Force built-in config only at HF boundary without modifying installed code.
    with ExitStack() as stack:
        for cls, method in [(AutoConfig, 'from_pretrained'), (AutoModel, 'from_pretrained'),
                            (AutoModel, 'from_config'), (AutoTokenizer, 'from_pretrained')]:
            original = getattr(cls, method)
            def safe(*args, _original=original, _method=method, **kwargs):
                kwargs['trust_remote_code'] = False
                if _method != 'from_config': kwargs['local_files_only'] = True
                return _original(*args, **kwargs)
            stack.enter_context(patch.object(cls, method, side_effect=safe))
        model = AutoExtractor.from_pretrained(str(root), local_files_only=True, map_location='cpu', use_flashdeberta=False)
        model.strict_extraction = True
        return model


def schema_for_anchor(anchor):
    if anchor not in ('speaker', 'action'): raise ValueError('unsupported record anchor')
    order = [anchor] + [field for field in FIELDS if field != anchor]
    return {'interaction': [f'{field}::str::{FIELDS[field]}' for field in order]}


def extract_one(model, text, anchor='speaker'):
    if type(text) is not str or not text.strip() or len(text) > 4096:
        raise ValueError('bounded nonempty local text required')
    # Exact schema-aware encoding without truncation BEFORE forward execution.
    probe_schema = schema_for_anchor(anchor)
    schema = model._json_schema(probe_schema)
    dictionaries, _ = model._build_schema_dicts_and_metadata([schema])
    encoded = model.processor._transform_record({'text': text, 'schema': deepcopy(dictionaries[0])}, max_len=None)
    count = len(encoded.input_ids)
    # Conservative probe ceiling, not a claim about mobile speed or max length.
    if count > 512: raise ValueError('schema plus text token overflow; no truncation permitted')
    started = time.perf_counter()
    raw = model.extract_json(text, probe_schema, threshold=.5, include_spans=True, include_confidence=True, max_len=None)
    return {'encoded_tokens': count, 'cpu_seconds': time.perf_counter() - started,
            'extraction_status': 'NO_CANDIDATE_NOT_NEGATIVE_EVIDENCE' if raw == {} or raw == {'interaction': []} else 'UNCONFIRMED_CANDIDATES',
            'records': validate_candidates(text, raw)}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--model-receipt', required=True)
    parser.add_argument('--output', required=True)
    parser.add_argument('--references')
    parser.add_argument('--review-receipt')
    parser.add_argument('--sanity', action='store_true')
    parser.add_argument('--anchor', choices=('speaker', 'action'), default='speaker')
    args = parser.parse_args()
    output = Path(args.output)
    if output.exists(): parser.error('output already exists; choose a new local report path')
    if args.sanity:
        if args.references or args.review_receipt: parser.error('sanity cannot read reference corpus')
        rows = [{'id': 'public-package-health-only', 'event': {'text': 'Ana compra fruta para preparar una ensalada.'}}]
    else:
        if not args.references or not args.review_receipt: parser.error('quality requires references and human review receipt')
        rows = [json.loads(line) for line in Path(args.references).read_text(encoding='utf-8-sig').splitlines() if line.strip()]
        validate_review_gate(rows, args.references, json.loads(Path(args.review_receipt).read_text(encoding='utf-8-sig')))
    receipt = json.loads(Path(args.model_receipt).read_text(encoding='utf-8-sig'))
    root = verify_model_receipt(receipt)
    model = load_local_model(root)
    results = [{'id': row['id'], 'probe': extract_one(model, row['event']['text'], args.anchor)} for row in rows]
    report = {'mode': 'package_health_not_quality' if args.sanity else 'human_reviewed_development_probe_not_heldout',
              'repo': MODEL_REPO, 'revision': MODEL_REVISION, 'upstream_repo_revision': REPO_REVISION,
              'schema': schema_for_anchor(args.anchor),
              'schema_sha256': hashlib.sha256(json.dumps(schema_for_anchor(args.anchor), ensure_ascii=False, sort_keys=True).encode('utf-8')).hexdigest(),
              'anchor': args.anchor,
              'schema_field_order': [args.anchor] + [field for field in FIELDS if field != args.anchor],
              'schema_mode': 'upstream_natural_record_first_field_anchor_str_required_one',
              'packages': {key: importlib.metadata.version(key) for key in ('gliner2', 'torch', 'transformers', 'huggingface-hub', 'peft')},
              'scores': 'uncalibrated_extraction_not_fraud_probability', 'scopefacts_generated': False,
              'speaker_role_resolution': False, 'semantic_binding_confirmed': False,
              'mobile_runtime_validated': False, 'results': results}
    with output.open('x', encoding='utf-8') as handle:
        handle.write(json.dumps(report, ensure_ascii=False, indent=2) + '\n')


if __name__ == '__main__': main()





"""Positive-only authored span projection and conservative alias audit; NO training.

Model inputs contain originals only. Missing attributes are masked, not negative gold.
This file imports no ML libraries, tokenizers, corpus generators or private data.
"""
import argparse
import ast
import collections
import hashlib
import json
from pathlib import Path

from validate_corpus import validate

ROOT = Path(__file__).resolve().parent
WORKSPACE = ROOT.parent.parent
PINS = {
    'public_synthetic_corpus.jsonl': '1ccbd23e993ee2ee7c68911aa6fac2673417026a530a96a70742a841afa4afd5',
    'public_synthetic_corpus_v2.jsonl': '49af804d51fa483a4b0e33ef153949f57027ddbebaeaa18eadbe6ef02a365191',
    'annotation_schema.json': '4de31352328aee3bb61fe8ba43ce24f2dd6c2dcf80be360300d8710ce12046a7',
    'build_expanded_corpus.py': 'ff98088d1503363a416696e6ae7b5d9c78e7453eef29781d3edb8270fdd6d23b',
    'build_public_corpus.py': '57b6272ab0d4f11d725693354061c010d4d7a83ec6c0beb0948efba8f631ec3d',
}
CORPORA = tuple(PINS)[:2]
MODALITIES = ('DIRECT', 'NEGATED', 'ADVICE', 'REPORTED', 'HYPOTHETICAL', 'AMBIGUOUS')
ABSENT = ('requester', 'recipient', 'beneficiary', 'action_specific', 'purpose', 'concern', 'robocall')


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def canonical_hash(value):
    return sha(json.dumps(value, sort_keys=True, ensure_ascii=False, separators=(',', ':')).encode('utf-8'))


def cp_to_utf16(text, position):
    if type(position) is not int or not 0 <= position <= len(text):
        raise ValueError('Exact valid code-point boundary required')
    try:
        return len(text[:position].encode('utf-16-le')) // 2
    except UnicodeEncodeError as error:
        raise ValueError('Unpaired surrogate is not a valid original Unicode string') from error


def project(row, corpus):
    """Preserve all overlaps/conflicts; never single-modality priority-collapse."""
    text = row['text']
    cp_to_utf16(text, len(text))
    spans = []
    for evidence in row['reference_evidence']:
        start, end = evidence['start'], evidence['end']
        if (type(start) is not int or type(end) is not int or not 0 <= start < end <= len(text)
                or text[start:end] != evidence['text'] or evidence['modality'] not in MODALITIES):
            raise ValueError('Nonliteral or invalid original span/modality')
        spans.append({'start_cp': start, 'end_cp': end,
                      'start_utf16': cp_to_utf16(text, start), 'end_utf16': cp_to_utf16(text, end),
                      'quote': evidence['text'], 'label': evidence['label'],
                      'modality': evidence['modality'], 'actor': evidence['actor'],
                      'object': evidence['object'],
                      'supervision_mask': {'label': True, 'modality': True, 'actor': True, 'object': True,
                                           **{field: False for field in ABSENT}}})
    conflicts = []
    by_boundary = collections.defaultdict(list)
    for index, span in enumerate(spans):
        by_boundary[(span['start_cp'], span['end_cp'], span['label'])].append(index)
    for indices in by_boundary.values():
        for field in ('modality', 'actor', 'object'):
            if len({spans[i][field] for i in indices}) > 1:
                conflicts.append({'span_indices': indices, 'field': field})
                for index in indices:
                    spans[index]['supervision_mask'][field] = False
    return {'input': {'fragments': [text]},
            'targets': {'positive_spans': spans, 'background_supervision': 'NONE_POSITIVE_SPANS_ONLY',
                        'absent_attribute_masks': {field: False for field in ABSENT}},
            'metadata': {'key': corpus + ':' + row['id'], 'corpus': corpus,
                         'source_id': row['id'], 'family': row['family'], 'call_group': row['call_group'],
                         'source_split': row['split'], 'revision_of': row['source']['revision_of'],
                         'variant': row['source']['variant'], 'original_text_sha256': sha(text.encode('utf-8')),
                         'review_status': row['provenance']['review_status'],
                         'scope': 'SYNTHETIC_EXPOSED_DEVELOPMENT_NOT_FRAUD_TRUTH',
                         'conflicts': conflicts}}


def _read_pinned(source_root):
    blobs = {}
    for name, expected in PINS.items():
        raw = (Path(source_root) / name).read_bytes()
        if sha(raw) != expected:
            raise ValueError('Pinned file changed: ' + name)
        blobs[name] = raw
    return blobs


def known_templates(blobs):
    """AST read only, not import/run generators or lexical similarity inference.

    V2 style buckets are declared in STYLES; all buckets also use common fixed
    variant f-string scaffolding in build_rows. Conservative structural-template
    isolation therefore joins all V2 buckets, including TRAIN and DEV.
    """
    tree = ast.parse(blobs['build_expanded_corpus.py'].decode('utf-8'))
    assignments = {node.targets[0].id: node.value for node in tree.body
                   if isinstance(node, ast.Assign) and len(node.targets) == 1
                   and isinstance(node.targets[0], ast.Name)}
    styles = ast.literal_eval(assignments['STYLES'])
    objects = ast.literal_eval(assignments['OBJECTS'])
    function = next(n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name == 'build_rows')
    scaffold = [ast.dump(n, include_attributes=False) for n in ast.walk(function) if isinstance(n, ast.JoinedStr)]
    if len(styles) != 16 or len(objects) != 4 or not scaffold:
        raise ValueError('Known generator template structure changed')
    return {'style_families': {style[0]: ['v2_' + style[0] + '_' + obj for obj in objects] for style in styles},
            'shared_scaffold_sha256': canonical_hash(scaffold),
            'source_sha256': PINS['build_expanded_corpus.py'],
            'proof_scope': 'KNOWN_COMMON_GENERATOR_VARIANT_SCAFFOLD_NOT_INTENT_EQUIVALENCE'}


def audit_aliases(records, template_proof=None):
    """Never move a source TEST row into fit. Cross-partition groups quarantine."""
    keys = [r['metadata']['key'] for r in records]
    if len(set(keys)) != len(keys):
        raise ValueError('Unique corpus-qualified row keys required')
    by_key = {r['metadata']['key']: r for r in records}
    parent = {key: key for key in keys}
    edges = []

    def find(key):
        while parent[key] != key:
            parent[key] = parent[parent[key]]
            key = parent[key]
        return key

    def join(first, second, reason):
        a, b = find(first), find(second)
        if a != b:
            parent[b] = a
        edges.append({'first': first, 'second': second, 'reason': reason})

    groups = collections.defaultdict(list)
    duplicates = collections.defaultdict(list)
    for key, record in by_key.items():
        meta = record['metadata']
        for field in ('family', 'call_group'):
            groups[(meta['corpus'], field, meta[field])].append(key)
        duplicates[record['input']['fragments'][0]].append(key)
        revision = meta['revision_of']
        if revision is not None:
            other = meta['corpus'] + ':' + revision
            if other not in by_key or other == key:
                raise ValueError('Missing/self revision parent')
            join(key, other, 'DECLARED_REVISION_OR_PREFIX_PARENT')
    for members in groups.values():
        for key in members[1:]:
            join(members[0], key, 'DECLARED_INDIVISIBLE_FAMILY_OR_CALL_GROUP')
    for members in duplicates.values():
        for key in members[1:]:
            join(members[0], key, 'EXACT_ORIGINAL_DUPLICATE')
    if template_proof is not None:
        v2 = [key for key in keys if by_key[key]['metadata']['corpus'] == CORPORA[1]]
        allowed = {family for values in template_proof['style_families'].values() for family in values}
        if {by_key[key]['metadata']['family'] for key in v2} != allowed:
            raise ValueError('Exact generator family coverage mismatch')
        for members in template_proof['style_families'].values():
            bucket = [key for key in v2 if by_key[key]['metadata']['family'] in members]
            for key in bucket[1:]:
                join(bucket[0], key, 'PROVEN_GENERATOR_STYLE_BUCKET')
        for key in v2[1:]:
            join(v2[0], key, 'PROVEN_COMMON_GENERATOR_VARIANT_SCAFFOLD')
    components = collections.defaultdict(list)
    for key in keys:
        components[find(key)].append(key)
    decisions = {}
    component_receipts = []
    for members in components.values():
        splits = {by_key[k]['metadata']['source_split'] for k in members}
        cross = len(splits) > 1
        component_id = canonical_hash(sorted(members))
        component_receipts.append({'id': component_id, 'members': sorted(members),
                                   'source_splits': sorted(splits), 'cross_partition': cross})
        for key in members:
            source_split = by_key[key]['metadata']['source_split']
            if cross:
                disposition, reason = 'QUARANTINED', 'CROSS_PARTITION_PROVEN_ALIAS_GROUP'
            elif source_split == 'test':
                disposition, reason = 'EXCLUDED_TEST', 'ORIGINAL_TEST_NEVER_FIT'
            else:
                disposition, reason = 'ELIGIBLE_' + source_split.upper(), 'ORIGINAL_SPLIT_RETAINED'
            decisions[key] = {'disposition': disposition, 'reason': reason, 'alias_group': component_id}
    return {'decisions': decisions, 'components': sorted(component_receipts, key=lambda c: c['id']),
            'edges': edges, 'template_proof': template_proof,
            'unverified_alias_scope': 'UNKNOWN_NONEXACT_CROSS_CORPUS_SEMANTIC_OR_PARAPHRASE_RELATIONS',
            'template_heldout_claim': False}


def make_plan(source_root=ROOT):
    blobs = _read_pinned(source_root)
    records = []
    for filename in CORPORA:
        rows = [json.loads(line) for line in blobs[filename].decode('utf-8').splitlines()]
        validate(rows, schema_path=Path(source_root) / 'annotation_schema.json',
                 required_splits=('train', 'dev', 'test') if filename == CORPORA[0] else ('train', 'dev'))
        records.extend(project(row, filename) for row in rows)
    audit = audit_aliases(records, known_templates(blobs))
    for record in records:
        record['metadata']['audit_decision'] = audit['decisions'][record['metadata']['key']]
    splits = collections.Counter(r['metadata']['source_split'] for r in records)
    if dict(splits) != {'train': 438, 'dev': 146, 'test': 18}:
        raise ValueError('Frozen source split inventory changed')
    disposition = collections.Counter(d['disposition'] for d in audit['decisions'].values())
    span_counts = collections.Counter()
    for record in records:
        span_counts[record['metadata']['audit_decision']['disposition']] += len(record['targets']['positive_spans'])
    plan = {'version': 1, 'scope': 'SYNTHETIC_POSITIVE_SPAN_DATA_PREPARATION_ONLY', 'pins': PINS,
            'modalities': MODALITIES, 'missing_supervision_masks': {f: False for f in ABSENT},
            'original_split_counts': dict(splits), 'audited_counts': dict(disposition),
            'positive_spans_by_disposition': dict(span_counts),
            'unknown_nonexact_cross_corpus_alias_record_count': len(records),
            'record_count': len(records), 'positive_span_count': sum(len(r['targets']['positive_spans']) for r in records),
            'background_assumption': 'NONE_NO_NEGATIVE_TOKENS_OR_ABSENT_FACT_GOLD_PROJECTED',
            'no_model_tokenizer_or_training': True, 'human_review_claim': False,
            'alias_audit': audit, 'records': records}
    plan['plan_sha256'] = canonical_hash(plan)
    return plan


def write_private_exclusive(plan, output):
    target = Path(output).resolve()
    root = (WORKSPACE / 'firmware' / 'build').resolve()
    if target == root or not target.is_relative_to(root):
        raise ValueError('Explicit private output under firmware/build required')
    target.parent.mkdir(parents=True, exist_ok=True)
    with target.open('x', encoding='utf-8') as stream:
        json.dump(plan, stream, ensure_ascii=False, indent=2)
        stream.write('\n')
    return target


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    plan = make_plan()
    write_private_exclusive(plan, args.output)
    print(json.dumps({'plan_sha256': plan['plan_sha256'], 'original_split_counts': plan['original_split_counts'],
                      'audited_counts': plan['audited_counts'], 'positive_span_count': plan['positive_span_count']}))


if __name__ == '__main__':
    main()

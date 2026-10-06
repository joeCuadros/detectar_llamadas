"""Manual, prefix-locked annotation of eight pinned synthetic development windows.

No gold derivation, UI ingestion, model execution or authentication of human identity.
Receipts attest an explicitly entered response; they do not establish semantic truth.
The complete packet is researcher storage. Reviewers receive ONLY next_window().
Partial/coarse responses must be preserved separately, never completed with invented
UNKNOWN claims or used to unlock a prefix. Every final field needs human confirmation.
"""
import argparse
import copy
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent
WORKSPACE = ROOT.parent.parent
SOURCES = {
    'semantic_scope_mixed_challenge.jsonl': '063451d893d19d2dc58a657f62d66585b455bb3e2e8c6cbdd96833022c9a8df0',
    'semantic_fragment_boundary_challenge.jsonl': '7d73b17199db953872af75c0a15005b997caa4cf4a1abfe32f06e5183ffeeba6',
}
SPEC = (
    ('sm001', 'Ayer un desconocido le pidió a mi hermana su clave.'),
    ('sm005', 'No me revele su contraseña, por seguridad.'),
    ('sm015', 'Antes te aconsejé no instalar programas desconocidos.'),
    ('fb006', None),
)
ROLES = {'CALLER', 'ADDRESSEE', 'THIRD_PARTY', 'SELF', 'UNKNOWN'}
ACTS = {'CURRENT_REQUEST', 'ADVICE', 'REPORTED', 'HYPOTHETICAL', 'NEGATED', 'STATEMENT', 'UNRESOLVED'}
CONCERNS = {'NO_SUPPORTED_CONCERN', 'INDICATION', 'STRONG_CONCERN', 'INSUFFICIENT'}


def canonical_hash(value):
    return hashlib.sha256(json.dumps(value, ensure_ascii=False, sort_keys=True,
                                     separators=(',', ':')).encode('utf-8')).hexdigest()


def utf16_length(text):
    return len(text.encode('utf-16-le')) // 2


def _keys(value, names):
    if type(value) is not dict or set(value) != set(names):
        raise ValueError('Exact schema required; no gold, probability or fraud-truth fields')


def _text(value):
    if type(value) is not str or not value.strip():
        raise ValueError('Explicit nonblank human text required')


def _sources(source_root):
    result = {}
    for filename, expected in SOURCES.items():
        raw = (Path(source_root) / filename).read_bytes()
        if hashlib.sha256(raw).hexdigest() != expected:
            raise ValueError('Pinned source hash mismatch: ' + filename)
        for line in raw.decode('utf-8').splitlines():
            row = json.loads(line)
            # Deliberately project ONLY originals; never copy gold/family/why.
            if row['id'] in {s[0] for s in SPEC}:
                result[row['id']] = (filename, row.get('fragments', [row.get('text')]))
    return result


def make_batch(source_root=ROOT):
    sources = _sources(source_root)
    windows = []
    for group, (source_id, prefix) in enumerate(SPEC):
        filename, originals = sources[source_id]
        for stage in (1, 2):
            visible = originals if stage == 2 else ([prefix] if prefix is not None else originals[:1])
            if prefix is not None and not originals[0].startswith(prefix):
                raise ValueError('Exact proposed prefix no longer present')
            fragments = []
            for index, text in enumerate(visible):
                fragments.append({'id': source_id + ':fragment:' + str(index), 'text': text,
                                  'source_fragment_index': index, 'source_start_utf16': 0,
                                  'source_end_utf16': utf16_length(text),
                                  'artificial_prefix': prefix is not None and stage == 1})
            window = {'snapshot_id': 'hp8:' + source_id + ':' + str(stage),
                      'group_id': 'hp8:episode:' + str(group), 'stage': stage,
                      'source_file': filename, 'source_id': source_id,
                      'source_sha256': SOURCES[filename], 'fragments': fragments,
                      'timing_semantics': 'NO_MEASURED_AUDIO_TIMING',
                      'review_status': 'REVIEW_REQUIRED',
                      'annotation': {'acts': None, 'concern': None, 'uncertainty': None,
                                     'robocall': None}, 'receipt': None}
            window['snapshot_hash'] = canonical_hash({k: v for k, v in window.items()
                                                       if k not in ('review_status', 'annotation', 'receipt')})
            windows.append(window)
    return {'version': 2, 'scope': 'AUTHORED_SYNTHETIC_EXPOSED_DEVELOPMENT_NOT_HELDOUT',
            'purpose_semantics': 'DECLARED_NOT_VERIFIED',
            'protocol': 'MANUAL_SEQUENTIAL_PREFIX_LOCK_V2_ACTION', 'windows': windows}


def _evidence(window, values):
    if type(values) is not list:
        raise ValueError('Evidence list required')
    visible = {f['id']: f['text'] for f in window['fragments']}
    for evidence in values:
        _keys(evidence, ('fragment_id', 'start_utf16', 'end_utf16', 'quote'))
        text = visible.get(evidence['fragment_id'])
        start, end = evidence['start_utf16'], evidence['end_utf16']
        if text is None or type(start) is not int or type(end) is not int or not (0 <= start < end <= utf16_length(text)):
            raise ValueError('Unavailable future fragment or invalid UTF16 evidence bounds')
        try:
            quote = text.encode('utf-16-le')[start * 2:end * 2].decode('utf-16-le')
        except UnicodeDecodeError as error:
            raise ValueError('Evidence splits surrogate pair') from error
        if type(evidence['quote']) is not str or quote != evidence['quote']:
            raise ValueError('Evidence must quote available originals exactly')


def _claim(window, claim, vocabulary=None):
    _keys(claim, ('value', 'evidence'))
    _text(claim['value'])
    if vocabulary is not None and claim['value'] not in vocabulary:
        raise ValueError('Unknown claim vocabulary')
    _evidence(window, claim['evidence'])
    if claim['value'] != 'UNKNOWN' and not claim['evidence']:
        raise ValueError('Unsupported non-UNKNOWN role/object/declared purpose')


def validate_annotation(window, annotation):
    _keys(annotation, ('acts', 'concern', 'uncertainty', 'robocall'))
    if type(annotation['acts']) is not list:
        raise ValueError('Explicit multi-act list required (empty is allowed)')
    for act in annotation['acts']:
        _keys(act, ('modality', 'evidence', 'requester', 'actor', 'recipient', 'beneficiary', 'action', 'object', 'purpose'))
        if act['modality'] not in ACTS:
            raise ValueError('Explicit act modality required')
        _evidence(window, act['evidence'])
        if act['modality'] != 'UNRESOLVED' and not act['evidence']:
            raise ValueError('Act must be supported in this prefix')
        for field in ('requester', 'actor', 'recipient', 'beneficiary'):
            _claim(window, act[field], ROLES)
        for field in ('action', 'object', 'purpose'):
            _claim(window, act[field])
    concern = annotation['concern']
    _keys(concern, ('value', 'evidence', 'rationale'))
    if concern['value'] not in CONCERNS:
        raise ValueError('No fraud-truth/probability or automatic request-to-fraud label')
    _text(concern['rationale'])
    _evidence(window, concern['evidence'])
    if concern['value'] in ('INDICATION', 'STRONG_CONCERN') and not concern['evidence']:
        raise ValueError('Concern requires human-supported available evidence')
    _text(annotation['uncertainty'])
    if annotation['robocall'] != 'NOT_DETERMINABLE_FROM_TEXT':
        raise ValueError('This batch cannot demonstrate robocall automation')


def validate_batch(batch, source_root=ROOT):
    pristine = make_batch(source_root)
    _keys(batch, pristine.keys())
    if {k: v for k, v in batch.items() if k != 'windows'} != {k: v for k, v in pristine.items() if k != 'windows'}:
        raise ValueError('Pinned batch scope/protocol changed')
    if type(batch['windows']) is not list or len(batch['windows']) != 8:
        raise ValueError('Exactly eight windows required')
    pending_seen = False
    previous_receipt = None
    event_ids = set()
    for window, expected in zip(batch['windows'], pristine['windows']):
        _keys(window, expected.keys())
        static = lambda w: {k: v for k, v in w.items() if k not in ('review_status', 'annotation', 'receipt')}
        if static(window) != static(expected):
            raise ValueError('Pinned original snapshot/boundaries/group/order changed')
        if window['review_status'] == 'REVIEW_REQUIRED':
            pending_seen = True
            if window['annotation'] != expected['annotation'] or window['receipt'] is not None:
                raise ValueError('No preselected annotations or automatic approval')
            continue
        if pending_seen or window['review_status'] != 'HUMAN_RESPONSE_RECORDED':
            raise ValueError('Cannot reveal/review next prefix before prior human response')
        validate_annotation(window, window['annotation'])
        receipt = window['receipt']
        _keys(receipt, ('snapshot_hash', 'annotation_hash', 'previous_receipt_hash',
                        'human_event_id', 'reviewer_id', 'response_text', 'entry_mode',
                        'explicit_human_response', 'all_fields_human_confirmed', 'receipt_hash'))
        for field in ('human_event_id', 'reviewer_id', 'response_text'):
            _text(receipt[field])
        if receipt['entry_mode'] != 'MANUAL' or receipt['explicit_human_response'] is not True:
            raise ValueError('Explicit manually entered human response required')
        if receipt['all_fields_human_confirmed'] is not True:
            raise ValueError('Coarse/partial response cannot complete fields or unlock next prefix')
        if receipt['human_event_id'] in event_ids:
            raise ValueError('Human event ID must be unique')
        event_ids.add(receipt['human_event_id'])
        if (receipt['snapshot_hash'] != window['snapshot_hash'] or
                receipt['annotation_hash'] != canonical_hash(window['annotation']) or
                receipt['previous_receipt_hash'] != previous_receipt or
                receipt['receipt_hash'] != canonical_hash({k: v for k, v in receipt.items() if k != 'receipt_hash'})):
            raise ValueError('Human receipt chain/source/annotation mismatch')
        previous_receipt = receipt['receipt_hash']
    return batch


def next_window(batch, source_root=ROOT):
    validate_batch(batch, source_root)
    for window in batch['windows']:
        if window['review_status'] == 'REVIEW_REQUIRED':
            # No continuation, gold, family names or other snapshots in reviewer view.
            return copy.deepcopy(window)
    return None


def record_response(batch, *, snapshot_id, annotation, human_event_id, reviewer_id,
                    response_text, explicit_human_response, all_fields_human_confirmed, source_root=ROOT):
    view = next_window(batch, source_root)
    if view is None or snapshot_id != view['snapshot_id']:
        raise ValueError('Response must address the currently available prefix')
    for value in (human_event_id, reviewer_id, response_text):
        _text(value)
    if explicit_human_response is not True:
        raise ValueError('Explicit human response affirmation required')
    if all_fields_human_confirmed is not True:
        raise ValueError('Partial responses belong in separate storage; prefix remains REVIEW_REQUIRED')
    validate_annotation(view, annotation)
    updated = copy.deepcopy(batch)
    index = next(i for i, w in enumerate(updated['windows']) if w['snapshot_id'] == snapshot_id)
    window = updated['windows'][index]
    window['annotation'] = copy.deepcopy(annotation)
    window['review_status'] = 'HUMAN_RESPONSE_RECORDED'
    receipt = {'snapshot_hash': view['snapshot_hash'], 'annotation_hash': canonical_hash(annotation),
               'previous_receipt_hash': updated['windows'][index - 1]['receipt']['receipt_hash'] if index else None,
               'human_event_id': human_event_id, 'reviewer_id': reviewer_id,
               'response_text': response_text, 'entry_mode': 'MANUAL',
               'explicit_human_response': True, 'all_fields_human_confirmed': True}
    receipt['receipt_hash'] = canonical_hash(receipt)
    window['receipt'] = receipt
    return validate_batch(updated, source_root)


def write_private_exclusive(value, output):
    target = Path(output).resolve()
    private_root = (WORKSPACE / 'firmware' / 'build').resolve()
    if not target.is_relative_to(private_root) or target == private_root:
        raise ValueError('Explicit output must be inside ignored firmware/build')
    target.parent.mkdir(parents=True, exist_ok=True)
    with target.open('x', encoding='utf-8') as stream:
        json.dump(value, stream, ensure_ascii=False, indent=2)
        stream.write('\n')
    return target


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('operation', choices=('create', 'next', 'record', 'validate'))
    parser.add_argument('--packet', type=Path)
    parser.add_argument('--response', type=Path, help='Manually authored exact record_response fields')
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    if args.operation == 'create':
        result = make_batch()
    else:
        if args.packet is None:
            parser.error('--packet required')
        packet = json.loads(args.packet.read_text(encoding='utf-8'))
        if args.operation == 'next':
            result = next_window(packet)
        elif args.operation == 'record':
            if args.response is None:
                parser.error('--response required; no UI ingestion or preselection')
            response = json.loads(args.response.read_text(encoding='utf-8'))
            result = record_response(packet, **response)
        else:
            validate_batch(packet)
            print('Valid synthetic development annotation packet; not semantic truth/authentication')
            return
    if args.output is None:
        parser.error('--output required; never print all future windows for reviewers')
    write_private_exclusive(result, args.output)


if __name__ == '__main__':
    main()

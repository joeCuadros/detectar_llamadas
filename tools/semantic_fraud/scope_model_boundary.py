"""Fail-closed boundary: window scores are hypotheses, never scoped evidence.

The legacy 12-label pilot does not extract participants, clause scope or purpose.
Source offsets are caller-provided coordinates, not measured latency. This module
neither loads a model nor chooses an alert/legitimacy outcome.
"""
from copy import deepcopy
import math

LABELS = (
    'REQUEST_CREDENTIAL', 'REQUEST_CODE', 'REQUEST_MONEY',
    'REQUEST_REMOTE_ACCESS', 'SENSITIVE_MENTION', 'AUTHORITY', 'PRESSURE',
    'SECRECY', 'ADVICE', 'NEGATED_REQUEST', 'REPORTED_REQUEST', 'ACTION_UNRESOLVED',
)
IDENTITY_FIELDS = ('session', 'source', 'generation', 'start', 'end', 'revision', 'status')
OFFSET_SEMANTICS = ('invented_source_offsets_not_measured_audio',
                    'native_source_offsets_not_latency')
REASON = 'structured_human_or_extractor_annotation_required'


def capability_receipt():
    """Capabilities of this adapter, not an assurance about a future extractor."""
    return {
        'model_family': 'legacy_12_label_window_classifier',
        'score_semantics': 'uncalibrated_window_label_hypotheses_not_fraud_probability',
        'actor_extraction': False,
        'recipient_extraction': False,
        'declared_purpose_extraction': False,
        'clause_modality_extraction': False,
        'semanticfact_support': False,
        'semantic_scope_binding': False,
        'alert_decision': False,
        'latency_measurement': False,
    }


def validate_window_signal(signal):
    """Validate and copy scores/coordinates. Optional span uses source offsets.

    Local character spans cannot be translated without text/alignment and are
    deliberately unsupported here. No arbitrary strings or confidence fields
    can enter the diagnostic payload.
    """
    required = set(IDENTITY_FIELDS) | {'scores', 'offset_semantics'}
    if type(signal) is not dict or not required <= set(signal) or set(signal) - required - {'span'}:
        raise ValueError('signal: exact required keys and optional span only')
    for name in ('session', 'source'):
        value = signal[name]
        if type(value) is not str or not value.strip() or len(value) > 128:
            raise ValueError(name + ': bounded nonempty string required')
    for name in ('generation', 'start', 'end', 'revision'):
        value = signal[name]
        if type(value) is not int or not 0 <= value <= 2**53 - 1:
            raise ValueError(name + ': bounded nonnegative integer required')
    if signal['start'] >= signal['end']:
        raise ValueError('nonempty source interval required')
    if type(signal['status']) is not str or signal['status'] not in ('PROVISIONAL', 'FINAL'):
        raise ValueError('invalid status')
    if type(signal['offset_semantics']) is not str or signal['offset_semantics'] not in OFFSET_SEMANTICS:
        raise ValueError('explicit invented/native offset semantics required')
    scores = signal['scores']
    if type(scores) is not dict or set(scores) != set(LABELS):
        raise ValueError('exact 12 labels required')
    for label, value in scores.items():
        if type(value) not in (int, float) or not 0 <= value <= 1 or not math.isfinite(value):
            raise ValueError(label + ': finite score in [0, 1] required')
    if 'span' in signal:
        span = signal['span']
        if type(span) is not dict or set(span) != {'start', 'end', 'coordinate_system'}:
            raise ValueError('span: exact source-offset schema required')
        if span['coordinate_system'] != 'source_offset':
            raise ValueError('local character/alignment spans unsupported')
        if any(type(span[k]) is not int for k in ('start', 'end')):
            raise ValueError('span: integer offsets required')
        if not signal['start'] <= span['start'] < span['end'] <= signal['end']:
            raise ValueError('span: outside source interval')
    return deepcopy(signal)


def prepare_scope_input(signal, structured_event=None):
    """Keep independently validated annotation separate from model hypotheses.

    Without annotation this fails closed. Structural validation does not prove
    annotation truth, and matching high scores never confirms an annotated fact.
    The returned structured_event retains annotation text for PRIVATE pipeline
    input only. It is NOT a public diagnostic report; use diagnostic_output for
    the text-free score-only payload. Never publish the returned event.
    """
    validated = validate_window_signal(signal)
    if structured_event is None:
        raise ValueError(REASON)
    try:
        from .scope_contract import validate_event
    except ImportError:
        from scope_contract import validate_event
    validate_event(structured_event)
    if structured_event['operation'] != 'UPSERT' or not structured_event['facts']:
        raise ValueError('nonempty independently annotated UPSERT facts required')
    if any(structured_event[k] != validated[k] for k in IDENTITY_FIELDS):
        raise ValueError('annotation identity/revision/status/source interval mismatch')
    return {
        'reason': REASON,
        'annotation_confirmation': 'not_confirmed_by_model_scores',
        'capabilities': capability_receipt(),
        'scored_signal': validated,
        'structured_event': deepcopy(structured_event),
    }


def diagnostic_output(signal):
    """Score-only output cannot imply risk, reassurance or participant facts."""
    return {
        'reason': REASON,
        'capabilities': capability_receipt(),
        'scored_signal': validate_window_signal(signal),
    }



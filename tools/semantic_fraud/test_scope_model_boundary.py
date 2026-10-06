"""Stdlib-only regressions for the model/annotation trust boundary."""
from copy import deepcopy
import math
import json
import unittest

from scope_model_boundary import LABELS, capability_receipt, diagnostic_output, prepare_scope_input, validate_window_signal


def signal():
    return dict(session='synthetic-session', source='synthetic-source', generation=1,
                start=10, end=20, revision=2, status='FINAL',
                offset_semantics='invented_source_offsets_not_measured_audio',
                scores={label: 0.0 for label in LABELS})


def annotation():
    fact = dict(fact_id='f1', scope_id='episode-1', kind='ACTION', support={'start': 0, 'end': 4},
                identity='UNKNOWN', action='REVEAL', object='PASSWORD', requester='CALLER',
                actor='ADDRESSEE', recipient='CALLER', channel='UNKNOWN', purpose='UNKNOWN',
                modality='CURRENT_REQUEST', tactics=[], phase='ACTION')
    return dict(session='synthetic-session', source='synthetic-source', generation=1,
                start=10, end=20, revision=2, status='FINAL', operation='UPSERT',
                text='Dime la clave', facts=[fact], gap_before=False, coverage='COMPLETE')


class ScopeBoundaryTest(unittest.TestCase):
    def test_high_request_score_never_escalates_or_extracts(self):
        s = signal()
        s['scores']['REQUEST_CREDENTIAL'] = 1.0
        output = diagnostic_output(s)
        self.assertEqual(set(output), {'reason', 'capabilities', 'scored_signal'})
        self.assertFalse(output['capabilities']['alert_decision'])
        for name in ('actor_extraction', 'recipient_extraction', 'declared_purpose_extraction',
                     'clause_modality_extraction', 'semantic_scope_binding', 'semanticfact_support'):
            self.assertFalse(output['capabilities'][name])
        with self.assertRaisesRegex(ValueError, 'annotation_required'):
            prepare_scope_input(s)

    def test_mixed_advice_and_request_is_not_decided(self):
        s = signal()
        s['scores']['REQUEST_CREDENTIAL'] = .98
        s['scores']['ADVICE'] = .99
        output = diagnostic_output(s)
        self.assertEqual(output['scored_signal']['scores'], s['scores'])
        self.assertNotIn('modality', output)
        self.assertNotIn('risk', output)
        rendered = json.dumps(output)
        self.assertNotIn('text', output)
        self.assertNotIn('structured_event', output)
        self.assertNotIn('Dime la clave', rendered)

    def test_invalid_scores_unknown_missing_nan_bool_rejected(self):
        for bad in (math.nan, math.inf, -0.1, 1.1, True, '0.5', None):
            s = signal()
            s['scores']['ADVICE'] = bad
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                validate_window_signal(s)
        for change in ('unknown', 'missing'):
            s = signal()
            if change == 'unknown': s['scores']['FRAUD'] = .9
            else: del s['scores']['ADVICE']
            with self.assertRaises(ValueError): validate_window_signal(s)

    def test_coordinates_are_typed_bounded_and_not_latency(self):
        for key, value in [('generation', True), ('start', 10.0), ('end', 10),
                           ('revision', -1), ('status', 'final'),
                           ('offset_semantics', 'milliseconds')]:
            s = signal()
            s[key] = value
            with self.subTest(key=key), self.assertRaises(ValueError): validate_window_signal(s)
        s = signal()
        s['confidence'] = .99
        with self.assertRaises(ValueError): validate_window_signal(s)
        s = signal()
        s['text'] = 'private text'
        with self.assertRaises(ValueError): validate_window_signal(s)

    def test_only_source_spans_supported(self):
        s = signal()
        s['span'] = dict(start=11, end=19, coordinate_system='source_offset')
        validate_window_signal(s)
        for span in [dict(start=0, end=4, coordinate_system='local_character'),
                     dict(start=9, end=19, coordinate_system='source_offset'),
                     dict(start=True, end=19, coordinate_system='source_offset')]:
            s['span'] = span
            with self.assertRaises(ValueError): validate_window_signal(s)

    def test_independent_annotation_is_not_model_confirmation(self):
        s, e = signal(), annotation()
        # Zero request score does not silently invalidate independently supplied annotation.
        result = prepare_scope_input(s, e)
        self.assertEqual(result['annotation_confirmation'], 'not_confirmed_by_model_scores')
        self.assertEqual(result['structured_event'], e)
        result['structured_event']['facts'][0]['purpose'] = 'changed'
        self.assertEqual(e['facts'][0]['purpose'], 'UNKNOWN')
        result['scored_signal']['scores']['ADVICE'] = .8
        self.assertEqual(s['scores']['ADVICE'], 0)

    def test_annotation_mismatch_all_identity_fields_rejected(self):
        for key in ('session', 'source', 'generation', 'start', 'end', 'revision', 'status'):
            e = annotation()
            if key in ('session', 'source'): e[key] = 'other'
            elif key == 'status': e[key] = 'PROVISIONAL'
            else: e[key] += 1
            with self.subTest(key=key), self.assertRaises(ValueError): prepare_scope_input(signal(), e)

    def test_missing_invalid_or_retraction_facts_rejected(self):
        e = annotation()
        e['facts'] = []
        with self.assertRaises(ValueError): prepare_scope_input(signal(), e)
        e = annotation()
        e['facts'][0]['support']['end'] = 1000
        with self.assertRaises(ValueError): prepare_scope_input(signal(), e)
        e = annotation()
        e.update(operation='RETRACT', facts=[], text='')
        with self.assertRaises(ValueError): prepare_scope_input(signal(), e)

    def test_score_copy_does_not_modify_input(self):
        s = signal()
        result = validate_window_signal(s)
        result['scores']['AUTHORITY'] = .8
        self.assertEqual(s['scores']['AUTHORITY'], 0)


if __name__ == '__main__':
    unittest.main()


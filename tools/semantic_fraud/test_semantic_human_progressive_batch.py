import copy
import json
import tempfile
import unittest
from pathlib import Path

import semantic_human_progressive_batch as batchmod


class HumanProgressiveBatchTests(unittest.TestCase):
    def setUp(self):
        self.batch = batchmod.make_batch()

    def answer(self, window=None, modality='REPORTED'):
        window = window or self.batch['windows'][0]
        fragment = window['fragments'][0]
        evidence = {'fragment_id': fragment['id'], 'start_utf16': 0,
                    'end_utf16': batchmod.utf16_length(fragment['text']), 'quote': fragment['text']}
        unknown = {'value': 'UNKNOWN', 'evidence': []}
        act = {'modality': modality, 'evidence': [evidence],
               **{name: copy.deepcopy(unknown) for name in ('requester', 'actor', 'recipient', 'beneficiary', 'action', 'object', 'purpose')}}
        return {'acts': [act], 'concern': {'value': 'INSUFFICIENT', 'evidence': [],
                'rationale': 'Test human response only, not a label for this fixture.'},
                'uncertainty': 'Identity and intention not verified.',
                'robocall': 'NOT_DETERMINABLE_FROM_TEXT'}

    def record(self, batch=None, **changes):
        batch = batch or self.batch
        window = batchmod.next_window(batch)
        values = dict(snapshot_id=window['snapshot_id'], annotation=self.answer(window),
                      human_event_id='test-event-1', reviewer_id='test-human',
                      response_text='Explicit manually entered test response.', explicit_human_response=True,
                      all_fields_human_confirmed=True)
        values.update(changes)
        return batchmod.record_response(batch, **values)

    def test_reproducible_eight_blank_development_windows(self):
        self.assertEqual(self.batch, batchmod.make_batch())
        batchmod.validate_batch(self.batch)
        self.assertEqual(len(self.batch['windows']), 8)
        self.assertEqual(len({w['snapshot_id'] for w in self.batch['windows']}), 8)
        self.assertEqual(len({w['group_id'] for w in self.batch['windows']}), 4)
        self.assertNotIn('HELDOUT', self.batch['scope'].replace('NOT_HELDOUT', ''))
        for window in self.batch['windows']:
            self.assertTrue(all(v is None for v in window['annotation'].values()))
            self.assertIsNone(window['receipt'])
            self.assertEqual(window['review_status'], 'REVIEW_REQUIRED')
            self.assertFalse({'why', 'family', 'expected_behavior_concern', 'labels'} & set(window))

    def test_artificial_prefix_and_original_word_boundaries(self):
        windows = self.batch['windows']
        for index in (0, 2, 4):
            first, second = windows[index:index + 2]
            self.assertTrue(first['fragments'][0]['artificial_prefix'])
            self.assertFalse(second['fragments'][0]['artificial_prefix'])
            self.assertTrue(second['fragments'][0]['text'].startswith(first['fragments'][0]['text']))
        self.assertEqual(windows[6]['fragments'][0]['text'], 'Necesito que me dictes la contra')
        self.assertEqual(windows[7]['fragments'][1]['text'], 'seña para entrar a tu buzón.')
        self.assertFalse(windows[6]['fragments'][0]['artificial_prefix'])
        self.assertEqual(windows[6]['fragments'], windows[7]['fragments'][:1])

    def test_pin_hash_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            for filename in batchmod.SOURCES:
                (Path(tmp) / filename).write_bytes((batchmod.ROOT / filename).read_bytes() + b'\n')
            with self.assertRaises(ValueError):
                batchmod.make_batch(tmp)

    def test_next_view_no_future_then_manual_receipt_unlocks(self):
        before = copy.deepcopy(self.batch)
        view = batchmod.next_window(self.batch)
        self.assertEqual(view['snapshot_id'], 'hp8:sm001:1')
        self.assertNotIn('dígame', json.dumps(view, ensure_ascii=False))
        updated = self.record()
        self.assertEqual(self.batch, before)
        self.assertEqual(batchmod.next_window(updated)['snapshot_id'], 'hp8:sm001:2')
        self.assertEqual(updated['windows'][0]['review_status'], 'HUMAN_RESPONSE_RECORDED')

    def test_skip_prefix_without_receipt_rejected(self):
        with self.assertRaises(ValueError):
            self.record(snapshot_id=self.batch['windows'][1]['snapshot_id'])
        bad = copy.deepcopy(self.batch)
        bad['windows'][1]['review_status'] = 'HUMAN_RESPONSE_RECORDED'
        with self.assertRaises(ValueError):
            batchmod.validate_batch(bad)

    def test_no_approval_without_explicit_human_event_and_response(self):
        for change in ({'explicit_human_response': False}, {'human_event_id': ''},
                       {'response_text': None}, {'reviewer_id': ' '}):
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.record(**change)
        bad = copy.deepcopy(self.batch)
        bad['windows'][0]['review_status'] = 'REVIEWED'
        with self.assertRaises(ValueError):
            batchmod.validate_batch(bad)

    def test_future_evidence_and_altered_quotes_or_bounds_rejected(self):
        for change in ({'quote': 'Otra cita'}, {'start_utf16': -1}, {'end_utf16': 999},
                       {'start_utf16': True}, {'fragment_id': 'fb006:fragment:1'}):
            answer = self.answer()
            answer['acts'][0]['evidence'][0].update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.record(annotation=answer)
        answer = self.answer()
        future = self.batch['windows'][1]['fragments'][0]['text']
        answer['acts'][0]['evidence'][0].update(quote=future, end_utf16=batchmod.utf16_length(future))
        with self.assertRaises(ValueError):
            self.record(annotation=answer)

    def test_utf16_surrogate_boundary_validation(self):
        window = {'fragments': [{'id': 'f', 'text': 'a😀b'}]}
        batchmod._evidence(window, [{'fragment_id': 'f', 'start_utf16': 1, 'end_utf16': 3, 'quote': '😀'}])
        with self.assertRaises(ValueError):
            batchmod._evidence(window, [{'fragment_id': 'f', 'start_utf16': 1, 'end_utf16': 2, 'quote': '😀'}])

    def test_probability_fraud_and_auto_derivation_fields_rejected(self):
        for field in ('fraud_truth', 'concern_probability', 'automatic_request_to_fraud'):
            answer = self.answer()
            answer[field] = True
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.record(annotation=answer)
        answer = self.answer()
        answer['concern']['value'] = 'FRAUD'
        with self.assertRaises(ValueError):
            self.record(annotation=answer)

    def test_multiple_acts_no_request_to_concern_conversion(self):
        answer = self.answer(modality='CURRENT_REQUEST')
        answer['acts'].append(copy.deepcopy(answer['acts'][0]))
        answer['acts'][1]['modality'] = 'NEGATED'
        answer['concern']['value'] = 'NO_SUPPORTED_CONCERN'
        updated = self.record(annotation=answer)
        self.assertEqual(updated['windows'][0]['annotation'], answer)

    def test_claims_require_available_literal_support(self):
        for field in ('requester', 'actor', 'recipient', 'beneficiary', 'action', 'object', 'purpose'):
            answer = self.answer()
            answer['acts'][0][field] = {'value': 'CALLER' if field not in ('action', 'object', 'purpose') else 'Declared value', 'evidence': []}
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.record(annotation=answer)

    def test_pending_preselection_and_source_mutation_rejected(self):
        for mutate in (lambda w: w['annotation'].update(acts=[]),
                       lambda w: w['fragments'][0].update(text='changed'),
                       lambda w: w.update(group_id='another'),
                       lambda w: w['fragments'][0].update(source_end_utf16=2)):
            bad = copy.deepcopy(self.batch)
            mutate(bad['windows'][0])
            with self.assertRaises(ValueError):
                batchmod.validate_batch(bad)

    def test_receipt_integrity_chain_and_unique_human_event(self):
        updated = self.record()
        with self.assertRaises(ValueError):
            self.record(updated, human_event_id='test-event-1')
        final = self.record(updated, human_event_id='test-event-2')
        self.assertEqual(final['windows'][1]['receipt']['previous_receipt_hash'], final['windows'][0]['receipt']['receipt_hash'])
        for field in ('entry_mode', 'annotation_hash', 'previous_receipt_hash', 'receipt_hash'):
            bad = copy.deepcopy(final)
            bad['windows'][1]['receipt'][field] = 'modified'
            with self.assertRaises(ValueError):
                batchmod.validate_batch(bad)

    def test_all_eight_manual_responses_then_complete(self):
        packet = self.batch
        for index in range(8):
            packet = self.record(packet, human_event_id='test-event-' + str(index))
        self.assertIsNone(batchmod.next_window(packet))

    def test_text_does_not_demonstrate_robocall(self):
        answer = self.answer()
        answer['robocall'] = 'DETECTED'
        with self.assertRaises(ValueError):
            self.record(annotation=answer)

    def test_requested_action_independent_of_object(self):
        answer = self.answer(modality='CURRENT_REQUEST')
        evidence = copy.deepcopy(answer['acts'][0]['evidence'])
        answer['acts'][0]['action'] = {'value': 'DISCLOSE', 'evidence': evidence}
        answer['acts'][0]['object'] = {'value': 'ACCESS_SECRET', 'evidence': copy.deepcopy(evidence)}
        updated = self.record(annotation=answer)
        act = updated['windows'][0]['annotation']['acts'][0]
        self.assertNotEqual(act['action']['value'], act['object']['value'])
        bad = copy.deepcopy(answer)
        del bad['acts'][0]['action']
        with self.assertRaises(ValueError):
            self.record(annotation=bad)

    def test_action_future_evidence_rejected_unknown_allowed(self):
        answer = self.answer()
        answer['acts'][0]['action'] = {'value': 'DISCLOSE', 'evidence': [
            {'fragment_id': 'fb006:fragment:1', 'start_utf16': 0, 'end_utf16': 4, 'quote': 'seña'}]}
        with self.assertRaises(ValueError):
            self.record(annotation=answer)
        answer['acts'][0]['action'] = {'value': 'UNKNOWN', 'evidence': []}
        self.record(annotation=answer)

    def test_coarse_response_does_not_confirm_unknown_or_unlock(self):
        before = copy.deepcopy(self.batch)
        with self.assertRaises(ValueError):
            self.record(response_text='Solo modalidad general confirmada.', all_fields_human_confirmed=False)
        self.assertEqual(self.batch, before)
        self.assertTrue(all(w['review_status'] == 'REVIEW_REQUIRED' for w in self.batch['windows']))
        self.assertTrue(all(v is None for v in self.batch['windows'][0]['annotation'].values()))
        self.assertEqual(batchmod.next_window(self.batch)['snapshot_id'], 'hp8:sm001:1')

    def test_output_explicit_private_exclusive_creation(self):
        with tempfile.TemporaryDirectory(dir=batchmod.WORKSPACE / 'firmware' / 'build') as tmp:
            target = Path(tmp) / 'packet.json'
            batchmod.write_private_exclusive(self.batch, target)
            self.assertEqual(json.loads(target.read_text(encoding='utf-8')), self.batch)
            with self.assertRaises(FileExistsError):
                batchmod.write_private_exclusive(self.batch, target)
        with self.assertRaises(ValueError):
            batchmod.write_private_exclusive(self.batch, batchmod.ROOT / 'not-allowed.json')


if __name__ == '__main__':
    unittest.main()

import copy
import json
import tempfile
import unittest
from pathlib import Path

import semantic_span_training_data as data


def source_row(identifier='r', split='train', text='a😀clave', evidence=None, family=None, parent=None):
    return {'id': identifier, 'split': split, 'text': text, 'family': family or identifier,
            'call_group': family or identifier, 'source': {'revision_of': parent, 'variant': 'complete'},
            'provenance': {'review_status': 'not_independently_human_reviewed'},
            'reference_evidence': evidence or [
                {'start': 2, 'end': 7, 'text': 'clave', 'label': 'SENSITIVE_MENTION',
                 'modality': 'DIRECT', 'actor': 'ADDRESSEE', 'object': 'credential', 'purpose': 'unknown'}]}


class SpanDataTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.plan = data.make_plan()

    def test_frozen_inventory_and_strict_quarantine(self):
        plan = self.plan
        self.assertEqual(plan['original_split_counts'], {'train': 438, 'dev': 146, 'test': 18})
        self.assertEqual(plan['audited_counts'], {'ELIGIBLE_TRAIN': 54, 'ELIGIBLE_DEV': 18,
                                                'EXCLUDED_TEST': 18, 'QUARANTINED': 512})
        self.assertEqual(plan['positive_span_count'], 1121)
        self.assertFalse(plan['alias_audit']['template_heldout_claim'])
        self.assertEqual(plan['alias_audit']['unverified_alias_scope'],
                         'UNKNOWN_NONEXACT_CROSS_CORPUS_SEMANTIC_OR_PARAPHRASE_RELATIONS')
        self.assertTrue(plan['no_model_tokenizer_or_training'])
        self.assertFalse(plan['human_review_claim'])

    def test_all_originals_and_multimodal_overlaps_preserved(self):
        record = next(r for r in self.plan['records'] if r['metadata']['source_id'] == 'bank_application_advice.0')
        self.assertEqual({s['modality'] for s in record['targets']['positive_spans']}, {'DIRECT', 'NEGATED'})
        self.assertIn('REQUEST_CREDENTIAL', {s['label'] for s in record['targets']['positive_spans']})
        self.assertIn('NEGATED_REQUEST', {s['label'] for s in record['targets']['positive_spans']})
        overlaps = [(a, b) for i, a in enumerate(record['targets']['positive_spans'])
                    for b in record['targets']['positive_spans'][i + 1:]
                    if a['start_cp'] < b['end_cp'] and b['start_cp'] < a['end_cp']]
        self.assertTrue(overlaps)

    def test_input_has_only_originals_no_gold_or_metadata_tokens(self):
        for record in self.plan['records']:
            self.assertEqual(set(record['input']), {'fragments'})
            self.assertEqual(len(record['input']['fragments']), 1)
            text = record['input']['fragments'][0]
            self.assertEqual(data.sha(text.encode('utf-8')), record['metadata']['original_text_sha256'])
            self.assertEqual(record['targets']['background_supervision'], 'NONE_POSITIVE_SPANS_ONLY')
            self.assertTrue(all(v is False for v in record['targets']['absent_attribute_masks'].values()))
            for span in record['targets']['positive_spans']:
                self.assertEqual(text[span['start_cp']:span['end_cp']], span['quote'])
                self.assertEqual(text.encode('utf-16-le')[span['start_utf16'] * 2:span['end_utf16'] * 2].decode('utf-16-le'), span['quote'])
                for field in data.ABSENT:
                    self.assertIs(span['supervision_mask'][field], False)
                    self.assertNotIn(field, span)

    def test_cp_to_utf16_nonbmp_exact(self):
        record = data.project(source_row(), 'test-corpus')
        span = record['targets']['positive_spans'][0]
        self.assertEqual((span['start_cp'], span['end_cp']), (2, 7))
        self.assertEqual((span['start_utf16'], span['end_utf16']), (3, 8))
        for position in (-1, 100, True):
            with self.assertRaises(ValueError):
                data.cp_to_utf16('a😀', position)
        with self.assertRaises(ValueError):
            data.cp_to_utf16('a\ud800', 2)

    def test_nonliteral_and_bad_bounds_fail(self):
        for changes in ({'text': 'changed'}, {'start': -1}, {'end': 99}, {'start': True}, {'modality': 'CURRENT_REQUEST'}):
            row = source_row()
            row['reference_evidence'][0].update(changes)
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                data.project(row, 'c')

    def test_conflicting_attributes_preserved_and_masked(self):
        row = source_row()
        duplicate = copy.deepcopy(row['reference_evidence'][0])
        duplicate.update(modality='NEGATED', actor='THIRD_PARTY')
        row['reference_evidence'].append(duplicate)
        record = data.project(row, 'c')
        spans = record['targets']['positive_spans']
        self.assertEqual(len(spans), 2)
        self.assertEqual({s['modality'] for s in spans}, {'DIRECT', 'NEGATED'})
        self.assertTrue(all(not s['supervision_mask']['modality'] and not s['supervision_mask']['actor'] for s in spans))
        self.assertTrue(all(s['supervision_mask']['label'] and s['supervision_mask']['object'] for s in spans))
        self.assertEqual({c['field'] for c in record['metadata']['conflicts']}, {'modality', 'actor'})

    def test_direct_identity_not_relabelled_request(self):
        row = source_row()
        row['reference_evidence'][0].update(label='AUTHORITY', object='identity', actor='SPEAKER')
        span = data.project(row, 'c')['targets']['positive_spans'][0]
        self.assertEqual(span['label'], 'AUTHORITY')
        self.assertEqual(span['modality'], 'DIRECT')
        self.assertFalse(span['supervision_mask']['concern'])

    def test_revision_cross_partition_quarantines_whole_family(self):
        first = source_row('parent', family='base')
        child = source_row('child', split='dev', text='b😀clave', family='other', parent='parent')
        sibling = source_row('sibling', text='c😀clave', family='base')
        audit = data.audit_aliases([data.project(r, 'c') for r in (first, child, sibling)])
        self.assertEqual({d['disposition'] for d in audit['decisions'].values()}, {'QUARANTINED'})
        self.assertIn('DECLARED_REVISION_OR_PREFIX_PARENT', {e['reason'] for e in audit['edges']})

    def test_exact_duplicate_test_never_enters_fit(self):
        audit = data.audit_aliases([data.project(source_row('a'), 'one'),
                                   data.project(source_row('b', split='test'), 'two')])
        self.assertEqual({d['disposition'] for d in audit['decisions'].values()}, {'QUARANTINED'})
        audit = data.audit_aliases([data.project(source_row('only', split='test'), 'c')])
        self.assertEqual(audit['decisions']['c:only']['disposition'], 'EXCLUDED_TEST')

    def test_common_substring_is_not_alias_proof(self):
        first = data.project(source_row('a', text='a😀clave'), 'c')
        second = data.project(source_row('b', split='dev', text='b😀clave'), 'c')
        audit = data.audit_aliases([first, second])
        self.assertEqual(len(audit['components']), 2)
        self.assertEqual(audit['edges'], [])

    def test_missing_lineage_or_duplicate_keys_fail(self):
        row = data.project(source_row(parent='unavailable'), 'c')
        with self.assertRaises(ValueError):
            data.audit_aliases([row])
        row = data.project(source_row(), 'c')
        with self.assertRaises(ValueError):
            data.audit_aliases([row, copy.deepcopy(row)])

    def test_generator_proof_not_lexical_and_all_v2_quarantined(self):
        audit = self.plan['alias_audit']
        self.assertEqual(len(audit['template_proof']['style_families']), 16)
        self.assertEqual(audit['template_proof']['source_sha256'], data.PINS['build_expanded_corpus.py'])
        self.assertIn('PROVEN_COMMON_GENERATOR_VARIANT_SCAFFOLD', {e['reason'] for e in audit['edges']})
        for record in self.plan['records']:
            if record['metadata']['corpus'] == data.CORPORA[1]:
                self.assertEqual(record['metadata']['audit_decision']['disposition'], 'QUARANTINED')

    def test_corpus_or_schema_or_generator_changed_fail(self):
        for altered in (data.CORPORA[0], 'annotation_schema.json', 'build_expanded_corpus.py'):
            with self.subTest(altered=altered), tempfile.TemporaryDirectory() as tmp:
                for name in data.PINS:
                    raw = (data.ROOT / name).read_bytes()
                    (Path(tmp) / name).write_bytes(raw + (b'\n' if name == altered else b''))
                with self.assertRaises(ValueError):
                    data.make_plan(tmp)

    def test_plan_deterministic_and_private_exclusive_write(self):
        self.assertEqual(self.plan, data.make_plan())
        digest = self.plan['plan_sha256']
        self.assertEqual(digest, data.canonical_hash({k: v for k, v in self.plan.items() if k != 'plan_sha256'}))
        with tempfile.TemporaryDirectory(dir=data.WORKSPACE / 'firmware' / 'build') as tmp:
            target = Path(tmp) / 'plan.json'
            data.write_private_exclusive(self.plan, target)
            self.assertEqual(json.loads(target.read_text(encoding='utf-8'))['plan_sha256'], digest)
            with self.assertRaises(FileExistsError):
                data.write_private_exclusive(self.plan, target)
        with self.assertRaises(ValueError):
            data.write_private_exclusive(self.plan, data.ROOT / 'forbidden.json')


if __name__ == '__main__':
    unittest.main()

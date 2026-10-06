import copy
import json
import unittest
from extractor_references import ROOT, REFERENCE_PATH, make_references, validate_reference, canonical_hash


class ExtractorReferenceTests(unittest.TestCase):
    def setUp(self):
        self.rows = make_references()

    def test_twelve_distinct_cases_and_two_batches(self):
        self.assertEqual(len(self.rows), 12)
        self.assertEqual(len({r['id'] for r in self.rows}), 12)
        self.assertEqual(len({r['coverage_case'] for r in self.rows}), 12)
        self.assertEqual([r['batch'] for r in self.rows], [1]*6+[2]*6)

    def test_all_structures_and_exact_spans(self):
        for row in self.rows:
            validate_reference(row)

    def test_public_file_is_deterministic(self):
        stored = [json.loads(line) for line in REFERENCE_PATH.read_text(encoding='utf-8').splitlines()]
        self.assertEqual(stored, self.rows)

    def test_requires_human_review_not_ground_truth(self):
        for row in self.rows:
            self.assertEqual(row['review_status'], 'REVIEW_REQUIRED')
            self.assertIsNone(row['fraud_truth'])
            self.assertEqual(row['purpose_semantics'], 'declared_not_verified')

    def test_mutation_invalidates_review_hash(self):
        row = copy.deepcopy(self.rows[0])
        row['event']['text'] += ' cambiado'
        with self.assertRaises(ValueError):
            validate_reference(row)

    def test_auto_approval_rejected_even_with_recomputed_hash(self):
        row = copy.deepcopy(self.rows[0])
        row['review_status'] = 'APPROVED'
        row['review_hash'] = canonical_hash({k:v for k,v in row.items() if k!='review_hash'})
        with self.assertRaises(ValueError):
            validate_reference(row)

    def test_cross_clause_evidence_rejected(self):
        row = copy.deepcopy(self.rows[5])
        row['field_support'][0]['object'] = row['field_support'][1]['object']
        row['review_hash'] = canonical_hash({k:v for k,v in row.items() if k!='review_hash'})
        with self.assertRaises(ValueError):
            validate_reference(row)

    def test_scope_and_semantic_contrasts(self):
        by_id = {r['id']:r for r in self.rows}
        self.assertEqual(by_id['xr04']['event']['facts'][0]['recipient'], 'SELF')
        self.assertEqual([f['modality'] for f in by_id['xr06']['event']['facts']], ['NEGATED','CURRENT_REQUEST'])
        self.assertEqual(by_id['xr09']['event']['facts'][0]['modality'], 'CURRENT_REQUEST')
        self.assertEqual(by_id['xr11']['event']['facts'][0]['object'], 'POSTAL_CODE')
        self.assertEqual(by_id['xr05']['event']['facts'][0]['recipient'], 'UNKNOWN')
        self.assertEqual(by_id['xr03']['event']['facts'][0]['requester'], 'THIRD_PARTY')

    def test_not_copied_from_existing_public_corpus(self):
        fresh = {r['event']['text'].strip().casefold() for r in self.rows}
        for name in ('public_synthetic_corpus.jsonl','public_expanded_corpus.jsonl','public_scope_sequences.jsonl'):
            path = ROOT / name
            if path.exists():
                for line in path.read_text(encoding='utf-8').splitlines():
                    record = json.loads(line)
                    candidates = [record.get('text','')] + [e.get('text','') for e in record.get('events',[])]
                    self.assertFalse(fresh.intersection(t.strip().casefold() for t in candidates))


if __name__ == '__main__':
    unittest.main()

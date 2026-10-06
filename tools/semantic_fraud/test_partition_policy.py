"""Development-only data is explicit, never manufactured into a held-out test."""
import json
import tempfile
import unittest
from pathlib import Path

from build_public_corpus import build_rows
from train_pilot import load_corpus
from validate_corpus import validate


class PartitionPolicyTest(unittest.TestCase):
    def setUp(self):
        self.rows = [r for r in build_rows() if r['split'] != 'test']

    def test_default_rejects_missing_test(self):
        with self.assertRaises(ValueError):
            validate(self.rows)

    def test_explicit_development_only_validates_without_fabrication(self):
        result = validate(self.rows, required_splits=('train', 'dev'))
        self.assertEqual(result['splits'], {'train': 54, 'dev': 18})
        self.assertNotIn('test', result['splits'])

    def test_development_only_rejects_test_and_unsupported_policy(self):
        with self.assertRaises(ValueError):
            validate(build_rows(), required_splits=('train', 'dev'))
        with self.assertRaises(ValueError):
            validate(self.rows, required_splits=('train',))

    def test_loader_requires_explicit_partition_policy(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'corpus.jsonl'
            path.write_text('\n'.join(json.dumps(r) for r in self.rows), encoding='utf-8')
            with self.assertRaises(ValueError):
                load_corpus(path)
            self.assertEqual(load_corpus(path, required_splits=('train', 'dev')), self.rows)

    def test_development_policy_keeps_family_leak_guard(self):
        self.rows[1]['split'] = 'dev'
        with self.assertRaises(ValueError):
            validate(self.rows, required_splits=('train', 'dev'))


if __name__ == '__main__':
    unittest.main()

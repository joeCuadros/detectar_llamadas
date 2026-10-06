"""Integrity checks only: authored expectations are not human-validated fraud truth."""
import hashlib
import json
from pathlib import Path
import unittest

PATH = Path(__file__).with_name("semantic_context_challenge.jsonl")
FROZEN_SHA256 = "b56a9d37a1f4d5d18790d4e628af66fce288e0441e4647ed28c7141c3ad916b7"


class SemanticContextChallengeTest(unittest.TestCase):
    def test_frozen_mixed_scope_batch(self):
        path = PATH.with_name("semantic_scope_mixed_challenge.jsonl")
        self.assertEqual(hashlib.sha256(path.read_bytes()).hexdigest(),
                         "063451d893d19d2dc58a657f62d66585b455bb3e2e8c6cbdd96833022c9a8df0")
        rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]
        self.assertEqual(len(rows), 16)
        self.assertEqual(len({r["id"] for r in rows}), 16)
        self.assertEqual(sum(r["expected_behavior_concern"] for r in rows), 8)
        self.assertTrue(all(r["split"] == "development_unreviewed" for r in rows))

    def test_frozen_bytes(self):
        self.assertEqual(hashlib.sha256(PATH.read_bytes()).hexdigest(), FROZEN_SHA256)

    def test_balance_and_explicit_development_status(self):
        rows = [json.loads(line) for line in PATH.read_text(encoding="utf-8").splitlines()]
        self.assertEqual(len(rows), 24)
        self.assertEqual(len({r["id"] for r in rows}), 24)
        self.assertEqual(len({r["text"] for r in rows}), 24)
        self.assertEqual(sum(r["expected_behavior_concern"] for r in rows), 12)
        for row in rows:
            self.assertIs(type(row["expected_behavior_concern"]), bool)
            self.assertEqual(row["split"], "development_unreviewed")
            self.assertTrue(row["text"].strip())
            self.assertNotIn("fraud_probability", row)
            self.assertNotIn("fraud_truth", row)


if __name__ == "__main__":
    unittest.main()

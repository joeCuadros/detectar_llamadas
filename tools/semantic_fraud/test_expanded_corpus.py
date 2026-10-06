"""Contracts for the NEW synthetic development expansion, not model accuracy."""
import hashlib
import json
from pathlib import Path
import unittest
from build_expanded_corpus import build_rows, validate_development, HERE, STYLES
from validate_corpus import load_rows

class ExpandedCorpusTest(unittest.TestCase):
    def setUp(self):
        self.rows = build_rows()

    def test_structural_validator_and_size(self):
        report = validate_development(self.rows)
        self.assertEqual(report["records"], 512)
        self.assertEqual(report["families"], 64)
        self.assertEqual(report["splits"], {"train": 384, "dev": 128})
        self.assertGreaterEqual(len({r["text"] for r in self.rows}), 200)

    def test_persisted_bytes_are_generated(self):
        path = HERE / "public_synthetic_corpus_v2.jsonl"
        self.assertEqual(load_rows(path), self.rows)
        expected = "".join(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n" for r in self.rows).encode("utf-8")
        self.assertEqual(path.read_bytes(), expected)

    def test_original_corpus_disjoint_and_frozen(self):
        path = HERE / "public_synthetic_corpus.jsonl"
        self.assertEqual(hashlib.sha256(path.read_bytes()).hexdigest(), "1ccbd23e993ee2ee7c68911aa6fac2673417026a530a96a70742a841afa4afd5")
        original = load_rows(path)
        self.assertFalse({r["id"] for r in original} & {r["id"] for r in self.rows})
        self.assertFalse({r["text"] for r in original} & {r["text"] for r in self.rows})

    def test_all_four_actions_balanced_in_each_split(self):
        actions = ["REQUEST_CREDENTIAL", "REQUEST_CODE", "REQUEST_MONEY", "REQUEST_REMOTE_ACCESS"]
        for split, expected in (("train", 24), ("dev", 8)):
            for label in actions:
                self.assertEqual(sum(label in r["labels"] for r in self.rows if r["split"] == split), expected)

    def test_template_buckets_and_revisions_do_not_leak(self):
        for bucket, *_ in STYLES:
            group = [r for r in self.rows if r["family"].startswith(f"v2_{bucket}_")]
            self.assertEqual(len(group), 32)
            self.assertEqual(len({r["split"] for r in group}), 1)
        by_id = {r["id"]: r for r in self.rows}
        for row in self.rows:
            previous = row["source"]["revision_of"]
            if previous:
                self.assertEqual(by_id[previous]["family"], row["family"])
                self.assertEqual(by_id[previous]["split"], row["split"])

    def test_hard_negatives_and_damaged_verbs_never_become_requests(self):
        for row in self.rows:
            if row["source"]["variant"] in ("hard_negative", "prefix", "perturbation"):
                self.assertFalse(any(x.startswith("REQUEST_") for x in row["labels"]))
            if row["source"]["variant"] == "perturbation":
                self.assertIn("ACTION_UNRESOLVED", row["labels"])

    def test_actor_purpose_and_sensitive_scope(self):
        purposes = {e["purpose"] for r in self.rows for e in r["reference_evidence"]}
        self.assertTrue({"authentication", "reference", "postal", "agreed_payment", "support"} <= purposes)
        actors = {e["actor"] for r in self.rows for e in r["reference_evidence"]}
        self.assertEqual(actors, {"ADDRESSEE", "SPEAKER", "THIRD_PARTY", "UNKNOWN"})
        for row in self.rows:
            self.assertIsNone(row["fraud_truth"])
            self.assertFalse(row["provenance"]["real_call"])
            for fact in row["reference_evidence"]:
                if fact["label"] == "SENSITIVE_MENTION":
                    self.assertEqual(fact["purpose"], "authentication")

    def test_no_test_and_default_validation_rejects_development_only(self):
        from validate_corpus import validate
        self.assertNotIn("test", {r["split"] for r in self.rows})
        with self.assertRaises(ValueError):
            validate(self.rows)

if __name__ == "__main__":
    unittest.main()

"""Behavior-first structural checks; no model performance claims."""
import copy
import unittest
from pathlib import Path

from build_public_corpus import build_rows
from validate_corpus import load_rows, validate

class CorpusTests(unittest.TestCase):
    def setUp(self):
        self.rows = build_rows()

    def rejected(self, rows):
        with self.assertRaises(ValueError):
            validate(rows)

    def test_authored_and_frozen_corpus_agree(self):
        path = Path(__file__).with_name("public_synthetic_corpus.jsonl")
        self.assertEqual(self.rows, load_rows(path))
        self.assertEqual(validate(self.rows)["records"], 90)
        self.assertEqual(validate(self.rows)["splits"], {"train": 54, "dev": 18, "test": 18})

    def test_duplicate_id_rejected(self):
        self.rejected(self.rows + [copy.deepcopy(self.rows[0])])

    def test_family_split_leakage_rejected(self):
        self.rows[1]["split"] = "dev"
        self.rejected(self.rows)

    def test_cross_group_revision_rejected(self):
        self.rows[2]["source"]["revision_of"] = self.rows[-1]["id"]
        self.rejected(self.rows)

    def test_out_of_bounds_span_rejected(self):
        self.rows[0]["reference_evidence"][0]["end"] = len(self.rows[0]["text"]) + 1
        self.rejected(self.rows)

    def test_span_text_mismatch_rejected(self):
        self.rows[0]["reference_evidence"][0]["text"] = "invented words"
        self.rejected(self.rows)

    def test_request_actor_reported_or_unknown_rejected(self):
        for actor in ("THIRD_PARTY", "UNKNOWN", "SPEAKER"):
            rows = copy.deepcopy(self.rows)
            rows[0]["reference_evidence"][0]["actor"] = actor
            self.rejected(rows)

    def test_request_negation_not_current_demand(self):
        self.rows[0]["reference_evidence"][0]["modality"] = "NEGATED"
        self.rejected(self.rows)

    def test_request_object_mismatch_rejected(self):
        self.rows[0]["reference_evidence"][0]["object"] = "money"
        self.rejected(self.rows)

    def test_unresolved_not_observed_direct(self):
        self.rows[2]["reference_evidence"][0]["modality"] = "DIRECT"
        self.rejected(self.rows)

    def test_missing_label_support_rejected(self):
        self.rows[0]["labels"].append("SECRECY")
        self.rejected(self.rows)

    def test_real_fraud_truth_or_real_source_rejected(self):
        rows = copy.deepcopy(self.rows)
        rows[0]["fraud_truth"] = True
        self.rejected(rows)
        rows = copy.deepcopy(self.rows)
        rows[0]["provenance"]["real_call"] = True
        self.rejected(rows)

    def test_missing_field_and_unknown_label_rejected(self):
        rows = copy.deepcopy(self.rows)
        del rows[0]["provenance"]
        self.rejected(rows)
        rows = copy.deepcopy(self.rows)
        rows[0]["labels"] = ["CONFIRMED_FRAUD"]
        self.rejected(rows)

    def test_provenance_perturbation_consistency(self):
        self.rows[0]["source"]["kind"] = "synthetic_asr_perturbation"
        self.rejected(self.rows)

    def test_family_heldout_and_request_purpose_controls(self):
        self.assertEqual(len({r["family"] for r in self.rows if r["split"] == "test"}), 6)
        postal = next(r for r in self.rows if r["id"] == "postal_reference.0")
        self.assertIn("REQUEST_CODE", postal["labels"])
        self.assertNotIn("SENSITIVE_MENTION", postal["labels"])
        self.assertEqual(postal["reference_evidence"][0]["purpose"], "postal")
        broken = next(r for r in self.rows if r["id"] == "broken_password_asr.1")
        self.assertEqual(broken["labels"], ["ACTION_UNRESOLVED"])

if __name__ == "__main__":
    unittest.main()

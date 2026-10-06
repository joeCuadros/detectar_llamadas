"""Contract tests; no model weights, network or hardware required."""
import tempfile
import unittest
from pathlib import Path

import numpy as np

from asr_canary_probe import normalize_features, read_tokens, spanish_prompt, token_statistics, validate_features


class CanaryProbeTests(unittest.TestCase):
    def test_external_features_accept_batch_and_reject_incompatible_profiles(self):
        self.assertEqual(validate_features(np.ones((1, 5, 128), np.float32)).shape, (5, 128))
        for x in [np.ones((5, 80)), np.ones((5, 13)), np.ones((2, 5, 128)),
                  np.ones((5, 128), np.int8), np.full((5, 128), np.nan)]:
            with self.assertRaises(ValueError):
                validate_features(x)

    def test_normalization_matches_upstream_population_std(self):
        x = np.arange(640, dtype=np.float32).reshape(5, 128)
        expected = (x - x.mean(0)) / (x.std(0) + 1e-5)
        np.testing.assert_array_equal(normalize_features(x), expected)
        np.testing.assert_array_equal(normalize_features(np.ones((5, 128))), np.zeros((5, 128)))

    def test_token_probabilities_numerically_stable_and_not_calibrated(self):
        result = token_statistics(np.array([[[10000., 10001., 9999.]]]))
        self.assertEqual(result["id"], 1)
        self.assertAlmostEqual(result["probability_uncalibrated"], 1 / (1 + np.exp(-1) + np.exp(-2)))
        self.assertGreater(result["entropy_nats"], 0)
        with self.assertRaises(ValueError):
            token_statistics([float("inf")])

    def test_spanish_prompt_sets_both_languages_and_missing_token_fails(self):
        names = ["<|startofcontext|>", "<|startoftranscript|>", "<|emo:undefined|>", "<|es|>",
                 "<|pnc|>", "<|nopnc|>", "<|noitn|>", "<|notimestamp|>", "<|nodiarize|>",
                 "<|endoftext|>"]
        tokens = dict(enumerate(names))
        prompt, eos = spanish_prompt(tokens)
        self.assertEqual(prompt[3:5], [3, 3])
        self.assertEqual(eos, 9)
        self.assertEqual(len(prompt), 9)
        with self.assertRaises(KeyError):
            spanish_prompt({0: "<|startofcontext|>"})

    def test_token_map_duplicate_ids_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / "tokens.txt"
            path.write_text("hello 0\nworld 0\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                read_tokens(path)


if __name__ == "__main__":
    unittest.main()

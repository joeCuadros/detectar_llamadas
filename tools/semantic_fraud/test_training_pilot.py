"""Repeatable objective contracts; core tests need only Python's stdlib.

Run: python -m unittest discover -s tools/semantic_fraud -p test_training_pilot.py -v
The installed SetFit sampler test is skipped when research dependencies are absent.
"""
import importlib.util
import unittest

from train_pilot import modality_class, train_modality_phases


class ModalityObjectiveTest(unittest.TestCase):
    def test_same_object_direct_and_advice_are_negative_pair(self):
        self.assertNotEqual(
            modality_class(['REQUEST_CREDENTIAL', 'SENSITIVE_MENTION']),
            modality_class(['ADVICE', 'SENSITIVE_MENTION']),
        )
        self.assertNotEqual(
            modality_class(['REQUEST_CREDENTIAL', 'SENSITIVE_MENTION']),
            modality_class(['NEGATED_REQUEST', 'SENSITIVE_MENTION']),
        )

    def test_different_object_current_requests_intentionally_positive(self):
        self.assertEqual(modality_class(['REQUEST_CREDENTIAL']), modality_class(['REQUEST_MONEY']))

    def test_priority_and_other_class_are_explicit(self):
        self.assertEqual(modality_class(['REQUEST_CODE', 'ADVICE']), 0)
        self.assertEqual(modality_class(['ADVICE', 'NEGATED_REQUEST']), 1)
        self.assertEqual(modality_class(['NEGATED_REQUEST', 'REPORTED_REQUEST']), 2)
        self.assertEqual(modality_class(['REPORTED_REQUEST', 'ACTION_UNRESOLVED']), 3)
        self.assertEqual(modality_class(['ACTION_UNRESOLVED']), 4)
        self.assertEqual(modality_class([]), 5)
        self.assertEqual(modality_class(['SENSITIVE_MENTION']), 5)

    def test_scalar_embeddings_then_original_multilabel_head(self):
        owner = self
        class Model:
            multi_target_strategy = 'one-vs-rest'
        model = Model()
        texts, targets, modalities = ['direct', 'advice'], [[1, 0], [0, 1]], [0, 1]
        calls = []
        class Trainer:
            def train_embeddings(self, x, y):
                owner.assertIsNone(model.multi_target_strategy)
                owner.assertIs(x, texts)
                owner.assertIs(y, modalities)
                calls.append('embeddings')

            def train_classifier(self, x, y):
                owner.assertEqual(model.multi_target_strategy, 'one-vs-rest')
                owner.assertIs(x, texts)
                owner.assertIs(y, targets)
                calls.append('classifier')
        train_modality_phases(Trainer(), model, texts, targets, modalities)
        self.assertEqual(calls, ['embeddings', 'classifier'])
        self.assertEqual(model.multi_target_strategy, 'one-vs-rest')

    def test_embedding_exception_restores_strategy_without_training_head(self):
        class Model:
            multi_target_strategy = 'one-vs-rest'
        model = Model()
        class Trainer:
            def train_embeddings(self, x, y):
                raise RuntimeError('deliberate training interruption')

            def train_classifier(self, x, y):
                raise AssertionError('Head must not train after interrupted embeddings')
        with self.assertRaisesRegex(RuntimeError, 'deliberate training interruption'):
            train_modality_phases(Trainer(), model, [], [], [])
        self.assertEqual(model.multi_target_strategy, 'one-vs-rest')


@unittest.skipUnless(importlib.util.find_spec('setfit') is not None, 'Optional research SetFit dependency absent')
class InstalledSamplerContractTest(unittest.TestCase):
    def test_installed_scalar_sampler_uses_modality_not_shared_topic(self):
        from setfit.sampler import ContrastiveDataset
        texts = ['direct-credential', 'direct-money', 'advice-same-credential', 'negated-same-credential']
        labels = [
            ['REQUEST_CREDENTIAL', 'SENSITIVE_MENTION'], ['REQUEST_MONEY'],
            ['ADVICE', 'SENSITIVE_MENTION'], ['NEGATED_REQUEST', 'SENSITIVE_MENTION'],
        ]
        sampler = ContrastiveDataset(texts, [modality_class(x) for x in labels], multilabel=False, num_iterations=1)
        positives = {frozenset([p['sentence_1'], p['sentence_2']]) for p in sampler.pos_pairs}
        negatives = {frozenset([p['sentence_1'], p['sentence_2']]) for p in sampler.neg_pairs}
        self.assertIn(frozenset(texts[:2]), positives)
        self.assertIn(frozenset([texts[0], texts[2]]), negatives)
        self.assertIn(frozenset([texts[0], texts[3]]), negatives)


if __name__ == '__main__':
    unittest.main()

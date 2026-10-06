import unittest
from semantic_nli_probe import MODEL, REVISION, HYPOTHESES, routing, label_mapping, input_row, policy, ort_feed


class NliProbeTest(unittest.TestCase):
    def test_route_pinned(self):
        self.assertEqual(routing(MODEL, REVISION), (MODEL, REVISION))
        with self.assertRaises(ValueError): routing(MODEL, 'main')
        with self.assertRaises(ValueError): routing('unverified', REVISION)

    def test_exact_label_map(self):
        self.assertEqual(label_mapping({'0': 'entailment', '1': 'neutral', '2': 'contradiction'})[0], 'entailment')
        with self.assertRaises(ValueError): label_mapping({0: 'contradiction', 1: 'neutral', 2: 'entailment'})

    def test_labels_not_input_and_no_repair(self):
        self.assertEqual(input_row({'id': 'x', 'text': '  contra señal  ', 'expected': True}), ('x', '  contra señal  '))
        with self.assertRaises(ValueError): input_row({'id': 'x', 'text': ''})

    def test_rival_and_unknown_no_spans(self):
        scores = {k: {'entailment': .05, 'neutral': .9, 'contradiction': .05} for k in HYPOTHESES}
        scores['coercion'] = {'entailment': .8, 'neutral': .1, 'contradiction': .1}
        result = policy(scores)
        self.assertTrue(result['behavior_concern_hypothesis'])
        self.assertIsNone(result['semantic_field_spans'])
        scores['reported'] = {'entailment': .8, 'neutral': .1, 'contradiction': .1}
        self.assertFalse(policy(scores)['behavior_concern_hypothesis'])

    def test_invalid_scores(self):
        with self.assertRaises(ValueError): policy({})
        scores = {k: {'entailment': float('nan'), 'neutral': .5, 'contradiction': .5} for k in HYPOTHESES}
        with self.assertRaises(ValueError): policy(scores)

    def test_ort_contract_no_unknown_inputs(self):
        from types import SimpleNamespace
        enc = [SimpleNamespace(ids=[1, 2], attention_mask=[1, 1], type_ids=[0, 0])]
        values = ort_feed([SimpleNamespace(name='input_ids', type='tensor(int64)'),
                           SimpleNamespace(name='attention_mask', type='tensor(int32)')], enc)
        self.assertEqual(str(values['input_ids'].dtype), 'int64')
        self.assertEqual(str(values['attention_mask'].dtype), 'int32')
        with self.assertRaises(ValueError): ort_feed([SimpleNamespace(name='hidden', type='tensor(float)')], enc)


if __name__ == '__main__': unittest.main()

import importlib.util
import json
import unittest
from tfidf_behavior_probe import validate_text, train, export_model, exported_scores, LABELS, MODALITIES

class TextBoundaryTest(unittest.TestCase):
    def test_text_not_repaired_or_truncated(self):
        self.assertEqual(validate_text('envíame contrafeña'), 'envíame contrafeña')
        for value in ('', ' ', None, True, 'a'*4097):
            with self.subTest(value=str(value)[:15]), self.assertRaises(ValueError):validate_text(value)

@unittest.skipUnless(importlib.util.find_spec('sklearn'), 'local research sklearn required')
class NumericalControlTest(unittest.TestCase):
    def rows(self):
        labels=[list(LABELS),['ADVICE'],['NEGATED_REQUEST'],['REPORTED_REQUEST'],['ACTION_UNRESOLVED'],[]]
        rows=[{'id':str(i),'split':'train','labels':value,'text':f'toy number {i} distinct words'} for i,value in enumerate(labels)]
        return rows+[{'id':'dev','split':'dev','labels':[],'text':'unseenmarkeronlydev'}]

    def test_export_json_serializable_numeric_parity(self):
        import numpy as np
        features,label_head,modal_head=train(self.rows())
        exported=export_model(features,label_head,modal_head,'abc')
        restored=json.loads(json.dumps(exported))
        x=features.transform(['toy number zero','no solicitud'])
        a,b=exported_scores(x,restored)
        np.testing.assert_allclose(a,label_head.predict_proba(x),atol=1e-12)
        np.testing.assert_allclose(b,modal_head.predict_proba(x),atol=1e-12)
        self.assertTrue(np.isfinite(a).all());self.assertTrue(np.isfinite(b).all())
        self.assertEqual(restored['labels'],list(LABELS))
        self.assertEqual(restored['modalities'],list(MODALITIES))
        self.assertFalse(restored['capabilities']['fraud_probability'])
        self.assertFalse(restored['capabilities']['actor_recipient_purpose'])
        self.assertFalse(restored['capabilities']['Android_tokenizer_parity'])

    def test_dev_text_does_not_enter_fitted_vocabulary(self):
        features,_,_=train(self.rows())
        word=features.transformer_list[0][1]
        self.assertNotIn('unseenmarkeronlydev',word.vocabulary_)

    def test_test_partition_and_missing_positive_support_rejected(self):
        rows=self.rows();rows[-1]['split']='test'
        with self.assertRaises(ValueError):train(rows)
        rows=self.rows();rows[0]['labels']=['REQUEST_CREDENTIAL']
        with self.assertRaises(ValueError):train(rows)

    def test_all_modalities_required(self):
        rows=[row for row in self.rows() if row['labels']!=[]]
        with self.assertRaises(ValueError):train(rows)

if __name__=='__main__':unittest.main()

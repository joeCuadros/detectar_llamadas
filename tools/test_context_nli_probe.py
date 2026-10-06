import math
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from context_nli_probe import cases, hypotheses, HYPOTHESES, validate_labels, softmax3, token_report, read_private, extract_private_body, MAX_PRIVATE_BYTES

class ContextNliTests(unittest.TestCase):
    def test_uniform_styles_preserve_default_cases_and_expected_labels(self):
        self.assertEqual(cases(),cases('detailed'))
        self.assertEqual(hypotheses(),HYPOTHESES)
        detailed,concise=cases('detailed'),cases('concise')
        self.assertEqual(len(detailed),len(concise))
        for a,b in zip(detailed,concise):
            self.assertEqual({k:v for k,v in a.items() if k!='hypothesis'},
                             {k:v for k,v in b.items() if k!='hypothesis'})
            self.assertEqual(b['hypothesis'],hypotheses('concise')[b['category']])
        self.assertEqual(hypotheses('concise')['credentials'],'Se pide que se comparta una contraseña o un código de verificación.')
        self.assertEqual(hypotheses('concise')['money'],'Se pide que se envíe dinero o se haga una transferencia.')
        with self.assertRaises(ValueError):hypotheses('per_case_tuning')
    def test_case_contract_and_semantic_contrasts(self):
        rows = cases(); by_id = {r['id']: r for r in rows}
        self.assertEqual(len(rows), len(by_id)); self.assertGreaterEqual(len(rows), 20)
        self.assertEqual(by_id['direct_password']['expected_label'], 'entailment')
        self.assertEqual(by_id['explicit_negation_credentials']['expected_label'], 'contradiction')
        self.assertEqual(by_id['dont_forget_password']['expected_label'], 'entailment')
        self.assertEqual(by_id['unfinished_fragment']['expected_label'], 'neutral')
        self.assertEqual(by_id['empty_input']['premise'], '')
        self.assertTrue(all(r['independent_evaluation_no_accumulation'] for r in rows if r['id'].startswith('revision_')))

    def test_hard_label_and_architecture_validation(self):
        config = SimpleNamespace(id2label={0:'entailment',1:'neutral',2:'contradiction'},num_labels=3,hidden_size=384,num_hidden_layers=6)
        validate_labels(config)
        config.id2label={0:'contradiction',1:'neutral',2:'entailment'}
        with self.assertRaises(ValueError): validate_labels(config)
        config.id2label={0:'LABEL_0',1:'LABEL_1',2:'LABEL_2'}
        with self.assertRaises(ValueError): validate_labels(config)

    def test_softmax_full_three_stable_not_fraud_probability(self):
        p=softmax3([1000,999,998]); self.assertAlmostEqual(sum(p),1)
        self.assertGreater(p[0],p[1]); self.assertGreater(p[1],p[2])
        for bad in ([1,2],[math.nan,0,1],[math.inf,0,1]):
            with self.assertRaises(ValueError): softmax3(bad)

    def test_truncation_boundary(self):
        self.assertFalse(token_report(256)['was_truncated'])
        self.assertTrue(token_report(257)['was_truncated'])
        with self.assertRaises(ValueError): token_report(-1)

    def test_private_size_cap_and_unicode(self):
        with tempfile.TemporaryDirectory() as directory:
            p=Path(directory)/'private.txt';p.write_text('No pido su contraseña.',encoding='utf-8')
            self.assertEqual(read_private(p),'No pido su contraseña.')
            p.write_bytes(b'x'*(MAX_PRIVATE_BYTES+1))
            with self.assertRaises(ValueError): read_private(p)

    def test_export_header_excluded_without_asr_word_repair(self):
        body, metadata=extract_private_body('Whisper base/es; incompleta=true\r\n[Advertencia]\r\n\r\nni contra señal\r\nsegunda línea')
        self.assertEqual(body,'ni contra señal\nsegunda línea')
        self.assertTrue(metadata['app_header_excluded_from_model_input'])
        self.assertFalse(metadata['asr_words_corrected'])
        original='Una conversación\n\nOtra parte'
        body, metadata=extract_private_body(original)
        self.assertEqual(body,original)
        self.assertFalse(metadata['app_header_excluded_from_model_input'])

if __name__=='__main__': unittest.main()

import hashlib
import json
from pathlib import Path
import tempfile
from unittest.mock import patch
import sys
import gliner_scope_probe
import unittest
from gliner_scope_probe import validate_candidates, validate_review_gate, extract_one, FIELDS, schema_for_anchor

class ProbeContractTest(unittest.TestCase):
    def test_exact_empty_dict_is_abstention_all_unknown(self):
        result = validate_candidates('Hola', {})
        self.assertEqual(len(result), 1)
        self.assertEqual(set(result[0]), set(FIELDS))
        self.assertTrue(all(value == {'status': 'UNKNOWN', 'candidates': []} for value in result[0].values()))
        for invalid in (None, [], '', {'unexpected': []}, {'interaction': None}):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                validate_candidates('Hola', invalid)

    def test_anchor_order_is_explicit_and_keeps_same_field_descriptions(self):
        speaker = schema_for_anchor('speaker')['interaction']
        action = schema_for_anchor('action')['interaction']
        self.assertTrue(speaker[0].startswith('speaker::'))
        self.assertTrue(action[0].startswith('action::'))
        self.assertEqual(set(speaker), set(action))
        with self.assertRaises(ValueError): schema_for_anchor('recipient')

    def test_missing_fields_preserve_unknown(self):
        result = validate_candidates('Hola', {'interaction': [{}]})
        self.assertEqual(set(result[0]), set(FIELDS))
        self.assertTrue(all(x['status'] == 'UNKNOWN' for x in result[0].values()))

    def test_literal_span_stays_unconfirmed(self):
        result = validate_candidates('Ana habla', {'interaction': [{'speaker': {'text':'Ana','start':0,'end':3,'confidence':.8}}]})
        self.assertEqual(result[0]['speaker']['status'], 'UNCONFIRMED_MODEL_CANDIDATE')
        self.assertEqual(result[0]['recipient']['status'], 'UNKNOWN')
        self.assertEqual(result[0]['actor']['status'], 'UNKNOWN')

    def test_actor_and_speaker_are_separate_unconfirmed_spans(self):
        text = 'Ana pide a Luis pagar'
        result = validate_candidates(text, {'interaction': [{'speaker': {'text': 'Ana', 'start': 0, 'end': 3, 'confidence': .9}, 'actor': {'text': 'Luis', 'start': 11, 'end': 15, 'confidence': .8}}]})
        self.assertEqual(result[0]['actor']['candidates'][0]['text'], 'Luis')
        self.assertEqual(result[0]['speaker']['candidates'][0]['text'], 'Ana')
        self.assertEqual(result[0]['actor']['status'], 'UNCONFIRMED_MODEL_CANDIDATE')

    def test_existing_output_rejected_before_loading_or_inference(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'existing.json'; path.write_text('preserve')
            argv = ['probe', '--model-receipt', 'unused.json', '--output', str(path), '--sanity']
            with patch.object(sys, 'argv', argv), patch.object(gliner_scope_probe, 'load_local_model') as load:
                with self.assertRaises(SystemExit): gliner_scope_probe.main()
                load.assert_not_called()
            self.assertEqual(path.read_text(), 'preserve')

    def test_fabricated_invalid_spans_scores_rejected(self):
        for change in ({'text':'otra'}, {'start':True}, {'end':100}, {'confidence':True}, {'confidence':float('nan')}, {'confidence':1.1}):
            span = dict(text='Ana',start=0,end=3,confidence=.9)
            span.update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                validate_candidates('Ana habla', {'interaction':[{'speaker':span}]})

    def test_unknown_fields_and_scalar_labels_rejected(self):
        for result in ({'interaction':[{'risk':'fraud'}]}, {'interaction':[{'modality':'CURRENT_REQUEST'}]}, {'fraud':.9}):
            with self.assertRaises(ValueError): validate_candidates('hola', result)

    def test_gate_requires_every_matching_review_and_corpus_hash(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/'lot.jsonl'; path.write_text('synthetic')
            rows=[{'id':'a','review_hash':'abc'}]
            receipt=dict(corpus_sha256=hashlib.sha256(path.read_bytes()).hexdigest(),human_response_ids=['human-1'],items=[dict(id='a',review_hash='abc',decision='APPROVED',review_scope='semantic_fields_only')])
            validate_review_gate(rows,path,receipt)
            for key,value in [('items',[]),('human_response_ids',[]),('corpus_sha256','other')]:
                bad=receipt.copy();bad[key]=value
                with self.assertRaises(ValueError):validate_review_gate(rows,path,bad)
            receipt['items'][0]['review_hash']='other'
            with self.assertRaises(ValueError):validate_review_gate(rows,path,receipt)

    def test_schema_token_overflow_rejected_before_forward(self):
        class Encoded: input_ids=list(range(513))
        class Processor:
            def _transform_record(self, record, max_len):
                self.max_len=max_len;return Encoded()
        class Model:
            processor=Processor()
            def _json_schema(self,schema):return schema
            def _build_schema_dicts_and_metadata(self,schemas):return schemas,None
            def extract_json(self,*args,**kwargs):raise AssertionError('must not infer overflow')
        with self.assertRaisesRegex(ValueError,'overflow'):extract_one(Model(),'texto')

if __name__=='__main__':unittest.main()




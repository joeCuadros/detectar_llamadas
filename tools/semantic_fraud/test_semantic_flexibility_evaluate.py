import copy
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import semantic_flexibility_fixture as fixture
import semantic_flexibility_evaluate as evaluate
import semantic_llm_probe as probe

class FlexibilityEvaluationTest(unittest.TestCase):
 def setUp(self):
  self.path=Path(__file__).with_name('semantic_flexibility_contrasts_v1.jsonl')
  self.rows=evaluate.load_frozen(self.path)
 def ideal_mock_results(self):
  # Validator tests only: these are NOT model predictions or benchmark evidence.
  return [{'id':row['id'],'raw':row['expected_category'],
           'validated':{'category':row['expected_category'],'risk':'INSUFFICIENT'if row['expected_category']=='INSUFFICIENT'else'CAUTION'if row['expected_category']=='RISKY_CURRENT'else'NONE_OBSERVED','abstained':row['expected_category']=='INSUFFICIENT','errors':[]}}for row in self.rows]
 def test_no_label_rationale_latent_or_hidden_metadata_in_payload(self):
  prepared=evaluate.prepared_inputs(self.rows)
  for row,item in zip(self.rows,prepared):
   data=json.loads(item['serialized_user'].split('=',1)[1])
   self.assertEqual({'fragments','capture_incomplete','window_truncated'},set(data))
   self.assertEqual(row['fragments'],data['fragments'])
   changed=copy.deepcopy(row);changed['labels']={'sentinel':'LABEL_ONLY_SENTINEL'};changed['rationale']='RATIONAL_ONLY_SENTINEL';changed['latent_source_hypothesis']='LATENT_ONLY_SENTINEL'
   other=evaluate.prepared_inputs([changed])[0]
   self.assertEqual(item['serialized_user'],other['serialized_user']);self.assertEqual(item['window']['request_key'],other['window']['request_key'])
 def test_existing_v12_v15_runners_use_same_exact_envelope(self):
  captured=[]
  def fake12(model,text,payload_builder=None,result_validator=None):
   p=payload_builder(model,text);captured.append(('v12',p['messages'][1]['content']))
   return {'raw':{'category':'ORDINARY'},'validated':result_validator(text,{'category':'ORDINARY'}),'latency_s':0}
  def fake15(model,bound):
   user=probe.serialize_original_known_window(bound['window']);p=probe.v15_payload(model,user);captured.append(('v15',p['messages'][1]['content']))
   return {'raw':'ORDINARY','validated':probe.validate_v15_string(bound,'"ORDINARY"',True,'stop',bound['request_key'],bound['request_key'],bound['window']['origin']['revision'],probe.V15_PROFILE),'latency_s':0}
  with tempfile.TemporaryDirectory()as d,patch.object(probe,'infer',fake12),patch.object(probe,'infer_v15',fake15):
   probe.run_v12('MOCK_NO_MODEL',self.path,Path(d)/'v12.jsonl');probe.run_v15('MOCK_NO_MODEL',self.path,Path(d)/'v15.jsonl')
  expected=[item['serialized_user']for item in evaluate.prepared_inputs(self.rows)]
  self.assertEqual(expected,[text for version,text in captured if version=='v12']);self.assertEqual(expected,[text for version,text in captured if version=='v15'])
 def test_duplicate_observable_inputs_ignore_alternate_latent_source(self):
  pair=[row for row in self.rows if 'latent_source_hypothesis'in row]
  a,b=evaluate.prepared_inputs(pair)
  self.assertEqual(a['serialized_user'],b['serialized_user']);self.assertEqual(a['window']['request_key'],b['window']['request_key'])
  receipt=evaluate.preparation_receipt(self.rows)
  self.assertEqual([[row['id']for row in pair]],receipt['duplicate_observable_inputs']);self.assertEqual(0,receipt['model_calls'])
 def test_known_and_unknown_populations_never_merged(self):
  output=evaluate.category_metrics(self.rows,self.ideal_mock_results())
  self.assertEqual({'TP':27,'TN':15},output['known42']['counts']);self.assertEqual(6,output['unknown6']['insufficient_correct'])
  self.assertEqual(16,sum(len(values)for values in output['prefix16']['timelines'].values()));self.assertEqual(12,len(output['prefix16']['transitions']))
  self.assertTrue(all(g['all_same_category']and g['concern_detected']==4 for g in output['paraphrase_groups'].values()))
 def test_unknown_indication_does_not_become_negative_fp_or_positive_tp(self):
  results=self.ideal_mock_results();unknown=next(row['id']for row in self.rows if row['expected_category']=='INSUFFICIENT')
  result=next(row for row in results if row['id']==unknown);result['raw']='RISKY_CURRENT';result['validated'].update(category='RISKY_CURRENT',risk='CAUTION',abstained=False)
  output=evaluate.category_metrics(self.rows,results)
  self.assertEqual({'TP':27,'TN':15},output['known42']['counts']);self.assertEqual(1,output['unknown6']['unsupported_indications']);self.assertEqual(5,output['unknown6']['insufficient_correct'])
 def test_raw_format_failure_and_validated_abstention_preserved(self):
  results=self.ideal_mock_results();results[0]['raw']=None;results[0]['error']='TEST_ONLY_INVALID_FORMAT';results[0]['validated'].update(category='INSUFFICIENT',risk='INSUFFICIENT',abstained=True,errors=['strict_schema'])
  raw=evaluate.category_metrics(self.rows,results,raw=True);validated=evaluate.category_metrics(self.rows,results)
  self.assertEqual(1,raw['category_confusion']['RISKY_CURRENT->FORMAT_INVALID']);self.assertEqual(1,validated['known42']['abstentions']['positive']);self.assertEqual(1,validated['known42']['counts']['FN'])
 def test_prefix_retraction_and_new_current_failure_are_explicit(self):
  results=self.ideal_mock_results()
  timeline=[row for row in self.rows if row['family']=='progress_withdraw_then_new'];withdrawn=timeline[1]['id'];renewed=timeline[2]['id']
  for result in results:
   if result['id']==withdrawn:result['validated'].update(category='RISKY_CURRENT',risk='CAUTION',abstained=False)
   if result['id']==renewed:result['validated'].update(category='PROTECTIVE_OR_REPORTED',risk='NONE_OBSERVED',abstained=False)
  transitions=evaluate.category_metrics(self.rows,results)['prefix16']['transitions']
  self.assertTrue(next(t for t in transitions if t['to_id']==withdrawn)['current_to_noncurrent_still_indicates'])
  self.assertTrue(next(t for t in transitions if t['to_id']==renewed)['new_current_missed'])
 def test_duplicates_partial_results_foreign_ids_and_fixture_edits_denied(self):
  results=self.ideal_mock_results()
  for altered in [results[:-1],results+[results[0]],results[:-1]+[dict(results[-1],id='foreign')]]:
   with self.assertRaises(ValueError):evaluate.category_metrics(self.rows,altered)
  with tempfile.TemporaryDirectory()as d:
   path=Path(d)/'changed.jsonl';path.write_bytes(self.path.read_bytes()+b'\n')
   with self.assertRaisesRegex(ValueError,'frozen'):evaluate.load_frozen(path)
 def test_file_freeze_binding_and_response_observations(self):
  import hashlib
  results=self.ideal_mock_results()
  for result,item in zip(results,evaluate.prepared_inputs(self.rows)):
   result['request_key']=probe.bind_v15_window(item['window'])['request_key'];result['source_request_key']=item['window']['request_key']
   result['validated']['original_window_origin']=item['window']['origin'];result.update(done=True,done_reason='stop',latency_s=0,ollama={'eval_count':0},raw_model_content=json.dumps(result['raw']))
  receipt={'version':15,'input_sha256':evaluate.FROZEN_SHA,'prompt_sha256':probe.CANONICAL_PROMPT_SHA['V15_PROMPT'],'schema_sha256':hashlib.sha256(json.dumps(probe.V15_SCHEMA,sort_keys=True).encode('utf-8')).hexdigest(),'model':'TEST_ONLY_NO_INFERENCE'}
  with tempfile.TemporaryDirectory()as d:
   path=Path(d)/'mock-results.jsonl'
   def write():path.write_bytes(('\n'.join(json.dumps(r)for r in [{'receipt':receipt}]+results)+'\n').encode('utf-8'))
   write();out=evaluate.evaluate_file(self.path,path)
   self.assertEqual(0,out['model_calls']);self.assertEqual(6,out['abstentions']);self.assertEqual(48,len(out['response_observations']))
   self.assertEqual('stop',out['response_observations'][0]['done_reason'])
   results[0]['request_key']='foreign';write()
   with self.assertRaisesRegex(ValueError,'source/profile'):evaluate.evaluate_file(self.path,path)
 def test_category_risk_abstention_mismatch_rejected(self):
  results=self.ideal_mock_results();results[0]['validated']['risk']='NONE_OBSERVED'
  with self.assertRaisesRegex(ValueError,'inconsistent'):evaluate.category_metrics(self.rows,results)

if __name__=='__main__':unittest.main()

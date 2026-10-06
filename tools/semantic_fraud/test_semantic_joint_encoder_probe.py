import copy
import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
import semantic_joint_encoder_probe as p

class FakeTokenizer:
 cls_token_id=0
 sep_token_id=2
 def __call__(self,text,add_special_tokens=True,truncation=False,padding=False):
  assert add_special_tokens is True and truncation is False and padding is False
  return {'input_ids':[0]+[ord(c)+3 for c in text]+[2]}
 def __init__(self):self.seen=[]
 def encode(self,text,add_special_tokens=False,truncation=False):
  assert add_special_tokens is False and truncation is False
  self.seen.append(text);return [ord(c)+3 for c in text]
 def build_inputs_with_special_tokens(self,body):return [0]+body+[2]

class JointEncoderDataTest(unittest.TestCase):
 def setUp(self):self.source=Path(__file__).with_name('behavior_challenge_clauses.jsonl');self.rows=p.read_authored80(self.source)
 def test_exact_fixed_family_partition_inventory(self):
  split=p.freeze_split(self.rows)
  self.assertEqual([48,16,16],[split[name]['rows']for name in ('train','validation','diagnostic')])
  self.assertEqual(4,split['train']['concern_loss_masked']);self.assertEqual(24,split['train']['concern_authored']['positive'])
  self.assertTrue(all(split['train']['modality'][modality]>0 for modality in p.MODALITIES))
  self.assertEqual(12,sum(row['modality']=='CURRENT_REQUEST'and not row['expected_behavior_concern']for row in self.rows))
  self.assertEqual(52,sum(row['modality']=='CURRENT_REQUEST'for row in self.rows))
  groups=[set(split[name+'_ids'])for name in ('train','validation','diagnostic')]
  self.assertFalse(groups[0]&groups[1]or groups[0]&groups[2]or groups[1]&groups[2])
  self.assertEqual(split,p.freeze_split(list(self.rows)))
 def test_uncertain_concern_mask_and_current_legitimate_negative(self):
  unknown=next(row for row in self.rows if row['modality']=='UNRESOLVED');self.assertEqual(0,p.label_targets(unknown)['concern_loss_mask'])
  legitimate=next(row for row in self.rows if row['modality']=='CURRENT_REQUEST'and not row['expected_behavior_concern'])
  self.assertEqual({'modality_target':0,'concern_target':0,'concern_loss_mask':1},p.label_targets(legitimate))
  with self.assertRaises(ValueError):p.label_targets(dict(legitimate,modality='DIRECT'))
 def test_family_source_aliases_and_schema_edits_denied(self):
  rows=copy.deepcopy(self.rows);rows[-1]['family']='UNANNOTATED_FAMILY'
  with self.assertRaises(ValueError):p.freeze_split(rows)
  rows=copy.deepcopy(self.rows);train=next(r for r in rows if r['family']in p.TRAIN_FAMILIES);dev=next(r for r in rows if r['family']in p.VALIDATION_FAMILIES);dev['text']=train['text']
  with self.assertRaisesRegex(ValueError,'alias'):p.freeze_split(rows)
  rows=copy.deepcopy(self.rows)
  for row in rows:
   if row['family']=='third_party_statement':row['modality']='CURRENT_REQUEST'
  with self.assertRaisesRegex(ValueError,'positive TRAIN'):p.freeze_split(rows)
  with tempfile.TemporaryDirectory()as d:
   file=Path(d)/'other.jsonl';file.write_bytes(self.source.read_bytes()+b'\n')
   with self.assertRaisesRegex(ValueError,'frozen'):p.read_authored80(file)
 def test_tokenizer_never_receives_labels_family_id_or_why(self):
  t=FakeTokenizer();row=copy.deepcopy(self.rows[0]);row['why']='HIDDEN_RATIONALE';row['family']='HIDDEN_FAMILY';row['id']='HIDDEN_ID'
  a=p.prepare_example(t,row);self.assertEqual([row['text']],t.seen)
  row['modality']='UNRESOLVED';row['expected_behavior_concern']=False;t2=FakeTokenizer();b=p.prepare_example(t2,row)
  self.assertEqual(a['input_ids'],b['input_ids']);self.assertEqual(a['origin'],b['origin']);self.assertNotEqual(a['targets'],b['targets'])
 def test_unicode_whitespace_and_explicit_separator_structure(self):
  fragments=['  contra','se\u00f1as\n\U0001f600',''];t=FakeTokenizer();out=p.tokenize_whole_fragments(t,fragments)
  self.assertEqual(fragments,t.seen);self.assertEqual(fragments,out['origin']['original_fragments'])
  expected=[0]+[ord(c)+3 for c in fragments[0]]+[2]+[ord(c)+3 for c in fragments[1]]+[2]+[2]
  self.assertEqual(expected,out['input_ids']);self.assertEqual([1]*len(expected),out['attention_mask'])
 def test_whole_fragment_budget_no_128_crop_and_oversized_newest_unknown(self):
  out=p.tokenize_whole_fragments(FakeTokenizer(),['x'*400]);self.assertEqual(402,len(out['input_ids']))
  out=p.tokenize_whole_fragments(FakeTokenizer(),['old','x'*600,'latest'])
  self.assertEqual([2],out['selected_fragment_indices']);self.assertEqual([0,1],out['omitted_fragment_indices']);self.assertTrue(out['window_truncated'])
  out=p.tokenize_whole_fragments(FakeTokenizer(),['old','x'*511]);self.assertEqual('UNKNOWN_OVERSIZED_NEWEST',out['status']);self.assertIsNone(out['input_ids'])
  with self.assertRaises(ValueError):p.tokenize_whole_fragments(FakeTokenizer(),['x'],max_tokens=513)
 def test_gaps_and_components_are_not_flattened(self):
  for row in [{'fragments':['a','b'],'component_count':2},{'fragments':['a'],'coverage_issues':['gap']}]:
   with self.assertRaises(ValueError):p.source_fragments(row)
 def test_masked_pool_and_hypotheses_no_roles_or_fraud_probability(self):
  self.assertEqual([2.0,4.0],p.masked_mean_pool_python([[1,2],[3,6],[99,99]],[1,1,0]))
  result=p.hypothesis_from_heads(1,p.MODALITIES.index('UNRESOLVED'))
  self.assertTrue(result['uncertain']);self.assertTrue(result['raw_concern_indication']);self.assertNotIn('who',result);self.assertNotIn('probability',result)
  advice=p.hypothesis_from_heads(1,p.MODALITIES.index('ADVICE'));self.assertTrue(advice['raw_concern_indication']);self.assertTrue(advice['head_conflict'])
  with self.assertRaises(ValueError):p.hypothesis_from_heads(True,0)
 def test_plan_only_loader_and_last_blocks_deny_without_go(self):
  with self.assertRaisesRegex(RuntimeError,'GO'):p.local_encoder_load({'cache_path':'nonexistent'})
  with self.assertRaisesRegex(RuntimeError,'GO'):p.joint_module(None)
  with self.assertRaisesRegex(RuntimeError,'GO'):p.configure_last_two_blocks(None)
 def test_fake_cache_unigram_identity_manifest_no_weightload(self):
  with tempfile.TemporaryDirectory()as d:
   root=Path(d);(root/'config.json').write_bytes(json.dumps({'model_type':'bert','hidden_size':2}).encode('utf-8'))
   (root/'tokenizer.json').write_bytes(json.dumps({'model':{'type':'Unigram'},'normalizer':None}).encode('utf-8'));(root/'model.safetensors').write_bytes(b'FAKE_TEST_BYTES_NOT_MODEL')
   manifest=p.cache_manifest(root,verify_reference=False);self.assertEqual('Unigram',manifest['tokenizer_type']);self.assertTrue(manifest['no_weights_loaded'])
   with self.assertRaisesRegex(ValueError,'revision'):p.cache_manifest(root)
   (root/'tokenizer.json').write_bytes(json.dumps({'model':{'type':'WordPiece'}}).encode('utf-8'))
   with self.assertRaisesRegex(ValueError,'Unigram'):p.cache_manifest(root,verify_reference=False)

class JointEncoderExecutionGuardsTest(unittest.TestCase):
 def test_last2_guards_before_load_and_checkpoint_mismatch(self):
  with patch.object(p,'verify_last_two_plan')as verify,patch.object(p,'local_encoder_load')as loader:
   with self.assertRaisesRegex(RuntimeError,'GO'):p.run_last_two('missing','missing','missing')
   verify.assert_not_called();loader.assert_not_called()
  with self.assertRaisesRegex(RuntimeError,'GO'):p.load_control_heads(None,{'directory':'missing'})
  with tempfile.TemporaryDirectory()as d:
   root=Path(d);(root/'terminal-receipt.json').write_bytes(b'{}');(root/'final-control-heads.pt').write_bytes(b'FAKE')
   with self.assertRaisesRegex(ValueError,'pinned bytes'):p.baseline_checkpoint_identity(root)
 def test_last2_fixed_budget_without_test_selection(self):
  r=p.LAST2_RECIPE;self.assertEqual(60,r['epochs']*(48//r['batch_size']));self.assertEqual([10,11],r['trainable_encoder_blocks'])
  self.assertEqual(600,r['maximum_stage_wall_seconds']);self.assertEqual(0.00002,r['encoder_learning_rate']);self.assertEqual(0.0001,r['heads_learning_rate'])
  self.assertIn('no threshold',r['evaluation']);self.assertIn('reused exposed',r['evaluation'])
 def test_transformers5_callable_backend_without_legacy_builder(self):
  class Backend:
   cls_token_id=0;sep_token_id=2
   def encode(self,text,add_special_tokens=False,truncation=False):return [ord(c)+3 for c in text]
   def __call__(self,text,**kwargs):return {'input_ids':[0]+self.encode(text)+[2]}
  backend=Backend();self.assertFalse(hasattr(backend,'build_inputs_with_special_tokens'))
  self.assertEqual([0,100,2,101,2],p.tokenize_whole_fragments(backend,['a','b'])['input_ids'])
  class WrongBackend(Backend):
   def __call__(self,text,**kwargs):return {'input_ids':[0]+self.encode(text)+[2,2]}
  with self.assertRaisesRegex(ValueError,'layout'):p.tokenize_whole_fragments(WrongBackend(),['a'])
 def test_runner_denies_before_plan_or_load(self):
  with patch.object(p,'verify_approved_plan')as verify,patch.object(p,'local_encoder_load')as loader:
   with self.assertRaisesRegex(RuntimeError,'GO'):p.run_frozen_baseline('missing','missing','missing')
   verify.assert_not_called();loader.assert_not_called()
 def test_approved_receipt_tamper_and_bootstrap_identity(self):
  with tempfile.TemporaryDirectory()as d:
   path=Path(d)/'approved.json';material={'model_manifest':{'cache_path':'fake-not-loaded'},'model_revision':'fake','prototype_source_sha256':'source'}
   frozen=dict(material,receipt_sha256=p.sha_bytes(json.dumps(material,sort_keys=True).encode('utf-8')))
   path.write_bytes(json.dumps(frozen).encode('utf-8'))
   with patch.object(p,'plan_receipt',return_value=frozen):self.assertEqual(frozen,p.verify_approved_plan('fake',path))
   with patch.object(p,'plan_receipt',return_value=dict(frozen,prototype_source_sha256='changed')):
    with self.assertRaisesRegex(ValueError,'changed'):p.verify_approved_plan('fake',path)
   frozen['model_revision']='tampered';path.write_bytes(json.dumps(frozen).encode('utf-8'))
   with self.assertRaisesRegex(ValueError,'content mismatch'):p.verify_approved_plan('fake',path)
 def test_fixed_control_budget_and_independent_policy(self):
  recipe=p.PLAN['baseline'];self.assertEqual(180,recipe['epochs']*(48//recipe['batch_size']))
  self.assertEqual(180,recipe['maximum_optimizer_steps']);self.assertEqual(600,recipe['maximum_stage_wall_seconds'])
  self.assertEqual(2,p.PLAN['cpu_threads']);self.assertEqual('frozen',recipe['encoder'])
  self.assertIn('independent',p.PLAN['evaluation']['decision']);self.assertIn('never veto',p.PLAN['evaluation']['unknown_policy'])

class JointEncoderFakeMathTest(unittest.TestCase):
 def test_masked_concern_loss_cannot_teach_uncertain_safe(self):
  import torch
  torch.set_num_threads(2)
  logits={'concern_logits':torch.tensor([[9.,-9.],[-1.,1.]]),'modality_logits':torch.zeros(2,6)}
  a=p.joint_loss(logits,torch.tensor([0,1]),torch.tensor([5,0]),torch.tensor([0,1]))
  b=p.joint_loss(logits,torch.tensor([1,1]),torch.tensor([5,0]),torch.tensor([0,1]))
  self.assertEqual(a.item(),b.item())
  allmasked=p.joint_loss(logits,torch.tensor([0,0]),torch.tensor([5,5]),torch.tensor([0,0]))
  self.assertAlmostEqual(torch.log(torch.tensor(6.)).item(),allmasked.item())
 def test_fake_encoder_two_heads_and_padding_mask_no_pretrained_load(self):
  import torch
  torch.set_num_threads(2)
  class FakeEncoder(torch.nn.Module):
   def __init__(self):
    super().__init__();self.config=SimpleNamespace(hidden_size=2);self.marker=torch.nn.Parameter(torch.tensor([0.]));self.encoder=torch.nn.Module();self.encoder.layer=torch.nn.ModuleList([torch.nn.Linear(2,2)for _ in range(3)])
   def forward(self,input_ids,attention_mask):return SimpleNamespace(last_hidden_state=torch.stack([input_ids.float(),input_ids.float()*2],-1))
  encoder=FakeEncoder();model=p.joint_module(encoder,execution_authorized=True);model.train()
  self.assertFalse(encoder.training);self.assertFalse(encoder.marker.requires_grad)
  a=model(torch.tensor([[1,3,999]]),torch.tensor([[1,1,0]]));b=model(torch.tensor([[1,3,0]]),torch.tensor([[1,1,0]]))
  self.assertEqual((1,2),tuple(a['concern_logits'].shape));self.assertEqual((1,6),tuple(a['modality_logits'].shape))
  self.assertTrue(torch.equal(a['concern_logits'],b['concern_logits']));self.assertTrue(torch.equal(a['modality_logits'],b['modality_logits']))
  self.assertEqual([1,2],p.configure_last_two_blocks(model,execution_authorized=True))
  self.assertFalse(any(x.requires_grad for x in model.encoder.encoder.layer[0].parameters()))
  self.assertTrue(all(x.requires_grad for block in model.encoder.encoder.layer[1:]for x in block.parameters()))
  model.train();self.assertFalse(model.encoder.training);self.assertFalse(model.encoder.encoder.layer[0].training)
  self.assertTrue(all(block.training for block in model.encoder.encoder.layer[-2:]));self.assertTrue(model.concern.training);self.assertTrue(model.modality.training)
  model.eval();self.assertFalse(any(block.training for block in model.encoder.encoder.layer));self.assertFalse(model.concern.training)

if __name__=='__main__':unittest.main()

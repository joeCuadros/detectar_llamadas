import copy
import unittest
from unittest.mock import patch
import numpy as np
import semantic_offline_encoder_export as e

class ExportTests(unittest.TestCase):
 def test_go_guard_before_load(self):
  with patch.object(e,'verify_plan')as verify:
   with self.assertRaisesRegex(RuntimeError,'GO'):e.run('missing','missing')
   verify.assert_not_called()
 def test_exact_fp_gate_and_each_vector_cosine(self):
  reference={'token_states':np.array([[[1.,0.],[0.,1.],[999.,999.]]]),'masked_pool':np.array([[1.,1.]])};changed=copy.deepcopy(reference);changed['token_states'][0,2]=[-999,-999]
  self.assertTrue(e.compare(reference,changed,2)['passed']);changed['token_states'][0,1]=[1,0]
  self.assertFalse(e.compare(reference,changed,2,True)['passed'])
 def test_fp_and_quant_tolerances_are_different(self):
  a={'token_states':np.array([[[1.,2.]]]),'masked_pool':np.array([[1.,2.]])};b={k:v*1.001 for k,v in a.items()}
  self.assertFalse(e.compare(a,b,1)['passed']);self.assertTrue(e.compare(a,b,1,True)['passed'])
 def test_nonfinite_shapes_and_zero_vectors_rejected(self):
  a={'token_states':np.ones((1,2,3)),'masked_pool':np.ones((1,3))}
  for b in [dict(a,masked_pool=np.ones((1,4))),dict(a,masked_pool=np.full((1,3),np.nan)),dict(a,masked_pool=np.zeros((1,3)))]:
   with self.assertRaises(ValueError):e.compare(a,b,2)
 def test_masked_pool_ignores_padding(self):
  self.assertTrue(np.array_equal([[2.,4.]],e.pool_python(np.array([[[1.,2.],[3.,6.],[999.,999.]]]),[[1,1,0]])))
 def test_cross_length_valid_states_and_pool_gate(self):
  valid=np.array([[[1.,2.],[3.,4.]]]);reference={'token_states':np.concatenate([valid,np.full((1,30,2),999.)],1),'masked_pool':np.array([[2.,3.]])}
  for length in [128,512]:
   candidate={'token_states':np.concatenate([valid,np.full((1,length-2,2),-999.)],1),'masked_pool':np.array([[2.,3.]])}
   self.assertTrue(e.compare_length_invariance(reference,candidate,2)['passed'])
   self.assertTrue(e.compare_length_invariance(reference,candidate,2,True)['passed'])
   changed=copy.deepcopy(candidate);changed['token_states'][0,0]=[-1,-2]
   self.assertFalse(e.compare_length_invariance(reference,changed,2,True)['passed'])
   changed=copy.deepcopy(candidate);changed['masked_pool']*=-1
   self.assertFalse(e.compare_length_invariance(reference,changed,2,True)['passed'])
  with self.assertRaisesRegex(ValueError,'lacks observed'):e.compare_length_invariance(reference,dict(reference,token_states=valid[:,:1]),2)
 def test_frozen_export_recipe_and_no_failed_heads(self):
  self.assertEqual(['MatMul','Gather'],e.RECIPE['quant_ops']);self.assertFalse(e.RECIPE['dynamo']);self.assertEqual(17,e.RECIPE['opset']);self.assertEqual(600,e.RECIPE['maximum_wall_seconds']);self.assertEqual(3,e.RECIPE['warm_repetitions']);self.assertEqual(0.99,e.RECIPE['quant_min_cosine']);self.assertEqual(510,e.LONG_NEUTRAL.count('palabra'))
 def test_fixture_exact_originals_boundary_and_pad_only(self):
  class FakeBackend:
   cls_token_id=0;sep_token_id=2;pad_token_id=1
   def encode(self,text,**kwargs):return [8]*510 if text==e.LONG_NEUTRAL else [8,9,10]
   def __call__(self,text,**kwargs):return {'input_ids':[0]+(self.encode(text)if text else[])+[2]}
  fixtures=e.prepare_fixtures(FakeBackend());self.assertEqual(9,len(fixtures))
  for f in fixtures:
   self.assertEqual(f['source_sha256'],e.sha(f['source'].encode('utf-8')));self.assertEqual(f['length'],len(f['input_ids'][0]));self.assertEqual(f['valid_tokens'],sum(f['attention_mask'][0]));self.assertEqual([0,8,9,10,2],f['input_ids'][0][:5]if f['source']!=e.LONG_NEUTRAL else[0,8,9,10,2])
  long=[f for f in fixtures if f['source']==e.LONG_NEUTRAL][0];self.assertEqual(512,long['valid_tokens']);self.assertFalse(long['is_padding_stress'])
 def test_plan_content_tamper_before_cache_or_weightload(self):
  import tempfile,json
  from pathlib import Path
  with tempfile.TemporaryDirectory()as root:
   path=Path(root)/'bad.json';path.write_bytes(json.dumps({'receipt_sha256':'invalid'}).encode('utf-8'))
   with patch.object(e,'plan')as planner:
    with self.assertRaisesRegex(ValueError,'content mismatch'):e.verify_plan(path)
    planner.assert_not_called()

class QuantOnlyTests(unittest.TestCase):
 def test_quant_go_guard_before_verification(self):
  with patch.object(e,'verify_quant_only_plan')as verify:
   with self.assertRaisesRegex(RuntimeError,'GO'):e.run_quant_only('missing','missing')
   verify.assert_not_called()
 def test_quant_only_never_loads_torch_or_reexports(self):
  import inspect
  text=inspect.getsource(e.run_quant_only)
  for forbidden in ['import torch','AutoModel','AutoTokenizer','torch.onnx.export']:self.assertNotIn(forbidden,text)
  self.assertIn('per_channel=True',text);self.assertIn('costs[stage',text)
 def test_quant_plan_tamper_rejected_before_anchors(self):
  import tempfile,json
  from pathlib import Path
  with tempfile.TemporaryDirectory()as root:
   path=Path(root)/'bad.json';path.write_bytes(json.dumps({'receipt_sha256':'wrong'}).encode('utf-8'))
   with patch.object(e,'quant_only_plan')as planner:
    with self.assertRaisesRegex(ValueError,'content mismatch'):e.verify_quant_only_plan(path)
    planner.assert_not_called()
 def test_saved_fixture_guard_preserves_source_and_mask(self):
  class FakeBackend:
   pad_token_id=1;cls_token_id=0;sep_token_id=2
   def encode(self,text,**kwargs):return [8]*510 if text==e.LONG_NEUTRAL else [8,9,10]
   def __call__(self,text,**kwargs):return {'input_ids':[0]+(self.encode(text)if text else[])+[2]}
  fixtures=e.prepare_fixtures(FakeBackend());e.validate_saved_fixtures(fixtures)
  for action in ['text','mask','duplicate','missing']:
   bad=copy.deepcopy(fixtures)
   if action=='text':bad[0]['source']+=' '
   elif action=='mask':bad[0]['attention_mask'][0][-1]=1
   elif action=='duplicate':bad[1]['id']=bad[0]['id']
   else:bad.pop()
   with self.assertRaises(ValueError):e.validate_saved_fixtures(bad)
 def test_failure_receipt_retains_results_and_costs_without_model(self):
  import tempfile,json,sys,types
  # Keep native extension modules in the patch snapshot; unloading/reimporting
  # ONNX nanobind types is unsafe, unlike mocking the pure quantizer module.
  import onnx,onnxruntime
  from pathlib import Path
  fake=types.ModuleType('onnxruntime.quantization')
  def fail(*args,**kwargs):raise RuntimeError('fake quant failure')
  fake.quantize_dynamic=fail;fake.QuantType=types.SimpleNamespace(QInt8=3)
  fixture={'id':'unused'}
  with tempfile.TemporaryDirectory()as root:
   path=Path(root)/'fixtures.json';path.write_bytes(json.dumps([fixture]).encode('utf-8'))
   approved={'receipt_sha256':'fake','anchors':{'base-fp32.onnx':{'path':str(Path(root)/'fp.onnx')},'neutral-fixtures.json':{'path':str(path)}}}
   with patch.object(e,'verify_quant_only_plan',return_value=approved),patch.object(e,'validate_saved_fixtures'),patch.dict(sys.modules,{'onnxruntime.quantization':fake}):
    with self.assertRaisesRegex(RuntimeError,'fake quant'):e.run_quant_only('fake',root,True)
   out=next(Path(root).glob('encoder-quant-only-*'));receipt=json.loads((out/'stopped-receipt.json').read_text(encoding='utf-8'))
   self.assertEqual('quantization',receipt['stage']);self.assertIn('quantization_elapsed_at_stop',receipt['stage_costs_s']);self.assertIn('imports',receipt['stage_costs_s'])
   self.assertEqual({'results':[],'invariance':[]},json.loads((out/'numeric-results-before-failure.json').read_text(encoding='utf-8')))

class RowTests(unittest.TestCase):
 def test_go_guard(self):
  with patch.object(e,'verify_row_plan')as verify:
   with self.assertRaisesRegex(RuntimeError,'GO'):e.run_row_quant('missing','missing')
   verify.assert_not_called()
 def test_heterogeneous_rows_zero_and_batch_equivalence(self):
  w=np.array([[0.,0.,0.],[.001,-.0003,.0008],[10.,-3.,8.]],dtype=np.float32)
  q,s=e.quantize_word_rows(w,1);qq,ss=e.quantize_word_rows(w,3)
  self.assertTrue(np.array_equal(q,qq));self.assertTrue(np.array_equal(s,ss));self.assertTrue(np.array_equal(q[0],[0,0,0]));self.assertEqual(1.,s[0]);self.assertTrue(np.all(s>0))
  reconstruction=q.astype(np.float32)*s[:,None];self.assertTrue(np.all(np.abs(reconstruction-w)<=s[:,None]/2+1e-6))
  self.assertGreater(s[2]/s[1],9000)
 def test_round_ties_even_and_repeated_selected_ids(self):
  w=np.array([[127.,.5,1.5,-.5,-1.5],[0.,0.,0.,0.,0.]],dtype=np.float32)
  q,s=e.quantize_word_rows(w);self.assertEqual([127,0,2,0,-2],q[0].tolist())
  ids=np.array([[1,0,1,0]],dtype=np.int64);selected=q[ids].astype(np.float32)*s[ids][...,None]
  self.assertEqual((1,4,5),selected.shape);self.assertTrue(np.array_equal(selected[:,0],selected[:,2]));self.assertTrue(np.array_equal(selected[:,1],selected[:,3]))
 def test_shape_dtype_nonfinite_and_scale_underflow(self):
  for value in [np.ones(3,dtype=np.float32),np.empty((0,3),dtype=np.float32),np.ones((2,3),dtype=np.float64),np.array([[np.nan]],dtype=np.float32),np.array([[np.inf]],dtype=np.float32),np.array([[np.nextafter(np.float32(0),np.float32(1))]],dtype=np.float32)]:
   with self.assertRaises(ValueError):e.quantize_word_rows(value)
  with self.assertRaises(ValueError):e.quantize_word_rows(np.ones((2,3),dtype=np.float32),0)
 def tiny_graphs(self,shared=False):
  import onnx
  from onnx import helper as h,numpy_helper as nh,TensorProto as t
  w=np.array([[.1,-.2],[0,0],[10,-3]],dtype=np.float32);word=e.WORD_NAME;quant=word+'_quantized';scale=word+'_scale';zero=word+'_zero_point'
  nodes=[h.make_node('Gather',[quant,'ids'],['lookup_q'],name='wordGather',axis=0),h.make_node('DequantizeLinear',['lookup_q',scale,zero],['lookup_float'],name='wordDQ'),h.make_node('Identity',['lookup_float'],['out'],name='protected')]
  if shared:nodes.append(h.make_node('Identity',[scale],['shared_scale'],name='shared_scale_node'))
  init=[nh.from_array(np.zeros((3,2),dtype=np.uint8),quant),nh.from_array(np.array(.1,dtype=np.float32),scale),nh.from_array(np.array(128,dtype=np.uint8),zero),nh.from_array(np.ones((2,2),dtype=np.float32),'protected_position')]
  graph=h.make_graph(nodes,'tiny',[h.make_tensor_value_info('ids',t.INT64,[1,None])],[h.make_tensor_value_info('out',t.FLOAT,[1,None,2])],initializer=init)
  model=h.make_model(graph,opset_imports=[h.make_opsetid('',17)]);original=h.make_model(h.make_graph([],'original',[],[],initializer=[nh.from_array(w,word)]))
  return model,original
 def test_fake_graph_selected_dequant_and_nonword_bytes(self):
  model,original=self.tiny_graphs();before=e.initializer_hashes(model);audit=e.rewrite_word_rows(model,original,(3,2));after=e.initializer_hashes(model)
  self.assertEqual(before['protected_position'],after['protected_position']);self.assertTrue(audit['selected_only_dequant']);self.assertEqual(['Gather','Cast','Gather','Unsqueeze','Mul','Identity'],[n.op_type for n in model.graph.node]);self.assertEqual(['lookup_float'],list(model.graph.node[4].output))
  self.assertFalse(any(t.name==e.WORD_NAME+'_quantized'for t in model.graph.initializer))
 def test_shared_scale_not_deleted(self):
  model,original=self.tiny_graphs(True);before=e.initializer_hashes(model);audit=e.rewrite_word_rows(model,original,(3,2))
  self.assertIn(e.WORD_NAME+'_scale',audit['retained_shared_word_parameters']);self.assertEqual(before[e.WORD_NAME+'_scale'],e.initializer_hashes(model)[e.WORD_NAME+'_scale'])
 def test_topology_shared_table_or_wrong_shape_stops_before_mutation(self):
  from onnx import helper as h
  for mode in ['shared_table','wrong_scale','shape']:
   model,original=self.tiny_graphs()
   if mode=='shared_table':model.graph.node.append(h.make_node('Identity',[e.WORD_NAME+'_quantized'],['another'],name='other'))
   if mode=='wrong_scale':model.graph.node[1].input[1]='unknown_scale'
   digest=e.sha(model.SerializeToString())
   with self.assertRaises(ValueError):e.rewrite_word_rows(model,original,(4,2)if mode=='shape'else(3,2))
   self.assertEqual(digest,e.sha(model.SerializeToString()))
 def test_row_plan_tamper_before_anchor_read(self):
  import tempfile,json
  from pathlib import Path
  with tempfile.TemporaryDirectory()as root:
   path=Path(root)/'bad.json';path.write_bytes(json.dumps({'receipt_sha256':'wrong'}).encode('utf-8'))
   with patch.object(e,'row_plan')as planner:
    with self.assertRaisesRegex(ValueError,'content mismatch'):e.verify_row_plan(path)
    planner.assert_not_called()
 def test_runner_no_torch_requantize_or_reexport(self):
  import inspect
  text=inspect.getsource(e.run_row_quant)
  for value in ['import torch','AutoModel','quantize_dynamic','torch.onnx.export']:self.assertNotIn(value,text)
  self.assertIn('verify_row_plan(approved_path)',text);self.assertIn('stage_costs_s',text)

class HalfTests(unittest.TestCase):
 def test_go_guard_before_plan(self):
  with patch.object(e,'verify_half_plan')as verify:
   with self.assertRaisesRegex(RuntimeError,'GO'):e.run_half_storage('missing','missing')
   verify.assert_not_called()
 def test_half_rounding_zero_subnormal_underflow_are_explicit(self):
  w=np.array([[0.,1.,-2.],[2**-20,2**-30,-2**-30]],dtype=np.float32)
  h,report=e.store_word_half(w);self.assertEqual(np.float16,h.dtype);self.assertEqual(0.,h[0,0]);self.assertEqual(2,report['nonzero_rounded_to_zero_count']);self.assertEqual(1,report['half_subnormal_nonzero_count']);self.assertEqual(1,report['exact_zero_source_count']);self.assertTrue(np.isfinite(h).all())
  self.assertEqual(1.,e.store_word_half(np.array([[1.+2**-11]],dtype=np.float32))[0][0,0])
 def test_half_shape_nonfinite_dtype_overflow_rejected(self):
  for w in [np.ones(3,dtype=np.float32),np.empty((0,3),dtype=np.float32),np.ones((1,2),dtype=np.float64),np.array([[np.nan]],dtype=np.float32),np.array([[np.inf]],dtype=np.float32),np.array([[70000]],dtype=np.float32)]:
   with self.assertRaises(ValueError):e.store_word_half(w)
 def graph(self):
  from onnx import helper as h,numpy_helper as nh,TensorProto as t
  nodes=[h.make_node('Gather',[e.WORD_NAME,'ids'],['wordout'],name='wordGather',axis=0),h.make_node('Add',['wordout','position'],['out'],name='protectedAdd')]
  init=[nh.from_array(np.array([[.1,-.2],[0,0],[10,-3]],dtype=np.float32),e.WORD_NAME),nh.from_array(np.ones((2,),dtype=np.float32),'position')]
  return h.make_model(h.make_graph(nodes,'authored',[h.make_tensor_value_info('ids',t.INT64,[1,None])],[h.make_tensor_value_info('out',t.FLOAT,[1,None,2])],initializer=init),opset_imports=[h.make_opsetid('',17)])
 def test_fake_graph_cast_selected_only_all_other_bytes_unchanged(self):
  from onnx import TensorProto as t
  model=self.graph();before=e.initializer_hashes(model);protected=model.graph.node[1].SerializeToString();audit=e.rewrite_word_half(model,(3,2));after=e.initializer_hashes(model)
  self.assertEqual(before['position'],after['position']);self.assertEqual(protected,model.graph.node[2].SerializeToString());self.assertEqual(['Gather','Cast','Add'],[n.op_type for n in model.graph.node]);self.assertEqual(['wordout'],list(model.graph.node[1].output));self.assertTrue(audit['selected_only_cast']);self.assertFalse(any(x.name==e.WORD_NAME for x in model.graph.initializer));stored=next(x for x in model.graph.initializer if x.name==audit['stored_initializer']);self.assertEqual(t.FLOAT16,stored.data_type)
 def test_shared_consumer_shape_and_collision_abort_before_mutation(self):
  from onnx import helper as h
  for mode in ['shared','shape','collision']:
   model=self.graph()
   if mode=='shared':model.graph.node.append(h.make_node('Identity',[e.WORD_NAME],['other'],name='shared'))
   if mode=='collision':model.graph.node.append(h.make_node('Identity',['position'],[e.WORD_NAME+'__selected_fp16'],name='collision'))
   digest=e.sha(model.SerializeToString())
   with self.assertRaises(ValueError):e.rewrite_word_half(model,(4,2)if mode=='shape'else(3,2))
   self.assertEqual(digest,e.sha(model.SerializeToString()))
 def test_half_plan_tamper_and_no_torch_quantizer_runner(self):
  import tempfile,json,inspect
  from pathlib import Path
  with tempfile.TemporaryDirectory()as root:
   path=Path(root)/'bad.json';path.write_bytes(json.dumps({'receipt_sha256':'bad'}).encode('utf-8'))
   with patch.object(e,'half_plan')as planner:
    with self.assertRaisesRegex(ValueError,'content mismatch'):e.verify_half_plan(path)
    planner.assert_not_called()
  text=inspect.getsource(e.run_half_storage)
  for forbidden in ['import torch','AutoModel','quantize_dynamic','torch.onnx.export']:self.assertNotIn(forbidden,text)

if __name__=='__main__':unittest.main()

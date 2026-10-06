"""Guarded neutral numeric export experiment; no fraud model or mobile claim."""
import argparse
import collections
import importlib.metadata
import hashlib
import json
import math
import time
import uuid
from pathlib import Path
import semantic_joint_encoder_probe as source

RECIPE={'cpu_threads':2,'interop_threads':1,'maximum_wall_seconds':600,'seed':42,'opset':17,'dynamo':False,
        'budget_policy':'cooperative checks between native calls, not hard cancellation; observe original handle without restart',
        'attention':'eager','batch':1,'dynamic_axis':'sequence','quant_ops':['MatMul','Gather'],'quant_weight_type':'QInt8','per_channel':False,
        'fp32_atol':0.0001,'fp32_rtol':0.0001,'quant_min_cosine':0.99,'warm_repetitions':3,
        'outputs':['token_states','masked_pool'],'scope':'neutral numeric/resource parity only, no trained heads/fraud labels/phone latency'}
NEUTRAL='La reunión comienza mañana. Traeré pan y agua.'
UNICODE='  Una reunión\ncon café y música. 😀  '
LONG_NEUTRAL=' palabra'*510

def sha(data):return source.sha_bytes(data)
def sha_file(path):
 digest=hashlib.sha256()
 with Path(path).open('rb')as stream:
  for block in iter(lambda:stream.read(1024*1024),b''):digest.update(block)
 return digest.hexdigest()
def dump_exclusive(path,value):
 with Path(path).open('xb')as stream:stream.write(json.dumps(value,indent=2,ensure_ascii=False).encode('utf-8'))

def plan(cache):
 versions={name:importlib.metadata.version(name)for name in ['torch','onnx','onnxruntime','transformers','tokenizers','numpy','safetensors']}
 value={'kind':'BASE_ENCODER_OFFLINE_EXPORT_PLAN','recipe':RECIPE,'model_manifest':source.cache_manifest(cache),'versions':versions,
        'source_sha256':sha(Path(__file__).read_bytes()),'helper_sha256':sha(Path(source.__file__).read_bytes()),
        'fixtures':{'neutral_text':NEUTRAL,'unicode_text':UNICODE,'long_text':LONG_NEUTRAL,'pad_lengths':[32,128,512],
                    'long_policy':'exact whole authored repeat510, require actual special-token length512 or stop; never crop/search/rewrite',
                    'padding_policy':'mask0 only outside actual tokens; alteredpadID3; no original token replacement'},
        'execution':'plan only; no real tokenizer/weights loaded or export/inference; separate root GO',
        'exclusions':['all risk/modality heads','failed fine-tuned checkpoints','all training corpora','private calls','Android/build/install/production/cloud']}
 value['receipt_sha256']=sha(json.dumps(value,sort_keys=True).encode('utf-8'));return value

def verify_plan(path):
 approved=json.loads(Path(path).read_text(encoding='utf-8'));material=dict(approved);frozen=material.pop('receipt_sha256',None)
 if sha(json.dumps(material,sort_keys=True).encode('utf-8'))!=frozen:raise ValueError('plan content mismatch')
 if plan(approved['model_manifest']['cache_path'])!=approved:raise ValueError('source/model/versions/recipe changed; no automatic refreeze')
 return approved

def prepare_fixtures(tokenizer):
 result=[]
 for name,text,lengths in [('neutral',NEUTRAL,[32,128,512]),('unicode',UNICODE,[32]),('long_whole',LONG_NEUTRAL,[512])]:
  encoded=source.tokenize_whole_fragments(tokenizer,[text])
  if encoded['status']!='READY':raise ValueError('neutral whole original cannot fit; do not crop')
  ids=encoded['input_ids'];n=len(ids)
  if name=='long_whole'and n!=512:raise ValueError('frozen long authored input does not yield512 tokens; stop without searching')
  for length in lengths:
   if n>length:raise ValueError('source exceeds frozen padded length; no crop')
   pads=[tokenizer.pad_token_id,3]if n<length else[tokenizer.pad_token_id]
   for pad in pads:
    result.append({'id':name+'-'+str(length)+'-pad'+str(pad),'source':text,'source_sha256':sha(text.encode('utf-8')),
                   'input_ids':[ids+[pad]*(length-n)],'attention_mask':[[1]*n+[0]*(length-n)],'valid_tokens':n,'length':length,
                   'is_padding_stress':n<length,'origin':encoded['origin']})
 return result

def compare(reference,candidate,valid_tokens,quantized=False):
 import numpy as np
 records={};passed=True
 for key in RECIPE['outputs']:
  a=np.asarray(reference[key]);b=np.asarray(candidate[key])
  if a.shape!=b.shape or not np.isfinite(a).all()or not np.isfinite(b).all():raise ValueError('finite matching output shapes required')
  if key=='token_states':a=a[:,:valid_tokens,:];b=b[:,:valid_tokens,:]
  delta=np.abs(a.astype('float64')-b.astype('float64'));aa=a.reshape(-1,a.shape[-1]).astype('float64');bb=b.reshape(-1,b.shape[-1]).astype('float64')
  denominator=np.linalg.norm(aa,axis=1)*np.linalg.norm(bb,axis=1)
  if np.any(denominator==0):raise ValueError('zero-vector cosine undefined, no automatic pass')
  cos=(aa*bb).sum(1)/denominator;minimum=float(cos.min());allclose=bool(np.allclose(a,b,atol=RECIPE['fp32_atol'],rtol=RECIPE['fp32_rtol']))
  gate=minimum>=RECIPE['quant_min_cosine']if quantized else allclose;passed=passed and gate
  records[key]={'shape':list(a.shape),'max_absolute':float(delta.max()),'mean_absolute':float(delta.mean()),'rmse':float(np.sqrt((delta*delta).mean())),
                'minimum_cosine_each_valid_vector':minimum,'allclose_fp32_tolerance':allclose,'gate_pass':gate}
 return {'passed':passed,'quantized':quantized,'outputs':records}

def pool_python(states,mask):
 import numpy as np
 weights=np.asarray(mask,dtype='float32')[...,None];return (states*weights).sum(1)/np.maximum(weights.sum(1),1)

def compare_length_invariance(reference,candidate,valid_tokens,quantized=False):
 # Different allocated lengths are expected. Compare ONLY the same observed
 # valid-token positions; this slices outputs, never original input/source.
 import numpy as np
 if type(valid_tokens)is not int or valid_tokens<1:raise ValueError('positive valid token count required')
 aligned=[]
 for value in [reference,candidate]:
  states=np.asarray(value['token_states'])
  if states.ndim!=3 or states.shape[0]!=1 or states.shape[1]<valid_tokens:raise ValueError('length invariance output lacks observed tokens')
  aligned.append({'token_states':states[:,:valid_tokens,:],'masked_pool':value['masked_pool']})
 return compare(aligned[0],aligned[1],valid_tokens,quantized)

def memory_peak():
 # Read-only Windows process peak working-set; not GPU/model-only allocation.
 try:
  import ctypes
  from ctypes import wintypes
  class Counters(ctypes.Structure):
   _fields_=[('cb',wintypes.DWORD),('PageFaultCount',wintypes.DWORD)]+[(name,ctypes.c_size_t)for name in ['PeakWorkingSetSize','WorkingSetSize','QuotaPeakPagedPoolUsage','QuotaPagedPoolUsage','QuotaPeakNonPagedPoolUsage','QuotaNonPagedPoolUsage','PagefileUsage','PeakPagefileUsage']]
  counters=Counters();counters.cb=ctypes.sizeof(counters)
  kernel=ctypes.WinDLL('kernel32');kernel.GetCurrentProcess.restype=wintypes.HANDLE
  function=ctypes.WinDLL('psapi').GetProcessMemoryInfo;function.argtypes=[wintypes.HANDLE,ctypes.c_void_p,wintypes.DWORD];function.restype=wintypes.BOOL
  if not function(kernel.GetCurrentProcess(),ctypes.byref(counters),counters.cb):return None
  return {'process_peak_working_set_bytes':counters.PeakWorkingSetSize,'process_working_set_bytes':counters.WorkingSetSize}
 except Exception:return None

def inventory(path):
 import onnx
 model=onnx.load(str(path),load_external_data=False);external=set();types=collections.Counter();embedding=[]
 for tensor in model.graph.initializer:
  types[str(tensor.data_type)]+=1
  for entry in tensor.external_data:
   if entry.key=='location':external.add(entry.value)
  if list(tensor.dims)==[250037,384]:embedding.append({'name':tensor.name,'dims':list(tensor.dims),'onnx_data_type':tensor.data_type,'quantized_int8_or_uint8':tensor.data_type in(2,3)})
 files=[Path(path)]+[Path(path).parent/name for name in sorted(external)]
 if any(not file.is_file()or file.resolve().parent!=Path(path).resolve().parent for file in files):raise ValueError('external data escapes or missing artifact')
 return {'operators':dict(collections.Counter(node.op_type for node in model.graph.node)),'initializer_types':dict(types),'embedding_initializers':embedding,
         'files':[{'name':file.name,'bytes':file.stat().st_size,'sha256':sha_file(file)}for file in files],'total_bytes':sum(file.stat().st_size for file in files)}

def run(approved_path,output_root,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('explicit root GO required for real export/inference')
 approved=verify_plan(approved_path);out=Path(output_root)/('encoder-export-'+uuid.uuid4().hex);out.mkdir(parents=True,exist_ok=False)
 dump_exclusive(out/'execution-freeze.json',approved);(out/'export-source-snapshot.py').write_bytes(Path(__file__).read_bytes());start=time.perf_counter();status={'kind':'NEUTRAL_BASE_ENCODER_NUMERIC_EXPERIMENT','approved_receipt_sha256':approved['receipt_sha256']}
 def budget():
  if time.perf_counter()-start>RECIPE['maximum_wall_seconds']:raise RuntimeError('600s resource budget exceeded; no retry')
 try:
  import torch,numpy as np,onnx,onnxruntime as ort
  from transformers import AutoTokenizer,AutoModel
  from onnxruntime.quantization import quantize_dynamic,QuantType
  torch.set_num_threads(2);torch.set_num_interop_threads(1);torch.manual_seed(42)
  cache=approved['model_manifest']['cache_path']
  t=time.perf_counter()
  tokenizer=AutoTokenizer.from_pretrained(cache,local_files_only=True,trust_remote_code=False)
  encoder=AutoModel.from_pretrained(cache,local_files_only=True,trust_remote_code=False,attn_implementation='eager').to('cpu').eval();load_s=time.perf_counter()-t;stage_memory={'after_model_load':memory_peak()};budget()
  if encoder.__class__.__name__!='BertModel'or encoder.config.hidden_size!=384 or encoder.config.num_hidden_layers!=12:raise ValueError('base architecture mismatch')
  class Encoder(torch.nn.Module):
   def __init__(self):super().__init__();self.encoder=encoder
   def forward(self,input_ids,attention_mask):
    states=self.encoder(input_ids=input_ids,attention_mask=attention_mask).last_hidden_state;weights=attention_mask.unsqueeze(-1).to(states.dtype)
    return states,(states*weights).sum(1)/weights.sum(1).clamp_min(1)
  module=Encoder().eval();fixtures=prepare_fixtures(tokenizer);dump_exclusive(out/'neutral-fixtures.json',fixtures)
  first=fixtures[0];x=torch.tensor(first['input_ids'],dtype=torch.long);m=torch.tensor(first['attention_mask'],dtype=torch.long);fp=out/'base-fp32.onnx';q=out/'base-qint8.onnx'
  t=time.perf_counter()
  torch.onnx.export(module,(x,m),str(fp),dynamo=False,opset_version=17,input_names=['input_ids','attention_mask'],output_names=RECIPE['outputs'],dynamic_axes={'input_ids':{1:'sequence'},'attention_mask':{1:'sequence'},'token_states':{1:'sequence'}},training=torch.onnx.TrainingMode.EVAL)
  export_s=time.perf_counter()-t;stage_memory['after_export']=memory_peak();budget();onnx.checker.check_model(str(fp));t=time.perf_counter()
  quantize_dynamic(str(fp),str(q),op_types_to_quantize=RECIPE['quant_ops'],weight_type=QuantType.QInt8,per_channel=False)
  quant_s=time.perf_counter()-t;stage_memory['after_quantization']=memory_peak();budget();onnx.checker.check_model(str(q));inventories={'fp32':inventory(fp),'qint8':inventory(q)};dump_exclusive(out/'graph-inventories.json',inventories)
  if not any(v['quantized_int8_or_uint8']for v in inventories['qint8']['embedding_initializers']):raise ValueError('embedding not quantized by fixed Gather recipe; no alternate')
  results=[];outputs={}
  for label,path in [('fp32',fp),('qint8',q)]:
   options=ort.SessionOptions();options.intra_op_num_threads=2;options.inter_op_num_threads=1;t=time.perf_counter();session=ort.InferenceSession(str(path),sess_options=options,providers=['CPUExecutionProvider']);init_s=time.perf_counter()-t;budget()
   for fixture in fixtures:
    budget();inputs={key:np.asarray(fixture[key],dtype=np.int64)for key in ['input_ids','attention_mask']}
    with torch.no_grad():values=module(torch.from_numpy(inputs['input_ids']),torch.from_numpy(inputs['attention_mask']));reference={name:value.numpy()for name,value in zip(RECIPE['outputs'],values)}
    t=time.perf_counter();candidate=dict(zip(RECIPE['outputs'],session.run(RECIPE['outputs'],inputs)));first_s=time.perf_counter()-t;timings=[]
    for _ in range(3):budget();t=time.perf_counter();session.run(RECIPE['outputs'],inputs);timings.append(time.perf_counter()-t)
    original=reference if label=='fp32'else outputs[('fp32',fixture['id'])];report=compare(original,candidate,fixture['valid_tokens'],label=='qint8');outputs[(label,fixture['id'])]=candidate
    results.append({'runtime':label,'fixture_id':fixture['id'],'length':fixture['length'],'valid_tokens':fixture['valid_tokens'],'padding_stress':fixture['is_padding_stress'],'session_init_s':init_s,'first_run_s':first_s,'warm3_s':timings,'warm_p50_s':float(np.percentile(timings,50)),'warm_p95_s':float(np.percentile(timings,95)),'timing_scope':'three synthetic PC repetitions observational, not phone or concurrentASR latency','numeric':report,'memory':memory_peak()})
    if not report['passed']:dump_exclusive(out/'numeric-results-before-failure.json',results);raise ValueError('fixed numeric parity gate failed; no threshold adjustment')
   del session
  invariance=[]
  for label in ['fp32','qint8']:
   for fixture in fixtures:
    if fixture['id'].endswith('-pad3'):
     original=fixture['id'].removesuffix('-pad3')+'-pad'+str(tokenizer.pad_token_id);report=compare(outputs[(label,original)],outputs[(label,fixture['id'])],fixture['valid_tokens'],label=='qint8');invariance.append({'runtime':label,'original':original,'variant':fixture['id'],'numeric':report})
     if not report['passed']:
      dump_exclusive(out/'numeric-results-before-invariance-failure.json',{'results':results,'padding_invariance':invariance})
      raise ValueError('fixed masked-pad numeric invariance gate failed')
   # The identical observed neutral source appears at three padded lengths.
   # Sequence shape must not alter its valid representations or pooled output.
   neutral=[fixture for fixture in fixtures if fixture['id'].startswith('neutral-')and fixture['id'].endswith('-pad'+str(tokenizer.pad_token_id))]
   neutral.sort(key=lambda fixture:fixture['length']);base=neutral[0]
   if [f['length']for f in neutral]!=[32,128,512]or len({f['source_sha256']for f in neutral})!=1 or len({f['valid_tokens']for f in neutral})!=1:raise ValueError('frozen cross-length observed source differs')
   for candidate in neutral[1:]:
    report=compare_length_invariance(outputs[(label,base['id'])],outputs[(label,candidate['id'])],base['valid_tokens'],label=='qint8')
    invariance.append({'kind':'cross_padded_length','runtime':label,'original':base['id'],'variant':candidate['id'],'numeric':report})
    if not report['passed']:
     dump_exclusive(out/'numeric-results-before-invariance-failure.json',{'results':results,'padding_invariance':invariance})
     raise ValueError('fixed cross-length numeric invariance gate failed')
  dump_exclusive(out/'numeric-results.json',{'results':results,'padding_invariance':invariance})
  # Frozen neutral golden arrays for a later separately approved phone parity.
  for label in ['fp32','qint8']:
   golden={fixture['id']+'__'+name:outputs[(label,fixture['id'])][name]for fixture in fixtures for name in RECIPE['outputs']}
   np.savez(out/('neutral-golden-'+label+'.npz'),**golden)
  budget()
  if source.cache_manifest(cache)!=approved['model_manifest']:raise ValueError('cache changed after experiment')
  status.update(status='terminal_numeric_pass_only',wall_s=time.perf_counter()-start,load_s=load_s,export_s=export_s,quant_s=quant_s,inventories=inventories,memory=memory_peak(),stage_memory=stage_memory,scope=RECIPE['scope']);dump_exclusive(out/'terminal-receipt.json',status);return out
 except Exception as error:
  status.update(status='stopped_no_retry',wall_s=time.perf_counter()-start,error=repr(error),memory=memory_peak());dump_exclusive(out/'stopped-receipt.json',status);raise

PARENT_SOURCE_SHA='aa85efef8a90290b5ff85077f0b799b74125fa4f95becba4d60cb3bdde72aa8d'
PARENT_RECEIPT_SHA='b668b5aef30fb1866cc8af8efc4101535ae05f2459387df6ec890cda2374f1cd'
FP32_SHA='fe8517357bcc5e311260eeb392c0d1ef7a79374773b8f64de1d7c5fa8c3b5d0a'

def quant_only_plan(parent_dir,parent_plan_path):
 parent=Path(parent_dir);old=json.loads(Path(parent_plan_path).read_text(encoding='utf-8'))
 material=dict(old);receipt=material.pop('receipt_sha256')
 if sha(json.dumps(material,sort_keys=True).encode('utf-8'))!=receipt:raise ValueError('parent plan receipt mismatch')
 if receipt!='b6e7f28e21fce1e83bbc185b10fede2b3c994d9757176daa628f2b377c675377':raise ValueError('wrong parent plan')
 anchors={name:{'path':str((parent/name).resolve()),'sha256':sha_file(parent/name)}for name in ['export-source-snapshot.py','execution-freeze.json','stopped-receipt.json','base-fp32.onnx','neutral-fixtures.json','numeric-results-before-failure.json','graph-inventories.json']}
 if anchors['export-source-snapshot.py']['sha256']!=PARENT_SOURCE_SHA or anchors['stopped-receipt.json']['sha256']!=PARENT_RECEIPT_SHA or anchors['base-fp32.onnx']['sha256']!=FP32_SHA:raise ValueError('parent source/receipt/FP32 mismatch')
 if json.loads((parent/'execution-freeze.json').read_text(encoding='utf-8'))!=old:raise ValueError('parent execution freeze differs')
 fixtures=json.loads((parent/'neutral-fixtures.json').read_text(encoding='utf-8'));validate_saved_fixtures(fixtures)
 previous=json.loads((parent/'numeric-results-before-failure.json').read_text(encoding='utf-8'))
 fp=[row for row in previous if row['runtime']=='fp32']
 if len(fp)!=9 or {row['fixture_id']for row in fp}!={f['id']for f in fixtures}or not all(row['numeric']['passed']for row in fp):raise ValueError('prior nine Torch-FP32 comparisons required')
 recipe=dict(RECIPE,per_channel=True,baseline='reused FP32 ORT; prior Torch parity bound to immutable graph and parent receipt',gather_policy='per-tensor activation UInt8; no channel-axis change',matmul_policy='weight per-channel axis -1; verify scale inventory')
 value={'kind':'BASE_ENCODER_QUANT_ONLY_PLAN_V3','recipe':recipe,'anchors':anchors,'parent_plan_path':str(Path(parent_plan_path).resolve()),'parent_plan_raw_sha256':sha_file(parent_plan_path),'parent_plan_receipt_sha256':receipt,'source_sha256':sha_file(__file__),'helper_sha256':sha_file(source.__file__),'versions':{name:importlib.metadata.version(name)for name in ['onnx','onnxruntime','numpy']},'execution':'plan only; no conversion/session/model load; separate root GO','limitations':['no Torch load or new export','numeric parity is not fraud quality or phone latency','prior failed experiment remains unchanged']}
 value['receipt_sha256']=sha(json.dumps(value,sort_keys=True).encode('utf-8'));return value

def validate_saved_fixtures(fixtures):
 if len(fixtures)!=9 or len({f['id']for f in fixtures})!=9:raise ValueError('exact nine distinct fixtures required')
 for f in fixtures:
  ids=f['input_ids'];mask=f['attention_mask'];n=f['valid_tokens'];length=f['length']
  if f['source_sha256']!=sha(f['source'].encode('utf-8'))or len(ids)!=1 or len(mask)!=1 or len(ids[0])!=length or mask!=[[1]*n+[0]*(length-n)]or not 0<n<=length:raise ValueError('saved original/mask/shape mismatch')

def verify_quant_only_plan(path):
 approved=json.loads(Path(path).read_text(encoding='utf-8'));material=dict(approved);frozen=material.pop('receipt_sha256',None)
 if sha(json.dumps(material,sort_keys=True).encode('utf-8'))!=frozen:raise ValueError('plan content mismatch')
 parent=Path(approved['anchors']['base-fp32.onnx']['path']).parent
 if quant_only_plan(parent,approved['parent_plan_path'])!=approved:raise ValueError('quant-only source/parent/versions changed; no automatic refreeze')
 return approved

def run_quant_only(approved_path,output_root,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('explicit root GO required for quant-only conversion/inference')
 approved=verify_quant_only_plan(approved_path);out=Path(output_root)/('encoder-quant-only-'+uuid.uuid4().hex);out.mkdir(parents=True,exist_ok=False)
 dump_exclusive(out/'execution-freeze.json',approved);(out/'quant-source-snapshot.py').write_bytes(Path(__file__).read_bytes())
 start=time.perf_counter();costs={};results=[];invariance=[];stage='imports';stage_start=start
 status={'kind':'NEUTRAL_QUANT_ONLY_PER_CHANNEL_EXPERIMENT','approved_receipt_sha256':approved['receipt_sha256'],'baseline':'FP32 ORT; prior Torch parity only, no Torch loaded','stage_costs_s':costs}
 def budget():
  if time.perf_counter()-start>600:raise RuntimeError('600s cooperative budget exceeded; no retry')
 def begin(name):
  nonlocal stage,stage_start
  stage=name;stage_start=time.perf_counter()
 def finish():costs[stage]=time.perf_counter()-stage_start;budget()
 try:
  import numpy as np,onnx,onnxruntime as ort
  from onnxruntime.quantization import quantize_dynamic,QuantType
  finish();fp=Path(approved['anchors']['base-fp32.onnx']['path']);fixtures=json.loads(Path(approved['anchors']['neutral-fixtures.json']['path']).read_text(encoding='utf-8'));validate_saved_fixtures(fixtures)
  q=out/'base-qint8-per-channel.onnx';begin('quantization')
  quantize_dynamic(str(fp),str(q),op_types_to_quantize=['MatMul','Gather'],weight_type=QuantType.QInt8,per_channel=True);finish()
  begin('graph_validation_inventory');onnx.checker.check_model(str(q));graphs={'fp32':inventory(fp),'qint8':inventory(q)}
  model=onnx.load(str(q),load_external_data=False);initializers={t.name:t for t in model.graph.initializer};scales=[]
  for node in model.graph.node:
   if node.op_type=='MatMulInteger':
    scale=initializers.get(node.input[1].removesuffix('_quantized')+'_scale')
    if scale is not None:scales.append({'weight':node.input[1],'scale_dims':list(scale.dims)})
  embedding=graphs['qint8']['embedding_initializers'];embedding_scales=[{'name':t.name,'dims':list(t.dims)}for t in model.graph.initializer if 'word_embeddings' in t.name and t.name.endswith('_scale')]
  if not scales or not all(len(v['scale_dims'])==1 and v['scale_dims'][0]>1 for v in scales)or not any(v['quantized_int8_or_uint8']for v in embedding)or not embedding_scales or any(v['dims']for v in embedding_scales):raise ValueError('effective MatMul channel/Gather tensor policy mismatch')
  graphs['quantization_policy']={'matmul_scales':scales,'embedding_scales':embedding_scales,'gather_axis':None};dump_exclusive(out/'graph-inventories.json',graphs);finish();outputs={}
  del model,initializers
  for label,path in [('fp32',fp),('qint8',q)]:
   begin(label+'_session_init');options=ort.SessionOptions();options.intra_op_num_threads=2;options.inter_op_num_threads=1;session=ort.InferenceSession(str(path),sess_options=options,providers=['CPUExecutionProvider']);finish()
   for fixture in fixtures:
    begin(label+'_'+fixture['id']);inputs={k:np.asarray(fixture[k],dtype=np.int64)for k in ['input_ids','attention_mask']}
    t=time.perf_counter();candidate=dict(zip(RECIPE['outputs'],session.run(RECIPE['outputs'],inputs)));first=time.perf_counter()-t;warm=[]
    for _ in range(3):budget();t=time.perf_counter();session.run(RECIPE['outputs'],inputs);warm.append(time.perf_counter()-t)
    outputs[(label,fixture['id'])]=candidate;report=None if label=='fp32'else compare(outputs[('fp32',fixture['id'])],candidate,fixture['valid_tokens'],True)
    results.append({'runtime':label,'fixture_id':fixture['id'],'first_run_s':first,'warm3_s':warm,'numeric':report,'memory':memory_peak()});finish()
    if report is not None and not report['passed']:raise ValueError('fixed each-valid-token/pool parity gate failed')
   del session
  begin('invariance')
  for label in ['fp32','qint8']:
   for fixture in fixtures:
    if fixture['id'].endswith('-pad3'):
     original=fixture['id'].removesuffix('-pad3')+'-pad1';report=compare(outputs[(label,original)],outputs[(label,fixture['id'])],fixture['valid_tokens'],label=='qint8');invariance.append({'runtime':label,'kind':'masked_pad_id','original':original,'variant':fixture['id'],'numeric':report})
     if not report['passed']:raise ValueError('fixed masked padding invariance gate failed')
   for length in [128,512]:
    original='neutral-32-pad1';variant='neutral-'+str(length)+'-pad1';n=next(f['valid_tokens']for f in fixtures if f['id']==original);report=compare_length_invariance(outputs[(label,original)],outputs[(label,variant)],n,label=='qint8');invariance.append({'runtime':label,'kind':'cross_padded_length','original':original,'variant':variant,'numeric':report})
    if not report['passed']:raise ValueError('fixed cross-length invariance gate failed')
  finish();verify_quant_only_plan(approved_path)
  dump_exclusive(out/'numeric-results.json',{'results':results,'invariance':invariance})
  status.update(status='terminal_numeric_pass_only',wall_s=time.perf_counter()-start,memory=memory_peak(),inventories=graphs);dump_exclusive(out/'terminal-receipt.json',status);return out
 except Exception as error:
  costs[stage+'_elapsed_at_stop']=time.perf_counter()-stage_start
  dump_exclusive(out/'numeric-results-before-failure.json',{'results':results,'invariance':invariance})
  status.update(status='stopped_no_retry',stage=stage,error=repr(error),wall_s=time.perf_counter()-start,memory=memory_peak());dump_exclusive(out/'stopped-receipt.json',status);raise

V3_SOURCE_SHA='098008396fa3a7b86f11b6f99bc148a377636dd52dcd06155d6714960ea09ade'
V3_GRAPH_SHA='16ab2b4ad8b819c4636e804b72c8cf7d14e390de7a008e3352885b368a7fca0b'
V3_STOP_SHA='b497434526baaf2e025a63f171b83f868653faa37e45981a21dc0008193e0af7'
WORD_NAME='encoder.embeddings.word_embeddings.weight'

def quantize_word_rows(weights,batch_rows=4096):
 """Only called on approved real graph execution or small authored fake tables."""
 import numpy as np
 w=np.asarray(weights)
 if w.ndim!=2 or not all(w.shape)or w.dtype!=np.float32 or not np.isfinite(w).all():raise ValueError('finite nonempty FP32 embedding matrix required')
 if type(batch_rows)is not int or batch_rows<1:raise ValueError('positive row batch required')
 q=np.empty(w.shape,dtype=np.int8);scales=np.empty(w.shape[0],dtype=np.float32)
 for start in range(0,w.shape[0],batch_rows):
  block=w[start:start+batch_rows];maximum=np.max(np.abs(block),axis=1)
  scale=np.where(maximum==0,np.float32(1),maximum/np.float32(127)).astype(np.float32)
  if not np.isfinite(scale).all()or np.any(scale<=0):raise ValueError('nonzero row scale underflow/overflow; no alternate precision')
  q[start:start+len(block)]=np.clip(np.rint(block/scale[:,None]),-127,127).astype(np.int8);scales[start:start+len(block)]=scale
 return q,scales

def initializer_hashes(model):return {t.name:sha(t.SerializeToString())for t in model.graph.initializer}

def rewrite_word_rows(model,fp_model,expected_shape=(250037,384)):
 """Fail closed on unexpected topology. Real models are loaded only in GO runner."""
 import onnx,numpy as np
 from onnx import helper,numpy_helper,TensorProto
 if any(n.attribute and any(a.type==onnx.AttributeProto.GRAPH or a.type==onnx.AttributeProto.GRAPHS for a in n.attribute)for n in model.graph.node):raise ValueError('subgraph sharing unsupported; stop')
 initializers={t.name:t for t in model.graph.initializer};original={t.name:t for t in fp_model.graph.initializer}
 quant_name=WORD_NAME+'_quantized'
 if WORD_NAME not in original or quant_name not in initializers:raise ValueError('exact word initializer names missing')
 if tuple(original[WORD_NAME].dims)!=tuple(expected_shape)or original[WORD_NAME].data_type!=TensorProto.FLOAT or tuple(initializers[quant_name].dims)!=tuple(expected_shape):raise ValueError('word initializer shape/type mismatch')
 nodes=list(model.graph.node);consumers=lambda name:[n for n in nodes if name in n.input]
 uses=consumers(quant_name)
 if len(uses)!=1 or uses[0].op_type!='Gather' or uses[0].input[0]!=quant_name or len(uses[0].input)!=2 or len(uses[0].output)!=1:raise ValueError('word table requires unique Gather consumer')
 gather=uses[0]
 if any(a.name=='axis'and a.i!=0 for a in gather.attribute):raise ValueError('word Gather axis must be zero')
 following=consumers(gather.output[0])
 if len(following)!=1 or following[0].op_type!='DequantizeLinear' or len(following[0].input)!=3 or len(following[0].output)!=1:raise ValueError('unique explicit word dequant consumer required')
 dq=following[0];scale_name=WORD_NAME+'_scale';zero_name=WORD_NAME+'_zero_point'
 if list(dq.input)!=[gather.output[0],scale_name,zero_name]or any(name not in initializers for name in [scale_name,zero_name]):raise ValueError('word dequant scale/zero linkage mismatch')
 if list(initializers[scale_name].dims)or list(initializers[zero_name].dims):raise ValueError('expected V3 scalar word quantization')
 boundary={v.name for v in list(model.graph.input)+list(model.graph.output)}
 if quant_name in boundary or gather.output[0]in boundary:raise ValueError('shared graph-boundary word quant tensor')
 downstream=consumers(dq.output[0])
 if not downstream:raise ValueError('word FP32 result has no downstream consumer')
 before=initializer_hashes(model);protected_nodes=[n.SerializeToString()for n in nodes if n is not gather and n is not dq]
 names={t.name for t in model.graph.initializer}|{v for n in nodes for v in list(n.input)+list(n.output)}
 prefix=WORD_NAME+'__row';new_names=[prefix+s for s in ['_int8','_scales','_axes','_gathered','_float','_selected_scales','_broadcast_scales']]
 if any(name in names for name in new_names):raise ValueError('row rewrite names collide')
 q,s=quantize_word_rows(numpy_helper.to_array(original[WORD_NAME]));qn,sn,axes,selected,cast,ss,expanded=new_names
 new_nodes=[helper.make_node('Gather',[qn,gather.input[1]],[selected],name=prefix+'_Gather',axis=0),helper.make_node('Cast',[selected],[cast],name=prefix+'_Cast',to=TensorProto.FLOAT),helper.make_node('Gather',[sn,gather.input[1]],[ss],name=prefix+'_ScaleGather',axis=0),helper.make_node('Unsqueeze',[ss,axes],[expanded],name=prefix+'_Unsqueeze'),helper.make_node('Mul',[cast,expanded],list(dq.output),name=prefix+'_Mul')]
 rewritten=[]
 for n in nodes:
  if n is gather:rewritten.extend(new_nodes)
  elif n is not dq:rewritten.append(n)
 del model.graph.node[:];model.graph.node.extend(rewritten)
 used={v for n in rewritten for v in n.input}|boundary
 removable={quant_name,scale_name,zero_name}-used
 # Shared scalar scale/zero initializers are retained unless actual consumers are absent.
 kept=[t for t in model.graph.initializer if t.name not in removable]
 kept.extend([numpy_helper.from_array(q,qn),numpy_helper.from_array(s,sn),numpy_helper.from_array(np.array([-1],dtype=np.int64),axes)])
 del model.graph.initializer[:];model.graph.initializer.extend(kept)
 info=[v for v in model.graph.value_info if v.name!=gather.output[0]];del model.graph.value_info[:];model.graph.value_info.extend(info)
 after=initializer_hashes(model)
 if any(after.get(name)!=digest for name,digest in before.items()if name not in removable):raise ValueError('nonword/shared initializer mutated')
 if [n.SerializeToString()for n in model.graph.node if n.name not in {v.name for v in new_nodes}]!=protected_nodes:raise ValueError('nonword node mutated')
 if any(tuple(t.dims)==tuple(expected_shape)and t.data_type==TensorProto.FLOAT for t in model.graph.initializer):raise ValueError('full FP32 word table remains')
 onnx.checker.check_model(model)
 return {'removed_unshared_initializers':sorted(removable),'retained_shared_word_parameters':sorted({quant_name,scale_name,zero_name}-removable),'before_initializer_hashes':before,'after_initializer_hashes':after,'new_initializer_names':[qn,sn,axes],'word_rows':len(s),'word_width':q.shape[1],'row_scale_min':float(s.min()),'row_scale_max':float(s.max()),'selected_only_dequant':True,'consumer_output':dq.output[0],'downstream_consumer_names':[n.name for n in downstream]}

def row_plan(v3_dir,v3_plan_path):
 parent=Path(v3_dir);old=json.loads(Path(v3_plan_path).read_text(encoding='utf-8'));material=dict(old);receipt=material.pop('receipt_sha256')
 if sha(json.dumps(material,sort_keys=True).encode('utf-8'))!=receipt or receipt!='5fb81068bc43ced742c38bc34a649d2eae3ce6c04576131ed41f087841e1fdca':raise ValueError('V3 plan receipt mismatch')
 anchors={name:{'path':str((parent/name).resolve()),'sha256':sha_file(parent/name)}for name in ['quant-source-snapshot.py','execution-freeze.json','stopped-receipt.json','base-qint8-per-channel.onnx','numeric-results-before-failure.json','graph-inventories.json']}
 if anchors['quant-source-snapshot.py']['sha256']!=V3_SOURCE_SHA or anchors['stopped-receipt.json']['sha256']!=V3_STOP_SHA or anchors['base-qint8-per-channel.onnx']['sha256']!=V3_GRAPH_SHA or json.loads((parent/'execution-freeze.json').read_text(encoding='utf-8'))!=old:raise ValueError('V3 source/graph/receipt/freeze mismatch')
 for value in old['anchors'].values():
  if sha_file(value['path'])!=value['sha256']:raise ValueError('V3 inherited original anchor changed')
 fixtures=json.loads(Path(old['anchors']['neutral-fixtures.json']['path']).read_text(encoding='utf-8'));validate_saved_fixtures(fixtures)
 value={'kind':'WORD_ROW_INT8_ISOLATION_PLAN_V4','source_sha256':sha_file(__file__),'test_sha256':sha_file(Path(__file__).with_name('test_semantic_offline_encoder_export.py')),'helper_sha256':sha_file(source.__file__),'v3_plan_path':str(Path(v3_plan_path).resolve()),'v3_plan_raw_sha256':sha_file(v3_plan_path),'v3_plan_receipt_sha256':receipt,'anchors':anchors,'original_anchors':old['anchors'],'recipe':dict(RECIPE,per_channel=True,quantization='no dynamic conversion; reuse V3 MatMul and change ONLY word embedding',word_rows='symmetric int8 scale=maxabs/127; zero rows scale1; ties-even rint clip[-127,127]; positive scale or stop',word_batch_rows=4096,graph_nodes=['Gather','Cast','Gather','Unsqueeze','Mul'],baseline='FP32 ORT; original Torch parity from V2 nine-fixture receipt'),'versions':{name:importlib.metadata.version(name)for name in ['onnx','onnxruntime','numpy']},'execution':'plan only; no actual graph load/rewrite/session/inference; separate root GO'}
 value['receipt_sha256']=sha(json.dumps(value,sort_keys=True).encode('utf-8'));return value

def verify_row_plan(path):
 approved=json.loads(Path(path).read_text(encoding='utf-8'));material=dict(approved);frozen=material.pop('receipt_sha256',None)
 if sha(json.dumps(material,sort_keys=True).encode('utf-8'))!=frozen:raise ValueError('plan content mismatch')
 parent=Path(approved['anchors']['base-qint8-per-channel.onnx']['path']).parent
 if row_plan(parent,approved['v3_plan_path'])!=approved:raise ValueError('row plan/source/anchors changed; no automatic refreeze')
 return approved

def run_row_quant(approved_path,output_root,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('explicit root GO required for real row graph/inference')
 approved=verify_row_plan(approved_path);out=Path(output_root)/('encoder-word-row-'+uuid.uuid4().hex);out.mkdir(parents=True,exist_ok=False)
 dump_exclusive(out/'execution-freeze.json',approved);(out/'row-source-snapshot.py').write_bytes(Path(__file__).read_bytes())
 start=time.perf_counter();costs={};results=[];invariance=[];stage='imports';stage_start=start
 status={'kind':'WORD_ROW_INT8_ISOLATION_EXPERIMENT','approved_receipt_sha256':approved['receipt_sha256'],'stage_costs_s':costs,'scope':'neutral numerical isolation only; no fraud or phone claim'}
 def budget():
  if time.perf_counter()-start>600:raise RuntimeError('600s cooperative budget exceeded; no retry')
 def begin(name):
  nonlocal stage,stage_start
  stage=name;stage_start=time.perf_counter()
 def finish():costs[stage]=time.perf_counter()-stage_start;budget()
 try:
  import numpy as np,onnx,onnxruntime as ort
  finish();fp=Path(approved['original_anchors']['base-fp32.onnx']['path']);v3=Path(approved['anchors']['base-qint8-per-channel.onnx']['path']);q=out/'base-word-row-int8.onnx'
  fixtures=json.loads(Path(approved['original_anchors']['neutral-fixtures.json']['path']).read_text(encoding='utf-8'));validate_saved_fixtures(fixtures)
  begin('graph_load_rewrite');model=onnx.load(str(v3));original=onnx.load(str(fp));audit=rewrite_word_rows(model,original);onnx.save(model,str(q));del model,original;finish();dump_exclusive(out/'word-rewrite-audit.json',audit)
  begin('inventory');graphs={'fp32':inventory(fp),'word_row_int8':inventory(q)};dump_exclusive(out/'graph-inventories.json',graphs);finish();outputs={}
  for label,path in [('fp32',fp),('qint8',q)]:
   begin(label+'_session_init');options=ort.SessionOptions();options.intra_op_num_threads=2;options.inter_op_num_threads=1;session=ort.InferenceSession(str(path),sess_options=options,providers=['CPUExecutionProvider']);finish()
   for fixture in fixtures:
    begin(label+'_'+fixture['id']);inputs={k:np.asarray(fixture[k],dtype=np.int64)for k in ['input_ids','attention_mask']};t=time.perf_counter();candidate=dict(zip(RECIPE['outputs'],session.run(RECIPE['outputs'],inputs)));first=time.perf_counter()-t;warm=[]
    for _ in range(3):budget();t=time.perf_counter();session.run(RECIPE['outputs'],inputs);warm.append(time.perf_counter()-t)
    outputs[(label,fixture['id'])]=candidate;report=None if label=='fp32'else compare(outputs[('fp32',fixture['id'])],candidate,fixture['valid_tokens'],True)
    results.append({'runtime':label,'fixture_id':fixture['id'],'first_run_s':first,'warm3_s':warm,'numeric':report,'memory':memory_peak()});finish()
    if report is not None and not report['passed']:raise ValueError('fixed each-valid-token/pool parity gate failed')
   del session
  begin('invariance')
  for label in ['fp32','qint8']:
   for fixture in fixtures:
    if fixture['id'].endswith('-pad3'):
     original_id=fixture['id'].removesuffix('-pad3')+'-pad1';report=compare(outputs[(label,original_id)],outputs[(label,fixture['id'])],fixture['valid_tokens'],label=='qint8');invariance.append({'runtime':label,'kind':'masked_pad_id','original':original_id,'variant':fixture['id'],'numeric':report})
     if not report['passed']:raise ValueError('fixed masked-pad invariance failed')
   for length in [128,512]:
    original_id='neutral-32-pad1';variant='neutral-'+str(length)+'-pad1';n=next(f['valid_tokens']for f in fixtures if f['id']==original_id);report=compare_length_invariance(outputs[(label,original_id)],outputs[(label,variant)],n,label=='qint8');invariance.append({'runtime':label,'kind':'cross_padded_length','original':original_id,'variant':variant,'numeric':report})
    if not report['passed']:raise ValueError('fixed cross-length invariance failed')
  finish();verify_row_plan(approved_path);dump_exclusive(out/'numeric-results.json',{'results':results,'invariance':invariance})
  status.update(status='terminal_numeric_pass_only',wall_s=time.perf_counter()-start,memory=memory_peak(),inventories=graphs);dump_exclusive(out/'terminal-receipt.json',status);return out
 except Exception as error:
  costs[stage+'_elapsed_at_stop']=time.perf_counter()-stage_start;dump_exclusive(out/'numeric-results-before-failure.json',{'results':results,'invariance':invariance})
  status.update(status='stopped_no_retry',stage=stage,error=repr(error),wall_s=time.perf_counter()-start,memory=memory_peak());dump_exclusive(out/'stopped-receipt.json',status);raise

def store_word_half(weights):
 """IEEE half storage rounding only; compute remains FP32 after lookup."""
 import numpy as np
 w=np.asarray(weights)
 if w.dtype!=np.float32 or w.ndim!=2 or not all(w.shape)or not np.isfinite(w).all():raise ValueError('finite nonempty FP32 word matrix required')
 with np.errstate(over='ignore',under='ignore'):half=w.astype(np.float16)
 if not np.isfinite(half).all():raise ValueError('FP16 word overflow; no clipping/alternate format')
 return half,{'nonzero_rounded_to_zero_count':int(((w!=0)&(half==0)).sum()),'half_subnormal_nonzero_count':int(((half!=0)&(np.abs(half)<np.finfo(np.float16).tiny)).sum()),'exact_zero_source_count':int((w==0).sum()),'rounding':'IEEE float16 nearest-even, subnormals allowed, underflow recorded; no normalization/clipping'}

def rewrite_word_half(model,expected_shape=(250037,384)):
 import onnx
 from onnx import helper,numpy_helper,TensorProto
 if any(a.type in(onnx.AttributeProto.GRAPH,onnx.AttributeProto.GRAPHS)for n in model.graph.node for a in n.attribute):raise ValueError('subgraph sharing unsupported')
 init={t.name:t for t in model.graph.initializer}
 if WORD_NAME not in init or tuple(init[WORD_NAME].dims)!=tuple(expected_shape)or init[WORD_NAME].data_type!=TensorProto.FLOAT:raise ValueError('original FP32 word table shape/type mismatch')
 nodes=list(model.graph.node);consumers=[n for n in nodes if WORD_NAME in n.input]
 if len(consumers)!=1 or consumers[0].op_type!='Gather' or consumers[0].input[0]!=WORD_NAME or len(consumers[0].input)!=2 or len(consumers[0].output)!=1:raise ValueError('word table needs unique Gather consumer; no shared tensor deletion')
 gather=consumers[0]
 if any(a.name=='axis'and a.i!=0 for a in gather.attribute):raise ValueError('word Gather axis must be zero')
 boundary={v.name for v in list(model.graph.input)+list(model.graph.output)}
 if WORD_NAME in boundary or gather.output[0]in boundary:raise ValueError('word graph-boundary topology unsupported')
 downstream=[n for n in nodes if gather.output[0]in n.input]
 if not downstream:raise ValueError('word lookup has no downstream consumer')
 stored=WORD_NAME+'__storage_fp16';selected=WORD_NAME+'__selected_fp16'
 occupied={t.name for t in model.graph.initializer}|{v for n in nodes for v in list(n.input)+list(n.output)}|{n.name for n in nodes}
 if stored in occupied or selected in occupied or gather.name+'__half' in occupied or gather.name+'__cast_fp32' in occupied:raise ValueError('half rewrite names collide')
 before=initializer_hashes(model);protected=[n.SerializeToString()for n in nodes if n is not gather]
 half,rounding=store_word_half(numpy_helper.to_array(init[WORD_NAME]))
 lookup=helper.make_node('Gather',[stored,gather.input[1]],[selected],name=gather.name+'__half',axis=0);cast=helper.make_node('Cast',[selected],list(gather.output),name=gather.name+'__cast_fp32',to=TensorProto.FLOAT)
 rewritten=[]
 for n in nodes:
  if n is gather:rewritten.extend([lookup,cast])
  else:rewritten.append(n)
 del model.graph.node[:];model.graph.node.extend(rewritten)
 kept=[t for t in model.graph.initializer if t.name!=WORD_NAME];kept.append(numpy_helper.from_array(half,stored));del model.graph.initializer[:];model.graph.initializer.extend(kept)
 after=initializer_hashes(model)
 if any(after.get(name)!=digest for name,digest in before.items()if name!=WORD_NAME):raise ValueError('nonword initializer mutated')
 if [n.SerializeToString()for n in model.graph.node if n.name not in {lookup.name,cast.name}]!=protected:raise ValueError('nonword node mutated')
 if WORD_NAME in after or any(n.op_type in ['MatMulInteger','DynamicQuantizeLinear','QuantizeLinear','QLinearMatMul']for n in model.graph.node):raise ValueError('full FP32 table or INT8 computation remains')
 onnx.checker.check_model(model)
 return {'kind':'WORD_FP16_STORAGE_FP32_COMPUTE','before_initializer_hashes':before,'after_initializer_hashes':after,'removed_initializer':WORD_NAME,'stored_initializer':stored,'word_shape':list(half.shape),'selected_only_cast':True,'consumer_output':gather.output[0],'downstream_consumers':[n.name for n in downstream],'rounding':rounding,'precision':'ONLY word storage half; MatMul/position/type/activations original FP32'}

def half_plan(parent_dir,parent_plan_path):
 parent=quant_only_plan(parent_dir,parent_plan_path)
 value={'kind':'WORD_HALF_STORAGE_ORIGINAL_FP32_PLAN_V5','source_sha256':sha_file(__file__),'test_sha256':sha_file(Path(__file__).with_name('test_semantic_offline_encoder_export.py')),'helper_sha256':sha_file(source.__file__),'parent_plan_path':parent['parent_plan_path'],'parent_plan_raw_sha256':parent['parent_plan_raw_sha256'],'parent_plan_receipt_sha256':parent['parent_plan_receipt_sha256'],'original_anchors':parent['anchors'],'versions':parent['versions'],'recipe':dict(RECIPE,per_channel=None,quant_ops=[],quant_weight_type=None,precision='word FLOAT16 storage ONLY, Gather FLOAT16 then CastFP32; all other original FP32',rounding='IEEE half nearest-even, finite required, subnormals allowed, nonzero underflow logged; overflowSTOP no clip',baseline='original FP32 ORT and frozen prior nine-fixture Torch parity; no Torch/model/reexport',outputs=RECIPE['outputs']),'execution':'plan only; no graph/table/session loading; separate root GO'}
 value['receipt_sha256']=sha(json.dumps(value,sort_keys=True).encode('utf-8'));return value

def verify_half_plan(path):
 approved=json.loads(Path(path).read_text(encoding='utf-8'));material=dict(approved);frozen=material.pop('receipt_sha256',None)
 if sha(json.dumps(material,sort_keys=True).encode('utf-8'))!=frozen:raise ValueError('plan content mismatch')
 parent=Path(approved['original_anchors']['base-fp32.onnx']['path']).parent
 if half_plan(parent,approved['parent_plan_path'])!=approved:raise ValueError('half source/anchors/recipe changed; no automatic refreeze')
 return approved

def run_half_storage(approved_path,output_root,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('explicit root GO required for half graph/inference')
 approved=verify_half_plan(approved_path);out=Path(output_root)/('encoder-word-half-'+uuid.uuid4().hex);out.mkdir(parents=True,exist_ok=False)
 dump_exclusive(out/'execution-freeze.json',approved);(out/'half-source-snapshot.py').write_bytes(Path(__file__).read_bytes())
 start=time.perf_counter();costs={};results=[];invariance=[];stage='imports';stage_start=start
 status={'kind':'WORD_HALF_STORAGE_ORIGINAL_FP32_EXPERIMENT','approved_receipt_sha256':approved['receipt_sha256'],'stage_costs_s':costs,'scope':'neutral numerical parity only; no fraud/phone claim'}
 def budget():
  if time.perf_counter()-start>600:raise RuntimeError('600s cooperative budget exceeded; no retry')
 def begin(name):
  nonlocal stage,stage_start
  stage=name;stage_start=time.perf_counter()
 def finish():costs[stage]=time.perf_counter()-stage_start;budget()
 try:
  import numpy as np,onnx,onnxruntime as ort
  finish();fp=Path(approved['original_anchors']['base-fp32.onnx']['path']);half=out/'base-word-half-fp32-compute.onnx'
  fixtures=json.loads(Path(approved['original_anchors']['neutral-fixtures.json']['path']).read_text(encoding='utf-8'));validate_saved_fixtures(fixtures)
  begin('original_load_half_rewrite');model=onnx.load(str(fp));audit=rewrite_word_half(model);onnx.save(model,str(half));del model;finish();dump_exclusive(out/'half-rewrite-audit.json',audit)
  begin('inventory');graphs={'fp32':inventory(fp),'word_half_fp32':inventory(half)};dump_exclusive(out/'graph-inventories.json',graphs);finish();outputs={}
  for label,path in [('fp32',fp),('word_half_fp32',half)]:
   begin(label+'_session_init');options=ort.SessionOptions();options.intra_op_num_threads=2;options.inter_op_num_threads=1;session=ort.InferenceSession(str(path),sess_options=options,providers=['CPUExecutionProvider']);finish()
   for fixture in fixtures:
    begin(label+'_'+fixture['id']);inputs={k:np.asarray(fixture[k],dtype=np.int64)for k in ['input_ids','attention_mask']};t=time.perf_counter();candidate=dict(zip(RECIPE['outputs'],session.run(RECIPE['outputs'],inputs)));first=time.perf_counter()-t;warm=[]
    for _ in range(3):budget();t=time.perf_counter();session.run(RECIPE['outputs'],inputs);warm.append(time.perf_counter()-t)
    outputs[(label,fixture['id'])]=candidate;report=None if label=='fp32'else compare(outputs[('fp32',fixture['id'])],candidate,fixture['valid_tokens'],True)
    if report is not None:report['precision']='word HALF storage only, FP32 compute';report['gate']='each-valid-token/pool cosine>=0.99'
    results.append({'runtime':label,'fixture_id':fixture['id'],'first_run_s':first,'warm3_s':warm,'numeric':report,'memory':memory_peak()});finish()
    if report is not None and not report['passed']:raise ValueError('fixed each-valid-token/pool parity gate failed')
   del session
  begin('invariance')
  for label in ['fp32','word_half_fp32']:
   for fixture in fixtures:
    if fixture['id'].endswith('-pad3'):
     original_id=fixture['id'].removesuffix('-pad3')+'-pad1';report=compare(outputs[(label,original_id)],outputs[(label,fixture['id'])],fixture['valid_tokens'],label!='fp32');invariance.append({'runtime':label,'kind':'masked_pad_id','original':original_id,'variant':fixture['id'],'numeric':report})
     if not report['passed']:raise ValueError('fixed masked-pad invariance failed')
   for length in [128,512]:
    original_id='neutral-32-pad1';variant='neutral-'+str(length)+'-pad1';n=next(f['valid_tokens']for f in fixtures if f['id']==original_id);report=compare_length_invariance(outputs[(label,original_id)],outputs[(label,variant)],n,label!='fp32');invariance.append({'runtime':label,'kind':'cross_padded_length','original':original_id,'variant':variant,'numeric':report})
    if not report['passed']:raise ValueError('fixed cross-length invariance failed')
  finish();verify_half_plan(approved_path);dump_exclusive(out/'numeric-results.json',{'results':results,'invariance':invariance})
  for label in ['fp32','word_half_fp32']:np.savez(out/('neutral-golden-'+label+'.npz'),**{f['id']+'__'+name:outputs[(label,f['id'])][name]for f in fixtures for name in RECIPE['outputs']})
  status.update(status='terminal_numeric_pass_only',wall_s=time.perf_counter()-start,memory=memory_peak(),inventories=graphs);dump_exclusive(out/'terminal-receipt.json',status);return out
 except Exception as error:
  costs[stage+'_elapsed_at_stop']=time.perf_counter()-stage_start;dump_exclusive(out/'numeric-results-before-failure.json',{'results':results,'invariance':invariance})
  status.update(status='stopped_no_retry',stage=stage,error=repr(error),wall_s=time.perf_counter()-start,memory=memory_peak());dump_exclusive(out/'stopped-receipt.json',status);raise

if __name__=='__main__':
 parser=argparse.ArgumentParser();parser.add_argument('--cache');parser.add_argument('--plan-output');parser.add_argument('--approved-plan');parser.add_argument('--output-root');parser.add_argument('--execute-root-approved',action='store_true');parser.add_argument('--quant-only',action='store_true');parser.add_argument('--word-row',action='store_true');parser.add_argument('--word-half',action='store_true');parser.add_argument('--parent-dir');parser.add_argument('--parent-plan');args=parser.parse_args()
 if args.word_half:
  if args.word_row or args.quant_only:parser.error('half profile is distinct')
  if args.execute_root_approved:
   if not args.approved_plan or not args.output_root:parser.error('approved plan/output root required')
   print(run_half_storage(args.approved_plan,args.output_root,True))
  else:
   if not args.parent_dir or not args.parent_plan or not args.plan_output:parser.error('original V2 dir/plan and exclusive output required')
   receipt=half_plan(args.parent_dir,args.parent_plan);dump_exclusive(args.plan_output,receipt);print(receipt['receipt_sha256'])
 elif args.word_row:
  if args.quant_only:parser.error('row and quant-only profiles are distinct')
  if args.execute_root_approved:
   if not args.approved_plan or not args.output_root:parser.error('approved plan/output root required')
   print(run_row_quant(args.approved_plan,args.output_root,True))
  else:
   if not args.parent_dir or not args.parent_plan or not args.plan_output:parser.error('V3 dir/plan and exclusive output required')
   receipt=row_plan(args.parent_dir,args.parent_plan);dump_exclusive(args.plan_output,receipt);print(receipt['receipt_sha256'])
 elif args.quant_only:
  if args.execute_root_approved:
   if not args.approved_plan or not args.output_root:parser.error('approved plan/output root required')
   print(run_quant_only(args.approved_plan,args.output_root,True))
  else:
   if not args.parent_dir or not args.parent_plan or not args.plan_output:parser.error('parent dir/plan and exclusive plan output required')
   receipt=quant_only_plan(args.parent_dir,args.parent_plan);dump_exclusive(args.plan_output,receipt);print(receipt['receipt_sha256'])
 elif args.execute_root_approved:
  if not args.approved_plan or not args.output_root:parser.error('approved plan/output root required')
  print(run(args.approved_plan,args.output_root,True))
 else:
  if not args.cache or not args.plan_output:parser.error('plan mode requires cache/exclusive output')
  receipt=plan(args.cache);dump_exclusive(args.plan_output,receipt);print(receipt['receipt_sha256'])

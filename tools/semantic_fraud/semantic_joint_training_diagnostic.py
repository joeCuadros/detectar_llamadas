"""One bounded final-checkpoint TRAIN diagnostic, never training or selection."""
import argparse
import json
import time
import uuid
from pathlib import Path
import semantic_joint_encoder_probe as p

TERMINAL_SHA='9a4ce4ab5ae4ad816d258411b5221676d12620b894098c8d22faa32814844ef0'
CHECKPOINT_SHA='2fd0b6966055f886a5b4fbeac04d4e01f03c4116ef4d8535148c6a9cb1969add'
PROBE_SHA='3fe61e0db67eb1df18934c7ac0fb8142a10c67900cd3d3826f0eb256b0d2b144'
LAST2_RECEIPT_SHA='9c7e6a245904b6964f4685d16edf5fdccc9cc4d162c4a5fed73ec78620494276'

def final_identity(directory):
 directory=Path(directory)
 if p.sha_bytes(Path(p.__file__).read_bytes())!=PROBE_SHA:raise ValueError('training probe source changed')
 if p.sha_bytes((directory/'terminal-receipt.json').read_bytes())!=TERMINAL_SHA or p.sha_bytes((directory/'final-last2-experiment.pt').read_bytes())!=CHECKPOINT_SHA:raise ValueError('final checkpoint/terminal bytes mismatch')
 terminal=json.loads((directory/'terminal-receipt.json').read_text(encoding='utf-8'))
 if terminal['status']!='terminal_fixed_final_last2' or terminal['optimizer_steps']!=60 or terminal['approved_receipt']['receipt_sha256']!=LAST2_RECEIPT_SHA:raise ValueError('final state metadata mismatch')
 return terminal

def restore_state(module,state):
 expected={'last_two_blocks','concern','modality','last2_receipt_sha256'}
 if set(state)!=expected or state['last2_receipt_sha256']!=LAST2_RECEIPT_SHA or set(state['last_two_blocks'])!={'10','11'}:raise ValueError('exact checkpoint schema required')
 targets=[(module.encoder.encoder.layer[i],state['last_two_blocks'][str(i)])for i in (10,11)]+[(module.concern,state['concern']),(module.modality,state['modality'])]
 import torch
 for target,values in targets:
  original=target.state_dict()
  if set(original)!=set(values) or any(values[k].shape!=original[k].shape or not torch.isfinite(values[k]).all()for k in original):raise ValueError('state tensor shape/nonfinite mismatch')
 for target,values in targets:target.load_state_dict(values,strict=True)

def summarize(rows):
 matrix=[[0]*6 for _ in range(6)];concern={'TP':0,'FP':0,'FN':0,'TN':0};errors=[];support={name:0 for name in p.MODALITIES};predicted=dict(support);masked=[]
 for row in rows:
  a=row['targets']['modality_target'];b=p.MODALITIES.index(row['hypothesis']['modality']);matrix[a][b]+=1;support[p.MODALITIES[a]]+=1;predicted[p.MODALITIES[b]]+=1
  truth=row['targets']['concern_target'];prediction=int(row['hypothesis']['raw_concern_indication'])
  if row['targets']['concern_loss_mask']==0:masked.append(row['id'])
  else:concern[('TP'if truth else'FP')if prediction else('FN'if truth else'TN')]+=1
  if a!=b or (row['targets']['concern_loss_mask'] and truth!=prediction):errors.append({'id':row['id'],'modality_expected':p.MODALITIES[a],'modality_predicted':p.MODALITIES[b],'concern_expected':truth,'concern_predicted':prediction,'concern_mask':row['targets']['concern_loss_mask']})
 return {'rows':len(rows),'concern_unmasked':concern,'masked_concern_ids':masked,'modality_order':list(p.MODALITIES),'modality_matrix':matrix,'modality_support':support,'modality_predicted':predicted,'modality_correct':sum(matrix[i][i]for i in range(6)),'errors':errors,'head_conflicts':[r['id']for r in rows if r['hypothesis']['head_conflict']]}

def run(dataset,directory,output_root,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('explicit root GO required')
 terminal=final_identity(directory);approved=terminal['approved_receipt'];bootstrap=approved['current_bootstrap'];rows=p.read_authored80(dataset);split=p.freeze_split(rows)
 if split!=bootstrap['split']or p.cache_manifest(bootstrap['model_manifest']['cache_path'])!=bootstrap['model_manifest']:raise ValueError('split/cache changed')
 out=Path(output_root)/('train-diagnostic-'+uuid.uuid4().hex);out.mkdir(parents=True,exist_ok=False)
 def save(name,value):
  with(out/name).open('xb')as f:f.write(json.dumps(value,indent=2,ensure_ascii=False).encode('utf-8'))
 freeze={'kind':'FINAL_TRAIN48_FIT_DIAGNOSTIC','terminal_sha256':TERMINAL_SHA,'checkpoint_sha256':CHECKPOINT_SHA,'source_sha256':p.sha_bytes(Path(__file__).read_bytes()),'probe_sha256':PROBE_SHA,'data_sha256':p.DATA_SHA,'cpu_threads':2,'maximum_wall_seconds':60,'scope':'training fit only, no generalization accuracy, training, tuning, threshold selection or additional datasets'}
 save('execution-freeze.json',freeze);start=time.perf_counter()
 def budget():
  if time.perf_counter()-start>60:raise RuntimeError('diagnostic60s exceeded; no restart')
 try:
  import torch
  torch.set_num_threads(2);torch.manual_seed(42)
  tokenizer,encoder=p.local_encoder_load(bootstrap['model_manifest'],execution_authorized=True);budget()
  module=p.joint_module(encoder,execution_authorized=True)
  state=torch.load(Path(directory)/'final-last2-experiment.pt',map_location='cpu',weights_only=True);restore_state(module,state);module.eval()
  byid={r['id']:r for r in rows};ids=split['train_ids'];predictions=[]
  with torch.no_grad():
   for offset in range(0,48,8):
    budget();names=ids[offset:offset+8];values=[p.prepare_example(tokenizer,byid[i])for i in names]
    if any(v['status']!='READY'for v in values):raise ValueError('whole fragment unavailable')
    width=max(len(v['input_ids'])for v in values);pad=tokenizer.pad_token_id
    x=torch.tensor([v['input_ids']+[pad]*(width-len(v['input_ids']))for v in values]);m=torch.tensor([v['attention_mask']+[0]*(width-len(v['attention_mask']))for v in values]);outputs=module(x,m)
    for k,ident in enumerate(names):
     a=int(outputs['concern_logits'][k].argmax());b=int(outputs['modality_logits'][k].argmax());predictions.append({'id':ident,'targets':p.label_targets(byid[ident]),'concern_logits':outputs['concern_logits'][k].tolist(),'modality_logits':outputs['modality_logits'][k].tolist(),'hypothesis':p.hypothesis_from_heads(a,b),'origin':values[k]['origin']})
  budget();final_identity(directory)
  if p.cache_manifest(bootstrap['model_manifest']['cache_path'])!=bootstrap['model_manifest']or p.sha_bytes(Path(dataset).read_bytes())!=p.DATA_SHA:raise ValueError('cache/data changed during diagnostic')
  save('train48-predictions.json',predictions);summary=summarize(predictions);save('train48-summary.json',summary)
  save('terminal-receipt.json',dict(freeze,status='terminal_train_diagnostic_only',wall_s=time.perf_counter()-start,predictions=48,optimizer_steps=0));return out
 except Exception as error:
  save('stopped-receipt.json',dict(freeze,status='stopped_no_restart',wall_s=time.perf_counter()-start,error=repr(error)));raise

if __name__=='__main__':
 parser=argparse.ArgumentParser();parser.add_argument('--dataset',default=str(Path(__file__).with_name('behavior_challenge_clauses.jsonl')));parser.add_argument('--final-directory',required=True);parser.add_argument('--output-root',required=True);parser.add_argument('--execute-root-approved',action='store_true');args=parser.parse_args()
 print(run(args.dataset,args.final_directory,args.output_root,args.execute_root_approved))

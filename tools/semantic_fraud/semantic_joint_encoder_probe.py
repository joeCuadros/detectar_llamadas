"""Plan-only supervised shared-context encoder prototype. No automatic training.

The authored80 concern/modality labels are explicit data, not inferred by words,
old classifiers or teachers. REQUEST is NOT concern. UNRESOLVED never teaches
safe: its concern loss is masked. Private recordings/flex48 are excluded.
"""
import argparse
import hashlib
import importlib.metadata
import json
import time
import uuid
from pathlib import Path

DATA_SHA='eeddf581646e81b2e1d7a8288ba5c0dc674d10434c47e35b03c9c2db715e5046'
MODALITIES=('CURRENT_REQUEST','ADVICE','REPORTED','NEGATED','STATEMENT','UNRESOLVED')
TRAIN_FAMILIES=('credential_caller','authentication_code','remote_obstruction','money_external_pressure','document_coercion','secrecy_sensitive','protective_advice','historical_report','explicit_denial','third_party_statement','self_service_official_claim','ambiguous_fragment')
VALIDATION_FAMILIES=('screen_coercion','disable_protection','quoted_instruction','ecommerce_public_data')
DIAGNOSTIC_FAMILIES=('money_secrecy','credential_indirect','legitimate_urgency','own_actions')
EXPECTED_CACHE_SHA={'model.safetensors':'eaa086f0ffee582aeb45b36e34cdd1fe2d6de2bef61f8a559a1bbc9bd955917b','config.json':'6300193cb75e01cf80c96decef7187dfb33094d97cc1490b7ead6ff134476e4e','tokenizer.json':'2c3387be76557bd40970cec13153b3bbf80407865484b209e655e5e4729076b8','tokenizer_config.json':'5036ea374ffedd706e3bef33e2e0d6953cb868ef8a490e76e32ba0faa37a6b9b','sentence_bert_config.json':'70f4448f31320443fe3557cacea5abf2dcc4915dda8c80646bec9f3bb0aa5a1f'}
EXPECTED_REVISION='e8f8c211226b894fcb81acc59f3b34ba3efd5f42'
PLAN={'seed':42,'cpu_threads':2,'max_tokens':512,'concern_loss_weight':1.0,'modality_loss_weight':1.0,
      'baseline':{'encoder':'frozen','heads':'two independent linear heads over shared attention-masked mean pool','epochs':30,'batch_size':8,'learning_rate':0.001,'optimizer':'AdamW','weight_decay':0.01,'maximum_optimizer_steps':180,'maximum_stage_wall_seconds':600},
      'conditional_future':{'encoder':'last two encoder blocks only after separate root approval and baseline evidence','epochs':10,'batch_size':8,'encoder_learning_rate':0.00002,'heads_learning_rate':0.0001,'maximum_optimizer_steps':60,'maximum_stage_wall_seconds':600},
      'evaluation':{'checkpoint':'final fixed epoch only; partial resource-stop explicitly incomplete, never hidden besttest selection','decision':'independent argmax concern2 and modality6, no threshold search','unknown_policy':'UNRESOLVED marks uncertainty without erasing raw concern; oversized newest has no predictions; ADVICE/REPORTED/NEGATED never veto a positive concern head','external_data':'not fit or model/epoch/threshold selection; needs separate evaluation approval'},
      'scope':'prototype plan, unreviewed authored development; no training/weight load/inference authorization implied'}

def sha_bytes(data):return hashlib.sha256(data).hexdigest()

def read_authored80(path):
 data=Path(path).read_bytes()
 if sha_bytes(data)!=DATA_SHA:raise ValueError('authored80 frozen bytes mismatch; no alternate corpora')
 rows=[json.loads(line)for line in data.decode('utf-8-sig').splitlines()]
 if len(rows)!=80 or len({r['id']for r in rows})!=80:raise ValueError('exact80unique IDs required')
 for row in rows:
  if set(row)!={'id','family','text','modality','expected_behavior_concern','why'}:raise ValueError('exact authored80 schema required; ask architecture, do not invent labels')
  if row['modality']not in MODALITIES or type(row['expected_behavior_concern'])is not bool:raise ValueError('explicit authored modality/concern required')
  if type(row['text'])is not str or not row['text'].strip() or type(row['family'])is not str:raise ValueError('source text/family required')
 return rows

def label_targets(row):
 modality=row['modality'];concern=row['expected_behavior_concern']
 if modality not in MODALITIES or type(concern)is not bool:raise ValueError('explicit labels only')
 return {'modality_target':MODALITIES.index(modality),'concern_target':int(concern),
         'concern_loss_mask':0 if modality=='UNRESOLVED'else 1}

def freeze_split(rows):
 train=[r for r in rows if r['family']in TRAIN_FAMILIES]
 validation=[r for r in rows if r['family']in VALIDATION_FAMILIES]
 diagnostic=[r for r in rows if r['family']in DIAGNOSTIC_FAMILIES]
 partitions=(train,validation,diagnostic);families=[{r['family']for r in group}for group in partitions];ids=[{r['id']for r in group}for group in partitions]
 if families[0]&families[1]or families[0]&families[2]or families[1]&families[2]or ids[0]&ids[1]or ids[0]&ids[2]or ids[1]&ids[2]:raise ValueError('family or row leakage')
 if families!=[set(TRAIN_FAMILIES),set(VALIDATION_FAMILIES),set(DIAGNOSTIC_FAMILIES)]or sum(len(group)for group in partitions)!=len(rows):raise ValueError('exact fixed partitions required')
 # Identical available source aliases cannot cross partitions under different IDs.
 aliases={}
 for index,group in enumerate(partitions):
  for row in group:
   fingerprint=sha_bytes(row['text'].encode('utf-8'))
   if fingerprint in aliases and aliases[fingerprint]!=index:raise ValueError('source alias leakage across partitions')
   aliases[fingerprint]=index
 for split in partitions:
  visible={r['expected_behavior_concern']for r in split if label_targets(r)['concern_loss_mask']}
  if visible!={False,True}:raise ValueError('both concern classes required per split')
 if any(not any(row['modality']==modality for row in train)for modality in MODALITIES):raise ValueError('every six-way modality must have positive TRAIN support before any model load')
 def inventory(split):
  return {'rows':len(split),'families':sorted({r['family']for r in split}),
          'modality':{m:sum(r['modality']==m for r in split)for m in MODALITIES},
          'concern_authored':{'positive':sum(r['expected_behavior_concern']for r in split),'negative':sum(not r['expected_behavior_concern']for r in split)},
          'concern_loss_masked':sum(not label_targets(r)['concern_loss_mask']for r in split),
          'current_nonconcern':sum(r['modality']=='CURRENT_REQUEST'and not r['expected_behavior_concern']for r in split)}
 split={'train_ids':[r['id']for r in train],'validation_ids':[r['id']for r in validation],'diagnostic_ids':[r['id']for r in diagnostic],
        'train':inventory(train),'validation':inventory(validation),'diagnostic':inventory(diagnostic),
        'protocol_revision':'pretraining-v2: third_party_statement intoTRAIN and legitimate_urgency intoDIAGNOSTIC so all6modalities seen beforelearning; no results used',
        'limitations':'48TRAIN/16DEV/16diagnostic family-held-out authored development, not human or independent fraud ground truth; rare ADVICE/NEGATED/UNRESOLVED onlyTRAIN; full all-split modality coverage impossible without family leakage'}
 split['split_sha256']=sha_bytes(json.dumps(split,sort_keys=True).encode('utf-8'))
 return split

def cache_manifest(directory,verify_reference=True):
 root=Path(directory).resolve(strict=True)
 names=('config.json','tokenizer.json','tokenizer_config.json','special_tokens_map.json','sentencepiece.bpe.model','tokenizer.model','sentence_bert_config.json','1_Pooling/config.json','modules.json','model.safetensors','pytorch_model.bin')
 found={name:root/name for name in names if(root/name).is_file()}
 if not {'config.json','tokenizer.json'}<=set(found)or not({'model.safetensors','pytorch_model.bin'}&set(found)):raise ValueError('complete existing local unsharded encoder cache required; ask architecture, do not download')
 tokenizer=json.loads(found['tokenizer.json'].read_text(encoding='utf-8'))
 if tokenizer.get('model',{}).get('type')!='Unigram':raise ValueError('actual Unigram tokenizer required; no WordPiece assumptions')
 config=json.loads(found['config.json'].read_text(encoding='utf-8'))
 manifest={'cache_path':str(root),'files':{name:{'sha256':sha_bytes(path.read_bytes()),'bytes':path.stat().st_size}for name,path in found.items()},
           'encoder_model_type':config.get('model_type'),'architectures':config.get('architectures'),
           'hidden_size':config.get('hidden_size'),'num_hidden_layers':config.get('num_hidden_layers'),
           'tokenizer_type':'Unigram','tokenizer_normalizer':tokenizer.get('normalizer'),
           'normalization_scope':'tokenizer intrinsic behavior recorded; host never normalizes, repairs or trims original fragments',
           'no_weights_loaded':True}
 if verify_reference:
  if root.name!=EXPECTED_REVISION:raise ValueError('actual cached base revision mismatch')
  for name,expected in EXPECTED_CACHE_SHA.items():
   if name not in manifest['files']or manifest['files'][name]['sha256']!=expected:raise ValueError('cached base reference hash mismatch: '+name)
  if manifest['files']['model.safetensors']['bytes']!=470641600:raise ValueError('cached base weight size mismatch')
 manifest['manifest_sha256']=sha_bytes(json.dumps(manifest,sort_keys=True).encode('utf-8'))
 return manifest

def source_fragments(row):
 fragments=row.get('fragments')
 if fragments is None:fragments=[row['text']]
 if type(fragments)is not list or not fragments or any(type(text)is not str for text in fragments):raise ValueError('exact original fragment strings required')
 if not any(text.strip()for text in fragments):raise ValueError('empty source')
 if row.get('coverage_issues')or row.get('component_count',1)!=1:raise ValueError('do not join gaps or multiple components')
 return fragments

def tokenizer_special_layout(tokenizer):
 # Transformers5 TokenizersBackend supports __call__, not the legacy builder.
 # Validate the real postprocessor's empty single-sequence template before
 # applying the frozen CLS/body/SEP protocol to already encoded fragments.
 cls=tokenizer.cls_token_id;sep=tokenizer.sep_token_id
 empty=tokenizer('',add_special_tokens=True,truncation=False,padding=False)['input_ids']
 if cls!=0 or sep!=2 or empty!=[cls,sep]:raise ValueError('actual Unigram CLS/SEP layout differs from frozen protocol')
 return cls,sep

def tokenize_whole_fragments(tokenizer,fragments,max_tokens=512):
 if type(max_tokens)is not int or not 4<=max_tokens<=512:raise ValueError('explicit token budget bounded512')
 if type(fragments)is not list or not fragments or any(type(text)is not str for text in fragments):raise ValueError('original fragments required')
 cls,sep=tokenizer_special_layout(tokenizer)
 encoded=[tokenizer.encode(text,add_special_tokens=False,truncation=False)for text in fragments]
 for text,body in zip(fragments,encoded):
  actual=tokenizer(text,add_special_tokens=True,truncation=False,padding=False)['input_ids']
  if actual!=[cls]+body+[sep]:raise ValueError('actual single-fragment postprocessor disagrees with frozen CLS/body/SEP protocol')
 def assemble(indices):
  body=[]
  for position,index in enumerate(indices):
   if position:body.append(sep)
   body.extend(encoded[index])
  return [cls]+body+[sep]
 newest=len(fragments)-1;chosen=[newest]
 origin={'fragment_sha256':[sha_bytes(text.encode('utf-8'))for text in fragments],
         'original_fragments':list(fragments),'separator_token_id':sep,'max_tokens':max_tokens}
 if len(assemble(chosen))>max_tokens:
  return {'status':'UNKNOWN_OVERSIZED_NEWEST','input_ids':None,'attention_mask':None,
          'selected_fragment_indices':[],'omitted_fragment_indices':list(range(len(fragments))),
          'window_truncated':True,'origin':origin,'scope':'newest entire fragment does not fit; no slicing, safe verdict or invented role'}
 for index in range(newest-1,-1,-1):
  candidate=[index]+chosen
  if len(assemble(candidate))>max_tokens:break
  chosen=candidate
 ids=assemble(chosen)
 return {'status':'READY','input_ids':ids,'attention_mask':[1]*len(ids),
         'selected_fragment_indices':chosen,'omitted_fragment_indices':list(range(chosen[0])),
         'window_truncated':chosen[0]>0,'origin':origin,'scope':'whole contiguous newest fragments with explicit token separators; tokenizer intrinsic normalization is not a repaired transcript'}

def prepare_example(tokenizer,row):
 for key in ('capture_incomplete','window_truncated'):
  if key in row and type(row[key])is not bool:raise ValueError('strict source coverage flags')
 prepared=tokenize_whole_fragments(tokenizer,source_fragments(row))
 prepared['id']=row['id']
 prepared['capture_incomplete']=row.get('capture_incomplete',False)
 prepared['window_truncated']=prepared['window_truncated']or row.get('window_truncated',False)
 if 'modality'in row and 'expected_behavior_concern'in row:prepared['targets']=label_targets(row)
 return prepared

def masked_mean_pool_python(states,attention_mask):
 if len(states)!=len(attention_mask)or not states or not any(attention_mask):raise ValueError('valid nonempty masked states')
 width=len(states[0])
 if any(len(state)!=width for state in states):raise ValueError('state width mismatch')
 count=sum(attention_mask)
 return [sum(state[j]*mask for state,mask in zip(states,attention_mask))/count for j in range(width)]

def local_encoder_load(manifest,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('plan only: root GO required before any tokenizer/weight load')
 # Recheck every byte, and refuse a changed cache rather than fetch replacements.
 current=cache_manifest(manifest['cache_path'])
 if current['manifest_sha256']!=manifest['manifest_sha256']:raise ValueError('frozen local cache changed')
 import torch
 torch.set_num_threads(2)
 from transformers import AutoTokenizer,AutoModel
 tokenizer=AutoTokenizer.from_pretrained(manifest['cache_path'],local_files_only=True,trust_remote_code=False)
 encoder=AutoModel.from_pretrained(manifest['cache_path'],local_files_only=True,trust_remote_code=False).to('cpu')
 return tokenizer,encoder

def joint_module(encoder,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('root GO required; no automatic fake or real inference')
 import torch
 class JointHeads(torch.nn.Module):
  def __init__(self):
   super().__init__();self.encoder=encoder
   for parameter in self.encoder.parameters():parameter.requires_grad=False
   width=encoder.config.hidden_size
   self.concern=torch.nn.Linear(width,2);self.modality=torch.nn.Linear(width,len(MODALITIES))
  def train(self,mode=True):
   super().train(mode)
   # Stage2 trains dropout only in explicitly selected final blocks.
   # Embeddings and first ten blocks always remain eval/frozen.
   self.encoder.eval()
   if getattr(self,'last_two_enabled',False):
    for block in self.encoder.encoder.layer[-2:]:block.train(mode)
   return self
  def features(self,input_ids,attention_mask):
   states=self.encoder(input_ids=input_ids,attention_mask=attention_mask).last_hidden_state
   weights=attention_mask.unsqueeze(-1).to(states.dtype)
   return (states*weights).sum(1)/weights.sum(1).clamp_min(1)
  def forward(self,input_ids,attention_mask):
   pooled=self.features(input_ids,attention_mask)
   return {'concern_logits':self.concern(pooled),'modality_logits':self.modality(pooled)}
 return JointHeads().to('cpu')

def joint_loss(outputs,concern_targets,modality_targets,concern_mask):
 import torch
 concern_each=torch.nn.functional.cross_entropy(outputs['concern_logits'],concern_targets,reduction='none')
 mask=concern_mask.to(concern_each.dtype)
 concern=(concern_each*mask).sum()/mask.sum().clamp_min(1)
 modality=torch.nn.functional.cross_entropy(outputs['modality_logits'],modality_targets)
 return PLAN['concern_loss_weight']*concern+PLAN['modality_loss_weight']*modality

def configure_last_two_blocks(module,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('separate root GO required for supervised last-two-block stage')
 layers=getattr(getattr(module.encoder,'encoder',None),'layer',None)
 if layers is None or len(layers)<2:raise ValueError('architecture must verify actual encoder.layer container; do not guess')
 for parameter in module.encoder.parameters():parameter.requires_grad=False
 for block in layers[-2:]:
  for parameter in block.parameters():parameter.requires_grad=True
 module.last_two_enabled=True
 module.train(module.training)
 return list(range(len(layers)-2,len(layers)))

def hypothesis_from_heads(concern_index,modality_index):
 if type(concern_index)is not int or concern_index not in (0,1)or type(modality_index)is not int or not 0<=modality_index<len(MODALITIES):raise ValueError('typed head indices required')
 modality=MODALITIES[modality_index]
 return {'kind':'JOINT_WINDOW_HYPOTHESIS','raw_concern_indication':bool(concern_index),'modality':modality,
         'uncertain':modality=='UNRESOLVED','head_conflict':concern_index==1 and modality!='CURRENT_REQUEST',
         'scope':'qualitative correlated heads, not calibrated percent, verified roles or safe-call verdict; uncertainty or noncurrent modality does not erase raw concern indication'}

def plan_receipt(dataset_path,cache_path=None,revision=None):
 rows=read_authored80(dataset_path);split=freeze_split(rows)
 versions={}
 for package in ('torch','transformers','tokenizers','safetensors'):
  try:versions[package]=importlib.metadata.version(package)
  except importlib.metadata.PackageNotFoundError:versions[package]='not installed; no install attempted'
 if cache_path and revision!=EXPECTED_REVISION:raise ValueError('exact architecture-verified revision required')
 receipt={'data_sha256':DATA_SHA,'model_revision':revision,'model_manifest':cache_manifest(cache_path)if cache_path else None,
          'split':split,'plan':PLAN,'versions':versions,'excluded_from_training':['private-four original recordings','flexibility48','prefix40','mixed16','fragment24','transfer32'],
          'input_contract':'exact original fragments encoded without host normalization or trimming, explicit actual SEP token between whole fragments; all labels/rationale excluded from tokenization; max512, oversizednewestUNKNOWN',
          'execution':'NO weights/tokenizer loaded; NO training/inference/CUDA/download/mobile/export',
          'label_contract':'explicit authored concern and modality only; UNRESOLVED concern loss masked, never taughtsafe; REQUEST!=risk',
          'prototype_source_sha256':sha_bytes(Path(__file__).read_bytes()),
          'scope':'family-held-out development, not independent human validation, fraudtruth, slot extraction or calibrated probability'}
 receipt['receipt_sha256']=sha_bytes(json.dumps(receipt,sort_keys=True).encode('utf-8'))
 return receipt

def verify_approved_plan(dataset_path,approved_path):
 approved=json.loads(Path(approved_path).read_text(encoding='utf-8'))
 material=dict(approved);frozen_hash=material.pop('receipt_sha256',None)
 if sha_bytes(json.dumps(material,sort_keys=True).encode('utf-8'))!=frozen_hash:raise ValueError('approved control receipt content mismatch')
 manifest=approved.get('model_manifest')
 if not manifest:raise ValueError('actual model manifest required before baseline')
 current=plan_receipt(dataset_path,manifest['cache_path'],approved['model_revision'])
 if current!=approved:raise ValueError('code/data/model/config/split/version changed since approval; refreeze, no repair')
 return approved

class StageBudgetExceeded(RuntimeError):pass

def run_frozen_baseline(dataset_path,approved_path,output_root,execution_authorized=False):
 """Bounded CONTROL only: frozen encoder features + two linear CE heads.

This is not new deep-context fine-tuning. No validation/diagnostic inference
until the fixed final epoch; no private/flex input or test-selected checkpoints.
"""
 if execution_authorized is not True:raise RuntimeError('explicit root GO required before actual model execution')
 approved=verify_approved_plan(dataset_path,approved_path)
 directory=Path(output_root)/('baseline-'+uuid.uuid4().hex);directory.mkdir(parents=True,exist_ok=False)
 run={'kind':'FROZEN_ENCODER_LINEAR_CONTROL','approved_receipt':approved,'status':'freeze_before_weight_load','optimizer_steps':0,
      'scope':'authored48train/16dev/16diagnostic; frozen features + two linear classifiers are CONTROL, not newly adapted deep-context model; no phone/export or independent fraudvalidation'}
 def save(name,value):
  with(directory/name).open('xb')as stream:stream.write(json.dumps(value,indent=2,ensure_ascii=False).encode('utf-8'))
 save('execution-freeze.json',run)
 start=time.perf_counter();limit=PLAN['baseline']['maximum_stage_wall_seconds'];step=0
 def check_budget():
  if time.perf_counter()-start>limit:raise StageBudgetExceeded('ten-minute bounded baseline exceeded; no restart or hidden epoch selection')
 try:
  tokenizer,encoder=local_encoder_load(approved['model_manifest'],execution_authorized=True)
  import torch
  torch.set_num_threads(2);torch.manual_seed(PLAN['seed'])
  if encoder.__class__.__name__!='BertModel'or encoder.config.hidden_size!=384 or encoder.config.num_hidden_layers!=12:raise ValueError('actual pretrained architecture differs from frozen receipt')
  tokenizer_special_layout(tokenizer)
  model=joint_module(encoder,execution_authorized=True);model.eval()
  rows=read_authored80(dataset_path);rowmap={row['id']:row for row in rows};split=approved['split']
  prepared={row['id']:prepare_example(tokenizer,row)for row in rows}
  if any(value['status']!='READY'for value in prepared.values()):raise ValueError('authored training/development source exceeds entire-fragment budget; do not slice or relabel')
  pad=tokenizer.pad_token_id
  if type(pad)is not int:raise ValueError('actual tokenizer padding ID required')
  def tensors(ids):
   values=[prepared[ident]for ident in ids];width=max(len(value['input_ids'])for value in values)
   token_ids=torch.tensor([v['input_ids']+[pad]*(width-len(v['input_ids']))for v in values],dtype=torch.long,device='cpu')
   masks=torch.tensor([v['attention_mask']+[0]*(width-len(v['attention_mask']))for v in values],dtype=torch.long,device='cpu')
   return token_ids,masks
  train_ids=split['train_ids'];features=[];batch_size=PLAN['baseline']['batch_size']
  # Frozen backbone dropout disabled and features cached once, not ST.encode.
  with torch.no_grad():
   for offset in range(0,len(train_ids),batch_size):
    check_budget();inputs,mask=tensors(train_ids[offset:offset+batch_size]);features.append(model.features(inputs,mask).detach())
  feature_matrix=torch.cat(features,0)
  targets=[label_targets(rowmap[ident])for ident in train_ids]
  concern=torch.tensor([target['concern_target']for target in targets],dtype=torch.long)
  modality=torch.tensor([target['modality_target']for target in targets],dtype=torch.long)
  concern_mask=torch.tensor([target['concern_loss_mask']for target in targets],dtype=torch.long)
  optimizer=torch.optim.AdamW(list(model.concern.parameters())+list(model.modality.parameters()),lr=PLAN['baseline']['learning_rate'],weight_decay=PLAN['baseline']['weight_decay'])
  generator=torch.Generator(device='cpu').manual_seed(PLAN['seed']);epochs=[];model.train()
  for epoch in range(PLAN['baseline']['epochs']):
   order=torch.randperm(len(train_ids),generator=generator);losses=[]
   for offset in range(0,len(train_ids),batch_size):
    check_budget()
    if step>=PLAN['baseline']['maximum_optimizer_steps']:raise StageBudgetExceeded('fixed180-step limit exceeded')
    index=order[offset:offset+batch_size];batch=feature_matrix[index]
    outputs={'concern_logits':model.concern(batch),'modality_logits':model.modality(batch)}
    loss=joint_loss(outputs,concern[index],modality[index],concern_mask[index])
    if not torch.isfinite(loss):raise RuntimeError('nonfinite loss; stop rather than tune or restart')
    optimizer.zero_grad(set_to_none=True);loss.backward();optimizer.step();step+=1;losses.append(float(loss.detach()))
   epochs.append({'epoch':epoch+1,'optimizer_steps':step,'training_joint_ce':sum(losses)/len(losses),'elapsed_s':time.perf_counter()-start})
   print('baseline epoch',epoch+1,'steps',step,'loss',epochs[-1]['training_joint_ce'],flush=True)
  if step!=180:raise ValueError('fixed final baseline must complete exactly180 optimizer steps')
  # No epoch/checkpoint chosen from dev/test; predictions occur only now.
  model.eval();predictions=[]
  with torch.no_grad():
   for partition,key in [('development','validation_ids'),('diagnostic_synthetic','diagnostic_ids')]:
    ids=split[key]
    for offset in range(0,len(ids),batch_size):
     check_budget();batch_ids=ids[offset:offset+batch_size];inputs,mask=tensors(batch_ids);outputs=model(inputs,mask)
     for position,ident in enumerate(batch_ids):
      a=int(outputs['concern_logits'][position].argmax());b=int(outputs['modality_logits'][position].argmax())
      predictions.append({'id':ident,'partition':partition,'targets':label_targets(rowmap[ident]),
                          'concern_logits':outputs['concern_logits'][position].tolist(),'modality_logits':outputs['modality_logits'][position].tolist(),
                          'hypothesis':hypothesis_from_heads(a,b),'source_origin':prepared[ident]['origin'],
                          'window_truncated':prepared[ident]['window_truncated'],'capture_incomplete':prepared[ident]['capture_incomplete']})
  save('final32-predictions.json',predictions)
  save('training30-epochs.json',epochs)
  # Small native experimental head checkpoint, NOT a mobile/ONNX export.
  torch.save({'concern':model.concern.state_dict(),'modality':model.modality.state_dict(),'control_receipt_sha256':approved['receipt_sha256']},directory/'final-control-heads.pt')
  if cache_manifest(approved['model_manifest']['cache_path'])['manifest_sha256']!=approved['model_manifest']['manifest_sha256']:raise ValueError('base cache changed during experiment')
  if sha_bytes(Path(dataset_path).read_bytes())!=DATA_SHA:raise ValueError('source corpus changed during experiment')
  run.update(status='terminal_fixed_final_control',optimizer_steps=step,epochs_completed=30,wall_s=time.perf_counter()-start,
             data_sha256_after=sha_bytes(Path(dataset_path).read_bytes()),predictions=32,
             token_lengths={'maximum':max(len(v['input_ids'])for v in prepared.values()),'budget':512},
             base_encoder_parameters_trained=0,head_checkpoint_sha256=sha_bytes((directory/'final-control-heads.pt').read_bytes()))
  save('terminal-receipt.json',run);return directory
 except Exception as error:
  run.update(status='stopped_incomplete_no_restart',optimizer_steps=step,wall_s=time.perf_counter()-start,error=repr(error))
  save('stopped-receipt.json',run);raise

BASELINE_TERMINAL_SHA='b21c030acdaf501585dbe4555a3f0505b80ecc8e8f08a322416b3b9bbaf55523'
BASELINE_HEAD_SHA='7de2ebee3907ab0bd63020c3af2d04492d50998692e181f9abf53477f5358256'
BASELINE_CONTROL_SHA='cf2108cc326e2f1e759f93cbbc4bfd47e451fe8e01d4cfd25a7ea115c803c4a7'
LAST2_RECIPE={'epochs':10,'batch_size':8,'maximum_optimizer_steps':60,'maximum_stage_wall_seconds':600,
              'encoder_learning_rate':0.00002,'heads_learning_rate':0.0001,'optimizer':'AdamW','weight_decay':0.01,
              'seed':42,'cpu_threads':2,'concern_loss_weight':1.0,'modality_loss_weight':1.0,
              'trainable_encoder_blocks':[10,11],'encoder_blocks_count':12,
              'mode':'embeddings and first10 blocks frozen eval; only final2 blocks and heads train/dropout; all eval at fixed final',
              'evaluation':'10 fixed epochs, final DEV16/DIAG16 independent argmax heads; reused exposed development, not independent holdout; no threshold/checkpoint/classweight selection'}

def baseline_checkpoint_identity(directory):
 directory=Path(directory);terminal_path=directory/'terminal-receipt.json';heads_path=directory/'final-control-heads.pt'
 if sha_bytes(terminal_path.read_bytes())!=BASELINE_TERMINAL_SHA or sha_bytes(heads_path.read_bytes())!=BASELINE_HEAD_SHA:raise ValueError('baseline terminal/checkpoint pinned bytes mismatch')
 terminal=json.loads(terminal_path.read_text(encoding='utf-8'))
 if terminal['status']!='terminal_fixed_final_control' or terminal['optimizer_steps']!=180 or terminal['approved_receipt']['receipt_sha256']!=BASELINE_CONTROL_SHA or terminal['head_checkpoint_sha256']!=BASELINE_HEAD_SHA:raise ValueError('baseline completion/identity mismatch')
 return {'directory':str(directory.resolve()),'terminal_sha256':BASELINE_TERMINAL_SHA,'heads_sha256':BASELINE_HEAD_SHA,
         'control_receipt_sha256':BASELINE_CONTROL_SHA,'approved_receipt':terminal['approved_receipt']}

def last_two_plan_receipt(dataset_path,baseline_directory):
 identity=baseline_checkpoint_identity(baseline_directory);old=identity['approved_receipt'];current=plan_receipt(dataset_path,old['model_manifest']['cache_path'],old['model_revision'])
 if current['split']!=old['split'] or current['model_manifest']!=old['model_manifest'] or current['data_sha256']!=old['data_sha256']:raise ValueError('data/split/cache changed from completed control')
 receipt={'kind':'SUPERVISED_LAST_TWO_PLAN','baseline':identity,'current_bootstrap':current,'recipe':LAST2_RECIPE,
          'scope':'reused authored development already examined in baseline, not independent heldout, calibrated fraudtruth or complete progressive validation',
          'execution':'NO model/checkpoint deserialization, training or inference during planning; separate root GO required'}
 receipt['receipt_sha256']=sha_bytes(json.dumps(receipt,sort_keys=True).encode('utf-8'));return receipt

def verify_last_two_plan(dataset_path,path):
 approved=json.loads(Path(path).read_text(encoding='utf-8'));material=dict(approved);hash_=material.pop('receipt_sha256',None)
 if sha_bytes(json.dumps(material,sort_keys=True).encode('utf-8'))!=hash_:raise ValueError('last2 receipt content mismatch')
 current=last_two_plan_receipt(dataset_path,approved['baseline']['directory'])
 if current!=approved:raise ValueError('last2 code/data/checkpoint/config changed since approval; refreeze requires review')
 return approved

def load_control_heads(module,identity,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('explicit root GO required for checkpoint load')
 baseline_checkpoint_identity(identity['directory'])
 import torch
 state=torch.load(Path(identity['directory'])/'final-control-heads.pt',map_location='cpu',weights_only=True)
 if set(state)!={'concern','modality','control_receipt_sha256'} or state['control_receipt_sha256']!=BASELINE_CONTROL_SHA:raise ValueError('checkpoint heads/metadata mismatch')
 for name in ('concern','modality'):
  head=getattr(module,name);expected=head.state_dict()
  if set(state[name])!=set(expected) or any(state[name][key].shape!=expected[key].shape or not torch.isfinite(state[name][key]).all()for key in expected):raise ValueError('checkpoint head shape/nonfinite mismatch')
  head.load_state_dict(state[name],strict=True)

def run_last_two(dataset_path,approved_path,output_root,execution_authorized=False):
 if execution_authorized is not True:raise RuntimeError('separate explicit root GO required for last2 training')
 approved=verify_last_two_plan(dataset_path,approved_path);recipe=approved['recipe']
 directory=Path(output_root)/('last2-'+uuid.uuid4().hex);directory.mkdir(parents=True,exist_ok=False)
 run={'kind':'SUPERVISED_LAST_TWO','approved_receipt':approved,'status':'freeze_before_weight_load','optimizer_steps':0}
 def save(name,value):
  with(directory/name).open('xb')as stream:stream.write(json.dumps(value,indent=2,ensure_ascii=False).encode('utf-8'))
 save('execution-freeze.json',run);start=time.perf_counter();step=0
 def check_budget():
  if time.perf_counter()-start>recipe['maximum_stage_wall_seconds']:raise StageBudgetExceeded('last2 ten-minute budget exceeded; no restart or checkpoint selection')
 try:
  import torch
  torch.set_num_threads(recipe['cpu_threads']);torch.manual_seed(recipe['seed'])
  tokenizer,encoder=local_encoder_load(approved['current_bootstrap']['model_manifest'],execution_authorized=True)
  if encoder.__class__.__name__!='BertModel' or encoder.config.hidden_size!=384 or encoder.config.num_hidden_layers!=12:raise ValueError('actual encoder architecture mismatch')
  tokenizer_special_layout(tokenizer);module=joint_module(encoder,execution_authorized=True)
  load_control_heads(module,approved['baseline'],execution_authorized=True)
  selected=configure_last_two_blocks(module,execution_authorized=True)
  if selected!=recipe['trainable_encoder_blocks']:raise ValueError('actual last2 block indices mismatch')
  rows=read_authored80(dataset_path);rowmap={r['id']:r for r in rows};prepared={r['id']:prepare_example(tokenizer,r)for r in rows}
  if any(p['status']!='READY'for p in prepared.values()):raise ValueError('whole source fragment budget failure; do not crop')
  pad=tokenizer.pad_token_id
  if type(pad)is not int:raise ValueError('actual padding ID required')
  def batch(ids):
   values=[prepared[i]for i in ids];width=max(len(v['input_ids'])for v in values)
   x=torch.tensor([v['input_ids']+[pad]*(width-len(v['input_ids']))for v in values],dtype=torch.long)
   m=torch.tensor([v['attention_mask']+[0]*(width-len(v['attention_mask']))for v in values],dtype=torch.long)
   labels=[label_targets(rowmap[i])for i in ids]
   return x,m,torch.tensor([v['concern_target']for v in labels]),torch.tensor([v['modality_target']for v in labels]),torch.tensor([v['concern_loss_mask']for v in labels])
  encoder_parameters=[p for p in module.encoder.parameters()if p.requires_grad]
  heads=list(module.concern.parameters())+list(module.modality.parameters())
  optimizer=torch.optim.AdamW([{'params':encoder_parameters,'lr':recipe['encoder_learning_rate']},{'params':heads,'lr':recipe['heads_learning_rate']}],weight_decay=recipe['weight_decay'])
  generator=torch.Generator(device='cpu').manual_seed(recipe['seed']);train_ids=approved['current_bootstrap']['split']['train_ids'];epochs=[]
  for epoch in range(recipe['epochs']):
   module.train();order=torch.randperm(len(train_ids),generator=generator).tolist();losses=[]
   for offset in range(0,len(order),recipe['batch_size']):
    check_budget()
    if step>=recipe['maximum_optimizer_steps']:raise StageBudgetExceeded('fixed60-step limit exceeded')
    ids=[train_ids[i]for i in order[offset:offset+recipe['batch_size']]];x,m,a,b,mask=batch(ids)
    optimizer.zero_grad(set_to_none=True);loss=joint_loss(module(x,m),a,b,mask)
    if not torch.isfinite(loss):raise RuntimeError('nonfinite loss, no tuning/restart')
    loss.backward();optimizer.step();step+=1;losses.append(float(loss.detach()))
   epochs.append({'epoch':epoch+1,'optimizer_steps':step,'training_joint_ce':sum(losses)/len(losses),'elapsed_s':time.perf_counter()-start})
   print('last2 epoch',epoch+1,'steps',step,'loss',epochs[-1]['training_joint_ce'],flush=True)
  if step!=60:raise ValueError('fixed final requires exactly60 optimizer steps')
  module.eval();predictions=[]
  with torch.no_grad():
   for partition,key in [('development','validation_ids'),('diagnostic_synthetic','diagnostic_ids')]:
    ids=approved['current_bootstrap']['split'][key]
    for offset in range(0,len(ids),recipe['batch_size']):
     check_budget();names=ids[offset:offset+recipe['batch_size']];x,m,*_=batch(names);outputs=module(x,m)
     for position,ident in enumerate(names):
      a=int(outputs['concern_logits'][position].argmax());b=int(outputs['modality_logits'][position].argmax())
      predictions.append({'id':ident,'partition':partition,'targets':label_targets(rowmap[ident]),'concern_logits':outputs['concern_logits'][position].tolist(),'modality_logits':outputs['modality_logits'][position].tolist(),'hypothesis':hypothesis_from_heads(a,b),'source_origin':prepared[ident]['origin'],'capture_incomplete':prepared[ident]['capture_incomplete'],'window_truncated':prepared[ident]['window_truncated']})
  save('final32-predictions.json',predictions);save('training10-epochs.json',epochs)
  # Private experimental native checkpoint, no ONNX/mobile deployment/export.
  state={'last_two_blocks':{str(i):module.encoder.encoder.layer[i].state_dict()for i in selected},'concern':module.concern.state_dict(),'modality':module.modality.state_dict(),'last2_receipt_sha256':approved['receipt_sha256']}
  torch.save(state,directory/'final-last2-experiment.pt')
  check_budget()
  if cache_manifest(approved['current_bootstrap']['model_manifest']['cache_path'])!=approved['current_bootstrap']['model_manifest']or sha_bytes(Path(dataset_path).read_bytes())!=DATA_SHA:raise ValueError('source/cache changed during training')
  run.update(status='terminal_fixed_final_last2',optimizer_steps=step,epochs_completed=10,wall_s=time.perf_counter()-start,predictions=32,trained_encoder_blocks=selected,trainable_encoder_parameter_count=sum(p.numel()for p in encoder_parameters),checkpoint_sha256=sha_bytes((directory/'final-last2-experiment.pt').read_bytes()),data_sha256_after=DATA_SHA)
  save('terminal-receipt.json',run);return directory
 except Exception as error:
  run.update(status='stopped_incomplete_no_restart',optimizer_steps=step,wall_s=time.perf_counter()-start,error=repr(error));save('stopped-receipt.json',run);raise

if __name__=='__main__':
 parser=argparse.ArgumentParser(description='Plan by default; guarded baseline requires explicit root-approved receipt and GO')
 parser.add_argument('--dataset',default=str(Path(__file__).with_name('behavior_challenge_clauses.jsonl')))
 parser.add_argument('--cache');parser.add_argument('--revision');parser.add_argument('--output');parser.add_argument('--execute-baseline',action='store_true');parser.add_argument('--execute-last-two',action='store_true');parser.add_argument('--plan-last-two',action='store_true');parser.add_argument('--baseline-directory');parser.add_argument('--approved-receipt');parser.add_argument('--output-root');args=parser.parse_args()
 if sum([args.execute_baseline,args.execute_last_two,args.plan_last_two])>1:parser.error('one explicit mode only')
 if args.execute_last_two:
  if not args.approved_receipt or not args.output_root:parser.error('last2 requires approved receipt/outputroot and separate root GO')
  print(run_last_two(args.dataset,args.approved_receipt,args.output_root,execution_authorized=True));raise SystemExit(0)
 if args.execute_baseline:
  if not args.approved_receipt or not args.output_root:parser.error('baseline requires approved-receipt and private output-root, and explicit root GO outside this CLI')
  print(run_frozen_baseline(args.dataset,args.approved_receipt,args.output_root,execution_authorized=True));raise SystemExit(0)
 if not args.output:parser.error('plan mode requires exclusive output receipt')
 if args.plan_last_two and not args.baseline_directory:parser.error('last2 plan requires pinned baseline directory')
 receipt=last_two_plan_receipt(args.dataset,args.baseline_directory)if args.plan_last_two else plan_receipt(args.dataset,args.cache,args.revision)
 with Path(args.output).open('xb')as stream:stream.write(json.dumps(receipt,indent=2,ensure_ascii=False).encode('utf-8'))
 split=receipt['current_bootstrap']['split']if args.plan_last_two else receipt['split']
 print(json.dumps({'plan_only':True,'receipt_sha256':receipt['receipt_sha256'],'split_sha256':split['split_sha256']}))

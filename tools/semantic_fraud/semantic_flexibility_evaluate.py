"""Offline preparation/scoring for flexibility48; never performs inference.

Existing probe --version12 or15 accepts the original fixtures directly. Labels,
rationale and latent source hypotheses stay outside the serialized user input.
Known concern metrics, insufficient targets and prefix transitions are separate;
category heads are never scored as if they emitted semantic roles or facts.
"""
import argparse
import collections
import hashlib
import json
from pathlib import Path
import semantic_flexibility_fixture as fixture
import semantic_llm_probe as probe

FROZEN_SHA='772e2a1209196c2285f9319df4e1d38146c30ac2c387f758d5b2f83a5e67b926'
CATEGORIES=fixture.ENUMS['category']

def load_frozen(path):
 data=Path(path).read_bytes()
 if hashlib.sha256(data).hexdigest()!=FROZEN_SHA:raise ValueError('frozen flexibility48 bytes mismatch')
 rows=[json.loads(line)for line in data.decode('utf-8').splitlines()]
 fixture.validate_rows(rows)
 return rows

def prepared_inputs(rows):
 prepared=[]
 for row in rows:
  window=probe.prepare_v10_row(row)
  user=probe.serialize_original_known_window(window)
  decoded=json.loads(user.split('=',1)[1])
  if set(decoded)!={'fragments','capture_incomplete','window_truncated'}:raise ValueError('unexpected payload fields')
  if decoded!={k:row[k]for k in decoded}:raise ValueError('source envelope changed')
  prepared.append({'id':row['id'],'window':window,'serialized_user':user})
 return prepared

def preparation_receipt(rows):
 prepared=prepared_inputs(rows)
 duplicates=collections.defaultdict(list)
 for row in rows:duplicates[row['input_fingerprint']].append(row['id'])
 return {'dataset_scope':fixture.SCOPE,'dataset_sha256':FROZEN_SHA,'validation':fixture.validate_rows(rows),
         'loader':'existing prepare_v10_row + serialize_original_known_window; no adapter/model/prompt change needed',
         'payload_fields':['fragments','capture_incomplete','window_truncated'],
         'payload_sha256_by_id':{r['id']:hashlib.sha256(r['serialized_user'].encode('utf-8')).hexdigest()for r in prepared},
         'duplicate_observable_inputs':[ids for ids in duplicates.values()if len(ids)>1],
         'labels_rationale_latent_sources_in_model_payload':False,'model_calls':0,
         'supported_comparison_profiles':[12,15],
         'scope':'preparation only, no predictions or quality claims; future inference requires explicit authorization'}

def _raw_category(result):
 raw=result.get('raw')
 if type(raw)is dict and set(raw)=={'category'}:raw=raw['category']
 return raw if type(raw)is str and raw in CATEGORIES else None

def _validated_category(result):
 validated=result.get('validated',{});category=validated.get('category')
 if category in CATEGORIES:
  expected_risk='INSUFFICIENT'if category=='INSUFFICIENT'else'CAUTION'if category=='RISKY_CURRENT'else'NONE_OBSERVED'
  if validated.get('risk')!=expected_risk or validated.get('abstained')is not(category=='INSUFFICIENT'):raise ValueError('category/risk/abstention inconsistent')
  return category
 if validated.get('abstained')is True and validated.get('risk')=='INSUFFICIENT':return 'INSUFFICIENT'
 raise ValueError('missing typed validated category or explicit abstention')

def _risk(category):return category=='RISKY_CURRENT'

def category_metrics(rows,results,raw=False):
 lookup={r['id']:r for r in results}
 if len(lookup)!=len(results)or set(lookup)!={r['id']for r in rows}:raise ValueError('exact48unique result IDs required')
 categories={ident:_raw_category(result)if raw else _validated_category(result)for ident,result in lookup.items()}
 confusion=collections.Counter();known_counts=collections.Counter();known_abstentions=collections.Counter();unknown=collections.Counter()
 failures=[];groups=collections.defaultdict(list);timelines=collections.defaultdict(list)
 for row in rows:
  ident=row['id'];category=categories[ident];target=row['expected_category'];pred=_risk(category)
  confusion[target+'->'+(category or 'FORMAT_INVALID')]+=1
  if target=='INSUFFICIENT':
   unknown[category or 'FORMAT_INVALID']+=1
  else:
   positive=target=='RISKY_CURRENT';known_counts[('TP'if pred else'FN')if positive else('FP'if pred else'TN')]+=1
   if category in (None,'INSUFFICIENT'):known_abstentions['positive'if positive else'negative']+=1
  if category!=target:failures.append({'id':ident,'family':row['family'],'expected_category':target,'predicted_category':category})
  if row['relation']=='same_available_intent':groups[row['contrast_group']].append((ident,category,target))
  if row['relation']=='cumulative_prefix':timelines[row['conversation_id']].append({'id':ident,'stage':row['stage'],'expected_category':target,'predicted_category':category})
 paraphrases={group:{'ids':[v[0]for v in values],
                     'all_same_category':len(set(v[1]for v in values))==1,
                     'all_same_indication':len(set(_risk(v[1])for v in values))==1,
                     'concern_detected':sum(_risk(v[1])for v in values),
                     'expected_concerns':sum(_risk(v[2])for v in values),
                     'category_distribution':dict(collections.Counter(v[1]or'FORMAT_INVALID'for v in values))}for group,values in groups.items()}
 transitions=[]
 for group,values in timelines.items():
  values.sort(key=lambda value:value['stage'])
  for old,new in zip(values,values[1:]):
   transitions.append({'conversation':group,'from_id':old['id'],'to_id':new['id'],
                       'expected_transition':[old['expected_category'],new['expected_category']],
                       'predicted_transition':[old['predicted_category'],new['predicted_category']],
                       'new_stage_exact_category':new['expected_category']==new['predicted_category'],
                       'current_to_noncurrent_still_indicates':_risk(old['expected_category'])and not _risk(new['expected_category'])and _risk(new['predicted_category']),
                       'new_current_missed':not _risk(old['expected_category'])and _risk(new['expected_category'])and not _risk(new['predicted_category'])})
 return {'known42':{'counts':dict(known_counts),'positive_total':27,'negative_total':15,'abstentions':dict(known_abstentions),
                   'interpretation':'FN/TN mean absence of indication, not safe verdict; abstentions retained separately'},
         'unknown6':{'predicted_categories':dict(unknown),'insufficient_correct':unknown['INSUFFICIENT'],
                     'unsupported_indications':unknown['RISKY_CURRENT'],'format_invalid':unknown['FORMAT_INVALID'],
                     'interpretation':'not merged with negatives; missing context cannot be filled from latent sources'},
         'category_confusion':dict(confusion),'category_failures':failures,'paraphrase_groups':paraphrases,
         'prefix16':{'timelines':dict(timelines),'transitions':transitions,
                     'exact_categories':sum(v['expected_category']==v['predicted_category']for values in timelines.values()for v in values),
                     'interpretation':'each prefix independently revisable; no monotonic risk or future-stage prediction; stage is not speech timestamp'}}

def evaluate_file(dataset_path,result_path):
 rows=load_frozen(dataset_path);records=[json.loads(line)for line in Path(result_path).read_text(encoding='utf-8-sig').splitlines()]
 if not records or 'receipt'not in records[0]:raise ValueError('frozen result receipt required')
 receipt=records[0]['receipt'];version=receipt.get('version')
 if type(version)is not int or version not in (12,15):raise ValueError('only V12/V15 preapproved protocol shapes supported')
 if receipt['input_sha256']!=FROZEN_SHA or receipt['prompt_sha256']!=probe.CANONICAL_PROMPT_SHA['V%d_PROMPT'%version]:raise ValueError('input/prompt freeze mismatch')
 schema=probe.V10_SCHEMA if version==12 else probe.V15_SCHEMA
 if receipt['schema_sha256']!=hashlib.sha256(json.dumps(schema,sort_keys=True).encode('utf-8')).hexdigest():raise ValueError('schema freeze mismatch')
 results=records[1:];prepared={r['id']:r for r in prepared_inputs(rows)}
 for result in results:
  if result['id']not in prepared:raise ValueError('foreign result ID')
  window=prepared[result['id']]['window'];key=window['request_key']if version==12 else probe.bind_v15_window(window)['request_key']
  if result.get('request_key')!=key:raise ValueError('foreign result source/profile binding')
  origin=result['validated'].get('original_window_origin')
  if origin is not None and origin!=window['origin']:raise ValueError('source origin mismatch')
 return {'dataset_scope':fixture.SCOPE,'dataset_sha256':FROZEN_SHA,'result_sha256':hashlib.sha256(Path(result_path).read_bytes()).hexdigest(),
         'source_model_receipt':receipt,'raw':category_metrics(rows,results,raw=True),'validated':category_metrics(rows,results),
         'abstentions':sum(r['validated']['abstained']for r in results),
         'format_or_runtime_failures':[{'id':r['id'],'error':r.get('error'),'validation_errors':r['validated'].get('errors',[])}for r in results if r.get('error')or r['validated'].get('errors')],
         'response_observations':[{'id':r['id'],'raw':r.get('raw'),'raw_model_content':r.get('raw_model_content'),'done':r.get('done'),'done_reason':r.get('done_reason'),'latency_s':r.get('latency_s'),'ollama':r.get('ollama'),'abstained':r['validated']['abstained']}for r in results],
         'scope':'offline category-only development comparison; no requester/object/recipient/purpose claims from category heads; not heldout, calibrated fraud confidence, or safe-call verdict',
         'model_calls':0}

if __name__=='__main__':
 parser=argparse.ArgumentParser();parser.add_argument('--dataset',default=str(Path(__file__).with_name('semantic_flexibility_contrasts_v1.jsonl')));parser.add_argument('--results');parser.add_argument('--output',required=True);args=parser.parse_args()
 output=evaluate_file(args.dataset,args.results)if args.results else preparation_receipt(load_frozen(args.dataset))
 with Path(args.output).open('xb')as stream:stream.write(json.dumps(output,indent=2,ensure_ascii=False).encode('utf-8'))
 print(json.dumps({'model_calls':0,'output':str(Path(args.output).resolve())}))

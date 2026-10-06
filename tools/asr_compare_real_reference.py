"""LOCAL offline scoring adapter; no ASR/device/network operations.

Uses asr_benchmark_suite scoring unchanged. Real first30 outputs deliberately
never scored against full human reference. Trim10 comparisons are experimental:
human acoustic alignment is not independently verified. Do not feed references
to models. Re-running refuses report overwrite to preserve prior snapshots.
"""
import argparse
import hashlib
import json
import statistics
from pathlib import Path

import asr_benchmark_suite as suite


def load(path):
    return json.loads(Path(path).read_text(encoding='utf8'))


def model_hashes(base):
    archive=load(base/'models/canary-archive-validation.json')
    result={}
    for row in archive['files']:
        path=base/row['path']
        name=Path(row['path']).name
        if name not in ('encoder.int8.onnx','decoder.int8.onnx','tokens.txt'):continue
        actual=suite.sha(path.read_bytes())
        if actual!=row['sha256']:raise ValueError('Local Canary model hash mismatch')
        result['tokens' if name=='tokens.txt' else name.split('.')[0]]=actual
    if set(result)!= {'encoder','decoder','tokens'}:raise ValueError('Incomplete Canary model assets')
    combined=suite.sha(json.dumps(result,sort_keys=True,separators=(',',':')).encode())
    return result,combined


def adapt_canary(record,fixture,base,hashes,combined):
    mode=record['mode']
    if mode not in ('narrowband8_linear2x','wideband16_control'):raise ValueError('Unknown Canary frontend mode')
    filekey='declared-linear2x.pcm.f32' if mode=='narrowband8_linear2x' else 'source16.wav'
    expected=fixture['files'][filekey];path=(base/expected['path']).resolve()
    errors=[]
    if Path(record['source_path']).resolve()!=path or record['source_sha256']!=expected['sha256'] or suite.sha(path.read_bytes())!=expected['sha256']:
        errors.append('source/hash mismatch')
    if record['model_sha256']!=hashes:errors.append('Canary model hash mismatch')
    if record.get('eos_reached') is not True or record.get('termination')!='eos':errors.append('decoder EOS absent')
    if record.get('input_coverage')!='all_source_samples_frontend_snip_edges_default':errors.append('unverified full input coverage')
    if record.get('complete') is not True or record.get('truncated') is not False:errors.append('incomplete/truncated')
    shape=record.get('features_shape',[])
    if len(shape)!=2 or shape[1]!=128 or shape[0]<1:errors.append('Canary frontend dimensions invalid')
    return {'fixture_id':fixture['id'],'model':'canary-180m-flash-int8','model_sha256':combined,
            'decode':{'strategy':'autoregressive_greedy','position_policy':record.get('position_policy'),'language':'es'},
            'frontend':'Canary_native_KNF128_'+mode,'device':'host_'+record.get('provider','unknown')+'_threads'+str(record.get('threads')),
            'complete':not errors,'truncated':record.get('truncated') is not False,'failed':bool(errors),
            'real_frames':fixture['real_frames'], # scoring adapter compatibility only, NOT Canary frontend shape.
            'canary_actual_feature_shape':shape,'duration_seconds':record['duration_seconds'],
            'inference_seconds':record['inference_seconds'],'hypothesis':record['text'],
            'raw_scores':{'scores_are_calibrated':False,'token_count':len(record.get('tokens',[]))},
            'validation_errors':errors,'source_sha256':record['source_sha256'],'model_component_sha256':hashes}


def canary_evaluate(base,manifest,hashes,combined):
    records=load(base/'canary-runs/records.json');fixtures={f['id']:f for f in manifest['fixtures']}
    adapted=[adapt_canary(r,fixtures[r['fixture_id']],base,hashes,combined) for r in records]
    report=suite.evaluate(manifest,adapted)
    report.update(adapter_metadata={'model_component_sha256':hashes,'combined_hash_definition':'SHA256 canonical sorted compact JSON component hash map',
                                    'real_frames_scope':'Manifest80 equivalent frame count for scoring adapter only; Canary actual KNF shape is separately preserved, not converted to Whisper.',
                                    'canary_frontend':'Native KNF128 with snip_edges; not Whisper Slaney128/profile1'},
                  adapted_runs=adapted,reference_policy='Scoring only, never inference prompt',
                  coverage={'narrowband_runs':sum(r['mode']=='narrowband8_linear2x' for r in records),'wideband_runs':sum(r['mode']=='wideband16_control' for r in records)},
                  cohort_complete=len(records)==27 and sum(r['mode']=='narrowband8_linear2x' for r in records)==22 and report['invalid_runs']==0,
                  real_call_scored_here=False)
    return report


def cohort_summary(rows,selected=None):
    """Shared scorer rows; aggregate only declared identical labeled cohort."""
    valid=[r for r in rows if r.get('valid') and r.get('accuracy_scored') and r.get('reference_words',0)>0 and
           (selected is None or r['fixture_id'] in selected)]
    groups={}
    for row in valid:
        key=json.dumps([row['model'],row['frontend'],row['device']],sort_keys=True)
        groups.setdefault(key,[]).append(row)
    results=[]
    for key,group in groups.items():
        model,frontend,device=json.loads(key)
        edits=sum(r['word_edits'] for r in group);n=sum(r['reference_words'] for r in group)
        number_edits=sum(r['numbers_equivalent_word_edits'] for r in group);number_n=sum(r['numbers_equivalent_reference_tokens'] for r in group)
        timed=[r for r in group if 'rtf' in r]
        results.append({'model':model,'frontend':frontend,'device':device,'fixtures':[r['fixture_id'] for r in group],
                        'runs':len(group),'strict_word_edits':edits,'strict_reference_words':n,'micro_wer':edits/n,
                        'numbers_equivalent_word_edits':number_edits,'numbers_equivalent_reference_tokens':number_n,'numbers_equivalent_micro_wer':number_edits/number_n,
                        'negation_missing_fixtures':[{'id':r['fixture_id'],'missing':r['negation_missing_tokens']} for r in group if r.get('negation_missing_tokens')],
                        'median_inference_seconds':statistics.median([r['inference_seconds'] for r in timed]) if timed else None,
                        'weighted_rtf':sum(r['inference_seconds'] for r in timed)/sum(r['input_duration_seconds'] for r in timed) if timed else None,
                        'scope':'Descriptive lexical scoring, same declared cohort; host and phone are separate devices, not comparable latency guarantees.'})
    return results


def critical_checks(reference,hypothesis):
    required=[str(x) for x in reference['critical_digit_order']]
    actual=suite.number_tokens(hypothesis)
    return {'critical_digit_order_required':reference['critical_digit_order'],
            'critical_digit_sequence_present':any(actual[i:i+len(required)]==required for i in range(len(actual)-len(required)+1)),
            'critical_negation_phrase_lexically_present':(' '.join(suite.tokens(reference['critical_negation'])) in ' '.join(suite.tokens(hypothesis))),
            'scope':'Descriptive lexical sequence only; not semantic correctness, calibration or fraud decision'}


def real_evaluate(base,reference,hashes,host_runs):
    source=(suite.c.ROOT/reference['source_pcm_project_path']).resolve()
    if suite.sha(source.read_bytes())!=reference['source_pcm_sha256'] or source.stat().st_size//2!=reference['source_span_samples_8khz'][1]:
        raise ValueError('Human reference PCM/hash/span mismatch')
    rows=[];excluded=[]
    for name in ('real-full','real-trim','real-first30'):
        record=load(base/'canary-runs'/(name+'.json'))
        valid=(record.get('model_sha256')==hashes and Path(record.get('source_path','')).resolve()==source and
               record.get('source_sha256')==reference['source_pcm_sha256'] and record.get('source_rate')==8000 and
               record.get('complete') is True and record.get('truncated') is False and record.get('eos_reached') is True and record.get('termination')=='eos')
        span=record['sample_span']
        row={'model':'canary-180m-flash-int8','frontend':'Canary_native_KNF128_source8_linear2x_final_hold','source_span':span,
             'complete':valid,'decoder_eos':record.get('eos_reached'),'hypothesis':record['text'],
             'inference_seconds':record['inference_seconds'],'rtf':record['inference_seconds']/record['duration_seconds'],
             'actual_frontend_shape':record['features_shape'],'empty_output':not record['text'].strip(),
             'scores_calibrated':False}
        if name=='real-first30':
            row['scoring_refusal']='First30 is a partial span: never score against full37.98s human reference';excluded.append(row);continue
        if span not in ([0,303840],[80000,303840]):raise ValueError('Unexpected Canary real span')
        row['comparison_scope']='full_call_human_reference' if span[0]==0 else 'experimental_trim10_vs_full_human_reference_alignment_NOT_verified'
        row['independent_human_alignment_verified']=False
        if valid:row.update(suite.score(reference['reference_verbatim'],record['text']),**critical_checks(reference,record['text']))
        else:row['scoring_refusal']='Invalid source/model/EOS/input coverage'
        rows.append(row)
    model_cache={}
    for record in host_runs:
        if not record['fixture_id'].startswith('real_'):continue
        if record.get('source_start_sample8k')!=80000 or record.get('source_end_sample8k')!=303840:
            excluded.append({'model':record['model'],'fixture_id':record['fixture_id'],'scoring_refusal':'Partial/unsupported source span; full human reference not used'});continue
        model=record['model']
        if model not in model_cache:
            path=(base/'models/hitz-small-es-ggml/ggml-model.bin' if model=='hitz-small-es' else base/'models'/('ggml-'+model+'.bin'))
            if not path.exists():path=suite.c.ROOT/'aplicativo/build/models'/('ggml-'+model+'.bin')
            h=hashlib.sha256()
            with path.open('rb') as f:
                for chunk in iter(lambda:f.read(1024*1024),b''):h.update(chunk)
            model_cache[model]=h.hexdigest()
        expected_path=(base/'real128/source_80000_to_303840.q8_128.mel.f32' if '128' in record['frontend'] else
                       suite.c.ROOT/'firmware/build/reference-call-20261004-013646/asr-segmentation/source_80000_to_303840.mel.f32')
        valid=(record.get('model_sha256')==model_cache[model] and record.get('fixture_sha256')==suite.sha(expected_path.read_bytes()) and
               record.get('complete') is True and record.get('truncated') is False and record.get('failed') is False and
               record.get('frame_exact') is True and record.get('real_frames')==2798)
        row={'model':model,'model_sha256':record['model_sha256'],'frontend':record['frontend'],'source_span':[80000,303840],
             'complete':valid,'hypothesis':record['hypothesis'],'inference_seconds':record['inference_seconds'],
             'rtf':record['inference_seconds']/27.98,'raw_scores':record.get('raw_scores'),'scores_calibrated':False,
             'concurrent_load':record.get('concurrent_load'),'timing_caution':record.get('timing_caution','Host workload not independently controlled'),
             'comparison_scope':'experimental_trim10_vs_full_human_reference_alignment_NOT_verified','independent_human_alignment_verified':False}
        if valid:row.update(suite.score(reference['reference_verbatim'],record['hypothesis']),**critical_checks(reference,record['hypothesis']))
        else:row['scoring_refusal']='Invalid model/fixture hash/frame coverage'
        rows.append(row)
    actual_models={r['model'] for r in rows if r['model']!='canary-180m-flash-int8' and r['complete']}
    expected_models={r['model'] for r in host_runs}
    return {'reference':reference,'rows':rows,'excluded_partial_spans':excluded,
            'requested_trim_models':sorted(expected_models),'missing_trim_models':sorted(expected_models-actual_models),
            'host_snapshot_complete_all_requested_trim_models':actual_models==expected_models,
            'host_snapshot_run_count':len(host_runs),
            'limitations':['Human user transcription is not independently acoustically aligned; strict scores are descriptive, not adjudicated WER.',
                           'Trim10 comparisons may omit reference speech and are experimental only; do not choose production fixedtrim based on them.',
                           'EOS with empty output is retained as an accuracy failure, never hidden or treated as truncation success.',
                           'Source recorder final warning is preserved; validated snapshot refers to bounded EOS interval only.',
                           'Host timings are not Android latency; no semantic fraud or calibrated score claim.']}


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--base',type=Path,required=True);p.add_argument('--canary-out',type=Path,required=True);p.add_argument('--real-out',type=Path,required=True);p.add_argument('--host-runs',type=Path,nargs='+');p.add_argument('--allow-partial-host',action='store_true');p.add_argument('--real-only',action='store_true');args=p.parse_args()
    if (not args.real_only and args.canary_out.exists()) or args.real_out.exists():raise ValueError('Reports already exist; use new names to preserve snapshots')
    manifest=load(args.base/'manifest.json');reference=load(args.base/'real-human-reference.json');hashes,combined=model_hashes(args.base)
    canary=canary_evaluate(args.base,manifest,hashes,combined)
    host_paths=args.host_runs or [args.base/'host-runs/joined-selected-base-small-medium-large-v3-turbo.json']
    host=[row for path in host_paths for row in load(path)];real=real_evaluate(args.base,reference,hashes,host)
    real['host_input_snapshots']=[{'path':str(path),'sha256':suite.sha(path.read_bytes())} for path in host_paths]
    selected=set(manifest['samsung_selected'])
    canary['selected5_narrowband_comparison']=cohort_summary([r for r in canary['rows'] if r['frontend'].endswith('narrowband8_linear2x')],selected)
    real['fair_selected5_canary']=canary['selected5_narrowband_comparison']
    real['fair_selected5_whisper_host']=cohort_summary(suite.evaluate(manifest,host)['rows'],selected)
    if not real['host_snapshot_complete_all_requested_trim_models'] and not args.allow_partial_host:raise ValueError('Host trim cohort still pending; wait or explicitly mark partial snapshot')
    reports=[(args.real_out,real)] if args.real_only else [(args.canary_out,canary),(args.real_out,real)]
    real['report_status']='COMPLETE_requested_model_cohort' if real['host_snapshot_complete_all_requested_trim_models'] else 'PARTIAL_host_snapshot_preserved'
    samsung=args.base/'reports/samsung-evaluation.json'
    if samsung.is_file():
        status=load(samsung)
        real['samsung_shared_scorer_snapshot']={'path':str(samsung),'sha256':suite.sha(samsung.read_bytes()),
                                               'invalid_runs':status['invalid_runs'],'groups':status['groups'],
                                               'scope':'Selected5 fixtures only; not the real-call comparison. Report left untouched.'}
        real['fair_selected5_whisper_samsung']=cohort_summary(status['rows'],selected)
    for path,data in reports:
        path.parent.mkdir(parents=True,exist_ok=True);path.write_text(json.dumps(data,indent=2,ensure_ascii=False),encoding='utf8')
    print(json.dumps({'canary_invalid':canary['invalid_runs'],'real_rows':len(real['rows']),'host_complete':real['host_snapshot_complete_all_requested_trim_models']}))


if __name__=='__main__':main()

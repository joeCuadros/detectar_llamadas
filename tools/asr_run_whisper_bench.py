"""Sequential LOCAL WSL CPU runner. No device/network/reference-as-prompt access."""
import argparse
import hashlib
import json
import subprocess
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BENCH = ROOT / 'firmware/build/asr-benchmark-20261004'
PROBE = BENCH / 'host/asr_host_probe'
REAL = ROOT / 'firmware/build/reference-call-20261004-013646'

def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(4*1024*1024), b''): h.update(chunk)
    return h.hexdigest()

def write_json(path, data):
    part = path.with_suffix(path.suffix+'.part')
    part.write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf8')
    part.replace(path)

def cases(manifest, all_labeled):
    chosen = manifest['fixtures'] if all_labeled else [f for f in manifest['fixtures']
        if f['samsung_selected'] or 'negative_non_speech_control' in f['tags']]
    result = []
    for f in chosen:
        files = f['files']
        result.append(dict(id=f['id'],frames=f['real_frames'],duration=f['duration_seconds'],
            path80=BENCH/files['q8.mel.f32']['path'],sha80=files['q8.mel.f32']['sha256'],
            path128=BENCH/files['experimental128.q8.mel.f32']['path'],
            sha128=files['experimental128.q8.mel.f32']['sha256'],unlabeled=False))
    if not all_labeled:
        known = {f['id']:f for f in manifest.get('unlabeled_real_artifacts',[])}
        for identifier,frames,start,end in [
            ('real_window_000000_003000.received.mel',3000,0,240000),
            ('real_source_80000_to_303840.mel',2798,80000,303840)]:
            f=known[identifier]; info=f['files']['mel']
            case=dict(id=identifier,frames=frames,duration=(end-start)/8000,
                path80=ROOT/info['project_path'],sha80=info['sha256'],path128=None,sha128=None,
                unlabeled=True,source_start=start,source_end=end)
            real128=BENCH/'real128/manifest.json'
            if real128.exists():
                experimental=json.loads(real128.read_text(encoding='utf8'))
                if experimental.get('live_MEL1_compatible') is not False: raise ValueError('Experimental profile must not claim live wire')
                span=next(v for v in experimental['variants'] if v['source_start_samples']==start and v['source_end_samples']==end)
                if span['real_frames']!=frames or span['shape']!=[128,3000]: raise ValueError('Real128 source span/frame mismatch')
                key=next(k for k in span['files'] if k.endswith('.q8_128.mel.f32'))
                case.update(path128=real128.parent/key,sha128=span['files'][key]['sha256'])
            result.append(case)
    return result

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--models',nargs='+',choices=['base','small','medium','large-v3-turbo','hitz-small-es'],default=['base','small','medium','large-v3-turbo'])
    p.add_argument('--all-labeled',action='store_true')
    p.add_argument('--only-fixtures',nargs='+')
    p.add_argument('--isolated',action='store_true',help='Only after other root benchmark workers have stopped')
    p.add_argument('--timeout',type=int,default=600)
    a=p.parse_args(); manifest=json.loads((BENCH/'manifest.json').read_text(encoding='utf8'))
    out=BENCH/('hitz-runs' if a.models==['hitz-small-es'] else 'host-runs'); out.mkdir(exist_ok=True)
    selected=cases(manifest,a.all_labeled); joined=[]
    if a.only_fixtures:
        by_id={case['id']:case for case in selected}
        selected=[by_id[identifier] for identifier in a.only_fixtures if identifier in by_id]
        if set(a.only_fixtures)!={case['id'] for case in selected}: raise ValueError('Unknown/unselected fixture')
    probe_sha=digest(PROBE)
    for model in a.models:
        weight=(BENCH/'models/hitz-small-es-ggml/ggml-model.bin' if model=='hitz-small-es'
            else ROOT/'aplicativo/build/models'/f'ggml-{model}.bin')
        model_sha=digest(weight)
        model_provenance=None
        if model=='hitz-small-es':
            model_provenance=json.loads((weight.parent/'conversion-validation.json').read_text(encoding='utf8'))
            if model_provenance['converted_sha256']!=model_sha or model_provenance['converted_bytes']!=weight.stat().st_size:
                raise ValueError('Converted HiTZ identity mismatch')
        bands=128 if model=='large-v3-turbo' else 80
        for case in selected:
            fixture=case[f'path{bands}']; expected=case[f'sha{bands}']
            if fixture is None:
                print(json.dumps(dict(model=model,fixture=case['id'],skipped='missing source-aligned experimental128 fixture')),flush=True)
                continue
            if digest(fixture)!=expected: raise ValueError('Fixture hash mismatch: '+case['id'])
            timing_suffix='isolated' if a.isolated else 'concurrent'
            output=out/f"{model}__{case['id']}__beam5__{timing_suffix}.json"
            provenance=output.with_suffix('.identity.json')
            identity=dict(model_sha256=model_sha,fixture_sha256=expected,probe_sha256=probe_sha,
                real_frames=case['frames'],bands=bands,beam=5,concurrent_load=not a.isolated)
            cached=False
            if output.exists() and provenance.exists():
                raw=json.loads(output.read_text(encoding='utf8'))
                cached=json.loads(provenance.read_text(encoding='utf8'))==identity and raw.get('status')=='ok'
            if not cached:
                begin=time.monotonic(); print(json.dumps(dict(model=model,fixture=case['id'],stage='running')),flush=True)
                try:
                    proc=subprocess.run([str(PROBE),str(weight),str(fixture),str(bands),str(case['frames']),'5',str(output)],
                        capture_output=True,text=True,timeout=a.timeout)
                    raw=json.loads(output.read_text(encoding='utf8')) if output.exists() else {'status':'error','error':'no_probe_output'}
                    raw['process_returncode']=proc.returncode
                except subprocess.TimeoutExpired:
                    raw={'status':'error','error':'timeout','process_returncode':-1}
                raw['process_wall_seconds']=time.monotonic()-begin
                raw['concurrent_load']=not a.isolated
                write_json(output,raw); write_json(provenance,identity)
            failed=raw.get('status')!='ok' or raw.get('process_returncode',0)!=0
            exact=raw.get('real_frames')==case['frames'] and raw.get('padded_frames')==3000 and raw.get('model_bands')==bands
            row=dict(fixture_id=case['id'],model=model,model_sha256=model_sha,fixture_sha256=expected,
                probe_sha256=probe_sha,decode='beam5/es/temp0/suppress_nst/no_context/audio_ctx0',
                raw_output_project_path=str(output.relative_to(ROOT)),
                frontend='experimental128_q8_same_PCM_NOT_live_MEL1' if bands==128 else 'MEL1_profile1_80_q8',
                device='WSL_Debian_CPU_4threads',complete=not failed and exact,truncated=False,failed=failed,
                frame_exact=exact,real_frames=case['frames'],input_duration_seconds=case['duration'],
                hypothesis=raw.get('text',''),inference_seconds=raw.get('inference_ms',0)/1000,
                raw_scores={k:raw.get(k) for k in ('text_token_count','mean_text_logprob','no_speech_prob_max')},
                quality_calibrated=False,latency_metrics={k:raw.get(k) for k in ('load_ms','inference_ms','process_wall_seconds','peak_rss_kib','loaded_rss_kib')},
                model_provenance=model_provenance,
                error=raw.get('error'),label_status='UNLABELED' if case['unlabeled'] else 'known_synthetic_text',
                live_wire_compatible=bands==80,source_start_sample8k=case.get('source_start'),source_end_sample8k=case.get('source_end'))
            row['concurrent_load']=not a.isolated
            row['timing_caution']='Host CPU benchmark; concurrent Canary workload, not isolated latency' if not a.isolated else 'Isolated host rerun by explicit operator request; not mobile or universal RTF'
            joined.append(row)
            suffix='all-labeled' if a.all_labeled else 'selected'
            write_json(out/f"joined-{suffix}-{'-'.join(a.models)}-{timing_suffix}.json",joined)
            print(json.dumps(dict(model=model,fixture=case['id'],stage='done',cached=cached,failed=failed,
                frame_exact=exact,inference_seconds=row['inference_seconds'])),flush=True)
    print(json.dumps(dict(completed=len(joined),failed=sum(r['failed'] for r in joined))),flush=True)

if __name__=='__main__': main()

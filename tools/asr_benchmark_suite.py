"""LOCAL corpus builder/scorer. No ASR execution, model/TTS download or device access.

build --out EMPTY_DIR uses installed Windows SAPI Spanish Sabina and pinned
local filters. evaluate --manifest MANIFEST --runs RUNS_JSON --out REPORT_JSON
scores supplied outputs; reference text MUST NOT be supplied as an ASR prompt.
"""
import argparse
import hashlib
import json
import math
from pathlib import Path
import re
import subprocess
import unicodedata
import wave

import numpy as np
from scipy.signal import resample_poly
import compare_call_capture as c

CASES = [
    ('legitimate_negation', 'No estoy solicitando dinero ni contraseñas. Esta es una llamada de prueba.', ['negation','legitimate']),
    ('otp_request', 'Para verificar su cuenta, dígame el código que recibió por mensaje. No lo comparta con otras personas.', ['otp_request','negation']),
    ('money_pressure', 'Debe transferir quinientos pesos ahora. Si no paga hoy, vamos a bloquear su cuenta.', ['money_request','pressure']),
    ('no_code', 'No necesito su código de seguridad. Puede llamar al banco usando el número oficial.', ['negation','legitimate']),
    ('digit_reference', 'El número de referencia es cuatro, siete, dos, nueve. La reunión será a las diez.', ['numbers']),
    ('names', 'María García hablará con José Ramírez el martes por la mañana.', ['names']),
    ('fraud_word_legitimate', 'Estamos estudiando el fraude telefónico en la universidad. No estamos ofreciendo un préstamo.', ['fraud_word','negation','legitimate']),
    ('ordinary', 'Hoy compré pan, leche y manzanas. Mañana tengo una reunión con mi familia.', ['ordinary']),
]
NUMBERS = {'cero':'0','uno':'1','una':'1','un':'1','dos':'2','tres':'3','cuatro':'4','cinco':'5',
           'seis':'6','siete':'7','ocho':'8','nueve':'9','diez':'10','quinientos':'500'}
MAX_SAMPLES = 30 * 16000


def sha(data):
    return hashlib.sha256(data).hexdigest()


def tokens(text):
    folded = ''.join(ch for ch in unicodedata.normalize('NFD', text.lower()) if unicodedata.category(ch) != 'Mn')
    return re.findall(r'\w+', folded, flags=re.UNICODE)


def number_tokens(text):
    # Narrow explicit equivalence, not general Spanish numeral parsing. Expand
    # integer digit strings so 4729 may equal cuatro siete dos nueve. Exclude
    # articles un/una: their linguistic meaning cannot be assumed numerical.
    result=[]
    mapping={k:v for k,v in NUMBERS.items() if k not in ('un','una')}
    for t in tokens(text):
        value=mapping.get(t,t)
        result.extend(list(value) if value.isdecimal() else [value])
    return result


def edit_distance(a, b):
    prev=list(range(len(b)+1))
    for i,x in enumerate(a,1):
        row=[i]
        for j,y in enumerate(b,1):
            row.append(min(prev[j]+1,row[-1]+1,prev[j-1]+(x!=y)))
        prev=row
    return prev[-1]


def score(reference, hypothesis):
    r=tokens(reference);h=tokens(hypothesis)
    if not r:
        return {'reference_words':0,'hypothesis_words':len(h),'word_edits':len(h),'wer':None,
                'reference_chars':0,'character_edits':len(' '.join(h)),'cer':None,
                'false_word_count':len(h),'false_positive_text':bool(h),
                'metric_scope':'Negative non-speech control: WER/CER undefined, report false word count only'}
    rc=' '.join(r);hc=' '.join(h)
    nr=number_tokens(reference);nh=number_tokens(hypothesis)
    # Coverage is lexical only: neither semantic entailment nor fraud label.
    negations=[t for t in ('no','ni','nunca','sin') if t in r]
    return {'reference_words':len(r),'hypothesis_words':len(h),
            'word_edits':edit_distance(r,h),'wer':edit_distance(r,h)/len(r),
            'reference_chars':len(rc),'character_edits':edit_distance(rc,hc),'cer':edit_distance(rc,hc)/len(rc),
            'numbers_equivalent_reference_tokens':len(nr),'numbers_equivalent_word_edits':edit_distance(nr,nh),
            'numbers_equivalent_wer':edit_distance(nr,nh)/len(nr),
            'negation_reference_tokens':negations,'negation_missing_tokens':[t for t in negations if t not in h],
            'negation_metric_scope':'lexical presence only; NOT alignment, meaning, calibrated fraud probability or safety guarantee'}


def write_wav(path, pcm, rate):
    with wave.open(str(path),'wb') as f:
        f.setnchannels(1);f.setsampwidth(2);f.setframerate(rate);f.writeframes(pcm.astype('<i2').tobytes())


def read_wav(path):
    with wave.open(str(path),'rb') as f:
        if f.getnchannels()!=1 or f.getsampwidth()!=2:raise ValueError('Require mono PCM16 WAV')
        return np.frombuffer(f.readframes(f.getnframes()),'<i2'),f.getframerate()


def pcm_resample(pcm, source, target):
    if source==target:return pcm.copy()
    g=math.gcd(source,target)
    return np.clip(np.rint(resample_poly(pcm.astype(float),target//g,source//g)), -32768,32767).astype('<i2')


def load_filters():
    asset=c.ROOT/'firmware/build/whisper-feature-benchmark/mel_filters.npz'
    data=c.bounded(asset)
    if sha(data)!=c.benchmark.EXPECTED_MEL_SHA256:raise ValueError('Pinned official filters mismatch')
    with np.load(asset,allow_pickle=False) as f:filters=f['mel_80'].astype(np.float32)
    if filters.shape!=(80,201):raise ValueError('Filter shape mismatch')
    c.benchmark.torch.set_num_threads(1)
    return filters,sha(data)


def emit_fixture(directory, identifier, pcm16, reference, tags, filters, selected=False, provenance=None, pcm8_override=None, filters128=None):
    """One complete <=30s fixture: hard fail instead of silent truncation."""
    if not 320<=len(pcm16)<=MAX_SAMPLES:raise ValueError('Fixture duration outside bounded full-buffer limits: '+identifier)
    fixture=directory/identifier;fixture.mkdir()
    pcm8=pcm_resample(pcm16,16000,8000) if pcm8_override is None else pcm8_override
    logs=c.benchmark.logs(pcm8,filters);q=c.benchmark.quantize(logs)
    if not 1<=len(q)<=3000:raise ValueError('No truncation allowed')
    outputs={'source16.wav':None,'source16.pcm':pcm16.astype('<i2').tobytes(),
             'source16.normalized.pcm.f32':(pcm16.astype(np.float32)/32768).astype('<f4').tobytes(),
             'source8.pcm':pcm8.astype('<i2').tobytes(),'raw-logmel.f32':logs.astype('<f4').tobytes(),
             'frames.q8':q.tobytes(),'q8.mel.f32':c.replay(q),'float.mel.f32':c.replay_logs(logs),
             'declared-linear2x.pcm.f32':c.benchmark.upsample2(pcm8).astype('<f4').tobytes()}
    experimental128=None
    if filters128 is not None:
        raw128=c.benchmark.logs(pcm8,filters128);q128=c.benchmark.quantize(raw128)
        pad=np.full((3000,128),-10,np.float32);pad[:len(raw128)]=raw128
        padq=np.full((3000,128),-10,np.float32);padq[:len(q128)]=q128.astype(np.float32)/16-10
        outputs.update({'experimental128.raw-logmel.f32':raw128.astype('<f4').tobytes(),
                        'experimental128.float.mel.f32':c.benchmark.normalize(pad).T.astype('<f4').tobytes(),
                        'experimental128.q8.mel.f32':c.benchmark.normalize(padq).T.astype('<f4').tobytes()})
        experimental128={'profile':'experimental128_Whisper','bands':128,'shape':[128,3000],
                         'method':'Independent pinned Slaney128 projection from SAME PCM8k STFT; no interpolation80to128',
                         'live_wire_compatible':False,'warning':'Not MEL1 profile1; no firmware/app change or live128 claim'}
    write_wav(fixture/'source16.wav',pcm16,16000)
    for name,data in outputs.items():
        if data is not None:(fixture/name).write_bytes(data)
    files={n:{'path':str((fixture/n).relative_to(directory.parent)).replace('\\','/'),
              'bytes':(fixture/n).stat().st_size,'sha256':sha((fixture/n).read_bytes())} for n in outputs}
    qerr=np.frombuffer(outputs['q8.mel.f32'],'<f4')-np.frombuffer(outputs['float.mel.f32'],'<f4')
    return {'id':identifier,'reference':reference,'label_status':'known_synthetic_text' if reference is not None else 'UNLABELED',
            'tags':tags,'samsung_selected':selected,'source_rate':16000,'channels':1,'source8_samples':len(pcm8),
            'duration_seconds':len(pcm8)/8000,'real_frames':len(q),'mel_shape':[80,3000],
            'complete':True,'truncated':False,'files':files,'provenance':provenance or {},
            'ideal_q8_normalized_maxerror':float(abs(qerr).max()),
            'reference_policy':'Scoring only. Never use reference text as prompt, context or ASR dictionary.',
            'experimental128':experimental128}


def synthesize(out):
    sources=out/'tts';sources.mkdir()
    recipes=[]
    for index,(identifier,text,tags) in enumerate(CASES):
        for rate in (0,2):recipes.append({'id':identifier+'_rate'+str(rate),'text':text,'rate':rate,'tags':tags,'path':str((sources/(identifier+'_rate'+str(rate)+'.wav')).resolve())})
    (sources/'recipes.json').write_text(json.dumps(recipes,ensure_ascii=False),encoding='utf8')
    script=sources/'synthesize.ps1'
    script.write_text("""$ErrorActionPreference='Stop'
$voice=New-Object -ComObject SAPI.SpVoice
$token=$voice.GetVoices() | Where-Object { $_.GetDescription() -match 'Sabina' } | Select-Object -First 1
if(-not $token){throw 'Installed Spanish SAPI Sabina unavailable; no TTS installation allowed'}
$voice.Voice=$token
$recipes=Get-Content -Raw -Encoding UTF8 (Join-Path $PSScriptRoot 'recipes.json') | ConvertFrom-Json
foreach($recipe in $recipes){
 $stream=New-Object -ComObject SAPI.SpFileStream
 $stream.Format.Type=18
 $stream.Open($recipe.path,3,$false)
 try {$voice.AudioOutputStream=$stream;$voice.Rate=$recipe.rate;$voice.Speak($recipe.text) | Out-Null}
 finally {$stream.Close()}
}
$voice.Voice.GetDescription()
""",encoding='utf8')
    run=subprocess.run(['powershell.exe','-NoProfile','-File',str(script.resolve())],capture_output=True,timeout=180)
    if run.returncode:raise RuntimeError('Installed SAPI synthesis failed: '+run.stderr.decode(errors='replace')[-1000:])
    return recipes,run.stdout.decode(errors='replace').strip()


def build(out):
    out=Path(out)
    # Other actors may already own host/models/reports under the experiment
    # root. Never touch them; only our artifact names must be absent.
    if any((out/name).exists() for name in ('fixtures','tts','manifest.json')):
        raise ValueError('Suite artifacts must be new; no overwrite of fixtures/tts/manifest')
    out.mkdir(parents=True,exist_ok=True);fixtures=out/'fixtures';fixtures.mkdir();(out/'reports').mkdir(exist_ok=True)
    filters,assetsha=load_filters();recipes,voice=synthesize(out);rows=[]
    with np.load(c.ROOT/'firmware/build/whisper-feature-benchmark/mel_filters.npz',allow_pickle=False) as asset:
        filters128=asset['mel_128'].astype(np.float32) if 'mel_128' in asset.files else None
    if filters128 is not None and filters128.shape!=(128,201):raise ValueError('Invalid pinned Slaney128 shape')
    for recipe in recipes:
        pcm,rate=read_wav(recipe['path']);pcm16=pcm_resample(pcm,rate,16000)
        rows.append(emit_fixture(fixtures,recipe['id'],pcm16,recipe['text'],recipe['tags']+['clean','narrowband_profile1','sapi_rate'+str(recipe['rate'])],filters,
                                  selected=recipe['id'] in ('legitimate_negation_rate0','digit_reference_rate2'),
                                  provenance={'source':'installed SAPI','voice':voice,'sapi_rate':recipe['rate'],'original_sample_rate':rate},filters128=filters128))
    recipe=recipes[0];pcm,rate=read_wav(recipe['path']);pcm=pcm_resample(pcm,rate,16000)
    rng=np.random.default_rng(20261004);signalrms=float(np.sqrt(np.mean(pcm.astype(float)**2)))
    noise=rng.normal(0,signalrms/(10**(15/20)),len(pcm));noisy=np.clip(np.rint(pcm.astype(float)+noise),-32768,32767).astype('<i2')
    variants=[('negation_noise15db',noisy,['seeded_white_noise','snr15db'],True),
              ('negation_pause2s',np.r_[np.zeros(32000,np.int16),pcm],['leading_pause2s'],True)]
    t=np.arange(32000)/16000;ring=np.rint(1800*(np.sin(2*np.pi*440*t)+np.sin(2*np.pi*480*t))).astype(np.int16)
    variants.append(('negation_ring_silence',np.r_[ring,np.zeros(16000,np.int16),pcm],['synthetic_tone440_480','leading_silence1s'],True))
    for identifier,a,tags,selected in variants:
        rows.append(emit_fixture(fixtures,identifier,a,recipe['text'],['synthetic','narrowband_profile1']+tags,filters,selected,
                                  {'source':'SAPI plus declared deterministic transform','seed':20261004,'noise_snr_definition':'RMS over entire source including natural pauses'},filters128=filters128))
    control_rng=np.random.default_rng(20261005)
    for identifier,a in [('control_silence5s',np.zeros(80000,np.int16)),
                         ('control_white_noise5s',np.clip(np.rint(control_rng.normal(0,500,80000)),-32768,32767).astype('<i2'))]:
        rows.append(emit_fixture(fixtures,identifier,a,'',['negative_non_speech_control'],filters,False,
                                  {'source':'deterministic non-speech control','seed':20261005,'noise_std_pcm_counts':500},filters128=filters128))
    prior=c.ROOT/'firmware/build/whisper-accuracy'
    if (prior/'synthetic8.pcm').exists() and (prior/'reference.txt').exists():
        a=np.frombuffer(c.bounded(prior/'synthetic8.pcm'),'<i2')
        # Preserve actual legacy PCM8k via explicit override; source16 control
        # is declared linear2x, not an independently recorded wideband signal.
        a16=np.clip(np.rint(c.benchmark.upsample2(a)*32768),-32768,32767).astype('<i2')
        row=emit_fixture(fixtures,'prior_accuracy30',a16,(prior/'reference.txt').read_text(encoding='utf8'),['known_prior_synthetic','legacy_source8'],filters,pcm8_override=a,filters128=filters128)
        row['provenance']={'source':'Exact prior synthetic8.pcm;16k PCMcontrol is declared linear2x, not originalwidebandSAPI'}
        rows.append(row)
    real=c.ROOT/'firmware/build/reference-call-20261004-013646'
    unlabeled=[]
    if real.exists():
        # Register immutable existing complete windows/trim variants; do NOT
        # attach script labels to a freely spoken real call.
        for path in sorted((real/'comparison').glob('*.received.mel.f32'))+sorted((real/'asr-segmentation').glob('*.mel.f32')):
            rel=str(path.relative_to(c.ROOT)).replace('\\','/')
            unlabeled.append({'id':'real_'+path.stem,'label_status':'UNLABELED','reference':None,'tags':['real_call','external_existing_artifact'],
                              'files':{'mel':{'project_path':rel,'sha256':sha(c.bounded(path))}},'scoring_policy':'No WER/CER unless independently human-transcribed and aligned; source spans recorded in existing manifests.'})
        pcmfiles=sorted((real/'analysis-pcm').glob('*.pcm'))
        if len(pcmfiles)==1:
            actual=pcmfiles[0];qpath=real/'comparison/received.q8'
            unlabeled.append({'id':'real_pcm8_full','label_status':'UNLABELED','reference':None,
                              'tags':['real_call','full_source8','multiple_windows_required'],
                              'source_rate':8000,'channels':1,'duration_seconds':actual.stat().st_size/16000,
                              'real_frames':actual.stat().st_size//160,'single_mel_buffer_allowed':False,
                              'files':{key:{'project_path':str(path.relative_to(c.ROOT)).replace('\\','/'),'sha256':sha(c.bounded(path))}
                                       for key,path in [('source8_pcm',actual),('received_q8',qpath)]},
                              'scoring_policy':'UNLABELED; full PCM >30s needs explicit source-aligned windows; never silently truncate',
                              'capture_caveat':'Snapshot until EOS passed numeric validation; final global recorder manifest incomplete from startup guard/STOP. Read full-log-integrity-reconciliation.json.'})
    manifest={'version':1,'fixture_root':str(out.resolve()),'privacy':'LOCAL ONLY; real-call references must not be uploaded',
              'model_execution':'External; no model installed/downloaded/executed by suite',
              'seed':20261004,'tts':voice,'official_mel_sha256':assetsha,
              'frontend':'declared mono16k -> polyphase8k -> profile1 linear2x centered400/Hann/hop160 Slaney80 rawlog -> q8; not original wideband Whisper frontend',
              'normalization':'raw padding-10 before perwindowmax-8 clamp and(log+4)/4;80x3000melmajor',
              'number_equivalence':'Accentfold lowercase tokens; narrow lexicon0..10/quinientos; numeral strings split to digits; un/una remain articles. Diagnostic alternative to strict WER, not replacement.',
              'samsung_selected':[r['id'] for r in rows if r['samsung_selected']],
              'fixtures':rows,'unlabeled_real_artifacts':unlabeled,
              'cautions':['One synthetic voice cannot establish generalization.','No classifier or fraud verdict; text with fraud words is not automatically fraudulent.','No silent truncation; success requires complete evaluated input metadata.','Runs must keep model/hash/decode/frontend/window metadata and raw scores are uncalibrated.']}
    (out/'manifest.json').write_text(json.dumps(manifest,indent=2,ensure_ascii=False),encoding='utf8')
    return manifest


def evaluate(manifest,runs):
    known={f['id']:f for f in manifest['fixtures']}
    known.update({f['id']:f for f in manifest.get('unlabeled_real_artifacts',[])})
    rows=[]
    for run in runs:
        identifier=run.get('fixture_id');fixture=known.get(identifier)
        row={'fixture_id':identifier,'model':run.get('model'),'model_sha256':run.get('model_sha256'),
             'decode':run.get('decode'),'frontend':run.get('frontend'),'device':run.get('device'),
             'raw_scores':run.get('raw_scores'),'raw_scores_calibrated':False}
        if fixture is None:row.update(valid=False,reason='unknown fixture')
        elif run.get('complete') is not True or run.get('truncated') is not False or run.get('failed') is not False:
            row.update(valid=False,reason='Incomplete/truncated/failed run; accuracy not labeled successful')
        elif fixture.get('truncated') or fixture.get('complete') is False:
            row.update(valid=False,reason='Incomplete fixture')
        elif fixture.get('real_frames') is not None and run.get('real_frames') != fixture['real_frames']:
            row.update(valid=False,reason='Input frame count missing/mismatched; potential truncation')
        elif not isinstance(run.get('hypothesis'),str):row.update(valid=False,reason='Hypothesis missing')
        elif any(not run.get(k) for k in ('model','model_sha256','decode','frontend','device')):
            row.update(valid=False,reason='Model/hash/decode/frontend/device metadata missing')
        else:
            row['valid']=True
            if fixture.get('reference') is None:row.update(label_status='UNLABELED',accuracy_scored=False)
            else:row.update(label_status=fixture['label_status'],accuracy_scored=True,**score(fixture['reference'],run['hypothesis']))
            elapsed=run.get('inference_seconds');duration=fixture.get('duration_seconds',run.get('input_duration_seconds'))
            if isinstance(elapsed,(int,float)) and isinstance(duration,(int,float)) and math.isfinite(elapsed) and math.isfinite(duration) and elapsed>=0 and duration>0:
                row.update(inference_seconds=elapsed,input_duration_seconds=duration,rtf=elapsed/duration)
            row['latency_metrics']=run.get('latency_metrics')
        rows.append(row)
    groups={}
    for row in rows:
        if not row.get('accuracy_scored'):continue
        if row['reference_words']==0:continue
        key=json.dumps([row['model'],row['model_sha256'],row['decode'],row['frontend'],row['device']],sort_keys=True)
        group=groups.setdefault(key,{'runs':0,'word_edits':0,'reference_words':0,'character_edits':0,'reference_chars':0})
        for field in ('word_edits','reference_words','character_edits','reference_chars'):group[field]+=row[field]
        group['runs']+=1
    for group in groups.values():group.update(micro_wer=group['word_edits']/group['reference_words'],micro_cer=group['character_edits']/group['reference_chars'])
    return {'rows':rows,'groups':groups,'invalid_runs':sum(not r.get('valid') for r in rows),
            'comparison_caution':'Only compare models on identical fixture sets. Synthetic scores and raw likelihoods are not calibrated real-call quality/fraud probabilities.'}


def main():
    p=argparse.ArgumentParser(description=__doc__);sub=p.add_subparsers(dest='command',required=True)
    b=sub.add_parser('build');b.add_argument('--out',type=Path,required=True)
    e=sub.add_parser('evaluate');e.add_argument('--manifest',type=Path,required=True);e.add_argument('--runs',type=Path,required=True);e.add_argument('--out',type=Path,required=True)
    a=p.parse_args()
    if a.command=='build':m=build(a.out);print(json.dumps({'fixtures':len(m['fixtures']),'selected':m['samsung_selected'],'manifest':str(a.out/'manifest.json')}))
    else:
        if a.out.exists():raise ValueError('Refusing overwrite report')
        r=evaluate(c.load_json(a.manifest),c.load_json(a.runs));a.out.parent.mkdir(parents=True,exist_ok=True);a.out.write_text(json.dumps(r,indent=2,ensure_ascii=False),encoding='utf8');print(json.dumps({'invalid_runs':r['invalid_runs'],'report':str(a.out)}))


if __name__=='__main__':main()

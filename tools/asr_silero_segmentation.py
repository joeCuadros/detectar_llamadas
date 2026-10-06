"""Local PCM Silero VAD control; ASR matrices remain whole-source feature-first."""
from __future__ import annotations
import argparse
import json
import time
from pathlib import Path
import numpy as np
from asr_segmentation_probe import ROOT, HOP, RATE, Config, plan, matrix, sha

CHUNK, CONTEXT = 256, 32
THRESHOLDS = (0.3, 0.5, 0.7)

class Silero:
    def __init__(self, model):
        import onnxruntime as ort
        options=ort.SessionOptions(); options.intra_op_num_threads=1;options.inter_op_num_threads=1
        self.session=ort.InferenceSession(str(model),sess_options=options,providers=['CPUExecutionProvider'])
        self.contract={'inputs':[{ 'name':x.name,'type':x.type,'shape':x.shape } for x in self.session.get_inputs()],
                       'outputs':[{ 'name':x.name,'type':x.type,'shape':x.shape } for x in self.session.get_outputs()]}
        ins={x.name:x for x in self.session.get_inputs()}
        if set(ins)!={'input','state','sr'} or ins['input'].type!='tensor(float)' or ins['state'].type!='tensor(float)' or ins['sr'].type!='tensor(int64)':
            raise ValueError('not expected Silero ONNX input contract')
        state=ins['state'].shape
        if len(state)!=3 or state[0]!=2 or state[2]!=128:
            raise ValueError('expected state2xbatchx128')
        if ins['sr'].shape != []:
            raise ValueError('expected scalar int64 sr')
        self.reset()

    def reset(self):
        self.state=np.zeros((2,1,128),np.float32)
        self.context=np.zeros((1,CONTEXT),np.float32)

    def step(self, chunk):
        if chunk.shape!=(CHUNK,) or chunk.dtype!=np.float32 or not np.isfinite(chunk).all():
            raise ValueError('expected finite float32 256sample chunk')
        signal=np.concatenate((self.context,chunk[None,:]),axis=1)
        probability,state=self.session.run(None,{'input':signal,'state':self.state,'sr':np.array(RATE,dtype=np.int64)})
        if state.shape!=(2,1,128) or not np.isfinite(state).all() or probability.size!=1:
            raise ValueError('invalid output/state shape')
        score=float(probability.flat[0])
        if not np.isfinite(score) or not 0<=score<=1:
            raise ValueError('invalid speech score')
        self.state=state;self.context=signal[:,-CONTEXT:].copy()
        return score

def decisions(pcm, model):
    """Reset per file; zero pad EOS only for VAD, not recorded PCM/features."""
    if pcm.ndim!=1 or pcm.dtype!=np.dtype('<i2'):
        raise ValueError('expected mono int16 PCM8k')
    model.reset(); rows=[]
    for start in range(0,len(pcm),CHUNK):
        end=min(len(pcm),start+CHUNK)
        chunk=np.zeros(CHUNK,np.float32)
        chunk[:end-start]=pcm[start:end].astype(np.float32)/32768
        rows.append({'source_start_sample':start,'source_end_sample':end,
                     'decision_available_after_sample':end,
                     'vad_only_eos_zero_samples':CHUNK-(end-start),
                     'score_uncalibrated':model.step(chunk)})
    return rows

def aligned_flags(rows, samples, threshold):
    if not 0 <= threshold <=1:
        raise ValueError('invalid threshold')
    flags=np.zeros((samples+HOP-1)//HOP,dtype=bool)
    prior=0
    for row in rows:
        a,b=row['source_start_sample'],row['source_end_sample']
        if a!=prior or not a<b<=samples or b-a>CHUNK:
            raise ValueError('noncontinuous VAD source timeline')
        score=row['score_uncalibrated']
        if not np.isfinite(score) or not 0<=score<=1:
            raise ValueError('invalid score in VAD timeline')
        prior=b
        if score>=threshold:
            flags[a//HOP:(b+HOP-1)//HOP]=True
    if prior!=samples:
        raise ValueError('incomplete VAD timeline')
    return flags.tolist()

def process(name, pcm_path, q_path, model, out, save_matrices):
    pb,qb=pcm_path.read_bytes(),q_path.read_bytes()
    if len(pb)%2 or len(qb)%80:
        raise ValueError('unaligned PCM/q8 bytes')
    pcm=np.frombuffer(pb,'<i2');q=np.frombuffer(qb,np.uint8).reshape(-1,80)
    if len(q)!=len(pcm)//HOP:
        raise ValueError('rawfeature count mismatch')
    start=time.perf_counter(); rows=decisions(pcm,model); elapsed=time.perf_counter()-start
    result={'id':name,'pcm_path':str(pcm_path.resolve()),'pcm_sha256':sha(pb),'whole_q8_path':str(q_path.resolve()),
            'whole_q8_sha256':sha(qb),'samples':len(pcm),'rate':RATE,'decisions':rows,'vad_seconds':elapsed,
            'decision_hop_samples':CHUNK,'context_samples':CONTEXT,'state_reset_per_file':True,
            'scores_calibrated':False,'minimum_speech_duration_filter':False,'ASR_executed':False,
            'alignment':'positive source chunk expanded outward to overlapping10ms frames; score available only after chunk completion (up to32ms); retrospective source label, not zero latency',
            'feature_profile':'whole-source rawq8/16-10 slice; raw pad-10; max-8 clamp;(log+4)/4;floatLE80x3000',
            'plans':{}}
    for threshold in THRESHOLDS:
        p=plan(aligned_flags(rows,len(pcm),threshold),len(pcm),Config())
        p['grid_hop_samples']=HOP
        p['native_vad_hop_samples']=CHUNK
        p['timing_note']='inherited decision_hop_samples=80 is segment grid only; decision_end_frame is simulated retrospective-grid closure, NOT realtime availability; native VAD256 plus centered frontend lookahead and endpoint/post/merge delays remain'
        p['threshold_uncalibrated']=threshold;p['matrix_files']=[]
        if save_matrices:
            for i,span in enumerate(p['spans']):
                if span['source_end_frame']<=span['source_start_frame']:
                    continue
                data=matrix(q,span);path=out/f'{name}.threshold{threshold:.1f}.{i:03}.mel.f32';path.write_bytes(data)
                p['matrix_files'].append({**span,'path':str(path.resolve()),'sha256':sha(data),'bytes':len(data),
                    'real_frames':span['source_end_frame']-span['source_start_frame']})
        result['plans'][str(threshold)]=p
    result['sources_unchanged']=sha(pcm_path.read_bytes())==sha(pb) and sha(q_path.read_bytes())==sha(qb)
    (out/f'{name}.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
    return {'id':name,'vad_seconds':elapsed,'sources_unchanged':result['sources_unchanged'],
            'plans':{k:{'windows':len(p['spans']),'spans':p['spans'],'covered_samples':p['covered_samples'],
                       'positive_frames_omitted':p['positive_frames_omitted'],'matrix_files':p['matrix_files']} for k,p in result['plans'].items()}}

def main():
    base=ROOT/'firmware/build/asr-benchmark-20261004';real=ROOT/'firmware/build/reference-call-20261004-013646'
    parser=argparse.ArgumentParser()
    parser.add_argument('--model',type=Path,default=base/'models/silero-vad/silero_vad.onnx')
    parser.add_argument('--manifest',type=Path,default=base/'manifest.json')
    parser.add_argument('--real-pcm',type=Path,default=real/'analysis-pcm/94b60337-1-1-segment000.pcm')
    parser.add_argument('--real-q8',type=Path,default=real/'comparison/received.q8')
    parser.add_argument('--out',type=Path,default=ROOT/'firmware/build/asr-silero-20261004')
    parser.add_argument('--all-matrices',action='store_true',help='also save fixture matrices; real matrices always saved')
    args=parser.parse_args()
    if args.out.exists() and any(args.out.iterdir()):
        raise ValueError('new/empty output required; preserve previous runs')
    model=Silero(args.model);args.out.mkdir(parents=True,exist_ok=True)
    source=json.loads(args.manifest.read_text(encoding='utf-8'));results=[]
    for fixture in source['fixtures']:
        files=fixture['files']
        results.append(process(fixture['id'],args.manifest.parent/files['source8.pcm']['path'],
                               args.manifest.parent/files['frames.q8']['path'],model,args.out,args.all_matrices))
    results.append(process('real',args.real_pcm,args.real_q8,model,args.out,True))
    summary={'model_path':str(args.model.resolve()),'model_sha256':sha(args.model.read_bytes()),'contract':model.contract,
             'privacy':'LOCAL ONLY','ASR_executed':False,'thresholds_experimental':THRESHOLDS,'results':results}
    (args.out/'summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(results[-1],ensure_ascii=False))

if __name__=='__main__':main()

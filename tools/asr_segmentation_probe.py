"""LOCAL offline segmentation controls. No ASR, waveform reconstruction or deployment."""
from __future__ import annotations
import argparse
import hashlib
import json
from dataclasses import asdict, dataclass
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
RATE, HOP, BANDS = 8000, 80, 80

@dataclass(frozen=True)
class Config:
    pre_frames: int = 80
    post_frames: int = 60
    merge_frames: int = 20
    max_frames: int = 3000
    overlap_frames: int = 60

    def validate(self):
        if not (0 <= self.pre_frames <= 80 and 0 <= self.post_frames <= 80):
            raise ValueError('pre/post outside experimental 0..800ms bound')
        if not (1 <= self.max_frames <= 3000 and 0 <= self.overlap_frames < self.max_frames):
            raise ValueError('invalid bounded window/overlap')
        if self.merge_frames < 0:
            raise ValueError('negative merge')

class Segmenter:
    """Causal decisions; single positive opens, delayed closure permits short pauses.

    A completed max window is immutable. Its successor overlaps, never concatenates.
    EOS emits only observed samples, without inventing a post-roll waveform.
    """
    def __init__(self, config=Config()):
        config.validate()
        self.config, self.start, self.last_voice = config, None, None
        self.index, self.spans, self.finished = 0, [], False

    def push(self, voiced):
        if self.finished:
            raise ValueError('already flushed')
        i, c = self.index, self.config
        if voiced:
            if self.start is None:
                self.start = max(0, i-c.pre_frames)
            self.last_voice = i
        if self.start is not None:
            if i >= self.last_voice+1+c.post_frames+c.merge_frames:
                self.spans.append((self.start, self.last_voice+1+c.post_frames))
                self.start = self.last_voice = None
            elif i+1-self.start >= c.max_frames:
                end = self.start+c.max_frames
                self.spans.append((self.start, end))
                self.start = end-c.overlap_frames
        self.index += 1

    def flush(self):
        if not self.finished and self.start is not None:
            end = min(self.index, self.last_voice+1+self.config.post_frames)
            if end > self.start:
                self.spans.append((self.start, end))
        self.finished = True
        return list(self.spans)

def sha(data):
    return hashlib.sha256(data).hexdigest()

def coalesce(spans, samples, gap_frames=30, max_frames=3000):
    """Union intervals in ORIGINAL source timeline; never concatenate excerpts.

    Endpoint finality needs an additional gap_frames debounce in a live adapter.
    This offline experiment does not silently implement that adapter.
    """
    if gap_frames < 0 or not 1 <= max_frames <= 3000:
        raise ValueError('invalid coalescing bounds')
    intervals = []
    for span in spans:
        start, end = span['source_start_sample'], span['source_end_sample']
        if not 0 <= start < end <= samples or end-start > max_frames*HOP:
            raise ValueError('invalid original source interval')
        if intervals and start < intervals[-1][0]:
            raise ValueError('original spans not ordered')
        if intervals and start-intervals[-1][1] <= gap_frames*HOP and end-intervals[-1][0] <= max_frames*HOP:
            intervals[-1][1] = max(intervals[-1][1], end)
        else:
            intervals.append([start,end])
    output, prior_end = [], 0
    for start,end in intervals:
        output.append({'source_start_sample':start,'source_end_sample':end,
                       'source_start_frame':start//HOP,'source_end_frame':end//HOP,
                       'decision_end_frame':(end+HOP-1)//HOP,
                       'unrepresented_partial_tail_samples':end%HOP,
                       'unique_commit_start_sample':max(start,prior_end),
                       'unique_commit_end_sample':end,
                       'overlaps_previous':start<prior_end,
                       'activity_annotation':'uncertain voice/tone/noise; not semantically classified'})
        prior_end=max(prior_end,end)
    return output

def plan(flags, samples, config=Config()):
    if samples < 0 or len(flags) != (samples+HOP-1)//HOP:
        raise ValueError('8k/10ms frame count mismatch')
    s = Segmenter(config)
    for flag in flags:
        s.push(bool(flag))
    mask = np.zeros(len(flags), np.int32)
    spans = []
    for start, end in s.flush():
        mask[start:end] += 1
        spans.append({'source_start_sample': start*HOP,
                      'source_end_sample': min(samples, end*HOP),
                      'source_start_frame': start,
                      'source_end_frame': min(samples//HOP, end),
                      'decision_end_frame': end,
                      'unrepresented_partial_tail_samples': max(0, min(samples,end*HOP)-min(samples//HOP,end)*HOP)})
    original_spans=spans
    spans=coalesce(original_spans,samples)
    mask=np.zeros(len(flags),np.int32)
    for span in spans:
        mask[span['source_start_sample']//HOP:(span['source_end_sample']+HOP-1)//HOP]+=1
    # Exact coverage as run-length intervals, retaining the original timeline.
    runs = []
    for i, count in enumerate(mask):
        if not runs or runs[-1]['coverage_count'] != int(count):
            runs.append({'source_start_sample': i*HOP, 'source_end_sample': min(samples,(i+1)*HOP), 'coverage_count': int(count)})
        else:
            runs[-1]['source_end_sample'] = min(samples,(i+1)*HOP)
    return {'config': asdict(config), 'spans': spans, 'original_spans':original_spans,
            'coalescing':{'max_gap_frames':30,'additional_endpoint_debounce_ms':300,
                          'max_frames':3000,'bridged_gaps_keep_original_raw_source':True,
                          'all_windows_nonoverlapping':all(not s['overlaps_previous'] for s in spans),
                          'unmergeable_max_window_overlaps_require_reconciliation':any(s['overlaps_previous'] for s in spans)},
            'coverage_intervals': runs,
            'positive_frames': int(np.count_nonzero(flags)),
            'positive_frames_omitted': int(np.count_nonzero(np.asarray(flags,dtype=bool)&(mask==0))),
            'duplicate_frames': int(np.count_nonzero(mask>1)),
            'covered_samples': sum(r['source_end_sample']-r['source_start_sample'] for r in runs if r['coverage_count']),
            'source_samples': samples, 'source_rate': RATE, 'decision_hop_samples': HOP,
            'feature_tail_samples': samples%HOP, 'eos_flushed': True}

def web_flags(pcm, mode):
    import webrtcvad
    vad = webrtcvad.Vad(mode)
    return [vad.is_speech(np.pad(pcm[i:i+HOP],(0,max(0,HOP-len(pcm[i:i+HOP])))).astype('<i2').tobytes(),RATE)
            for i in range(0,len(pcm),HOP)]

def feature_flags(q, samples):
    """Fixed causal spectral activity proxy; NOT RMS, neural VAD or tone filter.

    No future-derived noise floor. Any active single frame triggers retention.
    Tones/noise can be retained; weak speech below threshold can be missed.
    """
    logs=q.astype(np.float32)/16-10
    flags = (np.max(logs,axis=1)>-7.0).tolist()
    if samples%HOP:
        flags.append(flags[-1] if flags else False)
    return flags

def matrix(q, span):
    logs=q[span['source_start_frame']:span['source_end_frame']].astype(np.float32)/16-10
    if not 0 < len(logs) <= 3000:
        raise ValueError('empty or oversized feature window')
    raw=np.full((3000,80),-10,np.float32)
    raw[:len(logs)]=logs
    return ((np.maximum(raw,float(raw.max())-8)+4)/4).T.astype('<f4').tobytes()

def process(name, pcm_path, q_path, out, matrices=False):
    pb, qb=pcm_path.read_bytes(),q_path.read_bytes()
    if len(pb)%2 or len(qb)%80:
        raise ValueError('invalid PCM/q8 byte length')
    pcm=np.frombuffer(pb,dtype='<i2'); q=np.frombuffer(qb,np.uint8).reshape(-1,80)
    if len(q)!=len(pcm)//HOP:
        raise ValueError('whole-source feature/sample count mismatch')
    result={'id':name, 'source_pcm':str(pcm_path.resolve()), 'source_pcm_sha256':sha(pb),
            'whole_q8':str(q_path.resolve()), 'whole_q8_sha256':sha(qb), 'plans':{},
            'profile':'whole-source raw80 q8/16-10 slice; pad raw -10; max-8 clamp; (log+4)/4; mel-major80x3000',
            'feature_activity_parameters':{'raw_log_max_threshold':-7.0,'comparison':'strict greater-than','floor_adaptation':False,'onset_positive_frames':1,'tonal_filter':False,'future_context_for_decision':False,'existing_centered_STFT_latency_not_removed':True},
            'limitations':'WebRTC is PCM control only; feature activity is not VAD. No semantic negation guarantee. No model execution.'}
    candidates={}
    for key, flags in [(f'webrtc_mode{m}',web_flags(pcm,m)) for m in range(4)]+[('feature_activity_fixed',feature_flags(q,len(pcm)))]:
        p=plan(flags,len(pcm)); p['decision_flags_sha256']=sha(bytes(flags))
        result['plans'][key]=p
        # Two candidate full workflows, not arbitrary stitched speech clips.
        if matrices and key in ('webrtc_mode0','feature_activity_fixed'):
            files=[]
            for i,span in enumerate(p['spans']):
                if span['source_end_frame'] <= span['source_start_frame']:
                    continue
                data=matrix(q,span); path=out/f'{name}.{key}.{i:03}.mel.f32'; path.write_bytes(data)
                files.append({**span,'path':str(path.resolve()),'sha256':sha(data),'bytes':len(data),
                              'real_frames':span['source_end_frame']-span['source_start_frame'],
                              'overlap_requires_timestamp_aware_reconciliation':not p['coalescing']['all_windows_nonoverlapping']})
            candidates[key]=files
    result['candidate_workflows']=candidates
    result['sources_unchanged']=sha(pcm_path.read_bytes())==sha(pb) and sha(q_path.read_bytes())==sha(qb)
    (out/f'{name}.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
    return {'id':name,'plans':{k:{'windows':len(v['spans']),'covered_samples':v['covered_samples'],'positive_frames_omitted':v['positive_frames_omitted']} for k,v in result['plans'].items()},'candidates':candidates}

def main():
    parser=argparse.ArgumentParser(); parser.add_argument('--out',type=Path,default=ROOT/'firmware/build/asr-segmentation-20261004-coalesced'); args=parser.parse_args()
    out=args.out.resolve()
    if out.exists() and any(out.iterdir()):
        raise ValueError('output must be new/empty; preserve prior experiments')
    out.mkdir(parents=True,exist_ok=True)
    base=ROOT/'firmware/build/asr-benchmark-20261004'
    manifest=json.loads((base/'manifest.json').read_text(encoding='utf-8'))
    summaries=[]
    for fixture in manifest['fixtures']:
        d=base/'fixtures'/fixture['id']
        summaries.append(process(fixture['id'],d/'source8.pcm',d/'frames.q8',out))
    real=ROOT/'firmware/build/reference-call-20261004-013646'
    summaries.append(process('real',real/'analysis-pcm/94b60337-1-1-segment000.pcm',real/'comparison/received.q8',out,True))
    (out/'summary.json').write_text(json.dumps({'privacy':'LOCAL ONLY','model_execution':False,'fixture_count':len(manifest['fixtures']),'results':summaries},ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(summaries[-1],ensure_ascii=False))

if __name__=='__main__':
    main()

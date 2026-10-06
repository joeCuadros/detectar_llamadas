"""Offline revision-safe window probe. Observable scores are NOT fraud probabilities."""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import time

LABELS = ['REQUEST_CREDENTIAL','REQUEST_CODE','REQUEST_MONEY','REQUEST_REMOTE_ACCESS','SENSITIVE_MENTION','AUTHORITY','PRESSURE','SECRECY','ADVICE','NEGATED_REQUEST','REPORTED_REQUEST','ACTION_UNRESOLVED']

class IncrementalProbe:
    def __init__(self, scorer, token_count, window_segments=3, token_limit=128):
        if not 1 <= window_segments <= 8 or not 1 <= token_limit <= 128:
            raise ValueError('Invalid bounded window/token limits')
        self.scorer, self.token_count = scorer, token_count
        self.window_segments, self.token_limit = window_segments, token_limit
        self.session = None
        self.retired_sessions = set()
        self.generation = -1
        self.segments, self.revisions = {}, {}

    def apply(self, event):
        session, generation = event['session'], event['generation']
        if not isinstance(session, str) or not session or type(generation) is not int or generation < 0:
            raise ValueError('Invalid session/generation')
        if session in self.retired_sessions:
            return self.snapshot('ignored_retired_session')
        if session != self.session:
            if self.session is not None: self.retired_sessions.add(self.session)
            self.session, self.generation = session, generation
            self.segments, self.revisions = {}, {}
        elif generation < self.generation:
            return self.snapshot('ignored_old_generation')
        elif generation > self.generation:
            self.generation = generation
            self.segments, self.revisions = {}, {}
        op = event['operation']
        if op == 'reset':
            self.segments.clear()
            # Tombstones remain: replaying an old version after reset must not revive it.
            return self.snapshot('reset')
        if op not in ('upsert', 'retract'): raise ValueError('Unknown operation')
        start, end, revision = event['start'], event['end'], event['revision']
        if any(type(x) is not int for x in (start,end,revision)) or start < 0 or end <= start or revision < 0:
            raise ValueError('Invalid synthetic source interval/revision')
        source = event['source']
        if not isinstance(source,str) or not source: raise ValueError('Invalid source')
        key = (source,start,end)
        if revision <= self.revisions.get(key,-1): return self.snapshot('ignored_old_revision')
        if op == 'upsert':
            if event['status'] not in ('provisional','final') or not isinstance(event['text'],str) or not event['text'].strip():
                raise ValueError('Invalid segment text/status')
            for other in self.segments:
                if other != key and other[0] == source and start < other[2] and other[1] < end:
                    raise ValueError('Partial overlap needs explicit retract, never double count')
            self.segments[key] = dict(event)
        else:
            self.segments.pop(key,None)
        self.revisions[key] = revision
        return self.snapshot(op)

    def components(self):
        groups = []
        for source in sorted({key[0] for key in self.segments}):
            chain = []
            for segment in sorted((v for k,v in self.segments.items() if k[0] == source),key=lambda x:x['start']):
                if chain and (chain[-1]['end'] != segment['start'] or segment.get('gap_before',False)):
                    groups.append(chain); chain=[]
                chain.append(segment)
            if chain: groups.append(chain)
        return groups

    def score_window(self, window, mode):
        text = ' '.join(x['text'] for x in window)
        count = self.token_count(text)
        result = {'mode':mode,'source':window[0]['source'],'start':window[0]['start'],'end':window[-1]['end'],
                  'support':[{'start':x['start'],'end':x['end'],'revision':x['revision'],'status':x['status']} for x in window],
                  'tokens':count,'all_final':all(x['status']=='final' for x in window),
                  'evidence_scope':'window support, NOT token-level attribution'}
        if count > self.token_limit:
            return dict(result,rejected='token_overflow_no_truncation',labels=[],scores={})
        scores = self.scorer(text)
        if set(scores) != set(LABELS) or any(not math.isfinite(float(v)) or not 0 <= float(v) <= 1 for v in scores.values()):
            raise ValueError('Scorer requires finite uncalibrated scores for all 12 labels')
        return dict(result,scores={k:float(v) for k,v in scores.items()},labels=[k for k in LABELS if scores[k]>=0.5])

    def snapshot(self, operation):
        windows=[]
        for chain in self.components():
            windows.append(self.score_window(chain,'whole_connected_context'))
            for end in range(1,len(chain)+1):
                for length in range(1,min(end,self.window_segments)+1):
                    windows.append(self.score_window(chain[end-length:end],'bounded_window'))
        # Entire current evidence is recomputed. No cumulative maximum or sticky fraud flag.
        candidates=[{k:v for k,v in w.items() if k!='scores'} for w in windows if w['labels']]
        return {'session':self.session,'generation':self.generation,'operation':operation,
                'active_segments':len(self.segments),'windows':windows,'current_candidates':candidates,
                'scope':'diagnostic observable facts only; no fraud verdict, calibrated confidence or alert',
                'confirmation':'all_final refers to transcript stability, NOT truth of label or fraud'}

def load_local_scorer(trained, engine, corpus=None):
    # Only generated local pilot receipts are accepted. Hashes are integrity checks, not trust provenance.
    os.environ.update(HF_HUB_OFFLINE='1',TRANSFORMERS_OFFLINE='1',HF_HUB_DISABLE_TELEMETRY='1')
    from train_pilot import sha
    import torch
    torch.set_num_threads(1); torch.set_num_interop_threads(1)
    trained=Path(trained).resolve()
    receipt=json.loads((trained/'training-receipt.json').read_text(encoding='utf-8-sig'))
    if receipt['labels'] != LABELS: raise ValueError('Pilot labels mismatch')
    if corpus and sha(corpus)!=receipt['corpus_sha256']: raise ValueError('Optional corpus integrity mismatch')
    if engine == 'setfit':
        from setfit import SetFitModel
        root=(trained/'model').resolve()
        if not receipt['artifact_sha256']: raise ValueError('Missing model hashes')
        for name,digest in receipt['artifact_sha256'].items():
            path=(root/name).resolve()
            if not path.is_relative_to(root) or sha(path)!=digest: raise ValueError('Artifact integrity mismatch')
        model=SetFitModel.from_pretrained(str(root),local_files_only=True,device='cpu',trust_remote_code=False)
        tokenizer=model.model_body.tokenizer
        predict=lambda text:model.predict_proba([text],as_numpy=True)[0]
    else:
        if not receipt.get('frozen_head_sha256'): raise ValueError('Old receipt lacks persisted frozen head; explicit new training required')
        import joblib
        from sentence_transformers import SentenceTransformer
        head_path=(trained/'frozen-head.joblib').resolve()
        if sha(head_path)!=receipt['frozen_head_sha256']: raise ValueError('Frozen head integrity mismatch')
        source=receipt['model_source']
        base=Path(source['snapshot_path']).resolve()
        if not source.get('files'): raise ValueError('Missing frozen source hashes')
        for file in source['files']:
            path=(base/file['name']).resolve()
            if not path.is_relative_to(base) or sha(path)!=file['sha256']: raise ValueError('Frozen source integrity mismatch')
        body=SentenceTransformer(str(base),device='cpu',local_files_only=True,trust_remote_code=False)
        body.max_seq_length=128; tokenizer=body.tokenizer
        # joblib is only for trusted, locally generated heads; never download arbitrary pickle.
        head=joblib.load(head_path)
        predict=lambda text:head.predict_proba(body.encode([text],show_progress_bar=False))[0]
    identity={'training_receipt_sha256':sha(trained/'training-receipt.json'),'corpus_sha256':receipt['corpus_sha256'],
              'source_repo':receipt['model_source']['repo'],'source_revision':receipt['model_source']['revision'],
              'pair_objective':receipt.get('pair_objective'),'class_weight':receipt.get('class_weight'),
              'artifact_sha256':receipt['artifact_sha256'] if engine=='setfit' else {'frozen-head.joblib':receipt['frozen_head_sha256']},
              'source_file_sha256':{x['name']:x['sha256'] for x in receipt['model_source']['files']},'versions':receipt.get('versions',{})}
    return (lambda text:dict(zip(LABELS,predict(text))),lambda text:len(tokenizer(text,truncation=False,add_special_tokens=True)['input_ids']),identity)

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--sequences',required=True);p.add_argument('--output',required=True)
    p.add_argument('--engine',choices=('lexical','setfit','frozen'),default='lexical')
    p.add_argument('--trained');p.add_argument('--corpus');p.add_argument('--window-segments',type=int,default=3)
    args=p.parse_args()
    if args.engine=='lexical':
        from evaluate_pilot import lexical
        scorer=lambda text:dict(zip(LABELS,lexical(text)))
        counter=lambda text:len(text.split())+2
        token_note='whitespace proxy ONLY; not model token coverage'
        model_identity={'control':'lexical_baseline_v1_not_android'}
    else:
        if not args.trained: p.error('Local model engine requires --trained')
        scorer,counter,model_identity=load_local_scorer(args.trained,args.engine,args.corpus)
        token_note='actual local model tokenizer including special tokens'
    path=Path(args.sequences)
    if path.stat().st_size>2*1024*1024: raise ValueError('Sequence input >2MiB')
    sequences=[json.loads(line) for line in path.read_text(encoding='utf-8-sig').splitlines() if line.strip()]
    if not 1<=len(sequences)<=100: raise ValueError('1..100 sequences')
    reports=[]
    for sequence in sequences:
        if sequence.get('timing_semantics')!='invented_source_offsets_not_measured_audio': raise ValueError('Explicit synthetic timing declaration required')
        if not 1<=len(sequence['events'])<=100: raise ValueError('1..100 events')
        probe=IncrementalProbe(scorer,counter,args.window_segments)
        started=time.perf_counter()
        history=[probe.apply(event) for event in sequence['events']]
        reports.append({'id':sequence['id'],'history':history,'cpu_wall_seconds':time.perf_counter()-started})
    report={'schema_version':1,'engine':args.engine,'sequence_sha256':hashlib.sha256(path.read_bytes()).hexdigest(),
            'threshold':0.5,'threshold_calibrated':False,'token_count_semantics':token_note,'model_identity':model_identity,
            'raw_text_in_report':False,'synthetic_not_heldout':True,'reports':reports,
            'limitations':['Invented source offsets, not audio latency','Window labels are not actor/object spans or fraud','No Android policy or automatic alerts','Fixed threshold; no calibrated probability']}
    output=Path(args.output)
    if output.exists(): raise ValueError('No overwrite: choose a fresh report path')
    output.write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps({'output':str(output.resolve()),'sequences':len(reports),'engine':args.engine}))

if __name__=='__main__': main()

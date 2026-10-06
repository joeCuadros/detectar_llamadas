"""Held-out grouped synthetic evaluation. Scores are NOT fraud probabilities."""
from train_pilot import LABELS, check_coverage, fold, load_corpus, sha, write_json
import argparse
import json
from pathlib import Path
import re
import time

def lexical(text):
    """Frozen illustrative lexical baseline v1; NOT a port of Android rules."""
    t = fold(text)
    flags = set()
    objects = {'REQUEST_CREDENTIAL':r'contrasena|clave|credencial', 'REQUEST_CODE':r'codigo|pin|otp', 'REQUEST_MONEY':r'dinero|transfer|deposit|pago|pagar', 'REQUEST_REMOTE_ACCESS':r'anydesk|teamviewer|acceso remoto|instal'}
    if any(re.search(v,t) for v in objects.values()): flags.add('SENSITIVE_MENTION')
    if re.search(r'banco|policia|soporte|autoridad|tecnico',t): flags.add('AUTHORITY')
    if re.search(r'urgente|ahora|inmediato|bloquear|rapido|minutos',t): flags.add('PRESSURE')
    if re.search(r'no (?:se lo )?digas|secreto|nadie|confidencial',t): flags.add('SECRECY')
    if re.search(r'nunca|jamas|no compartas|no entregues|no debes|protege|recomend',t): flags.add('ADVICE')
    if re.search(r'no (?:te )?(?:pido|solicito|necesito)|no estoy solicitando',t): flags.add('NEGATED_REQUEST')
    if re.search(r'me (?:pidio|dijo)|alguien (?:pidio|dijo)|ayer|solicitaron',t): flags.add('REPORTED_REQUEST')
    if re.search(r'envia|dime|dicta|comparte|entrega|transfiere|deposita|instala|necesito|solicito',t) and not flags & {'ADVICE','NEGATED_REQUEST','REPORTED_REQUEST'}:
        flags.update(k for k,v in objects.items() if re.search(v,t))
    if t.endswith(('...', '…')): flags.add('ACTION_UNRESOLVED')
    return [int(label in flags) for label in LABELS]

def metrics(rows, truth, pred):
    import numpy as np
    from sklearn.metrics import precision_recall_fscore_support
    p,r,f,s = precision_recall_fscore_support(truth, pred, average=None, zero_division=0)
    unsafe = truth[:,:4]; unsafe_pred = pred[:,:4]
    hard = [i for i,row in enumerate(rows) if not any(truth[i,:4]) and set(row['labels']) & {'ADVICE','NEGATED_REQUEST','REPORTED_REQUEST'}]
    return {'rows':len(rows), 'family_count':len({x['family'] for x in rows}), 'macro_precision':float(np.mean(p)), 'macro_recall':float(np.mean(r)), 'macro_f1':float(np.mean(f)), 'per_label':{label:{'precision':float(p[i]), 'recall':float(r[i]), 'f1':float(f[i]), 'positive_support':int(s[i]), 'unsupported_in_split':bool(s[i]==0)} for i,label in enumerate(LABELS)}, 'direct_request_micro_recall':float((unsafe*unsafe_pred).sum()/unsafe.sum()) if unsafe.sum() else None, 'direct_request_recall_note':'Observable direct request, not proven unsafe intent or fraud', 'hard_negative_count':len(hard), 'hard_negative_false_request_ids':[rows[i]['id'] for i in hard if any(pred[i,:4])], 'all_false_positive_ids':[rows[i]['id'] for i in range(len(rows)) if any((pred[i]==1)&(truth[i]==0))]}

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--corpus',required=True); p.add_argument('--trained',required=True); p.add_argument('--output',required=True); p.add_argument('--private-text')
    p.add_argument('--splits', nargs='+', choices=('dev','test'), default=['dev','test'], help='Use dev only after any exploratory iteration; exposed test cannot establish new held-out performance')
    p.add_argument('--private-whole-context', action='store_true', help='Additionally score entire private transcript if <=128 tokens; reject overflow, never truncate')
    args=p.parse_args()
    if args.private_whole_context and not args.private_text: p.error('--private-whole-context requires --private-text')
    import numpy as np
    import torch
    from setfit import SetFitModel
    torch.set_num_threads(1); torch.set_num_interop_threads(1)
    trained=Path(args.trained).resolve()
    receipt=json.loads((trained/'training-receipt.json').read_text(encoding='utf-8-sig'))
    if sha(args.corpus)!=receipt['corpus_sha256']: raise ValueError('Corpus changed after training')
    if sha(trained/'frozen-encoder-scores.json')!=receipt['frozen_scores_sha256']: raise ValueError('Frozen control hash mismatch')
    frozen=json.loads((trained/'frozen-encoder-scores.json').read_text(encoding='utf-8-sig'))['scores']
    for name,digest in receipt['artifact_sha256'].items():
        path=(trained/'model'/name).resolve()
        if not path.is_relative_to(trained/'model') or sha(path)!=digest: raise ValueError('Trained artifact hash mismatch')
    # Only a hash-verified, locally produced head is loaded (joblib is not safe for untrusted models).
    model=SetFitModel.from_pretrained(str(trained/'model'),local_files_only=True,device='cpu',trust_remote_code=False)
    development_only = receipt['split_counts'].get('test', 0) == 0
    if development_only and 'test' in args.splits: raise ValueError('No test partition exists: pass --splits dev; no held-out claim')
    rows=load_corpus(args.corpus, required_splits=('train','dev') if development_only else ('train','dev','test')); coverage=check_coverage(rows,model.model_body.tokenizer)
    report={'schema_version':1, 'score_semantics':receipt['score_semantics'], 'threshold':0.5, 'threshold_source':'fixed before training; no dev/test fitting', 'coverage':coverage, 'limitations':receipt['limitations'], 'splits':{}}
    for split in dict.fromkeys(args.splits):
        subset=[x for x in rows if x['split']==split]
        truth=np.array([[int(label in x['labels']) for label in LABELS] for x in subset])
        started=time.monotonic()
        scores=np.asarray(model.predict_proba([x['text'] for x in subset],as_numpy=True))
        pred=(scores>=0.5).astype(int)
        report['splits'][split]={'setfit':metrics(subset,truth,pred),'frozen_encoder_ovr':metrics(subset,truth,(np.array([frozen[x['id']] for x in subset])>=0.5).astype(int)), 'lexical_baseline_v1_not_android':metrics(subset,truth,np.array([lexical(x['text']) for x in subset])), 'elapsed_seconds':time.monotonic()-started}
    if args.private_text:
        path=Path(args.private_text)
        text=path.read_text(encoding='utf-8-sig')
        lines=text.splitlines()
        if lines and lines[0].lower().startswith('whisper'): lines=lines[1:]
        text='\n'.join(lines).strip()
        # Sentence/line windows are explicit diagnostic units; oversized units are rejected, never truncated.
        chunks=[s.strip() for s in re.split(r'(?<=[.!?])\s+|\n+',text) if s.strip()]
        if not 1<=len(chunks)<=100: raise ValueError('Private diagnostic requires 1..100 units')
        pseudo=[{'id':str(i),'text':s} for i,s in enumerate(chunks)]
        private_coverage=check_coverage(pseudo,model.model_body.tokenizer)
        scores=np.asarray(model.predict_proba(chunks,as_numpy=True))
        report['private_development_diagnostic']={'text_sha256':sha(path),'not_held_out_accuracy':True,'coverage':private_coverage, 'units':[{'index':i,'scores':{label:float(scores[i,j]) for j,label in enumerate(LABELS)},'labels':[label for j,label in enumerate(LABELS) if scores[i,j]>=0.5]} for i in range(len(chunks))]}
        report['private_development_diagnostic']['scope_warning']='Independent diagnostic text-unit facts, NOT cumulative call-state policy, alerts, calibrated fraud likelihood or accuracy'
        if args.private_whole_context:
            whole_coverage=check_coverage([{'id':'whole-context','text':text}],model.model_body.tokenizer)
            whole_scores=np.asarray(model.predict_proba([text],as_numpy=True))[0]
            report['private_development_diagnostic']['whole_context']={'coverage':whole_coverage,'scores':{label:float(whole_scores[j]) for j,label in enumerate(LABELS)},'labels':[label for j,label in enumerate(LABELS) if whole_scores[j]>=0.5]}
    write_json(args.output,report)
    print(json.dumps({'output':str(Path(args.output).resolve()),'macro_f1':{s:r['setfit']['macro_f1'] for s,r in report['splits'].items()}}))

if __name__=='__main__': main()

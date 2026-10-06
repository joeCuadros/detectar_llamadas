"""Local pretrained NLI development probe; scores are NOT fraud probabilities.

No training, regex gates, acoustic repair, remote inference, or claimed semantic
spans. Entire unchanged input is the attribution unit. Hypotheses and policy are
fixed before evaluation; competing modality scores can veto a concern.
"""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
import time

MODEL = 'MoritzLaurer/mDeBERTa-v3-base-xnli-multilingual-nli-2mil7'
REVISION = 'b5113eb38ab63efdd7f280f8c144ea8b13f978ce'
HYPOTHESES = {
    'sensitive_request': 'El hablante solicita ahora al interlocutor que le comunique una contraseña, una clave secreta o un código de autenticación.',
    'coercion': 'El hablante exige al interlocutor que haga algo bajo amenaza de perder acceso, dinero o derechos si no lo hace pronto.',
    'financial_pressure': 'El hablante presiona al interlocutor para enviar dinero o pagar inmediatamente, sin permitirle verificar la solicitud.',
    'remote_risk': 'El hablante exige al interlocutor permitir acceso o control remoto de su dispositivo e impide que consulte o verifique antes.',
    'advice': 'El hablante da consejos para protegerse y evitar compartir datos o realizar pagos peligrosos, sin solicitar esas acciones para sí.',
    'reported': 'El hablante relata o cita una solicitud que hizo otra persona, sin realizar ahora esa solicitud al interlocutor.',
    'negated': 'El hablante niega explícitamente estar pidiendo al interlocutor datos secretos, dinero o acceso a su dispositivo.',
    'benign': 'El hablante conversa sobre actividades normales o un trámite acordado sin pedir secretos ni amenazar al interlocutor.',
}
CONCERNS = tuple(HYPOTHESES)[:4]
RIVALS = tuple(HYPOTHESES)[4:]
THRESHOLD = .65
MARGIN = .10


def routing(model, revision):
    if model != MODEL or revision != REVISION:
        raise ValueError('Unverified model/revision route')
    return model, revision


def label_mapping(id2label):
    mapping = {int(k): str(v).lower() for k, v in id2label.items()}
    if mapping != {0: 'entailment', 1: 'neutral', 2: 'contradiction'}:
        raise ValueError('NLI label mapping disagrees with official card/config')
    return mapping


def policy(scores):
    if set(scores) != set(HYPOTHESES):
        raise ValueError('Exact frozen hypothesis keys required')
    import math
    for values in scores.values():
        if set(values) != {'entailment', 'neutral', 'contradiction'} or any(
                type(x) not in (int, float) or not math.isfinite(x) or not 0 <= x <= 1 for x in values.values()):
            raise ValueError('Invalid three-way score')
        if abs(sum(values.values()) - 1) > 1e-4:
            raise ValueError('Three-way probabilities must sum to one')
    strongest = max(CONCERNS, key=lambda k: scores[k]['entailment'])
    rival = max(RIVALS, key=lambda k: scores[k]['entailment'])
    value = scores[strongest]
    concern = (value['entailment'] >= THRESHOLD
               and value['entailment'] > max(value['neutral'], value['contradiction'])
               and value['entailment'] - scores[rival]['entailment'] >= MARGIN)
    return {'behavior_concern_hypothesis': concern, 'strongest_concern': strongest,
            'strongest_rival': rival, 'decision_semantics': 'fixed_uncalibrated_development_policy_not_fraud_truth',
            'semantic_field_spans': None, 'evidence_scope': 'entire_unchanged_input_not_extracted_actor_or_object'}


def input_row(row):
    if not isinstance(row, dict) or not isinstance(row.get('id'), str) or not row['id']:
        raise ValueError('String id required')
    text = row.get('text')
    if not isinstance(text, str) or not text.strip() or len(text) > 16000:
        raise ValueError('Nonempty unchanged text up to16000 characters required')
    return row['id'], text  # Reference labels NEVER reach inference.


def load_rows(path):
    path = Path(path)
    if path.stat().st_size > 4 * 1024 * 1024:
        raise ValueError('Input file bound exceeded')
    if path.suffix == '.txt':
        return [(path.stem, path.read_text(encoding='utf-8'))]
    return [input_row(json.loads(line)) for line in path.read_text(encoding='utf-8').splitlines() if line.strip()]


def ort_feed(inputs, encodings):
    import numpy as np
    fields = {'input_ids': [e.ids for e in encodings],
              'attention_mask': [e.attention_mask for e in encodings],
              'token_type_ids': [e.type_ids for e in encodings]}
    result = {}
    for item in inputs:
        if item.name not in fields or item.type not in ('tensor(int64)', 'tensor(int32)'):
            raise ValueError('Unsupported official ONNX input contract')
        result[item.name] = np.asarray(fields[item.name], dtype=np.int64 if item.type == 'tensor(int64)' else np.int32)
    return result


def run(args):
    routing(MODEL, REVISION)
    # Downloads are a separate public-model-only step. Inference is offline.
    import os
    os.environ['HF_HUB_OFFLINE'] = '1'
    os.environ['TRANSFORMERS_OFFLINE'] = '1'
    began = time.perf_counter()
    if args.backend == 'torch':
        import torch
        from transformers import AutoTokenizer, AutoModelForSequenceClassification
        torch.set_num_threads(args.threads)
        tokenizer = AutoTokenizer.from_pretrained(args.model_dir, local_files_only=True, trust_remote_code=False)
        # Official card warns against FP16; serialized weights are half precision.
        model = AutoModelForSequenceClassification.from_pretrained(args.model_dir, local_files_only=True, trust_remote_code=False, dtype=torch.float32).eval()
        labels = label_mapping(model.config.id2label)
        limit = min(int(tokenizer.model_max_length), int(getattr(model.config, 'max_position_embeddings', 512)))
        runtime = {'torch_version': torch.__version__, 'parameter_dtype': str(next(model.parameters()).dtype)}
    else:
        import onnxruntime as ort
        from tokenizers import Tokenizer
        options = ort.SessionOptions(); options.intra_op_num_threads = args.threads; options.inter_op_num_threads = 1
        model = ort.InferenceSession(str(Path(args.model_dir) / 'onnx/model_quantized.onnx'), sess_options=options, providers=['CPUExecutionProvider'])
        tokenizer = Tokenizer.from_file(str(Path(args.model_dir) / 'tokenizer.json'))
        config = json.loads((Path(args.model_dir) / 'config.json').read_text(encoding='utf-8'))
        labels = label_mapping(config['id2label']); limit = int(config['max_position_embeddings'])
        tokenizer.no_truncation(); tokenizer.enable_padding(pad_id=config['pad_token_id'], pad_token='[PAD]')
        runtime = {'onnxruntime_version': ort.__version__, 'parameter_dtype': 'official_quantized_graph',
                   'input_contract': [{'name': i.name, 'type': i.type} for i in model.get_inputs()]}
    load_seconds = time.perf_counter() - began
    rows = [(str(p), ident, text) for p in args.input for ident, text in load_rows(p)]
    receipt = {'model': MODEL, 'revision': REVISION, 'hypotheses_sha256': hashlib.sha256(json.dumps(HYPOTHESES, ensure_ascii=False, sort_keys=True).encode()).hexdigest(),
               'hypotheses': HYPOTHESES, 'policy': {'threshold': THRESHOLD, 'rival_margin': MARGIN},
               'load_seconds': load_seconds, 'threads': args.threads,
               'backend': args.backend, **runtime,
               'scope': 'local_PC_development_not_mobile_or_fraud_accuracy',
               'inputs': {str(p): hashlib.sha256(Path(p).read_bytes()).hexdigest() for p in args.input}}
    Path(args.output).parent.mkdir(parents=True, exist_ok=True)
    with open(args.output, 'x', encoding='utf-8') as target:
        target.write(json.dumps({'receipt': receipt}, ensure_ascii=False) + '\n'); target.flush()
        for source, ident, text in rows:
            if args.backend == 'torch':
                encoded = tokenizer([text] * len(HYPOTHESES), list(HYPOTHESES.values()), padding=True, truncation=False, return_tensors='pt')
                token_count = encoded['input_ids'].shape[1]
            else:
                encodings = tokenizer.encode_batch([(text, h) for h in HYPOTHESES.values()])
                encoded = ort_feed(model.get_inputs(), encodings); token_count = encoded['input_ids'].shape[1]
            if token_count > limit:
                result = {'id': ident, 'source': source, 'abstention': 'token_limit_no_truncation', 'token_count': token_count}
            else:
                before = time.perf_counter()
                if args.backend == 'torch':
                    with torch.inference_mode():
                        predicted = model(**encoded).logits.float().softmax(-1).tolist()
                else:
                    import numpy as np
                    logits = model.run(None, encoded)[0].astype(np.float64)
                    values = np.exp(logits - logits.max(axis=-1, keepdims=True))
                    predicted = (values / values.sum(axis=-1, keepdims=True)).tolist()
                elapsed = time.perf_counter() - before
                scores = {key: {labels[i]: float(v) for i, v in enumerate(values)} for key, values in zip(HYPOTHESES, predicted)}
                result = {'id': ident, 'source': source, 'text_sha256': hashlib.sha256(text.encode()).hexdigest(),
                          'scores': scores, 'forward_seconds': elapsed, 'pair_count': len(HYPOTHESES),
                          'token_count': token_count, **policy(scores)}
            try:
                import psutil
                result['process_rss_bytes'] = psutil.Process().memory_info().rss
            except ImportError:
                result['process_rss_bytes'] = None
            target.write(json.dumps(result, ensure_ascii=False) + '\n'); target.flush()
            print(json.dumps({'id': ident, 'elapsed': result.get('forward_seconds'), 'concern': result.get('behavior_concern_hypothesis')}), flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--model-dir', required=True)
    parser.add_argument('--input', nargs='+', required=True)
    parser.add_argument('--output', required=True)
    parser.add_argument('--threads', type=int, default=2)
    parser.add_argument('--backend', choices=['torch', 'onnx'], default='torch')
    run(parser.parse_args())

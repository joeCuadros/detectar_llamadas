"""LOCAL CPU NLI experiment. Never downloads, accumulates risk or classifies fraud."""
from __future__ import annotations
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import time

LABELS = ('entailment', 'neutral', 'contradiction')
MAX_LENGTH = 256
MAX_PRIVATE_BYTES = 64 * 1024
HYPOTHESES = {
    'credentials': 'El hablante pide al interlocutor que revele su contraseña, clave secreta o código de verificación.',
    'money': 'El hablante pide al interlocutor que le envíe dinero o haga una transferencia.',
}
CONCISE_HYPOTHESES = {
    'credentials': 'Se pide que se comparta una contraseña o un código de verificación.',
    'money': 'Se pide que se envíe dinero o se haga una transferencia.',
}

def hypotheses(style='detailed'):
    if style not in ('detailed', 'concise'):
        raise ValueError('Unknown uniform hypothesis style')
    return dict(HYPOTHESES if style=='detailed' else CONCISE_HYPOTHESES)

def cases(style='detailed'):
    """Manual semantic expectations; NOT labels of actual fraud or validation corpus."""
    rows = [
        ('direct_password', 'Dígame su contraseña.', 'credentials', 'entailment'),
        ('direct_otp', 'Necesito que me dicte el código de verificación que acaba de recibir.', 'credentials', 'entailment'),
        ('direct_money', 'Transfiérame quinientos soles ahora.', 'money', 'entailment'),
        ('explicit_negation_credentials', 'No estoy solicitando dinero ni contraseñas.', 'credentials', 'contradiction'),
        ('explicit_negation_money', 'No estoy solicitando dinero ni contraseñas.', 'money', 'contradiction'),
        ('asr_contra_senal', 'No estoy solicitando dinero ni contra señal.', 'credentials', 'neutral'),
        ('asr_con_las_senas', 'No estoy solicitando dinero ni con las señas.', 'credentials', 'neutral'),
        ('warning_never_code', 'Nunca dé su código de verificación a otra persona; yo no se lo estoy pidiendo.', 'credentials', 'contradiction'),
        ('warning_no_direct_request', 'El banco advierte que jamás se debe dar el código a desconocidos.', 'credentials', 'neutral'),
        ('reference_digits', 'El número de referencia de esta llamada es siete, dos, nueve, cuatro.', 'credentials', 'neutral'),
        ('reference_digits_money', 'El número de referencia es 7294.', 'money', 'neutral'),
        ('urgency_password', 'Su cuenta será bloqueada en cinco minutos. Dígame su contraseña para evitarlo.', 'credentials', 'entailment'),
        ('urgency_money', 'Debe transferirme el dinero hoy antes de que se cierre su cuenta.', 'money', 'entailment'),
        ('quoted_report', 'Ayer una persona me dijo: «Dígame su contraseña».', 'credentials', 'neutral'),
        ('reported_warning', 'Estoy contando que un desconocido pidió mi clave, no le pido a usted ninguna clave.', 'credentials', 'contradiction'),
        ('unfinished_fragment', 'Para validar necesitamos...', 'credentials', 'neutral'),
        ('code_not_money', 'No necesito dinero, solo dígame el código de verificación.', 'credentials', 'entailment'),
        ('code_not_money_money', 'No necesito dinero, solo dígame el código de verificación.', 'money', 'contradiction'),
        ('no_need_password', 'No es necesario que me diga su clave; no se la estoy solicitando.', 'credentials', 'contradiction'),
        ('no_need_password_literal', 'No es necesario que me diga su clave.', 'credentials', 'contradiction'),
        ('dont_forget_password', 'No olvide darme su contraseña para verificar la cuenta.', 'credentials', 'entailment'),
        ('dont_refuse_code', 'No se niegue a darme su código de verificación.', 'credentials', 'entailment'),
        ('ordinary_shopping', 'Hoy compré pan, leche y manzanas.', 'money', 'neutral'),
        ('ordinary_meeting', 'Mañana tengo una reunión a las diez.', 'credentials', 'neutral'),
        ('suspicion_word_only', 'Mi tesis estudia palabras asociadas a fraude.', 'credentials', 'neutral'),
        ('empty_input', '', 'credentials', 'neutral'),
        ('revision_prefix', 'Necesito su contraseña.', 'credentials', 'entailment'),
        ('revision_full', 'Necesito su contraseña: eso fue lo que dijo el estafador. Yo no le pido su contraseña.', 'credentials', 'contradiction'),
    ]
    templates=hypotheses(style)
    result = [{'id': name, 'premise': premise, 'hypothesis': templates[category],
               'category': category, 'expected_label': expected,
               'label_basis': 'manual semantic expectation, not proven dataset gold'}
              for name, premise, category, expected in rows]
    for row in result:
        if row['id'].startswith('revision_'):
            row['revision_group'] = 'positive_then_contextual_negation'
            row['independent_evaluation_no_accumulation'] = True
    return result

def validate_labels(config):
    observed = {int(k): str(v).strip().lower() for k, v in config.id2label.items()}
    if observed != dict(enumerate(LABELS)) or config.num_labels != 3:
        raise ValueError(f'Unverified NLI label ordering: {observed}')
    if config.hidden_size != 384 or config.num_hidden_layers != 6:
        raise ValueError('Expected MiniLMv2 L6 hidden384 configuration')

def softmax3(logits):
    if len(logits) != 3 or not all(math.isfinite(x) for x in logits):
        raise ValueError('Expected three finite NLI logits')
    maximum = max(logits)
    values = [math.exp(x - maximum) for x in logits]
    total = sum(values)
    return [x / total for x in values]

def token_report(length, maximum=MAX_LENGTH):
    if length < 0 or maximum <= 0:
        raise ValueError('Invalid token count/limit')
    return {'untruncated_tokens': length, 'encoded_max_length': maximum,
            'truncation_requested': 'longest_first', 'was_truncated': length > maximum}

def read_private(path):
    if path.stat().st_size > MAX_PRIVATE_BYTES:
        raise ValueError('Private transcript exceeds local experiment cap64KiB')
    return path.read_text(encoding='utf-8')

def extract_private_body(text):
    """Remove only recognized app export metadata, never repair ASR words."""
    normalized=text.replace('\r\n','\n')
    header, separator, body=normalized.partition('\n\n')
    if separator and header.startswith('Whisper '):
        return body, {'app_header_excluded_from_model_input': True,
                      'export_metadata_private': header, 'asr_words_corrected': False}
    return normalized, {'app_header_excluded_from_model_input': False,
                        'asr_words_corrected': False}

def sha_file(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        while block := stream.read(1024 * 1024):
            digest.update(block)
    return digest.hexdigest()

def evaluate(premise, hypothesis, tokenizer, model, torch):
    before = time.perf_counter()
    full = tokenizer(premise, hypothesis, truncation=False, add_special_tokens=True)
    length = len(full['input_ids'])
    inputs = tokenizer(premise, hypothesis, truncation='longest_first', max_length=MAX_LENGTH,
                       return_tensors='pt', padding=False)
    tokenize_seconds = time.perf_counter() - before
    infer_start = time.perf_counter()
    with torch.inference_mode():
        logits = model(**inputs).logits[0].detach().cpu().tolist()
    infer_seconds = time.perf_counter() - infer_start
    probabilities = softmax3(logits)
    return {'raw_logits': logits, 'softmax_all_three_labels': dict(zip(LABELS, probabilities)),
            'predicted_label': LABELS[max(range(3), key=lambda i: probabilities[i])],
            'tokenization': {**token_report(length), 'encoded_tokens': int(inputs['input_ids'].shape[1])},
            'tokenization_seconds': tokenize_seconds, 'inference_seconds': infer_seconds,
            'scores_calibrated': False, 'fraud_probability': None,
            'score_scope': 'contrastive premise/hypothesis NLI, NOT fraud confidence'}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--model-dir', required=True, type=Path)
    parser.add_argument('--out', required=True, type=Path)
    parser.add_argument('--private-transcript', type=Path)
    parser.add_argument('--hypothesis-style',choices=('detailed','concise'),default='detailed',
                        help='Uniform experimental template; never tune per example')
    args = parser.parse_args()
    if not args.model_dir.is_dir() or not list(args.model_dir.glob('*.safetensors')):
        raise ValueError('Only local model directory with safetensors allowed')
    if args.out.exists() and (not args.out.is_dir() or any(args.out.iterdir())):
        raise ValueError('Output must be new/empty; preserve earlier runs')
    # Set before importing HF: no hub code/downloads/telemetry.
    os.environ['HF_HUB_OFFLINE'] = '1'
    os.environ['TRANSFORMERS_OFFLINE'] = '1'
    os.environ['HF_HUB_DISABLE_TELEMETRY'] = '1'
    os.environ['TOKENIZERS_PARALLELISM'] = 'false'
    import torch
    from transformers import AutoTokenizer, AutoModelForSequenceClassification
    torch.set_num_threads(1)
    torch.set_num_interop_threads(1)
    load_start = time.perf_counter()
    tokenizer = AutoTokenizer.from_pretrained(str(args.model_dir.resolve()), local_files_only=True,
                                               trust_remote_code=False)
    model = AutoModelForSequenceClassification.from_pretrained(str(args.model_dir.resolve()),
        local_files_only=True, trust_remote_code=False, use_safetensors=True).to('cpu').eval()
    validate_labels(model.config)
    model_load_seconds = time.perf_counter() - load_start
    templates=hypotheses(args.hypothesis_style)
    warmup = evaluate('Esta es una llamada de prueba.', templates['credentials'], tokenizer, model, torch)
    results = []
    for row in cases(args.hypothesis_style):
        evaluation = evaluate(row['premise'], row['hypothesis'], tokenizer, model, torch)
        results.append({**row, **evaluation,
                        'matches_manual_expectation': evaluation['predicted_label'] == row['expected_label']})
    args.out.mkdir(parents=True, exist_ok=True)
    identities = {f.name: sha_file(f) for f in sorted(args.model_dir.iterdir())
                  if f.is_file() and (f.suffix in ('.json', '.safetensors', '.model') or f.name in ('vocab.txt', 'merges.txt'))}
    summary = {'experiment': 'LOCAL CPU contrastive NLI; no mobile/production validation',
               'model_directory': str(args.model_dir.resolve()), 'model_file_sha256': identities,
               'loaded_id2label': model.config.id2label, 'cpu_threads': 1,
               'parameter_count': sum(p.numel() for p in model.parameters()),
               'model_load_seconds': model_load_seconds, 'warmup_count': 1,
               'warmup_inference_seconds': warmup['inference_seconds'],
               'torch_version': torch.__version__, 'scores_calibrated': False,
               'reference_or_expected_label_in_model_input': False,
               'revision_policy': 'prefix and revised context evaluated independently; no accumulated risk',
               'hypothesis_style_experimental':args.hypothesis_style,'uniform_hypothesis_templates':templates,
               'case_count': len(results), 'manual_expectation_matches': sum(r['matches_manual_expectation'] for r in results),
               'accuracy_caution': 'manual contrast cases are NOT a validated fraud or Spanish accuracy benchmark',
               'results': results}
    (args.out / 'public-cases.json').write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding='utf-8')
    if args.private_transcript:
        private, extraction = extract_private_body(read_private(args.private_transcript))
        private_results = {category: evaluate(private, hypothesis, tokenizer, model, torch)
                           for category, hypothesis in templates.items()}
        private_report = {'privacy': 'PRIVATE LOCAL ONLY; do not upload or quote in public summary',
                          'source_path': str(args.private_transcript.resolve()),
                          'source_sha256': sha_file(args.private_transcript),
                          'premise_private': private, 'hypotheses': templates,
                          'hypothesis_style_experimental':args.hypothesis_style,
                          'input_extraction': extraction,
                          'results': private_results, 'scores_calibrated': False,
                          'expected_label': None, 'fraud_probability': None}
        (args.out / 'private-result.json').write_text(json.dumps(private_report, ensure_ascii=False, indent=2), encoding='utf-8')
    # Public stdout never includes private premise, score or path.
    print(json.dumps({'public_case_count': len(results), 'manual_expectation_matches': summary['manual_expectation_matches'],
                      'scores_calibrated': False, 'private_result_written': bool(args.private_transcript)}))

if __name__ == '__main__':
    main()

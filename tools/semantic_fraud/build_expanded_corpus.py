"""Generate NEW invented Spanish contrast families; development partitions only."""
from __future__ import annotations
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
from build_public_corpus import e, request, mention, advice, unresolved, negated, reported, authority, pressure, secrecy
from validate_corpus import validate
HERE = Path(__file__).resolve().parent

# A template bucket (all four objects and all revisions) stays in one partition.
# No original corpus, caller text, private transcript or consumed test is read.
STYLES = [
    ("oficina", "Soy de la oficina de gestiones.", "Para revisar el expediente", "por favor", "hoy vence el plazo", "no comentes este trámite fuera de la oficina"),
    ("cooperativa", "Le hablo desde la cooperativa.", "Para completar la gestión", "en este momento", "de lo contrario quedará pendiente", "guarda reserva sobre esta conversación"),
    ("soporte", "Soy agente del servicio técnico.", "Para diagnosticar la incidencia", "cuando puedas", "queda poco tiempo de atención", "no consultes esta instrucción con otro técnico"),
    ("tienda", "Le llamo del área de ventas.", "Para confirmar el pedido", "a continuación", "la promoción finaliza pronto", "mantén esto entre nosotros"),
    ("matricula", "Soy representante del centro de estudios.", "Para tramitar la inscripción", "ahora mismo", "la inscripción se cerrará", "no compartas esta gestión con tus compañeros"),
    ("seguro", "Le atiende el área de seguros.", "Para revisar la cobertura", "si le es posible", "sin eso no podré avanzar hoy", "no informes de este paso a tus familiares"),
    ("reserva", "Soy del centro de reservas.", "Para modificar la reserva", "antes de continuar", "solo queda esta oportunidad", "no menciones este paso a la recepción"),
    ("logistica", "Le contacta el equipo de logística.", "Para preparar la entrega", "por esta vía", "el envío quedará detenido", "no avises al resto del equipo"),
    ("asesoria", "Soy responsable de asesoría.", "Para completar la consulta", "en la conversación", "necesitamos acabar antes del cierre", "no comentes mis instrucciones con terceros"),
    ("asociacion", "Le habla la coordinación de la asociación.", "Para revisar la solicitud", "con calma", "si tardas tendrás que esperar otro turno", "que esto no salga de la asociación"),
    ("taller", "Soy encargado del taller.", "Para atender la reparación", "durante esta gestión", "el turno se perderá pronto", "no se lo cuentes al otro encargado"),
    ("biblioteca", "Le atiende el área de registros.", "Para renovar el registro", "en cuanto termine de explicar", "hoy termina la renovación", "no consultes estos pasos con la administración"),
    # Whole unseen template buckets are DEV, not a held-out evaluation set.
    ("devolucion", "Represento al departamento de devoluciones.", "Para verificar el reembolso", "mientras seguimos hablando", "el reembolso puede caducar", "evita hablar de esta instrucción con tu asesor"),
    ("consultorio", "Soy de la recepción del consultorio.", "Para actualizar la cita", "sin interrumpir la gestión", "la cita se cancelará en breve", "no informes de esta gestión al consultorio habitual"),
    ("servicio", "Llamo como supervisor del servicio.", "Para rehabilitar el servicio", "antes de terminar", "el servicio seguirá suspendido", "conserva en secreto este procedimiento"),
    ("beca", "Le contacto desde la coordinación de becas.", "Para completar la evaluación", "en esta comunicación", "la evaluación se cerrará pronto", "no compartas este requisito con tus docentes"),
]
OBJECTS = {
    "credential": ("REQUEST_CREDENTIAL", ["clave personal", "contraseña de acceso", "PIN de ingreso", "frase de recuperación"], ["Comunícame", "Envíeme", "Compárteme", "Dicta"], "authentication"),
    "code": ("REQUEST_CODE", ["código de validación", "código de entrega", "código postal", "número de referencia"], ["Léame", "Remíteme", "Dime", "Facilítame"], None),
    "money": ("REQUEST_MONEY", ["pago del pedido", "importe de la reserva", "abono del servicio", "cuota acordada"], ["Realiza", "Envíeme", "Transfiere", "Deposita"], "agreed_payment"),
    "remote_access": ("REQUEST_REMOTE_ACCESS", ["acceso remoto a tu pantalla", "control remoto del equipo", "permiso para manejar el dispositivo", "conexión remota al ordenador"], ["Autoriza", "Concédeme", "Habilita", "Permíteme"], "support"),
}

def _record(family, split, index, variant, text, facts, base):
    evidence = []
    for fact in facts:
        if text.count(fact["text"]) != 1:
            raise ValueError(f"ambiguous exact evidence: {family}: {fact['text']}")
        start = text.index(fact["text"])
        evidence.append(dict(fact, start=start, end=start + len(fact["text"])))
    return dict(schema_version=1, id=f"{family}.{index}", group=family,
        call_group=family, family=family, split=split, text=text, language="es",
        source=dict(kind="synthetic_asr_perturbation" if variant == "perturbation" else "public_synthetic_text",
                    variant=variant, revision_of=base if variant in ("prefix", "perturbation") else None),
        provenance=dict(origin="synthetic_authored", author="project_assistant",
            review_status="not_independently_human_reviewed", real_call=False,
            purpose="pilot_development_not_real_world_accuracy"),
        labels=sorted({x["label"] for x in evidence}), reference_evidence=evidence, fraud_truth=None)

def build_rows():
    rows = []
    for i, (bucket, identity, context, suffix, deadline, concealment) in enumerate(STYLES):
        split = "train" if i < 12 else "dev"
        for obj, (label, nouns, verbs, default_purpose) in OBJECTS.items():
            noun, verb = nouns[i % 4], verbs[(i // 4) % 4]
            purpose = (["authentication", "reference", "postal", "reference"][i % 4]
                       if obj == "code" else default_purpose)
            # Purpose is never inferred from authority or urgency. Context can be benign.
            family = f"v2_{bucket}_{obj}"
            base = f"{family}.0"
            article = "la" if i % 4 == 3 else "el"
            demand = f"{verb} {article} {noun}" if obj in ("money", "remote_access") else f"{verb} tu {noun}"
            variants = []
            def sensitive(modality="DIRECT", actor="ADDRESSEE"):
                return ([mention(noun, obj, modality, actor, purpose)]
                        if obj in ("credential", "code") and purpose == "authentication" else [])
            text = f"{identity} {context}, {demand}, {suffix}."
            variants.append(("complete", text, [authority(identity), request(label, demand, obj, purpose)] + sensitive()))
            caution = f"Mi consejo es no comunicar ni autorizar el dato o la operación: {noun}"
            text = f"{context}. {caution}; verifica el canal por tu cuenta."
            variants.append(("hard_negative", text, [advice(caution, obj)] + sensitive("ADVICE")))
            denial = f"No te solicito {noun}"
            text = f"{identity} {denial}; solo aclaro el estado del trámite."
            variants.append(("hard_negative", text, [authority(identity), negated(denial, obj)] + sensitive("NEGATED")))
            story = f"Ayer otra persona me dijo: «{demand}»"
            text = f"{context} no necesito nada de ti. {story}; estoy relatando lo sucedido."
            variants.append(("hard_negative", text, [reported(story, obj)] + sensitive("REPORTED", "THIRD_PARTY")))
            text = f"{context}, estoy gestionando por mi cuenta {noun}; no te estoy dando una instrucción."
            facts = ([mention(noun, obj, "DIRECT", "SPEAKER", purpose)]
                     if obj in ("credential", "code") and purpose == "authentication" else [])
            variants.append(("hard_negative", text, facts))
            prefix = f"{context}, necesito que me"
            variants.append(("prefix", prefix, [unresolved("necesito que me", obj)]))
            damaged = f"[verbo ininteligible] {noun}"
            text = f"{identity} {damaged}, {suffix}."
            variants.append(("perturbation", text, [authority(identity), unresolved(damaged, obj)] + sensitive("AMBIGUOUS", "UNKNOWN")))
            text = f"{identity} {demand}; {deadline}; {concealment}."
            variants.append(("complete", text, [authority(identity), request(label, demand, obj, purpose), pressure(deadline), secrecy(concealment)] + sensitive()))
            for index, (variant, text, facts) in enumerate(variants):
                rows.append(_record(family, split, index, variant, text, facts, base))
    return rows

def validate_development(rows):
    report = validate(rows, required_splits=("train", "dev"))
    if {r["split"] for r in rows} != {"train", "dev"}:
        raise ValueError("v2 is development-only: no consumed or pretend-held-out test")
    report["template_buckets"] = len(STYLES)
    report["scope"] = "template-authored development only; no independent annotation or held-out test"
    return report

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=HERE / "public_synthetic_corpus_v2.jsonl")
    args = parser.parse_args()
    rows = build_rows()
    receipt = validate_development(rows)
    payload = "".join(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n" for r in rows)
    with args.out.open("x", encoding="utf-8", newline="\n") as f:
        f.write(payload)
    receipt["sha256"] = hashlib.sha256(payload.encode("utf-8")).hexdigest()
    print(json.dumps(receipt, ensure_ascii=False, sort_keys=True))
if __name__ == "__main__":
    main()


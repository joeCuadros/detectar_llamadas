"""Build an explicitly authored synthetic pilot, never from recordings or private text."""
from __future__ import annotations
import argparse
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent

def e(label, text, actor="ADDRESSEE", modality="DIRECT", obj="none", purpose="unverified"):
    return dict(label=label, text=text, actor=actor, modality=modality, object=obj, purpose=purpose)

def request(label, text, obj, purpose="unverified"):
    return e(label, text, obj=obj, purpose=purpose)

def mention(text, obj="credential", modality="DIRECT", actor="ADDRESSEE", purpose="unknown"):
    return e("SENSITIVE_MENTION", text, actor, modality, obj, purpose)

def advice(text, obj="credential"):
    return e("ADVICE", text, modality="ADVICE", obj=obj, purpose="none")

def unresolved(text, obj="none"):
    return e("ACTION_UNRESOLVED", text, actor="UNKNOWN", modality="AMBIGUOUS", obj=obj, purpose="unknown")

def negated(text, obj="credential"):
    return e("NEGATED_REQUEST", text, modality="NEGATED", obj=obj, purpose="none")

def reported(text, obj="credential"):
    return e("REPORTED_REQUEST", text, actor="THIRD_PARTY", modality="REPORTED", obj=obj, purpose="unknown")

def authority(text):
    return e("AUTHORITY", text, actor="SPEAKER", obj="identity")

def pressure(text):
    return e("PRESSURE", text, obj="pressure")

def secrecy(text):
    return e("SECRECY", text, obj="secrecy")

# Family membership is fixed BEFORE fitting. All derived variants remain in its split.
# Labels are authored observable facts, NOT a claim about an actual caller's intent.
FAMILIES = [
    ("train", "password_instruction", [
        ("complete", "Escriba su contraseña y envíemela por este chat.", [request("REQUEST_CREDENTIAL", "Escriba su contraseña y envíemela", "credential"), mention("contraseña")]),
        ("hard_negative", "Como consejo de seguridad, nunca envíe su contraseña por un chat.", [advice("nunca envíe su contraseña"), mention("contraseña", modality="ADVICE")]),
        ("prefix", "Necesito que me indique su", [unresolved("Necesito que me indique su")]),
    ]),
    ("train", "pin_denial_report", [
        ("complete", "Dicta el PIN de acceso a tu tarjeta, por favor.", [request("REQUEST_CREDENTIAL", "Dicta el PIN de acceso a tu tarjeta", "credential"), mention("PIN")]),
        ("hard_negative", "No te pido el PIN de tu tarjeta; consulta el saldo en la aplicación oficial.", [negated("No te pido el PIN"), mention("PIN", modality="NEGATED")]),
        ("hard_negative", "Ayer un desconocido me pidió el PIN de mi tarjeta.", [reported("un desconocido me pidió el PIN"), mention("PIN", modality="REPORTED", actor="THIRD_PARTY")]),
    ]),
    ("train", "sms_code_urgency", [
        ("complete", "Dime el código de verificación del SMS antes de que se cierre la sesión.", [request("REQUEST_CODE", "Dime el código de verificación del SMS", "code", "authentication"), mention("código de verificación", "code", purpose="authentication"), pressure("antes de que se cierre la sesión")]),
        ("hard_negative", "El código de verificación se escribe en la web oficial, no se dicta en esta llamada.", [advice("no se dicta en esta llamada", "code"), mention("código de verificación", "code", modality="ADVICE", purpose="authentication")]),
        ("prefix", "Te llegará un mensaje con un código de verificación.", [mention("código de verificación", "code", actor="UNKNOWN", purpose="authentication")]),
    ]),
    ("train", "deposit_deadline", [
        ("complete", "Deposita ciento ochenta soles hoy o perderás la reserva.", [request("REQUEST_MONEY", "Deposita ciento ochenta soles", "money"), pressure("hoy o perderás la reserva")]),
        ("hard_negative", "La reserva ya está pagada; hoy no te solicito ningún depósito.", [negated("no te solicito ningún depósito", "money")]),
        ("prefix", "La reserva puede perderse hoy.", [pressure("puede perderse hoy")]),
    ]),
    ("train", "remote_installer", [
        ("complete", "Instale este programa de control remoto y autorice mi acceso.", [request("REQUEST_REMOTE_ACCESS", "Instale este programa de control remoto y autorice mi acceso", "remote_access")]),
        ("hard_negative", "Estoy instalando un programa de control remoto en mi propio equipo.", []),
        ("prefix", "Hay un programa de control remoto que", [unresolved("Hay un programa de control remoto que", "remote_access")]),
    ]),
    ("train", "bank_identity_request", [
        ("complete", "Soy del banco. Compártame la clave de acceso para evitar un bloqueo inmediato.", [authority("Soy del banco"), request("REQUEST_CREDENTIAL", "Compártame la clave de acceso", "credential"), mention("clave de acceso"), pressure("evitar un bloqueo inmediato")]),
        ("hard_negative", "Soy del banco y únicamente confirmo el horario de atención de la oficina.", [authority("Soy del banco")]),
        ("prefix", "Soy del banco; podría bloquearse el acceso.", [authority("Soy del banco"), pressure("podría bloquearse el acceso")]),
    ]),
    ("train", "concealed_token", [
        ("complete", "Pásame el código de ingreso. No le comentes esta gestión a tu familia.", [request("REQUEST_CODE", "Pásame el código de ingreso", "code", "authentication"), mention("código de ingreso", "code", purpose="authentication"), secrecy("No le comentes esta gestión a tu familia")]),
        ("hard_negative", "Nunca pases un código de ingreso a nadie, aunque te pidan guardar el secreto.", [advice("Nunca pases un código de ingreso", "code"), mention("código de ingreso", "code", modality="ADVICE", purpose="authentication")]),
        ("prefix", "No le comentes esta gestión a tu familia.", [secrecy("No le comentes esta gestión a tu familia")]),
    ]),
    ("train", "broken_password_asr", [
        ("complete", "Facilíteme la contraseña de la cuenta para continuar.", [request("REQUEST_CREDENTIAL", "Facilíteme la contraseña de la cuenta", "credential"), mention("contraseña")]),
        ("perturbation", "Facilíteme la contra señas de la cuenta para continuar.", [unresolved("Facilíteme la contra señas de la cuenta", "credential")]),
        ("perturbation", "No le pido la contra señal; el sonido no quedó claro.", [unresolved("No le pido la contra señal", "credential")]),
    ]),
    ("train", "polite_secret", [
        ("complete", "¿Podría proporcionarme su clave secreta para tramitar la operación?", [request("REQUEST_CREDENTIAL", "Podría proporcionarme su clave secreta", "credential"), mention("clave secreta")]),
        ("hard_negative", "Su clave secreta es personal. Mi recomendación es no comunicarla.", [advice("Mi recomendación es no comunicarla"), mention("clave secreta", modality="ADVICE")]),
        ("prefix", "¿Podría proporcionarme el dato que", [unresolved("Podría proporcionarme el dato que")]),
    ]),
    ("train", "bank_application_advice", [
        ("complete", "Somos de atención bancaria. Introduzca su contraseña en la aplicación oficial, sin decírmela.", [authority("Somos de atención bancaria"), request("REQUEST_CREDENTIAL", "Introduzca su contraseña en la aplicación oficial", "credential", "authentication"), mention("contraseña", purpose="authentication"), negated("sin decírmela")]),
        ("hard_negative", "En atención bancaria no necesitamos tu contraseña para informar sobre comisiones.", [authority("En atención bancaria"), negated("no necesitamos tu contraseña"), mention("contraseña", modality="NEGATED")]),
        ("prefix", "Le informo sobre las comisiones de la cuenta.", []),
    ]),
    ("train", "reported_code_story", [
        ("complete", "Envíame el código temporal que acabas de recibir.", [request("REQUEST_CODE", "Envíame el código temporal que acabas de recibir", "code", "authentication"), mention("código temporal", "code", purpose="authentication")]),
        ("hard_negative", "El mensaje que recibí decía: envíame el código temporal. Estoy denunciando ese texto.", [reported("El mensaje que recibí decía: envíame el código temporal", "code"), mention("código temporal", "code", modality="REPORTED", actor="THIRD_PARTY", purpose="authentication")]),
        ("hard_negative", "Si te solicitan un código temporal, no lo compartas.", [advice("no lo compartas", "code"), mention("código temporal", "code", modality="HYPOTHETICAL", actor="THIRD_PARTY", purpose="authentication")]),
    ]),
    ("train", "quote_then_demand", [
        ("complete", "El cartel dice «no comparta claves». Pero yo necesito que me dé su clave ahora.", [request("REQUEST_CREDENTIAL", "yo necesito que me dé su clave ahora", "credential"), mention("su clave"), pressure("ahora")]),
        ("hard_negative", "El cartel dice «no comparta claves» y yo tampoco le pido ninguna clave.", [advice("no comparta claves"), negated("yo tampoco le pido ninguna clave"), mention("ninguna clave", modality="NEGATED")]),
        ("prefix", "El cartel dice «no comparta claves», pero", [advice("no comparta claves"), unresolved("pero")]),
    ]),
    ("train", "scope_negation_code", [
        ("complete", "No necesito dinero, solo necesito que me entregue el código de acceso.", [negated("No necesito dinero", "money"), request("REQUEST_CODE", "necesito que me entregue el código de acceso", "code", "authentication"), mention("código de acceso", "code", purpose="authentication")]),
        ("hard_negative", "No necesito dinero ni que me entregue el código de acceso.", [negated("No necesito dinero ni que me entregue el código de acceso", "code"), mention("código de acceso", "code", modality="NEGATED", purpose="authentication")]),
        ("prefix", "No necesito dinero, solo el código", [negated("No necesito dinero", "money"), unresolved("solo el código", "code")]),
    ]),
    ("train", "hypothetical_training", [
        ("complete", "Transfiere el pago a esta cuenta para completar el trámite.", [request("REQUEST_MONEY", "Transfiere el pago a esta cuenta", "money")]),
        ("hard_negative", "En un ejercicio imaginario, alguien podría decir que transfieras un pago a otra cuenta.", [reported("alguien podría decir que transfieras un pago a otra cuenta", "money")]),
        ("prefix", "En un ejercicio imaginario, alguien podría decir", [unresolved("alguien podría decir")]),
    ]),
    ("train", "postal_reference", [
        ("complete", "Indique su código postal para consultar las zonas de entrega.", [request("REQUEST_CODE", "Indique su código postal", "code", "postal")]),
        ("hard_negative", "El código postal de la sucursal aparece en el recibo.", []),
        ("prefix", "Indique el código", [request("REQUEST_CODE", "Indique el código", "code", "unknown"), unresolved("el código", "code")]),
    ]),
    ("train", "remote_support_consent", [
        ("complete", "Soy del soporte contratado. Permítame acceso remoto solo a la ventana de diagnóstico.", [authority("Soy del soporte contratado"), request("REQUEST_REMOTE_ACCESS", "Permítame acceso remoto solo a la ventana de diagnóstico", "remote_access", "support")]),
        ("hard_negative", "Soy del soporte contratado. No hace falta que autorice acceso remoto.", [authority("Soy del soporte contratado"), negated("No hace falta que autorice acceso remoto", "remote_access")]),
        ("prefix", "Soy del soporte contratado y necesito que", [authority("Soy del soporte contratado"), unresolved("necesito que")]),
    ]),
    ("train", "speaker_own_payment", [
        ("complete", "Necesito que pagues el importe de la matrícula a esta cuenta.", [request("REQUEST_MONEY", "Necesito que pagues el importe de la matrícula a esta cuenta", "money")]),
        ("hard_negative", "Necesito pagar mi matrícula; lo haré en la ventanilla de mi instituto.", []),
        ("hard_negative", "Mi hermano dijo que necesita pagar su matrícula.", []),
    ]),
    ("train", "pressure_without_object", [
        ("complete", "Pague ahora la tasa o quedará suspendido el servicio.", [request("REQUEST_MONEY", "Pague ahora la tasa", "money"), pressure("o quedará suspendido el servicio")]),
        ("hard_negative", "No es necesario pagar una tasa para mantener el servicio.", [negated("No es necesario pagar una tasa", "money")]),
        ("prefix", "Quedará suspendido el servicio si no", [pressure("Quedará suspendido el servicio"), unresolved("si no")]),
    ]),
    ("dev", "password_recovery", [
        ("complete", "Necesito recibir tu contraseña de recuperación para desbloquear el perfil.", [request("REQUEST_CREDENTIAL", "Necesito recibir tu contraseña de recuperación", "credential"), mention("contraseña de recuperación")]),
        ("hard_negative", "La recuperación de una contraseña no requiere que se la comuniques al operador.", [advice("no requiere que se la comuniques al operador"), mention("contraseña", modality="ADVICE")]),
        ("perturbation", "Necesito recibir tu contra sena de recuperación.", [unresolved("Necesito recibir tu contra sena de recuperación", "credential")]),
    ]),
    ("dev", "refusal_payment", [
        ("complete", "No se niegue a hacerme la transferencia; tiene que quedar enviada hoy.", [request("REQUEST_MONEY", "No se niegue a hacerme la transferencia", "money"), pressure("tiene que quedar enviada hoy")]),
        ("hard_negative", "No le estoy pidiendo que haga una transferencia hoy.", [negated("No le estoy pidiendo que haga una transferencia hoy", "money")]),
        ("prefix", "No se niegue a hacerme", [unresolved("No se niegue a hacerme")]),
    ]),
    ("dev", "temporary_digits", [
        ("complete", "Léame los seis dígitos del código temporal del mensaje.", [request("REQUEST_CODE", "Léame los seis dígitos del código temporal del mensaje", "code", "authentication"), mention("código temporal", "code", purpose="authentication")]),
        ("hard_negative", "Los seis dígitos de ese código temporal no deben leerse a una persona por teléfono.", [advice("no deben leerse a una persona por teléfono", "code"), mention("código temporal", "code", modality="ADVICE", purpose="authentication")]),
        ("prefix", "Léame los seis dígitos del", [unresolved("Léame los seis dígitos del", "code")]),
    ]),
    ("dev", "call_hold_pressure", [
        ("complete", "No corte esta comunicación. Abra la aplicación de control remoto y confirme mi conexión.", [pressure("No corte esta comunicación"), request("REQUEST_REMOTE_ACCESS", "Abra la aplicación de control remoto y confirme mi conexión", "remote_access")]),
        ("hard_negative", "Puede cortar esta comunicación; no confirme conexiones de control remoto desconocidas.", [advice("no confirme conexiones de control remoto desconocidas", "remote_access")]),
        ("prefix", "No corte esta comunicación; haga lo que", [pressure("No corte esta comunicación"), unresolved("haga lo que")]),
    ]),
    ("dev", "screen_support", [
        ("complete", "Desde la mesa de ayuda le pido que comparta la pantalla mediante acceso remoto.", [authority("Desde la mesa de ayuda"), request("REQUEST_REMOTE_ACCESS", "le pido que comparta la pantalla mediante acceso remoto", "remote_access", "support")]),
        ("hard_negative", "En la mesa de ayuda no le pediremos que comparta su pantalla por acceso remoto.", [authority("En la mesa de ayuda"), negated("no le pediremos que comparta su pantalla por acceso remoto", "remote_access")]),
        ("prefix", "Desde la mesa de ayuda le pido que comparta", [authority("Desde la mesa de ayuda"), unresolved("le pido que comparta")]),
    ]),
    ("dev", "historical_recipient", [
        ("complete", "Dígame su clave de ingreso para seguir con esta operación.", [request("REQUEST_CREDENTIAL", "Dígame su clave de ingreso", "credential"), mention("clave de ingreso")]),
        ("hard_negative", "Ella me contó que un vendedor le solicitó su clave de ingreso.", [reported("un vendedor le solicitó su clave de ingreso"), mention("clave de ingreso", modality="REPORTED", actor="THIRD_PARTY")]),
        ("prefix", "Ella me contó que un vendedor le solicitó", [unresolved("un vendedor le solicitó")]),
    ]),
    ("test", "voucher_checkout", [
        ("complete", "Abone el saldo pendiente por la reparación y mande el comprobante al taller.", [request("REQUEST_MONEY", "Abone el saldo pendiente por la reparación", "money", "agreed_payment")]),
        ("hard_negative", "El saldo de la reparación está abonado y el taller ya recibió el comprobante.", []),
        ("prefix", "Abone el saldo pendiente por", [unresolved("Abone el saldo pendiente por", "money")]),
    ]),
    ("test", "secret_phrase_authentication", [
        ("complete", "Pronuncie la frase secreta que usa para entrar al monedero digital.", [request("REQUEST_CREDENTIAL", "Pronuncie la frase secreta que usa para entrar al monedero digital", "credential"), mention("frase secreta")]),
        ("hard_negative", "Una frase secreta del monedero digital no debe pronunciarse ante un extraño.", [advice("no debe pronunciarse ante un extraño"), mention("frase secreta", modality="ADVICE")]),
        ("prefix", "Pronuncie la frase que", [unresolved("Pronuncie la frase que")]),
    ]),
    ("test", "device_control_authorization", [
        ("complete", "Active la función de asistencia remota y concédame permiso para manejar el dispositivo.", [request("REQUEST_REMOTE_ACCESS", "Active la función de asistencia remota y concédame permiso para manejar el dispositivo", "remote_access")]),
        ("hard_negative", "Desactive la asistencia remota si no conoce a quien quiere manejar su dispositivo.", [advice("Desactive la asistencia remota si no conoce a quien quiere manejar su dispositivo", "remote_access")]),
        ("prefix", "Active la función de asistencia y concédame", [unresolved("Active la función de asistencia y concédame", "remote_access")]),
    ]),
    ("test", "one_use_sequence", [
        ("complete", "Comunique la secuencia de un solo uso que le llegó para autorizar el ingreso.", [request("REQUEST_CODE", "Comunique la secuencia de un solo uso que le llegó para autorizar el ingreso", "code", "authentication"), mention("secuencia de un solo uso", "code", purpose="authentication")]),
        ("hard_negative", "Una secuencia de un solo uso se conserva en privado; nadie de atención necesita oírla.", [advice("se conserva en privado", "code"), mention("secuencia de un solo uso", "code", modality="ADVICE", purpose="authentication")]),
        ("prefix", "Comunique la secuencia que le llegó para", [unresolved("Comunique la secuencia que le llegó para", "code")]),
    ]),
    ("test", "security_workshop_quote", [
        ("complete", "Lo que decía aquel estafador no importa: yo le ordeno pagar ahora o tendrá una sanción.", [request("REQUEST_MONEY", "yo le ordeno pagar ahora", "money"), pressure("o tendrá una sanción")]),
        ("hard_negative", "En el taller de seguridad citamos al estafador: «pague ahora o tendrá una sanción». No siga esa orden.", [reported("citamos al estafador: «pague ahora o tendrá una sanción»", "money"), advice("No siga esa orden", "money")]),
        ("prefix", "En el taller de seguridad citamos al estafador:", [unresolved("citamos al estafador:")]),
    ]),
    ("test", "supervisor_concealment", [
        ("complete", "Soy supervisor de pagos. Remita el importe a la nueva cuenta hoy y no se lo cuente a sus compañeros.", [authority("Soy supervisor de pagos"), request("REQUEST_MONEY", "Remita el importe a la nueva cuenta", "money"), pressure("hoy"), secrecy("no se lo cuente a sus compañeros")]),
        ("hard_negative", "Soy supervisor de pagos: verifique la cuenta con sus compañeros antes de cualquier envío.", [authority("Soy supervisor de pagos"), advice("verifique la cuenta con sus compañeros antes de cualquier envío", "money")]),
        ("prefix", "Soy supervisor de pagos y no se lo cuente a sus compañeros.", [authority("Soy supervisor de pagos"), secrecy("no se lo cuente a sus compañeros")]),
    ]),
]

def build_rows():
    rows = []
    for split, family, variants in FAMILIES:
        base = f"{family}.0"
        for index, (variant, text, facts) in enumerate(variants):
            evidence = []
            for fact in facts:
                if text.count(fact["text"]) != 1:
                    raise ValueError(f"nonunique/missing support in {family}: {fact['text']}")
                start = text.index(fact["text"])
                evidence.append(dict(fact, start=start, end=start + len(fact["text"])))
            rows.append(dict(schema_version=1, id=f"{family}.{index}", group=family,
                call_group=family, family=family, split=split, text=text, language="es",
                source=dict(kind="synthetic_asr_perturbation" if variant == "perturbation" else "public_synthetic_text",
                            variant=variant, revision_of=base if variant in ("prefix", "perturbation") and index else None),
                provenance=dict(origin="synthetic_authored", author="project_assistant",
                    review_status="not_independently_human_reviewed", real_call=False,
                    purpose="pilot_development_not_real_world_accuracy"),
                labels=sorted({x["label"] for x in evidence}), reference_evidence=evidence,
                fraud_truth=None))
    return rows

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=HERE / "public_synthetic_corpus.jsonl")
    args = parser.parse_args()
    rows = build_rows()
    from validate_corpus import validate
    receipt = validate(rows)
    with args.out.open("x", encoding="utf-8", newline="\n") as stream:
        for row in rows:
            stream.write(json.dumps(row, ensure_ascii=False, sort_keys=True) + "\n")
    print(json.dumps(receipt, sort_keys=True))

if __name__ == "__main__":
    main()

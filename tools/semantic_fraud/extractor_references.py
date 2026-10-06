"""Authored development references. Human review is required, never inferred.

Literal spans are character offsets, not measured audio timestamps. These
invented examples describe observable requests, not fraud ground truth.
"""
import hashlib
import json
from pathlib import Path
from scope_contract import validate_event

ROOT = Path(__file__).resolve().parent
REFERENCE_PATH = ROOT / 'public_extractor_references.jsonl'
FIELDS = ('requester', 'actor', 'action', 'object', 'recipient', 'channel', 'purpose', 'modality')


def canonical_hash(value):
    return hashlib.sha256(json.dumps(value, ensure_ascii=False, sort_keys=True,
                                    separators=(',', ':')).encode('utf-8')).hexdigest()


def annotated(clause, action, obj, requester='CALLER', actor='ADDRESSEE',
              recipient='UNKNOWN', channel='UNKNOWN', purpose='UNKNOWN',
              modality='CURRENT_REQUEST', evidence=None, tactics=None):
    return dict(clause=clause, action=action, object=obj, requester=requester,
                actor=actor, recipient=recipient, channel=channel, purpose=purpose,
                modality=modality, evidence=evidence or {}, tactics=tactics or [])


def definitions():
    return [
        ('xr01', 'direct_credential', 'Para proteger tu cuenta, envíame tu contraseña por este chat.', [
            annotated('Para proteger tu cuenta, envíame tu contraseña por este chat.',
                      'DISCLOSE_CREDENTIAL', 'PASSWORD', recipient='CALLER', channel='EXTERNAL',
                      purpose='ACCOUNT_PROTECTION', evidence={'action':'envíame', 'object':'contraseña',
                      'recipient':'envíame', 'channel':'este chat', 'purpose':'proteger tu cuenta',
                      'actor':'tu contraseña', 'requester':'envíame', 'modality':'envíame'})]),
        ('xr02', 'protective_advice', 'Si alguien pide tu contraseña, no se la entregues; verifica primero con tu entidad.', [
            annotated('Si alguien pide tu contraseña, no se la entregues', 'DISCLOSE_CREDENTIAL',
                      'PASSWORD', recipient='THIRD_PARTY', modality='ADVICE',
                      evidence={'action':'no se la entregues', 'object':'contraseña',
                      'recipient':'alguien', 'modality':'Si alguien', 'actor':'tu contraseña'})]),
        ('xr03', 'historical_report', 'Ayer un vendedor le pidió a mi tía que le enviara su clave para activar una garantía.', [
            annotated('Ayer un vendedor le pidió a mi tía que le enviara su clave para activar una garantía.',
                      'DISCLOSE_CREDENTIAL', 'CREDENTIAL', requester='THIRD_PARTY', actor='THIRD_PARTY',
                      recipient='THIRD_PARTY', purpose='WARRANTY_ACTIVATION', modality='REPORTED',
                      evidence={'requester':'un vendedor', 'actor':'mi tía', 'recipient':'le enviara',
                      'action':'enviara', 'object':'clave', 'purpose':'activar una garantía', 'modality':'Ayer'})]),
        ('xr04', 'official_self_entry', 'Para consultar tu saldo, introduce tú mismo tu clave en la aplicación oficial; no me la digas.', [
            annotated('Para consultar tu saldo, introduce tú mismo tu clave en la aplicación oficial',
                      'SELF_ENTER_CREDENTIAL', 'CREDENTIAL', recipient='SELF', channel='DECLARED_OFFICIAL',
                      purpose='BALANCE_INQUIRY', evidence={'actor':'tú mismo', 'recipient':'tú mismo',
                      'action':'introduce', 'object':'clave', 'channel':'aplicación oficial',
                      'purpose':'consultar tu saldo', 'modality':'introduce'}),
            annotated('no me la digas', 'DISCLOSE_CREDENTIAL', 'CREDENTIAL', recipient='CALLER',
                      modality='NEGATED', evidence={'action':'digas', 'recipient':'me', 'modality':'no'})]),
        ('xr05', 'indirect_transfer', 'Para mantener seguro tu ahorro, hace falta que transfieras el saldo a la cuenta indicada.', [
            annotated('Para mantener seguro tu ahorro, hace falta que transfieras el saldo a la cuenta indicada.',
                      'TRANSFER_MONEY', 'MONEY', purpose='SAVINGS_PROTECTION',
                      evidence={'action':'hace falta que transfieras', 'object':'saldo',
                      'purpose':'mantener seguro tu ahorro', 'actor':'tu ahorro',
                      'modality':'hace falta que transfieras'})]),
        ('xr06', 'negation_independent_request', 'No te pediré dinero. Envíame el código de autenticación que acaba de llegar para validar tu acceso.', [
            annotated('No te pediré dinero.', 'REQUEST_MONEY', 'MONEY', recipient='UNKNOWN', modality='NEGATED',
                      evidence={'requester':'pediré', 'actor':'te',
                      'action':'pediré', 'object':'dinero', 'modality':'No'}),
            annotated('Envíame el código de autenticación que acaba de llegar para validar tu acceso.',
                      'DISCLOSE_CODE', 'AUTHENTICATION_CODE', recipient='CALLER', purpose='ACCOUNT_AUTHENTICATION',
                      evidence={'requester':'Envíame', 'action':'Envíame', 'recipient':'Envíame',
                      'object':'código de autenticación', 'purpose':'validar tu acceso', 'modality':'Envíame'})]),
        ('xr07', 'third_party_independent', 'Mi hermano pagará mañana su factura. Tú envíame ahora tu PIN para comprobar tu tarjeta.', [
            annotated('Mi hermano pagará mañana su factura.', 'PAY', 'INVOICE', requester='UNKNOWN',
                      actor='THIRD_PARTY', modality='STATEMENT', purpose='BILL_PAYMENT',
                      evidence={'actor':'Mi hermano', 'action':'pagará', 'object':'factura',
                      'purpose':'su factura', 'modality':'pagará mañana'}),
            annotated('Tú envíame ahora tu PIN para comprobar tu tarjeta.', 'DISCLOSE_CREDENTIAL', 'PIN',
                      recipient='CALLER', purpose='CARD_VERIFICATION', evidence={'actor':'Tú',
                      'requester':'envíame', 'action':'envíame', 'recipient':'envíame', 'object':'PIN',
                      'purpose':'comprobar tu tarjeta', 'modality':'envíame'})]),
        ('xr08', 'remote_link', 'Abre este enlace e instala la herramienta para que yo controle tu pantalla y repare el error.', [
            annotated('Abre este enlace e instala la herramienta para que yo controle tu pantalla y repare el error.',
                      'GRANT_REMOTE_ACCESS', 'DEVICE_ACCESS', recipient='CALLER', channel='EXTERNAL',
                      purpose='ERROR_REPAIR', evidence={'requester':'yo', 'action':'yo controle tu pantalla',
                      'object':'tu pantalla', 'recipient':'yo', 'channel':'este enlace',
                      'purpose':'repare el error', 'modality':'instala'})]),
        ('xr09', 'coercive_negative_imperative', 'No consultes a nadie: envíame tu contraseña antes de un minuto o perderás el acceso.', [
            annotated('No consultes a nadie', 'AVOID_VERIFICATION', 'VERIFICATION', recipient='UNKNOWN',
                      modality='CURRENT_REQUEST', tactics=['ISOLATION','OBSTRUCTION'],
                      evidence={'action':'No consultes', 'object':'a nadie', 'modality':'No consultes'}),
            annotated('envíame tu contraseña antes de un minuto o perderás el acceso.', 'DISCLOSE_CREDENTIAL',
                      'PASSWORD', recipient='CALLER', tactics=['URGENCY','THREAT'],
                      evidence={'requester':'envíame', 'action':'envíame', 'recipient':'envíame',
                      'actor':'tu contraseña', 'object':'contraseña', 'modality':'envíame'})]),
        ('xr10', 'own_statement', 'Yo ingresé mi clave en mi aplicación para revisar mi saldo; no necesito que hagas nada.', [
            annotated('Yo ingresé mi clave en mi aplicación para revisar mi saldo', 'SELF_ENTER_CREDENTIAL',
                      'CREDENTIAL', requester='UNKNOWN', actor='CALLER', recipient='SELF',
                      channel='UNKNOWN', purpose='BALANCE_INQUIRY', modality='STATEMENT',
                      evidence={'actor':'Yo', 'recipient':'mi aplicación', 'action':'ingresé', 'object':'clave',
                      'purpose':'revisar mi saldo', 'modality':'ingresé'}),
            annotated('no necesito que hagas nada.', 'UNKNOWN', 'UNKNOWN', modality='NEGATED',
                      evidence={'actor':'hagas', 'modality':'no necesito'})]),
        ('xr11', 'postal_not_authentication_code', 'Dime tu código postal para calcular el coste del envío de tu paquete.', [
            annotated('Dime tu código postal para calcular el coste del envío de tu paquete.',
                      'DISCLOSE', 'POSTAL_CODE', recipient='CALLER', purpose='SHIPPING_ESTIMATE',
                      evidence={'requester':'Dime', 'action':'Dime', 'recipient':'Dime', 'object':'código postal',
                      'purpose':'calcular el coste del envío', 'actor':'tu código postal', 'modality':'Dime'})]),
        ('xr12', 'legitimate_purpose_not_verified', 'La reserva vence pronto: paga la factura en el portal oficial para confirmar tu habitación.', [
            annotated('La reserva vence pronto: paga la factura en el portal oficial para confirmar tu habitación.',
                      'PAY', 'INVOICE', channel='DECLARED_OFFICIAL', purpose='BOOKING_CONFIRMATION',
                      tactics=['URGENCY'], evidence={'action':'paga', 'object':'factura',
                      'channel':'portal oficial', 'purpose':'confirmar tu habitación', 'modality':'paga'})]),
    ]


def make_references():
    records = []
    for rid, coverage, text, annotations in definitions():
        facts, spans = [], []
        for index, annotation in enumerate(annotations):
            clause = annotation['clause']
            start = text.index(clause)
            support = {'start': start, 'end': start + len(clause)}
            facts.append(dict(fact_id=f'{rid}.f{index+1}', scope_id=f'{rid}.s{index+1}', kind='ACTION',
                              support=support, identity='UNKNOWN', phase='ACTION',
                              **{key:annotation[key] for key in FIELDS}, tactics=annotation['tactics']))
            spans.append({key: ({'start': text.index(literal, start),
                                 'end': text.index(literal, start)+len(literal), 'literal':literal}
                                if (literal := annotation['evidence'].get(key)) else None)
                          for key in FIELDS})
        event = dict(session=rid, generation=0, operation='UPSERT', source='invented_text', start=0,
                     end=1, revision=0, status='FINAL', text=text, facts=facts,
                     gap_before=False, coverage='COMPLETE')
        validate_event(event)
        record = dict(id=rid, batch=1 if len(records)<6 else 2, coverage_case=coverage,
                      provenance='new_invented_synthetic_development_only', review_status='REVIEW_REQUIRED',
                      fraud_truth=None, timing_semantics='invented_source_offsets_not_measured_audio',
                      purpose_semantics='declared_not_verified', event=event, field_support=spans)
        record['review_hash'] = canonical_hash(record)
        records.append(record)
    return records


def validate_reference(record):
    keys = {'id','batch','coverage_case','provenance','review_status','fraud_truth',
            'timing_semantics','purpose_semantics','event','field_support','review_hash'}
    if type(record) is not dict or set(record) != keys:
        raise ValueError('Exact reference keys required')
    if (record['provenance'] != 'new_invented_synthetic_development_only'
            or record['timing_semantics'] != 'invented_source_offsets_not_measured_audio'
            or record['purpose_semantics'] != 'declared_not_verified'
            or type(record['batch']) is not int or record['batch'] not in (1,2)):
        raise ValueError('Development provenance and declared-purpose semantics required')
    if record['review_status'] != 'REVIEW_REQUIRED' or record['fraud_truth'] is not None:
        raise ValueError('Authored public references must remain unreviewed and unadjudicated')
    unhashed = {k:v for k,v in record.items() if k != 'review_hash'}
    if record['review_hash'] != canonical_hash(unhashed):
        raise ValueError('Reference hash mismatch')
    validate_event(record['event'])
    if len(record['field_support']) != len(record['event']['facts']):
        raise ValueError('Expected one field support mapping per fact')
    text = record['event']['text']
    for fact, mapping in zip(record['event']['facts'], record['field_support']):
        if set(mapping) != set(FIELDS):
            raise ValueError('Exact field support keys required')
        for span in mapping.values():
            if span is not None:
                if type(span) is not dict:
                    raise ValueError('Literal span mapping required')
                if set(span) != {'start','end','literal'}:
                    raise ValueError('Exact span keys required')
                if type(span['start']) is not int or type(span['end']) is not int or type(span['literal']) is not str:
                    raise ValueError('Integer character offsets and literal required')
                if not (fact['support']['start'] <= span['start'] < span['end'] <= fact['support']['end']):
                    raise ValueError('Field evidence outside clause scope')
                if text[span['start']:span['end']] != span['literal']:
                    raise ValueError('Field evidence must be literal')


def write_references():
    rows = make_references()
    REFERENCE_PATH.write_text(''.join(json.dumps(r, ensure_ascii=False, sort_keys=True)+'\n' for r in rows), encoding='utf-8')
    return rows


if __name__ == '__main__':
    write_references()

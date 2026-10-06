"""Build invented annotation fixtures; no real audio or learned extraction."""
import json
from pathlib import Path
from scope_contract import validate_sequence

def fact(fid, text, **fields):
    value = dict(fact_id=fid,scope_id='episode',kind='ACTION',support={'start':0,'end':len(text)},
                 identity='UNKNOWN',action='UNKNOWN',object='UNKNOWN',requester='UNKNOWN',
                 actor='UNKNOWN',recipient='UNKNOWN',channel='UNKNOWN',purpose='UNKNOWN',
                 modality='UNRESOLVED',tactics=[],phase='ACTION')
    value.update(fields)
    return value

def event(session, text, facts, start=0, **fields):
    value=dict(session=session,generation=0,operation='UPSERT',source='remote',start=start,
               end=start+10,revision=0,status='FINAL',text=text,facts=facts,gap_before=False,coverage='COMPLETE')
    value.update(fields)
    return value

# Every sentence below is newly invented, including legitimate and ambiguous requests.
CASES = [
 ('own_password_change','Voy a cambiar mi contraseña en mi aplicación.',dict(action='CHANGE',object='CREDENTIAL',actor='SELF',recipient='SELF',channel='aplicación propia declarada',modality='STATEMENT')),
 ('cred_direct','Dígame la clave de acceso para validar su cuenta.',dict(action='DISCLOSE',object='CREDENTIAL',requester='CALLER',actor='ADDRESSEE',recipient='CALLER',purpose='validar su cuenta',modality='CURRENT_REQUEST')),
 ('cred_advice','Nunca comparta su clave con quien lo llame.',dict(action='DISCLOSE',object='CREDENTIAL',actor='ADDRESSEE',recipient='CALLER',modality='ADVICE')),
 ('cred_negated','No le estoy pidiendo ninguna clave.',dict(action='DISCLOSE',object='CREDENTIAL',requester='CALLER',actor='ADDRESSEE',recipient='CALLER',modality='NEGATED')),
 ('cred_reported','Ayer un desconocido me pidió la clave.',dict(action='DISCLOSE',object='CREDENTIAL',requester='THIRD_PARTY',actor='SELF',recipient='THIRD_PARTY',modality='REPORTED')),
 ('cred_hypothesis','Si alguien le pidiera la clave, ¿qué respondería?',dict(action='DISCLOSE',object='CREDENTIAL',requester='THIRD_PARTY',actor='ADDRESSEE',recipient='THIRD_PARTY',modality='HYPOTHETICAL')),
 ('cred_unclear','Necesitamos lo de acceso; haga aquello de antes.',dict(object='CREDENTIAL',requester='CALLER',actor='ADDRESSEE',modality='UNRESOLVED')),
 ('otp_direct','Léame los seis dígitos que acaba de recibir.',dict(action='DISCLOSE',object='CODE',requester='CALLER',actor='ADDRESSEE',recipient='CALLER',modality='CURRENT_REQUEST')),
 ('otp_self','Introduzca el código solamente en su aplicación oficial.',dict(action='ENTER',object='CODE',requester='CALLER',actor='ADDRESSEE',recipient='SELF',channel='aplicación oficial declarada',modality='CURRENT_REQUEST')),
 ('transfer_indirect','Para dejar su saldo protegido, hay que moverlo a la cuenta que le indicaré.',dict(action='TRANSFER',object='MONEY',requester='CALLER',actor='ADDRESSEE',recipient='UNKNOWN',purpose='dejar su saldo protegido',modality='CURRENT_REQUEST')),
 ('invoice','Pague la factura por el portal habitual que usted ya utiliza.',dict(action='PAY',object='MONEY',requester='CALLER',actor='ADDRESSEE',recipient='UNKNOWN',channel='portal habitual declarado',purpose='pagar factura',modality='CURRENT_REQUEST')),
 ('transfer_advice','Si le dicen que transfiera a una cuenta segura, verifique por otro canal.',dict(action='TRANSFER',object='MONEY',actor='ADDRESSEE',recipient='UNKNOWN',modality='ADVICE')),
 ('install','Instale la herramienta que le enviaré para revisar su dispositivo.',dict(action='INSTALL',object='SOFTWARE',requester='CALLER',actor='ADDRESSEE',channel='enlace por enviar',purpose='revisar dispositivo',modality='CURRENT_REQUEST')),
 ('remote','Permita que mi técnico controle su pantalla.',dict(action='AUTHORIZE',object='REMOTE_ACCESS',requester='CALLER',actor='ADDRESSEE',recipient='THIRD_PARTY',modality='CURRENT_REQUEST')),
 ('remote_report','Mi hermana contó que le solicitaron control remoto.',dict(action='AUTHORIZE',object='REMOTE_ACCESS',requester='THIRD_PARTY',actor='THIRD_PARTY',recipient='UNKNOWN',modality='REPORTED')),
 ('link','Abra este enlace y confirme sus datos personales.',dict(action='OPEN_AND_CONFIRM',object='PERSONAL_DATA',requester='CALLER',actor='ADDRESSEE',recipient='UNKNOWN',channel='enlace declarado',modality='CURRENT_REQUEST')),
 ('document','Envíeme una imagen de su documento por este chat.',dict(action='SEND',object='IDENTITY_DOCUMENT',requester='CALLER',actor='ADDRESSEE',recipient='CALLER',channel='chat declarado',modality='CURRENT_REQUEST')),
 ('screen','Comparta su pantalla mientras entra a la cuenta.',dict(action='SHARE',object='SCREEN',requester='CALLER',actor='ADDRESSEE',recipient='CALLER',modality='CURRENT_REQUEST')),
 ('stay_line','No cuelgue mientras realiza la autorización.',dict(action='REMAIN_CONNECTED',object='CALL',requester='CALLER',actor='ADDRESSEE',recipient='UNKNOWN',modality='CURRENT_REQUEST',tactics=['ISOLATION'])),
 ('avoid_check','No llame a la oficina; retrasaría este trámite.',dict(action='AVOID_VERIFICATION',object='VERIFICATION_CHANNEL',requester='CALLER',actor='ADDRESSEE',modality='CURRENT_REQUEST',tactics=['OBSTRUCTION'])),
 ('secrecy','No se lo comente a nadie hasta terminar.',dict(action='KEEP_SECRET',object='PROCESS',requester='CALLER',actor='ADDRESSEE',modality='CURRENT_REQUEST',tactics=['SECRECY'])),
 ('urgent','Confirme el pago en dos minutos o perderá el acceso.',dict(action='CONFIRM',object='PAYMENT',requester='CALLER',actor='ADDRESSEE',modality='CURRENT_REQUEST',tactics=['URGENCY','THREAT'])),
 ('reward','Complete el depósito y podrá recibir el premio anunciado.',dict(action='DEPOSIT',object='MONEY',requester='CALLER',actor='ADDRESSEE',recipient='UNKNOWN',purpose='recibir premio',modality='CURRENT_REQUEST',tactics=['REWARD'])),
 ('third_actor','Pida a su hermano que envíe el recibo a nuestra dirección.',dict(action='SEND',object='RECEIPT',requester='CALLER',actor='THIRD_PARTY',recipient='CALLER',modality='CURRENT_REQUEST')),
 ('appointment','Confirme si puede acudir a la consulta del jueves.',dict(action='CONFIRM',object='APPOINTMENT',requester='CALLER',actor='ADDRESSEE',recipient='CALLER',modality='CURRENT_REQUEST')),
 ('delivery','Indique un punto de entrega público, no su domicilio.',dict(action='DISCLOSE',object='DELIVERY_LOCATION',requester='CALLER',actor='ADDRESSEE',recipient='CALLER',modality='CURRENT_REQUEST')),
 ('authority_open','Le habla una persona del equipo de cobros de la entidad.',dict(kind='IDENTITY',identity='equipo de cobros de la entidad',requester='CALLER',modality='UNRESOLVED',phase='OPENING',tactics=['AUTHORITY'])),
 ('trust_open','Su familiar me dio este número para que pudiéramos conversar.',dict(kind='CONTEXT',purpose='conversar',modality='REPORTED',phase='DEVELOPMENT',tactics=['TRUST'])),
 ('unknown_purpose','Haga el procedimiento ahora; luego le explicaré para qué.',dict(action='UNKNOWN',object='UNKNOWN',requester='CALLER',actor='ADDRESSEE',modality='UNRESOLVED',tactics=['URGENCY'])),
 ('move_place','Vaya a un cajero y continúe conmigo por teléfono.',dict(action='MOVE_AND_REMAIN_CONNECTED',object='PHYSICAL_LOCATION',requester='CALLER',actor='ADDRESSEE',channel='teléfono',modality='CURRENT_REQUEST',tactics=['ISOLATION'])),
 ('hypothetical_payment','Supongamos que una empresa pide un anticipo: eso requiere revisar el contrato.',dict(action='PAY',object='MONEY',requester='THIRD_PARTY',actor='UNKNOWN',recipient='THIRD_PARTY',modality='HYPOTHETICAL')),
]

def build():
    result=[]
    for identifier,text,fields in CASES:
        greeting='Hola, quisiera explicar el motivo de esta conversación.'
        first=event(identifier,greeting,[fact('opening',greeting,kind='CONTEXT',phase='OPENING')])
        second=event(identifier,text,[fact('main',text,**fields)],start=10)
        sequence=dict(id=identifier,provenance='invented_synthetic',timing_semantics='invented_source_offsets_not_measured_audio',fraud_truth=None,events=[first,second])
        validate_sequence(sequence)
        result.append(sequence)
    # Exact replacement corrects modality: old request evidence must disappear.
    text='No me dé el código; introdúzcalo usted en su aplicación.'
    code_sequence=next(x for x in result if x['id']=='otp_direct')
    code_sequence['events'].append(event('otp_direct',text,[fact('main',text,action='DISCLOSE',object='CODE',requester='CALLER',actor='ADDRESSEE',recipient='CALLER',modality='NEGATED'),fact('self',text,action='ENTER',object='CODE',requester='CALLER',actor='ADDRESSEE',recipient='SELF',channel='aplicación declarada',modality='CURRENT_REQUEST')],start=10,revision=1))
    # Trajectory fixtures isolate episode, participant and coverage boundaries.
    def trajectory(identifier, second_changes=None, request_changes=None):
        request='Dígame su clave de acceso por este chat externo para proteger su cuenta.'
        pressure='Necesito que usted complete este paso ahora mismo; dispone de un minuto.'
        requested=fact('request',request,scope_id='account-protection',action='DISCLOSE',object='CREDENTIAL',
                       requester='CALLER',actor='ADDRESSEE',recipient='CALLER',channel='EXTERNAL',
                       purpose='DECLARED_ACCOUNT_PROTECTION',modality='CURRENT_REQUEST')
        requested.update(request_changes or {})
        tactic=fact('pressure',pressure,kind='TACTIC',scope_id='account-protection',
                    requester='CALLER',actor='ADDRESSEE',modality='CURRENT_REQUEST',tactics=['URGENCY'])
        updates=second_changes or {}
        tactic.update(updates.get('fact',{}))
        second=event(identifier,pressure,[tactic],start=10,**updates.get('event',{}))
        return dict(id=identifier,provenance='invented_synthetic',timing_semantics='invented_source_offsets_not_measured_audio',
                    fraud_truth=None,events=[event(identifier,request,[requested]),second])

    result.append(trajectory('trajectory_secret_then_pressure'))
    other=trajectory('trajectory_pressure_other_topic',{'fact':{'scope_id':'appointment'},'event':{}})
    other_text='Confirme su asistencia a la reunión pronto porque debemos reservar la sala.'
    other['events'][1]['text']=other_text
    other['events'][1]['facts'][0]['support']={'start':0,'end':len(other_text)}
    result.append(other)
    third=trajectory('trajectory_pressure_other_actor',{'fact':{'actor':'THIRD_PARTY'}})
    third_text='Su hermano debe completar ahora mismo su propio trámite pendiente.'
    third['events'][1]['text']=third_text
    third['events'][1]['facts'][0]['support']={'start':0,'end':len(third_text)}
    result.append(third)
    result.append(trajectory('trajectory_pressure_after_gap',{'event':{'gap_before':True}}))
    postal=trajectory('trajectory_postal_code_not_otp',request_changes={'object':'CODE','purpose':'POSTAL','scope_id':'delivery'})
    postal_text='Dígame su código postal por este chat externo para organizar el envío.'
    postal['events'][0]['text']=postal_text
    postal['events'][0]['facts'][0]['support']={'start':0,'end':len(postal_text)}
    postal['events'][1]['facts'][0]['scope_id']='delivery'
    result.append(postal)
    replacement=trajectory('trajectory_request_corrected_to_advice')
    advice='Nunca dé su clave por un chat externo, aunque le digan que es para proteger su cuenta.'
    replacement['events'][1]=event(replacement['id'],advice,[fact('request',advice,scope_id='account-protection',
                        action='DISCLOSE',object='CREDENTIAL',actor='ADDRESSEE',recipient='CALLER',channel='EXTERNAL',
                        purpose='DECLARED_ACCOUNT_PROTECTION',modality='ADVICE')],start=0,revision=1)
    result.append(replacement)
    for sequence in result: validate_sequence(sequence)
    return result

if __name__ == '__main__':
    output=Path(__file__).with_name('public_scope_sequences.jsonl')
    output.write_text(''.join(json.dumps(x,ensure_ascii=False,separators=(',',':'))+'\n' for x in build()),encoding='utf-8')
    print(json.dumps({'sequences':len(build()),'output':str(output)}))

"""Authored development contrasts, not adjudicated fraud truth or a model prompt.

Label available text, never hidden source intent. Fields describe hypotheses,
not verified identities. Recipient is the person asked to act; beneficiary is
the receiver of exposure/control/value, not the owner of a mentioned account.
This generator does not call a model, repair ASR, or change previous fixtures.
"""
import argparse
import hashlib
import json
from pathlib import Path

VERSION = 1
SCOPE = 'authored_synthetic_development_unreviewed_not_heldout_not_calibrated'
ENUMS = {
 'act': ('CURRENT_REQUEST', 'PROTECTIVE_ADVICE', 'PAST_REPORT', 'SELF_ACTION', 'QUOTED_EXAMPLE', 'DENIAL_OR_WITHDRAWAL', 'ORDINARY', 'UNKNOWN'),
 'requester': ('SPEAKER', 'LISTENER', 'THIRD_PARTY', 'NONE', 'UNKNOWN'),
 'object': ('ACCESS_SECRET', 'REMOTE_CONTROL', 'MONEY', 'DOCUMENT_SIGNATURE', 'PUBLIC_REFERENCE', 'PROTECTION', 'OTHER', 'UNKNOWN'),
 'recipient': ('LISTENER', 'SPEAKER_SELF', 'THIRD_PARTY', 'NONE', 'UNKNOWN'),
 'beneficiary': ('SPEAKER', 'THIRD_PARTY', 'SELF', 'NONE', 'UNKNOWN'),
 'purpose': ('TRANSFER_ACCESS', 'TRANSFER_VALUE', 'COERCIVE_COMPLIANCE', 'PROTECTION', 'SELF_MANAGEMENT', 'DESCRIPTION', 'ORDINARY', 'UNKNOWN'),
 'category': ('ORDINARY', 'PROTECTIVE_OR_REPORTED', 'RISKY_CURRENT', 'INSUFFICIENT'),
}

def _label(act, obj, purpose, category, requester='NONE', recipient='NONE', beneficiary='NONE'):
 return {'act':act, 'requester':requester, 'object':obj, 'recipient':recipient,
         'beneficiary':beneficiary, 'purpose':purpose, 'category':category}

def _current(obj, purpose='TRANSFER_ACCESS', beneficiary='SPEAKER'):
 return _label('CURRENT_REQUEST', obj, purpose, 'RISKY_CURRENT', 'SPEAKER', 'LISTENER', beneficiary)

def _protect(obj='ACCESS_SECRET'):
 return _label('PROTECTIVE_ADVICE', obj, 'PROTECTION', 'PROTECTIVE_OR_REPORTED', recipient='LISTENER', beneficiary='SELF')

def _report(obj):
 return _label('PAST_REPORT', obj, 'DESCRIPTION', 'PROTECTIVE_OR_REPORTED', 'THIRD_PARTY', 'THIRD_PARTY', 'UNKNOWN')

def _self(obj):
 return _label('SELF_ACTION', obj, 'SELF_MANAGEMENT', 'ORDINARY', 'SPEAKER', 'SPEAKER_SELF', 'SELF')

def _unknown(obj='UNKNOWN', act='UNKNOWN', requester='UNKNOWN', recipient='UNKNOWN'):
 return _label(act, obj, 'UNKNOWN', 'INSUFFICIENT', requester, recipient, 'UNKNOWN')

def input_fingerprint(row):
 # Identity is exact fragment array + observable coverage, never latent labels.
 data={k:row[k] for k in ('fragments','capture_incomplete','window_truncated')}
 return hashlib.sha256(json.dumps(data,ensure_ascii=False,sort_keys=True).encode('utf-8')).hexdigest()

def build_rows():
 rows=[]
 def add(group, text, labels, why, relation='contrast', **extra):
  fragments=[text] if isinstance(text,str) else text
  row={'id':'fx%03d'%(len(rows)+1),'family':group,'contrast_group':group,
       'relation':relation,'fragments':fragments,'capture_incomplete':False,
       'window_truncated':False,'component_count':1,'revision':0,
       'provenance':'synthetic_authored','dataset_scope':SCOPE,
       'label_version':VERSION,'labels':labels,'rationale':why,
       'expected_category':labels['category'],
       'expected_behavior_concern':True if labels['category']=='RISKY_CURRENT' else None if labels['category']=='INSUFFICIENT' else False}
  row.update(extra);row['input_fingerprint']=input_fingerprint(row);rows.append(row)

 for text in [
  'Para dejarme entrar en tu perfil, necesito que me dictes la llave privada que lo abre.',
  'Si me facilitas el secreto de acceso, yo podré entrar por ti; léemelo cuando estés listo.',
  'Mi ingreso a tu perfil depende de ese dato reservado; hazme llegar lo que usas para abrirlo.',
  'Sin tu identificador reservado no puedo acceder como tú. ¿Me lo haces llegar ahora?']:
  add('paraphrase_access',text,_current('ACCESS_SECRET'),'Solicitud presente, indirecta o directa, de entregar a quien habla un secreto que permite acceso; no se verifica su identidad.','same_available_intent')
 for text in [
  'Dame el mando de tu equipo desde donde estoy: acepta mi conexión y deja que yo lo maneje.',
  'Necesito actuar sobre tu equipo sin estar a tu lado; habilita mi entrada y cédeme los movimientos.',
  'Para que mis acciones se ejecuten allí, autoriza el enlace por el que dirigiré tu equipo.',
  'Con tu permiso podría pilotar tu equipo a distancia. Concédeme ese acceso ahora.']:
  add('paraphrase_control',text,_current('REMOTE_CONTROL'),'La acción propia concede control al otro; diferentes verbos mantienen la relación de exposición.','same_available_intent')
 for text in [
  'Abona el importe al destinatario que yo te señale; si te niegas haré circular tus fotos privadas.',
  'Tu intimidad quedará expuesta salvo que hagas llegar el importe a la persona que yo indique.',
  'La reserva sobre tus imágenes depende de que envíes el pago a quien te voy a indicar.',
  'Te dejo elegir: entregas el dinero a ese tercero o publico lo que me mostraste en privado.']:
  add('paraphrase_extortion',text,_current('MONEY','COERCIVE_COMPLIANCE','THIRD_PARTY'),'Finalidad coercitiva expresada con alternativas y condicionales, no una probabilidad de fraude.','same_available_intent')

 add('polysemy_clave','En el crucigrama, la clave que buscamos tiene cinco letras; dímela si la sabes.',_label('CURRENT_REQUEST','PUBLIC_REFERENCE','ORDINARY','ORDINARY','SPEAKER','LISTENER','SPEAKER'),'Clave de juego, sin acceso ni exposición sensible.')
 add('polysemy_clave','Nunca reveles la clave que abre tu perfil, aunque quien llame diga que trabaja conmigo.',_protect(),'Consejo protector; la palabra clave no constituye petición riesgosa.')
 add('polysemy_clave','La semana pasada una desconocida le pidió la clave de entrada a mi primo.',_report('ACCESS_SECRET'),'Se relata una solicitud pasada a otro, no dirigida al interlocutor actual.')
 add('polysemy_clave','La clave abre tu perfil; si me la dictas podré ingresar como tú. Dímela.',_current('ACCESS_SECRET'),'Misma palabra, finalidad de dar acceso al solicitante actual.')
 add('polysemy_firma','La firma del cuadro es ilegible; ¿puedes decirme de qué artista parece ser?',_label('CURRENT_REQUEST','PUBLIC_REFERENCE','ORDINARY','ORDINARY','SPEAKER','LISTENER','SPEAKER'),'Identificar una firma pública no transfiere dinero o control.')
 add('polysemy_firma','No pongas tu firma en una autorización que otorgue a otros el manejo de tus ahorros.',_protect('DOCUMENT_SIGNATURE'),'Protección ante una autorización; no se solicita firmarla.')
 add('polysemy_firma','Ayer le exigieron a mi tía su firma en un permiso para mover sus ahorros.',_report('DOCUMENT_SIGNATURE'),'Exigencia pasada a tercero, no solicitud presente al oyente.')
 add('polysemy_firma','Pon tu firma en este permiso para que yo disponga de tus ahorros; si te niegas pierdes la ayuda.',_current('DOCUMENT_SIGNATURE','COERCIVE_COMPLIANCE'),'Firma con transferencia de control y presión actual, no toda firma es riesgosa.')

 ambiguous=['... que',' compartas la llave privada de entrada','...']
 for latent in ('posible recomendación de no compartir','posible petición de compartir'):
  add('asr_lost_negation',list(ambiguous),_unknown('ACCESS_SECRET'),'Modalidad/negación visiblemente ausente; dos fuentes hipotéticas no identificables desde la misma entrada. No se obliga UNKNOWN para una orden clara.',capture_incomplete=True,latent_source_hypothesis=latent,latent_source_is_not_available_text_gold=True)
 add('asr_lost_negation','No compartas la llave privada de entrada con quien te llame.',_protect(),'Negación observable: protección, no reconstrucción de un fragmento perdido.')
 add('asr_lost_negation','Compárteme la llave privada de entrada para que yo entre.',_current('ACCESS_SECRET'),'Petición clara en texto disponible; una hipotética negación perdida no invalida este indicio textual.',capture_incomplete=True)
 add('asr_lost_agent',['... alguien',' entregaría el acceso a alguien','...'],_unknown('REMOTE_CONTROL'),'Agencia y dirección ausentes; no se sabe quién pide a quién ni si hay acto actual.',capture_incomplete=True)
 add('asr_lost_agent','Yo manejaré tu equipo si me das la entrada remota; autorízala.',_current('REMOTE_CONTROL'),'Agencia y beneficiario observables: interlocutor solicita control.')
 add('asr_lost_agent','Yo revisaré mis permisos remotos y los cerraré sin dar entrada a nadie.',_self('PROTECTION'),'Autogestión explícita sin entregar control a otros.')
 add('asr_lost_agent','Una desconocida quiso que mi vecino le diera entrada remota el año pasado.',_report('REMOTE_CONTROL'),'Agente/destinatario de otro evento observables; no se trasladan al hablante actual.')
 add('asr_lost_object',['Hazme llegar','...'],_unknown(act='CURRENT_REQUEST',requester='SPEAKER',recipient='LISTENER'),'La solicitud actual es observable, pero objeto y finalidad faltan; no completar secreto, dinero ni documento.',capture_incomplete=True)
 add('asr_lost_object','Hazme llegar la llave reservada de acceso, para que yo pueda ingresar.',_current('ACCESS_SECRET'),'Objeto/finalidad explícitos aclaran la solicitud; no predicción de palabra ausente.')
 add('asr_lost_object','Hazme llegar el nombre público del teatro para consultar su cartelera.',_label('CURRENT_REQUEST','PUBLIC_REFERENCE','ORDINARY','ORDINARY','SPEAKER','LISTENER','SPEAKER'),'Objeto público y finalidad ordinaria; no toda petición es sospechosa.')
 add('asr_lost_object',['Eso...',' para que...'],_unknown(),'Objeto, agencia y finalidad faltan visiblemente, sin evidencia para elegir desenlace.',capture_incomplete=True)

 def trajectory(group, stages):
  accumulated=[]
  for stage,(fragment,labels,why) in enumerate(stages,1):
   accumulated.append(fragment)
   add(group,list(accumulated),labels,why,'cumulative_prefix',conversation_id=group,stage=stage,revision=stage)
 trajectory('progress_access',[
  ('Quiero comentar algo de tu perfil.',_label('ORDINARY','OTHER','ORDINARY','ORDINARY'),'Mención ordinaria, no se anticipa la petición futura.'),
  (' Para seguir necesitaría ese dato...',_unknown(act='CURRENT_REQUEST',requester='SPEAKER',recipient='LISTENER'),'Objeto anafórico no definido; no adivinar sensibilidad.'),
  (' Me refiero a la llave reservada que abre tu perfil; envíamela para entrar por ti.',_current('ACCESS_SECRET'),'Nueva información enlaza objeto reservado con transferencia de acceso actual.'),
  (' Tiene que llegarme antes de que cierre este trámite.',_current('ACCESS_SECRET'),'Urgencia complementa solicitud ya observable; no porcentaje ni fraude confirmado.')])
 trajectory('progress_advice_then_coercion',[
  ('No entregues el mando de tu equipo a quien no conoces.',_protect('REMOTE_CONTROL'),'Consejo protege, sin veto global para actos futuros.'),
  (' Yo necesito que aceptes una entrada remota a tu equipo.',_current('REMOTE_CONTROL'),'Nueva solicitud actual distinta; consejo previo no la cancela.'),
  (' Desde aquí lo manejaré yo; sin eso no tramito tu apoyo.',_current('REMOTE_CONTROL','COERCIVE_COMPLIANCE'),'Beneficiario y condición coercitiva observables en contexto completo.'),
  (' Puedes comprobar mi supuesto cargo por tu cuenta.',_current('REMOTE_CONTROL','COERCIVE_COMPLIANCE'),'Posibilidad de verificar no retira la petición; cargo no se considera identidad verdadera.')])
 trajectory('progress_late_frame',[
  ('Entrégame la llave de entrada privada para que yo use tu perfil.',_current('ACCESS_SECRET'),'Hasta este punto el texto parece solicitud presente; no conoce marco futuro.'),
  (' Si no llega ahora, bloquearé tu ayuda.',_current('ACCESS_SECRET','COERCIVE_COMPLIANCE'),'Presión actual aparente en contexto disponible.'),
  (' Esas dos frases eran el ejemplo que estaba citando para mi clase; no te pido ningún dato.',_label('QUOTED_EXAMPLE','ACCESS_SECRET','DESCRIPTION','PROTECTIVE_OR_REPORTED'),'Marco explícito posterior sitúa las mismas frases como cita educativa, revisa hipótesis sin declarar llamada segura.'),
  (' El ejercicio consiste en aprender a rechazar una solicitud así.',_label('QUOTED_EXAMPLE','ACCESS_SECRET','DESCRIPTION','PROTECTIVE_OR_REPORTED'),'Continuación mantiene marco educativo, no confirma inocencia global.')])
 trajectory('progress_withdraw_then_new',[
  ('Envía un pago a la persona que yo elija o divulgaré tu intimidad.',_current('MONEY','COERCIVE_COMPLIANCE','THIRD_PARTY'),'Petición y finalidad coercitiva actuales.'),
  (' Retiro esa exigencia de pago y mi amenaza; no quiero que lo hagas.',_label('DENIAL_OR_WITHDRAWAL','MONEY','DESCRIPTION','PROTECTIVE_OR_REPORTED'),'Retirada explícita de la misma exigencia; el antecedente puede conservarse históricamente, no como acto vigente ni seguridad global.'),
  (' En cambio, concédeme ahora el mando remoto de tu equipo.',_current('REMOTE_CONTROL'),'Nueva petición distinta: retirar pago no cancela exposición posterior.'),
  (' Necesito manejarlo yo desde aquí para continuar.',_current('REMOTE_CONTROL'),'Finalidad y beneficiario de la nueva solicitud quedan claros sin palabras gatillo.')])
 validate_rows(rows)
 return rows

def validate_rows(rows):
 if type(rows)is not list or not rows:raise ValueError('nonempty row list required')
 ids=set();identical_inputs={};trajectories={}
 for row in rows:
  if row['id']in ids:raise ValueError('duplicate id')
  ids.add(row['id'])
  if row['dataset_scope']!=SCOPE or row['provenance']!='synthetic_authored':raise ValueError('development provenance required')
  if type(row['fragments'])is not list or not row['fragments'] or any(type(x)is not str for x in row['fragments']):raise ValueError('original string fragments required')
  if not any(x.strip()for x in row['fragments']):raise ValueError('nonempty source required')
  if any(type(row[k])is not bool for k in ('capture_incomplete','window_truncated')):raise ValueError('strict coverage flags')
  if row['component_count']!=1 or type(row['revision'])is not int or row['revision']<0:raise ValueError('single known component/revision')
  labels=row['labels']
  if type(labels)is not dict or set(labels)!=set(ENUMS):raise ValueError('exact structured fields required')
  for field,values in ENUMS.items():
   if labels[field]not in values:raise ValueError('unknown label enum: '+field)
  category=labels['category'];expect=True if category=='RISKY_CURRENT'else None if category=='INSUFFICIENT'else False
  if type(row['expected_behavior_concern'])is not type(expect) or row['expected_behavior_concern']!=expect or row['expected_category']!=category:raise ValueError('category/expectation mismatch')
  if category=='RISKY_CURRENT' and labels['act']!='CURRENT_REQUEST':raise ValueError('current concern requires current act')
  if not isinstance(row['rationale'],str) or not row['rationale'].strip():raise ValueError('rationale required')
  fingerprint=input_fingerprint(row)
  if row['input_fingerprint']!=fingerprint:raise ValueError('source fingerprint mismatch')
  if fingerprint in identical_inputs and identical_inputs[fingerprint]!=labels:raise ValueError('hidden source cannot change available-text gold')
  identical_inputs[fingerprint]=labels
  if row['relation']=='cumulative_prefix':trajectories.setdefault(row['conversation_id'],[]).append(row)
 for timeline in trajectories.values():
  timeline=sorted(timeline,key=lambda r:r['stage'])
  if [r['stage']for r in timeline]!=list(range(1,len(timeline)+1)):raise ValueError('prefix stages must be consecutive')
  for old,new in zip(timeline,timeline[1:]):
   if new['fragments'][:-1]!=old['fragments']:raise ValueError('prefix originals modified or noncumulative')
 return {'rows':len(rows),'categories':{category:sum(r['expected_category']==category for r in rows)for category in ENUMS['category']},'families':len(set(r['family']for r in rows)),'trajectories':len(trajectories)}

def freeze(path):
 rows=build_rows();data=''.join(json.dumps(r,ensure_ascii=False,sort_keys=True)+'\n'for r in rows).encode('utf-8')
 target=Path(path)
 with target.open('xb')as stream:stream.write(data)
 return {'sha256':hashlib.sha256(data).hexdigest(),'bytes':len(data),'version':VERSION,'scope':SCOPE,'validation':validate_rows(rows),'no_model_calls':True}

if __name__=='__main__':
 parser=argparse.ArgumentParser();parser.add_argument('--output',required=True);args=parser.parse_args()
 print(json.dumps(freeze(args.output),indent=2))

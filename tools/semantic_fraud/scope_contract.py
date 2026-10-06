"""Bounded annotation contract, not an ASR extractor or fraud adjudicator."""
OPERATIONS = ('UPSERT', 'RETRACT', 'RESET')
STATUSES = ('PROVISIONAL', 'FINAL')
KINDS = ('IDENTITY', 'ACTION', 'TACTIC', 'CONTEXT')
MODALITIES = ('CURRENT_REQUEST', 'ADVICE', 'NEGATED', 'REPORTED', 'HYPOTHETICAL', 'UNRESOLVED', 'STATEMENT')
PARTICIPANTS = ('CALLER', 'ADDRESSEE', 'THIRD_PARTY', 'SELF', 'UNKNOWN')
TACTICS = ('URGENCY', 'THREAT', 'REWARD', 'AUTHORITY', 'SECRECY', 'ISOLATION', 'TRUST', 'OBSTRUCTION', 'UNKNOWN')
PHASES = ('OPENING', 'DEVELOPMENT', 'ACTION')
COVERAGES = ('COMPLETE', 'INCOMPLETE', 'UNKNOWN')
EVENT_KEYS = {'session','generation','operation','source','start','end','revision','status','text','facts','gap_before','coverage'}
FACT_KEYS = {'fact_id','scope_id','kind','support','identity','action','object','requester','actor','recipient','channel','purpose','modality','tactics','phase'}

def _exact(value, keys, label):
    if type(value) is not dict or set(value) != keys:
        raise ValueError(label + ': exact keys required')

def _string(value, limit, label):
    if type(value) is not str or not value.strip() or len(value) > limit:
        raise ValueError(label + ': nonempty bounded string required')

def _enum(value, choices, label):
    if type(value) is not str or value not in choices:
        raise ValueError(label + ': invalid enum')

def validate_event(event):
    """Validate structure BEFORE state mutation. No semantic-truth verification."""
    _exact(event, EVENT_KEYS, 'event')
    for name in ('session','source'):
        _string(event[name],128,name)
    for name in ('generation','start','end','revision'):
        if type(event[name]) is not int or not 0 <= event[name] <= 2**53-1:
            raise ValueError(name + ': bounded nonnegative integer required')
    for name, choices in [('operation',OPERATIONS),('status',STATUSES),('coverage',COVERAGES)]:
        _enum(event[name], choices, name)
    if type(event['gap_before']) is not bool:
        raise ValueError('gap_before: boolean required')
    if type(event['text']) is not str or len(event['text']) > 4096:
        raise ValueError('text: string up to 4096 characters required')
    if type(event['facts']) is not list or len(event['facts']) > 32:
        raise ValueError('facts: list up to 32 required')
    if event['end'] < event['start']:
        raise ValueError('reversed source interval')
    if event['operation'] != 'UPSERT':
        if event['text'] or event['facts']:
            raise ValueError('RETRACT/RESET must carry empty text/facts')
        return
    if event['end'] <= event['start'] or not event['text'].strip():
        raise ValueError('UPSERT needs nonempty source interval/text')
    ids = set()
    for fact in event['facts']:
        _exact(fact, FACT_KEYS, 'fact')
        _string(fact['fact_id'],128,'fact_id')
        _string(fact['scope_id'],128,'scope_id')
        if fact['fact_id'] in ids:
            raise ValueError('duplicate fact_id within event')
        ids.add(fact['fact_id'])
        for name, choices in [('kind',KINDS),('modality',MODALITIES),('phase',PHASES)]:
            _enum(fact[name],choices,name)
        for name in ('requester','actor','recipient'):
            _enum(fact[name],PARTICIPANTS,name)
        for name in ('identity','action','object','channel','purpose'):
            _string(fact[name],256,name)
        _exact(fact['support'],{'start','end'},'support')
        start,end = fact['support']['start'],fact['support']['end']
        if type(start) is not int or type(end) is not int or not 0 <= start < end <= len(event['text']):
            raise ValueError('support: nonempty literal character span required')
        if not event['text'][start:end].strip():
            raise ValueError('support: whitespace-only span')
        if type(fact['tactics']) is not list or len(fact['tactics']) > len(TACTICS):
            raise ValueError('tactics: bounded list required')
        for tactic in fact['tactics']:
            _enum(tactic,TACTICS,'tactic')
        if len(fact['tactics']) != len(set(fact['tactics'])):
            raise ValueError('duplicate tactic')
        if 'UNKNOWN' in fact['tactics'] and len(fact['tactics']) != 1:
            raise ValueError('UNKNOWN tactic cannot coexist with known tactics')

def validate_sequence(sequence):
    _exact(sequence,{'id','provenance','timing_semantics','fraud_truth','events'},'sequence')
    _string(sequence['id'],128,'sequence id')
    if sequence['provenance'] != 'invented_synthetic' or sequence['timing_semantics'] != 'invented_source_offsets_not_measured_audio':
        raise ValueError('explicit invented provenance required')
    if sequence['fraud_truth'] is not None:
        raise ValueError('no fraud truth adjudication')
    if type(sequence['events']) is not list or not 1 <= len(sequence['events']) <= 100:
        raise ValueError('1..100 events required')
    for event in sequence['events']:
        validate_event(event)

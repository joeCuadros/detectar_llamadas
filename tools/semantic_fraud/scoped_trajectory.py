"""Offline scoped reference policy over ANNOTATED facts, not an ASR extractor.

No transcript field is returned, no probability/legitimacy verdict or automatic alert.
Free-form semantic values may contain private excerpts; keep reports local/private.
Source offsets are invented in public fixtures, not measured audio time.
"""
from copy import deepcopy
from scope_contract import validate_event

OBSERVATION = 'OBSERVATION_ONLY'
REQUEST = 'REQUEST_OBSERVED_PURPOSE_UNVERIFIED'
PRECAUTION = 'PRECAUTION_CANDIDATE'
INSUFFICIENT = 'INSUFFICIENT'
PRESSURE = frozenset({'URGENCY', 'THREAT', 'SECRECY', 'ISOLATION', 'OBSTRUCTION'})


class ScopedTrajectory:
    """Recomputes current scoped supports; never ORs overlapping window scores."""
    def __init__(self, max_segments=64, max_revisions=256, max_sessions=64):
        if any(type(v) is not int or v < 1 for v in
               (max_segments, max_revisions, max_sessions)):
            raise ValueError('Positive integer bounds required')
        self.max_segments, self.max_revisions, self.max_sessions = (
            max_segments, max_revisions, max_sessions)
        self.session, self.generation = None, -1
        self.retired_sessions = set()
        self.segments, self.revisions = {}, {}
        self.coverage_lost = False

    def apply(self, event):
        # Validate every field BEFORE checking stale identity or touching state.
        validate_event(event)
        event = deepcopy(event)
        session, generation = event['session'], event['generation']
        if session in self.retired_sessions:
            return self.snapshot('IGNORED_RETIRED_SESSION')
        if session == self.session and generation < self.generation:
            return self.snapshot('IGNORED_OLD_GENERATION')
        new_session = session != self.session
        new_generation = new_session or generation > self.generation
        if new_session and self.session is not None and len(self.retired_sessions) >= self.max_sessions:
            self.coverage_lost = True
            return self.snapshot('SESSION_CAPACITY', overflow=True)
        segments = {} if new_generation else deepcopy(self.segments)
        revisions = {} if new_generation else dict(self.revisions)
        op = event['operation']
        key = (event['source'], event['start'], event['end'])
        if op != 'RESET':
            if event['revision'] <= revisions.get(key, -1):
                return self.snapshot('IGNORED_OLD_REVISION')
            if key not in revisions and len(revisions) >= self.max_revisions:
                self.coverage_lost = True
                return self.snapshot('REVISION_CAPACITY', overflow=True)
            if op == 'UPSERT':
                for other in segments:
                    if other != key and other[0] == key[0] and key[1] < other[2] and other[1] < key[2]:
                        raise ValueError('Overlap requires explicit retract before replacement')
                if key not in segments and len(segments) >= self.max_segments:
                    self.coverage_lost = True
                    return self.snapshot('SEGMENT_CAPACITY', overflow=True)
                segments[key] = event
            else:
                segments.pop(key, None)
            revisions[key] = event['revision']
        else:
            segments.clear()  # Preserve tombstones for the same generation.
        # Commit only after all contract/state-dependent validation succeeds.
        if new_session and self.session is not None:
            self.retired_sessions.add(self.session)
        self.session, self.generation = session, generation
        self.segments, self.revisions = segments, revisions
        if new_generation or op == 'RESET':
            self.coverage_lost = False
        return self.snapshot(op)

    def components(self):
        groups = []
        for source in sorted({k[0] for k in self.segments}):
            chain = []
            for segment in sorted((v for k, v in self.segments.items() if k[0] == source),
                                  key=lambda v: v['start']):
                if chain and (chain[-1]['end'] != segment['start'] or segment['gap_before']):
                    groups.append(chain)
                    chain = []
                chain.append(segment)
            if chain:
                groups.append(chain)
        return groups

    @staticmethod
    def support(segment, fact):
        return {'source': segment['source'], 'start': segment['start'],
                'end': segment['end'], 'revision': segment['revision'],
                'status': segment['status'], 'coverage': segment['coverage'],
                'fact_id': fact['fact_id'], 'char_start': fact['support']['start'],
                'char_end': fact['support']['end']}

    def decision(self, chain, index, fact):
        segment = chain[index]
        support = [self.support(segment, fact)]
        decision = {'key': dict(support[0]), 'state': OBSERVATION,
                    'kind': fact['kind'], 'phase': fact['phase'],
                    'modality': fact['modality'], 'action': fact['action'],
                    'scope_id': fact['scope_id'],
                    'requester': fact['requester'], 'actor': fact['actor'],
                    'recipient': fact['recipient'], 'object': fact['object'],
                    'channel': fact['channel'], 'purpose': fact['purpose'],
                    'identity_claim_verified': False, 'support': support,
                    'reason': 'SCOPED_OBSERVATION_NOT_VERIFIED_TRUTH'}
        if fact['modality'] == 'UNRESOLVED' and fact['kind'] == 'ACTION':
            return dict(decision, state=INSUFFICIENT, reason='UNRESOLVED_MODALITY')
        if fact['modality'] == 'UNRESOLVED':
            return dict(decision, scope_unknown=True, reason='OBSERVATION_SCOPE_UNRESOLVED')
        if fact['kind'] != 'ACTION' or fact['modality'] != 'CURRENT_REQUEST':
            return decision
        if fact['action'] == 'UNKNOWN':
            return dict(decision, state=INSUFFICIENT, reason='UNKNOWN_ACTION')
        decision.update(state=REQUEST, reason='CURRENT_REQUEST_NOT_FRAUD_VERDICT')
        if (segment['coverage'] != 'COMPLETE' or fact['requester'] == 'UNKNOWN'
                or fact['actor'] == 'UNKNOWN'):
            return dict(decision, state=INSUFFICIENT, reason='INCOMPLETE_ACTION_SCOPE')
        if any(fact[k] == 'UNKNOWN' for k in ('recipient', 'purpose', 'channel')):
            return dict(decision, reason='REQUEST_WITH_UNVERIFIED_SCOPE_NO_PRECAUTION')
        if (fact['actor'] != 'ADDRESSEE' or fact['recipient'] not in ('CALLER', 'THIRD_PARTY')
                or fact['requester'] not in ('CALLER', 'THIRD_PARTY')):
            return decision
        sensitive = ((fact['action'], fact['object']) in {
            ('DISCLOSE_CREDENTIAL', 'PASSWORD'), ('DISCLOSE_CREDENTIAL', 'PIN'),
            ('DISCLOSE_CREDENTIAL', 'CREDENTIAL'), ('DISCLOSE', 'CREDENTIAL'),
            ('DISCLOSE_CODE', 'AUTHENTICATION_CODE'), ('DISCLOSE_CODE', 'OTP'),
            ('GRANT_REMOTE_ACCESS', 'DEVICE_ACCESS'), ('AUTHORIZE', 'REMOTE_ACCESS')})
        # Generic code is not automatically OTP: require authored authentication purpose.
        sensitive = sensitive or (fact['action'] == 'DISCLOSE' and fact['object'] == 'CODE'
                                  and fact['purpose'] in ('AUTHENTICATION', 'ACCOUNT_AUTHENTICATION'))
        if not sensitive:
            return dict(decision, reason='UNCLASSIFIED_ACTION_OR_OBJECT_NO_RISK_MAPPING')
        if fact['channel'] != 'EXTERNAL' or fact['scope_id'] == 'UNKNOWN':
            return decision  # Declared official channel is not verified legitimate.
        pairs = []
        # All facts here have already arrived. Later-arriving pressure can update current
        # state, never backdate an onset. Each pair spans <=3 connected segments.
        for pos in range(max(0, index - 2), min(len(chain), index + 3)):
            context_segment = chain[pos]
            for other in context_segment['facts']:
                if (other['kind'] in ('TACTIC', 'ACTION')
                        and other['modality'] == 'CURRENT_REQUEST'
                        and other['scope_id'] == fact['scope_id']
                        and other['requester'] == fact['requester']
                        and other['actor'] == fact['actor']
                        and set(other['tactics']) & PRESSURE):
                    bridge = chain[min(index, pos):max(index, pos) + 1]
                    complete = all(s['coverage'] == 'COMPLETE' for s in bridge)
                    final = all(s['status'] == 'FINAL' for s in bridge)
                    pairs.append((complete and final, complete, final, bridge, context_segment, other))
        if not pairs:
            return decision
        # Select one supported pair; do not union separate pairs into a five-segment span.
        _, complete, final, bridge, context_segment, other = max(pairs, key=lambda p: p[:3])
        item = self.support(context_segment, other)
        if item not in support:
            support.append(item)
        decision['connected_intervals'] = [
            {k: s[k] for k in ('source', 'start', 'end', 'revision', 'status', 'coverage')}
            for s in bridge]
        if not complete:
            return dict(decision, state=INSUFFICIENT, reason='INCOMPLETE_CONNECTED_SCOPE')
        if not final:
            return dict(decision, reason='PROVISIONAL_SUPPORT_NO_PRECAUTION')
        return dict(decision, state=PRECAUTION,
                    reason='ANNOTATED_SENSITIVE_REQUEST_PRESSURE_DECLARED_PURPOSE_UNVERIFIED')

    def snapshot(self, operation='SNAPSHOT', overflow=False):
        decisions = [self.decision(chain, index, fact)
                     for chain in self.components()
                     for index, segment in enumerate(chain) for fact in segment['facts']]
        incomplete = [{'source': s['source'], 'start': s['start'], 'end': s['end'],
                       'coverage': s['coverage']} for s in self.segments.values()
                      if s['coverage'] != 'COMPLETE']
        states = {d['state'] for d in decisions}
        state = (INSUFFICIENT if overflow or self.coverage_lost else PRECAUTION if PRECAUTION in states
                 else INSUFFICIENT if incomplete or INSUFFICIENT in states
                 else REQUEST if REQUEST in states else OBSERVATION)
        return {'session': self.session, 'generation': self.generation,
                'operation': operation, 'state': state, 'overflow': overflow,
                'coverage_lost': self.coverage_lost,
                'active_segments': len(self.segments), 'decisions': decisions,
                'incomplete_intervals': incomplete, 'raw_transcript_field_in_report': False,
                'input_semantics': 'authored_structured_annotations_not_model_extraction',
                'policy_scope': 'reference_diagnostic_not_fraud_probability_or_auto_alert'}

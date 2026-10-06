"""Behavior tests for authored structured-input reference policy."""
import unittest
import json
import tempfile
from pathlib import Path
from copy import deepcopy
from scoped_trajectory import ScopedTrajectory, OBSERVATION, REQUEST, PRECAUTION, INSUFFICIENT


def fact(**changes):
    value = dict(fact_id='action', scope_id='episode', kind='ACTION', support={'start': 0, 'end': 6},
                 identity='UNKNOWN', action='DISCLOSE_CREDENTIAL', object='PASSWORD',
                 requester='CALLER', actor='ADDRESSEE', recipient='CALLER',
                 channel='EXTERNAL', purpose='DECLARED_ACCOUNT_PROTECTION',
                 modality='CURRENT_REQUEST', tactics=['URGENCY'], phase='ACTION')
    value.update(changes)
    return value


def event(**changes):
    value = dict(session='s', generation=0, operation='UPSERT', source='remote',
                 start=0, end=10, revision=0, status='FINAL', text='abcdefghi',
                 facts=[fact()], gap_before=False, coverage='COMPLETE')
    value.update(changes)
    return value


def mutate_event(base, **changes):
    result = deepcopy(base)
    result.update(changes)
    return result


class ScopedTrajectoryTest(unittest.TestCase):
    def test_final_scoped_sensitive_action_precaution_not_fraud(self):
        result = ScopedTrajectory().apply(event())
        self.assertEqual(PRECAUTION, result['state'])
        self.assertNotIn('abcdef', str(result))
        self.assertFalse(result['decisions'][0]['identity_claim_verified'])

    def test_noncurrent_modalities_never_escalate(self):
        for modality in ('ADVICE', 'NEGATED', 'REPORTED', 'HYPOTHETICAL'):
            with self.subTest(modality=modality):
                self.assertEqual(OBSERVATION, ScopedTrajectory().apply(
                    event(facts=[fact(modality=modality)]))['state'])

    def test_plain_self_action_statement_not_request(self):
        self.assertEqual(OBSERVATION, ScopedTrajectory().apply(
            event(facts=[fact(modality='STATEMENT', actor='SELF')]))['state'])

    def test_unresolved_opening_context_not_global_failure(self):
        probe = ScopedTrajectory()
        self.assertEqual(OBSERVATION, probe.apply(event(facts=[fact(kind='CONTEXT',
                         modality='UNRESOLVED', action='UNKNOWN', phase='OPENING')]))['state'])
        self.assertEqual(REQUEST, probe.apply(event(start=10, end=20,
                                          facts=[fact(tactics=[])]))['state'])
        self.assertEqual(INSUFFICIENT, ScopedTrajectory().apply(
            event(facts=[fact(modality='UNRESOLVED')]))['state'])

    def test_public_real_fixture_regressions(self):
        from evaluate_scope_sequences import evaluate
        report = evaluate(Path(__file__).with_name('public_scope_sequences.jsonl'))
        states = {seq['id']: seq['history'][-1]['state'] for seq in report['reports']}
        self.assertEqual(OBSERVATION, states['own_password_change'])
        self.assertEqual(REQUEST, states['cred_direct'])
        self.assertFalse(report['raw_transcript_field_in_report'])

    def test_mixed_clause_independent_request_not_masked(self):
        advice = fact(fact_id='advice', modality='ADVICE', support={'start': 0, 'end': 2})
        action = fact(support={'start': 3, 'end': 6})
        result = ScopedTrajectory().apply(event(facts=[advice, action]))
        self.assertEqual([OBSERVATION, PRECAUTION], [d['state'] for d in result['decisions']])

    def test_unknown_purpose_preserves_observed_request(self):
        result = ScopedTrajectory().apply(event(facts=[fact(purpose='UNKNOWN')]))
        self.assertEqual(REQUEST, result['state'])

    def test_reference_digits_not_authentication_code(self):
        result = ScopedTrajectory().apply(event(facts=[fact(action='DISCLOSE_CODE',
                                                            object='REFERENCE_NUMBER')]))
        self.assertEqual(REQUEST, result['state'])

    def test_unknown_code_purpose_no_security_inference(self):
        result = ScopedTrajectory().apply(event(facts=[fact(action='DISCLOSE_CODE',
                                                   object='AUTHENTICATION_CODE', purpose='UNKNOWN')]))
        self.assertEqual(REQUEST, result['state'])

    def test_wrong_actor_or_unknown_recipient_no_escalation(self):
        for changes in ({'actor': 'SELF'}, {'actor': 'THIRD_PARTY'}, {'recipient': 'UNKNOWN'},
                        {'recipient': 'SELF'}, {'channel': 'OFFICIAL_CLAIMED'}):
            self.assertEqual(REQUEST, ScopedTrajectory().apply(event(facts=[fact(**changes)]))['state'])

    def test_unknown_actor_and_incomplete_audio_abstain(self):
        self.assertEqual(INSUFFICIENT, ScopedTrajectory().apply(event(facts=[fact(actor='UNKNOWN')]))['state'])
        for coverage in ('UNKNOWN', 'INCOMPLETE'):
            self.assertEqual(INSUFFICIENT, ScopedTrajectory().apply(event(coverage=coverage))['state'])

    def test_opening_identity_and_authority_do_not_verify(self):
        result = ScopedTrajectory().apply(event(facts=[fact(kind='IDENTITY', identity='BANK_CLAIM',
                         action='UNKNOWN', object='UNKNOWN', phase='OPENING', tactics=['AUTHORITY'])]))
        self.assertEqual(OBSERVATION, result['state'])
        self.assertFalse(result['decisions'][0]['identity_claim_verified'])

    def test_linked_pressure_requires_same_requester_actor(self):
        for changes in ({}, {'requester': 'THIRD_PARTY'}, {'actor': 'THIRD_PARTY'}):
            probe = ScopedTrajectory()
            probe.apply(event(facts=[fact(kind='TACTIC', action='UNKNOWN', **changes)]))
            result = probe.apply(event(start=10, end=20, facts=[fact(tactics=[])]))
            self.assertEqual(PRECAUTION if not changes else REQUEST, result['state'])

    def test_gap_and_source_do_not_bridge(self):
        for changes in ({'gap_before': True}, {'start': 11, 'end': 20}, {'source': 'local'}):
            probe = ScopedTrajectory()
            probe.apply(event(facts=[fact(kind='TACTIC', action='UNKNOWN')]))
            result = probe.apply(mutate_event(event(start=10, end=20, facts=[fact(tactics=[])]), **changes))
            self.assertEqual(REQUEST, result['state'])

    def test_provisional_support_cannot_precaution(self):
        probe = ScopedTrajectory()
        self.assertEqual(REQUEST, probe.apply(event(status='PROVISIONAL'))['state'])
        self.assertEqual(PRECAUTION, probe.apply(event(revision=1))['state'])

    def test_revision_and_retract_remove_not_accumulate(self):
        probe = ScopedTrajectory()
        probe.apply(event())
        self.assertEqual(OBSERVATION, probe.apply(event(revision=1, facts=[fact(modality='ADVICE')]))['state'])
        probe.apply(event(operation='RETRACT', revision=2, text='', facts=[]))
        self.assertEqual('IGNORED_OLD_REVISION', probe.apply(event(revision=1))['operation'])
        self.assertEqual([], probe.snapshot()['decisions'])

    def test_reset_preserves_tombstone_and_generation_retires_callbacks(self):
        probe = ScopedTrajectory()
        probe.apply(event())
        probe.apply(event(operation='RESET', text='', facts=[]))
        self.assertEqual('IGNORED_OLD_REVISION', probe.apply(event())['operation'])
        probe.apply(event(generation=1))
        self.assertEqual('IGNORED_OLD_GENERATION', probe.apply(event())['operation'])
        probe.apply(event(session='new'))
        self.assertEqual('IGNORED_RETIRED_SESSION', probe.apply(event(generation=10))['operation'])

    def test_invalid_event_and_overlap_are_atomic_even_new_session(self):
        probe = ScopedTrajectory()
        probe.apply(event())
        before = deepcopy(probe.__dict__)
        bad = event(session='new', facts=[fact(support={'start': 0, 'end': 100})])
        with self.assertRaises(ValueError):
            probe.apply(bad)
        self.assertEqual(before, probe.__dict__)
        with self.assertRaises(ValueError):
            probe.apply(event(start=5, end=15))
        self.assertEqual(before, probe.__dict__)

    def test_capacity_is_explicit_and_does_not_silently_evict(self):
        probe = ScopedTrajectory(max_segments=1)
        probe.apply(event())
        result = probe.apply(event(start=10, end=20))
        self.assertEqual(INSUFFICIENT, result['state'])
        self.assertTrue(result['overflow'])
        self.assertEqual(1, result['active_segments'])

    def test_no_duplicate_windows_same_fact_revision(self):
        probe = ScopedTrajectory()
        probe.apply(event())
        result = probe.apply(event())
        self.assertEqual(1, len(result['decisions']))
        self.assertEqual(1, len(result['decisions'][0]['support']))

    def test_fake_out_of_bounds_quote_rejected_but_semantic_truth_not_verified(self):
        with self.assertRaises(ValueError):
            ScopedTrajectory().apply(event(facts=[fact(support={'start': 30, 'end': 40})]))
        # A structurally valid yet dishonest annotation cannot be detected by this policy.
        # The report labels input as annotations; no claim of extraction verification.
        self.assertIn('annotations', ScopedTrajectory().apply(event())['input_semantics'])

    def test_unknown_future_action_observed_not_risk_mapped(self):
        self.assertEqual(REQUEST, ScopedTrajectory().apply(event(facts=[fact(action='NOVEL_ACTION')]))['state'])
        self.assertEqual(INSUFFICIENT, ScopedTrajectory().apply(event(facts=[fact(action='UNKNOWN')]))['state'])

    def test_pressure_four_segments_away_does_not_link(self):
        probe = ScopedTrajectory()
        probe.apply(event(facts=[fact(kind='TACTIC', action='UNKNOWN')]))
        probe.apply(event(start=10, end=20, facts=[]))
        probe.apply(event(start=20, end=30, facts=[]))
        self.assertEqual(REQUEST, probe.apply(event(start=30, end=40, facts=[fact(tactics=[])]))['state'])

    def test_pressure_arriving_after_request_updates_current_not_prior_state(self):
        probe = ScopedTrajectory()
        first = probe.apply(event(facts=[fact(tactics=[])]))
        self.assertEqual(REQUEST, first['state'])
        result = probe.apply(event(start=10, end=20, facts=[fact(kind='TACTIC', action='UNKNOWN')]))
        self.assertEqual(PRECAUTION, result['state'])
        self.assertEqual(REQUEST, first['state'])

    def test_wrong_or_unknown_episode_cannot_link(self):
        for scope in ('different_episode', 'UNKNOWN'):
            probe = ScopedTrajectory()
            probe.apply(event(facts=[fact(tactics=[], scope_id=scope)]))
            result = probe.apply(event(start=10, end=20, facts=[fact(kind='TACTIC', action='UNKNOWN')]))
            self.assertEqual(REQUEST, result['state'])

    def test_capacity_latches_until_explicit_reset(self):
        probe = ScopedTrajectory(max_segments=1)
        probe.apply(event())
        probe.apply(event(start=10, end=20))
        self.assertEqual(INSUFFICIENT, probe.apply(event(revision=1))['state'])
        probe.apply(event(operation='RESET', text='', facts=[]))
        self.assertEqual(PRECAUTION, probe.apply(event(revision=2))['state'])

    def test_valid_pair_never_combines_five_segment_support(self):
        probe = ScopedTrajectory()
        for index in range(5):
            facts = [fact(kind='TACTIC', action='UNKNOWN')] if index in (0, 4) else []
            if index == 2:
                facts = [fact(tactics=[])]
            result = probe.apply(event(start=index*10, end=(index+1)*10, facts=facts))
        action = next(d for d in result['decisions'] if d['kind'] == 'ACTION')
        self.assertEqual(PRECAUTION, action['state'])
        self.assertLessEqual(len(action['connected_intervals']), 3)

    def test_runner_compares_authored_policy_not_semantic_gold(self):
        from evaluate_scope_sequences import evaluate
        sequence = dict(id='invented', provenance='invented_synthetic',
                        timing_semantics='invented_source_offsets_not_measured_audio',
                        fraud_truth=None, events=[event()], expected_states=[PRECAUTION])
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'fixture.jsonl'
            path.write_text(json.dumps(sequence), encoding='utf-8')
            result = evaluate(path)
        self.assertFalse(result['semantic_accuracy_measured'])
        self.assertTrue(result['reports'][0]['authored_policy_comparison'][0]['matches'])
        self.assertNotIn('abcdefghi', json.dumps(result))

    def test_runner_rejects_private_provenance_and_fraud_truth(self):
        from evaluate_scope_sequences import evaluate
        sequence = dict(id='invented', provenance='invented_synthetic',
                        timing_semantics='invented_source_offsets_not_measured_audio',
                        fraud_truth=None, events=[event()])
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'fixture.jsonl'
            for changes in ({'provenance': 'real_call'}, {'fraud_truth': True},
                            {'expected_states': []}):
                path.write_text(json.dumps(dict(sequence, **changes)), encoding='utf-8')
                with self.assertRaises(ValueError):
                    evaluate(path)

    def test_incomplete_bridge_abstains_and_provisional_bridge_no_precaution(self):
        for changes, expected in (({'coverage': 'INCOMPLETE'}, INSUFFICIENT),
                                  ({'status': 'PROVISIONAL'}, REQUEST)):
            probe = ScopedTrajectory()
            probe.apply(event(facts=[fact(kind='TACTIC', action='UNKNOWN')]))
            probe.apply(mutate_event(event(start=10, end=20, facts=[]), **changes))
            result = probe.apply(event(start=20, end=30, facts=[fact(tactics=[])]))
            self.assertEqual(expected, result['state'])


if __name__ == '__main__':
    unittest.main()

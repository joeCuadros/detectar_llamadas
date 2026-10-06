"""Authored sequence-policy regressions, not model/ASR or fraud accuracy."""
import unittest
from build_scope_sequences import build
from scoped_trajectory import ScopedTrajectory, OBSERVATION, REQUEST, PRECAUTION


class ScopeIntegrationTest(unittest.TestCase):
    def setUp(self):
        self.sequences = {s['id']: s for s in build()}

    def states(self, name):
        engine = ScopedTrajectory()
        return [engine.apply(e)['state'] for e in self.sequences[name]['events']]

    def test_later_pressure_only_changes_current_state_after_arrival(self):
        self.assertEqual(self.states('trajectory_secret_then_pressure'), [REQUEST, PRECAUTION])

    def test_unrelated_scope_actor_gap_and_postal_code_do_not_escalate(self):
        for name in ('trajectory_pressure_other_topic', 'trajectory_pressure_other_actor',
                     'trajectory_pressure_after_gap', 'trajectory_postal_code_not_otp'):
            with self.subTest(name=name):
                self.assertEqual(self.states(name), [REQUEST, REQUEST])

    def test_revision_to_advice_removes_request(self):
        self.assertEqual(self.states('trajectory_request_corrected_to_advice'), [REQUEST, OBSERVATION])


if __name__ == '__main__':
    unittest.main()

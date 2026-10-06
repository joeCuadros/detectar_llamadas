import copy
import unittest
from build_scope_sequences import build
from scope_contract import validate_event, validate_sequence

class ScopeContractTest(unittest.TestCase):
    def sample(self): return copy.deepcopy(build()[0]['events'][1])
    def reject(self, mutate):
        event=self.sample(); mutate(event)
        with self.assertRaises(ValueError): validate_event(event)
    def test_all_invented_sequences(self):
        values=build(); self.assertGreaterEqual(len(values),24)
        self.assertEqual(len(values),len({x['id'] for x in values}))
        for value in values: validate_sequence(value)
    def test_exact_keys(self): self.reject(lambda e:e.update(fraud_probability=0.9))
    def test_boolean_not_integer(self): self.reject(lambda e:e.update(revision=True))
    def test_bad_interval(self): self.reject(lambda e:e.update(end=e['start']))
    def test_overflow(self): self.reject(lambda e:e.update(text='x'*4097))
    def test_oversized_facts(self): self.reject(lambda e:e.update(facts=e['facts']*33))
    def test_bad_enum(self): self.reject(lambda e:e['facts'][0].update(modality='FRAUD'))
    def test_unknown_explicit(self): self.reject(lambda e:e['facts'][0].update(purpose=None))
    def test_scope_required(self): self.reject(lambda e:e['facts'][0].pop('scope_id'))
    def test_scope_unknown_allowed(self):
        event=self.sample(); event['facts'][0]['scope_id']='UNKNOWN'; validate_event(event)
    def test_support_bounds(self): self.reject(lambda e:e['facts'][0].update(support={'start':0,'end':99999}))
    def test_support_type(self): self.reject(lambda e:e['facts'][0].update(support={'start':False,'end':1}))
    def test_duplicate_fact(self): self.reject(lambda e:e['facts'].append(copy.deepcopy(e['facts'][0])))
    def test_duplicate_tactic(self): self.reject(lambda e:e['facts'][0].update(tactics=['URGENCY','URGENCY']))
    def test_mixed_unknown_tactic(self): self.reject(lambda e:e['facts'][0].update(tactics=['UNKNOWN','URGENCY']))
    def test_retract_reset(self):
        for op in ['RETRACT','RESET']:
            event=self.sample(); event.update(operation=op,text='',facts=[])
            validate_event(event)
    def test_retract_no_payload(self): self.reject(lambda e:e.update(operation='RETRACT'))
    def test_no_claim_of_truth(self):
        sequence=build()[0]; sequence['fraud_truth']=True
        with self.assertRaises(ValueError): validate_sequence(sequence)
    def test_no_private_provenance(self):
        sequence=build()[0]; sequence['provenance']='real_call'
        with self.assertRaises(ValueError): validate_sequence(sequence)
    def test_different_modalities_preserved(self):
        modes={x['events'][1]['facts'][0]['modality'] for x in build()}
        self.assertEqual(modes,{'CURRENT_REQUEST','ADVICE','NEGATED','REPORTED','HYPOTHETICAL','UNRESOLVED','STATEMENT'})
    def test_self_statement_not_fraud_truth(self):
        sequence=next(x for x in build() if x['id']=='own_password_change')
        validate_sequence(sequence)
        item=sequence['events'][1]['facts'][0]
        self.assertEqual(item['modality'],'STATEMENT')
        self.assertEqual(item['actor'],'SELF')
        self.assertEqual(item['requester'],'UNKNOWN')
        self.assertIsNone(sequence['fraud_truth'])
    def test_unicode_char_support(self):
        event=self.sample(); event.update(text='é🙂 solicitar')
        event['facts'][0]['support']={'start':0,'end':2}
        validate_event(event); self.assertEqual(event['text'][:2],'é🙂')
    def test_structure_not_semantic_truth(self):
        event=self.sample(); event['facts'][0]['action']='NEW_UNKNOWN_TACTIC_NOT_ADJUDICATED'
        validate_event(event)
    def test_trajectory_boundaries_are_authored_explicitly(self):
        sequences={x['id']:x for x in build()}
        for name in ('secret_then_pressure','pressure_other_topic','pressure_other_actor','pressure_after_gap','postal_code_not_otp','request_corrected_to_advice'):
            validate_sequence(sequences['trajectory_'+name])
        request,pressure=sequences['trajectory_secret_then_pressure']['events']
        self.assertEqual(request['facts'][0]['scope_id'],pressure['facts'][0]['scope_id'])
        self.assertEqual(request['facts'][0]['channel'],'EXTERNAL')
        self.assertNotEqual(sequences['trajectory_pressure_other_topic']['events'][0]['facts'][0]['scope_id'],sequences['trajectory_pressure_other_topic']['events'][1]['facts'][0]['scope_id'])
        self.assertEqual(sequences['trajectory_pressure_other_actor']['events'][1]['facts'][0]['actor'],'THIRD_PARTY')
        self.assertTrue(sequences['trajectory_pressure_after_gap']['events'][1]['gap_before'])
        self.assertEqual(sequences['trajectory_postal_code_not_otp']['events'][0]['facts'][0]['purpose'],'POSTAL')
        old,new=sequences['trajectory_request_corrected_to_advice']['events']
        self.assertEqual((old['source'],old['start'],old['end']),(new['source'],new['start'],new['end']))
        self.assertGreater(new['revision'],old['revision'])
        self.assertEqual(new['facts'][0]['modality'],'ADVICE')

if __name__=='__main__': unittest.main()

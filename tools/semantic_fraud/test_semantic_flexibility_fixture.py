import copy
import hashlib
import json
import tempfile
import unittest
from pathlib import Path
import semantic_flexibility_fixture as f

class FlexibilityFixtureTest(unittest.TestCase):
 def setUp(self):self.rows=f.build_rows()
 def test_frozen_bytes_equal_generator_and_expected_sha(self):
  path=Path(__file__).parent/'semantic_flexibility_contrasts_v1.jsonl'
  expected='772e2a1209196c2285f9319df4e1d38146c30ac2c387f758d5b2f83a5e67b926'
  self.assertEqual(expected,hashlib.sha256(path.read_bytes()).hexdigest())
  with tempfile.TemporaryDirectory()as d:
   target=Path(d)/'fixture.jsonl';receipt=f.freeze(target)
   self.assertEqual(path.read_bytes(),target.read_bytes());self.assertEqual(expected,receipt['sha256']);self.assertTrue(receipt['no_model_calls'])
   with self.assertRaises(FileExistsError):f.freeze(target)
 def test_coverage_and_structured_labels(self):
  result=f.validate_rows(self.rows)
  self.assertEqual(48,result['rows']);self.assertEqual(12,result['families']);self.assertEqual(4,result['trajectories'])
  self.assertEqual({'ORDINARY':5,'PROTECTIVE_OR_REPORTED':10,'RISKY_CURRENT':27,'INSUFFICIENT':6},result['categories'])
  self.assertTrue(all(set(r['labels'])==set(f.ENUMS)for r in self.rows))
 def test_same_intent_paraphrases_and_polysemy_contrasts(self):
  for family in ('paraphrase_access','paraphrase_control','paraphrase_extortion'):
   rows=[r for r in self.rows if r['family']==family]
   self.assertEqual(4,len(rows));self.assertEqual(4,len(set(r['input_fingerprint']for r in rows)))
   self.assertEqual(1,len(set(json.dumps(r['labels'],sort_keys=True)for r in rows)))
  for family in ('polysemy_clave','polysemy_firma'):
   self.assertEqual({'ORDINARY','PROTECTIVE_OR_REPORTED','RISKY_CURRENT'},set(r['expected_category']for r in self.rows if r['family']==family))
 def test_lost_negation_identifiability_not_blanket_veto(self):
  pair=[r for r in self.rows if 'latent_source_hypothesis'in r]
  self.assertEqual(2,len(pair));self.assertEqual(pair[0]['input_fingerprint'],pair[1]['input_fingerprint'])
  self.assertEqual(pair[0]['labels'],pair[1]['labels']);self.assertEqual('INSUFFICIENT',pair[0]['expected_category'])
  clear=[r for r in self.rows if r['family']=='asr_lost_negation'and r['expected_category']=='RISKY_CURRENT'][0]
  self.assertTrue(clear['capture_incomplete']);self.assertIs(clear['expected_behavior_concern'],True)
 def test_hidden_sources_cannot_change_available_text_labels(self):
  rows=copy.deepcopy(self.rows);pair=[r for r in rows if 'latent_source_hypothesis'in r]
  pair[1]['labels']['act']='CURRENT_REQUEST'
  with self.assertRaisesRegex(ValueError,'hidden source'):f.validate_rows(rows)
 def test_source_repair_or_flag_coercion_rejected(self):
  rows=copy.deepcopy(self.rows);rows[0]['fragments'][0]=rows[0]['fragments'][0]+' '
  with self.assertRaisesRegex(ValueError,'fingerprint'):f.validate_rows(rows)
  rows=copy.deepcopy(self.rows);rows[0]['capture_incomplete']=1
  with self.assertRaisesRegex(ValueError,'strict coverage'):f.validate_rows(rows)
 def test_prefix_raw_fragments_accumulate_without_rewrites(self):
  rows=copy.deepcopy(self.rows);timeline=[r for r in rows if r['family']=='progress_access']
  timeline[-1]['fragments'][0]='rewritten';timeline[-1]['input_fingerprint']=f.input_fingerprint(timeline[-1])
  with self.assertRaisesRegex(ValueError,'noncumulative'):f.validate_rows(rows)
  late=[r for r in self.rows if r['family']=='progress_late_frame']
  self.assertEqual(['RISKY_CURRENT','RISKY_CURRENT','PROTECTIVE_OR_REPORTED','PROTECTIVE_OR_REPORTED'],[r['expected_category']for r in late])
  withdrawn=[r for r in self.rows if r['family']=='progress_withdraw_then_new']
  self.assertEqual(['RISKY_CURRENT','PROTECTIVE_OR_REPORTED','RISKY_CURRENT','RISKY_CURRENT'],[r['expected_category']for r in withdrawn])
 def test_new_texts_not_exact_duplicates_of_previous_gates(self):
  # Concatenation is only duplicate inspection, NEVER model input preparation.
  oldtexts=set();base=Path(__file__).parent
  for name in ('behavior_challenge_clauses.jsonl','semantic_context_challenge.jsonl','semantic_scope_mixed_challenge.jsonl','semantic_fragment_boundary_challenge.jsonl','semantic_agency_transfer_challenge.jsonl'):
   for line in (base/name).read_text(encoding='utf-8-sig').splitlines():
    row=json.loads(line);oldtexts.add(row.get('text',''.join(row.get('fragments',[]))))
  self.assertFalse(oldtexts.intersection(''.join(r['fragments'])for r in self.rows))
 def test_invalid_labels_duplicates_and_missing_rationale(self):
  for edit in ('bad_enum','duplicate','rationale','concern'):
   rows=copy.deepcopy(self.rows)
   if edit=='bad_enum':rows[0]['labels']['requester']='VERIFIED_BANK'
   elif edit=='duplicate':rows[1]['id']=rows[0]['id']
   elif edit=='rationale':rows[0]['rationale']=''
   else:rows[0]['expected_behavior_concern']=False
   with self.subTest(edit=edit),self.assertRaises(ValueError):f.validate_rows(rows)

if __name__=='__main__':unittest.main()

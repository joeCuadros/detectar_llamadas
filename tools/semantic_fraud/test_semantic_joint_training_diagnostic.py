import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import semantic_joint_training_diagnostic as d
import semantic_joint_encoder_probe as p

class DiagnosticTest(unittest.TestCase):
 def test_go_denied_before_load(self):
  with patch.object(d,'final_identity')as identity:
   with self.assertRaisesRegex(RuntimeError,'GO'):d.run('x','x','x')
   identity.assert_not_called()
 def test_bad_checkpoint_bytes_denied(self):
  with tempfile.TemporaryDirectory()as path:
   root=Path(path);(root/'terminal-receipt.json').write_bytes(b'{}');(root/'final-last2-experiment.pt').write_bytes(b'x')
   with self.assertRaisesRegex(ValueError,'bytes mismatch'):d.final_identity(root)
 def test_schema_denied_before_tensor_load(self):
  with self.assertRaisesRegex(ValueError,'schema'):d.restore_state(None,{'anything':1})
 def test_unknown_mask_and_modalities_separate(self):
  rows=[{'id':'a','targets':{'concern_target':0,'concern_loss_mask':0,'modality_target':5},'hypothesis':p.hypothesis_from_heads(1,0)},{'id':'b','targets':{'concern_target':1,'concern_loss_mask':1,'modality_target':0},'hypothesis':p.hypothesis_from_heads(1,1)}]
  out=d.summarize(rows);self.assertEqual({'TP':1,'FP':0,'FN':0,'TN':0},out['concern_unmasked']);self.assertEqual(['a'],out['masked_concern_ids']);self.assertEqual(['b'],out['head_conflicts']);self.assertEqual(0,out['modality_correct'])
 def test_restore_fake_state_strict_shapes(self):
  import torch
  from types import SimpleNamespace
  layers=torch.nn.ModuleList([torch.nn.Linear(2,2)for _ in range(12)]);module=SimpleNamespace(encoder=SimpleNamespace(encoder=SimpleNamespace(layer=layers)),concern=torch.nn.Linear(2,2),modality=torch.nn.Linear(2,6))
  state={'last_two_blocks':{str(i):layers[i].state_dict()for i in (10,11)},'concern':module.concern.state_dict(),'modality':module.modality.state_dict(),'last2_receipt_sha256':d.LAST2_RECEIPT_SHA};d.restore_state(module,state)
  state['concern']={'weight':torch.zeros(1,1),'bias':torch.zeros(2)}
  with self.assertRaisesRegex(ValueError,'shape'):d.restore_state(module,state)

if __name__=='__main__':unittest.main()

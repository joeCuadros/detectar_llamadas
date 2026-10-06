"""Source-contract guardrails; not a replacement for device concurrency tests."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[2]
class TransportRegression(unittest.TestCase):
    def test_offline_wire_drop_does_not_reset_source_frontend(self):
        source = (ROOT/'firmware/main/firmware.c').read_text()
        mel = source.split('if(received&&(!gate.connected||!same_peer||block.peer_epoch!=peer_epoch)) {',1)[1].split('\n            }',1)[0]
        shadow = source.split('if(!gate.connected||!same_peer||vad.peer_epoch!=peer_epoch){',1)[1].split('}else{',1)[0]
        self.assertNotIn('whisper_transport_invalidate(', mel)
        self.assertNotIn('vad_shadow_invalidate(', shadow)
        self.assertIn('offline+=block.frames*80*2', mel)
        self.assertIn('mel_eos_offline',mel)
        self.assertIn('vad_eos_offline',shadow)
    def test_security_guardrails_remain_on_actual_flight(self):
        source=(ROOT/'firmware/main/firmware.c').read_text()
        self.assertIn('s_hfp_peer_valid && s_hfp_peer_epoch == packet_peer_epoch',source)
        self.assertIn('memcmp(s_peer_bda, s_spp_peer_bda, ESP_BD_ADDR_LEN)',source)
        self.assertIn('never append a new header to a partial frame',source)
        self.assertIn('if (total && (!gate.connected || gate.epoch != packet_epoch))',source)
    def test_bounded_coalescing_30ms(self):
        source=(ROOT/'firmware/main/vad_shadow.c').read_text()
        self.assertIn('elapsed>=pdMS_TO_TICKS(30)',source)
        self.assertIn('audio_frame_append(&raw.frame,&next.frame)',source)
        self.assertNotIn('pdMS_TO_TICKS(15)',source)
    def test_source_end_snapshot_before_identity_invalidation(self):
        source=(ROOT/'firmware/main/firmware.c').read_text()
        block=source.split('if (param->conn_stat.state == ESP_HF_CLIENT_CONNECTION_STATE_DISCONNECTED) {',1)[1].split('\n        }',1)[0]
        self.assertLess(block.index('audio_end_transition('),block.index('++s_hfp_peer_epoch'))
        self.assertIn('queue_source_end(&end,"HFP_DISCONNECTED")',block)
if __name__=='__main__':unittest.main()

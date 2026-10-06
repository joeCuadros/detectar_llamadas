import unittest
import numpy as np
from vad_adpcm_compatibility_probe import encode,decode,packet,unpack,stream,golden,validate_stream

class CompatibilityTests(unittest.TestCase):
    def test_golden_and_independent_blocks(self):
        for row in golden()['vectors']:
            payload=bytes.fromhex(row['payload_hex'])
            self.assertEqual(decode(payload,len(row['input_pcm'])).tolist(),row['decoded_pcm'])
            self.assertEqual(unpack(bytes.fromhex(row['wire_hex']))[1].tolist(),row['decoded_pcm'])
        samples=np.arange(721,dtype='<i2')*30
        packets,decoded=stream(samples)
        isolated=[unpack(w)[1] for w in packets[:-1]]
        np.testing.assert_array_equal(decoded,np.concatenate(isolated))
        self.assertEqual(unpack(packets[-1])[0]['offset'],len(samples))
        self.assertEqual(len(decoded),len(samples))

    def test_malformed_state_padding_and_count(self):
        p,_=encode([100,-100])
        for bad in (p[:2]+bytes([89,0])+p[4:],p[:3]+b'\1'+p[4:],p[:-1]+bytes([p[-1]|240]),p[:-1]):
            with self.assertRaises(ValueError):decode(bad,2)
        for count in (0,241):
            with self.assertRaises(ValueError):decode(p,count)

    def test_wire_crc_truncation_and_contract(self):
        p,_=encode([1,2,3]);w=packet(p,3,80)
        for bad in (w[:-1],w[:20],w[:33]+bytes([w[33]^1])+w[34:],b'PCM1'+w[4:]):
            with self.assertRaises(ValueError):unpack(bad)
        with self.assertRaises(ValueError):unpack(packet(p,3,0,flags=1))
        self.assertEqual(unpack(packet(b'',0,240,flags=1))[0]['flags'],1)

    def test_silence_zero_error_and_odd_nibbles(self):
        for count in (1,2,3,239,240):
            p,index=encode(np.zeros(count,dtype='<i2'))
            self.assertEqual(len(p),4+count//2)
            np.testing.assert_array_equal(decode(p,count),np.zeros(count,dtype='<i2'))
            self.assertEqual(index,0)

    def test_stream_gaps_eos_identity(self):
        wires,decoded=stream(np.arange(500,dtype='<i2'))
        np.testing.assert_array_equal(validate_stream(wires,88,7,500),decoded)
        for bad in (wires[:-1],wires[1:],wires+wires[-1:],list(reversed(wires))):
            with self.assertRaises(ValueError):validate_stream(bad,88,7,500)
        with self.assertRaises(ValueError):validate_stream(wires,88,8,500)

    def test_alternate_block_patterns(self):
        source=np.arange(577,dtype='<i2')*50
        for block in (60,120,240):
            wires,pcm=stream(source,block_size=block)
            np.testing.assert_array_equal(validate_stream(wires,88,7,len(source)),pcm)
            self.assertEqual(len(pcm),len(source))
        with self.assertRaises(ValueError):stream(source,block_size=256)

if __name__=='__main__':unittest.main()

import importlib.util, pathlib, tempfile, struct, binascii, unittest
spec=importlib.util.spec_from_file_location('collector',pathlib.Path(__file__).with_name('capture_audio_reference.py'));m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
def record(seq,offset,payload=b'\x01\x02'*60,kind=0):
    raw=m.HEADER.pack(b'REF1',123,1,2,offset,len(payload),kind,0,seq)+payload
    return b'@REF1 '+(raw+struct.pack('<I',binascii.crc32(raw)&0xffffffff)).hex().encode()+b'\n'
class Tests(unittest.TestCase):
    def test_fresh_directory_and_bounded_lines(self):
        with tempfile.TemporaryDirectory() as d:
            c=m.Collector(d);c.feed(b'@REF1 '+b'0'*10000);self.assertEqual(c.bad,1)
            pathlib.Path(d,'original.txt').write_text('keep')
            with self.assertRaises(ValueError):m.Collector(d)
            self.assertEqual(pathlib.Path(d,'original.txt').read_text(),'keep')
    def test_contiguous_eos(self):
        with tempfile.TemporaryDirectory() as d:
            c=m.Collector(d);c.feed(record(0,0));c.feed(record(1,60));c.feed(record(2,120,b'',1));j=c.finish();s=j['sessions']['0000007b-1-2'];self.assertTrue(s['eos']);self.assertEqual(s['segments'][0]['bytes'],240);self.assertEqual(len(s['segments']),1)
    def test_gap_order_no_fill(self):
        with tempfile.TemporaryDirectory() as d:
            c=m.Collector(d);c.feed(record(0,0));c.feed(record(2,120));c.feed(record(3,60));j=c.finish();s=j['sessions']['0000007b-1-2'];self.assertEqual(len(s['segments']),3);self.assertEqual(sum(x['bytes'] for x in s['segments']),360);self.assertFalse(j['gaps_filled'])
    def test_crc_truncation(self):
        with tempfile.TemporaryDirectory() as d:
            c=m.Collector(d);r=record(0,0);c.feed(r[:-4]);c.feed(r.replace(b'@REF1 52',b'@REF1 53'))
            bad=bytearray(r);bad[70]=ord('f');c.feed(bytes(bad))
            self.assertEqual(c.bad,3);self.assertEqual(c.records,0)
    def test_late_data_after_eos_incomplete(self):
        with tempfile.TemporaryDirectory() as d:
            c=m.Collector(d);c.feed(record(0,0,b'',1));c.feed(record(1,0));j=c.finish()
            self.assertFalse(j['sessions']['0000007b-1-2']['complete'])
    def test_missing_tail_stop(self):
        with tempfile.TemporaryDirectory() as d:
            c=m.Collector(d);c.feed(record(0,0));c.feed(record(1,90,b'',1));c.feed(record(2,90,b'',2));j=c.finish();s=j['sessions']['0000007b-1-2'];self.assertTrue(s['stopped']);self.assertTrue(any(r['event']=='missing_tail' for r in s['records']))
if __name__=='__main__':unittest.main()

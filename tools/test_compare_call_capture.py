"""Local reproducible gates: python -m unittest discover -s tools -p 'test_compare_call_capture.py'."""
import importlib.util
import json
from pathlib import Path
import struct
import tempfile
import unittest
import zlib

import numpy as np

spec = importlib.util.spec_from_file_location('compare_call_capture', Path(__file__).with_name('compare_call_capture.py'))
c = importlib.util.module_from_spec(spec)
spec.loader.exec_module(c)


def packet(q, offset, flags, codec=1, boot=17, session=7, profile=1):
    payload = b'' if q is None else q.tobytes() if codec == 1 else c.benchmark.encode(q) if codec == 2 else c.benchmark.rice_encode(q)
    prefix = struct.pack('<4sIIIHHHBBHH', b'MEL1', boot, session, offset, 8000,
                         0 if q is None else len(q), len(payload), codec, 80, flags, profile)
    return prefix + struct.pack('<I', zlib.crc32(prefix+payload)) + payload


class ComparatorTests(unittest.TestCase):
    def test_codecs_and_partial_source_tail(self):
        q = np.arange(640, dtype=np.uint8).reshape(8,80)
        for codec in (1,2,3):
            wire=packet(q,0,4,codec)+packet(None,659,1)
            actual,eos,n=c.parse_wire(wire,17,7)
            self.assertTrue(np.array_equal(q,actual));self.assertEqual(eos,659);self.assertEqual(n,2)

    def test_strict_wire_refusals(self):
        q=np.zeros((8,80),np.uint8)
        a=packet(q,0,4);e=packet(None,640,1)
        bad=[a[:-1]+bytes([a[-1]^1])+e, packet(q,80,4)+packet(None,720,1),
             packet(q,0,4,profile=2)+e, packet(q,0,4,boot=18)+e,
             a, a+e+e, packet(q,0,0)+e, a+packet(q,640,4)+packet(None,1280,1),
             a+packet(None,720,1)]
        for wire in bad:
            with self.subTest(wire=wire[:32]):
                with self.assertRaises(ValueError):c.parse_wire(wire,17,7)

    def fixture(self, base, pcm, q):
        (base/'source.pcm').write_bytes(pcm.astype('<i2').tobytes())
        records=[{'event':'pcm','offset':s,'samples':min(240,len(pcm)-s),'crc_ok':True} for s in range(0,len(pcm),240)]
        state={'boot_id':17,'session':7,'complete':True,'eos':True,'stopped':False,
               'drops':0,'first_drop_counter':0,'drop_counter_delta':0,'source_end':len(pcm),
               'records':records,'segments':[{'start':0,'end':len(pcm),'bytes':len(pcm)*2,'path':'source.pcm'}]}
        manifest={'format':'REF1-PCM8k','bad_records':0,'control_drops':0,'capture_error':None,'gaps_filled':False,'sessions':{'test':state}}
        wire=b''.join(packet(q[s:s+8],s*80,4 if s==0 else 0,3) for s in range(0,len(q),8))+packet(None,len(pcm),1)
        packets=(len(q)+7)//8+1
        meta={'format':'MEL1','boot':17,'session':7,'first_source_offset':0,'last_source_offset':len(pcm),
              'received_packets':packets,'accepted_packets':packets,'written_packets':packets,'written_bytes':len(wire),
              'received_frames':len(q),'writer_drops':0,'eos_drops':0,'errors':0,'source_gaps':0,'cap_reached':False,
              'eos_received':True,'eos_written':True,'initial_partial':False,'incomplete':False,'final':True}
        (base/'manifest.json').write_text(json.dumps(manifest));(base/'metadata.json').write_text(json.dumps(meta));(base/'wire.mel1').write_bytes(wire)
        return manifest,meta

    def test_complete_frontend_and_window_boundary(self):
        # Deliberately >30 s with impulse at chunk boundary: reflection/reset
        # mistakes in the reference's bounded STFT must be caught.
        asset=c.ROOT/'firmware/build/whisper-feature-benchmark/mel_filters.npz'
        if not asset.exists():self.skipTest('pinned official mel asset not locally present')
        filters=np.load(asset,allow_pickle=False)['mel_80'].astype(np.float32)
        pcm=np.zeros(240329,np.int16);pcm[239999:240002]=[10000,-20000,10000]
        q=c.benchmark.quantize(c.benchmark.logs(pcm,filters))
        with tempfile.TemporaryDirectory() as d:
            base=Path(d);self.fixture(base,pcm,q)
            report=c.compare(base/'manifest.json',base/'wire.mel1',base/'metadata.json',base/'out')
            self.assertTrue(report['complete_comparison'],report)
            self.assertEqual(report['q8_match_fraction'],1)
            self.assertLessEqual(report['ideal_q8_normalized_error']['max_abs'],1/128+1e-6)
            self.assertEqual(len(report['windows']),2)
            self.assertEqual((base/'out/received.q8').read_bytes(),q.tobytes())
            for w in report['windows']:
                self.assertEqual((base/'out'/w['received']).stat().st_size,80*3000*4)
                self.assertEqual((base/'out'/w['reference_float']).stat().st_size,80*3000*4)

    def test_incomplete_recorder_metadata_refuses_and_no_replay(self):
        pcm=np.zeros(640,np.int16);q=np.zeros((8,80),np.uint8)
        for change in ('drops','gap','start','eos','segment','session','metadata','count'):
            with tempfile.TemporaryDirectory() as d:
                base=Path(d);manifest,meta=self.fixture(base,pcm,q);s=manifest['sessions']['test']
                if change=='drops':s['drops']=1
                if change=='gap':s['records'].append({'event':'sequence_gap'})
                if change=='start':s['segments'][0]['start']=80
                if change=='eos':s['eos']=False
                if change=='segment':s['segments'].append(s['segments'][0])
                if change=='session':s['session']=8
                if change=='metadata':meta['incomplete']=True
                if change=='count':meta['written_packets']+=1
                (base/'manifest.json').write_text(json.dumps(manifest));(base/'metadata.json').write_text(json.dumps(meta))
                report=c.compare(base/'manifest.json',base/'wire.mel1',base/'metadata.json',base/'out')
                self.assertFalse(report['complete_comparison']);self.assertIn('refusal',report)
                self.assertEqual([p.name for p in (base/'out').iterdir()],['metrics.json'])

    def test_shared_spanish_smoke_fixture(self):
        fixture=c.ROOT/'firmware/build/whisper-smoke'
        paths=[fixture/n for n in ('reference-es-8k.pcm','frames.q8','stream.mel1')]
        if not all(p.exists() for p in paths):self.skipTest('shared smoke fixture not locally present')
        pcm=np.frombuffer(paths[0].read_bytes(),'<i2');q=np.frombuffer(paths[1].read_bytes(),np.uint8).reshape(-1,80)
        wire=paths[2].read_bytes();boot,session=struct.unpack_from('<II',wire,4)
        actual,eos,packets=c.parse_wire(wire,boot,session)
        self.assertTrue(np.array_equal(actual,q));self.assertEqual(eos,len(pcm))
        with tempfile.TemporaryDirectory() as d:
            base=Path(d);manifest,meta=self.fixture(base,pcm,q)
            manifest['sessions']['test']['boot_id']=boot;manifest['sessions']['test']['session']=session
            meta.update(boot=boot,session=session,written_bytes=len(wire),received_packets=packets,accepted_packets=packets,written_packets=packets)
            (base/'manifest.json').write_text(json.dumps(manifest));(base/'metadata.json').write_text(json.dumps(meta));(base/'wire.mel1').write_bytes(wire)
            report=c.compare(base/'manifest.json',base/'wire.mel1',base/'metadata.json',base/'out')
            self.assertTrue(report['complete_comparison'],report);self.assertEqual(report['q8_match_fraction'],1)
            self.assertLessEqual(report['ideal_q8_normalized_error']['max_abs'],1/128+1e-6)
            self.assertEqual(report['received_vs_float_normalized_error'],
                             {k:report['ideal_q8_normalized_error'][k] for k in ('max_abs','rmse')})

    def test_size_and_output_guards(self):
        with tempfile.TemporaryDirectory() as d:
            base=Path(d)
            with (base/'large').open('wb') as f:f.truncate(c.CAP+1)
            with self.assertRaisesRegex(ValueError,'32 MiB'):c.bounded(base/'large')
            (base/'out').mkdir();(base/'out/keep').write_text('preserve')
            with self.assertRaisesRegex(ValueError,'empty'):c.compare('missing','missing','missing',base/'out')
            self.assertEqual((base/'out/keep').read_text(),'preserve')


if __name__=='__main__':unittest.main()

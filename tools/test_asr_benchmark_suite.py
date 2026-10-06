import tempfile
import unittest
from pathlib import Path
import numpy as np
import asr_benchmark_suite as s


class SuiteTests(unittest.TestCase):
    def test_standard_metrics_and_numbers(self):
        exact=s.score('No solicito dinero.','no solicito dinero')
        self.assertEqual(exact['wer'],0);self.assertEqual(exact['cer'],0)
        numeric=s.score('cuatro siete dos nueve','4729')
        self.assertGreater(numeric['wer'],0);self.assertEqual(numeric['numbers_equivalent_wer'],0)
        missing=s.score('No necesito su código.','Necesito su código')
        self.assertEqual(missing['negation_missing_tokens'],['no']);self.assertEqual(missing['wer'],.25)

    def test_edit_distance(self):
        self.assertEqual(s.edit_distance([],['a']),1)
        self.assertEqual(s.edit_distance(['a','b'],['a','c','d']),2)
        self.assertEqual(s.edit_distance('gato','pato'),1)

    def test_negative_controls_no_undefined_division(self):
        quiet=s.score('','');self.assertIsNone(quiet['wer']);self.assertIsNone(quiet['cer']);self.assertEqual(quiet['false_word_count'],0)
        noisy=s.score('','Gracias por ver el video');self.assertEqual(noisy['false_word_count'],5);self.assertTrue(noisy['false_positive_text'])
        self.assertIsNone(noisy['wer'])
        manifest={'fixtures':[{'id':'quiet','reference':'','label_status':'known_synthetic_text','real_frames':500,'duration_seconds':5}]}
        run={'fixture_id':'quiet','hypothesis':'','complete':True,'truncated':False,'failed':False,'real_frames':500,'model':'base','model_sha256':'hash','decode':'beam','frontend':'profile1','device':'host'}
        report=s.evaluate(manifest,[run]);self.assertEqual(report['groups'],{})
        self.assertTrue(report['rows'][0]['valid']);self.assertEqual(report['rows'][0]['false_word_count'],0)

    def test_truncation_missing_frames_unlabeled_and_rtf(self):
        manifest={'fixtures':[{'id':'x','reference':'No solicito dinero','label_status':'known_synthetic_text','real_frames':200,'duration_seconds':2,'complete':True,'truncated':False}],
                  'unlabeled_real_artifacts':[{'id':'real','reference':None}]}
        run={'fixture_id':'x','hypothesis':'No solicito dinero','complete':True,'truncated':False,'failed':False,'real_frames':200,'model':'base','model_sha256':'abc','decode':'beam5','frontend':'profile1q8','device':'host','inference_seconds':1}
        r=s.evaluate(manifest,[run]);self.assertEqual(r['rows'][0]['wer'],0);self.assertEqual(r['rows'][0]['rtf'],.5)
        for patch in ({'truncated':True},{'complete':False},{'failed':True},{'real_frames':199},{'model_sha256':None}):
            bad=s.evaluate(manifest,[{**run,**patch}])['rows'][0]
            self.assertFalse(bad['valid']);self.assertNotIn('wer',bad)
        real=s.evaluate(manifest,[{**run,'fixture_id':'real','input_duration_seconds':2}])['rows'][0]
        self.assertTrue(real['valid']);self.assertFalse(real['accuracy_scored']);self.assertNotIn('wer',real)

    def test_fixture_no_truncation_and_matrix_shape(self):
        filters,_=s.load_filters()
        with tempfile.TemporaryDirectory() as d:
            base=Path(d)/'fixtures';base.mkdir()
            pcm=np.rint(3000*np.sin(np.arange(32000)*2*np.pi*350/16000)).astype(np.int16)
            fixture=s.emit_fixture(base,'tone',pcm,None,['unlabeled'],filters)
            self.assertEqual(fixture['real_frames'],200)
            self.assertEqual((base/'tone/q8.mel.f32').stat().st_size,960000)
            self.assertEqual(fixture['label_status'],'UNLABELED')
            self.assertLessEqual(fixture['ideal_q8_normalized_maxerror'],1/128+1e-6)
            with self.assertRaisesRegex(ValueError,'duration'):
                s.emit_fixture(base,'long',np.zeros(s.MAX_SAMPLES+1,np.int16),'text',[],filters)

    def test_experimental128_direct_same_pcm_projection(self):
        filters,_=s.load_filters()
        with np.load(s.c.ROOT/'firmware/build/whisper-feature-benchmark/mel_filters.npz',allow_pickle=False) as asset:
            if 'mel_128' not in asset.files:self.skipTest('Pinned local asset has no128 filters')
            f128=asset['mel_128'].astype(np.float32)
        with tempfile.TemporaryDirectory() as d:
            base=Path(d)/'fixtures';base.mkdir();pcm=np.arange(8000,dtype=np.int16)
            fixture=s.emit_fixture(base,'direct128',pcm,'prueba',[],filters,filters128=f128)
            pcm8=np.fromfile(base/'direct128/source8.pcm','<i2')
            direct=s.c.benchmark.logs(pcm8,f128).astype('<f4').tobytes()
            self.assertEqual((base/'direct128/experimental128.raw-logmel.f32').read_bytes(),direct)
            self.assertEqual((base/'direct128/experimental128.float.mel.f32').stat().st_size,128*3000*4)
            self.assertFalse(fixture['experimental128']['live_wire_compatible'])


if __name__=='__main__':unittest.main()

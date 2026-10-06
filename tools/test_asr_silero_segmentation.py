import unittest
import numpy as np
from asr_silero_segmentation import Silero, decisions, aligned_flags, CHUNK
from asr_segmentation_probe import plan, matrix

class Fake:
    def reset(self): self.chunks=[]
    def step(self,x): self.chunks.append(x.copy());return 0.6

class SileroTests(unittest.TestCase):
    def test_invalid_step_chunks(self):
        model=Silero.__new__(Silero);model.reset()
        for chunk in [np.zeros(255,np.float32),np.zeros(256,np.float64),np.full(256,np.nan,np.float32)]:
            with self.assertRaises(ValueError):model.step(chunk)

    def test_actual_state_context_reset_deterministic(self):
        class Session:
            def run(self,unused,inputs):
                assert inputs['input'].shape==(1,288)
                assert inputs['state'].shape==(2,1,128)
                assert inputs['sr'].dtype==np.int64 and inputs['sr'].shape==()
                p=float(inputs['state'][0,0,0])+.1
                return np.array([[p]],np.float32),np.full((2,1,128),p,np.float32)
        model=Silero.__new__(Silero);model.session=Session();model.reset()
        pcm=np.full(700,1000,dtype='<i2')
        a=decisions(pcm,model);b=decisions(pcm,model)
        self.assertEqual(a,b)
        self.assertAlmostEqual(a[0]['score_uncalibrated'],.1,places=6)

    def test_reset_normalization_context_independent_file_and_eos(self):
        fake=Fake();pcm=np.full(300,-32768,dtype='<i2')
        rows=decisions(pcm,fake)
        self.assertEqual(len(rows),2)
        self.assertEqual(rows[-1]['source_end_sample'],300)
        self.assertEqual(rows[-1]['vad_only_eos_zero_samples'],212)
        self.assertTrue((fake.chunks[0]==-1).all())
        self.assertTrue((fake.chunks[1][44:]==0).all())
        decisions(np.zeros(1,dtype='<i2'),fake)
        self.assertEqual(len(fake.chunks),1)

    def test_conservative_align_short_positive_no_min250(self):
        rows=[{'source_start_sample':0,'source_end_sample':256,'score_uncalibrated':0.1},
              {'source_start_sample':256,'source_end_sample':512,'score_uncalibrated':0.6},
              {'source_start_sample':512,'source_end_sample':600,'score_uncalibrated':0.1}]
        flags=aligned_flags(rows,600,0.5)
        self.assertEqual([i for i,x in enumerate(flags) if x],[3,4,5,6])
        p=plan(flags,600)
        self.assertEqual(p['positive_frames_omitted'],0)
        self.assertEqual(p['spans'][0]['source_end_sample'],600)
        self.assertEqual(p['spans'][0]['source_end_frame'],7)

    def test_threshold_monotonic_and_silence(self):
        rows=decisions(np.zeros(256,dtype='<i2'),Fake())
        self.assertTrue(any(aligned_flags(rows,256,0.3)))
        self.assertFalse(any(aligned_flags(rows,256,0.7)))
        self.assertEqual(aligned_flags([],0,0.5),[])
        zero=[{'source_start_sample':0,'source_end_sample':256,'score_uncalibrated':0.0}]
        self.assertEqual(plan(aligned_flags(zero,256,.3),256)['spans'],[])

    def test_whole_source_matrix_and_partial_tail_no_feature_invention(self):
        rows=decisions(np.zeros(601,dtype='<i2'),Fake())
        p=plan(aligned_flags(rows,601,.5),601)
        span=p['spans'][0]
        self.assertEqual(span['source_end_sample'],601)
        self.assertEqual(span['source_end_frame'],7)
        self.assertEqual(span['unrepresented_partial_tail_samples'],41)
        q=np.arange(7*80,dtype=np.uint8).reshape(7,80);original=q.copy()
        result=np.frombuffer(matrix(q,span),'<f4').reshape(80,3000)
        raw=np.full((3000,80),-10,np.float32);raw[:7]=q.astype(np.float32)/16-10
        expected=((np.maximum(raw,float(raw.max())-8)+4)/4).T
        np.testing.assert_array_equal(result,expected)
        np.testing.assert_array_equal(q,original)

    def test_invalid_timeline_and_types(self):
        with self.assertRaises(ValueError):decisions(np.zeros(256,np.float32),Fake())
        with self.assertRaises(ValueError):aligned_flags([],256,0.5)
        with self.assertRaises(ValueError):aligned_flags([],0,1.1)
        with self.assertRaises(ValueError):aligned_flags([{'source_start_sample':1,'source_end_sample':2,'score_uncalibrated':.5}],2,.5)

if __name__=='__main__':unittest.main()

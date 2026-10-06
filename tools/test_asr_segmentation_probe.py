import unittest
import numpy as np
from asr_segmentation_probe import Config, Segmenter, plan, matrix, feature_flags, web_flags, coalesce

class SegmentationTests(unittest.TestCase):
    def test_silence_eos(self):
        self.assertEqual(plan([False]*500,40000)['spans'],[])

    def test_first_frame_and_eos(self):
        p=plan([True]+[False]*9,800)
        self.assertEqual(p['spans'][0]['source_start_sample'],0)
        self.assertEqual(p['spans'][0]['source_end_sample'],800)
        self.assertEqual(p['positive_frames_omitted'],0)

    def test_short_positive_negation_preserved_not_semantic_guarantee(self):
        flags=[False]*200+[True]+[False]*200
        p=plan(flags,len(flags)*80)
        self.assertEqual(p['spans'][0]['source_start_frame'],120)
        self.assertEqual(p['spans'][0]['source_end_frame'],261)
        self.assertEqual(p['positive_frames_omitted'],0)
        self.assertEqual(plan([False]*401,32080)['spans'],[])

    def test_pause_merge_and_long_gap(self):
        flags=[True]*10+[False]*70+[True]*10+[False]*200+[True]*10
        p=plan(flags,len(flags)*80)
        self.assertEqual(len(p['spans']),2)
        self.assertEqual(p['positive_frames_omitted'],0)

    def test_continuous_max_overlap_coverage(self):
        p=plan([True]*6500,520000)
        self.assertEqual(p['covered_samples'],520000)
        self.assertEqual(p['positive_frames_omitted'],0)
        self.assertGreater(p['duplicate_frames'],0)
        self.assertTrue(all(s['source_end_sample']-s['source_start_sample']<=240000 for s in p['spans']))

    def test_partial_tail_explicit(self):
        p=plan([True]*2,100)
        self.assertEqual(p['spans'][0]['source_end_sample'],100)
        self.assertEqual(p['spans'][0]['source_end_frame'],1)
        self.assertEqual(p['spans'][0]['unrepresented_partial_tail_samples'],20)

    def test_coalescing_adjacent_overlap_gap_keeps_source(self):
        def s(a,b): return {'source_start_sample':a*80,'source_end_sample':b*80}
        result=coalesce([s(0,100),s(100,150),s(140,170),s(200,240)],240*80)
        self.assertEqual([(x['source_start_frame'],x['source_end_frame']) for x in result],[(0,240)])
        # The 30-frame bridge remains ORIGINAL source, not zero-filled/stitched.
        self.assertEqual(result[0]['source_end_sample'],19200)
        result=coalesce([s(0,100),s(131,140)],140*80)
        self.assertEqual(len(result),2)
        self.assertFalse(any(x['overlaps_previous'] for x in result))

    def test_coalescing_max_overlap_marked_not_auto_aggregate(self):
        spans=[{'source_start_sample':0,'source_end_sample':240000},
               {'source_start_sample':235200,'source_end_sample':300000}]
        result=coalesce(spans,300000)
        self.assertEqual(len(result),2)
        self.assertTrue(result[1]['overlaps_previous'])
        self.assertEqual(result[1]['unique_commit_start_sample'],240000)
        self.assertEqual(result[1]['unique_commit_end_sample'],300000)
        self.assertEqual(result[-1]['source_end_sample'],300000)

    def test_bad_config_frame_and_flush(self):
        for c in [Config(max_frames=3001),Config(overlap_frames=3000),Config(pre_frames=81),Config(post_frames=-1)]:
            with self.assertRaises(ValueError): c.validate()
        with self.assertRaises(ValueError): plan([True],160)
        s=Segmenter();s.push(True);self.assertEqual(s.flush(),s.flush())
        with self.assertRaises(ValueError):s.push(True)

    def test_matrix_whole_source_slice_normalization(self):
        q=np.full((400,80),64,np.uint8);q[200,3]=128
        p=plan([False]*200+[True]+[False]*199,32000)
        span=p['spans'][0]; data=matrix(q,span)
        a=np.frombuffer(data,'<f4').reshape(80,3000)
        self.assertEqual(a[3,200-span['source_start_frame']],0.5)
        self.assertEqual(len(data),960000)
        self.assertEqual(q[200,3],128)

    def test_controls_activity_not_tone_filter(self):
        q=np.zeros((500,80),np.uint8)
        self.assertFalse(any(feature_flags(q,40000)))
        q[:,3]=100 # Tone-like band intentionally retained, not claimed speech.
        self.assertTrue(all(feature_flags(q,40000)))
        pcm=np.zeros(40000,np.int16)
        for mode in range(4):
            self.assertFalse(any(web_flags(pcm,mode)))
        t=np.arange(40000)/8000
        ring=(12000*np.sin(2*np.pi*440*t)).astype(np.int16)
        noise=np.random.default_rng(7).integers(-3000,3001,40000,dtype=np.int16)
        for control in (ring,noise):
            for mode in range(4):
                p=plan(web_flags(control,mode),len(control))
                self.assertEqual(p['positive_frames_omitted'],0)

if __name__=='__main__':unittest.main()

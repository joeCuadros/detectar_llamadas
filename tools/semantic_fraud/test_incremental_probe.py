import json
from pathlib import Path
import unittest
from incremental_probe import IncrementalProbe, LABELS

def score(text):
    labels={'REQUEST_CREDENTIAL'} if 'solicitud' in text else set()
    return {k:float(k in labels) for k in LABELS}
def event(text='solicitud',start=0,end=10,revision=0,**kw):
    return dict(operation='upsert',session='a',generation=0,source='remote',start=start,end=end,revision=revision,status='final',text=text,**kw)
class ProbeTests(unittest.TestCase):
    def setUp(self): self.p=IncrementalProbe(score,lambda text:len(text.split())+2)
    def test_revision_replaces_without_double_count(self):
        self.p.apply(event())
        r=self.p.apply(event('consejo',revision=1))
        self.assertEqual(r['active_segments'],1);self.assertFalse(r['current_candidates'])
    def test_old_revision_ignored(self):
        self.p.apply(event('consejo',revision=1))
        self.assertEqual(self.p.apply(event())['operation'],'ignored_old_revision')
    def test_retract_tombstone(self):
        self.p.apply(event())
        r=self.p.apply(dict(operation='retract',session='a',generation=0,source='remote',start=0,end=10,revision=1))
        self.assertFalse(r['current_candidates']);self.assertEqual(self.p.apply(event())['active_segments'],0)
    def test_reset_no_old_revival(self):
        self.p.apply(event())
        self.p.apply(dict(operation='reset',session='a',generation=0))
        self.assertEqual(self.p.apply(event())['active_segments'],0)
    def test_provisional_not_confirmed(self):
        e=event();e['status']='provisional'
        r=self.p.apply(e)
        self.assertTrue(r['current_candidates']);self.assertTrue(all(not x['all_final'] for x in r['current_candidates']))
    def test_final_after_provisional(self):
        e=event();e['status']='provisional';self.p.apply(e)
        r=self.p.apply(event(revision=1));self.assertTrue(all(x['all_final'] for x in r['current_candidates']))
    def test_gap_no_join(self):
        self.p.apply(event(start=0,end=10));r=self.p.apply(event(start=20,end=30))
        self.assertFalse(any(w['start']==0 and w['end']==30 for w in r['windows']))
    def test_explicit_gap_no_join(self):
        self.p.apply(event());r=self.p.apply(event(start=10,end=20,gap_before=True))
        self.assertFalse(any(w['start']==0 and w['end']==20 for w in r['windows']))
    def test_sources_not_joined(self):
        self.p.apply(event());e=event(start=10,end=20);e['source']='local';r=self.p.apply(e)
        self.assertTrue(all(len(w['support'])==1 for w in r['windows']))
    def test_new_generation_clears_old(self):
        self.p.apply(event());e=event('consejo');e['generation']=1;self.p.apply(e)
        self.assertEqual(self.p.apply(event())['operation'],'ignored_old_generation')
        self.assertFalse(self.p.snapshot('query')['current_candidates'])
    def test_retired_session_ignored(self):
        self.p.apply(event());e=event('consejo');e['session']='b';self.p.apply(e)
        self.assertEqual(self.p.apply(event())['operation'],'ignored_retired_session')
    def test_overlap_rejected(self):
        self.p.apply(event())
        with self.assertRaises(ValueError):self.p.apply(event(start=5,end=15))
    def test_overflow_never_scored(self):
        called=[]
        p=IncrementalProbe(lambda t:called.append(t),lambda t:129)
        r=p.apply(event());self.assertFalse(called);self.assertTrue(all(w['rejected']=='token_overflow_no_truncation' for w in r['windows']))
    def test_window_bounds_and_whole_comparison(self):
        for i in range(5):r=self.p.apply(event(start=i*10,end=(i+1)*10))
        self.assertTrue(any(len(w['support'])==5 for w in r['windows'] if w['mode']=='whole_connected_context'))
        self.assertTrue(all(len(w['support'])<=3 for w in r['windows'] if w['mode']=='bounded_window'))
    def test_report_contains_no_text(self):
        r=self.p.apply(event());self.assertNotIn('solicitud',json.dumps(r))
    def test_bad_score_rejected(self):
        p=IncrementalProbe(lambda t:{k:float('nan') for k in LABELS},lambda t:1)
        with self.assertRaises(ValueError):p.apply(event())
    def test_public_sequences_replay(self):
        path=Path(__file__).with_name('public_synthetic_sequences.jsonl')
        rows=[json.loads(x) for x in path.read_text(encoding='utf-8').splitlines()]
        self.assertEqual(len(rows),12)
        for row in rows:
            p=IncrementalProbe(score,lambda t:len(t.split())+2)
            for e in row['events']:p.apply(e)
if __name__=='__main__':unittest.main()

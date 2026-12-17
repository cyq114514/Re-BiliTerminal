import unittest
import matrix as m
from fixture import bounds
def row(plan):
    d=dict(plan);d.update({k:1 for k in m.TIMES});d.update(status='passed',source_scope='fixture-android',actual_qn=plan['qn'],
        width=1920,height=1080,apk_sha='f'*64,device_id='b'*64,net_id='c'*64,video_sha='a'*64,audio_sha='4'*64,position_ms=0,
        video_codec='avc1', audio_codec='mp4a',decoder='ijk-avcodec',renderer='surface',frame_method='screen-roi',seek_frame_method='screen-roi',
        state_method='new-process-empty-media' if plan['state']=='cold' else 'same-process-primed',warmup_verified=True,
        audio_progress=True,video_progress=True,hop_observation='all-hops',range_observation='all-requests',energy_method='none',energy_mwh=None)
    return d
class Gate(unittest.TestCase):
 def setUp(self): self.plan=m.plan();self.rows=list(map(row,self.plan))
 def report(self,rs):return m.analyze(rs,scope='fixture-android')
 def rejects(self,f):
    with self.assertRaises(ValueError):self.report(f)
 def test_complete(self):
    self.assertEqual(len(self.plan),240);self.assertTrue(self.report(self.rows)['complete'])
 def test_higher_tier_preserved(self):self.assertEqual(len(m.plan((64,80,112,120))),320)
 def test_no_speculative_302(self):
    r=row(self.plan[0]);r.update(hop_observation='unknown',redirect_count=0);self.rejects([r])
 def test_unknown_allowed_without_claim(self):
    for r in self.rows:r.update(hop_observation='unknown',redirect_count=None,redirect_ms=None)
    report=self.report(self.rows);self.assertTrue(report['complete']);self.assertIsNone(report['strata'][0]['metrics']['redirect_count']['re-old'])
 def test_failure_retained_no_paired_benchmark(self):
    self.rows[0].update(status='failed',failure_class='timeout');r=self.report(self.rows);self.assertEqual(r['outcomes']['failed'],1);self.assertFalse(r['complete'])
 def test_position_and_audio_identity_required(self):
    self.rows[0]['audio_sha']='5'*64;r=self.report(self.rows);self.assertEqual(r['pair_mismatches'],1);self.assertFalse(r['complete'])
 def test_cannot_cross_scope(self):self.rows[0]['source_scope']='bili-device';self.rejects(self.rows)
 def test_callbacks_not_pixels(self):self.rows[0]['frame_method']='onRendered';self.rejects(self.rows)
 def test_no_energy_from_emulator(self):self.rows[0]['energy_mwh']=0;self.rejects(self.rows)
 def test_reject_private_fields(self):self.rows[0]['uri']='anything';self.rejects(self.rows)
 def test_no_fabricated_warm(self):
    r=next(r for r in self.rows if r['state']=='warm');r['warmup_verified']=False;self.rejects([r])
 def test_no_accepted_downgrade(self):self.rows[0]['actual_qn']=0;self.rejects(self.rows)
 def test_finite_no_nan(self):self.rows[0]['cpu_ms']=float('nan');self.rejects(self.rows)
 def test_duplicate_and_missing(self):
    self.rejects(self.rows+self.rows[:1]);self.assertFalse(self.report(self.rows[:-1])['complete'])
 def test_ranges(self):
    self.assertEqual(bounds('bytes=1-2',3),(1,2,206));self.assertEqual(bounds('bytes=1-',3),(1,2,206))
    for bad in ('bytes=-1','bytes=3-','bytes=2-1','bytes=0-1,3-4'):self.assertIsNone(bounds(bad,3))
if __name__=='__main__':unittest.main()

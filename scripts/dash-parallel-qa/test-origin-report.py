#!/usr/bin/env python3
import unittest
from origin_report import *
class Report(unittest.TestCase):
 def r(self,t,lo,n,start,head,body,end,e='v1'):
  return dict(status=206,track=t,lo=lo,hi=lo+9,start_ns=start*1000000,end_ns=end*1000000,
              first_body_ns=head*1000000,last_body_ns=body*1000000,body_bytes=n,entity=e)
 def test_overlap_and_partial(self):
  a=self.r('video',0,10,0,10,80,100); b=self.r('audio',0,10,5,15,60,70)
  c=self.r('video',8,5,100,101,130,131)
  s=summarize([c,b,a]); self.assertEqual((s['peak_origin'],s['body_span_overlap_ms'],s['repeated_origin_bytes'],s['body_bytes']),(2,45,2,25))
 def test_headers_are_not_body(self):
  s=summarize([self.r('video',0,10,0,0,10,55),self.r('audio',0,10,5,20,30,50)])
  self.assertEqual(s['request_overlap_ms'],45);self.assertEqual(s['body_span_overlap_ms'],0)
 def test_entity_change(self):
  s=summarize([self.r('video',0,3,0,2,5,10),self.r('video',0,5,5,6,9,10,'v2')]);self.assertEqual(s['repeated_origin_bytes'],0)
 def test_warmup_is_excluded_from_every_metric(self):
  warm=self.r('audio',0,5,0,1,5,7);warm['warmup']=True;cold=self.r('video',0,4,2,3,6,9)
  s=summarize([warm,cold]);self.assertEqual((s['requests'],s['body_bytes'],s['peak_origin'],s['request_overlap_ms']),(1,4,1,0))
 def test_quantiles(self):
  xs=[{'requests':v} for v in range(1,11)];self.assertEqual(summarize_sessions(xs)['requests'],{'n':10,'median':5.5,'p90':9})
if __name__=='__main__':unittest.main()

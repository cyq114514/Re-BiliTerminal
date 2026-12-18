#!/usr/bin/env python3
import collections,json,pathlib,re,sys
from origin_report import summarize_sessions
groups=collections.defaultdict(list);failures=collections.Counter();root=pathlib.Path(sys.argv[1])
for log in sorted(root.glob('*/frame.txt')):
    g=log.parent.name.rsplit('-',1)[0]
    rec=log.parent/'origin-summary.json'
    if not rec.is_file(): failures[g]+=1;continue
    s=json.loads(rec.read_text());m=re.search(r'^PASS DASH-PIXELS [^\n]+',log.read_text(),re.M)
    if m is None:failures[g]+=1;continue
    s.update({k:int(v) for k,v in re.findall(r'\b(\w+)=(-?\d+)\b',m[0])})
    if s.get('droppedTrace',0): failures[g]+=1;continue
    groups[g].append(s)
print(json.dumps({'cohorts':{k:summarize_sessions(v) for k,v in groups.items()},'failures':failures,
  'limits':['socket writes are not consumed bytes; duplicate bytes include intentionally revisited seeks',
   'process-warm = same process plus same client/pool; host/OS caches not flushed; hardware power not measured',
   'RSS is sampled; the observer may miss short peaks; onInfo stalls are only completed intervals']},indent=2))
if failures:sys.exit(1)

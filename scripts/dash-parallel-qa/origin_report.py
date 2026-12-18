#!/usr/bin/env python3
"""One independent synthetic session per worker. Never accept external traffic/log URLs."""
import argparse,collections,json,math,pathlib,statistics
def merged(xs):
    a=[]
    for x,y in sorted(xs):
        if y<=x: continue
        if a and x<=a[-1][1]: a[-1]=(a[-1][0],max(y,a[-1][1]))
        else:a.append((x,y))
    return a
def intersection(xs,ys):
    xs=merged(xs);ys=merged(ys);i=j=0; n=0
    while i<len(xs) and j<len(ys):
        x,y=xs[i];a,b=ys[j];n+=max(0,min(y,b)-max(x,a))
        if y<b:i+=1
        else:j+=1
    return n
def summarize(rows):
    bodies=collections.defaultdict(list);requests=collections.defaultdict(list)
    byte_ranges=collections.defaultdict(list);actual=0;status=collections.Counter();conc=[]
    for r in rows:
        if r.get('warmup'):continue
        t=r['track']; assert t in ('audio','video');status[str(r['status'])]+=1
        start=int(r['start_ns']);end=int(r['end_ns']);assert end>=start
        requests[t].append((start,end));conc+=[(start,1),(end,-1)] if end>start else []
        n=int(r['body_bytes']);assert n>=0
        if r['status'] not in (200,206) or n==0:continue
        lo=int(r['lo']);hi=int(r['hi']);assert n<=hi-lo+1
        first=int(r['first_body_ns']);last=int(r['last_body_ns']); assert start<=first<=last<=end
        bodies[t].append((first,last)); actual+=n
        # Actual bytes successfully handed to the socket, not the advertised Content-Length.
        # Distinct representations/validators must never be unioned.
        byte_ranges[t,r['entity']].append((lo,lo+n))
    unique=sum(sum(b-a for a,b in merged(xs)) for xs in byte_ranges.values());peak=active=0
    for x,delta in sorted(conc):active+=delta;peak=max(peak,active)
    return dict(requests=sum(status.values()),http=status,peak_origin=peak,body_bytes=actual,
        unique_body_bytes=unique,repeated_origin_bytes=actual-unique,
        request_overlap_ms=round(intersection(requests['audio'],requests['video'])/1e6,3),
        body_span_overlap_ms=round(intersection(bodies['audio'],bodies['video'])/1e6,3))
def summarize_sessions(xs):
    if not xs:return {}
    return {k:dict(n=len(xs),median=statistics.median(x[k] for x in xs),
        p90=sorted(x[k] for x in xs)[math.ceil(.9*len(xs))-1]) for k in (
        'requests','body_bytes','repeated_origin_bytes','peak_origin','request_overlap_ms','body_span_overlap_ms',
        'prepareMs','startPixelMs','seekPixelMs','burstVerifiedMs','manualSeekInputs','nativeSeekSubmissions','finalNativeTargetMs','queueTimeouts','procCpuMs','rssAfterKiB','observedPeakRssKiB','bufferStarts','completedBufferMs') if all(k in x and x[k]>=0 for x in xs)}
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('trace',type=pathlib.Path);a=p.parse_args()
    print(json.dumps(summarize([json.loads(row) for row in a.trace.read_text().splitlines()]),indent=2))

#!/usr/bin/env python3
"""Origin/fixture acceptance only. Compare bytes & decoded marker over direct and redirected URLs."""
import argparse, hashlib, http.client, json, subprocess, tempfile, threading, time
from pathlib import Path
from fixture import server, identity,FILES
p=argparse.ArgumentParser(description=__doc__);p.add_argument('dir',type=Path);p.add_argument('out',type=Path);args=p.parse_args()
args.out.mkdir(exist_ok=False,parents=True); trace=args.out/'origin.jsonl'; s=server(args.dir,0,trace,5);port=s.server_port
threading.Thread(target=s.serve_forever,daemon=True).start()
def run(cmd):return subprocess.run(cmd,capture_output=True,check=True).stdout
def pix(t,src):return list(run(['ffmpeg','-nostdin','-v','error','-ss',str(t),'-i',src,'-map','0:v:0','-vf','crop=8:8:(iw-8)/2:(ih-8)/2,scale=1:1,format=rgb24','-frames:v','1','-f','rawvideo','-']))
def audio(t,src):return hashlib.sha256(run(['ffmpeg','-nostdin','-v','error','-ss',str(t),'-i',src,'-map','0:a:0','-t','0.1','-f','s16le','-'])).hexdigest()
try:
    info={k:identity(args.dir/v) for k,v in FILES.items()}; rows=[]
    for rep in range(10):
        for k, v in FILES.items():
            # Same literal bytes and range; normal client follows redirect, not an unbounded test of third party hosts.
            for route in ('entry','cdn'):
                conn=http.client.HTTPConnection('127.0.0.1',port,timeout=2)
                lo=31+rep*251;hi=lo+127;rng=f'bytes={lo}-{hi}';t=time.monotonic_ns()
                conn.request('GET','/'+route+'/'+k+'.mp4',headers={'Range':rng});resp=conn.getresponse();hops=0
                if resp.status==302:
                    loc=resp.getheader('Location');assert loc=='/cdn/'+k+'.mp4';resp.read();hops=1
                    conn.request('GET',loc,headers={'Range':rng});resp=conn.getresponse()
                assert resp.status==206 and resp.getheader('Content-Range')==f'bytes {lo}-{hi}/{info[k]["bytes"]}'
                b=resp.read();dt=(time.monotonic_ns()-t)/1e6;conn.close()
                assert b==(args.dir/v).read_bytes()[lo:hi+1] and hops==(route=='entry')
                rows.append(dict(rep=rep,track=k,route=route,redirects=hops,total_ms=dt,bytes=len(b)))
    dec=[]
    for t,mark in ((0,'red'),(6,'green')):
        for route in ('entry','cdn'):
            path=f'http://127.0.0.1:{port}/{route}/'
            vp=pix(t,path+'video.mp4'); ap=audio(t,path+'audio.mp4')
            assert vp==pix(t,str(args.dir/'video.mp4')) and ap==audio(t,str(args.dir/'audio.mp4'))
            assert ((vp[0]>170 and vp[1]<100) if mark=='red' else (vp[1]>170 and vp[0]<100))
            dec.append(dict(position_s=t,route=route,pixel=vp,pcm_sha256=ap))
    (args.out/'host-check.json').write_text(json.dumps({'scope':'fixture-host-oracle-only','identity':info,'range_samples':rows,'decoded_oracles':dec},indent=2))
    print(f'PASS {len(rows)} actual finite-range reads, {len(dec)} independently decoded video+audio marker samples, NOT an Android or app-to-app performance result')
finally:s.shutdown();s.server_close()

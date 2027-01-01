#!/usr/bin/env python3
"""Local fixture origin; binds loopback only and logs enums, numeric offsets/counts/times only."""
import bisect, argparse, hashlib, http.server, json, re, socket, ssl, struct, threading, time
from pathlib import Path
from urllib.parse import urlsplit
FILES={'video':'video.mp4','audio':'audio.mp4'}
def identity(path):
    b=path.read_bytes(); p=0; boxes=[]
    while p<len(b):
        if p+8>len(b): raise ValueError('truncated MP4')
        n,t=struct.unpack_from('>I4s',b,p)
        if n==1: n=struct.unpack_from('>Q',b,p+8)[0]
        if n==0: n=len(b)-p
        if n<8 or p+n>len(b): raise ValueError('invalid MP4 bounds')
        boxes.append((t,p,n));p+=n
    sids=[(p,n) for t,p,n in boxes if t==b'sidx']
    if len(sids)!=1: raise ValueError('global SIDX required')
    i,n=sids[0]
    if not any(t==b'moov' for t,p,n in boxes if p<i): raise ValueError('missing init')
    return dict(sha256=hashlib.sha256(b).hexdigest(),bytes=len(b),initialization=f'0-{i-1}',indexRange=f'{i}-{i+n-1}')
def bounds(raw,size):
    if raw is None: return (0,size-1,200)
    m=re.fullmatch(r'bytes=(\d{1,20})-(\d{0,20})',raw)
    if not m: return None
    a=int(m[1]);z=int(m[2]) if m[2] else size-1
    return (a,min(z,size-1),206) if 0<=a<size and z>=a else None
def fragment_starts(payload):
    starts=[]
    pos=0
    while pos<len(payload):
        size,kind=struct.unpack_from('>I4s',payload,pos)
        if size<8 or pos+size>len(payload):raise ValueError('invalid synthetic fragment')
        if kind==b'moof':starts.append(pos)
        pos+=size
    if len(starts)<80:raise ValueError('short sustained fixture')
    return starts

def tail_reference(payload):
    """Coalesce the last five 1s subsegments into one long SIDX reference.
    Preserve every moof, mdat and absolute offset, including the original init."""
    pos=0
    while pos+8<=len(payload):
        size,kind=struct.unpack_from('>I4s',payload,pos)
        if size<8 or pos+size>len(payload): raise ValueError('invalid fixed fixture')
        if kind==b'sidx': break
        pos+=size
    else: raise ValueError('missing index')
    if (size!=184 or payload[pos+8]!=1 or struct.unpack_from('>QHH',payload,pos+28)!=(0,0,12)):
        raise ValueError('expected fixed one-second fixture')
    out=bytearray(payload)
    last=pos+40+7*12
    refs=[struct.unpack_from('>III',payload,last+j*12) for j in range(5)]
    struct.pack_into('>I',out,pos,136)
    struct.pack_into('>QHH',out,pos+28,48,0,8)
    struct.pack_into('>III',out,last,sum(r[0] for r in refs),sum(r[1] for r in refs),refs[0][2])
    struct.pack_into('>I4s40x',out,last+12,48,b'free')
    return bytes(out)

def server(folder,port,trace,delay_ms=0):
    data={k:(folder/f).read_bytes() for k,f in FILES.items()}
    sustained={k:(folder/'supply'/f).read_bytes() for k,f in FILES.items()} if (folder/'supply').is_dir() else {}
    short_ref={k:(folder/'short-reference'/f).read_bytes() for k,f in FILES.items()} if (folder/'short-reference').is_dir() else {}
    short_hashes={k:hashlib.sha256(v).hexdigest() for k,v in short_ref.items()}
    starts={k:fragment_starts(v) for k,v in sustained.items()}
    gaps=set()
    hashes={k:hashlib.sha256(v).hexdigest() for k,v in data.items()}
    lock=threading.Lock(); next_conn=iter(range(1,10000000))
    def emit(row):
        with lock:
            with trace.open('a',encoding='utf-8') as f:f.write(json.dumps(row,separators=(',',':'))+'\n')
    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version='HTTP/1.1'
        def setup(self):
            super().setup()
            with lock:self.connection_id=next(next_conn)
        def log_message(self,*args): pass
        def do_GET(self):
            t0=time.monotonic_ns();path=urlsplit(self.path).path
            m=re.fullmatch('/(entry|cdn|supply|tail|short-ref-off|short-ref-on)/(video|audio)\\.mp4',path)
            if not m:self.send_error(404);return
            route,track=m.groups()
            if route=='supply' and not sustained:self.send_error(404);return
            short_lane=route in ('short-ref-off','short-ref-on')
            if short_lane and not short_ref:self.send_error(404);return
            payload=(short_ref if short_lane else sustained if route=='supply' else data)[track]
            if route=='tail':payload=tail_reference(payload)
            raw=self.headers.get('Range'); br=bounds(raw,len(payload))
            if not br:self.send_response(416);self.send_header('Content-Range','bytes */'+str(len(payload)));self.send_header('Content-Length','0');self.end_headers();return
            a,z,status=br; written=0; delay=delay_ms if route=='entry' else 0
            part=-1;gap=0;tag=0;paused=continued=0
            if route=='supply' and a>=starts[track][0]:
                part=bisect.bisect_right(starts[track],a)-1
                # After the seek, fixed per-request latency and two one-off
                # video outages. Keep the socket and original Range open.
                if part>=20:delay=535
                token=self.headers.get("X-Fixture-Gap")
                if track=='video' and token in ('1','2') and z>a:
                    with lock:
                        if token not in gaps:gaps.add(token);gap=1400;tag=int(token)
            if delay:time.sleep(delay/1000)
            self.send_response(302 if route=='entry' else status)
            if route=='entry':
                self.send_header('Location','/cdn/'+track+'.mp4');self.send_header('Content-Length','0')
            else:
                self.send_header('Content-Type',('video' if track=='video' else 'audio')+'/mp4');self.send_header('Accept-Ranges','bytes')
                self.send_header('ETag','"'+(short_hashes[track] if short_lane else hashlib.sha256(payload).hexdigest() if route in ('tail','supply') else hashes[track])+'"');self.send_header('Content-Length',str(z-a+1))
                if status==206:self.send_header('Content-Range',f'bytes {a}-{z}/{len(payload)}')
            try:
                self.end_headers();head=time.monotonic_ns()
                if route=='supply':
                    cuts=[a]+[i for i in starts[track] if a<i<=z]+[z+1]
                    for i,end in zip(cuts,cuts[1:]):
                        if i!=a and part>=20:time.sleep(.060)
                        if gap and i==a:
                            split=i+min(1024,(end-i)//2)
                            self.wfile.write(payload[i:split]);self.wfile.flush();written+=split-i
                            paused=time.monotonic_ns();time.sleep(gap/1000);continued=time.monotonic_ns()
                            i=split
                        self.wfile.write(payload[i:end]);self.wfile.flush();written+=end-i
                elif route in ('tail','cdn','short-ref-off','short-ref-on'):
                    for i in range(a,z+1,16384):
                        chunk=payload[i:min(i+16384,z+1)]
                        self.wfile.write(chunk);written+=len(chunk)
            except (BrokenPipeError,ConnectionResetError,socket.timeout):pass
            finally:
                end=time.monotonic_ns();emit(dict(track=track,route=route,status=302 if route=='entry' else status,
                          start_ns=t0,headers_ns=locals().get('head'),end_ns=end,range_requested=raw is not None,lo=a,hi=z,body_bytes=written,connection=self.connection_id,part=part,gap_ms=gap,gap_id=tag,paused_ns=paused,continued_ns=continued))
    host=http.server.ThreadingHTTPServer(('127.0.0.1',port),Handler);host.daemon_threads=True;return host
if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('mode',choices=['info','serve']);p.add_argument('dir',type=Path)
    p.add_argument('--cert',type=Path);p.add_argument('--key',type=Path);p.add_argument('--port',type=int,default=18726);p.add_argument('--trace',type=Path);p.add_argument('--delay-ms',type=int,default=0);a=p.parse_args()
    if a.mode=='info': print(json.dumps({k:identity(a.dir/f) for k,f in FILES.items()},indent=2))
    else:
        if not a.trace or a.trace.exists() or not 0<=a.delay_ms<=1000:p.error('new trace path required, delay 0..1000ms')
        h=server(a.dir,a.port,a.trace,a.delay_ms)
        if bool(a.cert)!=bool(a.key): p.error('supply both temporary server certificate and key')
        if a.cert:
            ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.minimum_version=ssl.TLSVersion.TLSv1_2
            ctx.load_cert_chain(a.cert,a.key);h.socket=ctx.wrap_socket(h.socket,server_side=True)
        h.serve_forever()

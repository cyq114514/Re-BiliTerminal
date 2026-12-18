#!/usr/bin/env python3
"""Local fixture origin; binds loopback only and logs enums, numeric offsets/counts/times only."""
import argparse, hashlib, http.server, json, re, socket, ssl, struct, threading, time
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
def segment_extents(blob):
    """Per-track byte extents from the global, flat SIDX in our generated media only."""
    q=0
    while q+8<=len(blob):
        size,typ=struct.unpack_from('>I4s',blob,q)
        if size<8 or q+size>len(blob): break
        if typ!=b'sidx':q+=size;continue
        version=blob[q+8]; assert version in (0,1)
        i=q+20+(16 if version else 8); start=q+size+int.from_bytes(blob[i-(8 if version else 4):i],'big')
        count=int.from_bytes(blob[i+2:i+4],'big');i+=4;out=[]
        for _ in range(count):
            n=struct.unpack_from('>I',blob,i)[0];i+=12
            assert 0<n<0x80000000 and start+n<=len(blob)
            out.append((start,start+n-1));start+=n
        return out
    raise ValueError('fixture SIDX missing')

def server(folder,port,trace,delay_ms=0,body_pause_ms=0):
    data={k:(folder/f).read_bytes() for k,f in FILES.items()}
    segments={k:segment_extents(v) for k,v in data.items()}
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
            warmup=path.startswith('/warmup/');path=path[7:] if warmup else path
            m=re.fullmatch('/(entry|cdn)/(video|audio)\\.mp4',path)
            if not m:self.send_error(404);return
            route,track=m.groups(); payload=data[track]; raw=self.headers.get('Range'); br=bounds(raw,len(payload))
            if not br:
                self.send_response(416);self.send_header('Content-Range','bytes */'+str(len(payload)));self.send_header('Content-Length','0');self.end_headers()
                emit(dict(warmup=warmup,track=track,route=route,status=416,start_ns=t0,end_ns=time.monotonic_ns(),body_bytes=0));return
            a,z,status=br; written=0; delay=delay_ms if route=='entry' else 0
            if delay:time.sleep(delay/1000)
            self.send_response(302 if route=='entry' else status)
            if route=='entry':
                self.send_header('Location',('/warmup' if warmup else '')+'/cdn/'+track+'.mp4');self.send_header('Content-Length','0')
            else:
                self.send_header('Content-Type',('video' if track=='video' else 'audio')+'/mp4');self.send_header('Accept-Ranges','bytes')
                self.send_header('ETag','"'+hashes[track]+'"');self.send_header('Content-Length',str(z-a+1))
                if status==206:self.send_header('Content-Range',f'bytes {a}-{z}/{len(payload)}')
            first_body=last_body=None
            try:
                self.end_headers();head=time.monotonic_ns()
                if route=='cdn':
                    boundary=next((last+1 for first,last in segments[track] if first==a and last<z),None)
                    if boundary is None and z-a>=4096 and a>=segments[track][0][0]:boundary=a+2048
                    spans=[(a,z+1)] if not body_pause_ms or boundary is None else [(a,boundary),(boundary,z+1)]
                    for span,(start,end) in enumerate(spans):
                        if span:time.sleep(body_pause_ms/1000)
                        for i in range(start,end,16384):
                            chunk=payload[i:min(i+16384,end)]
                            before=time.monotonic_ns()
                            self.wfile.write(chunk);written+=len(chunk)
                            if first_body is None:first_body=before
                            last_body=time.monotonic_ns()
            except (BrokenPipeError,ConnectionResetError,socket.timeout):pass
            finally:
                end=time.monotonic_ns();emit(dict(warmup=warmup,track=track,route=route,status=302 if route=='entry' else status,
                          start_ns=t0,headers_ns=locals().get('head'),end_ns=end,first_body_ns=first_body,last_body_ns=last_body,entity=hashes[track][:16],range_requested=raw is not None,lo=a,hi=z,body_bytes=written,connection=self.connection_id))
    host=http.server.ThreadingHTTPServer(('127.0.0.1',port),Handler);host.daemon_threads=True;return host
if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('mode',choices=['info','serve']);p.add_argument('dir',type=Path)
    p.add_argument('--cert',type=Path);p.add_argument('--key',type=Path);p.add_argument('--port',type=int,default=18726);p.add_argument('--trace',type=Path);p.add_argument('--delay-ms',type=int,default=0);p.add_argument('--body-pause-ms',type=int,choices=[0,150,250],default=0);a=p.parse_args()
    if a.mode=='info': print(json.dumps({k:identity(a.dir/f) for k,f in FILES.items()},indent=2))
    else:
        if not a.trace or a.trace.exists() or not 0<=a.delay_ms<=1000:p.error('new trace path required, delay 0..1000ms')
        h=server(a.dir,a.port,a.trace,a.delay_ms,a.body_pause_ms)
        if bool(a.cert)!=bool(a.key): p.error('supply both temporary server certificate and key')
        if a.cert:
            ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.minimum_version=ssl.TLSVersion.TLSv1_2
            ctx.load_cert_chain(a.cert,a.key);h.socket=ctx.wrap_socket(h.socket,server_side=True)
        h.serve_forever()

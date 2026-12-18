package com.RobinNotBad.BiliClient.source.play;

import com.RobinNotBad.BiliClient.source.net.UrlGuard;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;

/** Playback-only HLS preparation. A prepared manifest is not a successful first frame. */
public final class LocalHlsProxy {
    private static final String TAG="third-hls";
    private static final long MAX_MEDIA=16L*1024*1024, MANIFEST_BUDGET=15000;
    private static final int CHECK=564;
    private static class Shared { static final LocalHlsProxy INSTANCE=new LocalHlsProxy(); }
    public static LocalHlsProxy get(){return Shared.INSTANCE;}
    private final OkHttpClient client;
    private final HlsSessionRegistry registry=new HlsSessionRegistry();
    private volatile ServerSocket server;
    private LocalHlsProxy(){
        client=NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder()).cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(8,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS)
                .dns(new NetWorkUtil.Inet4Selector()).build();
    }
    public static final class PreparationException extends IOException {
        public final String reason;
        PreparationException(String safe){super(safe); reason=safe;}
    }
    private static PreparationException failure(Throwable x){
        if(x instanceof PreparationException) return (PreparationException)x;
        if(x instanceof PreparedHlsManifest.Rejected) return new PreparationException(((PreparedHlsManifest.Rejected)x).reason);
        if(x instanceof InterruptedIOException) return new PreparationException("timeout");
        if(x instanceof javax.net.ssl.SSLException) return new PreparationException("tls");
        if(x instanceof SecurityException) return new PreparationException("denied");
        if("size_limit".equals(HlsPayload.failure(x))) return new PreparationException("resource_limit");
        return new PreparationException("unavailable");
    }
    /** Backwards-compatible entry; playback orchestration must use prepare to classify failed HLS. */
    @Deprecated public String rewrite(String url,Map<String,String> headers){
        try{return prepare(url,"",headers);}catch(PreparationException e){return "";}
    }
    public String prepare(String url,String mime,Map<String,String> headers) throws PreparationException {
        try{
            check(url);
            HttpUrl target=HttpUrl.parse(url);
            String path=target.encodedPath().toLowerCase(Locale.US);
            boolean declared=HlsPlaylist.isPlaylist(mime,null)||path.endsWith(".m3u8");
            if(!declared && (path.endsWith(".mp4")||path.endsWith(".flv")||path.endsWith(".mkv")
                    ||path.endsWith(".webm")||path.endsWith(".mov")||path.endsWith(".m4v"))) return url;
            long deadline=deadline(MANIFEST_BUDGET);
            HlsSessionRegistry.Session session=new HlsSessionRegistry.Session(UrlGuard.originOf(url),headers);
            try(Response r=open(url,session,null,deadline)){
                requireSuccess(r); if(r.code()!=200) throw new PreparationException("invalid_playlist");
                if(!declared){
                    byte[] prefix=r.peekBody(16).bytes();
                    String preview=new String(prefix,StandardCharsets.UTF_8);
                    if(preview.startsWith("\uFEFF"))preview=preview.substring(1);
                    if(!preview.startsWith("#EXTM3U")){
                        boolean container=(prefix.length>=12 && prefix[4]=='f' && prefix[5]=='t' && prefix[6]=='y' && prefix[7]=='p')
                            ||(prefix.length>=9 && prefix[0]=='F' && prefix[1]=='L' && prefix[2]=='V' && prefix[3]==1)
                            ||(prefix.length>=4 && (prefix[0]&255)==0x1a && (prefix[1]&255)==0x45 && (prefix[2]&255)==0xdf && (prefix[3]&255)==0xa3);
                        if(container && url.equals(r.request().url().toString()))return url;
                        throw new PreparationException(preview.trim().startsWith("<")?"invalid_playlist":"unsupported_media");
                    }
                }
                ensureServer();
                session.manifest=buildManifest(r,session,0,deadline);
            }
            registry.register(session);
            Logu.w(TAG,"stage=manifest result=prepared routes="+session.byId.size());
            return local()+"/p/"+session.id+"/index.m3u8";
        }catch(IOException|RuntimeException x){
            PreparationException safe=failure(x);Logu.w(TAG,"stage=prepare error="+safe.reason);throw safe;
        }
    }
    /** Drop an unused or retired session. Only URLs issued by this instance are accepted. */
    public void discard(String localUrl){
        ServerSocket active=server;
        if(active==null || localUrl==null)return;
        String prefix="http://127.0.0.1:"+active.getLocalPort()+"/p/";
        if(!localUrl.startsWith(prefix) || !localUrl.endsWith("/index.m3u8"))return;
        int slash=localUrl.indexOf('/',prefix.length());if(slash>prefix.length())registry.discard(localUrl.substring(prefix.length(),slash));
    }
    private static long deadline(long ms){return System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(ms);}
    private static long remaining(long at) throws PreparationException {
        long ms=TimeUnit.NANOSECONDS.toMillis(at-System.nanoTime());if(ms<=0)throw new PreparationException("timeout");return ms;
    }
    private String local(){return "http://127.0.0.1:"+server.getLocalPort();}
    private static void check(String url) throws PreparationException {
        HttpUrl u=url==null?null:HttpUrl.parse(url);
        if(u==null || !u.isHttps() || !UrlGuard.isAllowed(url) || !u.username().isEmpty() || !u.password().isEmpty())
            throw new PreparationException("denied");
    }
    private Response open(String input,HlsSessionRegistry.Session session,String range,long until) throws IOException {
        String url=input; boolean sensitive=session.origin.equals(UrlGuard.originOf(input));
        for(int hop=0;hop<=4;hop++){
            check(url);
            if(!session.origin.equals(UrlGuard.originOf(url))) sensitive=false;
            Request.Builder b=new Request.Builder().url(url).header("Accept-Encoding","identity");
            for(Map.Entry<String,String> h:session.headers.entrySet()){
                String k=h.getKey(),v=h.getValue();
                if(k==null||v==null) continue;
                if(k.equalsIgnoreCase("User-Agent")||k.equalsIgnoreCase("Accept")||k.equalsIgnoreCase("Accept-Language")
                        ||(sensitive && (k.equalsIgnoreCase("Cookie")||k.equalsIgnoreCase("Referer")||k.equalsIgnoreCase("Origin"))))
                    b.header(k,v);
            }
            if(range!=null)b.header("Range",range);
            Call call=client.newCall(b.build());call.timeout().timeout(remaining(until),TimeUnit.MILLISECONDS);
            Response r=call.execute();
            int code=r.code();if(!(code==301||code==302||code==303||code==307||code==308))return r;
            String loc=r.header("Location");r.close();
            if(loc==null || hop==4)throw new PreparationException("redirect");
            String next=UrlGuard.resolveFromDirectory(url,loc);check(next);
            if(url.regionMatches(true,0,"https:",0,6)&&!next.regionMatches(true,0,"https:",0,6))
                throw new PreparationException("denied");
            url=next;
        }
        throw new PreparationException("redirect");
    }
    private static void requireSuccess(Response r) throws PreparationException {
        if(r.code()==401||r.code()==403)throw new PreparationException("denied");
        if(r.code()==429)throw new PreparationException("rate_limited");
        if(!r.isSuccessful()||r.body()==null)throw new PreparationException("unavailable");
    }
    private byte[] buildManifest(Response r,HlsSessionRegistry.Session s,int depth,long until) throws IOException {
        String base=r.request().url().toString();
        byte[] bytes=HlsPayload.readSmall(HlsPayload.bounded(r.body(),HlsPayload.MAX_PLAYLIST));
        String body=new String(bytes, StandardCharsets.UTF_8);
        final boolean[] evidence={false};
        String result=PreparedHlsManifest.convert(body,base,(url,kind)->{
            remaining(until);
            String suffix=PreparedHlsManifest.mediaSuffix(url);
            boolean verify=false;
            if(kind==PreparedHlsManifest.Kind.PLAYLIST) suffix=".m3u8";
            else if(kind==PreparedHlsManifest.Kind.SEGMENT && suffix.isEmpty()){
                // One bounded identification request per manifest, not thousands at startup. Every
                // resource given the identified TS suffix is checked again before any byte is served.
                if(!evidence[0]){probeTransportStream(url,s,until);evidence[0]=true;}
                suffix=".ts";verify=true;
            }
            return local()+"/f/"+s.id+"/"+s.add(url,kind,depth+1,suffix,verify);
        });
        return result.getBytes(StandardCharsets.UTF_8);
    }
    private void probeTransportStream(String url,HlsSessionRegistry.Session s,long until)throws IOException{
        try(Response r=open(url,s,"bytes=0-563",until)){
            requireSuccess(r);
            if(r.code()==206 && HlsByteRange.response(r.header("Content-Range"),HlsByteRange.request("bytes=0-563"),r.body().contentLength())==null)
                throw new PreparationException("invalid_range");
            if(r.code()!=200 && r.code()!=206)throw new PreparationException("unsupported_media");
            byte[] p=new byte[CHECK];int n=prefix(r.body().byteStream(),p);
            if(!PreparedHlsManifest.transportStream(p,n))throw new PreparationException("unsupported_media");
        }
    }
    private static int prefix(InputStream in,byte[] p)throws IOException{
        int n=0;while(n<p.length){int k=in.read(p,n,p.length-n);if(k<0)break;if(k>0)n+=k;}return n;
    }
    private synchronized void ensureServer() throws IOException {
        if(server!=null && !server.isClosed())return;
        final ServerSocket listener=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"));
        server=listener;
        ThreadPoolExecutor pool=new ThreadPoolExecutor(0,3,15,TimeUnit.SECONDS,new SynchronousQueue<Runnable>(),
                r->{Thread t=new Thread(r,"hls-body");t.setDaemon(true);return t;});
        Thread t=new Thread(()->{while(!listener.isClosed()){
            try{
                final Socket socket=listener.accept();
                try{socket.setSoTimeout(5000);pool.execute(()->serve(socket));}
                catch(RejectedExecutionException|SocketException ignored){socket.close();}
            }catch(IOException e){if(listener.isClosed())break;}
        }},"hls-accept");
        t.setDaemon(true);t.start();
    }
    private void serve(Socket peer){
        try(Socket socket=peer){
            InputStream in=new BufferedInputStream(socket.getInputStream());OutputStream out=socket.getOutputStream();
            String first=line(in);String[] parts=first.split(" ",3);
            if(parts.length!=3 || !"GET".equals(parts[0])){error(out,405);return;}
            String[] path=parts[1].split("/",-1);
            if(path.length!=4){error(out,404);return;}
            String range=null;for(int i=0;i<32;i++){
                String l=line(in);if(l.isEmpty())break;
                if(i==31){error(out,431);return;}
                if(l.regionMatches(true,0,"Range:",0,6)){
                    if(range!=null){error(out,416);return;}range=l.substring(6).trim();
                }
            }
            if(range!=null&&HlsByteRange.request(range)==null){error(out,416);return;}
            HlsSessionRegistry.Session session=registry.get(path[2]);
            if(session==null){Logu.w(TAG,"stage=manifest_read code=404");error(out,404);return;}
            if(path[1].equals("p")&&path[3].equals("index.m3u8")){
                writeManifest(out,session.manifest);Logu.w(TAG,"stage=manifest_read code=200");return;
            }
            HlsSessionRegistry.Route route=path[1].equals("f")?session.get(path[3]):null;
            if(route==null){error(out,404);return;}
            if(session.firstResource.compareAndSet(false,true))Logu.w(TAG,"stage=first_request kind="+route.kind);
            serveRoute(out,session,route,range);
        }catch(IOException|RuntimeException x){Logu.w(TAG,"stage=local error="+failure(x).reason);}
    }
    private static String line(InputStream in)throws IOException{
        ByteArrayOutputStream s=new ByteArrayOutputStream();
        while(s.size()<4096){int c=in.read();if(c<0)throw new EOFException();if(c=='\n')return s.toString("US-ASCII").trim();s.write(c);}
        throw new IOException("headers");
    }
    private void serveRoute(OutputStream out,HlsSessionRegistry.Session s,HlsSessionRegistry.Route route,String range)throws IOException{
        long until=deadline(25000);boolean sent=false;
        try {
            boolean playlist=route.kind==PreparedHlsManifest.Kind.PLAYLIST;
            HlsByteRange.Interval request=HlsByteRange.request(range);
            if(playlist&&request!=null&&request.start!=0){error(out,416);return;}
            if(route.verifyTs && request!=null && (request.start!=0 || (request.end>=0&&request.end<CHECK-1)))
                probeTransportStream(route.url,s,until);
            try(Response r=open(route.url,s,playlist?null:range,until)){
                if(!r.isSuccessful() || r.body()==null){Logu.w(TAG,"stage=resource code="+r.code());error(out,r.isSuccessful()?502:r.code());return;}
                if(playlist){
                    if(r.code()!=200){error(out,502);return;}
                    byte[] nested=buildManifest(r,s,route.depth,until);sent=true;writeManifest(out,nested);return;
                }
                ResponseBody b=r.body();long len=b.contentLength();String cr=null;
                if(r.code()==206){
                    HlsByteRange.Interval got=HlsByteRange.response(r.header("Content-Range"),request,len);
                    if(got==null){error(out,502);return;}
                    cr="bytes "+got.start+"-"+got.end+"/"+got.total;len=got.end-got.start+1;
                }else if(r.code()!=200 || (request!=null && (request.start!=0||request.end>=0))){
                    error(out,request==null?502:416);return;
                }
                if(len>MAX_MEDIA){error(out,502);return;}
                BufferedInputStream data=new BufferedInputStream(HlsPayload.bounded(b,MAX_MEDIA));
                if(route.verifyTs && (request==null || (request.start==0 && (request.end<0||request.end>=CHECK-1)))){
                    data.mark(CHECK);byte[] p=new byte[CHECK];int n=prefix(data,p);data.reset();
                    if(!PreparedHlsManifest.transportStream(p,n)){error(out,415);return;}
                }
                String ct=route.verifyTs?"video/mp2t":r.header("Content-Type","application/octet-stream");
                if(ct.indexOf('\r')>=0||ct.indexOf('\n')>=0){error(out,502);return;}
                sent=true;headers(out,r.code(),ct,len,cr);
                HlsPayload.copy(data,out,null,len<0);out.flush();
            }
        }catch(IOException|RuntimeException x){
            String reason=failure(x).reason;Logu.w(TAG,"stage=resource error="+reason);
            if(!sent)error(out,"timeout".equals(reason)?504:502);
        }
    }
    private static void writeManifest(OutputStream out,byte[] data)throws IOException{
        headers(out,200,"application/vnd.apple.mpegurl",data.length,null);out.write(data);out.flush();
    }
    private static void error(OutputStream out,int code)throws IOException{headers(out,code,"text/plain",0,null);out.flush();}
    private static void headers(OutputStream out,int status,String type,long len,String range)throws IOException{
        String h="HTTP/1.1 "+status+" proxy\r\nContent-Type: "+type+"\r\n"+
            (range==null?"":"Content-Range: "+range+"\r\n")+
            (len<0?"Transfer-Encoding: chunked":"Content-Length: "+len)+"\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.US_ASCII));
    }
}

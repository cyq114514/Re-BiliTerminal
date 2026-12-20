package com.RobinNotBad.BiliClient.source.play;

import com.RobinNotBad.BiliClient.source.net.UrlGuard;
import com.RobinNotBad.BiliClient.util.HttpTrace;
import com.RobinNotBad.BiliClient.util.HttpTraceInterceptor;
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
                .addInterceptor(new HttpTraceInterceptor(HttpTrace.TYPE_THIRD_PARTY))
                .dns(new NetWorkUtil.Inet4Selector()).build();
    }
    enum Stage { input, root_http, root_body, root_playlist, child_http, child_playlist,
        segment_probe, segment_probe_full, resource_http, resource_body, local_bind, local_socket, budget }
    public static final class PreparationException extends IOException {
        public final String reason;
        final Stage stage;
        public final int httpStatus;
        PreparationException(Stage stage,String reason){this(stage,reason,0);}
        PreparationException(Stage stage,String reason,int httpStatus){
            super(reason); this.stage=stage; this.reason=reason; this.httpStatus=httpStatus;
        }
    }
    private static PreparationException failure(Throwable x,Stage stage){
        if(x instanceof PreparationException) return (PreparationException)x;
        String reason;
        if(x instanceof PreparedHlsManifest.Rejected) reason=((PreparedHlsManifest.Rejected)x).reason;
        else if(x instanceof UnknownHostException) reason="dns";
        else if(x instanceof ConnectException || x instanceof NoRouteToHostException) reason="connect";
        else if(x instanceof javax.net.ssl.SSLException) reason=tlsReason((javax.net.ssl.SSLException)x);
        else if(x instanceof SocketTimeoutException) reason="timeout";
        else if(x instanceof InterruptedIOException) reason=Thread.currentThread().isInterrupted()?"cancelled":"timeout";
        else if(x instanceof BindException) reason="bind";
        else if(x instanceof ProtocolException) reason="protocol";
        else if(x instanceof EOFException) reason="truncated";
        else if(x instanceof SocketException) reason="socket";
        else if(x instanceof SecurityException) reason="denied";
        else if("size_limit".equals(HlsPayload.failure(x))) reason="resource_limit";
        else if(x instanceof IllegalArgumentException) reason="invalid_request";
        else if(x instanceof IOException) reason="io";
        else reason="internal";
        return new PreparationException(stage,reason);
    }
    // Fixed categories only. Exception messages may contain hostnames or certificate data.
    static String tlsReason(javax.net.ssl.SSLException error) {
        Throwable cause = error;
        for (int i = 0; cause != null && i < 8; i++, cause = cause.getCause()) {
            if (cause instanceof java.security.cert.CertificateException
                    || cause instanceof java.security.cert.CertPathValidatorException) return "tls_certificate";
            if (cause instanceof javax.net.ssl.SSLPeerUnverifiedException) return "tls_peer_unverified";
            if (cause instanceof javax.net.ssl.SSLProtocolException) return "tls_protocol";
            if (cause instanceof SocketTimeoutException) return "tls_timeout";
            if (cause instanceof EOFException || cause instanceof SocketException) return "tls_transport";
        }
        return error instanceof javax.net.ssl.SSLHandshakeException ? "tls_handshake" : "tls";
    }
    private static String trace(HlsSessionRegistry.Session s,Stage stage){
        return "session="+s.episodeSession+" route="+s.episodeRoute+" stage="+stage;
    }
    private static void record(HlsSessionRegistry.Session s,PreparationException e){
        Logu.w(TAG,trace(s,e.stage)+" error="+e.reason+(e.httpStatus==0?"":" http="+e.httpStatus));
    }
    /** Backwards-compatible entry; playback orchestration must use prepare to classify failed HLS. */
    @Deprecated public String rewrite(String url,Map<String,String> headers){
        try{return prepare(url,"",headers);}catch(PreparationException e){return "";}
    }
    public String prepare(String url,String mime,Map<String,String> headers) throws PreparationException {
        return prepare(url,mime,headers,0,0);
    }
    String prepare(String url,String mime,Map<String,String> headers,long episodeSession,int episodeRoute) throws PreparationException {
        HlsSessionRegistry.Session session=new HlsSessionRegistry.Session(UrlGuard.originOf(url),headers,episodeSession,episodeRoute);
        Stage stage=Stage.input;
        try{
            check(url,stage);
            HttpUrl target=HttpUrl.parse(url);
            String path=target.encodedPath().toLowerCase(Locale.US);
            boolean declared=HlsPlaylist.isPlaylist(mime,null)||path.endsWith(".m3u8");
            if(!declared && (path.endsWith(".mp4")||path.endsWith(".flv")||path.endsWith(".mkv")
                    ||path.endsWith(".webm")||path.endsWith(".mov")||path.endsWith(".m4v"))) return url;
            long deadline=deadline(MANIFEST_BUDGET);
            stage=Stage.root_http;
            try(Response r=open(url,session,null,deadline,stage)){
                requireSuccess(r,stage);
                if(r.code()!=200) throw new PreparationException(stage,"invalid_playlist",r.code());
                stage=Stage.root_body;
                if(!declared){
                    byte[] prefix=r.peekBody(16).bytes();
                    String preview=new String(prefix,StandardCharsets.UTF_8);
                    if(preview.startsWith("\uFEFF"))preview=preview.substring(1);
                    if(!preview.startsWith("#EXTM3U")){
                        boolean container=(prefix.length>=12 && prefix[4]=='f' && prefix[5]=='t' && prefix[6]=='y' && prefix[7]=='p')
                            ||(prefix.length>=9 && prefix[0]=='F' && prefix[1]=='L' && prefix[2]=='V' && prefix[3]==1)
                            ||(prefix.length>=4 && (prefix[0]&255)==0x1a && (prefix[1]&255)==0x45 && (prefix[2]&255)==0xdf && (prefix[3]&255)==0xa3);
                        if(container && url.equals(r.request().url().toString()))return url;
                        throw new PreparationException(stage,preview.trim().startsWith("<")?"invalid_playlist":"unsupported_media");
                    }
                }
                stage=Stage.local_bind;
                ensureServer();
                session.manifest=buildManifest(r,session,0,deadline,Stage.root_playlist);
            }
            registry.register(session);
            Logu.w(TAG,trace(session,Stage.root_playlist)+" result=prepared routes="+session.byId.size());
            return local()+"/p/"+session.id+"/index.m3u8";
        }catch(IOException|RuntimeException x){
            PreparationException safe=failure(x,stage);record(session,safe);throw safe;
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
        long ms=TimeUnit.NANOSECONDS.toMillis(at-System.nanoTime());if(ms<=0)throw new PreparationException(Stage.budget,"timeout");return ms;
    }
    private String local(){return "http://127.0.0.1:"+server.getLocalPort();}
    private static void check(String url,Stage stage) throws PreparationException {
        HttpUrl u=url==null?null:HttpUrl.parse(url);
        if(u==null || !u.isHttps() || !UrlGuard.isAllowed(url) || !u.username().isEmpty() || !u.password().isEmpty())
            throw new PreparationException(stage,"denied");
    }
    private Response open(String input,HlsSessionRegistry.Session session,String range,long until,Stage stage) throws IOException {
        String url=input; boolean sensitive=session.origin.equals(UrlGuard.originOf(input));
        for(int hop=0;hop<=4;hop++){
            check(url,stage);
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
            Call call=client.newCall(b.build());com.RobinNotBad.BiliClient.source.net.PlaybackRequestScope.bind(call, remaining(until));
            Response r=call.execute();
            int code=r.code();if(!(code==301||code==302||code==303||code==307||code==308))return r;
            String loc=r.header("Location");r.close();
            if(loc==null || hop==4)throw new PreparationException(stage,"redirect",code);
            String next=UrlGuard.resolveFromDirectory(url,loc);check(next,stage);
            url=next;
        }
        throw new PreparationException(stage,"redirect");
    }
    private static void requireSuccess(Response r,Stage stage) throws PreparationException {
        int code=r.code();
        if(code==401||code==402||code==403||code==407||code==451||code==468)throw new PreparationException(stage,"denied",code);
        if(code==429)throw new PreparationException(stage,"rate_limited",code);
        if(code==404||code==410)throw new PreparationException(stage,"not_found",code);
        if(code==416)throw new PreparationException(stage,"range_unsatisfied",code);
        if(!r.isSuccessful())throw new PreparationException(stage,code>=500?"upstream_server":"http_error",code);
        if(r.body()==null)throw new PreparationException(stage,"empty_body",code);
    }
    private byte[] buildManifest(Response r,HlsSessionRegistry.Session s,int depth,long until,Stage stage) throws IOException {
        try {
            String base=r.request().url().toString();
            byte[] bytes=HlsPayload.readSmall(HlsPayload.bounded(r.body(),HlsPayload.MAX_PLAYLIST));
            String body=new String(bytes, StandardCharsets.UTF_8);
            final boolean[] evidence={false};
            PreparedHlsManifest.Summary summary = new PreparedHlsManifest.Summary();
            String result=PreparedHlsManifest.convert(body,base,(url,kind)->{
                remaining(until);
                String suffix=PreparedHlsManifest.mediaSuffix(url);
                boolean verify=false;
                if(kind==PreparedHlsManifest.Kind.PLAYLIST) suffix=".m3u8";
                else if(kind==PreparedHlsManifest.Kind.SEGMENT && suffix.isEmpty()){
                    summary.unknownSuffixSegments++;
                    // One bounded identification request per manifest, not thousands at startup.
                    if(!evidence[0]){probeTransportStream(url,s,until,true);evidence[0]=true;}
                    suffix=".ts";verify=true;
                }
                return local()+"/f/"+s.id+"/"+s.add(url,kind,depth+1,suffix,verify);
            },summary);
            Logu.w(TAG, trace(s,stage) + " result=parsed " + summary);
            return result.getBytes(StandardCharsets.UTF_8);
        }catch(IOException|RuntimeException x){throw failure(x,stage);}
    }
    private void probeTransportStream(String url,HlsSessionRegistry.Session s,long until,boolean optionalRange)
            throws IOException{
        final String range="bytes=0-563";
        Stage stage=Stage.segment_probe;
        try {
            try(Response r=open(url,s,range,until,stage)){
                if(r.code()!=416 || !optionalRange){verifyTransportStream(r,stage,range);return;}
                // Only an optional format probe may switch to a plain GET once. A playback Range
                // and access/limit failures are never rewritten or retried by this branch.
                record(s,new PreparationException(stage,"range_unsatisfied",416));
            }
            stage=Stage.segment_probe_full;
            try(Response r=open(url,s,null,until,stage)){
                verifyTransportStream(r,stage,null);
                Logu.w(TAG,trace(s,stage)+" result=verified http="+r.code());
            }
        }catch(IOException|RuntimeException x){throw failure(x,stage);}
    }
    private static void verifyTransportStream(Response r,Stage stage,String range)throws IOException{
        requireSuccess(r,stage);
        if(r.code()==206 && HlsByteRange.response(r.header("Content-Range"),HlsByteRange.request(range),r.body().contentLength())==null)
            throw new PreparationException(stage,"invalid_range",r.code());
        if(r.code()!=200 && r.code()!=206)
            throw new PreparationException(stage,"unsupported_media",r.code());
        byte[] p=new byte[CHECK];int n=prefix(r.body().byteStream(),p);
        if(!PreparedHlsManifest.transportStream(p,n))throw new PreparationException(stage,"unsupported_media",r.code());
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
                writeManifest(out,session.manifest,session,false);return;
            }
            HlsSessionRegistry.Route route=path[1].equals("f")?session.get(path[3]):null;
            if(route==null){error(out,404);return;}
            if(session.firstResource.compareAndSet(false,true))Logu.w(TAG,trace(session,Stage.resource_http)+" first_request kind="+route.kind);
            serveRoute(out,session,route,range);
        }catch(IOException|RuntimeException x){PreparationException e=failure(x,Stage.local_socket);Logu.w(TAG,"stage="+e.stage+" error="+e.reason);}
    }
    private static String line(InputStream in)throws IOException{
        ByteArrayOutputStream s=new ByteArrayOutputStream();
        while(s.size()<4096){int c=in.read();if(c<0)throw new EOFException();if(c=='\n')return s.toString("US-ASCII").trim();s.write(c);}
        throw new IOException("headers");
    }
    private void serveRoute(OutputStream out,HlsSessionRegistry.Session s,HlsSessionRegistry.Route route,String range)throws IOException{
        long until=deadline(25000);boolean sent=false;
        boolean playlist=route.kind==PreparedHlsManifest.Kind.PLAYLIST;
        Stage stage=playlist?Stage.child_http:Stage.resource_http;
        try {
            HlsByteRange.Interval request=HlsByteRange.request(range);
            if(playlist&&request!=null&&request.start!=0){error(out,416);return;}
            if(route.verifyTs && request!=null && (request.start!=0 || (request.end>=0&&request.end<CHECK-1)))
                probeTransportStream(route.url,s,until,false);
            try(Response r=open(route.url,s,playlist?null:range,until,stage)){
                requireSuccess(r,stage);
                if(playlist){
                    if(r.code()!=200)throw new PreparationException(stage,"invalid_playlist",r.code());
                    byte[] nested=buildManifest(r,s,route.depth,until,Stage.child_playlist);sent=true;writeManifest(out,nested,s,true);return;
                }
                stage=Stage.resource_body;
                ResponseBody b=r.body();long len=b.contentLength();String cr=null;
                if(r.code()==206){
                    HlsByteRange.Interval got=HlsByteRange.response(r.header("Content-Range"),request,len);
                    if(got==null)throw new PreparationException(stage,"invalid_range",r.code());
                    cr="bytes "+got.start+"-"+got.end+"/"+got.total;len=got.end-got.start+1;
                }else if(r.code()!=200 || (request!=null && (request.start!=0||request.end>=0))){
                    error(out,request==null?502:416);return;
                }
                if(len>MAX_MEDIA)throw new PreparationException(stage,"resource_limit",r.code());
                BufferedInputStream data=new BufferedInputStream(HlsPayload.bounded(b,MAX_MEDIA));
                if(route.verifyTs && (request==null || (request.start==0 && (request.end<0||request.end>=CHECK-1)))){
                    data.mark(CHECK);byte[] p=new byte[CHECK];int n=prefix(data,p);data.reset();
                    if(!PreparedHlsManifest.transportStream(p,n)){record(s,new PreparationException(stage,"unsupported_media",r.code()));error(out,415);return;}
                }
                String ct=route.verifyTs?"video/mp2t":r.header("Content-Type","application/octet-stream");
                if(ct.indexOf('\r')>=0||ct.indexOf('\n')>=0){error(out,502);return;}
                sent=true;headers(out,r.code(),ct,len,cr);
                HlsPayload.copy(data,out,null,len<0);out.flush();
            }
        }catch(IOException|RuntimeException x){
            PreparationException e=failure(x,stage);record(s,e);
            if(!sent) {
                int status=e.httpStatus>=400&&e.httpStatus<=599?e.httpStatus:"timeout".equals(e.reason)?504:502;
                error(out,status);
            }
        }
    }
    private static void writeManifest(OutputStream out,byte[] data,HlsSessionRegistry.Session session,
                                      boolean child)throws IOException{
        boolean first = (child ? session.firstChildWrite : session.firstRootWrite).compareAndSet(false,true);
        String context = "session=" + session.episodeSession + " route=" + session.episodeRoute
                + " stage=manifest_read code=200 type=" + (child ? "child" : "root");
        if (first) Logu.w(TAG,context + " result=write_start bytes=" + data.length);
        headers(out,200,"application/vnd.apple.mpegurl",data.length,null);out.write(data);out.flush();
        if (first) Logu.w(TAG,context + " result=sent");
    }
    private static void error(OutputStream out,int code)throws IOException{headers(out,code,"text/plain",0,null);out.flush();}
    private static void headers(OutputStream out,int status,String type,long len,String range)throws IOException{
        String h="HTTP/1.1 "+status+" proxy\r\nContent-Type: "+type+"\r\n"+
            (range==null?"":"Content-Range: "+range+"\r\n")+
            (len<0?"Transfer-Encoding: chunked":"Content-Length: "+len)+"\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.US_ASCII));
    }
}

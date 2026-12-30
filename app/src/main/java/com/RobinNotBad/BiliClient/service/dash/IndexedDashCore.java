package com.RobinNotBad.BiliClient.service.dash;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.OkHttpClient;

/**
 * IJK loopback source for two *fixed* representations, inspired by BiliClassic LocalStreamProxy.
 * A session token restricts the listener to its tracks; never accepts an upstream address from a peer.
 * Indexed MPD resources are virtual files with strictly bounded extents in the original media.
 */
public final class IndexedDashCore implements Closeable {
    /** Event names are fixed below or in IndexedTransport. No user data/URLs are accepted. */
    public interface Listener { void onEvent(String name,boolean video,long requestId,long x,long y,long z); }

    public static final class Track {
        final List<String> urls;
        final int bandwidth;
        final String codecs, initialization, indexRange;
        public Track(List<String> urls,int bandwidth,String codecs,String initialization,String indexRange) {
            this.urls=urls==null?Collections.<String>emptyList():new ArrayList<>(urls);
            this.bandwidth=bandwidth; this.codecs=codecs; this.initialization=initialization; this.indexRange=indexRange;
        }
    }
    private static final int MAX_PREFIX=256*1024, PROBE=64*1024;
    private static final long PREPARE_MS=1800;
    private static final class Resource {
        final boolean video; final Track spec;
        final IndexedTransport.Track source;
        private Window tail;
        synchronized Window pending(long first,long last) {
            return tail!=null && tail.contains(first,last)?tail:null;
        }
        synchronized Window reserve(long first,long last) {
            if(tail!=null)tail.dropUnlessReading();
            tail=new Window(first,last);return tail;
        }
        synchronized void discardUnrelated(long first,long last) {
            if(tail!=null && !tail.contains(first,last)){tail.dropUnlessReading();tail=null;}
        }
        synchronized void discardForSeek(ParallelPrefetch scheduler){
            if(tail!=null){scheduler.cancelAsync(tail.invalidateIfUnread());tail=null;}
        }
        Resource(boolean v, Track s, IndexedTransport.Policy policy) throws IOException {
            if(s==null) throw new IOException("two tracks required");
            spec=s;video=v;source=new IndexedTransport.Track(v,s.urls,policy);
        }
        String name() {return video?"v.mp4":"a.m4a";}
    }
    /** Only adjacent, indexed bytes; at most 384 KiB/video and 48 KiB/audio per session.
     * The requested slice is streamed first. A successor can briefly await the already in-flight tail.
     * Never cache a partial read or block the decoder for an unbounded speculative read. */
    private static final class Window {
        final long first,last;
        byte[] bytes;
        boolean done,dropped;
        int available,readers;
        synchronized void publish(byte[] b,int count){if(!dropped){bytes=b;available=count;}notifyAll();}
        synchronized boolean attachOrYield(long where){
            if(dropped)return false;
            if(readers==0 && (where<first || where-first>=available)){drop();return false;}
            readers++;return true;
        }
        synchronized void releaseReader(){readers--;}
        synchronized void dropUnlessReading(){if(readers==0)drop();}
        synchronized int copy(long where,byte[] dst,int limit)throws IOException{
            int at=(int)(where-first);
            while(!dropped && !done && available<=at){
                try{wait();}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("closed");}
            }
            if(dropped || bytes==null || at>=available)return -1;
            int count=Math.min(limit,available-at);System.arraycopy(bytes,at,dst,0,count);return count;
        }
        okhttp3.Call speculative;
        Window(long f,long l){first=f;last=l;}
        boolean contains(long f,long l){return f>=first && l>=f && l<=last;}
        // The producer only appends beyond available. A reader can use its
        // complete immutable slice without waiting for unrelated successors.
        synchronized byte[] ready(long through) throws InterruptedException {
            long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(100);
            while(!done && !dropped && through-first>=available) {
                long n=deadline-System.nanoTime();if(n<=0)break;
                TimeUnit.NANOSECONDS.timedWait(this,n);
            }
            return dropped || through-first>=available ? null : bytes;
        }
        synchronized boolean begin(okhttp3.Call c) {if(dropped)return false;speculative=c;return true;}
        synchronized void finish(byte[] b) {if(!dropped)bytes=b;done=true;speculative=null;notifyAll();}
        synchronized okhttp3.Call invalidateIfUnread(){return readers==0?invalidate():null;}
        synchronized okhttp3.Call invalidate(){dropped=true;bytes=null;available=0;notifyAll();return speculative;}
        synchronized void drop(){okhttp3.Call c=invalidate();if(c!=null)c.cancel();}
    }
    private static final class Ready {
        final DashManifest.Track track;
        final DashIndex.Hints hints;
        final DashIndex.Sidx sidx;
        final long offset;
        final byte[] seed;
        Ready(DashManifest.Track t,DashIndex.Hints h,DashIndex.Sidx s,long o,byte[] b) {
            track=t; hints=h; sidx=s; offset=o; seed=b;
        }
    }
    private static final class State {
        final byte[] mpd;
        final Ready video,audio;
        State(String xml,Ready v,Ready a) {mpd=xml.getBytes(StandardCharsets.UTF_8);video=v;audio=a;}
    }
    final IndexedTransport media,index;
    final Resource video,audio;
    private final StartupSegment videoStart,audioStart;
    private final long positionMs;
    final ServerSocket server;
    final String path="/"+UUID.randomUUID().toString()+"/";
    final long durationMs;
    final AtomicBoolean closing=new AtomicBoolean();
    final Set<Socket> peers=Collections.synchronizedSet(new HashSet<Socket>());
    final ExecutorService prep=Executors.newFixedThreadPool(2);
    final ThreadPoolExecutor workers=new ThreadPoolExecutor(4,4,0,TimeUnit.SECONDS,new ArrayBlockingQueue<Runnable>(4));
    final Future<Ready> vf,af;
    private final DashReadFailure demand = new DashReadFailure();
    public DashReadFailure demand() { return demand; }

    final long prepareStarted;
    volatile State published;
    final ParallelPrefetch parallel;
    // Main-thread seek never takes the manifest lock (it may be waiting on the network).
    final Object targetLock=new Object();
    long targetMs;
    volatile boolean interactiveDemandOnly;

    /**
     * An explicit user seek uses the ordinary indexed transport for this and later virtual files.
     * A speculative read already claimed by the decoder may finish, but not acquire new readers.
     * Multiple overlapping data-source changes can upset IJK's native seek request lifecycle;
     * don't let a speculative cache/cancellation alter the foreground seek route or timing.
     */
    public void seekTarget(long ms) {
        if(parallel==null || interactiveDemandOnly)return;
        synchronized(targetLock) {
            if(interactiveDemandOnly)return;
            interactiveDemandOnly=true;
            parallel.retireForInteractiveSeek(Math.max(0,ms));
        }
    }
    /** The one history/comment-start position is known before the user starts scrubbing. */
    public void startupSeekTarget(long ms) {
        if(parallel==null)return;
        synchronized(targetLock) {
            if(interactiveDemandOnly)return;
            long requested=Math.max(0,ms);
            if(targetMs!=requested){
                video.discardForSeek(parallel);audio.discardForSeek(parallel);
                targetMs=requested;
            }
            scheduleTarget();
        }
    }
    private void scheduleTarget() {
        State s=published;
        if(!interactiveDemandOnly && s!=null && s.video!=null && s.audio!=null)
            parallel.plan(s.video.sidx,s.audio.sidx,targetMs);
    }

    public static IndexedDashCore start(Track v,Track a,long durationMs,Listener diag) throws IOException {
        return start(v,a,durationMs,0,diag);
    }
    /** API19/20 retain the indexed DASH baseline. */
    public static boolean isParallelSupported(int platformSdk) { return platformSdk >= 21; }

    public static IndexedDashCore start(Track v, Track a, long durationMs, long positionMs, Listener diag)
            throws IOException {
        return start(v, a, durationMs, positionMs, diag, false, 0);
    }

    public static IndexedDashCore start(Track v, Track a, long durationMs, long positionMs, Listener diag,
                                        boolean requestedParallel, int platformSdk) throws IOException {
        return new IndexedDashCore(v, a, durationMs, diag, IndexedTransport.Client.BASE,
                IndexedTransport.POLICY, requestedParallel, positionMs, platformSdk);
    }

    // Existing device fixture and JVM tests construct these overloads.
    IndexedDashCore(Track vs, Track as, long duration, Listener log, OkHttpClient base,
                    IndexedTransport.Policy policy) throws IOException {
        this(vs, as, duration, 0, log, base, policy);
    }

    IndexedDashCore(Track vs, Track as, long duration, long positionMs, Listener log,
                    OkHttpClient base, IndexedTransport.Policy policy) throws IOException {
        this(vs, as, duration, log, base, policy, false, positionMs, 0);
    }

    IndexedDashCore(Track vs, Track as, long duration, Listener log, OkHttpClient base,
                    IndexedTransport.Policy policy, boolean enableParallel, long initialTargetMs) throws IOException {
        this(vs, as, duration, log, base, policy, enableParallel, initialTargetMs, Integer.MAX_VALUE);
    }

    IndexedDashCore(Track vs, Track as, long duration, Listener log, OkHttpClient base,
                    IndexedTransport.Policy policy, boolean requestedParallel, long initialTargetMs,
                    int platformSdk) throws IOException {
        final boolean enableParallel = requestedParallel && isParallelSupported(platformSdk);
        durationMs=duration;
        video=new Resource(true,vs,policy);audio=new Resource(false,as,policy);
        java.util.concurrent.atomic.AtomicLong sessionIds=new java.util.concurrent.atomic.AtomicLong();
        media=new IndexedTransport(base,policy,log,sessionIds,enableParallel); index=new IndexedTransport(base,policy,log,sessionIds);
        server=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"));
        this.positionMs = initialTargetMs;
        videoStart = new StartupSegment(new IndexedTransport(base, policy, log, sessionIds));
        audioStart = new StartupSegment(new IndexedTransport(base, policy, log, sessionIds));
        if (requestedParallel && !enableParallel)
            media.event("parallel_platform_fallback", false, 0, platformSdk, 0, 0);
        targetMs = Math.max(0, initialTargetMs);
        parallel = enableParallel
                ? new ParallelPrefetch(media, video.source, audio.source, Runtime.getRuntime().maxMemory()) : null;
        prepareStarted=System.nanoTime();
        vf=prep.submit(() -> prepare(video)); af=prep.submit(() -> prepare(audio));
        new Thread(this::accept,"indexed-dash-listen").start();
    }
    public boolean optedIntoParallelExperiment(){return parallel!=null;}
    public String url() {return "http://127.0.0.1:"+server.getLocalPort()+path+"manifest.mpd";}

    private Ready prepare(Resource r) throws IOException {
        DashIndex.Hints hints=DashIndex.Hints.parse(r.spec.initialization,r.spec.indexRange);
        long start=0,end=PROBE-1;
        if(hints!=null) {
            // Coalesce only an adjacent small init: the first init GET then hits the in-memory seed.
            start=(hints.init.first==0 && hints.init.last+1==hints.index.first && hints.index.last<MAX_PREFIX)?0:hints.index.first;
            end=hints.index.last;
            if(end<start || end-start>=MAX_PREFIX) throw new IOException("index exceeds limit");
        }
        Ready ready;
        try(IndexedTransport.Reply body=index.open(r.source,start,end)) {
            long size=body.last-body.first+1;
            if(size<=0 || size>MAX_PREFIX || (hints!=null && body.last!=end)) throw new IOException("index extent");
            byte[] bytes=new byte[(int)size];
            InputStream in=body.response.body().byteStream();int i=0;
            while(i<bytes.length) {
                int n=in.read(bytes,i,bytes.length-i); if(n<=0)throw new IOException("short index");i+=n;
            }
            DashIndex.Sidx parsed=DashIndex.parse(bytes,start,body.total);
            if(hints==null) hints=parsed.inferred;
            if(hints==null || parsed.box.first<hints.index.first || parsed.box.last>hints.index.last)
                throw new IOException("inconsistent index");
            DashManifest.Track track=new DashManifest.Track(r.video,r.name(),r.spec.bandwidth,r.spec.codecs,hints,parsed);
            index.event("index_ready",r.video,body.id,parsed.segments.size(),size,IndexedTransport.ms(prepareStarted));
            ready=new Ready(track,hints,parsed,start,bytes);
        }
        int part=StartupSegment.locate(ready.sidx,positionMs);
        if (parallel == null && part >= 0 && !closing.get()) {
            DashIndex.Range range=ready.sidx.segments.get(part).range;
            if(range.first<ready.offset || range.last-ready.offset>=ready.seed.length) {
                StartupSegment startup=r.video?videoStart:audioStart;
                startup.start(prep,r.source,part,range.first,expandedEnd(r,ready,part,range.last,null));
            }
        }
        return ready;
    }
    private Ready await(Future<Ready> f) throws Exception {
        long left=TimeUnit.MILLISECONDS.toNanos(PREPARE_MS)-(System.nanoTime()-prepareStarted);
        return f.get(Math.max(0,left),TimeUnit.NANOSECONDS);
    }
    private synchronized State manifest() {
        if(published!=null)return published;
        Ready v=null,a=null;
        try {
            v=await(vf);a=await(af);
            String xml=DashManifest.build(durationMs,v.track,a.track,true);
            published=new State(xml,v,a);
            if(parallel!=null) synchronized(targetLock){scheduleTarget();}
            index.event("manifest_indexed",false,0,v.sidx.segments.size(),a.sidx.segments.size(),IndexedTransport.ms(prepareStarted));
        } catch(Exception unavailable) {
            // In particular, a missing/malformed index is not a reason to deny normal playback.
            videoStart.close();audioStart.close();
            published=new State(fallback(),null,null);
            index.event("manifest_baseurl_fallback",false,0,v==null?0:1,a==null?0:1,IndexedTransport.ms(prepareStarted));
        } finally {
            vf.cancel(true);af.cancel(true);index.close();prep.shutdown();
        }
        return published;
    }
    private String fallback() {
        return "<MPD xmlns='urn:mpeg:dash:schema:mpd:2011' type='static' minBufferTime='PT1S' "+
            "profiles='urn:mpeg:dash:profile:isoff-on-demand:2011'"+
            (durationMs>0?" mediaPresentationDuration='PT"+(durationMs/1000.0)+"S'":"")+
            "><Period>"+bare(video)+bare(audio)+"</Period></MPD>";
    }
    private static String bare(Resource r) {
        String type=r.video?"video":"audio";
        return "<AdaptationSet mimeType='"+type+"/mp4' contentType='"+type+"'><Representation id='"+type+
           "' bandwidth='"+Math.max(1,r.spec.bandwidth)+"'><BaseURL>"+r.name()+"</BaseURL></Representation></AdaptationSet>";
    }
    private void accept() {
        try {
            while(!closing.get()) {
                Socket socket=server.accept();
                synchronized(peers) { if(closing.get()){socket.close();break;} peers.add(socket); }
                long ticket=demand.generation();
                try {workers.execute(() -> serve(socket,ticket));}
                catch(RejectedExecutionException busy){peers.remove(socket);socket.close();media.event("worker_busy",false,0,0,0,0);}
                catch(OutOfMemoryError failure) {
                    // ART reports native worker startup EAGAIN as an Error, not a pool rejection.
                    // End this session once. Do not retry thread creation or hide heap exhaustion.
                    if (!nativeWorkerUnavailable(failure.getMessage())) throw failure;
                    socket.close();
                    peers.remove(socket);
                    break;
                }
            }
        } catch(IOException ignored) {} finally {
            close();
            releaseOnListenerExit();
        }
    }
    // Match only ART's observed pthread_create/EAGAIN format, without allocating a regex or stack trace.
    private static boolean nativeWorkerUnavailable(String reason) {
        final String prefix = "pthread_create (", suffix = "KB stack) failed: Try again";
        if (reason == null || !reason.startsWith(prefix) || !reason.endsWith(suffix)) return false;
        int start = prefix.length(), end = reason.length() - suffix.length();
        if (end <= start || end - start > 10 || reason.charAt(start) == '0') return false;
        for (int i = start; i < end; i++) {
            char c = reason.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }
    private static String line(InputStream in) throws IOException {
        StringBuilder s=new StringBuilder();
        for(int i=0;i<2048;i++) {
            int c=in.read(); if(c<0)throw new IOException("unexpected eof");
            if(c=='\n')return s.toString(); if(c!='\r')s.append((char)c);
        }
        throw new IOException("line too long");
    }
    private static void write(OutputStream o,String s) throws IOException {o.write(s.getBytes(StandardCharsets.US_ASCII));}
    private final class LocalResponse extends OutputStream {
        final OutputStream socket;
        final boolean video;
        final long id,at=System.nanoTime();
        long bodyBytes;
        int status;
        LocalResponse(OutputStream out,boolean v,int part,DashIndex.Range absolute){
            socket=out;video=v;id=media.ids.incrementAndGet();
            media.event("local_begin",v,id,absolute==null?-1:absolute.first,absolute==null?-1:absolute.last,part);
        }
        public void write(int b)throws IOException{socket.write(b);if(status!=0)bodyBytes++;}
        public void write(byte[] b,int offset,int length)throws IOException{socket.write(b,offset,length);if(status!=0)bodyBytes+=length;}
        void finish(){media.event("local_end",video,id,status,bodyBytes,IndexedTransport.ms(at));}
    }
    private static void status(OutputStream o,int code){
        if(o instanceof LocalResponse)((LocalResponse)o).status=code;
    }
    private static void error(OutputStream o,int status,String label) throws IOException {
        write(o,"HTTP/1.1 "+status+" "+label+"\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");status(o,status);
    }
    private void serve(Socket socket,long ticket) {
        try(Socket s=socket) {
            s.setSoTimeout(5000);
            InputStream in=new BufferedInputStream(s.getInputStream()); OutputStream out=s.getOutputStream();
            String req=line(in);String[] p=req.split(" ",-1);
            if(p.length!=3 || !p[0].equals("GET") || !p[1].startsWith(path)) {error(out,404,"Not Found");return;}
            String file=p[1].substring(path.length()),range=null;
            for(int n=0;;n++) {
                String h=line(in);if(h.isEmpty())break;
                if(n==31) {error(out,431,"Headers Too Large");return;}
                if(h.regionMatches(true,0,"Range:",0,6)) {
                    if(range!=null){error(out,416,"Bad Range");return;} range=h.substring(6).trim();
                }
            }
            if("manifest.mpd".equals(file)) {
                byte[] bytes=manifest().mpd;
                long[] limits=bounds(range,bytes.length);
                if(limits==null){error(out,416,"Bad Range");return;}
                headers(out,range!=null,limits[0],limits[1],bytes.length,"application/dash+xml");
                out.write(bytes,(int)limits[0],(int)(limits[1]-limits[0]+1));return;
            }
            Resource r=(file.equals("v.mp4") || file.startsWith("v.mp4/"))?video:
                       (file.equals("a.m4a") || file.startsWith("a.m4a/"))?audio:null;
            if(r==null){error(out,404,"Not Found");return;}
            String suffix=file.substring(r.name().length());
            Ready ready=null;
            DashIndex.Range bound=null;int part=-1;
            if(!suffix.isEmpty()) {
                State m=manifest();ready=r.video?m.video:m.audio;
                if(ready==null){error(out,404,"Not Found");return;}
                if(suffix.equals("/init.mp4")) bound=ready.hints.init;
                else {
                    int i=partIndex(suffix);
                    if(i<0 || i>=ready.sidx.segments.size()){error(out,404,"Not Found");return;}
                    part=i;bound=ready.sidx.segments.get(i).range;
                }
            }
            if(parallel!=null && media.listener!=null){
                LocalResponse trace=new LocalResponse(out,r.video,part,bound);
                try{serveMedia(trace,r,ready,bound,part,range,ticket);}finally{trace.finish();}
            }else serveMedia(out,r,ready,bound,part,range,ticket);
        } catch(IOException ignored) {
            // Closing a peer on a normal seek aborts only that HTTP response. Never append another response to it.
        } finally {peers.remove(socket);}
    }
    private static int partIndex(String suffix) {
        if(!suffix.startsWith("/s") || !suffix.endsWith(".m4s") || suffix.length()>12)return -1;
        String n=suffix.substring(2,suffix.length()-4);
        if(n.isEmpty())return -1;
        int v=0;for(int i=0;i<n.length();i++){char c=n.charAt(i);if(c<'0'||c>'9')return -1;v=10*v+c-'0';}
        return v;
    }
    // Strict single-range requests only. Unknown length retains an open-ended physical read.
    static long[] bounds(String range,long total) {
        long first=0,last=-1;
        if(range!=null) {
            if(!range.matches("bytes=[0-9]{1,19}-[0-9]{0,19}"))return null;
            int dash=range.indexOf('-');
            try {
                first=Long.parseLong(range.substring(6,dash));
                if(dash+1<range.length())last=Long.parseLong(range.substring(dash+1));
            } catch(NumberFormatException bad){return null;}
            if(last>=0 && last<first)return null;
        }
        if(total>=0){if(first>=total)return null;last=last<0?total-1:Math.min(last,total-1);}
        return new long[]{first,last};
    }
    private static void headers(OutputStream out,boolean partial,long f,long l,long total,String type) throws IOException {
        write(out,"HTTP/1.1 "+(partial?"206 Partial Content":"200 OK")+"\r\nContent-Type: "+type+
            "\r\nAccept-Ranges: bytes\r\nConnection: close\r\nContent-Length: "+(l-f+1)+
            (partial?"\r\nContent-Range: bytes "+f+"-"+l+"/"+total:"")+"\r\n\r\n");status(out,partial?206:200);
    }
    private static long expandedEnd(Resource r, Ready ready, int part, long last, ParallelPrefetch.Lane lane) {
        long expanded=last;
        long budget=r.video?384*1024L:48*1024L;
        // No prefetch across non-contiguous references or more than the next three segments.
        for(int n=part+1;n<ready.sidx.segments.size() && n<=part+3;n++){
            DashIndex.Range next=ready.sidx.segments.get(n).range;
            if (next.first != expanded + 1 || next.last - last > budget
                    || (lane != null && lane.containsPlannedBytes(next))) break;
            expanded=next.last;
        }
        return expanded;
    }

    private IOException missingSuffix(long ticket, Resource r, long pos, ParallelPrefetch.Lane lane,
                                      ParallelPrefetch.Flight f, IOException failure) {
        if (!closing.get()) {
            demand.missing(ticket,r.video,pos);
            lane.discardFailed(f);
        }
        return failure;
    }

    private void serveMedia(OutputStream out, Resource r, Ready ready, DashIndex.Range bound,int part,String range,long ticket) throws IOException {
        long size=bound!=null?bound.last-bound.first+1:-1;
        long[] limits=bounds(range,size);
        if(limits==null){error(out,416,"Bad Range");return;}
        long offset=bound==null?0:bound.first,first=offset+limits[0],last=limits[1]<0?-1:offset+limits[1];
        if(out instanceof LocalResponse)media.event("local_range",r.video,((LocalResponse)out).id,first,last,range==null?0:1);
        String type=r.video?"video/mp4":"audio/mp4";
        if(ready!=null && first>=ready.offset && last>=first && last-ready.offset<ready.seed.length) {
            headers(out,range!=null,limits[0],limits[1],size,type);
            demand.delivered(ticket,r.video,first,last);
            out.write(ready.seed,(int)(first-ready.offset),(int)(last-first+1));
            media.event("index_seed_hit",r.video,0,first,last,0);return;
        }
        ParallelPrefetch.Lane lane=parallel!=null && ready!=null && !interactiveDemandOnly?parallel.lane(r.video):null;
        if(lane!=null && part>=0) {
            ParallelPrefetch.Flight f=lane.match(first,last);
            if(f!=null){
                long pos=first,stop=Math.min(last,f.last),at=System.nanoTime();
                byte[] buf=new byte[ParallelPrefetch.BLOCK];boolean sent=false;
                lane.event("prefetch_hit",f,first,last,f.last);
                try{
                while(pos<=stop){
                    int n=lane.copy(f,pos,buf,(int)Math.min(stop-pos+1,buf.length));
                    if(n<0 || (!sent && stop<last && f.strong==null))break;
                    if(!sent){headers(out,range!=null,limits[0],limits[1],size,type);sent=true;}
                    if(pos+n>last)demand.delivered(ticket,r.video,first,last);
                    out.write(buf,0,n);pos+=n;
                }
                }finally{lane.releaseReader(f);}
                lane.event("prefetch_served",f,first,pos-first,IndexedTransport.ms(at));
                if(pos>last)return;
                if(sent){
                    // A signed URL and Content-Length alone are not a representation validator.
                    if(f.strong==null)throw missingSuffix(ticket,r,pos,lane,f,
                            new IOException("cannot splice an unvalidated prefix"));
                    // A long part or an interrupted speculative body: request only the missing
                    // suffix, preserving all origin validation. Do not write a second HTTP header.
                    lane.enterDemand();
                    try {
                        IndexedTransport.Reply reply;
                        try { reply=media.open(r.source,pos,last); }
                        catch (IOException failure) { throw missingSuffix(ticket,r,pos,lane,f,failure); }
                        try (IndexedTransport.Reply tail=reply) {
                            if(tail.first!=pos || tail.last!=last || f.total!=tail.total ||
                                    !f.strong.equals(IndexedTransport.strong(tail.response.header("ETag"))))
                                throw missingSuffix(ticket,r,pos,lane,f,new IOException("suffix identity changed"));
                            InputStream in=tail.response.body().byteStream();long origin=pos;
                            while(pos<=last){
                                int n;
                                try {
                                    n=in.read(buf,0,(int)Math.min(last-pos+1,buf.length));
                                    if(n<=0)throw new IOException("short suffix");
                                } catch (IOException failure) {
                                    throw missingSuffix(ticket,r,pos,lane,f,failure);
                                }
                                // A local write failure (e.g. discarded by IJK on seek) is not an origin gap.
                                if(pos+n>last)demand.delivered(ticket,r.video,first,last);
                                out.write(buf,0,n);pos+=n;
                            }
                            media.event("media_written",r.video,tail.id,pos-origin,last-origin+1,IndexedTransport.ms(at));
                        }
                    } finally {lane.leaveDemand();}
                    return;
                }
            }
        }
        if(lane!=null)media.event("prefetch_miss",r.video,0,first,last,part);
        // Existing adjacent tail cache is checked before entering the network lane, so hits
        // never wait behind a speculative transfer.
        Window pending=r.pending(first,last);
        if(pending!=null && lane!=null && !pending.attachOrYield(first)){
            // Do not wait on an unread adjacent speculative tail. If it hasn't started yet,
            // invalidate prevents its owner from ever reading it; no foreground body is aborted.
            pending=null;
        }
        if(pending!=null && lane!=null){
            long pos=first;byte[] buf=new byte[ParallelPrefetch.BLOCK];
            try{
            while(pos<=last){
                int n=pending.copy(pos,buf,(int)Math.min(last-pos+1,buf.length));
                if(n<0)break;
                if(pos==first)headers(out,range!=null,limits[0],limits[1],size,type);
                if(pos+n>last)demand.delivered(ticket,r.video,first,last);
                out.write(buf,0,n);pos+=n;
            }
            if(pos>last){media.event("segment_cache_hit",r.video,0,first,last,0);return;}
            if(pos>first) {
                // Only this decoder's partially served slice is missing. An unclaimed
                // speculative tail, or EOF beyond the requested slice, is immaterial.
                if(!closing.get()) demand.missing(ticket,r.video,pos);
                throw new IOException("interrupted adjacent segment");
            }
            }finally{pending.releaseReader();}
        } else if(pending!=null) {
            try {
                byte[] data=pending.ready(last);
                if(data!=null) {
                    headers(out,range!=null,limits[0],limits[1],size,type);
                    demand.delivered(ticket,r.video,first,last);
                    out.write(data,(int)(first-pending.first),(int)(last-first+1));
                    media.event("segment_cache_hit",r.video,0,first,last,0);return;
                }
            } catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("closed");}
        }
        if(lane!=null){
            r.discardUnrelated(first,last); // preempt only the speculative tail, before taking a network slot
            lane.enterDemand();
        }
        try {serveOrigin(out,r,ready,bound,part,range,limits,size,first,last,type,lane,ticket);}
        finally {if(lane!=null)lane.leaveDemand();}
    }
    private void serveOrigin(OutputStream out, Resource r,Ready ready,DashIndex.Range bound,int part,String range,
                             long[] limits,long size,long first,long last,String type,ParallelPrefetch.Lane lane,long ticket)throws IOException {
        r.discardUnrelated(first,last);
        StartupSegment startup=r.video?videoStart:audioStart;
        long expanded=last;
        if (part >= 0 && bound != null && first == bound.first && last == bound.last
                && (parallel != null || !startup.probingBeforeResume(part)))
            expanded = expandedEnd(r, ready, part, last, lane);
        Window tail = expanded > last ? r.reserve(last + 1, expanded) : null;
        try {
            IndexedTransport.Reply reply;
            try {
                // Main's startup prewarm and P2 are mutually exclusive: they must not
                // open two origin responses for the same startup part.
                reply = parallel == null ? startup.take(part, first, expanded) : null;
                if (reply != null) media.event("startup_hit", r.video, reply.id, part, first, expanded);
                else if (lane == null) reply = media.openBaseline(r.source, first, expanded);
                else reply = media.open(r.source, first, expanded);
            }
            catch(IOException unreachable){
                if (!closing.get()) demand.missing(ticket,r.video,first);
                error(out,502,"Media unavailable");return;
            }
            try(IndexedTransport.Reply body=reply) {
                long actual=(tail==null?body.last:last)-body.first+1;
                if(bound!=null && body.last!=expanded){error(out,502,"Media extent changed");return;}
                headers(out,range!=null,limits[0],limits[0]+actual-1,size<0?body.total:size,type);
                InputStream in=body.response.body().byteStream();byte[] buf=new byte[32768];long written=0,started=System.nanoTime();
                try {
                    while(written<actual) {
                        int n;
                        try {
                            n=in.read(buf,0,(int)Math.min(buf.length,actual-written));
                            if(n<=0)throw new IOException("incomplete media");
                        } catch(IOException failure) {
                            if (!closing.get()) demand.missing(ticket,r.video,first+written);
                            throw failure;
                        }
                        // Publish satisfaction of the demand before IJK can consume
                        // its last byte and synchronously report completion.
                        if (written+n==actual) demand.delivered(ticket,r.video,first,first+actual-1);
                        out.write(buf,0,n);written+=n;
                    }
                } finally {media.event("media_written",r.video,body.id,written,actual,IndexedTransport.ms(started));}
                if(tail!=null && tail.begin(body.call)) {
                    byte[] bytes=new byte[(int)(expanded-last)];int i=0;
                    while(i<bytes.length){
                        int n=in.read(bytes,i,bytes.length-i);
                        if(n<=0)throw new IOException("incomplete tail");i+=n;
                        tail.publish(bytes,i);
                    }
                    tail.finish(bytes);
                    media.event("segment_prefetch",r.video,body.id,tail.first,tail.last,bytes.length);
                }
            }
        } finally {if(tail!=null) synchronized(tail){if(!tail.done)tail.finish(null);}}
    }

    /** Wake the existing acceptor to clean up I/O; no new thread is needed during an OOM. */
    @Override public void close() {
        if(!closing.compareAndSet(false,true))return;
        demand.reset();
        try{server.close();}catch(IOException ignored){}
    }

    /** Runs on the acceptor, never on a UI callback. Do not drain upstream bodies here. */
    private void releaseOnListenerExit() {
        synchronized(peers) {
            for (Socket peer : peers) try{peer.close();}catch(IOException ignored){}
        }
        vf.cancel(true);af.cancel(true);
        try {
            index.close();media.close();
            videoStart.close();audioStart.close();
        } finally {
            workers.shutdownNow();prep.shutdownNow();
            if(parallel!=null)parallel.closeOnListenerExit();
        }
    }
}

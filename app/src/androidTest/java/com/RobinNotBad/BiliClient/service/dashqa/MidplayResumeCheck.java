package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okio.Buffer;
import okio.ForwardingSource;
import okio.Okio;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.MediaType;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Disposable guest, real player and gestures. No synthetic completion or seek callbacks. */
final class MidplayResumeCheck {
    private static void check(boolean value,String message) {
        if (!value) throw new AssertionError(message);
    }
    private final byte[][] data = new byte[2][];
    private final int[] limit = new int[2];
    private final AtomicInteger cuts = new AtomicInteger(), restored = new AtomicInteger(), invalid = new AtomicInteger();
    private volatile boolean online;

    MidplayResumeCheck(OkHttpClient client,String prefix,boolean singleFileTracks) throws Exception {
        for (int i=0;i<2;i++) {
            try (Response r=client.newCall(new Request.Builder().url(prefix+(i==0?"video":"audio")+".mp4").build()).execute()) {
                check(r.code()==200 && r.body().contentLength()>0 && r.body().contentLength()<2097152,"fixture response");
                data[i]=r.body().bytes();
            }
            ByteBuffer b=ByteBuffer.wrap(data[i]);
            for (int p=0,n=0;p+8<=b.limit();) {
                int size=b.getInt(p);
                check(size>=8 && size<=b.limit()-p,"box size");
                if (b.getInt(p+4)==0x6d6f6f66 && ++n==8) limit[i]=p;
                // mov_read_sidx probes the last four bytes when the index does not
                // cover the entire object. On a small single-file track this can
                // wait for the very bytes gated on first playback. Leave every
                // indexed byte intact and omit only the optional trailing mfra.
                if (singleFileTracks && b.getInt(p+4)==0x6d667261) {
                    check(p+size==b.limit() && b.getInt(b.limit()-4)==size && limit[i]>0,"unexpected mfra");
                    data[i]=java.util.Arrays.copyOf(data[i],p);
                }
                p+=size;
            }
            check(limit[i]>0,"missing eighth fragment");
        }
    }

    private static final int PREFIX=1024;
    private boolean tail, parallel;
    private final AtomicInteger warm=new AtomicInteger(), served=new AtomicInteger();
    private final CountDownLatch prefixes=new CountDownLatch(2);

    void tailScenario(boolean enabled) { tail=true; parallel=enabled; }
    void observe(String event,int i,long first,long bytes) {
        if (first!=limit[i] || bytes!=PREFIX) return;
        if ("prefetch_finish".equals(event)) {
            mark(warm,i);
            prefixes.countDown();
        } else if ("prefetch_served".equals(event)) mark(served,i);
    }
    void awaitPrefixes() throws InterruptedException {
        check(prefixes.await(5,TimeUnit.SECONDS) && warm.get()==3,"missing planned prefixes "+requests);
    }

    // A response shorter than the requested last subsegment is a speculative
    // prefix. Interrupt it after 1 KiB. Only the exact suffix GET will get 503.
    private Response shortPrefix(Response response) {
        ResponseBody body=response.body();
        ForwardingSource source=new ForwardingSource(body.source()) {
            long left=PREFIX;
            @Override public long read(Buffer sink,long count) throws IOException {
                if (left==0) throw new IOException("synthetic truncated prefix");
                long n=super.read(sink,Math.min(count,left));
                if (n>0) left-=n;
                return n;
            }
        };
        return response.newBuilder().body(ResponseBody.create(body.contentType(),body.contentLength(),
                Okio.buffer(source))).build();
    }

    // Only the isolated indexed fixture client. Init/SIDX and earlier segments still use
    // the pinned local HTTPS origin. Fail subsequent Range starts, including fallback attempts.
    Response intercept(okhttp3.Interceptor.Chain chain) throws java.io.IOException {
        Request q=chain.request();
        String path=q.url().encodedPath();
        String root=tail?"/tail/":"/cdn/";
        int i=(root+"video.mp4").equals(path)?0:(root+"audio.mp4").equals(path)?1:-1;
        String range=q.header("Range");
        if (i<0 || !q.url().isHttps() || !"10.0.2.2".equals(q.url().host()) || q.url().port()!=18726
                || q.header("Cookie")!=null || q.header("Authorization")!=null
                || range==null || !range.matches("bytes=[0-9]{1,8}-[0-9]{0,8}")) {
            invalid.incrementAndGet();
            throw new java.io.IOException("unexpected indexed fixture request");
        }
        int from=Integer.parseInt(range.substring(6,range.indexOf('-')));
        record(i,from);
        if (!online && (tail?from==limit[i]+PREFIX:from>=limit[i])) {
            awaitPlayback();
            cut(i);
            return new Response.Builder().request(q).protocol(Protocol.HTTP_1_1).code(503).message("synthetic outage")
                    .body(ResponseBody.create(null,new byte[0])).build();
        }
        Response r=chain.proceed(q);
        if (tail && !online && from==limit[i] && r.code()==206
                && r.body().contentLength()<data[i].length-limit[i]-1024)
            return shortPrefix(r);
        // A loopback burst can put the demux thread inside awaitPlayback()
        // before IJK's packet-driven buffering check has started rendering.
        // Bound only pre-roll throughput. No hold on first frame, seek or replay.
        if (r.code()==206 && from>0 && moving.getCount()!=0 && !online)
            return paced(r,i==0?32768:20480);
        if (online && r.code()==206 && from>0) resumed(i);
        return r;
    }

    private static Response paced(Response response,int bytesPerSecond) {
        ResponseBody body=response.body();
        ForwardingSource source=new ForwardingSource(body.source()) {
            final long start=System.nanoTime();
            long sent;
            @Override public long read(Buffer sink,long count) throws IOException {
                long n=super.read(sink,Math.min(count,4096L));
                if (n<=0) return n;
                sent+=n;
                long remaining=sent*1000000000L/bytesPerSecond-(System.nanoTime()-start);
                if (remaining>0) try {
                    TimeUnit.NANOSECONDS.sleep(remaining);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted synthetic prefix",interrupted);
                }
                return n;
            }
        };
        return response.newBuilder().body(ResponseBody.create(body.contentType(),body.contentLength(),
                Okio.buffer(source))).build();
    }

    // Supply just the per-page core built by FixtureDecoder with its test-only CA. No
    // global trust/client replacement, callback injection, or production URL exception.
    private static final class CoreOwner implements Application.ActivityLifecycleCallbacks {
        final Object core;
        Activity owner;
        CoreOwner(Object core) { this.core=core; }
        @Override public void onActivityCreated(Activity page,Bundle state) {
            if (!(page instanceof PlayerActivity)) return;
            try {
                Field f=field(PlayerActivity.class,"indexedDashCore");
                check(owner==null && f.get(page)==null,"unexpected prior core");
                f.set(page,core);
                owner=page;
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityResumed(Activity a) {}
        @Override public void onActivityPaused(Activity a) {}
        @Override public void onActivityStopped(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a,Bundle b) {}
        @Override public void onActivityDestroyed(Activity a) {}
    }

    private final CountDownLatch moving=new CountDownLatch(1);
    private final StringBuffer requests=new StringBuffer();
    private final AtomicInteger mask=new AtomicInteger(), resumedTracks=new AtomicInteger();
    private final ExecutorService workers=Executors.newFixedThreadPool(4);
    private final ConcurrentHashMap<Socket,Boolean> live=new ConcurrentHashMap<>();

    private void record(int i,int from) {
        if (requests.length()<256) requests.append(" "+i+"@"+from+(online?"+":moving.getCount()==0?"-":"p"));
    }
    private void resumed(int i) {
        restored.incrementAndGet();
        mark(resumedTracks,i);
    }
    private void cut(int i) {
        cuts.incrementAndGet();
        mark(mask,i);
    }
    private static void mark(AtomicInteger mask,int i) {
        int old;
        do { old=mask.get(); } while (!mask.compareAndSet(old,old|(1<<i)));
    }

    private void awaitPlayback() throws IOException {
        try {
            if (moving.await(15,TimeUnit.SECONDS)) return;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        invalid.incrementAndGet();
        throw new IOException("missing playback gate");
    }

    // Keep the response OPEN after the seven complete fragments until the real player
    // has rendered and advanced. Initial MP4 probes may also request the tail index.
    private void serve(Socket peer) {
        try (Socket socket=peer) {
            socket.setSoTimeout(5000);
            BufferedReader input=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII));
            String line=input.readLine();
            int i="GET /video.mp4 HTTP/1.1".equals(line)?0:"GET /audio.mp4 HTTP/1.1".equals(line)?1:-1;
            String range=null;
            for (int n=0;n<48;n++) {
                line=input.readLine();
                if (line==null) return;
                if (line.isEmpty()) break;
                if (line.regionMatches(true,0,"Range:",0,6)) range=line.substring(6).trim();
                if (line.regionMatches(true,0,"Cookie:",0,7) || line.regionMatches(true,0,"Authorization:",0,14)
                        || n==47) i=-1;
            }
            if (i<0 || (range!=null && !range.matches("bytes=[0-9]{1,8}-[0-9]{0,8}"))) {
                invalid.incrementAndGet();
                return;
            }
            int size=data[i].length,from=0,end=size;
            if (range!=null) {
                int dash=range.indexOf('-');
                from=Integer.parseInt(range.substring(6,dash));
                if (dash+1<range.length()) end=Math.min(size,1+Integer.parseInt(range.substring(dash+1)));
            }
            record(i,from);
            OutputStream out=socket.getOutputStream();
            if (from>=end || (!online && from>=limit[i] && moving.getCount()==0)) {
                String status=from>=end?"416 Range Not Satisfiable":"503 Service Unavailable";
                out.write(("HTTP/1.1 "+status+"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                return;
            }
            String status=range==null?"200 OK":"206 Partial Content\r\nContent-Range: bytes "+from+"-"+(end-1)+"/"+size;
            out.write(("HTTP/1.1 "+status+"\r\nConnection: close\r\nAccept-Ranges: bytes\r\nContent-Type: "+
                    (i==0?"video":"audio")+"/mp4\r\nContent-Length: "+(end-from)+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            int stop=online || from>=limit[i]?end:Math.min(limit[i],end);
            out.write(data[i],from,stop-from);
            out.flush();
            if (stop<end) {
                awaitPlayback();
                cut(i);
            } else if (online && stop>limit[i]) resumed(i);
        } catch (IOException ignored) { /* Native probes can abandon a response. */ }
        finally { live.remove(peer); }
    }

    private void accept(ServerSocket server) {
        try {
            for (int n=0;n<48;n++) {
                Socket peer=server.accept();
                live.put(peer,Boolean.TRUE);
                workers.execute(()->serve(peer));
            }
            invalid.incrementAndGet();
        } catch (IOException e) { if (!server.isClosed()) invalid.incrementAndGet(); }
    }

    private static Field field(Class<?> type,String name) throws NoSuchFieldException {
        Field f=type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static final class Sample {
        IjkMediaPlayer player;
        Object proxy;
        boolean playing,paused,finished,error,ready,rendered,focus;
        long clock,position,duration,gesture;
        int x,y;
        Sample(Instrumentation inst,PlayerActivity page) throws Exception {
            AtomicReference<Exception> failure=new AtomicReference<>();
            inst.runOnMainSync(()->{
                try {
                    Class<?> c=PlayerActivity.class;
                    player=(IjkMediaPlayer)field(c,"ijkPlayer").get(page);
                    proxy=field(c,"dashProxy").get(page);
                    Object core=field(c,"indexedDashCore").get(page);
                    if (core!=null) {
                        check(proxy==null,"ambiguous DASH owner");
                        proxy=core;
                    }
                    playing=field(c,"isPlaying").getBoolean(page);
                    paused=field(c,"userPaused").getBoolean(page);
                    finished=field(c,"finishWatching").getBoolean(page);
                    ready=field(c,"isPrepared").getBoolean(page);
                    rendered=field(c,"hasRenderedVideo").getBoolean(page);
                    error=field(c,"playerError").getBoolean(page);
                    position=field(c,"video_now").getInt(page);
                    duration=field(c,"video_all").getInt(page);
                    gesture=field(c,"doubleTapSeekTimestamp").getLong(page);
                    View view=(View)field(c,"layout_control").get(page);
                    int[] point=new int[2];
                    view.getLocationOnScreen(point);
                    x=point[0]+view.getWidth()*3/8;
                    y=point[1]+view.getHeight()*2/5;
                    focus=view.isShown() && view.hasWindowFocus() && view.getWidth()>0 && view.getHeight()>0;
                } catch(Exception e) { failure.set(e); }
            });
            if (failure.get()!=null) throw failure.get();
            clock=ready && player!=null?player.getCurrentPosition():-1;
        }
        void report(Instrumentation inst,String phase) {
            Bundle b=new Bundle();
            b.putString("stream","\nMIDPLAY "+phase+" t="+SystemClock.elapsedRealtime()+" clock="+clock+
                    " sampled="+position+" duration="+duration+" ready="+ready+" played="+rendered+
                    " playing="+playing+" paused="+paused+" completion="+finished+" error="+error+" focus="+focus+"\n");
            inst.sendStatus(0,b);
        }
    }

    private static void tap(Instrumentation inst,Sample s) {
        long down=SystemClock.uptimeMillis();
        for (int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
            MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,s.x,s.y,0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { inst.sendPointerSync(e); } finally { e.recycle(); }
            if (action==MotionEvent.ACTION_DOWN) SystemClock.sleep(35);
        }
    }

    private static void naturalEndAndReplay(Instrumentation inst,PlayerActivity page,Sample resumed) throws Exception {
        long deadline=SystemClock.elapsedRealtime()+12000;
        Sample end;
        do {
            SystemClock.sleep(80);
            end=new Sample(inst,page);
            check(end.player==resumed.player && end.proxy==resumed.proxy && !end.error,"lost session on way to tail");
            if (end.paused && !end.playing) break;
        } while (SystemClock.elapsedRealtime()<deadline);
        end.report(inst,"natural-end");
        check(end.ready && end.finished && end.paused && !end.playing && end.focus
                && end.clock>=end.duration-1000,"no true completion");
        tap(inst,end);
        SystemClock.sleep(75);
        tap(inst,end);
        deadline=SystemClock.elapsedRealtime()+8000;
        while (SystemClock.elapsedRealtime()<deadline) {
            Sample replay=new Sample(inst,page);
            check(replay.player==end.player && replay.proxy==end.proxy && !replay.error,"lost session on replay");
            if (replay.gesture>end.gesture && replay.playing && replay.clock>=500 && replay.clock<3000) {
                replay.report(inst,"intentional-replay");
                return;
            }
            SystemClock.sleep(60);
        }
        throw new AssertionError("true tail did not replay");
    }

    private String exercise(Instrumentation inst,PlayerActivity page,Object core) throws Exception {
        long deadline=SystemClock.elapsedRealtime()+30000;
        Sample middle=null,s;
        long frozenAt=0, frozenClock=-1, pauseGesture=-1;
        do {
            SystemClock.sleep(80);
            s=new Sample(inst,page);
            if (middle==null && s.playing && s.rendered && s.clock>=1500 && s.clock<5000) {
                middle=s;
                s.report(inst,"moving");
                moving.countDown();
            }
            if (tail && !parallel && middle!=null && s.clock>8500 && s.playing && s.rendered) {
                check(s.player==middle.player && s.proxy==core && !s.error && !s.finished,"control session changed");
                naturalEndAndReplay(inst,page,s);
                check(cuts.get()==0 && invalid.get()==0 && warm.get()==0 && served.get()==0,"control used prefix");
                return "PASS DASH-MIDPLAY api="+Build.VERSION.SDK_INT+" tail=off replay=true crossed="+s.clock;
            }
            if (s.error || (s.ready && !s.playing && s.paused)) break;
            // The single-file demuxer can keep the play intent set while its
            // clock is frozen. Exercise the actual pause gesture in that state.
            // Indexed must still reach its own stop, without any injected pause.
            if (core==null && middle!=null && mask.get()==3 && s.playing && s.ready
                    && s.focus && !s.finished && s.clock>=4500 && s.clock<9000 && pauseGesture<0) {
                long now=SystemClock.elapsedRealtime();
                if (frozenClock!=s.clock) {
                    frozenClock=s.clock;
                    frozenAt=now;
                } else if (now-frozenAt>=2500) {
                    check(s.player==middle.player && s.proxy==middle.proxy,"stall changed session");
                    s.report(inst,"frozen");
                    pauseGesture=s.gesture;
                    tap(inst,s);
                    SystemClock.sleep(75);
                    tap(inst,s);
                }
            } else frozenClock=-1;
        } while (SystemClock.elapsedRealtime()<deadline);
        s.report(inst,"interrupted");
        check(middle!=null && s.player==middle.player && s.proxy!=null && s.proxy==middle.proxy && (core==null || s.proxy==core)
                && s.ready && !s.error && s.paused && !s.playing && s.focus && cuts.get()>=2 && mask.get()==3
                && s.clock>=4500 && s.clock<9000 && s.duration>=11000,"no middle stop cuts="+cuts.get()+" mask="+mask+" invalid="+invalid+" tracks="+requests);
        if (tail) {
            check(parallel && served.get()==3 && warm.get()==3,"missing delivered prefixes");
            Bundle evidence=new Bundle();
            evidence.putString("stream","\nMIDPLAY tail prefix=1024 served=3 suffix503="+cuts.get()+" tracks="+requests+"\n");
            inst.sendStatus(0,evidence);
        }
        if (pauseGesture>=0) {
            check(s.gesture>pauseGesture && !s.finished,"missing pause gesture");
            // PlayerActivity ignores further gestures inside its 400 ms debounce.
            while (System.currentTimeMillis()-s.gesture<400 && SystemClock.elapsedRealtime()<deadline)
                SystemClock.sleep(20);
        }
        online=true;
        tap(inst,s);
        SystemClock.sleep(75);
        tap(inst,s);
        deadline=SystemClock.elapsedRealtime()+10000;
        boolean seen=false;
        IjkMediaPlayer replacement=null;
        Object nextProxy=null;
        while (SystemClock.elapsedRealtime()<deadline) {
            Sample after=new Sample(inst,page);
            check(!after.error,"error on resume");
            if (core!=null) {
                check(after.player==s.player && after.proxy==s.proxy,"indexed session changed");
            } else if (after.gesture>s.gesture) {
                // Single-file recovery must retire exactly the stalled session
                // and reopen the same isolated tracks before the clock advances.
                check(after.player!=s.player && after.proxy!=s.proxy,"old single-file owner retained");
                if (replacement==null) replacement=after.player;
                if (nextProxy==null) nextProxy=after.proxy;
                check(replacement==after.player && nextProxy==after.proxy,"repeated recovery");
                if (after.playing) {
                    check(replacement!=null && nextProxy!=null && after.ready,"incomplete handoff");
                    Class<?> proxy=s.proxy.getClass();
                    check(proxy==nextProxy.getClass() && ((ServerSocket)field(proxy,"server").get(s.proxy)).isClosed(),
                            "old proxy still accepting");
                    for (String name:new String[]{"video","audio"}) {
                        Field urls=field(proxy,name);
                        check(urls.get(s.proxy).equals(urls.get(nextProxy)),"source changed");
                    }
                }
            }
            if (after.gesture>s.gesture && after.playing) {
                if (!seen) after.report(inst,"double-tap");
                seen=true;
                if (after.clock>=0 && after.clock<s.clock-1500) {
                    after.report(inst,"rewind");
                    throw new AssertionError("double tap restarted from "+s.clock+" to "+after.clock);
                }
                if (after.clock>s.clock+600 && restored.get()>0 && invalid.get()==0) {
                    after.report(inst,"continued");
                    check(!s.finished && !after.finished,"interruption counted as watched");
                    check(Math.abs(s.position-s.clock)<1000 && after.clock<s.clock+2000,"resume skipped content");
                    naturalEndAndReplay(inst,page,after);
                    check(resumedTracks.get()==3 && invalid.get()==0,"missing track or unexpected replay request");
                    return "PASS DASH-MIDPLAY api="+Build.VERSION.SDK_INT+" indexed="+(core!=null)
                            +" replay=true "+(core!=null?"samePlayer=true sameProxy=true":"retired=true sameTracks=true")
                            +" before="+s.clock+" after="+after.clock
                            +" cuts="+cuts.get()+" restored="+restored.get()+(tail?" tail=on prefix=1024 served=3":"");
                }
            }
            SystemClock.sleep(60);
        }
        throw new AssertionError("no continued clock gesture="+seen+" restored="+restored.get()+" invalid="+invalid.get());
    }

    String run(Instrumentation inst,Object core) throws Exception {
        Context ctx=inst.getTargetContext();
        SharedPreferences prefs=ctx.getSharedPreferences("default",Context.MODE_PRIVATE);
        check("com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName())
                && ("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                && prefs.getLong("mid",0)==0 && prefs.getString(SharedPreferencesUtil.cookies,"").isEmpty(),"fixture only");
        Application app=(Application)ctx.getApplicationContext();
        CoreOwner binding=new CoreOwner(core);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> api=(AtomicReference<OkHttpClient>)field(NetWorkUtil.class,"INSTANCE").get(null);
        OkHttpClient old=api.get();
        Map<String,?> previous=prefs.getAll();
        String[] keys={"player_display","player_codec","privacy_mode","player_autolandscape","player_scale","player_loop","player_doubletap_seek"};
        PlayerActivity page=null;
        ServerSocket server=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"));
        String base="http://127.0.0.1:"+server.getLocalPort();
        Thread listener=new Thread(()->accept(server),"synthetic-origin");
        listener.start();
        try {
            api.set(new OkHttpClient.Builder().addInterceptor(chain->new Response.Builder().request(chain.request())
                    .protocol(Protocol.HTTP_1_1).code(200).message("offline")
                    .body(ResponseBody.create(MediaType.parse("application/json"),"{\"code\":-404}")).build()).build());
            SharedPreferences.Editor edit=prefs.edit();
            for (int i=0;i<keys.length;i++) edit.putBoolean(keys[i],i==0 || i==2 || i==4);
            check(edit.commit(),"preferences");
            Intent intent=new Intent(ctx,PlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("title","Synthetic DASH").putExtra("url",base+"/video.mp4")
                    .putExtra("dashAudio",base+"/audio.mp4").putExtra("durationMs",12000L);
            if (core!=null) app.registerActivityLifecycleCallbacks(binding);
            page=(PlayerActivity)inst.startActivitySync(intent);
            check(core==null || binding.owner==page,"wrong core owner");
            return exercise(inst,page,core);
        } finally {
            if (core!=null) app.unregisterActivityLifecycleCallbacks(binding);
            if (page!=null) inst.runOnMainSync(page::finish);
            api.set(old);
            SharedPreferences.Editor restore=prefs.edit();
            for (String key:keys) {
                Object v=previous.get(key);
                if (v instanceof Boolean) restore.putBoolean(key,(Boolean)v);
                else restore.remove(key);
            }
            restore.commit();
            moving.countDown();
            server.close();
            listener.join(1000);
            for (Socket peer:live.keySet()) peer.close();
            workers.shutdownNow();
            check(!listener.isAlive() && workers.awaitTermination(2,TimeUnit.SECONDS),"synthetic origin retained");
        }
    }
}

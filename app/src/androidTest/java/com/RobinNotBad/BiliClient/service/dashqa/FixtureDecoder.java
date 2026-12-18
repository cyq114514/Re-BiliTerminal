package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Instrumentation;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;

import java.io.*;
import java.lang.reflect.*;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.net.ssl.*;

import okhttp3.*;
import tv.danmaku.ijk.media.player.*;
import tv.danmaku.ijk.media.player.misc.ITrackInfo;

/** Invoked only by the Android test APK. No app preference, system trust store or production credentials are changed. */
public final class FixtureDecoder {
    private static final String HOST="10.0.2.2",BASE="https://"+HOST+":18726/";
    private static final long TARGET=6000;
    private static void require(boolean b,String code) {if(!b)throw new AssertionError(code);}
    private static long rss(){
        try(BufferedReader r=new BufferedReader(new FileReader("/proc/self/status"))){
            for(String x;(x=r.readLine())!=null;) if(x.startsWith("VmRSS:"))return Long.parseLong(x.trim().split("\\s+")[1]);
        }catch(Exception ignore){}return -1;
    }
    private static void waitFor(CountDownLatch l,String code)throws Exception {require(l.await(30,TimeUnit.SECONDS),code);}
    private static X509TrustManager trust(String der)throws Exception {
        require(der!=null && der.length()<3600,"invalidFixtureCA");
        X509Certificate c=(X509Certificate)CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(Base64.decode(der,Base64.NO_WRAP)));
        c.checkValidity();require(c.getBasicConstraints()>=0 && c.getSubjectX500Principal().getName().equals("CN=QA-DASH-Ephemeral-CA"),"unexpectedFixtureCA");
        KeyStore k=KeyStore.getInstance(KeyStore.getDefaultType());k.load(null,null);k.setCertificateEntry("fixture",c);
        TrustManagerFactory t=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());t.init(k);
        return (X509TrustManager)t.getTrustManagers()[0];
    }
    // API19 often supports TLS 1.2 without enabling it by default. Only the fixture's isolated
    // SSLContext gets this wrapper. Restrict protocols; keep the default hostname verifier.
    private static final class TestTls12 extends SSLSocketFactory {
        final SSLSocketFactory delegate;
        TestTls12(SSLSocketFactory d){delegate=d;}
        java.net.Socket enable(java.net.Socket s){((SSLSocket)s).setEnabledProtocols(new String[]{"TLSv1.2"});return s;}
        @Override public String[] getDefaultCipherSuites(){return delegate.getDefaultCipherSuites();}
        @Override public String[] getSupportedCipherSuites(){return delegate.getSupportedCipherSuites();}
        @Override public java.net.Socket createSocket()throws IOException{return enable(delegate.createSocket());}
        @Override public java.net.Socket createSocket(java.net.Socket s,String host,int port,boolean close)throws IOException{return enable(delegate.createSocket(s,host,port,close));}
        @Override public java.net.Socket createSocket(String h,int p)throws IOException{return enable(delegate.createSocket(h,p));}
        @Override public java.net.Socket createSocket(String h,int p,java.net.InetAddress l,int lp)throws IOException{return enable(delegate.createSocket(h,p,l,lp));}
        @Override public java.net.Socket createSocket(java.net.InetAddress h,int p)throws IOException{return enable(delegate.createSocket(h,p));}
        @Override public java.net.Socket createSocket(java.net.InetAddress h,int p,java.net.InetAddress l,int lp)throws IOException{return enable(delegate.createSocket(h,p,l,lp));}
    }
    // Compare the actual target-APK seek queue, not a fixture implementation of its policy.
    private static final class NativeDispatch implements Closeable {
        final IjkMediaPlayer player; final List<String> trace;
        final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
        final AtomicInteger inputs=new AtomicInteger(), sent=new AtomicInteger(), timeouts=new AtomicInteger(), errors=new AtomicInteger();
        final AtomicLong last=new AtomicLong(-1);
        final Object queue; final Method request,complete,release;
        NativeDispatch(ClassLoader loader, IjkMediaPlayer p,List<String> events,boolean enabled)throws Exception {
            player=p;trace=events;
            if(!enabled){queue=null;request=complete=release=null;return;}
            String type="com.RobinNotBad.BiliClient.service.dash.IndexedDashSeekQueue";
            Class<?> c=loader.loadClass(type),t=loader.loadClass(type+"$Target"),clock=loader.loadClass(type+"$Timer"),d=loader.loadClass(type+"$Listener");
            Object target=java.lang.reflect.Proxy.newProxyInstance(loader,new Class[]{t},(o,m,a)->{
                if(!m.getName().equals("seek"))throw new UnsupportedOperationException(m.getName());send((Long)a[0]);return null;});
            Object timer=java.lang.reflect.Proxy.newProxyInstance(loader,new Class[]{clock},(o,m,a)->{
                if(m.getName().equals("schedule"))main.postDelayed((Runnable)a[0],(Long)a[1]);
                else if(m.getName().equals("cancel"))main.removeCallbacks((Runnable)a[0]);
                else throw new UnsupportedOperationException(m.getName());return null;});
            Object listen=java.lang.reflect.Proxy.newProxyInstance(loader,new Class[]{d},(o,m,a)->{
                if(!m.getName().equals("onEvent"))throw new UnsupportedOperationException(m.getName());
                String name=(String)a[0];if(name.equals("queue_seek_timeout"))timeouts.incrementAndGet();
                if(name.equals("queue_seek_dispatch_failed"))errors.incrementAndGet();
                if(name.matches("queue_[a-z_]{1,25}"))record(name,(Long)a[1],0);
                return null;});
            queue=c.getConstructor(t,clock,d).newInstance(target,timer,listen);request=c.getMethod("request",long.class);
            complete=c.getMethod("onNativeComplete");release=c.getMethod("close");
        }
        void record(String name,long pos,int n){trace.add("TRACE "+SystemClock.elapsedRealtime()+" "+name+" 0 "+n+" "+pos+" 0 0");}
        private void send(long pos){int n=sent.incrementAndGet();last.set(pos);record("fixture_native_seek",pos,n);player.seekTo(pos);}
        void seek(long pos,boolean manual){
            if(manual)record("fixture_seek_sent",pos,inputs.incrementAndGet());
            if(queue==null)send(pos);else try{request.invoke(queue,pos);}catch(Exception ex){throw new IllegalStateException("seekQueueRequest",ex);}
        }
        boolean onComplete(){
            if(queue==null)return false;
            try{return Boolean.TRUE.equals(complete.invoke(queue));}catch(Exception ex){errors.incrementAndGet();return false;}
        }
        public void close(){if(queue!=null)try{release.invoke(queue);}catch(Exception ex){throw new IllegalStateException("seekQueueRelease",ex);}}
    }
    public static String run(Instrumentation inst, Bundle args)throws Exception {
        if (args.getString("experimentCase")==null) return runSample(inst,args,null,false);
        if ("settings".equals(args.getString("experimentCase"))) {
            ParallelSettingCheck.verify(inst,args.getString("shape"));return "PASS DASH-PARALLEL-SETTINGS";
        }
        OkHttpClient[] shared=new OkHttpClient[1];
        try {
            if ("warm".equals(args.getString("warmth"))) runSample(inst,args,shared,true);
            return runSample(inst,args,shared,false);
        } finally {if(shared[0]!=null)shared[0].connectionPool().evictAll();}
    }
    private static String runSample(Instrumentation inst, Bundle args, OkHttpClient[] shared, boolean warmup)throws Exception {
        int api=Integer.parseInt(args.getString("expectedSdk"));require(api==Build.VERSION.SDK_INT,"apiMismatch");
        String lane=args.getString("coreLane");
        final boolean export="export".equals(args.getString("experimentCase"));
        final ParallelExportCheck exportCheck=export?new ParallelExportCheck(inst):null;
        final boolean exp=args.getString("experimentCase")!=null;
        final boolean active="p12".equals(lane);
        final boolean fromOpen=exp && "resume".equals(args.getString("experimentCase"));
        final boolean fromPrepared=exp && "resumeProd".equals(args.getString("experimentCase"));
        final boolean resume=fromOpen||fromPrepared;
        final boolean burst=exp && "burst".equals(args.getString("experimentCase"));
        final boolean explicitOff="off".equals(lane);
        boolean indexed=active||explicitOff||"indexed".equals(lane)||"indexed302".equals(lane);
        require(indexed||"old".equals(lane),"invalidLane");
        if (!exp && "indexed".equals(lane)) SettingsEntryCheck.run(inst);
        X509TrustManager tm=trust(args.getString("fixtureCa"));SSLContext tls=SSLContext.getInstance("TLSv1.2");
        tls.init(null,new TrustManager[]{tm},null);
        SSLSocketFactory fixtureTLS=new TestTls12(tls.getSocketFactory());
        OkHttpClient.Builder cb=new OkHttpClient.Builder().sslSocketFactory(fixtureTLS,tm)
            .followRedirects(false).followSslRedirects(false).proxy(java.net.Proxy.NO_PROXY);
        OkHttpClient client=(shared!=null && shared[0]!=null)?shared[0]:cb.build();
        if(shared!=null)shared[0]=client;
        String prefix=BASE+(warmup?"warmup/":"")+(("indexed302".equals(lane)||"1".equals(args.getString("redirect")))?"entry/":"cdn/");
        ClassLoader loader=inst.getTargetContext().getClassLoader();
        AtomicBoolean manifest=new AtomicBoolean(),audioOutput=new AtomicBoolean();
        AtomicInteger nativeError=new AtomicInteger(),drop=new AtomicInteger(),planned=new AtomicInteger(),scheduled=new AtomicInteger();
        AtomicInteger platformFallback=new AtomicInteger(),interactive=new AtomicInteger(),latePlans=new AtomicInteger(),seekCallbacks=new AtomicInteger();
        List<String> events=Collections.synchronizedList(new ArrayList<String>());
        long start,cpu0,mem0,preparedAt,seek,clock0,clock1,aBuf,vBuf;
        AtomicLong bufferingSince=new AtomicLong(-1),stallMs=new AtomicLong(),peakRss=new AtomicLong(-1);
        AtomicInteger bufferStarts=new AtomicInteger();AtomicBoolean running=new AtomicBoolean(true);
        Thread sampler=new Thread(()->{while(running.get()){
            long m=rss();if(m>peakRss.get())peakRss.set(m);SystemClock.sleep(200);}},"fixture-rss");sampler.start();
        Closeable proxy=null;NativeDispatch dispatch=null;IjkMediaPlayer p=null; PixelProbe px=new PixelProbe();
        try {
            start=SystemClock.elapsedRealtime();cpu0=android.os.Process.getElapsedCpuTime();mem0=rss();
            if(indexed){
                String pkg="com.RobinNotBad.BiliClient.service.dash.";
                Class<?> core=loader.loadClass(pkg+"IndexedDashCore");
                Class<?> track=loader.loadClass(pkg+"IndexedDashCore$Track"),listener=loader.loadClass(pkg+"IndexedDashCore$Listener"),policy=loader.loadClass(pkg+"IndexedTransport$Policy");
                Constructor<?> ticket=track.getConstructor(List.class,int.class,String.class,String.class,String.class);
                Object video=ticket.newInstance(Collections.singletonList(prefix+"video.mp4"),110000,"avc1.42c00b",args.getString("vi"),args.getString("vx"));
                Object audio=ticket.newInstance(Collections.singletonList(prefix+"audio.mp4"),64000,"mp4a.40.2",args.getString("ai"),args.getString("ax"));
                Object obs=java.lang.reflect.Proxy.newProxyInstance(loader,new Class[]{listener},(obj,m,v)->{
                    if("onEvent".equals(m.getName())){
                        if(exportCheck!=null)exportCheck.event(v);
                        if("manifest_indexed".equals(v[0]))manifest.set(true);
                        String n=String.valueOf(v[0]);
                        if(n.startsWith("prefetch_"))scheduled.incrementAndGet();
                        if("parallel_platform_fallback".equals(n)){require(((Number)v[3]).intValue()==api,"fallbackSdkMismatch");platformFallback.incrementAndGet();}
                        if("prefetch_interactive_fallback".equals(n))interactive.incrementAndGet();
                        if("prefetch_plan".equals(n)){planned.incrementAndGet();if(interactive.get()!=0)latePlans.incrementAndGet();}
                        if(n.matches("[a-z_]{1,32}"))synchronized(events){
                            if(events.size()<(exp?2048:240)) events.add("TRACE "+SystemClock.elapsedRealtime()+" "+n+" "+(Boolean.TRUE.equals(v[1])?1:0)+" "+((Number)v[2]).longValue()+" "+((Number)v[3]).longValue()+" "+((Number)v[4]).longValue()+" "+((Number)v[5]).longValue());
                            else drop.incrementAndGet();
                        }
                    }return null;
                });
                Object permissions=java.lang.reflect.Proxy.newProxyInstance(loader,new Class[]{policy},(obj,m,v)->{
                    if("trusted".equals(m.getName()))return HOST.equals(v[0]);
                    if("headers".equals(m.getName()))return Collections.emptyMap();
                    throw new IllegalStateException("testPolicyMethod");
                });
                if(active || explicitOff){
                    Constructor<?> make=core.getDeclaredConstructor(track,track,long.class,listener,OkHttpClient.class,policy,boolean.class,long.class,int.class);
                    make.setAccessible(true);proxy=(Closeable)make.newInstance(video,audio,12000L,obs,client,permissions,active,fromOpen?TARGET:0L,api);
                }else{
                    Constructor<?> make=core.getDeclaredConstructor(track,track,long.class,listener,OkHttpClient.class,policy);make.setAccessible(true);
                    proxy=(Closeable)make.newInstance(video,audio,12000L,obs,client,permissions);
                }
            }else{
                Class<?> c=loader.loadClass("com.RobinNotBad.BiliClient.service.DashPlaybackProxy");
                proxy=(Closeable)c.getConstructor(String.class,String.class,long.class).newInstance(prefix+"video.mp4",prefix+"audio.mp4",12000L);
                // Test fixture cert only; source is a literal emulator host and never receives account headers.
                Field f=c.getDeclaredField("client");f.setAccessible(true);OkHttpClient base=(OkHttpClient)f.get(proxy);
                f.set(proxy,base.newBuilder().sslSocketFactory(fixtureTLS,tm).proxy(java.net.Proxy.NO_PROXY).build());
            }
            String loop=(String)proxy.getClass().getMethod("url").invoke(proxy);
            require(loop.startsWith("http://127.0.0.1:"),"notLocalManifest");
            p=(IjkMediaPlayer)loader.loadClass("com.RobinNotBad.BiliClient.util.IjkBackend").getMethod("createPlayer").invoke(null);p.setSurface(px.surface);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"mediacodec",0L);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"start-on-prepared",0L);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"enable-accurate-seek",1L);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"accurate-seek-timeout",750L);
            CountDownLatch ready=new CountDownLatch(1),landed=new CountDownLatch(1);
            // Separate the native seek-at-start experiment from the actual PlayerActivity sequence:
            // create the proxy at zero, then onPrepared signal history target, native seek, later start.
            final NativeDispatch route=new NativeDispatch(loader,p,events,active&&api>=21);dispatch=route;
            final AtomicBoolean playing=new AtomicBoolean(false);
            final Closeable preparedCore=proxy;
            final AtomicReference<Throwable> startupError=new AtomicReference<>();
            final AtomicBoolean acceptManualCallback=new AtomicBoolean(!fromPrepared);
            p.setOnPreparedListener(m->{try{
                if(fromPrepared){
                    events.add("TRACE "+SystemClock.elapsedRealtime()+" fixture_history_sent 0 0 "+TARGET+" 0 0");
                    if(active)preparedCore.getClass().getMethod("startupSeekTarget",long.class).invoke(preparedCore,TARGET);
                    route.seek(TARGET,false);
                }
            }catch(Throwable e){startupError.set(e);}finally{ready.countDown();}});
            p.setOnSeekCompleteListener(m->{int n=seekCallbacks.incrementAndGet();events.add("TRACE "+SystemClock.elapsedRealtime()+" fixture_seek_callback 0 "+n+" "+m.getCurrentPosition()+" 0 0");route.onComplete();if(acceptManualCallback.get())landed.countDown();});
            // Production also accepts a real end-of-media event to advance queued input.
            // No synthetic completion and no repeated target submission by the test.
            if(active&&api>=21)p.setOnCompletionListener(m->{if(route.onComplete()&&playing.get())m.start();});
            p.setOnInfoListener((m,w,e)->{
                if(w==IMediaPlayer.MEDIA_INFO_BUFFERING_START && bufferingSince.compareAndSet(-1,SystemClock.elapsedRealtime()))bufferStarts.incrementAndGet();
                if(w==IMediaPlayer.MEDIA_INFO_BUFFERING_END){long b=bufferingSince.getAndSet(-1);if(b>=0)stallMs.addAndGet(SystemClock.elapsedRealtime()-b);}
                if(w==IMediaPlayer.MEDIA_INFO_AUDIO_RENDERING_START || w==IMediaPlayer.MEDIA_INFO_AUDIO_SEEK_RENDERING_START){audioOutput.set(true);}return false;});
            p.setOnErrorListener((m,w,e)->{nativeError.compareAndSet(0,w==0?-1:w);ready.countDown();return true;});
            if(fromOpen)p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"seek-at-start",TARGET);
            if(resume)px.afterSeek=true;
            p.setDataSource(loop);p.prepareAsync();waitFor(ready,"prepareTimeout");preparedAt=SystemClock.elapsedRealtime();
            if(startupError.get()!=null)throw new IllegalStateException("historySeekCallback",startupError.get());
            require(nativeError.get()==0 && p.getVideoDecoder()==IjkMediaPlayer.FFP_PROPV_DECODER_AVCODEC && p.getVideoWidth()==320 && p.getVideoHeight()==180,"decoderMismatch");
            boolean vt=false,at=false;
            for(ITrackInfo t:p.getTrackInfo()){vt|=t.getTrackType()==ITrackInfo.MEDIA_TRACK_TYPE_VIDEO;at|=t.getTrackType()==ITrackInfo.MEDIA_TRACK_TYPE_AUDIO;}
            require(at&&vt,"missingTrack");
            playing.set(true);p.start();
            if(resume)waitFor(px.green,"noResumeTargetPixel");else waitFor(px.red,"noRedStartFrame");
            px.check();long firstPixel=resume?px.greenMs:px.redMs;require(firstPixel>=start,"noStartFrameTime");
            long old=p.getCurrentPosition();require(resume?(old>=TARGET-400 && old<TARGET+1800):(old>=0 && old<1500),"wrongFirstPixelPosition");
            aBuf=p.getAudioCachedDuration();vBuf=p.getVideoCachedDuration();
            acceptManualCallback.set(true);seek=SystemClock.elapsedRealtime();long target=resume?8000L:TARGET;
            if(burst){
                for(long pos : new long[]{9000L,1000L,7500L,1600L}){
                    if(active)proxy.getClass().getMethod("seekTarget",long.class).invoke(proxy,pos);
                    route.seek(pos,true); SystemClock.sleep(22);
                }
                // Stale seek callbacks do not prove the final position.
                seek=SystemClock.elapsedRealtime();
            }
            px.afterSeek=true;if(active)proxy.getClass().getMethod("seekTarget",long.class).invoke(proxy,target);
            route.seek(target,true);waitFor(landed,"seekTimeout");
            waitFor(px.green,"noGreenTargetFrame");px.check();
            long posDeadline=SystemClock.elapsedRealtime()+5000;
            do{clock0=p.getCurrentPosition();if(clock0>=target-400 && clock0<target+1600)break;SystemClock.sleep(30);}while(SystemClock.elapsedRealtime()<posDeadline);
            require(clock0>=target-400 && clock0<target+1600,"wrongTarget");
            // In a resume/burst run old green frames can already exist. Do not fabricate a target-pixel latency.
            long targetedPixel=resume||burst?-1:px.greenMs;
            require(resume||burst||targetedPixel>=seek,"wrongTargetPixel");
            final long deadline=SystemClock.elapsedRealtime()+5000;do{SystemClock.sleep(80);clock1=p.getCurrentPosition();}while((clock1<clock0+300 || !audioOutput.get()) && SystemClock.elapsedRealtime()<deadline);
            require(nativeError.get()==0 && clock1>=clock0+300 && audioOutput.get(),"noAudioOrClockAdvance");
            require(route.inputs.get()==(burst?5:1)&&route.last.get()==target,"finalUserIntentNotSubmitted");
            require(route.timeouts.get()==0&&route.errors.get()==0,"seekQueueRecoveryUnexpected");
            int expected=route.inputs.get()+(fromPrepared?1:0);
            require(route.sent.get()>=1&&route.sent.get()<=expected,"badNativeSeekCount");
            if(route.queue==null)require(route.sent.get()==expected,"baselineSeekUnexpectedlyCoalesced");
            // A seek callback can project the requested clock while the decoded clock actually
            // jumps to the preceding 9s intent. Require the advancing clock to STAY at the target.
            long burstVerified=-1;
            if(burst){require(clock1<target+2000,"burstAdvancedOutsideFinalTarget");
                burstVerified=SystemClock.elapsedRealtime()-seek;}
            if(exportCheck!=null)exportCheck.finish(firstPixel-start, targetedPixel<0?-1L:targetedPixel-seek);
            if(indexed)require(manifest.get(),"indexedPathUnexpectedFallback");
            if(exp && indexed){if(active&&api>=21){require(platformFallback.get()==0,"unexpectedPlatformFallback");require(planned.get()>=2,"noParallelTrackPlan");require(interactive.get()==1&&latePlans.get()==0,"interactiveFallbackNotExact");}
                else {require(scheduled.get()==0,"baselineGeneratedSpeculation");require(platformFallback.get()==(active?1:0),"fallbackPathNotExact");}}
            long mem1=rss();
            StringBuilder trace=new StringBuilder();synchronized(events){for(String e:events)trace.append('\n').append(e);}
            return "PASS DASH-PIXELS lane="+lane+" api="+api+" observation=surface-pixel decoder=software fixture=320x180"+
                " prepareMs="+(preparedAt-start)+" startPixelMs="+(firstPixel-start)+" seekPixelMs="+(targetedPixel<0?-1:targetedPixel-seek)+
                " clockAdvanceMs="+(clock1-clock0)+" videoBufferMs="+vBuf+" audioBufferMs="+aBuf+
                " rssBeforeKiB="+mem0+" rssAfterKiB="+mem1+" procCpuMs="+(android.os.Process.getElapsedCpuTime()-cpu0)+
                " observedPeakRssKiB="+peakRss.get()+" bufferStarts="+bufferStarts.get()+" completedBufferMs="+stallMs.get()+
                " burstVerifiedMs="+burstVerified+" manualSeekInputs="+route.inputs.get()+" nativeSeekSubmissions="+route.sent.get()+" finalNativeTargetMs="+route.last.get()+" queueTimeouts="+route.timeouts.get()+" platformFallback="+platformFallback.get()+" prefetchEvents="+scheduled.get()+" settingsRoundTrip="+(!exp && "indexed".equals(lane)?"passed":"not-run")+" indexed="+manifest.get()+" energy=not-measured"+" startMonoMs="+start+" atRenderMonoMs="+firstPixel+" seekMonoMs="+seek+" atTargetMonoMs="+px.greenMs+" droppedTrace="+drop.get()+trace;
        } catch(Throwable error) {
            if(exp){
                // Only fixed event names, track lane, times, flags, byte counts and native error codes.
                StringBuilder safe=new StringBuilder("\nDASH_QA_FAILURE_NATIVE error=").append(nativeError.get()).append(" audioOutput=").append(audioOutput.get()).append(" remainingGreen=").append(px.green.getCount());
                if(p!=null)try{safe.append(" position=").append(p.getCurrentPosition()).append(" aBuffer=").append(p.getAudioCachedDuration()).append(" vBuffer=").append(p.getVideoCachedDuration());}catch(RuntimeException ignored){}
                synchronized(events){for(int i=Math.max(0,events.size()-160);i<events.size();i++)safe.append('\n').append(events.get(i));}
                Bundle status=new Bundle();status.putString(Instrumentation.REPORT_KEY_STREAMRESULT,safe.append('\n').toString());inst.sendStatus(0,status);
            }
            if(error instanceof Exception)throw (Exception)error;if(error instanceof Error)throw (Error)error;throw new AssertionError("unexpectedFixtureFailure");
        }finally{
            running.set(false);try{sampler.join(350);}catch(InterruptedException ex){Thread.currentThread().interrupt();}
            if(dispatch!=null)dispatch.close();
            if(p!=null)try{p.release();}catch(RuntimeException ignored){}
            if(proxy!=null)try{proxy.close();}catch(IOException ignored){}px.close();if(shared==null)client.connectionPool().evictAll();
        }
    }
    private FixtureDecoder(){}
}

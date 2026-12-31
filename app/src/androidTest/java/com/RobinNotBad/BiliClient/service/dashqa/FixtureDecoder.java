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
    /** Bind the actual target-APK queue to the native callback, as PlayerActivity does. */
    private static final class NativeSeek implements Closeable {
        final Object queue;
        final Method request, complete, close;
        final AtomicInteger sends = new AtomicInteger(), failures = new AtomicInteger();
        final AtomicLong last = new AtomicLong(-1);

        NativeSeek(ClassLoader loader, IjkMediaPlayer player) throws Exception {
            String name = "com.RobinNotBad.BiliClient.service.dash.IndexedDashSeekQueue";
            Class<?> q = loader.loadClass(name);
            Class<?> t = loader.loadClass(name + "$Target");
            Class<?> c = loader.loadClass(name + "$Timer");
            Class<?> d = loader.loadClass(name + "$Listener");
            android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
            Object target = Proxy.newProxyInstance(loader, new Class<?>[]{t}, (o, m, a) -> {
                long position = (Long) a[0];
                last.set(position);
                sends.incrementAndGet();
                player.seekTo(position);
                return null;
            });
            Object timer = Proxy.newProxyInstance(loader, new Class<?>[]{c}, (o, m, a) -> {
                if ("schedule".equals(m.getName())) handler.postDelayed((Runnable) a[0], (Long) a[1]);
                else handler.removeCallbacks((Runnable) a[0]);
                return null;
            });
            Object diagnostics = Proxy.newProxyInstance(loader, new Class<?>[]{d}, (o, m, a) -> {
                if ("queue_seek_timeout".equals(a[0]) || "queue_seek_dispatch_failed".equals(a[0]))
                    failures.incrementAndGet();
                return null;
            });
            queue = q.getConstructor(t, c, d).newInstance(target, timer, diagnostics);
            request = q.getMethod("request", long.class);
            complete = q.getMethod("onNativeComplete");
            close = q.getMethod("close");
        }

        void request(long position) { call(request, position); }
        void onComplete(CountDownLatch landed) {
            // A callback for the previous target can dispatch the final one, but cannot
            // acknowledge it. Snapshot the submitted target before completion advances it.
            boolean finalTarget = last.get() == TARGET;
            call(complete);
            if (finalTarget) landed.countDown();
        }
        private void call(Method m, Object... args) {
            try { m.invoke(queue, args); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException("nativeSeekFixture", e); }
        }
        @Override public void close() { call(close); }
    }

    private static void requireLoopbackClosed(String url) throws Exception {
        int port = new java.net.URI(url).getPort();
        long end = SystemClock.elapsedRealtime() + 2000;
        do {
            try (java.net.Socket socket = new java.net.Socket()) {
                socket.connect(new java.net.InetSocketAddress("127.0.0.1", port), 100);
            } catch (java.net.ConnectException closed) {
                return;
            }
            SystemClock.sleep(30);
        } while (SystemClock.elapsedRealtime() < end);
        throw new AssertionError("indexedListenerStillAcceptingAfterClose");
    }

    public static String run(Instrumentation inst, Bundle args)throws Exception {
        int api=Integer.parseInt(args.getString("expectedSdk"));require(api==Build.VERSION.SDK_INT,"apiMismatch");
        String lane=args.getString("coreLane");
        boolean tailOn="midplay-tail-on".equals(lane);
        boolean tail=tailOn || "midplay-tail-off".equals(lane);
        require(!tail || api>=21,"tailRequiresP2Support");
        boolean shortRefOn="short-ref-on".equals(lane);
        boolean shortRef=shortRefOn || "short-ref-off".equals(lane);
        require(!shortRefOn || api>=21,"shortReferenceP2RequiresSupport");
        boolean p2Requested = tailOn || "p2".equals(lane) || "p2rapid".equals(lane) || shortRefOn;
        boolean p2Active = p2Requested && api >= 21;
        boolean supply="supply".equals(lane);
        boolean interrupted=tail || "midplay-indexed".equals(lane);
        SupplyObservation observation=supply?new SupplyObservation():null;
        boolean rapid = "p2rapid".equals(lane);
        require(!rapid || p2Active, "rapidNeedsSupportedP2");
        boolean fresh="default".equals(lane);
        boolean settingsRoundTrip=fresh||"indexed".equals(lane);
        String launcherAck=args.getString("kitkatLauncherAcknowledgement");
        require(launcherAck==null||(api==19&&fresh&&KitkatLauncherCrash.ARG.equals(launcherAck)),"invalidLauncherAcknowledgementScope");
        boolean optedInIndexed=settingsRoundTrip && SettingsEntryCheck.run(inst,launcherAck!=null);
        boolean indexed=fresh ? optedInIndexed : interrupted||supply||shortRef||p2Requested||"indexed".equals(lane)||"indexed302".equals(lane);
        require(indexed||"midplay".equals(lane)||"old".equals(lane),"invalidLane");
        X509TrustManager tm=trust(args.getString("fixtureCa"));SSLContext tls=SSLContext.getInstance("TLSv1.2");
        tls.init(null,new TrustManager[]{tm},null);
        SSLSocketFactory fixtureTLS=new TestTls12(tls.getSocketFactory());
        OkHttpClient client=new OkHttpClient.Builder().sslSocketFactory(fixtureTLS,tm)
            .followRedirects(false).followSslRedirects(false).proxy(java.net.Proxy.NO_PROXY).build();
        if(supply)client=client.newBuilder().addInterceptor(observation::intercept).build();
        String prefix=BASE+(shortRef?lane+"/":tail?"tail/":supply?"supply/":"indexed302".equals(lane)?"entry/":"cdn/");
        if ("midplay".equals(lane)) {
            try { return new MidplayResumeCheck(client,prefix,true).run(inst,null); }
            finally { client.connectionPool().evictAll(); }
        }
        OkHttpClient manifestClient=client;
        MidplayResumeCheck cut=interrupted?new MidplayResumeCheck(client,prefix,false):null;
        if (tail) cut.tailScenario(tailOn);
        if (cut!=null) client=client.newBuilder().addInterceptor(cut::intercept).build();
        ClassLoader loader=inst.getTargetContext().getClassLoader();
        AtomicBoolean manifest=new AtomicBoolean(),audioOutput=new AtomicBoolean();
        AtomicInteger nativeError=new AtomicInteger(),drop=new AtomicInteger();
        AtomicInteger p2Fallbacks = new AtomicInteger(), p2Retires = new AtomicInteger();
        AtomicInteger legacyStartupHits = new AtomicInteger();
        AtomicIntegerArray p2Origins = new AtomicIntegerArray(2);
        AtomicIntegerArray p2Served = new AtomicIntegerArray(2);
        CountDownLatch firstVideoPrefetch = new CountDownLatch(1), firstAudioPrefetch = new CountDownLatch(1);
        List<String> events=Collections.synchronizedList(new ArrayList<String>());
        long start,cpu0,mem0,preparedAt,seek,clock0,clock1,aBuf,vBuf;
        Closeable proxy=null;IjkMediaPlayer p=null; NativeSeek route=null; PixelProbe px=interrupted?null:new PixelProbe();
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
                        if("manifest_indexed".equals(v[0]))
                            manifest.set(!shortRef || (((Number)v[3]).intValue()==84 && ((Number)v[4]).intValue()==81));
                        String n=String.valueOf(v[0]);
                        int trackId=Boolean.TRUE.equals(v[1])?0:1;
                        if (tail) cut.observe(n,trackId,((Number)v[3]).longValue(),((Number)v[4]).longValue());
                        if ("parallel_platform_fallback".equals(n)) {
                            require(((Number)v[3]).intValue()==api, "fallbackSdkMismatch");
                            p2Fallbacks.incrementAndGet();
                        }
                        if ("startup_hit".equals(n)) legacyStartupHits.incrementAndGet();
                        if ("prefetch_interactive_fallback".equals(n)) p2Retires.incrementAndGet();
                        if ("prefetch_origin".equals(n)) {
                            p2Origins.incrementAndGet(trackId);
                            (trackId==0?firstVideoPrefetch:firstAudioPrefetch).countDown();
                        }
                        if ("prefetch_served".equals(n) && ((Number)v[4]).longValue()>0)
                            p2Served.incrementAndGet(trackId);
                        if(n.matches("[a-z_]{1,32}"))synchronized(events){
                            if(events.size()<240) events.add("TRACE "+SystemClock.elapsedRealtime()+" "+n+" "+(Boolean.TRUE.equals(v[1])?1:0)+" "+((Number)v[2]).longValue()+" "+((Number)v[3]).longValue()+" "+((Number)v[4]).longValue()+" "+((Number)v[5]).longValue());
                            else drop.incrementAndGet();
                        }
                    }return null;
                });
                Object permissions=java.lang.reflect.Proxy.newProxyInstance(loader,new Class[]{policy},(obj,m,v)->{
                    if("trusted".equals(m.getName()))return HOST.equals(v[0]);
                    if("headers".equals(m.getName()))return Collections.emptyMap();
                    throw new IllegalStateException("testPolicyMethod");
                });
                Constructor<?> make=core.getDeclaredConstructor(track,track,long.class,listener,
                    OkHttpClient.class,policy,boolean.class,long.class,int.class);
                make.setAccessible(true);
                proxy=(Closeable)make.newInstance(video,audio,shortRef?404000L:supply?48000L:12000L,obs,client,permissions,p2Requested,shortRef?ShortReferenceCompletionCheck.START:tail?7500L:0L,api);
                require(Boolean.valueOf(p2Active).equals(core.getMethod("optedIntoParallelExperiment").invoke(proxy)),
                    "wrongParallelActivation");
            }else{
                Class<?> c=loader.loadClass("com.RobinNotBad.BiliClient.service.DashPlaybackProxy");
                proxy=(Closeable)c.getConstructor(String.class,String.class,long.class).newInstance(prefix+"video.mp4",prefix+"audio.mp4",12000L);
                // Test fixture cert only; source is a literal emulator host and never receives account headers.
                Field f=c.getDeclaredField("client");f.setAccessible(true);OkHttpClient base=(OkHttpClient)f.get(proxy);
                f.set(proxy,base.newBuilder().sslSocketFactory(fixtureTLS,tm).proxy(java.net.Proxy.NO_PROXY).build());
            }
            String loop=(String)proxy.getClass().getMethod("url").invoke(proxy);
            require(loop.startsWith("http://127.0.0.1:"),"notLocalManifest");
            if (cut!=null) {
                if (tail) {
                    // Use the same initial planning hint on both cores. Do not inject a
                    // seek or a playback callback; the page plays from the beginning.
                    try (Response mpd=manifestClient.newCall(new Request.Builder().url(loop).build()).execute()) {
                        require(mpd.code()==200 && mpd.body().string().contains("SegmentList"),"warmTail");
                    }
                    if (tailOn) cut.awaitPrefixes();
                }
                String result=cut.run(inst,proxy);
                require(manifest.get(),"missing indexed manifest");
                return result;
            }
            p=(IjkMediaPlayer)loader.loadClass("com.RobinNotBad.BiliClient.util.IjkBackend").getMethod("createPlayer").invoke(null);p.setSurface(px.surface);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"mediacodec",0L);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"start-on-prepared",0L);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"enable-accurate-seek",1L);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"accurate-seek-timeout",750L);
            if(supply){
                // Match PlayerActivity. With FFmpeg's default analysis the nested
                // demuxer exhausts a half-second fragment during stream probing.
                p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT,"analyzeduration",100L);
                p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"packet-buffering",1L);
                p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"max-buffer-size",1024L*1024);
            }
            if(shortRef){
                // Same analysis and VOD packet budget as the production PlayerActivity.
                p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT,"analyzeduration",100L);
                p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"packet-buffering",1L);
                p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"max-buffer-size",15L*1024*1024);
            }
            CountDownLatch ready=new CountDownLatch(1),landed=new CountDownLatch(1);
            if(p2Active && !shortRef) route = new NativeSeek(loader,p);
            final NativeSeek seekRoute = route;
            p.setOnPreparedListener(m->ready.countDown());
            p.setOnSeekCompleteListener(m->{
                if(seekRoute==null) landed.countDown();
                else seekRoute.onComplete(landed);
            });
            p.setOnInfoListener((m,w,e)->{if(supply)observation.info(w);if(w==IMediaPlayer.MEDIA_INFO_AUDIO_RENDERING_START || w==IMediaPlayer.MEDIA_INFO_AUDIO_SEEK_RENDERING_START){audioOutput.set(true);}return false;});
            p.setOnErrorListener((m,w,e)->{nativeError.compareAndSet(0,w==0?-1:w);ready.countDown();return true;});
            if (p2Active) {
                // Correctness fixture, not a speed benchmark: allow both prefetches to accept
                // their first validated Range response before handing the same MPD to IJK.
                try (Response mpd = client.newCall(new Request.Builder().url(loop).build()).execute()) {
                    require(mpd.code()==200 && mpd.body().string().contains("SegmentList"), "invalidWarmManifest");
                }
                waitFor(firstVideoPrefetch,"videoPrefetchNotOpened");
                waitFor(firstAudioPrefetch,"audioPrefetchNotOpened");
            }
            p.setDataSource(loop);p.prepareAsync();waitFor(ready,"prepareTimeout");preparedAt=SystemClock.elapsedRealtime();
            require(nativeError.get()==0 && p.getVideoDecoder()==IjkMediaPlayer.FFP_PROPV_DECODER_AVCODEC && p.getVideoWidth()==320 && p.getVideoHeight()==180,"decoderMismatch");
            boolean vt=false,at=false;
            for(ITrackInfo t:p.getTrackInfo()){vt|=t.getTrackType()==ITrackInfo.MEDIA_TRACK_TYPE_VIDEO;at|=t.getTrackType()==ITrackInfo.MEDIA_TRACK_TYPE_AUDIO;}
            require(at&&vt,"missingTrack");
            if(shortRef){
                String result=ShortReferenceCompletionCheck.run(inst,lane,api,proxy,p,px,manifest,
                        audioOutput,nativeError,p2Origins,p2Served,p2Fallbacks,p2Retires,p2Active);
                p.release();p=null;
                proxy.close();proxy.close();requireLoopbackClosed(loop);proxy=null;
                return result;
            }
            p.start();waitFor(px.red,"noRedStartFrame");px.check();require(px.redMs>=start,"noStartFrameTime");
            long old=p.getCurrentPosition();require(old>=0 && old<1500,"seekTooLate");
            aBuf=p.getAudioCachedDuration();vBuf=p.getVideoCachedDuration();
            seek=SystemClock.elapsedRealtime();px.afterSeek=true;
            if (route == null) p.seekTo(TARGET);
            else {
                proxy.getClass().getMethod("seekTarget",long.class).invoke(proxy,TARGET);
                // Deliver the burst on one main-loop turn. All intermediate targets are before
                // the green marker, and no native completion can interleave these UI inputs.
                inst.runOnMainSync(() -> {
                    if (rapid) {
                        seekRoute.request(2200);
                        seekRoute.request(600);
                        seekRoute.request(3200);
                    }
                    seekRoute.request(TARGET);
                });
            }
            waitFor(landed,"seekTimeout");
            waitFor(px.green,"noGreenTargetFrame");px.check();
            require(px.greenMs>=seek,"targetFrameBeforeSeek");
            // The green marker independently verifies the decoded target frame. IJK's public
            // clock can still report the previous seek position on the first Surface callback.
            long clockDeadline=SystemClock.elapsedRealtime()+1000;
            clock0=p.getCurrentPosition();
            while(clock0<TARGET-400 && SystemClock.elapsedRealtime()<clockDeadline){
                SystemClock.sleep(25);clock0=p.getCurrentPosition();
            }
            require(clock0>=TARGET-400 && clock0<TARGET+1600,"wrongTargetClock:"+clock0);
            final long deadline=SystemClock.elapsedRealtime()+5000;do{SystemClock.sleep(80);clock1=p.getCurrentPosition();}while((clock1<clock0+300 || !audioOutput.get()) && SystemClock.elapsedRealtime()<deadline);
            require(nativeError.get()==0 && clock1>=clock0+300 && audioOutput.get(),"noAudioOrClockAdvance");
            if(indexed)require(manifest.get(),"indexedPathUnexpectedFallback");
            if (p2Active) {
                require(p2Origins.get(0)>0 && p2Origins.get(1)>0
                    && p2Served.get(0)>0 && p2Served.get(1)>0, "bothRealTracksMustConsumePrefetch");
                require(p2Fallbacks.get()==0 && legacyStartupHits.get()==0 && p2Retires.get()==1,
                    "parallelMustReplaceNotDuplicatePrewarm");
                require(route.last.get()==TARGET && route.sends.get()==(rapid?2:1) && route.failures.get()==0,
                    "nativeSeekQueueDidNotSettleLatestTarget");
            } else {
                require(p2Fallbacks.get()==(p2Requested?1:0) && p2Origins.get(0)==0 && p2Origins.get(1)==0
                    && p2Served.get(0)==0 && p2Served.get(1)==0, "disabledPathStartedParallelPrefetch");
            }
            String supplyEvidence=supply?observation.run(p,px,nativeError):"";
            long mem1=rss();
            if (route != null) inst.runOnMainSync(route::close);
            p.release();
            p=null;
            if ("old".equals(lane)) LegacyProxyExitCheck.run(inst, client, prefix);
            if (p2Requested||supply) {
                proxy.close();proxy.close();
                requireLoopbackClosed(loop);
                proxy=null;
            }
            StringBuilder trace=new StringBuilder();synchronized(events){for(String e:events)trace.append('\n').append(e);}
            return "PASS DASH-PIXELS lane="+lane+" api="+api+" observation=surface-pixel decoder=software fixture=320x180"+
                " prepareMs="+(preparedAt-start)+" startPixelMs="+(px.redMs-start)+" seekPixelMs="+(px.greenMs-seek)+
                " clockAdvanceMs="+(clock1-clock0)+" videoBufferMs="+vBuf+" audioBufferMs="+aBuf+
                " rssBeforeKiB="+mem0+" rssAfterKiB="+mem1+" procCpuMs="+(android.os.Process.getElapsedCpuTime()-cpu0)+
                " p2Requested="+p2Requested+" p2Active="+p2Active+" p2Fallbacks="+p2Fallbacks.get()+
                " p2VideoHits="+p2Served.get(0)+" p2AudioHits="+p2Served.get(1)+
                " p2NativeSeeks="+(route==null?0:route.sends.get())+" p2WarmFixture="+p2Active+
                " legacyOwnerExit="+("old".equals(lane)?"finish,replace,nativeError":"not-run")+
                " loopbackClosed="+((p2Requested||supply)?"verified":"not-checked")+
                " defaultsFromPreferences="+fresh+" settingsRoundTrip="+(settingsRoundTrip?"passed":"not-run")+" indexed="+manifest.get()+" energy=not-measured"+" startMonoMs="+start+" atRenderMonoMs="+px.redMs+" seekMonoMs="+seek+" atTargetMonoMs="+px.greenMs+" droppedTrace="+drop.get()+supplyEvidence+trace;
        }finally{
            if (route != null) inst.runOnMainSync(route::close);
            if(p!=null)try{p.release();}catch(RuntimeException ignored){}
            if(proxy!=null)try{proxy.close();}catch(IOException ignored){}if (px!=null) px.close();client.connectionPool().evictAll();
        }
    }
    private FixtureDecoder(){}
}

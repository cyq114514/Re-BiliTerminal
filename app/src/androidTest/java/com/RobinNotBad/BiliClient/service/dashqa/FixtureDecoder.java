package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Instrumentation;
import com.RobinNotBad.BiliClient.service.dash.IndexedDashSeekQueue;
import com.RobinNotBad.BiliClient.service.dash.IndexedDashCore;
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
    public static String run(Instrumentation inst, Bundle args)throws Exception {
        int api=Integer.parseInt(args.getString("expectedSdk"));require(api==Build.VERSION.SDK_INT,"apiMismatch");
        String lane=args.getString("coreLane");
        boolean fresh="default".equals(lane);
        boolean settingsRoundTrip=fresh||"indexed".equals(lane);
        boolean optedInIndexed=settingsRoundTrip && SettingsEntryCheck.run(inst);
        boolean requested=lane.startsWith("p2");
        boolean active=requested && api>=21;
        boolean drag="p2drag".equals(lane);
        boolean indexed=requested || fresh ? optedInIndexed : "indexed".equals(lane)||"indexed302".equals(lane);
        require(indexed||"old".equals(lane),"invalidLane");
        X509TrustManager tm=trust(args.getString("fixtureCa"));SSLContext tls=SSLContext.getInstance("TLSv1.2");
        tls.init(null,new TrustManager[]{tm},null);
        SSLSocketFactory fixtureTLS=new TestTls12(tls.getSocketFactory());
        OkHttpClient client=new OkHttpClient.Builder().sslSocketFactory(fixtureTLS,tm)
            .followRedirects(false).followSslRedirects(false).proxy(java.net.Proxy.NO_PROXY).build();
        String prefix=BASE+("indexed302".equals(lane)?"entry/":"cdn/");
        ClassLoader loader=inst.getTargetContext().getClassLoader();
        AtomicBoolean manifest=new AtomicBoolean(),audioOutput=new AtomicBoolean();
        AtomicInteger nativeError=new AtomicInteger(),drop=new AtomicInteger();
        List<String> events=Collections.synchronizedList(new ArrayList<String>());
        long start,cpu0,mem0,preparedAt,seek,clock0,clock1,aBuf,vBuf;
        IndexedDashSeekQueue queue=null; Closeable proxy=null;IjkMediaPlayer p=null; PixelProbe px=new PixelProbe();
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
                        if("manifest_indexed".equals(v[0]))manifest.set(true);
                        String n=String.valueOf(v[0]);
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
                Constructor<?> make=core.getDeclaredConstructor(track,track,long.class,listener,OkHttpClient.class,policy,boolean.class,long.class,int.class);make.setAccessible(true);
                proxy=(Closeable)make.newInstance(video,audio,12000L,obs,client,permissions,requested,0L,api);
                require(((IndexedDashCore)proxy).optedIntoParallelExperiment()==active,"wrongP2Gate");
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
            p.setOnPreparedListener(m->ready.countDown());p.setOnSeekCompleteListener(m->landed.countDown());
            p.setOnInfoListener((m,w,e)->{if(w==IMediaPlayer.MEDIA_INFO_AUDIO_RENDERING_START || w==IMediaPlayer.MEDIA_INFO_AUDIO_SEEK_RENDERING_START){audioOutput.set(true);}return false;});
            p.setOnErrorListener((m,w,e)->{nativeError.compareAndSet(0,w==0?-1:w);ready.countDown();return true;});
            p.setDataSource(loop);p.prepareAsync();waitFor(ready,"prepareTimeout");preparedAt=SystemClock.elapsedRealtime();
            require(nativeError.get()==0 && p.getVideoDecoder()==IjkMediaPlayer.FFP_PROPV_DECODER_AVCODEC && p.getVideoWidth()==320 && p.getVideoHeight()==180,"decoderMismatch");
            boolean vt=false,at=false;
            for(ITrackInfo t:p.getTrackInfo()){vt|=t.getTrackType()==ITrackInfo.MEDIA_TRACK_TYPE_VIDEO;at|=t.getTrackType()==ITrackInfo.MEDIA_TRACK_TYPE_AUDIO;}
            require(at&&vt,"missingTrack");
            p.start();waitFor(px.red,"noRedStartFrame");px.check();require(px.redMs>=start,"noStartFrameTime");
            long old=p.getCurrentPosition();require(old>=0 && old<1500,"seekTooLate");
            aBuf=p.getAudioCachedDuration();vBuf=p.getVideoCachedDuration();
            seek=SystemClock.elapsedRealtime();px.afterSeek=true;
            if(active){
                IndexedDashCore core=(IndexedDashCore)proxy;
                IjkMediaPlayer player=p;
                android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
                List<Long> sent=Collections.synchronizedList(new ArrayList<>());
                IndexedDashSeekQueue q=new IndexedDashSeekQueue(pos->{sent.add(pos);player.seekTo(pos);},
                    new IndexedDashSeekQueue.Timer(){
                        public void schedule(Runnable r,long ms){handler.postDelayed(r,ms);}
                        public void cancel(Runnable r){handler.removeCallbacks(r);}
                    },null);
                queue=q;
                p.setOnSeekCompleteListener(m->{if(!q.onNativeComplete())landed.countDown();});
                synchronized(q){
                    if(drag)for(long ms:new long[]{1500,2500,3100,1300,2200}){core.seekTarget(ms);q.request(ms);}
                    core.seekTarget(TARGET);q.request(TARGET);
                }
                waitFor(landed,"queueTimeout");
                require(sent.equals(drag?Arrays.asList(1500L,TARGET):Collections.singletonList(TARGET)),"wrongSeekOrder");
            }else{p.seekTo(TARGET);waitFor(landed,"seekTimeout");}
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
            long mem1=rss();
            StringBuilder trace=new StringBuilder();synchronized(events){for(String e:events)trace.append('\n').append(e);}
            if(indexed){
                String t=trace.toString();
                require(t.contains(" prefetch_plan ")==active,"unexpectedPlanning");
                if(active)require(!t.contains(" startup_hit ") && t.contains(" prefetch_hit ")
                        && t.contains(" prefetch_interactive_fallback "),"missingP2OrDoubleWarm");
                if(requested&&!active)require(t.contains(" parallel_platform_fallback "),"noKitkatFallback");
            }
            return "PASS DASH-PIXELS lane="+lane+" api="+api+" p2="+active+" drag="+drag+" observation=surface-pixel decoder=software fixture=320x180"+
                " prepareMs="+(preparedAt-start)+" startPixelMs="+(px.redMs-start)+" seekPixelMs="+(px.greenMs-seek)+
                " clockAdvanceMs="+(clock1-clock0)+" videoBufferMs="+vBuf+" audioBufferMs="+aBuf+
                " rssBeforeKiB="+mem0+" rssAfterKiB="+mem1+" procCpuMs="+(android.os.Process.getElapsedCpuTime()-cpu0)+
                " defaultsFromPreferences="+fresh+" settingsRoundTrip="+(settingsRoundTrip?"passed":"not-run")+" indexed="+manifest.get()+" energy=not-measured"+" startMonoMs="+start+" atRenderMonoMs="+px.redMs+" seekMonoMs="+seek+" atTargetMonoMs="+px.greenMs+" droppedTrace="+drop.get()+trace;
        }finally{
            if(queue!=null)queue.close();
            if(p!=null)try{p.release();}catch(RuntimeException ignored){}
            if(proxy!=null)try{proxy.close();}catch(IOException ignored){}px.close();client.connectionPool().evictAll();
        }
    }
    private FixtureDecoder(){}
}

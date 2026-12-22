package com.RobinNotBad.BiliClient.activity.player;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;

/** Disposable emulator only. Real target Activity, FFmpeg open error, release, re-open and render. */
public final class UgcMirrorDeviceAcceptance {
    private static void must(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    private static Field field(Class<?> c, String name) throws Exception {
        Field f=c.getDeclaredField(name);f.setAccessible(true);return f;
    }
    public static String run(Instrumentation inst, Bundle args) throws Exception {
        int api=Build.VERSION.SDK_INT;
        must((api==19 || api==21) && api==Integer.parseInt(args.getString("expectedSdk")), "wrong ABI lane");
        Context ctx=inst.getTargetContext();
        File fixture=new File(ctx.getFilesDir(),"ugc-preview.mp4");
        must(fixture.length()>0 && fixture.length()<1024*1024
                && fixture.length()==Long.parseLong(args.getString("fixtureBytes")), "missing or truncated fixture");
        final String mode=args.getString("ugcMirrorFixture");
        final boolean proxy="proxy".equals(mode) || "proxy-fails".equals(mode);
        final boolean proxyFails="proxy-fails".equals(mode);
        final Buffer mp4=new Buffer();
        try (FileInputStream in=new FileInputStream(fixture)) { mp4.readFrom(in); }
        MockWebServer server=new MockWebServer();
        CountDownLatch get=new CountDownLatch(1), unblock=new CountDownLatch(1);
        AtomicInteger good=new AtomicInteger(), leaks=new AtomicInteger(), proxyGets=new AtomicInteger();
        server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                if ("/bad.mp4".equals(request.getPath())) {
                    if (!proxy || get.getCount() > 0) {
                        get.countDown(); unblock.await(12,TimeUnit.SECONDS);
                        return new MockResponse().setResponseCode(proxy ? 403 : 503);
                    }
                    if (request.getHeader("Cookie")!=null || request.getHeader("Authorization")!=null)
                        leaks.incrementAndGet();
                    proxyGets.incrementAndGet();
                    if (proxyFails || !NetWorkUtil.USER_AGENT_WEB.equals(request.getHeader("User-Agent"))
                            || !"https://www.bilibili.com/".equals(request.getHeader("Referer")))
                        return new MockResponse().setResponseCode(403);
                    return new MockResponse().setHeader("Content-Type","video/mp4").setBody(mp4.clone());
                }
                if ("/good.mp4".equals(request.getPath())) {
                    if (request.getHeader("Cookie")!=null || request.getHeader("Authorization")!=null) leaks.incrementAndGet();
                    good.incrementAndGet();
                    return new MockResponse().setHeader("Content-Type","video/mp4").setBody(mp4.clone());
                }
                return new MockResponse().setResponseCode(404);
            }
        });
        server.start(InetAddress.getByName("127.0.0.1"),0);
        // Block auxiliary app API traffic. The target emulator has no account or outside dependencies.
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> client=(AtomicReference<OkHttpClient>) field(NetWorkUtil.class,"INSTANCE").get(null);
        OkHttpClient old=client.getAndSet(new OkHttpClient.Builder().addInterceptor(chain->
                new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("offline")
                        .body(ResponseBody.create(MediaType.parse("application/json"),"{\"code\":-404}")).build()).build());
        SharedPreferences prefs=ctx.getSharedPreferences("default",Context.MODE_PRIVATE);
        String[] keys={"player_display","player_codec","privacy_mode","player_autolandscape"};
        Map<String,?> previous=prefs.getAll();
        PlayerActivity page=null;
        try {
            must(prefs.edit().putBoolean(keys[0],true).putBoolean(keys[1],false).putBoolean(keys[2],true)
                    .putBoolean(keys[3],false).commit(),"fixture preferences");
            String bad=server.url("/bad.mp4").toString(), ok=server.url("/good.mp4").toString();
            String issued="https://preview-fixture.bilivideo.com/clip.mp4?fixture=synthetic";
            PlayerData d=new PlayerData(PlayerData.TYPE_VIDEO);d.aid=1234567;d.cid=2345678;d.videoUrl=bad;
            d.title="Offline synthetic preview";d.durationMs=12000;d.videoUrls.add(bad);
            if (!proxy) {d.videoUrls.add(ok);d.videoUrls.add(issued);}
            Intent i=PlayerApi.jumpToPlayer(d,true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            page=(PlayerActivity) inst.startActivitySync(i);
            final PlayerActivity a=page;
            must(get.await(10,TimeUnit.SECONDS),"native primary did not open");
            AtomicReference<Throwable> problem=new AtomicReference<>();
            if (!proxy) inst.runOnMainSync(()->{try {
                Object policy=field(PlayerActivity.class,"legacyUgcMirror").get(a);
                Field pending=field(policy.getClass(),"pending");
                // Check that the real release code rejected the HTTP local backup in the intent,
                // accepted the issued HTTPS mirror and still hasn't tried it. Only then map this
                // one already-approved address to the synthetic loopback server inside the test.
                must(issued.equals(pending.get(policy)) && good.get()==0,"unexpected mirror selection");
                pending.set(policy,ok);
            } catch(Throwable t) {problem.set(t);} });
            if(problem.get()!=null) throw new AssertionError(problem.get());
            unblock.countDown();
            long end=SystemClock.elapsedRealtime()+16000;
            boolean[] rendered={false}, terminalError={false};long[] pos={-1L};
            while(SystemClock.elapsedRealtime()<end && !rendered[0] && !terminalError[0]){
                inst.runOnMainSync(()->{try {
                    tv.danmaku.ijk.media.player.IjkMediaPlayer player=(tv.danmaku.ijk.media.player.IjkMediaPlayer)
                            field(PlayerActivity.class,"ijkPlayer").get(a);
                    terminalError[0]=proxyFails && field(PlayerActivity.class,"playerError").getBoolean(a);
                    if (player!=null && field(PlayerActivity.class,"hasRenderedVideo").getBoolean(a)
                            && (proxy ? bad.equals(field(PlayerActivity.class,"video_url").get(a))
                                    && field(PlayerActivity.class,"dashProxy").get(a)!=null
                                    : ok.equals(field(PlayerActivity.class,"video_url").get(a)))) {
                        pos[0]=player.getCurrentPosition(); rendered[0]=pos[0]>=300 && player.getVideoWidth()>0;
                    }
                }catch(Throwable t){problem.set(t);} });
                if(problem.get()!=null) throw new AssertionError(problem.get());
                if(!rendered[0]) SystemClock.sleep(80);
            }
            if (proxy) {
                if (proxyFails) {
                    must(terminalError[0] && !rendered[0] && proxyGets.get()==1 && leaks.get()==0,
                            "fallback must surface one terminal failure; upstream retries="+proxyGets.get());
                    return "PASS NATIVE-PROXY-STOP api="+api+" primary=403 fallback=403 upstreamGets=1";
                }
                must(rendered[0] && proxyGets.get()>0 && leaks.get()==0,
                        "no Java-proxied decoded frame/clock or unexpected credentials");
                return "PASS NATIVE-PROXY api="+api+" primary=403 rendered=true clockMs="+pos[0];
            }
            must(rendered[0] && good.get()>0 && leaks.get()==0,"no decoded mirror frame/clock or credential leak");
            // Inject only the error callback, after actual IJK playback was observed. A generic
            // post-start decoder error must not re-enter the open/transport fallback (#197).
            inst.runOnMainSync(() -> { try {
                Object playing = field(PlayerActivity.class,"ijkPlayer").get(a);
                must(playing != null && field(PlayerActivity.class,"isPrepared").getBoolean(a),"expected prepared native player");
                java.lang.reflect.Method notify = tv.danmaku.ijk.media.player.AbstractMediaPlayer.class
                        .getDeclaredMethod("notifyOnError",int.class,int.class);
                notify.setAccessible(true); notify.invoke(playing,-10000,0);
                must(field(PlayerActivity.class,"ijkPlayer").get(a) == playing
                        && field(PlayerActivity.class,"dashProxy").get(a) == null,"post-start error rebuilt transport");
            } catch(Throwable t) { problem.set(t); }});
            if (problem.get()!=null) throw new AssertionError(problem.get());
            return "PASS UGC-MIRROR api="+api+" primary=503 mirrorGets="+good.get()
                    +" rendered=true lateErrorNoReopen=true clockMs="+pos[0];
        } finally {
            unblock.countDown();
            if(page!=null) inst.runOnMainSync(page::finish);
            client.set(old);
            SharedPreferences.Editor restore=prefs.edit();
            for(String key:keys){Object v=previous.get(key);if(v instanceof Boolean)restore.putBoolean(key,(Boolean)v);else restore.remove(key);}
            restore.commit();
            server.shutdown();
        }
    }
}

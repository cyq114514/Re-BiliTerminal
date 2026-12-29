package com.RobinNotBad.BiliClient.service.dashqa;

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
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.MediaType;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Disposable guest, real player and gestures. No synthetic completion or seek callbacks. */
final class MidplayResumeCheck extends Dispatcher {
    private static void check(boolean value,String message) {
        if (!value) throw new AssertionError(message);
    }
    private final byte[][] data = new byte[2][];
    private final int[] limit = new int[2];
    private final AtomicInteger cuts = new AtomicInteger(), restored = new AtomicInteger(), invalid = new AtomicInteger();
    private volatile boolean online;

    private MidplayResumeCheck(OkHttpClient client,String prefix) throws Exception {
        for (int i=0;i<2;i++) {
            try (Response r=client.newCall(new Request.Builder().url(prefix+(i==0?"video":"audio")+".mp4").build()).execute()) {
                check(r.code()==200 && r.body().contentLength()>0 && r.body().contentLength()<2097152,"fixture response");
                data[i]=r.body().bytes();
            }
            ByteBuffer b=ByteBuffer.wrap(data[i]);
            for (int p=0,n=0;p+8<=b.limit();) {
                int size=b.getInt(p);
                check(size>=8 && size<=b.limit()-p,"box size");
                if (b.getInt(p+4)==0x6d6f6f66 && ++n==8) { limit[i]=p; break; }
                p+=size;
            }
            check(limit[i]>0,"missing eighth fragment");
        }
    }

    @Override public MockResponse dispatch(RecordedRequest request) {
        int i="/video.mp4".equals(request.getPath())?0:"/audio.mp4".equals(request.getPath())?1:-1;
        String range=request.getHeader("Range");
        if (i<0 || request.getHeader("Cookie")!=null || request.getHeader("Authorization")!=null
                || (range!=null && !range.matches("bytes=[0-9]{1,8}-[0-9]{0,8}"))) {
            invalid.incrementAndGet();
            return new MockResponse().setResponseCode(400);
        }
        int size=data[i].length, from=0, end=size;
        MockResponse r=new MockResponse().setHeader("Accept-Ranges","bytes")
                .setHeader("Content-Type",i==0?"video/mp4":"audio/mp4");
        if (range!=null) {
            int dash=range.indexOf('-');
            from=Integer.parseInt(range.substring(6,dash));
            if (dash+1<range.length()) end=Math.min(size,1+Integer.parseInt(range.substring(dash+1)));
            if (from>=end) return new MockResponse().setResponseCode(416);
            r.setResponseCode(206).setHeader("Content-Range","bytes "+from+"-"+(end-1)+"/"+size);
        }
        int stop=online?end:Math.min(limit[i],end);
        if (from>=stop) return new MockResponse().setResponseCode(503);
        r.setBody(new Buffer().write(data[i],from,stop-from));
        if (stop<end) {
            cuts.incrementAndGet();
            r.setHeader("Content-Length",end-from).setSocketPolicy(SocketPolicy.DISCONNECT_AT_END);
        } else if (stop>limit[i]) restored.incrementAndGet();
        return r;
    }

    private static Field field(Class<?> type,String name) throws Exception {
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

    private String exercise(Instrumentation inst,PlayerActivity page) throws Exception {
        long deadline=SystemClock.elapsedRealtime()+30000;
        Sample middle=null,s;
        do {
            SystemClock.sleep(80);
            s=new Sample(inst,page);
            if (middle==null && s.playing && s.rendered && s.clock>=1500 && s.clock<5000) {
                middle=s;
                s.report(inst,"moving");
            }
            if (s.error || (s.ready && !s.playing && s.paused)) break;
        } while (SystemClock.elapsedRealtime()<deadline);
        s.report(inst,"interrupted");
        check(middle!=null && s.player==middle.player && s.proxy!=null && s.proxy==middle.proxy
                && s.ready && !s.error && s.paused && !s.playing && s.focus && cuts.get()>=2
                && s.clock>=4500 && s.clock<9000 && s.duration>=11000,"no middle stop cuts="+cuts.get());
        online=true;
        tap(inst,s);
        SystemClock.sleep(75);
        tap(inst,s);
        deadline=SystemClock.elapsedRealtime()+10000;
        boolean seen=false;
        while (SystemClock.elapsedRealtime()<deadline) {
            Sample after=new Sample(inst,page);
            check(after.player==s.player && after.proxy==s.proxy && !after.error,"session changed");
            if (after.gesture>s.gesture && after.playing) {
                if (!seen) after.report(inst,"double-tap");
                seen=true;
                if (after.clock>=0 && after.clock<s.clock-1500) {
                    after.report(inst,"rewind");
                    throw new AssertionError("double tap restarted from "+s.clock+" to "+after.clock);
                }
                if (after.clock>s.clock+600 && restored.get()>0 && invalid.get()==0) {
                    after.report(inst,"continued");
                    return "PASS DASH-MIDPLAY api="+Build.VERSION.SDK_INT+" before="+s.clock+" after="+after.clock
                            +" cuts="+cuts.get()+" restored="+restored.get()+" samePlayer=true sameProxy=true";
                }
            }
            SystemClock.sleep(60);
        }
        throw new AssertionError("no continued clock gesture="+seen+" restored="+restored.get()+" invalid="+invalid.get());
    }

    static String run(Instrumentation inst,OkHttpClient client,String prefix) throws Exception {
        Context ctx=inst.getTargetContext();
        SharedPreferences prefs=ctx.getSharedPreferences("default",Context.MODE_PRIVATE);
        check("com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName())
                && ("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                && prefs.getLong("mid",0)==0 && prefs.getString(SharedPreferencesUtil.cookies,"").isEmpty(),"fixture only");
        MidplayResumeCheck origin=new MidplayResumeCheck(client,prefix);
        MockWebServer server=new MockWebServer();
        server.setDispatcher(origin);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> api=(AtomicReference<OkHttpClient>)field(NetWorkUtil.class,"INSTANCE").get(null);
        OkHttpClient old=api.get();
        Map<String,?> previous=prefs.getAll();
        String[] keys={"player_display","player_codec","privacy_mode","player_autolandscape","player_scale","player_loop","player_doubletap_seek"};
        PlayerActivity page=null;
        server.start(InetAddress.getByName("127.0.0.1"),0);
        try {
            api.set(new OkHttpClient.Builder().addInterceptor(chain->new Response.Builder().request(chain.request())
                    .protocol(Protocol.HTTP_1_1).code(200).message("offline")
                    .body(ResponseBody.create(MediaType.parse("application/json"),"{\"code\":-404}")).build()).build());
            SharedPreferences.Editor edit=prefs.edit();
            for (int i=0;i<keys.length;i++) edit.putBoolean(keys[i],i==0 || i==2 || i==4);
            check(edit.commit(),"preferences");
            Intent intent=new Intent(ctx,PlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("title","Synthetic DASH").putExtra("url",server.url("/video.mp4").toString())
                    .putExtra("dashAudio",server.url("/audio.mp4").toString()).putExtra("durationMs",12000L);
            page=(PlayerActivity)inst.startActivitySync(intent);
            return origin.exercise(inst,page);
        } finally {
            if (page!=null) inst.runOnMainSync(page::finish);
            api.set(old);
            SharedPreferences.Editor restore=prefs.edit();
            for (String key:keys) {
                Object v=previous.get(key);
                if (v instanceof Boolean) restore.putBoolean(key,(Boolean)v);
                else restore.remove(key);
            }
            restore.commit();
            server.shutdown();
        }
    }
}

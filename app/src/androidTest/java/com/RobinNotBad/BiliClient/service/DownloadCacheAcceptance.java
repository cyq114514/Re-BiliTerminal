package com.RobinNotBad.BiliClient.service;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.TextureView;

import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.*;

/**
 * Offline service integration. The exact application DownloadService, NetWorkUtil, SQLite
 * queue, file publisher, and IJK player run unmodified; only playurl/byte origin are fixtures.
 * Run on a fresh emulator, never on an existing user install with a download queue.
 */
public final class DownloadCacheAcceptance {
    private static final long AID = 802511, CID = 802512;
    private static final int QN = 32, SEEK_MS = 1_840_000;
    private static final String PREFIX = "com.RobinNotBad.BiliClient.";
    private static final String RESUME = "download_mp4_resume";
    private static final String HOST = "upos-sz-localqa.bilivideo.com";
    private static final String BASE_URL = "https://" + HOST;
    private static final File EXTERNAL_FIXTURES = new File("/sdcard/astra-cache-qa");
    private static final Pattern RANGE = Pattern.compile("^bytes=([0-9]+)-([0-9]*)$");
    private static final String[] KEYS = {RESUME,"save_path_video","privacy_mode","player",
            "player_display","player_codec","player_from_last","player_subtitle_autoshow",
            "player_show_viewpoints","player_speed_remember","wbi_mixin_key","last_wbi_time"};
    private final Instrumentation test;
    private final Context context;
    private final SharedPreferences prefs;
    private final File working, fixtures;
    private final Class<?> service;
    private final SQLiteDatabase database;
    private final Map<String, ?> original;
    private final AtomicReference<OkHttpClient> clientRef;
    private final AtomicReference<Wire> wire = new AtomicReference<>();
    private final OkHttpClient fakeClient, previous;
    private final AtomicInteger playurls = new AtomicInteger();

    public DownloadCacheAcceptance(Instrumentation test) throws Exception {
        this.test = test;
        test.waitForIdleSync();
        context = test.getTargetContext();
        prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        original = prefs.getAll();
        working = new File(context.getFilesDir(), "astra-cache-acceptance-"+SystemClock.elapsedRealtime());
        check(working.mkdir(), "cannot create fixture destination");
        File files = new File(context.getFilesDir(), "astra-cache-fixtures");
        fixtures = chooseFixtures(files);
        service = type("service.DownloadService");
        Method getDb = service.getDeclaredMethod("getDownloadDbHelper");
        getDb.setAccessible(true);
        database = ((SQLiteOpenHelper) getDb.invoke(null)).getWritableDatabase();
        try (Cursor c = database.rawQuery("select count(*) from download", null)) {
            check(c.moveToFirst() && c.getInt(0)==0, "Refusing to run on a nonempty cache queue");
        }
        fakeClient = new OkHttpClient.Builder().retryOnConnectionFailure(false)
                .proxy(java.net.Proxy.NO_PROXY).addInterceptor(this::fakeBilibili).build();
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> ref = (AtomicReference<OkHttpClient>)
                readStatic(type("util.NetWorkUtil"), "INSTANCE");
        clientRef = ref;
        previous = clientRef.getAndSet(fakeClient);
        // Keep all writes under the test-only root. Metadata calls are served offline.
        check(prefs.edit().putString("save_path_video",working.getAbsolutePath())
                .putBoolean("privacy_mode",true).putString("player","terminalPlayer")
                .putBoolean("player_display",true).putBoolean("player_codec",false)
                .putBoolean("player_from_last",true).putBoolean("player_subtitle_autoshow",false)
                .putBoolean("player_show_viewpoints",false).putBoolean("player_speed_remember",false)
                .putString("wbi_mixin_key","01234567890123456789012345678901")
                .putLong("last_wbi_time",System.currentTimeMillis()).commit(),"preference setup");
    }

    private File chooseFixtures(File pushed) throws IOException {
        if (new File(pushed,"long.mp4").isFile()) return pushed;
        if (new File(EXTERNAL_FIXTURES,"long.mp4").isFile()) return EXTERNAL_FIXTURES;
        // Optional: private probe APKs on old AVDs without an SD card can embed
        // the same synthetic bytes; ordinary CI stages them with run-as.
        android.content.res.AssetManager assets=test.getContext().getAssets();
        String[] names=assets.list("cache-fixtures");
        if (names==null || names.length==0) return pushed;
        File embedded=new File(working,"embedded");
        check(embedded.mkdir(),"embedded fixture directory");
        for (String file : names) {
            if (!file.matches("(short|long|changed|dv|da)\\.mp4")) continue;
            try (InputStream in=assets.open("cache-fixtures/"+file);
                 OutputStream out=new FileOutputStream(new File(embedded,file))) {
                byte[] bytes=new byte[32768];int n;
                while((n=in.read(bytes))>=0)out.write(bytes,0,n);
            }
        }
        return embedded;
    }

    private Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(PREFIX+name,true,context.getClassLoader());
    }
    private static Object readStatic(Class<?> c, String name) throws Exception {
        Field f=c.getDeclaredField(name); f.setAccessible(true); return f.get(null);
    }
    private static Object read(Object obj,String name) throws Exception {
        Field f=obj.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(obj);
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static void line(String value){System.out.println("CACHE_QA "+value);android.util.Log.i("CacheQA",value);}
    // Additional instrumentation status, not a JUnit start/end, and only after real assertions.
    private void evidence(String name, String outcome) {
        android.os.Bundle row = new android.os.Bundle();
        row.putString("cacheCase", name + ":" + outcome);
        test.sendStatus(2, row);
    }
    private void evidenceNormalResume(String name) {
        android.os.Bundle row = new android.os.Bundle();
        row.putString("cacheResume", name);
        test.sendStatus(2, row);
    }
    private static Response respond(Request req, int code, String type,String text) {
        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code)
                .message("synthetic").body(ResponseBody.create(MediaType.parse(type),text)).build();
    }
    private Response fakeBilibili(Interceptor.Chain chain) throws IOException {
        Request req=chain.request();
        String path=req.url().encodedPath();
        Wire w=wire.get();
        if(w!=null && HOST.equals(req.url().host()) && path.startsWith("/qa/")) {
            // The application's validated logical URL remains HTTPS while bytes never leave
            // this emulator. This does not validate TLS or real CDN behavior.
            return chain.proceed(req.newBuilder().url("http://127.0.0.1:"+w.server.getLocalPort()+path)
                    .removeHeader("Cookie").build()).newBuilder().request(req).build();
        }
        if(w!=null && "/x/player/wbi/playurl".equals(path) && "api.bilibili.com".equals(req.url().host())
                && Long.toString(AID).equals(req.url().queryParameter("avid"))
                && Long.toString(CID).equals(req.url().queryParameter("cid"))) {
            int call=playurls.incrementAndGet();
            String url=BASE_URL+"/qa/video.mp4?fake-signature="+call;
            String body="{\"code\":0,\"data\":{\"quality\":"+QN+",\"format\":\"mp4\",\"timelength\":"
                    +w.duration+",\"durl\":[{\"url\":\""+url+"\",\"size\":"+w.total+"}]}}";
            if(w.audio!=null && "4048".equals(req.url().queryParameter("fnval"))) {
                body="{\"code\":0,\"data\":{\"quality\":"+QN+",\"format\":\"dash\",\"timelength\":"+w.duration
                        +",\"dash\":{\"duration\":1870,\"video\":[{\"id\":"+QN+",\"baseUrl\":\""+url
                        +"\",\"codecid\":7,\"mimeType\":\"video/mp4\"}],\"audio\":[{\"id\":30280,\"baseUrl\":\""
                        +BASE_URL+"/qa/audio.m4a?fake-signature="+call+"\",\"bandwidth\":32000,\"mimeType\":\"audio/mp4\"}]}}}";
            }
            return respond(req,200,"application/json",body);
        }
        if("comment.bilibili.com".equals(req.url().host()))return respond(req,200,"text/xml","<?xml version=\"1.0\"?><i/>");
        return respond(req,200,"application/json","{\"code\":0,\"data\":{}}");
    }

    private long insert(String title,String kind,String state) {
        android.content.ContentValues row=new android.content.ContentValues();
        row.put("type","video_single");row.put("state",state);row.put("aid",AID);row.put("cid",CID);
        row.put("qn",QN);row.put("title",title);row.put("child","");row.put("cover","");
        row.put("download_type",kind);row.put("audio_url","");
        return database.insertOrThrow("download",null,row);
    }
    private String state(long id) {
        try(Cursor c=database.rawQuery("select state from download where id=?",new String[]{""+id})){
            return c.moveToFirst()?c.getString(0):"published";
        }
    }
    private File media(long id) throws Exception {
        @SuppressWarnings("unchecked") List<Object> rows=(List<Object>)service.getMethod("getAll").invoke(null);
        if(rows!=null)for(Object row:rows)if(((Number)read(row,"id")).longValue()==id){
            return new File((File)row.getClass().getMethod("getPath").invoke(row),"video.mp4");
        }
        throw new AssertionError("test row missing "+id);
    }
    private boolean active() throws Exception {
        boolean started=(Boolean)readStatic(service,"started");
        try { return started || ((AtomicBoolean)readStatic(service,"WORKER_RUNNING")).get(); }
        catch(NoSuchFieldException changed){return started;}
    }
    private void stop() {
        Intent i=new Intent().setClassName(context.getPackageName(),PREFIX+"service.DownloadService");
        test.runOnMainSync(()->context.stopService(i));
    }
    private void start(long id) throws Exception {
        check(!active(),"service already active");
        launch("start",id);
    }
    private void restart(long id, boolean baseline) throws Exception {
        check(!active(), "previous download worker still active");
        // The old start(id) could select an error row. Production now requires
        // the same retry(id) action as the download list to requeue it first.
        launch(baseline ? "start" : "retry", id);
    }
    private void launch(String method,long id) throws Exception {
        Method start=service.getMethod(method,long.class);
        AtomicReference<Throwable> error=new AtomicReference<>();
        test.runOnMainSync(()->{try{start.invoke(null,id);}catch(Throwable e){error.set(e);}});
        if(error.get()!=null)throw new AssertionError(error.get());
    }
    private void stopped(Wire origin,int minTransfers,long timeout) throws Exception {
        long deadline=SystemClock.elapsedRealtime()+timeout;
        while(SystemClock.elapsedRealtime()<deadline) {
            if(!active()&&origin.gets.size()>=minTransfers) {
                // Indexed worker flags may be cleared just before stopSelf.
                test.waitForIdleSync();
                SystemClock.sleep(450);
                if(!active())return;
            }
            SystemClock.sleep(120);
        }
        throw new AssertionError("worker unfinished/no transfer; active="+active()+" attempts="+origin.gets);
    }
    private static boolean finished(File p,long total) {
        return p.isFile() && p.length()==total
                && !new File(p.getParentFile(),".DOWNLOADING").exists();
    }
    private String hash(File file) throws Exception {
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        try(InputStream data=new FileInputStream(file)){
            byte[] chunk=new byte[32768];int n;
            while((n=data.read(chunk))>=0)sha.update(chunk,0,n);
        }
        StringBuilder text=new StringBuilder();
        for(byte value:sha.digest())text.append(String.format(Locale.US,"%02x",value&255));
        return text.toString();
    }
    private void setResume(Boolean selected) {
        SharedPreferences.Editor ed=prefs.edit();
        if(selected==null)ed.remove(RESUME);else ed.putBoolean(RESUME,selected);
        check(ed.commit(),"resume preference");
    }
    private File getFixture(String name) {
        File result=new File(fixtures,name+".mp4");
        check(result.isFile()&&result.length()>10000,"missing "+name+" media fixture");
        return result;
    }
    // Verify the saved body against the original fixture rather than treating the
    // .part length (which includes its 32-byte representation key and UTF tag) as payload.
    private long verifiedPrefix(long id, File source, long sent) throws IOException {
        File part = new File(context.getCacheDir(), "ugc-mp4-"+id+".part");
        try (RandomAccessFile saved=new RandomAccessFile(part,"r");
             RandomAccessFile original=new RandomAccessFile(source,"r")) {
            saved.seek(32);
            check("\"orig\"".equals(saved.readUTF()), "unexpected checkpoint validator");
            long n=saved.length()-saved.getFilePointer();
            check(n>0 && n<=sent && n<=source.length(),"unverified prefix length");
            byte[] a=new byte[8192], b=new byte[8192];
            for(long remaining=n;remaining>0;){
                int count=(int)Math.min(remaining,a.length);
                saved.readFully(a,0,count);original.readFully(b,0,count);
                for(int j=0;j<count;j++)check(a[j]==b[j],"checkpoint bytes differ");
                remaining-=count;
            }
            return n;
        }
    }
    private static Hit firstPayload(List<Hit> attempts,long prefix,long total) {
        for(Hit hit:attempts) {
            CacheRangeEvidence.Kind kind=CacheRangeEvidence.kind(hit.range,hit.ifRange,prefix,total);
            check(kind!=CacheRangeEvidence.Kind.INVALID, "malformed/unverified retry");
            if(kind!=CacheRangeEvidence.Kind.PROBE)return hit;
        }
        throw new AssertionError("no payload request (probe alone is insufficient)");
    }
    private void runCase(String name,String fixture,Boolean enable,Mode scenario,
                         boolean expectedResume,boolean baseline, boolean playback)throws Exception {
        runCase(name,fixture,enable,scenario,expectedResume,baseline,playback,false);
    }
    private void runCase(String name,String fixture,Boolean enable,Mode scenario,
                         boolean expectedResume,boolean baseline,boolean playback,boolean oversized)throws Exception{
        File source=getFixture(fixture), changed=scenario==Mode.CHANGED?getFixture("changed"):source;
        setResume(enable);
        boolean longMedia="long".equals(fixture);
        long total=oversized?270L*1024*1024:source.length();
        long id=insert("qa-"+name,"video","none");
        File local=media(id);
        String choice=enable==null?"unset":enable.toString();
        try(Wire origin=new Wire(source,changed,longMedia?1_870_000:60_032,total,scenario)){
            wire.set(origin);
            int calls=playurls.get();
            start(id);
            stopped(origin,1,35_000);
            check(!local.exists()&&!state(id).equals("published"),name+" partial unexpectedly published");
            String before=state(id);
            long prefix=expectedResume ? verifiedPrefix(id,source,origin.sentVideo.get()) : 0;
            String saved="verifiedPrefix="+prefix;
            int phase1=origin.gets.size();
            if(oversized){
                line(name+" resume="+choice+" total="+total+" initial="+before+" "+saved+" bodyBytes="+origin.sent.get());
                // Force a second interrupted attempt, so it is unnecessary to stream 270 MiB.
                restart(id, baseline);
                stopped(origin,phase1+1,35_000);
                List<Hit> retry=new ArrayList<>(origin.gets).subList(phase1,origin.gets.size());
                Hit request=firstPayload(retry,prefix,total);
                CacheRangeEvidence.Kind kind=CacheRangeEvidence.kind(request.range,request.ifRange,prefix,total);
                boolean retained=kind==CacheRangeEvidence.Kind.RESUME;
                check(CacheRangeEvidence.payloadWitness(kind,expectedResume,request.served.get()),
                        "oversized retry lacked required resumed/zero-start payload");
                line(name+" after-worker-restart range="+retained+" requests="+origin.gets);
                check(retained==expectedResume,name+" over-budget offset was not retained as expected");
                evidence(name,"PREFIX_ONLY");
                return;
            }
            origin.phase.set(1);
            if(!baseline && name.equals("long-default")) {
                // The process/service can exit before it rewrites a persisted downloading row.
                database.execSQL("update download set state=? where id=?",new Object[]{"downloading",id});
            }
            restart(id, baseline);
            stopped(origin,phase1+1,35_000);
            List<Hit> retry=new ArrayList<>(origin.gets).subList(phase1,origin.gets.size());
            Hit actualRequest=firstPayload(retry,prefix,total);
            boolean ranged=CacheRangeEvidence.kind(actualRequest.range,actualRequest.ifRange,prefix,total)==CacheRangeEvidence.Kind.RESUME;
            check(finished(local,changed.length())&&"published".equals(state(id)),name+" not atomically published; state="+state(id));
            String expected=hash(changed), actual=hash(local);
            check(expected.equals(actual),name+" corrupt bytes at resume");
            check(playurls.get()-calls>=2,name+" did not refresh playurl on worker restart");
            check(ranged==expectedResume,name+" unexpected Range decision: "+retry);
            if(ranged){
                check(actualRequest.offset>0 && actualRequest.offset<=prefix,name+" wrong range or marker "+actualRequest);
            }
            // Only a stable, validated normal response is required to use the actual range end to end.
            // A replacement representation may return 200; wrong 206 must be discarded and restarted.
            if(expectedResume && scenario==Mode.NORMAL) {
                CacheRangeEvidence.NormalResume body=new CacheRangeEvidence.NormalResume(prefix,total);
                for(Hit hit:retry) body.record(hit.range,hit.ifRange,hit.served.get());
                check(body.finished(),name+" did not receive a contiguous resumed suffix or retried from zero");
                evidenceNormalResume(name);
            }
            if(scenario==Mode.WRONG206) {
                check(retry.size()>=2 && retry.get(retry.size()-1).offset==0,name+" must restart replacement from byte zero");
            }
            line(name+" baseline="+baseline+" durationMs="+origin.duration+" bytes="+total+" resume="+choice
                    +" interrupted="+before+" "+saved+" range="+ranged+" after="+state(id)+" SHA256="+actual
                    +" originRequests="+origin.gets+" bytesSent="+origin.sent.get());
            if(playback){
                wire.set(null);
                verifyPlayback(local);
                evidence("offline-long","PIXELS_CLOCK");
            }
            evidence(name,"COMPLETE_HASH");
        } finally {
            wire.set(null);
            stop();
            service.getMethod("deleteSection",long.class).invoke(null,id);
        }
    }

    private void runDash(boolean baseline)throws Exception {
        File video=getFixture("dv"), audio=getFixture("da");
        long id=insert("qa-dash-cache","video_dash","none");
        File local=media(id);
        setResume(false); // DASH resume must remain independent of the UGC MP4 switch.
        try(Wire origin=new Wire(video,video,1_870_000L,video.length(),Mode.NORMAL,audio)){
            wire.set(origin);
            start(id);
            stopped(origin,2,45_000);
            check(!local.exists() && !"published".equals(state(id)),"DASH incomplete audio was published");
            long downloaded=origin.sentVideo.get();
            int first=origin.gets.size();
            origin.phase.set(1);
            restart(id, baseline);
            stopped(origin,first+1,65_000);
            List<Hit> afterRestart=new ArrayList<>(origin.gets).subList(first,origin.gets.size());
            check(local.isFile()&&local.length()>0&&"published".equals(state(id))
                    &&!new File(local.getParentFile(),".DOWNLOADING").exists(),"DASH result not published");
            long redundant=origin.sentVideo.get()-downloaded;
            boolean audioResumed=false;
            for(Hit hit:afterRestart)if(hit.audio&&hit.offset>0&&!hit.range.endsWith("-"+hit.offset))audioResumed=true;
            check(audioResumed!=baseline,"DASH audio restart mode: "+afterRestart);
            if(baseline)check(redundant==video.length(),"baseline must redownload complete video");
            else check(redundant<=64,"candidate downloaded completed video again: "+redundant);
            android.media.MediaExtractor parsed=new android.media.MediaExtractor();
            try {
                parsed.setDataSource(local.getAbsolutePath());
                boolean sound=false,picture=false;
                for(int i=0;i<parsed.getTrackCount();i++){
                    String mime=parsed.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME);
                    if(mime!=null){sound|=mime.startsWith("audio/");picture|=mime.startsWith("video/");}
                }
                check(sound&&picture,"missing muxed track");
            } finally {parsed.release();}
            line("dash_cache durationMs="+origin.duration+" repeatedVideoBytes="+redundant
                    +" audioResumed="+audioResumed+" originRequests="+origin.gets);
            wire.set(null);
            verifyPlayback(local);
            evidence("dash-cache","MUX_PIXELS_CLOCK");
        } finally {
            wire.set(null);
            stop();
            service.getMethod("deleteSection",long.class).invoke(null,id);
        }
    }

    private void verifyPlayback(File file)throws Exception {
        Intent local=new Intent().setComponent(new ComponentName(context.getPackageName(),PREFIX+"activity.player.PlayerActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("url",file.getAbsolutePath())
                .putExtra("title","offline long cache").putExtra("durationMs",1_870_000L)
                .putExtra("force_progress_ms",SEEK_MS).putExtra("progress",SEEK_MS).putExtra("danmaku","")
                .putExtra("live_mode",false).putExtra("qn",QN);
        Activity player=test.startActivitySync(local);
        AtomicReference<Throwable> errors=new AtomicReference<>();
        long[] pos={-1,-1,-1};
        try {
            final int completedPlayUrl=playurls.get();
            long start=SystemClock.elapsedRealtime();
            while(SystemClock.elapsedRealtime()-start<26_000) {
                test.runOnMainSync(()->{
                    try {
                        Object ijk=read(player,"ijkPlayer");
                        if(ijk==null || !((Boolean)read(player,"isPrepared")) || !((Boolean)read(player,"hasRenderedVideo")))return;
                        TextureView texture=(TextureView)read(player,"textureView");
                        if(texture==null||!texture.isAvailable())return;
                        Bitmap b=texture.getBitmap(24,14);
                        if(b==null)return;
                        int pixel=b.getPixel(12,7);b.recycle();
                        if(Color.red(pixel)>100||Color.blue(pixel)>100||Color.green(pixel)<140)return;
                        long ms=((Number)ijk.getClass().getMethod("getCurrentPosition").invoke(ijk)).longValue();
                        long duration=((Number)ijk.getClass().getMethod("getDuration").invoke(ijk)).longValue();
                        if(duration<1_800_000||ms<SEEK_MS-1500||ms>SEEK_MS+10_000)return;
                        if(pos[0]<0){
                            Object tracks=ijk.getClass().getMethod("getTrackInfo").invoke(ijk);
                            boolean audio=false;
                            if(tracks!=null)for(int i=0;i<Array.getLength(tracks);i++){
                                Object track=Array.get(tracks,i);
                                if(track!=null)audio|=((Number)track.getClass().getMethod("getTrackType")
                                        .invoke(track)).intValue()==2;
                            }
                            check(audio,"published offline file did not expose audio track");
                            pos[0]=ms;
                        }
                        pos[1]=ms;pos[2]=duration;
                    } catch(Throwable e){errors.set(e);}
                });
                if(errors.get()!=null)throw new AssertionError(errors.get());
                if(pos[0]>=0 && pos[1]>=pos[0]+700){
                    check(playurls.get()==completedPlayUrl,"local cache used playurl");
                    line("offline_green_frame durationMs="+pos[2]+" firstPos="+pos[0]+" lastPos="+pos[1]
                            +" startupMs="+(SystemClock.elapsedRealtime()-start)+" audioTrack=true noPlayurl=true");
                    return;
                }
                SystemClock.sleep(125);
            }
            throw new AssertionError("actual IJK offline green frame and clock not observed "+Arrays.toString(pos));
        } finally {
            test.runOnMainSync(player::finish);
            test.waitForIdleSync();
        }
    }

    /** baseline-only rows intentionally assert known failures; candidate rows assert the fix. */
    public void run(String suite)throws Exception {
        android.os.Bundle meta = new android.os.Bundle();
        meta.putString("cacheRun", suite + ":" + android.os.Build.VERSION.SDK_INT);
        test.sendStatus(2, meta);
        boolean baseline="baseline".equals(suite);
        try {
            runCase("short-default","short",null,Mode.NORMAL,!baseline,baseline,false);
            runCase("long-default","long",null,Mode.NORMAL,!baseline,baseline,true);
            runCase("long-explicit-on","long",true,Mode.NORMAL,true,baseline,false);
            runCase("long-explicit-off","long",false,Mode.NORMAL,false,baseline,false);
            runCase("long-no-validator","long",true,Mode.NO_TAG,false,baseline,false);
            runCase("long-wrong206","long",true,Mode.WRONG206,true,baseline,false);
            runCase("long-changed-representation","long",true,Mode.CHANGED,true,baseline,false);
            runCase("long-270MiB","long",true,Mode.NORMAL,!baseline,baseline,false,true);
            if (android.os.Build.VERSION.SDK_INT >= 25) {
                check(new File(fixtures,"dv.mp4").isFile() && new File(fixtures,"da.mp4").isFile(),
                        "Missing required split fixtures");
                runDash(baseline);
            } else {
                evidence("dash-cache","NOT_RUN_API_LT25");
            }
            line("SUMMARY suite="+suite+" all cases observed");
        } finally {
            stop();
            clientRef.compareAndSet(fakeClient,previous);
            fakeClient.dispatcher().executorService().shutdownNow();
            fakeClient.connectionPool().evictAll();
            SharedPreferences.Editor e=prefs.edit();
            for(String key:KEYS){
                Object old=original.get(key);
                if(old instanceof Boolean)e.putBoolean(key,(Boolean)old);
                else if(old instanceof String)e.putString(key,(String)old);
                else if(old instanceof Long)e.putLong(key,(Long)old);
                else if(old instanceof Integer)e.putInt(key,(Integer)old);
                else e.remove(key);
            }
            e.commit();
            deleteTree(working);
        }
    }
    private static void deleteTree(File here){
        // Only ever invoked on the uniquely created subtree of this test.
        if(here.isDirectory()){
            File[] children=here.listFiles();if(children!=null)for(File c:children)deleteTree(c);
        }
        here.delete();
    }

    private enum Mode {NORMAL,NO_TAG,WRONG206,CHANGED}
    private static final class Hit {
        final String range,ifRange;
        final AtomicLong served=new AtomicLong();
        final long offset;
        final int stage;
        final boolean audio;
        Hit(String range,String ifRange,long offset,int stage,boolean audio){this.range=range;this.ifRange=ifRange;
            this.offset=offset;this.stage=stage;this.audio=audio;}
        public String toString(){return "p"+stage+(audio?"a":"v")+":"+(range==null?"GET":range);}
    }
    private static final class Wire implements Closeable {
        final ServerSocket server;
        final File start,changed,audio;
        final long duration,total,cut;
        final Mode scenario;
        final AtomicInteger phase=new AtomicInteger();
        final AtomicLong sent=new AtomicLong(),sentVideo=new AtomicLong();
        final List<Hit> gets=new CopyOnWriteArrayList<>();
        Wire(File start,File changed,long duration,long total,Mode scenario)throws IOException{
            this(start,changed,duration,total,scenario,null);
        }
        Wire(File start,File changed,long duration,long total,Mode scenario,File audio)throws IOException{
            this.start=start;this.changed=changed;this.duration=duration;this.total=total;this.audio=audio;
            this.cut=Math.min(total/3,128*1024);this.scenario=scenario;
            server=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"));
            Thread runner=new Thread(()->{
                try{while(!server.isClosed()){Socket conn=server.accept();new Thread(()->serve(conn),"cache-qa-request").start();}}
                catch(IOException e){if(!server.isClosed())line("origin "+e.getClass().getSimpleName());}
            },"cache-qa-origin");runner.setDaemon(true);runner.start();
        }
        void serve(Socket connection) {
            try(Socket peer=connection){
                peer.setSoTimeout(4000);
                BufferedReader in=new BufferedReader(new InputStreamReader(peer.getInputStream(),StandardCharsets.US_ASCII));
                String req=in.readLine();if(req==null)return;
                String range=null,ifRange=null;
                while(true){
                    String line=in.readLine();if(line==null||line.isEmpty())break;
                    int colon=line.indexOf(':');if(colon<0)continue;
                    String key=line.substring(0,colon),val=line.substring(colon+1).trim();
                    if("Range".equalsIgnoreCase(key))range=val;
                    if("If-Range".equalsIgnoreCase(key))ifRange=val;
                }
                boolean sound=req.startsWith("GET /qa/audio.m4a");
                boolean mustDrop=audio==null||sound;
                long total=sound&&audio!=null?audio.length():this.total;
                long cut=sound?Math.min(total/3,128*1024):this.cut;
                Matcher requested=range==null?null:RANGE.matcher(range);
                long offset=0,end=total-1;
                if(requested!=null&&requested.matches()){
                    offset=Long.parseLong(requested.group(1));
                    if(!requested.group(2).isEmpty())end=Math.min(end,Long.parseLong(requested.group(2)));
                }
                int stage=phase.get(), nth=0;
                for(Hit hit:gets)if(hit.audio==sound)nth++;
                Hit request=new Hit(range,ifRange,offset,stage,sound);
                gets.add(request);
                OutputStream out=peer.getOutputStream();
                // On first attempt, deliberately lose the body midway. A bounded in-worker retry
                // may try again; keep the origin offline until the service actually stops.
                if(stage==0 && mustDrop && nth>0 && total<270L*1024*1024){
                    out.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));return;
                }
                boolean replacement=stage==1&&scenario==Mode.CHANGED;
                String tag=scenario==Mode.NO_TAG?null:replacement?"\"changed\"":"\"orig\"";
                // A compliant representation change returns HTTP 200 to mismatched If-Range.
                boolean partial=range!=null && !(replacement&&!tag.equals(ifRange));
                if(!partial){offset=0;end=total-1;}
                else if(stage==1&&scenario==Mode.WRONG206)offset++;
                String header="HTTP/1.1 "+(partial?"206 Partial Content":"200 OK")
                        +"\r\nContent-Type: "+(sound?"audio/mp4":"video/mp4")+"\r\nAccept-Ranges: bytes\r\nContent-Length: "+(end-offset+1)
                        +(partial?"\r\nContent-Range: bytes "+offset+"-"+end+"/"+total:"")
                        +(tag==null?"":"\r\nETag: "+tag)+"\r\nConnection: close\r\n\r\n";
                out.write(header.getBytes(StandardCharsets.US_ASCII));out.flush();
                try(RandomAccessFile f=new RandomAccessFile(sound?audio:replacement?changed:start,"r")){
                    f.seek(offset);long budget=stage==0&&mustDrop?Math.min(cut,end-offset+1):end-offset+1;
                    byte[] buf=new byte[32768];
                    while(budget>0){
                        int n=f.read(buf,0,(int)Math.min(buf.length,budget));
                        if(n<0)break;
                        out.write(buf,0,n);request.served.addAndGet(n);sent.addAndGet(n);if(!sound)sentVideo.addAndGet(n);budget-=n;
                    }
                    out.flush();
                }
            } catch(IOException ignored){/* closed by validating loser or test */ }
        }
        @Override public void close()throws IOException{server.close();}
    }
}

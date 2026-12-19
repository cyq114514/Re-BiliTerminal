package com.RobinNotBad.BiliClient.source.play;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.os.*;
import android.view.View;
import androidx.recyclerview.widget.RecyclerView;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.source.SourceAutoActivity;
import com.RobinNotBad.BiliClient.activity.source.SourceDetailActivity;
import com.RobinNotBad.BiliClient.source.*;
import com.RobinNotBad.BiliClient.source.model.*;
import com.RobinNotBad.BiliClient.source.net.SourceHttp;
import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;

/** Only in androidTest. Source HTTP responses are injected; the app, loopback transport,
 * IJK decoder/player, actual screen pixels and episode click are real. Nothing contacts this domain. */
public final class EpisodeFrameAcceptance {
    private static final String HOST="own-media.test",ROOT="https://"+HOST;
    private static final String PLAYER="com.RobinNotBad.BiliClient.activity.player.PlayerActivity";
    private final Instrumentation inst; private final byte[] segment;
    private final AtomicInteger originBytes=new AtomicInteger(),details=new AtomicInteger(),playlists=new AtomicInteger();
    private final AtomicInteger boundedProbeRefusals=new AtomicInteger(),rejectedMediaRequests=new AtomicInteger();
    private final AtomicInteger probeFullRequests=new AtomicInteger();
    private final AtomicInteger stale=new AtomicInteger(),pages=new AtomicInteger();
    private String scenario;
    private EpisodeFrameAcceptance(Instrumentation i)throws Exception{
        inst=i;try(InputStream in=i.getContext().getAssets().open("owned-episode.ts")){
            ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buf=new byte[8192];int n;
            while((n=in.read(buf))!=-1)out.write(buf,0,n);segment=out.toByteArray();
        }
    }
    public static String run(Instrumentation i,Bundle args)throws Exception{return new EpisodeFrameAcceptance(i).execute(args);}
    private String execute(Bundle args)throws Exception{
        if(!Build.FINGERPRINT.contains("generic")&&!Build.MODEL.toLowerCase(Locale.US).contains("emulator")&&
                !Build.HARDWARE.contains("ranchu")&&!Build.HARDWARE.contains("goldfish"))throw new AssertionError("disposable emulator required");
        scenario=args.getString("episodeFixture");
        if("catalog".equals(scenario)){
            Class<?> test=getClass().getClassLoader().loadClass("com.RobinNotBad.BiliClient.source.SourceCatalogRestoreDeviceTest");
            test.getMethod("restoreImmediatelyReplacesCachedCatalogAndHonorsEmptyList").invoke(test.getDeclaredConstructor().newInstance());
            return "PASS EPISODE-CATALOG api="+Build.VERSION.SDK_INT;
        }
        String shape=args.getString("shape");
        if(Build.VERSION.SDK_INT>=23 && ("round".equals(shape) || "square".equals(shape)) &&
                inst.getTargetContext().getResources().getConfiguration().isScreenRound()!="round".equals(shape))
            throw new AssertionError("emulator shape is not "+shape);
        boolean auto="auto".equals(scenario) || "refresh-auto".equals(scenario);
        boolean refresh=scenario.startsWith("refresh-");
        boolean web="web".equals(scenario);
        boolean previousSniff=SourceManager.get().sniffEnabled();
        boolean negative="denied".equals(scenario);
        OkHttpClient fake=new OkHttpClient.Builder().addInterceptor(c->response(c.request())).build();
        Field source=SourceHttp.class.getDeclaredField("client");source.setAccessible(true);
        Field media=LocalHlsProxy.class.getDeclaredField("client");media.setAccessible(true);
        Object oldSource=source.get(null),oldMedia=media.get(LocalHlsProxy.get());
        List<SourceInfo> oldRules=new ArrayList<>(SourceStore.load());Activity page=null,player=null;
        Instrumentation.ActivityMonitor monitor=null;
        try {
            source.set(null,fake);media.set(LocalHlsProxy.get(),fake);
            if(negative){
                expectPreparation("/refused.m3u8",LocalHlsProxy.Stage.root_http,"denied",403);
                expectPreparation("/legal.m3u8",LocalHlsProxy.Stage.root_http,"denied",451);
                expectPreparation("/limited.m3u8",LocalHlsProxy.Stage.root_http,"rate_limited",429);
                expectPreparation("/absent.m3u8",LocalHlsProxy.Stage.root_http,"not_found",404);
                expectPreparation("/broken-upstream.m3u8",LocalHlsProxy.Stage.root_http,"upstream_server",503);
                expectPreparation("/offline.m3u8",LocalHlsProxy.Stage.root_http,"dns",0);
                expectPreparation("/peer.m3u8",LocalHlsProxy.Stage.root_http,"tls_peer_unverified",0);
                expectPreparation("/root-unsatisfied.m3u8",LocalHlsProxy.Stage.root_http,"range_unsatisfied",416);
                expectPreparation("/markup",LocalHlsProxy.Stage.root_body,"invalid_playlist",0);
                expectPreparation("/denied-segment.m3u8",LocalHlsProxy.Stage.segment_probe,"denied",403);
                if(rejectedMediaRequests.get()!=1)throw new AssertionError("must never retry a denied probe");
                expectPreparation("/broken-segment.m3u8",LocalHlsProxy.Stage.segment_probe_full,"unsupported_media",200);
                if(boundedProbeRefusals.get()!=1 || probeFullRequests.get()!=1)
                    throw new AssertionError("one optional Range fallback to GET, with TS validation");
                int before=playlists.get();
                String opaque=LocalHlsProxy.get().prepare(ROOT+"/opaque-manifest","",Collections.emptyMap());
                if(!opaque.startsWith("http://127.0.0.1:") || playlists.get()!=before+1)throw new AssertionError("untyped HLS not reused");
                LocalHlsProxy.get().discard(opaque);
                if(originBytes.get()!=0)throw new AssertionError("unnecessary media request");
                return "PASS EPISODE-DENIAL api="+Build.VERSION.SDK_INT;
            }
            SourceInfo info=new SourceInfo();info.id="animeko:e2e:"+scenario;info.name="Fixture";info.factoryId="web-selector";
            info.rawConfig="{\"factoryId\":\"web-selector\",\"version\":2,\"arguments\":{\"name\":\"Fixture\",\"searchConfig\":{\"searchUrl\":\"https://own-media.test/search?q={keyword}\",\"channelFormatId\":\"no-channel\",\"selectorChannelFormatNoChannel\":{\"selectEpisodes\":\"a.episode\"}}}}";
            SourceStore.save(Collections.singletonList(info));SourceManager.get().clearSearchCache();
            if(refresh){
                SourceMedia cached=new SourceMedia();
                cached.mediaUrl=ROOT+"/expired.m3u8";
                cached.mimeType="application/vnd.apple.mpegurl";
                SourceManager.get().putMedia(info.id,ROOT+"/watch",cached);
            }
            SourceSubject show=new SourceSubject();show.sourceId=info.id;show.sourceName=info.name;
            show.title="Owned Fixture";show.detailUrl=ROOT+"/detail";
            String scope=SourcePreferenceStore.scopeOf(info,show);
            SourcePreferenceStore.setAutoChannel(scope,false);
            RuntimePageFixture runtime=null;
            if(web){
                if(Build.VERSION.SDK_INT!=28)throw new AssertionError("requires API 28 fixture");
                monitor=inst.addMonitor(PLAYER,null,false);
                runtime=new RuntimePageFixture(inst,info,show,ROOT,scope);
                boolean supported=runtime.preflight(monitor);
                if(!supported){
                    if("phone".equals(shape))throw new AssertionError("required phone WebView missing");
                    return "PASS WEB-UNAVAILABLE api=28 optOut=2 cooldown=0";
                }
                if(stale.get()!=2 || pages.get()!=2 || originBytes.get()!=0 || playlists.get()!=0)
                    throw new AssertionError("unexpected refresh count or premature playback");
            }
            Intent open;
            if(auto){
                open=new Intent(inst.getTargetContext(),SourceAutoActivity.class);
                open.putExtra(SourceAutoActivity.EXTRA_TITLE,show.title);
                open.putExtra(SourceAutoActivity.EXTRA_SUBJECTS,new ArrayList<>(Collections.singletonList(show)));
            }else{
                open=new Intent(inst.getTargetContext(),SourceDetailActivity.class);
                open.putExtra(SourceDetailActivity.EXTRA_SOURCE_ID,info.id);open.putExtra(SourceDetailActivity.EXTRA_SUBJECT,show);
            }
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);page=inst.startActivitySync(open);
            final Activity visible=page;boolean[] clicked={false};long end=SystemClock.elapsedRealtime()+18000;
            if(web)runtime.attach(visible);
            else monitor=inst.addMonitor(PLAYER,null,false);
            while(!clicked[0] && SystemClock.elapsedRealtime()<end){
                inst.runOnMainSync(()->{RecyclerView recycler=visible.findViewById(R.id.recycler);
                    if(recycler==null)return;RecyclerView.ViewHolder row=recycler.findViewHolderForAdapterPosition(0);
                    if(row!=null && row.itemView.isShown())clicked[0]=row.itemView.performClick();});
                if(!clicked[0])SystemClock.sleep(100);
            }
            if(!clicked[0])throw new AssertionError("episode row unavailable; detail requests="+details.get());
            long start=SystemClock.elapsedRealtime();player=inst.waitForMonitorWithTimeout(monitor,24000);
            if(player==null)throw new AssertionError("no player handoff; manifest requests="+playlists.get());
            if(web)runtime.assertHandoff(monitor);
            end=SystemClock.elapsedRealtime()+20000;
            do{
                Bitmap image=inst.getUiAutomation().takeScreenshot();boolean green=false;
                if(image!=null){int yes=0,total=0;
                    for(int y=image.getHeight()/5;y<image.getHeight()*4/5;y+=4)
                        for(int x=image.getWidth()/5;x<image.getWidth()*4/5;x+=4){
                            int p=image.getPixel(x,y),g=(p>>>8)&255,r=(p>>>16)&255,b=p&255;
                            if(g>100 && g>r*2 && g>b*2)yes++;total++;}
                    green=total>0 && yes*10>total;
                    if(green&&originBytes.get()>0&&playlists.get()>0&&details.get()>0){
                        try(OutputStream out=new android.util.Base64OutputStream(inst.getTargetContext().openFileOutput("episode-"+scenario+".png.b64",0),android.util.Base64.NO_WRAP)){
                            if(!image.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("screenshot");
                        }
                    }
                    image.recycle();}
                if(green && originBytes.get()>0 && playlists.get()>0 && details.get()>0){
                    if(boundedProbeRefusals.get()<1 || probeFullRequests.get()<1)
                        throw new AssertionError("real playback did not cover HTTP 416 probe recovery");
                    if(refresh && (stale.get()!=1 || pages.get()!=1))
                        throw new AssertionError("expected one expired root and one fresh page");
                    return "PASS EPISODE-PIXELS lane="+scenario+" api="+Build.VERSION.SDK_INT+" tapToObservedMs="+(SystemClock.elapsedRealtime()-start)
                            +" stale="+stale.get()+" pages="+pages.get()+" manifestRequests="+playlists.get()+" segmentBytes="+originBytes.get()
                            +" optionalRangeRefusals="+boundedProbeRefusals.get()+" plainSegmentRequests="+probeFullRequests.get();
                }
                SystemClock.sleep(120);
            }while(SystemClock.elapsedRealtime()<end);
            throw new AssertionError("no fixture pixels; segmentBytes="+originBytes.get()+" stale="+stale.get()+" pages="+pages.get()+" manifestRequests="+playlists.get());
        }finally{
            if(web)SourceManager.get().setSniffEnabled(previousSniff);
            if(monitor!=null)inst.removeMonitor(monitor);
            final Activity p=player,entry=page;
            inst.runOnMainSync(()->{if(p!=null)p.finish();if(entry!=null)entry.finish();});
            source.set(null,oldSource);media.set(LocalHlsProxy.get(),oldMedia);SourceStore.save(oldRules);
        }
    }
    private static void expectPreparation(String path, LocalHlsProxy.Stage stage,String reason,int code) throws IOException {
        try {
            String unexpected=LocalHlsProxy.get().prepare(ROOT+path,"/markup".equals(path)?"":"application/x-mpegURL",Collections.emptyMap());
            LocalHlsProxy.get().discard(unexpected);
            throw new AssertionError("failed fixture wrongly prepared");
        }catch(LocalHlsProxy.PreparationException e){
            if(e.stage!=stage || !reason.equals(e.reason) || e.httpStatus!=code || !e.getMessage().equals(reason)
                    || e.getCause()!=null)
                throw new AssertionError("safe failure class mismatch: "+e.stage+"/"+e.reason+"/"+e.httpStatus);
        }
    }
    private Response response(Request r)throws IOException{
        if(!HOST.equals(r.url().host()))throw new IOException("fixture host mismatch");
        String path=r.url().encodedPath();String type="text/plain";byte[] body;int code=200;String contentRange=null;
        if(path.equals("/detail")){
            details.incrementAndGet();type="text/html";
            String href="web".equals(scenario)?"/runtime":scenario.startsWith("refresh-")?"/watch":"/master.m3u8";
            body=("<html><body><a class='episode' href='"+href+"'>第1集</a></body></html>").getBytes("UTF-8");
        }else if(path.equals("/runtime") || path.equals("/empty") || path.equals("/cancel")){
            type="text/html";body=RuntimePageFixture.html(path);
        }else if(path.equals("/forbidden")){
            code=403;type="text/html";body=new byte[0];
        }else if(path.equals("/missing404") || path.equals("/missing410")){
            pages.incrementAndGet();type="text/html";
            body=("<video src='"+path+".m3u8'></video>").getBytes("UTF-8");
        }else if(path.equals("/missing404.m3u8") || path.equals("/missing410.m3u8")){
            code=path.contains("404")?404:410;body=new byte[0];
        }else if(path.equals("/html.m3u8")){
            type="text/html";body="<html>no playlist</html>".getBytes("UTF-8");
        }else if(path.equals("/expired.m3u8")){
            stale.incrementAndGet();code="refresh-auto".equals(scenario)||"410".equals(r.url().query())?410:404;body=new byte[0];
        }else if(path.equals("/watch")){
            pages.incrementAndGet();type="text/html";
            body=("<base href='/media/'><a href='/old.m3u8'>old</a>"
                    +"<video src='main.m3u8?a=1&#x26;b=2'></video>").getBytes("UTF-8");
        }else if(path.equals("/media/main.m3u8") && "a=1&b=2".equals(r.url().encodedQuery())){
            playlists.incrementAndGet();type="application/vnd.apple.mpegurl";
            body="#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=120000\n/child/playlist\n".getBytes("UTF-8");
        }else if(path.equals("/refused.m3u8")){code=403;body=new byte[0];}
        else if(path.equals("/legal.m3u8")){code=451;body=new byte[0];}
        else if(path.equals("/limited.m3u8")){code=429;body=new byte[0];}
        else if(path.equals("/broken-upstream.m3u8")){code=503;body=new byte[0];}
        else if(path.equals("/root-unsatisfied.m3u8")){code=416;body=new byte[0];}
        else if(path.equals("/offline.m3u8"))throw new java.net.UnknownHostException("must not log the exception origin");
        else if(path.equals("/peer.m3u8"))throw new javax.net.ssl.SSLPeerUnverifiedException("private fixture detail");
        else if(path.equals("/denied-segment.m3u8")||path.equals("/broken-segment.m3u8")){
            type="application/vnd.apple.mpegurl";
            body=("#EXTM3U\n#EXTINF:4,\n"+(path.startsWith("/denied")?"/child/denied":"/child/fake-media")+"\n").getBytes("UTF-8");
        }
        else if(path.equals("/child/denied")){rejectedMediaRequests.incrementAndGet();code=403;body=new byte[0];}
        else if(path.equals("/child/fake-media")){
            if("bytes=0-563".equals(r.header("Range"))){boundedProbeRefusals.incrementAndGet();code=416;body=new byte[0];}
            else{probeFullRequests.incrementAndGet();body="<html>not video</html>".getBytes("UTF-8");}
        }
        else if(path.equals("/markup")){type="text/html";body="<html>owned fixture</html>".getBytes("UTF-8");}
        else if(path.equals("/opaque-manifest")){playlists.incrementAndGet();type="application/octet-stream";body="#EXTM3U\n#EXTINF:4,\nchild/s0.ts\n#EXT-X-ENDLIST\n".getBytes("UTF-8");}
        else if(path.equals("/master.m3u8")){
            playlists.incrementAndGet();type="application/vnd.apple.mpegurl";
            body="#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=120000\nchild/playlist\n".getBytes("UTF-8");
        }else if(path.equals("/child/playlist")){
            playlists.incrementAndGet();type="application/vnd.apple.mpegurl";
            StringBuilder b=new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n");
            for(int i=0;i<1018;i++)b.append("#EXTINF:4.0,\n").append(i==0?"prefers-full":i==1017?"opaque":("s"+i+".ts")).append('\n');
            body=b.append("#EXT-X-ENDLIST\n").toString().getBytes("UTF-8");
        }else if(path.equals("/child/prefers-full")&&"bytes=0-563".equals(r.header("Range"))){
            boundedProbeRefusals.incrementAndGet();code=416;body=new byte[0];
        }else if(path.matches("/child/(s[0-9]+\\.ts|opaque|prefers-full)")){
            type="video/mp2t";body=segment;
            String value=r.header("Range");
            if(value!=null && value.matches("bytes=[0-9]+-[0-9]*")){
                String[] bounds=value.substring(6).split("-",-1);
                int from=(int)Math.min(Long.parseLong(bounds[0]),segment.length),end=(int)(bounds[1].isEmpty()?segment.length-1:Math.min(segment.length-1,Long.parseLong(bounds[1])));
                if(from>end){code=416;body=new byte[0];}
                else{code=206;body=Arrays.copyOfRange(segment,from,end+1);contentRange="bytes "+from+"-"+end+"/"+segment.length;}
            }
            if(path.endsWith("/prefers-full") && value==null)probeFullRequests.incrementAndGet();
            if(path.endsWith(".ts") || path.endsWith("/prefers-full"))originBytes.addAndGet(body.length);
        }else{code=404;body=new byte[0];}
        Response.Builder out=new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .header("Content-Type",type).body(ResponseBody.create(MediaType.parse(type),body));
        if(contentRange!=null)out.header("Content-Range",contentRange);return out.build();
    }
}

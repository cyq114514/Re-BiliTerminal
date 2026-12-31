package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity;
import com.RobinNotBad.BiliClient.service.dash.IndexedDashCore;
import com.RobinNotBad.BiliClient.ui.PlayerMoreSortTouch;
import com.RobinNotBad.BiliClient.util.DashCoreDiagnosticsLog;
import com.RobinNotBad.BiliClient.util.DashCoreTrace;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** One explicit API28 offline fixture. Never call completion listeners, seed terminal rows,
 * replay network events, or treat the app-side receipt alone as acceptance. */
final class DiagnosticExportAcceptance {
    private static final String APP="com.RobinNotBad.BiliClient.re.test";
    private static final String RECEIVER="ReBili DASH 验收接收器";
    private static final String RECEIVER_PKG="org.rebili.fixture.dashreceiver";
    private static final String REPORT_HEADER="Re DASH playback report v1\n";
    private static final int MAX=256*1024;
    private static final List<String> ANCHORS=Arrays.asList("index_timing","index_extent","index_tail");
    private static final List<String> TRACKS=Arrays.asList("index_timing","index_extent","index_tail","local_range","local_end");
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static void stage(Instrumentation inst,String s){Bundle b=new Bundle();b.putString("stream","\nDASH_EXPORT_STAGE "+s+"\n");inst.sendStatus(2,b);}
    private static String id(DashCoreTrace trace)throws Exception{
        String id=(String)MidplayResumeCheck.field(DashCoreTrace.class,"id").get(trace);
        check(id.matches("[0-9a-f-]{36}"),"invalid session");return id;
    }
    private static byte[] bytes(File file)throws IOException{
        check(file.isFile()&&file.length()<=MAX,"report missing/oversize");
        try(FileInputStream in=new FileInputStream(file);ByteArrayOutputStream buf=new ByteArrayOutputStream()){
            byte[] b=new byte[4096];for(int n;(n=in.read(b))!=-1;){check(n>0&&buf.size()+n<=MAX,"report oversize");buf.write(b,0,n);}return buf.toByteArray();
        }
    }
    private static String sha(byte[] value)throws Exception{
        StringBuilder out=new StringBuilder(64);for(byte b:MessageDigest.getInstance("SHA-256").digest(value))out.append(String.format(Locale.US,"%02x",b&255));return out.toString();
    }
    private static String verifyReport(byte[] selected,String id){
        String header=REPORT_HEADER+"=== session "+id+" ===\n";
        String s=new String(selected,StandardCharsets.UTF_8);
        check(s.startsWith(header)&&s.indexOf("\n=== session ",header.length())<0,"selected report wrong generation");
        String csv=s.substring(header.length());
        check(csv.length()<=48001&&csv.startsWith("elapsed_ms,event,track,request,a,b,c\n"),"bounded report");
        String[] lines=csv.split("\n");Set<String> anchors=Collections.newSetFromMap(new ConcurrentHashMap<String,Boolean>());
        int source=0,complete=0,state=0,generation=0,disposition=0,closed=0,pressure=0,rows=0;
        long dropped=-1;
        for(int i=1;i<lines.length;i++){
            String line=lines[i];
            if(line.matches("dropped=[0-9]+")){check(i==lines.length-1&&dropped<0,"dropped trailer");dropped=Long.parseLong(line.substring(8));continue;}
            check(line.matches("-?[0-9]+,[a-z][a-z0-9_]{0,47},[av-],-?[0-9]+,-?[0-9]+,-?[0-9]+,-?[0-9]+"),"non-numeric/truncated row");
            String[] f=line.split(",");long a=Long.parseLong(f[4]),c=Long.parseLong(f[6]);rows++;
            if(ANCHORS.contains(f[1]))anchors.add(f[1]+":"+f[2]);
            if("source".equals(f[1])){source++;check(a==1,"not indexed source");}
            if("native_completion".equals(f[1])){complete++;check(c==12000&&a>=500&&a<=10000,"EARLY_COMPLETION_NOT_REPRODUCED sampled position");}
            if("native_completion_state".equals(f[1]))state++;
            if("native_completion_generation".equals(f[1]))generation++;
            if("native_completion_disposition".equals(f[1])){disposition++;check(a>=0&&a<=3,"unexpected disposition");}
            if("closed".equals(f[1]))closed++;
            if("qa_pressure".equals(f[1]))pressure++;
            check(!"qa_late".equals(f[1]),"sealed callback persisted");
        }
        for(String e:ANCHORS)for(String t:Arrays.asList("v","a"))check(anchors.contains(e+":"+t),"missing real anchor "+e);
        check(source==1&&complete==1&&state==1&&generation==1&&disposition==1&&closed==1&&pressure>0&&dropped>0&&rows<=1800,
                "incomplete real terminal or pressure evidence");
        return s;
    }
    /** Read only the fresh disposable receiver's allowlisted log tag using the
     * already-authorized test UI automation connection. Never read the URI as shell.
     * The worker/PFD are bounded so a blocked logcat cannot turn into a PASS. */
    private static String receiverLog(UiAutomation automation,long timeoutMs)throws Exception{
        check(timeoutMs>0&&timeoutMs<=1500,"receiver log read budget");
        AtomicBoolean abandoned=new AtomicBoolean();
        AtomicReference<ParcelFileDescriptor> open=new AtomicReference<>();
        FutureTask<String> read=new FutureTask<>(()->{
            ParcelFileDescriptor fd=automation.executeShellCommand("logcat -d -v raw -s DASH-EXPORT-RECEIPT:I *:S");
            if(fd==null)throw new IOException("receiver log unavailable");
            open.set(fd);
            try(InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(fd);
                ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                if(abandoned.get())throw new IOException("receiver log abandoned");
                byte[] chunk=new byte[512];
                for(int n;(n=input.read(chunk))!=-1;){
                    if(n<=0||bytes.size()+n>ReceiverReceiptWait.MAX_LOG)
                        throw new IOException("receiver log exceeds fixed bound");
                    bytes.write(chunk,0,n);
                }
                return new String(bytes.toByteArray(),StandardCharsets.UTF_8);
            }finally{open.compareAndSet(fd,null);}
        });
        Thread worker=new Thread(read,"qa-dash-receiver-receipt");worker.setDaemon(true);worker.start();
        try{return read.get(timeoutMs,TimeUnit.MILLISECONDS);}
        catch(TimeoutException timeout){throw new AssertionError("receiver log read timed out");}
        finally{
            if(!read.isDone()){
                abandoned.set(true);
                ParcelFileDescriptor fd=open.getAndSet(null);
                if(fd!=null)try{fd.close();}catch(IOException ignored){}
                read.cancel(true);
            }
        }
    }

    private static Activity settings(Instrumentation inst){
        return inst.startActivitySync(new Intent(inst.getTargetContext(),SettingTerminalPlayerActivity.class)
                .putExtra("settings_group","解码与渲染").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Same narrow per-page fixture binding as MidplayResumeCheck.CoreOwner.
     * Gate the TLS index response, NOT the product prepare timeout (1800ms).
     * The actual trace must exist before a real index event is delivered. */
    private static final class Owner implements Application.ActivityLifecycleCallbacks,AutoCloseable{
        final Instrumentation inst;final Bundle args;final OkHttpClient client;final String prefix;
        final CountDownLatch created=new CountDownLatch(1),gate=new CountDownLatch(1);
        final AtomicReference<DashCoreTrace> trace=new AtomicReference<>();
        final AtomicReference<Throwable> fault=new AtomicReference<>();
        final AtomicBoolean unbound=new AtomicBoolean();
        final Set<String> observed=Collections.newSetFromMap(new ConcurrentHashMap<String,Boolean>());
        volatile PlayerActivity page;volatile IndexedDashCore core;Thread binder;
        Owner(Instrumentation inst,Bundle args,OkHttpClient client,String prefix){this.inst=inst;this.args=args;this.client=client;this.prefix=prefix;}
        @Override public void onActivityCreated(Activity a,Bundle ignored){
            if(!(a instanceof PlayerActivity))return;
            try{
                check(page==null&&MidplayResumeCheck.field(PlayerActivity.class,"indexedDashCore").get(a)==null,"foreign core");
                OkHttpClient gated=client.newBuilder().addInterceptor(chain->{
                    try{if(!gate.await(1200,TimeUnit.MILLISECONDS)||trace.get()==null)throw new IOException("DIAGNOSTIC_TRACE_NOT_BOUND");}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("fixture cancelled");}
                    return chain.proceed(chain.request());
                }).build();
                Class<?> policy=Class.forName("com.RobinNotBad.BiliClient.service.dash.IndexedTransport$Policy");
                Object permit=Proxy.newProxyInstance(policy.getClassLoader(),new Class[]{policy},(obj,m,v)->{
                    if("trusted".equals(m.getName()))return "10.0.2.2".equals(v[0]);
                    if("headers".equals(m.getName()))return Collections.emptyMap();
                    throw new IllegalStateException("fixture policy");
                });
                Constructor<IndexedDashCore> make=IndexedDashCore.class.getDeclaredConstructor(IndexedDashCore.Track.class,IndexedDashCore.Track.class,
                        long.class,IndexedDashCore.Listener.class,OkHttpClient.class,policy,boolean.class,long.class,int.class);
                make.setAccessible(true);
                IndexedDashCore.Track v=new IndexedDashCore.Track(Collections.singletonList(prefix+"video.mp4"),110000,"avc1.42c00b",args.getString("vi"),args.getString("vx"));
                IndexedDashCore.Track u=new IndexedDashCore.Track(Collections.singletonList(prefix+"audio.mp4"),64000,"mp4a.40.2",args.getString("ai"),args.getString("ax"));
                core=make.newInstance(v,u,12000L,(IndexedDashCore.Listener)(name,video,req,x,y,z)->{
                    DashCoreTrace t=trace.get();
                    if(t==null){if(TRACKS.contains(name))unbound.set(true);return;}
                    t.network(name,video,req,x,y,z);
                    if(TRACKS.contains(name))observed.add(name+":"+(video?"v":"a"));
                },gated,permit,false,0L,28);
                check(!core.optedIntoParallelExperiment(),"parallel activated");
                MidplayResumeCheck.field(PlayerActivity.class,"indexedDashCore").set(a,core);
                page=(PlayerActivity)a;
            }catch(Throwable t){fault.set(t);gate.countDown();}
            finally{created.countDown();}
        }
        private void bind(){
            try{
                if(!created.await(6000,TimeUnit.MILLISECONDS)||fault.get()!=null||page==null)throw new IllegalStateException("fixture owner");
                long end=SystemClock.elapsedRealtime()+1100;
                while(trace.get()==null&&SystemClock.elapsedRealtime()<end){
                    inst.runOnMainSync(()->{try{
                        if(MidplayResumeCheck.field(PlayerActivity.class,"indexedDashCore").get(page)==core){
                            DashCoreTrace t=(DashCoreTrace)MidplayResumeCheck.field(PlayerActivity.class,"dashCoreTrace").get(page);
                            if(t!=null)trace.compareAndSet(null,t);
                        }
                    }catch(Exception e){fault.set(e);}});
                    if(trace.get()==null)SystemClock.sleep(15);
                }
                check(trace.get()!=null,"DIAGNOSTIC_TRACE_NOT_BOUND");
            }catch(Throwable t){fault.compareAndSet(null,t);}finally{gate.countDown();}
        }
        void open(Application app)throws Exception{
            binder=new Thread(this::bind,"qa-dash-bind");binder.setDaemon(true);binder.start();
            app.registerActivityLifecycleCallbacks(this);
            try{
                Activity opened=inst.startActivitySync(new Intent(inst.getTargetContext(),PlayerActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("title","Synthetic DASH")
                        .putExtra("url",prefix+"video.mp4").putExtra("dashAudio",prefix+"audio.mp4").putExtra("durationMs",12000L));
                binder.join(2000);
                check(!binder.isAlive()&&fault.get()==null&&page==opened&&trace.get()!=null&&core!=null,"DIAGNOSTIC_TRACE_NOT_BOUND");
            }finally{app.unregisterActivityLifecycleCallbacks(this);}
        }
        void play()throws Exception{
            AtomicReference<Throwable> pressureFault=new AtomicReference<>();
            Thread pressure=new Thread(()->{
                try{for(int i=0;i<2100;i++)trace.get().network("qa_pressure",(i&1)==0,1000000000L+i,100000000000L,200000000000L,300000000000L);}
                catch(Throwable t){pressureFault.set(t);}
            },"qa-dash-pressure");
            pressure.setDaemon(true);pressure.start();long deadline=SystemClock.elapsedRealtime()+18000;
            Object nativeOwner=null;boolean rendered=false;MidplayResumeCheck.Sample stop=null;
            while(SystemClock.elapsedRealtime()<deadline){
                MidplayResumeCheck.Sample s=new MidplayResumeCheck.Sample(inst,page);
                check(!s.error,"EARLY_COMPLETION_NOT_REPRODUCED native_error");
                if(s.ready){
                    check(s.proxy==core&&s.player!=null,"wrong native/core owner");
                    if(nativeOwner==null)nativeOwner=s.player;
                    check(nativeOwner==s.player,"replacement");
                    if(s.rendered&&s.clock>=500)rendered=true;
                    if(rendered&&!s.playing&&(s.finished||s.paused)){stop=s;break;}
                }
                SystemClock.sleep(75);
            }
            pressure.join(2000);check(!pressure.isAlive()&&pressureFault.get()==null,"pressure incomplete");
            check(stop!=null&&stop.focus&&stop.position>=500&&stop.position<=10000,"EARLY_COMPLETION_NOT_REPRODUCED no in-range native stop");
            boolean[] same={false};
            inst.runOnMainSync(()->{try{same[0]=MidplayResumeCheck.field(PlayerActivity.class,"dashCoreTrace").get(page)==trace.get();}
                catch(Exception e){fault.set(e);}});
            check(same[0]&&fault.get()==null&&!unbound.get(),"DIAGNOSTIC_TRACE_LINKAGE_MISSING");
            for(String e:TRACKS)for(String t:Arrays.asList("v","a"))check(observed.contains(e+":"+t),"DIAGNOSTIC_TRACE_LINKAGE_MISSING "+e);
            stop.report(inst,"diagnostic-native-early");
            stage(inst,"EARLY_NATIVE_STOP sameCore=true rendered=true bothTracks=true");
        }
        @Override public void close()throws Exception{
            gate.countDown();
            if(page!=null){
                inst.runOnMainSync(page::finish);
                long end=SystemClock.elapsedRealtime()+4000;
                while(SystemClock.elapsedRealtime()<end){
                    boolean[] retired={false};
                    inst.runOnMainSync(()->{try{retired[0]=page.isDestroyed()
                                &&MidplayResumeCheck.field(PlayerActivity.class,"dashCoreTrace").get(page)==null
                                &&MidplayResumeCheck.field(PlayerActivity.class,"indexedDashCore").get(page)==null;}
                        catch(Exception e){fault.set(e);}});
                    if(retired[0])return;SystemClock.sleep(50);
                }
                if(core!=null)core.close();
                throw new AssertionError("actual page retirement unverified");
            }
            if(core!=null)core.close();
        }
        @Override public void onActivityStarted(Activity a){}
        @Override public void onActivityResumed(Activity a){}
        @Override public void onActivityPaused(Activity a){}
        @Override public void onActivityStopped(Activity a){}
        @Override public void onActivitySaveInstanceState(Activity a,Bundle b){}
        @Override public void onActivityDestroyed(Activity a){}
    }

    private static final class Hit{
        final int window;final Rect bounds;
        Hit(int w,Rect b){window=w;bounds=new Rect(b);}
        boolean same(Hit other){return other!=null&&window==other.window&&bounds.equals(other.bounds);}
    }
    private static Hit observeChooser(Instrumentation inst){
        AccessibilityNodeInfo root=inst.getUiAutomation().getRootInActiveWindow();if(root==null)return null;
        try{
            if(!root.refresh()||!root.isVisibleToUser()||!"android".contentEquals(root.getPackageName()==null?"":root.getPackageName()))return null;
            List<AccessibilityNodeInfo> titles=root.findAccessibilityNodeInfosByText("导出 DASH 诊断");
            boolean title=false;
            try{for(AccessibilityNodeInfo n:titles)if("导出 DASH 诊断".contentEquals(n.getText()==null?"":n.getText())&&n.isVisibleToUser()&&n.getWindowId()==root.getWindowId())title=true;}
            finally{for(AccessibilityNodeInfo n:titles)n.recycle();}
            if(!title)return null;
            List<AccessibilityNodeInfo> nodes=root.findAccessibilityNodeInfosByText(RECEIVER);
            Rect bounds=new Rect();root.getBoundsInScreen(bounds);Hit hit=null;
            try{
                for(AccessibilityNodeInfo n:nodes){
                    if(!RECEIVER.contentEquals(n.getText()==null?"":n.getText())||!n.isVisibleToUser()||!n.isEnabled()||n.getWindowId()!=root.getWindowId())continue;
                    AccessibilityNodeInfo owner=AccessibilityNodeInfo.obtain(n);Rect pt=new Rect();n.getBoundsInScreen(pt);
                    try{
                        while(owner!=null&&!owner.isClickable()){AccessibilityNodeInfo p=owner.getParent();owner.recycle();owner=p;}
                        Rect card=new Rect();if(owner==null||!owner.isEnabled()||!owner.isVisibleToUser()||owner.getWindowId()!=root.getWindowId())continue;
                        owner.getBoundsInScreen(card);
                        if(!pt.intersect(card)||!pt.intersect(bounds)||pt.width()<8||pt.height()<8)continue;
                        if(hit!=null)return null;hit=new Hit(root.getWindowId(),pt);
                    }finally{if(owner!=null)owner.recycle();}
                }
                return hit;
            }finally{for(AccessibilityNodeInfo n:nodes)n.recycle();}
        }finally{root.recycle();}
    }
    private static Hit chooser(Instrumentation inst,long ms){
        long end=SystemClock.elapsedRealtime()+ms;Hit last=null;
        while(SystemClock.elapsedRealtime()<end){Hit hit=observeChooser(inst);if(hit!=null&&hit.same(last))return hit;last=hit;SystemClock.sleep(100);}
        throw new AssertionError("exact owned system chooser recipient not visible");
    }

    @SuppressWarnings("unchecked")
    static String run(Instrumentation inst,Bundle args,OkHttpClient client,String prefix)throws Exception{
        Context ctx=inst.getTargetContext();SharedPreferences prefs=ctx.getSharedPreferences("default",Context.MODE_PRIVATE);
        check(Build.VERSION.SDK_INT==28&&APP.equals(ctx.getPackageName())&&("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                &&prefs.getLong("mid",0)==0&&prefs.getString(SharedPreferencesUtil.cookies,"").isEmpty(),"disposable API28 only");
        check(ctx.getPackageManager().getApplicationInfo(RECEIVER_PKG,0).uid!=android.os.Process.myUid(),"distinct receiver UID");
        SettingsEntryCheck.requireFreshOff(inst);
        File dir=DashCoreTrace.directory(ctx),live=new File(dir,DashCoreDiagnosticsLog.FILE_NAME);
        check(!live.exists()&&!new File(dir,"dash-export").exists(),"fresh report required");
        Map<String,?> prior=prefs.getAll();
        String[] keys={IjkBackend.DASH_KEY,IjkBackend.DASH_ENGINE_KEY,DashCoreTrace.KEY_DIAGNOSTICS,DashCoreTrace.KEY_PARALLEL,"player_display","player_codec",
                "privacy_mode","player_autolandscape","player_scale","player_loop","player_doubletap_seek"};
        AtomicReference<OkHttpClient> api=(AtomicReference<OkHttpClient>)MidplayResumeCheck.field(NetWorkUtil.class,"INSTANCE").get(null);
        OkHttpClient old=api.get();Activity page=null;
        CountDownLatch diskEntered=new CountDownLatch(1),release=new CountDownLatch(1);AtomicBoolean expired=new AtomicBoolean();
        try{
            api.set(new OkHttpClient.Builder().addInterceptor(chain->new Response.Builder().request(chain.request())
                    .protocol(Protocol.HTTP_1_1).code(200).message("offline synthetic")
                    .body(ResponseBody.create(MediaType.parse("application/json"),"{\"code\":-404}")).build()).build());
            check(prefs.edit().putBoolean("player_display",true).putBoolean("player_codec",false).putBoolean("privacy_mode",true)
                    .putBoolean("player_autolandscape",false).putBoolean("player_scale",true).putBoolean("player_loop",false)
                    .putBoolean("player_doubletap_seek",false).commit(),"fixture prefs");
            page=settings(inst);PlayerMoreSortTouch.tapLabel(inst,page,"启用 DASH 播放",null,null);
            PlayerMoreSortTouch.await(IjkBackend::useIndexedDash,5000,"actual indexed setting");
            PlayerMoreSortTouch.tapLabel(inst,page,"记录 DASH 诊断",null,null);
            PlayerMoreSortTouch.await(()->prefs.getBoolean(DashCoreTrace.KEY_DIAGNOSTICS,false),5000,"actual diagnostic setting");
            check(!prefs.getBoolean(DashCoreTrace.KEY_PARALLEL,false),"parallel active");
            Activity initial=page;inst.runOnMainSync(initial::finish);page=null;
            stage(inst,"SETTINGS actual=true indexed=true parallel=false diagnostics=true");
            ExecutorService disk=(ExecutorService)MidplayResumeCheck.field(DashCoreDiagnosticsLog.class,"DISK").get(null);
            disk.execute(()->{diskEntered.countDown();try{if(!release.await(80,TimeUnit.SECONDS))expired.set(true);}
                catch(InterruptedException e){Thread.currentThread().interrupt();expired.set(true);}});
            check(diskEntered.await(2,TimeUnit.SECONDS),"disk blocker");
            Owner owner=new Owner(inst,args,client,prefix);
            try(Owner actual=owner){actual.open((Application)ctx.getApplicationContext());actual.play();}
            DashCoreTrace actual=owner.trace.get();String actualId=id(actual);
            actual.network("qa_late",true,1,2,3,4);
            check(!expired.get()&&!live.exists(),"disk blockage not observed");
            page=settings(inst);PlayerMoreSortTouch.tapLabel(inst,page,"导出 DASH 诊断",null,null);
            Hit first=chooser(inst,8000);
            File[] slots=new File(dir,"dash-export").listFiles();
            check(slots!=null&&slots.length==1&&slots[0].getName().matches("snapshot-[0-9a-f-]{36}"),"one export snapshot required");
            File selected=new File(slots[0],DashCoreDiagnosticsLog.FILE_NAME);
            byte[] data=bytes(selected);verifyReport(data,actualId);String selectedSha=sha(data);
            // Explicit synthetic new generation only, not a fabricated native receipt.
            DashCoreTrace later=new DashCoreTrace(ctx);later.player("qa_new_generation",41,42,43);
            String laterId=id(later);release.countDown();long end=SystemClock.elapsedRealtime()+12000;String latest=null;
            while(SystemClock.elapsedRealtime()<end){
                if(live.isFile()){
                    byte[] raw=bytes(live);if(new String(raw,StandardCharsets.UTF_8).contains("=== session "+laterId+" ===")){latest=sha(raw);break;}
                }
                SystemClock.sleep(80);
            }
            check(latest!=null&&!latest.equals(selectedSha)&&selectedSha.equals(sha(bytes(selected)))&&!expired.get(),"selected snapshot mutable or later journal missing");
            Hit next=chooser(inst,4000);
            check(first.window==next.window&&next.same(observeChooser(inst)),"chooser changed");
            // The chooser is owned by the system, not the instrumented package.
            // Instrumentation.sendPointerSync is target-app-only. Use the existing
            // authorized UiAutomation connection for the same real touchscreen gesture.
            stage(inst,"CHOOSER_READY exactOwner=true exactRecipient=true immutable=true");
            final UiAutomation automation=inst.getUiAutomation();
            check(automation!=null,"chooser UiAutomation unavailable");
            ReceiverReceiptWait.requireEmpty(receiverLog(automation,1500));
            final long[] downTime={0L};
            VerifiedChooserTap.tap(()->next.same(observeChooser(inst)),action->{
                check(automation!=null,"chooser UiAutomation unavailable");
                if(action==MotionEvent.ACTION_DOWN)downTime[0]=SystemClock.uptimeMillis();
                MotionEvent event=MotionEvent.obtain(downTime[0],SystemClock.uptimeMillis(),action,
                        next.bounds.centerX(),next.bounds.centerY(),0);
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                try{return automation.injectInputEvent(event,true);}
                finally{event.recycle();}
            });
            stage(inst,"CHOOSER_TOUCH actual=true method=UiAutomation down=true up=true");
            stage(inst,"CHOOSER actual=true selectedBytes="+data.length+" selectedSha="+selectedSha+" laterSha="+latest);
            // Android finishes instrumentation by force-stopping the target, revoking
            // temporary URI grants from its provider. Keep it alive until the actual
            // independent UID completes the read; the shell driver re-verifies the receipt.
            ReceiverReceiptWait.await(ms->receiverLog(automation,ms),SystemClock::elapsedRealtime,
                    SystemClock::sleep,data.length,selectedSha);
            stage(inst,"RECEIVER_BEFORE_FINISH exactBytes=true exactDigest=true readonly=true distinctUid=true");
            return "DASH_EXPORT_APP_RECEIPT selectedBytes="+data.length+" selectedSha="+selectedSha+" laterSha="+latest;
        }finally{
            release.countDown();if(page!=null){Activity end=page;inst.runOnMainSync(end::finish);}api.set(old);
            SharedPreferences.Editor restore=prefs.edit();
            for(String key:keys){Object v=prior.get(key);if(v instanceof Boolean)restore.putBoolean(key,(Boolean)v);else if(v instanceof Integer)restore.putInt(key,(Integer)v);else restore.remove(key);}
            check(restore.commit(),"fixture prefs restore");
        }
    }
}

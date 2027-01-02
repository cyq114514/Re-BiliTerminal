package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.text.Layout;
import android.util.DisplayMetrics;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.io.BufferedOutputStream;
import java.security.DigestOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import org.json.*;
import static org.junit.Assert.*;

/** The framework runner (no ActivityScenario) checks the real 1.8x popup on each
 * older square AVD and its explicit logical-round mode. No real forum or login. */
final class HiwearLegacyAutomaticContract {
    private static final String AUTO = SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK;
    private static final String OK="hiwear_notice_success", FAIL="hiwear_notice_failure";
    private static final String READ="hiwear_notice_read", MINOR="hiwear_notice_minor";
    private final Instrumentation runner;
    private final Context context;
    private final String shape;
    private final boolean round;
    private final Field dialogField,managerHostField,managerPendingField,managerActiveField;
    private final WarningRecoveryGate warningRecovery=new WarningRecoveryGate();
    private final AtomicInteger calls=new AtomicInteger(), invalid=new AtomicInteger();
    static final class FeedGate {
        private final java.util.concurrent.CountDownLatch done=new java.util.concurrent.CountDownLatch(1);
        private volatile boolean rendered;
        void complete(boolean success){rendered=success;done.countDown();}
        void await(long millis)throws IOException{
            try{
                if(!done.await(millis,java.util.concurrent.TimeUnit.MILLISECONDS)||!rendered)
                    throw new IOException("offline recommendation not rendered");
            }catch(InterruptedException interrupted){
                Thread.currentThread().interrupt();
                throw new IOException("fixture interrupted",interrupted);
            }
        }
    }
    private final FeedGate feedGate=new FeedGate();
    private final AtomicBoolean feedRequested=new AtomicBoolean();
    private final DisplayMetrics physical=new DisplayMetrics();

    private HiwearLegacyAutomaticContract(Instrumentation r,String shape)throws Exception{
        runner=r;context=r.getTargetContext();this.shape=shape;round="round".equals(shape);
        dialogField=field(HiwearAnnouncementManager.class,"dialog");
        managerHostField=field(HiwearAnnouncementManager.class,"host");
        managerPendingField=field(HiwearAnnouncementManager.class,"pending");
        managerActiveField=field(HiwearAnnouncementManager.class,"active");
        ((WindowManager)context.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(physical);
    }
    static void run(Instrumentation r,String shape)throws Exception{
        assertTrue("fixed fixture shape","square".equals(shape)||"round".equals(shape));
        new HiwearLegacyAutomaticContract(r,shape).run();
    }
    private static Field field(Class<?> c,String name)throws Exception{
        Field f=c.getDeclaredField(name);f.setAccessible(true);return f;
    }
    private static JSONObject post(int id,String tier,String title)throws Exception{
        return new JSONObject().put("id",id).put("timestamp",id).put("position",id)
                .put("authorName","Qcumber100").put("content","【公告】"+title+"\n公告类型："+tier
                        +"\n测试正文，明确显示公告内容。\n公告编号：T"+id);
    }
    private static JSONObject scoped(int id,String tier,String title,String scope)throws Exception{
        JSONObject item=post(id,tier,title);
        return item.put("content",item.getString("content")+"\n【适用版本】"+scope);
    }
    private static Response response(Request request,String content){
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(ResponseBody.create(MediaType.parse("application/json"),content)).build();
    }
    private static String key(int i){
        return ","+android.util.Base64.encodeToString(("Qcumber100:T"+i).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP)+",";
    }
    private void main(Runnable work){OfflineFeedDeviceEvidence.main(work);}
    private Object managerField(Field f){
        try{return f.get(null);}
        catch(IllegalAccessException e){throw new AssertionError(e);}
    }
    private Dialog dialog(){return (Dialog)managerField(dialogField);}
    @SuppressWarnings("unchecked")
    private void run()throws Exception{
        assertTrue(BuildConfig.DEBUG&&("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                &&"com.RobinNotBad.BiliClient.re.test".equals(context.getPackageName()));
        assertTrue(Build.VERSION.SDK_INT==19||Build.VERSION.SDK_INT==21||Build.VERSION.SDK_INT==28);
        if(Build.VERSION.SDK_INT==19)assertTrue("actual 240x240 KitKat framebuffer",physical.widthPixels==240&&physical.heightPixels==240);
        SharedPreferences p=SharedPreferencesUtil.getSharedPreferences();
        assertTrue(p.getLong(SharedPreferencesUtil.mid,0L)==0L
                &&p.getString(SharedPreferencesUtil.cookies,"").isEmpty());
        // Connect before the first decor is attached. The API 28 in-process warning
        // path need not use UiAutomation; waiting for a valid accessibility ID
        // before connecting it would deadlock the window identity check.
        step("observer");
        assertNotNull("connected window observer",runner.getUiAutomation());
        try(HiwearWindowObserver observer=Build.VERSION.SDK_INT==28
                ?HiwearWindowObserver.open(runner.getUiAutomation()):null){
            exercise(p);
        }
    }
    @SuppressWarnings("unchecked")
    private void exercise(SharedPreferences p)throws Exception{
        Map<String,?> before=p.getAll();
        String[] keys={AUTO,OK,FAIL,READ,MINOR,"hiwear_notice_important",SharedPreferencesUtil.MENU_SORT,
                SharedPreferencesUtil.NEW_UI_DESIGN,SharedPreferencesUtil.QOOKIE_MENU_ENABLE,SharedPreferencesUtil.last_version,
                SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE,"menu_announcement","tutorial_ver_recommend","home_app_recommend",
                "home_app_recommend_sign",SharedPreferencesUtil.UPDATE_CHECK_ON_START,
                SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE,
                "dpi",ScreenProfile.KEY_ROUND_ENABLED,ScreenProfile.KEY_MODE};
        final boolean force=BiliTerminal.DPI_FORCE_CHANGE;
        JSONArray posts=new JSONArray().put(post(3,"次要公告","MINOR")).put(post(1,"重要公告","OLD"))
                .put(post(4,"未知","UNKNOWN")).put(scoped(2,"重要公告","LATEST","全版本"))
                // Both posts would win or contaminate the badges if scoping ran after routing.
                .put(scoped(5,"重要公告","FUTURE","99.0.0及以上"))
                .put(scoped(6,"次要公告","FUTURE MINOR","99.0.0及以上"));
        String payload=new JSONObject().put("result",true).put("totalPostNum",6).put("posts",posts).toString();
        Field anon=field(HiwearAnnouncementApi.class,"client"),busy=field(HiwearAnnouncementApi.class,"IN_FLIGHT");
        AtomicBoolean inFlight=(AtomicBoolean)busy.get(null);
        assertFalse("no previous forum request",inFlight.get());
        Object old=anon.get(null);
        AtomicReference<OkHttpClient> bili=(AtomicReference<OkHttpClient>)field(NetWorkUtil.class,"INSTANCE").get(null);
        OkHttpClient original=bili.getAndSet(new OkHttpClient.Builder().addInterceptor(c->{
            if("app.bilibili.com".equals(c.request().url().host())
                    &&"/x/v2/feed/index".equals(c.request().url().encodedPath()))feedRequested.set(true);
            return response(c.request(),"{\"code\":0,\"data\":{\"items\":[]}}");
        }).build());
        Activity page=null;Throwable primary=null;
        try{
            anon.set(null,new OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES).addInterceptor(c->{
                Request req=c.request();
                okio.Buffer body=new okio.Buffer();
                req.body().writeTo(body);
                try{
                    JSONObject q=new JSONObject(body.readUtf8()), args=q.getJSONObject("params");
                    if(!HiwearAnnouncementApi.ENDPOINT.equals(req.url().toString())
                            ||req.header("Cookie")!=null||req.header("Authorization")!=null
                            ||!"getThread".equals(q.getString("method"))||args.length()!=3
                            ||args.getLong("topicId")!=6087||args.getInt("startNum")!=1
                            ||args.getInt("lastNum")!=(calls.get()%2==0?1:6))
                        throw new IOException("not the fixed anonymous fixture request");
                }catch(Exception denied){invalid.incrementAndGet();throw new IOException("unexpected fixture request");}
                // The real resume still initiates the check. Sequence only the synthetic
                // metadata response, never dispatch to the manager or block the UI.
                if(calls.incrementAndGet()==3 && Build.VERSION.SDK_INT==21){
                    feedGate.await(15000);
                    if(c.call().isCanceled())throw new IOException("fixture canceled");
                }
                return response(req,payload);
            }).build());
            assertTrue(p.edit().remove(AUTO).remove(OK).remove(FAIL).remove(READ).remove(MINOR).remove("hiwear_notice_important")
                    .putString(SharedPreferencesUtil.MENU_SORT,"announcement").putBoolean("menu_announcement",true)
                    .putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN,true).putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE,false)
                    .putString(SharedPreferencesUtil.last_version,BuildConfig.VERSION_NAME)
                    .putInt(SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE,Integer.MAX_VALUE).putInt("tutorial_ver_recommend",999)
                    .putBoolean("home_app_recommend",true).putBoolean("home_app_recommend_sign",false)
                    .putBoolean(SharedPreferencesUtil.UPDATE_CHECK_ON_START,false)
                    .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,false)
                    .putBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE,false)
                    .putFloat("dpi",1.8f).putBoolean(ScreenProfile.KEY_ROUND_ENABLED,true)
                    .putString(ScreenProfile.KEY_MODE,shape).commit());
            assertFalse(p.contains(AUTO));
            main(()->BiliTerminal.DPI_FORCE_CHANGE=true);
            step("menu-open");
            page=open(MenuActivity.class);String[] dismiss=touch(page,"稍后","menu");
            assertEquals(2,calls.get());assertEquals(0,invalid.get());
            assertTrue(p.contains(OK)&&!p.contains(FAIL));assertFalse(p.contains(READ));
            assertEquals(key(2)+key(1),p.getString("hiwear_notice_important",""));
            assertEquals(key(3),p.getString(MINOR,""));badge(page,true,"later");
            step("menu-retire");
            receipt("menu",page,dismiss,2);retire(page);page=null;
            if(Build.VERSION.SDK_INT==21){
                // Reclaim the completed menu's frame buffers at a quiescent
                // boundary, before the next activity starts allocating frames.
                // Never collect during a title deadline or a pointer sequence.
                runner.waitForIdleSync();
                main(()->assertTrue(dialog()==null && managerField(managerHostField)==null
                        && managerField(managerActiveField)==null));
                assertFalse(inFlight.get());
                step("menu-collect");
                System.gc();
                step("menu-gc-returned");
                step("menu-prefs-start");
            }
            assertTrue(p.edit().remove(OK).commit());
            if(Build.VERSION.SDK_INT==21)step("menu-prefs-committed");
            step("recommend-open");
            page=open(RecommendActivity.class);String[] read=touch(page,"已读","recommend");
            assertEquals(4,calls.get());assertEquals(0,invalid.get());
            assertEquals(key(2),p.getString(READ,""));assertEquals(key(3),p.getString(MINOR,""));
            step("recommend-retire");
            receipt("recommend",page,read,4);retire(page);page=null;
            step("reopen");
            page=open(MenuActivity.class);
            step("reopen-badge");
            badge(page,true,"reopen");assertEquals(4,calls.get());
            step("disable");
            main(()->p.edit().putBoolean(AUTO,false).apply());
            step("disabled-badge");
            badge(page,true,"off");
            step("disabled-state");
            assertFalse(p.getBoolean(AUTO,true));
            main(() -> assertNull(dialog()));
            assertFalse(inFlight.get());
            assertEquals(key(1), p.getString("hiwear_notice_important",""));
            assertEquals(key(3), p.getString(MINOR,""));
            assertEquals(key(2),p.getString(READ,""));assertEquals(4,calls.get());assertEquals(0,invalid.get());
            step("disabled-owner");
            OfflineFeedDeviceEvidence.requireOwnedWindow(runner,page);
            status("HIWEAR_AUTO_OFF "+shape+"-180 requests=4 read=1 badge=1 popup=0 active=0");
            step("off-reported");
        }catch(Throwable failure){
            primary=failure;
            feedGate.complete(false);
            try{saveFailure(page);}catch(Throwable unavailable){failure.addSuppressed(unavailable);}
            rethrow(failure);
        }finally{
            // The test owns all operations and fixture values. Always retire
            // before restoring the independent anonymous and Bili clients.
            try{
                try{main(()->p.edit().putBoolean(AUTO,false).apply());retire(page);}
                finally{
                    long end=SystemClock.uptimeMillis()+5000;
                    while(inFlight.get()&&SystemClock.uptimeMillis()<end)SystemClock.sleep(50);
                    assertFalse("retire old transport before restoring fixture",inFlight.get());
                    SharedPreferences.Editor restore=p.edit();
                    for(String k:keys){
                        Object v=before.get(k);if(v==null)restore.remove(k);
                        else if(v instanceof String)restore.putString(k,(String)v);
                        else if(v instanceof Boolean)restore.putBoolean(k,(Boolean)v);
                        else if(v instanceof Integer)restore.putInt(k,(Integer)v);
                        else if(v instanceof Long)restore.putLong(k,(Long)v);
                        else if(v instanceof Float)restore.putFloat(k,(Float)v);
                        else throw new AssertionError("unexpected fixture preference type");
                    }
                    assertTrue(restore.commit());
                    main(()->BiliTerminal.DPI_FORCE_CHANGE=force);
                    anon.set(null,old);bili.set(original);
                }
            }catch(Throwable cleanup){if(primary!=null)primary.addSuppressed(cleanup);else rethrow(cleanup);}
        }
    }
    private static void rethrow(Throwable t)throws Exception{
        if(t instanceof Exception)throw (Exception)t;
        if(t instanceof Error)throw (Error)t;
        throw new AssertionError(t);
    }
    private void saveFailure(Activity page)throws Exception{
        Owned[] o={null};main(()->o[0]=observed());
        if(o[0]!=null){if(!exactActive(o[0]))return;}
        else{if(page==null)return;OfflineFeedDeviceEvidence.requireOwnedWindow(runner,page);}
        Bitmap shot=runner.getUiAutomation().takeScreenshot();
        if(shot==null)return;
        try{
            if(o[0]!=null){if(!exactActive(o[0]))return;}
            else OfflineFeedDeviceEvidence.requireOwnedWindow(runner,page);
            if(shot.getWidth()==physical.widthPixels&&shot.getHeight()==physical.heightPixels)save("run","failure",shot);
        }finally{shot.recycle();}
    }
    private Activity open(Class<? extends Activity> cls){
        Activity a=runner.startActivitySync(new Intent(context,cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        assertNotNull(a);
        main(()->{
            ScreenProfile.Profile p=ScreenProfile.current(a);
            assertFalse("legacy lane is a native square device",p.deviceRound);
            assertEquals(round,p.roundUi);
            // ScreenProfile can conservatively clamp to system-bar content.
            // The real screenshot and pointer bounds still use the framebuffer.
            assertTrue(p.widthPx>0&&p.widthPx<=physical.widthPixels
                    &&p.heightPx>0&&p.heightPx<=physical.heightPixels);
            assertEquals((int)(physical.density*160*1.8f),a.getResources().getDisplayMetrics().densityDpi);
        });
        return a;
    }
    private void step(String phase){
        if(Build.VERSION.SDK_INT==21)android.util.Log.i("HiwearAutoStep",shape+" "+phase);
    }
    private void retire(Activity a){
        if(a==null)return;
        // Activity destruction alone precedes removal of the old decor. Do
        // not start the next host or restore display state while still attached.
        View[] decor={null};
        main(()->{decor[0]=a.getWindow().getDecorView();a.finish();});
        assertTrue("actual activity and decor retired",OfflineFeedDeviceEvidence.await(5000,
                ()->a.isDestroyed()&&!decor[0].isAttachedToWindow()&&decor[0].getWindowToken()==null));
    }
    private void badge(Activity a,boolean shown,String phase){
        OfflineFeedDeviceEvidence.requireOwnedWindow(runner,a);
        RecyclerView grid=a.findViewById(R.id.menu_grid);
        assertNotNull(grid);
        assertTrue("layout settled",OfflineFeedDeviceEvidence.await(3000,
                ()->!grid.hasPendingAdapterUpdates()&&!grid.isLayoutRequested()));
        // Keep the original main-thread measurement, but report its failure from
        // this named method so D8 lambda renaming cannot hide the exact source.
        String[] unsafe={null};
        main(()->{
            assertTrue(grid.isShown());TextView value=null;
            for(int i=0;i<grid.getChildCount();i++){
                View item=grid.getChildAt(i);TextView label=item.findViewById(R.id.menu_label);
                if(label!=null&&"公告".contentEquals(label.getText())){
                    assertNull("single announcement menu item",value);value=item.findViewById(R.id.menu_badge);
                }
            }
            assertNotNull("real announcement badge",value);
            assertEquals(shown?View.VISIBLE:View.GONE,value.getVisibility());
            if(shown){assertTrue("1".contentEquals(value.getText()));
                Rect actual=new Rect();
                boolean visible=OfflineFeedDeviceEvidence.screenBounds(value,actual);
                if(!visible||!safe(actual)){
                    // Preserve the actual safety assertion. These bounded fields
                    // distinguish framebuffer vs resource/window coordinates,
                    // clipping, and whether a legitimate scroll could help.
                    String detail="HIWEAR_AUTO_BADGE_UNAVAILABLE";
                    try{
                        ScreenProfile.Profile p=ScreenProfile.current(a);
                        int[] root=new int[2],at=new int[2];
                        grid.getRootView().getLocationOnScreen(root);value.getLocationOnScreen(at);
                        Rect viewport=new Rect();OfflineFeedDeviceEvidence.screenBounds(grid,viewport);
                        boolean transformed=false;
                        for(View v=value;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null)
                            transformed|=!v.getMatrix().isIdentity();
                        String depth=visible?Integer.toString((int)Math.ceil(RoundGeometry.maxCornerDepth(actual,
                                physical.widthPixels/2,physical.heightPixels/2,
                                RoundGeometry.radius(physical.widthPixels,physical.heightPixels)-2))):"na";
                        detail="HIWEAR_AUTO_BADGE "+shape+" "+phase+" physical="+physical.widthPixels+","+physical.heightPixels
                                +" profile="+p.widthPx+","+p.heightPx+" origin="+root[0]+","+root[1]
                                +" viewport="+rect(viewport)+" padding="+grid.getPaddingLeft()+","+grid.getPaddingTop()
                                +","+grid.getPaddingRight()+","+grid.getPaddingBottom()
                                +" badgeAt="+at[0]+","+at[1]+" badgeSize="+value.getWidth()+","+value.getHeight()
                                +" visible="+(visible?1:0)+" bounds="+rect(actual)+" depth="+depth
                                +" transformed="+(transformed?1:0)+" scroll="+(grid.canScrollVertically(-1)?1:0)+","
                                +(grid.canScrollVertically(1)?1:0);
                    }catch(RuntimeException ignored){/* do not replace the original assertion */}
                    unsafe[0]=detail;
                }}
        });
        if(unsafe[0]!=null)throw new AssertionError(unsafe[0]);
    }

    private boolean safe(Rect r){
        if(r.isEmpty()||r.left<0||r.top<0||r.right>physical.widthPixels||r.bottom>physical.heightPixels)return false;
        return !round||RoundGeometry.maxCornerDepth(r,physical.widthPixels/2,physical.heightPixels/2,
                RoundGeometry.radius(physical.widthPixels,physical.heightPixels)-2)<=0f;
    }
    private Rect viewport(View view){
        Rect bounds=new Rect(),frame=new Rect();
        if(!OfflineFeedDeviceEvidence.screenBounds(view,bounds))return new Rect();
        view.getRootView().getWindowVisibleDisplayFrame(frame);
        if(!bounds.intersect(frame)||!bounds.intersect(0,0,physical.widthPixels,physical.heightPixels))return new Rect();
        return bounds;
    }
    private TextView exact(View v,String label){
        if(v instanceof TextView&&label.contentEquals(((TextView)v).getText()))return (TextView)v;
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){
            TextView found=exact(g.getChildAt(i),label);if(found!=null)return found;}}
        return null;
    }
    private static final class Owned{
        final Dialog dialog;final View root;final IBinder token;final int window;
        Owned(Dialog d,View r,IBinder t,int id){dialog=d;root=r;token=t;window=id;}
        boolean same(Owned o){return o!=null&&dialog==o.dialog&&root==o.root&&token==o.token&&window==o.window;}
    }
    // BEGIN PURE API28 WARNING RECOVERY GUARD
    static final class WarningRecoveryGate{
        private boolean acknowledged;
        private int probes;
        private long nextProbe;
        static boolean eligible(int sdk,boolean noOwned,boolean noShown,boolean intendedHost,
                                boolean alive,boolean attached,boolean focused){
            return sdk==28&&noOwned&&noShown&&intendedHost&&alive&&attached&&!focused;
        }
        boolean ready(long now,long deadline){return !acknowledged&&now<deadline&&now>=nextProbe;}
        boolean begin(long now,long deadline){
            if(!ready(now,deadline))return false;
            probes++;nextProbe=now+250;return true;
        }
        void completed(boolean exactMatch){if(exactMatch)acknowledged=true;}
        int probes(){return probes;}
        boolean acknowledged(){return acknowledged;}
    }
    // END PURE API28 WARNING RECOVERY GUARD

    /** Counters for the first 15s title predicate only, never a success witness.
     * Stages are ordered: polls, present, focus, windowId, message, layout,
     * matrix, viewport, size, ink, glyph, active, frameOwner, frame. */
    private static final class TitleProbe{
        // One original API21 recommendation sample, never an acceptance input.
        RejectedTitle rejected;
        int[] geometry;
        final int[] count=new int[14];
        long area=0;
        final Rect shown=new Rect(),scroll=new Rect();
        int bestCoverage=0,bestContrast=0,lastCoverage=0,lastContrast=0,lastWindow=-1;
        boolean late=false;
        // Last same-poll state only: host(0none/1expected/2other), pending,
        // active, dialog(0none/1allocated/2showing), focus, alive, attached,
        // enabled, success, failure, accepted/invalid request counts.
        final int[] state=new int[12];
        void hit(int stage){count[stage]++;}
        String control="", originBracket="";
        int[] beforeOrigin, afterOrigin;
        int originAttempts;
        void score(double[] s,OfflineFeedDeviceEvidence.EntryTarget reference,
                   OfflineFeedDeviceEvidence.EntryTarget current,Bitmap frame){
            // Floor the pair from the same sampled frame: a near miss
            // must not be reported as meeting either real threshold.
            int cov=(int)Math.floor(Math.max(0,Math.min(1,s[0]))*1000);
            int contrast=(int)Math.floor(Math.max(0,Math.min(255,s[1])));
            lastCoverage=cov;lastContrast=contrast;
            if(cov>bestCoverage||(cov==bestCoverage&&contrast>bestContrast)){
                bestCoverage=cov;bestContrast=contrast;
                control="";
                originBracket="";
                rejected=null;
                if(reference!=null&&(s[0]<.45||s[1]<20)){
                    try{rejected=RejectedTitle.capture(frame,current,count[13],lastWindow,cov,contrast,geometry);}
                    catch(RuntimeException|OutOfMemoryError ignored){/* optional, no replacement sample */}
                    if(rejected!=null&&beforeOrigin!=null&&afterOrigin!=null){
                        try{originBracket=" originBracket="+count[13]+","+lastWindow+";"+
                                numbers(beforeOrigin)+";"+numbers(afterOrigin);}
                        catch(RuntimeException|OutOfMemoryError ignored){/* red-only optional evidence */}
                    }
                }
                // Red-only paired control on the very same rejected compositor frame.
                // Never relocate or search for ink. Keep only the previously accepted
                // synthetic Menu mask, not a Bitmap or any text from the window.
                if(reference!=null&&(s[0]<.45||s[1]<20)
                        &&reference.title.left==current.title.left&&reference.title.top==current.title.top
                        &&current.title.contains(reference.crop)){
                    boolean same=reference.crop.equals(current.crop)
                            &&java.util.Arrays.equals(reference.mask,current.mask);
                    double[] ref=same?s:reference.score(frame);
                    control=" menuControl="+count[13]+","+(same?1:0)+","
                            +(int)Math.floor(Math.max(0,Math.min(1,ref[0]))*1000)+","
                            +(int)Math.floor(Math.max(0,Math.min(255,ref[1])));
                }
            }
        }
        void lateFrame(){
            // A qualifying frame returned only after the deadline is not
            // a witness. Preserve the actual paired score for red diagnosis.
            late=true;control="";originBracket="";bestCoverage=lastCoverage;bestContrast=lastContrast;
        }
        private static String numbers(int[] a){
            StringBuilder out=new StringBuilder();
            for(int n:a){if(out.length()>0)out.append(',');out.append(n);}
            return out.toString();
        }
        String values(){
            return "counts="+numbers(count)+" window="+lastWindow+" area="+area+" shown="+rect(shown)+" scroll="+rect(scroll)
                    +" score="+bestCoverage+","+bestContrast+" late="+(late?1:0)+" state="+numbers(state);
        }
    }
    /** Passive snapshot taken on the same main-thread poll. No request, no
     * forced manager present, no private text or account values are read. */
    private void recordTitleState(Activity page,TitleProbe proof){
        Object host=managerField(managerHostField);
        Dialog raw=dialog();
        SharedPreferences prefs=SharedPreferencesUtil.getSharedPreferences();
        int[] s=proof.state;
        s[0]=host==null?0:host==page?1:2;
        s[1]=managerField(managerPendingField)==null?0:1;
        s[2]=managerField(managerActiveField)==null?0:1;
        s[3]=raw==null?0:raw.isShowing()?2:1;
        s[4]=page.hasWindowFocus()?1:0;
        s[5]=!page.isFinishing()&&!page.isDestroyed()?1:0;
        View decor=page.getWindow()==null?null:page.getWindow().peekDecorView();
        s[6]=decor!=null&&decor.isAttachedToWindow()?1:0;
        s[7]=prefs.getBoolean(AUTO,true)?1:0;
        s[8]=prefs.contains(OK)?1:0;
        s[9]=prefs.contains(FAIL)?1:0;
        s[10]=calls.get();s[11]=invalid.get();
    }
    private Owned observed(){return observed(null);}
    private Owned observed(TitleProbe proof){
        Dialog d=dialog();if(d==null||!d.isShowing()||d.getWindow()==null)return null;
        if(proof!=null)proof.hit(1);
        View root=d.getWindow().getDecorView();IBinder t=root.getWindowToken();
        if(t==null||!root.hasWindowFocus()||!root.isAttachedToWindow()||!root.isShown())return null;
        if(proof!=null)proof.hit(2);
        AccessibilityNodeInfo node=root.createAccessibilityNodeInfo();
        if(node==null)return null;
        try{
            if(proof!=null)proof.lastWindow=node.getWindowId();
            if(node.getWindowId()<0)return null;
            if(proof!=null)proof.hit(3);
            return new Owned(d,root,t,node.getWindowId());
        }
        finally{node.recycle();}
    }
    private boolean exactActive(Owned o){
        return exactActive(o,null,false);
    }
    private boolean exactActive(Owned o,TitleProbe origin,boolean after){
        if(o==null)return false;
        AccessibilityNodeInfo active=runner.getUiAutomation().getRootInActiveWindow();
        if(active==null)return false;
        Rect activeBounds=null;
        try{
            if(!active.isVisibleToUser()||active.getWindowId()!=o.window
                    ||active.getPackageName()==null||!context.getPackageName().contentEquals(active.getPackageName()))return false;
            if(origin!=null){
                try{activeBounds=new Rect();active.getBoundsInScreen(activeBounds);}
                catch(RuntimeException|OutOfMemoryError ignored){activeBounds=null;}
            }
        }finally{active.recycle();}
        final Rect nativeBounds=activeBounds;
        Owned[] again={null};main(()->{
            again[0]=observed();
            if(origin!=null&&nativeBounds!=null&&!nativeBounds.isEmpty()&&o.same(again[0])){
                try{
                    int[] snapshot=titleOrigin(o,nativeBounds);
                    if(after)origin.afterOrigin=snapshot;else origin.beforeOrigin=snapshot;
                }catch(RuntimeException|OutOfMemoryError ignored){/* optional diagnostic only */}
            }
        });return o.same(again[0]);
    }
    // Existing same-owner main-thread read, no new screenshot, accessibility
    // query, window lookup, input or wait. No coordinates feed the gate.
    private int[] titleOrigin(Owned o,Rect activeBounds){
        View message=o.root.findViewById(R.id.dialog_message);
        if(message==null||!message.isAttachedToWindow()||message.getWindowToken()!=o.token)return null;
        int[] rs=new int[2],rw=new int[2],ms=new int[2],mw=new int[2];
        o.root.getLocationOnScreen(rs);o.root.getLocationInWindow(rw);
        message.getLocationOnScreen(ms);message.getLocationInWindow(mw);
        Rect raw=new Rect(),visible=new Rect();
        if(!message.getGlobalVisibleRect(raw)||raw.isEmpty())return null;
        o.root.getWindowVisibleDisplayFrame(visible);
        if(visible.isEmpty())return null;
        return new int[]{rs[0],rs[1],rw[0],rw[1],ms[0],ms[1],mw[0],mw[1],
                raw.left,raw.top,raw.right,raw.bottom,visible.left,visible.top,visible.right,visible.bottom,
                activeBounds.left,activeBounds.top,activeBounds.right,activeBounds.bottom};
    }
    static int titleRows(int height,int top,int bottom){
        if(height<8||top<=0||bottom>=height||bottom-top<4)return 0;
        return Math.min(height,Math.max(8,bottom+3));
    }
    private OfflineFeedDeviceEvidence.EntryTarget titleGlyph(Owned o,TitleProbe proof){
        TextView message=o.root.findViewById(R.id.dialog_message);
        if(message==null||!message.isAttachedToWindow()||message.getWindowToken()!=o.token
                ||!message.getText().toString().startsWith("LATEST\n"))return null;
        proof.hit(4);
        Layout layout=message.getLayout();
        if(layout==null||layout.getLineCount()<1||layout.getEllipsisCount(0)!=0||!"LATEST".equals(
                layout.getText().subSequence(0,layout.getLineEnd(0)).toString().trim()))return null;
        proof.hit(5);
        for(View v=message;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null)
            if(!v.getMatrix().isIdentity())return null;
        proof.hit(6);
        View container=o.root.findViewById(R.id.dialog_scroll);
        Rect shown=viewport(message),scroll=viewport(container);
        proof.shown.set(shown);proof.scroll.set(scroll);
        if(shown.isEmpty()||!shown.intersect(scroll))return null;
        proof.hit(7);
        final int margin=3,w=message.getWidth()+2*margin,h=message.getHeight()+2*margin;
        proof.area=Math.max(proof.area,(long)w*h);
        if(w<8||h<8||(long)w*h>200000)return null;
        proof.hit(8);
        int[] origin=new int[2];message.getLocationOnScreen(origin);origin[0]-=margin;origin[1]-=margin;
        int padTop=message.getTotalPaddingTop(),scrollY=message.getScrollY();
        int topOffset=margin+padTop-scrollY;
        // completeImeLineInk reads only [top,bottom). Preserve the original
        // full-layout limits, coordinates and guard rows. Do not allocate a
        // bitmap and int[] for unrelated body lines on every compositor poll.
        int top=topOffset+layout.getLineTop(0),bottom=topOffset+layout.getLineBottom(0);
        int rows=titleRows(h,top,bottom);
        if(rows==0)return null;
        Bitmap template=Bitmap.createBitmap(w,rows,Bitmap.Config.ARGB_8888);
        try{
            Canvas canvas=new Canvas(template);
            int padLeft=message.getCompoundPaddingLeft(),scrollX=message.getScrollX();
            canvas.translate(margin+padLeft-scrollX,topOffset);
            layout.draw(canvas);
            int[] alpha=new int[w*rows];template.getPixels(alpha,0,w,0,0,w,rows);
            for(int i=0;i<alpha.length;i++)alpha[i]>>>=24;
            int[] b=HiwearAccountVisualEvidence.completeImeLineInk(alpha,w,rows,top,bottom,origin[0],origin[1],
                    shown.left,shown.top,shown.right,shown.bottom,scroll.left,scroll.top,scroll.right,scroll.bottom,
                    physical.widthPixels,physical.heightPixels,false,round);
            if(b==null)return null;
            proof.hit(9);
            Rect ink=new Rect(origin[0]+b[0],origin[1]+b[1],origin[0]+b[2],origin[1]+b[3]),crop=new Rect(ink);
            crop.inset(-2,-2);
            if(!crop.intersect(shown)||!crop.intersect(origin[0],origin[1]+top,origin[0]+w,origin[1]+bottom))return null;
            int[] mask=new int[crop.width()*crop.height()];
            for(int y=0;y<crop.height();y++)for(int x=0;x<crop.width();x++)
                mask[y*crop.width()+x]=alpha[(crop.top-origin[1]+y)*w+crop.left-origin[0]+x];
            proof.hit(10);
            if(acceptedMenu!=null){
                proof.geometry=null;
                try{
                    // Same UI poll as this mask. Keep the original, unclipped
                    // message viewport as well as the container's visible bounds.
                    Rect v=proof.shown;
                    proof.geometry=new int[]{origin[0]+margin,origin[1]+margin,padLeft,padTop,
                            scrollX,scrollY,container.getScrollY(),origin[1]+top,origin[1]+bottom,
                            ink.left,ink.top,ink.right,ink.bottom,v.left,v.top,v.right,v.bottom,
                            scroll.left,scroll.top,scroll.right,scroll.bottom};
                }catch(RuntimeException|OutOfMemoryError ignored){/* retain no partial geometry */}
            }
            return new OfflineFeedDeviceEvidence.EntryTarget(shown,shown,ink,crop,mask);
        }finally{template.recycle();}
    }
    private OfflineFeedDeviceEvidence.EntryTarget buttonGlyph(Activity a,Owned o,String label){
        TextView button=exact(o.root,label);
        if(button==null||!button.isClickable()||!button.isEnabled()||button.getWindowToken()!=o.token)return null;
        OfflineFeedDeviceEvidence.EntryTarget glyph=OfflineFeedDeviceEvidence.completeOwnedTextGlyph(a,o.root,button,viewport(button));
        return glyph!=null&&safe(glyph.ink)?glyph:null;
    }
    // BEGIN REJECTED TITLE PAIR
    // Only the already-scored crop plus a fixed 16px context border. No new
    // capture, owner query, displacement search or full-frame retention.
    private static final class RejectedTitle {
        private static final int BORDER=16;
        final int[] metadata,mask,pixels;
        private RejectedTitle(int[] metadata,int[] mask,int[] pixels){
            this.metadata=metadata;this.mask=mask;this.pixels=pixels;
        }
        static RejectedTitle capture(Bitmap frame,OfflineFeedDeviceEvidence.EntryTarget target,
                int sample,int window,int coverage,int contrast,int[] geometry){
            if(geometry==null||geometry.length!=21)return null;
            Rect r=target.crop;
            int w=r.width(),h=r.height();
            if(frame.getWidth()!=480||frame.getHeight()!=800||w<1||h<1||w>192||h>80
                    ||r.left<BORDER||r.top<BORDER||r.right>480-BORDER||r.bottom>800-BORDER
                    ||target.mask.length!=w*h||sample<1||window<0)return null;
            int stride=w+2*BORDER,rows=h+2*BORDER;
            int[] pixels=new int[stride*rows];
            frame.getPixels(pixels,0,stride,r.left-BORDER,r.top-BORDER,stride,rows);
            int[] meta=java.util.Arrays.copyOf(new int[]{sample,window,coverage,contrast,r.left,r.top,w,h},29);
            System.arraycopy(geometry,0,meta,8,21);
            return new RejectedTitle(meta,target.mask.clone(),pixels);
        }
        int window(){return metadata[1];}
        void save(File files,String shape)throws Exception{
            File dir=new File(files,"hiwear-auto");
            File out=new File(dir,"hiwear-auto-"+shape+"-180-rejected.bin");
            if(!dir.isDirectory()||!out.createNewFile())return;
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(DigestOutputStream sink=new DigestOutputStream(new BufferedOutputStream(new FileOutputStream(out)),digest);
                java.io.DataOutputStream data=new java.io.DataOutputStream(sink)){
                data.writeInt(0x52454a31);
                data.writeInt("square".equals(shape)?0:1);
                for(int v:metadata)data.writeInt(v);
                for(int v:mask)data.writeByte(v);
                for(int v:pixels)data.writeInt(v);
                sink.on(false);
                data.write(digest.digest());
            }
        }
    }
    // END REJECTED TITLE PAIR
    private OfflineFeedDeviceEvidence.EntryTarget acceptedMenu;
    // Fixed-size references from the already-accepted Menu screenshot, not a new capture.
    private int[] menuBefore,menuAfter;
    private String menuTitleSha;
    private int menuWindow=-1;
    private boolean squareOriginCase(){
        return Build.VERSION.SDK_INT==21&&!round&&physical.widthPixels==480&&physical.heightPixels==800;
    }
    private String menuOrigin(TitleProbe proof){
        if(!squareOriginCase()||proof.originBracket.isEmpty()||proof.rejected==null
                ||menuBefore==null||menuAfter==null||menuTitleSha==null
                ||menuWindow<0||menuWindow==proof.rejected.window())return "";
        try{return " menuOrigin="+menuWindow+","+menuTitleSha+";"+TitleProbe.numbers(menuBefore)
                +";"+TitleProbe.numbers(menuAfter);}
        catch(RuntimeException|OutOfMemoryError ignored){return "";}
    }
    private Bitmap realFrame(Owned o,OfflineFeedDeviceEvidence.EntryTarget glyph){
        return realFrame(o,glyph,null);
    }
    private Bitmap realFrame(Owned o,OfflineFeedDeviceEvidence.EntryTarget glyph,TitleProbe proof){
        // For API21 round keep the prior Recommend-only probe. For 480x800 API21
        // square compare accepted Menu with rejected Recommend. At most six per
        // title phase, only during the two existing same-owner reads.
        // The original score, ownership and title deadline remain authoritative.
        TitleProbe origin=proof!=null&&Build.VERSION.SDK_INT==21
                &&((acceptedMenu!=null&&round)||squareOriginCase())
                &&proof.originAttempts<6?proof:null;
        if(origin!=null)origin.originAttempts++;
        if(proof!=null){proof.beforeOrigin=null;proof.afterOrigin=null;}
        if(!exactActive(o,origin,false))return null;
        if(proof!=null)proof.hit(12);
        Bitmap frame=runner.getUiAutomation().takeScreenshot();
        if(frame==null)return null;
        if(frame.getWidth()!=physical.widthPixels||frame.getHeight()!=physical.heightPixels||!exactActive(o,origin,true)){
            frame.recycle();return null;
        }
        double[] score=glyph.score(frame);
        if(proof!=null){proof.hit(13);proof.score(score,acceptedMenu,glyph,frame);}
        if(score[0]<.45||score[1]<20){frame.recycle();return null;}
        return frame;
    }
    private String[] touch(Activity a,String label,String phase)throws Exception{
        step(phase+"-title");
        final long titleDeadline=SystemClock.uptimeMillis()+15000;
        if(Build.VERSION.SDK_INT==21 && a instanceof RecommendActivity){
            RecommendActivity feed=(RecommendActivity)a;
            // The feed and the announcement both start in the same cold Activity.
            // Keep this witness inside the original title budget.
            assertTrue("offline feed displayed before announcement response",
                    OfflineFeedDeviceEvidence.await(Math.max(0,titleDeadline-SystemClock.uptimeMillis()),
                            ()->feedRequested.get() && !feed.isDestroyed() && !feed.isFinishing()
                                    && feed.hasWindowFocus() && feed.emptyView!=null && feed.emptyView.isShown()
                                    && feed.emptyView.isLaidOut() && feed.emptyView.getHeight()>0
                                    && "暂无推荐内容\n下拉刷新重试".contentEquals(feed.emptyView.getText())
                                    && dialog()==null && managerField(managerHostField)==feed));
            assertTrue("feed inside title deadline",SystemClock.uptimeMillis()<titleDeadline);
            step("recommend-feed");
            feedGate.complete(true);
        }
        long end=titleDeadline;
        Owned[] owner={null};OfflineFeedDeviceEvidence.EntryTarget[] glyph={null};
        String titleSha=null,firstSha=null,hitSha=null,titleInk=null,touchInk=null;int x=0,y=0,window=-1,strokes=0;
        TitleProbe titleProof=new TitleProbe();
        int beforeProbes=warningRecovery.probes();
        boolean beforeAck=warningRecovery.acknowledged();
        while(SystemClock.uptimeMillis()<titleDeadline){
            titleProof.hit(0);
            main(()->{
                owner[0]=observed(titleProof);
                glyph[0]=owner[0]==null?null:titleGlyph(owner[0],titleProof);
                recordTitleState(a,titleProof);
            });
            if(SystemClock.uptimeMillis()>=titleDeadline)break;
            int[] state=titleProof.state;
            // Same exact, test-APK-only API28 warning recovery already used
            // by the legacy manual/account acceptance. The actual Menu/
            // Recommend focus callback, not the test, must present pending.
            // No extra sleep or extension to the original 15s title deadline.
            if(WarningRecoveryGate.eligible(Build.VERSION.SDK_INT,owner[0]==null,state[3]!=2,
                    state[0]==1,state[5]==1,state[6]==1,state[4]==1)
                    &&warningRecovery.begin(SystemClock.uptimeMillis(),titleDeadline)){
                warningRecovery.completed(Api28DebugWarning.acknowledge(runner));
            }
            if(SystemClock.uptimeMillis()>=titleDeadline)break;
            if(glyph[0]!=null&&exactActive(owner[0])){
                if(SystemClock.uptimeMillis()>=titleDeadline)break;
                titleProof.hit(11);
                Owned o=owner[0];OfflineFeedDeviceEvidence.EntryTarget g=glyph[0];
                Bitmap shot=realFrame(o,g,titleProof);
                if(shot!=null){
                    try{
                        if(SystemClock.uptimeMillis()>=titleDeadline){titleProof.lateFrame();break;}
                        titleSha=save(phase,"title",shot);titleInk=rect(g.ink);
                        if(Build.VERSION.SDK_INT==21&&"menu".equals(phase)){
                            acceptedMenu=g;
                            if(squareOriginCase()&&titleProof.beforeOrigin!=null&&titleProof.afterOrigin!=null){
                                menuBefore=titleProof.beforeOrigin;menuAfter=titleProof.afterOrigin;
                                menuWindow=o.window;menuTitleSha=titleSha;
                            }
                        }
                    }finally{shot.recycle();}
                    break;
                }
            }else if(owner[0]!=null&&strokes<2&&exactActive(owner[0])){
                Owned o=owner[0];int[] offset={0};
                main(()->offset[0]=((ScrollView)o.root.findViewById(R.id.dialog_scroll)).getScrollY());
                if(offset[0]>0&&SystemClock.uptimeMillis()<titleDeadline){swipe(o,false);strokes++;}
            }
            long remaining=titleDeadline-SystemClock.uptimeMillis();
            if(remaining>0)SystemClock.sleep(Math.min(80,remaining));
        }
        int warningAck=!beforeAck&&warningRecovery.acknowledged()?1:0;
        int warningProbes=warningRecovery.probes()-beforeProbes;
        if(titleSha==null){
            if(!titleProof.late&&titleProof.rejected!=null){
                try{titleProof.rejected.save(context.getFilesDir(),shape);}
                catch(Exception|OutOfMemoryError ignored){/* preserve original title failure */}
            }
            throw new AssertionError("HIWEAR_AUTO_TITLE "+shape+" "+phase
                +" physical="+physical.widthPixels+","+physical.heightPixels+" "+titleProof.values()
                +" warning="+warningAck+","+warningProbes+titleProof.control+titleProof.originBracket+menuOrigin(titleProof));
        }
        step(phase+"-button");
        Owned fixed=owner[0];
        end=SystemClock.uptimeMillis()+20000;
        while(SystemClock.uptimeMillis()<end){
            main(()->{owner[0]=observed();glyph[0]=fixed.same(owner[0])?buttonGlyph(a,fixed,label):null;});
            assertTrue("same original modal owner",fixed.same(owner[0]));
            OfflineFeedDeviceEvidence.EntryTarget g=glyph[0];
            if(g!=null){
                Bitmap shot=realFrame(fixed,g);
                if(shot!=null){
                    try{
                        SystemClock.sleep(120);
                        main(()->glyph[0]=buttonGlyph(a,fixed,label));
                        if(!g.same(glyph[0])||!exactActive(fixed))continue;
                        Bitmap second=realFrame(fixed,g);
                        if(second==null)continue;
                        try{
                            firstSha=save(phase,"touch-first",shot);
                            hitSha=save(phase,"touch",second);touchInk=rect(g.ink);x=g.x;y=g.y;window=fixed.window;
                        }finally{second.recycle();}
                        break;
                    }finally{shot.recycle();}
                }
            }else if(strokes<6){swipe(fixed,true);strokes++;}
            SystemClock.sleep(80);
        }
        assertNotNull("actual complete clickable label in the same compositor",hitSha);
        assertTrue("same native modal at pointer",exactActive(fixed));
        step(phase+"-tap");
        long down=SystemClock.uptimeMillis();event(down,MotionEvent.ACTION_DOWN,x,y);
        SystemClock.sleep(60);
        assertTrue("original modal still owns pointer before UP",exactActive(fixed));
        event(down,MotionEvent.ACTION_UP,x,y);
        assertTrue("one physical touch closed that modal only",
                OfflineFeedDeviceEvidence.await(3000,()->dialog()==null&&!fixed.dialog.isShowing()));
        try{OfflineFeedDeviceEvidence.requireOwnedWindow(runner,a);}
        catch(AssertionError missing){
            String detail;
            try{
                detail=returnState(a,fixed,phase);
            }catch(Throwable diagnostic){
                if(diagnostic!=missing)missing.addSuppressed(diagnostic);
                throw missing;
            }
            throw new AssertionError(detail,missing);
        }
        step(phase+"-after");
        Bitmap after=runner.getUiAutomation().takeScreenshot();
        assertNotNull(after);String afterSha;
        try{assertEquals(physical.widthPixels,after.getWidth());assertEquals(physical.heightPixels,after.getHeight());
            OfflineFeedDeviceEvidence.requireOwnedWindow(runner,a);afterSha=save(phase,"after",after);}
        finally{after.recycle();}
        return new String[]{Integer.toString(window),Integer.toString(x),Integer.toString(y),Integer.toString(strokes),
                titleSha,firstSha,hitSha,afterSha,titleInk,touchInk,
                Integer.toString(warningAck),Integer.toString(warningProbes)};
    }
    private String returnState(Activity a,Owned fixed,String phase){
        // Failure-only snapshot, never a second attempt to pass the gate.
        int[] state=new int[4];
        main(()->{
            View decor=a.getWindow().getDecorView();
            state[0]=a.hasWindowFocus()?1:0;
            state[1]=!a.isFinishing()&&!a.isDestroyed()?1:0;
            state[2]=decor.isAttachedToWindow()&&decor.isShown()?1:0;
            state[3]=dialog()==null?0:1;
        });
        AccessibilityNodeInfo active=runner.getUiAutomation().getRootInActiveWindow();
        int kind=0;
        if(active!=null)try{
            kind=active.getPackageName()==null||!context.getPackageName().contentEquals(active.getPackageName())
                    ?1:active.getWindowId()==fixed.window?2:active.isVisibleToUser()?4:3;
        }finally{active.recycle();}
        return "HIWEAR_AUTO_RETURN "+shape+" "+phase+" host="+state[0]+","+state[1]+","
                +state[2]+","+state[3]+" root="+kind;
    }
    private void swipe(Owned o,boolean forward){
        Rect[] box={null};int[] current={-1};
        main(()->{
            ScrollView scroll=o.root.findViewById(R.id.dialog_scroll);box[0]=viewport(scroll);current[0]=scroll.getScrollY();
            assertTrue("actual vertical scroll available",scroll.getChildCount()==1
                    &&(forward?scroll.getChildAt(0).getHeight()>scroll.getHeight()-scroll.getPaddingTop()-scroll.getPaddingBottom()+current[0]
                    :current[0]>0));
        });
        Rect b=box[0];int x=b.centerX(),top=b.top+3,bottom=b.bottom-3;
        while(top<bottom&&!safe(new Rect(x-2,top-1,x+3,top+2)))top++;
        while(top<bottom&&!safe(new Rect(x-2,bottom-1,x+3,bottom+2)))bottom--;
        int slop=ViewConfiguration.get(context).getScaledTouchSlop();
        assertTrue("safe real scroll distance",bottom-top>slop+6&&exactActive(o));
        int start=forward?bottom:top,finish=forward?top:bottom,first=start+(forward?-1:1)*(slop+1);
        long down=SystemClock.uptimeMillis();event(down,MotionEvent.ACTION_DOWN,x,start);
        SystemClock.sleep(30);event(down,MotionEvent.ACTION_MOVE,x,first);
        for(int i=1;i<=4;i++){SystemClock.sleep(30);event(down,MotionEvent.ACTION_MOVE,x,first+(finish-first)*i/4);}
        assertTrue("same modal still owns scroll",exactActive(o));event(down,MotionEvent.ACTION_UP,x,finish);
        assertTrue("actual scroll offset changed in requested direction",OfflineFeedDeviceEvidence.await(1500,
                ()->o.same(observed())&&(forward?((ScrollView)o.root.findViewById(R.id.dialog_scroll)).getScrollY()>current[0]
                    :((ScrollView)o.root.findViewById(R.id.dialog_scroll)).getScrollY()<current[0])));
    }
    private void event(long down,int action,int x,int y){
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);try{runner.sendPointerSync(e);}finally{e.recycle();}
    }
    private String save(String phase,String kind,Bitmap frame)throws Exception{
        // Hash the original PNG bytes before encoding. Keep only bounded
        // stream buffers instead of raw PNG + its copy + a full Base64 array.
        File dir=new File(context.getFilesDir(),"hiwear-auto");
        assertTrue(dir.isDirectory()||dir.mkdirs());
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        File file=new File(dir,"hiwear-auto-"+shape+"-180-"+phase+"-"+kind+".png.b64");
        try(FileOutputStream out=new FileOutputStream(file);
            DigestOutputStream png=new DigestOutputStream(new BufferedOutputStream(
                    new android.util.Base64OutputStream(out,android.util.Base64.NO_WRAP),8192),digest)){
            assertTrue(frame.compress(Bitmap.CompressFormat.PNG,100,png));
        }
        StringBuilder sha=new StringBuilder(64);
        for(byte b:digest.digest())sha.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));
        return sha.toString();
    }
    private static String rect(Rect r){return r.left+","+r.top+","+r.right+","+r.bottom;}
    private void receipt(String phase,Activity host,String[] evidence,int requests){
        status("HIWEAR_AUTO "+shape+"-180 "+phase+" w="+physical.widthPixels+" h="+physical.heightPixels
                +" physicalDpi="+physical.densityDpi+" dpi="+host.getResources().getDisplayMetrics().densityDpi
                +" native=0 logical="+(round?1:0)+" window="+evidence[0]+" x="+evidence[1]+" y="+evidence[2]
                +" strokes="+evidence[3]+" title="+evidence[4]+" first="+evidence[5]+" touch="+evidence[6]+" after="+evidence[7]
                +" titleInk="+evidence[8]+" touchInk="+evidence[9]+" requests="+requests
                +" warningAck="+evidence[10]+" warningProbes="+evidence[11]);
    }
    private void status(String line){Bundle b=new Bundle();b.putString("stream","\n"+line+"\n");runner.sendStatus(0,b);}
}

package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementActivity;
import com.RobinNotBad.BiliClient.activity.settings.AboutActivity;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.CookieJar;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

/** Actual UI contract, usable by both AndroidJUnitRunner and legacy framework instrumentation. */
final class HiwearManualAnnouncementContract {
    private static final MediaType JSON = MediaType.parse("application/json");
    private static final String HEAD = "公告 · FIXTURE_READ_ONLY";
    private static final String END = "最后更新：FIXTURE_END";
    private static final String BODY;
    static {
        StringBuilder text = new StringBuilder("【公告】FIXTURE_READ_ONLY\n【公告状态】有效\n");
        // Long enough that a real touch scroll still has room after one crown step
        // (a single axis step on a phone can be hundreds of pixels at 1.0x/1.8x).
        for (int i = 0; i < 96; i++) text.append("第").append(i).append("行公开测试内容。\n");
        text.append("公告编号：FIXTURE-1\n最后更新：FIXTURE_END");
        BODY = text.toString();
    }

    private final Instrumentation runner;
    private final Context context;
    private final AtomicInteger reads = new AtomicInteger();
    private final AtomicInteger responseCode = new AtomicInteger(200);
    private final AtomicBoolean hold = new AtomicBoolean(false);
    private final CountDownLatch inFlight = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final java.util.List<String> receipts=new java.util.ArrayList<>();
    private String caseTag,markerPaintDiagnostic="not attempted";
    private final StringBuilder bottomDrags = new StringBuilder();
    private Activity about;
    private Activity page;
    // Dalvik can reuse an identity hash once a retired Activity is collected.
    // Keep the exact frame owner alive until the final restoration probes.
    private Activity firstPage;
    private Instrumentation.ActivityMonitor monitor;
    private final java.util.ArrayDeque<String> backTrace=new java.util.ArrayDeque<>();
    private Activity diagnosticResumed;
    private boolean backAttempted,backDiagnosticRegistered;
    // Six bits: about/page focused, about/page resumed, about/page finishing.
    // -1 means no sample; the values are observations, never test evidence.
    private int backBefore=-1, backAfter=-1, backFailure=-1;
    private String backPhase="before-back";
    private final Application.ActivityLifecycleCallbacks backLifecycle=new Application.ActivityLifecycleCallbacks() {
        private void event(Activity a,String kind) {
            if(a==about||a==page)try{backNote("lifecycle "+kind+" "+activityState(a));}
            catch(Throwable unavailable){backNote("lifecycle "+kind+" unavailable="+unavailable.getClass().getSimpleName());}
        }
        @Override public void onActivityCreated(Activity a,Bundle state){}
        @Override public void onActivityStarted(Activity a){event(a,"started");}
        @Override public void onActivityResumed(Activity a){diagnosticResumed=a;event(a,"resumed");}
        @Override public void onActivityPaused(Activity a){event(a,"paused");if(diagnosticResumed==a)diagnosticResumed=null;}
        @Override public void onActivityStopped(Activity a){event(a,"stopped");}
        @Override public void onActivityDestroyed(Activity a){event(a,"destroyed");if(diagnosticResumed==a)diagnosticResumed=null;}
        @Override public void onActivitySaveInstanceState(Activity a,Bundle b){}
    };

    HiwearManualAnnouncementContract(Instrumentation runner) {
        this.runner = runner;
        this.context = runner.getTargetContext();
    }

    static void run(Instrumentation runner, float scale, String shape) throws Exception {
        new HiwearManualAnnouncementContract(runner).exercise(scale, shape);
    }

    private void exercise(float scale, String shape) throws Exception {
        caseTag=shape+"-"+Math.round(scale*100);
        SharedPreferences prefs = context.getSharedPreferences("default", 0);
        require(com.RobinNotBad.BiliClient.BuildConfig.DEBUG
                && "com.RobinNotBad.BiliClient.re.test".equals(context.getPackageName())
                && ("goldfish".equals(android.os.Build.HARDWARE)||"ranchu".equals(android.os.Build.HARDWARE)),
                "isolated debug emulator only");
        require(prefs.getLong("mid",0L)==0L
                && prefs.getString(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.cookies,"").isEmpty(),
                "signed-out only");
        final String beforeMinor = prefs.getString("hiwear_notice_minor",null);
        final String beforeImportant = prefs.getString("hiwear_notice_important",null);
        final boolean hadScale = prefs.contains("dpi"), hadRound = prefs.contains("player_ui_round"),
                hadShape = prefs.contains("round_ui_mode"), hadRotary = prefs.contains("ui_rotatory_enable");
        final float beforeScale = prefs.getFloat("dpi", 1f);
        final float physicalDensity = runner.getContext().getResources().getDisplayMetrics().density;
        final boolean beforeEnabled = prefs.getBoolean("player_ui_round", false);
        final String beforeShape = prefs.getString("round_ui_mode", "auto");
        final boolean beforeRotary = prefs.getBoolean("ui_rotatory_enable", true);
        final boolean originalForce=BiliTerminal.DPI_FORCE_CHANGE;
        final int originalConfig=context.getResources().getConfiguration().densityDpi;
        final int originalMetrics=context.getResources().getDisplayMetrics().densityDpi;
        DensityWitness initialDensity=null,rebuilt=null,ordinary=null;
        Throwable failure=null;
        Application application=(Application)context.getApplicationContext();
        Field field = HiwearAnnouncementApi.class.getDeclaredField("client");
        field.setAccessible(true);
        Object oldClient = field.get(null);
        Field netField = NetWorkUtil.class.getDeclaredField("INSTANCE");
        netField.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> net = (AtomicReference<OkHttpClient>) netField.get(null);
        OkHttpClient oldNet = net.get();
        Field busy = HiwearAnnouncementApi.class.getDeclaredField("IN_FLIGHT");
        busy.setAccessible(true);
        AtomicBoolean busyFlag = (AtomicBoolean) busy.get(null);
        OkHttpClient synthetic = new OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false).followSslRedirects(false).addInterceptor(chain -> {
            require(HiwearAnnouncementApi.ENDPOINT.equals(chain.request().url().toString()), "unexpected endpoint");
            require(chain.request().header("Cookie") == null
                    && chain.request().header("Authorization") == null, "unexpected account header");
            Buffer bytes = new Buffer();
            chain.request().body().writeTo(bytes);
            String payload = bytes.readUtf8();
            try {
                JSONObject req = new JSONObject(payload);
                JSONObject arguments = req.getJSONObject("params");
                require("getThread".equals(req.getString("method")) && arguments.length() == 3,
                        "only anonymous thread read");
            } catch (Exception bad) { throw new IOException(bad); }
            reads.incrementAndGet();
            if (hold.get()) {
                inFlight.countDown();
                try {
                    if (!release.await(8, TimeUnit.SECONDS)) throw new IOException("fixture hold timeout");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            int code = responseCode.get();
            String json = "{\"result\":true,\"totalPostNum\":1,\"posts\":[{\"id\":1,\"authorName\":\"Qcumber100\","
                    + "\"timestamp\":1,\"position\":1,\"content\":" + JSONObject.quote(BODY) + "}]}";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message("synthetic").body(ResponseBody.create(JSON, json)).build();
        }).build();
        try {
            try{onMain(()->application.registerActivityLifecycleCallbacks(backLifecycle));backDiagnosticRegistered=true;}
            catch(Throwable unavailable){backNote("registration unavailable="+unavailable.getClass().getSimpleName());}
            field.set(null, synthetic);
            // About's existing developer-avatar requests are unrelated: deny them locally for this test.
            net.set(new OkHttpClient.Builder().addInterceptor(chain -> new Response.Builder()
                    .request(chain.request()).protocol(Protocol.HTTP_1_1).code(503).message("offline fixture")
                    .body(ResponseBody.create(JSON, "{}")).build()).build());
            initialDensity=densityProbe();
            require(initialDensity.metrics==(int)(physicalDensity*160*beforeScale)
                    && initialDensity.config==initialDensity.metrics && reads.get()==0,"baseline fitted activity");
            require(prefs.edit().putFloat("dpi", scale).putBoolean("player_ui_round", true)
                    .putString("round_ui_mode", shape).putBoolean("ui_rotatory_enable", true).commit(),
                    "display settings");
            onMain(() -> BiliTerminal.DPI_FORCE_CHANGE = true);
            monitor = runner.addMonitor(HiwearAnnouncementActivity.class.getName(), null, false);
            about = runner.startActivitySync(new Intent(context, AboutActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            int entryId = context.getResources().getIdentifier("hiwear_announcement_entry", "id", context.getPackageName());
            require(entryId != 0, "negative control: old About has no manual announcement entry");
            View entry = awaitView(about, entryId);
            require(reads.get() == 0, "About must not make an announcement request");
            awaitStableView(about, entry);
            tap(about, entry, "entry");
            firstPage = page = runner.waitForMonitorWithTimeout(monitor, 10000L);
            require(page != null, "manual entry must open announcement page");
            runner.waitForIdleSync();
            require(!page.isFinishing(), "manual page must remain visible");
            awaitOwnedWindow(page);
            onMain(() -> {
                if(Build.VERSION.SDK_INT>=21 && page.getPackageManager().hasSystemFeature("android.hardware.type.watch")){
                    require(!android.view.WindowManager.LayoutParams.mayUseInputMethod(page.getWindow().getAttributes().flags),
                            "read-only Wear announcement must not target the keyboard");
                }
                require(ScreenProfile.isRoundUi(page) == "round".equals(shape), "actual selected layout");
                float observed = page.getResources().getDisplayMetrics().density;
                require(Math.abs(observed - physicalDensity * scale) <= physicalDensity * scale * .025f,
                        "actual scaled display context: " + observed + " physical " + physicalDensity);
            });
            require(reads.get() == 0, "opening page must not fetch");
            View button = awaitView(page, R.id.hiwear_announcement_load);
            tap(page, button, "before");
            waitForText(page, HEAD, END);
            require(reads.get() == 1, "one explicit request for a one-page response");
            onMain(() -> {
                TextView text = page.findViewById(R.id.hiwear_announcement_body);
                require(text.getUrls().length == 0, "no executable links");
                require(text.getText().toString().contains("论坛作者：Qcumber100"), "actual author visible");
            });
            captureMarker(page,"loaded",HEAD);
            int initial=scrollY(page);
            onMain(() -> sendRotary(page));
            SystemClock.sleep(200);
            require(scrollY(page)>initial,"actual crown scroll advanced");
            int crown=scrollY(page);
            physicalScroll(page,Math.max(32,viewport(page).height()/2));
            int touched = scrollY(page);
            require(touched>crown,"actual touch scroll advanced");
            bottomDrags.append(crown).append(',').append(touched).append(';');
            onMain(()->{
                TextView text=page.findViewById(R.id.hiwear_announcement_body);
                android.text.Layout layout=text.getLayout();
                require(layout.getLineEnd(layout.getLineCount()-1)==text.getText().length(),"no omitted body text");
                for(int i=0;i<layout.getLineCount();i++){
                    require(layout.getEllipsisCount(i)==0&&layout.getLineLeft(i)>=-1
                            &&layout.getLineRight(i)<=layout.getWidth()+1,"body line horizontally complete");
                }
            });
            captureMarker(page,"bottom",END);
            require(scrollY(page)>crown,"physical scroll reached final marker");

            responseCode.set(403);
            tap(page,button,null);
            waitForText(page,"公告加载失败");
            require(reads.get()==2,"HTTP denial must not automatically retry");

            responseCode.set(200);
            hold.set(true);
            tap(page, button, null);
            require(inFlight.await(5, TimeUnit.SECONDS), "held request reached transport");
            backAttempted=true;
            backObserve("held-before-single-system-back",false);
            sendSingleBack();
            backObserve("held-system-back-returned",false);
            runner.waitForIdleSync();
            backObserve("held-idle",false);
            release.countDown();
            long deadline = SystemClock.uptimeMillis() + 10000;
            while (busyFlag.get() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(40);
            require(!busyFlag.get(), "retired request must release global load slot");
            backObserve("held-await-original-about",false);
            awaitOwnedWindow(about);
            backObserve("held-original-about-witnessed",false);
            require(page.isFinishing()||page.isDestroyed(),"actual back closed first announcement");
            retire(page);
            require(reads.get() == 3, "dismissal must not start more requests");
            // Reopening is a separate explicit user action; old callback must not carry across pages.
            runner.removeMonitor(monitor);
            monitor = runner.addMonitor(HiwearAnnouncementActivity.class.getName(), null, false);
            hold.set(false);
            tap(about, entry, null);
            Activity reopened = runner.waitForMonitorWithTimeout(monitor, 10000L);
            require(reopened != null && reopened != page, "new manual page");
            page = reopened;
            SystemClock.sleep(250);
            awaitOwnedWindow(page);
            waitForText(page, "仅在点击加载时联网");
            require(reads.get() == 3, "no lifecycle-driven refetch on reentry");
            tap(page, awaitView(page, R.id.hiwear_announcement_load), null);
            waitForText(page, HEAD, END);
            require(reads.get() == 4, "new explicit load succeeded after cancellation");
            backObserve("second-before-single-system-back",false);
            sendSingleBack();
            backObserve("second-system-back-returned",false);
            runner.waitForIdleSync();
            backObserve("second-await-original-about",false);
            awaitOwnedWindow(about);
            backObserve("second-original-about-witnessed",false);
            require(page.isFinishing()||page.isDestroyed(),"actual second back closed announcement");
            retire(page);
        } catch (Exception | AssertionError t) {
            failure=t;
            if(!backAttempted)emitBoundedFailure(t);
            if(backAttempted)saveBackFailure(t);
            throw t;
        } finally {
            if(backDiagnosticRegistered)try{onMain(()->application.unregisterActivityLifecycleCallbacks(backLifecycle));}
            catch(Throwable unavailable){if(failure!=null)failure.addSuppressed(unavailable);}
            release.countDown();
            try {
                if(monitor!=null)runner.removeMonitor(monitor);
                try{retire(page);}finally{retire(about);}
                long until=SystemClock.uptimeMillis()+10000;
                while(busyFlag.get()&&SystemClock.uptimeMillis()<until)SystemClock.sleep(50);
                require(!busyFlag.get(),"fixture request retired before restoring client");
            } catch(Exception|AssertionError cleanup) {
                if(failure!=null)failure.addSuppressed(cleanup);
                else {failure=cleanup;throw cleanup;}
            } finally {
                try {
                    SharedPreferences.Editor restore=prefs.edit();
                    restore.putString("hiwear_notice_minor",beforeMinor);
                    restore.putString("hiwear_notice_important",beforeImportant);
                    if(hadScale)restore.putFloat("dpi",beforeScale);else restore.remove("dpi");
                    if(hadRound)restore.putBoolean("player_ui_round",beforeEnabled);else restore.remove("player_ui_round");
                    if(hadShape)restore.putString("round_ui_mode",beforeShape);else restore.remove("round_ui_mode");
                    if(hadRotary)restore.putBoolean("ui_rotatory_enable",beforeRotary);else restore.remove("ui_rotatory_enable");
                    require(restore.commit(),"preferences restored");
                    try{
                        onMain(()->{
                            BiliTerminal.DPI_FORCE_CHANGE=true;
                            int actual=BiliTerminal.getFitDisplayContext(context).getResources().getDisplayMetrics().densityDpi;
                            require(actual==(int)(physicalDensity*160*beforeScale),"restored fitted context");
                        });
                        if(initialDensity!=null)rebuilt=densityProbe();
                    }finally{onMain(()->BiliTerminal.DPI_FORCE_CHANGE=originalForce);}
                    if(initialDensity!=null){
                        ordinary=densityProbe();
                        require(rebuilt.matches(initialDensity)&&ordinary.matches(initialDensity)
                                &&rebuilt.activity!=ordinary.activity,"two real density restoration probes");
                        require(context.getResources().getConfiguration().densityDpi==originalConfig
                                &&context.getResources().getDisplayMetrics().densityDpi==originalMetrics
                                &&BiliTerminal.DPI_FORCE_CHANGE==originalForce,"original context/metrics/force restored");
                    }
                }catch(Exception|AssertionError cleanup){
                    if(failure!=null)failure.addSuppressed(cleanup);else throw cleanup;
                }finally{
                    onMain(()->BiliTerminal.DPI_FORCE_CHANGE=originalForce);
                    field.set(null,oldClient);net.set(oldNet);
                }
            }
        }
        require(initialDensity!=null&&rebuilt!=null&&ordinary!=null&&reads.get()==4,"complete restored fixture");
        require(firstPage!=null && firstPage!=page && firstPage!=initialDensity.activity
                && firstPage!=rebuilt.activity && firstPage!=ordinary.activity,
                "announcement and density probes must have distinct owners");
        writeReceipts("HIWEAR_MANUAL "+caseTag+" reads="+reads.get()+" explicit=true denial=true retired=true touch=true crown=true"
                +" density="+initialDensity.metrics+" owners="+System.identityHashCode(initialDensity.activity)+","
                +System.identityHashCode(rebuilt.activity)+","+System.identityHashCode(ordinary.activity)+" restored=true");
    }

    /** Diagnostic only: record monotonic pre-cleanup ownership and lifecycle,
     * never emit or certify a successful return or change the single Back route. */
    private synchronized void backNote(String line) {
        if(backTrace.size()>=64)backTrace.removeFirst();
        backTrace.addLast(SystemClock.uptimeMillis()+" "+line);
    }

    private String activityState(Activity a) {
        if(a==null)return "none";
        View decor=a.getWindow().getDecorView();
        int id=-1;
        if(decor.isAttachedToWindow()){
            android.view.accessibility.AccessibilityNodeInfo info=decor.createAccessibilityNodeInfo();
            if(info!=null)try{id=info.getWindowId();}finally{info.recycle();}
        }
        return (a==about?"about":a==page?"announcement":"other-own")+
                " activity="+System.identityHashCode(a)+" decor="+System.identityHashCode(decor)+
                " token="+(decor.getWindowToken()==null?0:System.identityHashCode(decor.getWindowToken()))+
                " window="+id+" focused="+a.hasWindowFocus()+" attached="+decor.isAttachedToWindow()+
                " shown="+decor.isShown()+" finishing="+a.isFinishing()+" destroyed="+a.isDestroyed()+
                " changingConfig="+a.isChangingConfigurations();
    }

    private void sendSingleBack() {
        // Inject one physical key sequence with a shared down time, including on Wear.
        long down=SystemClock.uptimeMillis();
        int keyboard=android.view.KeyCharacterMap.VIRTUAL_KEYBOARD;
        runner.sendKeySync(new KeyEvent(down,down,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_BACK,
                0,0,keyboard,0,0,InputDevice.SOURCE_KEYBOARD));
        runner.sendKeySync(new KeyEvent(down,SystemClock.uptimeMillis(),KeyEvent.ACTION_UP,KeyEvent.KEYCODE_BACK,
                0,0,keyboard,0,0,InputDevice.SOURCE_KEYBOARD));
    }

    private void backObserve(String phase,boolean fullRegistry) {
        try{
            if(!fullRegistry)backPhase=phase;
            onMain(()->{
                int bits=(about!=null&&about.hasWindowFocus()?1:0)|(page!=null&&page.hasWindowFocus()?2:0)
                        |(about!=null&&diagnosticResumed==about?4:0)|(page!=null&&diagnosticResumed==page?8:0)
                        |(about!=null&&about.isFinishing()?16:0)|(page!=null&&page.isFinishing()?32:0);
                if(phase.endsWith("before-single-system-back")){backBefore=bits;backAfter=-1;}
                if(phase.endsWith("system-back-returned"))backAfter=bits;
                if(fullRegistry)backFailure=bits;
                backNote(phase+" resumed="+activityState(diagnosticResumed)+" original="+activityState(about)+
                        " page="+activityState(page)+" backDisabled="+context.getSharedPreferences("default",0).getBoolean("back_disable",false)+
                        " keyBindingEnabled="+context.getSharedPreferences("default",0).getBoolean(
                                com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.REFIX_KEY_BINDING_ENABLE,false));
            });
            android.view.accessibility.AccessibilityNodeInfo root=runner.getUiAutomation().getRootInActiveWindow();
            if(root==null)backNote(phase+" activeRoot=absent");
            else try{
                boolean refreshed=root.refresh();CharSequence pkg=root.getPackageName();
                backNote(phase+" activeRoot="+root.getWindowId()+" refreshed="+refreshed+" own="+
                        (pkg!=null&&context.getPackageName().contentEquals(pkg))+" visible="+root.isVisibleToUser());
            }finally{root.recycle();}
            if(fullRegistry&&Build.VERSION.SDK_INT>=21)backNote(phase+" "+Api21.diagnostic(runner,context.getPackageName()));
        }catch(Throwable unavailable){backNote(phase+" observationUnavailable="+unavailable.getClass().getSimpleName());}
    }

    private void emitBoundedFailure(Throwable t) {
        // Emit fixed numeric diagnostics only. Never log a message, username,
        // URL, window title or raw sidecar, nor send a successful test result.
        try{
            int line=0,caller=0;
            for(StackTraceElement frame:t.getStackTrace()){
                if(frame.getClassName().equals(HiwearManualAnnouncementContract.class.getName())){
                    int n=frame.getLineNumber();
                    if(n>0&&n<=4096){if(line==0)line=n;else{caller=n;break;}}
                }
            }
            Bundle b=new Bundle();
            b.putString("hiwear_boundary","v1 "+caseTag+" "+backPhase+" "+line+" "+caller+
                    " "+backBefore+" "+backAfter+" "+backFailure);
            runner.sendStatus(2,b); // IN_PROGRESS, never a test-finished/pass status
        }catch(RuntimeException ignored){/* best-effort only, do not replace t */}
    }

    private void saveBackFailure(Throwable failure) {
        // This is deliberately called BEFORE release/retire/restoration in finally.
        // No extra sleep, no additional Back or relaunch, no foreign window capture.
        backObserve("first-failure-before-cleanup",true);
        emitBoundedFailure(failure);
        try{
            File dir=new File(context.getFilesDir(),"hiwear-manual");
            if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("back diagnostic dir");
            StringBuilder raw=new StringBuilder("HIWEAR_BACK_DIAGNOSTIC_ONLY schema=1 tag="+caseTag+"\n");
            synchronized(this){for(String entry:backTrace)raw.append(entry).append('\n');}
            try(FileOutputStream out=new FileOutputStream(new File(dir,"hiwear-"+caseTag+"-back-diagnostics.txt"))){
                out.write(raw.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        }catch(Throwable unavailable){failure.addSuppressed(unavailable);}
    }

    private static void sendRotary(Activity activity) {
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, -2f);
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
        try { require(activity.dispatchGenericMotionEvent(event), "crown event consumed"); }
        finally { event.recycle(); }
    }

    private static final class DensityWitness {
        final Activity activity;
        final int config, metrics, appConfig, appMetrics, globalConfig, globalMetrics;
        final float scaled, appScaled, globalScaled;
        DensityWitness(Activity a) {
            activity = a;
            android.content.res.Resources local=a.getResources(), app=a.getApplicationContext().getResources(),
                    global=BiliTerminal.context.getResources();
            config=local.getConfiguration().densityDpi; metrics=local.getDisplayMetrics().densityDpi;
            appConfig=app.getConfiguration().densityDpi; appMetrics=app.getDisplayMetrics().densityDpi;
            globalConfig=global.getConfiguration().densityDpi; globalMetrics=global.getDisplayMetrics().densityDpi;
            scaled=local.getDisplayMetrics().scaledDensity; appScaled=app.getDisplayMetrics().scaledDensity;
            globalScaled=global.getDisplayMetrics().scaledDensity;
        }
        boolean matches(DensityWitness before) {
            return activity!=before.activity && config==before.config && metrics==before.metrics
                    && appConfig==before.appConfig && appMetrics==before.appMetrics
                    && globalConfig==before.globalConfig && globalMetrics==before.globalMetrics
                    && Math.abs(scaled-before.scaled)<.001f && Math.abs(appScaled-before.appScaled)<.001f
                    && Math.abs(globalScaled-before.globalScaled)<.001f;
        }
    }
    private DensityWitness densityProbe() {
        Activity probe = runner.startActivitySync(new Intent(context, HiwearAnnouncementActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            awaitView(probe, R.id.hiwear_announcement_load);
            awaitOwnedWindow(probe);
            DensityWitness[] result = new DensityWitness[1];
            onMain(() -> result[0] = new DensityWitness(probe));
            return result[0];
        } finally { retire(probe); }
    }
    private void retire(Activity activity) {
        if (activity == null) return;
        onMain(() -> { if (!activity.isDestroyed() && !activity.isFinishing()) activity.finish(); });
        // API 29 has taken 10 seconds from PAUSED to DESTROYED under load.
        long deadline=SystemClock.uptimeMillis()+15000;
        while (SystemClock.uptimeMillis()<deadline) {
            boolean[] retired={false};
            onMain(() -> retired[0]=activity.isDestroyed() && !activity.getWindow().getDecorView().isAttachedToWindow());
            if (retired[0]) return;
            SystemClock.sleep(70);
        }
        throw new AssertionError("fixture activity did not retire: " + activity.getClass().getSimpleName());
    }

    private int decorWindow(Activity activity) {
        int[] local={-1};
        onMain(() -> {
            View decor=activity.getWindow().getDecorView();
            if(!activity.hasWindowFocus() || activity.isDestroyed() || activity.isFinishing()
                    || !decor.isAttachedToWindow() || !decor.isShown()) return;
            android.view.accessibility.AccessibilityNodeInfo node=decor.createAccessibilityNodeInfo();
            if(node!=null) try {local[0]=node.getWindowId();} finally {node.recycle();}
        });
        return local[0];
    }
    private int ownedWindow(Activity activity) {
        // UiAutomation's active-root/window identity is unreliable on Wear and old APIs
        // (including API 28, where it can report an unrelated/transient root). The
        // Activity's own focused, attached, shown decor is the authoritative owner;
        // actual compositor pixels and glyph masks are still verified separately.
        return decorWindow(activity);
    }
    @androidx.annotation.RequiresApi(21)
    private static final class Api21 {
        static String diagnostic(Instrumentation runner,String ownPackage) {
            android.app.UiAutomation automation=runner.getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo info=automation.getServiceInfo();
            if(info==null)return "registry=unavailable";
            int prior=info.flags,flag=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows=null;
            try{
                if((prior&flag)==0){info.flags=prior|flag;automation.setServiceInfo(info);}
                windows=automation.getWindows();
                StringBuilder result=new StringBuilder("registry count="+windows.size());
                for(int i=0;i<Math.min(12,windows.size());i++){
                    android.view.accessibility.AccessibilityWindowInfo w=windows.get(i);
                    Rect bounds=new Rect();w.getBoundsInScreen(bounds);
                    android.view.accessibility.AccessibilityNodeInfo root=w.getRoot();
                    boolean refreshed=false,own=false,shown=false;
                    if(root!=null)try{refreshed=root.refresh();CharSequence pkg=root.getPackageName();
                        own=pkg!=null&&ownPackage.contentEquals(pkg)&&root.getWindowId()==w.getId();shown=root.isVisibleToUser();
                    }finally{root.recycle();}
                    result.append(" [").append(w.getId()).append(':').append(w.getType()).append(':')
                            .append(w.isActive()).append(':').append(w.isFocused()).append(':').append(bounds.toShortString())
                            .append(":fresh=").append(refreshed).append(":own=").append(own).append(":visible=").append(shown).append(']');
                }
                return result.toString();
            }finally{
                if(windows!=null)for(android.view.accessibility.AccessibilityWindowInfo w:windows)w.recycle();
                if((prior&flag)==0){info.flags=prior;automation.setServiceInfo(info);}
            }
        }
        static boolean exact(Instrumentation runner,Activity activity,int id) {
            android.app.UiAutomation automation=runner.getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo info=automation.getServiceInfo();
            if(info==null)return false;
            int prior=info.flags,flag=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows=null;
            try {
                if((prior&flag)==0){info.flags=prior|flag;automation.setServiceInfo(info);}
                windows=automation.getWindows();
                int active=0,focused=0,exact=0;
                for(android.view.accessibility.AccessibilityWindowInfo w:windows){
                    if(w.isActive())active++;
                    if(w.isFocused())focused++;
                    if(w.getId()!=id||!w.isActive()||!w.isFocused()
                            ||w.getType()!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)continue;
                    android.view.accessibility.AccessibilityNodeInfo root=w.getRoot();
                    if(root!=null)try{
                        if(root.refresh()&&root.getWindowId()==id&&root.isVisibleToUser()
                                &&activity.getPackageName().contentEquals(root.getPackageName()==null?"":root.getPackageName()))exact++;
                    }finally{root.recycle();}
                }
                return active==1&&focused==1&&exact==1;
            }finally{
                if(windows!=null)for(android.view.accessibility.AccessibilityWindowInfo w:windows)w.recycle();
                if((prior&flag)==0){info.flags=prior;automation.setServiceInfo(info);}
            }
        }
    }
    private int awaitOwnedWindow(Activity activity) {
        long until=SystemClock.uptimeMillis()+6500;
        int last=-1;
        while(SystemClock.uptimeMillis()<until){
            int current=ownedWindow(activity);
            if(current>=0&&current==last)return current;
            last=current;
            if(current<0&&Build.VERSION.SDK_INT==28)Api28DebugWarning.acknowledge(runner);
            SystemClock.sleep(100);
        }
        throw new AssertionError("no exact stable active window: "+activity.getClass().getSimpleName());
    }

    private Rect viewport(Activity activity) {
        long deadline=SystemClock.uptimeMillis()+3000;
        do {
            Rect area=tryViewport(activity);
            if(!area.isEmpty())return area;
            SystemClock.sleep(80);
        } while(SystemClock.uptimeMillis()<deadline);
        throw new AssertionError("actual scroll viewport");
    }
    private Rect tryViewport(Activity activity) {
        Rect[] area={new Rect()};
        onMain(()->area[0]=OfflineFeedDeviceEvidence.gestureArea(activity,
                activity instanceof AboutActivity ? R.id.scrollView : R.id.hiwear_announcement_scroll));
        return area[0];
    }
    private ScrollView scroller(Activity a) {
        return a.findViewById(a instanceof AboutActivity?R.id.scrollView:R.id.hiwear_announcement_scroll);
    }
    private int scrollY(Activity a){
        int[] y={0};onMain(()->y[0]=scroller(a).getScrollY());return y[0];
    }
    private static int endStroke(int requested, int range, int offset, int slop) {
        int remaining = range - offset;
        return remaining > 0 && requested > remaining
                ? Math.min(requested, remaining + slop) : requested;
    }

    /** Only physical swipes in the owned, gesture-safe viewport; no requestRectangleOnScreen or scrollTo. */
    private void physicalScroll(Activity activity,int wanted) {
        physicalScroll(activity, wanted, false);
    }
    private void physicalScroll(Activity activity,int wanted,boolean approachingEnd) {
        require(wanted!=0,"nonzero gesture");
        awaitOwnedWindow(activity);
        Rect area=viewport(activity);
        int x=area.centerX(),center=area.centerY(),margin=Math.max(6,area.height()/10);
        int lo=area.top+margin,hi=area.bottom-margin;
        while(lo<hi&&!OfflineFeedDeviceEvidence.inside(activity,x,lo))lo+=2;
        while(hi>lo&&!OfflineFeedDeviceEvidence.inside(activity,x,hi))hi-=2;
        require(hi-lo>24,"safe physical stroke available");
        // A short final line may need only a few more pixels, even though
        // centring it would require dragging hundreds of pixels past the end.
        // Keep a real stroke, including the device's touch slop, within this
        // same viewport. Only a complete glyph and two real frames can pass.
        int[] request = {wanted};
        if (approachingEnd && wanted > 0) onMain(() -> {
            ScrollView scroll = scroller(activity);
            if (scroll.canScrollVertically(1)) {
                int slop = android.view.ViewConfiguration.get(activity).getScaledTouchSlop();
                request[0] = endStroke(wanted, scrollRange(scroll), scroll.getScrollY(), slop);
            }
        });
        int distance=Math.min(Math.abs(request[0]),hi-lo-4);
        distance=Math.max(16,distance);
        require(distance<=hi-lo,"gesture fits");
        int from=wanted>0?(lo+hi+distance)/2:(lo+hi-distance)/2;
        int to=wanted>0?from-distance:from+distance;
        long time=SystemClock.uptimeMillis();
        event(time, MotionEvent.ACTION_DOWN,x,from);
        for(int i=1;i<=5;i++){
            SystemClock.sleep(24);
            event(time,MotionEvent.ACTION_MOVE,x,from+(to-from)*i/5f);
        }
        // Keep the real drag short, then hold and repeat the final position so
        // the VelocityTracker fling velocity is zero; otherwise a single fling
        // can jump completely through the round safe band between glyph samples.
        SystemClock.sleep(100);
        event(time,MotionEvent.ACTION_MOVE,x,to);
        SystemClock.sleep(40);
        event(time,MotionEvent.ACTION_UP,x,to);
        SystemClock.sleep(100);
    }
    private static OfflineFeedDeviceEvidence.EntryTarget markerGlyph(Activity a,TextView text,String marker) {
        return markerGlyph(a, text, marker, null);
    }
    private static OfflineFeedDeviceEvidence.EntryTarget markerGlyph(Activity a, TextView text, String marker, Rect diagnosticInk) {
        if(marker==null)return OfflineFeedDeviceEvidence.completeTextGlyph(a,text);
        android.text.Layout layout=text.getLayout();
        if(layout==null)return null;
        String raw=text.getText().toString();
        int from=raw.indexOf(marker);
        if(from<0)return null;
        int first=layout.getLineForOffset(from),last=layout.getLineForOffset(from+marker.length()-1);
        if(layout.getLineEnd(last)<from+marker.length())return null;
        for(int i=first;i<=last;i++){
            if(layout.getEllipsisCount(i)!=0||layout.getLineLeft(i)<-1
                    ||layout.getLineRight(i)>layout.getWidth()+1)return null;
        }
        // Dedicated text page has no scale/rotation transforms; require that instead of
        // approximating incorrectly. Location includes the real scroll translation.
        for(View v=text;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null)
            if(!v.getMatrix().isIdentity()||v.getAlpha()<.99f)return null;
        Rect shown=new Rect();
        if(!OfflineFeedDeviceEvidence.screenBounds(text,shown))return null;
        int[] pos=new int[2];text.getLocationOnScreen(pos);
        int margin=3;
        int height=layout.getLineBottom(last)-layout.getLineTop(first);
        int width=text.getWidth()+2*margin;
        if(height<3||width<8||(long)width*(height+2*margin)>200000)return null;
        int top=pos[1]+text.getTotalPaddingTop()-text.getScrollY()+layout.getLineTop(first);
        int left=pos[0]-margin;
        // This entire glyph sample runs synchronously on the Activity's main
        // thread. Query the real display/profile once, not the WindowManager
        // and preferences for every ink pixel. Revalidate before accepting.
        final ScreenProfile.Profile profile;
        final int displayId;
        if(diagnosticInk==null){
            android.view.Display display=a.getWindowManager().getDefaultDisplay();
            if(display==null||display.getDisplayId()<0)return null;
            displayId=display.getDisplayId();
            profile=ScreenProfile.current(a);
            if(profile.widthPx<=0||profile.heightPx<=0||!(profile.density>0)
                    ||Float.isInfinite(profile.density))return null;
        }else{profile=null;displayId=-1;}
        // Actual Android Layout draws the wrapped lines; crop only the target line band.
        // Its horizontal margin reveals overhangs rather than clipping them in the mask.
        Bitmap mask=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        try{
            android.graphics.Canvas canvas=new android.graphics.Canvas(mask);
            canvas.translate(margin+text.getCompoundPaddingLeft()-text.getScrollX(),-layout.getLineTop(first));
            layout.draw(canvas);
            int[] alpha=new int[width*height];
            mask.getPixels(alpha,0,width,0,0,width,height);
            Rect ink=new Rect();
            int complete=0;
            for(int y=0;y<height;y++)for(int x=0;x<width;x++){
                int i=y*width+x;
                alpha[i]>>>=24;
                if(alpha[i]<96)continue;
                int px=left+x,py=top+y;
                if (diagnosticInk != null) {
                    diagnosticInk.union(px, py, px + 1, py + 1);
                    continue;
                }
                if(!shown.contains(px,py)||!OfflineFeedDeviceEvidence.inside(profile,px,py))return null;
                ink.union(px,py,px+1,py+1);complete++;
            }
            if(complete<8||ink.isEmpty()||!OfflineFeedDeviceEvidence.inside(profile,ink.centerX(),ink.centerY()))return null;
            Rect crop=new Rect(ink);crop.inset(-2,-2);
            if(!crop.intersect(left,top,left+width,top+height)||!crop.intersect(shown))return null;
            int[] pixels=new int[crop.width()*crop.height()];
            for(int y=0;y<crop.height();y++)for(int x=0;x<crop.width();x++)
                pixels[y*crop.width()+x]=alpha[(crop.top-top+y)*width+crop.left-left+x];
            ScreenProfile.Profile latest=ScreenProfile.current(a);
            android.view.Display latestDisplay=a.getWindowManager().getDefaultDisplay();
            if(latestDisplay==null||latestDisplay.getDisplayId()!=displayId
                    ||!sameMarkerProfile(profile,latest))return null;
            return new OfflineFeedDeviceEvidence.EntryTarget(shown,shown,ink,crop,pixels);
        }finally{mask.recycle();}
    }

    private static boolean sameMarkerProfile(ScreenProfile.Profile first,ScreenProfile.Profile last){
        return first.mode==last.mode&&first.enabled==last.enabled&&first.deviceRound==last.deviceRound
                &&first.roundUi==last.roundUi&&first.specialPagesRound==last.specialPagesRound
                &&first.widthPx==last.widthPx&&first.heightPx==last.heightPx
                &&Float.compare(first.density,last.density)==0&&first.radius==last.radius
                &&first.contentInsetH==last.contentInsetH&&first.contentInsetV==last.contentInsetV
                &&first.contentWidth==last.contentWidth&&first.bandHeight==last.bandHeight
                &&first.topBarSidePadding==last.topBarSidePadding;
    }
    private OfflineFeedDeviceEvidence.EntryTarget glyph(Activity a,TextView text,String marker) {
        OfflineFeedDeviceEvidence.EntryTarget[] result={null};
        onMain(()->result[0]=markerGlyph(a,text,marker));
        return result[0];
    }
    private int targetCenter(TextView text,String marker){
        int[] center={0};onMain(()->{
            int[] pos=new int[2];text.getLocationOnScreen(pos);
            android.text.Layout layout=text.getLayout();
            int first=0,last=layout.getLineCount()-1;
            if(marker!=null){int at=text.getText().toString().indexOf(marker);require(at>=0,"marker exists");
                first=layout.getLineForOffset(at);last=layout.getLineForOffset(at+marker.length()-1);}
            center[0]=pos[1]+text.getTotalPaddingTop()-text.getScrollY()
                    +(layout.getLineTop(first)+layout.getLineBottom(last))/2;
        });return center[0];
    }
    private static final class Painted implements AutoCloseable {
        final OfflineFeedDeviceEvidence.EntryTarget target; final Bitmap firstFrame,frame;
        final int owner,window; final double[] first,second;
        Painted(Activity activity,int window,OfflineFeedDeviceEvidence.EntryTarget t,Bitmap firstFrame,Bitmap frame,double[] first,double[] second){
            this.target=t;this.firstFrame=firstFrame;this.frame=frame;this.window=window;this.owner=System.identityHashCode(activity);
            this.first=first;this.second=second;
        }
        public void close(){firstFrame.recycle();frame.recycle();}
    }
    /** Stable actual compositor glyphs, not a rendered template or an arbitrary same-package screenshot. */
    private Painted painted(Activity a,TextView text,String marker) {
        long until=SystemClock.uptimeMillis()+12000;
        OfflineFeedDeviceEvidence.EntryTarget previous=null;
        Bitmap previousFrame=null;
        double[] priorScore=null;
        int priorWindow=-1;
        int polls=0,owners=0,targets=0,frames=0,stable=0,qualified=0;
        try{
            while(SystemClock.uptimeMillis()<until){
                polls++;
                long pollStart=SystemClock.uptimeMillis();
                int id=ownedWindow(a);
                long ownerBefore=SystemClock.uptimeMillis();
                if(id>=0)owners++;
                OfflineFeedDeviceEvidence.EntryTarget target=id<0?null:glyph(a,text,marker);
                long glyphBefore=SystemClock.uptimeMillis();
                if(target!=null)targets++;
                markerPaintDiagnostic="decor="+id+" target="+(target==null?"none":target.ink.toShortString())
                        +" ownerBeforeMs="+(ownerBefore-pollStart)+" glyphBeforeMs="+(glyphBefore-ownerBefore);
                if(target!=null){
                    Bitmap frame=OfflineFeedDeviceEvidence.capture(runner,a);
                    long captured=SystemClock.uptimeMillis();
                    markerPaintDiagnostic+=" captureMs="+(captured-glyphBefore);
                    if(frame!=null){
                        boolean retain=false;
                        try{
                            OfflineFeedDeviceEvidence.EntryTarget latest=glyph(a,text,marker);
                            long glyphAfter=SystemClock.uptimeMillis();
                            double[] score=target.score(frame);
                            long scored=SystemClock.uptimeMillis();
                            int after=ownedWindow(a);
                            long ownerAfter=SystemClock.uptimeMillis();
                            markerPaintDiagnostic+=" glyphAfterMs="+(glyphAfter-captured)+" scoreMs="+(scored-glyphAfter)
                                    +" ownerAfterMs="+(ownerAfter-scored)+" iterationMs="+(ownerAfter-pollStart);
                            frames++;
                            boolean same=target.same(latest)&&after==id;
                            if(same)stable++;
                            boolean good=same&&score[0]>=.45&&score[1]>=20;
                            if(good)qualified++;
                            markerPaintDiagnostic+=" frame="+frame.getWidth()+"x"+frame.getHeight()+
                                    " afterDecor="+after+" same="+target.same(latest)+" q="+score[0]+","+score[1]+
                                    " previousSame="+target.same(previous)+" previousDecor="+priorWindow;
                            if(good&&priorWindow==id&&target.same(previous)&&priorScore!=null&&previousFrame!=null){
                                Painted accepted=new Painted(a,id,target,previousFrame,frame,priorScore,score);
                                previousFrame=null;retain=true;return accepted;
                            }
                            if(previousFrame!=null)previousFrame.recycle();
                            previousFrame=good?frame:null;retain=good;
                            previous=good?target:null;priorScore=good?score:null;priorWindow=good?id:-1;
                        }finally{if(!retain)frame.recycle();}
                    }else{
                        markerPaintDiagnostic+=" compositor absent";
                        if(previousFrame!=null)previousFrame.recycle();
                        previousFrame=null;previous=null;priorScore=null;priorWindow=-1;
                    }
                }else{
                    if(previousFrame!=null)previousFrame.recycle();
                    previousFrame=null;previous=null;priorScore=null;priorWindow=-1;
                }
                SystemClock.sleep(90);
            }
            throw new AssertionError("no two real stable complete glyph frames"+
                    (HEAD.equals(marker)?" loaded "+polls+","+owners+","+targets+","+frames+","+stable+","+qualified:""));
        }finally{if(previousFrame!=null)previousFrame.recycle();}
    }
    // A visible Layout alone is not a safe stopping point near a curved edge.
    // Use the first physical stroke to bring a low title towards the widest
    // chord on a tall forced-round phone. Never move it after a failed proof.
    static int titleStroke(boolean forcedRound,int width,int height,int center,int lineHeight){
        if(!forcedRound||width<=0||height<=width||lineHeight<=0)return 0;
        int offset=center-height/2;
        return offset>lineHeight?offset:0;
    }
    private Painted reveal(Activity a,TextView text,String marker) {
        int stalled=0;
        for(int drag=0;drag<=96;drag++){
            OfflineFeedDeviceEvidence.EntryTarget visible=glyph(a,text,marker);
            if(visible!=null){
                if(drag==0&&HEAD.equals(marker)&&"round-180".equals(caseTag)){
                    ScreenProfile.Profile p=ScreenProfile.current(a);
                    int stroke=titleStroke(p.roundUi&&!p.deviceRound,p.widthPx,p.heightPx,
                            visible.ink.centerY(),visible.ink.height());
                    if(stroke>0){physicalScroll(a,stroke);continue;}
                }
                // Let an in-flight fling settle before asking the compositor for two
                // identical frames. Compare real glyph layouts rather than polling
                // scrollY in a tight runOnMainSync loop.
                OfflineFeedDeviceEvidence.EntryTarget previous=null;
                int stable=0;
                for(int settle=0;settle<5;settle++){
                    SystemClock.sleep(160);
                    OfflineFeedDeviceEvidence.EntryTarget now=glyph(a,text,marker);
                    if(now==null){previous=null;stable=0;break;}
                    if(previous!=null&&now.same(previous)){
                        if(++stable>=2)return painted(a,text,marker);
                    }else stable=0;
                    previous=now;
                }
                if(glyph(a,text,marker)!=null)return painted(a,text,marker);
            }
            if(drag==96)break;
            Rect area=tryViewport(a);
            if(area.isEmpty()){SystemClock.sleep(120);continue;}
            ScreenProfile.Profile profile=ScreenProfile.current(a);
            int target=targetCenter(text,marker);
            // A round (including forced-round phone) test must centre the target in the
            // physical circle, not the scroll viewport: the viewport is shifted down by
            // the top bar, while the circle centre is the screen centre.
            int desired=profile.roundUi?profile.heightPx/2:area.centerY();
            int delta=target-desired;
            if(Math.abs(delta)<12)delta=delta<0?-16:16;
            int before=scrollY(a);
            physicalScroll(a, delta, END.equals(marker) && !profile.roundUi);
            int after = scrollY(a);
            if (END.equals(marker)) bottomDrags.append(before).append(',').append(after).append(';');
            if(after==before){if(++stalled>=2)break;}else stalled=0;
        }
        int[] textPosition = new int[2];
        text.getLocationOnScreen(textPosition);
        ScrollView diagScroll = a instanceof AboutActivity
                ? a.findViewById(R.id.scrollView) : a.findViewById(R.id.hiwear_announcement_scroll);
        ScreenProfile.Profile diagProfile = ScreenProfile.current(a);
        int[] scrollLocation = new int[2];
        if (diagScroll != null) diagScroll.getLocationOnScreen(scrollLocation);
        throw new AssertionError("complete glyph not reached by physical scroll: "
                +(marker==null?text.getText():marker)
                +" focus="+a.hasWindowFocus()
                +" viewport="+tryViewport(a)
                +" target="+targetCenter(text,marker)
                +" scrollY="+scrollY(a)
                +" text="+java.util.Arrays.toString(textPosition)
                +" profile="+diagProfile.roundUi+"/"+diagProfile.widthPx+"x"+diagProfile.heightPx
                +" scroll="+(diagScroll==null?"null":diagScroll.getPaddingTop()+"/"+diagScroll.getPaddingBottom()
                        +"/"+diagScroll.getHeight()+"/"+java.util.Arrays.toString(scrollLocation))
                +" view="+text.getWidth()+"x"+text.getHeight());
    }
    private void tap(Activity a,View view,String stage) throws Exception {
        require(view instanceof TextView,"actual text action");
        AssertionError last=null;
        for(int attempt=0;attempt<3;attempt++){
            try(Painted proof=reveal(a,(TextView)view,null)){
                if(stage!=null)save(a,stage,proof);
                require(proof.window==awaitOwnedWindow(a)&&proof.target.same(glyph(a,(TextView)view,null)),"same drawn label at tap");
                long now=SystemClock.uptimeMillis();
                event(now,MotionEvent.ACTION_DOWN,proof.target.x,proof.target.y);
                event(now,MotionEvent.ACTION_UP,proof.target.x,proof.target.y);
                return;
            }catch(AssertionError failure){
                last=failure;
                SystemClock.sleep(220);
            }
        }
        throw last;
    }
    private void captureMarker(Activity a,String stage,String marker) throws Exception {
        TextView text=awaitView(a,R.id.hiwear_announcement_body);markerPaintDiagnostic="not attempted";
        try(Painted proof=reveal(a,text,marker)){save(a,stage,proof);}
        catch(AssertionError failed){
            // Failure-only trace: do not vary the proven Stage1 glyph/mask thresholds,
            // or replace any expected receipt with this optional, real compositor PNG.
            String details=markerPaintDiagnostic;int[] y={-1};Rect shown=new Rect(),window=new Rect(),controls=new Rect();
            try{
                onMain(()->{y[0]=scroller(a).getScrollY();OfflineFeedDeviceEvidence.screenBounds(text,shown);
                    OfflineFeedDeviceEvidence.screenBounds(a.findViewById(R.id.hiwear_announcement_attachment_actions),controls);
                    a.getWindow().getDecorView().getWindowVisibleDisplayFrame(window);});
                int before=ownedWindow(a);details+=" viewport="+tryViewport(a)+" body="+shown+" scrollY="+y[0]+
                        " window="+window+" attachmentControls="+controls+" decorBefore="+before;
                if(before>=0){
                    Bitmap bitmap=OfflineFeedDeviceEvidence.capture(runner,a);
                    if(bitmap!=null)try {
                        if(ownedWindow(a)==before)saveOriginal(bitmap,"hiwear-"+caseTag+"-"+stage+"-first-failure.png");
                        else details+=" retired-before-capture";
                    }finally{bitmap.recycle();}
                }
            }catch(Throwable unavailable){failed.addSuppressed(unavailable);details+=" diagnostic="+unavailable.getClass().getSimpleName();}
            try{
                File folder=new File(context.getFilesDir(),"hiwear-manual");
                if(!folder.isDirectory()&&!folder.mkdirs())throw new java.io.IOException("diagnostics dir");
                try(FileOutputStream out=new FileOutputStream(new File(folder,"hiwear-"+caseTag+"-"+stage+"-marker-diagnostics.txt"))){
                    out.write(("HIWEAR_MARKER_DIAGNOSTIC_ONLY schema=1 tag="+caseTag+" stage="+stage+"\n"+details+"\n")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }catch(Throwable unavailable){failed.addSuppressed(unavailable);}
            throw failed;
        }
        finally {
            if (runner instanceof KitkatWatchUiDeviceTest && Build.VERSION.SDK_INT == 21
                    && "square-100".equals(caseTag) && END.equals(marker)) {
                try { bottomGeometry(a, text); }
                catch (AssertionError | RuntimeException ignored) { /* preserve the original result */ }
            }
        }
    }
    private static int scrollRange(ScrollView scroll) {
        return Math.max(0, scroll.getChildAt(0).getHeight() - scroll.getHeight()
                + scroll.getPaddingTop() + scroll.getPaddingBottom());
    }

    // Diagnostic only. Record the actual API21 square fixture's final geometry,
    // including ink outside the visible viewport. Never save a substitute image.
    private void bottomGeometry(Activity a, TextView text) {
        String[] line = {null};
        onMain(() -> {
            ScrollView scroll = scroller(a);
            View child = scroll.getChildAt(0);
            View decor = a.getWindow().getDecorView();
            if (!a.hasWindowFocus() || !text.isShown() || text.getRootView() != decor
                    || scroll.getWindowToken() != decor.getWindowToken()
                    || text.getWindowToken() == null || text.getWindowToken() != decor.getWindowToken()) return;
            boolean identity = true;
            for (View v = text; v != null; v = v.getParent() instanceof View ? (View)v.getParent() : null)
                identity &= v.getMatrix().isIdentity() && v.getAlpha() >= .99f;
            Rect viewport = new Rect(), ink = new Rect();
            if (!OfflineFeedDeviceEvidence.screenBounds(scroll, viewport)) return;
            viewport.top += scroll.getPaddingTop();
            viewport.bottom -= scroll.getPaddingBottom();
            int range = scrollRange(scroll);
            markerGlyph(a, text, END, ink);
            line[0] = "child=" + child.getBottom() + "," + child.getHeight()
                    + " range=" + range + " y=" + scroll.getScrollY()
                    + " forward=" + scroll.canScrollVertically(1) + " identity=" + identity
                    + " viewport=" + viewport.flattenToString() + " ink=" + ink.flattenToString()
                    + " drags=" + bottomDrags;
        });
        if (line[0] == null) return;
        File file = new File(context.getFilesDir(), "hiwear-manual/bottom-square-100.txt");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write((line[0] + "\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        } catch (IOException ignored) { /* optional diagnostics only */ }
    }

    private String saveOriginal(Bitmap frame,String name) throws Exception {
        ByteArrayOutputStream png=new ByteArrayOutputStream();
        require(frame.compress(Bitmap.CompressFormat.PNG,100,png),"original frame encode");
        byte[] bytes=png.toByteArray();
        byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder hex=new StringBuilder();for(byte raw:digest)hex.append(String.format(java.util.Locale.ROOT,"%02x",raw&255));
        File privateDir=new File(context.getFilesDir(),"hiwear-manual");
        require(privateDir.isDirectory()||privateDir.mkdirs(),"private evidence dir");
        try(FileOutputStream out=new FileOutputStream(new File(privateDir,name+".b64"))){out.write(Base64.encode(bytes,Base64.NO_WRAP));}
        if(!(runner instanceof KitkatWatchUiDeviceTest)){
            File external=context.getExternalFilesDir(null);require(external!=null,"external evidence dir");
            File dir=new File(external,"ui-shots");require(dir.isDirectory()||dir.mkdirs(),"screenshots dir");
            try(FileOutputStream out=new FileOutputStream(new File(dir,name))){out.write(bytes);}
        }
        return hex.toString();
    }
    private void save(Activity a,String stage,Painted proof) throws Exception {
        require(proof.window==ownedWindow(a),"frame owner still active");
        int width=proof.frame.getWidth(),height=proof.frame.getHeight();
        require(proof.firstFrame.getWidth()==width&&proof.firstFrame.getHeight()==height,"same physical display");
        String name="hiwear-"+caseTag+"-"+stage;
        String first=saveOriginal(proof.firstFrame,name+"-first.png"),second=saveOriginal(proof.frame,name+".png");
        Rect ink=proof.target.ink;
        receipts.add("HIWEAR_FRAME "+caseTag+" "+stage+" sha="+first+","+second+" px="+width+"x"+height
                +" owner="+proof.owner+" window="+proof.window+" ink="+ink.left+","+ink.top+","+ink.right+","+ink.bottom
                +" q="+(int)Math.round(proof.first[0]*1000)+","+(int)Math.round(proof.second[0]*1000)
                +" contrast="+(int)Math.round(proof.first[1])+","+(int)Math.round(proof.second[1])
                +" scroll="+scrollY(a));
    }
    private void writeReceipts(String last) throws Exception {
        receipts.add(last);
        File dir=new File(context.getFilesDir(),"hiwear-manual");
        try(FileOutputStream out=new FileOutputStream(new File(dir,"hiwear-"+caseTag+".txt"))){
            for(String receipt:receipts){
                out.write((receipt+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if(runner instanceof KitkatWatchUiDeviceTest){
                    Bundle b=new Bundle();b.putString("stream",receipt);runner.sendStatus(0,b);
                }
            }
        }
    }

    private void event(long down, int action, float x, float y) {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { runner.sendPointerSync(e); } finally { e.recycle(); }
    }

    private <T extends View> T awaitView(Activity activity, int id) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        while (SystemClock.uptimeMillis() < deadline) {
            View[] found = new View[1];
            onMain(() -> found[0] = activity.findViewById(id));
            if (found[0] != null && found[0].getWidth() > 0) return (T)found[0];
            SystemClock.sleep(100);
        }
        throw new AssertionError("view did not lay out: " + id);
    }

    /** About inflates asynchronously and later fills in version/avatar cards; wait for the
     * entry's real visible geometry to stop moving before taking the touch proof. */
    private void awaitStableView(Activity activity, View view) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 8000;
        Rect last = null;
        int stable = 0;
        while (SystemClock.uptimeMillis() < deadline) {
            Rect[] bounds = {new Rect()};
            boolean[] ready = {false};
            onMain(() -> {
                if (!activity.hasWindowFocus() || activity.isFinishing() || activity.isDestroyed()
                        || !view.isShown() || !view.isAttachedToWindow() || view.getWidth() <= 0
                        || view.getHeight() <= 0) return;
                // The HiWear entry sits below the initial viewport on About. Use its
                // window-relative layout geometry, not global visibility: the real
                // reveal/tap proof below physically scrolls it into the circle.
                int[] xy = new int[2];
                view.getLocationInWindow(xy);
                bounds[0].set(xy[0], xy[1], xy[0] + view.getWidth(), xy[1] + view.getHeight());
                ready[0] = !bounds[0].isEmpty();
            });
            if (ready[0] && !bounds[0].isEmpty()) {
                if (bounds[0].equals(last)) {
                    if (++stable >= 3) return;
                } else {
                    last = new Rect(bounds[0]);
                    stable = 1;
                }
            } else {
                last = null;
                stable = 0;
                if (Build.VERSION.SDK_INT == 28) Api28DebugWarning.acknowledge(runner);
            }
            SystemClock.sleep(120);
        }
        throw new AssertionError("About entry never stabilised: focus="+activity.hasWindowFocus()
                +" finishing="+activity.isFinishing()+" destroyed="+activity.isDestroyed()
                +" shown="+view.isShown()+" attached="+view.isAttachedToWindow()
                +" size="+view.getWidth()+"x"+view.getHeight()+" last="+last);
    }

    private void waitForText(Activity activity, String... expected) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        while (SystemClock.uptimeMillis() < deadline) {
            final boolean[] done = {true};
            onMain(() -> {
                TextView content = activity.findViewById(R.id.hiwear_announcement_body);
                String text = content == null ? "" : content.getText().toString();
                for (String part : expected) if (!text.contains(part)) done[0] = false;
            });
            if (done[0]) return;
            SystemClock.sleep(80);
        }
        throw new AssertionError("expected announcement state not reached");
    }

    private void onMain(Runnable action) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runner.runOnMainSync(() -> {
            try { action.run(); } catch (Throwable t) { failure.set(t); }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }
}

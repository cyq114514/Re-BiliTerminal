package com.RobinNotBad.BiliClient.hiwear;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementActivity;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.SettingsBackupUtil;
import com.RobinNotBad.BiliClient.ui.HiwearAccountVisualEvidence;
import java.io.*;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import okio.*;
import org.json.*;

/** Actual framework screen + physical touch flow. No real forum, cookie, DNS or external recipient.
 * Compatible with the framework KitKat instrumentation runner and AndroidJUnitRunner. */
public final class HiwearAccountUiContract {
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    // Synthetic values stopped by the offline interceptor; never real account data.
    private static final String FIXTURE_IDENTITY="fixture",FIXTURE_PASSWORD="sample",FIXTURE_CODE="123456";
    private static final String BODY="【公告】合成附件\n合成公开正文\n公告编号：FIXTURE-1\n最后更新：FIXTURE-END";
    private static final byte[] PAYLOAD={11,22,33,44,55,66,77,88};
    private final Instrumentation runner;
    private final Context context;
    private String tag;
    private View diagnosticTarget;
    private Activity announcement, page;
    private Instrumentation.ActivityMonitor monitor;
    private final AtomicInteger opens=new AtomicInteger(),reads=new AtomicInteger(),writes=new AtomicInteger(),queries=new AtomicInteger(),gets=new AtomicInteger();
    private final AtomicBoolean holdLogin=new AtomicBoolean(),holdDownload=new AtomicBoolean(),heldLoginReturned=new AtomicBoolean(),heldDownloadReturned=new AtomicBoolean();
    private volatile CountDownLatch loginStarted=new CountDownLatch(1),loginRelease=new CountDownLatch(1),
            downloadStarted=new CountDownLatch(1),downloadRelease=new CountDownLatch(1);
    private final java.util.List<String> receipts=new java.util.ArrayList<>();
    private final HiwearAccountVisualEvidence visual;
    private int shotWidth,shotHeight;
    private final Rect entryViewport=new Rect();
    private int inputWindow=-1;
    private final AtomicReference<Boolean> keepSeen=new AtomicReference<>(),trustSeen=new AtomicReference<>();
    private HiwearSessions sessions;
    private ExecutorService worker;
    private File privateRoot,downloadRoot;
    private Uri exportFixture;
    private TestImeRoute fixtureIme;
    private String insetWitness;
    interface TestImeRoute {
        void activate()throws Exception;
        void restore()throws Exception;
        void commit(Activity page,EditText field,int owner,String expected)throws Exception;
        boolean complete();
    }
    @androidx.annotation.RequiresApi(30)
    private static class Api30 {
        static TestImeRoute prepare(Instrumentation runner,HiwearAccountVisualEvidence visual)throws Exception{
            return HiwearFixtureImeRoute.prepare(runner,visual);
        }
        static boolean isolatedGroup(){
            return "hiwear-account".equals(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("hiwearObserverGroup",""));
        }
        static boolean hostedFixtureIme(){
            return "hosted-wear-30".equals(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("hiwearFixtureIme",""));
        }
    }
    // Register before either transition, including BACK from the account.
    // Per-poll registration starts too late to observe the old window leaving.
    // This only subscribes to changes. All owner and touch proofs still run.
    private android.app.UiAutomation noticeUi;
    private boolean isolatedGroup(){
        // Legacy KitkatWatchUiDeviceTest is framework Instrumentation; it does
        // not register AndroidX arguments. Never touch that registry off lane.
        return Build.VERSION.SDK_INT==30&&context.getPackageManager().hasSystemFeature("android.hardware.type.watch")
                &&"androidx.test.runner.AndroidJUnitRunner".equals(runner.getClass().getName())&&Api30.isolatedGroup();
    }
    private boolean exclusiveObserver(){
        String configured=android.provider.Settings.Secure.getString(context.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        android.view.accessibility.AccessibilityManager manager=(android.view.accessibility.AccessibilityManager)
                context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        java.util.List<android.accessibilityservice.AccessibilityServiceInfo> enabled=manager==null?null:
                manager.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
        return (configured==null||configured.trim().isEmpty())&&enabled!=null&&enabled.isEmpty();
    }
    private void observerReceipt(String phase){
        android.os.Bundle receipt=new android.os.Bundle();
        receipt.putString("stream","\nHIWEAR_GROUP_OWNER "+tag+" "+phase+"\n");
        runner.sendStatus(2,receipt);
    }
    private void requireIsolatedBaseline(){
        require(Build.VERSION.SDK_INT==30&&context.getPackageManager().hasSystemFeature("android.hardware.type.watch")
                &&Api30.hostedFixtureIme(),
                "not the isolated hosted account fixture");
        android.accessibilityservice.AccessibilityServiceInfo current=runner.getUiAutomation().getServiceInfo();
        boolean off=current!=null&&(current.flags&android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS)==0;
        boolean exclusive=exclusiveObserver();
        require(off&&exclusive,"isolated account observer baseline not exclusive");
        observerReceipt("baseline off=true exclusive=true");
    }
    private AutoCloseable observeNotice()throws Exception{
        noticeUi=null;
        if(Build.VERSION.SDK_INT!=30||!context.getPackageManager().hasSystemFeature("android.hardware.type.watch"))
            return null;
        noticeUi=runner.getUiAutomation();
        if(!isolatedGroup())return com.RobinNotBad.BiliClient.ui.HiwearWindowObserver.open(noticeUi);
        android.app.UiAutomation captured=noticeUi;
        android.accessibilityservice.AccessibilityServiceInfo before=captured.getServiceInfo();
        final int bit=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        require(before!=null&&(before.flags&bit)==0&&exclusiveObserver(),"isolated observer subscription already borrowed");
        final int prior=before.flags;
        com.RobinNotBad.BiliClient.ui.HiwearWindowObserver owned=com.RobinNotBad.BiliClient.ui.HiwearWindowObserver.open(captured);
        try{
            android.accessibilityservice.AccessibilityServiceInfo after=captured.getServiceInfo();
            require(owned!=null&&runner.getUiAutomation()==captured&&after!=null&&after.flags==(prior|bit)&&exclusiveObserver(),
                    "exclusive fixture-owned observer subscription not proved");
            observerReceipt("acquired owned=true exact=true");
            return ()->{
                owned.close();
                android.accessibilityservice.AccessibilityServiceInfo restored=captured.getServiceInfo();
                require(runner.getUiAutomation()==captured&&restored!=null&&restored.flags==prior&&exclusiveObserver(),
                        "fixture-owned observer flags not restored exactly");
                observerReceipt("released exact=true");
            };
        }catch(RuntimeException|Error failed){
            if(owned!=null)try{owned.close();}catch(Throwable cleanup){if(cleanup!=failed)failed.addSuppressed(cleanup);}
            throw failed;
        }
    }
    private HiwearAccountUiContract(Instrumentation r){runner=r;context=r.getTargetContext();visual=new HiwearAccountVisualEvidence(r);}
    public static void run(Instrumentation r,float scale,String shape)throws Exception{new HiwearAccountUiContract(r).exercise(scale,shape);}
    private void exercise(float scale,String shape)throws Exception{
        require(BuildConfig.DEBUG && PKG.equals(context.getPackageName()) &&
                ("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE)),"isolated debug emulator only");
        SharedPreferences prefs=context.getSharedPreferences("default",0);
        require(prefs.getLong("mid",0L)==0L && prefs.getString(SharedPreferencesUtil.cookies,"").isEmpty(),"signed out fixture only");
        // Run the private-install boundary assertion under both AndroidJUnitRunner and the legacy runner.
        HiwearInstallBoundaryDeviceTest.verifyInstallBoundary(context);
        final String[] keys={"dpi","player_ui_round","round_ui_mode","ui_rotatory_enable"};
        final Object[] prior=new Object[keys.length];for(int i=0;i<keys.length;i++)prior[i]=prefs.getAll().get(keys[i]);
        final boolean originalForce=BiliTerminal.DPI_FORCE_CHANGE;
        final int originalConfig=context.getResources().getConfiguration().densityDpi,
                originalMetrics=context.getResources().getDisplayMetrics().densityDpi;
        final float physical=runner.getContext().getResources().getDisplayMetrics().density;
        final float beforeScale=prior[0] instanceof Float?(Float)prior[0]:1f;
        final HiwearAccountActivity.TestFactory oldFactory=HiwearAccountActivity.testFactory;
        tag=shape+"-"+Math.round(scale*100);
        if(isolatedGroup())requireIsolatedBaseline();
        // Remove only this fixture profile's named artifacts. A failed rerun must
        // not upload another run's successful PNGs/summary as partial diagnostics.
        File evidence=new File(context.getFilesDir(),"hiwear-account");
        String[] previous=evidence.list();
        if(previous!=null)for(String name:previous)if(name.equals("hiwear-account-"+tag+".txt")||
                name.startsWith("hiwear-account-"+tag+"-"))require(new File(evidence,name).delete(),"clear prior own profile evidence");
        visual.stage("baseline-density");
        String sub="hiwear-account-fixture-"+System.nanoTime();
        privateRoot=new File(HiwearPrivateStore.privateRoot(context),sub);
        downloadRoot=new File(context.getFilesDir(),"HiWearDownloads/"+sub);

        worker=new ThreadPoolExecutor(0,1,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4));
        sessions=new HiwearSessions(new HiwearCredentialFile(privateRoot,worker));
        final Field anonymous=HiwearAnnouncementApi.class.getDeclaredField("client");anonymous.setAccessible(true);
        final Object oldClient=anonymous.get(null);
        final Field busyField=HiwearAnnouncementApi.class.getDeclaredField("IN_FLIGHT");busyField.setAccessible(true);
        final AtomicBoolean anonymousBusy=(AtomicBoolean)busyField.get(null);
        require(!anonymousBusy.get(),"anonymous fixture starts idle");
        final AtomicBoolean localIdle=new AtomicBoolean();
        OkHttpClient fixture=new OkHttpClient.Builder().addInterceptor(chain->accountWire(chain)).build();
        OkHttpClient publicOnly=new OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES).addInterceptor(chain->{
            try{
                JSONObject q=request(chain.request());require("getThread".equals(q.getString("method")),"anonymous request only");
                require(chain.request().header("Cookie")==null,"anonymous announcement no account header");
                reads.incrementAndGet();return json(chain.request(),thread(false));
            }catch(JSONException bad){throw new IOException("bad fixture");}
        }).build();
        Throwable primary=null;DensityWitness baseline=null;
        try{
            anonymous.set(null,publicOnly);
            HiwearAccountActivity.installTestFactory(ctx->{
                opens.incrementAndGet();
                return new HiwearForeground(sessions,new HiwearAccountClient(fixture),new HiwearAttachmentTransfer(fixture),
                        new HiwearAttachmentCatalog(fixture),downloadRoot,worker,new Handler(Looper.getMainLooper())::post);
            });
            if(Build.VERSION.SDK_INT==19||Build.VERSION.SDK_INT==21)verifyLegacyExternalStorage();
            visual.stage("sink-preflight");
            HiwearSinkPreflight.verify(runner,visual);
            visual.stage("baseline-density");
            baseline=densityProbe();
            require(baseline.metrics==(int)(physical*160*beforeScale)&&baseline.config==baseline.metrics,"actual baseline density");
            require(reads.get()==0 && opens.get()==0,"density witness does not access forum/account");
            require(prefs.edit().putFloat("dpi",scale).putBoolean("player_ui_round",true)
                    .putString("round_ui_mode",shape).putBoolean("ui_rotatory_enable",true).commit(),"set display fixture");
            main(()->BiliTerminal.DPI_FORCE_CHANGE=true);
            try(AutoCloseable observer=observeNotice()){
                visual.stage("initial-announcement");
                announcement=runner.startActivitySync(new Intent(context,HiwearAnnouncementActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                runner.waitForIdleSync();require(reads.get()==0 && opens.get()==0,"anonymous entry creates no account/requests");
                tap(announcement,"announcement-load",()->announcement.findViewById(R.id.hiwear_announcement_load));
                waitFor(()->reads.get()==1 && text(announcement,R.id.hiwear_announcement_body).contains("合成附件"));
                require(opens.get()==0 && writes.get()==0 && queries.get()==0 && gets.get()==0,"public load no authenticated/attachment action");
                openAccount();
            }
            waitFor(()->opens.get()==1 && text(page,R.id.hiwear_account_status).contains("未登录"));
            if(Build.VERSION.SDK_INT==30&&HiwearAccountVisualEvidence.wearEditorWitness(page)){
                visual.stage("fixture-ime-select");
                fixtureIme=Api30.prepare(runner,visual);fixtureIme.activate();
            }
            main(()->{
                require(android.view.WindowManager.LayoutParams.mayUseInputMethod(page.getWindow().getAttributes().flags),
                        "credential window must still own editor input");
                require(ScreenProfile.isRoundUi(page)=="round".equals(shape),"actual screen profile");
                require(Math.abs(page.getResources().getDisplayMetrics().density-physical*scale)<=physical*scale*.025f,"actual scaled context");
                require(!(page.getCurrentFocus() instanceof EditText),"initial screen must not focus a credential editor");
                require((page.getWindow().getAttributes().softInputMode&android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
                        ==android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN,"initial IME policy still explicit after async readiness");
                require(!checked(R.id.hiwear_remember)&&!checked(R.id.hiwear_trust),"separate defaults off");
                requireInlineEditor(true,true);
            });
            shot("remember",()->page.findViewById(R.id.hiwear_remember),0);
            shot("trust",()->page.findViewById(R.id.hiwear_trust),0);
            main(()->{
                require(!checked(R.id.hiwear_remember)&&!checked(R.id.hiwear_trust),"both still off immediately before first explicit tap");
                require((page.getWindow().getAttributes().softInputMode&android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
                        ==android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN,
                        "mere scrolling across editors did not release initial edit policy");
            });
            // Actual independent consent tap, keyboard fixture values after real field taps.
            tap(page,"remember",()->page.findViewById(R.id.hiwear_remember));
            main(()->require(checked(R.id.hiwear_remember)&&!checked(R.id.hiwear_trust),"remember only"));
            shot("remember-on",()->page.findViewById(R.id.hiwear_remember),1);
            main(()->require((page.getWindow().getAttributes().softInputMode&android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
                    ==android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN,
                    "consent tap alone did not activate editor"));
            loginFields();tap(page,"login",()->page.findViewById(R.id.hiwear_login));
            waitFor(()->shown(page,R.id.hiwear_challenge) && writes.get()==1);
            main(()->{
                require(((RadioGroup)page.findViewById(R.id.hiwear_providers)).getChildCount()==1,"unsupported push/passkey not offered");
                requireInlineEditor(true,false);
                require(page.findViewById(R.id.hiwear_verify).isEnabled()&&page.findViewById(R.id.hiwear_cancel).isEnabled()
                                &&page.findViewById(R.id.hiwear_cancel).getVisibility()==View.VISIBLE,
                        "inline MFA remains active while login fields are disabled");
            });
            require(Boolean.TRUE.equals(keepSeen.get()) && trustSeen.get()==null,"first step remembers, no implicit trust/MFA");
            shot("provider",()->((RadioGroup)page.findViewById(R.id.hiwear_providers)).getChildAt(0),1);
            shot("challenge",()->page.findViewById(R.id.hiwear_verify),-1);
            selectCode();tap(page,"verify",()->page.findViewById(R.id.hiwear_verify));
            waitFor(()->writes.get()==2 && text(page,R.id.hiwear_account_status).contains("登录成功"));
            require(Boolean.FALSE.equals(trustSeen.get()),"2FA did not implicitly trust");
            File state=new File(privateRoot,"hiwear/session-v1");
            require(state.isFile() && sessions.active().signedIn(),"real durable remembered login");
            main(()->requireSignedInControls());
            String persistent=read(state);
            require(persistent.contains("fixtureAccount")&&!persistent.contains("fixtureTrust")&&!persistent.contains("fixtureSession"),"remember only persisted");
            checkBackup();
            tap(page,"logout",()->page.findViewById(R.id.hiwear_logout));
            waitFor(()->!state.exists() && text(page,R.id.hiwear_account_status).contains("已退出本机"));
            require(!sessions.active().signedIn(),"actual logout clears disk");
            main(()->requireInlineEditor(true,true));
            // On physical round Wear with square layout, a tappable editor can
            // coexist with no fully visible non-secret label. Verify the reset
            // consent row through real scrolling, just as for initial entry.
            if(fixtureIme!=null && "square".equals(shape) && ScreenProfile.current(page).deviceRound){
                visual.stage("logout-consent");
                TextView row=target(()->page.findViewById(R.id.hiwear_remember));
                diagnosticTarget=row;
                try(HiwearAccountVisualEvidence.Proof proof=visual.reveal(page,row,scrollId(page),false)){
                    require(proof.checked==0 && proof.consents==0 && proof.window==visual.awaitOwner(page),
                            "logout restored unchecked consent on the same visible owner");
                }
            }
            // Capture late request cancellation with real UI cancel touch.
            holdLogin.set(true);loginFields();tap(page,"login",()->page.findViewById(R.id.hiwear_login));
            require(loginStarted.await(8,TimeUnit.SECONDS),"held login reached fake transport");
            tap(page,"cancel",()->page.findViewById(R.id.hiwear_cancel));
            require(!state.exists()&&!sessions.active().signedIn()&&!shown(page,R.id.hiwear_challenge),"canceled owner immediately anonymous");
            main(()->requireInlineEditor(true,true));
            // Queue a replacement before the retired HTTP reply is released. Trust alone is
            // an independent explicit choice; the new provider challenge still needs a real tap.
            main(()->require(!checked(R.id.hiwear_remember)&&!checked(R.id.hiwear_trust),"consents reset for new attempt"));
            tap(page,"trust",()->page.findViewById(R.id.hiwear_trust));main(()->require(!checked(R.id.hiwear_remember)&&checked(R.id.hiwear_trust),"trust only"));
            shot("trust-on",()->page.findViewById(R.id.hiwear_trust),1);
            holdLogin.set(false);
            loginFields();tap(page,"login",()->page.findViewById(R.id.hiwear_login));
            loginRelease.countDown();
            waitFor(()->shown(page,R.id.hiwear_challenge));
            require(heldLoginReturned.get()&&!state.exists()&&!sessions.active().signedIn(),"actual released retired response cannot persist or replace active MFA");
            main(()->requireInlineEditor(true,false));
            selectCode();tap(page,"verify",()->page.findViewById(R.id.hiwear_verify));
            waitFor(()->text(page,R.id.hiwear_account_status).contains("登录成功"));
            require(Boolean.FALSE.equals(keepSeen.get()) && Boolean.TRUE.equals(trustSeen.get()),"independent trust choice sent only with code");
            require(state.isFile() && read(state).contains("fixtureTrust")&&!read(state).contains("fixtureAccount"),"trust only persisted");
            main(()->requireSignedInControls());
            tap(page,"logout",()->page.findViewById(R.id.hiwear_logout));waitFor(()->!state.exists() && !sessions.active().signedIn());
            // Only the exact per-notice query offers files, no foreign/native-link content.
            tap(page,"query",()->page.findViewById(R.id.hiwear_query));waitFor(()->queries.get()==1 && findText(page,"保存附件 · good.bin")!=null);
            require(findText(page,"foreign.bin")==null && gets.get()==0,"no auto-download or foreign attachment");
            holdDownload.set(true);tap(page,"save-cancel-fixture",()->findText(page,"保存附件 · cancelled.bin"));
            require(downloadStarted.await(8,TimeUnit.SECONDS),"held attachment reached transfer");
            waitFor(()->text(page,R.id.hiwear_account_status).contains("正在保存"));
            tap(page,"cancel",()->page.findViewById(R.id.hiwear_cancel));downloadRelease.countDown();holdDownload.set(false);
            worker.submit(()->{}).get(10,TimeUnit.SECONDS);runner.waitForIdleSync();
            require(heldDownloadReturned.get()&&!new File(downloadRoot,"cancelled.bin").exists(),"actual released cancelled transfer not published");
            require(!new File(downloadRoot,".hiwear-staging").exists(),"managed partial removed");
            tap(page,"query",()->page.findViewById(R.id.hiwear_query));waitFor(()->queries.get()==2 && findText(page,"保存附件 · good.bin")!=null);
            tap(page,"save-fixture",()->findText(page,"保存附件 · good.bin"));
            waitFor(()->new File(downloadRoot,"good.bin").isFile() && findText(page,"另存为 · good.bin")!=null);
            require(Arrays.equals(PAYLOAD,readBytes(new File(downloadRoot,"good.bin"))),"actual downloaded bytes");
            // Return/re-enter through the same notice: only local history, no automatic requests.
            int before=writes.get()+queries.get()+gets.get();
            Activity retired=page;
            // No further editor action is needed. Verify the original keyboard
            // and two hidden-window samples before BACK transfers ownership.
            // The finally path still verifies restoration on every exit.
            // Keep one interactive registry subscription across both the IME
            // restoration and BACK. The two hidden samples alone can refer
            // to any application. Prove the outgoing account still owns focus.
            try(AutoCloseable observer=observeNotice()){
                if(fixtureIme!=null){
                    fixtureIme.restore();
                    require(fixtureIme.complete(),"eight commits and original IME before leaving account");
                    int outgoingWindow=visual.awaitOwner(retired);
                    visual.rememberOutgoingWindow(outgoingWindow);
                }
                runner.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
                waitFor(()->{boolean[] gone={false};main(()->gone[0]=retired.isDestroyed()&&!retired.getWindow().getDecorView().isAttachedToWindow());return gone[0];});
                page=null;runner.waitForIdleSync();
                waitFor(()->announcement.hasWindowFocus());
                try{openAccount();}
                catch(AssertionError original){
                    // Still inside the original Windows observer. Never replace the failure.
                    try{
                        if(fixtureIme!=null&&scale==1f&&"square".equals(shape))
                            visual.returnFailure(noticeUi,announcement,retired,original);
                    }catch(Throwable ignored){}
                    throw original;
                }
            }
            waitFor(()->opens.get()==2 && findText(page,"另存为 · good.bin")!=null);
            require(before==writes.get()+queries.get()+gets.get(),"revisit uses only local history");
            shot("history-file",()->findText(page,"good.bin · 8 B"),-1);
            shot("history",()->findText(page,"另存为 · good.bin"),-1);
            explicitExport();
            explicitShare();
            verifyStableInsets();
        }catch(Throwable failed){primary=failed;diagnose(page!=null?page:announcement,diagnosticTarget,failed);rethrow(failed);}
        finally{
            loginRelease.countDown();downloadRelease.countDown();
            Throwable cleanup=null;
            cleanup=attempt(cleanup,()->{if(page!=null)finishPage(page);});
            cleanup=attempt(cleanup,()->{if(announcement!=null)finishPage(announcement);});
            cleanup=attempt(cleanup,()->{if(fixtureIme!=null)fixtureIme.restore();});
            cleanup=attempt(cleanup,()->{if(monitor!=null)runner.removeMonitor(monitor);});
            cleanup=attempt(cleanup,()->waitFor(()->!anonymousBusy.get()));
            cleanup=attempt(cleanup,()->{
                Field localField=HiwearAccountActivity.class.getDeclaredField("LOCAL_IO");localField.setAccessible(true);
                Executor local=(Executor)localField.get(null);FutureTask<Void> barrier=new FutureTask<>(()->null);
                local.execute(barrier);barrier.get(10,TimeUnit.SECONDS);localIdle.set(true);
            });
            cleanup=attempt(cleanup,()->{sessions.logout();sessions.flush();});
            cleanup=attempt(cleanup,()->{
                worker.shutdown();
                if(!worker.awaitTermination(10,TimeUnit.SECONDS)){worker.shutdownNow();require(worker.awaitTermination(10,TimeUnit.SECONDS),"synthetic worker retired");}
            });
            cleanup=attempt(cleanup,()->HiwearAccountActivity.installTestFactory(oldFactory));
            cleanup=attempt(cleanup,()->anonymous.set(null,oldClient));
            cleanup=attempt(cleanup,()->{require(worker.isTerminated()&&localIdle.get(),"no file cleanup with running owner");clear(privateRoot);});
            cleanup=attempt(cleanup,()->{require(worker.isTerminated()&&localIdle.get(),"no file cleanup with running owner");clear(downloadRoot);});
            cleanup=attempt(cleanup,()->{require(worker.isTerminated()&&localIdle.get(),"no file cleanup with running owner");if(exportFixture!=null)context.getContentResolver().delete(exportFixture,null,null);});
            cleanup=attempt(cleanup,()->{
                SharedPreferences.Editor restore=prefs.edit();
                for(int i=0;i<keys.length;i++){
                    Object value=prior[i];String key=keys[i];if(value==null)restore.remove(key);
                    else if(value instanceof Boolean)restore.putBoolean(key,(Boolean)value);
                    else if(value instanceof Float)restore.putFloat(key,(Float)value);
                    else if(value instanceof String)restore.putString(key,(String)value);
                    else if(value instanceof Integer)restore.putInt(key,(Integer)value);
                    else if(value instanceof Long)restore.putLong(key,(Long)value);
                    else throw new AssertionError("unexpected prior fixture preference type");
                }
                require(restore.commit(),"restore fixture settings");
                for(int i=0;i<keys.length;i++)require(java.util.Objects.equals(prior[i],prefs.getAll().get(keys[i])),"exact restored preference");
            });
            final DensityWitness expected=baseline;
            cleanup=attempt(cleanup,()->{
                DensityWitness rebuilt=null;
                try{
                    main(()->{
                        BiliTerminal.DPI_FORCE_CHANGE=true;
                        int actual=BiliTerminal.getFitDisplayContext(context).getResources().getDisplayMetrics().densityDpi;
                        require(actual==(int)(physical*160*beforeScale),"restored fitted density");
                    });
                    if(expected!=null){visual.stage("restore-density-rebuilt");rebuilt=densityProbe();}
                }finally{main(()->BiliTerminal.DPI_FORCE_CHANGE=originalForce);}
                if(expected!=null){
                    visual.stage("restore-density-ordinary");DensityWitness ordinary=densityProbe();
                    require(rebuilt!=null&&rebuilt.matches(expected)&&ordinary.matches(expected)&&rebuilt.owner!=ordinary.owner,"two actual fresh restored density witnesses");
                }
                require(context.getResources().getConfiguration().densityDpi==originalConfig&&
                        context.getResources().getDisplayMetrics().densityDpi==originalMetrics&&BiliTerminal.DPI_FORCE_CHANGE==originalForce,
                        "original context/metrics/force restored");
            });
            cleanup=attempt(cleanup,()->main(()->BiliTerminal.DPI_FORCE_CHANGE=originalForce));
            if(cleanup!=null){if(primary!=null)primary.addSuppressed(cleanup);else {diagnose(null,null,cleanup);rethrow(cleanup);}}
        }
        receipt(); // only after real retirement, all fixture cleanup and density restoration
    }

    interface Cleanup {void run()throws Exception;}
    private static Throwable attempt(Throwable first,Cleanup step) {
        try{step.run();}catch(Throwable failed){if(first==null)return failed;first.addSuppressed(failed);}
        return first;
    }
    private static void rethrow(Throwable error)throws Exception{
        if(error instanceof Exception)throw (Exception)error;
        if(error instanceof Error)throw (Error)error;
        throw new AssertionError(error);
    }
    private static final class DensityWitness {
        final Activity owner;
        final int config,metrics,appConfig,appMetrics,globalConfig,globalMetrics;
        final float scaled,appScaled,globalScaled;
        DensityWitness(Activity a){
            owner=a;android.content.res.Resources local=a.getResources(),app=a.getApplicationContext().getResources(),global=BiliTerminal.context.getResources();
            config=local.getConfiguration().densityDpi;metrics=local.getDisplayMetrics().densityDpi;
            appConfig=app.getConfiguration().densityDpi;appMetrics=app.getDisplayMetrics().densityDpi;
            globalConfig=global.getConfiguration().densityDpi;globalMetrics=global.getDisplayMetrics().densityDpi;
            scaled=local.getDisplayMetrics().scaledDensity;appScaled=app.getDisplayMetrics().scaledDensity;globalScaled=global.getDisplayMetrics().scaledDensity;
        }
        boolean matches(DensityWitness b){
            return owner!=b.owner&&config==b.config&&metrics==b.metrics&&appConfig==b.appConfig&&appMetrics==b.appMetrics&&
                    globalConfig==b.globalConfig&&globalMetrics==b.globalMetrics&&Math.abs(scaled-b.scaled)<.001f&&
                    Math.abs(appScaled-b.appScaled)<.001f&&Math.abs(globalScaled-b.globalScaled)<.001f;
        }
    }
    private DensityWitness densityProbe()throws Exception{
        Activity probe=runner.startActivitySync(new Intent(context,HiwearAnnouncementActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Throwable primary=null;
        try{
            visual.awaitDensityWitness(probe,R.id.hiwear_announcement_load);DensityWitness[] result={null};main(()->result[0]=new DensityWitness(probe));return result[0];
        }catch(Throwable failed){primary=failed;diagnose(probe,null,failed);rethrow(failed);return null;}
        finally{Throwable cleanup=attempt(null,()->finishPage(probe));if(cleanup!=null){if(primary!=null)primary.addSuppressed(cleanup);else rethrow(cleanup);}}
    }
    private void diagnose(Activity owner,View target,Throwable failure){
        try{visual.failure(owner,target,owner==null?0:scrollId(owner),tag,failure);}
        catch(Throwable unavailable){failure.addSuppressed(unavailable);}
    }
    private void openAccount()throws Exception{
        monitor=runner.addMonitor(HiwearAccountActivity.class.getName(),null,false);
        Rect before=new Rect();main(()->announcement.getWindow().getDecorView().getWindowVisibleDisplayFrame(before));
        tap(announcement,"notice-attachment",()->findText(announcement,"查看公告附件"));
        page=runner.waitForMonitorWithTimeout(monitor,10000);require(page!=null,"real per-notice account screen opened");
        runner.removeMonitor(monitor);monitor=null;runner.waitForIdleSync();
        visual.stage("account-entry-ready");diagnosticTarget=null;
        int[] consecutive={0};
        waitFor(()->{
            boolean[] focused={false},nonEditor={false};
            Rect actual=new Rect();
            main(()->{
                page.getWindow().getDecorView().getWindowVisibleDisplayFrame(actual);
                focused[0]=page.hasWindowFocus();nonEditor[0]=!(page.getCurrentFocus() instanceof EditText)&&
                        (page.getWindow().getAttributes().softInputMode&android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
                            ==android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
            });
            visual.entryViewport(before,actual,nonEditor[0]);
            if(focused[0]&&!before.isEmpty()&&actual.equals(before)&&nonEditor[0])consecutive[0]++;
            else consecutive[0]=0;
            return consecutive[0]>=2;
        });
        entryViewport.set(before);
    }
    private void loginFields()throws Exception{
        input(R.id.hiwear_login_name,FIXTURE_IDENTITY);input(R.id.hiwear_login_password,FIXTURE_PASSWORD);
    }
    private void selectCode()throws Exception{
        tap(page,"provider",()->{RadioGroup group=page.findViewById(R.id.hiwear_providers);return group.getChildAt(0);});
        input(R.id.hiwear_otp,FIXTURE_CODE);
    }
    private void input(int id,String text)throws Exception{
        inputWindow=-1;
        String target=id==R.id.hiwear_login_name?"login-name":id==R.id.hiwear_login_password?"login-password":
                id==R.id.hiwear_otp?"otp":"editor-other";
        tap(page,target,()->page.findViewById(id));
        // Direct real tap is verified; this assigns synthetic fixture input, not a real IME acceptance claim.
        final EditText[] editor={null};
        final boolean wear=HiwearAccountVisualEvidence.wearEditorWitness(page);
        main(()->{
            EditText field=editor[0]=page.findViewById(id);require(field.hasFocus(),"actual field tap focused input");
            require((page.getWindow().getAttributes().softInputMode&android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
                    !=android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN,
                    "initial-only IME override relinquished at actual editor focus");
            if(!wear){
                // Keep the previously verified non-Wear fixture route.
                field.setText(text);
                Object service=page.getSystemService(Context.INPUT_METHOD_SERVICE);
                if(service instanceof android.view.inputmethod.InputMethodManager)
                    ((android.view.inputmethod.InputMethodManager)service).hideSoftInputFromWindow(field.getWindowToken(),0);
            }
        });runner.waitForIdleSync();
        if(wear){
            require(inputWindow>=0&&!entryViewport.isEmpty(),"genuine previous editor touch and entry viewport");
            // I API28 actually hid both handwriting windows, yet both fixture
            // values were absent on submit; the precise erase instant is unknown.
            // Assign after genuine hidden-own-window/compositor proof to avoid
            // racing the IME's pending input lifecycle.
            if(fixtureIme!=null)fixtureIme.commit(page,editor[0],inputWindow,text);
            visual.awaitWearEditorHidden(page,editor[0],scrollId(page),entryViewport,inputWindow);
            if(fixtureIme==null)visual.assignSyntheticAfterWearHide(page,editor[0],scrollId(page),entryViewport,inputWindow,text);
            // API30 fixture must preserve the real InputConnection result after hide;
            // no direct assignment can refill its lost input.
        }else if(Build.VERSION.SDK_INT==19){
            visual.awaitKitkatEditorLayout(page,editor[0],scrollId(page),entryViewport,inputWindow);
        }else SystemClock.sleep(120);
        main(()->requireFixtureValue(id,text,"after-editor"));
    }
    private void requireFixtureValue(int id,String expected,String stage){
        EditText actual=page.findViewById(id);
        boolean equal=actual!=null&&actual.isAttachedToWindow()&&expected.contentEquals(actual.getText());
        int length=actual==null?-1:actual.length();
        visual.fixtureInputDiagnostic(stage,id,length,equal);
        require(equal,"synthetic editor value not retained at "+stage+" (resource "+id+")");
    }
    private void requireSubmissionValues(int buttonId){
        // Called on UI thread immediately before the one actual physical DOWN,
        // after reveal/scroll. It only observes, never refills lost values.
        if(buttonId==R.id.hiwear_login){
            requireFixtureValue(R.id.hiwear_login_name,FIXTURE_IDENTITY,"pre-submit");
            requireFixtureValue(R.id.hiwear_login_password,FIXTURE_PASSWORD,"pre-submit");
        }else if(buttonId==R.id.hiwear_verify){
            requireFixtureValue(R.id.hiwear_otp,FIXTURE_CODE,"pre-MFA-submit");
        }else throw new AssertionError("unexpected synthetic submit control");
    }
    private Response accountWire(Interceptor.Chain c)throws IOException{
        Request r=c.request();
        require("bbs.hiwear.net".equals(r.url().host())&&r.isHttps(),"synthetic first-party origin only");
        if(r.method().equals("GET")){
            gets.incrementAndGet();
            boolean paused=r.url().encodedPath().equals("/attachments/13/")&&holdDownload.get();
            if(!paused) return bytes(r,ResponseBody.create(MediaType.parse("application/octet-stream"),PAYLOAD));
            Source source=new Source(){
                boolean delivered;
                public long read(Buffer sink,long count)throws IOException{
                    if(delivered)return -1;downloadStarted.countDown();
                    try{if(!downloadRelease.await(45,TimeUnit.SECONDS))throw new IOException("held fixture timeout");}catch(InterruptedException ex){throw new IOException("held fixture interrupted");}
                    heldDownloadReturned.set(true);delivered=true;sink.write(PAYLOAD);return PAYLOAD.length;
                }
                public Timeout timeout(){return Timeout.NONE;}
                public void close(){}
            };
            ResponseBody body=new ResponseBody(){
                final BufferedSource src=Okio.buffer(source);
                public MediaType contentType(){return MediaType.parse("application/octet-stream");}
                public long contentLength(){return PAYLOAD.length;}
                public BufferedSource source(){return src;}
            };
            return bytes(r,body);
        }
        try {
            JSONObject q=request(r);String method=q.getString("method");
            if("getThread".equals(method)){
                JSONObject p=q.getJSONObject("params");
                require(p.getLong("topicId")==6087 && p.getInt("startNum")==1 && p.getInt("lastNum")==1,"bound queried notice");
                queries.incrementAndGet();return json(r,thread(true));
            }
            writes.incrementAndGet();
            if("logout".equals(method))return json(r,new JSONObject().put("result",true));
            require("login".equals(method),"only explicit account login/logout");
            JSONObject params=q.getJSONObject("params");
            require(FIXTURE_IDENTITY.equals(params.opt("loginname"))&&FIXTURE_PASSWORD.equals(params.opt("password")),
                    "actual intercepted synthetic login identity/password match");
            keepSeen.set(params.getBoolean("remember"));
            if(!params.has("tfaCode")){
                trustSeen.set(null);require(!params.has("trustDevice"),"no implicit trust on first step");
                if(holdLogin.get()){
                    loginStarted.countDown();try{if(!loginRelease.await(45,TimeUnit.SECONDS))throw new IOException("held login timeout");}
                    catch(InterruptedException e){throw new IOException("held login interrupted");}
                    heldLoginReturned.set(true);
                }
                JSONArray choices=new JSONArray().put(new JSONObject().put("id","email").put("type","code"))
                        .put(new JSONObject().put("id","push").put("type","push")).put(new JSONObject().put("id","key").put("type","passkey"));
                return json(r,new JSONObject().put("tfaRequired",true).put("providers",choices));
            }
            trustSeen.set(params.getBoolean("trustDevice"));
            require("email".equals(params.getString("tfaProvider")) && FIXTURE_CODE.equals(params.getString("tfaCode")),"explicit expected provider and OTP");
            HiwearSessions.Handle owner=sessions.active();
            owner.saveFromResponse(HiwearSessions.ORIGIN,Arrays.asList(
                    Cookie.parse(HiwearSessions.ORIGIN,"xf_user=fixtureAccount; Max-Age=3600; Path=/; Secure"),
                    Cookie.parse(HiwearSessions.ORIGIN,"xf_session=fixtureSession; Path=/; Secure"),
                    Cookie.parse(HiwearSessions.ORIGIN,"xf_tfa_trust=fixtureTrust; Max-Age=3600; Path=/; Secure")));
            return json(r,new JSONObject().put("result",true).put("user",new JSONObject().put("username","fixture")));
        }catch(JSONException bad){throw new IOException("synthetic response invalid");}
    }
    private static JSONObject request(Request r)throws IOException,JSONException{Buffer b=new Buffer();r.body().writeTo(b);return new JSONObject(b.readUtf8());}
    private static JSONObject thread(boolean withAttachments)throws JSONException {
        JSONObject p=new JSONObject().put("id",1).put("position",1).put("timestamp",1).put("authorName","Qcumber100").put("content",BODY);
        if(withAttachments)p.put("attachments",new JSONArray().put(attachment(12,"good.bin",""))
                .put(attachment(13,"cancelled.bin","")).put(attachment(14,"foreign.bin","https://foreign.invalid/attachments/14/")));
        return new JSONObject().put("result",true).put("totalPostNum",1).put("posts",new JSONArray().put(p));
    }
    private static JSONObject attachment(int id,String name,String url)throws JSONException {
        return new JSONObject().put("id",id).put("fileName",name).put("fileSize",PAYLOAD.length).put("mimeType","application/octet-stream").put("url",url);
    }
    private static Response json(Request r,JSONObject payload){return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .body(ResponseBody.create(MediaType.parse("application/json"),payload.toString())).build();}
    private static Response bytes(Request r,ResponseBody body){return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .header("Content-Type","application/octet-stream").header("Content-Disposition","attachment").body(body).build();}
    /** Independent target-app UID preflight on the disposable API19/21 card.
     * Do not pre-create, reroute or change the permissions of the canonical
     * backup directory; actual backup exports below remain required. */
    private void verifyLegacyExternalStorage()throws Exception{
        visual.stage("legacy-storage-preflight");
        File root=android.os.Environment.getExternalStorageDirectory();
        String state=android.os.Environment.getExternalStorageState();
        int read=context.checkCallingOrSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE),
                write=context.checkCallingOrSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
        visual.backupDiagnostic("app-storage-preflight mounted="+android.os.Environment.MEDIA_MOUNTED.equals(state)
                +" state="+state+" readPerm="+read+" writePerm="+write+" root="+dirFlags(root));
        require(android.os.Environment.MEDIA_MOUNTED.equals(state)&&root.isDirectory()&&root.canWrite()&&
                read==android.content.pm.PackageManager.PERMISSION_GRANTED&&write==android.content.pm.PackageManager.PERMISSION_GRANTED,
                "legacy disposable external storage truly mounted and granted");
        File marker=File.createTempFile("hiwear-fixture-storage-",".probe",root);
        Throwable primary=null;
        try{
            try(FileOutputStream stream=new FileOutputStream(marker)){stream.write(new byte[]{72,87});stream.flush();stream.getFD().sync();}
            try(FileInputStream stream=new FileInputStream(marker)){
                require(stream.read()==72&&stream.read()==87&&stream.read()==-1,"actual app UID external storage readback");
            }
        }catch(Throwable error){primary=error;rethrow(error);}
        finally{
            try{require(marker.delete()&&!marker.exists(),"remove only actual app UID disposable storage probe");}
            catch(Throwable failure){if(primary!=null)primary.addSuppressed(failure);else rethrow(failure);}
        }
        visual.backupDiagnostic("app-storage-preflight mounted=true writeReadCleanup=true");
        android.util.Log.i("HIWEAR-STORAGE","API "+Build.VERSION.SDK_INT+" actual app UID mounted read/write/delete verified");
    }
    private String dirFlags(File file){
        if(file==null)return "none";
        try{return file.exists()+"/"+file.isDirectory()+"/"+file.canWrite();}catch(RuntimeException inaccessible){return "error:"+inaccessible.getClass().getSimpleName();}
    }
    /** Only failure diagnostics in this signed-out isolated fixture. Never create the
     * expected backup directory before real export, choose a different output, or
     * print public filesystem paths, SP keys, document contents or credentials. */
    private void backupObservation(File output,String phase,boolean failed){
        try{observeBackup(output,phase,failed);}catch(Throwable unavailable){
            visual.backupDiagnostic("observation-unavailable="+unavailable.getClass().getName());
        }
    }
    private void observeBackup(File output,String phase,boolean failed){
        File dir=output.getParentFile(),root=android.os.Environment.getExternalStorageDirectory();
        String state;
        try{state=android.os.Environment.getExternalStorageState();}catch(RuntimeException error){state="error:"+error.getClass().getSimpleName();}
        int read=context.checkCallingOrSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE),
                write=context.checkCallingOrSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
        visual.backupDiagnostic("phase="+phase+" storage="+state+" readPerm="+read+" writePerm="+write+
                " rootExistsIsDirWritable="+dirFlags(root)+" parent="+dirFlags(dir==null?null:dir.getParentFile())+
                " exportDir="+dirFlags(dir)+" outputExists="+output.exists()+" outputIsFile="+output.isFile()+
                " prefsReady="+(SharedPreferencesUtil.getSharedPreferences()!=null));
        if(!failed)return;
        File marker=null;
        try{
            File boundary=root.getCanonicalFile();
            File probe=dir!=null&&dir.isDirectory()?dir:dir!=null&&dir.getParentFile()!=null&&dir.getParentFile().isDirectory()?dir.getParentFile():boundary;
            probe=probe.getCanonicalFile();
            if(!probe.isDirectory()||(!probe.equals(boundary)&&!probe.getPath().startsWith(boundary.getPath()+File.separator))){
                visual.backupDiagnostic("marker-not-attempted: existing public ancestor unavailable");return;
            }
            String label=probe.equals(boundary)?"root":dir!=null&&probe.equals(dir.getCanonicalFile())?"export-dir":"parent";
            marker=File.createTempFile("hiwear-fixture-write-",".probe",probe);
            try(FileOutputStream stream=new FileOutputStream(marker)){
                stream.write(new byte[]{72,87});stream.flush();stream.getFD().sync();
            }
            try(FileInputStream in=new FileInputStream(marker)){
                visual.backupDiagnostic("marker-directory="+label+" writtenReadBack="+(in.read()==72&&in.read()==87&&in.read()==-1));
            }
        }catch(Throwable error){
            visual.backupDiagnostic("marker-exception="+error.getClass().getName());
        }finally{
            if(marker!=null)visual.backupDiagnostic("marker-cleanup="+(!marker.exists()||marker.delete()));
        }
    }
    private void checkBackup()throws Exception{
        // This suite is an isolated emulator only. Never overwrite a pre-existing backup.
        File output=SettingsBackupUtil.getExportFile();File previous=null;
        boolean moved=false,exportInvoked=false;
        Throwable primary=null;String phase="preserve";
        try{
            visual.stage("backup-preserve");backupObservation(output,phase,false);
            if(output.exists()){
                previous=File.createTempFile("hiwear-fixture-backup-",".original",output.getParentFile());
                require(previous.delete()&&output.renameTo(previous),"preserve previous emulator fixture backup");moved=true;
            }
            for(boolean full:new boolean[]{false,true}){
                phase=full?"full":"default";visual.stage("backup-"+phase);backupObservation(output,phase,false);
                exportInvoked=true;
                File exported=SettingsBackupUtil.exportToFile(context,full);
                require(exported!=null && exported.isFile()&&output.getCanonicalFile().equals(exported.getCanonicalFile()),"actual backup export");
                String contents=read(exported);
                require(!contents.contains("fixtureAccount")&&!contents.contains("fixtureSession")&&!contents.contains("fixtureTrust")&&!contents.contains("hiwear_login_"),"no HiWear private state in either backup");
            }
        }catch(Throwable error){
            primary=error;
            try{backupObservation(output,phase,true);}catch(Throwable diagnostic){error.addSuppressed(diagnostic);}
            rethrow(error);
        }finally {
            final boolean cleanupOutput=exportInvoked,restore=moved;final File preserved=previous;
            Throwable cleanup=attempt(null,()->{if(cleanupOutput&&output.exists())require(output.delete(),"remove own synthetic export");});
            cleanup=attempt(cleanup,()->{if(restore)require(preserved!=null&&!output.exists()&&preserved.renameTo(output),"restore previous emulator fixture backup");
                else if(preserved!=null&&preserved.exists())require(preserved.delete(),"remove only own temporary preservation marker");});
            if(cleanup!=null){if(primary!=null)primary.addSuppressed(cleanup);else rethrow(cleanup);}
        }
    }
    /** Match the actual typed, openable local picker Intent; a filter containing
     * only its action cannot match it and accidentally opens the OS Documents UI. */
    private IntentFilter exportFixtureFilter(Intent actual)throws Exception {
        IntentFilter filter=new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);filter.addDataType("application/octet-stream");
        require(filter.match(context.getContentResolver(),actual,false,"hiwear-fixture")>=0,
                "exact typed SAF request matches test monitor");
        Intent wrongAction=new Intent(actual).setAction(Intent.ACTION_VIEW);
        Intent wrongType=new Intent(actual).setType("image/png");
        Intent wrongCategory=new Intent(actual);wrongCategory.removeCategory(Intent.CATEGORY_OPENABLE);wrongCategory.addCategory("fixture.invalid.CATEGORY");
        for(Intent wrong:new Intent[]{wrongAction,wrongType,wrongCategory})
            require(filter.match(context.getContentResolver(),wrong,false,"hiwear-fixture")<0,
                    "wrong action/type/category did not match synthetic export monitor");
        return filter;
    }
    private void exportState(String stage){
        try{
            FutureTask<String> view=new FutureTask<>(()->{
                StringBuilder value=new StringBuilder("state ").append(stage);
                for(String name:new String[]{"visible","busy","selectedExport","selectedDestination","export"}){
                    try{
                        Field field=HiwearAccountActivity.class.getDeclaredField(name);field.setAccessible(true);
                        Object v=page==null?null:field.get(page);
                        value.append(' ').append(name).append('=');
                        if("selectedDestination".equals(name)&&v instanceof Uri){
                            String authority=((Uri)v).getEncodedAuthority();
                            value.append((runner.getContext().getPackageName()+".hiwearfixture").equals(authority)?"fixture":
                                    authority!=null&&authority.endsWith(PKG+".FileProvider")?"own":"other");
                        }else value.append(v instanceof Boolean?v:v!=null);
                    }catch(ReflectiveOperationException unavailable){value.append("unknown");}
                }
                if(page!=null)value.append(" focused=").append(page.hasWindowFocus());
                return value.toString();
            });
            new Handler(Looper.getMainLooper()).post(view);
            try{visual.exportDiagnostic(view.get(1,TimeUnit.SECONDS));}
            catch(Exception unavailable){view.cancel(false);visual.exportDiagnostic("state "+stage+" unavailable");}
            int lanes=0;java.util.TreeSet<String> stages=new java.util.TreeSet<>();
            for(StackTraceElement[] stack:Thread.getAllStackTraces().values()){
                boolean own=false;
                for(StackTraceElement e:stack)if((e.getClassName().equals(HiwearForeground.class.getName())&&
                        e.getMethodName().equals("exportCompleted"))||(e.getClassName().equals(HiwearAccountActivity.class.getName())&&
                        e.getMethodName().contains("maybeExport")))own=true;
                if(!own)continue;
                lanes++;
                for(StackTraceElement e:stack){
                    String c=e.getClassName(),m=e.getMethodName();
                    if(c.equals("android.os.BinderProxy")&&m.startsWith("transact"))stages.add("binder");
                    if((c.equals("android.app.ActivityThread")||c.equals("android.content.ContentResolver"))&&m.startsWith("acquire"))stages.add("provider-acquire");
                    if(c.equals("android.content.ContentResolver")&&m.startsWith("open"))stages.add("provider-open");
                    if(c.equals("java.io.FileOutputStream")&&(m.startsWith("write")||m.equals("close")))stages.add("file-"+(m.equals("close")?"close":"write"));
                    if(c.equals("java.lang.Object")&&m.equals("wait"))stages.add("wait");
                }
            }
            visual.exportDiagnostic("worker "+stage+" ownedLanes="+lanes+" categories="+stages);
        }catch(RuntimeException unavailable){visual.exportDiagnostic("state unavailable "+stage);}
    }
    private void exportMonitorFailure(Instrumentation.ActivityMonitor monitor,Throwable original){
        exportState("first-failure");
        visual.exportDiagnostic("monitor-first-failure hits="+monitor.getHits());
        diagnose(page,diagnosticTarget,original); // first error and state before cleanup
        if(monitor.getHits()==0&&page!=null){
            // If the test-owned picker escaped its monitor, cancel ONLY the activity
            // launched for this Activity's own result. No Back/input to a foreign app,
            // no selecting documents or accepting a live result.
            try{
                Field request=HiwearAccountActivity.class.getDeclaredField("CREATE_FILE");request.setAccessible(true);
                int code=request.getInt(null);
                main(()->page.finishActivity(code));
            }catch(Throwable cleanup){original.addSuppressed(cleanup);}
        }
    }
    private void explicitExport()throws Exception{
        Uri chosen=Uri.parse("content://"+runner.getContext().getPackageName()+".hiwearfixture/"+java.util.UUID.randomUUID());
        exportFixture=chosen;
        File original=new File(downloadRoot,"good.bin");
        Uri source=FileProvider.getUriForFile(context,PKG+".FileProvider",original);
        Uri qualified=source.buildUpon().encodedAuthority("0@"+source.getEncodedAuthority()).build();
        require(!HiwearAccountActivity.safeDestination(context,source) && !HiwearAccountActivity.safeDestination(context,qualified) &&
                !HiwearAccountActivity.safeDestination(context,source.buildUpon().encodedAuthority("not_a_user@"+source.getEncodedAuthority()).build()) &&
                !HiwearAccountActivity.safeDestination(context,Uri.parse("content://invalid.fixture.unresolved/doc")) &&
                HiwearAccountActivity.safeDestination(context,chosen),"verified external fixture identity, not self/unresolved/malformed");
        Intent picker=HiwearAccountActivity.exportPicker(original);
        require(Intent.ACTION_CREATE_DOCUMENT.equals(picker.getAction())&&picker.hasCategory(Intent.CATEGORY_OPENABLE)
                &&"application/octet-stream".equals(picker.getType())&&"good.bin".equals(picker.getStringExtra(Intent.EXTRA_TITLE)),
                "exact local document picker contract");
        IntentFilter exactFilter=exportFixtureFilter(picker);
        Instrumentation.ActivityMonitor ownSource=runner.addMonitor(exactFilter,
                new Instrumentation.ActivityResult(Activity.RESULT_OK,new Intent().setData(qualified)),true);
        try{
            tap(page,"export-fixture",()->findText(page,"另存为 · good.bin"));
            visual.stage("export-self-monitor-result");waitFor(()->ownSource.getHits()==1);
            visual.exportDiagnostic("self monitor actual hits="+ownSource.getHits());
            waitFor(()->text(page,R.id.hiwear_account_status).contains("另存未确认"));
            require(ownSource.getHits()==1 && Arrays.equals(PAYLOAD,readBytes(original)),"invalid self destination never claims success or truncates source");
        }catch(Throwable failed){exportMonitorFailure(ownSource,failed);rethrow(failed);}
        finally{runner.removeMonitor(ownSource);}
        Instrumentation.ActivityMonitor chooser=runner.addMonitor(exportFixtureFilter(picker),
                new Instrumentation.ActivityResult(Activity.RESULT_OK,new Intent().setData(chosen)),true);
        try{
            tap(page,"export-fixture",()->findText(page,"另存为 · good.bin"));
            visual.stage("export-provider-monitor-result");waitFor(()->chooser.getHits()==1);
            visual.exportDiagnostic("provider monitor actual hits="+chooser.getHits());
            exportState("result-monitor");
            waitFor(()->text(page,R.id.hiwear_account_status).contains("已另存文件"));
            try(java.io.InputStream in=context.getContentResolver().openInputStream(chosen)){
                require(in!=null,"external fixture stream");
                for(byte expected:PAYLOAD)require(in.read()==(expected&255),"exact exported payload");
                require(in.read()==-1 && chooser.getHits()==1 && Arrays.equals(PAYLOAD,readBytes(original)),
                        "explicit SAF result copied exact bytes to separate provider without changing source");
            }
        }catch(Throwable failed){exportMonitorFailure(chooser,failed);rethrow(failed);}
        finally{runner.removeMonitor(chooser);}
    }
    private void explicitShare()throws Exception{
        File original=new File(downloadRoot,"good.bin");
        Uri uri=FileProvider.getUriForFile(context,PKG+".FileProvider",original);
        Intent exact=HiwearAccountActivity.shareChooser(PKG,uri);
        Intent send=(Intent)exact.getParcelableExtra(Intent.EXTRA_INTENT);
        require(Intent.ACTION_CHOOSER.equals(exact.getAction())&&send!=null&&Intent.ACTION_SEND.equals(send.getAction())
                &&"application/octet-stream".equals(send.getType())&&uri.equals(send.getParcelableExtra(Intent.EXTRA_STREAM)),
                "exact explicit share intent and private local content uri");
        require(send.getFlags()==Intent.FLAG_GRANT_READ_URI_PERMISSION&&exact.getFlags()==Intent.FLAG_GRANT_READ_URI_PERMISSION
                &&send.getClipData()!=null&&send.getClipData().getItemCount()==1&&uri.equals(send.getClipData().getItemAt(0).getUri()),
                "single exact read-only URI grant; no write/prefix/persistable grant");
        try{HiwearAccountActivity.shareChooser(PKG,Uri.parse("content://foreign.invalid/hiwear_downloads/good.bin"));throw new AssertionError("foreign share allowed");}
        catch(IllegalArgumentException rejected){}
        IntentFilter shareFilter=new IntentFilter(Intent.ACTION_CHOOSER);
        require(shareFilter.match(context.getContentResolver(),exact,false,"hiwear-fixture")>=0,
                "actual outer share chooser matches the synthetic monitor");
        Instrumentation.ActivityMonitor chooser=runner.addMonitor(shareFilter,
                new Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null),true);
        try{
            tap(page,"share-fixture",()->findText(page,"分享 · good.bin"));
            waitFor(()->chooser.getHits()==1);
            require(new File(downloadRoot,"good.bin").isFile(),"explicit chooser retains local completed file; no external recipient");
        }finally{runner.removeMonitor(chooser);}
    }
    private static void clear(File f){
        if(!f.exists())return;
        File[] children=f.listFiles();
        if(f.isDirectory())require(children!=null,"owned fixture directory readable");
        if(children!=null)for(File c:children)clear(c);
        require(f.delete(),"remove owned test fixture only");
    }
    private static byte[] readBytes(File f)throws IOException {
        try(FileInputStream in=new FileInputStream(f);ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] buf=new byte[4096];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);return out.toByteArray();}
    }
    private static String read(File f)throws IOException{return new String(readBytes(f),java.nio.charset.StandardCharsets.UTF_8);}
    private void finishPage(Activity a)throws Exception{
        if(a==null)return;
        main(()->{if(!a.isDestroyed()&&!a.isFinishing())a.finish();});
        waitFor(()->{boolean[] retired={false};main(()->retired[0]=a.isDestroyed()&&!a.getWindow().getDecorView().isAttachedToWindow());return retired[0];});
    }
    // Existing physical login/logout actions remain the only interactions.
    // Observe actual visibility on their completed UI receipts (no new capture,
    // additional waits, input, or acceptance threshold).
    private void requireInlineEditor(boolean visible,boolean enabled){
        for(int id:new int[]{R.id.hiwear_login_name,R.id.hiwear_login_password,
                R.id.hiwear_remember,R.id.hiwear_trust,R.id.hiwear_login}){
            View v=page.findViewById(id);
            require(v!=null&&v.getVisibility()==(visible?View.VISIBLE:View.GONE)
                    &&v.isEnabled()==enabled,"inline credential visibility/enabled state");
        }
    }
    private void requireSignedInControls(){
        requireInlineEditor(false,false);
        require(page.findViewById(R.id.hiwear_challenge).getVisibility()==View.GONE,"completed inline MFA hidden");
        View query=page.findViewById(R.id.hiwear_query),refresh=page.findViewById(R.id.hiwear_refresh_files),
                logout=page.findViewById(R.id.hiwear_logout);
        require(query.getVisibility()==View.VISIBLE&&query.isEnabled()
                &&refresh.getVisibility()==View.VISIBLE&&refresh.isEnabled()
                &&logout.getVisibility()==View.VISIBLE&&logout.isEnabled(),
                "signed-in attachment query, history refresh and logout remain available");
    }
    private boolean checked(int id){return ((CheckBox)page.findViewById(id)).isChecked();}
    private void main(Runnable r){if(Looper.myLooper()==Looper.getMainLooper())r.run();else runner.runOnMainSync(r);}
    interface Condition{boolean check()throws Exception;}
    interface Find{View get();}
    private void waitFor(Condition condition)throws Exception{
        long end=SystemClock.uptimeMillis()+10000;
        while(SystemClock.uptimeMillis()<end){runner.waitForIdleSync();if(condition.check())return;SystemClock.sleep(60);}
        throw new AssertionError("fixture condition timeout");
    }
    private String text(Activity a,int id){
        String[] value={""};main(()->{TextView v=a.findViewById(id);if(v!=null)value[0]=v.getText().toString();});return value[0];
    }
    private boolean shown(Activity a,int id){boolean[] v={false};main(()->{View x=a.findViewById(id);v[0]=x!=null&&x.isShown();});return v[0];}
    private static View walkText(View v,String marker){
        if(v instanceof TextView && ((TextView)v).getText().toString().contains(marker))return v;
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View found=walkText(g.getChildAt(i),marker);if(found!=null)return found;}}
        return null;
    }
    private View findText(Activity a,String marker){View[] v={null};main(()->v[0]=walkText(a.getWindow().getDecorView(),marker));return v[0];}
    private int scrollId(Activity a){return a instanceof HiwearAnnouncementActivity?R.id.hiwear_announcement_scroll:R.id.hiwear_account_scroll;}
    private TextView target(Find finder){
        View[] result={null};main(()->result[0]=finder.get());
        require(result[0] instanceof TextView,"actual label/editor target");return (TextView)result[0];
    }
    private void tap(Activity a,String action,Find finder)throws Exception{
        // The diagnostic names the known fixture call site; never emit the
        // runtime resource ID or view text as a host-visible category.
        visual.stage("tap-"+action);
        diagnosticTarget=null;TextView view=target(finder);diagnosticTarget=view;
        if(view instanceof EditText)inputWindow=visual.focusEditor(a,(EditText)view,scrollId(a));
        else if(a==page&&(view.getId()==R.id.hiwear_login||view.getId()==R.id.hiwear_verify))
            visual.tap(a,view,scrollId(a),()->requireSubmissionValues(view.getId()));
        else visual.tap(a,view,scrollId(a));
    }
    private String saveOriginal(Bitmap b,String name)throws Exception{
        try(ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
            require(b.compress(Bitmap.CompressFormat.PNG,100,bytes),"original compositor PNG");
            if(shotWidth==0){shotWidth=b.getWidth();shotHeight=b.getHeight();}
            require(shotWidth==b.getWidth()&&shotHeight==b.getHeight(),"same physical display");
            byte[] png=bytes.toByteArray(),digest=java.security.MessageDigest.getInstance("SHA-256").digest(png);
            StringBuilder hex=new StringBuilder();for(byte v:digest)hex.append(String.format(Locale.ROOT,"%02x",v&255));
            File out=new File(context.getFilesDir(),"hiwear-account");require(out.isDirectory()||out.mkdirs(),"private evidence");
            try(FileOutputStream stream=new FileOutputStream(new File(out,name+".b64"))){stream.write(Base64.encode(png,Base64.NO_WRAP));}
            return hex.toString();
        }
    }
    private void shot(String stage,Find finder,int expectedChecked)throws Exception{
        visual.stage("shot-"+stage);diagnosticTarget=null;TextView view=target(finder);diagnosticTarget=view;
        try(HiwearAccountVisualEvidence.Proof proof=visual.reveal(page,view,scrollId(page),false)){
            int expectedConsents;
            switch(stage){
                case "remember-on":case "provider":case "challenge":expectedConsents=1;break;
                case "trust-on":expectedConsents=2;break;
                case "remember":case "trust":case "history-file":case "history":expectedConsents=0;break;
                default:throw new AssertionError("unknown consent evidence stage");
            }
            require(proof.checked==expectedChecked&&proof.consents==expectedConsents,
                    "actual target and BOTH independent consent states in both capture frames");
            require(proof.window==visual.awaitOwner(page),"same exact screenshot window owner");
            String base="hiwear-account-"+tag+"-"+stage;
            String first=saveOriginal(proof.first,base+"-first.png"),second=saveOriginal(proof.second,base+".png");
            Rect ink=proof.ink,vp=proof.viewport;
            require(proof.logicalRound==tag.startsWith("round-"),"observed logical profile matches test selection");
            receipts.add("ACCOUNT_UI_FRAME account-"+tag+" "+stage+" sha="+first+","+second+" px="+shotWidth+"x"+shotHeight+
                    " owner="+proof.owner+" window="+proof.window+" native="+(proof.nativeRound?1:0)+" logical="+(proof.logicalRound?1:0)+
                    " viewport="+vp.left+","+vp.top+","+vp.right+","+vp.bottom+" point="+proof.x+","+proof.y+" ink="+ink.left+","+ink.top+","+ink.right+","+ink.bottom+
                    " q="+(int)Math.round(proof.firstScore[0]*1000)+","+(int)Math.round(proof.secondScore[0]*1000)+
                    " contrast="+(int)Math.round(proof.firstScore[1])+","+(int)Math.round(proof.secondScore[1])+
                    " checked="+proof.checked+" consentMask="+proof.consents+" scroll="+proof.scroll);
        }
    }
    /** Real account screen, after every ordinary login/transfer/owner assertion.
     * Change only fixture-view geometry, never the production inset listener or
     * acceptance gestures. Restore all layout params before normal retirement. */
    private void verifyStableInsets()throws Exception {
        visual.stage("stable-inset-control");
        final int owner=visual.awaitOwner(page);
        final ScrollView scroll=page.findViewById(R.id.hiwear_account_scroll);
        final View parent=(View)scroll.getParent();
        final View decor=page.getWindow().getDecorView();
        final RelativeLayout.LayoutParams params=(RelativeLayout.LayoutParams)scroll.getLayoutParams();
        final int layoutHeight=params.height,margin=params.topMargin;
        final float translation=parent.getTranslationY();
        final AtomicInteger layouts=new AtomicInteger();
        View.OnLayoutChangeListener observation=(v,l,t,r,b,ol,ot,or,ob)->layouts.incrementAndGet();
        final int[][] before={null},movedRows=new int[2][],resized={null};
        final int[] physical=new int[3];
        final boolean[] round={false};
        Throwable primary=null;
        try {
            main(()->scroll.addOnLayoutChangeListener(observation));
            insetFrames(scroll);
            main(()->{
                before[0]=insetSnapshot(scroll,parent,decor);
                android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
                page.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
                ScreenProfile.Profile profile=ScreenProfile.current(page);
                round[0]=profile.deviceRound||profile.roundUi;
                physical[0]=dm.widthPixels;physical[1]=dm.heightPixels;
                int side=page.getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
                physical[2]=com.RobinNotBad.BiliClient.util.RoundGeometry.verticalInsetForWidth(dm.widthPixels,dm.heightPixels,
                        Math.max(0,scroll.getWidth()-scroll.getPaddingLeft()-scroll.getPaddingRight()-2*side));
            });
            int[] baseline=before[0];int top=baseline[0],height=baseline[5],origin=baseline[0]-baseline[1];
            require(height>16&&top>1&&baseline[4]==baseline[11]&&baseline[3]-baseline[4]==origin,
                    "stable full account window baseline");
            requireInsets(baseline,round[0],physical[1],physical[2],top,height,baseline);
            // Reproduce the original measured -103px API19 position, then a
            // positive viewport position while its ancestor is still displaced.
            int[] targets={-Math.min(103,height/2+2),1};
            for(int i=0;i<targets.length;i++){
                final int requested=targets[i],nextHeight=height-i-1;
                int previous=layouts.get();
                main(()->{parent.setTranslationY(translation+requested-top);
                    params.height=nextHeight;scroll.setLayoutParams(params);});
                insetFrames(scroll);
                final int[][] moved={null},restored={null};
                main(()->{
                    moved[0]=insetSnapshot(scroll,parent,decor);
                    int count=layouts.get();
                    parent.setTranslationY(translation); // NO layout request, position-only restoration
                    restored[0]=insetSnapshot(scroll,parent,decor);
                    require(layouts.get()==count,"position-only restoration must not lay out");
                });
                int[] a=moved[0],b=restored[0];movedRows[i]=a;
                require(layouts.get()>previous&&a[5]==nextHeight&&Math.abs(a[0]-requested)<=1&&
                        (requested<0?a[0]<0:a[0]>=0)&&a[2]<0&&a[0]-a[1]==origin&&b[0]-b[1]==origin&&
                        b[0]==top&&b[5]==nextHeight,"actual ancestor offset and unchanged window origin");
                // The old updater writes 135/136px on the deep fixture, and
                // retains it on position-only restoration; this checks both
                // states even if the first assertion is about the moved view.
                requireInsets(a,round[0],physical[1],physical[2],top,nextHeight,baseline);
                requireInsets(b,round[0],physical[1],physical[2],top,nextHeight,baseline);
                insetFrames(scroll);
                final int[][] settled={null};main(()->settled[0]=insetSnapshot(scroll,parent,decor));
                requireInsets(settled[0],round[0],physical[1],physical[2],top,nextHeight,baseline);
            }
            // Real stable layout offset and viewport height still affect the
            // original circle equation; do not freeze the initial padding.
            main(()->{params.topMargin=margin+3;params.height=height-8;scroll.setLayoutParams(params);});
            insetFrames(scroll);
            main(()->resized[0]=insetSnapshot(scroll,parent,decor));
            require(resized[0][0]==top+3&&resized[0][5]==height-8&&resized[0][0]-resized[0][1]==origin&&
                    resized[0][10]==baseline[10]+3,"actual stable layout offset and resize");
            requireInsets(resized[0],round[0],physical[1],physical[2],top+3,height-8,baseline);
        }catch(Throwable failure){primary=failure;rethrow(failure);}
        finally {
            try{
                main(()->{parent.setTranslationY(translation);params.topMargin=margin;params.height=layoutHeight;
                    scroll.setLayoutParams(params);scroll.removeOnLayoutChangeListener(observation);});
                insetFrames(scroll);
                if(primary==null){
                    final int[][] clean={null};main(()->clean[0]=insetSnapshot(scroll,parent,decor));
                    int[] original=before[0];
                    require(clean[0][0]==original[0]&&clean[0][5]==original[5],"stable layout restored");
                    requireInsets(clean[0],round[0],physical[1],physical[2],original[0],original[5],original);
                }
            }catch(Throwable cleanup){if(primary!=null)primary.addSuppressed(cleanup);else rethrow(cleanup);}
        }
        require(visual.awaitOwner(page)==owner,"same focused owner after inset fixture cleanup");
        // Numeric-only proof in the existing account receipt (no credentials).
        int[] b=before[0],d=movedRows[0],p=movedRows[1],r=resized[0];
        insetWitness=(b[0]-b[1])+","+b[0]+","+d[0]+","+p[0]+","+b[5]+","+physical[2]+","+
                b[6]+","+b[7]+","+d[6]+","+d[7]+","+p[6]+","+p[7]+","+r[6]+","+r[7];
    }
    private void insetFrames(View view)throws Exception {
        CountDownLatch frames=new CountDownLatch(1);
        main(()->view.postOnAnimation(()->view.postOnAnimation(frames::countDown)));
        require(frames.await(2,TimeUnit.SECONDS),"actual inset layout frames");
    }
    private static int[] insetSnapshot(View scroll,View parent,View decor){
        int[] sc=new int[2],win=new int[2],pc=new int[2],dc=new int[2],dw=new int[2];
        scroll.getLocationOnScreen(sc);scroll.getLocationInWindow(win);
        parent.getLocationOnScreen(pc);decor.getLocationOnScreen(dc);decor.getLocationInWindow(dw);
        return new int[]{sc[1],win[1],pc[1],dc[1],dw[1],scroll.getHeight(),scroll.getPaddingTop(),
                scroll.getPaddingBottom(),scroll.getPaddingLeft(),scroll.getPaddingRight(),scroll.getTop(),decor.getTop()};
    }
    private static void requireInsets(int[] actual,boolean round,int screenHeight,int inset,int top,int height,int[] baseline){
        int expectedTop=round?Math.max(0,inset-top):0;
        int expectedBottom=round?Math.max(0,top+height+inset-screenHeight):0;
        if(expectedTop+expectedBottom>=height){expectedTop=0;expectedBottom=0;}
        require(actual[5]==height&&actual[6]==expectedTop&&actual[7]==expectedBottom&&
                actual[8]==baseline[8]&&actual[9]==baseline[9],
                "stable layout inset wanted="+expectedTop+","+expectedBottom+" actual="+actual[6]+","+actual[7]+
                        " screenY="+actual[0]+" height="+height+" origin="+(actual[0]-actual[1]));
    }

    private void receipt()throws Exception{
        require(receipts.size()==8,"eight paired actual full-glyph evidence stages");
        require(insetWitness!=null,"actual stable layout inset control completed");
        if(fixtureIme!=null)require(fixtureIme.complete(),"eight real fixture IME commits and exact original route restored");
        receipts.add("ACCOUNT_UI account-"+tag+" consent=true mfa=true cancelled=true replaced=true backup=true history=true exported=true sharedChooser=true restored=true stableInsets=true insetGeometry="+insetWitness+" width="+shotWidth+" height="+shotHeight+
                (fixtureIme==null?"":" fixtureImeCommits=8 imeRestored=true stockHandwriting=NOT_RUN"));
        try(FileOutputStream out=new FileOutputStream(new File(context.getFilesDir(),"hiwear-account/hiwear-account-"+tag+".txt"))){
            for(String line:receipts){
                out.write((line+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                android.os.Bundle status=new android.os.Bundle();
                boolean legacy=runner.getClass().getName().endsWith(".KitkatWatchUiDeviceTest");
                status.putString("stream",legacy?line:"\n"+line+"\n");
                runner.sendStatus(legacy?0:2,status); // bind both raw framework and raw JUnit capture, never sidecar alone
            }
        }
    }
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}

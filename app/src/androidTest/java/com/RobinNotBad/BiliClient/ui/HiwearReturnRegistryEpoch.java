package com.RobinNotBad.BiliClient.ui;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementActivity;
import com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import static com.RobinNotBad.BiliClient.ui.HiwearObserverEpochPolicy.Config;

/**
 * Round hosted API30 account-return fixture only. Re-register the fixture's
 * owned interactive observer once at a proved retired-window epoch; the
 * original remote owner, glyph/frame, actual touch and request tests still run.
 */
@androidx.annotation.RequiresApi(30)
public final class HiwearReturnRegistryEpoch implements AutoCloseable {
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    private static final String TAG="HiwearRegistryEpoch";
    private static final int WINDOWS=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
    private final UiAutomation ui;
    private final HiwearWindowObserver delegate;
    private final Config off,on;
    private Pin pin;
    private boolean used,closed;

    private HiwearReturnRegistryEpoch(UiAutomation ui,HiwearWindowObserver delegate,Config off,Config on){
        this.ui=ui;this.delegate=delegate;this.off=off;this.on=on;
    }
    private static Config snapshot(AccessibilityServiceInfo info){
        return info==null?null:new Config(info.flags,info.eventTypes,info.feedbackType,info.notificationTimeout,
                info.getInteractiveUiTimeoutMillis(),info.getNonInteractiveUiTimeoutMillis(),
                info.getCapabilities(),info.packageNames);
    }
    private static Config inspect(UiAutomation ui){
        try{return snapshot(ui.getServiceInfo());}
        catch(RuntimeException unavailable){return null;}
    }
    public static HiwearReturnRegistryEpoch open(UiAutomation ui,Activity notice){
        boolean exclusiveBefore=exclusive(notice);
        Config before=inspect(ui);
        // The original observer returns a scope only if its own read found the
        // bit OFF and it attempted the existing OFF→ON subscription.
        HiwearWindowObserver delegate=HiwearWindowObserver.open(ui);
        try{
            Config after=inspect(ui);
            boolean owned=delegate!=null&&before!=null&&(before.flags&WINDOWS)==0
                    &&before.flags(before.flags|WINDOWS).same(after)&&exclusiveBefore&&exclusive(notice);
            return new HiwearReturnRegistryEpoch(ui,delegate,owned?before:null,owned?after:null);
        }catch(RuntimeException|Error failure){
            try{if(delegate!=null)delegate.close();}
            catch(Throwable cleanup){if(cleanup!=failure)failure.addSuppressed(cleanup);}
            throw failure;
        }
    }
    private static boolean profile(Activity a){
        DisplayMetrics metrics=new DisplayMetrics();a.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        ScreenProfile.Profile screen=ScreenProfile.current(a);
        return metrics.widthPixels==384&&metrics.heightPixels==384&&screen.deviceRound&&!screen.roundUi
                &&a.getPackageManager().hasSystemFeature("android.hardware.type.watch");
    }
    public static boolean eligible(Activity notice,Activity retired){
        try{
            return BuildConfig.DEBUG&&Build.VERSION.SDK_INT==30
                    &&("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                    &&notice!=null&&retired!=null&&notice.getClass()==HiwearAnnouncementActivity.class
                    &&retired.getClass()==HiwearAccountActivity.class&&PKG.equals(notice.getPackageName())
                    &&PKG.equals(retired.getPackageName())&&profile(retired);
        }catch(RuntimeException unavailable){return false;}
    }
    private static boolean alone(Context context){
        AccessibilityManager manager=(AccessibilityManager)context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        if(manager==null)return false;
        // Default runner.getUiAutomation() suppresses other services; also
        // refuse any configured or effective service instead of changing it.
        String configured=Settings.Secure.getString(context.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        java.util.List<AccessibilityServiceInfo> enabled=manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
        return (configured==null||configured.trim().isEmpty())&&enabled!=null&&enabled.isEmpty();
    }
    private static boolean exclusive(Context context){
        try{return alone(context);}
        catch(RuntimeException|AssertionError unavailable){return false;}
    }
    private boolean sameAutomation(Instrumentation runner,UiAutomation actual){
        try{return actual==ui&&runner.getUiAutomation()==ui;}
        catch(RuntimeException|AssertionError unavailable){return false;}
    }
    private static final class Pin {
        final Activity notice,retired;
        final View decor,old;
        final IBinder token,oldToken;
        final int outgoing;
        int current=-1;
        Pin(Activity notice,Activity retired,View decor,View old,IBinder token,IBinder oldToken,int outgoing){
            this.notice=notice;this.retired=retired;this.decor=decor;this.old=old;
            this.token=token;this.oldToken=oldToken;this.outgoing=outgoing;
        }
        boolean returned(){
            if(notice.getWindow().peekDecorView()!=decor||retired.getWindow().peekDecorView()!=old
                    ||decor.getWindowToken()!=token||old.getWindowToken()!=null||old.isAttachedToWindow()
                    ||!(retired instanceof LifecycleOwner)
                    ||((LifecycleOwner)retired).getLifecycle().getCurrentState()!=Lifecycle.State.DESTROYED
                    ||!retired.isDestroyed()||notice.isFinishing()||notice.isDestroyed()
                    ||!decor.isAttachedToWindow()||!decor.isShown()||decor.getWindowVisibility()!=View.VISIBLE
                    ||decor.getDisplay()==null||decor.getDisplay().getDisplayId()!=0
                    ||!notice.hasWindowFocus())return false;
            AccessibilityNodeInfo local=decor.createAccessibilityNodeInfo();
            if(local==null)return false;
            try{
                int id=local.getWindowId();
                if(id<0||id==Integer.MAX_VALUE||id==outgoing||!local.isVisibleToUser()
                        ||!PKG.contentEquals(local.getPackageName()==null?"":local.getPackageName()))return false;
                if(current<0)current=id;
                return current==id;
            }finally{local.recycle();}
        }
    }
    public void capture(Instrumentation runner,UiAutomation actual,Activity notice,Activity retired,int outgoing){
        if(off==null||on==null||used||closed||!sameAutomation(runner,actual)||!eligible(notice,retired)||!exclusive(notice)
                ||outgoing<0||outgoing==Integer.MAX_VALUE)return;
        try{
            runner.runOnMainSync(()->{
                View decor=notice.getWindow().peekDecorView(),old=retired.getWindow().peekDecorView();
                if(decor==null||old==null||decor==old||!decor.isAttachedToWindow()
                        ||!old.isAttachedToWindow()||!retired.hasWindowFocus())return;
                IBinder token=decor.getWindowToken(),oldToken=old.getWindowToken();
                if(token==null||oldToken==null||token==oldToken)return;
                AccessibilityNodeInfo outbound=old.createAccessibilityNodeInfo();
                if(outbound==null)return;
                try{
                    if(outbound.getWindowId()!=outgoing||!outbound.isVisibleToUser()
                            ||!PKG.contentEquals(outbound.getPackageName()==null?"":outbound.getPackageName()))return;
                }finally{outbound.recycle();}
                pin=new Pin(notice,retired,decor,old,token,oldToken,outgoing);
            });
        }catch(RuntimeException|AssertionError unavailable){pin=null;}
    }
    public void renew(Instrumentation runner,UiAutomation actual){
        if(used||closed)return;
        used=true;
        Pin witness=pin;
        if(off==null||on==null||delegate==null||witness==null||!sameAutomation(runner,actual)){
            Log.i(TAG,"NO_RENEWAL_UNOWNED_OR_UNPINNED");
            return;
        }
        HiwearObserverEpochPolicy.Port port=new HiwearObserverEpochPolicy.Port(){
            @Override public Config read(){return inspect(ui);}
            @Override public boolean valid(){
                if(closed||!eligible(witness.notice,witness.retired)||!profile(witness.notice)||!exclusive(witness.notice))return false;
                boolean[] valid={false};
                runner.runOnMainSync(()->valid[0]=witness.returned());
                return valid[0]&&exclusive(witness.notice);
            }
            @Override public boolean staleSnapshot(){
                return HiwearReturnProbe.matchesRetiredRegistry(ui,witness.notice,witness.decor,witness.token,
                        witness.current,witness.outgoing,witness.retired);
            }
            @Override public boolean change(Config expected,Config desired){
                AccessibilityServiceInfo info;
                try{info=ui.getServiceInfo();}
                catch(RuntimeException unavailable){return false;}
                if(!expected.same(snapshot(info))||!expected.flags(desired.flags).same(desired))return false;
                info.flags=desired.flags;
                ui.setServiceInfo(info);
                return true;
            }
        };
        boolean renewed=HiwearObserverEpochPolicy.rotate(off,on,WINDOWS,port);
        Log.i(TAG,renewed?"RENEWED_OBSERVER_ONLY":"NO_RENEWAL_EXCLUSIVE_EPOCH_NOT_PROVEN");
    }
    @Override public void close(){
        closed=true;
        if(delegate!=null)delegate.close();
    }
}

package com.RobinNotBad.BiliClient.ui;

import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.activity.DialogActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** API29 red-only contrast; patterned on the existing HiwearReturnProbe.
 * Never refreshes a root, changes observer flags, dismisses a window or injects touch. */
final class ReplyRetirementProbe {
    static final String UNKNOWN="mapping=UNKNOWN";
    private static final long BUDGET=2400;
    private final long end=SystemClock.uptimeMillis()+BUDGET;
    private final int hostId,oldId;
    private final Rect display;
    private final String third;
    private final AtomicReference<ParcelFileDescriptor> opened=new AtomicReference<>();

    private ReplyRetirementProbe(int hostId,int oldId,Rect display,String third){
        this.hostId=hostId;this.oldId=oldId;this.display=new Rect(display);this.third=third;
    }

    static String read(UiAutomation ui,ActivityScenario<SettingRepliesActivity> screen,ReplyFragment fragment,
                       String pkg,DialogActivity dialog,View retired,int hostId,int oldId,Rect display,String third){
        if(!BuildConfig.DEBUG||Build.VERSION.SDK_INT!=29||
                !("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                ||!ReplyRetirementDumpEvidence.PKG.equals(pkg)||ui==null||retired==null||
                !pkg.equals(dialog.getPackageName())||hostId<0||oldId<0||hostId==oldId
                ||display.isEmpty()||display.left!=0||display.top!=0||display.right>4096||display.bottom>4096)
            return UNKNOWN;
        return new ReplyRetirementProbe(hostId,oldId,display,third).contrast(ui,screen,fragment,dialog,retired);
    }

    private String contrast(UiAutomation ui,ActivityScenario<SettingRepliesActivity> screen,ReplyFragment fragment,
                            DialogActivity dialog,View retired){
        FutureTask<String> job=new FutureTask<>(()->{
            Sample before=sample(ui,screen,fragment,dialog,retired);
            check();
            int navUid=ReplyRetirementDumpEvidence.navigationWindowUid(capture(ui,"dumpsys -t 1 window windows"),before.uid);
            check();
            String input=navUid<0?ReplyRetirementDumpEvidence.UNKNOWN:
                    ReplyRetirementDumpEvidence.input(capture(ui,"dumpsys -t 1 input"),
                    before.uid,navUid,display.right,display.bottom,before.swipeX,before.swipeTop,before.swipeBottom,
                    new int[]{before.other.left,before.other.top,before.other.right,before.other.bottom});
            check();
            Sample after=sample(ui,screen,fragment,dialog,retired);
            check();
            if(!before.same(after))return UNKNOWN+" bracket=CHANGED";
            // Stable endpoint samples are not an atomic cross-service snapshot.
            // No identity or lack of obstruction is inferred from overlapping rectangles.
            return UNKNOWN+" bracket=STABLE oldId="+oldId+" hostId="+hostId+" otherId="+before.otherId+
                    " otherBounds="+before.other.toShortString()+" list="+before.list.toShortString()+
                    " swipe="+before.swipeX+":"+before.swipeBottom+"->"+before.swipeTop+
                    " wmSystemNavigation="+(navUid<0?"UNKNOWN":"OBSERVED")+
                    " input="+input;
        });
        Thread thread=new Thread(job,"ReplyRetirementContrast");
        thread.setDaemon(true);
        try{
            thread.start();
            String result=job.get(remaining(),TimeUnit.MILLISECONDS);
            check();
            return result;
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            return UNKNOWN;
        }catch(Exception unavailable){return UNKNOWN;}
        finally{job.cancel(true);close(opened.getAndSet(null));}
    }

    // Fixed dumps only. Use the HiWear bounded descriptor/EOF approach, plus
    // explicit shell exit status. Never log, persist or return partial raw output.
    private String capture(UiAutomation ui,String command){
        ParcelFileDescriptor fd=null;
        try{
            check();
            fd=ui.executeShellCommand(command+"; printf '\\nRB_REPLY_DUMP_RC=%s\\n' \"$?\"");
            if(fd==null)return null;
            opened.set(fd);
            check();
            try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(fd);
                ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] block=new byte[4096];int n;
                while((n=in.read(block))!=-1){
                    check();
                    if(n==0||bytes.size()+n>ReplyRetirementDumpEvidence.MAX_BYTES)return null;
                    bytes.write(block,0,n);
                }
                check();
                return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
            }
        }catch(Exception unavailable){return null;}
        finally{if(fd!=null&&opened.compareAndSet(fd,null))close(fd);}
    }
    private static void close(ParcelFileDescriptor fd){
        if(fd!=null)try{fd.close();}catch(Exception ignored){}
    }
    private long remaining(){
        long left=end-SystemClock.uptimeMillis();
        if(left<=0||Thread.currentThread().isInterrupted())throw new IllegalStateException();
        return left;
    }
    private void check(){remaining();}
    private static void need(boolean ok){if(!ok)throw new IllegalStateException();}
    private static final class Sample {
        final Rect other=new Rect(),list=new Rect();
        int otherId=-1,uid=-1,swipeX,swipeTop,swipeBottom;
        View decor;IBinder token;
        boolean same(Sample s){
            return uid==s.uid&&otherId==s.otherId&&other.equals(s.other)&&list.equals(s.list)
                    &&decor==s.decor&&token==s.token&&swipeX==s.swipeX&&swipeTop==s.swipeTop&&swipeBottom==s.swipeBottom;
        }
    }
    private Sample sample(UiAutomation ui,ActivityScenario<SettingRepliesActivity> screen,ReplyFragment fragment,
                          DialogActivity dialog,View retired){
        check();
        Sample s=new Sample();
        List<AccessibilityWindowInfo> windows=ui.getWindows();
        need(windows!=null);
        try{
            need(windows.size()==3);
            Set<Integer> ids=new HashSet<>();
            for(AccessibilityWindowInfo w:windows){
                need(w!=null&&ids.add(w.getId()));
                Rect r=new Rect();w.getBoundsInScreen(r);
                boolean host=w.getId()==hostId,old=w.getId()==oldId;
                if(host||old)need(w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION&&w.getLayer()==(host?0:1)
                            &&w.isActive()==host&&w.isFocused()==host&&display.equals(r));
                else{
                    need(w.getLayer()==2&&!w.isActive()&&!w.isFocused()&&!r.isEmpty()&&display.contains(r)
                            &&(w.getId()+":"+w.getType()+":"+w.getLayer()+":"+r.toShortString()+" ").equals(third));
                    s.otherId=w.getId();s.other.set(r);
                }
            }
            need(ids.contains(hostId)&&ids.contains(oldId)&&s.otherId>=0);
        }finally{for(AccessibilityWindowInfo w:windows)if(w!=null)w.recycle();}
        check();
        // ActivityScenario stays on the worker side of the same outer deadline.
        // A late main callback is read-only and checks its deadline before doing work.
        screen.onActivity(a->{
            check();
            need(a.getClass()==SettingRepliesActivity.class&&ReplyRetirementDumpEvidence.PKG.equals(a.getPackageName())
                    &&a.hasWindowFocus()&&fragment.isResumed()
                    &&dialog.getLifecycle().getCurrentState()==Lifecycle.State.DESTROYED&&!retired.isAttachedToWindow()
                    &&retired.getWindowToken()==null);
            View decor=a.getWindow().peekDecorView();
            need(decor!=null&&decor!=retired&&decor.isAttachedToWindow()&&decor.isShown()&&decor.hasWindowFocus()
                    &&decor.getWindowToken()!=null&&decor.getDisplay()!=null&&decor.getDisplay().getDisplayId()==0);
            s.decor=decor;s.token=decor.getWindowToken();s.uid=a.getApplicationInfo().uid;
            // Read only our current decor's local node ID, not foreign roots or text.
            AccessibilityNodeInfo node=decor.createAccessibilityNodeInfo();
            need(node!=null);
            try{need(node.getWindowId()==hostId&&node.isVisibleToUser()&&
                    ReplyRetirementDumpEvidence.PKG.contentEquals(node.getPackageName()));}
            finally{node.recycle();}
            RecyclerView rv=fragment.recyclerView;
            need(rv!=null&&rv.hasWindowFocus()&&rv.getWindowToken()==s.token&&rv.isShown()
                    &&rv.getLocalVisibleRect(s.list));
            int[] xy=new int[2];rv.getLocationOnScreen(xy);s.list.offset(xy[0],xy[1]);
            need(!s.list.isEmpty()&&display.contains(s.list));
            // Same existing gesture coordinates as swipeForward; no simulated input.
            s.swipeX=s.list.centerX();s.swipeTop=s.list.top+s.list.height()/4;
            s.swipeBottom=s.list.bottom-s.list.height()/4;
            need(s.swipeTop<=s.swipeBottom&&s.swipeBottom<display.bottom);
            check();
        });
        check();
        return s;
    }
}

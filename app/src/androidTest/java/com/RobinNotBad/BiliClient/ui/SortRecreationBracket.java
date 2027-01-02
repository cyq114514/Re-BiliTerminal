package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.activity.settings.AudioPlayerMoreSortActivity;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Opt-in post-rejection evidence. No input, waiting for idle, rebind or verdict. */
@androidx.annotation.RequiresApi(30)
final class SortRecreationBracket {
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    private final Activity host, old;
    private final View oldDecor;
    private final int expected;
    private final AtomicReference<Activity> resumed;
    private final long start, deadline;
    private final boolean square;
    private View decor;
    private IBinder token;
    private volatile String stage="initial";

    private SortRecreationBracket(Activity host, Activity old, View oldDecor, int expected,
                                  AtomicReference<Activity> resumed, long start, long deadline, boolean square) {
        this.host=host; this.old=old; this.oldDecor=oldDecor; this.expected=expected;
        this.resumed=resumed; this.start=start; this.deadline=deadline; this.square=square;
    }

    static void capture(Instrumentation inst, Activity host, Activity old, View oldDecor,
                        int expected, AtomicReference<Activity> resumed, long deadline, boolean strongEmpty) {
        if(Build.VERSION.SDK_INT!=30 || !BuildConfig.DEBUG)return;
        String mode=InstrumentationRegistry.getArguments().getString("sortRepro");
        boolean square="square-v1".equals(mode);
        if(!"round-v1".equals(mode)&&!square)return;
        if(square&&(!strongEmpty||!(host instanceof AudioPlayerMoreSortActivity)))return;
        long start=SystemClock.uptimeMillis();
        if(start<deadline || host==null || old==host || host.getClass()!=old.getClass()
                || expected<0 || expected==Integer.MAX_VALUE || !PKG.equals(host.getPackageName())
                || !PKG.equals(old.getPackageName())
                || !("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE)))return;
        SortRecreationBracket probe=new SortRecreationBracket(host,old,oldDecor,expected,resumed,start,deadline,square);
        FutureTask<byte[]> task=new FutureTask<>(()->probe.read(inst.getUiAutomation()));
        Thread thread=new Thread(task,"sort-post-failure");
        thread.setDaemon(true);
        try {
            thread.start();
            // The worker has no file access. Late results can never publish a frame.
            byte[] png=task.get(probe.remaining(),TimeUnit.MILLISECONDS);
            probe.remaining();
            File dir=inst.getTargetContext().getFilesDir();
            if(square){
                File shot=new File(dir,"sort-square-post.png"), text=new File(dir,"sort-square-post.txt");
                boolean complete=false;
                try{
                    need(!shot.exists()&&!text.exists());
                    try(FileOutputStream out=new FileOutputStream(shot)){out.write(png);}
                    probe.remaining();
                    try(FileOutputStream out=new FileOutputStream(text)){
                        out.write(probe.receipt.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    probe.remaining();
                    complete=true;
                } finally {if(!complete){shot.delete();text.delete();}}
            } else {
                try(FileOutputStream out=new FileOutputStream(new File(dir,"sort-post.png"))){out.write(png);}
                try(FileOutputStream out=new FileOutputStream(new File(dir,"sort-post.txt"))){
                    out.write(probe.receipt.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        } catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
        } catch(Exception unavailable){
            android.util.Log.w("AU-QA","SORT_POST unavailable stage="+probe.stage+" elapsedMs="+(SystemClock.uptimeMillis()-start));
        } finally {task.cancel(true);}
    }

    private long remaining(){
        long left=start+1500-SystemClock.uptimeMillis();
        need(left>0&&!Thread.currentThread().isInterrupted());
        return left;
    }

    private static void need(boolean ok){if(!ok)throw new IllegalStateException();}

    private String local() throws Exception {
        Handler handler=new Handler(Looper.getMainLooper());
        FutureTask<String> read=new FutureTask<>(()->{
            remaining();
            View v=host.getWindow().peekDecorView();
            need(v!=null&&v!=oldDecor&&resumed.get()==host&&!host.isFinishing()&&!host.isDestroyed()
                    &&host.hasWindowFocus()&&v.isAttachedToWindow()&&v.hasWindowFocus()&&v.isShown()
                    &&old.isDestroyed()&&!oldDecor.isAttachedToWindow()&&oldDecor.getWindowToken()==null
                    &&old instanceof LifecycleOwner
                    &&((LifecycleOwner)old).getLifecycle().getCurrentState()==Lifecycle.State.DESTROYED
                    &&host instanceof LifecycleOwner
                    &&((LifecycleOwner)host).getLifecycle().getCurrentState()==Lifecycle.State.RESUMED);
            if(decor==null){decor=v;token=v.getWindowToken();}
            need(decor==v&&token!=null&&token==v.getWindowToken());
            AccessibilityNodeInfo node=v.createAccessibilityNodeInfo();
            need(node!=null);
            try {
                need(node.getWindowId()==expected&&PKG.equals(node.getPackageName()));
                Rect rect=new Rect();
                boolean shown=v.getGlobalVisibleRect(rect)&&!rect.isEmpty();
                Rect local=new Rect();node.getBoundsInScreen(local);
                return "localMs="+SystemClock.uptimeMillis()+" resumed=true focused=true oldDestroyed=true oldDetached=true shown="+shown
                        +" size="+v.getWidth()+"x"+v.getHeight()+" laidOut="+v.isLaidOut()
                        +" global="+rect.toShortString()+" node="+local.toShortString()
                        +" layoutPending="+v.isLayoutRequested()+" localVisible="+node.isVisibleToUser();
            }finally{node.recycle();}
        });
        need(handler.post(read));
        try{return read.get(remaining(),TimeUnit.MILLISECONDS);}
        finally{read.cancel(false);handler.removeCallbacks(read);}
    }

    private String windows(UiAutomation ui){
        remaining();
        List<AccessibilityWindowInfo> list=ui.getWindows();
        need(list!=null);
        try{
            need(list.size()==1);
            AccessibilityWindowInfo w=list.get(0);
            need(w.getId()==expected&&w.getDisplayId()==0&&w.isActive()&&w.isFocused()
                    &&w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION);
            Rect bounds=new Rect();w.getBoundsInScreen(bounds);
            AccessibilityNodeInfo root=w.getRoot();
            need(root!=null);
            try {
                need(root.refresh()&&root.getWindowId()==expected&&PKG.equals(root.getPackageName()));
                Rect box=new Rect();root.getBoundsInScreen(box);
                return " registryMs="+SystemClock.uptimeMillis()+" singleOwner=true active=true focusedWindow=true fresh=true"
                        +" window="+bounds.toShortString()+" root="+box.toShortString()
                        +" rootVisible="+root.isVisibleToUser();
            }finally{root.recycle();}
        }finally{for(AccessibilityWindowInfo w:list)w.recycle();}
    }

    private String receipt;
    private byte[] read(UiAutomation ui)throws Exception{
        need(host.getResources().getConfiguration().isScreenRound()!=square
                &&host.getPackageManager().hasSystemFeature("android.hardware.type.watch"));
        if(square){
            android.util.DisplayMetrics physical=new android.util.DisplayMetrics();
            host.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
            need(physical.widthPixels==360&&physical.heightPixels==360&&physical.densityDpi==320
                    &&host.getResources().getConfiguration().densityDpi==320
                    &&host.getResources().getDisplayMetrics().densityDpi==320);
        }
        stage="registryBefore";String pre=windows(ui);
        stage="decorBefore";String before=local();
        remaining();
        stage="capture";long requested=SystemClock.uptimeMillis();
        Bitmap frame=ui.takeScreenshot();
        need(frame!=null);
        try {
            long returned=SystemClock.uptimeMillis();
            remaining();
            stage="decorAfter";String after=local();
            stage="registryAfter";String post=windows(ui);
            stage="encode";long end=SystemClock.uptimeMillis();
            int size=square?360:384;
            need(frame.getWidth()==size&&frame.getHeight()==size);
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            need(frame.compress(Bitmap.CompressFormat.PNG,100,data));
            remaining();
            receipt=(square?"SORT_POST_SQUARE_V1 afterFailure=true scale=100 ":"SORT_POST_V1 afterFailure=true ")+"target="+host.getClass().getSimpleName()
                    +" oldActivity="+System.identityHashCode(old)+" nextActivity="+System.identityHashCode(host)
                    +" nextId="+expected+" deadlineMs="+deadline+" probeStartMs="+start+" requestMs="+requested
                    +" returnedMs="+returned+" bracketEndMs="+end+" delayFromDeadlineMs="+(requested-deadline)
                    +"\nbefore "+before+pre+"\nafter "+after+post+"\n";
            return data.toByteArray();
        }finally{frame.recycle();}
    }
}

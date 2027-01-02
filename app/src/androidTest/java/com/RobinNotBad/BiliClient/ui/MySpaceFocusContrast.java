package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** API19 failed My Space fixture only. Numeric/local ownership and fixed independent
 * categories; never reads foreign text, takes a frame, or restores focus.
 * Accessibility root and AMS error records cannot be atomically bound on API19. */
final class MySpaceFocusContrast {
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    private static final String UNKNOWN="UNKNOWN";
    private static final long BUDGET=1200;
    private final long end=SystemClock.uptimeMillis()+BUDGET;

    static void mark(String stage,int scale,long start,long when){
        if(Build.VERSION.SDK_INT!=19||!validScale(scale)||!("START".equals(stage)||"FAIL".equals(stage)))return;
        try{android.util.Log.i("MySpaceFocus",stage+" pid="+Process.myPid()+" scale="+scale+" start="+start+" when="+when);}
        catch(Throwable ignored){}
    }
    private static boolean validScale(int scale){return scale==100||scale==150||scale==180;}

    // BEGIN PURE MYSPACE CATEGORIES
    static String rootCategory(String owner){
        if(owner==null)return UNKNOWN;
        if(PKG.equals(owner))return "OWN";
        if("android".equals(owner))return "ANDROID_SYSTEM";
        if("com.android.systemui".equals(owner))return "SYSTEMUI";
        if("com.android.launcher".equals(owner)||"com.android.launcher2".equals(owner)||"com.android.launcher3".equals(owner))return "LAUNCHER";
        return "FOREIGN_OTHER";
    }
    static String errorCategory(int count,int condition,int crashed,int pid,int uid,int ownPid,int ownUid,String name){
        if(count!=1||condition!=crashed||pid<=0||uid<=0||pid==ownPid||uid==ownUid)return UNKNOWN;
        if("android.process.acore".equals(name))return "ACORE_NAME_CRASHED";
        if("com.android.email".equals(name))return "EMAIL_NAME_CRASHED";
        if("com.android.launcher".equals(name)||"com.android.launcher2".equals(name)||"com.android.launcher3".equals(name))return "LAUNCHER_NAME_CRASHED";
        return UNKNOWN;
    }
    // END PURE MYSPACE CATEGORIES

    static String capture(Instrumentation inst,Activity a,View target,FailureWindowWitness.Registry registry,
                          int scale,long start,long fail){
        String result="bracket=UNKNOWN root=UNKNOWN rootId=-1 am=UNKNOWN amStable=false";
        if(Build.VERSION.SDK_INT==19&&validScale(scale)&&PKG.equals(a.getPackageName())
                &&a.getClass().getName().equals("com.RobinNotBad.BiliClient.activity.user.MySpaceActivity")
                &&target!=null&&start>0&&fail>=start){
            result=new MySpaceFocusContrast().observe(inst,a,target,registry);
        }
        return "MYSPACE_FOREIGN_FOCUS schema=1 scale="+scale+" pid="+Process.myPid()+" start="+start+" fail="+fail
                +" sample="+SystemClock.uptimeMillis()+" "+result+" binding=UNKNOWN downstream=NOT_RUN";
    }
    private long remaining(){
        long left=end-SystemClock.uptimeMillis();
        if(left<=0||Thread.currentThread().isInterrupted())throw new IllegalStateException();
        return left;
    }
    private void check(){remaining();}
    private static void need(boolean ok){if(!ok)throw new IllegalStateException();}
    private static final class Local {
        View decor;IBinder token;
        boolean same(Local other){return other!=null&&decor==other.decor&&token==other.token;}
    }
    private Local local(Activity a,View target,FailureWindowWitness.Registry registry)throws Exception{
        FutureTask<Local> work=new FutureTask<>(()->{
            check();
            View d=a.getWindow().peekDecorView();
            need(registry.resumed(a)&&!a.hasWindowFocus()&&!a.isFinishing()&&!a.isDestroyed()&&d!=null
                    &&!d.hasWindowFocus()&&d.isAttachedToWindow()&&d.isShown()&&d.getWindowToken()!=null
                    &&target.isAttachedToWindow()&&target.isShown()&&!target.hasWindowFocus()
                    &&target.getRootView()==d&&target.getWindowToken()==d.getWindowToken()
                    &&target.getId()!=View.NO_ID&&a.findViewById(target.getId())==target);
            Local out=new Local();out.decor=d;out.token=d.getWindowToken();
            check();return out;
        });
        Handler handler=new Handler(Looper.getMainLooper());
        need(handler.post(work));
        try{return work.get(remaining(),TimeUnit.MILLISECONDS);}
        finally{work.cancel(false);handler.removeCallbacks(work);}
    }
    private static final class Root implements AutoCloseable {
        final AccessibilityNodeInfo node;
        final String owner,category;
        final int id;
        final Rect bounds=new Rect();
        Root(AccessibilityNodeInfo n){
            node=n;owner=n.getPackageName()==null?null:n.getPackageName().toString();
            category=rootCategory(owner);id=n.getWindowId();n.getBoundsInScreen(bounds);
        }
        boolean same(Root other){return other!=null&&node.equals(other.node)&&id==other.id&&owner.equals(other.owner)&&bounds.equals(other.bounds);}
        public void close(){node.recycle();}
    }
    private Root root(Instrumentation inst){
        check();
        AccessibilityNodeInfo node=inst.getUiAutomation().getRootInActiveWindow();
        if(node==null)return null;
        boolean keep=false;
        try{
            check(); // A late Binder result never starts another remote query.
            boolean refreshed=node.refresh();
            check();
            if(!refreshed||!node.isVisibleToUser()||!timeDefined(node.getWindowId()))return null;
            Root out=new Root(node);
            if("OWN".equals(out.category)||UNKNOWN.equals(out.category)||out.bounds.isEmpty())return null;
            check();keep=true;return out;
        }finally{if(!keep)node.recycle();}
    }
    private static boolean timeDefined(int value){return value>=0&&value<Integer.MAX_VALUE;}
    private static final class Am {
        int pid,uid;String category=UNKNOWN;
        boolean sameKnown(Am other){return other!=null&&!UNKNOWN.equals(category)&&category.equals(other.category)&&pid==other.pid&&uid==other.uid;}
    }
    private Am am(Instrumentation inst){
        check();
        Am out=new Am();
        try{
            ActivityManager manager=(ActivityManager)inst.getTargetContext().getSystemService(Context.ACTIVITY_SERVICE);
            if(manager==null)return out;
            check();
            List<ActivityManager.ProcessErrorStateInfo> errors=manager.getProcessesInErrorState();
            check();
            if(errors==null||errors.size()!=1||errors.get(0)==null)return out;
            ActivityManager.ProcessErrorStateInfo e=errors.get(0);
            out.category=errorCategory(errors.size(),e.condition,ActivityManager.ProcessErrorStateInfo.CRASHED,
                    e.pid,e.uid,Process.myPid(),Process.myUid(),e.processName);
            out.pid=e.pid;out.uid=e.uid;
        }catch(RuntimeException unavailable){return new Am();}
        check();return out;
    }
    private String observe(Instrumentation inst,Activity a,View target,FailureWindowWitness.Registry registry){
        final String unknown="bracket=UNKNOWN root=UNKNOWN rootId=-1 am=UNKNOWN amStable=false";
        FutureTask<String> job=new FutureTask<>(()->{
            Local before=local(a,target,registry);
            try(Root first=root(inst)){
                if(first==null)return unknown;
                Am one=am(inst);
                try(Root second=root(inst)){
                    Am two=am(inst);Local after=local(a,target,registry);check();
                    if(!before.same(after)||!first.same(second))return unknown;
                    boolean same=one.sameKnown(two);
                    return "bracket=STABLE root="+first.category+" rootId="+first.id
                            +" am="+(same?one.category:UNKNOWN)+" amStable="+same;
                }
            }
        });
        Thread thread=new Thread(job,"myspace-focus-contrast");thread.setDaemon(true);
        try{thread.start();String result=job.get(remaining(),TimeUnit.MILLISECONDS);check();return result;}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();return unknown;}
        catch(Exception unavailable){return unknown;}
        finally{job.cancel(true);}
    }
}

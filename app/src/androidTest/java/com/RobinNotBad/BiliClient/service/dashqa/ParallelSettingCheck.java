package com.RobinNotBad.BiliClient.service.dashqa;
import android.app.Activity;import android.app.Instrumentation;import android.content.Context;import android.content.Intent;
import android.graphics.Bitmap;import android.os.Build;import android.os.SystemClock;import android.view.accessibility.AccessibilityNodeInfo;
import java.io.File;import java.io.FileOutputStream;import java.lang.reflect.Method;

/** Screenshot only on the synthetic, disposable app's focused settings window; no real account. */
final class ParallelSettingCheck {
    private static final String LABEL="音视频并行请求与预读取", KEY="player_dash_parallel_prefetch";
    static void verify(Instrumentation inst,String shape)throws Exception{
        Context c=inst.getTargetContext();if(!c.getPackageName().endsWith(".re.dashparallel"))throw new AssertionError("refuse nonlab target");
        if(Build.VERSION.SDK_INT>=23 && ("round".equals(shape)||"square".equals(shape)) &&
          c.getResources().getConfiguration().isScreenRound()!="round".equals(shape))throw new AssertionError("wrong display shape");
        Class<?> pr=c.getClassLoader().loadClass("com.RobinNotBad.BiliClient.util.SharedPreferencesUtil");
        Method get=pr.getMethod("getBoolean",String.class,boolean.class);
        pr.getMethod("putBoolean",String.class,boolean.class).invoke(null,pr.getField("CRASH_REPORT_ENABLE").get(null),false);
        if(Boolean.TRUE.equals(get.invoke(null,KEY,false)))throw new AssertionError("experiment must be opt in");
        Activity a=inst.startActivitySync(new Intent().setClassName(c,"com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity")
          .putExtra("settings_group","解码与渲染").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try{
            for(int turn=0;turn<2;turn++){
                AccessibilityNodeInfo node=null,root=null;
                for(int page=0;page<20 && node==null;page++){
                    inst.waitForIdleSync();root=inst.getUiAutomation().getRootInActiveWindow();
                    if(root==null || root.getPackageName()==null || !c.getPackageName().contentEquals(root.getPackageName())){SystemClock.sleep(150);continue;}
                    for(AccessibilityNodeInfo n:root.findAccessibilityNodeInfosByText(LABEL))
                        if(n.isVisibleToUser() && n.getText()!=null && n.getText().toString().contains(LABEL)){node=n;break;}
                    if(node==null){ if(!scroll(root))SystemClock.sleep(120);else SystemClock.sleep(240); }
                }
                if(node==null)throw new AssertionError("parallel switch missing");
                if(turn==0 && root!=null && c.getPackageName().contentEquals(root.getPackageName()) && a.hasWindowFocus()){
                    Bitmap bmp=inst.getUiAutomation().takeScreenshot();
                    if(bmp==null)throw new AssertionError("screenshot missing");
                    File dir=c.getExternalFilesDir("dash-qa");if(dir==null||(!dir.isDirectory()&&!dir.mkdirs()))throw new AssertionError("screenshot dir missing");
                    try(FileOutputStream out=new FileOutputStream(new File(dir,"settings.png"))){if(!bmp.compress(Bitmap.CompressFormat.PNG,100,out))throw new AssertionError("screenshot write");}
                    finally{bmp.recycle();}
                }
                while(node!=null && !node.isClickable())node=node.getParent();
                if(node==null || !node.performAction(AccessibilityNodeInfo.ACTION_CLICK))throw new AssertionError("switch not clickable");
                boolean expected=turn==0;long deadline=SystemClock.elapsedRealtime()+4000;
                while(Boolean.TRUE.equals(get.invoke(null,KEY,false))!=expected && SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(80);
                if(Boolean.TRUE.equals(get.invoke(null,KEY,false))!=expected)throw new AssertionError("switch persistence");
            }
        }finally{inst.runOnMainSync(a::finish);}
    }
    private static boolean scroll(AccessibilityNodeInfo node){
        if(node.isScrollable() && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))return true;
        for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo n=node.getChild(i);if(n!=null && scroll(n))return true;}return false;
    }
}

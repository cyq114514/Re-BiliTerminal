package com.RobinNotBad.BiliClient.ui;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.IBinder;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The one known foreign API19 crash at the initial, fenced offline cache entry.
 * Identity combines the existing exact Recommend framework-node predicates and
 * the DASH Email guard's AMS/proc identity pattern. Never used by the product. */
final class OfflineAcoreCrash {
    static final String ARG="offline-acore-ack";
    static final String VALUE="fenced-api19-entry";
    private static final String MODEL="android.process.acore";
    private static final String PROVIDER="com.android.providers.contacts";
    private static final String SHARED="android.uid.shared";
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    private static final Rect SCREEN=new Rect(0,0,240,240);
    private final Instrumentation inst;
    private final LocalListActivity activity;
    private final OfflineFeedDeviceEvidence.Save save;
    private final UiAutomation ui;
    private boolean attempted;
    private Owner owner;

    private OfflineAcoreCrash(Instrumentation inst,LocalListActivity activity,OfflineFeedDeviceEvidence.Save save){
        this.inst=inst;this.activity=activity;this.save=save;ui=inst.getUiAutomation();
    }
    static OfflineAcoreCrash create(Instrumentation inst,LocalListActivity activity,boolean enabled,OfflineFeedDeviceEvidence.Save save){
        if(!enabled||Build.VERSION.SDK_INT!=19||!BuildConfig.DEBUG||inst.getClass()!=KitkatWatchUiDeviceTest.class
                ||activity.getClass()!=LocalListActivity.class||!PKG.equals(activity.getPackageName())
                ||!PKG.equals(inst.getTargetContext().getPackageName())||!(PKG+".test").equals(inst.getContext().getPackageName())
                ||(inst.getTargetContext().getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0
                ||!("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE)))return null;
        try{OfflineAcoreCrash out=new OfflineAcoreCrash(inst,activity,save);return out.ui==null?null:out;}
        catch(RuntimeException unavailable){return null;}
    }
    private static boolean time(long end){return SystemClock.uptimeMillis()<end;}
    private static void require(boolean ok){if(!ok)throw new AssertionError("known acore blocker evidence unavailable");}

    // BEGIN PURE ACORE IDENTITY
    static boolean stock(int flags,int system,int updated,int uid,int foreignUid,String shared,String source) {
        return (flags&system)!=0&&(flags&updated)==0&&uid>0&&uid==foreignUid
                &&SHARED.equals(shared)&&source!=null&&source.matches("/system/(?:app|priv-app)/[A-Za-z0-9_.-]+[.]apk");
    }
    static long start(String raw,int pid){
        String prefix=pid+" (";int close=raw.lastIndexOf(") ");
        if(!raw.startsWith(prefix)||close<=prefix.length()||!raw.endsWith("\n"))return 0;
        String[] fields=raw.substring(close+2,raw.length()-1).split(" ");
        if(fields.length<20||!fields[0].matches("[RSDTt]"))return 0;
        for(int j=1;j<20;j++)if(!fields[j].matches("-?[0-9]+"))return 0;
        try{return fields[19].matches("[0-9]+")?Long.parseLong(fields[19]):0;}
        catch(NumberFormatException invalid){return 0;}
    }
    static boolean status(String raw,int pid,int uid){
        if(!raw.endsWith("\n"))return false;
        int p=0,t=0,u=0;
        for(String l:raw.split("\n")){
            if(l.startsWith("Pid:")){if(++p!=1||!l.matches("Pid:[ \\t]+"+pid+"[ \\t]*"))return false;}
            else if(l.startsWith("Tgid:")){if(++t!=1||!l.matches("Tgid:[ \\t]+"+pid+"[ \\t]*"))return false;}
            else if(l.startsWith("Uid:")){String n=Integer.toString(uid);
                if(++u!=1||!l.matches("Uid:[ \\t]+"+n+"[ \\t]+"+n+"[ \\t]+"+n+"[ \\t]+"+n+"[ \\t]*"))return false;}
        }
        return p==1&&t==1&&u==1;
    }
    static boolean command(String raw){
        return raw.startsWith(MODEL)&&raw.length()>MODEL.length()
                &&raw.substring(MODEL.length()).matches("\\x00+");
    }
    static boolean error(int count,int condition,int crashed,String process,int uid,int expectedUid,int pid,int ownPid,int ownUid){
        return count==1&&condition==crashed&&MODEL.equals(process)&&uid>0&&uid==expectedUid
                &&uid!=ownUid&&pid>0&&pid!=ownPid;
    }
    // END PURE ACORE IDENTITY

    // AOSP android-4.4_r1.2 ContactsProvider is privileged, signed with
    // the shared certificate (not platform), and uses android.uid.shared.
    // Accept a shared UID only if every owner is stock, same shared UID and
    // same signer, and the exact provider APK/process is present.
    private int stockUid(){
        PackageManager pm=inst.getTargetContext().getPackageManager();
        try {
            PackageInfo provider=pm.getPackageInfo(PROVIDER,0);
            ApplicationInfo app=provider.applicationInfo;
            if(app==null||!PROVIDER.equals(provider.packageName)||!PROVIDER.equals(app.packageName)
                    ||!MODEL.equals(app.processName)||!app.enabled||app.uid==Process.myUid()
                    ||!"/system/priv-app/ContactsProvider.apk".equals(app.sourceDir))return -1;
            int uid=app.uid;
            String[] members=pm.getPackagesForUid(uid);
            if(members==null||members.length<1||members.length>32)return -1;
            Set<String> seen=new HashSet<>();
            for(String name:members){
                if(name==null||!seen.add(name))return -1;
                PackageInfo member=pm.getPackageInfo(name,0);
                ApplicationInfo a=member.applicationInfo;
                if(a==null||!name.equals(member.packageName)||!name.equals(a.packageName)
                        ||!stock(a.flags,ApplicationInfo.FLAG_SYSTEM,ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,a.uid,uid,member.sharedUserId,a.sourceDir)
                        ||pm.checkSignatures(PROVIDER,name)!=PackageManager.SIGNATURE_MATCH)return -1;
                if(PROVIDER.equals(name)&&(!MODEL.equals(a.processName)||!a.enabled
                        ||!"/system/priv-app/ContactsProvider.apk".equals(a.sourceDir)))return -1;
            }
            return seen.contains(PROVIDER)?uid:-1;
        }catch(PackageManager.NameNotFoundException|RuntimeException unavailable){return -1;}
    }
    private static String proc(int pid,String field,int limit)throws IOException{
        if(pid<=0||!("stat".equals(field)||"status".equals(field)||"cmdline".equals(field)))throw new IOException();
        return new String(bounded(new File("/proc/"+pid+"/"+field),limit),"US-ASCII");
    }
    private static byte[] bounded(File file,int limit)throws IOException{
        try(FileInputStream in=new FileInputStream(file);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] block=new byte[512];int n;
            while((n=in.read(block,0,Math.min(block.length,limit+1-out.size())))!=-1){
                if(n<=0||out.size()+n>limit)throw new IOException();
                out.write(block,0,n);
            }
            return out.toByteArray();
        }
    }
    private static String frameSha(File output){
        try{
            byte[] data=android.util.Base64.decode(bounded(output,1398104),android.util.Base64.NO_WRAP);
            require(data.length>0&&data.length<=1048576);
            byte[] hash=java.security.MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder hex=new StringBuilder();
            for(byte b:hash)hex.append(String.format(java.util.Locale.US,"%02x",b&255));
            return hex.toString();
        }catch(Exception unavailable){throw new AssertionError("known acore blocker frame digest unavailable");}
    }
    private static final class Crash {
        final int pid,uid;final long ticks;
        Crash(int p,int u,long t){pid=p;uid=u;ticks=t;}
        boolean same(Crash b){return b!=null&&pid==b.pid&&uid==b.uid&&ticks==b.ticks;}
    }
    private Crash crash(long end){
        try{return readCrash(end);}catch(RuntimeException unavailable){return null;}
    }
    private Crash readCrash(long end){
        if(!time(end))return null;
        int uid=stockUid();
        if(uid<=0||!time(end))return null;
        ActivityManager am=(ActivityManager)inst.getTargetContext().getSystemService(Context.ACTIVITY_SERVICE);
        if(am==null)return null;
        List<ActivityManager.ProcessErrorStateInfo> records=am.getProcessesInErrorState();
        if(records==null||records.size()!=1||records.get(0)==null)return null;
        ActivityManager.ProcessErrorStateInfo e=records.get(0);
        if(!error(records.size(),e.condition,ActivityManager.ProcessErrorStateInfo.CRASHED,e.processName,e.uid,uid,e.pid,Process.myPid(),Process.myUid()))return null;
        try{
            long first=start(proc(e.pid,"stat",4096),e.pid);
            if(first<=0||!time(end)||!status(proc(e.pid,"status",16384),e.pid,uid)||!time(end)
                    ||!command(proc(e.pid,"cmdline",4096))||!time(end)||first!=start(proc(e.pid,"stat",4096),e.pid)||!time(end))return null;
            return new Crash(e.pid,uid,first);
        }catch(IOException|SecurityException unavailable){return null;}
    }

    private static final class Owner {
        final View decor;final IBinder token;final int id;final boolean focused;
        Owner(View d,IBinder t,int i,boolean f){decor=d;token=t;id=i;focused=f;}
        boolean same(Owner b){return b!=null&&decor==b.decor&&token==b.token&&id==b.id;}
    }
    private Owner readOwner(){
        Owner[] out={null};
        OfflineFeedDeviceEvidence.main(()->{
            View d=activity.getWindow().peekDecorView();
            if(activity.isFinishing()||activity.isDestroyed()||d==null||!d.isAttachedToWindow()||!d.isShown()
                    ||d.getWindowToken()==null||d.hasWindowFocus()!=activity.hasWindowFocus()
                    ||d.getWindowVisibility()!=View.VISIBLE)return;
            Point size=new Point();activity.getWindowManager().getDefaultDisplay().getRealSize(size);
            if(size.x!=240||size.y!=240)return;
            AccessibilityNodeInfo node=d.createAccessibilityNodeInfo();
            if(node==null)return;
            try{
                int id=node.getWindowId();
                if(id>=0&&id<Integer.MAX_VALUE&&PKG.equals(String.valueOf(node.getPackageName())))
                    out[0]=new Owner(d,d.getWindowToken(),id,activity.hasWindowFocus());
            }finally{node.recycle();}
        });
        return out[0];
    }
    private static String text(String key,boolean process){
        Resources r=Resources.getSystem();int id=r.getIdentifier(key,"string","android");
        if(id<=0||!RecommendCardsAcceptance.systemStringIdentity(id,r.getResourcePackageName(id),
                r.getResourceTypeName(id),r.getResourceEntryName(id),key))return null;
        String s=process?r.getString(id,MODEL):r.getString(id);
        return s.isEmpty()||(process&&(!s.contains(MODEL)||s.equals(MODEL)))?null:s;
    }
    private static boolean exact(AccessibilityNodeInfo n,int id,String expected,String resource,boolean button){
        return n.refresh()&&resource.equals(n.getViewIdResourceName())&&RecommendCardsAcceptance.exactSystemNode(expected,
                String.valueOf(n.getText()),button,String.valueOf(n.getPackageName()),String.valueOf(n.getClassName()),
                id,n.getWindowId(),n.isVisibleToUser(),n.isEnabled(),n.isClickable())
                &&(!button||(n.getActions()&AccessibilityNodeInfo.ACTION_CLICK)!=0);
    }
    private static AccessibilityNodeInfo unique(AccessibilityNodeInfo root,String expected,String resource,boolean button){
        List<AccessibilityNodeInfo> nodes=root.findAccessibilityNodeInfosByText(expected);
        if(nodes==null)return null;
        try{return nodes.size()==1&&exact(nodes.get(0),root.getWindowId(),expected,resource,button)?
                AccessibilityNodeInfo.obtain(nodes.get(0)):null;}
        finally{for(AccessibilityNodeInfo n:nodes)n.recycle();}
    }
    private static boolean absent(AccessibilityNodeInfo root,String value){
        List<AccessibilityNodeInfo> nodes=root.findAccessibilityNodeInfosByText(value);
        if(nodes==null)return false;
        try{return nodes.isEmpty();}finally{for(AccessibilityNodeInfo n:nodes)n.recycle();}
    }
    private static int actions(AccessibilityNodeInfo n,AccessibilityNodeInfo button,int window,int depth,int[] count,long end){
        if(!time(end)||depth>12||++count[0]>128||!n.refresh()||n.getWindowId()!=window||!"android".equals(String.valueOf(n.getPackageName())))return -1;
        int total=0;
        if(n.isVisibleToUser()&&(n.isClickable()||n.isLongClickable()||(n.getActions()&(AccessibilityNodeInfo.ACTION_CLICK|AccessibilityNodeInfo.ACTION_LONG_CLICK))!=0)){
            if(!n.equals(button))return -1;total=1;
        }
        int children=n.getChildCount();
        if(children<0||children>64)return -1;
        for(int i=0;i<children;i++){
            AccessibilityNodeInfo child=n.getChild(i);
            if(child==null)return -1;
            int got;try{got=actions(child,button,window,depth+1,count,end);}finally{child.recycle();}
            if(got<0||(total+=got)>1)return -1;
        }
        return total;
    }
    private static final class Dialog implements AutoCloseable{
        final AccessibilityNodeInfo root,button;final Rect bounds;
        Dialog(AccessibilityNodeInfo r,AccessibilityNodeInfo b,Rect box){root=r;button=b;bounds=box;}
        boolean same(Dialog d){return d!=null&&root.equals(d.root)&&root.getWindowId()==d.root.getWindowId()&&button.equals(d.button)&&bounds.equals(d.bounds);}
        public void close(){button.recycle();root.recycle();}
    }
    private Dialog dialog(Owner target,long end){
        if(!time(end))return null;
        AccessibilityServiceInfo service=ui.getServiceInfo();
        if(service==null||(service.flags&AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS)==0)return null;
        String crash=text("aerr_process",true),anr=text("anr_process",true),close=text("force_close",false);
        String report=text("report",false),wait=text("wait",false);
        if(crash==null||anr==null||close==null||report==null||wait==null||crash.equals(anr)||close.equals(wait)||close.equals(report))return null;
        AccessibilityNodeInfo root=ui.getRootInActiveWindow(),msg=null,button=null;
        boolean keep=false;
        if(root==null)return null;
        try{
            int id=root.getWindowId();
            if(!root.refresh()||root.getWindowId()!=id||id<0||id==Integer.MAX_VALUE||id==target.id||!root.isVisibleToUser()
                    ||!"android".equals(String.valueOf(root.getPackageName()))||!"android.widget.FrameLayout".equals(String.valueOf(root.getClassName())))return null;
            msg=unique(root,crash,"android:id/message",false);
            button=unique(root,close,"android:id/button1",true);
            if(msg==null||button==null||!absent(root,anr)||!absent(root,wait)||!absent(root,report)
                    ||actions(root,button,id,0,new int[]{0},end)!=1||!time(end))return null;
            Rect r=new Rect(),m=new Rect(),b=new Rect();
            root.getBoundsInScreen(r);msg.getBoundsInScreen(m);button.getBoundsInScreen(b);
            if(r.isEmpty()||m.isEmpty()||b.isEmpty()||!SCREEN.contains(r)||!r.contains(m)||!r.contains(b))return null;
            keep=true;return new Dialog(root,button,b);
        }finally{if(msg!=null)msg.recycle();if(!keep){if(button!=null)button.recycle();root.recycle();}}
    }

    void whileBlocked(long end){
        if(attempted||end-SystemClock.uptimeMillis()<5000)return;
        Owner first;Dialog original;
        try{
            first=readOwner();
            if(first==null||first.focused||!time(end))return;
            original=dialog(first,end);
        }catch(RuntimeException unavailable){return;}
        if(original==null)return;
        try(Dialog before=original){
            // Only the exact framework popup warrants the extra foreign process checks.
            Crash crash=crash(end);
            if(crash==null||!time(end))return;
            Owner again=readOwner();Crash fresh=crash(end);
            if(!first.same(again)||again.focused||!crash.same(fresh)||!time(end))return;
            try(Dialog same=dialog(again,end)){
                if(!before.same(same)||end-SystemClock.uptimeMillis()<5000)return;
                attempted=true;owner=first; // one attempt, even if save or click fails
                File output=new File(inst.getTargetContext().getFilesDir(),"offline-feed-proof/acore-before.png.b64");
                require(!output.exists());
                Bitmap frame=OfflineFeedDeviceEvidence.capture(inst,240,240);
                require(frame!=null);
                try{save.proof(frame,"acore-before");}finally{frame.recycle();}
                require(output.isFile()&&output.length()>0);
                OfflineFeedDeviceEvidence.receipt(inst,"OFFLINE_ACORE before=1 exactSystemCrash=true livePid=true sameOwner=true frameSaved=true frameSha256="+frameSha(output)+" downstream=NOT_RUN");
                require(time(end));
                Owner last=readOwner();Crash still=crash(end);
                require(owner.same(last)&&!last.focused&&crash.same(still)&&time(end));
                try(Dialog finalDialog=dialog(last,end)){
                    require(same.same(finalDialog)&&time(end)
                            &&exact(finalDialog.button,finalDialog.root.getWindowId(),text("force_close",false),"android:id/button1",true)
                            &&time(end)&&finalDialog.button.performAction(AccessibilityNodeInfo.ACTION_CLICK));
                }
                OfflineFeedDeviceEvidence.receipt(inst,"OFFLINE_ACORE acknowledgement=1 downstream=NOT_RUN");
                require(time(end));
            }
        }catch(RuntimeException unavailable){if(attempted)throw unavailable;}
    }

    boolean awaitEntry(OfflineFeedDeviceEvidence.Check check,boolean[] entryState){
        long end=SystemClock.uptimeMillis()+10000; // original gate, not renewed by the acknowledgement
        boolean[] ready={false};
        do{
            OfflineFeedDeviceEvidence.main(()->ready[0]=check.get());
            if(ready[0]){
                if(!attempted)return true;
                Owner restored=readOwner();
                if(restored!=null&&!owner.same(restored))require(false);
                if(restored!=null&&restored.focused&&time(end)){
                    AccessibilityNodeInfo root=ui.getRootInActiveWindow();
                    boolean same;
                    try{same=root!=null&&root.refresh()&&root.isVisibleToUser()&&root.getWindowId()==owner.id
                                &&PKG.equals(String.valueOf(root.getPackageName()))&&time(end);}
                    finally{if(root!=null)root.recycle();}
                    if(same){
                        OfflineFeedDeviceEvidence.receipt(inst,"OFFLINE_ACORE after=1 sameOwner=true actualFocus=true downstream=NOT_RUN");
                        require(time(end));return true;
                    }
                }
            }
            if(!entryState[0]&&entryState[1]&&entryState[2]&&entryState[3])whileBlocked(end);
            SystemClock.sleep(90);
        }while(time(end));
        return false;
    }
}

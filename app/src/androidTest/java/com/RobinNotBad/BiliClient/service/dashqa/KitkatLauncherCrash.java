package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.FileOutputStream;
import java.util.List;

/** One acknowledgement of an independently proved foreign KitKat HOME or stock Email crash
 * in the initial real DASH switch observation of the disposable CI fixture.
 * Never used by the application, never retries the assertion or extends its deadline. */
final class KitkatLauncherCrash {
    static final String ARG = "hosted-fenced-core19-default";
    private static final String PKG = "com.RobinNotBad.BiliClient.re.test";
    private static final String PAGE = "com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity";
    private static final String BEFORE = "DASH_KITKAT_LAUNCHER before=1 systemOwner=true uniqueHomeCrash=true targetAlive=true targetUnfocused=true frameSaved=true";
    private static final String ACTION = "DASH_KITKAT_LAUNCHER acknowledgement=1";
    private static final String AFTER = "DASH_KITKAT_LAUNCHER after=1 sameTarget=true focused=true actualSwitchOff=true";
    private static final String EMAIL = "com.android.email";
    private static final String EMAIL_BEFORE = "DASH_KITKAT_EMAIL before=1 systemOwner=true uniqueEmailCrash=true stockSystemApp=true soleUid=true livePid=true targetAlive=true targetUnfocused=true frameSaved=true";
    private static final String EMAIL_ACTION = "DASH_KITKAT_EMAIL acknowledgement=1";
    private static final String EMAIL_AFTER = "DASH_KITKAT_EMAIL after=1 sameTarget=true focused=true actualSwitchOff=true";
    private static final Rect SCREEN = new Rect(0, 0, 320, 640);
    private final Instrumentation inst;
    private final Activity activity;
    private final UiAutomation ui;
    private Owner owner;
    private boolean attempted;
    private boolean emailAcknowledgement;

    private KitkatLauncherCrash(Instrumentation inst, Activity activity) {
        this.inst = inst;
        this.activity = activity;
        ui = inst.getUiAutomation();
    }

    static KitkatLauncherCrash create(Instrumentation inst, Activity activity, boolean enabled) {
        if (!enabled || Build.VERSION.SDK_INT != 19 || !PKG.equals(inst.getTargetContext().getPackageName())
                || !(PKG+".test").equals(inst.getContext().getPackageName())
                || !PAGE.equals(activity.getClass().getName())
                || (inst.getTargetContext().getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0
                || !("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE))) return null;
        return new KitkatLauncherCrash(inst, activity);
    }

    private static boolean time(long deadline) { return SystemClock.elapsedRealtime() < deadline; }
    private static boolean knownHome(String p) {
        return "com.android.launcher".equals(p) || "com.android.launcher2".equals(p)
                || "com.android.launcher3".equals(p);
    }
    private static final class Crash {
        final String name, message, close;
        final int uid, pid;
        final long startTicks;
        Crash(String name, int uid, int pid, String message, String close) {
            this(name,uid,pid,message,close,0);
        }
        Crash(String name, int uid, int pid, String message, String close, long startTicks) {
            this.name=name; this.uid=uid; this.pid=pid; this.message=message; this.close=close; this.startTicks=startTicks;
        }
        boolean same(Crash b) { return b!=null && uid==b.uid && pid==b.pid && startTicks==b.startTicks
                && name.equals(b.name) && message.equals(b.message) && close.equals(b.close); }
    }

    private static String systemText(String key, Object... args) {
        Resources r=Resources.getSystem();
        int id=r.getIdentifier(key,"string","android");
        if (id<=0 || !"android".equals(r.getResourcePackageName(id))
                || !"string".equals(r.getResourceTypeName(id)) || !key.equals(r.getResourceEntryName(id))) return null;
        String value=r.getString(id,args);
        return value.isEmpty()?null:value;
    }

    // API19 AMS reports current same-user fatal/ANR process states without a
    // permission grant. Inspect only name, UID, PID, condition; never messages,
    // stack, package inventory, or raw error reports. Null/multiple is unknown.
    private Crash currentLauncherCrash() {
        Context ctx=inst.getTargetContext();
        PackageManager pm=ctx.getPackageManager();
        Intent intent=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri=pm.resolveActivity(intent,PackageManager.MATCH_DEFAULT_ONLY);
        List<ResolveInfo> candidates=pm.queryIntentActivities(intent,PackageManager.MATCH_DEFAULT_ONLY);
        if (ri==null || ri.activityInfo==null || ri.activityInfo.applicationInfo==null
                || candidates==null || candidates.size()!=1 || candidates.get(0)==null
                || candidates.get(0).activityInfo==null || candidates.get(0).activityInfo.applicationInfo==null
                || ri.activityInfo.name==null || !ri.activityInfo.name.equals(candidates.get(0).activityInfo.name)) return null;
        ApplicationInfo home=ri.activityInfo.applicationInfo;
        String p=home.packageName;
        if (!knownHome(p) || !p.equals(candidates.get(0).activityInfo.packageName)
                || home.uid!=candidates.get(0).activityInfo.applicationInfo.uid
                || !p.equals(candidates.get(0).activityInfo.processName)
                || !p.equals(candidates.get(0).activityInfo.applicationInfo.packageName)
                || !p.equals(candidates.get(0).activityInfo.applicationInfo.processName)
                || !p.equals(ri.activityInfo.packageName) || !p.equals(home.processName)
                || !p.equals(ri.activityInfo.processName) || !ri.activityInfo.enabled || !home.enabled
                || (home.flags&ApplicationInfo.FLAG_SYSTEM)==0 || home.uid<=0 || home.uid==Process.myUid()) return null;
        String[] owners=pm.getPackagesForUid(home.uid);
        if (owners==null || owners.length!=1 || !p.equals(owners[0])) return null;
        CharSequence label=pm.getApplicationLabel(home);
        if (label==null || !"Launcher".contentEquals(label)) return null;
        ActivityManager am=(ActivityManager)ctx.getSystemService(Context.ACTIVITY_SERVICE);
        if (am==null) return null;
        List<ActivityManager.ProcessErrorStateInfo> errors=am.getProcessesInErrorState();
        if (errors==null || errors.size()!=1 || errors.get(0)==null) return null;
        ActivityManager.ProcessErrorStateInfo e=errors.get(0);
        if (e.condition!=ActivityManager.ProcessErrorStateInfo.CRASHED || !p.equals(e.processName)
                || e.uid!=home.uid || e.pid<=0 || e.pid==Process.myPid()) return null;
        String message=systemText("aerr_application",label.toString(),p);
        String close=systemText("force_close"), wait=systemText("wait"), report=systemText("report");
        if (message==null || !message.contains(label) || close==null || wait==null || report==null
                || close.equals(wait) || close.equals(report)) return null;
        return new Crash(p,e.uid,e.pid,message,close);
    }

    // API19 has no interactive-window title API. In addition to the unchanged
    // exact framework message/button and active Android root gates, require the
    // stock Email APK's sole UID, unique current CRASHED record, and live
    // matching process/PID/package. A killed process, unavailable API, package
    // update, shared UID, another error, or disagreement is UNKNOWN (no click).
    private Crash currentEmailCrash(long deadline) {
        Context ctx=inst.getTargetContext();
        PackageManager pm=ctx.getPackageManager();
        ApplicationInfo email;
        try { email=pm.getApplicationInfo(EMAIL,0); }
        catch (PackageManager.NameNotFoundException absent) { return null; }
        if (email==null || !EMAIL.equals(email.packageName) || !EMAIL.equals(email.processName)
                || !email.enabled || (email.flags&ApplicationInfo.FLAG_SYSTEM)==0
                || (email.flags&ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0
                || !"/system/app/Email.apk".equals(email.sourceDir)
                || email.uid<=0 || email.uid==Process.myUid()) return null;
        String[] owners=pm.getPackagesForUid(email.uid);
        if (owners==null || owners.length!=1 || !EMAIL.equals(owners[0])) return null;
        CharSequence label=pm.getApplicationLabel(email);
        if (label==null || !"Email".contentEquals(label)) return null;
        ActivityManager am=(ActivityManager)ctx.getSystemService(Context.ACTIVITY_SERVICE);
        if (am==null) return null;
        List<ActivityManager.ProcessErrorStateInfo> errors=am.getProcessesInErrorState();
        if (errors==null || errors.size()!=1 || errors.get(0)==null) return null;
        ActivityManager.ProcessErrorStateInfo e=errors.get(0);
        if (e.condition!=ActivityManager.ProcessErrorStateInfo.CRASHED || !EMAIL.equals(e.processName)
                || e.uid!=email.uid || e.pid<=0 || e.pid==Process.myPid()) return null;
        // In AOSP KitKat getRunningAppProcesses deliberately excludes
        // app.crashing. Corroborate only the known AMS crash PID's proc identity.
        // No scanning other PIDs, no environment, no output of raw proc data.
        long startTicks=emailProcIdentity(e.pid,e.uid,deadline);
        if (startTicks<=0) return null;
        String message=systemText("aerr_application",label.toString(),EMAIL);
        String close=systemText("force_close"), wait=systemText("wait"), report=systemText("report");
        if (message==null || !message.contains(label) || close==null || wait==null || report==null
                || close.equals(wait) || close.equals(report)) return null;
        return new Crash(EMAIL,e.uid,e.pid,message,close,startTicks);
    }

    private static byte[] readProc(int pid, String member, int limit) throws IOException {
        // Only callers below can name a member, and only for an AMS-proved positive PID.
        if (pid<=0 || !("stat".equals(member)||"status".equals(member)||"cmdline".equals(member)))
            throw new IOException("invalid known crash identity probe");
        try (FileInputStream in=new FileInputStream(new File("/proc/"+pid+"/"+member));
             ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[512];
            int n;
            while ((n=in.read(buffer,0,Math.min(buffer.length,limit+1-out.size())))!=-1) {
                if (n<=0 || out.size()+n>limit) throw new IOException("bounded known crash identity unavailable");
                out.write(buffer,0,n);
            }
            return out.toByteArray();
        }
    }

    // proc stat field 2 may include spaces and parentheses. Use the final
    // close parenthesis, then field 3 (state) ... field 22 (starttime).
    private static long startTicks(int pid) throws IOException {
        String raw=new String(readProc(pid,"stat",4096),"US-ASCII");
        String prefix=pid+" (";
        int close=raw.lastIndexOf(") ");
        if (!raw.startsWith(prefix)||close<=prefix.length()||!raw.endsWith("\n")) return 0;
        String[] fields=raw.substring(close+2,raw.length()-1).split(" ");
        if (fields.length<20 || !fields[0].matches("[RSDTt]")) return 0;
        for (int i=1;i<20;i++) if (!fields[i].matches("-?[0-9]+")) return 0;
        if (!fields[19].matches("[0-9]+")) return 0;
        try { return Long.parseLong(fields[19]); }
        catch (NumberFormatException invalid) { return 0; }
    }

    private static long emailProcIdentity(int pid,int uid,long deadline) {
        try {
            if (!time(deadline)) return 0;
            long first=startTicks(pid);
            if (first<=0||!time(deadline)) return 0;
            String status=new String(readProc(pid,"status",16384),"US-ASCII");
            if(!time(deadline)||!status.endsWith("\n"))return 0;
            int pids=0,tgids=0,uids=0;
            for (String line:status.split("\n")) {
                if (line.startsWith("Pid:")) {
                    if (++pids!=1 || !line.matches("Pid:[ \t]+"+pid+"[ \t]*")) return 0;
                } else if (line.startsWith("Tgid:")) {
                    if (++tgids!=1 || !line.matches("Tgid:[ \t]+"+pid+"[ \t]*")) return 0;
                } else if (line.startsWith("Uid:")) {
                    String u=Integer.toString(uid);
                    if (++uids!=1 || !line.matches("Uid:[ \t]+"+u+"[ \t]+"+u+"[ \t]+"+u+"[ \t]+"+u+"[ \t]*")) return 0;
                }
            }
            if (pids!=1||tgids!=1||uids!=1||!time(deadline)) return 0;
            byte[] cmd=readProc(pid,"cmdline",4096), name=EMAIL.getBytes("US-ASCII");
            if (cmd.length<=name.length) return 0;
            for (int i=0;i<name.length;i++) if(cmd[i]!=name[i]) return 0;
            for (int i=name.length;i<cmd.length;i++) if(cmd[i]!=0) return 0;
            return time(deadline)&&first==startTicks(pid)&&time(deadline)?first:0;
        } catch (IOException|SecurityException unavailable) {
            // API19 proc access may be denied or the dying process may already
            // have vanished. No guessed identity, no acknowledgement.
            return 0;
        }
    }

    private Crash currentCrash(long deadline) {
        if(!time(deadline))return null;
        Crash launcher=currentLauncherCrash();
        return launcher!=null?launcher:time(deadline)?currentEmailCrash(deadline):null;
    }

    private static final class Owner {
        final View decor;
        final IBinder token;
        final int window;
        final boolean focused;
        Owner(View decor, IBinder token, int window, boolean focused) {
            this.decor=decor; this.token=token; this.window=window; this.focused=focused;
        }
        boolean same(Owner b) { return b!=null && decor==b.decor && token==b.token && window==b.window; }
    }

    private Owner readOwner() {
        Owner[] out={null};
        inst.runOnMainSync(()->{
            View decor=activity.getWindow().peekDecorView();
            if (activity.isDestroyed() || activity.isFinishing() || decor==null || !decor.isAttachedToWindow()
                    || !decor.isShown() || decor.getWindowVisibility()!=View.VISIBLE || decor.getWindowToken()==null
                    || decor.hasWindowFocus()!=activity.hasWindowFocus()) return;
            Point size=new Point();
            activity.getWindowManager().getDefaultDisplay().getRealSize(size);
            if (size.x!=320 || size.y!=640) return;
            AccessibilityNodeInfo node=decor.createAccessibilityNodeInfo();
            if (node==null) return;
            try {
                int id=node.getWindowId();
                if (id>=0 && id<Integer.MAX_VALUE && PKG.contentEquals(node.getPackageName()==null?"":node.getPackageName()))
                    out[0]=new Owner(decor,decor.getWindowToken(),id,activity.hasWindowFocus());
            } finally { node.recycle(); }
        });
        return out[0];
    }

    private static boolean node(AccessibilityNodeInfo n, int owner, String type, String id, String text, boolean button) {
        return n.refresh() && n.getWindowId()==owner && "android".contentEquals(n.getPackageName()==null?"":n.getPackageName())
                && type.contentEquals(n.getClassName()==null?"":n.getClassName()) && id.equals(n.getViewIdResourceName())
                && text.contentEquals(n.getText()==null?"":n.getText()) && n.isVisibleToUser()
                && (!button || n.isEnabled() && n.isClickable() && (n.getActions()&AccessibilityNodeInfo.ACTION_CLICK)!=0);
    }

    private static AccessibilityNodeInfo exact(AccessibilityNodeInfo root, String text, String type, String id, boolean button) {
        List<AccessibilityNodeInfo> nodes=root.findAccessibilityNodeInfosByText(text);
        AccessibilityNodeInfo match=null;
        try {
            if (nodes==null || nodes.size()!=1) return null;
            AccessibilityNodeInfo n=nodes.get(0);
            if (node(n,root.getWindowId(),type,id,text,button)) match=AccessibilityNodeInfo.obtain(n);
            return match;
        } finally { if (nodes!=null) for (AccessibilityNodeInfo n:nodes) if (n!=null) n.recycle(); }
    }

    // A crash with Report/Wait or any additional visible actionable control is
    // outside this exact one-button fixture. Bound the entire tree traversal.
    private static int visibleActions(AccessibilityNodeInfo n, AccessibilityNodeInfo expected, int window, int depth, int[] seen, long deadline) {
        if (!time(deadline) || depth>12 || ++seen[0]>128 || n==null || !n.refresh() || n.getWindowId()!=window
                || (n.isVisibleToUser() && !"android".contentEquals(n.getPackageName()==null?"":n.getPackageName()))) return -1;
        int count=0;
        if (n.isVisibleToUser() && (n.isClickable() || n.isLongClickable()
                || (n.getActions()&(AccessibilityNodeInfo.ACTION_CLICK|AccessibilityNodeInfo.ACTION_LONG_CLICK))!=0)) {
            if (!n.equals(expected)) return -1;
            count=1;
        }
        int children=n.getChildCount();
        if (children<0 || children>64) return -1;
        for (int i=0;i<children;i++) {
            if(!time(deadline)) return -1;
            AccessibilityNodeInfo child=n.getChild(i);
            if (child==null) return -1;
            int sub;
            try { sub=visibleActions(child,expected,window,depth+1,seen,deadline); }
            finally { child.recycle(); }
            if (sub<0 || (count+=sub)>1) return -1;
        }
        return count;
    }

    private static final class Dialog implements AutoCloseable {
        final AccessibilityNodeInfo root,button;
        final Rect bounds;
        Dialog(AccessibilityNodeInfo root, AccessibilityNodeInfo button, Rect bounds) {
            this.root=root;this.button=button;this.bounds=bounds;
        }
        boolean same(Dialog b) { return b!=null && root.equals(b.root) && root.getWindowId()==b.root.getWindowId()
                && button.equals(b.button) && bounds.equals(b.bounds); }
        @Override public void close(){button.recycle();root.recycle();}
    }

    private Dialog dialog(Crash crash, Owner target, long deadline) {
        if(!time(deadline))return null;
        AccessibilityNodeInfo root=ui.getRootInActiveWindow(), msg=null, button=null;
        boolean retain=false;
        if (root==null) return null;
        try {
            int w=root.getWindowId();
            if (!root.refresh() || !root.isVisibleToUser() || w<0 || w==Integer.MAX_VALUE || w==target.window
                    || !"android".contentEquals(root.getPackageName()==null?"":root.getPackageName())
                    || !"android.widget.FrameLayout".contentEquals(root.getClassName()==null?"":root.getClassName())) return null;
            if(!time(deadline))return null;
            msg=exact(root,crash.message,"android.widget.TextView","android:id/message",false);
            if(!time(deadline)||msg==null)return null;
            button=exact(root,crash.close,"android.widget.Button","android:id/button1",true);
            if (button==null || visibleActions(root,button,w,0,new int[]{0},deadline)!=1 || !time(deadline)) return null;
            Rect r=new Rect(), b=new Rect(), m=new Rect();
            root.getBoundsInScreen(r); button.getBoundsInScreen(b); msg.getBoundsInScreen(m);
            if (r.isEmpty() || b.isEmpty() || m.isEmpty() || !SCREEN.contains(r) || !r.contains(b) || !r.contains(m)) return null;
            retain=true;
            return new Dialog(root,button,b);
        } finally {
            if (msg!=null) msg.recycle();
            if (!retain) { if (button!=null) button.recycle(); root.recycle(); }
        }
    }

    private void emit(String line) {
        Bundle status=new Bundle();
        status.putString("stream","\n"+line+"\n");
        inst.sendStatus(2,status);
    }

    private String ownerName() { return emailAcknowledgement?"Email":"Launcher"; }

    private void saveBefore() throws Exception {
        Bitmap shot=ui.takeScreenshot();
        if (shot==null) throw new AssertionError("known "+ownerName()+" blocker screenshot unavailable");
        try {
            File file=new File(inst.getTargetContext().getFilesDir(),emailAcknowledgement
                    ?"dash-settings-email-before.png.b64":"dash-settings-launcher-before.png.b64");
            if (shot.getWidth()!=320 || shot.getHeight()!=640 || !file.createNewFile())
                throw new AssertionError("known "+ownerName()+" blocker frame identity unavailable");
            try (FileOutputStream raw=new FileOutputStream(file);
                 android.util.Base64OutputStream encoded=new android.util.Base64OutputStream(raw,android.util.Base64.NO_WRAP)) {
                if (!shot.compress(Bitmap.CompressFormat.PNG,100,encoded)) throw new AssertionError("known "+ownerName()+" blocker frame save failed");
            }
        } finally { shot.recycle(); }
    }

    // Called only while the unchanged original first OFF observation sees no
    // exact focused owner. Do not authorize an action on a changed frame.
    void whileBlocked(long deadline) throws Exception {
        if (attempted || !time(deadline)) return;
        Owner first;
        Crash crash;
        Dialog observed;
        try {
            first=readOwner();
            crash=currentCrash(deadline);
            if (first==null || first.focused || crash==null || !time(deadline)) return;
            observed=dialog(crash,first,deadline);
        } catch (RuntimeException unavailable) { return; }
        if (observed==null) return;
        try (Dialog prior=observed) {
            Owner again=readOwner();
            Crash fresh=currentCrash(deadline);
            if (!first.same(again) || again.focused || !crash.same(fresh) || !time(deadline)) return;
            try (Dialog same=dialog(fresh,again,deadline)) {
                if (!prior.same(same) || !time(deadline)) return;
                // From this point, any failure stays red, including recording or
                // changed identity. One attempt, no retry, no generic click.
                attempted=true; owner=first; emailAcknowledgement=EMAIL.equals(crash.name);
                saveBefore();
                emit(emailAcknowledgement?EMAIL_BEFORE:BEFORE);
                // A platform Binder/Accessibility call is synchronous and may
                // return late; an expired budget never authorizes another input.
                if(!time(deadline))throw new AssertionError("known "+ownerName()+" blocker exceeded original switch deadline");
                Owner last=readOwner();
                Crash still=currentCrash(deadline);
                if (!owner.same(last) || last.focused || !crash.same(still) || !time(deadline))
                    throw new AssertionError("known "+ownerName()+" blocker changed before acknowledgement");
                try (Dialog finalDialog=dialog(still,last,deadline)) {
                    if (!same.same(finalDialog) || !time(deadline)
                            || !node(finalDialog.button,finalDialog.root.getWindowId(),"android.widget.Button",
                               "android:id/button1",still.close,true) || !time(deadline)
                            || !finalDialog.button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        throw new AssertionError("known "+ownerName()+" blocker acknowledgement unavailable");
                }
                emit(emailAcknowledgement?EMAIL_ACTION:ACTION);
                if (!time(deadline)) throw new AssertionError("known "+ownerName()+" acknowledgement exceeded original switch deadline");
            }
        }
    }

    boolean attempted() { return attempted; }

    void verifyOwner(int id) {
        if (!attempted) return;
        Owner now=readOwner();
        if (!owner.same(now) || !now.focused || id!=owner.window)
            throw new AssertionError("original DASH settings owner not restored after known "+ownerName()+" acknowledgement");
    }

    // Reached only after the original real CompoundButton checked-state and
    // exact currentWindow gates passed, never from the acknowledgement itself.
    void originalOffObserved(int id, long deadline) {
        if (!attempted) return;
        if (!time(deadline)) throw new AssertionError("known "+ownerName()+" acknowledgement exceeded original switch deadline");
        verifyOwner(id);
        emit(emailAcknowledgement?EMAIL_AFTER:AFTER);
        if (!time(deadline)) throw new AssertionError("known "+ownerName()+" acknowledgement exceeded original switch deadline");
    }
}

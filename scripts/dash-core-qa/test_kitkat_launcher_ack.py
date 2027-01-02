"""Host controls only: compile the actual androidTest code against synthetic interfaces."""
import importlib.util
import json
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zlib

import kitkat_launcher_ack as ack
import kitkat_email_ack as email_ack

ROOT=Path(__file__).resolve().parents[2]
SOURCE=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/service/dashqa"

def chunk(kind,data):
    return struct.pack(">I",len(data))+kind+data+struct.pack(">I",zlib.crc32(kind+data)&0xffffffff)

def fixture_png(w=320,h=640):
    return b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",w,h,8,2,0,0,0))+chunk(b"IDAT",zlib.compress(b"\0"*(w*3+1)*h))+chunk(b"IEND",b"")

class LauncherAckTest(unittest.TestCase):
    def test_strict_host_receipt_and_actual_before_frame(self):
        png=fixture_png()
        valid=b"before\n"+b"\n".join(ack.MARKERS)+b"\nPASS DASH-PIXELS lane=default api=19\n"
        self.assertEqual(ack.verify(b"normal\n",None),"NOT_USED")
        self.assertEqual(ack.verify(valid,png),"ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION")
        self.assertEqual(ack.verify(valid.replace(b"\n",b"\r\r\n"),png),"ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION")
        for trace,frame in (
            (valid,None), (b"normal\n",png), (valid,fixture_png(240,240)), (valid,png[:-3]),
            (valid,png[:-1]+b"X"), (valid+b"EXTRA "+ack.MARKERS[0]+b"\n",png),
            (valid.replace(ack.MARKERS[0],ack.MARKERS[1]),png),
            (valid.replace(ack.MARKERS[1]+b"\n",b""),png),
            (valid.replace(ack.MARKERS[2],ack.MARKERS[2]+b" private"),png),
            (valid[:-1],png), (b"PASS DASH-PIXELS lane=default api=19\n"+valid,png), (valid.replace(b"before=1",b"before=0"),png),
            (valid.replace(b"targetAlive=true",b"targetAlive=false"),png),
            (valid.replace(b"sameTarget=true",b"sameTarget=false"),png),
            (valid.replace(b"acknowledgement=1",b"acknowledgement=2"),png)):
            with self.subTest(trace=trace[:20],frame=frame is not None),self.assertRaises(ValueError):
                ack.verify(trace,frame)

    def test_email_receipt_requires_exclusive_actual_before_frame_and_complete_owner(self):
        image=fixture_png()
        valid=b"\n".join(email_ack.MARKERS)+b"\nPASS DASH-PIXELS lane=default api=19\n"
        self.assertEqual(email_ack.verify(valid,image),"ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION")
        self.assertEqual(email_ack.verify(valid.replace(b"\n",b"\r\r\n"),image),"ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION")
        self.assertEqual(email_ack.verify(b"normal\n",None),"NOT_USED")
        for raw,frame in ((valid,None),(b"normal\n",image),(valid,fixture_png(240,240)),(valid,image[:-5]),
                          (valid+valid,image),(valid.replace(b"livePid=true",b"livePid=false"),image),
                          (valid.replace(b"soleUid=true",b"soleUid=false"),image),
                          (valid.replace(b"stockSystemApp=true",b"stockSystemApp=false"),image),
                          (valid.replace(b"uniqueEmailCrash=true",b"uniqueEmailCrash=false"),image),
                          (valid.replace(b"focused=true",b"focused=false"),image),
                          (valid.replace(b"actualSwitchOff=true",b"actualSwitchOff=false"),image),
                          (valid.replace(email_ack.MARKERS[1]+b"\n",b""),image),
                          (valid.replace(b"acknowledgement=1",b"acknowledgement=2"),image),
                          (b"FAIL: first actual product failure\n"+valid,image),
                          (b"PASS DASH-PIXELS lane=default api=19\n"+valid,image),
                          (b"\n".join(ack.MARKERS)+b"\n"+valid,image),
                          (valid[:-1],image)):
            with self.subTest(raw=raw[:70]),self.assertRaises(ValueError):
                email_ack.verify(raw,frame)

    def test_email_receipt_rejects_explicit_raw_failure_and_malformed_terminal(self):
        image=fixture_png();valid=b"\n".join(email_ack.MARKERS)+b"\nPASS DASH-PIXELS lane=default api=19\n"
        terminal=b"INSTRUMENTATION_CODE: -1\n"
        self.assertEqual(email_ack.verify(valid,image),"ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION")
        self.assertEqual(email_ack.verify(valid+terminal,image),"ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION")
        bad=(
            b"INSTRUMENTATION_STATUS_CODE: -2\n",
            b"  INSTRUMENTATION_STATUS_CODE: -2\n",
            b"INSTRUMENTATION_RESULT: stack=java.lang.AssertionError: actual failed\n",
            b"java.lang.AssertionError: actual failed\n",
            b"java.lang.RuntimeException: actual failed\n",
            b"FAIL: actual failed\n",
            b"INSTRUMENTATION_RESULT: shortMsg=process crashed\n",
            b"INSTRUMENTATION_FAILED\n",
            terminal+terminal,terminal+b"unrelated trailing line\n",
            b"INSTRUMENTATION_CODE: 0\n",
        )
        with tempfile.TemporaryDirectory() as tmp:
            trace=Path(tmp)/"default.txt";frame=Path(tmp)/"frame.png"
            frame.write_bytes(image)
            for suffix in bad:
                raw=valid+suffix
                with self.subTest(suffix=suffix),self.assertRaises(ValueError):email_ack.verify(raw,image)
                trace.write_bytes(raw)
                cli=subprocess.run([sys.executable,str(ROOT/"scripts/dash-core-qa/kitkat_email_ack.py"),str(trace),str(frame)],
                                   capture_output=True,timeout=10)
                self.assertNotEqual(cli.returncode,0)
            trace.write_bytes(valid+terminal)
            cli=subprocess.run([sys.executable,str(ROOT/"scripts/dash-core-qa/kitkat_email_ack.py"),str(trace),str(frame)],
                               capture_output=True,timeout=10)
            self.assertEqual(cli.returncode,0,cli.stderr)

    def test_actual_scope_and_original_assertions(self):
        s=(SOURCE/"SettingsEntryCheck.java").read_text()
        self.assertEqual(s.count("blocker.whileBlocked(end)"),1)
        self.assertEqual(s.count("false, false,blocker"),1)
        self.assertIn("long end = SystemClock.elapsedRealtime() + CLICK_TIMEOUT_MS;",s)
        self.assertIn("if (!activity.hasWindowFocus() || toggle == null || toggle.isChecked() != expected) return;",s)
        self.assertIn("blocker.originalOffObserved(PlayerMoreSortTouch.currentWindow(inst,activity),end);",s)
        self.assertIn("requireFreshOff(inst); // Binding the screen",s)
        self.assertIn("throw new AssertionError(firstFailure.getMessage()",s)
        decoder=(SOURCE/"FixtureDecoder.java").read_text()
        self.assertIn("launcherAck==null||(api==19&&fresh&&KitkatLauncherCrash.ARG.equals(launcherAck))",decoder)
        shell=(ROOT/"scripts/dash-core-qa/run-device.sh").read_text()
        self.assertEqual(shell.count("launcher_ack=(-e kitkatLauncherAcknowledgement hosted-fenced-core19-default)"),1)
        self.assertIn('"$api/$lane" == 19/default',shell)
        self.assertIn('test "$(adb get-serialno | tr -d',shell)
        self.assertIn("kitkat_launcher_ack.py\" verify",shell)
        code=(SOURCE/"KitkatLauncherCrash.java").read_text()
        self.assertEqual(code.count(".performAction("),1)
        for term in ("setServiceInfo(","executeShellCommand(","adoptShellPermissionIdentity(","forceStop","startActivity(","killProcess(",
                     "e.shortMsg","e.longMsg","e.stackTrace"):
            self.assertNotIn(term,code)

    def test_fence_only_host_admission(self):
        path=ROOT/"scripts/dash-core-qa/kitkat-os-retry.py"
        spec=importlib.util.spec_from_file_location("kitkat_retry_ack",path)
        mod=importlib.util.module_from_spec(spec);spec.loader.exec_module(mod)
        env={"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted","ANDROID_SERIAL":"emulator-5556",
             "CI_EXPECTED_API":"19","CI_KITKAT_LAUNCHER_ACK":"spoof"}
        from types import SimpleNamespace
        for shard,changes,expected in (
            ("core",{},True),("au",{},False),("core",{"ANDROID_SERIAL":"emulator-5554"},False),
            ("core",{"GITHUB_ACTIONS":"false"},False),("core",{"RUNNER_ENVIRONMENT":"self-hosted"},False),
            ("core",{"CI_EXPECTED_API":"21"},False)):
            with patch.object(mod.subprocess,"run",side_effect=[SimpleNamespace(returncode=0),SimpleNamespace(returncode=7)]) as run:
                self.assertEqual(mod.run_attempt("d","t",shard,dict(env,**changes)),7)
                self.assertEqual(run.call_count,2)
                self.assertEqual(run.call_args_list[1].kwargs["env"].get("CI_KITKAT_LAUNCHER_ACK"),
                                 "verified-fenced-core19" if expected else None)
        with patch.object(mod.subprocess,"run",side_effect=[SimpleNamespace(returncode=5)]) as run:
            self.assertEqual(mod.run_attempt("d","t","core",env),5);self.assertEqual(run.call_count,1)

    def test_exact_android_test_guard_with_synthetic_interfaces(self):
        code=(SOURCE/"KitkatLauncherCrash.java").read_text()
        code=re.sub(r"^package .*?;\n|^import [^;]+;\n","",code,flags=re.M)
        code=code.replace("android.util.Base64OutputStream","Base64OutputStream").replace("android.util.Base64.NO_WRAP","0")
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"Driver.java"
            path.write_text("package com.RobinNotBad.BiliClient.activity.settings;\n"
                            "import java.io.*;import java.util.*;\n"+HARNESS+code)
            subprocess.run(["java",str(path),tmp],check=True,timeout=30)

HARNESS=r"""
class Driver {
    static String scenario;
    static String target="com.RobinNotBad.BiliClient.re.test",home="com.android.launcher3";
    static long clock; static int clicks, snapshots, amReads, rootReads, statReads;
    static boolean focused, changed, closeAccepted;
    static List<String> receipts=new ArrayList<>(); static File files;
    static void need(boolean ok) { if(!ok)throw new AssertionError(scenario); }
    static boolean email(){return scenario.startsWith("email-");}
    static boolean is(String s){return s.equals(scenario)||("email-"+s).equals(scenario);}
    static void reset(String mode,File root)throws Exception {
        scenario=mode;clock=0;clicks=snapshots=amReads=rootReads=statReads=0;focused=changed=false;closeAccepted=true;
        receipts.clear();Build.VERSION.SDK_INT=is("api21")?21:19;Build.HARDWARE=is("physical")?"other":"ranchu";
        files=new File(root,mode);need(files.mkdir());
    }
    static KitkatLauncherCrash make(boolean enabled) {
        return KitkatLauncherCrash.create(new Instrumentation(),new SettingTerminalPlayerActivity(),enabled);
    }
    public static void main(String[] args)throws Exception {
        File root=new File(args[0]);
        for(String m:new String[]{"api21","physical","production","notDebug","wrongTest","disabled"}){
            reset(m,root);need(make(!is("disabled"))==null&&clicks==0&&amReads==0);
        }
        for(String m:new String[]{"noHome","ambiguousHome","nonSystem","wrongProcess","wrongUid","sharedUid","wrongLabel",
                "noCrash","otherCrash","anr","duplicateCrash","ourCrash","wrongPid","ownerFocused","ownerDestroyed",
                "ownerFinishing","ownerNoToken","ownerDetached","ownerHidden","wrongSize","foreignRoot","rootClass",
                "rootStale","rootSameWindow","wrongMessage","wrongMessageId","wrongButton","wrongButtonId",
                "duplicateButton","extraAction","buttonDisabled","buttonHidden","wrongNodeOwner","badBounds",
                "secondCrashChanged","secondRootChanged","secondOwnerChanged","expired"}){
            reset(m,root);KitkatLauncherCrash x=make(true);need(x!=null);
            x.whileBlocked(is("expired")?0:7000);need(clicks==0&&receipts.isEmpty()&&snapshots==0);
        }
        reset("positive",root);KitkatLauncherCrash x=make(true);x.whileBlocked(7000);
        need(clicks==1&&snapshots==1&&receipts.size()==2&&focused&&x.attempted());
        x.whileBlocked(7000);need(clicks==1);
        x.verifyOwner(3);x.originalOffObserved(3,7000);need(receipts.size()==3&&clicks==1);
        for(String m:new String[]{"lateFrame","lateStatus","replacedAfterStatus","changedCrashAfterStatus","lateAction","rejectAction"}){
            reset(m,root);x=make(true);
            boolean failed=false;try{x.whileBlocked(7000);}catch(AssertionError e){failed=true;}
            need(failed&&x.attempted()&&receipts.size()<3);
            int before=clicks;x.whileBlocked(7000);need(clicks==before&&clicks<=1);
            if(!is("lateAction")&&!is("rejectAction"))need(clicks==0);
        }
        reset("wrongReturn",root);x=make(true);x.whileBlocked(7000);
        boolean failed=false;try{x.originalOffObserved(4,7000);}catch(AssertionError e){failed=true;}
        need(failed&&receipts.size()==2&&clicks==1);
        // Exercise the exact second identity on the same actual Java guard,
        // with the same root/owner/action/deadline requirements as Launcher.
        for(String m:new String[]{"absent","nonSystem","updated","wrongSource","wrongProcessName","wrongPackage",
                "disabledApp","wrongUid","sharedUid","wrongLabel","noCrash","otherCrash","anr","duplicateCrash",
                "ourCrash","wrongPid","wrongErrorUid","liveMissing","liveWrongPid","liveWrongUid","liveOtherProcess",
                "liveForeignPkg","liveSharedPkg","liveDuplicate","liveWrongTgid","liveNoPackage","liveSecurity",
                "liveZombie","liveOversize","liveTruncated","liveBadStat","withinLiveChanged",
                "secondCrashChanged","secondLiveChanged","liveLate","ownerFocused","ownerDestroyed","ownerNoToken",
                "ownerDetached","wrongSize","foreignRoot","rootClass","rootStale","rootSameWindow","wrongMessage",
                "wrongMessageId","wrongButton","wrongButtonId","duplicateButton","extraAction","buttonDisabled",
                "buttonHidden","badBounds","wrongNodeOwner","secondRootChanged","secondOwnerChanged","expired"}){
            reset("email-"+m,root);x=make(true);need(x!=null);
            x.whileBlocked(is("expired")?0:7000);need(clicks==0&&snapshots==0&&receipts.isEmpty());
        }
        reset("email-positive",root);x=make(true);x.whileBlocked(7000);
        need(x.attempted()&&clicks==1&&snapshots==1&&receipts.size()==2&&focused);
        need(receipts.get(0).contains("DASH_KITKAT_EMAIL before=1")&&receipts.get(1).contains("DASH_KITKAT_EMAIL acknowledgement=1"));
        need(new File(files,"dash-settings-email-before.png.b64").isFile());
        need(!new File(files,"dash-settings-launcher-before.png.b64").exists());
        x.whileBlocked(7000);x.originalOffObserved(3,7000);need(clicks==1&&receipts.size()==3);
        need(receipts.get(2).contains("DASH_KITKAT_EMAIL after=1"));
        for(String m:new String[]{"lateFrame","lateStatus","replacedAfterStatus","changedCrashAfterStatus",
                "changedLiveAfterStatus","lateAction","rejectAction","noFocusRestore","wrongReturn"}){
            reset("email-"+m,root);x=make(true);boolean bad=false;
            try { x.whileBlocked(7000); x.originalOffObserved(is("wrongReturn")?4:3,7000); }
            catch(AssertionError e){bad=true;}
            need(bad&&x.attempted()&&receipts.size()<3&&clicks<=1);
            int before=clicks;x.whileBlocked(7000);need(clicks==before);
        }
        System.out.println("actual guard: Launcher and Email positive plus independent hostile synthetic routes validated");
    }
}
class SettingTerminalPlayerActivity extends Activity {}
class Build {static class VERSION {static int SDK_INT=19;} static String HARDWARE="ranchu";}
class SystemClock {static long elapsedRealtime(){return Driver.clock;}}
class Process {static int myUid(){return 11000;}static int myPid(){return 501;}}
class Bundle {String v;void putString(String k,String s){v=s;}}
class Intent {static final String ACTION_MAIN="android.intent.action.MAIN",CATEGORY_HOME="android.intent.category.HOME";Intent(String a){}Intent addCategory(String s){return this;}}
class Context extends Driver {
    static final String ACTIVITY_SERVICE="activity";String pkg;Context(String p){pkg=p;}
    String getPackageName(){return pkg;}ApplicationInfo getApplicationInfo(){ApplicationInfo a=new ApplicationInfo();a.flags=is("notDebug")?0:2;return a;}
    PackageManager getPackageManager(){return new PackageManager();}
    Object getSystemService(String s){return new ActivityManager();}
    File getFilesDir(){return files;}
}
class ApplicationInfo {static final int FLAG_SYSTEM=1,FLAG_DEBUGGABLE=2,FLAG_UPDATED_SYSTEM_APP=128;String packageName,processName,sourceDir;int uid,flags;boolean enabled=true;}
class ActivityInfo {ApplicationInfo applicationInfo;String packageName,processName,name="com.android.launcher3.Launcher";boolean enabled=true;}
class ResolveInfo {ActivityInfo activityInfo;}
class PackageManager extends Driver {
    static final int MATCH_DEFAULT_ONLY=65536;
    ResolveInfo resolveActivity(Intent i,int f){
        if(is("noHome"))return null;
        ResolveInfo r=new ResolveInfo();r.activityInfo=new ActivityInfo();
        ApplicationInfo a=new ApplicationInfo();a.packageName=home;a.processName=is("wrongProcess")?"other":home;
        a.uid=is("wrongUid")?Process.myUid():11001;a.flags=is("nonSystem")?0:1;
        r.activityInfo.applicationInfo=a;r.activityInfo.packageName=home;r.activityInfo.processName=a.processName;
        return r;
    }
    List<ResolveInfo> queryIntentActivities(Intent i,int f){ResolveInfo r=resolveActivity(i,f);
        if(r==null)return new ArrayList<>();return is("ambiguousHome")?Arrays.asList(r,r):Arrays.asList(r);}
    static class NameNotFoundException extends Exception {}
    ApplicationInfo getApplicationInfo(String pkg,int flags)throws NameNotFoundException {
        if(!email()||is("absent"))throw new NameNotFoundException();
        need("com.android.email".equals(pkg)&&flags==0);
        ApplicationInfo a=new ApplicationInfo();a.packageName=is("wrongPackage")?"other":pkg;
        a.processName=is("wrongProcessName")?"other":pkg;a.sourceDir=is("wrongSource")?"/data/app/Email.apk":"/system/app/Email.apk";
        a.uid=is("wrongUid")?Process.myUid():11002;a.flags=is("nonSystem")?0:is("updated")?129:1;
        a.enabled=!is("disabledApp");return a;
    }
    String[] getPackagesForUid(int u){String p=u==11002?"com.android.email":home;return is("sharedUid")?new String[]{p,"other"}:new String[]{p};}
    CharSequence getApplicationLabel(ApplicationInfo a){return is("wrongLabel")?"Other":"com.android.email".equals(a.packageName)?"Email":"Launcher";}
}
class ActivityManager extends Driver {
    static class ProcessErrorStateInfo {static final int CRASHED=1;int condition=1,pid=601,uid=11001;String processName=home;}
    List<ProcessErrorStateInfo> getProcessesInErrorState(){
        amReads++;if(is("noCrash"))return null;
        ProcessErrorStateInfo e=new ProcessErrorStateInfo();
        if(email()){e.processName="com.android.email";e.pid=602;e.uid=is("wrongErrorUid")?11003:11002;}
        if(is("anr"))e.condition=2;
        if(is("otherCrash")||is("secondCrashChanged")&&amReads>1||is("changedCrashAfterStatus")&&!receipts.isEmpty())e.processName="other";
        if(is("ourCrash")){e.processName=target;e.uid=Process.myUid();}
        if(is("wrongPid"))e.pid=Process.myPid();
        return is("duplicateCrash")?Arrays.asList(e,e):Arrays.asList(e);
    }
}
// Redirect exactly the three real proc input files to controlled synthetic
// kernel-shaped bytes. All production parsing and identity/time gates run.
class FileInputStream extends ByteArrayInputStream {
    FileInputStream(File p)throws IOException { super(data(p)); }
    static byte[] data(File p)throws IOException {
        String path=p.getPath();Driver.need(Driver.email());
        Driver.need(path.equals("/proc/602/stat")||path.equals("/proc/602/status")||path.equals("/proc/602/cmdline"));
        if(Driver.is("liveMissing"))throw new FileNotFoundException();
        if(Driver.is("liveSecurity"))throw new SecurityException();
        if(Driver.is("liveLate"))Driver.clock=8000;
        String value;
        if(path.endsWith("/stat")){
            Driver.statReads++;
            long ticks=1234;
            if(Driver.is("withinLiveChanged")&&Driver.statReads==2||
                Driver.is("secondLiveChanged")&&Driver.statReads>2||
                Driver.is("changedLiveAfterStatus")&&!Driver.receipts.isEmpty())ticks++;
            int pid=Driver.is("liveWrongPid")?603:602;
            String state=Driver.is("liveZombie")?"Z":"S";
            StringBuilder stat=new StringBuilder(pid+" (com.android.ema) "+state);
            for(int i=4;i<=21;i++)stat.append(" 0");
            stat.append(" ").append(ticks).append(" 0 0 0\n");
            value=Driver.is("liveBadStat")?"602 (bad) S 0\n":stat.toString();
        }else if(path.endsWith("/status")){
            String uid=Driver.is("liveWrongUid")?"11003":"11002";
            value="Name:\tcom.android.ema\nTgid:\t"+(Driver.is("liveWrongTgid")?603:602)+"\nPid:\t602\nUid:\t"+uid+" "+uid+" "+uid+" "+uid+"\n";
            if(Driver.is("liveDuplicate"))value+="Uid:\t11002 11002 11002 11002\n";
            if(Driver.is("liveTruncated"))value=value.substring(0,value.length()-1);
            if(Driver.is("liveOversize"))value+="x".repeat(17000);
        }else{
            value=Driver.is("liveNoPackage")?"":Driver.is("liveOtherProcess")?"other\0":
                    Driver.is("liveForeignPkg")?"com.android.email.other\0":
                    Driver.is("liveSharedPkg")?"com.android.email\0other\0":"com.android.email\0\0";
            }
        return value.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }
}

class Resources {
    static Resources getSystem(){return new Resources();}
    int getIdentifier(String k,String t,String p){return Arrays.asList("aerr_application","force_close","wait","report").indexOf(k)+1;}
    String getResourcePackageName(int i){return "android";}String getResourceTypeName(int i){return "string";}
    String getResourceEntryName(int i){return Arrays.asList("aerr_application","force_close","wait","report").get(i-1);}
    String getString(int i,Object... a){return i==1?"Unfortunately, "+a[0]+" has stopped.":i==2?"OK":i==3?"Wait":"Report";}
}
class IBinder {}
class Point {int x,y;}
class Rect {
    int l,t,r,b;Rect(){}Rect(int a,int c,int d,int e){l=a;t=c;r=d;b=e;}
    boolean isEmpty(){return r<=l||b<=t;}
    boolean contains(Rect n){return l<=n.l&&t<=n.t&&r>=n.r&&b>=n.b;}
    void set(Rect n){l=n.l;t=n.t;r=n.r;b=n.b;}
    public boolean equals(Object o){if(!(o instanceof Rect))return false;Rect n=(Rect)o;return l==n.l&&t==n.t&&r==n.r&&b==n.b;}
}
class View extends Driver {
    static final int VISIBLE=0;final IBinder token=new IBinder();
    boolean isAttachedToWindow(){return !is("ownerDetached");} boolean isShown(){return !is("ownerHidden");}
    int getWindowVisibility(){return VISIBLE;}boolean hasWindowFocus(){return focused||is("ownerFocused");}
    IBinder getWindowToken(){return is("ownerNoToken")?null:token;}
    AccessibilityNodeInfo createAccessibilityNodeInfo(){return AccessibilityNodeInfo.owner();}
}
class Window extends Driver {
    final View first=new View(),second=new View();int reads;
    View peekDecorView(){reads++;return changed||is("secondOwnerChanged")&&reads>1?second:first;}
}
class Display extends Driver {void getRealSize(Point p){p.x=is("wrongSize")?240:320;p.y=640;}}
class WindowManager {Display getDefaultDisplay(){return new Display();}}
class Activity extends Driver {
    final Window w=new Window();
    boolean isDestroyed(){return is("ownerDestroyed");}boolean isFinishing(){return is("ownerFinishing");}
    Window getWindow(){return w;}WindowManager getWindowManager(){return new WindowManager();}
    boolean hasWindowFocus(){return focused||is("ownerFocused");}
}
class Instrumentation extends Driver {
    final UiAutomation ui=new UiAutomation();
    Context getTargetContext(){return new Context(is("production")?"com.prod":target);}
    Context getContext(){return new Context(is("wrongTest")?"com.other":target+".test");}
    UiAutomation getUiAutomation(){return ui;}void runOnMainSync(Runnable r){r.run();}
    void sendStatus(int code,Bundle b){need(code==2);receipts.add(b.v);
        if(is("lateStatus"))clock=8000;if(is("replacedAfterStatus"))changed=true;}
}
class UiAutomation extends Driver {
    AccessibilityNodeInfo getRootInActiveWindow(){rootReads++;return AccessibilityNodeInfo.root();}
    Bitmap takeScreenshot(){snapshots++;if(is("lateFrame"))clock=8000;return new Bitmap();}
}
class Bitmap {
    enum CompressFormat {PNG} int getWidth(){return 320;}int getHeight(){return 640;}
    boolean compress(CompressFormat f,int n,OutputStream out){try{out.write(1);return true;}catch(IOException e){return false;}}
    void recycle(){}
}
class Base64OutputStream extends FilterOutputStream {Base64OutputStream(OutputStream o,int n){super(o);}}
class AccessibilityNodeInfo extends Driver {
    static final int ACTION_CLICK=16,ACTION_LONG_CLICK=32;
    String key,pkg="android",cls,id,text="";int win=1;boolean visible=true,enabled=true,clickable=false,fresh=true;
    Rect box=new Rect(8,8,312,632);List<AccessibilityNodeInfo> children=new ArrayList<>();
    AccessibilityNodeInfo(String k,String type){key=k;cls=type;}
    static AccessibilityNodeInfo owner(){AccessibilityNodeInfo n=new AccessibilityNodeInfo("owner","android.view.View");n.pkg=target;n.win=3;return n;}
    static AccessibilityNodeInfo root(){
        AccessibilityNodeInfo r=new AccessibilityNodeInfo(is("secondRootChanged")&&rootReads>1?"replacement":"root","android.widget.FrameLayout");
        if(is("foreignRoot"))r.pkg="foreign";if(is("rootClass"))r.cls="android.widget.LinearLayout";if(is("rootStale"))r.fresh=false;
        if(is("rootSameWindow"))r.win=3;
        AccessibilityNodeInfo m=new AccessibilityNodeInfo("message","android.widget.TextView");
        m.id=is("wrongMessageId")?"android:id/other":"android:id/message";
        m.text=is("wrongMessage")?"Other error":email()?"Unfortunately, Email has stopped.":"Unfortunately, Launcher has stopped."; m.box=new Rect(15,20,290,60);
        AccessibilityNodeInfo b=new AccessibilityNodeInfo("button","android.widget.Button");
        b.id=is("wrongButtonId")?"android:id/button2":"android:id/button1";b.text=is("wrongButton")?"Continue":"OK";
        b.clickable=true;b.visible=!is("buttonHidden");b.enabled=!is("buttonDisabled");b.box=is("badBounds")?new Rect(-2,80,70,100):new Rect(120,80,200,100);
        if(is("wrongNodeOwner"))b.pkg="foreign";
        r.children.add(m);r.children.add(b);
        if(is("duplicateButton")||is("extraAction")){AccessibilityNodeInfo x=new AccessibilityNodeInfo("other","android.widget.Button");x.clickable=true;x.text=is("duplicateButton")?"OK":"Report";x.id="android:id/button2";r.children.add(x);}
        return r;
    }
    boolean refresh(){return fresh;}int getWindowId(){return win;}CharSequence getPackageName(){return pkg;}
    CharSequence getClassName(){return cls;}String getViewIdResourceName(){return id;}
    CharSequence getText(){return text;}boolean isVisibleToUser(){return visible;}boolean isEnabled(){return enabled;}
    boolean isClickable(){return clickable;}boolean isLongClickable(){return false;}int getActions(){return clickable?ACTION_CLICK:0;}
    List<AccessibilityNodeInfo> findAccessibilityNodeInfosByText(String value){List<AccessibilityNodeInfo> out=new ArrayList<>();
        if(value.equals(text))out.add(this);for(AccessibilityNodeInfo c:children)out.addAll(c.findAccessibilityNodeInfosByText(value));return out;}
    static AccessibilityNodeInfo obtain(AccessibilityNodeInfo n){return n;}
    void getBoundsInScreen(Rect n){n.set(box);}int getChildCount(){return children.size();}
    AccessibilityNodeInfo getChild(int i){return children.get(i);}void recycle(){}
    public boolean equals(Object o){return o instanceof AccessibilityNodeInfo && key.equals(((AccessibilityNodeInfo)o).key)&&win==((AccessibilityNodeInfo)o).win;}
    boolean performAction(int a){
        need(a==ACTION_CLICK&&"button".equals(key));clicks++;
        if(is("lateAction"))clock=8000;
        if(is("rejectAction"))return false;
        focused=!is("noFocusRestore");return true;
    }
}
"""
if __name__=="__main__":
    unittest.main()

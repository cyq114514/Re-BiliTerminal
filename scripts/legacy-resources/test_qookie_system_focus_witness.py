"""Compile the actual API19 failure-only classifier with small Android stubs."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
JAVA=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/QookieSystemFocusWitness.java"
STUBS={
"android/graphics/Rect.java":"""package android.graphics;
public class Rect {
 public int l,t,r,b;
 public void set(int l,int t,int r,int b){this.l=l;this.t=t;this.r=r;this.b=b;}
 public void set(Rect n){set(n.l,n.t,n.r,n.b);}
 public boolean isEmpty(){return r<=l||b<=t;}
 public boolean contains(Rect n){return l<=n.l&&t<=n.t&&r>=n.r&&b>=n.b;}
 public boolean equals(Object o){if(!(o instanceof Rect))return false;Rect n=(Rect)o;return l==n.l&&t==n.t&&r==n.r&&b==n.b;}
}""",
"android/accessibilityservice/AccessibilityServiceInfo.java":"""package android.accessibilityservice;
public class AccessibilityServiceInfo {public static final int FLAG_REPORT_VIEW_IDS=16; public int flags=16;}
""",
"android/content/pm/ApplicationInfo.java":"""package android.content.pm;
public class ApplicationInfo {public static final int FLAG_SYSTEM=1,FLAG_UPDATED_SYSTEM_APP=128;public int uid=1000,flags=1;public String packageName="android";}
""",
"android/content/pm/PackageManager.java":"""package android.content.pm;
public class PackageManager {public ApplicationInfo app=new ApplicationInfo();public int queries;public Runnable onQuery;
 public ApplicationInfo getApplicationInfo(String s,int flags){queries++;if(onQuery!=null)onQuery.run();return app;}}
""",
"android/content/Context.java":"""package android.content;
public class Context {public final android.content.pm.PackageManager pm=new android.content.pm.PackageManager();public Runnable onManager;
 public android.content.pm.PackageManager getPackageManager(){if(onManager!=null)onManager.run();return pm;}}
""",
"android/content/res/Resources.java":"""package android.content.res;
public class Resources {
 static final String[] keys={"","aerr_process","force_close","anr_process","wait","report"};
 public static Resources getSystem(){return new Resources();}
 public int getIdentifier(String key,String type,String pkg){for(int i=1;i<keys.length;i++)if(keys[i].equals(key))return i;return 0;}
 public String getResourcePackageName(int i){return "android";}public String getResourceTypeName(int i){return "string";}
 public String getResourceEntryName(int i){return keys[i];}
 public String getString(int i,Object... a){return i==1?"Crash "+a[0]:i==3?"ANR "+a[0]:i==2?"Close":i==4?"Wait":"Report";}
}""",
"android/view/accessibility/AccessibilityNodeInfo.java":"""package android.view.accessibility;
import android.graphics.Rect;
import java.util.*;
public class AccessibilityNodeInfo {
 public String pkg="android",kind="android.widget.FrameLayout",text="",rid="";
 public int id=17,identity=1,queries=0,refreshes=0,recycled=0;public boolean fresh=true,visible=true,enabled=true,clickable=false;
 public Runnable onQuery,onRefresh;
 public Rect box=new Rect();public Map<String,List<AccessibilityNodeInfo>> nodes=new HashMap<>();
 public AccessibilityNodeInfo(){box.set(0,0,240,240);}
 public boolean refresh(){refreshes++;if(onRefresh!=null)onRefresh.run();return fresh;} public int getWindowId(){return id;} public boolean isVisibleToUser(){return visible;}
 public CharSequence getPackageName(){return pkg;} public CharSequence getClassName(){return kind;}
 public String getViewIdResourceName(){return rid;} public CharSequence getText(){return text;}
 public boolean isEnabled(){return enabled;} public boolean isClickable(){return clickable;}
 public void getBoundsInScreen(Rect r){r.set(box);} public void recycle(){recycled++;}
 public List<AccessibilityNodeInfo> findAccessibilityNodeInfosByText(String s){queries++;if(onQuery!=null)onQuery.run();return nodes.getOrDefault(s,Collections.emptyList());}
 public boolean equals(Object o){return o instanceof AccessibilityNodeInfo&&((AccessibilityNodeInfo)o).identity==identity;}
}""",
"android/app/UiAutomation.java":"""package android.app;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.accessibility.AccessibilityNodeInfo;
public class UiAutomation {
 public AccessibilityServiceInfo info=new AccessibilityServiceInfo();public AccessibilityNodeInfo next;public int reads,serviceReads;
 public Runnable onService,onRoot;
 public AccessibilityServiceInfo getServiceInfo(){serviceReads++;if(onService!=null)onService.run();return info;}
 public AccessibilityNodeInfo getRootInActiveWindow(){reads++;if(onRoot!=null)onRoot.run();return next;}
}""",
"com/RobinNotBad/BiliClient/ui/Probe.java":"""package com.RobinNotBad.BiliClient.ui;
import android.app.UiAutomation;
import android.content.Context;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;
public class Probe {
 static final String MSG="Crash android.process.acore";
 static AccessibilityNodeInfo node(String msg,boolean button){
  AccessibilityNodeInfo n=new AccessibilityNodeInfo();n.text=msg;n.kind=button?"android.widget.Button":"android.widget.TextView";
  n.rid=button?"android:id/button1":"android:id/message";n.clickable=button;n.box.set(10,10,220,100);return n;
 }
 static AccessibilityNodeInfo root(){AccessibilityNodeInfo n=new AccessibilityNodeInfo();
  n.nodes.put(MSG,List.of(node(MSG,false)));n.nodes.put("Close",List.of(node("Close",true)));return n;}
 static void check(String mode,String want,String wantUid,int reads){
  AccessibilityNodeInfo first=root(),again=root();
  UiAutomation ui=new UiAutomation();ui.next=again;Context c=new Context();
  switch(mode){
   case "foreign":first.pkg="foreign.private";break;
   case "stale":first.fresh=false;break;
   case "invisible":first.visible=false;break;
   case "undefined":first.id=Integer.MAX_VALUE;break;
   case "shape":first.kind="android.widget.TextView";break;
   case "noIds":ui.info.flags=0;break;
   case "later":first.nodes.clear();break;
   case "duplicate":first.nodes.put(MSG,List.of(node(MSG,false),node(MSG,false)));break;
   case "wrongId":first.nodes.get(MSG).get(0).rid="android:id/other";break;
   case "foreignNode":first.nodes.get(MSG).get(0).pkg="foreign.private";break;
   case "wrongWindow":first.nodes.get(MSG).get(0).id=18;break;
   case "nodeBounds":first.nodes.get(MSG).get(0).box.set(10,10,250,100);break;
   case "wrongText":first.nodes.get(MSG).get(0).text="Private secret text";break;
   case "anr":first.nodes.put("ANR android.process.acore",List.of(node("ANR android.process.acore",false)));break;
   case "report":first.nodes.put("Report",List.of(node("Report",true)));break;
   case "changedRoot":again.identity=2;break;
   case "changedWindow":again.id=18;break;
   case "changedNodes":again.nodes.clear();break;
   case "changedGeometry":again.box.set(0,0,239,240);break;
   case "uidUnknown":c.pm.app.uid=9999;break;
   case "uidUpdated":c.pm.app.flags=129;break;
  }
  QookieSystemFocusWitness out=QookieSystemFocusWitness.observe(ui,c,first,()->true);
  if(!want.equals(out.dialog)||!wantUid.equals(out.frameworkPackageUid)||ui.reads!=reads)
    throw new AssertionError(mode+" "+out.receipt()+" reads="+ui.reads);
  if(!out.receipt().endsWith("actualWindowOwnerUid=UNKNOWN")||out.receipt().contains("Private")
    ||out.receipt().contains("android.process.acore")||out.receipt().contains("foreign.private"))throw new AssertionError(mode);
  if(mode.equals("foreign")&&first.queries!=0)throw new AssertionError("foreign node content inspected");
 }
 static void cancelled(String mode,int firstRefresh,int service,int firstText,int rootReads,int pmQueries){
  AccessibilityNodeInfo first=root(),again=root(),message=first.nodes.get(MSG).get(0);
  UiAutomation ui=new UiAutomation();ui.next=again;Context c=new Context();
  java.util.concurrent.atomic.AtomicBoolean open=new java.util.concurrent.atomic.AtomicBoolean(true);
  Runnable close=()->open.set(false);
  switch(mode){
   case "before":close.run();break;
   case "refresh":first.onRefresh=close;break;
   case "service":ui.onService=close;break;
   case "query":first.onQuery=close;break;
   case "node":message.onRefresh=close;break;
   case "absent":first.onQuery=()->{if(first.queries==3)close.run();};break;
   case "again":ui.onRoot=close;break;
   case "manager":c.onManager=close;break;
   case "pm":c.pm.onQuery=close;break;
  }
  QookieSystemFocusWitness got=QookieSystemFocusWitness.observe(ui,c,first,open::get);
  if(!got.dialog.equals("UNKNOWN")||!got.frameworkPackageUid.equals("UNKNOWN")||
    first.refreshes!=firstRefresh||ui.serviceReads!=service||first.queries!=firstText||
    ui.reads!=rootReads||c.pm.queries!=pmQueries)throw new AssertionError("late query "+mode+" "+got.receipt());
  if(mode.equals("query")&&(message.refreshes!=0||message.recycled!=1))throw new AssertionError("cancelled query node not recycled");
  if(mode.equals("again")&&(again.refreshes!=0||again.recycled!=1))throw new AssertionError("cancelled root not recycled");
 }
 public static void main(String[] args){
  check("valid","ACORE_CRASH_NODES","SYSTEM_1000",1);
  cancelled("before",0,0,0,0,0);
  cancelled("refresh",1,0,0,0,0);
  cancelled("service",1,1,0,0,0);
  cancelled("query",1,1,1,0,0);
  cancelled("node",1,1,1,0,0);
  cancelled("absent",1,1,3,0,0);
  cancelled("again",1,1,5,1,0);
  cancelled("manager",1,1,5,1,0);
  cancelled("pm",1,1,5,1,1);
  for(String m:new String[]{"foreign","stale","invisible","undefined","shape","noIds","later","duplicate","wrongId","foreignNode","wrongWindow","nodeBounds","wrongText","anr","report"})
    check(m,"UNKNOWN","UNKNOWN",0);
  for(String m:new String[]{"changedRoot","changedWindow","changedNodes","changedGeometry"})
    check(m,"UNKNOWN","UNKNOWN",1);
  for(String m:new String[]{"uidUnknown","uidUpdated"})check(m,"ACORE_CRASH_NODES","UNKNOWN",1);
 }
}"""
}
class QookieSystemFocusTest(unittest.TestCase):
 def test_actual_java_whitelist_and_same_root_bracket(self):
  with tempfile.TemporaryDirectory() as td:
   base=Path(td);files=[]
   for name,content in STUBS.items():
    path=base/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(content);files.append(str(path))
   subprocess.run(["java","-m","jdk.compiler/com.sun.tools.javac.Main","-d",td,*files,str(JAVA)],check=True,timeout=30)
   subprocess.run(["java","-cp",td,"com.RobinNotBad.BiliClient.ui.Probe"],check=True,timeout=30)
 def test_actual_worker_timeout_atomic_publication(self):
  source=JAVA.with_name("QookieFocusDiagnostics.java").read_text()
  active=source[source.index("    private static final class Active {"):source.index("    static final class Snapshot {")]
  program="""import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
class Host {
 static String mode;
 static long now;
 static int supplementary;
 static class System {static long nanoTime(){return now;}}
 static class Thread {
  Thread(Object task,String name){}
  void setDaemon(boolean b){} void start(){}
  static java.lang.Thread currentThread(){return java.lang.Thread.currentThread();}
 }
 // A deterministic scheduler boundary. Cancellation is not a join: a callable
 // already running in Binder may complete between cancel and the caller's next
 // state read. Invoke its remaining work during cancel to force that interleaving.
 static class FutureTask<T>{
  Callable<T> body;boolean ran;
  FutureTask(Callable<T> c){body=c;}
  T get(long timeout,TimeUnit unit)throws Exception{
   require(timeout==750&&unit==TimeUnit.MILLISECONDS,"original worker budget");
   if(mode.equals("late-basic")){now=751_000_000L;throw new TimeoutException();}
   ran=true; T value=body.call();
   if(mode.equals("early-fallback")){now=751_000_000L;throw new TimeoutException();}
   return value;
  }
  boolean cancel(boolean interrupt){if(!ran){ran=true;try{body.call();}catch(Exception e){throw new AssertionError(e);}}return true;}
 }
 static class Rect {
  boolean isEmpty(){return false;}void set(Rect other){}
 }
 static class AccessibilityNodeInfo {
  boolean refresh(){return true;}boolean isVisibleToUser(){return true;}
  int getWindowId(){return 17;}void getBoundsInScreen(Rect r){}
  CharSequence getPackageName(){return "android";}void recycle(){}
 }
 static class UiAutomation {
  AccessibilityNodeInfo getRootInActiveWindow(){return new AccessibilityNodeInfo();}
 }
 static class Instrumentation {UiAutomation getUiAutomation(){return new UiAutomation();}}
 static class Activity {String getPackageName(){return "target";}}
 static class QookieSystemFocusWitness {
  interface Budget {boolean allowed();}
  final String dialog;
  QookieSystemFocusWitness(String s){dialog=s;}
  static QookieSystemFocusWitness unknown(){return new QookieSystemFocusWitness("UNKNOWN");}
  static QookieSystemFocusWitness observe(UiAutomation ui,Activity host,AccessibilityNodeInfo root){
   supplementary++;
   if(mode.equals("late-supplement"))now=751_000_000L;
   return new QookieSystemFocusWitness("ACORE_CRASH_NODES");
  }
  static QookieSystemFocusWitness observe(UiAutomation ui,Activity host,AccessibilityNodeInfo root,Budget budget){
   if(!budget.allowed())return unknown();return observe(ui,host,root);
  }
 }
 static boolean defined(int id){return id>=0&&id<Integer.MAX_VALUE;}
 """+active+"""
 static void require(boolean b,String label){if(!b)throw new AssertionError(label);}
 public static void main(String[] args){
   for(String m:new String[]{"late-basic","early-fallback","late-supplement","normal"}){
    mode=m;now=0;supplementary=0;Active a=active(new Instrumentation(),new Activity());
    String category=m.equals("late-basic")?"UNAVAILABLE":"ANDROID_SYSTEM";
    String dialog=m.equals("normal")?"ACORE_CRASH_NODES":"UNKNOWN";
    System.out.println(m+" category="+a.category+" dialog="+a.system.dialog+" supplemental="+supplementary);
    require(category.equals(a.category)&&dialog.equals(a.system.dialog),"late observation published: "+m);
    if(m.equals("late-basic"))require(supplementary==0,"supplemental query after cancel");
   }
 }
}
""".replace("System.out.println","java.lang.System.out.println")
  with tempfile.TemporaryDirectory() as td:
   path=Path(td)/"Host.java";path.write_text(program)
   subprocess.run(["java","-m","jdk.compiler/com.sun.tools.javac.Main","-d",td,str(path)],check=True,timeout=30)
   result=subprocess.run(["java","-cp",td,"Host"],capture_output=True,text=True,timeout=30)
   self.assertEqual(result.returncode,0,result.stdout+result.stderr)

 def test_original_gate_no_side_effect_or_extended_budget(self):
  witness=JAVA.read_text()
  diagnostics=JAVA.with_name("QookieFocusDiagnostics.java").read_text()
  original=JAVA.with_name("QookieGeometryEvidence.java").read_text()
  self.assertIn("task.get(750,TimeUnit.MILLISECONDS)",diagnostics)
  self.assertIn("publication.publish(a,false)",diagnostics)
  self.assertIn("Active first=publication.seal(false);task.cancel(true);return first;",diagnostics)
  self.assertIn("System.nanoTime()-deadline<0",diagnostics)
  self.assertIn('long end = SystemClock.uptimeMillis() + 9000',original)
  self.assertIn('&& host.hasWindowFocus())',original)
  self.assertIn('throw new AssertionError(msg)',original)
  for banned in ("performAction(","setServiceInfo(","sleep(","waitForIdle","takeScreenshot("):
   self.assertNotIn(banned,witness)

if __name__=="__main__":
 unittest.main()

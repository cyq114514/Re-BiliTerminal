"""Execute the actual retirement and registry loops with a deterministic API 30 fake."""
from pathlib import Path
import subprocess
import tempfile
import unittest

SOURCE = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/PlayerMoreSortTouch.java"


def program(source):
    def section(start, end):
        i = source.index(start)
        return source[i:source.index(end, i)]

    return r"""
import java.util.concurrent.atomic.AtomicReference;
class Probe {
 static int poll, now, reads;
 static String mode;
 static StringBuilder trace=new StringBuilder();
 static void require(boolean pass,String msg){if(!pass)throw new AssertionError(msg);}
 static void event(String s){trace.append(s);}
 static class Build {static class VERSION {static int SDK_INT=30;}}
 static class SystemClock {
    static long uptimeMillis(){event("t");return now;}
    static void sleep(long ms){require(ms==65,"sleep");event("s");now+=ms;poll++;}
 }
 interface Check { boolean test() throws Exception; }
 static class Rect { boolean empty; boolean isEmpty(){return empty;} }
 static class View {
    boolean isAttachedToWindow(){return false;}
    boolean hasWindowFocus(){return true;}
    boolean isShown(){return true;}
    android.os.IBinder getWindowToken(){return null;}
 }
 static class Activity {
    View v=new View();
    Activity getWindow(){return this;}
    View getDecorView(){return v;}
    boolean isDestroyed(){return true;}
    String getPackageName(){return "fixture";}
 }
 static class AudioPlayerMoreSortActivity extends Activity {}
 static class MusicPlayerMoreSortActivity extends Activity {}
 static class Pages {AtomicReference<Activity> resumed=new AtomicReference<>();}
 static Pages pages=new Pages();
 static Activity first=new AudioPlayerMoreSortActivity(), other=new AudioPlayerMoreSortActivity();
 static class SortWindow {
    Activity activity=new AudioPlayerMoreSortActivity(); View decor=activity.v; int id=17;
    SortRetirementPolicy.Navigation navigation; android.os.IBinder token; Rect bounds; boolean requestedScale100;
 }
 static class Instrumentation {
    void runOnMainSync(Runnable r){
        event("m");reads=0;
        if(mode.equals("swap")&&poll==106)pages.resumed.set(other);
        if(mode.equals("resumed")&&poll==107)pages.resumed.set(other);
        r.run();
        if(mode.equals("resumed"))pages.resumed.set(first);
    }
    android.app.UiAutomation getUiAutomation(){event("u");return new android.app.UiAutomation();}
 }
 static int decorWindow(Instrumentation i,Activity a){
    event("d");reads++;
    return mode.equals("decor")&&reads==2?19:18;
 }
 static class AccessibilityNodeInfo {
    boolean refresh(){event("r");return !mode.equals("stale");}
    int getWindowId(){event("i");return mode.equals("id")?19:18;}
    String getPackageName(){event("p");return "fixture";}
    boolean isVisibleToUser(){event("v");return mode.equals("pass")||mode.equals("visible");}
    void recycle(){event("x");}
 }
 static class android {
   static class os {interface IBinder {}}
   static class util {static class Log {static void i(String t,String msg){event("l");}}}
   static class accessibilityservice {static class AccessibilityServiceInfo {
      static final int FLAG_RETRIEVE_INTERACTIVE_WINDOWS=64; int flags=64;
   }}
   static class app {static class UiAutomation {
      accessibilityservice.AccessibilityServiceInfo getServiceInfo(){event("g");return new accessibilityservice.AccessibilityServiceInfo();}
      void setServiceInfo(Object info){throw new AssertionError("observer changed");}
      java.util.List<view.accessibility.AccessibilityWindowInfo> getWindows(){
          event("w");return java.util.List.of(new view.accessibility.AccessibilityWindowInfo());
      }
   }}
   static class view {static class accessibility {static class AccessibilityWindowInfo {
      int n;static final int TYPE_APPLICATION=1;
      int getId(){event("I");return 18;}
      int getType(){event("T");return TYPE_APPLICATION;}
      int getLayer(){event("L");return 0;}
      boolean isActive(){event("A");return true;}
      boolean isFocused(){event("F");return true;}
      boolean isAccessibilityFocused(){throw new AssertionError();}
      void getBoundsInScreen(Rect r){
          event("b");n++;
          r.empty=!(mode.equals("pass")||mode.equals("full")||mode.equals("changed")&&n==2);
      }
      AccessibilityNodeInfo getRoot(){
          event("n");return mode.equals("gap")&&poll==106||mode.equals("lost")&&poll==107?null:new AccessibilityNodeInfo();
      }
      void recycle(){event("X");}
   }}}
 }
 static class SortRetirementPolicy {
    static class Navigation {String receipt(){throw new AssertionError();}}
    static boolean observedReplacement(Object... x){throw new AssertionError();}
    static boolean sameAuthorizedHost(Object... x){throw new AssertionError();}
    static boolean defined(int x){throw new AssertionError();}
    static boolean recovered29(Object... x){throw new AssertionError();}
    static boolean stale29(Object... x){throw new AssertionError();}
    static boolean canRefresh(Object... x){throw new AssertionError();}
 }
 static class SortRecreationBracket {
    static int calls; static boolean strong;
    static void capture(Object... ignored){calls++;strong=(Boolean)ignored[ignored.length-1];throw new AssertionError("probe unavailable");}
 }
 static class HiwearReturnProbe {
    static String readSort(Object... x){event("H");return null;}
 }
 static int currentWindow(Object... x){throw new AssertionError();}
 static Rect screen(Activity a){throw new AssertionError();}
 static void diagnostic(Object... x){event("D");}
""" + section("    public static void await(Check", "    public static final class Pages") + section(
        "    private static final class EmptySortSamples", "    private static Activity open(") + """
 static class InteractiveWindows21 {
    static void refreshObserver(Object... x){throw new AssertionError("rebind");}
    static SortRetirementPolicy.Navigation currentNavigation(Object... x){throw new AssertionError();}
""" + section("        static int observe(Instrumentation inst,Activity a,int expected,int retiredId",
              "    public static int currentWindow(Instrumentation inst,Activity a)") + r"""
 static void run(String name,String suffix,String perPoll,String last) throws Exception {
    runRequested(name,suffix,perPoll,last,false,false);
 }
 static void runRequested(String name,String suffix,String perPoll,String last,boolean requestedScale100,boolean strong) throws Exception {
    SortRecreationBracket.calls=0;SortRecreationBracket.strong=false;
    mode=name;poll=now=reads=0;pages.resumed.set(first);trace.setLength(0);
    String failure=null;
    SortWindow old=new SortWindow();old.requestedScale100=requestedScale100;
    try{awaitSortRetired(new Instrumentation(),old,null,pages);}
    catch(AssertionError e){
        failure=e.getMessage();
        require(failure.startsWith("known previous sort Activity/window did not fully retire old="),"unexpected "+failure);
    }
    require((failure==null)==name.equals("pass"),name+" verdict");
    if(failure!=null)require(suffix==null?!failure.contains("sort-empty-v1"):failure.endsWith(suffix),name+" "+failure);
    require(SortRecreationBracket.calls==(suffix==null?0:1),name+" red-only probe");
    require(SortRecreationBracket.strong==strong,name+" exact requested scale scope");
    String expected="tt"+perPoll+last;
    require(trace.toString().equals(expected),name+" trace "+trace.substring(0,Math.min(trace.length(),100)));
 }
 public static void main(String[] args)throws Exception{
    String start="mduggwIbITLAF A FI F A Tn".replace(" ","");
    String end="Xgl", root="rppviidbx", step=start+root+end+"st", all=step.repeat(108);
    String ok=" resumed=true decorRecheck=true secondEmpty=true]";
    String full="[sort-empty-v1 polls=108 hits=108 streak=";
    run("pass",null,"",start+root+end+"dtD");
    run("empty",full+"108"+ok,all,"");
    runRequested("empty",full+"108"+ok,all,"",true,true);
    runRequested("swap",full+"1"+ok,all,"",true,false);
    run("swap",full+"1"+ok,all,"");
    run("decor",full+"0"+ok.replace("decorRecheck=true","decorRecheck=false"),all,"");
    run("resumed",full+"0"+ok.replace("resumed=true","resumed=false"),all,"");
    run("changed",full+"0"+ok.replace("secondEmpty=true","secondEmpty=false"),all,"uH");
    run("gap",full.replace("hits=108","hits=107")+"1"+ok,step.repeat(106),start+end+"st"+step);
    run("lost",null,step.repeat(107),start+end+"st");
    run("visible",null,all,"");
    run("full",null,all,"uH");
    run("stale",null,all.replace("iid","i"),"");
    run("id",null,all.replace("iid","ii"),"");
 }
}
"""


class SortEmptySamples(unittest.TestCase):
    def test_original_poll_reads_and_terminal_evidence(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "Probe.java"
            path.write_text(program(SOURCE.read_text()))
            subprocess.run(["java", str(path)], check=True, timeout=35)


if __name__ == "__main__":
    unittest.main()

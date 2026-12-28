"""Compile the exact pre-UP decision, separate from physical Android acceptance."""
from pathlib import Path
import subprocess
import tempfile
import unittest


class WatchLaterHoldTest(unittest.TestCase):
    def test_retirement_and_real_menu_required_before_release(self):
        base = Path(__file__).resolve().parents[2]
        text = (base / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterMenuContract.java").read_text()
        methods = text.split("// BEGIN KITKAT SECOND CARD")[1].split("// END KITKAT SECOND CARD")[0]
        program = """
import java.lang.reflect.Field;
class Hold {
    static class Build { static class VERSION { static int SDK_INT=19; } }
    static class R { static class id { static int dialog_list=5; } }
    static class SystemClock { static long now; static long uptimeMillis(){return now;} }
    static class View {
        boolean visible=true,attached=true,focus=true;
        View list;
        Object token=this;
        View findViewById(int id){return list;}
        boolean isShown(){return visible;}
        boolean hasWindowFocus(){return focus;}
        boolean isAttachedToWindow(){return attached;}
        Object getWindowToken(){return attached?token:null;}
    }
    static class Window { View root; View getDecorView(){return root;} }
    static class android {static class app {static class Dialog {
        Window window=new Window(); boolean showing=true;
        boolean isShowing(){return showing;}
        Window getWindow(){return window;}
    }}}
    static class WatchLaterActivity { private android.app.Dialog itemMenu; private long itemMenuAid; }
    static class Runner {void runOnMainSync(Runnable r){r.run();}}
    WatchLaterActivity activity=new WatchLaterActivity();
    Runner inst=new Runner();
    boolean legacy=true,round=true,stateMode=false;
    int scale=180; long A=20;
    View current;
    View active(){return current;}
    static void check(boolean b){if(!b)throw new AssertionError();}
""" + methods + """
    void exercise() throws Exception {
        check(kitKatSecond(A)&&!kitKatSecond(A+1));
        scale=150;check(!kitKatSecond(A));scale=180;
        round=false;check(!kitKatSecond(A));round=true;
        stateMode=true;check(!kitKatSecond(A));stateMode=false;
        legacy=false;check(!kitKatSecond(A));legacy=true;
        Build.VERSION.SDK_INT=21;check(!kitKatSecond(A));Build.VERSION.SDK_INT=19;
        View old=new View(),host=new View(),next=new View();
        check(!menuState(old,true));old.attached=false;
        activity.itemMenuAid=A+2;check(!menuState(old,true));
        activity.itemMenuAid=0;check(menuState(old,true));
        current=host;
        check(mayReleaseCard(host,false,1500)&&!mayReleaseCard(host,true,1500));
        current=null;check(!mayReleaseCard(host,true,1500));
        current=next;next.list=new View();
        next.list.token=next.token;
        activity.itemMenu=new android.app.Dialog();
        check(!menuState(old,true));
        activity.itemMenu.window.root=next;check(!mayReleaseCard(host,true,1500));
        activity.itemMenuAid=A;activity.itemMenu.window.root=old;check(!mayReleaseCard(host,true,1500));
        activity.itemMenu.window.root=next;next.focus=false;check(!mayReleaseCard(host,true,1500));
        next.focus=true;next.visible=false;check(!mayReleaseCard(host,true,1500));
        next.visible=true;next.list.visible=false;check(!mayReleaseCard(host,true,1500));
        next.list.visible=true;next.list.attached=false;check(!mayReleaseCard(host,true,1500));
        next.list.attached=true;next.list.token=new Object();check(!mayReleaseCard(host,true,1500));
        next.list.token=next.token;SystemClock.now=1499;check(mayReleaseCard(host,true,1500));
        SystemClock.now=1500;check(!mayReleaseCard(host,true,1500));
    }
    public static void main(String[] args)throws Exception{new Hold().exercise();}
}"""
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "Hold.java"
            file.write_text(program)
            subprocess.run(["java", str(file)], check=True, timeout=30)

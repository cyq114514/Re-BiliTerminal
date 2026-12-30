"""Source-locked red-only KitKat pre-DOWN diagnostics, not a device verdict."""
from pathlib import Path
import subprocess
import tempfile
import unittest

from evidence import terminal_diagnostic

SOURCE = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterMenuContract.java"


class PredownTest(unittest.TestCase):
    def test_exact_original_short_circuit_order_and_results(self):
        raw = SOURCE.read_text()
        body = raw.split("                String stage;\n",1)[1].split(
            "                if(diagnostic!=null)diagnostic[0]=stage;",1)[0]
        ending = raw.split("        boolean sameOwner=active()==host;\n",1)[1].split(
            "\n    }",1)[0]
        program = HARNESS.replace("NEW_BODY", "String stage;\n"+body+
                                  "if(diagnostic!=null)diagnostic[0]=stage;")
        program = program.replace("NEW_END", "boolean sameOwner=active()==host;\n"+ending)
        with tempfile.TemporaryDirectory() as temp:
            p = Path(temp)/"Driver.java"
            p.write_text(program)
            subprocess.run(["java",str(p)],check=True,timeout=25)
        self.assertIn("boolean preDownOwned=preDownOwner&&rowOwnsPoint(", raw)
        self.assertLess(raw.index("require(preDownOwned,"),raw.index("long down = SystemClock.uptimeMillis();",raw.index("require(preDownOwned,")))

    def test_legacy_parser_binds_scope_primary_frames_and_fixed_categories(self):
        source = SOURCE.read_text().splitlines()
        def at(statement):
            hits = [i+1 for i,line in enumerate(source) if line.strip()==statement]
            self.assertEqual(len(hits),1)
            return hits[0]
        statements = [
            ("require",'private static void require(boolean ok,String message) { if (!ok) throw new AssertionError(message); }'),
            ("physicalLongPress",'require(preDownOwned,preDownMessage);'),
            ("openRow","physicalLongPress(aid);")]
        prefix = "INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: long press exact adapter/holder/target changed before DOWN stage="
        frames = [f" at com.RobinNotBad.BiliClient.ui.WatchLaterMenuContract.{method}(WatchLaterMenuContract.java:{at(statement)})"
                  for method,statement in statements]
        result = [prefix+"row-identity",*frames,"INSTRUMENTATION_CODE: 0"]
        def parse(rows, suite="watch-later-removal-square",scale="150",api="19"):
            return terminal_diagnostic(rows,suite,scale,api)
        for category in ("outer-owner","inner-owner","holder","list-motion","row-identity","row-geometry","point"):
            self.assertIn(" WL_PREDOWN stage="+category,parse([prefix+category,*result[1:]]))
        for bad in ([prefix+"row-identity SECRET",*result[1:]], [prefix+"ok",*result[1:]],
                    [result[0],frames[1],frames[0],frames[2],result[-1]], [result[0],frames[0],frames[1].replace("WatchLaterMenuContract.java:","WatchLaterMenuContract.java:9"),frames[2],result[-1]],
                    [*result[:-1],result[0],result[-1]], result[:-1], [*result[:-1],"INSTRUMENTATION_CODE: -1"]):
            self.assertNotIn("WL_PREDOWN",parse(bad))
            self.assertNotIn("SECRET",parse(bad))
        self.assertNotIn("WL_PREDOWN",parse(result,api="21"))
        self.assertNotIn("WL_PREDOWN",parse(result,scale="180"))
        self.assertNotIn("WL_PREDOWN",parse(result,suite="watch-later-removal-round"))

HARNESS=r"""
import java.util.*;
class Driver {
    static int fail,seen;static List<String> calls;
    static Object host=new Object();
    static RecyclerView list=new RecyclerView();static View row=new View();
    static int position=1,x=1,y=1,slop=1;static long aid=1;
    static boolean test(String name){calls.add(name);return ++seen!=fail;}
    static class View {
        boolean isAttachedToWindow(){return test("attached");}
        Object getParent(){return test("parent")?list:null;}
        boolean isLongClickable(){return test("clickable");}
    }
    static class RecyclerView {
        static int SCROLL_STATE_IDLE=0;
        Object getRootView(){return test("root")?host:null;}
        int getScrollState(){return test("idle")?0:1;}
        boolean isComputingLayout(){return !test("layout");}
        boolean hasPendingAdapterUpdates(){return !test("pending");}
        int getChildAdapterPosition(View v){return test("holder-position")?position:3;}
    }
    static class Rect {String name;Rect(String name){this.name=name;}boolean contains(int x,int y){return test(name);}}
    static int rowPositionOnMain(long aid){return test("row-position")?position:4;}
    static Object title(long aid){return new Object();}
    static Object findText(View row,Object title){return test("title")?row:null;}
    static Rect visible(View row){return new Rect("visible");}
    static Rect paddedViewport(RecyclerView list){return new Rect("viewport");}
    static boolean inputPoint(Object host,int x,int y,int slop){return test("input");}
    static boolean pointCoveredBySnackbar(Object host,int x,int y){return !test("snackbar");}
    static Object topmostAt(Object host,int x,int y){return new Object();}
    static boolean belongsTo(View row,Object top){return test("topmost");}
    static Object active(){return test("active")?host:null;}
    static boolean original(){
        boolean own=row!=null&&row.isAttachedToWindow()&&row.getParent()==list
                        &&list.getRootView()==host&&list.getScrollState()==RecyclerView.SCROLL_STATE_IDLE
                        &&!list.isComputingLayout()&&!list.hasPendingAdapterUpdates()
                        &&rowPositionOnMain(aid)==position
                        &&list.getChildAdapterPosition(row)==position&&findText(row,title(aid))!=null
                        &&row.isLongClickable()&&visible(row).contains(x,y)&&paddedViewport(list).contains(x,y)
                        &&inputPoint(host,x,y,slop)&&!pointCoveredBySnackbar(host,x,y)
                        &&belongsTo(row,topmostAt(host,x,y));
        return active()==host&&own;
    }
    static boolean candidate(String[] diagnostic){
        boolean[] owned={false};
        NEW_BODY
        NEW_END
    }
    public static void main(String[] args){
        for(int missing=0;missing<=1;missing++){
            row=missing==1?null:new View();
            for(fail=0;fail<=17;fail++){
                calls=new ArrayList<>();seen=0;
                boolean a=original();List<String> originalCalls=calls;
                calls=new ArrayList<>();seen=0;String[] reason={"unavailable"};
                boolean b=candidate(reason);
                if(a!=b||!calls.equals(originalCalls)||(b!="ok".equals(reason[0]))||"unavailable".equals(reason[0]))
                    throw new AssertionError("fail "+fail+" missing "+missing+" "+reason[0]);
            }
        }
    }
}
"""

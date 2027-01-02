"""No emulator, real ADB or network required."""
from pathlib import Path
import subprocess
import tempfile
import unittest
import struct
import zlib
import sort_repro as repro

HERE = Path(__file__).resolve().parent
JAVA = HERE.parents[1] / 'app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/SortRecreationBracket.java'


class SortRepro(unittest.TestCase):
    def test_seed_and_guard(self):
        self.assertIn('name="player_ui_round" value="true"', repro.prefs('v1'))
        with self.assertRaises(ValueError):
            repro.prefs('$bad')
        p = subprocess.run(['bash', str(HERE/'run-sort-repro.sh'), 'no', 'no'],
                           env={'PATH': '/usr/bin:/bin'}, timeout=10)
        self.assertNotEqual(p.returncode, 0)

    def test_terminal(self):
        status = ''.join(f'INSTRUMENTATION_STATUS: {k}={v}\n' for k, v in
                         [('class', repro.CLASS), ('test', repro.METHOD), ('numtests', '1')])
        diag = ''.join(f'PLAYER_MORE_DENSITY_PROBE diagSeq={n} {stage} x\nINSTRUMENTATION_STATUS_CODE: 2\n'
                       for n, stage in [(1, 'before'), (2, 'ordinary-after-restore')])
        raw = (status+'INSTRUMENTATION_STATUS_CODE: 1\n'+diag*2+status+
               'INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n')
        xml = (f'<testsuite tests="1"><testcase classname="{repro.CLASS}" name="{repro.METHOD}" '
               'time="1"></testcase></testsuite>')
        with tempfile.TemporaryDirectory() as d:
            out = Path(d)
            (out/'shots').mkdir()
            def chunk(kind, payload):
                return struct.pack('>I', len(payload))+kind+payload+struct.pack('>I', zlib.crc32(kind+payload))
            png = (b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR', struct.pack('>IIBBBBB', 384, 384, 8, 2, 0, 0, 0))
                   +chunk(b'IDAT', zlib.compress(bytes(384*(384*3+1))))+chunk(b'IEND', b''))
            for target in ('audio', 'music'):
                for scale in ('100', '180'):
                    for stage in ('entry', 'before', 'after', 'recreated'):
                        shot = out/f'shots/player-more-{target}-{scale}-{stage}.png'
                        shot.write_bytes(png)
            def check(log=raw, case=xml, code='0'):
                (out/'instrumentation.txt').write_text(log)
                (out/'case.xml').write_text(case)
                (out/'exit.txt').write_text(code)
                repro.verify(out)
            check()
            for bad in (raw.replace(diag, '', 1), raw.replace('CODE: 0','CODE: -2'),
                        raw.replace('CODE: 2','CODE: 0',1), raw+raw, raw[:-6],
                        raw.replace(repro.METHOD, 'other'), raw.replace('diagSeq=2','diagSeq=3')):
                with self.assertRaises(ValueError):
                    check(bad)
            for tag in ('skipped','failure','error'):
                with self.assertRaises(ValueError):
                    check(case=xml.replace('</testcase>', f'<{tag}/></testcase>'))
            with self.assertRaises(ValueError):
                check(code='124')
            shot.write_bytes(png[:32]+png[33:])
            with self.assertRaises(ValueError):
                check()
            shot.unlink()
            with self.assertRaises(FileNotFoundError):
                check()

    def test_square_receipt_requires_exact_failed_case_and_owner_bounds(self):
        import xml.etree.ElementTree as ET
        with tempfile.TemporaryDirectory() as d:
            out=Path(d)
            xml=ET.Element("testsuite")
            case=ET.SubElement(xml,"testcase",classname=repro.CLASS,name=repro.METHOD)
            fail=ET.SubElement(case,"failure")
            text=("java.lang.AssertionError: known previous sort Activity/window did not fully retire "
                  "old=179 destroyed=true detached=true sameActualDecor=false oldActivity=57771291 nextActivity=102281132 "
                  "correctOwner=true nextId=180 expected=AudioPlayerMoreSortActivity "
                  "[sort-empty-v1 polls=105 hits=104 streak=104 resumed=true decorRecheck=true secondEmpty=true]")
            fail.text=text
            path=out/"case.xml"
            ET.ElementTree(xml).write(path)
            head=("SORT_POST_SQUARE_V1 afterFailure=true scale=100 target=AudioPlayerMoreSortActivity "
                  "oldActivity=57771291 nextActivity=102281132 nextId=180 deadlineMs=7000 "
                  "probeStartMs=7004 requestMs=7020 returnedMs=7025 bracketEndMs=7030 delayFromDeadlineMs=20\n")
            def line(prefix,local,registry):
                return (f"{prefix} localMs={local} resumed=true focused=true oldDestroyed=true oldDetached=true "
                        "shown=true size=360x360 laidOut=true global=[0,0][360,360] node=[0,0][360,360] "
                        "layoutPending=false localVisible=trueregistryMs="+str(registry)+" "
                        "singleOwner=true active=true focusedWindow=true fresh=true window=[0,0][0,0] "
                        "root=[0,0][0,0] rootVisible=false\n")
            receipt=head+line("before",7010,7008)+line("after",7026,7029)
            def png(size):
                def chunk(k,p):
                    return struct.pack(">I",len(p))+k+p+struct.pack(">I",zlib.crc32(k+p))
                return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",size,size,8,2,0,0,0))
                        +chunk(b"IDAT",zlib.compress(bytes(size*(size*3+1))))+chunk(b"IEND",b""))
            (out/"post.png").write_bytes(png(360))
            (out/"post.txt").write_text(receipt)
            repro.check_square_post(path,out)
            for bad in (receipt.replace("nextId=180","nextId=179"),
                        receipt.replace("scale=100","scale=180"),
                        receipt.replace("registryMs=7008","registryMs=7021"),
                        receipt.replace("fresh=true","fresh=false"),
                        receipt.replace("singleOwner=true","singleOwner=false"),
                        receipt.replace("bracketEndMs=7030","bracketEndMs=8504"),
                        receipt+"extra\n"):
                (out/"post.txt").write_text(bad)
                with self.assertRaises(ValueError): repro.check_square_post(path,out)
            (out/"post.txt").write_text(receipt)
            for bad in (text.replace("AudioPlayerMoreSortActivity","MusicPlayerMoreSortActivity"),
                        text.replace("correctOwner=true","correctOwner=false"),
                        text.replace("streak=104","streak=0"),
                        text.replace("secondEmpty=true","secondEmpty=false")):
                fail.text=bad
                ET.ElementTree(xml).write(path)
                with self.assertRaises(ValueError): repro.check_square_post(path,out)
            fail.text=text
            ET.ElementTree(xml).write(path)
            (out/"post.png").write_bytes(png(384))
            with self.assertRaises(ValueError): repro.check_square_post(path,out)
            (out/"post.png").write_bytes(png(360))
            case.remove(fail)
            ET.ElementTree(xml).write(path)
            with self.assertRaises(ValueError): repro.check_square_post(path,out)

    def test_square_probe_is_bound_to_requested_scale_not_just_actual_metrics(self):
        source=JAVA.with_name("PlayerMoreSortTouch.java").read_text()
        self.assertIn("beforeWindow.requestedScale100=scale==1.0f;",source)
        self.assertIn("old.requestedScale100&&samples.streak>=2&&samples.resumed&&samples.decor&&samples.secondEmpty",source)
        self.assertIn("awaitSortRetired(inst,beforeWindow,null,pages);",source)

    def test_real_bracket(self):
        code = JAVA.read_text().split('final class SortRecreationBracket', 1)[1]
        with tempfile.TemporaryDirectory() as d:
            path = Path(d)/'Probe.java'
            path.write_text(STUBS+'static final class SortRecreationBracket'+code+'\n}')
            subprocess.run(['java', str(path)], cwd=d, check=True, timeout=30)


STUBS = r"""
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
class Probe {
 static String mode;
 static boolean square;
 static int shots, now;
 static class android {static class util {static class Log {static void w(String t,String m){}} static class DisplayMetrics {int widthPixels=360,heightPixels=360,densityDpi=320;}}}
 static class Build {static String HARDWARE="ranchu";static class VERSION {static int SDK_INT=30;}}
 static class BuildConfig {static boolean DEBUG=true;}
 static class InstrumentationRegistry {
    static InstrumentationRegistry getArguments(){return new InstrumentationRegistry();}
    String getString(String k){return mode.equals("disabled")?null:square?"square-v1":"round-v1";}
 }
 static class SystemClock {static long uptimeMillis(){return now;}}
 static class Handler {
    Handler(Object l){}
    boolean post(Runnable r){r.run();return true;}
    void removeCallbacks(Runnable r){}
 }
 static class Looper {static Object getMainLooper(){return null;}}
 static class IBinder {}
 static class Rect {boolean isEmpty(){return false;}String toShortString(){return "rect";}}
 static class AccessibilityNodeInfo {
    int getWindowId(){return 154;}
    String getPackageName(){return SortRecreationBracket.PKG;}
    void recycle(){}
    void getBoundsInScreen(Rect r){}
    boolean refresh(){return !mode.equals("stale");}
    boolean isVisibleToUser(){return shots>0;}
 }
 static class AccessibilityWindowInfo {
    static int TYPE_APPLICATION=1;
    int getType(){return 1;}
    int getId(){return 154;}
    int getDisplayId(){return 0;}
    boolean isActive(){return true;}
    boolean isFocused(){return shots==0||!mode.equals("focus");}
    void getBoundsInScreen(Rect r){}
    AccessibilityNodeInfo getRoot(){return new AccessibilityNodeInfo();}
    void recycle(){}
 }
 static class Bitmap {
    static class CompressFormat {static int PNG=0;}
    int getWidth(){return square&&!mode.equals("size")?360:384;}int getHeight(){return getWidth();}
    boolean compress(int fmt,int q,ByteArrayOutputStream out){out.write(1);return true;}
    void recycle(){}
 }
 static class UiAutomation {
    List<AccessibilityWindowInfo> getWindows(){
        AccessibilityWindowInfo w=new AccessibilityWindowInfo();
        return mode.equals("overlay")?List.of(w,w):List.of(w);
    }
    Bitmap takeScreenshot(){
        shots++;if(mode.equals("late"))now+=1501;
        return new Bitmap();
    }
 }
 static class Instrumentation {
    Instrumentation getTargetContext(){return this;}
    File getFilesDir(){return new File(".");}
    UiAutomation getUiAutomation(){return new UiAutomation();}
 }
 static class Lifecycle {enum State {RESUMED,DESTROYED} boolean dead;
    Lifecycle(boolean dead){this.dead=dead;}
    State getCurrentState(){return dead?State.DESTROYED:State.RESUMED;}}
 interface LifecycleOwner {Lifecycle getLifecycle();}
 static class View {
    IBinder token=new IBinder();
    boolean isAttachedToWindow(){return token!=null;}
    boolean hasWindowFocus(){return true;} boolean isShown(){return true;}
    IBinder getWindowToken(){return token!=null&&shots>0&&mode.equals("swap")?new IBinder():token;}
    AccessibilityNodeInfo createAccessibilityNodeInfo(){return new AccessibilityNodeInfo();}
    boolean getGlobalVisibleRect(Rect r){return true;}
    int getWidth(){return square&&!mode.equals("size")?360:384;}int getHeight(){return getWidth();}
    boolean isLayoutRequested(){return false;}boolean isLaidOut(){return true;}
 }
 static class Activity implements LifecycleOwner {
    View v=new View();
    boolean isDestroyed(){return v.token==null;}
    boolean isFinishing(){return false;}
    boolean hasWindowFocus(){return true;}
    public Lifecycle getLifecycle(){return new Lifecycle(isDestroyed());}
    Activity getWindow(){return this;} View peekDecorView(){return v;}
    Activity getResources(){return this;} Activity getConfiguration(){return this;}
    boolean isScreenRound(){return !square||mode.equals("shape");} Activity getPackageManager(){return this;}
    int densityDpi=mode.equals("scale")?576:320;
    Activity getWindowManager(){return this;} Activity getDefaultDisplay(){return this;}
    void getRealMetrics(android.util.DisplayMetrics d){if(mode.equals("physical"))d.widthPixels=384;}
    Activity getDisplayMetrics(){return this;}
    boolean hasSystemFeature(String s){return true;}
    String getPackageName(){return SortRecreationBracket.PKG;}
 }
 static void run(String which,int calls,boolean publish)throws Exception{
    mode=which;shots=0;now=7004;
    Activity old=new Activity(),host=new Activity();old.v.token=null;
    SortRecreationBracket.capture(new Instrumentation(),host,old,old.v,154,
        new AtomicReference<>(mode.equals("owner")?old:host),7000,true);
    Path png=Path.of("sort-post.png"),txt=Path.of("sort-post.txt");
    if(shots!=calls||Files.exists(png)!=publish||Files.exists(txt)!=publish)throw new AssertionError(mode);
    if(publish){
        String data=Files.readString(txt);
        if(!data.contains("delayFromDeadlineMs=4")||!data.contains("nextId=154")
           ||!data.contains("rootVisible=false")||!data.contains("rootVisible=true"))throw new AssertionError(data);
    }
 }
 static class AudioPlayerMoreSortActivity extends Activity {}
 static void runSquare(String which,int calls,boolean publish)throws Exception{
    mode=which;square=true;shots=0;now=mode.equals("early")?6999:7004;
    Activity old=mode.equals("music")?new Activity():new AudioPlayerMoreSortActivity();
    Activity host=mode.equals("music")?new Activity():new AudioPlayerMoreSortActivity();
    old.v.token=null;
    BuildConfig.DEBUG=!mode.equals("nodebug");
    SortRecreationBracket.capture(new Instrumentation(),host,old,old.v,154,
        new AtomicReference<>(mode.equals("owner")?old:host),7000,!mode.equals("weak")&&!mode.equals("requested180"));
    BuildConfig.DEBUG=true;
    Path png=Path.of("sort-square-post.png"),txt=Path.of("sort-square-post.txt");
    if(shots!=calls||Files.exists(png)!=publish||Files.exists(txt)!=publish)throw new AssertionError(mode);
    if(publish){
        if(!Files.readString(txt).startsWith("SORT_POST_SQUARE_V1 afterFailure=true scale=100 target=AudioPlayerMoreSortActivity"))
            throw new AssertionError(mode);
        Files.delete(png);Files.delete(txt);
    }
 }
 public static void main(String[] args)throws Exception{
    for(String m:List.of("disabled","overlay","owner","stale"))run(m,0,false);
    for(String m:List.of("focus","swap","late"))run(m,1,false);
    run("valid",1,true);
    for(String m:List.of("disabled","overlay","owner","stale","shape","scale","physical","weak","requested180","music","early","nodebug"))runSquare(m,0,false);
    for(String m:List.of("focus","swap","late","size"))runSquare(m,1,false);
    runSquare("valid",1,true);
 }
"""

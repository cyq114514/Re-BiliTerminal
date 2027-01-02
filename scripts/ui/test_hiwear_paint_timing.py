"""Run the real loaded marker scan, capture worker, score and acceptance loop on a host JDK."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"


def section(src, start, end):
    i = src.index(start)
    return src[i:src.index(end, i)]


def program(manual, offline, timing):
    geometry = next((ROOT/'app/src/main').rglob('RoundGeometry.java')).read_text()
    screen = next((ROOT/'app/src/main').rglob('ScreenProfile.java')).read_text()
    profile = (section(screen, '    public static final int MODE_AUTO', '    private ScreenProfile()')
               + section(screen, '    public static String modeToString', '    public static Profile current')
               + screen[screen.index('    public static Profile of('):])
    return (FAKE + CURRENT + profile + 'static '+geometry[geometry.index('public final class RoundGeometry'):]
            + 'static '+timing[timing.index('final class HiwearPaintTiming'):]
            + 'static class OfflineFeedDeviceEvidence {\n' + HELPERS
            + section(offline, '    static Bitmap capture(', '    static final class Route')
            + section(offline, '    static boolean inside(Activity', '    static EntryTarget target(') + '}\n'
            + section(manual, '    private int decorWindow(', '    @androidx.annotation.RequiresApi(21)\n    private static final class Api21')
            + section(manual, '    private static OfflineFeedDeviceEvidence.EntryTarget markerGlyph(', '    private int targetCenter(')
            + section(manual, '    private static final class Painted', '    // A visible Layout alone')
            + section(manual, '    private void onMain(Runnable', '    private static void require(')
            + CASES)


class PaintTest(unittest.TestCase):
    def test_real_methods(self):
        manual = (UI/'HiwearManualAnnouncementContract.java').read_text()
        offline = (UI/'OfflineFeedDeviceEvidence.java').read_text()
        timing = (UI/'HiwearPaintTiming.java').read_text()
        for guard in ("long until=SystemClock.uptimeMillis()+12000;", "while(SystemClock.uptimeMillis()<until)",
                      "boolean good=same&&score[0]>=.45&&score[1]>=20;", "SystemClock.sleep(90);",
                      "if(good&&priorWindow==id&&target.same(previous)&&priorScore!=null&&previousFrame!=null)"):
            self.assertIn(guard, manual)
        with tempfile.TemporaryDirectory() as tmp:
            java = Path(tmp)/'Probe.java'
            java.write_text(program(manual, offline, timing))
            subprocess.run(['java', str(java)], check=True, timeout=35)


CURRENT = '''    static Profile current(Activity a){
        // A transient profile change on ONE strong pixel. First and last snapshots agree.
        reads++;
        boolean transientSize=mode.equals("drift")&&reads==9;
        return of(width,transientSize?height/3:height,scale,api>=23&&round,
                round?MODE_ROUND:MODE_SQUARE,true);
    }
'''

FAKE = r"""
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.io.IOException;
class Probe {
 static String mode, HEAD="fixture";
 String markerPaintDiagnostic,caseTag;
 static int width,height,x0,y0,reads,owners,posts,takes,returns,draws,sleeps,now,api;
 static boolean round;
 static float scale;
 static List<String> log=new ArrayList<>();
 static void need(boolean ok){if(!ok)throw new AssertionError(mode+" "+reads+" "+posts+" "+log);}
 static class Debug { static long threadCpuTimeNanos(){return -1;} }
 static class Log {static void i(String tag,String line){log.add(line);}}
 static class SystemClock {
    static long uptimeMillis(){return now;}
    static void sleep(int ms){need(ms==90);sleeps++;now+=ms;}
 }
 static class Build {static class VERSION {static int SDK_INT;}}
 static class Rect {
    int left,top,right,bottom;
    Rect(){}
    Rect(Rect r){this(r.left,r.top,r.right,r.bottom);}
    Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
    boolean isEmpty(){return left>=right||top>=bottom;}
    int width(){return right-left;}int height(){return bottom-top;}
    int centerX(){return (left+right)/2;}int centerY(){return (top+bottom)/2;}
    boolean contains(int x,int y){return x>=left&&x<right&&y>=top&&y<bottom;}
    boolean contains(Rect r){return contains(r.left,r.top)&&contains(r.right-1,r.bottom-1);}
    boolean intersect(Rect r){return intersect(r.left,r.top,r.right,r.bottom);}
    boolean intersect(int l,int t,int r,int b){
        left=Math.max(left,l);top=Math.max(top,t);right=Math.min(right,r);bottom=Math.min(bottom,b);return !isEmpty();
    }
    void union(int l,int t,int r,int b){
        if(isEmpty()){left=l;top=t;right=r;bottom=b;return;}
        left=Math.min(left,l);top=Math.min(top,t);right=Math.max(right,r);bottom=Math.max(bottom,b);
    }
    void offset(int x,int y){left+=x;right+=x;top+=y;bottom+=y;}
    void inset(int x,int y){left+=x;right-=x;top+=y;bottom-=y;}
    public boolean equals(Object o){Rect r=(Rect)o;return left==r.left&&right==r.right&&top==r.top&&bottom==r.bottom;}
    String toShortString(){return "rect";}
 }
 static class android {
    static class text {static class Layout {
        int getLineForOffset(int i){return 0;} int getLineEnd(int i){return HEAD.length();}
        int getEllipsisCount(int i){return mode.equals("ellipsis")?1:0;}
        int getLineLeft(int i){return 0;}int getLineRight(int i){return mode.equals("overhang")?22:20;}
        int getWidth(){return 20;}int getLineTop(int i){return 0;}int getLineBottom(int i){return 12;}
        void draw(graphics.Canvas c){draws++;}
    }}
    static class util {static class DisplayMetrics {int widthPixels,heightPixels;}}
    static class graphics {
        static class Canvas {Canvas(Bitmap b){} void translate(int x,int y){}}
        static class BitmapFactory {
            static Bitmap decodeStream(Object stream){need(api>=23);return screenshot();}
        }
    }
    static class view {static class accessibility {static class AccessibilityNodeInfo {
        int getWindowId(){owners++;return (mode.equals("owner")&&owners==2||mode.equals("switch")&&owners>2)?505:504;}
        void recycle(){}
    }}}
 }
 static class View {
    View getParent(){return null;}View getMatrix(){return this;}
    boolean isIdentity(){return !mode.equals("rotation");}float getAlpha(){return 1;}
    boolean isAttachedToWindow(){return true;}boolean isShown(){return true;}
    android.view.accessibility.AccessibilityNodeInfo createAccessibilityNodeInfo(){
        return new android.view.accessibility.AccessibilityNodeInfo();
    }
 }
 static class Activity {
    Activity getWindow(){return this;}View getDecorView(){return new View();}
    boolean hasWindowFocus(){return true;}boolean isDestroyed(){return false;}boolean isFinishing(){return false;}
    Activity getWindowManager(){return this;}Activity getDefaultDisplay(){return this;}
    void getRealMetrics(android.util.DisplayMetrics m){m.widthPixels=width;m.heightPixels=height;}
 }
 static class TextView extends View {
    android.text.Layout getLayout(){return new android.text.Layout();}
    String getText(){return HEAD;}int getWidth(){return 20;}
    int getTotalPaddingTop(){return 0;}int getCompoundPaddingLeft(){return 0;}
    int getScrollX(){return 0;}int getScrollY(){return 0;}
    void getLocationOnScreen(int[] p){p[0]=x0+3;p[1]=y0;}
 }
 static class Bitmap {
    static class Config {static int ARGB_8888=1;}
    static Bitmap createBitmap(int w,int h,int cfg){need(w==26&&h==12);return new Bitmap();}
    boolean screen,recycled;
    int getWidth(){return width;}int getHeight(){return height;}
    void getPixels(int[] data,int offset,int stride,int l,int t,int w,int h){
        need(!recycled);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int px=l+x-(screen?x0:0),py=t+y-(screen?y0:0);
            boolean ink=px>=8&&px<16&&py>=4&&py<8;
            int alpha=ink?255:0;
            if(px==0&&py==4&&(mode.startsWith("edge")||mode.startsWith("circle")))alpha=mode.endsWith("96")?96:95;
            if(mode.equals("mask")&&draws==2&&px==8&&py==4)alpha=128;
            data[y*stride+x]=screen?(ink&&!mode.equals("blocked")?0xffffff:0):alpha<<24;
        }
    }
    void recycle(){need(!recycled);recycled=true;if(screen)returns++;}
 }
 static Bitmap screenshot(){
    takes++;
    if(mode.equals("single")||mode.equals("owner")||mode.equals("mask")||mode.equals("blocked"))now=11910;
    if(mode.equals("switch")&&takes==2)now=11910;
    if(mode.equals("absent")&&takes==2){now=11910;return null;}
    Bitmap b=new Bitmap();b.screen=true;return b;
 }
 static class ParcelFileDescriptor {
    void close() throws IOException{}
    static class AutoCloseInputStream implements AutoCloseable {
        AutoCloseInputStream(ParcelFileDescriptor fd){}public void close(){}
    }
 }
 static class Instrumentation {
    void runOnMainSync(Runnable r){posts++;r.run();}
    Instrumentation getUiAutomation(){return this;}
    Bitmap takeScreenshot(){need(api<23);return screenshot();}
    ParcelFileDescriptor executeShellCommand(String command){need(api>=23&&command.equals("screencap -p"));return new ParcelFileDescriptor();}
 }
 Instrumentation runner=new Instrumentation();
 static class ScreenProfile {
"""
HELPERS = r"""
    static void main(Runnable r){posts++;r.run();}
    static void assertTrue(String why,boolean b){need(b);}
    static EntryTarget completeTextGlyph(Activity a,TextView v){throw new AssertionError();}
    static boolean screenBounds(TextView v,Rect r){
        r.union(mode.startsWith("edge")?x0+1:0,0,width,height);return true;
    }
"""
CASES = r"""
 void run(String which,boolean timed){
    mode=which;caseTag=timed?"round-180":"square-100";
    x0=width/2-13;y0=height/2-6;
    reads=posts=owners=takes=returns=draws=sleeps=now=0;log.clear();
    Activity a=new Activity();TextView text=new TextView();
    if(mode.startsWith("circle"))x0=1;
    if(mode.equals("drift")||mode.startsWith("circle")||mode.startsWith("edge")||mode.equals("rotation")||mode.equals("ellipsis")||mode.equals("overhang")){
        OfflineFeedDeviceEvidence.EntryTarget g=glyph(a,text,HEAD);
        need((g!=null)==mode.endsWith("95"));
        need(reads==(mode.equals("drift")?9:mode.endsWith("95")?33:mode.equals("circle96")?1:0));
        need(log.isEmpty());return;
    }
    boolean ok=mode.equals("pass");
    String failure=null;
    try(Painted p=painted(a,text,HEAD)){
        need(ok&&p.firstFrame!=p.frame&&p.window==504&&p.first[0]>=.45&&p.second[1]>=20);
        need(p.target.ink.equals(new Rect(x0+8,y0+4,x0+16,y0+8))&&p.target.mask.length==96);
    }catch(AssertionError e){failure=e.getMessage();}
    boolean missing=mode.equals("absent");
    int n=ok||missing||mode.equals("switch")?2:1;
    need(takes==n&&returns==(missing?1:n)&&sleeps==(ok?1:n));
    need(posts==5*n-(missing?2:0)&&owners==2*n-(missing?1:0));
    need(draws==2*n-(missing?1:0)&&reads==33*draws);
    if(ok)need(failure==null);
    else {
        String counts=mode.equals("switch")?"2,2,2,2,2,2":missing?"2,2,2,1,1,1":mode.equals("single")?"1,1,1,1,1,1":
            mode.equals("blocked")?"1,1,1,1,1,0":"1,1,1,1,0,0";
        need(("no two real stable complete glyph frames loaded "+counts).equals(failure));
        need(now==12000);
    }
    need(log.size()==(timed?n:0));
    if(timed)need(log.get(0).contains("accepted="+ok)&&log.get(0).contains("area=312 strong=32")
        &&!log.get(0).contains("worker=-")&&!log.get(0).contains("ownerAfter=-"));
 }
 public static void main(String[] args){
    Probe p=new Probe();
    for(int sdk:new int[]{19,21,28,29,30})for(int w:new int[]{720,1080})
    for(boolean circle:new boolean[]{false,true})for(boolean square:new boolean[]{true,false})for(float s:new float[]{1f,1.5f,1.8f}){
        api=Build.VERSION.SDK_INT=sdk;width=w;height=square?w:w==720?1280:1920;round=circle;scale=s;
        p.run("pass",true);p.run("pass",false);
    }
    for(String m:new String[]{"single","absent","switch","mask","owner","blocked","drift","edge96","edge95","circle96","circle95","rotation","ellipsis","overhang"})
        p.run(m,true);
 }
}
"""

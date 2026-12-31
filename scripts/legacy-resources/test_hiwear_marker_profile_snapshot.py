"""Execute the actual marker geometry with a counted, immutable host profile model.

This is not an Android frame or timing proof; the device contract still has to
capture the same two actual compositor frames inside its original budget.
"""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"
GEOMETRY = ROOT / "app/src/main/java/com/RobinNotBad/BiliClient/util/RoundGeometry.java"


class HiwearMarkerProfileSnapshot(unittest.TestCase):
    def test_actual_marker_profile_reads_and_complete_geometry(self):
        manual = (UI / "HiwearManualAnnouncementContract.java").read_text()
        glyph = manual[manual.index("    private static OfflineFeedDeviceEvidence.EntryTarget markerGlyph("):
                       manual.index("    private OfflineFeedDeviceEvidence.EntryTarget glyph(")]
        offline = (UI / "OfflineFeedDeviceEvidence.java").read_text()
        inside = offline[offline.index("    static boolean inside(Activity"):
                         offline.index("    static final class EntryTarget")]
        geometry = GEOMETRY.read_text()
        begin = geometry.index("    public static boolean isInsideCircle(")
        circle = geometry[begin:geometry.index("\n    }", begin) + len("\n    }")]
        source = r'''
class MarkerProfile {
    static void need(boolean value, String detail) {
        if(!value) throw new AssertionError(detail);
    }
    static class Rect {
        int left,top,right,bottom;
        Rect() {}
        Rect(Rect r){this(r.left,r.top,r.right,r.bottom);}
        Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
        boolean isEmpty(){return left>=right||top>=bottom;}
        boolean contains(int x,int y){return !isEmpty()&&x>=left&&x<right&&y>=top&&y<bottom;}
        void union(int l,int t,int r,int b){
            if(isEmpty()){left=l;top=t;right=r;bottom=b;return;}
            left=Math.min(left,l);top=Math.min(top,t);right=Math.max(right,r);bottom=Math.max(bottom,b);
        }
        void inset(int x,int y){left+=x;right-=x;top+=y;bottom-=y;}
        boolean intersect(int l,int t,int r,int b){
            if(left>=r||l>=right||top>=b||t>=bottom)return false;
            left=Math.max(left,l);top=Math.max(top,t);right=Math.min(right,r);bottom=Math.min(bottom,b);return true;
        }
        boolean intersect(Rect r){return intersect(r.left,r.top,r.right,r.bottom);}
        int width(){return right-left;} int height(){return bottom-top;}
        int centerX(){return (left+right)>>1;} int centerY(){return (top+bottom)>>1;}
        boolean eq(int l,int t,int r,int b){return left==l&&top==t&&right==r&&bottom==b;}
    }
    static class Matrix { boolean isIdentity(){return true;} }
    static class View {
        Object getParent(){return null;}
        Matrix getMatrix(){return new Matrix();}
        float getAlpha(){return 1f;}
    }
    static class TextView extends View {
        final android.text.Layout layout;
        final int x,y,width;
        final Rect shown;
        TextView(int x,int y,int width,int height,int inkX,int inkY,int inkW,int inkH,Rect shown){
            this.x=x;this.y=y;this.width=width;this.shown=shown;
            this.layout=new android.text.Layout(width,height,inkX,inkY,inkW,inkH);
        }
        android.text.Layout getLayout(){return layout;}
        String getText(){return "X";}
        int getWidth(){return width;}
        void getLocationOnScreen(int[] p){p[0]=x;p[1]=y;}
        int getTotalPaddingTop(){return 0;}
        int getCompoundPaddingLeft(){return 0;}
        int getScrollX(){return 0;} int getScrollY(){return 0;}
    }
    static class Bitmap {
        enum Config { ARGB_8888 }
        final int width,height; final int[] data;
        Bitmap(int w,int h){width=w;height=h;data=new int[w*h];}
        static Bitmap createBitmap(int w,int h,Config cfg){return new Bitmap(w,h);}
        void getPixels(int[] to,int start,int stride,int x,int y,int w,int h){
            for(int row=0;row<h;row++)System.arraycopy(data,(y+row)*width+x,to,start+row*stride,w);
        }
        void recycle(){}
    }
    static class android {
        static class view {
            static class Display {
                final int id; Display(int id){this.id=id;} int getDisplayId(){return id;}
            }
        }
        static class graphics {
            static class Canvas {
                final Bitmap mask; int dx,dy;
                Canvas(Bitmap mask){this.mask=mask;}
                void translate(float x,float y){dx+=(int)x;dy+=(int)y;}
                void dot(int x,int y,int alpha){
                    x+=dx;y+=dy;
                    if(x>=0&&x<mask.width&&y>=0&&y<mask.height)mask.data[y*mask.width+x]=alpha<<24;
                }
            }
        }
        static class text {
            static class Layout {
                final int width,height,x,y,w,h;
                boolean faintExtra;
                Layout(int width,int height,int x,int y,int w,int h){
                    this.width=width;this.height=height;this.x=x;this.y=y;this.w=w;this.h=h;
                }
                int getLineCount(){return 1;}
                int getLineForOffset(int offset){return 0;}
                int getLineEnd(int line){return 1;}
                int getEllipsisCount(int line){return 0;}
                float getLineLeft(int line){return 0;}
                float getLineRight(int line){return width;}
                int getWidth(){return width;}
                int getLineTop(int line){return 0;}
                int getLineBottom(int line){return height;}
                void draw(android.graphics.Canvas canvas){
                    for(int j=y;j<y+h;j++)for(int i=x;i<x+w;i++)canvas.dot(i,j,255);
                    // A real alpha=95 pixel outside the shown bounds is not ink.
                    if(faintExtra)canvas.dot(0,0,95);
                }
            }
        }
    }
    static class ScreenProfile {
        static class Profile {
            int mode,widthPx,heightPx,radius,contentInsetH,contentInsetV,contentWidth,bandHeight,topBarSidePadding;
            boolean enabled,deviceRound,roundUi,specialPagesRound;
            float density;
            Profile(int w,int h,boolean round,boolean device,float scale,int mode){
                widthPx=w;heightPx=h;roundUi=round;deviceRound=device;specialPagesRound=round;
                enabled=round;density=scale;this.mode=mode;radius=Math.min(w,h)/2;
                contentInsetH=contentInsetV=2;contentWidth=w-4;bandHeight=h-4;topBarSidePadding=3;
            }
        }
        static Profile current(Activity a){a.queries++;return a.queries==1?a.initial:a.latest;}
    }
    static class Activity {
        ScreenProfile.Profile initial,latest;
        int queries,displayReads,initialDisplay=0,latestDisplay=0;
        final WindowManager manager=new WindowManager();
        Activity(ScreenProfile.Profile p){initial=latest=p;}
        class WindowManager {
            android.view.Display getDefaultDisplay(){
                return new android.view.Display(++displayReads==1?initialDisplay:latestDisplay);
            }
        }
        WindowManager getWindowManager(){return manager;}
    }
    static class RoundGeometry {
CIRCLE
    }
    static class OfflineFeedDeviceEvidence {
INSIDE
        static boolean screenBounds(TextView t,Rect r){
            r.left=t.shown.left;r.top=t.shown.top;r.right=t.shown.right;r.bottom=t.shown.bottom;
            return !r.isEmpty();
        }
        static EntryTarget completeTextGlyph(Activity a,TextView t){throw new AssertionError("marker required");}
        static class EntryTarget {
            final Rect shown,ink,crop;
            final int[] pixels;
            EntryTarget(Rect shown,Rect card,Rect ink,Rect crop,int[] pixels){
                this.shown=new Rect(shown);this.ink=new Rect(ink);this.crop=new Rect(crop);this.pixels=pixels;
            }
        }
    }
GLYPH
    static ScreenProfile.Profile p(int w,int h,boolean round,boolean device,float density,int mode){
        return new ScreenProfile.Profile(w,h,round,device,density,mode);
    }
    static OfflineFeedDeviceEvidence.EntryTarget accepted(Activity a,TextView t,int l,int top,int r,int bottom){
        OfflineFeedDeviceEvidence.EntryTarget got=markerGlyph(a,t,"X");
        need(got!=null,"complete marker missing");
        need(got.ink.eq(l,top,r,bottom),"original all-ink rectangle changed");
        int count=0;for(int alpha:got.pixels)if(alpha>=96)count++;
        need(count==(r-l)*(bottom-top),"original all-ink count changed");
        need(got.crop.eq(l-2,top-2,r+2,bottom+2),"crop coordinates changed");
        return got;
    }
    static void bounded(Activity a,int expectedInk){
        need(a.queries==2,"unbounded physical-profile reads: "+a.queries+" for "+expectedInk+" ink pixels");
        need(a.displayReads==2,"display must be revalidated around the same marker");
    }
    public static void main(String[] args){
        ScreenProfile.Profile phone=p(1080,1920,true,false,1.8f,1);
        Activity a=new Activity(phone);
        // Synthetic opaque ink with the actual failed fixture's 707x54 extent.
        TextView title=new TextView(172,748,736,70,3,13,707,54,new Rect(172,748,908,1794));
        accepted(a,title,175,761,882,815);
        System.out.println("forced-round 180 synthetic profile reads="+a.queries+" ink="+707*54);
        bounded(a,707*54);

        for(float density:new float[]{1f,1.5f,1.8f}){
            a=new Activity(p(240,240,false,false,density,2));
            TextView square=new TextView(20,75,180,25,10,4,80,12,new Rect(0,0,240,240));
            accepted(a,square,30,79,110,91);bounded(a,80*12);
            a=new Activity(p(384,384,true,true,density,0));
            TextView round=new TextView(100,160,130,25,10,4,80,12,new Rect(0,0,384,384));
            accepted(a,round,110,164,190,176);bounded(a,80*12);
        }
        TextView clipped=new TextView(172,748,736,70,3,13,707,54,new Rect(176,748,908,1794));
        need(markerGlyph(new Activity(phone),clipped,"X")==null,"crop of any original ink must reject");
        TextView edge=new TextView(0,0,100,25,1,1,80,12,new Rect(0,0,1080,1920));
        need(markerGlyph(new Activity(phone),edge,"X")==null,"circle edge must reject");
        TextView faint=new TextView(172,748,736,70,3,13,707,54,new Rect(173,749,908,1794));
        faint.layout.faintExtra=true;
        a=new Activity(phone);accepted(a,faint,175,761,882,815);bounded(a,707*54);
        // Profile and display drift must fail closed even though the old ink still fits.
        for(int variant=0;variant<14;variant++){
            a=new Activity(phone);
            ScreenProfile.Profile latest=p(1080,1920,true,false,1.8f,1);
            if(variant==0)latest.mode=2;
            if(variant==1)latest.density=1.79f;
            if(variant==2)latest.radius--;
            if(variant==3)latest.widthPx--;
            if(variant==4)latest.heightPx--;
            if(variant==5)latest.roundUi=false;
            if(variant==6)latest.enabled=false;
            if(variant==7)latest.deviceRound=true;
            if(variant==8)latest.specialPagesRound=false;
            if(variant==9)latest.contentInsetH++;
            if(variant==10)latest.contentInsetV++;
            if(variant==11)latest.contentWidth++;
            if(variant==12)latest.bandHeight++;
            if(variant==13)latest.topBarSidePadding++;
            a.latest=latest;
            need(markerGlyph(a,title,"X")==null,"changed profile accepted variant="+variant);
        }
        a=new Activity(phone);a.latestDisplay=1;
        need(markerGlyph(a,title,"X")==null,"changed display accepted");
        a=new Activity(phone);a.initialDisplay=-1;
        need(markerGlyph(a,title,"X")==null,"invalid initial display accepted");
        for(float invalid:new float[]{Float.NaN,Float.POSITIVE_INFINITY,0f}){
            a=new Activity(p(1080,1920,true,false,invalid,1));
            need(markerGlyph(a,title,"X")==null,"invalid density accepted");
        }
        a=new Activity(p(0,1920,true,false,1.8f,1));
        need(markerGlyph(a,title,"X")==null,"invalid width accepted");
        a=new Activity(p(1080,0,true,false,1.8f,1));
        need(markerGlyph(a,title,"X")==null,"invalid height accepted");
        a=new Activity(phone);Rect diagnostic=new Rect();
        need(markerGlyph(a,title,"X",diagnostic)==null,"diagnostic ink is not evidence");
        need(diagnostic.eq(175,761,882,815)&&a.queries==0&&a.displayReads==0,"diagnostic ink route changed");

        int compared=0;
        for(ScreenProfile.Profile profile:new ScreenProfile.Profile[]{phone,p(240,240,false,false,1f,2),
                p(384,384,true,true,1.5f,0),p(240,240,true,false,1.8f,1)}){
            a=new Activity(profile);
            for(int y=-3;y<=profile.heightPx+3;y+=7)for(int x=-3;x<=profile.widthPx+3;x+=7){
                need(OfflineFeedDeviceEvidence.inside(a,x,y)==OfflineFeedDeviceEvidence.inside(profile,x,y),
                    "cached profile geometry changed at "+x+","+y);
                compared++;
            }
        }
        System.out.println("bounded profile, geometry, shape/scale, clipping, display/profile drift, diagnostic negatives PASS; sampled="+compared);
    }
}
'''.replace("CIRCLE", circle).replace("INSIDE", inside).replace("GLYPH", glyph)
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "MarkerProfile.java"
            path.write_text(source)
            subprocess.run(["java", str(path)], check=True, timeout=30)

    def test_original_real_frame_gate_and_timing_only(self):
        src = (UI / "HiwearManualAnnouncementContract.java").read_text()
        painted = src[src.index("    private Painted painted("):
                      src.index("    // A visible Layout alone")]
        for exact in ("long until=SystemClock.uptimeMillis()+12000;",
                      "while(SystemClock.uptimeMillis()<until)",
                      "target.same(latest)&&after==id",
                      "same&&score[0]>=.45&&score[1]>=20",
                      "good&&priorWindow==id&&target.same(previous)&&priorScore!=null&&previousFrame!=null",
                      "SystemClock.sleep(90);",
                      "no two real stable complete glyph frames"):
            self.assertIn(exact, painted)
        self.assertEqual(painted.count("ownedWindow(a)"), 2)
        self.assertEqual(painted.count("glyph(a,text,marker)"), 2)
        self.assertEqual(painted.count("OfflineFeedDeviceEvidence.capture(runner,a)"), 1)
        for timing in ("ownerBeforeMs=", "glyphBeforeMs=", "captureMs=",
                       "glyphAfterMs=", "scoreMs=", "ownerAfterMs=", "iterationMs="):
            self.assertIn(timing, painted)


if __name__ == "__main__":
    unittest.main()

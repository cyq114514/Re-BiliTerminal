"""Exact-source host controls for the test-only round entry overlap receipt.

The simulated registry checks getter order and failure handling, not Android
window ownership, framebuffer contents, or real input.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

SRC = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/OfflineFeedDeviceEvidence.java"


class OfflineEntryOverlapReceiptTest(unittest.TestCase):
    def test_exact_predicate_and_receipt(self):
        source = SRC.read_text()
        start = source.index("        // BEGIN OFFLINE ENTRY OVERLAP DIAGNOSTIC")
        end = source.index("        @Override public void close()", start)
        self.assertIn("guardedRound?new RoundEntryWindows(inst,drag+1):null", source)
        actual = source[start:end]
        program = r'''
import java.util.*;
class EntryOverlapReceipt {
    static final List<String> events=new ArrayList<>();
    static void need(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    static void assertTrue(String msg,boolean b){need(b,msg);}
    static void assertFalse(String msg,boolean b){need(!b,msg);}
    static void assertEquals(String msg,int a,int b){need(a==b,msg);}
    static void assertNotNull(String msg,Object v){need(v!=null,msg);}
    static void main(Runnable r){events.add("main");r.run();}
    static class Rect {
        int left,top,right,bottom;
        Rect(){}
        Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
        void set(Rect r){left=r.left;top=r.top;right=r.right;bottom=r.bottom;}
        boolean contains(Rect r){return left<right&&top<bottom&&left<=r.left&&top<=r.top&&right>=r.right&&bottom>=r.bottom;}
        @Override public boolean equals(Object other){return other instanceof Rect&&((Rect)other).left==left
                &&((Rect)other).top==top&&((Rect)other).right==right&&((Rect)other).bottom==bottom;}
        static boolean intersects(Rect a,Rect b){
            return a.left<b.right&&b.left<a.right&&a.top<b.bottom&&b.top<a.bottom;
        }
    }
    static class Activity {
        boolean hasWindowFocus(){events.add("focus");return true;}
        boolean isFinishing(){events.add("finishing");return false;}
        boolean isDestroyed(){events.add("destroyed");return false;}
        String getPackageName(){events.add("owner-package");return "fixture";}
    }
    static class Build {static class VERSION {static int SDK_INT=29;}}
    static class androidx {static class annotation {@interface RequiresApi {int value();}}}
    static class android {
      // Small deterministic pixel-region adapter, not an Android native Region test.
      static class graphics {
        static class Region {
            enum Op{INTERSECT,DIFFERENCE}
            final Set<Long> cells=new HashSet<>();
            Region(){}
            Region(Rect r){add(r);}
            Region(Region r){cells.addAll(r.cells);}
            void set(Region r){cells.clear();cells.addAll(r.cells);}
            static long key(int x,int y){return ((long)x<<32)|(y&0xffffffffL);}
            void add(Rect r){for(int x=r.left;x<r.right;x++)for(int y=r.top;y<r.bottom;y++)cells.add(key(x,y));}
            boolean isEmpty(){return cells.isEmpty();}
            boolean contains(int x,int y){return cells.contains(key(x,y));}
            Rect getBounds(){
                if(cells.isEmpty())return new Rect();
                int l=Integer.MAX_VALUE,t=l,r=Integer.MIN_VALUE,b=r;
                for(long p:cells){int x=(int)(p>>32),y=(int)p;l=Math.min(l,x);t=Math.min(t,y);
                    r=Math.max(r,x+1);b=Math.max(b,y+1);}
                return new Rect(l,t,r,b);
            }
            boolean op(Rect r,Op op){return op(new Region(r),op);}
            boolean op(Region r,Op op){
                if(op==Op.INTERSECT)cells.retainAll(r.cells);else cells.removeAll(r.cells);
                return !cells.isEmpty();
            }
        }
      }
      static class view {static class accessibility {
        static class AccessibilityNodeInfo {
            final boolean visible;final String pkg;
            AccessibilityNodeInfo(boolean visible,String pkg){this.visible=visible;this.pkg=pkg;}
            boolean isVisibleToUser(){events.add("root-visible");return visible;}
            String getPackageName(){events.add("root-package");return pkg;}
            int getWindowId(){events.add("root-id");return 17;}
            void recycle(){events.add("root-recycle");}
        }
        static class AccessibilityWindowInfo {
            static final int TYPE_APPLICATION=1,TYPE_INPUT_METHOD=2,TYPE_SYSTEM=3,TYPE_ACCESSIBILITY_OVERLAY=4,TYPE_SPLIT_SCREEN_DIVIDER=5;
            final int id,layer;final boolean active;final Rect bounds;
            int type=TYPE_APPLICATION,display=0;android.graphics.Region region;boolean failRegion=false;
            AccessibilityWindowInfo(int id,int layer,boolean active,Rect bounds){
                this.id=id;this.layer=layer;this.active=active;this.bounds=bounds;
            }
            int getId(){events.add("id:"+id);return id;}
            int getLayer(){events.add("layer:"+id);return layer;}
            int getType(){events.add("type:"+id);return type;}
            int getDisplayId(){events.add("display:"+id);return display;}
            void getRegionInScreen(android.graphics.Region out){events.add("region:"+id);
                if(failRegion)throw new IllegalStateException("PRIVATE EXCEPTION");
                out.set(region==null?new android.graphics.Region(bounds):region);}
            boolean isActive(){events.add("active:"+id);return active;}
            void getBoundsInScreen(Rect out){events.add("bounds:"+id);out.set(bounds);}
            void recycle(){events.add("recycle:"+id);}
        }
    }}}
    static class Automation {
        final List<android.view.accessibility.AccessibilityWindowInfo> windows;
        final android.view.accessibility.AccessibilityNodeInfo root;
        Automation(List<android.view.accessibility.AccessibilityWindowInfo>w,boolean visible,String pkg){
            windows=w;root=new android.view.accessibility.AccessibilityNodeInfo(visible,pkg);
        }
        android.view.accessibility.AccessibilityNodeInfo getRootInActiveWindow(){events.add("root");return root;}
        List<android.view.accessibility.AccessibilityWindowInfo> getWindows(){events.add("windows");return windows;}
    }
    static class RoundEntryWindows {
        final Automation ui;
        final int dragNumber;
        RoundEntryWindows(Automation ui){this(ui,0);}
        RoundEntryWindows(Automation ui,int dragNumber){this.ui=ui;this.dragNumber=dragNumber;}
        ACTUAL_SOURCE

        // Pre-diagnostic exact read order and predicates.
        void prior(Activity a,int x,int from,int to){
            android.view.accessibility.AccessibilityNodeInfo active=ui.getRootInActiveWindow();
            assertNotNull("no actual active window for round entry drag",active);
            final int activeId;
            try {
                assertTrue("round entry drag active root is not the actual app",
                     active.isVisibleToUser()&&active.getPackageName()!=null&&a.getPackageName().contentEquals(active.getPackageName()));
                activeId=active.getWindowId();
            } finally {active.recycle();}
            List<android.view.accessibility.AccessibilityWindowInfo> windows=ui.getWindows();
            assertNotNull("actual interactive windows unavailable",windows);
            try{
                Rect path=new Rect(x,Math.min(from,to),x+1,Math.max(from,to)+1);
                int ownerLayer=Integer.MIN_VALUE; int matches=0;
                for(android.view.accessibility.AccessibilityWindowInfo w:windows)if(w.getId()==activeId){
                    Rect bounds=new Rect();w.getBoundsInScreen(bounds);
                    assertTrue("actual round entry path outside active app window",w.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                            &&w.isActive()&&bounds.contains(path));ownerLayer=w.getLayer();matches++;
                }
                assertEquals("actual round entry active app window absent or ambiguous",1,matches);
                for(android.view.accessibility.AccessibilityWindowInfo w:windows)if(w.getId()!=activeId&&w.getLayer()>=ownerLayer){
                    Rect bounds=new Rect();w.getBoundsInScreen(bounds);
                    assertFalse("actual round entry path overlaps a higher/ambiguous window",Rect.intersects(path,bounds));
                }
            }finally{for(android.view.accessibility.AccessibilityWindowInfo w:windows)w.recycle();}
            main(()->assertTrue("actual cache owner lost focus before guarded round drag",
                    a.hasWindowFocus()&&!a.isFinishing()&&!a.isDestroyed()));
        }
    }
    static final String PREFIX="actual round entry path overlaps a higher/ambiguous window";
    static android.view.accessibility.AccessibilityWindowInfo w(int id,int layer,Rect bounds){
        return new android.view.accessibility.AccessibilityWindowInfo(id,layer,true,bounds);
    }
    static String outcome(RoundEntryWindows r,boolean old,int from,int to){
        try{
            if(old)r.prior(new Activity(),20,from,to);else r.requirePath(new Activity(),20,from,to);
            return "PASS";
        }catch(AssertionError e){return e.getMessage();}
    }
    static void compare(List<android.view.accessibility.AccessibilityWindowInfo> windows,
                         boolean visible,String pkg,int from,int to,String expected,String suffix){
        events.clear();
        String prior=outcome(new RoundEntryWindows(new Automation(windows,visible,pkg)),true,from,to);
        List<String> reads=List.copyOf(events);
        need(prior.equals(expected),"oracle "+prior);
        events.clear();
        String actual=outcome(new RoundEntryWindows(new Automation(windows,visible,pkg)),false,from,to);
        need(actual.equals(prior+suffix),"receipt "+actual);
        need(events.equals(reads),"getter order "+events+" versus "+reads);
        for(String event:events)need(!event.startsWith("type:")||event.equals("type:17"),"competitor type getter");
    }
    static String suffix(String relation,int overlap,int height){
        return " [entry-overlap-v1 competitor=non-owner type=unobserved layer="+relation
                +" overlap=1x"+overlap+" path=1x"+height+"]";
    }
    static String region(String type,String display,String owner,String path,String down,String moves){
        return " [entry-region-v2 type="+type+" display="+display+" owner-path="+owner
                +" owner-decor=unknown path="+path+" down="+down+" moves="+moves+"]";
    }
    static void compareRegion(android.view.accessibility.AccessibilityWindowInfo owner,
                              android.view.accessibility.AccessibilityWindowInfo other,int from,int to,
                              String v1,String v2,String... extra){
        compareDrag(owner,other,from,to,0,v1,v2,extra);
    }
    static void compareDrag(android.view.accessibility.AccessibilityWindowInfo owner,
                            android.view.accessibility.AccessibilityWindowInfo other,int from,int to,
                            int drag,String v1,String v2,String... extra){
        var windows=List.of(owner,other);
        events.clear();
        String prior=outcome(new RoundEntryWindows(new Automation(windows,true,"fixture")),true,from,to);
        var reads=new ArrayList<>(events);
        need(prior.equals(PREFIX),"original rectangle gate must FAIL");
        int at=reads.indexOf("recycle:"+owner.id);
        need(at>0,"old recycle order");
        reads.addAll(at,List.of(extra));
        events.clear();
        String actual=outcome(new RoundEntryWindows(new Automation(windows,true,"fixture"),drag),false,from,to);
        need(actual.equals(PREFIX+v1+v2),"region receipt "+actual);
        need(events.equals(reads),"red-only fields before existing recycle: "+events+" vs "+reads);
    }
    static android.graphics.Region cells(Rect... rects){
        var result=new android.graphics.Region();
        for(Rect rect:rects)result.add(rect);
        return result;
    }
    static final String[] ALL_READS={"type:21","display:17","display:21","region:17","region:21"};
    public static void main(String[] args){
        var owner=w(17,5,new Rect(0,0,100,100));
        var lower=w(18,4,new Rect(0,0,100,100));
        var equalNon=w(19,5,new Rect(0,0,20,100));
        var aboveNon=w(20,6,new Rect(0,31,100,100));
        var equalHit=w(21,5,new Rect(19,9,22,18));
        var aboveHit=w(22,8,new Rect(20,22,21,31));
        var inverted=w(23,5,new Rect(20,28,21,13));
        compare(List.of(owner),true,"fixture",10,30,"PASS","");
        compare(List.of(lower,owner,equalNon,aboveNon),true,"fixture",10,30,"PASS","");
        compare(List.of(owner,equalHit),true,"fixture",10,30,PREFIX,suffix("equal",8,21));
        compare(List.of(owner,aboveHit),true,"fixture",30,10,PREFIX,suffix("above",9,21));
        compare(List.of(owner,equalHit,aboveHit),true,"fixture",10,30,PREFIX,suffix("equal",8,21));
        // Intersects uses edge comparisons; malformed bounds are still red,
        // but must not produce a nonsensical overlap scalar.
        compare(List.of(owner,inverted),true,"fixture",10,30,PREFIX,"");
        compare(List.of(owner,owner,equalHit),true,"fixture",10,30,
                "actual round entry active app window absent or ambiguous","");
        compare(List.of(lower),true,"fixture",10,30,"actual round entry active app window absent or ambiguous","");
        compare(List.of(owner,equalHit),false,"fixture",10,30,"round entry drag active root is not the actual app","");
        compare(List.of(owner,equalHit),true,"other",10,30,"round entry drag active root is not the actual app","");
        Rect path=new Rect(20,10,21,31),full=new Rect(0,0,100,100);
        need(RoundEntryWindows.entryOverlapFailure(path,full,5,5).equals(PREFIX+suffix("equal",21,21)),"entire path");
        need(RoundEntryWindows.entryOverlapFailure(path,full,Integer.MAX_VALUE,Integer.MIN_VALUE)
                .equals(PREFIX+suffix("above",21,21)),"relative layer overflow");
        for(Rect invalid:new Rect[]{new Rect(20,10,22,31),new Rect(20,10,21,10),
              new Rect(20,Integer.MIN_VALUE,21,Integer.MAX_VALUE),null}){
            need(RoundEntryWindows.entryOverlapFailure(invalid,full,5,5).equals(PREFIX),"invalid path");
        }
        need(RoundEntryWindows.entryOverlapFailure(path,full,4,5).equals(PREFIX),"lower not diagnostic");
        need(RoundEntryWindows.entryOverlapFailure(path,new Rect(0,31,100,100),5,5).equals(PREFIX),"edge no overlap");
        need(RoundEntryWindows.entryOverlapFailure(path,null,5,5).equals(PREFIX),"format fallback");
        Build.VERSION.SDK_INT=30;
        // On the new SDK a passing window snapshot performs exactly the old
        // getters: not even type/display or a Region on non-overlap.
        compare(List.of(lower,owner,equalNon,aboveNon),true,"fixture",10,30,"PASS","");
        compare(List.of(owner,owner,equalHit),true,"fixture",10,30,
                "actual round entry active app window absent or ambiguous","");
        compare(List.of(owner,equalHit),false,"fixture",10,30,"round entry drag active root is not the actual app","");

        var app=w(17,5,new Rect(0,0,100,240));
        for(boolean reverse:new boolean[]{false,true}){
            int start=reverse?193:10, end=reverse?10:193;
            int top=reverse?135:10;
            var sys=w(21,8,new Rect(19,top,22,top+59));
            sys.type=android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM;
            for(boolean sparse:new boolean[]{false,true}){
                int move=start+(end-start)/7;
                if(sparse)sys.region=cells(new Rect(19,top,20,top+59),new Rect(21,top,22,top+59),
                    new Rect(20,start,21,start+1),new Rect(20,move,21,move+1));
                String v1=suffix("above",59,184);
                String v2=region("system","same","covered","intersects","hit","some");
                compareRegion(app,sys,start,end,v1,v2,ALL_READS);
                int drag=reverse?9:1;
                compareDrag(app,sys,start,end,drag,v1,v2+" [entry-path-v3 drag="+drag+
                        " direction="+(reverse?"up":"down")+" pixels="+(sparse?2:59)+
                        " moveBits="+(sparse?1:3)+"]",ALL_READS);
            }
        }
        var tall=w(17,5,new Rect(20,0,21,4097));
        var narrow=w(21,8,new Rect(20,0,21,1));
        compareDrag(tall,narrow,0,4096,1,suffix("above",1,4097),
            region("application","same","covered","intersects","hit","none"),ALL_READS);
        var hole=w(21,5,new Rect(19,9,22,18));
        hole.type=android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM;
        hole.region=cells(new Rect(19,9,20,18),new Rect(21,9,22,18));
        compareRegion(owner,hole,10,30,suffix("equal",8,21),
            region("system","same","covered","disjoint","miss","none"),ALL_READS);
        var samples=w(21,8,new Rect(20,22,21,31));
        samples.type=android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD;
        compareRegion(owner,samples,30,10,suffix("above",9,21),
            region("input-method","same","covered","intersects","hit","some"),ALL_READS);
        var between=w(21,8,new Rect(20,11,21,12));
        compareRegion(owner,between,10,30,suffix("above",1,21),
            region("application","same","covered","intersects","miss","none"),ALL_READS);
        var fullHit=w(21,8,new Rect(20,10,21,31));
        compareRegion(owner,fullHit,10,30,suffix("above",21,21),
            region("application","same","covered","intersects","hit","all"),ALL_READS);
        owner.region=cells(new Rect(0,0,100,20),new Rect(0,22,100,100));
        compareRegion(owner,hole,10,30,suffix("equal",8,21),
            region("system","same","incomplete","disjoint","miss","none"),ALL_READS);
        owner.region=null;
        hole.display=1;
        compareRegion(owner,hole,10,30,suffix("equal",8,21),
            region("system","different","unknown","unknown","unknown","unknown"),
            "type:21","display:17","display:21");
        hole.display=-1;
        compareRegion(owner,hole,10,30,suffix("equal",8,21),
            region("system","unknown","unknown","unknown","unknown","unknown"),
            "type:21","display:17","display:21");
        hole.display=0;
        hole.region=cells(); // missing/inconsistent cached data is never a disjoint claim
        compareRegion(owner,hole,10,30,suffix("equal",8,21),
            region("system","same","unknown","unknown","unknown","unknown"),ALL_READS);
        hole.region=cells(new Rect(19,9,20,18));
        compareRegion(owner,hole,10,30,suffix("equal",8,21),
            region("system","same","unknown","unknown","unknown","unknown"),ALL_READS);
        hole.failRegion=true;
        compareRegion(owner,hole,10,30,suffix("equal",8,21),
            region("unknown","unknown","unknown","unknown","unknown","unknown"),ALL_READS);
        System.out.println("SDK29 old evidence; SDK30 3 exact unchanged paths and 10 red-only region controls");
    }
}
'''.replace("ACTUAL_SOURCE", actual, 1)
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "EntryOverlapReceipt.java"
            path.write_text(program)
            subprocess.run(["java", str(path)], check=True, timeout=35)


if __name__ == "__main__":
    unittest.main()

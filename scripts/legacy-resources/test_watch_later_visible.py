"""Run the actual long-press point chooser against KitKat visible-rect semantics."""
from pathlib import Path
import subprocess
import tempfile
import unittest


class WatchLaterVisibleTest(unittest.TestCase):
    def test_local_rect_after_failed_parent_clip_is_never_a_screen_hit(self):
        repo = Path(__file__).resolve().parents[2]
        source = (repo / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterMenuContract.java").read_text()

        def method(name):
            start = source.index("    private " + name + "(")
            return source[start:source.index("\n    }", start)+6]

        program = """
class Visible {
    static class Rect {
        int left,top,right,bottom;
        Rect(){ }
        Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
        void offset(int x,int y){left+=x;right+=x;top+=y;bottom+=y;}
        void setEmpty(){left=top=right=bottom=0;}
        int centerX(){return (left+right)/2;}
        int centerY(){return (top+bottom)/2;}
        boolean contains(int x,int y){return left<=x&&x<right&&top<=y&&y<bottom;}
        boolean intersect(Rect b){return intersect(b.left,b.top,b.right,b.bottom);}
        boolean intersect(int l,int t,int r,int b){
            if(left>=r||right<=l||top>=b||bottom<=t)return false;
            left=Math.max(l,left);top=Math.max(t,top);right=Math.min(r,right);bottom=Math.min(b,bottom);
            return true;
        }
    }
    static class View {
        int y;
        View(int y){this.y=y;}
        View getRootView(){return this;}
        void getLocationOnScreen(int[] xy){xy[0]=10;xy[1]=12;}
        // android-4.4.4_r1 View.java:10419 and ViewGroup.java:4612
        // The parent writes the translated output only on a successful clip.
        boolean getGlobalVisibleRect(Rect out){
            out.left=out.top=0;out.right=220;out.bottom=160;
            Rect parent=new Rect(0,y,220,y+160);
            if(!parent.intersect(0,0,220,216))return false;
            out.top=parent.top;out.bottom=parent.bottom;return true;
        }
    }
    int widthPixels=240,heightPixels=240;
    Visible physical=this,activity=this;
    View recyclerView=new View(0),row=new View(-170);
    Rect paddedViewport(View v){return new Rect(10,40,230,200);}
    Rect inputInterior(View root,int slop){return new Rect(8,8,232,232);}
    boolean inputPoint(View root,int x,int y,int slop){return true;}
    boolean pointCoveredBySnackbar(View root,int x,int y){return false;}
    View topmostAt(View root,int x,int y){return visible(row).contains(x,y)?row:root;}
    boolean belongsTo(View row,View hit){return row==hit;}
""" + method("Rect visible") + method("int[] safeRowPoint") + """
    void run(){
        if(safeRowPoint(recyclerView,row,8)!=null)throw new AssertionError("offscreen row selected");
        row.y=-140;
        if(safeRowPoint(recyclerView,row,8)!=null)throw new AssertionError("padding-only row selected");
        row.y=-80;
        int[] hit=safeRowPoint(recyclerView,row,8);
        if(hit==null||hit[1]<=40||hit[1]>=91||hit[0]!=120)throw new AssertionError("partly visible");
        row.y=28;
        hit=safeRowPoint(recyclerView,row,8);
        if(hit==null||hit[0]!=120||hit[1]!=120)throw new AssertionError("center");
    }
    public static void main(String[] args){new Visible().run();}
}"""
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "Visible.java"
            file.write_text(program)
            subprocess.run(["java", str(file)], check=True, timeout=30)

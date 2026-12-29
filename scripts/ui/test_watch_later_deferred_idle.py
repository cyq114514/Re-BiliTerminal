"""Execute the actual scoped list predicate with a busy but responsive fake UI."""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
WATCH = ROOT / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterMenuContract.java"


class DeferredProofTest(unittest.TestCase):
    def test_scoped_refresh_proof_needs_two_stable_owned_idle_list_samples(self):
        src = WATCH.read_text()
        def region(a, b):
            return src[src.index(a):src.index(b, src.index(a))]
        removal = region("private void removal()", 'stage("deferred");')
        self.assertIn("beginDeferredProof(host,reread);", removal)
        self.assertIn('readable(host,SECOND,true); proof(host,"deferred",SECOND);', removal)
        self.assertIn('stage("deferred"); deferred=null;\n        release.countDown();', src)
        self.assertIn("if(deferred==null)inst.waitForIdleSync();\n            ScrollWitness after=settledScroll(root,list);", src)
        post_up = region("if(deferred==null)inst.waitForIdleSync();", "if(before.moved(after,forward))")
        methods = (region("private ScrollWitness settledScroll(", "private void scroll(")
                   + region("private interface Condition", "// Only the standard API30")
                   + src[src.index("private DeferredProof deferred;"):src.rindex("}")])
        methods = methods.replace("android.os.IBinder", "Object")
        methods += "void postUp(View root,RecyclerView list)throws Exception{" + post_up + "}"
        model = """
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
class Probe {
    static class View {
        Object token=new Object();
        Object getWindowToken(){return token;}
        boolean hasWindowFocus(){return true;}
    }
    static class LinearLayoutManager {}
    static class RecyclerView extends View {
        static final int SCROLL_STATE_IDLE=0;
        View owner=new View();
        int pos, top, offset;
        boolean busy;
        RecyclerView(){token=owner.token;}
        boolean isAttachedToWindow(){return true;}
        boolean isShown(){return true;}
        View getRootView(){return owner;}
        int getScrollState(){return busy?1:0;}
        boolean isComputingLayout(){return false;}
        boolean hasPendingAdapterUpdates(){return false;}
        Object getLayoutManager(){return new LinearLayoutManager();}
        boolean isLayoutRequested(){return false;}
    }
    static class ScrollWitness {
        int pos,top,offset;
        ScrollWitness(RecyclerView l){pos=l.pos;top=l.top;offset=l.offset;}
    }
    static class SystemClock {
        static long now;
        static long uptimeMillis(){return now;}
        static void sleep(int n){now+=n;}
    }
    static class Build {static class VERSION {static int SDK_INT=30;}}
    static class Api28DebugWarning {static boolean acknowledge(Probe p){return false;}}
    boolean legacy,round=true,refresh=true;
    Probe activity=this,swipeRefreshLayout=this,inst=this;
    RecyclerView recyclerView=new RecyclerView();
    AtomicInteger reads=new AtomicInteger(5);
    CountDownLatch blocked=new CountDownLatch(0),release=new CountDownLatch(1);
    Probe getWindow(){return this;}
    View getDecorView(){return recyclerView.owner;}
    View active(){return getDecorView();}
    boolean isRefreshing(){return refresh;}
    int idle,turns,changeAt;
    boolean busyQueue;
    void waitForIdleSync(){idle++;if(busyQueue)throw new IllegalStateException("global idle required");}
    void runOnMainSync(Runnable r){
        if(++turns==changeAt)recyclerView.top++;
        r.run();
    }
    METHODS
    void reject() throws Exception {
        long start=SystemClock.now;
        try{beginDeferredProof(getDecorView(),5);throw new IllegalStateException();}
        catch(AssertionError e){require(SystemClock.now-start==3000 && idle==0,"wrong gate");}
    }
    public static void main(String[] args)throws Exception {
        Probe p=new Probe();
        p.beginDeferredProof(p.getDecorView(),5);
        require(p.turns==2 && p.idle==0 && p.release.getCount()==1,"deferred scroll");
        p.busyQueue=true;p.changeAt=4;
        p.postUp(p.getDecorView(),p.recyclerView);
        require(p.turns==5 && p.idle==0 && p.release.getCount()==1,"unstable post-UP");
        p.deferred=null;
        try {p.postUp(p.getDecorView(),p.recyclerView);throw new AssertionError("missed old idle");}
        catch(IllegalStateException expected){require(p.idle==1,"missing baseline");}
        Stationary s=new Stationary();
        require(!s.sample(1,2,3) && !s.sample(1,2,4) && !s.sample(1,3,4)
                && !s.sample(2,3,4) && s.sample(2,3,4),"movement accepted");
        s.reset();require(!s.sample(2,3,4),"stale pair");
        p=new Probe();p.refresh=false;p.reject();
        p=new Probe();p.release.countDown();p.reject();
        p=new Probe();p.reads.incrementAndGet();p.reject();
        p=new Probe();p.recyclerView.busy=true;p.reject();
        p=new Probe();p.recyclerView.token=new Object();p.reject();
        for(int i=0;i<3;i++){
            p=new Probe();
            if(i==0)p.legacy=true;
            if(i==1)p.round=false;
            if(i==2)Build.VERSION.SDK_INT=28;
            p.beginDeferredProof(p.getDecorView(),5);
            require(p.idle==1 && p.deferred==null,"outside scoped phase");
        }
    }
}
"""
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "Probe.java"
            path.write_text(model.replace("METHODS", methods))
            subprocess.run(["java", str(path)], check=True, timeout=20)

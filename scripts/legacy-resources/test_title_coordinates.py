"""Exercise exact Java WMS parser and red-only receipt with synthetic controls."""
import hashlib
from pathlib import Path
import random
import struct
import subprocess
import tempfile
import unittest

from evidence import verify_result
from rejected_title import score
from title_coordinates import verify

ROOT=Path(__file__).resolve().parents[2]
UI=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"


def signed(data):
    return data+hashlib.sha256(data).digest()


def packed(values):
    return struct.pack(">%di"%len(values),*values)


def fixture():
    # A deterministic rejected scoring crop, with deliberately unrelated pixels.
    x,y,w,h=62,257,82,21
    rng=random.Random(932)
    pix=bytes(rng.randrange(256) for _ in range((w+32)*(h+32)))
    rgb=b"".join(bytes((255,n,n,n)) for n in pix)
    mask=bytes(255 if 2<=j%w<80 and 2<=j//w<19 else 0 for j in range(w*h))
    cov,delta=score(mask,pix,w,h)
    assert cov<450 or delta<20
    geometry=(62,251,0,0,0,0,0,251,286,64,259,142,276,62,251,417,469,62,251,417,555)
    pair=(2,116,cov,delta,x,y,w,h,*geometry)
    rejected=signed(packed((0x52454a31,0,*pair))+mask+rgb)
    raw=("INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: HIWEAR_AUTO_TITLE square recommend physical=480,800 "
         "counts=4,4,4,4,4,4,4,4,4,4,4,4,4,4 window=116 area=83640 "
         "shown=62,251,417,469 scroll=62,251,417,555 score=%d,%d late=0 "
         "state=1,1,0,2,0,1,1,1,1,0,4,0 warning=0,0\n"
         "\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract.touch(HiwearLegacyAutomaticContract.java:727)\n"
         "INSTRUMENTATION_CODE: 0\n")%(cov,delta)
    v=(62,251,43,110,355,218,0,0, 62,251,43,110,355,304,0,0,
       19,141,0,0,441,518,0,0, 19,141,460,659,19,141,0,0,43,110,43,110,
       0,0,26,0,35,0,0,0,0,0,0)
    assert len(v)==47
    def snap(t):return (t,20,*v)
    def sample(i,t):return (i,116,cov,delta,*snap(t),*snap(t+2),*snap(t+4))
    wm=(19,121,460,639,19000,121000,460000,639000,1000,19000,121000,441000,518000,0,1,1,1)
    values=(0x48574731,*pair,*sample(2,200),1,*sample(1,100),1,*sample(4,300),
            1,*snap(15000),*snap(15100),*wm)
    return values,rejected,raw


class CoordinateTests(unittest.TestCase):
    def test_java_parser_selects_only_exact_focused_modal(self):
        actual=(UI/"HiwearApi21TitleDiagnostic.java").read_text()
        parser=actual.split("// BEGIN PURE API21 WMS PARSER",1)[1].split("// END PURE API21 WMS PARSER",1)[0]
        constants=actual[actual.index('    static final String PACKAGE='):actual.index('    private final Context context;')]
        program=r'''
import java.util.*;
import java.util.regex.*;
public class Probe {
''' + constants + parser + r'''
    static String block(String id,int index,int width,int height){
        return "  Window #"+index+" Window{"+id+" u0 "+COMPONENT+"}:\n"+
             "    mDisplayId=0 mSession=Session{DO_NOT_LEAK} mClient=BinderProxy{SECRET}\n"+
             "    mOwnerUid=10101 mShowToOwnerOnly=true package="+PACKAGE+" appop=NONE\n"+
             "    mAttrs=WM.LayoutParams{(0,0)("+width+"x"+height+") gr=#11 ty=2 fl=#2}\n"+
             "    Requested w="+width+" h="+height+" mLayoutSeq=42\n"+
             "    mViewVisibility=0x0 mHaveFrame=true mObscured=false\n"+
             "    mHasSurface=true mShownFrame=[19.0,121.0][460.0,639.0] isReadyForDisplay()=true\n"+
             "    mFrame=[19,141][460,659] last=[19,141][460,659]\n"+
             "    WindowStateAnimator{SECRET}:\n"+
             "      mDrawState=HAS_DRAWN mLastHidden=false\n"+
             "      Surface: shown=true layer=3 alpha=1.0 rect=(19.0,121.0) 441.0 x 518.0\n";
    }
    static String raw(String b,String focus){
        return "WINDOW MANAGER WINDOWS (dumpsys window windows)\n"+b+"\n"+
             "  mCurConfiguration=PRIVATE_DO_NOT_LEAK\n  mHasPermanentDpad=false\n"+
             "  mCurrentFocus=Window{"+focus+" u0 "+COMPONENT+"}\n"+
             "  mFocusedApp=ANOTHER_PRIVATE_ID\n  mLayoutToAnim:\n"+
             " mNextAppTransition=0xffffffff  mAppTransitionState=APP_STATE_IDLE\n";
    }
    static WmsResult run(String s){
        if(!s.endsWith("\n"))return null;
        WmsParser p=new WmsParser(10101,441,518);
        for(String line:s.substring(0,s.length()-1).split("\n",-1))
            if(!p.accept(line))return null;
        return p.finish();
    }
    static int count;
    static void c(boolean b){count++;if(!b)throw new AssertionError("control "+count);}
    public static void main(String[] args){
        String host=block("abcd",1,480,800), dialog=block("defa",2,441,518);
        String good=raw(host+dialog,"defa");WmsResult answer=run(good);
        c(answer!=null);c(Arrays.equals(answer.values,new int[]{19,141,460,659,19000,121000,460000,639000,1000,19000,121000,441000,518000,0,1,1,1}));
        // Reject focusing the fullscreen host; same-name duplicate modal;
        // wrong/missing identity; duplicate header/display/focus; malformed,
        // truncated, wrong geometry, hidden, wrong app; no raw leakage.
        c(run(raw(host+dialog,"abcd"))==null);
        c(run(raw(host+dialog+block("fabc",3,441,518),"defa"))==null);
        c(run(raw(host+dialog,"aaaa"))==null);
        c(run(raw(host+dialog+block("defa",3,441,518),"defa"))==null);
        c(run(raw(host+dialog+block("fabc",2,700,700),"defa"))==null);
        c(run(good.replace("  mCurrentFocus=","  wrongFocus="))==null);
        c(run(good.replace("mFocus"+"edApp=", "mCurrentFocus="))==null);
        c(run(good.replace("u0 "+COMPONENT,"u10 "+COMPONENT))==null);
        c(run(good.replace(" u0 "+COMPONENT+"}", " u0 "+COMPONENT+" EXITING}"))==null);
        c(run(good.replace("package="+PACKAGE,"package=wrong"))==null);
        c(run(good.replace("mOwnerUid=10101","mOwnerUid=999"))==null);
        c(run(good.replace("mDisplayId=0","mDisplayId=1"))==null);
        c(run(good.replace("ty=2","ty=3"))==null);
        c(run(good.replace("mHasSurface=true","mHasSurface=false"))==null);
        c(run(good.replace("mDrawState=HAS_DRAWN","mDrawState=READY_TO_SHOW"))==null);
        c(run(good.replace("Surface: shown=true","Surface: shown=false"))==null);
        c(run(good.replace("mFrame=[19,141][460,659]","mFrame=[460,659][19,141]"))==null);
        c(run(good.replace("    Requested w=480 h=800 mLayoutSeq=42\n",""))==null);
        c(run(good.replace("    mDisplayId=0","    mDisplayId=0\n    mDisplayId=0"))==null);
        c(run(good.substring(0,good.indexOf("  mLayoutToAnim:")))==null);
        c(run(good.substring(0,good.length()-1))==null);
        c(run(good+"UNEXPECTED\n")==null);
        c(run(good.replace("  mCurConfiguration","  Window #garbage\n  mCurConfiguration"))==null);
        c(run(good.replace("  mHasPermanentDpad=false\n",""))==null);
        c(run(good.replace("APP_STATE_IDLE","APP_STATE_RUNNING"))==null);
        c(run(good.replace("mCurrentFocus=Window{defa","mCurrentFocus=Window{abcd"))==null);
        c(run(good.replace("    mViewVisibility=0x0","    mViewVisibility=0x4"))==null);
        c(run(good.replace("rect=(19.0,121.0)","rect=(NaN,121.0)"))==null);
        c(run(good.replace("SECRET","SECRET\r"))==null);
        c(run(good.replace("SECRET","X".repeat(8200)))==null);
        WmsResult moved=run(good.replace("    WindowStateAnimator", "      XForm: has=true hasLocal=true x\n    WindowStateAnimator"));
        c(moved!=null&&moved.values[13]==1);
        System.out.print("controls="+count);
    }
}
'''
        with tempfile.TemporaryDirectory() as folder:
            p=Path(folder)/"Probe.java"
            p.write_text(program)
            result=subprocess.run(["java",str(p)],capture_output=True,text=True,timeout=25,check=True)
            self.assertRegex(result.stdout,r"controls=[0-9]+")
            self.assertGreaterEqual(int(result.stdout.split("=")[1]),30)
            for forbidden in ("SECRET","PRIVATE","BinderProxy","Window{"):
                self.assertNotIn(forbidden,result.stdout+result.stderr)

    def test_host_binds_exact_rejected_frame_and_strict_geometry(self):
        vals,rej,raw=fixture()
        data=signed(packed(vals))
        best,first,last,wms=verify(data,rej,raw)
        self.assertEqual(best[0][0],2);self.assertEqual(first[0][0],1)
        self.assertEqual(last[0][0],4);self.assertEqual(wms[2][5],121000)
        with self.assertRaises(ValueError):verify_result(raw,"21","hiwear-auto-square","180")
        cases=[data[:-1], data+b"x", signed(packed(vals[:-1])), signed(packed((*vals,0)))]
        def changed(index,n):
            bad=list(vals);bad[index]=n;return signed(packed(bad))
        snap=49;sample=4+3*snap;first_at=30+sample+1;last_at=first_at+sample+1
        red_before=last_at+sample+1;red_after=red_before+snap
        cases.extend([changed(1,3),changed(2,117),changed(30,1),changed(31,117),
                      changed(30+4+2,61),changed(first_at,2),changed(last_at,3),
                      changed(last_at+1,117),changed(red_after+2,61),
                      changed(red_before+2+20,0),changed(len(vals)-1,0),
                      changed(len(vals)-5,-1),changed(len(vals)-1,123456789)])
        for bad in cases:
            with self.assertRaises(ValueError):verify(bad,rej,raw)
        for other in (raw.replace("window=116","window=117"),raw*2,raw[:-1],
                      raw.replace("square recommend","round recommend"),
                      raw.replace("INSTRUMENTATION_CODE: 0","INSTRUMENTATION_CODE: -1")):
            with self.assertRaises(ValueError):verify(data,rej,other)
        # WMS unknown is valid red-only geometry, and never successful acceptance.
        d=signed(packed((*vals[:red_before-1],0)))
        self.assertIsNone(verify(d,rej,raw)[3])

    def test_integration_is_optional_and_never_accepts_or_captures(self):
        s=(UI/"HiwearApi21TitleDiagnostic.java").read_text()
        a=(UI/"HiwearLegacyAutomaticContract.java").read_text()
        self.assertIn('private static final String COMMAND="dumpsys window -a "+COMPONENT;',s)
        self.assertEqual(s.count("executeShellCommand("),1)
        self.assertIn("MAX_BYTES=256*1024, MAX_LINE=8192",s)
        self.assertNotIn("takeScreenshot(",s)
        self.assertNotIn("setTitle(",s)
        self.assertNotIn("Log.",s)
        self.assertNotIn("System.out",s)
        self.assertIn("!new File(appPrivate,\"hiwear/session-v1\").exists()",s)
        self.assertIn("HiwearPrivateStore.current()==null",s)
        self.assertIn("if(w!=null){",s)
        self.assertIn("for(int n:w.values)out.writeInt(n);",s)
        self.assertIn('if(score[0]<.45||score[1]<20){frame.recycle();return null;}',a)
        self.assertIn("titleDeadline=SystemClock.uptimeMillis()+15000",a)
        self.assertLess(a.index("try{saveFailure(page);}"),a.index("try{collectTitleCoordinates();}"))
        self.assertIn("d.stableProbe(w)",a)
        self.assertIn("!d.matches(o[0].root,o[0].token,o[0].window)",a)
        self.assertIn("redBefore.same(redAfter)",s)
        self.assertIn("best.t.same(last.t)&&last.t.same(redBefore)",s)
        loop=a.split("while(SystemClock.uptimeMillis()<titleDeadline)",1)[1].split("if(titleSha==null)",1)[0]
        self.assertNotIn("collectTitleCoordinates(",loop)
        self.assertNotIn(".probe(",loop)


if __name__=="__main__":
    unittest.main()

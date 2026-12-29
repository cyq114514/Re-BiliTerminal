"""Host tests for the exact pure-Java Android 11 diagnostic parser (not device evidence)."""
from pathlib import Path
import subprocess
import tempfile
import unittest

SOURCE = (Path(__file__).resolve().parents[2] /
          "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearReturnWindowFacts.java")


class HiwearReturnWindowProbeTest(unittest.TestCase):
    def test_strict_bound_identity_and_region_classification(self):
        # Compile the actual production-side test parser, not a rewritten Python model.
        parser = SOURCE.read_text(encoding="utf-8").replace("package com.RobinNotBad.BiliClient.ui;", "")
        harness = r'''
class ProbeHarness {
    static void need(boolean ok){if(!ok)throw new AssertionError();}
    static final String A=HiwearReturnWindowFacts.ACCOUNT,N=HiwearReturnWindowFacts.NOTICE;
    static String title(String id,String component){return "Window{"+id+" u0 "+component+"}";}
    static String wm(String title,String flags,String surface,String extra){
        return "WINDOW MANAGER WINDOWS (dumpsys window windows)\n"+
            "  Window #0 "+title+":\n"+
            "    mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION fmt=TRANSLUCENT\n"+
            "      fl="+flags+"}\n"+
            "    mViewVisibility=0x0 mHaveFrame=true mObscured=false\n"+
            "    mHasSurface="+surface+" isReadyForDisplay()=true mWindowRemovalAllowed=false\n"+
            "      mDrawState=HAS_DRAWN      mLastHidden=false\n"+extra+
            "    mForceSeamlesslyRotate=false seamlesslyRotate: pending=null finishedFrameNumber=0\n"+
            "  mCurrentFocus=unrelatedSecret\n";
    }
    static HiwearReturnWindowFacts.Wm parseWm(String component,String text){
        HiwearReturnWindowFacts.WmParser p=new HiwearReturnWindowFacts.WmParser(component);
        for(String s:text.split("\n",-1))p.line(s);
        return p.finish();
    }
    static String input(String id,String component,String flags,String region){
        return "      0: name='"+title(id,component)+"', displayId=0, portalToDisplayId=-1, paused=false, hasFocus=false, "+
            "hasWallpaper=false, visible=true, canReceiveKeys=true, flags=0x"+flags+", type=0x00000001, "+
            "frame=[0,0][384,384], globalScale=1.000000, windowScale=(1.000000,1.000000), touchableRegion="+region+
            ", inputFeatures=0x00000000, ownerPid=123, ownerUid=456, dispatchingTimeout=5000ms\n";
    }
    static String indexed(String rows){
        StringBuilder out=new StringBuilder();int i=0;
        for(String row:rows.split("\n"))if(!row.isEmpty())out.append(row.replaceFirst("^      0:","      "+(i++)+":")).append('\n');
        return out.toString();
    }
    static HiwearReturnWindowFacts.Input[] parseRaw(HiwearReturnWindowFacts.Wm a,HiwearReturnWindowFacts.Wm n,String rows,String end){
        HiwearReturnWindowFacts.InputParser p=new HiwearReturnWindowFacts.InputParser(a,n,100,100,200,200);
        String text="Input Dispatcher State:\n  TouchStatesByDisplay:\n    0: down=true\n      Windows:\n"+
                "        0: name='"+title("abcdef",A)+"', pointerIds=0x1, targetFlags=0x1\n"+
                "  Display: 0\n    Windows:\n"+rows+end;
        for(String s:text.split("\n",-1))p.line(s);
        return p.finish();
    }
    static HiwearReturnWindowFacts.Input[] parseInput(HiwearReturnWindowFacts.Wm a,HiwearReturnWindowFacts.Wm n,String rows){
        return parseRaw(a,n,indexed(rows),"  Monitors: <none>\n");
    }
    static String finding(boolean stable,HiwearReturnWindowFacts.Wm a,HiwearReturnWindowFacts.Wm n,
                          HiwearReturnWindowFacts.Wm old,HiwearReturnWindowFacts.Input[] i){
        return HiwearReturnWindowFacts.classify(stable,true,1,a,n,old,n,i[0],i[1]);
    }
    public static void main(String[] args){
        String ac=wm(title("abc123",A),"NOT_FOCUSABLE","true",""), nt=wm(title("456abc",N),"LAYOUT_IN_SCREEN","true","");
        HiwearReturnWindowFacts.Wm a=parseWm(A,ac),n=parseWm(N,nt);
        need(a.complete()&&n.complete()&&a.anim==0&&a.notTouchable==0);
        String active=input("abc123",A,"00000008","[0,0][384,384]"), notice=input("456abc",N,"00000000","[0,0][384,384]").replace("hasFocus=false","hasFocus=true");
        HiwearReturnWindowFacts.Input[] i=parseInput(a,n,active+notice);
        need(i[0].membership==1&&i[0].overlap==1&&i[1].complete());
        need(finding(true,a,n,a,i).equals("old-interactive-window"));
        need(finding(false,a,n,a,i).equals("unknown"));
        i=parseInput(a,n,active.replace("hasFocus=false","hasFocus=true")+notice);
        need(i[0].focused==1&&i[1].focused==1&&finding(true,a,n,a,i).equals("unknown"));
        HiwearReturnWindowFacts.Wm exit=parseWm(A,wm(title("abc123",A).replace("}"," EXITING}"),
                "NOT_TOUCHABLE","false","    mAnimatingExit=true mRemoveOnExit=true mDestroying=false mRemoved=false\n"));
        need(exit.relation(a)==1&&exit.anim==1&&exit.remove==1);
        i=parseInput(a,n,input("abc123",A,"00000010","<empty>")+notice);
        need(i[0].notTouchable==1&&i[0].empty==1&&finding(true,a,n,exit,i).equals("retiring-or-registry"));
        HiwearReturnWindowFacts.Wm absent=parseWm(A,"Bad window command, or no windows match: "+A+"\nUse -h for help.\n");
        i=parseInput(a,n,notice);
        need(absent.membership==0&&i[0].membership==0&&finding(true,a,n,absent,i).equals("stale-registry-suspected"));
        // A premature EOF, blank, malformed terminator or partially listed row
        // can never fabricate an absent old window.
        for(String ending:new String[]{"", "\n", " \n", "  Connections:\n", "  Monitors: unknown\n",
                "  Display: 1\n", "  Display: 0\n    Windows: <none>\n  Monitors: <none>\n"}){
            i=parseRaw(a,n,indexed(notice),ending);
            need(i[0].membership<0&&finding(true,a,n,absent,i).equals("unknown"));
        }
        i=parseRaw(a,n,indexed(notice).replace("      0:","      2:"),"  Monitors: <none>\n");
        need(i[0].membership<0);
        i=parseRaw(a,n,indexed(notice)+ "      1: name='unknown', truncated\n","  Monitors: <none>\n");
        need(i[0].membership<0);
        i=parseRaw(a,n,indexed(notice),"  Global monitors in display 0:\n");
        need(i[0].membership==0);
        i=parseRaw(a,n,indexed(notice),"  Display: 1\n    Windows: <none>\n  Gesture monitors in display 1:\n");
        need(i[0].membership==0);
        need(parseWm(A,"Bad window command, or no windows match: "+A+"\nUse -h for help.\nSECRET\n").membership<0);
        need(parseWm(A,ac+ac).membership==3);
        need(parseWm(A,ac.replace("NOT_FOCUSABLE","SECRET")).membership<0);
        need(parseWm(A,ac.replace("    mForceSeamlesslyRotate=", "    mAnimatingExit=UNKNOWN\n    mForceSeamlesslyRotate=")).membership<0);
        need(parseWm(A,ac.replace("abc123","def456")).relation(a)==2);
        need(!parseWm(A,ac.replace("    mHasSurface=true isReadyForDisplay()=true mWindowRemovalAllowed=false\n","")).complete());
        i=parseInput(a,n,active+active+notice);need(i[0].membership==3);
        i=parseInput(a,n,active.replace("abc123","def456")+notice);need(i[0].membership==2);
        i=parseInput(a,n,input("abc123",A,"00000008","[0,0][99,99]|[201,201][384,384]")+notice);
        need(i[0].overlap==0&&finding(true,a,n,a,i).equals("unknown"));
        i=parseInput(a,n,active.replace("visible=true","visible=SECRET")+notice);
        need(i[0].membership<0);
        need(!a.receipt(a).contains("abc123")&&!a.receipt(a).contains("SECRET"));
        System.out.println("strict Android 11 return-window parser controls passed");
    }
}
'''
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "ProbeHarness.java"
            # Java source-file mode launches the first top-level class.
            imports = parser[:parser.index("/**")]
            body = parser[parser.index("/**"):]
            source.write_text(imports + harness + body, encoding="utf-8")
            run = subprocess.run(["java", str(source)], capture_output=True, text=True, timeout=25)
            self.assertEqual(run.returncode, 0, run.stderr)
            self.assertEqual(run.stdout.strip(), "strict Android 11 return-window parser controls passed")


if __name__ == "__main__":
    unittest.main()

"""Run the exact test-only Java API29 recovery gate, including old-red-shaped negative controls."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
PKG="com.RobinNotBad.BiliClient.ui"
SOURCE=ROOT/"app/src/androidTest/java"/PKG.replace(".","/")
HARNESS="""package com.RobinNotBad.BiliClient.ui;
public final class SortRetirementContract {
    static int passes;
    static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);passes++;}
    static SortRetirementPolicy.Navigation nav(int sdk,int id,int layer,int type,int top,boolean active,
                                               boolean focused,boolean accessibility,int root,boolean system,
                                               boolean fresh,boolean inside) {
        return new SortRetirementPolicy.Navigation(sdk,1080,1920,420,id,type,layer,0,top,1080,1920,
                active,focused,accessibility,root,system,fresh,inside);
    }
    static SortRetirementPolicy.Navigation nav(int id,int layer){
        return nav(29,id,layer,3,1794,false,false,false,id,true,true,true);
    }
    static boolean stale(SortRetirementPolicy.Navigation before,SortRetirementPolicy.Navigation now,
                         int old,int host,int oldLayer,int hostLayer,int count,boolean local,boolean root,
                         boolean inactive,boolean absent,boolean bounds){
        return SortRetirementPolicy.stale29(before,now,old,host,oldLayer,hostLayer,count,
                local,root,inactive,absent,bounds);
    }
    static boolean recovered(SortRetirementPolicy.Navigation before,SortRetirementPolicy.Navigation now,
                             int old,int host,int layer,int count,boolean local,boolean root,boolean present){
        return SortRetirementPolicy.recovered29(before,now,old,host,layer,count,local,root,present,true);
    }
    public static void main(String[] ignored){
        SortRetirementPolicy.Navigation baseline=nav(2,1),actual=nav(2,2),retired=nav(2,1);
        check(SortRetirementPolicy.knownBefore(baseline,176,0,2,true),"valid actual pre-Back");
        check(!SortRetirementPolicy.knownBefore(baseline,176,0,3,true),"extra before");
        check(!SortRetirementPolicy.knownBefore(baseline,176,0,2,false),"unowned before");
        check(!SortRetirementPolicy.knownBefore(baseline,2,0,2,true),"duplicate before ID");
        check(!SortRetirementPolicy.knownBefore(baseline,Integer.MAX_VALUE,0,2,true),"undefined owner before");
        check(!SortRetirementPolicy.knownBefore(baseline,176,-1,2,true),"undefined owner layer before");
        check(!SortRetirementPolicy.knownBefore(nav(2,Integer.MAX_VALUE),176,0,2,true),"undefined navigation layer before");
        check(stale(baseline,actual,176,175,1,0,3,true,true,true,true,true),"strict known three-window old-red shape");
        check(!stale(null,actual,176,175,1,0,3,true,true,true,true,true),"no same-cycle baseline");
        check(!stale(baseline,actual,176,175,1,0,3,true,true,true,false,true),"old root present or not observed null");
        check(!stale(baseline,actual,176,175,1,0,3,false,true,true,true,true),"wrong local/decor/token");
        check(!stale(baseline,actual,176,175,1,0,3,true,false,true,true,true),"foreign/invisible/stale root");
        check(!stale(baseline,actual,176,175,1,0,3,true,true,false,true,true),"active old");
        check(!stale(baseline,actual,176,175,1,0,3,true,true,true,true,false),"wrong old full bounds");
        check(!stale(baseline,actual,176,175,1,0,4,true,true,true,true,true),"extra unknown window");
        check(!stale(baseline,actual,176,175,1,0,2,true,true,true,true,true),"missing strip");
        check(!stale(baseline,actual,176,176,1,0,3,true,true,true,true,true),"same old/host ID");
        check(!stale(baseline,actual,2,175,1,0,3,true,true,true,true,true),"old equals strip");
        check(!stale(baseline,actual,176,2,1,0,3,true,true,true,true,true),"host equals strip");
        check(!stale(baseline,actual,Integer.MAX_VALUE,175,1,0,3,true,true,true,true,true),"undefined old");
        check(!stale(baseline,actual,176,Integer.MAX_VALUE,1,0,3,true,true,true,true,true),"undefined host");
        check(!stale(baseline,actual,176,175,0,1,3,true,true,true,true,true),"old layer behind host");
        check(!stale(baseline,actual,176,175,1,-1,3,true,true,true,true,true),"undefined host layer");
        check(!stale(baseline,actual,176,175,-1,-2,3,true,true,true,true,true),"undefined old layer");
        check(!stale(baseline,nav(2,Integer.MAX_VALUE),176,175,1,0,3,true,true,true,true,true),"undefined nav layer");
        SortRetirementPolicy.Navigation[] wrong={
            nav(28,2,2,3,1794,false,false,false,2,true,true,true),
            nav(30,2,2,3,1794,false,false,false,2,true,true,true),
            nav(29,Integer.MAX_VALUE,2,3,1794,false,false,false,Integer.MAX_VALUE,true,true,true),
            nav(29,2,2,1,1794,false,false,false,2,true,true,true),
            nav(29,2,2,3,1700,false,false,false,2,true,true,true),
            nav(29,2,2,3,1794,true,false,false,2,true,true,true),
            nav(29,2,2,3,1794,false,true,false,2,true,true,true),
            nav(29,2,2,3,1794,false,false,true,2,true,true,true),
            nav(29,2,2,3,1794,false,false,false,3,true,true,true),
            nav(29,2,2,3,1794,false,false,false,2,false,true,true),
            nav(29,2,2,3,1794,false,false,false,2,true,false,true),
            nav(29,2,2,3,1794,false,false,false,2,true,true,false),
            nav(3,2),nav(2,0)
        };
        for(SortRetirementPolicy.Navigation bad:wrong)
            check(!stale(baseline,bad,176,175,1,0,3,true,true,true,true,true),"unknown/foreign/changed/bad strip");
        check(!SortRetirementPolicy.standard29(29,240,240,420),"wrong profile");
        check(!SortRetirementPolicy.standard29(29,1080,1920,160),"wrong physical density");
        check(SortRetirementPolicy.canRefresh("exact","exact",false,6999,7000),"two identical within deadline");
        check(!SortRetirementPolicy.canRefresh(null,"exact",false,6999,7000),"no first observation");
        check(!SortRetirementPolicy.canRefresh("a","b",false,6999,7000),"different observations");
        check(!SortRetirementPolicy.canRefresh("exact","exact",true,6999,7000),"no second refresh");
        check(!SortRetirementPolicy.canRefresh("exact","exact",false,7000,7000),"no deadline extension");
        check(recovered(baseline,retired,176,175,0,2,true,true,false),"real absent old with exact owner and same strip");
        check(!recovered(baseline,retired,176,175,0,2,true,true,true),"old still present after refresh");
        check(!recovered(baseline,retired,176,175,0,3,true,true,false),"unknown extra after refresh");
        check(!recovered(baseline,retired,176,175,0,2,false,true,false),"current decor/token lost");
        check(!recovered(baseline,retired,176,175,0,2,true,false,false),"current visible active root lost");
        check(!recovered(baseline,nav(3,1),176,175,0,2,true,true,false),"strip changed after refresh");
        check(!recovered(baseline,retired,176,Integer.MAX_VALUE,0,2,true,true,false),"undefined host after refresh");
        check(!recovered(baseline,retired,176,175,-1,2,true,true,false),"undefined host layer after refresh");
        check(!recovered(baseline,nav(2,Integer.MAX_VALUE),176,175,0,2,true,true,false),"undefined nav layer after refresh");
        check(!SortRetirementPolicy.recovered29(baseline,retired,176,175,0,2,true,true,false,false),"not full host after refresh");
        Object activity=new Object(),decor=new Object(),token=new Object();
        check(SortRetirementPolicy.sameAuthorizedHost(activity,decor,token,175,activity,decor,token,175),"same frozen host");
        check(!SortRetirementPolicy.sameAuthorizedHost(activity,decor,token,175,new Object(),decor,token,175),"replaced activity");
        check(!SortRetirementPolicy.sameAuthorizedHost(activity,decor,token,175,activity,new Object(),token,175),"replaced decor");
        check(!SortRetirementPolicy.sameAuthorizedHost(activity,decor,token,175,activity,decor,new Object(),175),"replaced token");
        check(!SortRetirementPolicy.sameAuthorizedHost(activity,decor,token,175,activity,decor,token,177),"replaced window ID");
        check(!SortRetirementPolicy.sameAuthorizedHost(activity,decor,token,Integer.MAX_VALUE,
                activity,decor,token,Integer.MAX_VALUE),"undefined frozen window ID");
        check(!SortRetirementPolicy.sameAuthorizedHost(activity,decor,null,175,activity,decor,null,175),"absent frozen token");
        check(!SortRetirementPolicy.observedReplacement(activity,decor,token,175,activity,decor,token,175),"same observed host");
        check(!SortRetirementPolicy.observedReplacement(activity,decor,token,175,null,null,null,-1),"unknown not replacement");
        check(!SortRetirementPolicy.observedReplacement(activity,decor,token,175,activity,decor,token,-1),"temporary focus loss");
        check(!SortRetirementPolicy.observedReplacement(activity,decor,token,175,null,null,null,Integer.MAX_VALUE),"undefined not replacement");
        check(SortRetirementPolicy.observedReplacement(activity,decor,token,175,new Object(),null,null,-1),"positive activity replacement terminal");
        check(SortRetirementPolicy.observedReplacement(activity,decor,token,175,activity,new Object(),null,-1),"positive decor replacement terminal");
        check(SortRetirementPolicy.observedReplacement(activity,decor,token,175,activity,decor,new Object(),-1),"positive token replacement terminal");
        check(SortRetirementPolicy.observedReplacement(activity,decor,token,175,null,null,null,177),"positive window replacement terminal");
        check(SortRetirementPolicy.observedReplacement(activity,decor,null,175,null,null,null,-1),"invalid authorization closes");
        System.out.println("actual Java policy cases="+passes);
    }
}
"""

class SortRetirementPolicyTest(unittest.TestCase):
    def test_real_java_gate_and_negative_controls(self):
        with tempfile.TemporaryDirectory() as tmp:
            harness=Path(tmp)/"SortRetirementContract.java"
            harness.write_text(HARNESS)
            javac=shutil.which("javac")
            compiler=[javac] if javac else ["java","-m","jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compiler+["-d",tmp,str(SOURCE/"SortRetirementPolicy.java"),str(harness)],check=True,timeout=30)
            result=subprocess.run(["java","-cp",tmp,PKG+".SortRetirementContract"],
                                  check=True,timeout=10,text=True,capture_output=True)
            self.assertIn("actual Java policy cases=72",result.stdout)

    def test_existing_retirement_gate_still_required(self):
        text=(SOURCE/"PlayerMoreSortTouch.java").read_text()
        self.assertIn("if(exact&&visible&&!oldPresent&&!requireRecovered29)witnessed=expected",text)
        self.assertIn("SortRetirementPolicy.recovered29(",text)
        self.assertIn("old.bounds.equals(screen(next))",text)
        self.assertIn("oldRoot=retired.getRoot()",text)
        self.assertIn("boolean rootAbsent=oldRoot==null",text)
        self.assertIn("},7000,\"known previous sort Activity/window did not fully retire\"",text)
        self.assertIn("prior.navigation=InteractiveWindows21.captureNavigation(inst,old,prior.id)",text)
        self.assertIn("if(refresh29&&SystemClock.uptimeMillis()>=deadline)return false",text)
        self.assertIn("previousHostDecor[0]==hostDecor[0]&&previousHostToken[0]==hostToken[0]",text)
        self.assertIn("authorizedActivity[0]=next;authorizedDecor[0]=hostDecor[0]",text)
        self.assertIn("authorizedToken[0]=hostToken[0];authorizedWindow[0]=expected",text)
        self.assertGreaterEqual(text.count("SortRetirementPolicy.sameAuthorizedHost(authorizedActivity[0]"),2)
        self.assertIn("verifiedWindow!=authorizedWindow[0]",text)
        self.assertEqual(text.count("SortRetirementPolicy.observedReplacement(authorizedActivity[0],"),2)
        self.assertIn("seenResumed[0]=pages.resumed.get()",text)
        self.assertIn("authorizedWindow[0],seenResumed[0]",text)
        self.assertIn('throw new AssertionError("authorized sort-return host replaced after observer rebind")',text)
        self.assertIn('throw new AssertionError("authorized sort-return host replaced during final observer proof")',text)
        self.assertIn("postRebindFullBounds",text)

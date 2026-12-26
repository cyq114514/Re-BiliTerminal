"""Actual pure Java debug-probe guard; no Android/credentials/permission actions on host."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
PKG="com.RobinNotBad.BiliClient.activity.music"
BASE=ROOT/"app/src/androidTest/java"/PKG.replace(".","/")
HARNESS="""package com.RobinNotBad.BiliClient.activity.music;
public final class WarningProbeContract {
    static int count;
    static void c(boolean b,String label){if(!b)throw new AssertionError(label);count++;}
    static boolean warning(int own,int root,boolean focus,boolean registry,boolean title,boolean message,
                           boolean button,boolean same,boolean used,long now,long deadline){
        return Api28WarningProbePolicy.warning(own,root,focus,registry,title,message,button,same,used,now,deadline);
    }
    public static void main(String[] x){
        String target=Api28WarningProbePolicy.TARGET;
        c(Api28WarningProbePolicy.scope(28,target,true,"ranchu",true),"exact round API28 debug AVD");
        c(!Api28WarningProbePolicy.scope(28,target,false,"ranchu",true),"release");
        c(!Api28WarningProbePolicy.scope(28,"foreign",true,"ranchu",true),"foreign package");
        c(!Api28WarningProbePolicy.scope(28,target,true,"phone",true),"real device");
        c(!Api28WarningProbePolicy.scope(28,target,true,"ranchu",false),"square untouched");
        c(!Api28WarningProbePolicy.scope(19,target,true,"goldfish",true),"API19 untouched");
        c(!Api28WarningProbePolicy.scope(21,target,true,"ranchu",true),"API21 untouched");
        c(Api28WarningProbePolicy.geometry(240,240,160,160,160,160),"native probe");
        c(Api28WarningProbePolicy.geometry(240,240,160,288,288,288),"actual subject 1.8");
        c(!Api28WarningProbePolicy.geometry(240,240,160,160,160,288),"no substitute normal density subject");
        c(!Api28WarningProbePolicy.geometry(240,240,288,288,288,288),"physical DPI altered");
        c(!Api28WarningProbePolicy.geometry(1080,1920,160,160,160,160),"viewport altered");
        c(!Api28WarningProbePolicy.geometry(240,240,160,160,288,160),"resource config mismatch");
        c(Api28WarningProbePolicy.exactMessage(Api28WarningProbePolicy.MESSAGE),"actual full AOSP message");
        c(!Api28WarningProbePolicy.exactMessage("Detected problems with API compatibility"),"truncated message");
        c(!Api28WarningProbePolicy.exactMessage("Detected problems with app native libraries"),"native linker warning");
        c(!Api28WarningProbePolicy.exactMessage("Re: BiliTerminal"),"app title alone");
        c(!Api28WarningProbePolicy.exactMessage(null),"unknown root");
        c(Api28WarningProbePolicy.exactLabel("Re: BiliTerminal","Re: BiliTerminal"),"exact title");
        c(!Api28WarningProbePolicy.exactLabel("Re:","Re: BiliTerminal"),"title truncated");
        c(Api28WarningProbePolicy.exactOk("OK","OK"),"visible localized OK");
        c(Api28WarningProbePolicy.exactOk("确定","确定"),"localized exact OK");
        c(!Api28WarningProbePolicy.exactOk("Allow","OK"),"permission button");
        c(!Api28WarningProbePolicy.exactOk("OK","确定"),"wrong locale");
        c(Api28WarningProbePolicy.registry(12,13,13,1,1,1,1,1,2,true,true,true,true),"known exact dialog");
        c(!Api28WarningProbePolicy.registry(12,13,14,1,1,1,1,1,2,true,true,true,true),"stale actual registry ID");
        c(!Api28WarningProbePolicy.registry(12,13,13,2,1,1,1,1,2,true,true,true,true),"foreign input method");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,2,1,1,1,2,true,true,true,true),"multiple active");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,1,2,1,1,2,true,true,true,true),"multiple focused");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,1,1,0,1,2,true,true,true,true),"no actual root match");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,1,1,1,1,2,true,false,true,true),"unknown/foreign window");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,1,1,1,1,2,true,true,false,true),"foreign/stale root");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,1,1,1,1,2,true,true,true,false),"clipped root/unknown bounds");
        c(!Api28WarningProbePolicy.registry(Integer.MAX_VALUE,13,13,1,1,1,1,1,2,true,true,true,true),"undefined probe");
        c(!Api28WarningProbePolicy.registry(12,Integer.MAX_VALUE,Integer.MAX_VALUE,1,1,1,1,1,2,true,true,true,true),"undefined dialog");
        c(Api28WarningProbePolicy.registry(12,12,12,1,1,1,1,1,1,true,true,true,true),"exact own sole window");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,1,1,1,0,1,false,true,true,true),"missing underlying actual probe");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,1,1,1,2,3,true,true,true,true),"duplicate probe ID");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,1,1,1,1,2,false,true,true,true),"underlying wrong bounds/type/focus");
        c(!Api28WarningProbePolicy.registry(12,13,13,1,1,1,1,1,3,true,true,true,true),"unknown extra window");
        c(Api28WarningProbePolicy.sameObservedModal(-1,13,false),"first distinct actual modal");
        c(Api28WarningProbePolicy.sameObservedModal(13,13,false),"same modal may finish exact layout");
        c(!Api28WarningProbePolicy.sameObservedModal(13,14,false),"different modal terminal");
        c(!Api28WarningProbePolicy.sameObservedModal(-1,13,true),"foreign modal terminal");
        c(!Api28WarningProbePolicy.sameObservedModal(-1,Integer.MAX_VALUE,false),"undefined not positive modal");
        c(Api28WarningProbePolicy.modalResolved(-1,-1,false),"NOT_PRESENT no observed modal");
        c(Api28WarningProbePolicy.modalResolved(13,13,true),"actual exact ACK");
        c(!Api28WarningProbePolicy.modalResolved(13,-1,false),"unknown disappeared not NOT_PRESENT");
        c(!Api28WarningProbePolicy.modalResolved(13,14,true),"different acknowledged modal");
        c(!Api28WarningProbePolicy.modalResolved(13,13,false),"not acknowledged");

        c(warning(12,13,false,true,true,true,true,true,false,1,4500),"genuine exact warning before deadline");
        c(!warning(12,12,false,true,true,true,true,true,false,1,4500),"app root not modal");
        c(!warning(12,13,true,true,true,true,true,true,false,1,4500),"own focus");
        c(!warning(12,13,false,false,true,true,true,true,false,1,4500),"unknown registry");
        c(!warning(12,13,false,true,false,true,true,true,false,1,4500),"wrong title");
        c(!warning(12,13,false,true,true,false,true,true,false,1,4500),"exact body absent");
        c(!warning(12,13,false,true,true,true,false,true,false,1,4500),"duplicate/hidden/disabled button");
        c(!warning(12,13,false,true,true,true,true,false,false,1,4500),"replaced Activity/decor/token");
        c(!warning(12,13,false,true,true,true,true,true,true,1,4500),"no second action");
        c(!warning(12,13,false,true,true,true,true,true,false,4500,4500),"deadline");
        c(Api28WarningProbePolicy.settled(12,12,true,true,true,true),"actual own probe returned");
        c(!Api28WarningProbePolicy.settled(12,13,true,true,true,true),"dialog still active");
        c(!Api28WarningProbePolicy.settled(12,12,false,true,true,true),"focus absent");
        c(!Api28WarningProbePolicy.settled(12,12,true,false,true,true),"missing root");
        c(!Api28WarningProbePolicy.settled(12,12,true,true,false,true),"missing own marker");
        c(!Api28WarningProbePolicy.settled(12,12,true,true,true,false),"old dialog still present");
        c(Api28WarningProbePolicy.retired(12,13,true,true,true,true),"actual probe and dialog gone");
        c(Api28WarningProbePolicy.retired(12,-1,true,true,true,true),"no-warning probe gone");
        c(!Api28WarningProbePolicy.retired(12,13,false,true,true,true),"not destroyed");
        c(!Api28WarningProbePolicy.retired(12,13,true,false,true,true),"decor still attached");
        c(!Api28WarningProbePolicy.retired(12,13,true,true,false,true),"registry unknown");
        c(!Api28WarningProbePolicy.retired(12,13,true,true,true,false),"old ID still registered");
        c(!Api28WarningProbePolicy.retired(12,12,true,true,true,true),"same old/dialog ID");
        Object probe=new Object(),subject=new Object();
        c(Api28WarningProbePolicy.target(100,100,probe,subject,true,true,true),"actual new subject same PID");
        c(!Api28WarningProbePolicy.target(100,101,probe,subject,true,true,true),"PID replaced");
        c(!Api28WarningProbePolicy.target(100,100,probe,probe,true,true,true),"probe substitute not subject");
        c(!Api28WarningProbePolicy.target(100,100,probe,subject,false,true,true),"prior not retired");
        c(!Api28WarningProbePolicy.target(100,100,probe,subject,true,false,true),"wrong target density/geometry");
        c(!Api28WarningProbePolicy.target(100,100,probe,subject,true,true,false),"fixture prefs changed");
        System.out.println("actual Java probe controls="+count);
    }
}
"""

class Api28WarningProbeTest(unittest.TestCase):
    def test_real_java_policy(self):
        with tempfile.TemporaryDirectory() as tmp:
            harness=Path(tmp)/"WarningProbeContract.java";harness.write_text(HARNESS)
            javac=shutil.which("javac")
            compile_cmd=[javac] if javac else ["java","-m","jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compile_cmd+["-d",tmp,str(BASE/"Api28WarningProbePolicy.java"),str(harness)],check=True,timeout=30)
            result=subprocess.run(["java","-cp",tmp,PKG+".WarningProbeContract"],check=True,timeout=10,text=True,capture_output=True)
            self.assertIn("actual Java probe controls=79",result.stdout)

    def test_inert_preprobe_and_existing_actual_gates(self):
        probe=(BASE/"Api28MusicWarningProbe.java").read_text()
        subject=(BASE/"MusicDeviceAcceptance.java").read_text()
        runner=(ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/service/LegacyIjkPlaybackTest.java").read_text()
        self.assertIn("class ProbeActivity extends AppCompatActivity",probe)
        self.assertNotIn("SharedPreferences",probe)
        self.assertNotIn("MockWebServer",probe)
        self.assertNotIn("executeShellCommand",probe)
        self.assertNotIn("setHiddenApi",probe)
        self.assertEqual(probe.count(".performAction(AccessibilityNodeInfo.ACTION_CLICK)"),1)
        self.assertIn("first.local.same(second.local)",probe)
        self.assertIn("confirmClick(inst,owner,resumed,second)",probe)
        self.assertIn("buttons.size()!=1||prior.button==null",probe)
        self.assertIn("!b.equals(prior.button)",probe)
        self.assertIn("first.button.equals(second.button)",probe)
        self.assertIn("listed.equals(o.local.decorBounds)",probe)
        self.assertIn("listed.equals(current.decorBounds)",probe)
        self.assertIn("Api28WarningProbePolicy.modalResolved(seenModal,dialog,attempted)",probe)
        self.assertIn("AccessibilityNodeInfo freshButton=AccessibilityNodeInfo.obtain(b)",probe)
        self.assertIn("probePrior.equals(probePrefs.getAll())",subject)
        self.assertGreater(subject.index("java.util.Map<String,?> prior=prefs.getAll()"),subject.index("slot.getAndSet"))
        self.assertLess(subject.index("WarningProbe28.run(inst)"), subject.index("new MockWebServer()"))
        self.assertIn('putFloat("dpi", 1.8f)',subject)
        self.assertIn("AudioGainDeviceChecks.run(inst,round,prefs,ctx)",subject.replace(" ",""))
        self.assertIn('Build.VERSION.SDK_INT!=28||!"round".equals(arguments.getString("musicFixture"))',runner)

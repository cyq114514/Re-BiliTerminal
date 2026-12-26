"""Exact-source host negatives for H real failures; these are not Android runs."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
VISUAL=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountVisualEvidence.java"
OFFLINE=VISUAL.with_name("OfflineFeedDeviceEvidence.java")
CONSENT=ROOT/"app/src/main/java/com/RobinNotBad/BiliClient/hiwear/HiwearConsentCheckBox.java"
CONTRACT=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/hiwear/HiwearAccountUiContract.java"


def extract(path,begin,end):
    return path.read_text().split(begin,1)[1].split(end,1)[0]


def java(name,source):
    with tempfile.TemporaryDirectory() as temp:
        path=Path(temp)/(name+".java")
        path.write_text(source)
        subprocess.run(["java",str(path)],check=True,timeout=30)


class HiwearIProofTest(unittest.TestCase):
    def test_actual_physical_circle_not_resource_clamped_window(self):
        method=extract(VISUAL,"// BEGIN HIWEAR PHYSICAL GLYPH GEOMETRY (host-tested exact source)",
                       "// END HIWEAR PHYSICAL GLYPH GEOMETRY")
        java("PhysicalGlyph", """
        class PhysicalGlyph{
          // Narrow stub matching ScreenProfile.of's explicit arguments/round
          // flag/radius contract. The tested selection and mask are exact source.
          static class ScreenProfile {
            static final int MODE_ROUND=1,MODE_SQUARE=2;
            static class Profile {int widthPx,heightPx,radius;boolean deviceRound,roundUi;}
            static Profile of(int w,int h,float density,boolean nativeRound,int mode,boolean enabled){
              Profile p=new Profile();p.widthPx=w;p.heightPx=h;p.radius=Math.min(w,h)/2;
              p.deviceRound=nativeRound;p.roundUi=enabled&&mode==MODE_ROUND;return p;
            }
          }
          METHOD
          static void need(boolean b){if(!b)throw new AssertionError();}
          static boolean within(int x,int y,int l,int t,int r,int b){return x>=l&&x<r&&y>=t&&y<b;}
          public static void main(String[] args){
            // H exact API29 real ink and display. Resource/window height 1794
            // gives an incorrectly shifted circle origin for compositor pixels.
            ScreenProfile.Profile p=physicalProofProfile(1080,1920,4.725f,false,true);
            need(p.widthPx==1080&&p.heightPx==1920&&p.radius==540&&p.roundUi&&!p.deviceRound);
            boolean oldRejects=false;
            for(int x:new int[]{324,755})for(int y:new int[]{1371,1431}){
               oldRejects|=!physicalInkInside(1080,1794,false,true,x,y);
               need(physicalInkInside(1080,1920,false,true,x,y)&&within(x,y,0,169,1080,1794));
            }
            need(oldRejects);
            need(!physicalInkInside(1080,1920,false,true,755,1490)); // genuinely outside real circle
            need(physicalInkInside(1080,1920,false,false,540,100)&&!within(540,100,0,169,1080,1794));
            ScreenProfile.Profile nativeSquare=physicalProofProfile(384,384,3.6f,true,false);
            need(nativeSquare.deviceRound&&nativeSquare.roundUi);
            need(!physicalInkInside(384,384,true,false,4,4)&&physicalInkInside(384,384,true,false,192,192));
            need(physicalInkInside(384,384,false,false,4,4));
            need(!physicalInkInside(384,384,false,false,384,1));
          }
        }""".replace("METHOD",method))
        source=OFFLINE.read_text()
        self.assertIn("requireAll,ScreenProfile.current(a)",source)
        self.assertIn("true,physical",source)
        self.assertIn("sx,sy,profile):null",source)
        self.assertIn("surface.proofProfile(t.getResources().getDisplayMetrics().density)",VISUAL.read_text())

    def test_window_path_never_accepts_ime_or_unknown_overlap(self):
        method=extract(VISUAL,"// BEGIN HIWEAR WINDOW PATH (host-tested exact source)","// END HIWEAR WINDOW PATH")
        java("OwnedWindowPath","""
        class OwnedWindowPath{
          METHOD
          static void need(boolean b){if(!b)throw new AssertionError();}
          public static void main(String[] args){
            need(windowPathClear(4,4,true,false,true,true));
            need(!windowPathClear(4,4,true,false,false,true));
            need(!windowPathClear(4,7,false,true,true,true)); // H Write words
            need(!windowPathClear(4,3,false,true,true,false)); // IME still exists
            need(!windowPathClear(4,5,false,false,true,true));
            need(!windowPathClear(4,4,false,false,true,true));
            need(!windowPathClear(4,5,false,false,false,false));
            need(windowPathClear(4,5,false,false,true,false));
            need(windowPathClear(4,3,false,false,true,true));
            need(hiddenResultAccepted(true,1)&&hiddenResultAccepted(true,3));
            need(!hiddenResultAccepted(false,1)&&!hiddenResultAccepted(true,0)&&
                 !hiddenResultAccepted(true,2)&&!hiddenResultAccepted(true,-1));
          }
        }""".replace("METHOD",method))
        source=VISUAL.read_text()
        self.assertIn("if(!lateHide&&observed.ime",source)
        self.assertIn("edit.getWindowToken()==lastEditorToken",source)
        self.assertIn("now.same(after)&&fresh.clear",source)
        self.assertIn("clearPointerNow(a,owner,strokePath)",source)
        self.assertIn("score[0]>=.45&&score[1]>=20",source)
        self.assertNotIn("catch(SecurityException",source)

    def test_actual_consent_width_preserves_font_and_wide_controls(self):
        method=extract(CONSENT,"// BEGIN HIWEAR CONSENT WIDTH (host-tested exact source)","// END HIWEAR CONSENT WIDTH")
        java("ConsentWidth","""
        class ConsentWidth{
          METHOD
          static void need(boolean b){if(!b)throw new AssertionError();}
          public static void main(String[] args){
            // H measured 208/226px rows and same 116px leading overhead.
            need(compactNeeded(208,116,172f)&&compactNeeded(226,116,172f));
            need(compactIndicatorWidth(208,24)==34&&compactIndicatorWidth(226,24)==37);
            need(208-compactIndicatorWidth(208,24)>=172&&226-compactIndicatorWidth(226,24)>=172);
            need(!compactNeeded(736,116,172f)&&!compactNeeded(152,44,88f));
            need(!compactNeeded(208,36,172f)&&!compactNeeded(0,116,172f));
            need(!compactNeeded(208,-1,172f)&&!compactNeeded(208,116,Float.NaN));
            need(compactIndicatorWidth(208,200)==41&&compactIndicatorWidth(0,24)==0);
          }
        }""".replace("METHOD",method))
        source=CONSENT.read_text()
        self.assertIn("extends MaterialCheckBox",source)
        self.assertNotIn("setTextSize",source)
        self.assertIn("setButtonDrawable(ordinaryButton);setButtonIconDrawable(ordinaryIcon)",source)
        self.assertIn("state_checked",source)
        actual=VISUAL.read_text()
        self.assertIn("node.isCheckable()&&node.isChecked()==box.isChecked()",actual)
        self.assertIn("native compact tick mask follows actual checked state",actual)
        self.assertIn("now.indicator.painted(frame)",actual)

    def test_sd_preflight_rejects_false_zero_and_non_disposable(self):
        script=ROOT/"scripts/legacy-resources/device.sh"
        source=script.read_text()
        function=extract(script,"# BEGIN HIWEAR DISPOSABLE STORAGE PREFLIGHT","# END HIWEAR DISPOSABLE STORAGE PREFLIGHT")
        self.assertIn('mksdcard 128M "$sd_image"',source)
        self.assertIn('args+=(-sdcard "$sd_image")',source)
        self.assertLess(source.index("ci-isolate-emulator.sh"),source.index("until legacy_sd_guest_ready"))
        self.assertLess(source.index("until legacy_sd_guest_ready"),source.index("adb install -t"))
        with tempfile.TemporaryDirectory() as t:
            path=Path(t); adb=path/"adb"
            # Exact status from an intentionally fake host test. No Android claim.
            adb.write_text("""#!/usr/bin/env bash
case "$*" in
  get-serialno) printf '%s\n' "${FIXTURE_SERIAL:-emulator-5554}";;
  'shell getprop ro.kernel.qemu') printf '%s\n' "${FIXTURE_QEMU:-1}";;
  'shell getprop ro.build.version.sdk') printf '%s\n' "${FIXTURE_API:-19}";;
  shell*) printf '%s\n' "${FIXTURE_RESULT:-LEGACY_DISPOSABLE_SD_WRITE_READ_CLEANUP}";;
  *) exit 97;;
esac
""")
            adb.chmod(0o755)
            env={**os.environ,"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted",
                 "ANDROID_SERIAL":"emulator-5554","API":"19","PATH":str(path)+":"+os.environ["PATH"]}
            def run(**changes):
                return subprocess.run(["bash","-c","set -euo pipefail\n"+function+"\nlegacy_sd_guest_ready"],
                                      env={**env,**changes},capture_output=True,timeout=12).returncode
            self.assertEqual(run(),0)
            self.assertEqual(run(API="21",FIXTURE_API="21"),0)
            for changes in ({"FIXTURE_RESULT":"remote write failed despite status 0"},
                            {"FIXTURE_SERIAL":"unrelated-serial"},{"FIXTURE_QEMU":"0"},
                            {"FIXTURE_API":"21"},{"API":"28"},{"GITHUB_ACTIONS":"false"},
                            {"RUNNER_ENVIRONMENT":"self-hosted"}):
                self.assertNotEqual(run(**changes),0,changes)
            # Check the remote command boundary; the mock does not claim a
            # mounted Android filesystem or execute the real guest script.
            command=function.split("adb shell '",1)[1].split("' </dev/null",1)[0]
            self.assertIn("trap",command)
            self.assertIn('printf RE_BILI_SD_FIXTURE > "$probe"',command)
            self.assertIn('rm "$probe" && [ ! -e "$probe" ]',command)
        actual=CONTRACT.read_text()
        self.assertIn("android.os.Environment.MEDIA_MOUNTED.equals(state)",actual)
        self.assertIn("actual app UID external storage readback",actual)
        self.assertIn("marker.delete()&&!marker.exists()",actual)

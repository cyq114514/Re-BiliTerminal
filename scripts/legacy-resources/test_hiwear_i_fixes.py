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
            need(ownImeRouteWitness(true,1,true,true,true,false));
            need(!ownImeRouteWitness(true,0,true,true,true,false)); // own id absent
            need(!ownImeRouteWitness(true,1,true,true,true,true)); // foreign active/focused application
            need(!ownImeRouteWitness(true,1,true,true,false,false)); // stale own root
            need(!ownImeRouteWitness(false,1,true,true,true,false)); // unknown/duplicate registry
            need(!ownImeRouteWitness(true,1,false,true,true,false)); // foreign/system type
            need(!ownImeRouteWitness(true,1,true,false,true,false)); // undefined bounds
            need(hiddenResultAccepted(true,1)&&hiddenResultAccepted(true,3));
            need(!hiddenResultAccepted(false,1)&&!hiddenResultAccepted(true,0)&&
                 !hiddenResultAccepted(true,2)&&!hiddenResultAccepted(true,-1));
            ImeHideTransition wait=new ImeHideTransition(true,true,"3");
            // Exact I API30: RESULT_HIDDEN arrived before the same IME3
            // disappeared from the registry. It must NOT cause a second hide.
            need(!wait.observe(true,true,"3",true,-1,true,0));
            need(!wait.observe(true,true,"3",true,3,true,137));
            need(wait.acceptedResult==3);
            need(!wait.observe(true,true,"3",true,3,true,500));
            need(!wait.observe(true,false,"",true,3,false,600));
            need(!wait.observe(true,false,"",true,3,false,720));
            need(!wait.observe(true,true,"3",true,3,true,840)); // actual absent -> reappeared
            need(wait.observe(true,true,"3",true,3,true,960));
            need(!wait.observe(true,true,"3",false,-1,true,1080));
            need(wait.acceptedResult==3); // preserve original accepted result
            ImeHideTransition registryLag=new ImeHideTransition(true,false,"");
            need(!registryLag.observe(true,true,"3",true,-1,true,0));
            need(!registryLag.observe(true,true,"3",true,3,true,120));
            need(!registryLag.observe(true,true,"3",true,3,true,600));
            need(!registryLag.observe(true,true,"3",true,3,true,800)); // now accepted same id, never a late duplicate
            ImeHideTransition changed=new ImeHideTransition(true,true,"3,4");
            need(!changed.observe(true,true,"3",true,3,true,0));
            need(!changed.observe(true,true,"3",true,3,true,400)); // removal is not new
            need(!changed.observe(true,true,"5",true,3,true,450));
            need(changed.observe(true,true,"5",true,3,true,560));
            ImeHideTransition unknown=new ImeHideTransition(false,false,"");
            need(!unknown.observe(false,false,"",false,-1,true,0));
            need(!unknown.observe(true,true,"7",false,-1,true,200));
            need(!unknown.observe(true,true,"7",false,-1,true,400)); // no actual prior
            ImeHideTransition foreign=new ImeHideTransition(true,false,"");
            need(!foreign.observe(true,true,"9",false,-1,false,0));
            need(!foreign.observe(true,true,"9",false,-1,false,400));
            need(!foreign.observe(false,true,"9",false,-1,true,800));
            ImeHideTransition late=new ImeHideTransition(true,false,"");
            need(!late.observe(true,true,"8",false,-1,true,0));
            need(late.observe(true,true,"8",false,-1,true,120));
            need(!late.observe(true,false,"",true,3,true,240)&&late.acceptedResult==3);
          }
        }""".replace("METHOD",method))
        source=VISUAL.read_text()
        self.assertIn("if(genuineLate)",source)
        self.assertIn("observed.known&&observed.ownImeRoute",source)
        self.assertIn("observed.ime&&observed.ownImeRoute&&sameEditor",source)
        self.assertIn("foreignApplicationActive=true",source)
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
        self.assertIn("now.indicator.painted(frame,iconDiagnostic)",actual)

    def test_native_compact_tinted_alpha_geometry_and_negative_icons(self):
        method=extract(VISUAL,"// BEGIN HIWEAR COMPACT INDICATOR COVERAGE (host-tested exact source)",
                       "// END HIWEAR COMPACT INDICATOR COVERAGE")
        java("CompactIndicatorCoverage","""
        class CompactIndicatorCoverage{
          METHOD
          static void need(boolean b){if(!b)throw new AssertionError();}
          public static void main(String[] args){
            int w=37,h=37;
            int[] raw=new int[w*h],pixels=new int[w*h];
            for(int y=5;y<=31;y++)for(int x=5;x<=31;x++){
              if(x<=7||x>=29||y<=7||y>=29){raw[y*w+x]=120;pixels[y*w+x]=120;}
            }
            // The I native unselected outline has theme alpha 120; the old
            // strong>=160 template cannot score the real visible geometry.
            int[] old=indicatorMaskStats(raw);need(old[0]==120&&old[1]==0&&old[3]>8);
            int[] normalized=geometricIndicatorCoverage(raw);
            need(normalized!=null&&indicatorMaskStats(normalized)[0]==255&&indicatorMaskStats(normalized)[1]>8);
            need(minIndicatorQuadrantCoverage(normalized,pixels,w,h)==100);
            double[] off=uncheckedIndicatorInterior(normalized,pixels,w,h,11,11,26,26);
            need(off[0]==0&&off[1]==0);
            int[] blank=new int[w*h];
            need(geometricIndicatorCoverage(blank)==null&&minIndicatorQuadrantCoverage(normalized,blank,w,h)<0);
            int[] faint=raw.clone();for(int i=0;i<faint.length;i++)faint[i]/=2;
            need(geometricIndicatorCoverage(faint)==null);
            // Wrong/clipped original compositor pixels cannot use a valid
            // template to pass. Remove the top-right region, or substitute a fill.
            int[] clipped=pixels.clone();
            for(int y=0;y<h/2;y++)for(int x=w/2;x<w;x++)clipped[y*w+x]=0;
            need(minIndicatorQuadrantCoverage(normalized,clipped,w,h)<80);
            int[] filled=pixels.clone();
            for(int y=8;y<29;y++)for(int x=8;x<29;x++)filled[y*w+x]=120;
            double[] wrong=uncheckedIndicatorInterior(normalized,filled,w,h,11,11,26,26);
            need(wrong[0]==0&&wrong[1]>=100);
            int[] cross=new int[w*h];for(int i=5;i<=31;i++){cross[18*w+i]=120;cross[i*w+18]=120;}
            need(minIndicatorQuadrantCoverage(normalized,cross,w,h)<80);
            int[] checkedMask=new int[15*15],actualTick=new int[15*15];
            for(int y=4;y<11;y++)for(int x=5;x<8;x++){checkedMask[y*15+x]=255;actualTick[y*15+x]=120;}
            need(indicatorMarkContrast(checkedMask,actualTick)>=20);
            need(indicatorMarkContrast(checkedMask,new int[15*15])==0);
            int[] on=pixels.clone();for(int y=15;y<22;y++)for(int x=15;x<18;x++)on[y*w+x]=120;
            double[] wrongCheck=uncheckedIndicatorInterior(normalized,on,w,h,11,11,26,26);
            need(wrongCheck[0]>=100);
            // Preserve alpha proportions, don't turn an AA rim into a hard outline.
            raw[0]=60;int[] scaled=geometricIndicatorCoverage(raw);need(scaled!=null&&scaled[0]==128);
          }
        }""".replace("METHOD",method))
        source=VISUAL.read_text()
        self.assertIn("geometricIndicatorCoverage(alpha)",source)
        self.assertIn("whole[0]>=.45&&whole[1]>=20&&regionPassed",source)
        self.assertIn("tick[0]>=.45&&tick[1]>=20",source)
        self.assertIn("raw[peak,strong,clear,>=96]",source)
        self.assertIn("innerContrast",source)
        self.assertIn("surf.fits(actual,actual.centerX(),actual.centerY())",source)

    def test_sd_preflight_rejects_false_zero_and_non_disposable(self):
        script=ROOT/"scripts/legacy-resources/device.sh"
        source=script.read_text()
        guard=script.with_name("disposable_sd.sh")
        guest=script.with_name("disposable_sd_guest.sh")
        self.assertIn('mksdcard 128M "$sd_image"',source)
        self.assertIn('args+=(-sdcard "$sd_image")',source)
        self.assertLess(source.index("ci-isolate-emulator.sh"),source.index("bash scripts/legacy-resources/disposable_sd.sh"))
        self.assertLess(source.index("bash scripts/legacy-resources/disposable_sd.sh"),source.index("adb install -t"))
        self.assertNotIn("printf ",guest.read_text())
        self.assertIn('echo RE_BILI_SD_FIXTURE > "$probe"',guest.read_text())
        self.assertIn('rm "$probe" 2>/dev/null && [ ! -e "$probe" ]',guest.read_text())
        with tempfile.TemporaryDirectory() as t:
            path=Path(t); adb=path/"adb"; avd=path/"avd"; avd.mkdir()
            (avd/"legacy-fixture-sdcard.img").write_bytes(b"synthetic-host-image")
            cfg=avd/"legacy-resources.avd"; cfg.mkdir();(cfg/"config.ini").write_text("hw.sdCard=yes\n")
            evidence=path/"legacy-evidence";evidence.mkdir()
            (evidence/"isolation.txt").write_text("Verified clean offline emulator (emulator-5554); loopback fixture port: 0\n")
            # Mock only host transport; no real Android card or guest success claim.
            adb.write_text("""#!/usr/bin/env bash
[[ "$1" == -s && "$2" == emulator-5554 ]] || exit 98
shift 2
case "$*" in
  get-serialno) echo "${FIXTURE_SERIAL:-emulator-5554}";;
  'shell getprop ro.kernel.qemu') echo "${FIXTURE_KERNEL:-0}";;
  'shell getprop ro.boot.qemu') echo "${FIXTURE_BOOT:-1}";;
  'shell getprop ro.build.version.sdk') echo "${FIXTURE_API:-19}";;
  'shell pm list packages') echo package:android
    [[ "${FIXTURE_DIRTY:-0}" != 1 ]] || echo package:com.RobinNotBad.BiliClient.re.test;;
  *'mkdir '*SD_GUEST_DIR_READY) echo SD_GUEST_DIR_READY;;
  push*) [[ -f "$2" ]] || exit 99;;
  *'/system/bin/sh '*)
    cat <<EOF
SD_GUEST_BEGIN api=$API
SD_QEMU kernel=${FIXTURE_KERNEL:-0} boot=${FIXTURE_BOOT:-1}
SD_UID root
SD_EXTERNAL sdcard0
SD_BLOCK mmc=1 vold=1
SD_MOUNTS exact=1 primary=1 secondary=0 fuse=0 rw=1
SD_ROOT exists=1 dir=1 writable=1
SD_WRITE ok
SD_READ ok
SD_DELETE ok
SD_GUEST_READY
SD_GUEST_EXIT=0
EOF
    ;;
  *'rmdir '*SD_GUEST_DIR_REMOVED) echo SD_GUEST_DIR_REMOVED;;
  *) exit 97;;
esac
""")
            adb.chmod(0o755)
            env={**os.environ,"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted",
                 "ANDROID_SERIAL":"emulator-5554","API":"19","ANDROID_AVD_HOME":str(avd),
                 "RUNNER_TEMP":str(path),"PATH":str(path)+":"+os.environ["PATH"]}
            def run(**changes):
                return subprocess.run(["bash",str(guard)],cwd=path,env={**env,**changes},capture_output=True,timeout=20)
            first=run()
            self.assertEqual(first.returncode,0,first.stderr)
            self.assertIn("guest-dir-cleanup=0",(evidence/"disposable-sdcard.txt").read_text())
            self.assertEqual(run(API="21",FIXTURE_API="21",FIXTURE_KERNEL="1",FIXTURE_BOOT="0").returncode,0)
            for changes in ({"FIXTURE_SERIAL":"unrelated-serial"},{"FIXTURE_KERNEL":"0","FIXTURE_BOOT":"0"},
                            {"FIXTURE_API":"21"},{"FIXTURE_DIRTY":"1"},{"API":"28"},{"GITHUB_ACTIONS":"false"},
                            {"RUNNER_ENVIRONMENT":"self-hosted"}):
                self.assertNotEqual(run(**changes).returncode,0,changes)
        from disposable_sd_diag import guest_result,emulator_categories,waiting_for_mount,generated_config_categories
        good="""SD_GUEST_BEGIN api=19
SD_QEMU kernel=0 boot=1
SD_UID root
SD_EXTERNAL sdcard0
SD_BLOCK mmc=1 vold=1
SD_MOUNTS exact=1 primary=1 secondary=0 fuse=0 rw=1
SD_ROOT exists=1 dir=1 writable=1
SD_WRITE ok
SD_READ ok
SD_DELETE ok
SD_GUEST_READY
SD_GUEST_EXIT=0
"""
        self.assertTrue(guest_result(good,"19")[2])
        self.assertTrue(guest_result(good.replace("kernel=0 boot=1","kernel=1 boot=0"),"19")[2])
        for bad in ("SD_GUEST_EXIT=0\n",good.replace("SD_WRITE ok","SD_FAILURE write"),
                    good.replace("SD_DELETE ok",""),good.replace("rw=1","rw=0"),
                    good.replace("exact=1 primary=1","exact=0 primary=0"),
                    good.replace("SD_QEMU kernel=0 boot=1","SD_QEMU kernel=0 boot=0"),
                    good.replace("SD_UID root","SD_UID other"),
                    good.replace("SD_EXTERNAL sdcard0","SD_EXTERNAL missing"),
                    good.replace("SD_GUEST_EXIT=0","SD_GUEST_EXIT=1"),
                    good.replace("SD_READ ok","unexpected private path /data/x"),
                    good+"SD_GUEST_READY\n"):
            self.assertFalse(guest_result(bad,"19")[2],bad)
        self.assertFalse(guest_result(good,"21")[2])
        not_mounted=good.split("SD_WRITE ok",1)[0].replace("exact=1 primary=1", "exact=0 primary=0").replace("rw=1","rw=0")+"SD_FAILURE mount-unproven\nSD_GUEST_EXIT=1\n"
        rows,unknown,ok=guest_result(not_mounted,"19")
        self.assertFalse(ok);self.assertTrue(waiting_for_mount(rows,unknown,"19"))
        for bad in (not_mounted.replace("mount-unproven","write"),
                    not_mounted.replace("mount-unproven","cleanup"),
                    not_mounted.replace("mount-unproven","identity"),
                    not_mounted+"SD_RESIDUE uncertain\n",
                    not_mounted.replace("SD_FAILURE mount-unproven","SD_WRITE ok\nSD_FAILURE cleanup"),
                    not_mounted.replace("SD_GUEST_EXIT=1","SD_GUEST_EXIT=0")):
            rows,unknown,ok=guest_result(bad,"19")
            self.assertFalse(ok);self.assertFalse(waiting_for_mount(rows,unknown,"19"),bad)
        lines,unknown,ok=guest_result(good.replace("SD_WRITE ok","private /data/user/0/x"),"19")
        self.assertFalse(ok); self.assertEqual(unknown,1); self.assertFalse(any("/data/" in row for row in lines))
        with tempfile.TemporaryDirectory() as t:
            log=Path(t)/"emulator.log";log.write_text("ERROR failed to mount sdcard /tmp/private.img\nother secret\n")
            diagnostic=emulator_categories(log)
            self.assertIn("relevant=1 fault=1",diagnostic);self.assertNotIn("private",diagnostic);self.assertNotIn("secret",diagnostic)
            cfg=Path(t)/"hardware-qemu.ini"; card=Path(t)/"private.img"
            cfg.write_text("hw.sdCard = yes\nsdCard.path = "+str(card)+"\n")
            self.assertIn("enabled=yes image=expected",generated_config_categories(cfg,card))
            cfg.write_text("hw.sdCard = no\nsdCard.path = /tmp/unexpected-secret.img\n")
            diagnostic=generated_config_categories(cfg,card)
            self.assertIn("enabled=no image=other",diagnostic);self.assertNotIn("secret",diagnostic)
        actual=CONTRACT.read_text()
        self.assertIn("android.os.Environment.MEDIA_MOUNTED.equals(state)",actual)
        self.assertIn("actual app UID external storage readback",actual)
        self.assertIn("marker.delete()&&!marker.exists()",actual)

    def test_wear_synthetic_input_after_real_hide_and_verified_at_real_submission(self):
        # Source contract regression, not a claim of Android IME behavior.
        s=CONTRACT.read_text()
        wear=s.split("if(wear){",1)[1].split("}else SystemClock.sleep(120)",1)[0]
        self.assertLess(wear.index("visual.awaitWearEditorHidden"),wear.index("visual.assignSyntheticAfterWearHide"))
        self.assertIn('requireFixtureValue(id,text,"after-editor")',s)
        self.assertIn('requireFixtureValue(R.id.hiwear_login_name,FIXTURE_IDENTITY,"pre-submit")',s)
        self.assertIn('requireFixtureValue(R.id.hiwear_login_password,FIXTURE_PASSWORD,"pre-submit")',s)
        self.assertIn('requireFixtureValue(R.id.hiwear_otp,FIXTURE_CODE,"pre-MFA-submit")',s)
        self.assertIn('FIXTURE_IDENTITY.equals(params.opt("loginname"))&&FIXTURE_PASSWORD.equals(params.opt("password"))',s)
        v=VISUAL.read_text()
        gate=v.split("if(immediatelyBeforeDown!=null){",1)[1].split("tapAt(proof.snapshot.target.x",1)[0]
        self.assertIn("main(immediatelyBeforeDown)",gate)
        self.assertIn("ownedWindow(a)==proof.window",gate)
        assignment=v.split("public void assignSyntheticAfterWearHide",1)[1].split("private Rect viewportForWindow",1)[0]
        self.assertLess(assignment.index("clearPointerNow"),assignment.index("edit.setText(fixture)"))
        self.assertIn("fixture.contentEquals(edit.getText())",assignment)
        log=v.split("public void fixtureInputDiagnostic",1)[1].split("public void exportDiagnostic",1)[0]
        self.assertNotIn("getText()",log)

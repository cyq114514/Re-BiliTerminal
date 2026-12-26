"""Host-only controls for the actual episode owner/OS and PNG receipt implementation."""
import hashlib
import importlib.util
import struct
import subprocess
import tempfile
import unittest
import zlib
from pathlib import Path

HERE=Path(__file__).resolve().parent
spec=importlib.util.spec_from_file_location("episode_window_guard", HERE/"window-guard.py")
guard=importlib.util.module_from_spec(spec)
spec.loader.exec_module(guard)

def png(w,h):
    def chunk(tag,data):
        return struct.pack(">I",len(data))+tag+data+struct.pack(">I",zlib.crc32(tag+data))
    return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",w,h,8,2,0,0,0))
            +chunk(b"IDAT",zlib.compress((b"\0"+b"\x00\xff\x00"*w)*h))+chunk(b"IEND",b""))

class WindowGuardTest(unittest.TestCase):
    def test_actual_java_window_policy(self):
        source=(HERE.parents[1]/"app/src/androidTest/java/com/RobinNotBad/BiliClient/source/play/EpisodeFrameAcceptance.java").read_text()
        pure=source[source.index("    static boolean ownedWindow("):source.index("    // END EPISODE WINDOW PURE POLICY")]
        # Host executes the exact method called by the real Activity/UiAutomation
        # path, not a second implementation; these are synthetic observations.
        harness="""class OwnerProof {
        """+pure+"""
        static void check(boolean valid,String name){if(!valid)throw new AssertionError(name);}
        public static void main(String[] a){
          check(ownedWindow(true,true,true,true,7,7,7,false,0,false,false),"API19 focus+active root");
          check(!ownedWindow(false,true,true,true,7,7,7,false,0,false,false),"actual activity lost focus");
          check(!ownedWindow(true,true,false,true,7,7,7,false,0,false,false),"foreign OS modal");
          check(!ownedWindow(true,false,true,true,7,7,7,false,0,false,false),"root invisible");
          check(!ownedWindow(true,true,true,true,-1,-1,-1,false,0,false,false),"unknown root identity");
          check(ownedWindow(true,true,true,true,7,7,7,true,1,true,false),"API21+ exact app");
          check(!ownedWindow(true,true,true,true,7,7,7,true,0,false,false),"missing app window");
          check(!ownedWindow(true,true,true,true,7,7,7,true,2,true,false),"ambiguous app window");
          check(!ownedWindow(true,true,true,true,7,7,7,true,1,false,false),"not active+focused application");
          check(!ownedWindow(true,true,true,true,7,7,7,true,1,true,true),"higher overlapping window");
          check(!ownedWindow(true,true,true,true,7,6,6,false,0,false,false),"older same-package window ID");
          check(!ownedWindow(true,true,true,true,7,7,6,true,1,true,false),"post-refresh ID changed");
          check(!ownedWindow(true,true,true,false,7,7,7,false,0,false,false),"actual active-root refresh failed");
          check(!ownedWindow(true,true,true,true,2147483647,2147483647,2147483647,true,1,true,false),"undefined decor ID");
        }}"""
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp)/"OwnerProof.java";path.write_text(harness)
            result=subprocess.run(["java",str(path)],capture_output=True,text=True,timeout=30)
            self.assertEqual(result.returncode,0,result.stdout+result.stderr)
        self.assertIn("windows.sameMain(visible,candidate[0],before)",source)
        self.assertIn("before.sameFrame(after,image.getWidth(),image.getHeight())",source)
        self.assertIn("ownedWindow(before.same(area[0]),visible,owner,refreshed,before.decorId,cachedId,id",source)
        actual=source[source.index("        WindowSample sample("):source.index("        @Override public void close()")]
        self.assertLess(actual.index("root.refresh()"),actual.index("root.getBoundsInScreen"))
        self.assertIn("cachedId==before.decorId",actual)
        self.assertIn("actualDecor=decor.createAccessibilityNodeInfo()",source)
        self.assertIn("before.foreignOrOverlay || after.foreignOrOverlay",source)

    def test_exact_episode_window_and_pixel_receipt(self):
        with tempfile.TemporaryDirectory() as temp:
            p=Path(temp)/"actual.png";p.write_bytes(png(480,800))
            for api in ("19","21","28"):
                for lane in ("manual","auto","refresh-manual","refresh-auto")+(("web",) if api=="28" else ()):
                    count=2 if lane=="web" else 1 if lane.startswith("refresh-") else 0
                    end="unsupported" if api=="19" else "verified"
                    sha=hashlib.sha256(p.read_bytes()).hexdigest()
                    # Raw result format from the existing runner, plus the new
                    # required app identity/same actual frame and SHA fields.
                    old=(f"PASS EPISODE-PIXELS lane={lane} api={api} tapToObservedMs=1024 stale={count}"
                         f" pages={count} manifestRequests=2 segmentBytes=4985760 optionalRangeRefusals=1 plainSegmentRequests=1")
                    good=old+f" windowOwner=focused actionWindow=12 actionDecor=12 frameWindow=14 frameDecor=14 frameAfterWindow=14 frameAfterDecor=14 rootRefresh=true framePhysical=480x800 frameSha={sha} interactiveWindows={end}"
                    guard.verify_receipt("\r\n"+good+"\r\n",lane,api,p)
                    if api!="19":
                        guard.verify_receipt("\r\n"+good.replace(
                            "interactiveWindows=verified","interactiveWindows=unavailable")+"\r\n",lane,api,p)
                    for bad in (old,good+"\n"+good,good+"\nFAIL: unrelated",
                                good.replace("windowOwner=focused","windowOwner=other"),
                                good.replace("frameAfterWindow=14","frameAfterWindow=15"),
                                good.replace("actionDecor=12","actionDecor=13"),
                                good.replace("frameDecor=14","frameDecor=15"),
                                good.replace("frameAfterDecor=14","frameAfterDecor=15"),
                                good.replace("rootRefresh=true","rootRefresh=false"),
                                good.replace("framePhysical=480x800","framePhysical=480x799"),
                                good.replace("frameSha="+sha,"frameSha="+"0"*64),
                                good.replace("interactiveWindows="+end,"interactiveWindows="+("verified" if api=="19" else "unsupported")),
                                good.replace("segmentBytes=4985760","segmentBytes=0"),
                                good.replace("manifestRequests=2","manifestRequests=0"),
                                good.replace("optionalRangeRefusals=1","optionalRangeRefusals=0")):
                        with self.subTest(api=api,lane=lane,bad=bad[-80:]), self.assertRaises(ValueError):
                            guard.verify_receipt(bad,lane,api,p)

    def test_actual_reused_kitkat_modal_and_log_parser(self):
        with tempfile.TemporaryDirectory() as temp:
            def run_test(name,window,logs,expected,serial="emulator-5554",exitcode="0"):
                folder=Path(temp)/name;folder.mkdir()
                def run(*parts):
                    if parts==("get-serialno",):return serial+"\n"
                    if parts==("shell","getprop","ro.kernel.qemu"):return "1\n"
                    if parts==("shell","getprop","ro.build.version.sdk"):return "19\n"
                    if parts[0]=="shell" and parts[1].startswith("dumpsys window windows;"):return window+"\nREBILI_EXIT="+exitcode+"\n"
                    if parts[0]=="shell" and parts[1].startswith("logcat -d -v brief"):return logs+"\nREBILI_EXIT=0\n"
                    raise AssertionError(parts)
                if expected:
                    guard.observe("pre-manual",folder,run)
                    self.assertFalse((folder/"kitkat-os-failed.txt").exists())
                    self.assertTrue((folder/"kitkat-os-episode-pre-manual.json").exists())
                else:
                    with self.assertRaises(ValueError):guard.observe("pre-manual",folder,run)
                return folder
            clean="mCurrentFocus=Window{a91b7d28 u0 com.RobinNotBad.BiliClient.re.test/Visible}"
            modal="mCurrentFocus=Window{a91b7d28 u0 Application Error: android.process.acore}"
            run_test("clean",clean,"",True)
            run_test("distinct",clean,"E/AndroidRuntime( 391): Process: android.process.acoreX, PID: 391",True)
            failed=run_test("modal",modal,"",False)
            self.assertEqual((failed/"kitkat-os-failed.txt").read_text(),"OS_INFRA_FAILURE: android.process.acore\n")
            failed=run_test("crash-only",clean,"E/AndroidRuntime( 393): Process: android.process.acore, PID: 393",False)
            self.assertTrue((failed/"kitkat-os-failed.txt").is_file())
            run_test("unavailable","unknown","",False)
            run_test("old-adb-false-zero",clean,"",False,exitcode="1")
            run_test("foreign-device",clean,"",False,serial="not-an-emulator")

if __name__=="__main__":
    unittest.main()

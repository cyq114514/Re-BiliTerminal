"""Synthetic guest command fixtures. Never touch a local or attached Android device."""
import copy
import json
import os
import xml.etree.ElementTree as ET
from unittest.mock import patch
import subprocess
import tempfile
import unittest
from pathlib import Path
from wear_ime import prepare, restore, verify_route, snapshot, guest as guard_guest, TARGET, FIXTURE_PACKAGE, FIXTURE, HANDWRITING

HAND = HANDWRITING
SECOND = "com.android.inputmethod.latin/.LatinIME"

class Guest:
    def __init__(self, installed=(HAND,FIXTURE), enabled=(HAND,), system=None, fail=False, test_packages=None, subtype="42"):
        self.installed=list(installed)
        self.enabled=list(enabled)
        self.system=list(system if system is not None else {HAND.split("/")[0]})
        self.test_packages=list(test_packages if test_packages is not None else [TARGET, FIXTURE_PACKAGE])
        self.default=HAND
        self.subtype=subtype
        self.commands=[]
        self.fail=fail

    def __call__(self, *a):
        if a == ("shell","ime","list","-a","-s"): return "\n".join(self.installed)
        if a == ("shell","ime","list","-s"): return "\n".join(self.enabled)
        if a == ("shell","pm","list","packages","-s"): return "\n".join("package:"+p for p in self.system)
        if a == ("shell","pm","list","packages","-3"): return "\n".join("package:"+p for p in self.test_packages)
        if a[:4] == ("shell","settings","get","secure"):
            return {"default_input_method":self.default, "enabled_input_methods":":".join(self.enabled),
                    "selected_input_method_subtype": self.subtype}[a[4]]
        self.commands.append(a)
        if a[:3] == ("shell","ime","enable"): self.enabled.append(a[3])
        elif a[:3] == ("shell","ime","disable"): self.enabled.remove(a[3])
        elif a[:3] == ("shell","ime","set"):
            self.default=a[3]; self.subtype="-1"
            if self.fail and a[3] == FIXTURE:
                raise RuntimeError("synthetic selection failed after changing state")
        elif a[:5] == ("shell","settings","put","secure","selected_input_method_subtype"): self.subtype=a[5]
        elif a == ("shell","settings","delete","secure","selected_input_method_subtype"): self.subtype="null"
        else: raise AssertionError(a)
        return "ok"

class FixtureImeRouteTest(unittest.TestCase):
    def fixture(self, temp, **kwargs):
        return Path(temp)/"wear-ime-route.json", Guest(**kwargs)

    def test_select_exact_test_component_and_restore_original_default_enabled_subtype(self):
        for subtype in ("42", "-1", "null"):
            with self.subTest(subtype=subtype), tempfile.TemporaryDirectory() as temp:
                route, guest=self.fixture(temp,subtype=subtype)
                original=snapshot(guest)
                prepare(route,guest)
                self.assertEqual(guest.default,FIXTURE)
                self.assertEqual(json.loads(route.read_text())["handwriting"],"NOT_RUN")
                self.assertEqual(json.loads(route.read_text())["route"],"android-test-inputmethodservice")
                restore(route,guest)
                self.assertEqual(snapshot(guest),original)
                data=json.loads(route.read_text())
                verify_route(data,FIXTURE,FIXTURE_PACKAGE)
                self.assertEqual(guest.commands.count(("shell","ime","enable",FIXTURE)),1)
                self.assertEqual(guest.commands.count(("shell","ime","disable",FIXTURE)),1)

    def test_absent_ambiguous_system_fixture_missing_pair_or_pre_enabled_fail_without_writes(self):
        options=[{"installed":(HAND,)},{"installed":(HAND,FIXTURE,SECOND)},
                 {"system":[HAND.split("/")[0], FIXTURE_PACKAGE]},
                 {"system":[]}, {"enabled":[HAND,FIXTURE]},
                 {"test_packages":[TARGET]}, {"test_packages":[FIXTURE_PACKAGE]},
                 {"installed":(HAND,SECOND),"system":[HAND.split("/")[0],SECOND.split("/")[0]]}]
        for kwargs in options:
            with self.subTest(kwargs=kwargs), tempfile.TemporaryDirectory() as temp:
                route, guest=self.fixture(temp,**kwargs)
                with self.assertRaises(ValueError):prepare(route,guest)
                self.assertEqual(guest.commands,[])
                self.assertEqual(json.loads(route.read_text())["original"],snapshot(guest))
                restore(route,guest)
                self.assertEqual(guest.commands,[])
                data=json.loads(route.read_text())
                with self.assertRaises(ValueError):verify_route(data,FIXTURE,FIXTURE.split("/")[0])

    def test_fixture_already_selected_is_not_original_handwriting_inventory(self):
        with tempfile.TemporaryDirectory() as temp:
            route, guest=self.fixture(temp,installed=(FIXTURE,),enabled=(FIXTURE,),system=[])
            guest.default=FIXTURE
            with self.assertRaises(ValueError):prepare(route,guest)
            self.assertEqual(guest.commands,[])
            self.assertEqual(json.loads(route.read_text())["selected"],None)
            self.assertEqual(json.loads((route.parent/"wear-ime-inventory.json").read_text())["default"],FIXTURE)

    def test_partial_selection_failure_can_restore_without_success_receipt(self):
        with tempfile.TemporaryDirectory() as temp:
            route, guest=self.fixture(temp,fail=True)
            original=snapshot(guest)
            with self.assertRaises(RuntimeError):prepare(route,guest)
            self.assertEqual(guest.default,FIXTURE)
            restore(route,guest)
            self.assertEqual(snapshot(guest),original)
            with self.assertRaises(ValueError):verify_route(json.loads(route.read_text()),FIXTURE,FIXTURE.split("/")[0])

    def test_partial_normal_restore_can_be_completed_once_without_unrelated_mutation(self):
        class PartialRestoreGuest(Guest):
            def __init__(self, fail_after_disable):
                super().__init__()
                self.fail_disable = True
                self.fail_after_disable = fail_after_disable

            def __call__(self, *a):
                if self.fail_disable and a == ("shell", "ime", "disable", FIXTURE):
                    self.fail_disable = False
                    if self.fail_after_disable:
                        super().__call__(*a)
                    else:
                        self.commands.append(a)
                    raise RuntimeError("synthetic partial normal restoration failure")
                return super().__call__(*a)

        for after in (False, True):
            with self.subTest(after=after), tempfile.TemporaryDirectory() as temp:
                route = Path(temp) / "wear-ime-route.json"
                guest = PartialRestoreGuest(after)
                original = snapshot(guest)
                prepare(route, guest)
                with self.assertRaisesRegex(RuntimeError, "partial normal restoration"):
                    restore(route, guest)
                self.assertEqual(guest.default, HAND)
                self.assertEqual(guest.subtype, "-1")
                self.assertEqual(FIXTURE in guest.enabled, not after)
                self.assertEqual(json.loads(route.read_text())["state"], "prepared")
                with self.assertRaises(ValueError):
                    verify_route(json.loads(route.read_text()), FIXTURE, FIXTURE.split("/")[0])
                restore(route, guest)
                self.assertEqual(snapshot(guest), original)
                self.assertEqual(guest.commands.count(("shell", "ime", "set", HAND)), 1)
                self.assertEqual(guest.commands.count(("shell", "ime", "disable", FIXTURE)), 1 if after else 2)
                verify_route(json.loads(route.read_text()), FIXTURE, FIXTURE.split("/")[0])

    def test_actual_device_cleanup_guard_preserves_primary_exit_and_restores_once(self):
        # Extract the actual shell functions/normal branch, not a fake copy of
        # their logic. Only synthetic functions run, never adb, kill or wait on
        # any actual process/device, nor wear_ime.py on the maintainer's host.
        source = Path(__file__).with_name("device.sh").read_text()
        start = source.index("cleanup() {\n")
        stop = source.index("\nwear_ime_pending=0\ntrap cleanup EXIT", start)
        cleanup = source[start:stop]
        begin = source.index("run_suite rotary-sensitivity 180\n") + len("run_suite rotary-sensitivity 180\n")
        stop = source.index("\nfor tier in detail comment general; do", begin)
        normal = source[begin:stop]
        err_trap = next(line for line in source.splitlines()
                        if line.startswith("trap 'printf \"Failed at line"))
        prelude = r"""set -Eeuo pipefail
API=28
pid=999999
unset app
wear_ime_pending=1
restore_count=0
python3() {
    [[ "$*" == '-B scripts/legacy-resources/wear_ime.py restore legacy-evidence/wear-ime-route.json' ]] || return 99
    restore_count=$((restore_count+1))
    printf 'restore-call=%s\n' "$restore_count"
    if (( restore_count == 1 )); then return "$FIRST_RESTORE"; fi
    if (( restore_count == 2 )); then return "$SECOND_RESTORE"; fi
    return 99
}
kill() { return 1; }
sleep() { :; }
wait() { return 1; }
"""
        for name, first, second, run, code, calls in (
            ("normal-success", 0, 0, normal, 0, 1),
            ("partial-then-restored", 23, 0, normal, 23, 2),
            ("partial-and-cleanup-fails", 23, 47, normal, 23, 2),
            ("suite-first-failure", 0, 0, "exit 31", 31, 1),
            ("suite-and-cleanup-fail", 47, 0, "exit 31", 31, 1),
        ):
            with self.subTest(name=name), tempfile.TemporaryDirectory() as temp:
                (Path(temp) / "legacy-evidence").mkdir()
                script = (prelude + f"\nFIRST_RESTORE={first}\nSECOND_RESTORE={second}\n" + err_trap
                          + "\n" + cleanup + "\ntrap cleanup EXIT\n" + run + "\n")
                result = subprocess.run(["bash", "-c", script], cwd=temp, text=True, capture_output=True, timeout=10)
                self.assertEqual(result.returncode, code, result.stderr)
                self.assertEqual(result.stdout.splitlines(), [f"restore-call={i}" for i in range(1, calls + 1)])
                if name.endswith("cleanup-fails") or name == "suite-and-cleanup-fail":
                    self.assertIn("Disposable IME restore failed", result.stderr)

    def test_owner_inventory_or_restore_receipt_cannot_be_substituted(self):
        with tempfile.TemporaryDirectory() as temp:
            route, guest=self.fixture(temp)
            prepare(route,guest);restore(route,guest)
            data=json.loads(route.read_text())
            with self.assertRaises(ValueError):verify_route(data,FIXTURE,HAND.split("/")[0])
            for key,value in (("state","prepared"),("handwriting","PASS"),("schema",1),("route","stock-system-keyboard"),("selected",SECOND),
                              ("candidates",[FIXTURE,SECOND]),("prepared",data["original"]),
                              ("restored",data["prepared"])):
                bad=copy.deepcopy(data);bad[key]=value
                with self.subTest(key=key),self.assertRaises(ValueError):verify_route(bad,FIXTURE,FIXTURE.split("/")[0])

    def test_guard_rejects_non_hosted_non_api28_or_physical_guest_before_selection(self):
        env = {"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted","API":"28","ANDROID_SERIAL":"emulator-5554"}
        values = {("get-serialno",):"emulator-5554",
                  ("shell","getprop","ro.kernel.qemu"):"1",
                  ("shell","getprop","ro.build.version.sdk"):"28"}
        with patch.dict(os.environ,env,clear=True):
            guard_guest(lambda *a: values[a])
            for key in env:
                with self.subTest(key=key), patch.dict(os.environ,{key:"unsafe"}):
                    with self.assertRaises(ValueError): guard_guest(lambda *a: values[a])
            for key in values:
                bad=dict(values);bad[key]="unsafe"
                with self.subTest(command=key), self.assertRaises(ValueError):guard_guest(lambda *a: bad[a])

    def test_fixture_manifest_is_test_only_and_existing_legacy_pr_workflow_covers_files(self):
        # Supplemental packaging/source contract. Actual registered service,
        # window owner, physical keypad, and InputConnection results are still
        # mandatory on the real hosted emulator, not inferred from this test.
        root=Path(__file__).resolve().parents[2]
        ns="{http://schemas.android.com/apk/res/android}"
        main_manifest=root/"app/src/main/AndroidManifest.xml"
        fixture_manifest=root/"app/src/androidTest/AndroidManifest.xml"
        app=ET.parse(fixture_manifest).getroot().find("application")
        self.assertEqual(app.get(ns+"testOnly"),"true")
        services={v.get(ns+"name"):v for v in app.findall("service")}
        rotary=FIXTURE.split("/",1)[1]
        hiwear="com.RobinNotBad.BiliClient.hiwear.HiwearFixtureImeService"
        self.assertEqual(set(services),{rotary,hiwear})
        service=services[rotary]
        self.assertIsNone(service.get(ns+"enabled"))
        account=services[hiwear]
        self.assertEqual(account.get(ns+"enabled"),"@bool/hiwear_fixture_ime_enabled")
        self.assertEqual(account.get(ns+"permission"),"android.permission.BIND_INPUT_METHOD")
        self.assertEqual(account.get(ns+"exported"),"true")
        self.assertEqual(account.find("intent-filter/action").get(ns+"name"),"android.view.InputMethod")
        self.assertEqual(account.find("meta-data").get(ns+"resource"),"@xml/hiwear_fixture_ime")
        for folder,enabled in (("values","false"),("values-v30","true"),("values-v31","false")):
            value=ET.parse(root/"app/src/androidTest/res"/folder/"hiwear_fixture.xml").getroot().find("bool")
            self.assertEqual(value.get("name"),"hiwear_fixture_ime_enabled")
            self.assertEqual(value.text,enabled)
        self.assertNotIn(hiwear,main_manifest.read_text())
        self.assertEqual(service.get(ns+"name"),FIXTURE.split("/",1)[1])
        self.assertEqual(service.get(ns+"permission"),"android.permission.BIND_INPUT_METHOD")
        self.assertEqual(service.get(ns+"exported"),"true")
        self.assertEqual(service.find("intent-filter/action").get(ns+"name"),"android.view.InputMethod")
        meta=service.find("meta-data")
        self.assertEqual(meta.get(ns+"name"),"android.view.im")
        self.assertEqual(meta.get(ns+"resource"),"@xml/rotary_fixture_ime")
        self.assertNotIn(FIXTURE.split("/",1)[1],main_manifest.read_text())
        xml=root/"app/src/androidTest/res/xml/rotary_fixture_ime.xml"
        self.assertEqual(ET.parse(xml).getroot().tag,"input-method")
        workflow=(root/".github/workflows/legacy-resource-compat.yml").read_text()
        for path in ("app/src/androidTest/AndroidManifest.xml",
                     "app/src/androidTest/res/xml/rotary_fixture_ime.xml",
                     "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/RotaryFixtureImeService.java"):
            self.assertEqual(workflow.count("      - '"+path+"'"),1)

    def test_cross_package_fixture_uses_guarded_actual_touch_stream_not_app_pointer_sync(self):
        # Supplemental exact-scope contract for the actual N API28 red. Source
        # inspection isn't device acceptance: the real fixture-owned window,
        # each buffered digit, Done/cancel and resulting editor still must pass.
        root = Path(__file__).resolve().parents[2]
        source = (root / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/LegacyWearRotaryIme.java").read_text()
        self.assertNotIn("runner.sendPointerSync(", source)
        self.assertIn("    private void tap(Keyboard", source)
        tap = source[source.index("    private void tap(Keyboard"):source.index("    private static void check(")]
        self.assertNotIn("performAction(", source)
        self.assertIn("runner.getUiAutomation().injectInputEvent(event, true)", tap)
        self.assertIn("event.recycle()", tap)
        self.assertIn("Build.VERSION.SDK_INT == 28", tap)
        self.assertEqual(tap.count("revalidate(window, key, role,"), 2)
        self.assertLess(tap.index('revalidate(window, key, role, "down");'), tap.index("MotionEvent.ACTION_DOWN, key.bounds"))
        self.assertLess(tap.index('revalidate(window, key, role, "up");'), tap.index("MotionEvent.ACTION_UP, key.bounds"))
        self.assertIn("check(downAccepted,", tap)
        self.assertIn("check(injectFixtureTouch(down, MotionEvent.ACTION_UP, key.bounds)", tap)
        self.assertIn("if (downAccepted) try", tap)
        self.assertIn("MotionEvent.ACTION_CANCEL, key.bounds", tap)
        self.assertIn("failure.addSuppressed(cancelFailure)", tap)
        self.assertIn("now.clearAt(oldKey.bounds.centerX(), oldKey.bounds.centerY())", source)
        self.assertIn("window.getLayer() <= result.layer", source)


    def test_actual_fixture_node_refreshes_before_using_key_or_pending_buffer(self):
        # Extract the actual implementation. Host node stubs simulate stale/fresh A11y
        # snapshots only; this is NOT Android device or input acceptance.
        root = Path(__file__).resolve().parents[2]
        source = (root / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/LegacyWearRotaryIme.java").read_text()
        self.assertIn("node.refresh()", source)
        self.assertIn("ownedNode(node, result)", source)
        self.assertIn("selected.equals(currentIme()) && ownedNode(node, result)", source)
        self.assertIn("previous.numericEditors.size() == 1 && now.numericEditors.equals(previous.numericEditors)", source)
        collect = source[source.index("    private static boolean ownedNode("):source.index("    private void tap(")]
        self.assertLess(collect.index("node.refresh()"), collect.index("node.isVisibleToUser()"))
        self.assertLess(collect.index("node.refresh()"), collect.index("node.getBoundsInScreen("))
        key = source[source.index("    private static final class Key {"):source.index("    CommitProof enterAndCommit(")]
        harness = r"""
import java.util.*;
class RefreshProof {
  static final class Rect {
    int left,top,right,bottom;
    Rect(){ }
    Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
    boolean isEmpty(){return left>=right||top>=bottom;}
    boolean contains(Rect p){return left<=p.left&&top<=p.top&&right>=p.right&&bottom>=p.bottom;}
    boolean contains(int x,int y){return x>=left&&x<right&&y>=top&&y<bottom;}
    int width(){return right-left;} int height(){return bottom-top;}
    public boolean equals(Object o){return o instanceof Rect && ((Rect)o).left==left&&((Rect)o).right==right&&((Rect)o).top==top&&((Rect)o).bottom==bottom;}
  }
  static final class AccessibilityNodeInfo {
    static final int ACTION_CLICK=16;
    String pkg="fixture", text="", freshText="", desc="", clazz="android.widget.Button";
    int id=14, freshId=14, refreshes=0; String freshPkg="fixture";
    boolean enabled=true,freshEnabled=true,refreshOK=true,visible=true,editable=false,clickable=true;
    Rect bounds=new Rect(10,10,50,50);
    List<AccessibilityNodeInfo> children=new ArrayList<>();
    boolean refresh(){refreshes++; if(!refreshOK)return false;enabled=freshEnabled;text=freshText;id=freshId;pkg=freshPkg;return true;}
    CharSequence getPackageName(){return pkg;} int getWindowId(){return id;}
    boolean isEnabled(){return enabled;}
    boolean isVisibleToUser(){if(refreshes==0)throw new AssertionError("visibility before refresh");return visible;}
    CharSequence getClassName(){return clazz;} CharSequence getContentDescription(){return desc;}
    CharSequence getText(){if(refreshes==0)throw new AssertionError("text before refresh");return text;}
    void getBoundsInScreen(Rect r){if(refreshes==0)throw new AssertionError("bounds before refresh");r.left=bounds.left;r.top=bounds.top;r.right=bounds.right;r.bottom=bounds.bottom;}
    boolean isEditable(){return editable;} CharSequence getViewIdResourceName(){return "";}
    boolean isClickable(){return clickable;} int getActions(){return clickable?ACTION_CLICK:0;}
    int getChildCount(){return children.size();} AccessibilityNodeInfo getChild(int i){return children.get(i);} void recycle(){}
  }
"""
        checks = r"""
  static void req(boolean ok,String why){if(!ok)throw new AssertionError(why);}
  static Keyboard snapshot(AccessibilityNodeInfo root) {
    Keyboard k=new Keyboard();k.windowId=14;k.windowPackage="fixture";k.selectedOwner=true;k.bounds=new Rect(0,0,360,360);k.count=1;
    collect(root,k,new int[]{0});return k;
  }
  static AccessibilityNodeInfo root(){AccessibilityNodeInfo n=new AccessibilityNodeInfo();n.clickable=false;return n;}
  static AccessibilityNodeInfo delete(boolean cached,boolean fresh){
    AccessibilityNodeInfo n=new AccessibilityNodeInfo();n.text=n.freshText="Delete";n.desc="Delete";n.enabled=cached;n.freshEnabled=fresh;return n;
  }
  static AccessibilityNodeInfo buffer(){
    AccessibilityNodeInfo n=new AccessibilityNodeInfo();n.clazz="android.widget.EditText";n.editable=true;
    n.desc="Pending digits";n.text="";n.freshText="9";return n;
  }
  public static void main(String[] args){
    AccessibilityNodeInfo r=root(),d=delete(false,true),b=buffer();r.children.add(d);r.children.add(b);
    Keyboard k=snapshot(r);Key accepted=k.unique("delete");
    req(k.present()&&accepted!=null&&!accepted.cachedEnabled&&accepted.enabled&&k.numericEditors.equals(Arrays.asList("9"))&&r.refreshes==1&&d.refreshes==1&&b.refreshes==1,"refresh actual stale disabled Delete and actual buffer");
    r=root();d=delete(true,false);r.children.add(d);k=snapshot(r);req(k.present()&&k.unique("delete")==null,"fresh disabled cannot pass despite cached enabled");
    r=root();d=delete(true,true);d.refreshOK=false;r.children.add(d);k=snapshot(r);req(!k.present()&&k.unique("delete")==null,"failed refresh cannot pass");
    r=root();r.refreshOK=false;r.children.add(delete(true,true));k=snapshot(r);req(!k.present(),"root refresh failure");
    r=root();d=delete(true,true);d.freshId=15;r.children.add(d);k=snapshot(r);req(!k.present()&&k.unique("delete")==null,"fresh window changed");
    r=root();d=delete(true,true);d.freshPkg="other";r.children.add(d);k=snapshot(r);req(!k.present()&&k.unique("delete")==null,"fresh package changed");
    r=root();d=delete(true,true);d.id=15;r.children.add(d);k=snapshot(r);req(k.unique("delete")==null&&d.refreshes==0,"foreign window not refreshed");
    r=root();d=delete(true,true);d.pkg="other";r.children.add(d);k=snapshot(r);req(k.unique("delete")==null&&d.refreshes==0,"foreign package not refreshed");
    r=root();d=delete(true,true);r.children.add(d);AccessibilityNodeInfo other=delete(true,true);other.bounds=new Rect(80,80,120,120);r.children.add(other);k=snapshot(r);req(k.unique("delete")==null,"different real points remain ambiguous");
    r=root();r.children.add(delete(true,true));r.children.add(null);k=snapshot(r);req(!k.present(),"incomplete traversal cannot prove unique key");
  }
}
"""
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp)/"RefreshProof.java";path.write_text(harness+key+collect+checks)
            result=subprocess.run(["java",str(path)],capture_output=True,text=True,timeout=30)
            self.assertEqual(result.returncode,0,result.stdout+result.stderr)

    def test_fixture_refresh_trace_binds_actual_two_owned_phases_and_fresh_enabled(self):
        from wear_ime import verify_refresh_trace,FIXTURE_PACKAGE
        # Independent traces for all 4 completed routes, including cached false
        # (which must never be accepted unless refreshed enabled is explicitly true).
        cases = {
            ("detail","cancel"): [("delete","50"),("delete","5"),("9","empty"),("delete","9")],
            ("detail","done"): [("delete","50"),("delete","5"),("9","empty"),("9","9"),("9","99"),("done","999")],
            ("comment","done"): [("delete","50"),("delete","5"),("5","empty"),("5","5"),("done","55")],
            ("general","done"): [("delete","50"),("delete","5"),("3","empty"),("done","3")],
        }
        import struct, zlib
        def chunk(name, data):
            return struct.pack(">I", len(data)) + name + data + struct.pack(">I", zlib.crc32(name + data))
        # Synthetic host-only images/point lines stand in for the independently
        # verified existing compositor/receipt data; real CI runs old verifier first.
        image = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB",360,360,8,2,0,0,0))
                 + chunk(b"IDAT", zlib.compress((b"\0" + b"\0" * (360*3)) * 360)) + chunk(b"IEND",b""))
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp)/"rotary-sensitivity-180.txt").write_text("".join(
                f"ROTARY_LEGACY {tier} imeDonePoint=64,339 example=synthetic\n"
                for tier in ("detail","comment","general")))
            for (tier,mode),steps in cases.items():
                (Path(tmp)/f"rotary-legacy-{tier}-ime-{mode}.png").write_bytes(image)
                p=Path(tmp)/f"rotary-legacy-{tier}-ime-refresh-{mode}.txt"
                good=[f"ROTARY_IME_REFRESH schema=1 fixture={FIXTURE_PACKAGE} tier={tier} mode={mode}"]
                for role,buf in steps:
                    for phase in ("down","up"):
                        good.append(f"phase={phase} role={role} window=14 bounds=8,325,120,354 cachedEnabled=false refreshedEnabled=true actionable=true buffer={buf} refreshedNodes=21")
                p.write_text("\n".join(good)+"\n");self.assertTrue(verify_refresh_trace(p))
                bad_cases=[good[:-1],good+[good[-1]],good[:1]+[good[1].replace("refreshedEnabled=true","refreshedEnabled=false")]+good[2:],
                           good[:2]+[good[2].replace("window=14","window=15")]+good[3:],
                           good[:2]+[good[2].replace("8,325,120,354","9,325,120,354")]+good[3:],
                           good[:1]+[good[1].replace("buffer=50","buffer=9")]+good[2:],
                           good[:1]+[good[1].replace("role=delete","role=9")]+good[2:],
                           good[:1]+[good[1].replace("refreshedNodes=21","refreshedNodes=0")]+good[2:],
                           # Same impossible geometry/count in *both* phases avoids relying
                           # on the separate existing DOWN/UP identity mismatch check.
                           good[:1]+[line.replace("8,325,120,354","8,325,9,326") for line in good[1:3]]+good[3:],
                           good[:1]+[line.replace("refreshedNodes=21","refreshedNodes=1") for line in good[1:3]]+good[3:],
                           good[:1]+[line.replace("8,325,120,354","3900,3900,4000,4000") for line in good[1:3]]+good[3:],
                           good[:1]+[good[1].replace("phase=down","phase=up")]+good[2:]]
                if mode == "done":
                    bad_cases.append(good[:-2]+[line.replace("8,325,120,354","20,325,132,354") for line in good[-2:]])
                for bad in bad_cases:
                    p.write_text("\n".join(bad)+"\n")
                    with self.assertRaises(ValueError):verify_refresh_trace(p)

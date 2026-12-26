import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import hiwear_fixture_ime_host as h
OLD="com.google.android.inputmethod.latin/.LatinIME"
OTHER="com.android.inputmethod.latin/.LatinIME"
FOREIGN="org.other.input/.Ime"
ENV={"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted","GITHUB_REPOSITORY":"cyq114514/Re-BiliTerminal",
     "UI_API":"30","UI_DEVICE_ID":"square-watch","ANDROID_SERIAL":"emulator-5556","HIWEAR_IME_PIN":"emulator-5556",
     "GITHUB_SHA":"a"*40,"GITHUB_RUN_ID":"123456","GITHUB_RUN_ATTEMPT":"2",
     "GITHUB_WORKFLOW_REF":"cyq114514/Re-BiliTerminal/.github/workflows/ci.yml@refs/pull/272/merge",
     "UI_TARGET":"android-wear","UI_ARCH":"x86","UI_PROFILE":"wearos_square","UI_ROUND":"0","UI_AVD":"square-watch"}

class Guest:
    def __init__(self):
        self.installed=sorted([OLD,OTHER,h.FIXTURE,h.ROTARY])
        self.enabled=[OLD];self.setting=OLD+";12";self.default=OLD;self.subtype="12"
        self.show="false";self.writes=[];self.serial="emulator-5556";self.avd="square-watch";self.family="watch"
    def __call__(self,*args):
        if args==("get-serialno",):return self.serial
        if args==("shell","getprop","ro.build.version.sdk"):return "30"
        if args==("shell","getprop","ro.kernel.qemu"):return "1"
        if args==("shell","getprop","ro.build.characteristics"):return self.family
        if args==("emu","avd","name"):return self.avd+"\nOK"
        if args==("shell","dumpsys","input_method"):return "mInputShown="+self.show+"\neditor=PRIVATE"
        if args==("shell","ime","list","-a","-s"):return "\n".join(self.installed)
        if args==("shell","ime","list","-s"):return "\n".join(self.enabled)
        if args==("shell","settings","get","secure","default_input_method"):return self.default
        if args==("shell","settings","get","secure","enabled_input_methods"):return self.setting
        if args==("shell","settings","get","secure","selected_input_method_subtype"):return self.subtype
        if args==("shell","pm","list","packages","-s"):return "package:"+OLD.split("/")[0]+"\npackage:"+OTHER.split("/")[0]
        if args==("shell","pm","list","packages","-3"):return "package:"+h.TARGET+"\npackage:"+h.TEST
        self.writes.append(args)
        if args==("shell","ime","set",OLD):self.default=OLD;self.subtype="-1";return ""
        if args==("shell","ime","disable",h.FIXTURE):
            self.enabled.remove(h.FIXTURE);self.setting=OLD+";12";return ""
        if args==("shell","settings","put","secure","selected_input_method_subtype","12"):
            self.subtype="12";return ""
        raise AssertionError("unexpected write")
    def selected_fixture(self):
        self.enabled=sorted([OLD,h.FIXTURE]);self.setting=OLD+";12:"+h.FIXTURE
        self.default=h.FIXTURE;self.subtype="-1"

class ImeHostTest(unittest.TestCase):
    def setUp(self):
        env=patch.dict(h.os.environ,ENV,clear=True);env.start();self.addCleanup(env.stop)

    def test_actual_exact_host_baseline_no_mutation_and_normal_verify(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"route.json";guest=Guest()
            h.prepare(path,guest);self.assertEqual(guest.writes,[])
            self.assertEqual(h.finish(path,0,guest),0);self.assertEqual(guest.writes,[])
            state=json.loads(path.read_text());self.assertEqual(state["state"],"verified")
            self.assertTrue(state["restoredHidden"]);self.assertNotIn("PRIVATE",path.read_text())

    def test_fatal_fallback_only_exact_fixture_and_original_still_red(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"route.json";guest=Guest();h.prepare(path,guest)
            guest.selected_fixture();self.assertEqual(h.finish(path,124,guest),2)
            self.assertEqual(guest.writes,[("shell","ime","set",OLD),
                ("shell","ime","disable",h.FIXTURE),
                ("shell","settings","put","secure","selected_input_method_subtype","12")])
            state=json.loads(path.read_text());self.assertEqual(state["state"],"fallback-red")
            self.assertEqual(state["restored"],state["original"]);self.assertEqual(state["instrumentationExit"],124)
            path.unlink();h.prepare(path,guest);guest.selected_fixture();self.assertEqual(h.finish(path,0,guest),2)

    def test_foreign_or_changed_subtype_inventory_refused_without_write(self):
        for mutation in ("foreign","other-selected","old-disabled","stock-entry"):
            with self.subTest(mutation=mutation),tempfile.TemporaryDirectory() as tmp:
                path=Path(tmp)/"route.json";guest=Guest();h.prepare(path,guest);guest.selected_fixture()
                if mutation=="foreign":guest.installed=sorted(guest.installed+[FOREIGN])
                if mutation=="other-selected":guest.enabled=sorted([OLD,OTHER,h.FIXTURE]);guest.setting=OLD+";12:"+OTHER+":"+h.FIXTURE;guest.default=OTHER
                if mutation=="old-disabled":guest.enabled=[h.FIXTURE];guest.setting=h.FIXTURE
                if mutation=="stock-entry":guest.setting=OLD+";22:"+h.FIXTURE
                with self.assertRaises(ValueError):h.finish(path,124,guest)
                self.assertEqual(guest.writes,[])

    def test_unknown_or_visible_show_state_never_green(self):
        for state in ("true","unknown"):
            with tempfile.TemporaryDirectory() as tmp:
                path=Path(tmp)/"route.json";guest=Guest();guest.show=state
                with self.assertRaises(ValueError):h.prepare(path,guest)
                guest.show="false";path.unlink();h.prepare(path,guest);guest.show=state
                with self.assertRaises(ValueError):h.finish(path,0,guest)
                self.assertEqual(guest.writes,[])

    def test_fenced_disposable_host_only(self):
        h.guest(Guest())
        for name,value in (("GITHUB_ACTIONS","false"),("RUNNER_ENVIRONMENT","self-hosted"),
                           ("UI_API","28"),("UI_DEVICE_ID","standard-phone"),("GITHUB_SHA","no"),("GITHUB_SHA","0"*40),
                           ("GITHUB_RUN_ID","0"),("GITHUB_RUN_ATTEMPT",""),("HIWEAR_IME_PIN",""),
                           ("ANDROID_SERIAL","emulator-5554"),("GITHUB_REPOSITORY","other/repo"),
                           ("GITHUB_WORKFLOW_REF","other/workflow@ref"),("UI_PROFILE","wearos_small_round"),("UI_ROUND","1"),
                           ("UI_AVD","other"),("UI_TARGET","default"),("UI_ARCH","arm64")):
            with patch.dict(h.os.environ,{name:value}):
                with self.assertRaises(ValueError):h.guest(Guest())

    def test_actual_wrong_avd_or_nonwear_characteristic_is_refused(self):
        for attr,value in (("avd","round-watch"),("family","default")):
            guest=Guest();setattr(guest,attr,value)
            with self.assertRaises(ValueError):h.guest(guest)

    def test_baseline_binding_serial_swap_run_attempt_or_profile_are_unusable(self):
        for name,value in (("GITHUB_SHA","b"*40),("GITHUB_RUN_ID","123457"),
                           ("GITHUB_RUN_ATTEMPT","3"),("UI_DEVICE_ID","round-watch")):
            with self.subTest(name=name),tempfile.TemporaryDirectory() as tmp:
                path=Path(tmp)/"route.json";guest=Guest();h.prepare(path,guest);guest.selected_fixture()
                with patch.dict(h.os.environ,{name:value}):
                    with self.assertRaises(ValueError):h.finish(path,124,guest)
                self.assertEqual(guest.writes,[])
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"route.json";guest=Guest();h.prepare(path,guest);guest.selected_fixture();guest.avd="round-watch"
            with patch.dict(h.os.environ,{"UI_DEVICE_ID":"round-watch","UI_PROFILE":"wearos_small_round","UI_ROUND":"1","UI_AVD":"round-watch"}):
                with self.assertRaises(ValueError):h.finish(path,124,guest)
            self.assertEqual(guest.writes,[])
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"route.json";guest=Guest();h.prepare(path,guest);guest.selected_fixture()
            guest.serial="emulator-5554"
            with patch.dict(h.os.environ,{"ANDROID_SERIAL":"emulator-5554","HIWEAR_IME_PIN":"emulator-5554"}):
                with self.assertRaises(ValueError):h.finish(path,124,guest)
            self.assertEqual(guest.writes,[])

    def test_duplicate_oversize_symlink_and_reused_baseline_rejected(self):
        for mode in ("duplicate","oversize","missing","extra","symlink","fifo","hardlink","nonfinite","reuse"):
            with self.subTest(mode=mode),tempfile.TemporaryDirectory() as tmp:
                path=Path(tmp)/"route.json";guest=Guest();h.prepare(path,guest)
                if mode=="reuse":
                    with self.assertRaises(FileExistsError):h.prepare(path,guest)
                else:
                    value=path.read_text()
                    if mode=="duplicate":path.write_text(value.replace('"schema": 2','"schema": 2, "schema": 2'))
                    elif mode=="oversize":path.write_text("x"*(h.MAX_BASELINE+1))
                    elif mode=="missing":
                        obj=json.loads(value);obj.pop("binding");path.write_text(json.dumps(obj))
                    elif mode=="extra":
                        obj=json.loads(value);obj["other"]=1;path.write_text(json.dumps(obj))
                    elif mode=="nonfinite":path.write_text(value.replace('"schema": 2','"schema": NaN'))
                    elif mode=="fifo":path.unlink();h.os.mkfifo(path)
                    elif mode=="hardlink":h.os.link(path,Path(tmp)/"alias.json")
                    else:
                        target=Path(tmp)/"actual.json";path.rename(target);path.symlink_to(target)
                    with self.assertRaises((ValueError,OSError)):h.finish(path,0,guest)
                self.assertEqual(guest.writes,[])

    def test_serial_changes_during_fallback_never_authorize_next_write(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"route.json";guest=Guest();h.prepare(path,guest);guest.selected_fixture()
            def call(*args):
                result=guest(*args)
                if args==("shell","ime","set",OLD):guest.serial="emulator-5554"
                return result
            with self.assertRaises(ValueError):h.finish(path,124,call)
            self.assertEqual(guest.writes,[("shell","ime","set",OLD)])

import json
from contextlib import redirect_stderr
from io import StringIO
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

def pm_dump():
    records=["2 services found:"]
    for i,component in enumerate(sorted(h.FIXTURES)):
        pkg,name=component.split("/",1)
        records += [f"Service #{i}:","  priority=0","  ServiceInfo:",f"    name={name}",f"    packageName={pkg}",
                    "    enabled=true exported=true directBootAware=false",
                    "    permission=android.permission.BIND_INPUT_METHOD","    ApplicationInfo:",
                    f"      packageName={pkg}","      enabled=true"]
    return "\n".join(records)

class RegistrationGuest(Guest):
    def __init__(self,registrations,metadata=None,change_stock=False):
        super().__init__()
        self.registrations=list(registrations);self.reads=0;self.pm_reads=0
        self.metadata=pm_dump() if metadata is None else metadata
        self.change_stock=change_stock
    def __call__(self,*args):
        if args==("shell","ime","list","-a","-s"):
            choice=self.registrations[min(self.reads,len(self.registrations)-1)];self.reads+=1
            self.installed=sorted([OLD,OTHER,*choice])
            if self.change_stock and self.reads>=2:
                self.enabled=[OTHER];self.default=OTHER;self.setting=OTHER
            return super().__call__(*args)
        if args[:4]==("shell","cmd","package","query-services"):
            self.pm_reads+=1
            if "--components" in args:return "\n".join(sorted(h.FIXTURES))
            return self.metadata
        return super().__call__(*args)

class ImeHostTest(unittest.TestCase):
    def setUp(self):
        env=patch.dict(h.os.environ,ENV,clear=True);env.start();self.addCleanup(env.stop)

    def test_failure_phase_only_no_exception_or_ime_identifier(self):
        def invoke(guest,path,action="prepare"):
            # Real prepare/finish logic and CLI error reporting, with synthetic
            # guest transport. No fixture selection on failed preparation.
            fn=getattr(h,action)
            def wrapped(*args,**kwargs):return fn(*args,call=guest,**kwargs)
            args=[action,str(path)]+(["0"] if action=="finish" else [])
            output=StringIO()
            with patch.object(h,action,side_effect=wrapped),redirect_stderr(output):
                self.assertEqual(h.guarded_main(args),2)
            return output.getvalue()
        cases=[(Guest(),"prepare-guest",lambda g:setattr(g,"avd","other")),
               (Guest(),"prepare-snapshot",lambda g:setattr(g,"default","PRIVATE")),
               (Guest(),"prepare-hidden",lambda g:setattr(g,"show","PRIVATE")),
               (RegistrationGuest([],metadata="PRIVATE"),"registration-service-query",lambda g:None)]
        # No real PM/ADB, no raw failure messages or service identifiers in
        # the printed fixed diagnostic.
        for guest,phase,change in cases:
            with self.subTest(phase=phase),tempfile.TemporaryDirectory() as tmp:
                change(guest)
                if isinstance(guest,RegistrationGuest):guest.registrations=[[]]
                message=invoke(guest,Path(tmp)/"route.json")
                self.assertIn("phase="+phase+";",message)
                self.assertNotIn("PRIVATE",message)
                self.assertNotIn(OLD,message)
                self.assertEqual(guest.writes,[])
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"route.json";guest=Guest()
            h.prepare(path,guest);guest.show="true"
            self.assertIn("phase=finish-hidden;",invoke(guest,path,"finish"))
            self.assertEqual(guest.writes,[])
        with patch.object(h,"main",side_effect=lambda argv,phase:(phase("PRIVATE"), (_ for _ in ()).throw(ValueError("PRIVATE")))),redirect_stderr(StringIO()) as out:
            self.assertEqual(h.guarded_main([]),2)
            self.assertIn("phase=unknown;",out.getvalue())
            self.assertNotIn("PRIVATE",out.getvalue())

    def test_actual_package_metadata_exact_and_negative(self):
        self.assertEqual(set(h.parse_package_services(pm_dump())),h.FIXTURES)
        for malformed in (pm_dump().replace("enabled=true exported=true","enabled=false exported=true",1),
                          pm_dump().replace("enabled=true exported=true","enabled=true exported=false",1),
                          pm_dump().replace("android.permission.BIND_INPUT_METHOD","android.permission.OTHER",1),
                          pm_dump().replace("2 services found:","1 services found:",1),
                          pm_dump().replace("Service #1:","Service #0:",1),
                          pm_dump().replace("ServiceInfo:","OtherInfo:",1)):
            with self.assertRaises(ValueError):h.parse_package_services(malformed)

    def test_missing_registry_only_stabilizes_after_exact_pm_and_two_actual_samples(self):
        with tempfile.TemporaryDirectory() as tmp,patch.object(h.time,"sleep",return_value=None):
            path=Path(tmp)/"route.json";guest=RegistrationGuest([[],h.FIXTURES,h.FIXTURES,h.FIXTURES])
            h.prepare(path,guest)
            state=json.loads(path.read_text());diag=json.loads((path.parent/"hiwear-ime-registration.json").read_text())
            self.assertEqual(diag["state"],"registered-stable")
            self.assertFalse(h.FIXTURE in diag["initial"]["installed"])
            self.assertEqual(len(diag["attempts"]),2);self.assertEqual(guest.pm_reads,4)
            self.assertEqual(state["original"],diag["attempts"][-1]["inventory"])
            self.assertEqual(guest.writes,[])

    def test_third_sample_registration_still_needs_a_second_matching_inventory(self):
        with tempfile.TemporaryDirectory() as tmp,patch.object(h.time,"sleep",return_value=None):
            path=Path(tmp)/"route.json"
            guest=RegistrationGuest([[],[],[],h.FIXTURES,h.FIXTURES,h.FIXTURES])
            h.prepare(path,guest)
            diag=json.loads((path.parent/"hiwear-ime-registration.json").read_text())
            self.assertEqual(len(diag["attempts"]),4)
            self.assertEqual(diag["attempts"][2]["inventory"],diag["attempts"][3]["inventory"])
            self.assertEqual(guest.writes,[])

    def test_missing_never_ready_wrong_metadata_and_stock_change_remain_red(self):
        cases=[RegistrationGuest([[]]),RegistrationGuest([[],h.FIXTURES,[]]),
               RegistrationGuest([[]],metadata="No services found"),
               RegistrationGuest([[],h.FIXTURES],change_stock=True)]
        for guest in cases:
            with self.subTest(guest=guest),tempfile.TemporaryDirectory() as tmp,patch.object(h.time,"sleep",return_value=None):
                path=Path(tmp)/"route.json"
                with self.assertRaises(ValueError):h.prepare(path,guest)
                self.assertFalse(path.exists())
                diag=json.loads((path.parent/"hiwear-ime-registration.json").read_text())
                self.assertEqual(diag["state"],"failed")
                self.assertLessEqual(len(diag["attempts"]),h.REGISTRATION_LIMIT)
                self.assertEqual(guest.writes,[])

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

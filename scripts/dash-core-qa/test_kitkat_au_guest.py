"""Offline tests for the API19 geometry/OS evidence guard; no Android runtime claims."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

BASE = Path(__file__).parent
spec = importlib.util.spec_from_file_location("guest", BASE / "kitkat-au-guest.py")
guest = importlib.util.module_from_spec(spec)
spec.loader.exec_module(guest)
RELOC = "WARNING: linker: libdvm.so has text relocations. This is wasting memory and is a security risk. Please fix.\r\n"

class Guest:
    def __init__(self):
        self.scale = 160
        self.size = "240x240"
        self.override = None
        self.window = "mCurrentFocus=Window{42 u0 com.example/Fake}"
        self.logs = ""
        self.packages = "package:android\npackage:com.example.synthetic"
        self.window_status = self.log_status = "\r\nREBILI_EXIT=0\r\r\n"
        self.calls = []
        self.shard = "au"
    def __call__(self, *a):
        self.calls.append(a)
        if a == ("shell", "wm", "size"):
            return RELOC + "Physical size: " + self.size + "\r\n" + ( "Override size: " + self.override + "\r\n" if self.override else "")
        if a == ("get-serialno",):
            return "emulator-" + ("5554" if self.shard == "au" else "5556") + "\n"
        if a == ("emu", "avd", "name"):
            return "dash_" + self.shard + "19\nOK\n"
        if a == ("shell", "wm", "density"):
            return RELOC + "Physical density: " + str(self.scale) + "\r\n"
        if a == ("shell", "dumpsys window windows; echo REBILI_EXIT=$?"):
            return self.window + self.window_status
        if a == ("shell", "pm list packages; echo REBILI_EXIT=$?"):
            return self.packages + "\r\nREBILI_EXIT=0\r\n"
        if a == ("shell", "logcat -d -v brief -s AndroidRuntime:E '*:S'; echo REBILI_EXIT=$?"):
            return self.logs + self.log_status
        raise AssertionError("unexpected guest action")

class Test(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.out = Path(self.tmp.name)
        self.adb = Guest()
    def stage(self, stage): guest.main(stage, self.out, self.adb)
    def test_unchanged_au_and_stock_core_guests(self):
        for s in ("au-boot","pre-square","post-square","pre-round","post-round", "au-end"):
            self.stage(s)
        self.adb.shard = "core"; self.adb.size = "320x640"
        for s in ("core-boot","core-end"): self.stage(s)
        self.assertFalse(any(len(a)>3 and a[:2]==("shell","wm") for a in self.adb.calls))
        self.assertEqual(json.loads((self.out/"kitkat-geometry-core-end.json").read_text())["geometry"],[{"Physical":"320x640"},{"Physical":"160"}])
    def test_existing_failed_run_start_cannot_pass_as_native(self):
        self.adb.size, self.adb.override = "320x640", "240x240"
        with self.assertRaisesRegex(ValueError,"unexpected"): self.stage("au-boot")
    def test_density_and_ambiguous_reporting_fail_closed(self):
        self.adb.scale = 320
        with self.assertRaisesRegex(ValueError,"unexpected"): self.stage("au-boot")
        for raw in ("", "Override size: 240x240", "Physical size: 240x240\nPhysical size: 320x640", "Physical size: 240x240\nunsupported"):
            with self.subTest(raw=raw), self.assertRaises(ValueError):guest.metric(raw,"size")
    def test_old_adb_line_endings_but_not_embedded_control_characters(self):
        want = {"Physical":"320x640","Override":"240x240"}
        for end in ("\n", "\r\n", "\r\r\n"):
            for trailing in ("", end, end*2):
                self.assertEqual(want, guest.metric("Physical size: 320x640"+end+"Override size: 240x240"+trailing, "size"))
        for bad in ("Physical size: 2\r40x240\r\n", "Physical size: 240x240\r\r\r\n",
                    "Physical size: 240x240\r", "Physical size: 240x240\r\r\n\r\r\nOverride size: 320x640\n",
                    "Physical size: 240x240\r\r\nPhysical size: 320x640\n", "Override size: 240x240\r\r\n"):
            with self.subTest(raw=repr(bad)), self.assertRaises(ValueError): guest.metric(bad, "size")
    def test_no_override_stale_second_guest_or_wrong_serial(self):
        with self.assertRaisesRegex(ValueError,"wrong KitKat AVD"): self.stage("core-boot")
        self.adb.shard = "core"
        self.adb.override = "320x480"
        with self.assertRaisesRegex(ValueError,"unexpected"): self.stage("core-end")
    def test_missing_or_failed_probe_never_writes_clean_evidence(self):
        for field, value in [("window", ""), ("window", "Can't find service: window"),
                             ("window", "mCurrentFocus=Window{truncated"),
                             ("window_status", ""), ("log_status", ""),
                             ("window_status", "\nREBILI_EXIT=1\n"),
                             ("log_status", "\nREBILI_EXIT=1\n")]:
            with self.subTest(field=field, value=value):
                self.adb = Guest()
                setattr(self.adb, field, value)
                with self.assertRaisesRegex(ValueError, "collection"):
                    self.stage("post-square")
                self.assertFalse((self.out/"kitkat-os-post-square.json").exists())

    def test_scoped_acore_from_original_os_window_is_visible_and_red(self):
        self.adb.window = "  mCurrentFocus=Window{a91b7d28 u0 Application Error: android.process.acore}\r\n"
        self.stage("pre-square")
        self.adb.window = "mCurrentFocus=null"
        with self.assertRaisesRegex(ValueError,"infrastructure crash"):self.stage("au-end")
        self.assertTrue(json.loads((self.out / "kitkat-os-pre-square.json").read_text())["os_dialog"])
    def test_retryable_boot_requires_real_clean_guest_and_stops_before_install(self):
        self.adb.window = "mCurrentFocus=Window{42 u0 Application Error: android.process.acore}"
        with self.assertRaisesRegex(ValueError,"verified pre-APK"):
            self.stage("au-boot")
        proof=json.loads((self.out/"kitkat-preapk-os-failed.json").read_text())
        self.assertEqual(proof["device_checks"],"NOT_RUN")
        self.assertIs(proof["inventory_clean"],True)
        self.assertEqual(proof["stage"],"au-boot")

    def test_actual_legacy_linker_warning_still_requires_clean_inventory_and_remote_success(self):
        self.adb.window = "mCurrentFocus=Window{42 u0 Application Error: android.process.acore}"
        self.adb.packages = RELOC + "package:android\r\r\npackage:com.example.synthetic"
        with self.assertRaisesRegex(ValueError,"verified pre-APK"):
            self.stage("au-boot")
        proof=json.loads((self.out/"kitkat-preapk-os-failed.json").read_text())
        self.assertIs(proof["inventory_clean"],True)

    def test_noise_never_hides_dirty_or_conflicting_package_evidence(self):
        samples=["package:android\npackage:com.RobinNotBad.BiliClient.re.test",
                 "package:android\npackage:android",
                 "package:android\nREBILI_EXIT=0",
                 "package:android\nREBILI_EXIT=1",
                 "package:android\nWARNING: linker: UNRELATED diagnostic",
                 "package:android\npackage:two bad",
                 "package:andro\rid",
                 ""]
        for sample in samples:
            with self.subTest(sample=sample):
                self.adb.packages=RELOC+sample
                self.adb.window="mCurrentFocus=Window{42 u0 Application Error: android.process.acore}"
                with self.assertRaisesRegex(ValueError,"clean pre-APK inventory"):
                    self.stage("au-boot")
                self.assertFalse((self.out/"kitkat-preapk-os-failed.json").exists())

    def test_dirty_or_unknown_boot_not_retryable(self):
        for inventory in ("package:android\npackage:com.RobinNotBad.BiliClient.re.test",
                          "Bad data", "package:android\npackage:android"):
            with self.subTest(inventory=inventory):
                self.adb.packages=inventory
                self.adb.window="mCurrentFocus=Window{42 u0 Application Error: android.process.acore}"
                with self.assertRaisesRegex(ValueError,"clean pre-APK inventory"):
                    self.stage("au-boot")
                self.assertFalse((self.out/"kitkat-preapk-os-failed.json").exists())

    def test_core_failure_observes_actual_acore_without_end_or_dialog_interaction(self):
        self.adb.shard = "core"; self.adb.size = "320x640"
        self.stage("core-boot")
        self.adb.window = "mCurrentFocus=Window{a91b7d28 u0 Application Error: android.process.acore}"
        self.stage("core-failure")
        evidence=json.loads((self.out/"kitkat-os-core-failure.json").read_text())
        self.assertTrue(evidence["os_dialog"])
        self.assertTrue((self.out/"kitkat-os-failed.txt").is_file())
        self.assertFalse((self.out/"kitkat-os-core-end.json").exists())
        self.assertFalse((self.out/"kitkat-geometry-core-end.json").exists())
        self.assertFalse(any("input" in call for call in self.adb.calls))
        with self.assertRaisesRegex(ValueError,"infrastructure crash"):
            self.stage("core-end")

    def test_email_post_failure_identity_is_bounded_non_authorizing_and_preserved(self):
        self.adb.shard="core"; self.adb.size="320x640"
        self.adb.window="mCurrentFocus=Window{42 u0 Application Error: com.android.email}"
        self.adb.logs=("\n".join(("E/AndroidRuntime( 901): FATAL EXCEPTION: main",
                                  "E/AndroidRuntime( 901): Process: com.android.email, PID: 901",
                                  "E/AndroidRuntime( 901): java.lang.RuntimeException: PRIVATE_SENTINEL")))
        self.stage("core-failure")
        data=(self.out/"kitkat-email-core-failure.json").read_text()
        proof=json.loads(data)
        self.assertEqual(proof,{"schema":1,"scope":"post-failure-only","focus_unique":True,"email_focus":True,
                                "log_scan_complete":True,"email_fatal_seen":True,
                                "multiple_fatal_pids":False,"retry_authorized":False})
        self.assertNotIn("PRIVATE_SENTINEL",data)
        self.assertNotIn("901",data)
        self.assertFalse((self.out/"kitkat-os-failed.txt").exists())
        self.assertFalse((self.out/"kitkat-preapk-os-failed.json").exists())
        self.assertFalse((self.out/"kitkat-os-core-end.json").exists())
        for window,logs in (
            (self.adb.window, self.adb.logs.replace("PID: 901","PID: 902")),
            (self.adb.window, self.adb.logs.replace("FATAL EXCEPTION: main","unrelated")),
            (self.adb.window, self.adb.logs.replace("Process: com.android.email","Process: com.RobinNotBad.BiliClient.re.test")),
            (self.adb.window, "E/AndroidRuntime( 902): FATAL EXCEPTION: main\n"+self.adb.logs.splitlines()[1]),
            (self.adb.window, "\n".join("E/AndroidRuntime(%d): FATAL EXCEPTION: main"%x for x in range(257))),
            (self.adb.window, "\n".join(["noise"]*16385))):
            with self.subTest(window=window,bytes=len(logs)):
                value=guest.email_failure_evidence(window,logs)
                self.assertIs(value["email_fatal_seen"],False)
                self.assertIs(value["retry_authorized"],False)
        for window in (self.adb.window+"\nmCurrentFocus=null","mCurrentFocus=Window{42 u0 com.android.email}",
                       "mCurrentFocus=Window{42 u0 Application Error: com.android.email.other}",
                       "mCurrentFocus=Window{42 u0 Application Error: com.RobinNotBad.BiliClient.re.test}"):
            value=guest.email_failure_evidence(window,self.adb.logs)
            self.assertFalse(value["email_focus"])
            self.assertFalse(value["retry_authorized"])

    def test_pid_bound_frames_only_no_message_data(self):
        lines = [
            "E/AndroidRuntime( 901): FATAL EXCEPTION: main",
            "E/AndroidRuntime( 901): Process: android.process.acore, PID: 901",
            "E/AndroidRuntime( 901): java.lang.IllegalArgumentException: DO_NOT_EMIT",
            "E/AndroidRuntime( 902):     at com.android.unrelated.Sensitive.lookup(Private.java:1)",
            "E/AndroidRuntime( 901):     at com.android.providers.contacts.Fake.load(Fake.java:2)",
            "E/AndroidRuntime( 901): Process: com.example.unrelated, PID: 901",
            "E/AndroidRuntime( 901):     at com.android.unrelated.PostReuse.lookup(Fake.java:1)",
        ]
        self.adb.logs = "\n".join(lines)
        self.stage("post-round")
        self.assertEqual(json.loads((self.out / "kitkat-os-post-round.json").read_text()),
                         {"os_dialog":False,"acore_crash":True,"acore_frames":["java.lang.IllegalArgumentException","com.android.providers.contacts.Fake.load"]})
        self.adb.logs = ""
        with self.assertRaises(ValueError):self.stage("au-end")
    def test_unknown_and_product_not_mislabeled_as_os_and_never_clicked(self):
        for pkg in ("com.RobinNotBad.BiliClient.re.test", "android.process.acoreX"):
            self.adb.window = "mCurrentFocus=Window{a91b7d28 u0 Application Error: " + pkg + "}"
            self.adb.logs = "E/AndroidRuntime( 921): Process: android.process.acore, PID: 300"
            self.stage("post-square")
            self.assertFalse((self.out/"kitkat-os-failed.txt").exists())
            self.assertFalse(json.loads((self.out/"kitkat-os-post-square.json").read_text())["os_dialog"])
        self.assertFalse(any("input" in a for a in self.adb.calls))

if __name__ == "__main__":unittest.main()

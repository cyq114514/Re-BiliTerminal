"""Synthetic guest command fixtures. Never touch a local or attached Android device."""
import copy
import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from wear_ime import prepare, restore, verify_route, snapshot

HAND = "com.google.android.apps.handwriting.ime/.HandwritingIME"
LATIN = "com.google.android.wearable.input.latin/.LatinIME"
SECOND = "com.android.inputmethod.latin/.LatinIME"

class Guest:
    def __init__(self, installed=(HAND,LATIN), enabled=(HAND,), system=None, fail=False):
        self.installed=list(installed)
        self.enabled=list(enabled)
        self.system=list(system if system is not None else {c.split("/")[0] for c in installed})
        self.default=HAND
        self.subtype="42"
        self.commands=[]
        self.fail=fail

    def __call__(self, *a):
        if a == ("shell","ime","list","-a","-s"): return "\n".join(self.installed)
        if a == ("shell","ime","list","-s"): return "\n".join(self.enabled)
        if a == ("shell","pm","list","packages","-s"): return "\n".join("package:"+p for p in self.system)
        if a[:4] == ("shell","settings","get","secure"):
            return {"default_input_method":self.default, "enabled_input_methods":":".join(self.enabled),
                    "selected_input_method_subtype": self.subtype}[a[4]]
        self.commands.append(a)
        if a[:3] == ("shell","ime","enable"): self.enabled.append(a[3])
        elif a[:3] == ("shell","ime","disable"): self.enabled.remove(a[3])
        elif a[:3] == ("shell","ime","set"):
            self.default=a[3]; self.subtype="-1"
            if self.fail and a[3] == LATIN:
                raise RuntimeError("synthetic selection failed after changing state")
        elif a[:5] == ("shell","settings","put","secure","selected_input_method_subtype"): self.subtype=a[5]
        elif a == ("shell","settings","delete","secure","selected_input_method_subtype"): self.subtype="null"
        else: raise AssertionError(a)
        return "ok"

class StockImeRouteTest(unittest.TestCase):
    def fixture(self, temp, **kwargs):
        return Path(temp)/"wear-ime-route.json", Guest(**kwargs)

    def test_select_exact_system_component_and_restore_original_default_enabled_subtype(self):
        for enabled in ((HAND,), (HAND,LATIN)):
            with self.subTest(enabled=enabled), tempfile.TemporaryDirectory() as temp:
                route, guest=self.fixture(temp,enabled=enabled)
                original=snapshot(guest)
                prepare(route,guest)
                self.assertEqual(guest.default,LATIN)
                self.assertEqual(json.loads(route.read_text())["handwriting"],"NOT_RUN")
                restore(route,guest)
                self.assertEqual(snapshot(guest),original)
                data=json.loads(route.read_text())
                verify_route(data,LATIN,LATIN.split("/")[0])
                self.assertEqual(("shell","ime","enable",LATIN) in guest.commands,LATIN not in enabled)
                self.assertEqual(("shell","ime","disable",LATIN) in guest.commands,LATIN not in enabled)

    def test_absent_ambiguous_nonsystem_or_original_only_records_inventory_without_writes(self):
        options=[{"installed":(HAND,)},{"installed":(HAND,LATIN,SECOND)},
                 {"system":[HAND.split("/")[0]]}]
        for kwargs in options:
            with self.subTest(kwargs=kwargs), tempfile.TemporaryDirectory() as temp:
                route, guest=self.fixture(temp,**kwargs)
                with self.assertRaises(ValueError):prepare(route,guest)
                self.assertEqual(guest.commands,[])
                self.assertEqual(json.loads(route.read_text())["original"],snapshot(guest))
                restore(route,guest)
                self.assertEqual(guest.commands,[])
                data=json.loads(route.read_text())
                with self.assertRaises(ValueError):verify_route(data,LATIN,LATIN.split("/")[0])

    def test_no_alternative_when_actual_selected_stock_is_the_only_keyboard(self):
        with tempfile.TemporaryDirectory() as temp:
            route, guest=self.fixture(temp,installed=(LATIN,),enabled=(LATIN,))
            guest.default=LATIN
            with self.assertRaises(ValueError):prepare(route,guest)
            self.assertEqual(guest.commands,[])
            self.assertEqual(json.loads(route.read_text())["selected"],None)
            self.assertEqual(json.loads((route.parent/"wear-ime-inventory.json").read_text())["default"],LATIN)

    def test_partial_selection_failure_can_restore_without_success_receipt(self):
        with tempfile.TemporaryDirectory() as temp:
            route, guest=self.fixture(temp,fail=True)
            original=snapshot(guest)
            with self.assertRaises(RuntimeError):prepare(route,guest)
            self.assertEqual(guest.default,LATIN)
            restore(route,guest)
            self.assertEqual(snapshot(guest),original)
            with self.assertRaises(ValueError):verify_route(json.loads(route.read_text()),LATIN,LATIN.split("/")[0])

    def test_partial_normal_restore_can_be_completed_once_without_unrelated_mutation(self):
        class PartialRestoreGuest(Guest):
            def __init__(self, fail_after_disable):
                super().__init__()
                self.fail_disable = True
                self.fail_after_disable = fail_after_disable

            def __call__(self, *a):
                if self.fail_disable and a == ("shell", "ime", "disable", LATIN):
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
                self.assertEqual(LATIN in guest.enabled, not after)
                self.assertEqual(json.loads(route.read_text())["state"], "prepared")
                with self.assertRaises(ValueError):
                    verify_route(json.loads(route.read_text()), LATIN, LATIN.split("/")[0])
                restore(route, guest)
                self.assertEqual(snapshot(guest), original)
                self.assertEqual(guest.commands.count(("shell", "ime", "set", HAND)), 1)
                self.assertEqual(guest.commands.count(("shell", "ime", "disable", LATIN)), 1 if after else 2)
                verify_route(json.loads(route.read_text()), LATIN, LATIN.split("/")[0])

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
            with self.assertRaises(ValueError):verify_route(data,LATIN,HAND.split("/")[0])
            for key,value in (("state","prepared"),("handwriting","PASS"),("selected",SECOND),
                              ("candidates",[LATIN,SECOND]),("prepared",data["original"]),
                              ("restored",data["prepared"])):
                bad=copy.deepcopy(data);bad[key]=value
                with self.subTest(key=key),self.assertRaises(ValueError):verify_route(bad,LATIN,LATIN.split("/")[0])

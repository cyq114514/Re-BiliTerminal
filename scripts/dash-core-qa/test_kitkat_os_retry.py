"""Offline contract: only the exact KitKat OS crash retries, once, on a fresh guest."""
import importlib.util
import io
import stat
import json
import subprocess
import sys
import socket
import tempfile
import time
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock


BASE = Path(__file__).parent
spec = importlib.util.spec_from_file_location("kitkat_retry", BASE / "kitkat-os-retry.py")
retry = importlib.util.module_from_spec(spec)
spec.loader.exec_module(retry)
WORKFLOW = BASE.parent.parent / ".github/workflows/indexed-dash-compat.yml"


def clock():
    start = str(time.monotonic_ns())
    return dict(GITHUB_JOB="device", GITHUB_SHA="a"*40, GITHUB_RUN_ID="17", GITHUB_RUN_ATTEMPT="2",
                DASH_START_NS=start, DASH_ANCHOR=f"device:19:{'a'*40}:17:2:{start}")


class KitKatOsRetryTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.env = {"DASH_REWRITE_OUTPUT": str(self.root), "ANDROID_SERIAL":"emulator-5554",
                    "GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted",
                    **clock()}

    def boot_failure(self, out, retry_count=0):
        (out / "kitkat-os-failed.txt").write_bytes(retry.MARKER)
        serial, stage, avd="emulator-5554","au-boot","dash_au19"
        def write(p,d):p.write_text(json.dumps(d))
        write(out/"kitkat-preapk-os-failed.json",{"schema":1,"serial":serial,"stage":stage,
              "avd":avd,"inventory_clean":True,"device_checks":"NOT_RUN"})
        write(out/"kitkat-geometry-au-boot.json",{"serial":serial,"avd":avd,
              "stage":stage,"geometry":[{"Physical":"240x240"},{"Physical":"160"}]})
        write(out/"kitkat-os-au-boot.json",{"os_dialog":True,"acore_crash":False,
                                            "acore_frames":["java.lang.IllegalStateException"]})
        write(out.parent/"emulator-preflight-emulator-5554-attempt1.json",{
              "schema":1,"preflight_only":True,"preflight_attempt":"1","preflight":"READY_FOR_FENCE",
              "serial":serial,"expected_api":"19","observed_api":"19","expected_abi":None,"observed_abi":None,
              "retries":[{"reason":"ADB_OFFLINE"}]*retry_count,"device_checks":"NOT_RUN","merge_authorized":False,
              "sha":self.env.get("GITHUB_SHA"),"run":self.env.get("GITHUB_RUN_ID"),
              "run_attempt":self.env.get("GITHUB_RUN_ATTEMPT"),"category":"NONE","phase":"complete","rc":0})

    def retry(self, attempt, restart=None):
        restarts = []

        def restart_fn(env, shard, root):
            restarts.append((env, shard, root))
            if restart is not None:
                restart(env, shard, root)

        code = retry.retry_once(
            "debug.apk",
            "tests.apk",
            "au",
            self.env,
            run_attempt_fn=attempt,
            restart_fn=restart_fn,
            root=self.root,
        )
        return code, restarts

    def test_no_marker_fails_without_restart_or_archive(self):
        calls = []

        def attempt(debug, tests, shard, env):
            calls.append(shard)
            (self.root / shard).mkdir()
            return 3

        code, restarts = self.retry(attempt)
        self.assertEqual((code, calls, restarts), (3, ["au"], []))
        self.assertFalse((self.root / "kitkat-os-retry").exists())

    def test_attempt_runs_the_fence_then_the_api19_shard(self):
        calls = []

        class Result:
            returncode = 0

        def fake_run(command, **kwargs):
            calls.append((command, kwargs["env"]))
            return Result()

        env = {"PATH": "/usr/bin"}
        with mock.patch.object(retry.subprocess, "run", side_effect=fake_run):
            code = retry.run_attempt("debug.apk", "tests.apk", "core", env)
        self.assertEqual(code, 0)
        self.assertEqual(
            calls,
            [
                (
                    ["bash", str(BASE.parent / "ci-isolate-emulator.sh"), "dash-fixture"],
                    env,
                ),
                (
                    [
                        "bash",
                        str(BASE / "run-device.sh"),
                        "19",
                        "debug.apk",
                        "tests.apk",
                        "core",
                    ],
                    env,
                ),
            ],
        )

    def test_wrong_or_non_exact_marker_is_terminal(self):
        bad_markers = (
            b"OS_INFRA_FAILURE: android.process.acore",
            b"OS_INFRA_FAILURE: android.process.acore\r\n",
            b" OS_INFRA_FAILURE: android.process.acore\n",
            b"FAIL: java.lang.AssertionError\n",
            b"",
        )
        for index, marker in enumerate(bad_markers):
            with self.subTest(marker=marker):
                root = self.root / ("case-%d" % index)
                root.mkdir(parents=True, exist_ok=True)
                self.root = root
                self.env = dict(self.env,DASH_REWRITE_OUTPUT=str(self.root),ANDROID_SERIAL="emulator-5554")

                def attempt(debug, tests, shard, env, marker=marker):
                    (self.root / shard).mkdir()
                    (self.root / shard / "kitkat-os-failed.txt").write_bytes(marker)
                    return 4

                code, restarts = self.retry(attempt)
                self.assertEqual((code, restarts), (4, []))
                self.assertFalse((self.root / "kitkat-os-retry").exists())

    def test_late_or_unbound_restart_keeps_first_failure(self):
        for late in (True, False):
            with self.subTest(late=late), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                env = self.env.copy()
                if not late:
                    env.pop("DASH_ANCHOR")
                calls = []
                def attempt(*args):
                    calls.append(args[2])
                    (root / "au").mkdir()
                    self.boot_failure(root / "au")
                    return 1
                restart = mock.Mock()
                now = int(env["DASH_START_NS"]) + (2039 if late else 1)*10**9
                with mock.patch.object(time, "monotonic_ns", return_value=now):
                    rc = retry.retry_once("debug", "tests", "au", env, root=root,
                                          run_attempt_fn=attempt, restart_fn=restart)
                self.assertNotEqual(rc, 0)
                self.assertEqual(calls, ["au"])
                restart.assert_not_called()
                self.assertEqual((root/"kitkat-os-retry/au-attempt1/kitkat-os-failed.txt").read_bytes(),
                                 retry.MARKER)

    def test_elapsed_after_shutdown_never_spawns(self):
        env = dict(self.env, ANDROID_SDK_ROOT="/sdk", KITKAT_RETRY_EMULATOR_OPTIONS="-no-window")
        spawn = mock.Mock()
        now = int(env["DASH_START_NS"]) + 1700*10**9
        def run(cmd, **kwargs):
            return subprocess.CompletedProcess(cmd, 0, "List of devices attached\n\n")
        with mock.patch.object(Path, "is_file", return_value=True), \
                mock.patch.object(retry, "_avd_lock_count", return_value=0), \
                mock.patch.object(retry, "_observe_shutdown_start"), \
                mock.patch.object(time, "monotonic_ns", return_value=now), \
                self.assertRaisesRegex(RuntimeError, "insufficient shared launch"):
            retry.restart_emulator(env, "au", self.root, run=run, popen=spawn,
                                   sleep=lambda _: None, port_state=lambda _: "free")
        spawn.assert_not_called()

    def test_shortened_probe_window_is_not_reset_after_emulator_spawn(self):
        sdk = self.root / "sdk"; (sdk / "emulator").mkdir(parents=True)
        (sdk / "emulator/emulator").touch()
        (self.root / "dash_au19.avd").mkdir()
        env = dict(self.env, ANDROID_SDK_ROOT=str(sdk), ANDROID_AVD_HOME=str(self.root),
                   KITKAT_RETRY_EMULATOR_OPTIONS="-no-window", GITHUB_ACTIONS="false")
        start_ns = int(env["DASH_START_NS"])
        # At post-close t=1688, exactly 12s for boot; spawn consumes 4s.
        t = [1686.0]; probes = []; setup = []
        def sleep(seconds):
            t[0] += seconds
        def run(cmd, **kwargs):
            if "getprop" in cmd:
                probes.append(kwargs["timeout"])
                sleep(kwargs["timeout"])
                return subprocess.CompletedProcess(cmd,0,"1")  # a late positive is NOT boot proof
            if "settings" in cmd or "input" in cmd:
                setup.append(cmd)
            return subprocess.CompletedProcess(cmd,0,"List of devices attached\n\n")
        def spawn(*args,**kwargs):
            sleep(4)
            return mock.Mock(poll=lambda: None)
        with mock.patch.object(time, "monotonic_ns", side_effect=lambda: start_ns+int(t[0]*10**9)), \
                self.assertRaisesRegex(RuntimeError,"boot timed out"):
            retry.restart_emulator(env,"au",self.root,run=run,popen=spawn,sleep=sleep,
                                   monotonic=lambda:t[0],port_state=lambda _: "free")
        self.assertEqual(probes,[8])
        self.assertEqual(setup,[])

    def test_exact_marker_retries_once_and_preserves_the_failed_shard(self):
        calls = []

        def attempt(debug, tests, shard, env):
            calls.append(shard)
            out = self.root / shard
            out.mkdir()
            if len(calls) == 1:
                self.boot_failure(out)
                return 1
            (out / "fresh.txt").write_text("second guest")
            return 0

        def restart(env, shard, root):
            self.assertEqual(env, self.env)
            self.assertEqual(shard, "au")
            self.assertEqual(root, self.root)
            self.assertFalse((self.root / shard).exists())

        code, restarts = self.retry(attempt, restart)
        self.assertEqual(code, 0)
        self.assertEqual(calls, ["au", "au"])
        self.assertEqual(len(restarts), 1)
        archived = self.root / "kitkat-os-retry" / "au-attempt1"
        self.assertEqual((archived / "kitkat-os-failed.txt").read_bytes(), retry.MARKER)
        self.assertEqual(json.loads((archived/"kitkat-os-au-boot.json").read_text()),
                         {"os_dialog":True,"acore_crash":False,
                          "acore_frames":["java.lang.IllegalStateException"]})
        self.assertTrue((self.root/"emulator-preflight-emulator-5554-attempt1.json").is_file())
        self.assertEqual((self.root / "au" / "fresh.txt").read_text(), "second guest")
        self.assertFalse((self.root / "au" / "kitkat-os-failed.txt").exists())

    def test_second_os_failure_is_terminal_and_never_retried_again(self):
        calls = []
        restarts = []

        def attempt(debug, tests, shard, env):
            calls.append(shard)
            out = self.root / shard
            out.mkdir()
            if len(calls)==1:
                self.boot_failure(out)
                self.assertEqual(env["CI_PREFLIGHT_ATTEMPT"],"1")
            else:
                self.assertEqual(env["CI_PREFLIGHT_ATTEMPT"],"2")
                (out / "kitkat-os-failed.txt").write_bytes(retry.MARKER)
            return 2 if len(calls) == 1 else 5

        def restart(env, shard, root):
            restarts.append(shard)

        code = retry.retry_once(
            "debug.apk",
            "tests.apk",
            "au",
            self.env,
            run_attempt_fn=attempt,
            restart_fn=restart,
            root=self.root,
        )
        self.assertEqual((code, calls, restarts), (5, ["au", "au"], ["au"]))
        self.assertTrue((self.root / "au" / "kitkat-os-failed.txt").is_file())
        self.assertTrue(
            (self.root / "kitkat-os-retry" / "au-attempt1" / "kitkat-os-failed.txt").is_file()
        )

    def test_product_or_evidence_failure_cannot_retry_even_with_os_marker(self):
        for condition in ("post-product","marker-only","transport-retried","wrong-window","wrong-geometry","missing-proof"):
            with self.subTest(condition=condition), tempfile.TemporaryDirectory() as tmp:
                self.root=Path(tmp)
                self.env=dict(self.env,DASH_REWRITE_OUTPUT=tmp,ANDROID_SERIAL="emulator-5554")
                def attempt(debug,tests,shard,env):
                    out=self.root/shard;out.mkdir()
                    if condition=="marker-only":
                        (out/"kitkat-os-failed.txt").write_bytes(retry.MARKER)
                    else:
                        self.boot_failure(out, retry_count=int(condition=="transport-retried"))
                    if condition=="post-product":
                        (out/"apk-install-started.txt").write_text("APK_INSTALL_STARTED\n")
                        (out/"original-assertion.txt").write_text("product assertion failed")
                    if condition=="wrong-window":
                        (out/"kitkat-os-au-boot.json").write_text('{"os_dialog":false,"acore_crash":false}')
                    if condition=="wrong-geometry":
                        (out/"kitkat-geometry-au-boot.json").write_text("{}")
                    if condition=="missing-proof":
                        (out/"kitkat-preapk-os-failed.json").unlink()
                    return 3
                code,restarts=self.retry(attempt)
                self.assertEqual((code,restarts),(3,[]))
                self.assertTrue((self.root/"au"/"kitkat-os-failed.txt").is_file())
                if condition=="post-product":self.assertTrue((self.root/"au"/"original-assertion.txt").is_file())

    def test_cannot_retry_without_current_hosted_identity_or_with_malformed_proof(self):
        faults=("missing-identity","missing-hosted","zero-sha","bad-run","bad-attempt",
                "stale-run","stale-attempt","wrong-phase","bad-rc","wrong-schema",
                "duplicate","link-meta","link-crash","later-xml","earlier-output")
        for fault in faults:
            with self.subTest(fault=fault), tempfile.TemporaryDirectory() as tmp:
                self.root=Path(tmp)
                self.env=dict(DASH_REWRITE_OUTPUT=tmp,ANDROID_SERIAL="emulator-5554",
                              GITHUB_ACTIONS="true",RUNNER_ENVIRONMENT="github-hosted",
                              GITHUB_SHA="a"*40,GITHUB_RUN_ID="17",GITHUB_RUN_ATTEMPT="2")
                if fault=="missing-identity":
                    for k in ("GITHUB_SHA","GITHUB_RUN_ID","GITHUB_RUN_ATTEMPT"):self.env.pop(k)
                if fault=="missing-hosted":self.env.pop("GITHUB_ACTIONS")
                if fault=="zero-sha":self.env["GITHUB_SHA"]="0"*40
                if fault=="bad-run":self.env["GITHUB_RUN_ID"]="0"
                if fault=="bad-attempt":self.env["GITHUB_RUN_ATTEMPT"]="02"
                def attempt(debug,tests,shard,env):
                    out=self.root/shard;out.mkdir()
                    self.boot_failure(out)
                    meta=out.parent/"emulator-preflight-emulator-5554-attempt1.json"
                    edits={"stale-run":{"run":"16"},"stale-attempt":{"run_attempt":"1"},
                           "wrong-phase":{"phase":"packages"},"bad-rc":{"rc":True},
                           "wrong-schema":{"schema":True}}
                    if fault in edits:
                        data=json.loads(meta.read_text());data.update(edits[fault]);meta.write_text(json.dumps(data))
                    if fault=="duplicate":meta.write_text('{"run":"17",'+meta.read_text()[1:])
                    if fault.startswith("link-"):
                        link=meta if fault=="link-meta" else out/"kitkat-os-au-boot.json"
                        moved=self.root/"redirected";link.rename(moved);link.symlink_to(moved)
                    if fault=="later-xml":(out/"TEST-ui.xml").write_text("<result/>")
                    if fault=="earlier-output":(out/"apk-install-started.txt").symlink_to(self.root/"missing")
                    return 9
                code,restarts=self.retry(attempt)
                self.assertEqual((code,restarts),(9,[]))
                self.assertTrue((self.root/"au"/"kitkat-os-failed.txt").exists())

    def test_existing_archive_refuses_a_second_retry(self):
        old = self.root / "kitkat-os-retry" / "au-attempt1"
        old.mkdir(parents=True)
        restarts = []

        def attempt(debug, tests, shard, env):
            out = self.root / shard
            out.mkdir()
            self.boot_failure(out)
            return 1

        code = retry.retry_once(
            "debug.apk",
            "tests.apk",
            "au",
            self.env,
            run_attempt_fn=attempt,
            restart_fn=lambda *args: restarts.append(args),
            root=self.root,
        )
        self.assertEqual((code, restarts), (1, []))
        self.assertTrue(old.is_dir())

    def test_loopback_ownership_probe_does_not_clear_an_occupied_port(self):
        for family, address in ((socket.AF_INET, "127.0.0.1"), (socket.AF_INET6, "::1")):
            with self.subTest(address=address):
                with socket.socket(family, socket.SOCK_STREAM) as old:
                    old.bind((address, 0))
                    old.listen()
                    port = old.getsockname()[1]
                    self.assertEqual(retry._loopback_port(port), "busy")
                    self.assertEqual(retry._loopback_port(port), "busy")
                self.assertEqual(retry._loopback_port(port), "free")

    def test_shutdown_refuses_busy_locks_live_or_unverifiable_transport_and_late_proof(self):
        # Each case runs the real restart entry through its full 120s budget
        # using a monotonic test clock; none may launch or remove live locks.
        for name, state, locked, expect in [
                ("held-lock", "empty", True, "adb=absent, avd-locks=1"),
                ("live", "device", False, "adb=device, avd-locks=0"),
                ("offline", "offline", False, "adb=offline, avd-locks=0"),
                ("other", "foreign", False, "adb=unexpected-inventory, avd-locks=0"),
                ("adb-failure", "error", False, "adb=query-error, avd-locks=0"),
                ("malformed", "bad", False, "adb=unknown, avd-locks=0"),
                ("query-timeout", "timeout", False, "adb=query-timeout, avd-locks=0"),
                ("kill-timeout", "device", False, "emu-kill=timeout, adb=device"),
                ("late", "late", False, "adb=absent, avd-locks=0"),
                ("console-port", "empty", False, "console-port=busy, adb-port=free"),
                ("adb-port", "empty", False, "console-port=free, adb-port=busy"),
                ("port-query", "empty", False, "console-port=unknown"),
                ("missing-avd", "empty", False, "adb=absent, avd-locks=unknown")]:
            with self.subTest(name=name):
                case = self.root / name
                emulator = case / "emulator/emulator"
                emulator.parent.mkdir(parents=True)
                emulator.touch()
                avd = case / "dash_au19.avd"
                if name != "missing-avd":
                    avd.mkdir()
                if locked:
                    (avd / "hardware-qemu.ini.lock").touch()
                env = dict(self.env, ANDROID_SDK_ROOT=str(case), ANDROID_AVD_HOME=str(case),
                           KITKAT_RETRY_EMULATOR_OPTIONS="-no-window")
                now = [0.0]

                def sleep(seconds):
                    now[0] += seconds

                def run(cmd, **kwargs):
                    timeout = kwargs["timeout"]
                    self.assertGreater(timeout, 0)
                    self.assertLessEqual(timeout, 120 - now[0])
                    if cmd[-2:] == ["emu", "kill"]:
                        if name == "kill-timeout":
                            sleep(timeout)
                            raise subprocess.TimeoutExpired(cmd, timeout)
                        return subprocess.CompletedProcess(cmd, 0)
                    self.assertEqual(cmd, ["adb", "devices"])
                    if state == "timeout":
                        sleep(timeout)
                        raise subprocess.TimeoutExpired(cmd, timeout)
                    if state == "late":
                        # Simulate a delayed host scheduling the caller after the deadline.
                        sleep(120)
                    rows = {"device": "emulator-5554\tdevice\n", "offline": "emulator-5554\toffline\n",
                            "foreign": "emulator-5556\tdevice\n"}.get(state, "")
                    out = "unknown" if state == "bad" else "List of devices attached\n" + rows + "\n"
                    return subprocess.CompletedProcess(cmd, 1 if state == "error" else 0, out)

                def ports(port):
                    if name == "port-query":
                        return "unknown"
                    busy = 5554 if name == "console-port" else 5555 if name == "adb-port" else None
                    return "busy" if port == busy else "free"

                launch = mock.Mock()
                with mock.patch.object(retry, "_observe_shutdown_start", return_value=("unobserved",None,{})), \
                        mock.patch.object(retry, "_write_shutdown_observation"), \
                        self.assertRaises(RuntimeError) as caught:
                    retry.restart_emulator(env, "au", case, run=run, popen=launch,
                                           sleep=sleep, monotonic=lambda: now[0], port_state=ports)
                self.assertIn(expect, str(caught.exception))
                self.assertEqual(now[0], 120)
                launch.assert_not_called()
                self.assertEqual((avd / "hardware-qemu.ini.lock").exists(), locked)

    def test_fresh_guest_reuses_the_same_serial_port_and_avd_with_wipe_data(self):
        sdk = self.root / "sdk"
        (sdk / "emulator").mkdir(parents=True)
        emulator = sdk / "emulator" / "emulator"
        emulator.write_text("")
        env = {
            **self.env,
            "ANDROID_SERIAL": "emulator-5556",
            "EMULATOR_PORT": "5556",
            "ANDROID_SDK_ROOT": str(sdk),
            "ANDROID_AVD_HOME": str(self.root / "avd"),
            "KITKAT_RETRY_EMULATOR_OPTIONS": (
                "-no-window -gpu swiftshader_indirect -noaudio -no-snapshot"
            ),
        }
        (self.root / "avd" / "dash_core19.avd").mkdir(parents=True)
        calls = []
        launches = []
        transport_states = iter(("emulator-5556\tdevice\n", "emulator-5556\toffline\n", "", ""))
        port_samples = []
        def ports(port):
            port_samples.append(port)
            # Transport disappeared on sample 3; old guest still owns console.
            return "busy" if len(port_samples) == 5 else "free"

        class Result:
            def __init__(self, code, out=""):
                self.returncode = code
                self.stdout = out

        def run(command, **kwargs):
            calls.append(command)
            if command[-2:] == ["emu", "kill"]:
                return Result(0)
            if command == ["adb", "devices"]:
                return Result(0, "List of devices attached\n" + next(transport_states) + "\n")
            if command[-2:] == ["getprop", "sys.boot_completed"]:
                return Result(0, "1\n")
            return Result(0)

        class Process:
            def poll(self):
                return None

        def popen(command, **kwargs):
            launches.append((command, kwargs))
            return Process()

        with mock.patch.object(retry, "_observe_shutdown_start", return_value=("unobserved",None,{})), \
                mock.patch.object(retry, "_write_shutdown_observation") as write:
            retry.restart_emulator(
                env,
                "core",
                self.root,
                run=run,
                popen=popen,
                sleep=lambda seconds: None,
                monotonic=lambda: 0,
                port_state=ports,
            )
            write.assert_not_called()
        self.assertEqual(port_samples, [5556, 5557] * 4)
        self.assertEqual(
            launches[0][0],
            [
                str(emulator),
                "-port",
                "5556",
                "-avd",
                "dash_core19",
                "-no-window",
                "-gpu",
                "swiftshader_indirect",
                "-noaudio",
                "-no-snapshot",
                "-wipe-data",
            ],
        )
        self.assertTrue(launches[0][1]["start_new_session"])
        self.assertEqual(launches[0][1]["env"], env)
        self.assertIn(
            ["adb", "-s", "emulator-5556", "shell", "input", "keyevent", "82"],
            calls,
        )
        for setting in (
            "window_animation_scale",
            "transition_animation_scale",
            "animator_duration_scale",
        ):
            self.assertIn(
                [
                    "adb",
                    "-s",
                    "emulator-5556",
                    "shell",
                    "settings",
                    "put",
                    "global",
                    setting,
                    "0.0",
                ],
                calls,
            )


    def test_real_lock_types_and_exclusive_sibling_never_read_or_replace_files(self):
        home=self.root/"avdhome";avd=home/"dash_au19.avd";avd.mkdir(parents=True)
        keep=self.root/"private-name";keep.write_bytes(b"do-not-read")
        (avd/"hardware-qemu.ini.lock").touch()
        (avd/"multiinstance.lock").mkdir()
        (avd/"unknown-private-name.lock").symlink_to(keep)
        env=dict(self.env,ANDROID_AVD_HOME=str(home))
        snapshot=retry._observe_locks(env,"dash_au19")
        self.assertEqual(snapshot,{"status":"complete","types":{"hardware-qemu.ini.lock":{"file":1},
            "multiinstance.lock":{"directory":1},"other":{"symlink":1}}})
        archive=self.root/"kitkat-os-retry";(archive/"au-attempt1").mkdir(parents=True)
        marker=archive/"au-attempt1"/"kitkat-os-failed.txt";marker.write_bytes(retry.MARKER)
        final=retry._shutdown_poll("absent",3,"free","free")
        args=(env,"au",self.root,"dash_au19",("unobserved",None,snapshot),0,None,final)
        retry._write_shutdown_observation(*args)
        receipt=archive/"au-shutdown-v1.json";original=receipt.read_bytes()
        self.assertNotIn(b"private-name",original)
        self.assertNotIn(b"do-not-read",original)
        self.assertEqual(json.loads(original)["final_poll"],final)
        with self.assertRaises(FileExistsError):
            retry._write_shutdown_observation(*args)
        self.assertEqual(receipt.read_bytes(),original)
        self.assertEqual(marker.read_bytes(),retry.MARKER)
        self.assertTrue((avd/"unknown-private-name.lock").is_symlink())
        self.assertEqual(keep.read_bytes(),b"do-not-read")
        # An AVD root symlink is itself non-observable, never traversed.
        alias=self.root/"alias";alias.symlink_to(home,target_is_directory=True)
        self.assertEqual(retry._observe_locks(dict(env,ANDROID_AVD_HOME=str(alias)),"dash_au19"),
                         {"status":"unknown","types":{}})

    def test_workflow_wires_both_kitkat_guests_through_bounded_retry(self):
        wf = WORKFLOW.read_text()
        self.assertNotIn("continue-on-error:", wf)
        options = {
            "au": "-skin 240x240 -dpi-device 160 -no-window -gpu swiftshader_indirect -noaudio -no-snapshot",
            "core": "-no-window -gpu swiftshader_indirect -noaudio -no-snapshot",
        }
        for shard, serial in (("au", "5554"), ("core", "5556")):
            part = wf.split("id: kitkat-" + shard + "\n", 1)[1].split("\n      - ", 1)[0]
            self.assertIn(
                "env:\n          KITKAT_RETRY_EMULATOR_OPTIONS: " + options[shard] + "\n",
                part,
            )
            self.assertIn("emulator-options: " + options[shard] + "\n", part)
            self.assertIn(
                "script: export ANDROID_SERIAL=emulator-" + serial
                + " && python3 -B scripts/dash-core-qa/device_budget.py fence ${{ matrix.api }} " + shard
                + " && python3 scripts/dash-core-qa/kitkat-os-retry.py --shard " + shard
                + " --debug dash-compat-apks/debug.apk --tests dash-compat-apks/tests.apk",
                part,
            )
        self.assertIn('test "$AU/$CORE" = success/success', wf)
        self.assertIn("python3 scripts/dash-core-qa/kitkat-shards.py dash-core-qa-device", wf)
        # Android 5/9 keeps the direct, non-retrying path.
        for shard, serial in (("au", "5554"), ("core", "5556")):
            self.assertIn(
                "script: export ANDROID_SERIAL=emulator-" + serial
                + " && python3 -B scripts/dash-core-qa/device_budget.py fence ${{ matrix.api }} " + shard
                + " && CI_EXPECTED_API=${{ matrix.api }} bash scripts/ci-isolate-emulator.sh dash-fixture"
                + " && bash scripts/dash-core-qa/run-device.sh ${{ matrix.api }}"
                + " dash-compat-apks/debug.apk dash-compat-apks/tests.apk " + shard + "\n",
                wf,
            )



class ShutdownObservationTest(unittest.TestCase):
    """Diagnostic evidence is deliberately non-authorizing and bounded."""

    @staticmethod
    def _stat(pid, start=123, state=b"S"):
        return str(pid).encode() + b" (qemu ) name) " + state + b" 0" * 18 + b" " + str(start).encode() + b" 0\n"

    @staticmethod
    def _entry(name, mode=stat.S_IFDIR, uid=1234):
        entry = mock.Mock()
        entry.name = name
        entry.stat.return_value = SimpleNamespace(st_mode=mode, st_uid=uid)
        return entry

    def test_args_and_stat_are_exact_and_bounded(self):
        valid = b"qemu\0-port\x005554\0-avd\0dash_au19\0-no-window\0"
        self.assertTrue(retry._matches_emulator_args(valid, "5554", "dash_au19"))
        for bad in (valid[:-1], valid + b"-avd\0dash_other19\0",
                    valid + b"-ports\x005554,5555\0", valid + b"-port=5554\0",
                    valid.replace(b"dash_au19", b"dash_core19"),
                    valid.replace(b"5554", b"5556"), b"qemu\0@dash_au19\0"):
            self.assertFalse(retry._matches_emulator_args(bad, "5554", "dash_au19"), bad)
        with mock.patch.object(Path, "open", return_value=io.BytesIO(b"x" * 17)):
            with self.assertRaises(ValueError):
                retry._bounded_read(Path("synthetic"), 16)
        with mock.patch.object(retry, "_bounded_read", return_value=self._stat(3899)):
            self.assertEqual(retry._process_stat(Path("/synthetic"), 3899), (123, b"S"))
            with self.assertRaises(ValueError):
                retry._process_stat(Path("/synthetic"), 3900)
        with mock.patch.object(retry, "_bounded_read", return_value=b"3899 (missing) S"):
            with self.assertRaises(ValueError):
                retry._process_stat(Path("/synthetic"), 3899)

    def test_process_match_requires_exact_uid_sdk_args_and_stable_identity(self):
        exe = "/sdk/emulator/qemu/linux-x86_64/qemu-system-i386-headless"
        good_args = b"qemu\0-port\x005554\0-avd\0dash_au19\0"
        for name, entries, exe_for, args_for, starts, expected in (
                ("match", [self._entry("3899")], {3899: exe}, {3899:good_args}, [123,123], ("matched",(3899,123))),
                ("wrong-uid", [self._entry("3899",uid=999)], {}, {}, [], ("unobserved",None)),
                ("wrong-exe", [self._entry("3899")], {3899:exe + ".other"}, {}, [], ("unobserved",None)),
                ("wrong-args", [self._entry("3899")], {3899:exe}, {3899:good_args.replace(b"5554",b"5556")}, [123], ("unobserved",None)),
                ("reused", [self._entry("3899")], {3899:exe}, {3899:good_args}, [123,124], ("unknown",None)),
                ("two", [self._entry("3899"), self._entry("3900")], {3899:exe,3900:exe},
                 {3899:good_args,3900:good_args}, [123,123,124,124], ("ambiguous",None)),
                ("bounded", [self._entry("status")] * 1025, {}, {}, [], ("scan-limited",None))):
            with self.subTest(name=name):
                start_iter = iter(starts)
                def read(path, limit):
                    self.assertEqual((path.name, limit), ("cmdline",16384))
                    # An unmatched executable/uid must never read cmdline.
                    return args_for[int(path.parent.name)]
                with mock.patch.object(retry, "_known_emulator_executables", return_value={exe}), \
                        mock.patch.object(retry.os, "getuid", return_value=1234), \
                        mock.patch.object(retry.os, "scandir") as scan, \
                        mock.patch.object(retry.os, "readlink", side_effect=lambda p: exe_for[int(p.parent.name)]), \
                        mock.patch.object(Path, "lstat", return_value=SimpleNamespace(st_uid=1234)), \
                        mock.patch.object(retry, "_bounded_read", side_effect=read), \
                        mock.patch.object(retry, "_process_stat", side_effect=lambda *a:(next(start_iter),b"S")), \
                        mock.patch.object(retry.time,"monotonic",return_value=0):
                    scan.return_value.__enter__.return_value = iter(entries)
                    self.assertEqual(retry._find_emulator(Path(exe), "5554", "dash_au19", Path("/synthetic")), expected)
                    scan.assert_called_once_with(Path("/synthetic"))
                    self.assertIsNone(next(start_iter,None))

    def test_inaccessible_proc_entry_cannot_hide_a_later_match_or_prove_absence(self):
        exe = "/sdk/emulator/qemu/linux-x86_64/qemu-system-i386-headless"
        args = b"qemu\0-port\x005554\0-avd\0dash_au19\0"
        for visible, expected in ((False, ("partial-scan", None)),
                                  (True, ("matched-partial", (3900, 123)))):
            entries = [self._entry("3899")] + ([self._entry("3900")] if visible else [])
            links = [PermissionError()] + ([exe, exe] if visible else [])
            with self.subTest(visible=visible), \
                    mock.patch.object(retry, "_known_emulator_executables", return_value={exe}), \
                    mock.patch.object(retry.os, "getuid", return_value=1234), \
                    mock.patch.object(retry.os, "scandir") as scan, \
                    mock.patch.object(retry.os, "readlink", side_effect=links), \
                    mock.patch.object(Path, "lstat", return_value=SimpleNamespace(st_uid=1234)), \
                    mock.patch.object(retry, "_bounded_read", return_value=args), \
                    mock.patch.object(retry, "_process_stat", return_value=(123,b"S")), \
                    mock.patch.object(retry.time, "monotonic", return_value=0):
                scan.return_value.__enter__.return_value = iter(entries)
                self.assertEqual(retry._find_emulator(Path(exe), "5554", "dash_au19", Path("/synthetic")), expected)

    @unittest.skipUnless(hasattr(retry.os, "pidfd_open"), "pidfd_open unavailable")
    def test_pidfd_is_released_on_reuse_or_other_body_error(self):
        for final_state, expected in (("pid-reused", None), ("same-pid-live", 11)):
            with self.subTest(final_state=final_state), \
                    mock.patch.object(retry, "_emulator_state", side_effect=["same-pid-live", final_state]), \
                    mock.patch.object(retry.os, "pidfd_open", return_value=11) as open_fd, \
                    mock.patch.object(retry.os, "close") as close_fd:
                with self.assertRaisesRegex(RuntimeError, "simulate"):
                    with retry._hold_pidfd((3899, 123)) as fd:
                        self.assertEqual(fd, expected)
                        raise RuntimeError("simulate")
                open_fd.assert_called_once_with(3899, 0)
                close_fd.assert_called_once_with(11)

    @unittest.skipUnless(hasattr(retry.os, "pidfd_open"), "pidfd_open unavailable")
    def test_real_pidfd_signals_owned_child_exit_but_never_admission(self):
        with subprocess.Popen([sys.executable, "-c", "import sys; sys.stdin.read()"],
                              stdin=subprocess.PIPE) as child:
            start, _ = retry._process_stat(Path("/proc") / str(child.pid), child.pid)
            with retry._hold_pidfd((child.pid, start)) as fd:
                if fd is None:
                    child.stdin.close()
                    self.skipTest("kernel does not permit pidfd_open")
                self.assertEqual(retry._pidfd_observation(fd), "not-signaled")
                child.stdin.close()
                self.assertEqual(child.wait(timeout=5), 0)
                self.assertEqual(retry._pidfd_observation(fd), "exit-signaled")

    def test_matched_pid_state_is_not_ownership_or_unobserved_absence(self):
        identity = (3899,123)
        for observed, expected in (((123,b"S"),"same-pid-live"), ((123,b"Z"),"same-pid-zombie"),
                                   ((124,b"S"),"pid-reused"), ((123,b"?"),"unknown"),
                                   (FileNotFoundError(),"pid-not-found"), (PermissionError(),"unknown")):
            with self.subTest(expected=expected), mock.patch.object(retry,"_process_stat") as lookup, \
                    mock.patch.object(Path,"lstat",return_value=SimpleNamespace(st_uid=1234)), \
                    mock.patch.object(retry.os,"getuid",return_value=1234):
                if isinstance(observed,Exception):
                    lookup.side_effect=observed
                else:
                    lookup.return_value=observed
                self.assertEqual(retry._emulator_state(identity,Path("/synthetic")),expected)
                lookup.assert_called_once_with(Path("/synthetic/3899"),3899)
        self.assertEqual(retry._emulator_state(None),"unobserved")

    def _locks(self, entries):
        with mock.patch.object(retry.os,"open",side_effect=[10,11]) as opens, \
                mock.patch.object(retry.os,"close") as closes, \
                mock.patch.object(retry.os,"scandir") as scan, \
                mock.patch.object(retry.time,"monotonic",return_value=0):
            scan.return_value.__enter__.return_value=iter(entries)
            actual=retry._observe_locks({"ANDROID_AVD_HOME":"/synthetic"},"dash_au19")
            flags=retry.os.O_RDONLY|retry.os.O_DIRECTORY|retry.os.O_NOFOLLOW
            self.assertEqual(opens.call_args_list,[mock.call("/synthetic",flags),mock.call("dash_au19.avd",flags,dir_fd=10)])
            self.assertEqual(closes.call_args_list,[mock.call(11),mock.call(10)])
            scan.assert_called_once_with(11)
            return actual

    def test_lock_observer_records_only_bounded_known_name_type_counters(self):
        ignored=self._entry("other-data")
        unknown=self._entry("private-name.lock",stat.S_IFLNK)
        known=self._entry("hardware-qemu.ini.lock",stat.S_IFREG)
        directory=self._entry("multiinstance.lock",stat.S_IFDIR)
        vanished=self._entry("snapshot.lock");vanished.stat.side_effect=FileNotFoundError()
        result=self._locks([ignored,unknown,known,directory,vanished])
        self.assertEqual(result,{"status":"partial","types":{
            "other":{"symlink":1},"hardware-qemu.ini.lock":{"file":1},
            "multiinstance.lock":{"directory":1},"snapshot.lock":{"unknown":1}}})
        self.assertNotIn("private-name",json.dumps(result))
        ignored.stat.assert_not_called()
        for entry in (unknown,known,directory,vanished):
            entry.stat.assert_called_once_with(follow_symlinks=False)
        self.assertEqual(self._locks([self._entry("other.lock",stat.S_IFREG)]*17),
                         {"status":"scan-limited","types":{"other":{"file":16}}})
        self.assertEqual(self._locks([ignored]*129),{"status":"scan-limited","types":{}})
        with mock.patch.object(retry.os,"open",side_effect=OSError()) as opens:
            self.assertEqual(retry._observe_locks({"ANDROID_AVD_HOME":"/synthetic"},"dash_au19"),
                             {"status":"unknown","types":{}})
            opens.assert_called_once()

    def test_receipt_is_only_a_fresh_sibling_and_has_no_raw_names_or_paths(self):
        dest=io.StringIO()
        context=mock.MagicMock()
        context.__enter__.return_value=dest
        snapshot={"status":"complete","types":{"hardware-qemu.ini.lock":{"file":1}}}
        final=retry._shutdown_poll("absent",1,"free","free")
        with mock.patch.object(retry.os,"open",side_effect=[10,11,12]) as opens, \
                mock.patch.object(retry.os,"close") as closes, \
                mock.patch.object(retry.os,"fdopen",return_value=context), \
                mock.patch.object(retry,"_observe_locks",return_value=snapshot), \
                mock.patch.object(retry,"_emulator_state",return_value="pid-not-found"):
            retry._write_shutdown_observation({},"au",Path("/synthetic/artifacts"),"dash_au19",
                                              ("matched",(3899,123),snapshot),0,None,final)
        flags=retry.os.O_RDONLY|retry.os.O_DIRECTORY|retry.os.O_NOFOLLOW
        self.assertEqual(opens.call_args_list,[mock.call(Path("/synthetic/artifacts"),flags),
            mock.call("kitkat-os-retry",flags,dir_fd=10),
            mock.call("au-shutdown-v1.json",retry.os.O_WRONLY|retry.os.O_CREAT|retry.os.O_EXCL|retry.os.O_NOFOLLOW,0o600,dir_fd=11)])
        self.assertEqual(closes.call_args_list,[mock.call(11),mock.call(10)])
        self.assertEqual(json.loads(dest.getvalue()),{"schema":1,"observation_only":True,
            "process":{"match":"matched","final":"pid-not-found","pid":3899,"start_ticks":123,"pidfd":"unavailable"},
            "locks_before":snapshot,"locks_after":snapshot,"emu_kill":0,
            "previous_poll":None,"final_poll":final})
        self.assertNotIn("/synthetic",dest.getvalue())

    def test_diagnostic_failures_do_not_change_original_shutdown_calls_or_errors(self):
        # Compare the hosted observation with its disabled equivalent and
        # independently assert the old 120s budget, call counts, raw error and
        # no launch for *every* historical refusal. No real host scan/adb.
        for name, state, locks, console, data, polls, sleeps, raw in (
                ("lock","absent",1,"free","free",120,120,"adb=absent, avd-locks=1"),
                ("live","device",0,"free","free",120,120,"adb=device, avd-locks=0"),
                ("offline","offline",0,"free","free",120,120,"adb=offline, avd-locks=0"),
                ("foreign","unexpected-inventory",0,"free","free",120,120,"adb=unexpected-inventory, avd-locks=0"),
                ("adb-error","query-error",0,"free","free",120,120,"adb=query-error, avd-locks=0"),
                ("malformed","unknown",0,"free","free",120,120,"adb=unknown, avd-locks=0"),
                ("query-timeout","query-timeout",0,"free","free",20,20,"adb=query-timeout, avd-locks=0"),
                ("kill-timeout","device",0,"free","free",100,100,"emu-kill=timeout, adb=device"),
                ("late","absent",0,"free","free",1,0,"adb=absent, avd-locks=0"),
                ("console","absent",0,"busy","free",120,120,"console-port=busy, adb-port=free"),
                ("data","absent",0,"free","busy",120,120,"console-port=free, adb-port=busy"),
                ("port-unknown","absent",0,"unknown","free",120,120,"console-port=unknown"),
                ("missing-avd","absent",None,"free","free",120,120,"adb=absent, avd-locks=unknown")):
            traces=[]
            for mode in ("disabled","observed","diagnostic-error"):
                with self.subTest(name=name,mode=mode):
                    now=[0];calls=[];port_calls=[];sleeps_seen=[]
                    env={"ANDROID_SERIAL":"emulator-5554","ANDROID_SDK_ROOT":"/sdk",
                         "GITHUB_ACTIONS":"true" if mode!="disabled" else "false",
                         "RUNNER_ENVIRONMENT":"github-hosted","KITKAT_RETRY_EMULATOR_OPTIONS":"-no-window"}
                    def run(command,**kwargs):
                        calls.append((command,kwargs["timeout"]))
                        if command[-2:]==["emu","kill"]:
                            if name=="kill-timeout":
                                now[0]+=kwargs["timeout"]
                                raise subprocess.TimeoutExpired(command,kwargs["timeout"])
                            return subprocess.CompletedProcess(command,0)
                        if name=="query-timeout":
                            now[0]+=kwargs["timeout"]
                            raise subprocess.TimeoutExpired(command,kwargs["timeout"])
                        if name=="late":
                            now[0]+=120
                        line={"device":"emulator-5554\tdevice\n","offline":"emulator-5554\toffline\n",
                              "unexpected-inventory":"emulator-5556\tdevice\n"}.get(state,"")
                        return subprocess.CompletedProcess(command,1 if state=="query-error" else 0,
                            "bad" if state=="unknown" else "List of devices attached\n"+line+"\n")
                    def ports(port):
                        port_calls.append(port);return console if port==5554 else data
                    def sleep(seconds):
                        sleeps_seen.append(seconds);now[0]+=seconds
                    launch=mock.Mock()
                    with mock.patch.object(Path,"is_file",return_value=True), \
                            mock.patch.object(retry,"_avd_lock_count",return_value=locks) as lock_probe, \
                            mock.patch.object(retry,"_observe_shutdown_start") as observe, \
                            mock.patch.object(retry,"_write_shutdown_observation") as write, \
                            mock.patch.object(retry,"_hold_pidfd") as held:
                        held.return_value.__enter__.return_value=11
                        snapshot=("matched",(3899,123),{"status":"complete","types":{}})
                        observe.return_value=snapshot
                        if mode=="diagnostic-error":
                            observe.side_effect=OSError("diagnostic-only")
                            write.side_effect=OSError("artifact unavailable")
                        with self.assertRaises(RuntimeError) as caught:
                            retry.restart_emulator(env,"au",Path("/synthetic"),run=run,popen=launch,
                                                   sleep=sleep,monotonic=lambda:now[0],port_state=ports)
                        error=str(caught.exception)
                        traces.append((calls,port_calls,sleeps_seen,now[0],error))
                        self.assertIn(raw,error)
                        self.assertEqual(now[0],120)
                        self.assertEqual(len(calls),1+polls)
                        self.assertEqual(port_calls,[5554,5555]*polls)
                        self.assertEqual(sleeps_seen,[1]*sleeps)
                        self.assertEqual(lock_probe.call_count,polls)
                        launch.assert_not_called()
                        if mode=="disabled":
                            observe.assert_not_called();write.assert_not_called()
                        else:
                            observe.assert_called_once();write.assert_called_once()
                            args=write.call_args.args
                            self.assertEqual(args[6],retry._shutdown_poll(state,locks,console,data) if polls>1 else None)
                            self.assertEqual(args[7],retry._shutdown_poll(state,locks,console,data))
                            self.assertEqual(write.call_args.kwargs, {"pidfd":11})
            self.assertEqual(traces[0],traces[1])
            self.assertEqual(traces[0],traces[2])


    def test_successful_shutdown_with_diagnostic_error_still_launches_once(self):
        env={"ANDROID_SERIAL":"emulator-5554","ANDROID_SDK_ROOT":"/sdk",
             "GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted",
             "KITKAT_RETRY_EMULATOR_OPTIONS":"-no-window"}
        traces=[]
        for mode in ("disabled","observed","diagnostic-error"):
            with self.subTest(mode=mode):
                current_env=dict(env,**clock(),GITHUB_ACTIONS="false" if mode=="disabled" else "true")
                calls=[];ports=[];sleeps=[]
                def run(command,**kwargs):
                    calls.append(command)
                    return subprocess.CompletedProcess(command,0,
                        "List of devices attached\n\n" if command==["adb","devices"] else "1\n")
                def port_state(port):
                    ports.append(port);return "free"
                process=mock.Mock();process.poll.return_value=None
                popen=mock.Mock(return_value=process)
                with mock.patch.object(Path,"is_file",return_value=True), \
                        mock.patch.object(Path,"mkdir"), mock.patch("builtins.open",mock.mock_open()), \
                        mock.patch.object(retry,"_avd_lock_count",return_value=0), \
                        mock.patch.object(retry,"_observe_shutdown_start") as observe, \
                        mock.patch.object(retry,"_write_shutdown_observation") as write:
                    observe.return_value=("unobserved",None,{"status":"complete","types":{}})
                    if mode=="diagnostic-error":
                        observe.side_effect=OSError()
                        write.side_effect=OSError()
                    result=retry.restart_emulator(current_env,"au",Path("/synthetic"),run=run,popen=popen,
                        sleep=sleeps.append,monotonic=lambda:0,port_state=port_state)
                self.assertIsNone(result)
                write.assert_not_called()
                self.assertEqual(ports,[5554,5555])
                self.assertEqual(sleeps,[2])
                popen.assert_called_once()
                command=popen.call_args.args[0]
                self.assertEqual(command,["/sdk/emulator/emulator","-port","5554","-avd","dash_au19","-no-window","-wipe-data"])
                traces.append((calls,ports,sleeps,command))
        self.assertEqual(traces[0],traces[1])
        self.assertEqual(traces[0],traces[2])


if __name__ == "__main__":
    unittest.main()

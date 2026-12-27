"""Offline contract: only the exact KitKat OS crash retries, once, on a fresh guest."""
import importlib.util
import json
import subprocess
import socket
import tempfile
import unittest
from pathlib import Path
from unittest import mock


BASE = Path(__file__).parent
spec = importlib.util.spec_from_file_location("kitkat_retry", BASE / "kitkat-os-retry.py")
retry = importlib.util.module_from_spec(spec)
spec.loader.exec_module(retry)
WORKFLOW = BASE.parent.parent / ".github/workflows/indexed-dash-compat.yml"


class KitKatOsRetryTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.env = {"DASH_REWRITE_OUTPUT": str(self.root), "ANDROID_SERIAL":"emulator-5554",
                    "GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted",
                    "GITHUB_SHA":"a"*40,"GITHUB_RUN_ID":"17","GITHUB_RUN_ATTEMPT":"2"}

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
                with self.assertRaises(RuntimeError) as caught:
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
                + " && CI_EXPECTED_API=${{ matrix.api }} bash scripts/ci-isolate-emulator.sh dash-fixture"
                + " && bash scripts/dash-core-qa/run-device.sh ${{ matrix.api }}"
                + " dash-compat-apks/debug.apk dash-compat-apks/tests.apk " + shard + "\n",
                wf,
            )


if __name__ == "__main__":
    unittest.main()

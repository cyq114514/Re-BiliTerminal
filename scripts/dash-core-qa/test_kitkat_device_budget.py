"""Hosted shell with a synthetic transport and a nearly consumed job clock."""
import os
from pathlib import Path
import re
import select
import shutil
import signal
import subprocess
import tempfile
import time
import unittest
from unittest import mock

import device_budget as budget

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
ADB = """#!/bin/sh
case "$*" in
  "shell getprop ro.kernel.qemu") echo 1 ;;
  "shell getprop ro.build.version.sdk") echo 28 ;;
  "get-serialno") echo emulator-5554 ;;
  "emu avd name") echo dash_au28; echo OK ;;
  "shell wm size") echo 'Physical size: 240x240' ;;
  "shell wm density") echo 'Physical density: 160' ;;
  "install "*) echo install >> install-calls; echo Success ;;
  "shell pm list instrumentation") echo 'instrumentation:com.RobinNotBad.BiliClient.re.test.test/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest (target=com.RobinNotBad.BiliClient.re.test)' ;;
  "push "*privacy.xml*) cp "$2" prefs ;;
  *" cat shared_prefs/default.xml") cat prefs ;;
  *" ls files/"*) exit 1 ;;
  *AU_FRAME_ABSENT*) echo AU_FRAME_ABSENT ;;
  *"settings get global animator_duration_scale") echo 1 ;;
  "-s emulator-5554 shell "*"read -r before "*"settings put global animator_duration_scale 0.0;"*"read -r after "*)
    echo restore >> calls
    echo '1967.56 1967.59' ;;
  *"settings put global animator_duration_scale 0.0") echo restore >> calls ;;
  "-s emulator-5554 logcat "*)
    echo 'phase=COVER_START_ACTIVITY_ENTER mono=987'
    echo 'phase=COVER_PRIVATE mono=987'
    echo 'launch=CALL mono=1234 pid=42 intent=12 native=34 queue=56 generation=78 runner=ACTIVITY_WAIT main=IJK'
    echo 'launch=CALL mono=1234 pid=42 intent=12 native=34 queue=56 generation=78 runner=ACTIVITY_WAIT main=IJK private'
    echo 'launch=CALL mono=1234 pid=42 intent=12 native=34 queue=56 generation=78 runner=ACTIVITY_WAIT main=SECRET'
    echo 'unexpected title'
    printf '%s' 'launch=CALL mono=1234 pid=42 intent=12 native=34 queue=56 generation=78 runner=ACTIVITY_WAIT main=IJK' ;;
  *"musicAnimations 1"*)
    echo 'PASS AU-ANIMATION api=28 shape=round'
    echo 'INSTRUMENTATION_CODE: -1'
    if [ "$FAULT" = exit ]; then exit 73; fi
    trap '' TERM
    echo $$ > stuck
    exec sleep 90 ;;
esac
"""


ORIGIN_GUARD_STUB = """import os, signal, sys, time
from pathlib import Path

action, pid_text, priv, out = sys.argv[1:]
pid = int(pid_text)
if action not in ("readiness", "stop") or pid <= 0 or not Path(priv).is_dir() or not Path(out).is_dir():
    sys.exit(f"DASH_ORIGIN {action} failed: invalid-args")
root = Path(__file__).resolve().parent
if action == "readiness":
    if not (Path(out) / "fixture.json").is_file():
        sys.exit("DASH_ORIGIN readiness failed: missing-fixture")
    deadline = time.monotonic() + 2.0
    while time.monotonic() < deadline:
        if (root / "origin.pid").is_file() and (root / "origin.pid").read_text().strip() == pid_text:
            break
        time.sleep(0.02)
    else:
        sys.exit("DASH_ORIGIN readiness failed: unverified-owner")
    with (root / "origin-guard-events").open("a", encoding="utf-8") as fp:
        fp.write(f"readiness:{pid}\\n")
    if os.environ.get("ORIGIN_GUARD_FAULT") == "readiness":
        sys.exit("DASH_ORIGIN readiness failed: video-invalid-range-or-identity")
    sys.exit(0)
with (root / "origin-guard-events").open("a", encoding="utf-8") as fp:
    fp.write(f"stop:{pid}\\n")
if os.environ.get("ORIGIN_GUARD_FAULT") == "stop":
    sys.exit("DASH_ORIGIN stop failed: forced-stop")
if not (root / "origin.pid").is_file() or (root / "origin.pid").read_text().strip() != pid_text:
    sys.exit("DASH_ORIGIN stop failed: unverified-owner")
try:
    os.kill(pid, signal.SIGTERM)
except ProcessLookupError:
    pass
sys.exit(0)
"""


class BudgetTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for file in ("run-device.sh", "device_budget.py", "queue-first-black.sh"):
            shutil.copyfile(HERE / file, self.root / file)
        for file in ("debug.apk", "tests.apk", "calls", "install-calls", "origin-guard-events", "env"):
            (self.root / file).touch()
        for name, code in {
            "adb": ADB,
            "aapt": """#!/bin/sh
p=com.RobinNotBad.BiliClient.re.test
[ "$3" = tests.apk ] && p=$p.test
echo "package: name='$p'"
""",
            "openssl": "#!/bin/sh\nexit 0",
            "ffmpeg": '#!/bin/bash\ntouch "${!#}"',
            "fixture.sh": """echo '{"video":{"initialization":1,"indexRange":2},"audio":{"initialization":1,"indexRange":2}}'""",
            "fixture.py": "from pathlib import Path\nimport os, time\nPath('origin.pid').write_text(str(os.getpid()))\ntime.sleep(90)\n",
            "origin_guard.py": ORIGIN_GUARD_STUB,
            "cover_fixture.py": "print(2280)",
        }.items():
            tool = self.root / name
            tool.write_text(code)
            tool.chmod(0o700)
        self.out = self.root / "dash-core-qa-device/au"

    def start(self, remaining, fault="hang", origin_fault=""):
        # Fresh hosted VMs may have <34 min uptime. Compress only the
        # temporary harness clock, never introduce a production override.
        (self.root / "device_budget.py").write_text(
            (HERE / "device_budget.py").read_text().replace("WORK_SECONDS = 34 * 60", f"WORK_SECONDS = {remaining}"))
        env = dict(PATH=str(self.root) + os.pathsep + os.defpath, AAPT=str(self.root / "aapt"),
                   TMPDIR=str(self.root), FAULT=fault, ORIGIN_GUARD_FAULT=origin_fault,
                   GITHUB_ACTIONS="true", ANDROID_SERIAL="emulator-5554",
                   GITHUB_ENV=str(self.root / "env"), DASH_START_NS=str(time.monotonic_ns()))
        env.update(GITHUB_JOB="device", GITHUB_SHA="a"*40, GITHUB_RUN_ID="17", GITHUB_RUN_ATTEMPT="2",
                   DASH_ANCHOR=f"device:28:{'a'*40}:17:2:{env['DASH_START_NS']}")
        return subprocess.Popen(["bash", "./run-device.sh", "28", "debug.apk", "tests.apk", "au"],
                                cwd=self.root, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                text=True, start_new_session=True)

    def assert_proc_stopped(self, pid, timeout=1.0):
        if Path("/proc").is_dir():
            stat = Path("/proc") / pid / "stat"
            until = time.monotonic() + timeout
            while stat.exists() and time.monotonic() < until:
                if stat.read_text().split()[2] == "Z":
                    return
                time.sleep(0.02)
            if stat.exists():
                self.assertEqual(stat.read_text().split()[2], "Z", f"process {pid} still running")
            return
        until = time.monotonic() + timeout
        while time.monotonic() < until:
            try:
                os.kill(int(pid), 0)
            except ProcessLookupError:
                return
            time.sleep(0.02)
        try:
            os.kill(int(pid), 0)
        except ProcessLookupError:
            return
        self.fail(f"process {pid} still running")

    def assert_teardown_origin_events(self, events, origin_pid):
        # Under external SIGTERM / budget cutoff, bash may exit immediately or run
        # its EXIT trap once for the same origin PID; no other sequence is valid.
        allowed = (
            [f"readiness:{origin_pid}"],
            [f"readiness:{origin_pid}", f"stop:{origin_pid}"],
        )
        self.assertIn(events, allowed, f"unexpected origin guard sequence: {events!r}")

    def check_stuck(self, interrupt):
        process = self.start(60 if interrupt else 3)
        try:
            until = time.monotonic() + 5
            while not (self.root / "stuck").exists() and time.monotonic() < until and process.poll() is None:
                time.sleep(.05)
            if interrupt:
                time.sleep(.2)
                process.terminate()
            log = process.communicate(timeout=13)[0]
            self.assertEqual(process.returncode, 143 if interrupt else 124, log)
            self.assertIn("AU_HOST restore rc=0", log)
            self.assertIn("guest_before_cs=196756 guest_after_cs=196759", log)
            self.assertEqual((self.root / "calls").read_text(), "restore\n")
            self.assertEqual((self.root / "env").read_text(), "" if interrupt else "DASH_AU_EXHAUSTED=true\n")
            self.assertEqual((self.out / "animation-phases.txt").read_text(),
                             "phase=COVER_START_ACTIVITY_ENTER mono=987\n"
                             "launch=CALL mono=1234 pid=42 intent=12 native=34 queue=56 generation=78 runner=ACTIVITY_WAIT main=IJK\n")
            anim = (self.out / "au-round-animation.txt").read_text()
            self.assertIn("INSTRUMENTATION_CODE: -1", anim)
            self.assertEqual(anim.count("PASS AU-ANIMATION"), 1)
            self.assertNotIn("returned", (self.out / "animation-host.txt").read_text())
            self.assertEqual((self.root / "install-calls").read_text().splitlines(), ["install", "install"])
            origin_pid = (self.root / "origin.pid").read_text().strip()
            self.assert_teardown_origin_events(
                (self.root / "origin-guard-events").read_text().splitlines(), origin_pid)
            self.assertTrue((self.out / "apk-install-started.txt").is_file())
            self.assert_proc_stopped((self.root / "stuck").read_text().strip())
            self.assert_proc_stopped(origin_pid)
        finally:
            if process.poll() is None:
                os.killpg(process.pid, signal.SIGKILL)
                process.wait(timeout=2)

    def test_teardown_origin_contract_rejects_duplicate_wrong_pid_or_live_process(self):
        self.assert_teardown_origin_events(["readiness:123"], "123")
        self.assert_teardown_origin_events(["readiness:123", "stop:123"], "123")
        for bad in (
            [],
            ["stop:123"],
            ["stop:123", "readiness:123"],
            ["readiness:123", "readiness:123"],
            ["readiness:123", "stop:123", "stop:123"],
            ["readiness:999"],
            ["readiness:123", "stop:999"],
            ["readiness:123", "stop:123", "extra:123"],
        ):
            with self.subTest(bad=bad), self.assertRaises(AssertionError):
                self.assert_teardown_origin_events(bad, "123")
        live = subprocess.Popen(["sleep", "30"])
        try:
            with self.assertRaises(AssertionError):
                self.assert_proc_stopped(str(live.pid), timeout=0.05)
        finally:
            live.kill()
            live.wait(timeout=3)
        self.assert_proc_stopped(str(live.pid), timeout=0.2)

    def test_restore_clock_is_only_a_bounded_hint(self):
        for raw in (b"", b"1.20 1.21", b"2.00 1.00\n", b"secret\n1.20 1.21\n",
                    b"1.20 1.21\n" * 2, b"1.200 1.21\n", b"0.00 0.00\n"):
            self.assertEqual(budget.restore_clock(raw, 0), "guest_clock=UNKNOWN")
        self.assertEqual(budget.restore_clock(b"1.00 1.00\r\n", 0),
                         "guest_before_cs=100 guest_after_cs=100")
        for path in ("/proc/uptime", "missing-clock"):
            for rc in (0, 73):
                shell = 'settings() { echo "$*" >> calls; return %d; }; ' % rc
                run = subprocess.run(["sh", "-c", shell + budget.RESTORE_CLOCK.replace("/proc/uptime", path)],
                                     cwd=self.root, capture_output=True, timeout=3)
                self.assertEqual(run.returncode, rc)
                hint = budget.restore_clock(run.stdout, rc)
                self.assertEqual(hint == "guest_clock=UNKNOWN", bool(rc or not Path(path).exists()))
        self.assertEqual((self.root / "calls").read_text(), "put global animator_duration_scale 0.0\n" * 4)

    def test_cutoff(self):
        self.check_stuck(False)

    def test_external_term(self):
        self.check_stuck(True)

    def test_failed_command_keeps_pipeline_receipt(self):
        process = self.start(60, "exit")
        log = process.communicate(timeout=12)[0]
        self.assertNotEqual(process.returncode, 0)
        self.assertIn("pipe=73 0 0", log)
        self.assertEqual((self.root / "calls").read_text(), "restore\n")
        self.assertEqual((self.root / "env").read_text(), "")
        origin_pid = (self.root / "origin.pid").read_text().strip()
        self.assertEqual((self.root / "origin-guard-events").read_text().splitlines(),
                         [f"readiness:{origin_pid}", f"stop:{origin_pid}"])

    def test_origin_readiness_failure_blocks_install_and_stops_origin(self):
        process = self.start(60, "exit", origin_fault="readiness")
        log = process.communicate(timeout=12)[0]
        self.assertNotIn(process.returncode, (0, 124), log)
        self.assertIn("DASH_ORIGIN readiness failed", log)
        self.assertFalse((self.out / "apk-install-started.txt").exists())
        self.assertEqual((self.root / "install-calls").read_text(), "")
        self.assertEqual((self.root / "calls").read_text(), "")
        self.assertEqual((self.root / "env").read_text(), "")
        origin_pid = (self.root / "origin.pid").read_text().strip()
        self.assertEqual((self.root / "origin-guard-events").read_text().splitlines(),
                         [f"readiness:{origin_pid}", f"stop:{origin_pid}"])
        self.assert_proc_stopped(origin_pid)

    def test_origin_stop_failure_preserves_worker_rc_and_cleans_group(self):
        process = self.start(60, "exit", origin_fault="stop")
        log = process.communicate(timeout=12)[0]
        self.assertEqual(process.returncode, 1, log)
        self.assertIn("pipe=73 0 0", log)
        self.assertIn("DASH_ORIGIN stop failed: forced-stop", log)
        self.assertEqual((self.root / "calls").read_text(), "restore\n")
        self.assertEqual((self.root / "env").read_text(), "")
        origin_pid = (self.root / "origin.pid").read_text().strip()
        self.assertEqual((self.root / "origin-guard-events").read_text().splitlines(),
                         [f"readiness:{origin_pid}", f"stop:{origin_pid}"])
        self.assert_proc_stopped(origin_pid)

    def test_cleanup_trap_stop_failure_refuses_zero_and_keeps_original_rc(self):
        script = (HERE / "run-device.sh").read_text()
        trap = script[script.index("cleanup()"):script.index("trap cleanup EXIT") + len("trap cleanup EXIT")]
        for original, expected in ((0, 2), (73, 73)):
            with self.subTest(original=original), tempfile.TemporaryDirectory() as folder:
                (self.root / "origin-guard-events").write_text("")
                run = subprocess.run(["bash", "-c", "set -euo pipefail\n" + trap + f"\nexit {original}"],
                                     env=dict(PATH=os.defpath, server="999999", script=str(self.root),
                                              priv=folder, out=folder, ORIGIN_GUARD_FAULT="stop"),
                                     capture_output=True, text=True, timeout=5)
                self.assertEqual(run.returncode, expected, run.stderr)
                self.assertIn("DASH_ORIGIN stop failed: forced-stop", run.stderr)
                self.assertEqual((self.root / "origin-guard-events").read_text().splitlines(), ["stop:999999"])
                self.assertFalse(Path(folder).exists())

    def test_real_run_device_and_workflow_never_bypass_origin_guard(self):
        runner = (HERE / "run-device.sh").read_text()
        readiness = 'python3 -B "$script/origin_guard.py" readiness "$server" "$priv" "$out"'
        stop = 'python3 -B "$script/origin_guard.py" stop "$server" "$priv" "$out"'
        self.assertEqual(runner.count(readiness), 1)
        self.assertEqual(runner.count(stop), 1)
        self.assertLess(runner.index(readiness), runner.index("APK_INSTALL_STARTED"))
        self.assertLess(runner.index(readiness), runner.index("adb install"))
        self.assertNotIn("curl -fsS", runner)
        for line in runner.splitlines():
            if re.search(r"\btimeout\s+", line):
                self.assertIn("timeout --foreground ", line, f"missing --foreground: {line}")
        for lane in ("short-ref-off", "short-ref-on", "kitkat_email_ack.py"):
            self.assertIn(lane, runner)
        real_guard = (HERE / "origin_guard.py").read_text()
        for forbidden in ("ORIGIN_GUARD_FAULT", "SKIP_ORIGIN", "BYPASS"):
            self.assertNotIn(forbidden, real_guard)

    def test_orphaned_pipe_writer_cannot_hold_teardown(self):
        with subprocess.Popen(["sleep", "30"]) as bystander:
            try:
                reader, writer = os.pipe()
                try:
                    rc = budget.bounded(["bash", "-c", "trap '' TERM; sleep 30 & exit 73"],
                                        time.monotonic()+3, stdout=writer)
                finally:
                    os.close(writer)
                with os.fdopen(reader, "rb") as source:
                    self.assertTrue(select.select([source], [], [], 2)[0])
                    self.assertEqual(source.read(), b"")
                self.assertEqual(rc, 73)
                self.assertIsNone(bystander.poll())
            finally:
                bystander.terminate()

    def test_diagnostic_failure_is_bounded(self):
        self.assertEqual(budget.bounded(["false"], time.monotonic()+3, diagnostic=True), 1)
        self.assertEqual(budget.bounded(["sleep", "30"], time.monotonic()+.15, diagnostic=True), 124)

    def test_admission_workflow_entry_and_binding(self):
        wf = (ROOT / ".github/workflows/indexed-dash-compat.yml").read_text()
        anchor = wf.split("id: device-clock", 1)[1].split("run: |", 1)[1].split("      - uses:", 1)[0]
        env = dict(PATH=os.defpath, GITHUB_JOB="device", GITHUB_SHA="a"*40,
                   GITHUB_RUN_ID="17", GITHUB_RUN_ATTEMPT="2", GITHUB_ENV=str(self.root/"env"),
                   GITHUB_OUTPUT=str(self.root/"outputs"))
        subprocess.run(["bash", "-ec", anchor.replace("${{ matrix.api }}", "28")], env=env, check=True)
        env["DASH_START_NS"] = (self.root/"env").read_text().strip().split("=")[1]
        env["DASH_ANCHOR"] = (self.root/"outputs").read_text().strip().split("=")[1]
        cmd = ["python3", "-B", str(HERE/"device_budget.py"), "launch", "28", "core"]
        for key, value in [(None, ""), ("DASH_START_NS", ""), ("DASH_ANCHOR", ""),
                           ("DASH_START_NS", "1"), ("GITHUB_SHA", "b"*40),
                           ("GITHUB_RUN_ID", "18"), ("GITHUB_RUN_ATTEMPT", "3"),
                           ("GITHUB_JOB", "build"), ("DASH_ANCHOR", env["DASH_ANCHOR"].replace(":28:", ":19:"))]:
            with self.subTest(key=key):
                out = subprocess.run(cmd, env={**env, **({key:value} if key else {})},
                                     timeout=5, text=True, capture_output=True)
                self.assertEqual(out.returncode == 0, key is None, out.stderr)
                self.assertIn("ADMIT" if key is None else "NOT_RUN", out.stdout)
        # Every rejected identity left GITHUB_OUTPUT untouched.
        self.assertEqual((self.root/"outputs").read_text().splitlines()[1:], ["boot_seconds=900"])
        start = int(env["DASH_START_NS"])
        sec = 10**9
        # Actual accepted legacy CORE candidates. The old fixed admission at
        # elapsed <=840s rejected all five; none need the maximum 900s boot.
        for elapsed, expected in ((0,900), (840,900), (841,899), (941,799),
                                  (996,744), (1032,708), (971,769), (1739,1)):
            with self.subTest(elapsed=elapsed), mock.patch.object(time, "monotonic_ns", return_value=start+elapsed*sec):
                self.assertEqual(budget.authorize(env, "28", "core"), expected)
        for elapsed in (-1, 1739*sec+1, 1740*sec, 2039*sec, 2040*sec):
            with mock.patch.object(time, "monotonic_ns", return_value=start+elapsed):
                with self.assertRaises((ValueError, RuntimeError)):
                    budget.authorize(env, "28", "core")
        for lane in ("legacy", "kitkat"):
            gate = wf.split("id: "+lane+"-admission", 1)[1].split("id: "+lane+"-core", 1)[0]
            self.assertIn("device_budget.py launch ${{ matrix.api }} core", gate)
            self.assertIn("steps."+lane+"-au.outcome == 'failure'", gate)
            core = wf.split("id: "+lane+"-core", 1)[1].split("uses:", 1)[0]
            self.assertIn("steps."+lane+"-admission.outcome == 'success'", core)

    def test_runner_uses_its_own_admission_output_and_rechecks_fence(self):
        wf = (ROOT / ".github/workflows/indexed-dash-compat.yml").read_text()
        for lane in ("legacy", "kitkat"):
            for shard, port in (("au", "5554"), ("core", "5556")):
                admission = "au-admission" if shard == "au" else lane + "-admission"
                action = wf.split("id: " + lane + "-" + shard + "\n", 1)[1].split("\n      - ", 1)[0]
                self.assertIn("uses: reactivecircus/android-emulator-runner@v2", action)
                self.assertIn("emulator-boot-timeout: ${{ steps." + admission + ".outputs.boot_seconds }}\n", action)
                self.assertIn("script: export ANDROID_SERIAL=emulator-" + port +
                              " && python3 -B scripts/dash-core-qa/device_budget.py fence ${{ matrix.api }} " +
                              shard + " && ", action)
                self.assertIn("DASH_ANCHOR: ${{ steps.device-clock.outputs.anchor }}", action)
        self.assertNotIn("emulator-boot-timeout: 900", wf)

    def test_guest_fence_rechecks_elapsed_serial_and_retry_budgets(self):
        start = 10**9
        env = dict(GITHUB_JOB="device", GITHUB_SHA="a"*40, GITHUB_RUN_ID="17", GITHUB_RUN_ATTEMPT="2",
                   DASH_START_NS=str(start), DASH_ANCHOR=f"device:19:{'a'*40}:17:2:{start}",
                   ANDROID_SERIAL="emulator-5554")
        for phase, reserve in (("restart",462), ("respawn",340), ("fence",300)):
            threshold = reserve if phase == "fence" else reserve+1
            with self.subTest(phase=phase), mock.patch.object(time, "monotonic_ns",
                    return_value=start+(2040-threshold)*10**9):
                self.assertEqual(budget.authorize(env, "19", "au", phase), threshold-reserve)
                with self.assertRaises(ValueError):
                    budget.authorize(env, "19", "core", phase)
            with mock.patch.object(time, "monotonic_ns", return_value=start+(2040-threshold)*10**9+1):
                with self.assertRaises(RuntimeError):
                    budget.authorize(env, "19", "au", phase)
        with mock.patch.object(time, "monotonic_ns", return_value=start+996*10**9):
            self.assertEqual(budget.authorize(env, "19", "au", "restart"), 582)
            self.assertEqual(budget.authorize(env, "19", "au", "respawn"), 704)
        for stage in ("restart","respawn"):
            with self.assertRaises(ValueError):
                budget.authorize(dict(env,DASH_ANCHOR=env["DASH_ANCHOR"].replace(":19:",":28:")), "28", "au", stage)

    def test_clock_and_phase_contract(self):
        wf = (ROOT / ".github/workflows/indexed-dash-compat.yml").read_text().split("  device:\n")[1]
        self.assertLess(wf.index("DASH_START_NS="), wf.index("actions/checkout"))
        self.assertEqual(wf.count("env.DASH_AU_EXHAUSTED != 'true'"), 2)
        self.assertEqual(wf.count('test "$AU/$CORE" = success/success'), 2)
        java = next((ROOT / "app/src/androidTest").rglob("AudioGainDeviceChecks.java")).read_bytes()
        self.assertEqual(set(re.findall(rb"AuAnimationPhase\.([A-Z_]+)", java)), budget.PHASES)
        self.assertEqual(budget.WORK_SECONDS, 2040)
        self.assertEqual(budget.bounded(["true"], time.monotonic()+3), 0)
        self.assertEqual(budget.bounded(["false"], time.monotonic()+3), 1)
        self.assertEqual(budget.bounded(["true"], time.monotonic()-1), 124)

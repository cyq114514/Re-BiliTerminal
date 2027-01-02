"""Offline package-entry contract: real scripts, fake transport, no emulator, network or root."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
FENCE = 'bash scripts/ci-isolate-emulator.sh'
GUEST = '''#!/bin/sh
set -eu
case "$*" in
  get-serialno) echo "${ANDROID_SERIAL:-emulator-5554}" ;;
  '-s '* )
    test "$2" = "${ANDROID_SERIAL:-emulator-5554}"
    shift 2
    case "$*" in
      get-state) echo device ;;
      get-serialno) echo "${ANDROID_SERIAL:-emulator-5554}" ;;
      'shell getprop ro.kernel.qemu; echo REBILI_PREFLIGHT_EXIT=$?'|'shell getprop ro.boot.qemu; echo REBILI_PREFLIGHT_EXIT=$?')
        echo 1; echo REBILI_PREFLIGHT_EXIT=0 ;;
      'shell getprop sys.boot_completed; echo REBILI_PREFLIGHT_EXIT=$?')
        echo 1; echo REBILI_PREFLIGHT_EXIT=0 ;;
      'shell getprop ro.build.version.sdk; echo REBILI_PREFLIGHT_EXIT=$?')
        echo "${MOCK_API:-19}"; echo REBILI_PREFLIGHT_EXIT=0 ;;
      'shell pm list packages; echo REBILI_PREFLIGHT_EXIT=$?') echo package:android
        if test "$CASE" = dirty; then echo package:com.RobinNotBad.BiliClient.re.test; fi
        echo REBILI_PREFLIGHT_EXIT=0 ;;
      root)
        case "$CASE" in
          transient|closed|denied|unprivileged)
            echo root >> "$CALLS"
            if test "$CASE" = denied; then echo 'permission denied' >&2; exit 1; fi
            if test "$CASE" = closed || ! test -f "$CALLS.once"; then
              : > "$CALLS.once"
              echo 'adb: unable to connect for root: closed' >&2
              exit 1
            fi ;;
        esac ;;
      wait-for-device) : ;;
      'shell id; echo REBILI_PREFLIGHT_EXIT=$?')
        if test "$CASE" = unprivileged; then echo 'uid=2000(shell)'; else echo 'uid=0(root)'; fi
        echo REBILI_PREFLIGHT_EXIT=0 ;;
      'shell umask 077;'*) echo REBILI_PRIVATE_DIR_OK ;;
      'push '*'/fence.sh') : ;;
      'shell /system/bin/sh '*'/fence.sh'*)
        echo fence >> "$CALLS"
        for family in iptables ip6tables; do
            echo "REBILI_PHASE=$family:create"
            echo "REBILI_PHASE=$family:rules"
            echo "REBILI_PHASE=$family:verify"
        done
        case "$CASE" in
          ok|transient) echo REBILI_OFFLINE_GUARD_OK; echo REBILI_GUEST_EXIT=0 ;;
          nomarker) echo REBILI_GUEST_EXIT=0 ;;
          noexit) echo REBILI_OFFLINE_GUARD_OK ;;
          remoteerr) echo REBILI_OFFLINE_GUARD_OK; echo REBILI_GUEST_EXIT=1 ;;
          adberr) echo REBILI_OFFLINE_GUARD_OK; echo REBILI_GUEST_EXIT=0; exit 1 ;;
        esac ;;
      'shell rm -f '*) : ;;
      *) echo 'disallowed downstream call' >> "$CALLS"; exit 1 ;;
    esac ;;
  'shell getprop ro.build.version.sdk') test "$CASE" = ok && test "$ANDROID_SERIAL" = emulator-5554
      echo post-fence-sdk-check >> "$CALLS"; exit 23 ;;
  *) echo 'unexpected or unpinned call' >> "$CALLS"; exit 1 ;;
esac
'''


def workflow_context(name, job):
    # Actual caller identity, not an asserted ABI or a product test result.
    ref = "refs/heads/fix/qookie-159-review-cloud" if name == "qookie-159" else "refs/pull/42/merge"
    return {"GITHUB_REPOSITORY":"owner/repo","GITHUB_JOB":job,
            "GITHUB_WORKFLOW_REF":f"owner/repo/.github/workflows/{name}.yml@{ref}"}


class GuestFenceTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.base = Path(self.tmp.name)
        self.bin = self.base / 'bin'
        self.bin.mkdir()
        # Keep adb/iptables out of PATH completely unless explicitly mocked. All host
        # filesystem writes are limited to the private test dir. No action credentials.
        for name in ('python3', 'dirname', 'mkdir', 'bash', 'timeout', 'tr', 'grep', 'mktemp', 'sleep', 'cat', 'rm', 'echo'):
            (self.bin / name).symlink_to(shutil.which(name))
        self.adb = self.bin / 'adb'
        self.adb.write_text(GUEST)
        self.adb.chmod(0o700)
        self.calls = self.base / 'calls'
        self.calls.touch()
        self.env = dict(PATH=str(self.bin), GITHUB_ACTIONS='true', RUNNER_ENVIRONMENT='github-hosted',
                        TMPDIR=str(self.base), CALLS=str(self.calls), UI_API='19', UI_SHAPE='legacy-phone',
                        UI_LABEL='mock', UI_APK_DIR='no-apks', UI_REPORT_DIR=str(self.base / 'reports'),
                        UI_ACCEPTANCE_RUN='true', ANDROID_SERIAL='emulator-5554')
        script = (ROOT / '.github/workflows/qookie-159.yml').read_text()
        body = script.split("cat > review.sh <<'SCRIPT'\n", 1)[1].split('\n          SCRIPT', 1)[0]
        self.qookie = self.base / 'review.sh'
        self.qookie.write_text('\n'.join(line[10:] for line in body.splitlines()))
        y = (ROOT / '.github/workflows/kitkat-pull-refresh.yml').read_text()
        opener = 'cat > "$RUNNER_TEMP/check-pull.sh" ' + "<<'SCRIPT'" + '\n'
        code = y.split(opener,1)[1].split('\n          SCRIPT',1)[0]
        self.pull = self.base / 'check-pull.sh'
        self.pull.write_text('\n'.join(line[10:] for line in code.splitlines()))

    def run_cmd(self, cmd, case, bind_identity=True):
        self.calls.write_text('')
        # Distinct actual caller invocations must not overwrite receipts.
        directory = Path(tempfile.mkdtemp(dir=self.base))
        env = dict(self.env, CASE=case, CI_PREFLIGHT_DIR=str(directory / "direct-preflight"),
                   UI_REPORT_DIR=str(directory / "reports"), MOCK_API="19")
        if bind_identity:
            # The direct wrapper uses the existing, unwired Watch context;
            # each specialized entry below models its actual workflow/job.
            callers = {
                "scripts/ci-isolate-emulator.sh": ("watch-acceptance", "device"),
                "scripts/ui/watch-acceptance-on-device.sh": ("watch-acceptance", "device"),
                "scripts/animeko-qa/run-device.sh": ("animeko-playback-acceptance", "playback"),
                "scripts/ui/settings-acceptance.sh": ("settings-acceptance", "settings"),
                "scripts/ui/watch-video-picker.sh": ("watch-video-picker", "picker"),
                str(self.qookie): ("qookie-159", "device"),
                str(self.pull): ("kitkat-pull-refresh", "api19"),
            }
            env.update(workflow_context(*callers[cmd[0]]))
        cwd = directory
        (cwd / "scripts").symlink_to(ROOT / "scripts")
        # Real historical qookie/pull/picker/settings callers have no API env.
        if cmd[0] != "scripts/ci-isolate-emulator.sh":
            for key in ("API", "CI_EXPECTED_API", "UI_API", "TEST_API"):
                env.pop(key, None)
            if cmd[0] == "scripts/ui/watch-acceptance-on-device.sh":
                env["UI_API"] = "19"
            if len(cmd) > 1 and cmd[1] in ("19", "21", "28", "30"):
                env["MOCK_API"] = cmd[1]
        return subprocess.run(['/bin/bash', *cmd], cwd=cwd, env=env,
                              text=True, capture_output=True, timeout=10)

    def test_root_disconnect_is_bounded_and_requires_verified_uid(self):
        for case, calls in [('transient', ['root', 'root', 'fence']),
                            ('closed', ['root', 'root']), ('denied', ['root']),
                            ('unprivileged', ['root', 'root'])]:
            with self.subTest(case=case):
                self.calls.with_suffix('.once').unlink(missing_ok=True)
                result = self.run_cmd(['scripts/ci-isolate-emulator.sh'], case)
                self.assertEqual(self.calls.read_text().splitlines(), calls)
                self.assertEqual(result.returncode == 0, case == 'transient')

    def test_all_entries_stop_before_install_or_start_without_verified_guest(self):
        entries = [('scripts/animeko-qa/run-device.sh', '19', 'kitkat'),
                   ('scripts/ui/settings-acceptance.sh', '19', 'legacy-square'),
                   ('scripts/ui/settings-acceptance.sh', '28', 'round'),
                   ('scripts/ui/watch-video-picker.sh', '21', 'square'),
                   ('scripts/ui/watch-video-picker.sh', '28', 'round'),
                   ('scripts/ui/watch-acceptance-on-device.sh',), (str(self.qookie), '28'), (str(self.pull),)]
        for entry in entries:
            for case in ('dirty', 'nomarker', 'noexit', 'remoteerr', 'adberr'):
                with self.subTest(entry=entry, case=case):
                    r = self.run_cmd(entry, case)
                    self.assertNotEqual(r.returncode, 0)
                    self.assertEqual(self.calls.read_text().splitlines(), [] if case == 'dirty' else ['fence'])
                    self.assertIn('refusing to', r.stdout + r.stderr)
                    self.assertNotIn('Verified clean offline emulator', r.stdout)

    def test_compact_refresh_reaches_device_checks_only_after_a_verified_fence(self):
        # Stop at its first post-fence probe. This host test never installs any package.
        r = self.run_cmd([str(self.pull)], 'ok')
        self.assertNotEqual(r.returncode,0)  # deliberate mock boundary
        self.assertEqual(self.calls.read_text().splitlines(), ['fence','post-fence-sdk-check'])
        self.assertIn('Verified clean offline emulator', r.stdout)
        self.assertLess(self.pull.read_text().index(FENCE),self.pull.read_text().index('adb install'))
        self.assertLess(self.pull.read_text().index(FENCE),self.pull.read_text().index('am instrument'))

    def test_known_api_workflow_callers_without_any_api_env(self):
        import json
        import yaml
        for name, job, api, folder in (
                ("recommend-card-layout","layout","30","recommend-evidence"),
                ("myspace-kitkat","square","19","myspace-evidence")):
            with self.subTest(workflow=name):
                raw = yaml.load((ROOT / ".github/workflows" / (name+".yml")).read_text(), Loader=yaml.BaseLoader)
                scripts=[step["with"]["script"] for spec in raw["jobs"].values() for step in spec["steps"]
                         if "ci-isolate-emulator.sh" in step.get("with",{}).get("script","")]
                self.assertEqual(len(scripts),1)
                command=scripts[0].replace("${{ matrix.api }}",api).replace("${{ matrix.shape }}","round")
                d=Path(tempfile.mkdtemp(dir=self.base));(d/"scripts").symlink_to(ROOT/"scripts")
                env={k:v for k,v in self.env.items() if k not in ("API","UI_API","CI_EXPECTED_API","TEST_API")}
                env.update(workflow_context(name,job),CASE="dirty",MOCK_API=api)
                ran=subprocess.run(["/bin/bash","-c",command],cwd=d,env=env,text=True,capture_output=True,timeout=10)
                self.assertNotEqual(ran.returncode,0)
                receipt=json.loads(next((d/folder).glob("emulator-preflight-*.json")).read_text())
                self.assertEqual(receipt["expected_api"],api)
                self.assertEqual(receipt["observed_api"],api)
                self.assertEqual(receipt["category"],"DEVICE_NOT_CLEAN")
                self.assertEqual(receipt["device_checks"],"NOT_RUN")

    def test_ambiguous_hosted_ui_fixture_identity_refuses_before_any_adb(self):
        # Record every ADB invocation, not just the root or fence commands
        # tracked by the other fixture assertions.
        self.adb.write_text(GUEST.replace("set -eu\n",'set -eu\necho attempted >> "$CALLS"\n',1))
        r=self.run_cmd(["scripts/ci-isolate-emulator.sh"],"ok",bind_identity=False)
        self.assertNotEqual(r.returncode,0)
        self.assertEqual(self.calls.read_text(),"")
        self.assertIn('"category": "CANDIDATE_OR_CONFIGURATION"',r.stderr)
        self.assertIn('"phase": "expected-abi"',r.stderr)
        self.assertNotIn("Verified clean offline emulator",r.stdout)

    def test_missing_adb_and_unrecognized_allowance_abort(self):
        self.adb.unlink()
        r = self.run_cmd(['scripts/ci-isolate-emulator.sh'], 'nomarker')
        self.assertNotEqual(r.returncode, 0)
        self.assertIn('INFRASTRUCTURE_SETUP', r.stderr)
        for args in (['18726'], ['10.0.2.2:18888'], ['dash-fixture', 'extra'], ['']):
            with self.subTest(args=args):
                r = self.run_cmd(['scripts/ci-isolate-emulator.sh', *args], 'nomarker')
                self.assertNotEqual(r.returncode, 0)
                self.assertNotIn('command not found', r.stderr)  # fails before the first adb call

    def test_real_guest_readback_contract(self):
        r = subprocess.run(['bash', 'scripts/test-ci-isolate-emulator.sh'], cwd=ROOT,
                           env=dict(PATH=os.defpath, TMPDIR=str(self.base)), capture_output=True, timeout=30)
        self.assertEqual(r.returncode, 0, r.stderr)

    def test_qookie_build_has_source_and_original_trigger(self):
        yml = (ROOT / '.github/workflows/qookie-159.yml').read_text()
        self.assertIn('branches: [fix/qookie-159-review-cloud]', yml)
        self.assertNotIn('workflow_dispatch:', yml)
        self.assertNotIn('pull_request:', yml)
        device = yml.split('\n  device:', 1)[1]
        self.assertLess(device.index('uses: actions/checkout@'), device.index('uses: actions/download-artifact@'))
        self.assertIn('actions/checkout@11d5960a326750d5838078e36cf38b85af677262',device)
        self.assertIn('persist-credentials: false', device.split('uses: actions/download-artifact@')[0])
        self.assertEqual(self.qookie.read_text().count(FENCE), 1)


class RecommendationDensityTest(unittest.TestCase):
    def test_real_guest_setup_uses_effective_density(self):
        source = (ROOT / "scripts/ui/recommend-cards.sh").read_text()
        command = source[source.index("effective_density()"):source.index("if ((api>=23))")]
        fake_adb = r"""
            set -euo pipefail
            a() {
                if [[ "$*" == 'shell wm density 160' ]]; then
                    echo write >> calls
                elif [[ "$*" == 'shell wm density' ]]; then
                    if [[ -f calls ]]; then echo "$after"; else echo "$before"; fi
                else
                    exit 9
                fi
            }
        """
        native = "Physical density: 160"
        wrong = native + "\nOverride density: 320"
        fixed = "Physical density: 320\nOverride density: 160"
        warning = "WARNING: linker: libdvm.so has text relocations. This is wasting memory and is a security risk. Please fix."
        for before, after, ok, writes in (
                (native, "", True, 0), (fixed, "", True, 0),
                (warning + "\r\n" + native, "", True, 0),
                (native + "\r\nOverride density: 160\r", "", True, 0),
                ("Physical density: 1\r60", "", False, 0),
                (wrong, "Physical density: 320\nOverride density: 1\r60", False, 1),
                (native + "\r\r", "", False, 0),
                (wrong, fixed, True, 1), (wrong, wrong, False, 1),
                (wrong + "\nOverride density: 160", "", False, 0),
                ("", "", False, 0), ("unexpected\n" + native, "", False, 0),
                ("Physical density: 1600", native, True, 1), ("Physical density: 320", "", False, 1)):
            with self.subTest(before=before, after=after), tempfile.TemporaryDirectory() as d:
                run = subprocess.run(["bash", "-c", fake_adb + command], cwd=d, capture_output=True,
                                     env=dict(os.environ, before=before, after=after), timeout=5)
                self.assertEqual(run.returncode == 0, ok, run.stderr)
                calls = Path(d) / "calls"
                self.assertEqual(calls.read_text().splitlines() if calls.exists() else [], ["write"] * writes)


DIR = b"REBILI_PRIVATE_DIR_OK\n"
OK = b"REBILI_OFFLINE_GUARD_OK\n"
EXIT = b"REBILI_GUEST_EXIT=0\n"
BAD = b"REBILI_GUEST_EXIT=1\n"
WARNING = (b"WARNING: linker: libdvm.so has text relocations. "
           b"This is wasting memory and is a security risk. Please fix.\n")
V4 = b"REBILI_PHASE=iptables:create\nREBILI_PHASE=iptables:rules\nREBILI_PHASE=iptables:verify\n"
V6 = V4.replace(b"iptables", b"ip6tables")
V6_ABSENT = b"REBILI_PHASE=ip6tables:absent\n"

# Intercept only the two receipts, leaving serial, API, inventory, root and cleanup intact.
ADB = """#!/bin/sh
set -eu
case "$*" in
    '-s emulator-5554 shell umask 077;'*) cat dir.out; cat dir.err >&2; exit "$DIR_RC" ;;
    '-s emulator-5554 push '*) echo push >> calls; exit 0 ;;
    '-s emulator-5554 shell /system/bin/sh '*)
        case "$*" in
            *"/fence.sh' $PORT; echo REBILI_GUEST_EXIT="'$?') : ;;
            *) exit 22 ;;
        esac
        echo fence >> calls
        cat guest.out
        exit "$GUEST_RC" ;;
esac
""" + GUEST


class IsolationReceipt(unittest.TestCase):
    def probe(self, guest=V4 + V6_ABSENT + OK + EXIT, directory=DIR, *, api="19", dash=False,
              dir_rc=0, guest_rc=0, dir_err=b"", accepted=False):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            adb = root / "adb"
            adb.write_text(ADB)
            adb.chmod(0o700)
            (root / "dir.out").write_bytes(directory)
            (root / "dir.err").write_bytes(dir_err)
            (root / "guest.out").write_bytes(guest)
            calls = root / "calls"
            calls.touch()
            workflow = "indexed-dash-compat" if dash else "legacy-resource-compat"
            env = dict(PATH=folder + os.pathsep + os.defpath, TMPDIR=folder, CASE="ok",
                       CALLS=str(calls), ANDROID_SERIAL="emulator-5554",
                       GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted",
                       GITHUB_REPOSITORY="owner/repo", GITHUB_JOB="device",
                       GITHUB_WORKFLOW_REF=f"owner/repo/.github/workflows/{workflow}.yml@refs/pull/42/merge",
                       PORT="18726" if dash else "0",
                       MOCK_API=api, CI_EXPECTED_API=api, CI_PREFLIGHT_DIR=folder,
                       DIR_RC=str(dir_rc), GUEST_RC=str(guest_rc))
            cmd = ["bash", str(ROOT / "scripts/ci-isolate-emulator.sh")]
            result = subprocess.run(cmd + (["dash-fixture"] if dash else []), cwd=root, env=env,
                                    capture_output=True, timeout=10)
            self.assertIn(b'"preflight": "READY_FOR_FENCE"', result.stderr)
            self.assertEqual(result.returncode == 0, accepted, result.stdout + result.stderr)
            self.assertEqual(b"Verified clean offline emulator" in result.stdout, accepted)
            self.assertNotIn(b"PRIVATE_PAYLOAD", result.stdout + result.stderr)
            if not accepted:
                self.assertIn(b"refusing to install/launch", result.stderr)
            return calls.read_text().splitlines(), result.stderr

    def test_real_phase_order_and_shell_framing(self):
        for api, eol, phases in (("19", b"\r\r\n", V4 + V6_ABSENT), ("21", b"\r\n", V4 + V6),
                                  ("28", b"\n", V4 + V6), ("30", b"\n", V4 + V6)):
            with self.subTest(api=api):
                warning = WARNING if api == "19" else b""
                self.assertEqual(self.probe((warning + phases + OK + EXIT).replace(b"\n", eol),
                                            (warning + DIR).replace(b"\n", eol),
                                            api=api, dash=api == "21", accepted=True)[0], ["push", "fence"])

    def test_complete_ordered_families_required(self):
        create, rules, verify = V4.splitlines(keepends=True)
        for phases in (b"", V6, V4, V6_ABSENT, V4 + V6_ABSENT + V6_ABSENT,
                       V4 + V6 + V6_ABSENT, V4 + V6_ABSENT + V6, create, create + rules, rules + verify, create + verify,
                       create + create + rules + verify, rules + create + verify,
                       V6 + V4, V4 + V4, V4 + V6 + V6, V4 + V6.splitlines(keepends=True)[0],
                       V4 + V6.replace(b":rules", b":create"), V4 + V6[:-1],
                       V4.replace(b":verify", b":verif"), V4.replace(b":rules", b":ru\rles"),
                       V4 + WARNING, V4 + b"REBILI_XT_RC=4\n"):
            with self.subTest(phases=phases):
                self.assertEqual(self.probe(phases + OK + EXIT)[0], ["push", "fence"])

    def test_guard_must_be_unique_ordered_and_final(self):
        for raw in (OK + BAD + EXIT, OK + EXIT + BAD, OK + OK + EXIT, OK + EXIT + EXIT,
                    EXIT + OK, OK, EXIT, b"", OK + EXIT + b"PRIVATE_PAYLOAD\n",
                    b"PRIVATE_PAYLOAD\n" + OK + EXIT, OK + WARNING + EXIT, OK + EXIT + WARNING,
                    OK + EXIT + b"\n", OK + EXIT[:-1], OK.replace(b"GUARD", b"GU\rARD") + EXIT,
                    OK + EXIT.replace(b"=0", b"=\r0"), OK + EXIT + b"\x00", b"REBILI_XT_RC=4\n" + OK + EXIT):
            with self.subTest(raw=raw):
                self.assertEqual(self.probe(V4 + V6_ABSENT + raw)[0], ["push", "fence"])
        self.assertEqual(self.probe(WARNING * 180 + V4 + V6_ABSENT + OK + EXIT)[0], ["push", "fence"])
        self.assertEqual(self.probe(guest_rc=1)[0], ["push", "fence"])
        _, err = self.probe(V4 + b"REBILI_XT_RC=4\n" + BAD, guest_rc=1)
        self.assertIn(b"REBILI_XT_RC=4", err)
        self.assertIn(BAD, err)

    def test_actual_guest_payload_proves_ipv6_switch(self):
        # Execute the actual guest body with the existing firewall stand-ins.
        # Only the /proc directory path is replaced in the isolated fixture;
        # production has no environment override for kernel IPv6 presence.
        payload = (ROOT / "scripts/ci-isolate-emulator.sh").read_text().split(
            "<<'GUEST'\n", 1)[1].split("\nGUEST\n", 1)[0]
        standins = (ROOT / "scripts/test-ci-isolate-emulator.sh").read_text().split(
            "<<'MOCK'\n", 1)[1].split("\nMOCK\n", 1)[0]
        self.assertEqual(payload.count("/proc/sys/net/ipv6"), 1)
        for ipv6 in (False, True):
            for fixture_port in ("0", "18726"):
                with self.subTest(ipv6=ipv6, fixture_port=fixture_port), tempfile.TemporaryDirectory() as d:
                    root = Path(d)
                    kernel = root / "ipv6"
                    if ipv6:
                        kernel.mkdir()
                    env = dict(PATH=os.defpath, TEST_TMP=d, CASE="offline", ARG=fixture_port)
                    guest = subprocess.run(["/bin/sh", "-c", standins + "\n" +
                        payload.replace("/proc/sys/net/ipv6", str(kernel)), "fixture", fixture_port],
                        cwd=root, env=env, capture_output=True, timeout=5)
                    self.assertEqual(guest.returncode, 0, guest.stderr)
                    expected = V4 + (V6 if ipv6 else V6_ABSENT) + OK + EXIT
                    self.assertEqual(guest.stdout + EXIT, expected)
                    self.assertEqual(guest.stderr, b"")
                    calls = (root / "calls").read_text()
                    self.assertEqual("ip6tables -N REBILI_QA_OUT" in calls, ipv6)
                    self.assertEqual("iptables -A REBILI_QA_OUT -p tcp -d 10.0.2.2 --dport 18726 -j ACCEPT" in calls,
                                     fixture_port == "18726")
                    self.assertEqual(self.probe(expected, dash=fixture_port == "18726", accepted=True)[0],
                                     ["push", "fence"])

    def test_private_directory_receipt_before_push(self):
        for raw in (b"", DIR + DIR, DIR + b"PRIVATE_PAYLOAD\n", DIR.replace(b"DIR", b"D\rIR"), DIR + EXIT):
            with self.subTest(raw=raw):
                self.assertEqual(self.probe(directory=raw)[0], [])
        self.assertEqual(self.probe(dir_rc=1)[0], [])
        self.assertEqual(self.probe(dir_err=b"PRIVATE_PAYLOAD\n")[0], [])


if __name__ == '__main__':
    unittest.main()

"""Actual host provisioning entry point with isolated, fake package/tool executables.

The shell controls prove ordering/fail-closed behavior; no package manager,
device, APK, media artifact, or external network is contacted by these tests.
"""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

import yaml
from sort_repro_subject import EXPECTED, HEAD, REPO

ROOT = Path(__file__).resolve().parents[2]
HELPER = ROOT / "scripts/ui/prepare-media-tools.sh"
RUNNER = (ROOT / "scripts/ui/run-on-device.sh").read_text()
BASH = shutil.which("bash")
TOOL = r'''#!/bin/bash
set -eu
[[ "$#" == 1 && "$1" == -version ]]
tool="${0##*/}"
printf '%s version\n' "$tool" >> "$EVENTS"
if [[ "$MODE" == bad_version && "$tool" == ffprobe ]]; then
    printf '%s\n' 'wrong version synthetic-private-path'; exit 0
fi
printf '%s version synthetic\n' "$tool"
'''
SUDO = r'''#!/bin/bash
set -eu
printf '%s\n' "$*" >> "$EVENTS"
[[ "$1" == -n && "$2" == timeout && "$3" == -k && "$4" == 5 && "$5" =~ ^[0-9]+$ && "$5" -gt 0 && "$5" -le 180 ]]
limit=$5
shift 5
for arg in env LC_ALL=C DEBIAN_FRONTEND=noninteractive apt-get \
    -o DPkg::Lock::Timeout=20 -o Acquire::AllowInsecureRepositories=false \
    -o APT::Get::AllowUnauthenticated=false; do
    [[ "$1" == "$arg" ]]
    shift
done
if [[ "$*" == 'update -q' ]]; then
    [[ "$limit" == 180 ]]
    [[ "$MODE" != update_timeout ]] || exit 124
    if [[ "$MODE" == update_failed ]]; then
        printf '%s\n' 'E: Could not get lock /SECRET_PRIVATE_PATH' >&2; exit 100
    fi
elif [[ "$*" == '-q -y --no-install-recommends --no-remove --download-only install ffmpeg' ]]; then
    [[ "$limit" == 150 ]]
    if [[ "$MODE" == download_timeout ]]; then
        printf '%s\n' 'Get:1 https://account:SECRET_TOKEN@example.invalid/video' >&2
        printf '%s\n' 'Err:1 Temporary failure resolving SECRET_DOMAIN' >&2
        printf '%s\n' 'CI_MEDIA_TOOLS outcome=READY_FOR_NEXT_STAGE SECRET_INJECTED' >&2
        printf '%0140000d\n' 0 >&2
        exit 124
    fi
    [[ "$MODE" != download_failed ]] || exit 100
    read -r tick < "$CLOCK_FILE"
    advance=12
    case "$MODE" in
        near_budget) advance=150 ;;
        download_expired) advance=180 ;;
    esac
    printf '%s\n' "$((tick+advance))" > "$CLOCK_FILE"
elif [[ "$*" == '-q -y --no-install-recommends --no-remove --no-download install ffmpeg' ]]; then
    if [[ "$MODE" == near_budget ]]; then [[ "$limit" == 29 ]]
    else [[ "$limit" == 167 ]]; fi
    if [[ "$MODE" == install_timeout ]]; then
        printf '%s\n' 'Setting up SECRET_PACKAGE' >&2; exit 124
    fi
    if [[ "$MODE" == install_failed ]]; then
        printf '%s\n' 'dpkg: error processing SECRET_PACKAGE' >&2; exit 100
    fi
    for tool in ffmpeg ffprobe; do
        [[ "$MODE" != missing_after_install || "$tool" != ffprobe ]] || continue
        printf '%s' "$TOOL_SOURCE" > "$BIN/$tool"
        chmod 700 "$BIN/$tool"
    done
else
    exit 99
fi
'''
PYTHON = r'''#!/bin/bash
set -eu
if [[ "$*" == '-B -c import time; print(time.monotonic_ns() // 1_000_000_000)' ]]; then
    read -r tick < "$CLOCK_FILE"
    printf '%s\n' "$tick"
else
    exec "$REAL_PYTHON" "$@"
fi
'''
APT_PREFIX = (" env LC_ALL=C DEBIAN_FRONTEND=noninteractive apt-get "
              "-o DPkg::Lock::Timeout=20 -o Acquire::AllowInsecureRepositories=false "
              "-o APT::Get::AllowUnauthenticated=false ")
TIMEOUT = r'''#!/bin/bash
set -eu
[[ "$1" == -k && "$2" == 2 && "$3" == 10 && "$5" == -version && "$#" == 5 ]]
if [[ "$MODE" == version_timeout && "$4" == */ffprobe ]]; then exit 124; fi
shift 3
exec "$@"
'''


class HostMediaTools(unittest.TestCase):
    def environment(self, root, mode, present):
        bin_path = root / "bin"
        bin_path.mkdir()
        for name in ("mkdir", "tee", "chmod", "cmp", "wc", "rm"):
            (bin_path / name).symlink_to(shutil.which(name))
        for name, source in (("sudo", SUDO), ("timeout", TIMEOUT), ("python3", PYTHON),
                             *((x, TOOL) for x in present)):
            path = bin_path / name
            path.write_text(source, encoding="utf-8")
            path.chmod(0o700)
        events = root / "events"
        events.touch()
        runner_temp = root / "runner-temp"
        runner_temp.mkdir()
        clock_file = root / "clock"
        clock_file.write_text("1000\n")
        return dict(os.environ, PATH=str(bin_path), BIN=str(bin_path), EVENTS=str(events),
                    CLOCK_FILE=str(clock_file), REAL_PYTHON=sys.executable,
                    MODE=mode, TOOL_SOURCE=TOOL, GITHUB_ACTIONS="true",
                    RUNNER_ENVIRONMENT="github-hosted", GITHUB_JOB="ui-smoke",
                    GITHUB_REPOSITORY="owner/repo",
                    GITHUB_WORKFLOW_REF="owner/repo/.github/workflows/ci.yml@refs/pull/42/merge",
                    RUNNER_TEMP=str(runner_temp), UI_REPORT_DIR=str(root / "ui-report"),
                    GITHUB_SHA="a"*40, GITHUB_RUN_ID="42", GITHUB_RUN_ATTEMPT="1",
                    UI_DEVICE_ID="round-watch", UI_ACCEPTANCE_RUN="false",
                    GITHUB_EVENT_NAME="schedule", GITHUB_REF="")

    @staticmethod
    def receipt_dir(env):
        return Path(env["RUNNER_TEMP"]) / (
            f"rebili-ui-media-tools-{env['GITHUB_RUN_ID']}-{env['GITHUB_RUN_ATTEMPT']}-{env['UI_DEVICE_ID']}")

    def call(self, root, env, mode):
        # On failure the real host script rc must block the subsequent guest
        # marker. No fake test verdict is written, on either outcome.
        cmd = r'''set -eu
"$BASH_BIN" "$HELPER" "$OP"
printf '%s\n' next-stage >> "$EVENTS"
'''
        return subprocess.run([BASH, "-c", cmd], cwd=root, env=dict(env, BASH_BIN=BASH,
            HELPER=str(HELPER), OP=mode),
            capture_output=True, text=True, timeout=15)

    def test_dedicated_sort_media_subject_and_fork_refusal(self):
        for fork in (False, True):
            with self.subTest(fork=fork), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                env = self.environment(root, "normal", ())
                env.update(EXPECTED)
                env.update(GITHUB_REF="refs/pull/42/merge",
                           GITHUB_WORKFLOW_REF=REPO + "/.github/workflows/round-sort-repro.yml@refs/pull/42/merge")
                repo = {"id": 123, "full_name": REPO}
                origin = {"id": 124, "full_name": "fork/repo"} if fork else repo
                event = {"action": "opened", "number": 42, "repository": repo,
                         "pull_request": {"number": 42, "state": "open",
                                          "head": {"ref": HEAD, "repo": origin},
                                          "base": {"ref": "main", "repo": repo}}}
                event_path = root / "event.json"
                event_path.write_text(json.dumps(event), encoding="utf-8")
                env["GITHUB_EVENT_PATH"] = str(event_path)
                result = self.call(root, env, "provision")
                if fork:
                    self.assertEqual(result.returncode, 2)
                    self.assertEqual((root / "events").read_text(), "")
                    self.assertFalse(self.receipt_dir(env).exists())
                else:
                    self.assertEqual(result.returncode, 0, result.stderr)
                    lines = (root / "events").read_text().splitlines()
                    self.assertEqual(lines, [
                        "-n timeout -k 5 180" + APT_PREFIX + "update -q",
                        "-n timeout -k 5 150" + APT_PREFIX + "-q -y --no-install-recommends --no-remove --download-only install ffmpeg",
                        "-n timeout -k 5 167" + APT_PREFIX + "-q -y --no-install-recommends --no-remove --no-download install ffmpeg",
                        "ffmpeg version", "ffprobe version", "next-stage"])
                    result = self.call(root, env, "verify")
                    self.assertEqual(result.returncode, 0, result.stderr)
                    self.assertEqual((root / "events").read_text().splitlines()[len(lines):],
                                     ["ffmpeg version", "ffprobe version", "next-stage"])
                    self.assertIn("phase=BEFORE_APK stage=END outcome=READY_FOR_NEXT_STAGE",
                                  (self.receipt_dir(env) / "before-apk.txt").read_text())

    def test_pre_guest_provision_missing_or_already_present_then_recheck(self):
        for present in ((), ("ffmpeg",), ("ffprobe",), ("ffmpeg", "ffprobe")):
            with self.subTest(present=present), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                env = self.environment(root, "normal", present)
                result = self.call(root, env, "provision")
                self.assertEqual(result.returncode, 0, result.stderr)
                lines = (root / "events").read_text().splitlines()
                expected = [
                    "-n timeout -k 5 180" + APT_PREFIX + "update -q",
                    "-n timeout -k 5 150" + APT_PREFIX + "-q -y --no-install-recommends --no-remove --download-only install ffmpeg",
                    "-n timeout -k 5 167" + APT_PREFIX + "-q -y --no-install-recommends --no-remove --no-download install ffmpeg"
                ] if len(present) != 2 else []
                self.assertEqual(lines, expected + ["ffmpeg version", "ffprobe version", "next-stage"])
                result = self.call(root, env, "verify")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual((root / "events").read_text().splitlines()[len(lines):],
                                 ["ffmpeg version", "ffprobe version", "next-stage"])
                path = self.receipt_dir(env)
                self.assertEqual({p.name for p in path.iterdir()}, {"before-avd.txt","before-apk.txt"})
                pre, post = ((path / n).read_text() for n in ("before-avd.txt","before-apk.txt"))
                self.assertIn("phase=BEFORE_AVD stage=END outcome=READY_FOR_NEXT_STAGE", pre)
                self.assertIn("phase=BEFORE_APK stage=END outcome=READY_FOR_NEXT_STAGE", post)
                self.assertNotIn("PASS", pre + post)
                self.assertFalse((root / "ui-report").exists())

    def test_apt_preserves_runner_managed_acquire_policy(self):
        # The hosted image already manages mirror failover. The exact fake
        # privileged APT command must accept all three stages without local
        # retry/transport overrides; these cannot leak into any phase.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            env = self.environment(root, "normal", ())
            result = self.call(root, env, "provision")
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            commands = [line for line in (root / "events").read_text().splitlines()
                        if "apt-get" in line]
            self.assertEqual(len(commands), 3)
            for command in commands:
                for option in ("Acquire::Retries", "Acquire::http::Timeout", "Acquire::https::Timeout"):
                    self.assertNotIn(option, command)
                self.assertIn("-o Acquire::AllowInsecureRepositories=false", command)
                self.assertIn("-o APT::Get::AllowUnauthenticated=false", command)
            self.assertTrue(commands[0].startswith("-n timeout -k 5 180"))
            self.assertTrue(commands[1].startswith("-n timeout -k 5 150"))
            self.assertTrue(commands[2].startswith("-n timeout -k 5 167"))

    def test_failure_at_exact_prerequisite_never_reaches_guest(self):
        cases = (
            ("update_timeout", (), "APT_UPDATE", 124, 1),
            ("update_failed", (), "APT_UPDATE", 100, 1),
            ("download_failed", (), "APT_DOWNLOAD", 100, 2),
            ("download_timeout", (), "APT_DOWNLOAD", 124, 2),
            ("download_expired", (), "APT_BUDGET", 124, 2),
            ("install_failed", (), "APT_INSTALL", 100, 3),
            ("install_timeout", (), "APT_INSTALL", 124, 3),
            ("missing_after_install", (), "VERIFY_FFPROBE", 127, 3),
            ("bad_version", ("ffmpeg","ffprobe"), "VERIFY_FFPROBE", 2, 0),
            ("version_timeout", ("ffmpeg","ffprobe"), "VERIFY_FFPROBE", 124, 0),
        )
        for mode,present,stage,rc,package_calls in cases:
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                env = self.environment(root, mode, present)
                result = self.call(root, env, "provision")
                self.assertEqual(result.returncode, 2, result.stderr)
                lines = (root / "events").read_text().splitlines()
                self.assertEqual(sum("apt-get" in x for x in lines), package_calls)
                self.assertNotIn("next-stage", lines)
                self.assertIn(f"phase=BEFORE_AVD stage={stage} outcome=FIXTURE_FAIL rc={rc} instrumentation=NOT_RUN", result.stdout)
                self.assertNotIn("READY_FOR_NEXT_STAGE", result.stdout)
                self.assertNotIn("synthetic-private-path", result.stdout + result.stderr)
                report = self.receipt_dir(env)
                raw = (report / "before-avd.txt").read_text()
                self.assertNotIn("SECRET", result.stdout + result.stderr + raw)
                self.assertNotIn("READY_FOR_NEXT_STAGE", raw)
                self.assertFalse((report / ".apt-output").exists())
                if mode == "download_timeout":
                    self.assertIn("stage=APT_DOWNLOAD hints=FETCH,TRANSPORT_HINT,PARTIAL_LOG cause=UNVERIFIED", raw)
                    self.assertFalse(any("--no-download" in line for line in lines))
                if mode == "install_failed":
                    self.assertIn("stage=APT_INSTALL hints=DPKG_HINT cause=UNVERIFIED", raw)
                if mode == "install_timeout":
                    self.assertIn("stage=APT_INSTALL hints=CONFIGURE cause=UNVERIFIED", raw)
                if mode == "update_failed":
                    self.assertIn("stage=APT_UPDATE hints=LOCK_HINT cause=UNVERIFIED", raw)

    def test_shared_budget_and_no_pre_download_receipt_can_borrow_install(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            env = self.environment(root, "near_budget", ())
            self.assertEqual(self.call(root, env, "provision").returncode, 0)
            events = (root / "events").read_text()
            self.assertIn("-n timeout -k 5 150" + APT_PREFIX + "-q -y --no-install-recommends --no-remove --download-only install ffmpeg", events)
            self.assertIn("-n timeout -k 5 29" + APT_PREFIX + "-q -y --no-install-recommends --no-remove --no-download install ffmpeg", events)
            report = self.receipt_dir(env)
            pre = report / "before-avd.txt"
            lines = pre.read_text().splitlines(keepends=True)
            pre.write_text("".join(line for line in lines if "stage=APT_DOWNLOAD" not in line))
            result = self.call(root, env, "verify")
            self.assertEqual(result.returncode, 2)
            self.assertIn("stage=HOST_RECEIPT outcome=FIXTURE_FAIL", result.stderr)
            self.assertFalse((report / "before-apk.txt").exists())

    def test_recheck_never_installs_and_nonstandard_provision_refused(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            env = self.environment(root, "normal", ("ffmpeg","ffprobe"))
            self.assertEqual(self.call(root, env, "provision").returncode, 0)
            (root / "bin/ffprobe").unlink()
            result = self.call(root, env, "verify")
            self.assertEqual(result.returncode, 2)
            self.assertIn("phase=BEFORE_APK stage=VERIFY_FFPROBE outcome=FIXTURE_FAIL rc=127", result.stdout)
            self.assertEqual((root / "events").read_text().splitlines(),
                             ["ffmpeg version","ffprobe version","next-stage","ffmpeg version"])
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            env = self.environment(root, "normal", ("ffmpeg",))
            for altered in ({"GITHUB_ACTIONS":"false"}, {"RUNNER_ENVIRONMENT":"self-hosted"},
                            {"GITHUB_JOB":"watch-acceptance"}, {"GITHUB_SHA":"bad"},
                            {"GITHUB_WORKFLOW_REF":"owner/repo/.github/workflows/watch-acceptance.yml@refs/pull/42/merge"},
                            {"GITHUB_WORKFLOW_REF":""}, {"GITHUB_REPOSITORY":"other/repo"},
                            {"GITHUB_RUN_ATTEMPT":"0"}, {"UI_DEVICE_ID":"standard-phone"}):
                result = self.call(root, dict(env, **altered), "provision")
                self.assertEqual(result.returncode, 2)
                self.assertIn("instrumentation=NOT_RUN", result.stderr)
            self.assertEqual((root / "events").read_text(), "")

    def test_profile_specific_tools_use_real_visual_audit_predicate(self):
        for profile, present, visual in (("small-phone", ("ffmpeg",), False),
                                      ("square-watch", ("ffprobe",), False),
                                      ("square-watch", ("ffprobe",), True),
                                      ("round-watch", ("ffmpeg","ffprobe"), False)):
            with self.subTest(profile=profile,visual=visual), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                env = self.environment(root,"normal",present)
                env["UI_DEVICE_ID"] = profile
                if visual:
                    event=root/"event.json"
                    event.write_text(json.dumps({"ref":"refs/heads/main", "created":False, "deleted":False, "forced":False,
                        "after":"a"*40, "head_commit":{"id":"a"*40,"message":"test [watch-regression]"}}))
                    env.update(GITHUB_EVENT_NAME="push",GITHUB_REF="refs/heads/main",GITHUB_EVENT_PATH=str(event))
                result=self.call(root,env,"provision")
                self.assertEqual(result.returncode,0,result.stderr)
                events=(root/"events").read_text().splitlines()
                self.assertEqual(sum("apt-get" in x for x in events), 3 if visual else 0)
                expected=["ffmpeg version"] if profile=="small-phone" else (
                    ["ffprobe version"] if profile=="square-watch" and not visual else ["ffmpeg version","ffprobe version"])
                self.assertEqual(events[-len(expected)-1:],expected+["next-stage"])
                self.assertEqual(self.call(root,env,"verify").returncode,0)

    def test_wrong_stale_or_extra_host_receipt_fails_closed(self):
        for mode in ("wrong-sha","wrong-run","wrong-attempt","wrong-device","truncated","duplicate","extra","symlink"):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as tmp:
                root=Path(tmp)
                env=self.environment(root,"normal",("ffmpeg","ffprobe"))
                self.assertEqual(self.call(root,env,"provision").returncode,0)
                report=self.receipt_dir(env)
                pre=report/"before-avd.txt"
                raw=pre.read_text()
                if mode=="wrong-sha": pre.write_text(raw.replace("sha="+"a"*40,"sha="+"b"*40))
                elif mode=="wrong-run": pre.write_text(raw.replace("run=42","run=41"))
                elif mode=="wrong-attempt": pre.write_text(raw.replace("attempt=1","attempt=2"))
                elif mode=="wrong-device": pre.write_text(raw.replace("device=round-watch","device=square-watch"))
                elif mode=="truncated": pre.write_text(raw[:-1])
                elif mode=="duplicate": pre.write_text(raw+raw)
                elif mode=="extra": (report/"extra").write_text("unknown")
                elif mode=="symlink":
                    copied=root/"old.txt";copied.write_text(raw);pre.unlink();pre.symlink_to(copied)
                before=(root/"events").read_text()
                result=self.call(root,env,"verify")
                self.assertEqual(result.returncode,2)
                self.assertIn("phase=BEFORE_APK stage=HOST_RECEIPT outcome=FIXTURE_FAIL",result.stderr)
                self.assertEqual((root/"events").read_text(),before)
                self.assertFalse((report/"before-apk.txt").exists())
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            env=self.environment(root,"normal",("ffmpeg","ffprobe"))
            report=self.receipt_dir(env); report.mkdir(); stale=report/"before-avd.txt";stale.write_text("old")
            result=self.call(root,env,"provision")
            self.assertEqual(result.returncode,2)
            self.assertIn("stage=FRESH_REPORT outcome=FIXTURE_FAIL",result.stderr)
            self.assertEqual(stale.read_text(),"old")
            self.assertEqual((root/"events").read_text(),"")

    def test_pre_avd_receipt_is_separate_from_exact_later_pre_apk_failure_gate(self):
        from test_emulator_preflight import PreflightTests
        standard = dict(GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted", GITHUB_JOB="ui-smoke",
                        GITHUB_REPOSITORY="owner/repo", GITHUB_WORKFLOW_REF="owner/repo/.github/workflows/ci.yml@refs/pull/42/merge",
                        UI_DEVICE_ID="round-watch", UI_API="30", UI_ARCH="x86", CI_EXPECTED_ABI="x86")
        ran, receipt, trace = PreflightTests().probe("rootfailed", api="30", **standard)
        self.assertNotEqual(ran.returncode, 0)
        self.assertEqual(receipt["category"],"INFRASTRUCTURE_TRANSPORT_CONFIRMED")
        self.assertEqual(receipt["device_checks"],"NOT_RUN")
        self.assertEqual(receipt["phase"],"root")
        self.assertNotIn("install",trace)
        for mode in ("separate","contaminated","wrong-subject"):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as tmp:
                root=Path(tmp)
                env=self.environment(root,"normal",("ffmpeg","ffprobe"))
                self.assertEqual(self.call(root,env,"provision").returncode,0)
                self.assertFalse((root/"ui-report").exists())
                ui=root/"ui-report";ui.mkdir()
                proof = dict(receipt, sha="b"*40) if mode=="wrong-subject" else receipt
                (ui/"emulator-preflight-emulator-5554-attempt1.json").write_text(json.dumps(proof))
                (ui/"infra-failure.txt").write_text("synthetic fallback")
                if mode=="contaminated":
                    shutil.copyfile(self.receipt_dir(env)/"before-avd.txt",ui/"host-media-tools.txt")
                result=subprocess.run([sys.executable,"-B",str(ROOT/"scripts/ui/make-report.py"),
                    "--report-dir",str(ui),"--device-id","round-watch","--api","30","--commit","a"*40,
                    "--instrumentation-exit","999"],capture_output=True,text=True,timeout=10,
                    env=dict(os.environ, GITHUB_RUN_ID="42", GITHUB_RUN_ATTEMPT="1",
                             CI_EXPECTED_SERIAL="emulator-5554", ANDROID_SERIAL="emulator-5554", **standard))
                self.assertEqual(result.returncode,2,result.stderr)
                data=json.loads((ui/"status.json").read_text())
                self.assertFalse(data["evidence_valid"])
                self.assertFalse(data["automatic_test_retry"])
                if mode=="separate":
                    self.assertEqual((data["failure_classification"],data["device_execution"]),
                                     ("INFRASTRUCTURE_TRANSPORT_CONFIRMED","NOT_RUN"))
                else:
                    self.assertEqual((data["failure_classification"],data["device_execution"]),
                                     ("DEVICE_OR_EVIDENCE_UNVERIFIED","UNVERIFIED"))

    def test_workflow_uses_exact_media_profiles_before_avd(self):
        workflow = yaml.load((ROOT / ".github/workflows/ci.yml").read_text(), Loader=yaml.BaseLoader)
        steps = workflow["jobs"]["ui-smoke"]["steps"]
        [pre] = [s for s in steps if s.get("run") == 'bash scripts/ui/prepare-media-tools.sh provision']
        [avd] = [s for s in steps if s.get("id") == "emulator"]
        self.assertLess(steps.index(pre), steps.index(avd))
        self.assertEqual(pre["if"], "${{ matrix.id == 'round-watch' || matrix.id == 'square-watch' || matrix.id == 'small-phone' }}")
        self.assertEqual(pre["timeout-minutes"], "7")
        self.assertNotIn("continue-on-error", pre)
        [device_upload] = [s for s in steps if s.get("with",{}).get("path") == "ui-report/"]
        [host_upload] = [s for s in steps if s.get("name") == "Upload host media preparation evidence"]
        self.assertEqual(device_upload["with"]["path"],"ui-report/")
        self.assertEqual(host_upload["uses"], "actions/upload-artifact@ea165f8d65b6e75b540449e92b4886f43607fa02")
        self.assertIn("runner.temp",host_upload["with"]["path"])
        self.assertNotIn("ui-report",host_upload["with"]["path"])
        self.assertIn("github.run_attempt",host_upload["with"]["name"])
        self.assertIn("before-avd.txt",host_upload["with"]["path"])
        self.assertIn("before-apk.txt",host_upload["with"]["path"])

    def test_actual_pre_install_guard_fails_before_apk_and_preserves_routes(self):
        start = RUNNER.index("# Standard's host step provisions")
        end = RUNNER.index('stage "install APKs"', start)
        block = RUNNER[start:end]
        prefix = r'''set -Eeuo pipefail
REPORT=report
bash(){
    [[ "$*" == 'scripts/ui/prepare-media-tools.sh verify' ]]
    echo verify
    return "$VERIFY_EXIT"
}
'''
        for contract,device,rc,expected in (("standard.json","square-watch",2,2),
                ("standard.json","round-watch",0,0), ("standard.json","small-phone",0,0),
                ("standard.json","standard-phone",2,0), ("","round-watch",2,0)):
            with self.subTest(contract=contract,device=device,rc=rc):
                result = subprocess.run([BASH,"-c",prefix + block + "echo apk-install\n"],
                    env=dict(os.environ,METHOD_CONTRACT=contract,UI_DEVICE_ID=device,VERIFY_EXIT=str(rc)),
                    capture_output=True,text=True,timeout=5)
                self.assertEqual(result.returncode, expected)
                if contract and device != "standard-phone":
                    self.assertTrue(result.stdout.startswith("verify\n"))
                    self.assertEqual("apk-install" in result.stdout, rc == 0)
                else:
                    self.assertEqual(result.stdout, "apk-install\n")

    def test_old_postboot_clannad_install_failure_vs_new_before_guest(self):
        # The separate-acceptance fallback retains the original postboot
        # provisioning block. Exercise that actual block with the old empty
        # contract and a simulated bounded package failure. Then show the new
        # hosted pre-AVD entry point fails before any guest marker.
        start = RUNNER.index("# Prepare Clannad native MP4 verifier")
        end = RUNNER.index("# Separate API30 test-only IME", start)
        prefix = r'''set -Eeuo pipefail
CLANNAD_RECORD=true
METHOD_CONTRACT=
stage(){ echo "$1"; }
command(){ return 1; }
timeout(){ [[ "$1 $2 $3" == '-k 5 180' ]]; return 124; }
echo guest-launched
echo apk-installed
'''
        old = subprocess.run([BASH,"-c",prefix + RUNNER[start:end]],capture_output=True,text=True,timeout=5)
        self.assertEqual(old.returncode, 2)
        self.assertIn("guest-launched\napk-installed\n", old.stdout)
        self.assertIn("Clannad recording verifier provisioning failed", old.stdout)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            result = self.call(root,self.environment(root,"update_timeout",()),"provision")
            self.assertEqual(result.returncode, 2)
            self.assertNotIn("next-stage", (root/"events").read_text())
            self.assertIn("BEFORE_AVD stage=APT_UPDATE outcome=FIXTURE_FAIL", result.stdout)

    def test_offline_standard_never_runs_late_apt_but_existing_watch_fallback_does(self):
        prefix=r'''set -Eeuo pipefail
installed=false
stage(){ echo "$1"; }
command(){ [[ "$1 $2" == '-v ffmpeg' && "$installed" == true ]]; }
sudo(){
    printf 'apt %s\n' "$*"
    if [[ " $* " == *" install "* ]]; then installed=true; fi
}
'''
        for start_marker,end_marker in (('stage "prepare offline player resume fixture"', 'FIXTURE_DIR=$(mktemp'),
                                       ('stage "prepare offline 720p cache fixtures"', 'FIXTURES=$(mktemp')):
            start=RUNNER.index(start_marker)
            end=RUNNER.index(end_marker,start)
            block=RUNNER[start:end]
            for contract,gha,expected,packages in (("standard.json","true",2,0),("","true",0,2),("","false",2,0)):
                with self.subTest(start=start_marker,contract=contract,gha=gha):
                    result=subprocess.run([BASH,"-c",prefix+block],
                        env=dict(os.environ,METHOD_CONTRACT=contract,GITHUB_ACTIONS=gha),
                        capture_output=True,text=True,timeout=5)
                    self.assertEqual(result.returncode,expected,result.stderr)
                    self.assertEqual(sum(x.startswith("apt ") for x in result.stdout.splitlines()),packages)

    def test_late_fallback_apt_also_keeps_runner_acquire_policy(self):
        # #376 only rewrote pre-AVD provisioning; the late hosted fallback apt
        # calls in run-on-device.sh still overrode the runner's mirror failover
        # policy. Reject every valid apt-get Acquire retry/timeout override form
        # (-o Opt, -oOpt, --option=Opt, --option Opt, quoted values) and preserve
        # the original 180s / 150s APT budgets unchanged.
        def overrides(text):
            joined, logical = [], ""
            for raw in text.splitlines():
                if raw.endswith("\\"):
                    logical += raw[:-1] + " "
                    continue
                logical += raw
                if "apt-get" in logical and not logical.lstrip().startswith("#"):
                    joined.append(logical)
                logical = ""
            if logical and "apt-get" in logical and not logical.lstrip().startswith("#"):
                joined.append(logical)
            pat = re.compile(
                r"""(?:^|\s)(?:-o\s*|--option(?:=|\s+))["']?Acquire::"""
                r"""(?:Retries|http::Timeout|https::Timeout|ftp::Timeout)\b"""
            )
            return [line for line in joined if pat.search(line)]

        helper_text = HELPER.read_text()
        self.assertEqual(overrides(RUNNER), [])
        self.assertEqual(overrides(helper_text), [])
        self.assertNotIn("Acquire::Retries", RUNNER)
        # Preserve original bounded budgets: 180s total, 150s max download.
        self.assertIn("apt_stage APT_UPDATE 180 update -q", helper_text)
        self.assertIn("package_deadline=$((package_start + 180))", helper_text)
        self.assertIn("if (( download_limit > 150 )); then download_limit=150; fi", helper_text)
        self.assertIn("timeout -k 5 180 sudo apt-get update -qq", RUNNER)
        # Negative controls: old override forms and compact/long/quoted variants fail guard.
        for bad in (
            "sudo apt-get -o Acquire::Retries=3 update -qq",
            "sudo apt-get -oAcquire::Retries=3 update -qq",
            'sudo apt-get -o "Acquire::Retries=3" install -y -qq ffmpeg',
            "sudo apt-get --option=Acquire::Retries=3 update -qq",
            "sudo apt-get --option Acquire::http::Timeout=20 update -qq",
            "sudo apt-get -o Acquire::https::Timeout=20 update -qq",
            "sudo apt-get -o Acquire::ftp::Timeout=20 update -qq",
        ):
            with self.subTest(bad=bad):
                self.assertEqual(overrides(bad), [bad])


if __name__ == "__main__":
    unittest.main()

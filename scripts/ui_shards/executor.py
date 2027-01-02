#!/usr/bin/env python3
"""Independent Phase 2 UI shard execution adapter (shadow-only, no workflow changes).

Key invariants (hardened after R1 review):
1. Real guest lifecycle identity: `derive_guest_identity()` derives the 64-hex guest digest
   strictly from the guest's verified kernel `boot_id` UUID (and optional trusted host
   process identity from a real AVD provisioner). NEVER mixes `lane`, `execution`,
   `preflight_sha256`, or bare `serial`, and NEVER fabricates an identity on missing proof.
   The same live guest always yields the exact same guest digest across shards and retries.
2. Zero default fallbacks on ADB reads: every device property (`sdk`, `abi`, `model`,
   `characteristics`, `wm size`, `wm density`), APK badging (`aapt2`), install, `pm clear`,
   isolated prefs install, radio/battery setup, shard fixtures, and post-gates are strictly
   checked; any failure fails closed before continuing.
3. Clean pre-APK directory boundary: `screenshots/` and `logcat/` are NEVER created prior to
   preflight/isolation completing, so authentic pre-APK failures match the strict directory
   whitelist and can trigger at most ONE retry via a real host guest provisioner.
4. `ShardExecutor` NEVER offers a production bypass (`force_second_attempt` removed); only
   verified pre-APK infrastructure failures with a real host provisioner returning a distinct
   fresh guest may run attempt 2.
"""
import copy
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
for extra in (ROOT / "scripts", ROOT / "scripts/ci_verdict", ROOT / "scripts/ci_emulator"):
    if str(extra) not in sys.path:
        sys.path.insert(0, str(extra))

import preflight as emu_preflight
import shadow as verdict_v1
from ui_shards.plan import materialize_method_contract
from ui_shards import sim_evidence

UTC_FMT = "%Y-%m-%dT%H:%M:%SZ"
PKG_DEFAULT = "com.RobinNotBad.BiliClient.re.test"
GUEST_EXIT_MARK = "REBILI_GUEST_EXIT="
UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
ZERO_UUID = "00000000-0000-0000-0000-000000000000"
HOST_PROC_RE = re.compile(r"^[A-Za-z0-9_.:/-]{4,128}$")
ORIGIN_REAL_AVD = "real-avd"
ORIGIN_SIMULATED = "simulated-local"
VALID_ORIGINS = frozenset({ORIGIN_REAL_AVD, ORIGIN_SIMULATED})
REQUIRED_TERMINAL_CHECKPOINTS = ("pre_install", "post_instrument", "post_gates")


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fp:
        while True:
            chunk = fp.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def utc_now_str(dt=None) -> str:
    target = dt if dt is not None else datetime.now(timezone.utc)
    return target.astimezone(timezone.utc).strftime(UTC_FMT)


def parse_utc_timestamp(ts):
    """Parse strict YYYY-MM-DDTHH:MM:SSZ UTC timestamp or return None."""
    if not isinstance(ts, str) or len(ts) != 20 or not ts.endswith("Z"):
        return None
    try:
        return datetime.strptime(ts, UTC_FMT).replace(tzinfo=timezone.utc)
    except ValueError:
        return None


def is_valid_real_host_process_id(host_process_id) -> bool:
    """Validate a real AVD host process identity (rejecting missing or simulated prefixes)."""
    if not isinstance(host_process_id, str):
        return False
    norm = host_process_id.strip()
    if not HOST_PROC_RE.fullmatch(norm):
        return False
    low = norm.lower()
    if low.startswith(("sim-", "simulated-", "fake-", "mock-")) or ":sim-" in low:
        return False
    return True


def derive_guest_identity(boot_id):
    """Derive canonical guest lifecycle digest strictly from the guest kernel boot_id UUID alone.

    NEVER mixes optional host_process_id, lane, execution, preflight SHA, or serial — so the
    same live booted kernel ALWAYS yields the exact same guest_sha256 regardless of optional
    host process labels. Returns None (fail-closed) if boot_id is missing, malformed, or all-zero.
    """
    if not isinstance(boot_id, str):
        return None
    norm = boot_id.strip().lower()
    if not UUID_RE.fullmatch(norm) or norm == ZERO_UUID:
        return None
    return verdict_v1.sha({
        "schema": "guest-boot-v1",
        "boot_id": norm,
    })


def derive_preboot_guest_identity(host_process_id):
    """Derive pre-boot guest digest ONLY for pre-APK offline failures where kernel boot_id was unreachable."""
    if not isinstance(host_process_id, str):
        return None
    norm = host_process_id.strip()
    if not HOST_PROC_RE.fullmatch(norm):
        return None
    return verdict_v1.sha({
        "schema": "guest-host-process-preboot-v1",
        "host_process": norm,
    })


def write_guest_identity_evidence(
    attempt_dir: Path,
    *,
    serial: str,
    boot_id,
    boot_id_witness,
    host_process_id,
    source: str,
    evidence_origin: str,
    checkpoints: dict = None,
):
    """Persist raw boot/process guest identity witness (schema v2) with lifecycle checkpoints.

    Explicitly separates real AVD evidence (`evidence_origin='real-avd'`) from local simulated
    evidence (`evidence_origin='simulated-local'`).
    """
    if evidence_origin not in VALID_ORIGINS:
        raise ExecutionError(f"invalid evidence_origin: {evidence_origin}")
    if boot_id is not None:
        payload = {
            "schema": 2,
            "evidence_origin": evidence_origin,
            "mode": "boot-id",
            "serial": serial,
            "boot_id": boot_id.strip().lower(),
            "boot_id_witness": boot_id_witness,
            "host_process_id": host_process_id,
            "source": source,
            "checkpoints": copy.deepcopy(checkpoints or {}),
        }
    elif host_process_id is not None:
        payload = {
            "schema": 2,
            "evidence_origin": evidence_origin,
            "mode": "preboot-host-process",
            "serial": serial,
            "boot_id": None,
            "boot_id_witness": None,
            "host_process_id": host_process_id,
            "source": source,
            "checkpoints": copy.deepcopy(checkpoints or {}),
        }
    else:
        return None
    dest = attempt_dir / "guest-identity.json"
    dest.write_text(json.dumps(payload, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    return dest


def checkpoints_agree(pre: dict, other: dict) -> bool:
    """Verify two AVD identity checkpoints represent the exact same live guest instance."""
    if not isinstance(pre, dict) or not isinstance(other, dict):
        return False
    for key in ("serial", "avd_name", "sdk", "abi", "qemu", "boot_id", "host_process_id"):
        if pre.get(key) != other.get(key):
            return False
    return True


def parse_guest_witness_lines(raw_text: str, marker: str = GUEST_EXIT_MARK):
    """Require an exact terminal exit=0 witness from adb shell (no silent remote errors)."""
    if not isinstance(raw_text, str):
        return None
    text = re.sub(r"\r{1,2}\n", "\n", raw_text)
    if "\r" in text or any(ord(c) < 32 and c != "\n" for c in text):
        return None
    lines = text.rstrip("\n").split("\n")
    if not lines or lines[-1] != marker + "0":
        return None
    if any(line.startswith(marker) for line in lines[:-1]):
        return None
    return lines[:-1]


@dataclass
class RunContext:
    """Platform and candidate execution context pinned for one run."""
    candidate: dict
    policy_sha256: str
    run: int
    run_attempt: int
    runner: str
    observed_at: str
    expires_at: str
    pair: dict
    base_job_id: int = 5000
    apk_dir: Path = None
    repo_root: Path = ROOT
    pkg: str = PKG_DEFAULT


@dataclass
class AttemptOutcome:
    """Structured result emitted by a backend for one execution attempt."""
    execution: int
    attempt_dir: Path
    serial: str
    guest: str
    conclusion: str  # success | failure | timed_out | cancelled | skipped
    phase: str  # preflight | install | cold-start | instrument | post-gate | complete | not-started
    apk_installed: bool
    instrumentation_started: bool
    instrumentation_exit: int
    hiwear_ime_host_exit: int
    cold_start_ok: bool
    pair: dict
    gate_exits: dict = field(default_factory=dict)
    expired_flag: bool = False
    expires_at_override: str = None
    observed_at_override: str = None
    platform_not_started: bool = False
    failure_hint: str = ""
    guest_boot_id: str = None
    host_process_id: str = None
    evidence_origin: str = ORIGIN_REAL_AVD
    duration_seconds: float = None
    started_at: str = None
    finished_at: str = None


class ExecutionError(RuntimeError):
    """Fail-closed shard execution orchestration error."""


def verify_apk_pair_on_disk(apk_dir: Path, pair: dict, candidate: dict, recipe_sha256: str):
    """Verify actual app + androidTest APK bytes match the declared pair identity."""
    if pair is None:
        raise ExecutionError("missing verified APK pair")
    verdict_v1.check(pair["subject"] == verdict_v1.sha(candidate), "pair-subject-mismatch")
    verdict_v1.check(pair["recipe_sha256"] == recipe_sha256, "pair-recipe-mismatch")
    verdict_v1.check(pair["app_sha256"] != pair["test_sha256"], "identical-app-and-test-apk")
    if apk_dir is None:
        return None, None
    apks = sorted(p for p in Path(apk_dir).rglob("*.apk") if p.is_file() and not p.is_symlink())
    app_apks = [p for p in apks if "androidtest" not in p.name.lower()]
    test_apks = [p for p in apks if "androidtest" in p.name.lower()]
    if len(app_apks) != 1 or len(test_apks) != 1:
        raise ExecutionError(f"expected exactly 1 app APK and 1 androidTest APK in {apk_dir}")
    app_sha = sha256_file(app_apks[0])
    test_sha = sha256_file(test_apks[0])
    if app_sha != pair["app_sha256"] or test_sha != pair["test_sha256"]:
        raise ExecutionError("APK digest on disk disagrees with verified pair metadata")
    return app_apks[0], test_apks[0]


def write_junit_xml(dest: Path, method_outcomes: dict, *, skipped_messages=None, suite_name="ui-smoke"):
    """Write a standard JUnit XML matching UiReportListener & scripts/junit_evidence.py."""
    skipped_messages = skipped_messages or {}
    root = ET.Element("testsuites")
    failures = sum(1 for st in method_outcomes.values() if st == "FAIL")
    errors = sum(1 for st in method_outcomes.values() if st == "ERROR")
    skipped = sum(1 for st in method_outcomes.values() if st == "SKIP")
    suite = ET.SubElement(
        root,
        "testsuite",
        {
            "name": suite_name,
            "tests": str(len(method_outcomes)),
            "failures": str(failures),
            "errors": str(errors),
            "skipped": str(skipped),
            "time": f"{max(0.5, len(method_outcomes) * 0.25):.3f}",
        },
    )
    for full_id, status in method_outcomes.items():
        cls, _, name = full_id.partition("#")
        tc = ET.SubElement(suite, "testcase", {"classname": cls, "name": name, "time": "0.250"})
        if status == "SKIP":
            attrs = {}
            msg = skipped_messages.get(full_id)
            if msg:
                attrs["message"] = msg
            ET.SubElement(tc, "skipped", attrs)
        elif status == "FAIL":
            el = ET.SubElement(tc, "failure", {"message": f"Assertion failed in {name}"})
            el.text = f"java.lang.AssertionError: Assertion failed in {full_id}"
        elif status == "ERROR":
            el = ET.SubElement(tc, "error", {"message": f"Runtime error in {name}"})
            el.text = f"java.lang.RuntimeException: Runtime error in {full_id}"
    dest.parent.mkdir(parents=True, exist_ok=True)
    xml_bytes = ET.tostring(root, encoding="utf-8", xml_declaration=True)
    dest.write_bytes(xml_bytes + b"\n")
    return dest


@dataclass(frozen=True)
class ProvisionedGuest:
    """Identity returned by a real host AVD provisioner for one disposable guest."""
    serial: str
    host_process_id: str  # e.g. "qemu-pid:42108:start:1735732800"


class AdbShardBackend:
    """Real ADB device execution backend for one API 30 round-watch shard.

    Enforces:
    - Real kernel boot_id + optional host provisioner process identity (fail-closed if missing).
    - Zero default fallbacks on device property reads (`sdk`, `abi`, `wm size`, `wm density`, etc.).
    - Strict exit-code checks on every required ADB/isolation/install/prefs/fixture/post-gate step.
    - Clean pre-APK attempt directory (no `screenshots/` or `logcat/` created until preflight &
      isolation succeed).
    """

    def __init__(
        self,
        *,
        serial="emulator-5554",
        host_process_id=None,
        guest_provisioner=None,
        runner=subprocess.run,
        env_overrides=None,
        require_egress_fence=True,
    ):
        self.serial = serial
        self.host_process_id = host_process_id
        self.guest_provisioner = guest_provisioner
        self.runner = runner
        self.env_overrides = dict(env_overrides or {})
        self.require_egress_fence = require_egress_fence

    def _env(self, lane_plan, ctx: RunContext, attempt_dir: Path, execution: int):
        env = os.environ.copy()
        env.update(self.env_overrides)
        env.update({
            "ANDROID_SERIAL": self.serial,
            "CI_EXPECTED_SERIAL": self.serial,
            "CI_EXPECTED_API": str(lane_plan["api"]),
            "CI_EXPECTED_ABI": str(lane_plan["abi"]),
            "CI_PREFLIGHT_ATTEMPT": str(execution),
            "CI_PREFLIGHT_DIR": str(attempt_dir),
            "UI_DEVICE_ID": lane_plan["device_id"],
            "UI_API": str(lane_plan["api"]),
            "UI_TARGET": lane_plan["target"],
            "UI_ARCH": lane_plan["abi"],
            "UI_PROFILE": lane_plan["profile"],
            "UI_AVD": lane_plan["profile"],
            "UI_ROUND": lane_plan["round"],
            "UI_SHAPE": lane_plan["shape"],
            "UI_PKG": ctx.pkg,
            "UI_REPORT_DIR": str(attempt_dir),
            "GITHUB_SHA": ctx.candidate["merge"],
            "GITHUB_RUN_ID": str(ctx.run),
            "GITHUB_RUN_ATTEMPT": str(ctx.run_attempt),
        })
        return env

    def _call(self, cmd, *, env, timeout=60):
        return self.runner(cmd, env=env, capture_output=True, text=True, timeout=timeout, check=False)

    def _guest_shell_scalar(self, remote_cmd: str, *, env, timeout: int = 10):
        """Run a guest shell command with explicit terminal exit=0 witness; return single line or None."""
        proc = self._call(
            ["adb", "-s", self.serial, "shell", f"{remote_cmd}; echo {GUEST_EXIT_MARK}$?"],
            env=env,
            timeout=timeout,
        )
        if proc.returncode != 0:
            return None
        lines = parse_guest_witness_lines(proc.stdout or "")
        if lines is None or len(lines) != 1 or not lines[0].strip():
            return None
        return lines[0].strip()

    def _capture_avd_checkpoint(self, lane_plan, env):
        """Capture and verify a complete live AVD identity snapshot (zero default fallbacks).

        Checks host_process_id, serial, emu avd name, qemu=1, sdk, abi, and kernel boot_id + raw witness.
        Returns (checkpoint_dict, guest_sha) or (None, None) on any probe failure or mismatch.
        """
        if not is_valid_real_host_process_id(self.host_process_id):
            return None, None
        ser_p = self._call(["adb", "-s", self.serial, "get-serialno"], env=env, timeout=10)
        if ser_p.returncode != 0 or (ser_p.stdout or "").strip() != self.serial:
            return None, None
        avd_p = self._call(["adb", "-s", self.serial, "emu", "avd", "name"], env=env, timeout=10)
        avd_lines = [line.strip() for line in (avd_p.stdout or "").splitlines() if line.strip()]
        if avd_p.returncode != 0 or avd_lines != [lane_plan["profile"], "OK"]:
            return None, None
        qemu_k = self._guest_shell_scalar("getprop ro.kernel.qemu", env=env, timeout=10)
        qemu_b = self._guest_shell_scalar("getprop ro.boot.qemu", env=env, timeout=10) if qemu_k != "1" else "1"
        if qemu_k != "1" and qemu_b != "1":
            return None, None
        sdk = self._guest_shell_scalar("getprop ro.build.version.sdk", env=env, timeout=10)
        abi = self._guest_shell_scalar("getprop ro.product.cpu.abi", env=env, timeout=10)
        if sdk != str(lane_plan["api"]) or abi != str(lane_plan["abi"]):
            return None, None
        guest_sha, boot_id, boot_witness = self._read_real_guest_identity(env)
        if guest_sha is None:
            return None, None
        checkpoint = {
            "serial": self.serial,
            "avd_name": lane_plan["profile"],
            "sdk": sdk,
            "abi": abi,
            "qemu": True,
            "boot_id": boot_id,
            "boot_id_witness": boot_witness,
            "host_process_id": self.host_process_id,
        }
        return checkpoint, guest_sha

    def _read_real_guest_identity(self, env):
        """Read actual guest kernel boot_id + raw witness; return (guest_sha, boot_id, raw_witness) or (None, None, None)."""
        proc = self._call(
            ["adb", "-s", self.serial, "shell", f"cat /proc/sys/kernel/random/boot_id; echo {GUEST_EXIT_MARK}$?"],
            env=env,
            timeout=10,
        )
        if proc.returncode != 0:
            return None, None, None
        raw_stdout = proc.stdout or ""
        lines = parse_guest_witness_lines(raw_stdout)
        if lines is None or len(lines) != 1 or not lines[0].strip():
            return None, None, None
        boot_id = lines[0].strip().lower()
        guest_sha = derive_guest_identity(boot_id)
        if guest_sha is None:
            return None, None, None
        return guest_sha, boot_id, raw_stdout

    def provision_fresh_guest(self, lane_plan, ctx: RunContext, previous_guest: str):
        """Provision a genuinely new disposable AVD via the injected host provisioner."""
        if self.guest_provisioner is None:
            raise ExecutionError(
                "no host guest_provisioner configured; refusing to reuse an already-failed guest"
            )
        prov = self.guest_provisioner(lane_plan, ctx, previous_guest)
        if (
            not isinstance(prov, ProvisionedGuest)
            or not emu_preflight.SERIAL.fullmatch(prov.serial)
            or not is_valid_real_host_process_id(prov.host_process_id)
            or (self.host_process_id is not None and prov.host_process_id == self.host_process_id)
        ):
            raise ExecutionError("host guest_provisioner did not return a distinct verified guest process")
        self.serial = prov.serial
        self.host_process_id = prov.host_process_id
        return prov

    def _fail_pre_install(self, execution, attempt_dir, guest, boot_id, ctx, phase, hint, rc=1, started_utc=None, started_mono=None):
        dur = max(0.001, round(time.monotonic() - started_mono, 3)) if started_mono is not None else 0.001
        return AttemptOutcome(
            execution=execution,
            attempt_dir=attempt_dir,
            serial=self.serial,
            guest=guest,
            conclusion="failure",
            phase=phase,
            apk_installed=False,
            instrumentation_started=False,
            instrumentation_exit=rc,
            hiwear_ime_host_exit=0,
            cold_start_ok=False,
            pair=copy.deepcopy(ctx.pair),
            failure_hint=hint,
            guest_boot_id=boot_id,
            host_process_id=self.host_process_id,
            evidence_origin=ORIGIN_REAL_AVD,
            duration_seconds=dur,
            started_at=started_utc or utc_now_str(),
            finished_at=utc_now_str(),
        )

    def _read_device_info_strict(self, lane_plan, env):
        """Read live device properties via adb with ZERO default backfills."""
        props = {}
        for key, prop in (
            ("sdk", "ro.build.version.sdk"),
            ("arch", "ro.product.cpu.abi"),
            ("model", "ro.product.model"),
            ("device", "ro.product.device"),
            ("release", "ro.build.version.release"),
            ("characteristics", "ro.build.characteristics"),
        ):
            val = self._guest_shell_scalar(f"getprop {prop}", env=env, timeout=10)
            if val is None:
                return None, f"missing-device-prop:{prop}"
            props[key] = val

        wm_size = self._guest_shell_scalar("wm size", env=env, timeout=10)
        wm_density = self._guest_shell_scalar("wm density", env=env, timeout=10)
        if not wm_size or not re.search(r"(?:Physical|Override) size: [1-9][0-9]*x[1-9][0-9]*", wm_size):
            return None, "missing-or-invalid-wm-size"
        if not wm_density or not re.search(r"(?:Physical|Override) density: [1-9][0-9]*", wm_density):
            return None, "missing-or-invalid-wm-density"

        # Strictly verify live device matches expected shard profile before installing any APK.
        if props["sdk"] != str(lane_plan["api"]):
            return None, f"live-sdk-mismatch:{props['sdk']}"
        if props["arch"] != str(lane_plan["abi"]):
            return None, f"live-abi-mismatch:{props['arch']}"
        if "watch" not in props["characteristics"].split(","):
            return None, "live-device-not-watch"

        return {
            "device_id": lane_plan["device_id"],
            "api": str(lane_plan["api"]),
            "sdk": props["sdk"],
            "target": lane_plan["target"],
            "arch": props["arch"],
            "profile": lane_plan["profile"],
            "round": lane_plan["round"],
            "model": props["model"],
            "device": props["device"],
            "release": props["release"],
            "characteristics": props["characteristics"],
            "wm_size": wm_size,
            "wm_density": wm_density,
        }, None

    def _run_offline_media_fixtures(self, attempt_dir: Path, ctx: RunContext, env):
        """Prepare the real synthetic player + dash + offline-feed fixtures matching run-on-device.sh."""
        fixture_dir = attempt_dir / ".player-fixture"
        fixture_dir.mkdir(exist_ok=True)
        try:
            cmds = [
                ["ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=12",
                 "-t", "45", "-c:v", "libx264", "-preset", "ultrafast", "-crf", "30", "-pix_fmt", "yuv420p", "-an",
                 str(fixture_dir / "player-resume-fixture.mp4")],
                ["ffmpeg", "-hide_banner", "-loglevel", "error", "-i", str(fixture_dir / "player-resume-fixture.mp4"),
                 "-t", "6", "-c", "copy", "-f", "mpegts", str(fixture_dir / "live-route.ts")],
                ["ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=240x180:rate=12",
                 "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100", "-t", "45",
                 "-c:v", "libx264", "-preset", "ultrafast", "-crf", "34", "-pix_fmt", "yuv420p",
                 "-c:a", "aac", "-ac", "1", "-b:a", "32k", "-movflags", "+faststart",
                 str(fixture_dir / "player-battery-audio-fixture.mp4")],
                ["bash", str(ctx.repo_root / "scripts/ui/prepare-offline-feed-fixtures.sh"),
                 str(fixture_dir / "player-battery-audio-fixture.mp4"), str(fixture_dir)],
                ["ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=15",
                 "-t", "4", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-bf", "2", "-an",
                 str(fixture_dir / "dash-cache-video.mp4")],
                ["ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
                 "-t", "4", "-c:a", "aac", str(fixture_dir / "dash-cache-audio.m4a")],
            ]
            for cmd in cmds:
                p = self._call(cmd, env=env, timeout=120)
                if p.returncode != 0:
                    return False, "media-fixture-generation-failed"
            mk = self._call(["adb", "-s", self.serial, "shell", "run-as", ctx.pkg, "mkdir", "-p", "files"], env=env, timeout=15)
            if mk.returncode != 0:
                return False, "media-fixture-mkdir-failed"
            for name in (
                "player-resume-fixture.mp4",
                "live-route.ts",
                "player-battery-audio-fixture.mp4",
                "offline-cache-fixture.mp4",
                "offline-cache-fixture.ts",
                "offline-cache-fixture.sha256",
                "dash-cache-video.mp4",
                "dash-cache-audio.m4a",
            ):
                src = fixture_dir / name
                push = self._call(
                    ["adb", "-s", self.serial, "push", str(src), f"/data/local/tmp/rebili-fix-{name}"],
                    env=env,
                    timeout=30,
                )
                copy_p = self._call(
                    ["adb", "-s", self.serial, "shell",
                     f"run-as {ctx.pkg} sh -c 'cp /data/local/tmp/rebili-fix-{name} files/{name}' && rm -f /data/local/tmp/rebili-fix-{name}"],
                    env=env,
                    timeout=30,
                )
                if push.returncode != 0 or copy_p.returncode != 0:
                    return False, f"media-fixture-push-failed:{name}"
            sha_src = fixture_dir / "offline-cache-fixture.sha256"
            if sha_src.is_file():
                (attempt_dir / "offline-cache-fixture.sha256").write_bytes(sha_src.read_bytes())
            return True, None
        finally:
            for p in sorted(fixture_dir.rglob("*"), reverse=True):
                if p.is_file() or p.is_symlink():
                    p.unlink(missing_ok=True)
                elif p.is_dir():
                    p.rmdir()
            if fixture_dir.exists():
                fixture_dir.rmdir()

    def run_attempt(self, lane_plan, ctx: RunContext, attempt_dir: Path, execution: int) -> AttemptOutcome:
        # IMPORTANT: Do NOT create screenshots/ or logcat/ before preflight & isolation succeed!
        # An authentic pre-APK failure must leave ONLY the preflight receipt (+ guest-identity + meta) in attempt_dir.
        started_mono = time.monotonic()
        started_utc = utc_now_str()
        attempt_dir.mkdir(parents=True, exist_ok=True)
        env = self._env(lane_plan, ctx, attempt_dir, execution)

        # 1. Pre-APK isolation & preflight (preflight.py via ci-isolate-emulator.sh or direct preflight.py).
        if self.require_egress_fence:
            iso_cmd = ["bash", str(ctx.repo_root / "scripts/ci-isolate-emulator.sh")]
        else:
            iso_cmd = [sys.executable, "-B", str(ctx.repo_root / "scripts/ci_emulator/preflight.py"), "offline"]
        iso_proc = self._call(iso_cmd, env=env, timeout=120)

        if iso_proc.returncode != 0:
            guest, boot_id, boot_witness = self._read_real_guest_identity(env)
            source = "adb-kernel-boot-id"
            if guest is None and is_valid_real_host_process_id(self.host_process_id):
                guest = derive_preboot_guest_identity(self.host_process_id)
                source = "host-provisioner-process"
            if guest is not None and is_valid_real_host_process_id(self.host_process_id):
                write_guest_identity_evidence(
                    attempt_dir,
                    serial=self.serial,
                    boot_id=boot_id,
                    boot_id_witness=boot_witness,
                    host_process_id=self.host_process_id,
                    source=source,
                    evidence_origin=ORIGIN_REAL_AVD,
                )
            return self._fail_pre_install(
                execution, attempt_dir, guest, boot_id, ctx, "preflight", "preflight-or-fence-failed",
                iso_proc.returncode, started_utc=started_utc, started_mono=started_mono,
            )

        # Checkpoint 1 (pre_install): require real host process identity + complete live AVD snapshot (zero defaults!).
        if not is_valid_real_host_process_id(self.host_process_id):
            return self._fail_pre_install(
                execution, attempt_dir, None, None, ctx, "preflight", "missing-real-host-process-id",
                2, started_utc=started_utc, started_mono=started_mono,
            )
        pre_cp, guest = self._capture_avd_checkpoint(lane_plan, env)
        if pre_cp is None or guest is None:
            return self._fail_pre_install(
                execution, attempt_dir, None, None, ctx, "preflight", "missing-real-guest-boot-id",
                2, started_utc=started_utc, started_mono=started_mono,
            )

        boot_id = pre_cp["boot_id"]
        boot_witness = pre_cp["boot_id_witness"]
        checkpoints = {"pre_install": pre_cp}
        write_guest_identity_evidence(
            attempt_dir,
            serial=self.serial,
            boot_id=boot_id,
            boot_id_witness=boot_witness,
            host_process_id=self.host_process_id,
            source="adb-kernel-boot-id",
            evidence_origin=ORIGIN_REAL_AVD,
            checkpoints=checkpoints,
        )

        # 2. Verify APK pair on disk and read live device info with ZERO default fallbacks.
        app_apk, test_apk = verify_apk_pair_on_disk(
            ctx.apk_dir, ctx.pair, ctx.candidate, lane_plan["recipe_sha256"]
        )
        dev_info, dev_err = self._read_device_info_strict(lane_plan, env)
        if dev_err is not None:
            return self._fail_pre_install(execution, attempt_dir, guest, boot_id, ctx, "device-info", dev_err, 2)

        # Preflight & device identity passed — now safe to create report subdirectories & write device-info.json.
        (attempt_dir / "screenshots").mkdir(exist_ok=True)
        (attempt_dir / "logcat").mkdir(exist_ok=True)
        (attempt_dir / "device-info.json").write_text(
            json.dumps(dev_info, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
        )
        contract_path = materialize_method_contract(lane_plan, attempt_dir / "method-contract.json")

        # 3. Resolve real APP_VERSION and TEST_PKG when APKs are present, install both APKs, clear & seed prefs.
        app_version = "0.0.0-test"
        test_pkg = ctx.pkg + ".test"
        if app_apk is not None and test_apk is not None:
            aapt_p = self._call(["aapt2", "dump", "badging", str(app_apk)], env=env, timeout=20)
            m_ver = re.search(r"versionName='([A-Za-z0-9._+-]+)'", aapt_p.stdout or "") if aapt_p.returncode == 0 else None
            t_p = self._call(["aapt2", "dump", "badging", str(test_apk)], env=env, timeout=20)
            m_tpkg = re.search(r"package: name='([^']+)'", t_p.stdout or "") if t_p.returncode == 0 else None
            if not m_ver or not m_tpkg:
                return self._fail_pre_install(execution, attempt_dir, guest, boot_id, ctx, "install", "aapt2-badging-failed", 2)
            app_version = m_ver.group(1)
            test_pkg = m_tpkg.group(1)
            for apk in (app_apk, test_apk):
                inst = self._call(["adb", "-s", self.serial, "install", "-r", "-t", str(apk)], env=env, timeout=120)
                if inst.returncode != 0:
                    return self._fail_pre_install(execution, attempt_dir, guest, boot_id, ctx, "install", "apk-install-failed", inst.returncode)

        # Strict post-install setup (every step must exit 0!).
        prefs_xml = (
            "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n"
            '    <boolean name="hiwear_announcement_auto_check" value="false" />\n'
            '    <boolean name="setup" value="true" />\n'
            '    <boolean name="disclaimer_shown" value="true" />\n'
            '    <boolean name="night_reminder_enable" value="false" />\n'
            '    <boolean name="qookie_menu_enable" value="false" />\n'
            '    <boolean name="crash_report_enabled_v2" value="false" />\n'
            '    <boolean name="crash_report_notice_v2" value="true" />\n'
            '    <boolean name="crash_report_notice_121" value="true" />\n'
            '    <boolean name="usage_stats_enabled_v2" value="false" />\n'
            f'    <boolean name="player_ui_round" value="{"true" if lane_plan["round"] == "1" else "false"}" />\n'
            '    <float name="dpi" value="1.0" />\n'
            f'    <string name="last_version">{app_version}</string>\n'
            '    <int name="tutorial_ver_recommend" value="999" />\n'
            '    <int name="tutorial_ver_video" value="999" />\n'
            '    <int name="tutorial_ver_space" value="999" />\n'
            '    <int name="tutorial_ver_update_install" value="999" />\n'
            '    <int name="tutorial_ver_search" value="999" />\n'
            '    <int name="tutorial_ver_message" value="999" />\n'
            '    <int name="tutorial_ver_dynamic" value="999" />\n'
            '    <int name="tutorial_ver_dynamic_info" value="999" />\n'
            '    <int name="tutorial_ver_article" value="999" />\n'
            "</map>\n"
        )
        prefs_path = attempt_dir / "prefs.xml"
        prefs_path.write_text(prefs_xml, encoding="utf-8")

        strict_setup_steps = [
            ("pm-clear", ["adb", "-s", self.serial, "shell", "pm", "clear", ctx.pkg]),
            ("push-prefs", ["adb", "-s", self.serial, "push", str(prefs_path), "/data/local/tmp/rebili-ui-prefs.xml"]),
            ("install-prefs", ["adb", "-s", self.serial, "shell",
             f"run-as {ctx.pkg} sh -c 'mkdir -p shared_prefs && cp /data/local/tmp/rebili-ui-prefs.xml shared_prefs/default.xml && chmod 600 shared_prefs/default.xml'"]),
        ]
        for step_name, step_cmd in strict_setup_steps:
            p = self._call(step_cmd, env=env, timeout=30)
            if p.returncode != 0:
                return AttemptOutcome(
                    execution=execution, attempt_dir=attempt_dir, serial=self.serial, guest=guest,
                    conclusion="failure", phase="install", apk_installed=True, instrumentation_started=False,
                    instrumentation_exit=p.returncode, hiwear_ime_host_exit=0, cold_start_ok=False,
                    pair=copy.deepcopy(ctx.pair), failure_hint=f"setup-failed:{step_name}",
                    guest_boot_id=boot_id, host_process_id=self.host_process_id,
                )

        # 4. Cold start check + strict radio/watch setup.
        cs = self._call(
            [
                "adb", "-s", self.serial, "shell", "am", "start", "-W",
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                "-n", f"{ctx.pkg}/com.RobinNotBad.BiliClient.LauncherDefault",
            ],
            env=env,
            timeout=60,
        )
        (attempt_dir / "cold-start.txt").write_text((cs.stdout or "") + (cs.stderr or ""), encoding="utf-8")
        cold_start_ok = cs.returncode == 0 and any(
            line.strip().startswith("Status: ok") for line in (cs.stdout or "").splitlines()
        )
        for step_name, step_cmd in (
            ("force-stop", ["adb", "-s", self.serial, "shell", "am", "force-stop", ctx.pkg]),
            ("wifi-disable", ["adb", "-s", self.serial, "shell", "svc", "wifi", "disable"]),
            ("data-disable", ["adb", "-s", self.serial, "shell", "svc", "data", "disable"]),
            ("battery-unplug", ["adb", "-s", self.serial, "shell", "dumpsys", "battery", "unplug"]),
            ("animator-scale", ["adb", "-s", self.serial, "shell", "settings", "put", "global", "animator_duration_scale", "1"]),
        ):
            p = self._call(step_cmd, env=env, timeout=20)
            if p.returncode != 0:
                return AttemptOutcome(
                    execution=execution, attempt_dir=attempt_dir, serial=self.serial, guest=guest,
                    conclusion="failure", phase="cold-start", apk_installed=True, instrumentation_started=False,
                    instrumentation_exit=p.returncode, hiwear_ime_host_exit=0, cold_start_ok=cold_start_ok,
                    pair=copy.deepcopy(ctx.pair), gate_exits={"cold-start": 0 if cold_start_ok else 1},
                    failure_hint=f"prep-failed:{step_name}", guest_boot_id=boot_id, host_process_id=self.host_process_id,
                )

        # 5. Prepare shard-scoped pre-instrumentation fixtures.
        hiwear_ime_used = "hiwear-ime-host" in lane_plan["gates"]
        if hiwear_ime_used:
            ime_env = dict(env, HIWEAR_IME_PIN=self.serial)
            prep = self._call(
                [sys.executable, "-B", str(ctx.repo_root / "scripts/ui/hiwear_fixture_ime_host.py"),
                 "prepare", str(attempt_dir / "hiwear-ime-host.json")],
                env=ime_env,
                timeout=30,
            )
            if prep.returncode != 0:
                return AttemptOutcome(
                    execution=execution, attempt_dir=attempt_dir, serial=self.serial, guest=guest,
                    conclusion="failure", phase="post-gate", apk_installed=True, instrumentation_started=False,
                    instrumentation_exit=0, hiwear_ime_host_exit=prep.returncode, cold_start_ok=cold_start_ok,
                    pair=copy.deepcopy(ctx.pair), gate_exits={"hiwear-ime-host": prep.returncode},
                    failure_hint="hiwear-ime-prepare-failed", guest_boot_id=boot_id, host_process_id=self.host_process_id,
                )

        if "clannad-recordings" in lane_plan["gates"]:
            for theme in ("day", "night"):
                clip = f"/data/local/tmp/rebili-clannad-{theme}-180.mp4"
                fresh = self._call(
                    ["adb", "-s", self.serial, "shell", f"test ! -e '{clip}' && printf '%s\\n' CLANNAD_FRESH"],
                    env=env,
                    timeout=10,
                )
                if fresh.returncode != 0 or (fresh.stdout or "").strip() != "CLANNAD_FRESH":
                    return AttemptOutcome(
                        execution=execution, attempt_dir=attempt_dir, serial=self.serial, guest=guest,
                        conclusion="failure", phase="post-gate", apk_installed=True, instrumentation_started=False,
                        instrumentation_exit=0, hiwear_ime_host_exit=0, cold_start_ok=cold_start_ok,
                        pair=copy.deepcopy(ctx.pair), gate_exits={"clannad-recordings": 2},
                        failure_hint="clannad-freshness-failed", guest_boot_id=boot_id, host_process_id=self.host_process_id,
                    )

        offline_feed_used = "offline-feed-path-audit" in lane_plan["gates"]
        if offline_feed_used:
            ok_fix, fix_err = self._run_offline_media_fixtures(attempt_dir, ctx, env)
            if not ok_fix:
                return AttemptOutcome(
                    execution=execution, attempt_dir=attempt_dir, serial=self.serial, guest=guest,
                    conclusion="failure", phase="post-gate", apk_installed=True, instrumentation_started=False,
                    instrumentation_exit=0, hiwear_ime_host_exit=0, cold_start_ok=cold_start_ok,
                    pair=copy.deepcopy(ctx.pair), gate_exits={"offline-feed-path-audit": 2},
                    failure_hint=fix_err, guest_boot_id=boot_id, host_process_id=self.host_process_id,
                )

        # 6. Run shard-scoped AndroidJUnitRunner instrumentation (wrapping offline-feed-log-capture when needed).
        if offline_feed_used:
            # Execute instrumentation inside a bash subshell sourcing scripts/ui/offline-feed-log-capture.sh
            # so the exact single live log window & drain receipt are produced identically to run-on-device.sh.
            quoted_args = " ".join(subprocess.list2cmdline([a]) for a in lane_plan["test_args"])
            bash_body = (
                "set -uo pipefail\n"
                f"source {subprocess.list2cmdline([str(ctx.repo_root / 'scripts/ui/offline-feed-log-capture.sh')])}\n"
                "trap offline_log_cleanup EXIT\n"
                "offline_log_start\n"
                "INST_RC=0\n"
                f"adb -s {self.serial} shell am instrument -w -r -e class {lane_plan['test_csv']} {quoted_args} "
                f"-e listener com.RobinNotBad.BiliClient.ui.UiReportListener "
                f"{test_pkg}/androidx.test.runner.AndroidJUnitRunner "
                f"> {subprocess.list2cmdline([str(attempt_dir / 'instrumentation.txt')])} 2>&1 || INST_RC=$?\n"
                "AUDIT_RC=0\n"
                f"offline_log_finish {subprocess.list2cmdline([str(attempt_dir / 'offline-feed-path-audit.json')])} || AUDIT_RC=$?\n"
                f"printf '%s\\n' \"$AUDIT_RC\" > {subprocess.list2cmdline([str(attempt_dir / '.offline-audit-rc')])}\n"
                "exit \"$INST_RC\"\n"
            )
            try:
                inst_proc = self._call(["bash", "-c", bash_body], env=env, timeout=lane_plan["timeout_seconds"])
                inst_exit = inst_proc.returncode
            except subprocess.TimeoutExpired:
                inst_exit = 124
            rc_file = attempt_dir / ".offline-audit-rc"
            offline_audit_exit = int(rc_file.read_text().strip()) if rc_file.is_file() and rc_file.read_text().strip().isdigit() else 1
            rc_file.unlink(missing_ok=True)
        else:
            cmd = [
                "adb", "-s", self.serial, "shell", "am", "instrument", "-w", "-r",
                "-e", "class", lane_plan["test_csv"],
                *lane_plan["test_args"],
                "-e", "listener", "com.RobinNotBad.BiliClient.ui.UiReportListener",
                f"{test_pkg}/androidx.test.runner.AndroidJUnitRunner",
            ]
            try:
                inst_proc = self._call(cmd, env=env, timeout=lane_plan["timeout_seconds"])
                inst_exit = inst_proc.returncode
                inst_text = (inst_proc.stdout or "") + (inst_proc.stderr or "")
            except subprocess.TimeoutExpired as exc:
                inst_exit = 124
                inst_text = (exc.stdout or "") if isinstance(exc.stdout, str) else ""
            (attempt_dir / "instrumentation.txt").write_text(inst_text, encoding="utf-8")
            offline_audit_exit = 0

        hiwear_ime_exit = 0
        if hiwear_ime_used:
            ime_env = dict(env, HIWEAR_IME_PIN=self.serial)
            fin = self._call(
                [sys.executable, "-B", str(ctx.repo_root / "scripts/ui/hiwear_fixture_ime_host.py"),
                 "finish", str(attempt_dir / "hiwear-ime-host.json"), str(inst_exit)],
                env=ime_env,
                timeout=30,
            )
            hiwear_ime_exit = fin.returncode

        # Pull JUnit XML & screenshots read-only (never replay).
        xml_proc = self._call(
            ["adb", "-s", self.serial, "exec-out", "run-as", ctx.pkg, "cat", "files/ui-report/TEST-ui-smoke.xml"],
            env=env,
            timeout=20,
        )
        if xml_proc.returncode == 0 and xml_proc.stdout:
            (attempt_dir / "TEST-ui-smoke.xml").write_text(xml_proc.stdout, encoding="utf-8")
        self._call(["adb", "-s", self.serial, "pull", f"/sdcard/Android/data/{ctx.pkg}/files/ui-shots", str(attempt_dir / ".shots-tmp")], env=env, timeout=30)

        # 7. Build shard report via scripts/ui/make-report.py (reusing existing reporter).
        report_cmd = [
            sys.executable, "-B", str(ctx.repo_root / "scripts/ui/make-report.py"),
            "--report-dir", str(attempt_dir),
            "--device-id", lane_plan["device_id"],
            "--label", f"{lane_plan['device_id']}:{lane_plan['shard'] or 'monolithic'}",
            "--api", str(lane_plan["api"]),
            "--commit", ctx.candidate["merge"],
            "--instrumentation-exit", str(inst_exit),
            "--hiwear-ime-host-exit", str(hiwear_ime_exit),
            "--required",
            "--contract", str(contract_path),
        ]
        for cls in lane_plan["classes"]:
            report_cmd.extend(["--expect-class", cls])
        if not cold_start_ok:
            report_cmd.append("--cold-start-failed")
        rep_proc = self._call(report_cmd, env=env, timeout=60)

        gate_exits = {
            "cold-start": 0 if cold_start_ok else 1,
            "junit-contract": rep_proc.returncode,
        }
        if hiwear_ime_used:
            gate_exits["hiwear-ime-host"] = hiwear_ime_exit
        if offline_feed_used:
            gate_exits["offline-feed-path-audit"] = offline_audit_exit

        # Checkpoint 2 (post_instrument): verify exact same live AVD guest survived instrumentation!
        post_inst_cp, _ = self._capture_avd_checkpoint(lane_plan, env)
        if post_inst_cp is not None:
            checkpoints["post_instrument"] = post_inst_cp
        write_guest_identity_evidence(
            attempt_dir,
            serial=self.serial,
            boot_id=boot_id,
            boot_id_witness=boot_witness,
            host_process_id=self.host_process_id,
            source="adb-kernel-boot-id",
            evidence_origin=ORIGIN_REAL_AVD,
            checkpoints=checkpoints,
        )
        avd_identity_ok = post_inst_cp is not None and checkpoints_agree(pre_cp, post_inst_cp)

        if not avd_identity_ok:
            return AttemptOutcome(
                execution=execution, attempt_dir=attempt_dir, serial=self.serial, guest=guest,
                conclusion="failure", phase="instrument", apk_installed=True, instrumentation_started=True,
                instrumentation_exit=inst_exit if inst_exit != 0 else 2, hiwear_ime_host_exit=hiwear_ime_exit,
                cold_start_ok=cold_start_ok, pair=copy.deepcopy(ctx.pair), gate_exits=gate_exits,
                failure_hint="avd-identity-drift:post-instrument", guest_boot_id=boot_id,
                host_process_id=self.host_process_id, evidence_origin=ORIGIN_REAL_AVD,
                duration_seconds=max(0.001, round(time.monotonic() - started_mono, 3)),
                started_at=started_utc, finished_at=utc_now_str(),
            )

        if inst_exit == 124:
            return AttemptOutcome(
                execution=execution, attempt_dir=attempt_dir, serial=self.serial, guest=guest,
                conclusion="timed_out", phase="instrument", apk_installed=True, instrumentation_started=True,
                instrumentation_exit=124, hiwear_ime_host_exit=hiwear_ime_exit, cold_start_ok=cold_start_ok,
                pair=copy.deepcopy(ctx.pair), gate_exits=gate_exits, failure_hint="instrumentation-timeout",
                guest_boot_id=boot_id, host_process_id=self.host_process_id, evidence_origin=ORIGIN_REAL_AVD,
                duration_seconds=max(0.001, round(time.monotonic() - started_mono, 3)),
                started_at=started_utc, finished_at=utc_now_str(),
            )

        # 8. Run shard-scoped post-gates only if instrumentation & IME exited 0.
        if inst_exit == 0 and hiwear_ime_exit == 0:
            if "clannad-recordings" in lane_plan["gates"]:
                rec_dir = attempt_dir / "clannad-recordings"
                rec_dir.mkdir(exist_ok=True)
                clannad_rc = 0
                status_lines = []
                for theme in ("day", "night"):
                    name = f"rebili-clannad-{theme}-180.mp4"
                    out_mp4 = rec_dir / name
                    pull_p = self._call(["adb", "-s", self.serial, "pull", f"/data/local/tmp/{name}", str(out_mp4)], env=env, timeout=30)
                    probe_p = self._call(
                        ["ffprobe", "-v", "error", "-select_streams", "v:0",
                         "-show_entries", "stream=width,height:format=duration", "-of", "json", str(out_mp4)],
                        env=env,
                        timeout=20,
                    ) if pull_p.returncode == 0 else None
                    probe_ok = False
                    if pull_p.returncode == 0 and probe_p is not None and probe_p.returncode == 0 and (probe_p.stdout or "").strip():
                        (rec_dir / f"{name}.json").write_text(probe_p.stdout, encoding="utf-8")
                        try:
                            d = json.loads(probe_p.stdout)
                            st = d["streams"]
                            probe_ok = len(st) == 1 and min(st[0]["width"], st[0]["height"]) > 0 and 1 <= float(d["format"]["duration"]) <= 15
                        except (KeyError, TypeError, ValueError):
                            probe_ok = False
                    if probe_ok:
                        status_lines.append(f"{name} verified original video container")
                    else:
                        status_lines.append(f"{name} unavailable or invalid; native recording NOT VERIFIED")
                        clannad_rc = 2
                (rec_dir / "status.txt").write_text("\n".join(status_lines) + "\n", encoding="utf-8")
                gate_exits["clannad-recordings"] = clannad_rc

            if "hiwear-manual-frames" in lane_plan["gates"] or "hiwear-account-frames" in lane_plan["gates"]:
                hm_dir = attempt_dir / "hiwear-manual"
                hm_dir.mkdir(exist_ok=True)
                manual_rc = 0
                account_rc = 0
                for shape_scale in ("square-100", "round-180"):
                    shape, _, scale = shape_scale.partition("-")
                    if "hiwear-manual-frames" in lane_plan["gates"]:
                        rec_p = self._call(["adb", "-s", self.serial, "exec-out", "run-as", ctx.pkg, "cat", f"files/hiwear-manual/hiwear-{shape_scale}.txt"], env=env, timeout=20)
                        rec_file = hm_dir / f"hiwear-{shape_scale}.txt"
                        if rec_p.returncode == 0 and rec_p.stdout:
                            rec_file.write_text(rec_p.stdout, encoding="utf-8")
                        for stage in ("entry", "before", "loaded", "bottom"):
                            for suffix in ("-first", ""):
                                pname = f"hiwear-{shape_scale}-{stage}{suffix}.png"
                                b64_p = self._call(["adb", "-s", self.serial, "exec-out", "run-as", ctx.pkg, "cat", f"files/hiwear-manual/{pname}.b64"], env=env, timeout=20)
                                dec_p = self._call(
                                    [sys.executable, "-B", str(ctx.repo_root / "scripts/legacy-resources/evidence.py"),
                                     "screenshot", str(attempt_dir / "screenshots" / pname)],
                                    env=env,
                                    timeout=20,
                                ) if b64_p.returncode == 0 else None
                                if b64_p.returncode != 0 or dec_p is None or dec_p.returncode != 0:
                                    manual_rc = 2
                        ev_p = self._call(
                            [sys.executable, "-B", str(ctx.repo_root / "scripts/legacy-resources/evidence.py"),
                             "hiwear-frames", str(attempt_dir / "screenshots"), str(rec_file), shape, scale],
                            env=env,
                            timeout=30,
                        )
                        if rec_p.returncode != 0 or ev_p.returncode != 0:
                            manual_rc = 2
                    if "hiwear-account-frames" in lane_plan["gates"]:
                        acc_p = self._call(["adb", "-s", self.serial, "exec-out", "run-as", ctx.pkg, "cat", f"files/hiwear-account/hiwear-account-{shape_scale}.txt"], env=env, timeout=20)
                        acc_file = hm_dir / f"hiwear-account-{shape_scale}.txt"
                        if acc_p.returncode == 0 and acc_p.stdout:
                            acc_file.write_text(acc_p.stdout, encoding="utf-8")
                        for stage in ("remember", "trust", "remember-on", "provider", "challenge", "trust-on", "history-file", "history"):
                            for suffix in ("-first", ""):
                                pname = f"hiwear-account-{shape_scale}-{stage}{suffix}.png"
                                b64_p = self._call(["adb", "-s", self.serial, "exec-out", "run-as", ctx.pkg, "cat", f"files/hiwear-account/{pname}.b64"], env=env, timeout=20)
                                dec_p = self._call(
                                    [sys.executable, "-B", str(ctx.repo_root / "scripts/legacy-resources/evidence.py"),
                                     "screenshot", str(attempt_dir / "screenshots" / pname)],
                                    env=env,
                                    timeout=20,
                                ) if b64_p.returncode == 0 else None
                                if b64_p.returncode != 0 or dec_p is None or dec_p.returncode != 0:
                                    account_rc = 2
                        ev_a = self._call(
                            [sys.executable, "-B", str(ctx.repo_root / "scripts/legacy-resources/evidence.py"),
                             "hiwear-account-frames", str(attempt_dir / "screenshots"), str(acc_file),
                             str(attempt_dir / "instrumentation.txt"), shape, scale, "standard", lane_plan["round"], "hosted-wear-30"],
                            env=env,
                            timeout=30,
                        )
                        if acc_p.returncode != 0 or ev_a.returncode != 0:
                            account_rc = 2
                if "hiwear-manual-frames" in lane_plan["gates"]:
                    gate_exits["hiwear-manual-frames"] = manual_rc
                if "hiwear-account-frames" in lane_plan["gates"]:
                    gate_exits["hiwear-account-frames"] = account_rc

            if "watch-later-evidence" in lane_plan["gates"]:
                wl = self._call(
                    [sys.executable, "-B", str(ctx.repo_root / "scripts/ui/verify-watch-later-standard.py"),
                     str(attempt_dir), ctx.pkg],
                    env=env,
                    timeout=90,
                )
                gate_exits["watch-later-evidence"] = wl.returncode
            if "external-mp4" in lane_plan["gates"] and rep_proc.returncode == 0:
                ext_dir = attempt_dir / "external-mp4"
                ext_dir.mkdir(exist_ok=True)
                ext_env = dict(env, APP_ID=ctx.pkg, EXPECTED_API=str(lane_plan["api"]), OUT_DIR=str(ext_dir))
                ext = self._call(
                    ["bash", str(ctx.repo_root / "scripts/ui/external-mp4-fixture/run.sh")],
                    env=ext_env,
                    timeout=180,
                )
                (ext_dir / "run.txt").write_text((ext.stdout or "") + (ext.stderr or ""), encoding="utf-8")
                gate_exits["external-mp4"] = ext.returncode
            if "menu-glyphs" in lane_plan["gates"]:
                mg = self._call(
                    ["bash", str(ctx.repo_root / "scripts/ui/run-menu-glyph-fixture.sh"),
                     ctx.pkg, test_pkg, str(attempt_dir), lane_plan["round"]],
                    env=env,
                    timeout=180,
                )
                gate_exits["menu-glyphs"] = mg.returncode

        # Checkpoint 3 (post_gates): re-verify exact same live AVD guest after all post-gates complete!
        post_gates_cp, _ = self._capture_avd_checkpoint(lane_plan, env)
        if post_gates_cp is not None:
            checkpoints["post_gates"] = post_gates_cp
        write_guest_identity_evidence(
            attempt_dir,
            serial=self.serial,
            boot_id=boot_id,
            boot_id_witness=boot_witness,
            host_process_id=self.host_process_id,
            source="adb-kernel-boot-id",
            evidence_origin=ORIGIN_REAL_AVD,
            checkpoints=checkpoints,
        )
        post_gates_identity_ok = post_gates_cp is not None and checkpoints_agree(pre_cp, post_gates_cp)

        all_ok = (
            post_gates_identity_ok
            and inst_exit == 0
            and hiwear_ime_exit == 0
            and all(rc == 0 for rc in gate_exits.values())
        )
        return AttemptOutcome(
            execution=execution, attempt_dir=attempt_dir, serial=self.serial, guest=guest,
            conclusion="success" if all_ok else "failure", phase="complete" if all_ok else "post-gate",
            apk_installed=True, instrumentation_started=True, instrumentation_exit=inst_exit,
            hiwear_ime_host_exit=hiwear_ime_exit, cold_start_ok=cold_start_ok,
            pair=copy.deepcopy(ctx.pair), gate_exits=gate_exits,
            failure_hint="" if post_gates_identity_ok else "avd-identity-drift:post-gates",
            guest_boot_id=boot_id, host_process_id=self.host_process_id,
            evidence_origin=ORIGIN_REAL_AVD,
            duration_seconds=max(0.001, round(time.monotonic() - started_mono, 3)),
            started_at=started_utc, finished_at=utc_now_str(),
        )


@dataclass
class FaultSpec:
    """Declarative fault injection specification for SimulatedShardBackend."""
    kind: str = "pass"
    target_method: str = None
    target_gate: str = None
    override_boot_id: str = None
    override_host_process_id: str = None
    override_guest: str = None
    override_pair: dict = None
    override_serial: str = None
    override_expires_at: str = None
    expired_flag: bool = False
    force_retry_on_same_guest: bool = False
    omit_evidence_file: str = None
    omit_guest_identity_file: bool = False
    omit_host_process_id: bool = False
    preboot_offline_host_process_only: bool = False
    override_evidence_origin: str = None
    override_duration_seconds: float = None
    override_started_at: str = None
    override_finished_at: str = None
    drift_checkpoint: str = None  # "post_instrument" or "post_gates" -> injects mid-run boot_id drift!


class SimulatedShardBackend:
    """Local deterministic & fault-injection backend emitting 100% authoritative raw artifacts."""

    def __init__(self, faults=None, *, boot_seq_offset: int = 0):
        self.faults = dict(faults or {})
        self._boot_seq = int(boot_seq_offset)

    def _fault_for(self, lane_id: str, execution: int) -> FaultSpec:
        if (lane_id, execution) in self.faults:
            return self.faults[(lane_id, execution)]
        if execution == 1 and lane_id in self.faults:
            return self.faults[lane_id]
        return FaultSpec(kind="pass")

    def _next_boot_id(self) -> str:
        self._boot_seq += 1
        return f"11111111-2222-4333-8444-{self._boot_seq:012x}"

    def _next_sim_host_proc(self) -> str:
        return f"sim-qemu-pid:{90000 + self._boot_seq}:start:1700000000"

    def _resolve_guest(self, fault: FaultSpec, forced_guest_info=None):
        """Return (guest_sha, boot_id, boot_witness, host_process_id)."""
        host_proc = None if fault.omit_host_process_id else fault.override_host_process_id
        if forced_guest_info is not None:
            boot_id, forced_proc = forced_guest_info
            if host_proc is None and not fault.omit_host_process_id:
                host_proc = forced_proc
            if boot_id is not None:
                g = fault.override_guest if fault.override_guest is not None else derive_guest_identity(boot_id)
                return g, boot_id, f"{boot_id}\n{GUEST_EXIT_MARK}0\n", host_proc
            return derive_preboot_guest_identity(host_proc), None, None, host_proc

        if fault.preboot_offline_host_process_only and fault.kind == "pre-apk-infra":
            self._boot_seq += 1
            proc_id = host_proc or self._next_sim_host_proc()
            g = fault.override_guest if fault.override_guest is not None else derive_preboot_guest_identity(proc_id)
            return g, None, None, proc_id

        boot_id = fault.override_boot_id if fault.override_boot_id is not None else self._next_boot_id()
        if host_proc is None and not fault.omit_host_process_id:
            if fault.override_boot_id is not None:
                self._boot_seq += 1
            host_proc = self._next_sim_host_proc()
        g = fault.override_guest if fault.override_guest is not None else derive_guest_identity(boot_id)
        witness = f"{boot_id}\n{GUEST_EXIT_MARK}0\n" if isinstance(boot_id, str) else None
        return g, boot_id, witness, host_proc

    def provision_fresh_guest(self, lane_plan, ctx: RunContext, previous_outcome: AttemptOutcome):
        lane_id = lane_plan["lane_id"]
        fault2 = self._fault_for(lane_id, 2)
        if fault2.force_retry_on_same_guest:
            return (previous_outcome.guest_boot_id, previous_outcome.host_process_id)
        boot_id = fault2.override_boot_id if fault2.override_boot_id is not None else self._next_boot_id()
        proc_id = None if fault2.omit_host_process_id else (fault2.override_host_process_id or self._next_sim_host_proc())
        return (boot_id, proc_id)

    def _write_preflight_ready(self, attempt_dir: Path, serial: str, lane_plan, ctx: RunContext, execution: int, abi_override=None):
        receipt = {
            "schema": 1,
            "preflight_only": True,
            "device_checks": "NOT_RUN",
            "merge_authorized": False,
            "retries": [],
            "serial": serial,
            "expected_api": str(lane_plan["api"]),
            "observed_api": str(lane_plan["api"]),
            "expected_abi": str(lane_plan["abi"]),
            "observed_abi": abi_override or str(lane_plan["abi"]),
            "preflight_attempt": str(execution),
            "sha": ctx.candidate["merge"],
            "run": str(ctx.run),
            "run_attempt": str(ctx.run_attempt),
            "preflight": "READY_FOR_FENCE",
            "category": "NONE",
            "phase": "complete",
            "rc": 0,
        }
        dest = attempt_dir / f"emulator-preflight-{serial}-attempt{execution}.json"
        dest.write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
        return dest

    def _write_preflight_failure(self, attempt_dir: Path, serial: str, lane_plan, ctx: RunContext, execution: int):
        receipt = {
            "schema": 1,
            "preflight_only": True,
            "device_checks": "NOT_RUN",
            "merge_authorized": False,
            "retries": [{
                "attempt": 1,
                "phase": "get-state",
                "first_rc": 1,
                "first_signal": "error: device offline",
                "reason": "ADB_OFFLINE",
                "second_rc": 1,
            }],
            "serial": serial,
            "expected_api": str(lane_plan["api"]),
            "observed_api": None,
            "expected_abi": str(lane_plan["abi"]),
            "observed_abi": None,
            "preflight_attempt": str(execution),
            "sha": ctx.candidate["merge"],
            "run": str(ctx.run),
            "run_attempt": str(ctx.run_attempt),
            "preflight": "FAILURE",
            "category": "INFRASTRUCTURE_TRANSPORT_CONFIRMED",
            "phase": "get-state",
            "rc": 1,
        }
        dest = attempt_dir / f"emulator-preflight-{serial}-attempt{execution}.json"
        dest.write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
        return dest

    def run_attempt(self, lane_plan, ctx: RunContext, attempt_dir: Path, execution: int, forced_guest_info=None) -> AttemptOutcome:
        attempt_dir.mkdir(parents=True, exist_ok=True)
        lane_id = lane_plan["lane_id"]
        fault = self._fault_for(lane_id, execution)
        serial = fault.override_serial or "emulator-5554"
        guest, boot_id, boot_witness, host_proc = self._resolve_guest(fault, forced_guest_info=forced_guest_info)
        pair = copy.deepcopy(fault.override_pair if fault.override_pair is not None else ctx.pair)

        origin = fault.override_evidence_origin or ORIGIN_SIMULATED

        def _sim_checkpoint(b_id, b_wit):
            return {
                "serial": serial,
                "avd_name": lane_plan["profile"],
                "sdk": str(lane_plan["api"]),
                "abi": str(lane_plan["abi"]),
                "qemu": True,
                "boot_id": b_id.strip().lower(),
                "boot_id_witness": b_wit,
                "host_process_id": host_proc,
            }

        if fault.kind == "not-run":
            (attempt_dir / "platform-not-started.json").write_text(
                json.dumps({"platform_not_started": True, "lane": lane_id}, indent=2) + "\n",
                encoding="utf-8",
            )
            return AttemptOutcome(
                execution=execution, attempt_dir=attempt_dir, serial=serial, guest=None,
                conclusion="skipped", phase="not-started", apk_installed=False, instrumentation_started=False,
                instrumentation_exit=0, hiwear_ime_host_exit=0, cold_start_ok=False, pair=None,
                platform_not_started=True, evidence_origin=origin, duration_seconds=0.0,
            )

        sim_checkpoints = {}
        if boot_id is not None:
            pre_cp = _sim_checkpoint(boot_id, boot_witness)
            sim_checkpoints["pre_install"] = pre_cp
            if fault.kind != "pre-apk-infra":
                post_inst_id = self._next_boot_id() if fault.drift_checkpoint == "post_instrument" else boot_id
                sim_checkpoints["post_instrument"] = _sim_checkpoint(post_inst_id, f"{post_inst_id}\n{GUEST_EXIT_MARK}0\n")
                if fault.kind not in ("timeout", "cancelled"):
                    post_gates_id = self._next_boot_id() if fault.drift_checkpoint == "post_gates" else post_inst_id
                    sim_checkpoints["post_gates"] = _sim_checkpoint(post_gates_id, f"{post_gates_id}\n{GUEST_EXIT_MARK}0\n")

        if not fault.omit_guest_identity_file:
            sim_source = (
                "simulated-host-provisioner-process"
                if (boot_id is None and host_proc is not None)
                else "simulated-kernel-boot-id"
            )
            write_guest_identity_evidence(
                attempt_dir,
                serial=serial,
                boot_id=boot_id,
                boot_id_witness=boot_witness,
                host_process_id=host_proc,
                source=sim_source,
                evidence_origin=origin,
                checkpoints=sim_checkpoints,
            )

        obs_dt = parse_utc_timestamp(ctx.observed_at) or datetime(2027, 1, 1, 11, 30, 0, tzinfo=timezone.utc)

        if fault.kind == "pre-apk-infra":
            self._write_preflight_failure(attempt_dir, serial, lane_plan, ctx, execution)
            return AttemptOutcome(
                execution=execution, attempt_dir=attempt_dir, serial=serial, guest=guest,
                conclusion="failure", phase="preflight", apk_installed=False, instrumentation_started=False,
                instrumentation_exit=0, hiwear_ime_host_exit=0, cold_start_ok=False, pair=pair,
                failure_hint="pre-apk-adb-offline", guest_boot_id=boot_id, host_process_id=host_proc,
                evidence_origin=origin, duration_seconds=12.0,
                started_at=utc_now_str(obs_dt - timedelta(seconds=12)), finished_at=utc_now_str(obs_dt),
            )

        bad_abi = "armeabi-v7a" if fault.kind == "wrong-device-abi" else None
        self._write_preflight_ready(attempt_dir, serial, lane_plan, ctx, execution, abi_override=bad_abi)

        dev_info = {
            "device_id": lane_plan["device_id"],
            "api": str(lane_plan["api"]),
            "sdk": str(lane_plan["api"]),
            "target": lane_plan["target"],
            "arch": bad_abi or lane_plan["abi"],
            "profile": lane_plan["profile"],
            "round": lane_plan["round"],
            "characteristics": "emulator,nosdcard,watch",
            "wm_size": "Physical size: 384x384",
            "wm_density": "Physical density: 320",
        }
        (attempt_dir / "device-info.json").write_text(
            json.dumps(dev_info, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
        )
        materialize_method_contract(lane_plan, attempt_dir / "method-contract.json")

        cold_ok = fault.kind != "cold-start-fail"
        (attempt_dir / "cold-start.txt").write_text(
            "Starting: Intent { act=android.intent.action.MAIN }\nStatus: ok\nLaunchState: COLD\n"
            if cold_ok
            else "Starting: Intent { act=android.intent.action.MAIN }\nError: Activity not started\n",
            encoding="utf-8",
        )

        if fault.kind in ("timeout", "cancelled"):
            partial_methods = {m: "PASS" for m in lane_plan["expected_methods"][:2]}
            write_junit_xml(attempt_dir / "TEST-ui-smoke.xml", partial_methods)
            (attempt_dir / "instrumentation.txt").write_text(
                f"INSTRUMENTATION_STATUS: interrupted={fault.kind} lane={lane_id}\n", encoding="utf-8"
            )
            (attempt_dir / "status.json").write_text(
                json.dumps({"result": "INFRA_FAILED", "counts_known": False, "evidence_valid": False, "commit": ctx.candidate["merge"]}, indent=2) + "\n",
                encoding="utf-8",
            )
            interrupted_dur = float(lane_plan["timeout_seconds"]) if fault.kind == "timeout" else 45.0
            return AttemptOutcome(
                execution=execution, attempt_dir=attempt_dir, serial=serial, guest=guest,
                conclusion="timed_out" if fault.kind == "timeout" else "cancelled",
                phase="instrument", apk_installed=True, instrumentation_started=True,
                instrumentation_exit=124 if fault.kind == "timeout" else 143,
                hiwear_ime_host_exit=0, cold_start_ok=cold_ok, pair=pair,
                gate_exits={"cold-start": 0 if cold_ok else 1}, failure_hint=fault.kind, guest_boot_id=boot_id,
                host_process_id=host_proc, evidence_origin=origin,
                duration_seconds=interrupted_dur,
                started_at=utc_now_str(obs_dt - timedelta(seconds=round(interrupted_dur))),
                finished_at=utc_now_str(obs_dt),
            )

        outcomes = {
            m: ("SKIP" if m in lane_plan["allowed_skips"] else "PASS")
            for m in lane_plan["expected_methods"]
        }
        skip_msgs = {}
        inst_exit = 0
        if fault.kind == "product-fail":
            victim = fault.target_method or lane_plan["required_methods"][0]
            outcomes[victim] = "FAIL"
        elif fault.kind == "missing-method":
            non_req = [m for m in lane_plan["expected_methods"] if m not in set(lane_plan["required_methods"]) and m not in lane_plan["allowed_skips"]]
            victim = fault.target_method or (non_req[-1] if non_req else lane_plan["expected_methods"][-1])
            outcomes.pop(victim, None)
        elif fault.kind == "unapproved-skip":
            victim = fault.target_method or lane_plan["required_methods"][0]
            outcomes[victim] = "SKIP"
            skip_msgs[victim] = "Injected unapproved skip"
        elif fault.kind == "tampered-skip-reason":
            if lane_plan["allowed_skips"]:
                skip_m = next(iter(lane_plan["allowed_skips"]))
                skip_msgs[skip_m] = "Tampered skip reason that disagrees with contract"
            else:
                victim = lane_plan["required_methods"][0]
                outcomes[victim] = "SKIP"
                skip_msgs[victim] = "Tampered skip on required method"
        elif fault.kind == "forged-status-pass":
            victim = fault.target_method or lane_plan["required_methods"][0]
            outcomes[victim] = "FAIL"

        if fault.kind == "corrupt-xml":
            (attempt_dir / "TEST-ui-smoke.xml").write_text("<testsuites><testsuite name='broken'", encoding="utf-8")
        else:
            write_junit_xml(attempt_dir / "TEST-ui-smoke.xml", outcomes, skipped_messages=skip_msgs)

        failed_gate = None
        if fault.kind == "fixture-fail":
            non_base = [g for g in lane_plan["gates"] if g not in ("cold-start", "junit-contract")]
            failed_gate = fault.target_gate or (non_base[0] if non_base else "junit-contract")

        gates = set(lane_plan["gates"])
        gate_exits = {}
        transcript_chunks = []

        if "watch-later-evidence" in gates:
            wl_stream, wl_rc = sim_evidence.emit_watch_later_artifacts(
                attempt_dir, dev_info, len(outcomes), fail_gate=(failed_gate == "watch-later-evidence")
            )
            transcript_chunks.append(wl_stream)
            gate_exits["watch-later-evidence"] = wl_rc

        if "hiwear-account-frames" in gates:
            ha_stream, ha_rc = sim_evidence.emit_hiwear_account_artifacts(
                attempt_dir, fail_gate=(failed_gate == "hiwear-account-frames")
            )
            transcript_chunks.append(ha_stream)
            gate_exits["hiwear-account-frames"] = ha_rc

        # Write full instrumentation.txt with real runner terminal BEFORE running verify_standard()!
        transcript_text = (
            "".join(transcript_chunks)
            + f"INSTRUMENTATION_RESULT: stream=\nOK ({len(outcomes)} tests)\nINSTRUMENTATION_CODE: -1\n"
        )
        (attempt_dir / "instrumentation.txt").write_text(transcript_text, encoding="utf-8")

        if "watch-later-evidence" in gates and failed_gate != "watch-later-evidence":
            if fault.omit_evidence_file != "watch_later_receipt":
                sim_evidence.finalize_watch_later_receipt(attempt_dir, dev_info)

        if "hiwear-manual-frames" in gates:
            gate_exits["hiwear-manual-frames"] = sim_evidence.emit_hiwear_manual_artifacts(
                attempt_dir, fail_gate=(failed_gate == "hiwear-manual-frames")
            )

        if "hiwear-ime-host" in gates:
            gate_exits["hiwear-ime-host"] = sim_evidence.emit_hiwear_ime_receipt(
                attempt_dir, lane_plan, ctx, serial, fail_gate=(failed_gate == "hiwear-ime-host")
            )

        if "clannad-recordings" in gates:
            gate_exits["clannad-recordings"] = sim_evidence.emit_clannad_artifacts(
                attempt_dir, fail_gate=(failed_gate == "clannad-recordings")
            )

        if "menu-glyphs" in gates:
            gate_exits["menu-glyphs"] = sim_evidence.emit_menu_glyphs_artifacts(
                attempt_dir, write_junit_xml, fail_gate=(failed_gate == "menu-glyphs")
            )

        if "offline-feed-path-audit" in gates:
            gate_exits["offline-feed-path-audit"] = sim_evidence.emit_offline_feed_artifacts(
                attempt_dir, fail_gate=(failed_gate == "offline-feed-path-audit")
            )

        if "external-mp4" in gates:
            gate_exits["external-mp4"] = sim_evidence.emit_external_mp4_artifacts(
                attempt_dir, lane_plan["api"], fail_gate=(failed_gate == "external-mp4")
            )

        if fault.omit_evidence_file == "external_mp4_receipt":
            (attempt_dir / "external-mp4" / "run.txt").unlink(missing_ok=True)
        elif fault.omit_evidence_file == "watch_later_receipt":
            (attempt_dir / "watch-later-evidence.json").unlink(missing_ok=True)

        gate_exits["cold-start"] = 0 if cold_ok else 1
        junit_ok = (
            fault.kind not in ("product-fail", "missing-method", "unapproved-skip", "tampered-skip-reason", "corrupt-xml", "forged-status-pass")
            and cold_ok
        )
        gate_exits["junit-contract"] = 0 if junit_ok else 1

        status_payload = {
            "counts_known": fault.kind != "corrupt-xml",
            "evidence_valid": True if fault.kind == "forged-status-pass" else (junit_ok and failed_gate is None),
            "device_id": lane_plan["device_id"],
            "api": str(lane_plan["api"]),
            "result": "PASS" if (fault.kind == "forged-status-pass" or (junit_ok and failed_gate is None)) else "FAIL",
            "tests": len(outcomes),
            "failures": sum(1 for st in outcomes.values() if st == "FAIL"),
            "errors": 0,
            "skipped": sum(1 for st in outcomes.values() if st == "SKIP"),
            "instrumentation_exit": inst_exit,
            "hiwear_ime_host_exit": gate_exits.get("hiwear-ime-host", 0),
            "commit": ctx.candidate["merge"],
        }
        (attempt_dir / "status.json").write_text(json.dumps(status_payload, indent=2) + "\n", encoding="utf-8")

        if fault.kind == "symlink-evidence":
            target = attempt_dir / "real-cold-start.txt"
            (attempt_dir / "cold-start.txt").rename(target)
            (attempt_dir / "cold-start.txt").symlink_to(target)

        clean_pass = (
            fault.kind == "pass"
            and cold_ok
            and failed_gate is None
            and fault.omit_evidence_file is None
        )
        compromised_success = fault.kind in (
            "forged-status-pass",
            "missing-method",
            "unapproved-skip",
            "tampered-skip-reason",
            "corrupt-xml",
            "symlink-evidence",
            "wrong-device-abi",
            "expired-evidence",
        ) or fault.omit_evidence_file is not None
        conclusion = "success" if (clean_pass or compromised_success) else "failure"

        sim_dur = (
            fault.override_duration_seconds
            if fault.override_duration_seconds is not None
            else round(120.0 + len(lane_plan["expected_methods"]) * 12.5, 1)
        )
        obs_dt = parse_utc_timestamp(ctx.observed_at) or datetime(2027, 1, 1, 11, 30, 0, tzinfo=timezone.utc)
        fin_str = fault.override_finished_at or utc_now_str(obs_dt)
        dur_delta = max(0.0, float(sim_dur)) if isinstance(sim_dur, (int, float)) else 0.0
        start_str = fault.override_started_at or utc_now_str(obs_dt - timedelta(seconds=round(dur_delta)))
        return AttemptOutcome(
            execution=execution, attempt_dir=attempt_dir, serial=serial, guest=guest,
            conclusion=conclusion, phase="complete" if conclusion == "success" else ("cold-start" if not cold_ok else "post-gate"),
            apk_installed=True, instrumentation_started=True, instrumentation_exit=inst_exit,
            hiwear_ime_host_exit=gate_exits.get("hiwear-ime-host", 0), cold_start_ok=cold_ok,
            pair=pair, gate_exits=gate_exits, expired_flag=fault.expired_flag,
            expires_at_override=fault.override_expires_at, guest_boot_id=boot_id, host_process_id=host_proc,
            evidence_origin=origin, duration_seconds=sim_dur, started_at=start_str, finished_at=fin_str,
        )


def _is_eligible_for_pre_apk_retry(lane_plan, ctx: RunContext, outcome: AttemptOutcome) -> bool:
    """Strict gate: ONLY allow 1 fresh-guest retry on verified pre-APK preflight failure."""
    if outcome.execution != 1:
        return False
    if lane_plan.get("retry") != "pre-apk-emulator-infra":
        return False
    if outcome.apk_installed or outcome.instrumentation_started or outcome.phase != "preflight":
        return False
    if outcome.conclusion != "failure":
        return False
    if outcome.guest is None:
        return False
    expected_pf = f"emulator-preflight-{outcome.serial}-attempt1.json"
    entries = {p.name for p in outcome.attempt_dir.iterdir()}
    if not entries <= {expected_pf, "guest-identity.json", "infra-failure.txt", "shard-execution-meta.json"}:
        return False
    if "guest-identity.json" not in entries:
        return False
    proof = emu_preflight.failure_receipt(
        outcome.attempt_dir,
        sha=ctx.candidate["merge"],
        run=str(ctx.run),
        run_attempt=str(ctx.run_attempt),
        serial=outcome.serial,
        api=str(lane_plan["api"]),
        expected_abi=str(lane_plan["abi"]),
    )
    return proof is not None and proof["device_checks"] == "NOT_RUN"


def _write_attempt_meta(lane_plan, ctx: RunContext, job_id: int, outcome: AttemptOutcome):
    meta = {
        "schema": 1,
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_gate": False,
        "evidence_origin": outcome.evidence_origin,
        "lane_id": lane_plan["lane_id"],
        "shard": lane_plan.get("shard"),
        "workflow": lane_plan["workflow"],
        "device_id": lane_plan["device_id"],
        "profile": lane_plan["profile"],
        "api": lane_plan["api"],
        "abi": lane_plan["abi"],
        "run": ctx.run,
        "run_attempt": ctx.run_attempt,
        "job": job_id,
        "runner": ctx.runner,
        "execution": outcome.execution,
        "serial": outcome.serial,
        "guest": outcome.guest,
        "conclusion": outcome.conclusion,
        "phase": outcome.phase,
        "apk_installed": outcome.apk_installed,
        "instrumentation_started": outcome.instrumentation_started,
        "instrumentation_exit": outcome.instrumentation_exit,
        "hiwear_ime_host_exit": outcome.hiwear_ime_host_exit,
        "cold_start_ok": outcome.cold_start_ok,
        "gate_exits": outcome.gate_exits,
        "platform_not_started": outcome.platform_not_started,
        "pair": copy.deepcopy(outcome.pair),
        "observed_at": outcome.observed_at_override or ctx.observed_at,
        "expires_at": outcome.expires_at_override or ctx.expires_at,
        "expired": outcome.expired_flag,
        "failure_hint": outcome.failure_hint,
        "duration_seconds": outcome.duration_seconds,
        "started_at": outcome.started_at,
        "finished_at": outcome.finished_at,
    }
    dest = outcome.attempt_dir / "shard-execution-meta.json"
    dest.write_text(json.dumps(meta, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    return meta


class ShardExecutor:
    """Orchestrates isolated shard executions with bounded pre-APK retry and raw retention.

    Production invariant: ONLY verified pre-APK infrastructure failures may trigger a single
    fresh-guest retry. Non-pre-APK failures never retry.
    """

    def __init__(self, backend):
        self.backend = backend

    def execute_lane(self, lane_plan, ctx: RunContext, lane_dir: Path, job_id: int):
        lane_dir = Path(lane_dir)
        lane_dir.mkdir(parents=True, exist_ok=True)
        attempts_meta = []

        attempt1_dir = lane_dir / "attempt-1"
        out1 = self.backend.run_attempt(lane_plan, ctx, attempt1_dir, 1)
        _write_attempt_meta(lane_plan, ctx, job_id, out1)
        attempts_meta.append({"execution": 1, "dir": "attempt-1", "conclusion": out1.conclusion, "guest": out1.guest})

        final_conclusion = out1.conclusion
        if _is_eligible_for_pre_apk_retry(lane_plan, ctx, out1):
            try:
                if isinstance(self.backend, SimulatedShardBackend):
                    provisioned = self.backend.provision_fresh_guest(lane_plan, ctx, out1)
                else:
                    provisioned = self.backend.provision_fresh_guest(lane_plan, ctx, out1.guest)
            except ExecutionError:
                provisioned = None
            if provisioned is not None:
                attempt2_dir = lane_dir / "attempt-2"
                if isinstance(self.backend, SimulatedShardBackend):
                    out2 = self.backend.run_attempt(lane_plan, ctx, attempt2_dir, 2, forced_guest_info=provisioned)
                else:
                    out2 = self.backend.run_attempt(lane_plan, ctx, attempt2_dir, 2)
                _write_attempt_meta(lane_plan, ctx, job_id, out2)
                attempts_meta.append({"execution": 2, "dir": "attempt-2", "conclusion": out2.conclusion, "guest": out2.guest})
                final_conclusion = out2.conclusion

        lane_summary = {
            "schema": 1,
            "shadow_only": True,
            "merge_authorized": False,
            "replace_existing_gate": False,
            "lane_id": lane_plan["lane_id"],
            "job": job_id,
            "job_conclusion": final_conclusion,
            "attempts": attempts_meta,
        }
        (lane_dir / "lane-execution.json").write_text(
            json.dumps(lane_summary, sort_keys=True, indent=2) + "\n", encoding="utf-8"
        )
        return lane_summary

    def execute_plan(self, plan, ctx: RunContext, artifacts_root: Path, *, omit_lanes=()):
        """Execute every shard (and optional monolithic lane) in a plan into separate directories."""
        root = Path(artifacts_root)
        root.mkdir(parents=True, exist_ok=True)
        omit_set = set(omit_lanes)
        results = {}
        job_id = ctx.base_job_id

        for lane_id, shard_def in plan["shards"].items():
            job_id += 1
            if lane_id in omit_set:
                continue
            results[lane_id] = self.execute_lane(shard_def, ctx, root / lane_id, job_id)

        if plan.get("monolithic_lane") and plan["monolithic_lane"] not in omit_set:
            job_id += 1
            mono_id = plan["monolithic_lane"]
            results[mono_id] = self.execute_lane(plan["monolithic"], ctx, root / mono_id, job_id)
        return results


def inject_simulated_illegal_replay(backend: SimulatedShardBackend, lane_plan, ctx: RunContext, lane_dir: Path, job_id: int):
    """Fault-injection helper ONLY for testing #371 FLAKY blocking when an external runner replays a product failure."""
    if not isinstance(backend, SimulatedShardBackend):
        raise ExecutionError("illegal replay fault injection is restricted to SimulatedShardBackend")
    lane_dir = Path(lane_dir)
    lane_dir.mkdir(parents=True, exist_ok=True)
    out1 = backend.run_attempt(lane_plan, ctx, lane_dir / "attempt-1", 1)
    _write_attempt_meta(lane_plan, ctx, job_id, out1)
    fresh = backend.provision_fresh_guest(lane_plan, ctx, out1)
    out2 = backend.run_attempt(lane_plan, ctx, lane_dir / "attempt-2", 2, forced_guest_info=fresh)
    _write_attempt_meta(lane_plan, ctx, job_id, out2)
    summary = {
        "schema": 1,
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_gate": False,
        "lane_id": lane_plan["lane_id"],
        "job": job_id,
        "job_conclusion": out2.conclusion,
        "attempts": [
            {"execution": 1, "dir": "attempt-1", "conclusion": out1.conclusion, "guest": out1.guest},
            {"execution": 2, "dir": "attempt-2", "conclusion": out2.conclusion, "guest": out2.guest},
        ],
    }
    (lane_dir / "lane-execution.json").write_text(json.dumps(summary, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    return summary

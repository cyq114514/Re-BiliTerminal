#!/usr/bin/env python3
"""Run one API19 KitKat shard, with one bounded retry for an OS-owned acore crash.

KitKat's ContactsProvider occasionally loses the non-thread-safe photo-storage
directory creation race during boot. Android crashes ``android.process.acore``
before the APK is installed, so this is emulator infrastructure, not a product
failure. The evidence guard stays strict:

* only a fresh, verified boot-only OS marker before APK installation is retryable;
* the failed attempt stays in the uploaded artifact;
* one fresh guest (``-wipe-data``) gets exactly one second attempt;
* all other failures are terminal and the workflow's final AU/CORE gate stays.
"""

from __future__ import annotations

import argparse
import errno
import json
import os
import re
import shlex
import shutil
import socket
import subprocess
import sys
import time
from pathlib import Path


MARKER = b"OS_INFRA_FAILURE: android.process.acore\n"
BOOT_TIMEOUT = 900
SERIAL = re.compile(r"emulator-(\d+)")


def output_root(env: dict[str, str]) -> Path:
    return Path(env.get("DASH_REWRITE_OUTPUT", "dash-core-qa-device"))


def boot_acore_retryable(attempt: Path, shard: str, env: dict[str, str]) -> bool:
    """Only fresh and complete hosted pre-APK evidence may authorize a retry."""
    def bounded(path: Path) -> bytes:
        if path.is_symlink() or not path.is_file():
            raise ValueError("not an ordinary receipt")
        with path.open("rb") as stream:
            data = stream.read(16385)
        if len(data) > 16384:
            raise ValueError("oversize receipt")
        return data

    def unique(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError("duplicate receipt field")
            result[key] = value
        return result

    def record(path):
        return json.loads(bounded(path), object_pairs_hook=unique)

    def exact(actual, expected):
        # Python regards True as 1; JSON canonical comparison is type-sensitive.
        return json.dumps(actual, sort_keys=True) == json.dumps(expected, sort_keys=True)

    try:
        sha, run, num = (env.get(k, "") for k in ("GITHUB_SHA", "GITHUB_RUN_ID", "GITHUB_RUN_ATTEMPT"))
        if (env.get("GITHUB_ACTIONS") != "true" or env.get("RUNNER_ENVIRONMENT") != "github-hosted"
                or not re.fullmatch(r"[0-9a-f]{40}", sha) or sha == "0" * 40
                or not re.fullmatch(r"[1-9][0-9]{0,19}", run)
                or not re.fullmatch(r"[1-9][0-9]{0,9}", num)):
            return False
        serial = "emulator-" + ("5554" if shard == "au" else "5556")
        avd, stage = "dash_" + shard + "19", shard + "-boot"
        crash_name = "kitkat-os-" + stage + ".json"
        geo_name = "kitkat-geometry-" + stage + ".json"
        # The actual boot failure exits before creating any APK/media/test
        # outputs. A later or unknown artifact contradicts boot-only evidence.
        required = {"kitkat-os-failed.txt", "kitkat-preapk-os-failed.json", geo_name, crash_name}
        if (env.get("ANDROID_SERIAL") != serial or attempt.is_symlink()
                or attempt.parent.is_symlink() or not attempt.is_dir()
                or {p.name for p in attempt.iterdir()} != required):
            return False
        if bounded(attempt / "kitkat-os-failed.txt") != MARKER:
            return False
        proof = record(attempt / "kitkat-preapk-os-failed.json")
        if not exact(proof, {"schema":1, "serial":serial, "stage":stage, "avd":avd,
                             "inventory_clean":True, "device_checks":"NOT_RUN"}):
            return False
        geo = record(attempt / geo_name)
        if not exact(geo, {"serial":serial, "avd":avd, "stage":stage, "geometry":[
                {"Physical":"240x240" if shard=="au" else "320x640"}, {"Physical":"160"}]}):
            return False
        crash = record(attempt / crash_name)
        if (not isinstance(crash, dict) or set(crash) != {"os_dialog","acore_crash","acore_frames"}
                or type(crash["os_dialog"]) is not bool or type(crash["acore_crash"]) is not bool
                or not (crash["os_dialog"] or crash["acore_crash"])
                or not isinstance(crash["acore_frames"], list) or len(crash["acore_frames"]) > 24
                or not all(isinstance(frame, str) and re.fullmatch(r"[A-Za-z0-9_.$<>]+", frame)
                           for frame in crash["acore_frames"])):
            return False
        # One retry across transport+boot; validate the complete, fixed schema
        # of the same actual hosted invocation rather than accepting None == None.
        meta = record(attempt.parent / f"emulator-preflight-{serial}-attempt1.json")
        return exact(meta, {"schema":1, "preflight_only":True, "preflight":"READY_FOR_FENCE",
                     "serial":serial, "expected_api":"19", "observed_api":"19",
                     "expected_abi":None, "observed_abi":None, "retries":[],
                     "device_checks":"NOT_RUN", "merge_authorized":False, "sha":sha,
                     "run":run, "run_attempt":num, "preflight_attempt":"1",
                     "category":"NONE", "phase":"complete", "rc":0})
    except (OSError, UnicodeError, ValueError, TypeError, AttributeError):
        return False


def run_attempt(debug: str, tests: str, shard: str, env: dict[str, str]) -> int:
    script_dir = Path(__file__).resolve().parent
    isolate = subprocess.run(
        ["bash", str(script_dir.parent / "ci-isolate-emulator.sh"), "dash-fixture"],
        env=env,
    )
    if isolate.returncode != 0:
        return isolate.returncode
    device = subprocess.run(
        ["bash", str(script_dir / "run-device.sh"), "19", debug, tests, shard],
        env=env,
    )
    return device.returncode


def _adb(serial: str, *args: str) -> list[str]:
    return ["adb", "-s", serial, *args]


def _avd_lock_count(env: dict[str, str], avd: str) -> int | None:
    avd_home = env.get("ANDROID_AVD_HOME")
    if not avd_home:
        avd_home = str(Path(env.get("HOME", ".")) / ".android" / "avd")
    directory = Path(avd_home) / (avd + ".avd")
    # Missing/unreadable AVD is not proof that all locks cleared.
    try:
        return sum(entry.name.endswith(".lock") for entry in directory.iterdir())
    except OSError:
        return None


def _transport_state(run, env: dict[str, str], serial: str, timeout: float) -> str:
    # get-state also errors on ambiguous/failed adb calls. Only a successful
    # empty inventory of this isolated runner proves the transport is gone.
    try:
        result = run(["adb", "devices"], env=env, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return "query-timeout"
    if result.returncode != 0:
        return "query-error"
    lines = result.stdout.splitlines()
    if not lines or lines[0] != "List of devices attached":
        return "unknown"
    rows = [row for row in lines[1:] if row]
    if not rows:
        return "absent"
    if len(rows) == 1:
        fields = rows[0].split()
        if len(fields) == 2 and fields[0] == serial:
            return fields[1] if fields[1] in {"device", "offline", "unauthorized"} else "present"
    return "unexpected-inventory"


def _loopback_port(port: int) -> str:
    # Never contact the guest or listen. A successful exclusive bind proves
    # that the console/adb port can be reused, even if adb dropped its row
    # before the emulator process stopped. Ignore only unavailable IPv6.
    for family, address in ((socket.AF_INET, "127.0.0.1"), (socket.AF_INET6, "::1")):
        try:
            with socket.socket(family, socket.SOCK_STREAM) as probe:
                probe.bind((address, port))
        except OSError as err:
            if family == socket.AF_INET6 and err.errno in (errno.EAFNOSUPPORT, errno.EADDRNOTAVAIL):
                continue
            return "busy" if err.errno == errno.EADDRINUSE else "unknown"
    return "free"


def restart_emulator(
    env: dict[str, str],
    shard: str,
    root: Path,
    *,
    run=subprocess.run,
    popen=subprocess.Popen,
    sleep=time.sleep,
    monotonic=time.monotonic,
    port_state=_loopback_port,
) -> None:
    serial = env.get("ANDROID_SERIAL", "")
    match = SERIAL.fullmatch(serial)
    if not match:
        raise RuntimeError("KitKat retry needs an emulator serial, got %r" % serial)
    port = env.get("EMULATOR_PORT") or match.group(1)
    if serial != "emulator-" + port:
        raise RuntimeError("KitKat retry serial/port mismatch: %s / %s" % (serial, port))
    avd = "dash_%s19" % shard
    sdk = env.get("ANDROID_SDK_ROOT") or env.get("ANDROID_HOME")
    emulator = Path(sdk, "emulator", "emulator") if sdk else None
    if emulator is None or not emulator.is_file():
        raise RuntimeError("KitKat retry cannot locate the emulator binary")
    options = shlex.split(env.get("KITKAT_RETRY_EMULATOR_OPTIONS", ""))
    if not options:
        raise RuntimeError("KitKat retry needs KITKAT_RETRY_EMULATOR_OPTIONS")

    # Stop the failed guest and wait for both adb and the AVD locks to clear.
    # Never start a second instance while the old one still owns the AVD.
    deadline = monotonic() + 120
    try:
        kill = run(_adb(serial, "emu", "kill"), env=env, stdout=subprocess.DEVNULL,
                   stderr=subprocess.DEVNULL, timeout=20).returncode
    except subprocess.TimeoutExpired:
        kill = "timeout"
    transport, locks = "not-queried", None
    console = data = "not-queried"
    while (remaining := deadline - monotonic()) > 0:
        transport = _transport_state(run, env, serial, min(5, remaining))
        locks = _avd_lock_count(env, avd)
        console, data = port_state(int(port)), port_state(int(port) + 1)
        remaining = deadline - monotonic()
        if remaining <= 0:
            break
        if transport == "absent" and locks == 0 and console == data == "free":
            break
        sleep(min(1, remaining))
    if remaining <= 0:
        raise RuntimeError("KitKat guest shutdown timeout; refusing to launch a second one "
                           "(emu-kill=%s, adb=%s, avd-locks=%s, console-port=%s, adb-port=%s)"
                           % (kill, transport, "unknown" if locks is None else locks, console, data))
    sleep(2)

    log_path = root / "kitkat-os-retry" / (shard + "-attempt2-emulator.log")
    log_path.parent.mkdir(parents=True, exist_ok=True)
    with open(log_path, "wb") as log:
        process = popen(
            [
                str(emulator),
                "-port",
                port,
                "-avd",
                avd,
                *options,
                "-wipe-data",
            ],
            stdin=subprocess.DEVNULL,
            stdout=log,
            stderr=subprocess.STDOUT,
            env=env,
            start_new_session=True,
        )
        deadline = monotonic() + BOOT_TIMEOUT
        while monotonic() < deadline:
            if process.poll() is not None:
                tail = log_path.read_text(errors="replace").splitlines()[-20:]
                raise RuntimeError(
                    "KitKat retry emulator exited before boot:\n" + "\n".join(tail)
                )
            try:
                state = run(
                    _adb(serial, "shell", "getprop", "sys.boot_completed"),
                    env=env,
                    capture_output=True,
                    text=True,
                    timeout=20,
                )
            except subprocess.TimeoutExpired:
                state = None
            if state is not None and state.returncode == 0 and state.stdout.strip() == "1":
                break
            sleep(2)
        else:
            raise RuntimeError("KitKat retry emulator boot timed out")

        # Match the android-emulator-runner defaults that the fresh guest lost.
        run(
            _adb(serial, "shell", "input", "keyevent", "82"),
            env=env,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        for setting in (
            "window_animation_scale",
            "transition_animation_scale",
            "animator_duration_scale",
        ):
            run(
                _adb(serial, "shell", "settings", "put", "global", setting, "0.0"),
                env=env,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )


def retry_once(
    debug: str,
    tests: str,
    shard: str,
    env: dict[str, str],
    *,
    run_attempt_fn=run_attempt,
    restart_fn=restart_emulator,
    move=shutil.move,
    root: Path | None = None,
) -> int:
    base = root if root is not None else output_root(env)
    first_env = dict(env, CI_EXPECTED_API="19", CI_PREFLIGHT_ATTEMPT="1")
    # The output of an earlier attempt must never authorize a new retry.
    if (base / shard).exists():
        print("[kitkat-os-retry] stale shard evidence; refusing to replay", flush=True)
        return 1
    result = run_attempt_fn(debug, tests, shard, first_env)
    if result == 0:
        return 0
    attempt = base / shard
    if not boot_acore_retryable(attempt, shard, first_env):
        return result
    archive = base / "kitkat-os-retry" / (shard + "-attempt1")
    if archive.exists():
        print(
            "[kitkat-os-retry] %s: attempt-1 already archived; refusing another retry"
            % shard,
            flush=True,
        )
        return result
    archive.parent.mkdir(parents=True, exist_ok=True)
    move(str(attempt), str(archive))
    print(
        "[kitkat-os-retry] %s: OS_INFRA_FAILURE archived at %s; "
        "starting one fresh guest for the single retry" % (shard, archive),
        flush=True,
    )
    try:
        restart_fn(env, shard, base)
    except Exception as error:  # Keep the failed run, but never mask the reason.
        print("[kitkat-os-retry] %s: fresh guest unavailable: %s" % (shard, error), flush=True)
        return 1
    return run_attempt_fn(debug, tests, shard, dict(env, CI_EXPECTED_API="19", CI_PREFLIGHT_ATTEMPT="2"))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--shard", choices=("au", "core"), required=True)
    parser.add_argument("--debug", required=True)
    parser.add_argument("--tests", required=True)
    args = parser.parse_args(argv)
    return retry_once(args.debug, args.tests, args.shard, dict(os.environ))


if __name__ == "__main__":
    sys.exit(main())

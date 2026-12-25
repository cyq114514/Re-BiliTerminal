#!/usr/bin/env python3
"""Run one API19 KitKat shard, with one bounded retry for an OS-owned acore crash.

KitKat's ContactsProvider occasionally loses the non-thread-safe photo-storage
directory creation race during boot. Android crashes ``android.process.acore``
before the APK is installed, so this is emulator infrastructure, not a product
failure. The evidence guard stays strict:

* only the exact marker written by ``kitkat-au-guest.py`` is retryable;
* the failed attempt stays in the uploaded artifact;
* one fresh guest (``-wipe-data``) gets exactly one second attempt;
* all other failures are terminal and the workflow's final AU/CORE gate stays.
"""

from __future__ import annotations

import argparse
import os
import re
import shlex
import shutil
import subprocess
import sys
import time
from pathlib import Path


MARKER = b"OS_INFRA_FAILURE: android.process.acore\n"
BOOT_TIMEOUT = 900
SERIAL = re.compile(r"emulator-(\d+)")


def output_root(env: dict[str, str]) -> Path:
    return Path(env.get("DASH_REWRITE_OUTPUT", "dash-core-qa-device"))


def marker_is_acore(attempt: Path) -> bool:
    try:
        return (attempt / "kitkat-os-failed.txt").read_bytes() == MARKER
    except (OSError, UnicodeError):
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


def _avd_locks(env: dict[str, str], avd: str) -> tuple[Path, ...]:
    avd_home = env.get("ANDROID_AVD_HOME")
    if not avd_home:
        avd_home = str(Path(env.get("HOME", ".")) / ".android" / "avd")
    directory = Path(avd_home) / (avd + ".avd")
    if not directory.is_dir():
        return ()
    return tuple(directory.glob("*.lock"))


def restart_emulator(
    env: dict[str, str],
    shard: str,
    root: Path,
    *,
    run=subprocess.run,
    popen=subprocess.Popen,
    sleep=time.sleep,
    monotonic=time.monotonic,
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
    run(
        _adb(serial, "emu", "kill"),
        env=env,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    deadline = monotonic() + 120
    while monotonic() < deadline:
        state = run(
            _adb(serial, "get-state"),
            env=env,
            capture_output=True,
            text=True,
        )
        stopped = state.returncode != 0 or state.stdout.strip() != "device"
        if stopped and not _avd_locks(env, avd):
            break
        sleep(1)
    else:
        raise RuntimeError("KitKat guest did not stop; refusing to launch a second one")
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
    result = run_attempt_fn(debug, tests, shard, env)
    if result == 0:
        return 0
    attempt = base / shard
    if not marker_is_acore(attempt):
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
    return run_attempt_fn(debug, tests, shard, env)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--shard", choices=("au", "core"), required=True)
    parser.add_argument("--debug", required=True)
    parser.add_argument("--tests", required=True)
    args = parser.parse_args(argv)
    return retry_once(args.debug, args.tests, args.shard, dict(os.environ))


if __name__ == "__main__":
    sys.exit(main())

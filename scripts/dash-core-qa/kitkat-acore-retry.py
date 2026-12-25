#!/usr/bin/env python3
"""Run an emulator-runner script with one bounded API19 acore retry.

The guard observes every API19 guest before the command and again after a
command failure.  Only a byte-exact ``OS_INFRA_FAILURE:
android.process.acore`` marker permits one retry on a fresh ``-wipe-data``
guest; every other failure keeps its original exit status.
"""

from __future__ import annotations

import argparse
import os
import re
import shlex
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import kitkat_acore as acore


SERIAL = re.compile(r"emulator-(\d+)")


def run_command(command, env):
    return subprocess.call(command, env=env)


def _attempt(command, env, attempt_dir, guard, run):
    marker = Path(attempt_dir) / "kitkat-os-failed.txt"

    def observe():
        try:
            return guard(attempt_dir, env=env)
        except Exception as error:
            print(
                "[kitkat-acore-retry] guard error: %s" % error,
                flush=True,
            )
            return 2

    before = observe()
    if before == 1:
        if acore.marker_is_acore(marker):
            return 1
        print(
            "[kitkat-acore-retry] guard reported acore without the exact marker",
            flush=True,
        )
        return 2
    if before not in (0, 2):
        print(
            "[kitkat-acore-retry] unexpected guard result %r" % (before,),
            flush=True,
        )
        return 2

    code = run(command, env)
    if code == 0:
        return 0

    after = observe()
    if after == 1:
        if acore.marker_is_acore(marker):
            return 1
        print(
            "[kitkat-acore-retry] guard reported acore without the exact marker",
            flush=True,
        )
        return 2
    return code


def retry_step(
    command,
    env,
    evidence_dir,
    label,
    *,
    guard=acore.guard,
    run=run_command,
    restart=None,
):
    root = Path(evidence_dir) / "kitkat-acore-retry"
    attempt1 = root / (label + "-attempt1")
    first = _attempt(command, env, attempt1, guard, run)
    if first == 0:
        return 0
    if not acore.marker_is_acore(attempt1 / "kitkat-os-failed.txt"):
        return first

    print(
        "[kitkat-acore-retry] %s: exact OS_INFRA_FAILURE archived at %s; "
        "starting one fresh guest for the single retry" % (label, attempt1),
        flush=True,
    )
    try:
        (restart or restart_emulator)(env, evidence_dir, label)
    except Exception as error:
        print(
            "[kitkat-acore-retry] %s: fresh guest unavailable: %s"
            % (label, error),
            flush=True,
        )
        return 1
    attempt2 = root / (label + "-attempt2")
    return _attempt(command, env, attempt2, guard, run)


def _avd_locks(env, avd):
    avd_home = env.get("ANDROID_AVD_HOME")
    if not avd_home:
        avd_home = str(Path(env.get("HOME", ".")) / ".android" / "avd")
    directory = Path(avd_home) / (avd + ".avd")
    if not directory.is_dir():
        return ()
    return tuple(directory.glob("*.lock"))


def _avd_name(serial, env, adb):
    explicit = (env.get("KITKAT_RETRY_AVD") or "").strip()
    if explicit:
        return explicit
    raw = adb(serial, "emu", "avd", "name")
    for line in raw.splitlines():
        candidate = line.strip()
        if candidate and candidate != "OK" and not candidate.startswith("KO"):
            if re.fullmatch(r"[A-Za-z0-9_.-]+", candidate):
                return candidate
    raise RuntimeError("cannot identify the running AVD")


def _disable_animations(env):
    return (env.get("KITKAT_RETRY_DISABLE_ANIMATIONS", "true") or "true").strip().lower() not in (
        "0",
        "false",
        "no",
    )


def restart_emulator(
    env,
    evidence_dir,
    label,
    *,
    run=subprocess.run,
    popen=subprocess.Popen,
    sleep=time.sleep,
    monotonic=time.monotonic,
    adb=acore.adb_output,
):
    serial = env.get("ANDROID_SERIAL") or acore.resolve_serial(env, adb=adb)
    if not serial:
        raise RuntimeError("KitKat retry needs an adb serial")
    match = SERIAL.fullmatch(serial)
    if not match:
        raise RuntimeError("KitKat retry needs an emulator serial, got %r" % serial)
    port = match.group(1)
    avd = _avd_name(serial, env, adb)

    sdk = env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT")
    emulator = Path(sdk, "emulator", "emulator") if sdk else None
    if emulator is None or not emulator.is_file():
        raise RuntimeError("KitKat retry cannot locate the emulator binary")
    options = shlex.split(env.get("KITKAT_RETRY_EMULATOR_OPTIONS", ""))
    if not options:
        raise RuntimeError("KitKat retry needs KITKAT_RETRY_EMULATOR_OPTIONS")

    try:
        run(
            ["adb", "-s", serial, "emu", "kill"],
            env=env,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=20,
        )
    except Exception:
        pass
    deadline = monotonic() + 120
    while monotonic() < deadline:
        try:
            state = run(
                ["adb", "-s", serial, "get-state"],
                env=env,
                capture_output=True,
                text=True,
                timeout=20,
            )
            stopped = state.returncode != 0 or state.stdout.strip() != "device"
        except Exception:
            stopped = True
        if stopped and not _avd_locks(env, avd):
            break
        sleep(1)
    else:
        raise RuntimeError("KitKat guest did not stop; refusing to launch a second one")
    sleep(2)

    log_path = Path(evidence_dir) / "kitkat-acore-retry" / (
        label + "-attempt2-emulator.log"
    )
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
        boot_timeout = int(env.get("KITKAT_RETRY_BOOT_TIMEOUT", "900"))
        deadline = monotonic() + boot_timeout
        while monotonic() < deadline:
            if process.poll() is not None:
                tail = log_path.read_text(errors="replace").splitlines()[-20:]
                raise RuntimeError(
                    "KitKat retry emulator exited before boot:\n" + "\n".join(tail)
                )
            try:
                state = run(
                    [
                        "adb",
                        "-s",
                        serial,
                        "shell",
                        "getprop",
                        "sys.boot_completed",
                    ],
                    env=env,
                    capture_output=True,
                    text=True,
                    timeout=20,
                )
            except Exception:
                state = None
            if (
                state is not None
                and state.returncode == 0
                and state.stdout.strip() == "1"
            ):
                break
            sleep(2)
        else:
            raise RuntimeError("KitKat retry emulator boot timed out")

        run(
            ["adb", "-s", serial, "shell", "input", "keyevent", "82"],
            env=env,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=20,
        )
        if _disable_animations(env):
            for setting in (
                "window_animation_scale",
                "transition_animation_scale",
                "animator_duration_scale",
            ):
                run(
                    [
                        "adb",
                        "-s",
                        serial,
                        "shell",
                        "settings",
                        "put",
                        "global",
                        setting,
                        "0.0",
                    ],
                    env=env,
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                    timeout=20,
                )


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--label", default=os.environ.get("KITKAT_RETRY_LABEL", "step")
    )
    parser.add_argument(
        "--evidence-dir",
        default=os.environ.get(
            "KITKAT_RETRY_EVIDENCE_DIR", "kitkat-acore-evidence"
        ),
    )
    parser.add_argument("command", nargs=argparse.REMAINDER)
    args = parser.parse_args(argv)
    command = list(args.command)
    if command and command[0] == "--":
        command = command[1:]
    if not command:
        parser.error("a command is required after --")

    env = dict(os.environ)
    serial = acore.resolve_serial(env)
    if not serial:
        print(
            "[kitkat-acore-retry] no adb serial; running once without retry",
            flush=True,
        )
        return run_command(command, env)
    env.setdefault("ANDROID_SERIAL", serial)
    return retry_step(command, env, args.evidence_dir, args.label)


if __name__ == "__main__":
    sys.exit(main())

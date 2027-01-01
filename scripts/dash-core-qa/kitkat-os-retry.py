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
from contextlib import contextmanager
import errno
import json
import os
import re
import select
import shlex
import shutil
import socket
import stat
import subprocess
import sys
import time
from pathlib import Path

import device_budget


MARKER = b"OS_INFRA_FAILURE: android.process.acore\n"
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
    # Only this real successful fence, on the pinned hosted stock core guest,
    # may authorize the optional API19 initial-switch blocker accommodation.
    # Do not inherit an asserted receipt from a caller.
    device_env = dict(env)
    device_env.pop("CI_KITKAT_LAUNCHER_ACK", None)
    if (shard == "core" and env.get("GITHUB_ACTIONS") == "true"
            and env.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and env.get("ANDROID_SERIAL") == "emulator-5556"
            and env.get("CI_EXPECTED_API") == "19"):
        device_env["CI_KITKAT_LAUNCHER_ACK"] = "verified-fenced-core19"
    device = subprocess.run(
        ["bash", str(script_dir / "run-device.sh"), "19", debug, tests, shard],
        env=device_env,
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


# These are only observations of the first hosted guest. They cannot authorize
# a retry, remove locks, or establish the absence of an unobserved process.
_KNOWN_LOCKS = ("hardware-qemu.ini.lock", "multiinstance.lock", "snapshot.lock")


def _bounded_read(path: Path, limit: int) -> bytes:
    with path.open("rb") as stream:
        value = stream.read(limit + 1)
    if len(value) > limit:
        raise ValueError("oversize diagnostic input")
    return value


def _process_stat(path: Path, pid: int) -> tuple[int, bytes]:
    # /proc/pid/stat's comm is parenthesized and may itself contain spaces or
    # right parentheses. Only the starttime and state leave this parser.
    raw = _bounded_read(path / "stat", 4096)
    prefix, sep, rest = raw.rpartition(b") ")
    fields = rest.split()
    if (not sep or not prefix.startswith(str(pid).encode("ascii") + b" (")
            or len(fields) < 20 or not fields[19].isdigit()
            or len(fields[19]) > 20):
        raise ValueError("invalid process stat")
    return int(fields[19]), fields[0]


def _known_emulator_executables(emulator: Path) -> set[str]:
    # Exact SDK paths, not process names or arbitrary qemu-looking executables.
    # Use the canonical SDK directory and exact image names; never trust an executable outside
    # the SDK emulator tree through a symlink.
    sdk_dir = emulator.parent.resolve(strict=True)
    names = ["emulator"] + [
        "qemu/linux-x86_64/qemu-system-" + arch + suffix
        for arch in ("i386", "x86_64") for suffix in ("", "-headless")
    ]
    return {str(sdk_dir / name) for name in names}


def _matches_emulator_args(raw: bytes, port: str, avd: str) -> bool:
    if not raw.endswith(b"\0"):
        return False
    args = raw[:-1].split(b"\0")[1:]
    # Runner v2 starts with explicit -port and -avd. Conflicting encodings
    # and options are not evidence of the same guest.
    if any(a == b"-ports" or a.startswith((b"-port=", b"-ports=", b"-avd=", b"@")) for a in args):
        return False
    for flag, expected in ((b"-port", port), (b"-avd", avd)):
        if args.count(flag) != 1:
            return False
        i = args.index(flag)
        if i + 1 == len(args) or args[i + 1] != expected.encode("ascii"):
            return False
    return True


def _find_emulator(emulator: Path, port: str, avd: str,
                   proc: Path = Path("/proc")) -> tuple[str, tuple[int, int] | None]:
    known = _known_emulator_executables(emulator)
    uid = os.getuid()
    found = None
    partial = False
    stop = time.monotonic() + 1
    with os.scandir(proc) as entries:
        for index, entry in enumerate(entries):
            if index == 1024 or time.monotonic() >= stop:
                return ("matched-partial", found) if found is not None else ("scan-limited", None)
            if not re.fullmatch(r"[1-9][0-9]{0,9}", entry.name):
                continue
            path = proc / entry.name
            pid = int(entry.name)
            try:
                info = entry.stat(follow_symlinks=False)
                if not stat.S_ISDIR(info.st_mode) or info.st_uid != uid:
                    continue
                if os.readlink(path / "exe") not in known:
                    continue
                first, _ = _process_stat(path, pid)
                if not _matches_emulator_args(_bounded_read(path / "cmdline", 16384), port, avd):
                    continue
                last, _ = _process_stat(path, pid)
                if (first != last or path.lstat().st_uid != uid
                        or os.readlink(path / "exe") not in known):
                    return "unknown", None
            except (FileNotFoundError, ProcessLookupError):
                continue
            except PermissionError:
                # An inaccessible same-UID candidate must not hide a later
                # positive match, nor can it establish complete observation.
                partial = True
                continue
            except (OSError, ValueError):
                return "unknown", None
            if found is not None:
                return "ambiguous", None
            found = (pid, first)
    if partial:
        return ("matched-partial", found) if found is not None else ("partial-scan", None)
    return ("matched", found) if found is not None else ("unobserved", None)


def _emulator_state(identity: tuple[int, int] | None, proc: Path = Path("/proc")) -> str:
    if identity is None:
        return "unobserved"
    pid, first = identity
    path = proc / str(pid)
    try:
        last, state = _process_stat(path, pid)
        if last != first:
            return "pid-reused"
        if path.lstat().st_uid != os.getuid():
            return "unknown"
        if state == b"Z":
            return "same-pid-zombie"
        return "same-pid-live" if state in (b"R", b"S", b"D", b"T", b"t", b"I", b"W", b"P") else "unknown"
    except (FileNotFoundError, ProcessLookupError):
        return "pid-not-found"
    except (OSError, ValueError):
        return "unknown"


@contextmanager
def _hold_pidfd(identity: tuple[int, int] | None):
    """Observe the exact pre-kill process only; never signal or reap it."""
    pidfd = None
    if identity is not None and hasattr(os, "pidfd_open"):
        candidate = None
        try:
            pid, _ = identity
            if _emulator_state(identity) == "same-pid-live":
                candidate = os.pidfd_open(pid, 0)
                # PID can be recycled between proc scan and pidfd_open.
                # After this comparison, the held fd cannot follow reuse.
                if _emulator_state(identity) == "same-pid-live":
                    pidfd = candidate
                    candidate = None
        except (OSError, ValueError):
            pass
        finally:
            if candidate is not None:
                _close_diagnostic_fd(candidate)
    try:
        yield pidfd
    finally:
        if pidfd is not None:
            _close_diagnostic_fd(pidfd)


def _close_diagnostic_fd(fd: int) -> None:
    try:
        os.close(fd)
    except OSError:
        pass


def _pidfd_observation(pidfd: int | None) -> str:
    if pidfd is None:
        return "unavailable"
    try:
        poll = select.poll()
        poll.register(pidfd, select.POLLIN)
        events = poll.poll(0)
    except (OSError, ValueError):
        return "unknown"
    if not events:
        return "not-signaled"
    if len(events) == 1 and events[0][0] == pidfd and events[0][1] & select.POLLIN:
        return "exit-signaled"
    return "unknown"


def _lock_types(env: dict[str, str], avd: str) -> dict:
    # Use directory fds and lstat semantics. Never open a lock, follow its
    # symlink, record arbitrary filenames or inspect its contents.
    home = env.get("ANDROID_AVD_HOME") or str(Path(env.get("HOME", ".")) / ".android" / "avd")
    counts = {}
    stop = time.monotonic() + 1
    result = {"status": "complete", "types": counts}
    home_fd = os.open(home, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        avd_fd = os.open(avd + ".avd", os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=home_fd)
        try:
            locks = 0
            with os.scandir(avd_fd) as entries:
                for index, entry in enumerate(entries):
                    if index == 128 or time.monotonic() >= stop:
                        result["status"] = "scan-limited"
                        break
                    if not entry.name.endswith(".lock"):
                        continue
                    if locks == 16:
                        result["status"] = "scan-limited"
                        break
                    locks += 1
                    try:
                        mode = entry.stat(follow_symlinks=False).st_mode
                        kind = ("file" if stat.S_ISREG(mode) else "directory" if stat.S_ISDIR(mode)
                                else "symlink" if stat.S_ISLNK(mode) else "other")
                    except OSError:
                        kind = "unknown"
                        result["status"] = "partial"
                    name = entry.name if entry.name in _KNOWN_LOCKS else "other"
                    group = counts.setdefault(name, {})
                    group[kind] = group.get(kind, 0) + 1
        finally:
            os.close(avd_fd)
    finally:
        os.close(home_fd)
    return result


def _observe_locks(env: dict[str, str], avd: str) -> dict:
    try:
        return _lock_types(env, avd)
    except Exception:
        return {"status": "unknown", "types": {}}


def _observe_shutdown_start(env: dict[str, str], emulator: Path, port: str, avd: str):
    try:
        match, identity = _find_emulator(emulator, port, avd)
    except Exception:
        match, identity = "unknown", None
    return match, identity, _observe_locks(env, avd)


def _write_shutdown_observation(env: dict[str, str], shard: str, root: Path,
                                avd: str, start, kill, previous, final, *, pidfd=None) -> None:
    match, identity, locks_before = start
    # Identity is a pre-kill observation only, never proof of lock ownership.
    # An unobserved or gone PID does not prove no other VM is live.
    process = {"match": match, "final": _emulator_state(identity)}
    if identity is not None:
        process.update(pid=identity[0], start_ticks=identity[1], pidfd=_pidfd_observation(pidfd))
    receipt = {"schema": 1, "observation_only": True, "process": process,
               "locks_before": locks_before, "locks_after": _observe_locks(env, avd),
               "emu_kill": kill, "previous_poll": previous, "final_poll": final}
    # The sibling artifact is not one of the four boot-only authorizing
    # receipts. Do not create directories, follow symlinks or replace files.
    root_fd = os.open(root, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        archive_fd = os.open("kitkat-os-retry", os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=root_fd)
        try:
            fd = os.open(shard + "-shutdown-v1.json", os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
                         0o600, dir_fd=archive_fd)
            with os.fdopen(fd, "w", encoding="utf-8") as dst:
                json.dump(receipt, dst, sort_keys=True)
                dst.write("\n")
        finally:
            os.close(archive_fd)
    finally:
        os.close(root_fd)


def _shutdown_poll(transport, locks, console, data) -> dict:
    return {"adb": transport, "avd_locks": locks, "console_port": console, "adb_port": data}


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
    # Observe only the same authorized hosted guest, before the existing
    # shutdown deadline starts. A diagnostic failure has no gate authority.
    observation = ("unknown", None, {"status": "unknown", "types": {}})
    diagnostics = (env.get("GITHUB_ACTIONS") == "true" and env.get("RUNNER_ENVIRONMENT") == "github-hosted"
                   and (shard, port) in (("au", "5554"), ("core", "5556")))
    if diagnostics:
        try:
            observation = _observe_shutdown_start(env, emulator, port, avd)
        except Exception:
            pass
    # Hold only a complete unique match. Partial scans remain diagnostic
    # and never change the existing transport/ports/all-locks admission.
    with _hold_pidfd(observation[1] if observation[0] == "matched" else None) as pidfd:
        deadline = monotonic() + device_budget.SHUTDOWN_SECONDS
        try:
            kill = run(_adb(serial, "emu", "kill"), env=env, stdout=subprocess.DEVNULL,
                       stderr=subprocess.DEVNULL, timeout=20).returncode
        except subprocess.TimeoutExpired:
            kill = "timeout"
        transport, locks = "not-queried", None
        console = data = "not-queried"
        previous = current = None
        while (remaining := deadline - monotonic()) > 0:
            transport = _transport_state(run, env, serial, min(5, remaining))
            locks = _avd_lock_count(env, avd)
            console, data = port_state(int(port)), port_state(int(port) + 1)
            previous, current = current, (transport, locks, console, data)
            remaining = deadline - monotonic()
            if remaining <= 0:
                break
            if transport == "absent" and locks == 0 and console == data == "free":
                break
            sleep(min(1, remaining))
        if remaining <= 0:
            if diagnostics:
                try:
                    _write_shutdown_observation(
                        env, shard, root, avd, observation, kill,
                        _shutdown_poll(*previous) if previous is not None else None,
                        _shutdown_poll(transport, locks, console, data), pidfd=pidfd,
                    )
                except Exception:
                    pass
            raise RuntimeError("KitKat guest shutdown timeout; refusing to launch a second one "
                               "(emu-kill=%s, adb=%s, avd-locks=%s, console-port=%s, adb-port=%s)"
                               % (kill, transport, "unknown" if locks is None else locks, console, data))
    sleep(2)

    log_path = root / "kitkat-os-retry" / (shard + "-attempt2-emulator.log")
    log_path.parent.mkdir(parents=True, exist_ok=True)
    with open(log_path, "wb") as log:
        # The actual shutdown may have spent a different amount than its cap.
        # Recompute now, after old guest closure; spawning cannot reset the
        # computed deadline. Limit each probe to the *remaining* boot window.
        stamp = monotonic()
        deadline = stamp + device_budget.authorize(env, "19", shard, "respawn")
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
        while (remaining := deadline - monotonic()) > 0:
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
                    timeout=min(20, remaining),
                )
            except subprocess.TimeoutExpired:
                state = None
            if monotonic() >= deadline:
                raise RuntimeError("KitKat retry emulator boot timed out")
            if state is not None and state.returncode == 0 and state.stdout.strip() == "1":
                break
            sleep(min(2, max(0, deadline - monotonic())))
        else:
            raise RuntimeError("KitKat retry emulator boot timed out")

        # Match the android-emulator-runner defaults that the fresh guest lost.
        run(
            _adb(serial, "shell", "input", "keyevent", "82"), timeout=10,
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
                _adb(serial, "shell", "settings", "put", "global", setting, "0.0"), timeout=10,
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
        "checking fresh guest admission for the single retry" % (shard, archive),
        flush=True,
    )
    try:
        device_budget.authorize(env, "19", shard, "restart")
        restart_fn(env, shard, base)
        device_budget.authorize(env, "19", shard, "fence")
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

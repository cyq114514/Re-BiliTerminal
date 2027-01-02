"""One Linux hosted device clock. Never infer guest health from a host cutoff."""
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import tempfile
import time


# From first step, not each emulator launch. Within the 38 minute envelope
# allow 2 minutes for teardown and 2 for pre-step skew and artifact upload.
WORK_SECONDS = 34 * 60
BOOT_SECONDS = 900
# Pinned Indexed preflight: twelve 10s probes, root + wait (45s),
# at most one transport recovery (45s), guard 10+10+50+5s, 15s slack.
FENCE_SECONDS = 300
SHUTDOWN_SECONDS = 120
SETUP_SECONDS = 4 * 10  # API19 keyevent and three animation settings
cancelled = 0
PHASES = set(b"""
STALE_SEEK_RETURNED QUEUE_FINISH_BEFORE QUEUE_FINISH_AFTER QUEUE_STOP_BEFORE QUEUE_STOP_AFTER
QUEUE_FIXTURE_DELETE_BEFORE QUEUE_FIXTURE_DELETE_AFTER COVER_BEFORE COVER_QUEUE_STARTED
COVER_LEASE_PIN_RETURNED COVER_START_ACTIVITY_ENTER COVER_START_ACTIVITY_RETURNED WATCH_VIEWPORT_RETURNED
COVER_ROUND_PAGE_READY COVER_ROUND_MOTION_RETURNED COVER_ROUND_DISPOSE_RETURNED COVER_SQUARE_MOTION_RETURNED
COVER_CLEANUP_RETURNED COVER_AFTER WRAPPED_BEFORE WRAPPED_NATIVE_READY WRAPPED_PAGE_READY WRAPPED_AFTER
""".split())


STACK = rb"(?:NA|BINDER|ACTIVITY_WAIT|START|STATUS|POLL|IJK|PLAYER|LAUNCH|UNKNOWN)"
_LEASE = (rb" mono=[0-9]{1,19} pid=[1-9][0-9]{0,9} intent=-?[0-9]{1,10} native=-?[0-9]{1,10}"
          rb" queue=[0-9]{1,19} generation=[0-9]{1,10}")
_EDGES = rb"launch=(?:BOUND|ENTER_SEND|ENTER_SENT|CALL|RETURN|EXIT_SEND|EXIT_SENT|STATUS_ERROR)"
_LIFE = rb"(?:NONE|CREATED|STARTED|RESUMED|PAUSED|STOPPED|DESTROYED|MULTIPLE|UNAVAILABLE)"
# Accept existing fixed records unchanged. Additional fields only on real CALL samples.
LAUNCH = re.compile(_EDGES + _LEASE + rb" runner=" + STACK + rb" main=" + STACK
                    + rb"|launch=CALL" + _LEASE + rb" runner=(?!NA )" + STACK
                    + rb" main=(?!NA )" + STACK + rb" life=" + _LIFE + rb" idle=(?:YES|NO|UNAVAILABLE)")


def cancel(signum, _frame):
    global cancelled
    cancelled = signum


def bounded(command, deadline, *, env=None, stdout=None, diagnostic=False):
    """Keep the leader unreaped until the last group signal (no PGID reuse)."""
    if time.monotonic() >= deadline:
        return 124
    if cancelled and not diagnostic:
        return 128 + cancelled
    child = subprocess.Popen(command, start_new_session=True, env=env, stdout=stdout,
                             stderr=subprocess.DEVNULL if diagnostic else None)
    try:
        while True:
            if cancelled and not diagnostic:
                return 128 + cancelled
            if time.monotonic() >= deadline:
                return 124
            result = os.waitid(os.P_PID, child.pid, os.WEXITED | os.WNOWAIT | os.WNOHANG)
            if result:
                if time.monotonic() >= deadline:
                    return 124
                return result.si_status if result.si_code == os.CLD_EXITED else 128 + result.si_status
            time.sleep(.05)
    finally:
        # Also collect drainer descendants when the leader has already exited.
        os.killpg(child.pid, signal.SIGTERM)
        if not os.waitid(os.P_PID, child.pid, os.WEXITED | os.WNOWAIT | os.WNOHANG):
            time.sleep(2 if diagnostic else 5)
        os.killpg(child.pid, signal.SIGKILL)
        child.wait(timeout=2)


# Recovery can itself change animation behaviour. Bracket the existing write
# on the guest's boot clock, in the same shell. /proc/uptime truncates to
# centiseconds. An overlapping bucket cannot establish ordering or causation.
RESTORE_CLOCK = (
    'before=; after=; read -r before rest </proc/uptime || before=; '
    'settings put global animator_duration_scale 0.0; rc=$?; '
    'read -r after rest </proc/uptime || after=; '
    'printf "%s %s\n" "$before" "$after"; exit "$rc"'
)


def restore_clock(raw, rc):
    match = re.fullmatch(rb"([0-9]{1,10})\.([0-9]{2}) ([0-9]{1,10})\.([0-9]{2})\r?\n", raw)
    if not rc and match:
        before = int(match[1] + match[2])
        after = int(match[3] + match[4])
        if 0 < before <= after:
            return f"guest_before_cs={before} guest_after_cs={after}"
    return "guest_clock=UNKNOWN"


def recover(state, api, out):
    adb = ["adb", "-s", "emulator-5554"]
    if (state / "restore").exists():
        raw = None
        if api == "28" and (state / "animation").exists():
            try:
                raw = tempfile.TemporaryFile(dir=state)
            except OSError:
                pass  # Still restore, without the clock.
        args = [RESTORE_CLOCK] if raw else ["settings", "put", "global", "animator_duration_scale", "0.0"]
        start = time.monotonic_ns()
        try:
            rc = bounded(adb + ["shell", *args], time.monotonic() + 10,
                         stdout=raw or subprocess.DEVNULL, diagnostic=True)
            end = time.monotonic_ns()
            print(f"AU_HOST restore rc={rc}", flush=True)
            if raw:
                try:
                    raw.seek(0)
                    hint = restore_clock(raw.read(64), rc)
                except OSError:
                    hint = "guest_clock=UNKNOWN"
                print(f"AU_HOST restore_window start_ns={start} end_ns={end} {hint}", flush=True)
        finally:
            if raw:
                raw.close()
    if api == "28" and (state / "animation").exists():
        # No unfiltered logcat in the artifact or console, even on partial read.
        with tempfile.TemporaryFile(dir=state) as raw:
            rc = bounded(adb + ["logcat", "-d", "-t", "64", "-v", "raw", "-s", "AU-Phase:I"],
                         time.monotonic() + 10, stdout=raw, diagnostic=True)
            print(f"AU_HOST phases rc={rc}", flush=True)
            raw.seek(0)
            with (out / "animation-phases.txt").open("xb") as dest:
                for line in raw.read(65536).split(b"\n")[:-1]:
                    match = re.fullmatch(rb"phase=([A-Z_]+) mono=[0-9]{1,19}", line)
                    if (match and match[1] in PHASES) or LAUNCH.fullmatch(line):
                        dest.write(line + b"\n")


def job_start(env, api):
    start = env.get("DASH_START_NS", "")
    sha = env.get("GITHUB_SHA", "")
    run = env.get("GITHUB_RUN_ID", "")
    attempt = env.get("GITHUB_RUN_ATTEMPT", "")
    if (api not in ("19", "21", "28") or env.get("GITHUB_JOB") != "device"
            or not re.fullmatch("[1-9][0-9]{0,18}", start)
            or not re.fullmatch("[0-9a-f]{40}", sha) or sha == "0"*40
            or not re.fullmatch("[1-9][0-9]{0,19}", run)
            or not re.fullmatch("[1-9][0-9]{0,9}", attempt)
            or env.get("DASH_ANCHOR") != f"device:{api}:{sha}:{run}:{attempt}:{start}"
            or int(start) > time.monotonic_ns()):
        raise ValueError("missing or invalid DASH clock binding")
    return int(start)


def authorize(env, api, shard, phase="launch"):
    """Integer boot allowance; never charge a maximum boot as a required minimum.

    Runner v2 accepts this many seconds as a polling allowance. SDK/AVD setup
    and individual adb calls in that action are NOT subject to our worker timer.
    Recheck at fence entry; the post-fence worker enforces the original cutoff.
    """
    if shard not in ("au", "core") or phase not in ("launch", "restart", "respawn", "fence"):
        raise ValueError("unknown shard or phase")
    extra = {"launch": 0, "restart": SHUTDOWN_SECONDS + 2 + SETUP_SECONDS,
             "respawn": SETUP_SECONDS, "fence": 0}[phase]
    try:
        start = job_start(env, api)
        if (phase in ("restart", "respawn") and api != "19" or
                phase != "launch" and env.get("ANDROID_SERIAL") !=
                ("emulator-5554" if shard == "au" else "emulator-5556")):
            raise ValueError("wrong guest")
    except ValueError:
        print(f"DASH_HOST {phase} shard={shard} NOT_RUN invalid_identity_or_clock", flush=True)
        raise
    now = time.monotonic_ns()
    remaining = start + WORK_SECONDS * 10**9 - now
    reserve = FENCE_SECONDS + extra
    # At fence entry the boot is already finished. At launch/restart the
    # integer input must be strictly positive, otherwise the guest is NOT_RUN.
    seconds = min(BOOT_SECONDS, remaining // 10**9 - reserve)
    admitted = seconds >= (0 if phase == "fence" else 1)
    print(f"DASH_HOST {phase} shard={shard} api={api} start_ns={start} now_ns={now} "
          f"reserve_s={reserve} remaining_ns={remaining} "
          f"boot_s={max(0, seconds) if phase != 'fence' else 0} "
          f"decision={'ADMIT' if admitted else 'NOT_RUN'}", flush=True)
    if not admitted:
        raise RuntimeError("insufficient shared launch/fence budget")
    return seconds


def main(script, api, debug, tests, shard):
    for sig in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
        signal.signal(sig, cancel)
    start = job_start(os.environ, api)
    serial = "emulator-5554" if shard == "au" else "emulator-5556"
    if os.environ.get("ANDROID_SERIAL") != serial:
        raise ValueError("missing or invalid DASH job clock or guest serial")
    deadline = start / 1e9 + WORK_SECONDS
    out = Path(os.environ.get("DASH_REWRITE_OUTPUT", "dash-core-qa-device")) / shard
    with tempfile.TemporaryDirectory() as folder:
        state = Path(folder)
        print(f"DASH_HOST enter api={api} shard={shard} remaining={deadline-time.monotonic():.3f}", flush=True)
        rc = bounded(["bash", "-c", 'source "$@"', "dash-worker", script, api, debug, tests, shard],
                     deadline, env=dict(os.environ, DASH_STATE=folder, TMPDIR=folder))
        print(f"DASH_HOST returned api={api} shard={shard} rc={rc} mono_ns={time.monotonic_ns()}", flush=True)
        if rc and shard == "au":
            exhausted = time.monotonic() >= deadline
            if exhausted:
                # No job time for another guest. CORE remains NOT_RUN and
                # the unchanged joint success/success check must fail.
                print("DASH_HOST exhausted CORE=NOT_RUN cause=UNKNOWN", flush=True)
                try:
                    with open(os.environ["GITHUB_ENV"], "a") as dest:
                        print("DASH_AU_EXHAUSTED=true", file=dest)
                except (KeyError, OSError):
                    print("DASH_HOST exhaustion handoff unavailable", flush=True)
            try:
                recover(state, api, out)
                if (state / "animation").exists():
                    with (out / "animation-host.txt").open("a") as dest:
                        print(f"AU_HOST worker rc={rc} exhausted={exhausted} mono_ns={time.monotonic_ns()}", file=dest)
            except (OSError, subprocess.TimeoutExpired):
                print("AU_HOST diagnostic incomplete", flush=True)
        return rc or (128 + cancelled if cancelled else 0)


if __name__ == "__main__":
    if sys.argv[1:2] in (["launch"], ["fence"]):
        try:
            phase, api, shard = sys.argv[1:]
            seconds = authorize(os.environ, api, shard, phase)
            if phase == "launch":
                # A finite locally calculated integer only; no guest text flows
                # into the action input, and no output is written for rejection.
                with open(os.environ["GITHUB_OUTPUT"], "a") as output:
                    print(f"boot_seconds={seconds}", file=output)
        except (RuntimeError, ValueError):
            sys.exit(1)
    else:
        sys.exit(main(*sys.argv[1:]))

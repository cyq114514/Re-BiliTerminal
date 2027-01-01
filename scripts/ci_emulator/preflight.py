#!/usr/bin/env python3
"""Pre-install contract for a disposable GitHub-hosted Android guest.

No APK, user/storage permissions, settings, network, or screen are modified.
Only the existing root transition for the subsequent offline fence is permitted.
"""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

SERIAL = re.compile(r"emulator-[0-9]{4,5}\Z")
PACKAGE = re.compile(r"package:[A-Za-z_][A-Za-z0-9_.]*\Z")
RELOC = re.compile(r"WARNING: linker: /?[A-Za-z0-9_./-]+ has text relocations\. This is wasting memory and is a security risk\. Please fix\.")
EXIT_MARK = "REBILI_PREFLIGHT_EXIT="
TRANSIENT = {
    ("get-state", "error: device offline"): "ADB_OFFLINE",
    ("root", "adb: unable to connect for root: closed"): "ADB_ROOT_TRANSPORT_CLOSED",
}
APP_PREFIX = "package:com.RobinNotBad.BiliClient"
ABI_VALUES = frozenset({"x86", "x86_64", "armeabi-v7a", "arm64-v8a"})
STANDARD_UI_IDS = frozenset({"round-watch", "small-phone", "standard-phone", "square-watch"})
STANDARD_UI_KEYS = ("UI_DEVICE_ID", "UI_ARCH", "UI_API", "UI_PROFILE", "UI_AVD",
                    "UI_TARGET", "UI_LABEL", "UI_ROUND", "UI_SHAPE")


class Failure(Exception):
    def __init__(self, category, phase, code=None):
        self.category, self.phase, self.code = category, phase, code


def lines(raw):
    text = re.sub(r"\r{1,2}\n", "\n", raw.decode("ascii"))
    if "\r" in text or any(ord(c) < 32 and c != "\n" for c in text):
        raise ValueError("invalid terminal characters")
    return text.rstrip("\n").split("\n")


def scalar(raw):
    data = lines(raw)
    if len(data) != 1:
        raise ValueError("ambiguous scalar")
    return data[0]


def guest_receipt(raw, marker=EXIT_MARK):
    # shell-v1 (API19) can return local success even on a failing guest command.
    # Accept only the exact terminal remote exit witness and the same narrowly
    # anchored linker warning; never strip arbitrary diagnostics.
    result = lines(raw)
    if (not result or result[-1] != marker + "0"
            or any(x.startswith(marker) for x in result[:-1])):
        raise ValueError("missing or conflicting remote success witness")
    messages = result[:-1]
    clean = [x for x in messages if not RELOC.fullmatch(x)]
    return clean, len(messages) - len(clean)


def guest_lines(raw):
    return guest_receipt(raw)[0]


class InventoryFailure(Exception):
    def __init__(self, category):
        self.category = category


def inspect_inventory(raw, marker=EXIT_MARK):
    """Same strict clean-package contract before boot retry and guest isolation.

    Return only fixed counts for diagnosis, never package names or raw output.
    """
    try:
        packages, relocation_count = guest_receipt(raw, marker)
    except (UnicodeError, ValueError):
        raise InventoryFailure("INVALID_REMOTE_TERMINAL") from None
    if (not packages or not all(PACKAGE.fullmatch(x) for x in packages)
            or len(packages) != len(set(packages)) or "package:android" not in packages):
        raise InventoryFailure("INVALID_PACKAGE_LIST")
    if any(x == APP_PREFIX or x.startswith(APP_PREFIX + ".") for x in packages):
        raise InventoryFailure("APP_ALREADY_PRESENT")
    return {"package_count": len(packages), "relocation_count": relocation_count}


def expected_api(env):
    known = {env[key] for key in ("CI_EXPECTED_API", "UI_API", "TEST_API", "API") if env.get(key)}
    if len(known) != 1 or not re.fullmatch(r"[1-9][0-9]", next(iter(known))):
        raise Failure("CANDIDATE_OR_CONFIGURATION", "expected-api")
    return next(iter(known))


def workflow_lane(env):
    """Bind the two current CI device callers using the actual Actions job ID."""
    workflow, sep, ref = env.get("GITHUB_WORKFLOW_REF", "").partition("@")
    repo, job = env.get("GITHUB_REPOSITORY", ""), env.get("GITHUB_JOB", "")
    if not (repo and sep and ref):
        return "unknown"
    if workflow == repo + "/.github/workflows/ci.yml":
        return {"ui-smoke": "standard", "cache-pilot": "cache"}.get(job, "ci-other")
    if (workflow == repo + "/.github/workflows/watch-acceptance.yml" and job == "device"
            and env.get("UI_ACCEPTANCE_RUN") == "true"):
        return "watch"
    return "other"


def standard_abi_matches(env, expected):
    return (env.get("UI_DEVICE_ID") in STANDARD_UI_IDS and expected in ABI_VALUES
            and env.get("UI_ARCH") == expected)


def preflight(env, receipt, run=subprocess.run, sleep=time.sleep):
    if env.get("GITHUB_ACTIONS") != "true" or env.get("RUNNER_ENVIRONMENT") != "github-hosted":
        raise Failure("DEVICE_IDENTITY", "runner")
    if env.get("CI_PREFLIGHT_ATTEMPT", "1") not in ("1", "2"):
        raise Failure("CANDIDATE_OR_CONFIGURATION", "attempt")
    want_api = expected_api(env)
    receipt["expected_api"] = want_api
    receipt["observed_api"] = None
    want_abi = env.get("CI_EXPECTED_ABI", "")
    lane = workflow_lane(env)
    ui_marked = any(env.get(key) for key in STANDARD_UI_KEYS)
    # Only Standard is migrated here. Its configured ABI must bind both the
    # actual job and matrix before any ADB command, even when a pin is absent.
    # The existing cache-pilot, separate Watch and KitKat paths retain their
    # prior ABI/receipt semantics. Do not interpret an ambiguous CI job as one
    # of those old paths (or let a Standard job disguise itself as the cache).
    if ((want_abi and want_abi not in ABI_VALUES)
            or (lane == "standard" and not standard_abi_matches(env, want_abi))
            or lane == "ci-other" or (lane == "cache" and ui_marked)
            or (lane == "unknown" and ui_marked)
            or (env.get("GITHUB_JOB") == "ui-smoke" and lane != "standard")):
        raise Failure("CANDIDATE_OR_CONFIGURATION", "expected-abi")
    receipt["expected_abi"] = want_abi or None
    receipt["observed_abi"] = None
    selection = env.get("ANDROID_SERIAL", "")
    if selection and not SERIAL.fullmatch(selection):
        raise Failure("DEVICE_IDENTITY", "serial")
    receipt["serial"] = selection or None
    receipt["retries"] = []
    serial = selection

    def adb(phase, *args, pinned=True, budget=10):
        cmd = ["adb"]
        if pinned:
            cmd += ["-s", serial]
        cmd += list(args)
        try:
            proc = run(cmd, env=env, capture_output=True, timeout=budget, check=False)
        except subprocess.TimeoutExpired:
            raise Failure("INFRASTRUCTURE_TRANSPORT_UNVERIFIED", phase, 124) from None
        except OSError:
            raise Failure("INFRASTRUCTURE_SETUP", phase) from None
        if proc.returncode != 0:
            raw = proc.stderr or proc.stdout
            try:
                signal = scalar(raw)
            except (UnicodeError, ValueError):
                signal = ""
            # Only two exact, operation-bound, positively identified transients.
            # One retry TOTAL across preflight, with the original safe signal kept.
            reason = TRANSIENT.get((phase, signal))
            if (reason is not None and not receipt["retries"] and pinned
                    and env.get("CI_PREFLIGHT_ATTEMPT", "1") == "1"):
                receipt["retries"].append({"attempt": 1, "phase": phase, "first_rc": proc.returncode,
                                          "first_signal": signal, "reason": reason})
                print(f"::notice::{reason} attempt=1 max_attempts=2; device checks NOT_RUN", file=sys.stderr)
                sleep(1)
                if phase == "root":
                    adb("root-wait", "wait-for-device", budget=30)
                try:
                    second = run(cmd, env=env, capture_output=True, timeout=budget, check=False)
                except (OSError, subprocess.TimeoutExpired):
                    receipt["retries"][-1]["second_rc"] = None
                    raise Failure("INFRASTRUCTURE_TRANSPORT_CONFIRMED", phase) from None
                receipt["retries"][-1]["second_rc"] = second.returncode
                if second.returncode == 0:
                    return second.stdout
                print(f"::error::{reason} attempt=2 max_attempts=2; refusing to install/launch", file=sys.stderr)
            elif reason and receipt["retries"]:
                # Preserve only the allowlisted terminal signal when get-state
                # already consumed the budget before a distinct root failure.
                receipt["blocked_signal"] = signal
            raise Failure("INFRASTRUCTURE_TRANSPORT_CONFIRMED" if reason else
                          "INFRASTRUCTURE_TRANSPORT_UNVERIFIED", phase, proc.returncode)
        return proc.stdout

    def single(phase, raw):
        try:
            return scalar(raw)
        except (UnicodeError, ValueError):
            raise Failure("DEVICE_IDENTITY", phase) from None

    def guest(phase, command):
        # All commands below are fixed constants; no guest input is interpolated.
        raw = adb(phase, "shell", command + "; echo " + EXIT_MARK + "$?")
        try:
            return guest_lines(raw)
        except (ValueError, UnicodeError):
            raise Failure("DEVICE_EVIDENCE_UNVERIFIED", phase) from None

    if not serial:
        serial = single("serial", adb("serial", "get-serialno", pinned=False))
    if not SERIAL.fullmatch(serial):
        raise Failure("DEVICE_IDENTITY", "serial")
    receipt["serial"] = serial
    if single("get-state", adb("get-state", "get-state")) != "device":
        raise Failure("INFRASTRUCTURE_TRANSPORT_UNVERIFIED", "get-state")
    if single("serial", adb("serial", "get-serialno")) != serial:
        raise Failure("DEVICE_IDENTITY", "serial")
    if (guest("qemu", "getprop ro.kernel.qemu") != ["1"]
            and guest("qemu", "getprop ro.boot.qemu") != ["1"]):
        raise Failure("DEVICE_IDENTITY", "qemu")
    boot = guest("boot", "getprop sys.boot_completed")
    if boot != ["1"]:
        raise Failure("INFRASTRUCTURE_BOOT_UNVERIFIED", "boot")
    api = guest("sdk", "getprop ro.build.version.sdk")
    if len(api) != 1 or not re.fullmatch(r"[1-9][0-9]", api[0]):
        raise Failure("DEVICE_IDENTITY", "sdk")
    receipt["observed_api"] = api[0]
    if api != [want_api]:
        raise Failure("DEVICE_IDENTITY", "sdk")
    if want_abi:
        abi = guest("abi", "getprop ro.product.cpu.abi")
        if abi != [want_abi]:
            raise Failure("DEVICE_IDENTITY", "abi")
        receipt["observed_abi"] = want_abi
    raw_packages = adb("packages", "shell", "pm list packages; echo " + EXIT_MARK + "$?")
    try:
        inspect_inventory(raw_packages)
    except InventoryFailure as exc:
        raise Failure("DEVICE_NOT_CLEAN" if exc.category == "APP_ALREADY_PRESENT"
                      else "DEVICE_EVIDENCE_UNVERIFIED", "packages") from None
    # Root is already required by the existing dual-stack fence. Never do this
    # on an unknown device or after an APK was installed.
    adb("root", "root", budget=15)
    adb("root-wait", "wait-for-device", budget=30)
    if single("serial", adb("serial", "get-serialno")) != serial:
        raise Failure("DEVICE_IDENTITY", "after-root")
    if (guest("after-root-qemu", "getprop ro.kernel.qemu") != ["1"]
            and guest("after-root-qemu", "getprop ro.boot.qemu") != ["1"]):
        raise Failure("DEVICE_IDENTITY", "after-root-qemu")
    if guest("after-root-sdk", "getprop ro.build.version.sdk") != api:
        raise Failure("DEVICE_IDENTITY", "after-root-sdk")
    if want_abi and guest("after-root-abi", "getprop ro.product.cpu.abi") != [want_abi]:
        raise Failure("DEVICE_IDENTITY", "after-root-abi")
    uid = guest("root-id", "id")
    if len(uid) != 1 or not re.match(r"uid=0\(root\)(?: |$)", uid[0]):
        raise Failure("INFRASTRUCTURE_ISOLATION_UNVERIFIED", "root-id")
    return serial


def destination(env, receipt, mode):
    serial = receipt.get("serial") or "unknown"
    attempt = env.get("CI_PREFLIGHT_ATTEMPT", "1")
    if attempt not in ("1", "2"):
        raise Failure("CANDIDATE_OR_CONFIGURATION", "attempt")
    stem = f"emulator-preflight-{serial}-attempt{attempt}.json"
    if env.get("CI_PREFLIGHT_DIR"):
        return Path(env["CI_PREFLIGHT_DIR"]) / stem
    if mode == "dash-fixture":
        return Path(env.get("DASH_REWRITE_OUTPUT", "dash-core-qa-device")) / stem
    if env.get("UI_REPORT_DIR"):
        return Path(env["UI_REPORT_DIR"]) / stem
    if env.get("CI_PHASE_FILE") and Path("legacy-evidence").is_dir():
        return Path("legacy-evidence") / stem
    if env.get("RUNNER_TEMP"):
        prefix = "short-result-" if env.get("TEST_API") else ""
        return Path(env["RUNNER_TEMP"]) / (prefix + stem)
    return None


# Categories describe only the actual preflight command, not product behavior.
GUEST_PHASES = frozenset({"qemu", "boot", "sdk", "abi", "packages", "root-id",
                          "after-root-qemu", "after-root-sdk", "after-root-abi"})
ADB_PHASES = GUEST_PHASES | {"serial", "get-state", "root", "root-wait"}
PHASES_FOR_CATEGORY = {
    "CANDIDATE_OR_CONFIGURATION": {"expected-api", "expected-abi", "mode", "attempt"},
    "DEVICE_IDENTITY": {"runner", "serial", "qemu", "sdk", "after-root",
                        "after-root-qemu", "after-root-sdk", "abi", "after-root-abi", "get-state"},
    "DEVICE_NOT_CLEAN": {"packages"},
    "DEVICE_EVIDENCE_UNVERIFIED": GUEST_PHASES,
    "INFRASTRUCTURE_SETUP": ADB_PHASES,
    "INFRASTRUCTURE_TRANSPORT_UNVERIFIED": ADB_PHASES,
    "INFRASTRUCTURE_TRANSPORT_CONFIRMED": {"get-state", "root"},
    "INFRASTRUCTURE_BOOT_UNVERIFIED": {"boot"},
    "INFRASTRUCTURE_ISOLATION_UNVERIFIED": {"root-id"},
}


FAILURE_FIELDS = frozenset({
    "schema", "preflight_only", "device_checks", "merge_authorized", "retries", "serial",
    "expected_api", "observed_api", "expected_abi", "observed_abi", "preflight_attempt",
    "sha", "run", "run_attempt", "preflight", "category", "phase", "rc",
})
RETRY_FIELDS = frozenset({"attempt", "phase", "first_rc", "first_signal", "reason"})
POST_ROOT = {"root-wait", "after-root", "after-root-qemu", "after-root-sdk", "after-root-abi", "root-id"}


def failed_rc(value):
    return type(value) is int and -64 <= value <= 255 and value != 0


def valid_failure(r, api, abi):
    """Mirror the producer's ordered observations and its single retry budget."""
    phase, category = r["phase"], r["category"]
    confirmed = category == "INFRASTRUCTURE_TRANSPORT_CONFIRMED"
    transport = category == "INFRASTRUCTURE_TRANSPORT_UNVERIFIED"
    # Only a second transient at root can exhaust a prior get-state retry.
    exhausted = confirmed and phase == "root" and "blocked_signal" in r
    if set(r) != (FAILURE_FIELDS | {"blocked_signal"} if exhausted else FAILURE_FIELDS):
        return False
    rc, retries = r["rc"], r["retries"]
    if (not isinstance(retries, list) or len(retries) > 1
            or abi not in (None, "x86", "x86_64", "armeabi-v7a", "arm64-v8a")
            or r["expected_abi"] != abi or (phase in {"abi", "after-root-abi"} and abi is None)):
        return False
    # Before selection the producer has no pinned serial, so such a receipt
    # cannot match the current invocation's named file.
    if phase not in ADB_PHASES | {"after-root"}:
        return False
    observed = r["observed_api"]
    # Both pinned serial reads share the same phase name.
    after_root = phase in POST_ROOT or (phase == "serial" and observed is not None)
    if after_root or phase in {"abi", "packages", "root"}:
        if observed != api:
            return False
    elif observed is not None:
        if not (phase == "sdk" and category == "DEVICE_IDENTITY" and observed != api
                and isinstance(observed, str) and re.fullmatch(r"[1-9][0-9]", observed)):
            return False
    if r["observed_abi"] != (abi if after_root or phase in {"packages", "root"} else None):
        return False
    if transport:
        # A successful get-state command can still return a non-device state.
        if not failed_rc(rc) and not (phase == "get-state" and rc is None):
            return False
    elif not confirmed and rc is not None:
        return False
    if not retries:
        return not confirmed
    event = retries[0]
    if not isinstance(event, dict) or not RETRY_FIELDS <= event.keys():
        return False
    origin = event["phase"]
    reason = TRANSIENT.get((origin, event["first_signal"]))
    if (reason is None or event["reason"] != reason or not failed_rc(event["first_rc"])
            or type(event["attempt"]) is not int or event["attempt"] != 1):
        return False
    if "second_rc" not in event:
        # root's intermediate wait can fail before the second command starts.
        return set(event) == RETRY_FIELDS and origin == "root" and phase == "root-wait"
    if set(event) != RETRY_FIELDS | {"second_rc"}:
        return False
    second = event["second_rc"]
    if second is None or failed_rc(second):
        # The producer records the first command's rc on repeated failure and
        # null on an exception during the second command.
        return (confirmed and not exhausted and phase == origin
                and (rc is None if second is None else failed_rc(rc) and rc == event["first_rc"]))
    if type(second) is not int or second != 0:
        return False
    if confirmed:
        return (exhausted and origin == "get-state" and failed_rc(rc)
                and (phase, r["blocked_signal"]) in TRANSIENT)
    if origin == "root":
        return after_root
    return phase != "get-state" or (rc is None and (transport or category == "DEVICE_IDENTITY"))


def failure_receipt(folder, *, sha, run, run_attempt, serial, api, expected_abi=None):
    """Require an exact current invocation; emit only reconstructed fixed values."""
    if (not isinstance(sha, str) or not re.fullmatch(r"[0-9a-f]{40}", sha)
            or not isinstance(run, str) or not re.fullmatch(r"[1-9][0-9]{0,19}", run)
            or not isinstance(run_attempt, str) or not re.fullmatch(r"[1-9][0-9]{0,9}", run_attempt)
            or not isinstance(serial, str) or not SERIAL.fullmatch(serial)
            or not isinstance(api, str) or not re.fullmatch(r"[1-9][0-9]", api)):
        return None
    directory = Path(folder)
    expected = directory / f"emulator-preflight-{serial}-attempt1.json"
    try:
        if (list(directory.glob("emulator-preflight-*-attempt*.json")) != [expected]
                or expected.is_symlink() or not expected.is_file()):
            return None
        with expected.open("rb") as fp:
            raw = fp.read(16385)
        if len(raw) > 16384:
            return None
        def unique(pairs):
            output = {}
            for key, value in pairs:
                if key in output:
                    raise ValueError("duplicate receipt key")
                output[key] = value
            return output
        r = json.loads(raw, object_pairs_hook=unique)
        if (not isinstance(r, dict) or type(r.get("schema")) is not int or r["schema"] != 1
                or r.get("preflight_only") is not True or r.get("preflight") != "FAILURE"
                or r.get("device_checks") != "NOT_RUN" or r.get("merge_authorized") is not False
                or r.get("sha") != sha or r.get("run") != run or r.get("run_attempt") != run_attempt
                or r.get("serial") != serial or r.get("expected_api") != api
                or r.get("preflight_attempt") != "1"
                or not isinstance(r.get("category"), str) or not isinstance(r.get("phase"), str)
                or r["phase"] not in PHASES_FOR_CATEGORY.get(r["category"], set())
                or not valid_failure(r, api, expected_abi)):
            return None
        return {"classification": r["category"], "phase": r["phase"],
                "device_checks": "NOT_RUN", "automatic_test_retry": False}
    except (OSError, UnicodeError, ValueError, TypeError, RecursionError):
        return None


def main():
    env = os.environ
    receipt = {"schema": 1, "preflight_only": True, "device_checks": "NOT_RUN",
               "merge_authorized": False, "retries": [], "serial": None,
               "expected_api": None, "observed_api": None,
               "preflight_attempt": env.get("CI_PREFLIGHT_ATTEMPT", "1")
               if env.get("CI_PREFLIGHT_ATTEMPT", "1") in ("1", "2") else None}
    for key, attr, pat in (("sha", "GITHUB_SHA", r"[0-9a-f]{40}"),
                           ("run", "GITHUB_RUN_ID", r"[1-9][0-9]{0,19}"),
                           ("run_attempt", "GITHUB_RUN_ATTEMPT", r"[1-9][0-9]{0,9}")):
        value = env.get(attr, "")
        receipt[key] = value if re.fullmatch(pat, value) else None
    mode = sys.argv[1] if len(sys.argv) == 2 else "offline"
    try:
        if mode not in ("offline", "dash-fixture") or len(sys.argv) > 2:
            raise Failure("CANDIDATE_OR_CONFIGURATION", "mode")
        serial = preflight(env, receipt)
        receipt.update(preflight="READY_FOR_FENCE", category="NONE", phase="complete", rc=0)
    except Failure as err:
        receipt.update(preflight="FAILURE", category=err.category, phase=err.phase, rc=err.code)
        serial = None
    # Never echo guest output, package names, filesystem paths, or tokens.
    # The receipt is write-once per guest/shard/attempt; stale evidence fails.
    if env.get("GITHUB_ACTIONS") == "true" and env.get("RUNNER_ENVIRONMENT") == "github-hosted":
        try:
            dest = destination(env, receipt, mode)
            if dest:
                dest.parent.mkdir(parents=True, exist_ok=True)
                with dest.open("x", encoding="utf-8") as fp:
                    fp.write(json.dumps(receipt, indent=2) + "\n")
        except (OSError, Failure):
            print("::error::preflight receipt unavailable; refusing to install/launch", file=sys.stderr)
            return 1
    print("CI_EMULATOR_PREFLIGHT " + json.dumps(receipt, sort_keys=True), file=sys.stderr)
    if not serial:
        print("::error::emulator preflight failed; refusing to install/launch", file=sys.stderr)
        return 1
    print(serial)
    return 0


if __name__ == "__main__":
    sys.exit(main())

"""Fixture-only API19 geometry and narrowly scoped OS diagnostics. No dialog is dismissed."""
import json
from pathlib import Path
import re
import subprocess
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ci_emulator.preflight import InventoryFailure, inspect_inventory

STAGES = {"au-boot", "core-boot", "pre-square", "post-square", "pre-round", "post-round", "au-end", "core-end", "core-failure"}
PROCESS = "android.process.acore"
FOCUS = re.compile(r"^\s*mCurrentFocus=Window\{[0-9a-fA-F]+ (?:u\d+ )?Application Error: android\.process\.acore\}\s*$")
LOG = re.compile(r"^E/AndroidRuntime\(\s*(\d+)\):\s?(.*)$")
PROC = re.compile(r"^Process: android\.process\.acore, PID: (\d+)$")
EXCEPTION = re.compile(r"^(?:Caused by: )?((?:java|android|com\.android)\.[\w.$]+(?:Exception|Error))(?::.*)?$")
FRAME = re.compile(r"^\s*at ((?:java|android|com\.android)\.[\w.$<>]+)\(")

def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=15, stderr=subprocess.DEVNULL).decode("utf8", "replace")

def metric(raw, name):
    # A malformed output/duplicate value must not pass just because a substring matches.
    parts = {}
    # Old adb shell-v1 may translate a CRLF to CRCRLF. Normalize terminators only;
    # reject other CRs (including in a numeric token) or unexpected interior lines.
    raw = re.sub(r"\r{1,2}\n", "\n", raw)
    if "\r" in raw:
        raise ValueError("invalid wm " + name + " line ending")
    for line in raw.rstrip("\n").split("\n"):
        if line.startswith("WARNING: linker:"): # API19's usual Dalvik text-relocation notice
            continue
        m = re.fullmatch(r"(Physical|Override) " + name + ": ([0-9]+(?:x[0-9]+)?)", line)
        if not m or m[1] in parts:
            raise ValueError("invalid wm " + name)
        parts[m[1]] = m[2]
    if "Physical" not in parts:
        raise ValueError("missing physical " + name)
    return parts

def geometry(run=adb):
    return (metric(run("shell", "wm", "size"), "size"), metric(run("shell", "wm", "density"), "density"))

def check_geometry(g, core=False):
    size, density = g
    if size != {"Physical": "320x640" if core else "240x240"} or density != {"Physical":"160"}:
        raise ValueError("unexpected KitKat AU geometry")

def os_evidence(window, logs):
    # Match the OS-owned crash identity, not generic focus or arbitrary text. Persist
    # only the acore stack's type and frame names: no messages, arguments or UI contents.
    crash = any(FOCUS.fullmatch(line) for line in window.splitlines())
    found = False
    active = set()
    stack = []
    for line in logs.splitlines():
        m = LOG.fullmatch(line)
        if not m:
            continue
        pid, body = m.groups()
        if body.startswith("FATAL EXCEPTION:") or body.startswith("Process: "):
            active.discard(pid)
        p = PROC.fullmatch(body)
        if p and p[1] == pid:
            found = True
            active.add(pid)
        elif pid in active and len(stack) < 24:
            item = EXCEPTION.fullmatch(body) or FRAME.match(body)
            if item:
                stack.append(item[1])
    return {"os_dialog":crash, "acore_crash":found, "acore_frames":stack}

def email_failure_evidence(window, logs):
    # Collection happens after the failed instrumentation may have finished.
    # Never authorize an acknowledgement/retry or classify a product failure
    # from this historical witness. Do not publish raw WM/logcat/UI data.
    focus=[line for line in window.splitlines() if line.lstrip().startswith("mCurrentFocus=")]
    email_focus=(len(focus)==1 and re.fullmatch(
        r"\s*mCurrentFocus=Window\{[0-9a-fA-F]+ (?:u\d+ )?Application Error: com\.android\.email\}\s*",focus[0]) is not None)
    fatal=set()
    email=set()
    # A process assertion without a preceding same-PID FATAL line is unknown.
    # Numeric values are used for correlation only, not persisted.
    lines=logs.splitlines()
    complete=len(lines)<=16384
    for line in lines[-16384:]:
        if not complete: break
        m=LOG.fullmatch(line)
        if not m: continue
        pid,body=m.groups()
        if body.startswith("FATAL EXCEPTION:"):
            fatal.add(pid)
        elif body.startswith("Process: "):
            p=re.fullmatch(r"Process: com\.android\.email, PID: (\d+)",body)
            if p and p[1]==pid and pid in fatal: email.add(pid)
            fatal.discard(pid)
        if len(fatal)>256 or len(email)>256: complete=False
    return {"schema":1,"scope":"post-failure-only","focus_unique":len(focus)==1,
            "email_focus":email_focus,"log_scan_complete":complete,
            "email_fatal_seen":complete and bool(email),"multiple_fatal_pids":complete and len(email)>1,
            "retry_authorized":False}


def collect(run, command, source):
    # KitKat shell-v1 can report host success even if the guest command failed.
    raw = run("shell", command + "; echo REBILI_EXIT=$?")
    lines = raw.rstrip("\r\n").splitlines()
    if not lines or lines[-1] != "REBILI_EXIT=0":
        raise ValueError("KitKat collection failed: " + source)
    return "\n".join(lines[:-1])

def observe(label, out, run):
    window = collect(run, "dumpsys window windows", "window")
    # dumpsys can print a service error and still exit zero. A transient null
    # focus is valid while activities change, a missing focus field is not.
    if not any(re.fullmatch(r"\s*mCurrentFocus=(?:null|Window\{[0-9a-fA-F]+ .+\})\s*", line)
               for line in window.splitlines()):
        raise ValueError("KitKat collection failed: invalid window dump")
    logs = collect(run, "logcat -d -v brief -s AndroidRuntime:E '*:S'", "logcat")
    result = os_evidence(window, logs)
    (out / ("kitkat-os-" + label + ".json")).write_text(json.dumps(result, sort_keys=True) + "\n")
    if label=="core-failure":
        (out / "kitkat-email-core-failure.json").write_text(
            json.dumps(email_failure_evidence(window,logs),sort_keys=True)+"\n")
    if result["os_dialog"] or result["acore_crash"]:
        print("OS_INFRA_FAILURE: android.process.acore stage=" + label, file=sys.stderr)
        # Retain original AU failure screenshot/logs before failing the runner.
        (out / "kitkat-os-failed.txt").write_text("OS_INFRA_FAILURE: android.process.acore\n")

def main(stage, out, run=adb):
    if stage not in STAGES:
        raise ValueError("invalid stage")
    observe(stage, out, run)
    if stage.endswith(("-boot", "-end")):
        shard = stage.split("-")[0]
        avd = "dash_" + shard + "19"
        # "adb emu avd name" queries the host emulator console, not a user device.
        serial = "emulator-" + ("5554" if shard == "au" else "5556")
        if run("get-serialno").strip() != serial or run("emu", "avd", "name").split() != [avd, "OK"]:
            raise ValueError("wrong KitKat AVD name")
        g = geometry(run)
        evidence = {"avd":avd,"serial":serial,"geometry":g,"stage":stage}
        (out / ("kitkat-geometry-" + stage + ".json")).write_text(json.dumps(evidence) + "\n")
        check_geometry(g, shard == "core")
        if stage.endswith("-boot") and (out / "kitkat-os-failed.txt").exists():
            # Positive boot-only evidence before returning control to APK setup.
            # Do not dismiss dialogs, query contacts data, install, or run any app.
            try:
                raw = run("shell", "pm list packages; echo REBILI_EXIT=$?")
                counts = inspect_inventory(raw.encode("ascii"), "REBILI_EXIT=")
            except UnicodeError:
                print("KITKAT_BOOT_INVENTORY category=INVALID_REMOTE_TERMINAL", file=sys.stderr)
                raise ValueError("API19 infrastructure crash without clean pre-APK inventory") from None
            except InventoryFailure as exc:
                print("KITKAT_BOOT_INVENTORY category=" + exc.category, file=sys.stderr)
                raise ValueError("API19 infrastructure crash without clean pre-APK inventory") from None
            print("KITKAT_BOOT_INVENTORY category=CLEAN package_count=%d relocation_count=%d" %
                  (counts["package_count"], counts["relocation_count"]), file=sys.stderr)
            (out / "kitkat-preapk-os-failed.json").write_text(json.dumps({
                "schema": 1, "serial": serial, "stage": stage, "avd": avd,
                "inventory_clean": True, "device_checks": "NOT_RUN",
            }) + "\n")
            raise ValueError("API19 infrastructure crash during verified pre-APK boot")
    if stage.endswith("-end") and (out / "kitkat-os-failed.txt").exists():
        raise ValueError("API19 infrastructure crash; see scoped OS evidence")

if __name__ == "__main__":
    main(sys.argv[1], Path(sys.argv[2]))

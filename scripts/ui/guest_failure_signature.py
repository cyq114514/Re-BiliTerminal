#!/usr/bin/env python3
"""Fail-closed guest/host failure identity chain and conservative CI 2.1 classifier.

Pure offline verification and classification only:
- Never probes ADB, reads arbitrary logs, modifies tests, or authorizes merges.
- Never echoes raw boot_id strings, log payloads, paths, or process command lines.
- Refuses to promote untrusted logcat boot-shaped hints alone (or same host PID alone)
  to CONFIRMED_GUEST_REBOOT: corroborated guest boot identity is mandatory.
- Enforces the CI 2.1 conservative retry rule: at most one retry, only for confirmed
  infrastructure classes, only when first-failure evidence is preserved and explicitly
  authorized by trusted policy; UNKNOWN and APP_OR_TEST_FAILURE are never retry-eligible.
"""
import json
import os
import re
import stat
import sys

SCHEMA = 1
MAX_INPUT_BYTES = 65536
SERIAL_RE = re.compile(r"emulator-[0-9]{4,5}\Z")
API_RE = re.compile(r"[1-9][0-9]\Z")
UUID4_RE = re.compile(
    r"[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\Z"
)
RO_SERIAL_RE = re.compile(r"[A-Za-z0-9_.-]{1,64}\Z")
ABI_VALUES = frozenset({"x86", "x86_64", "armeabi-v7a", "arm64-v8a"})
ADB_STATES = frozenset({"device", "offline", "missing", "unknown"})
RUNNER_TERMINALS = frozenset({
    "NONE_REPORTED",
    "PROCESS_CRASH_SIGNATURE",
    "RUNNER_END_REPORTED",
    "ADB_OFFLINE_SIGNATURE",
    "ADB_MISSING_SIGNATURE",
    "ADB_CLOSED_SIGNATURE",
    "SYSTEM_CRASH_ABORT",
    "UNKNOWN",
})
TRANSPORT_TERMINALS = frozenset({
    "ADB_OFFLINE_SIGNATURE",
    "ADB_MISSING_SIGNATURE",
    "ADB_CLOSED_SIGNATURE",
})
ALLOWED_LOGCAT_BOOT_HINTS = frozenset({"audit1", "init4", "vold", "qemu_props"})
INFRA_CLASSES = frozenset({
    "CONFIRMED_GUEST_REBOOT",
    "CONFIRMED_HOST_QEMU_EXIT",
    "CONFIRMED_ADB_TRANSPORT_DROP",
    "CONFIRMED_HOST_PROVISIONING_TIMEOUT",
})
ALL_CLASSES = INFRA_CLASSES | frozenset({"APP_OR_TEST_FAILURE", "UNKNOWN"})
MEDIA_LINE_RE = re.compile(
    r"CI_MEDIA_TOOLS run=([1-9][0-9]{0,19}) attempt=([1-9][0-9]{0,9}) "
    r"sha=([0-9a-f]{40}) device=([a-z0-9-]+) phase=(BEFORE_AVD|BEFORE_APK) "
    r"stage=([A-Z0-9_]+) outcome=([A-Z0-9_]+) rc=([0-9]{1,3}) instrumentation=NOT_RUN\Z"
)


def validate_boot_id(raw):
    """Validate Linux /proc/sys/kernel/random/boot_id UUIDv4 format."""
    if not isinstance(raw, str):
        return None
    text = raw.strip().lower()
    return text if UUID4_RE.fullmatch(text) else None


def parse_proc_stat_start_ticks(raw, expected_pid):
    """Parse Linux /proc/<pid>/stat field 22 (starttime in clock ticks)."""
    if not isinstance(raw, str) or type(expected_pid) is not int or expected_pid <= 0:
        return None
    text = raw.rstrip("\r\n")
    if "\n" in text or "\r" in text or len(text) > 4096:
        return None
    prefix = f"{expected_pid} ("
    close = text.rfind(") ")
    if not text.startswith(prefix) or close <= len(prefix):
        return None
    fields = text[close + 2:].split(" ")
    # Field 3 is state (fields[0]); field 22 is starttime (fields[19]).
    if len(fields) < 20 or not re.fullmatch(r"[RSDTtZXxKWPI]", fields[0]):
        return None
    for idx in range(1, 20):
        if not re.fullmatch(r"-?[0-9]{1,20}", fields[idx]):
            return None
    ticks = int(fields[19])
    return ticks if ticks >= 0 else None


def parse_proc_uptime_ms(raw):
    """Parse Linux /proc/uptime first field into non-negative monotonic milliseconds."""
    if not isinstance(raw, str):
        return None
    text = raw.strip()
    if "\n" in text or "\r" in text or len(text) > 128:
        return None
    match = re.fullmatch(r"([0-9]{1,10})(?:\.([0-9]{1,3})[0-9]*)?\s+[0-9]{1,10}(?:\.[0-9]+)?", text)
    if not match:
        return None
    secs = int(match.group(1))
    frac = (match.group(2) or "").ljust(3, "0")
    return secs * 1000 + int(frac)


def parse_media_tools_receipt(raw):
    """Parse terminal stage from prepare-media-tools.sh BEFORE_AVD receipt."""
    if not isinstance(raw, str) or not raw or len(raw) > MAX_INPUT_BYTES:
        return None
    # Only the ordered red prefix of a single prepare-media-tools.sh run.
    if not raw.isascii() or not raw.endswith("\n") or "\r" in raw:
        return None
    lines = raw[:-1].split("\n")
    first = MEDIA_LINE_RE.fullmatch(lines[0])
    if not first or first[4] not in ("round-watch", "square-watch", "small-phone"):
        return None
    subject = first.groups()[:4]

    def matches(line, stage, outcome, rc):
        row = MEDIA_LINE_RE.fullmatch(line)
        return row and row.groups() == subject + ("BEFORE_AVD", stage, outcome, str(rc))

    if not matches(lines[0], "START", "REQUIRED", 0):
        return None
    pos = 1
    for stage in ("APT_UPDATE", "APT_DOWNLOAD"):
        if pos >= len(lines) or not matches(lines[pos], stage, "START", 0):
            return None
        pos += 1
        # Successful stage hints appear on stdout only. Failed stages
        # persist a fixed hint immediately before their terminal receipt.
        flag = (r"FETCH|UNPACK|CONFIGURE|LOCK_HINT|TRANSPORT_HINT|SIGNATURE_HINT|RESOLUTION_HINT|"
                r"ARCHIVE_HINT|DPKG_HINT|DISK_HINT|NO_OUTPUT|OTHER_OUTPUT|PARTIAL_LOG|UNAVAILABLE")
        hint = (rf"CI_MEDIA_APT_HINT phase=BEFORE_AVD stage={stage} "
                rf"hints=(?:{flag})(?:,(?:{flag}))* cause=UNVERIFIED")
        has_hint = pos < len(lines) and re.fullmatch(hint, lines[pos])
        if has_hint:
            pos += 1
        if pos >= len(lines):
            return None
        if has_hint and pos == len(lines)-1 and matches(lines[pos], stage, "FIXTURE_FAIL", 124):
            return {"stage": stage, "outcome": "FIXTURE_FAIL", "rc": 124, "instrumentation_ran": False}
        if has_hint or not matches(lines[pos], stage, "COMPLETE", 0):
            return None
        pos += 1
    return None


def _is_int(value):
    return type(value) is int


def _is_bool(value):
    return type(value) is bool


def _validate_host(host, *, require_after=False):
    if host is None:
        return None
    if not isinstance(host, dict):
        raise ValueError("host record must be a dict")
    pid = host.get("pid")
    ticks = host.get("start_ticks")
    if not (_is_int(pid) and pid > 0 and _is_int(ticks) and ticks >= 0):
        raise ValueError("invalid host pid/start_ticks")
    if require_after:
        alive = host.get("alive")
        if not _is_bool(alive):
            raise ValueError("host_after.alive must be bool")
        oom = host.get("oom_killed")
        if oom is not None and not _is_bool(oom):
            raise ValueError("host_after.oom_killed must be bool or None")
        sig = host.get("exit_signal")
        if sig is not None and not (_is_int(sig) and 1 <= sig <= 64):
            raise ValueError("host_after.exit_signal invalid")
        return {"pid": pid, "start_ticks": ticks, "alive": alive, "oom_killed": oom, "exit_signal": sig}
    return {"pid": pid, "start_ticks": ticks}


def _validate_guest(guest, expected_api):
    if guest is None:
        return None
    if not isinstance(guest, dict):
        raise ValueError("guest record must be a dict")
    raw_boot = guest.get("boot_id")
    boot_id = None if raw_boot is None else validate_boot_id(raw_boot)
    if raw_boot is not None and boot_id is None:
        raise ValueError("invalid boot_id")
    api = guest.get("api")
    if api is not None and (not isinstance(api, str) or not API_RE.fullmatch(api) or api != expected_api):
        raise ValueError("guest api mismatch")
    boot_completed = guest.get("sys_boot_completed")
    if boot_completed is not None and boot_completed not in ("0", "1"):
        raise ValueError("invalid sys_boot_completed")
    uptime_ms = guest.get("uptime_ms")
    if uptime_ms is not None and not (_is_int(uptime_ms) and uptime_ms >= 0):
        raise ValueError("invalid uptime_ms")
    init_pid = guest.get("init_pid")
    if init_pid is not None and (not _is_int(init_pid) or init_pid != 1):
        raise ValueError("invalid init_pid")
    init_ticks = guest.get("init_start_ticks")
    if init_ticks is not None and not (_is_int(init_ticks) and init_ticks >= 0):
        raise ValueError("invalid init_start_ticks")
    ro_serial = guest.get("ro_boot_serialno")
    if ro_serial is not None and (not isinstance(ro_serial, str) or not RO_SERIAL_RE.fullmatch(ro_serial)):
        raise ValueError("invalid ro_boot_serialno")
    return {
        "boot_id": boot_id,
        "api": api,
        "sys_boot_completed": boot_completed,
        "uptime_ms": uptime_ms,
        "init_pid": init_pid,
        "init_start_ticks": init_ticks,
        "ro_boot_serialno": ro_serial,
    }


def _result(classification, reason, *, attempt, first_failure_preserved, policy_allows_retry,
            host_state="UNKNOWN", boot_id_relation="UNKNOWN", reboot_trigger_known=False,
            host_oom_killed=None):
    assert classification in ALL_CLASSES
    retry_eligible = (
        classification in INFRA_CLASSES
        and attempt == 1
        and first_failure_preserved is True
        and policy_allows_retry is True
    )
    out = {
        "schema": SCHEMA,
        "classification": classification,
        "reason": reason,
        "host_state": host_state,
        "boot_id_relation": boot_id_relation,
        "reboot_trigger_known": bool(reboot_trigger_known),
        "retry_eligible": retry_eligible,
        "max_retries": 1 if retry_eligible else 0,
        "first_failure_preserved_required": True,
        "merge_authorized": False,
    }
    if host_oom_killed is not None:
        out["host_oom_killed"] = host_oom_killed
    return out


def classify(evidence):
    """Classify a single CI failure record strictly fail-closed.

    Caller must supply verified attempt, preservation and policy metadata.
    Returns only fixed enums/booleans/integers; never echoes boot_id or raw text.
    """
    if not isinstance(evidence, dict):
        return _result("UNKNOWN", "invalid_evidence_envelope",
                       attempt=1, first_failure_preserved=False, policy_allows_retry=False)

    attempt = evidence.get("attempt")
    first_failure_preserved = evidence.get("first_failure_preserved", False)
    policy_allows_retry = evidence.get("policy_allows_retry", False)
    if (not _is_int(attempt) or not 1 <= attempt <= 9
            or not _is_bool(first_failure_preserved)
            or not _is_bool(policy_allows_retry)):
        return _result("UNKNOWN", "invalid_retry_metadata",
                       attempt=1, first_failure_preserved=False, policy_allows_retry=False)

    def unknown(reason, host_state="UNKNOWN", boot_id_relation="UNKNOWN"):
        return _result(
            "UNKNOWN", reason,
            attempt=attempt,
            first_failure_preserved=first_failure_preserved,
            policy_allows_retry=policy_allows_retry,
            host_state=host_state,
            boot_id_relation=boot_id_relation,
        )

    if not _is_int(evidence.get("schema")) or evidence["schema"] != SCHEMA:
        return unknown("unsupported_schema")
    serial = evidence.get("serial")
    expected_api = evidence.get("expected_api")
    if (not isinstance(serial, str) or not SERIAL_RE.fullmatch(serial)
            or not isinstance(expected_api, str) or not API_RE.fullmatch(expected_api)):
        return unknown("invalid_subject_identity")
    observed_abi = evidence.get("observed_abi")
    if observed_abi is not None and (not isinstance(observed_abi, str) or observed_abi not in ABI_VALUES):
        return unknown("invalid_observed_abi")

    instrumentation_ran = evidence.get("instrumentation_ran")
    if not _is_bool(instrumentation_ran):
        return unknown("invalid_instrumentation_ran")

    junit_complete = evidence.get("junit_complete", False)
    junit_has_failures = evidence.get("junit_has_failures", False)
    if not _is_bool(junit_complete) or not _is_bool(junit_has_failures):
        return unknown("invalid_junit_flags")

    # (d) Pre-AVD host provisioning timeout (e.g. #370 APT_DOWNLOAD 150s rc=124).
    if not instrumentation_ran:
        stage = evidence.get("pre_avd_media_stage")
        outcome = evidence.get("pre_avd_media_outcome")
        rc = evidence.get("pre_avd_media_rc")
        instr_exit = evidence.get("instrumentation_exit")
        if (junit_complete or junit_has_failures
                or evidence.get("host_before") is not None or evidence.get("host_after") is not None
                or evidence.get("runner_terminal", "UNKNOWN") != "UNKNOWN"
                or evidence.get("adb_transport_dropped", False) is not False
                or evidence.get("adb_state_after", "unknown") != "unknown"
                or evidence.get("logcat_boot_hints", []) != []
                or evidence.get("guest_before") is not None
                or evidence.get("guest_after") is not None
                or (instr_exit is not None and (not _is_int(instr_exit) or instr_exit != 999))):
            return unknown("contradictory_pre_avd_evidence")
        if (stage in ("APT_UPDATE", "APT_DOWNLOAD")
                and outcome == "FIXTURE_FAIL"
                and _is_int(rc) and rc == 124):
            return _result(
                "CONFIRMED_HOST_PROVISIONING_TIMEOUT",
                f"pre_avd_{stage.lower()}_timeout_rc124",
                attempt=attempt,
                first_failure_preserved=first_failure_preserved,
                policy_allows_retry=policy_allows_retry,
                host_state="PRE_AVD",
                boot_id_relation="NOT_APPLICABLE",
            )
        return unknown("unclassified_pre_avd_failure", host_state="PRE_AVD",
                       boot_id_relation="NOT_APPLICABLE")

    # Below this line, instrumentation actually ran.
    if any(key in evidence for key in ("pre_avd_media_stage", "pre_avd_media_outcome", "pre_avd_media_rc")):
        return unknown("contradictory_instrumentation_and_pre_avd")
    instr_exit = evidence.get("instrumentation_exit")
    if not _is_int(instr_exit) or instr_exit < 0 or instr_exit > 255:
        return unknown("invalid_instrumentation_exit")
    elapsed_ms = evidence.get("elapsed_ms")
    if elapsed_ms is not None and not (_is_int(elapsed_ms) and elapsed_ms >= 0):
        return unknown("invalid_elapsed_ms")
    adb_state_after = evidence.get("adb_state_after", "unknown")
    if not isinstance(adb_state_after, str) or adb_state_after not in ADB_STATES:
        return unknown("invalid_adb_state_after")
    adb_transport_dropped = evidence.get("adb_transport_dropped", False)
    if not _is_bool(adb_transport_dropped):
        return unknown("invalid_adb_transport_dropped")
    runner_terminal = evidence.get("runner_terminal", "UNKNOWN")
    if not isinstance(runner_terminal, str) or runner_terminal not in RUNNER_TERMINALS:
        return unknown("invalid_runner_terminal")
    logcat_hints = evidence.get("logcat_boot_hints", [])
    if (not isinstance(logcat_hints, list)
            or not all(isinstance(x, str) and x in ALLOWED_LOGCAT_BOOT_HINTS for x in logcat_hints)):
        return unknown("invalid_logcat_boot_hints")

    try:
        host_before = _validate_host(evidence.get("host_before"), require_after=False)
        host_after = _validate_host(evidence.get("host_after"), require_after=True)
        guest_before = _validate_guest(evidence.get("guest_before"), expected_api)
        guest_after = _validate_guest(evidence.get("guest_after"), expected_api)
    except ValueError:
        return unknown("invalid_host_or_guest_identity")

    # Complete JUnit failure takes strict precedence as product/test failure unless contradicted.
    if junit_has_failures and not junit_complete:
        return unknown("partial_junit_failure")
    if host_after and host_after["alive"] and (host_after["oom_killed"] or host_after["exit_signal"]):
        return unknown("contradictory_live_host_exit")
    if host_before and host_after and host_before["pid"] != host_after["pid"]:
        return unknown("different_host_pid")
    if (host_before and host_after and not host_after["alive"]
            and host_before["start_ticks"] != host_after["start_ticks"]):
        return unknown("unattributed_host_exit")
    if any(g and g["api"] is None for g in (guest_before, guest_after)):
        return unknown("missing_guest_api")
    if runner_terminal == "SYSTEM_CRASH_ABORT" and not (
            guest_before and guest_after and guest_before["boot_id"]
            and guest_before["boot_id"] == guest_after["boot_id"]):
        return unknown("system_crash_abort_without_stable_kernel")
    if instr_exit == 0 and not (junit_complete and junit_has_failures):
        return unknown("zero_exit_without_failure_evidence")

    # Evaluate host QEMU process identity continuity (pid + starttime prevents PID reuse spoofing).
    if host_before is None or host_after is None:
        host_state = "UNKNOWN"
    elif not host_after["alive"]:
        host_state = "EXITED"
    elif (host_before["pid"] != host_after["pid"]
          or host_before["start_ticks"] != host_after["start_ticks"]):
        host_state = "PID_REUSED_OR_REPLACED"
    else:
        host_state = "SAME_ALIVE"

    # Cross-check ro.boot.serialno consistency when present on both sides.
    if (guest_before and guest_after
            and guest_before["ro_boot_serialno"] is not None
            and guest_after["ro_boot_serialno"] is not None
            and guest_before["ro_boot_serialno"] != guest_after["ro_boot_serialno"]):
        return unknown("contradictory_ro_boot_serialno", host_state=host_state)

    # Evaluate guest kernel boot_id relation.
    boot_before = guest_before["boot_id"] if guest_before else None
    boot_after = guest_after["boot_id"] if guest_after else None
    if boot_before and boot_after:
        boot_rel = "SAME" if boot_before == boot_after else "CHANGED"
    else:
        boot_rel = "UNAVAILABLE"

    # (b) Confirmed host QEMU exit / OOM.
    if host_state in ("EXITED", "PID_REUSED_OR_REPLACED"):
        if junit_complete or runner_terminal in ("PROCESS_CRASH_SIGNATURE", "RUNNER_END_REPORTED"):
            return unknown("contradictory_host_exit_and_runner_terminal",
                           host_state=host_state, boot_id_relation=boot_rel)
        if adb_state_after == "device" or guest_after is not None:
            return unknown("contradictory_host_exit_and_live_guest",
                           host_state=host_state, boot_id_relation=boot_rel)
        if adb_state_after not in ("missing", "offline"):
            return unknown("host_exit_without_adb_disconnect_witness",
                           host_state=host_state, boot_id_relation=boot_rel)
        reason = "host_qemu_oom_killed" if host_after["oom_killed"] else "host_qemu_process_exited"
        return _result(
            "CONFIRMED_HOST_QEMU_EXIT",
            reason,
            attempt=attempt,
            first_failure_preserved=first_failure_preserved,
            policy_allows_retry=policy_allows_retry,
            host_state=host_state,
            boot_id_relation=boot_rel,
            host_oom_killed=host_after["oom_killed"],
        )

    # Validate uptime monotonicity / reset consistency when both sides report uptime_ms.
    up_before = guest_before["uptime_ms"] if guest_before else None
    up_after = guest_after["uptime_ms"] if guest_after else None
    if (boot_rel == "SAME" and guest_before["init_start_ticks"] is not None
            and guest_after["init_start_ticks"] is not None
            and guest_before["init_start_ticks"] != guest_after["init_start_ticks"]):
        return unknown("contradictory_init_identity", host_state=host_state, boot_id_relation=boot_rel)
    if boot_rel == "SAME" and up_before is not None and up_after is not None and up_after < up_before:
        return unknown("contradictory_same_boot_id_with_uptime_regression",
                       host_state=host_state, boot_id_relation=boot_rel)
    if boot_rel == "CHANGED" and up_before is not None and up_after is not None:
        max_plausible = (elapsed_ms + 30_000) if elapsed_ms is not None else up_before
        if up_after > max_plausible:
            return unknown("contradictory_changed_boot_id_with_unreset_uptime",
                           host_state=host_state, boot_id_relation=boot_rel)

    if junit_complete and junit_has_failures:
        if host_before and host_after and (
                not host_after["alive"]
                or host_before["pid"] != host_after["pid"]
                or host_before["start_ticks"] != host_after["start_ticks"]):
            return unknown("contradictory_junit_and_host_exit")
        if guest_before and guest_after and guest_before["boot_id"] and guest_after["boot_id"]:
            if guest_before["boot_id"] != guest_after["boot_id"]:
                return unknown("contradictory_junit_and_reboot")
        return _result(
            "APP_OR_TEST_FAILURE",
            "complete_junit_reported_failure",
            attempt=attempt,
            first_failure_preserved=first_failure_preserved,
            policy_allows_retry=policy_allows_retry,
            host_state="SAME_ALIVE" if (host_before and host_after and host_after["alive"]) else "UNKNOWN",
            boot_id_relation="SAME" if (guest_before and guest_after and guest_before["boot_id"]
                                        and guest_before["boot_id"] == guest_after["boot_id"]) else "UNKNOWN",
        )

    # Remaining confirmed categories require the exact same live host QEMU process.
    if host_state != "SAME_ALIVE":
        return unknown("missing_host_qemu_continuity", host_state=host_state, boot_id_relation=boot_rel)

    # (a) Confirmed guest kernel reboot under the same surviving host QEMU process.
    if boot_rel == "CHANGED":
        if junit_complete or runner_terminal in ("PROCESS_CRASH_SIGNATURE", "RUNNER_END_REPORTED"):
            return unknown("contradictory_guest_reboot_and_runner_terminal",
                           host_state=host_state, boot_id_relation=boot_rel)
        # Note: reboot_trigger_known stays False. Proving a kernel reboot happened
        # under the same QEMU PID does NOT by itself identify what triggered it.
        return _result(
            "CONFIRMED_GUEST_REBOOT",
            "same_host_qemu_and_changed_guest_boot_id",
            attempt=attempt,
            first_failure_preserved=first_failure_preserved,
            policy_allows_retry=policy_allows_retry,
            host_state=host_state,
            boot_id_relation=boot_rel,
            reboot_trigger_known=False,
        )

    # Same host PID + boot-shaped logcat hints WITHOUT post-failure boot_id is NOT proof!
    if boot_rel == "UNAVAILABLE":
        if logcat_hints:
            return unknown("logcat_boot_hints_without_boot_id_proof",
                           host_state=host_state, boot_id_relation=boot_rel)
        if runner_terminal == "SYSTEM_CRASH_ABORT":
            return unknown("system_crash_abort_without_boot_id_proof",
                           host_state=host_state, boot_id_relation=boot_rel)
        return unknown("missing_guest_boot_identity", host_state=host_state, boot_id_relation=boot_rel)

    # boot_rel == "SAME" and host_state == "SAME_ALIVE" from here on.
    if runner_terminal == "SYSTEM_CRASH_ABORT":
        # ActivityManager / system_server died (e.g. PR #384 API21) while kernel stayed up.
        # Do NOT lump with kernel reboot or ADB drop; keep fail-closed UNKNOWN unless
        # dedicated verified system-server evidence exists.
        return unknown("system_server_binder_abort_same_kernel",
                       host_state=host_state, boot_id_relation=boot_rel)

    # (e) An explicit process crash on the same unrebooted guest.
    if runner_terminal == "PROCESS_CRASH_SIGNATURE":
        if adb_transport_dropped:
            return unknown("contradictory_process_crash_and_transport_drop",
                           host_state=host_state, boot_id_relation=boot_rel)
        return _result(
            "APP_OR_TEST_FAILURE",
            "same_guest_process_crash_signature",
            attempt=attempt,
            first_failure_preserved=first_failure_preserved,
            policy_allows_retry=policy_allows_retry,
            host_state=host_state,
            boot_id_relation=boot_rel,
        )

    # (c) Confirmed ADB transport drop while guest kernel stayed up.
    if not junit_complete and runner_terminal in TRANSPORT_TERMINALS and adb_transport_dropped:
        return _result(
            "CONFIRMED_ADB_TRANSPORT_DROP",
            "same_host_same_boot_id_with_transport_drop",
            attempt=attempt,
            first_failure_preserved=first_failure_preserved,
            policy_allows_retry=policy_allows_retry,
            host_state=host_state,
            boot_id_relation=boot_rel,
        )

    if junit_complete and not junit_has_failures:
        return unknown("no_junit_failure_explaining_nonzero_exit",
                       host_state=host_state, boot_id_relation=boot_rel)

    return unknown("unclassified_same_guest_interruption",
                   host_state=host_state, boot_id_relation=boot_rel)


def _unique_keys(pairs):
    out = {}
    for key, value in pairs:
        if key in out:
            raise ValueError(f"duplicate key: {key}")
        out[key] = value
    return out


def classify_file(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as fp:
        if not stat.S_ISREG(os.fstat(fp.fileno()).st_mode):
            raise ValueError("not a regular file")
        raw = fp.read(MAX_INPUT_BYTES + 1)
    if len(raw) > MAX_INPUT_BYTES:
        raise ValueError("oversized input")
    data = json.loads(raw.decode("utf-8"), object_pairs_hook=_unique_keys)
    # The input file cannot attest external retry policy or evidence retention.
    if isinstance(data, dict) and data.get("policy_allows_retry") is True:
        data["policy_allows_retry"] = False
    return classify(data)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        print(json.dumps(_result("UNKNOWN", "invalid_cli_arguments",
                                 attempt=1, first_failure_preserved=False,
                                 policy_allows_retry=False), sort_keys=True))
        sys.exit(2)
    try:
        result = classify_file(sys.argv[1])
    except (OSError, ValueError, UnicodeError, TypeError, RecursionError):
        result = _result("UNKNOWN", "unreadable_or_malformed_input",
                         attempt=1, first_failure_preserved=False,
                         policy_allows_retry=False)
    print(json.dumps(result, sort_keys=True))

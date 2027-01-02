"""Offline unit and anti-bypass tests for scripts/ui/guest_failure_signature.py."""
import json
import os
from pathlib import Path
import tempfile
import unittest

import guest_failure_signature as sig

BOOT_A = "11111111-2222-4333-8444-555555555555"
BOOT_B = "aaaaaaaa-bbbb-4ccc-9ddd-eeeeeeeeeeee"

REAL_PR370_BEFORE_AVD = (
    "CI_MEDIA_TOOLS run=53170523735 attempt=1 sha=5a65f25810c50b8407354db87afb13b296853362 "
    "device=small-phone phase=BEFORE_AVD stage=START outcome=REQUIRED rc=0 instrumentation=NOT_RUN\n"
    "CI_MEDIA_TOOLS run=53170523735 attempt=1 sha=5a65f25810c50b8407354db87afb13b296853362 "
    "device=small-phone phase=BEFORE_AVD stage=APT_UPDATE outcome=START rc=0 instrumentation=NOT_RUN\n"
    "CI_MEDIA_TOOLS run=53170523735 attempt=1 sha=5a65f25810c50b8407354db87afb13b296853362 "
    "device=small-phone phase=BEFORE_AVD stage=APT_UPDATE outcome=COMPLETE rc=0 instrumentation=NOT_RUN\n"
    "CI_MEDIA_TOOLS run=53170523735 attempt=1 sha=5a65f25810c50b8407354db87afb13b296853362 "
    "device=small-phone phase=BEFORE_AVD stage=APT_DOWNLOAD outcome=START rc=0 instrumentation=NOT_RUN\n"
    "CI_MEDIA_APT_HINT phase=BEFORE_AVD stage=APT_DOWNLOAD hints=FETCH cause=UNVERIFIED\n"
    "CI_MEDIA_TOOLS run=53170523735 attempt=1 sha=5a65f25810c50b8407354db87afb13b296853362 "
    "device=small-phone phase=BEFORE_AVD stage=APT_DOWNLOAD outcome=FIXTURE_FAIL rc=124 instrumentation=NOT_RUN\n"
)


def base_evidence(**overrides):
    data = {
        "schema": 1,
        "serial": "emulator-5554",
        "expected_api": "26",
        "observed_abi": "x86",
        "attempt": 1,
        "first_failure_preserved": True,
        "policy_allows_retry": True,
        "instrumentation_ran": True,
        "instrumentation_exit": 255,
        "elapsed_ms": 430000,
        "junit_complete": False,
        "junit_has_failures": False,
        "adb_state_after": "device",
        "adb_transport_dropped": False,
        "runner_terminal": "NONE_REPORTED",
        "logcat_boot_hints": [],
        "host_before": {"pid": 3725, "start_ticks": 123456},
        "host_after": {"pid": 3725, "start_ticks": 123456, "alive": True, "oom_killed": None, "exit_signal": None},
        "guest_before": {
            "boot_id": BOOT_A,
            "api": "26",
            "sys_boot_completed": "1",
            "uptime_ms": 95000,
            "init_pid": 1,
            "init_start_ticks": 12,
            "ro_boot_serialno": "EMULATOR37X3X10X0",
        },
        "guest_after": {
            "boot_id": BOOT_B,
            "api": "26",
            "sys_boot_completed": "0",
            "uptime_ms": 3500,
            "init_pid": 1,
            "init_start_ticks": 10,
            "ro_boot_serialno": "EMULATOR37X3X10X0",
        },
    }
    data.update(overrides)
    return data


class ParsersTest(unittest.TestCase):
    def test_proc_stat_parser_handles_parens_and_spaces_in_comm(self):
        # Field 3..22: 20 fields after ') ', starttime is field 22 (index 19).
        fields = "S 1 100 100 0 -1 4194304 10 0 0 0 1 2 0 0 20 0 4 0 987654 1024"
        self.assertEqual(
            sig.parse_proc_stat_start_ticks(f"3725 (qemu-system (x86)) {fields}\n", 3725),
            987654,
        )
        self.assertIsNone(sig.parse_proc_stat_start_ticks(f"3726 (qemu) {fields}\n", 3725))
        self.assertIsNone(sig.parse_proc_stat_start_ticks("3725 (qemu) S 1 2\n", 3725))
        self.assertIsNone(sig.parse_proc_stat_start_ticks("3725 (qemu) S 1\ninjected", 3725))

    def test_proc_uptime_and_boot_id_validation(self):
        self.assertEqual(sig.parse_proc_uptime_ms("123.45 240.10\n"), 123450)
        self.assertEqual(sig.parse_proc_uptime_ms("0.5 0.5"), 500)
        self.assertIsNone(sig.parse_proc_uptime_ms("-1.0 0.0"))
        self.assertIsNone(sig.parse_proc_uptime_ms("12.3"))
        self.assertEqual(sig.validate_boot_id(BOOT_A + "\r\n"), BOOT_A)
        # Non-v4 UUID (version nibble != 4) and bad variant nibble rejected.
        self.assertIsNone(sig.validate_boot_id("11111111-2222-1333-8444-555555555555"))
        self.assertIsNone(sig.validate_boot_id("11111111-2222-4333-1444-555555555555"))

    def test_parse_real_pr370_media_tools_receipt(self):
        parsed = sig.parse_media_tools_receipt(REAL_PR370_BEFORE_AVD)
        self.assertEqual(parsed, {
            "stage": "APT_DOWNLOAD",
            "outcome": "FIXTURE_FAIL",
            "rc": 124,
            "instrumentation_ran": False,
        })
        self.assertIsNone(sig.parse_media_tools_receipt("corrupt line\n"))


class ClassifierSixClassesTest(unittest.TestCase):
    def test_a_confirmed_guest_reboot_never_leaks_boot_id_or_claims_trigger(self):
        res = sig.classify(base_evidence(logcat_boot_hints=["audit1", "init4", "vold", "qemu_props"]))
        self.assertEqual(res["classification"], "CONFIRMED_GUEST_REBOOT")
        self.assertEqual(res["host_state"], "SAME_ALIVE")
        self.assertEqual(res["boot_id_relation"], "CHANGED")
        self.assertFalse(res["reboot_trigger_known"])
        self.assertTrue(res["retry_eligible"])
        self.assertEqual(res["max_retries"], 1)
        self.assertFalse(res["merge_authorized"])
        rendered = json.dumps(res)
        self.assertNotIn(BOOT_A, rendered)
        self.assertNotIn(BOOT_B, rendered)

    def test_b_confirmed_host_qemu_exit_and_oom_and_pid_reuse(self):
        ev = base_evidence(
            adb_state_after="missing",
            runner_terminal="ADB_MISSING_SIGNATURE",
            host_after={"pid": 3725, "start_ticks": 123456, "alive": False, "oom_killed": True, "exit_signal": 9},
            guest_after=None,
        )
        res = sig.classify(ev)
        self.assertEqual(res["classification"], "CONFIRMED_HOST_QEMU_EXIT")
        self.assertEqual(res["reason"], "host_qemu_oom_killed")
        self.assertTrue(res["host_oom_killed"])
        self.assertTrue(res["retry_eligible"])
        self.assertEqual(res["max_retries"], 1)

        # Linux PID reuse: same numeric PID, different start_ticks -> NOT same live QEMU.
        reused = base_evidence(
            adb_state_after="missing",
            host_after={"pid": 3725, "start_ticks": 999999, "alive": True, "oom_killed": False, "exit_signal": None},
            guest_after=None,
        )
        res_reused = sig.classify(reused)
        self.assertEqual(res_reused["classification"], "CONFIRMED_HOST_QEMU_EXIT")
        self.assertEqual(res_reused["host_state"], "PID_REUSED_OR_REPLACED")

    def test_c_confirmed_adb_transport_drop_with_same_guest_boot_id(self):
        ev = base_evidence(
            adb_state_after="device",
            adb_transport_dropped=True,
            runner_terminal="ADB_OFFLINE_SIGNATURE",
            guest_after={
                "boot_id": BOOT_A,
                "api": "26",
                "sys_boot_completed": "1",
                "uptime_ms": 400000,
                "init_pid": 1,
                "init_start_ticks": 12,
                "ro_boot_serialno": "EMULATOR37X3X10X0",
            },
        )
        res = sig.classify(ev)
        self.assertEqual(res["classification"], "CONFIRMED_ADB_TRANSPORT_DROP")
        self.assertEqual(res["host_state"], "SAME_ALIVE")
        self.assertEqual(res["boot_id_relation"], "SAME")
        self.assertTrue(res["retry_eligible"])
        self.assertEqual(res["max_retries"], 1)

    def test_d_confirmed_host_provisioning_timeout_pr370_shape(self):
        parsed = sig.parse_media_tools_receipt(REAL_PR370_BEFORE_AVD)
        ev = {
            "schema": 1,
            "serial": "emulator-5554",
            "expected_api": "26",
            "attempt": 1,
            "first_failure_preserved": True,
            "policy_allows_retry": True,
            "instrumentation_ran": parsed["instrumentation_ran"],
            "instrumentation_exit": 999,
            "pre_avd_media_stage": parsed["stage"],
            "pre_avd_media_outcome": parsed["outcome"],
            "pre_avd_media_rc": parsed["rc"],
        }
        res = sig.classify(ev)
        self.assertEqual(res["classification"], "CONFIRMED_HOST_PROVISIONING_TIMEOUT")
        self.assertEqual(res["host_state"], "PRE_AVD")
        self.assertTrue(res["retry_eligible"])
        self.assertEqual(res["max_retries"], 1)

    def test_e_app_or_test_failure_never_retry_eligible(self):
        # 1) Complete JUnit with failure
        ev1 = base_evidence(
            junit_complete=True,
            junit_has_failures=True,
            guest_after={**base_evidence()["guest_before"], "uptime_ms": 500000},
        )
        res1 = sig.classify(ev1)
        self.assertEqual(res1["classification"], "APP_OR_TEST_FAILURE")
        self.assertFalse(res1["retry_eligible"])
        self.assertEqual(res1["max_retries"], 0)

        # 2) Same guest, AMS PROCESS_CRASH_SIGNATURE
        ev2 = base_evidence(
            runner_terminal="PROCESS_CRASH_SIGNATURE",
            guest_after={**base_evidence()["guest_before"], "uptime_ms": 500000},
        )
        res2 = sig.classify(ev2)
        self.assertEqual(res2["classification"], "APP_OR_TEST_FAILURE")
        self.assertFalse(res2["retry_eligible"])
        self.assertEqual(res2["max_retries"], 0)

    def test_f_same_host_pid_plus_auditd_logcat_without_boot_id_stays_unknown(self):
        # Direct model of current PR #377 / #386 evidence: same host QEMU PID alive
        # plus post-reconnect auditd/init/vold/qemu_props logcat hints, but no
        # before/after guest boot_id proof -> MUST stay UNKNOWN, NEVER retry.
        ev = base_evidence(
            logcat_boot_hints=["audit1", "init4", "vold", "qemu_props"],
            guest_before=None,
            guest_after=None,
            adb_state_after="offline",
        )
        res = sig.classify(ev)
        self.assertEqual(res["classification"], "UNKNOWN")
        self.assertEqual(res["reason"], "logcat_boot_hints_without_boot_id_proof")
        self.assertFalse(res["retry_eligible"])
        self.assertEqual(res["max_retries"], 0)

    def test_api21_pr384_system_crash_abort_stays_unknown_not_reboot_or_adb_drop(self):
        ev = base_evidence(
            expected_api="21",
            runner_terminal="SYSTEM_CRASH_ABORT",
            guest_before={**base_evidence()["guest_before"], "api": "21"},
            guest_after={**base_evidence()["guest_before"], "api": "21", "uptime_ms": 300000},
        )
        res = sig.classify(ev)
        self.assertEqual(res["classification"], "UNKNOWN")
        self.assertEqual(res["reason"], "system_server_binder_abort_same_kernel")
        self.assertFalse(res["retry_eligible"])


class RetryAndAntiBypassGuardsTest(unittest.TestCase):
    def test_retry_limits_policy_preservation_and_second_attempt_refusal(self):
        for name, overrides in (
            ("second_attempt", {"attempt": 2}),
            ("missing_first_failure_evidence", {"first_failure_preserved": False}),
            ("policy_disallows_retry", {"policy_allows_retry": False}),
        ):
            with self.subTest(case=name):
                res = sig.classify(base_evidence(**overrides))
                self.assertEqual(res["classification"], "CONFIRMED_GUEST_REBOOT")
                self.assertFalse(res["retry_eligible"])
                self.assertEqual(res["max_retries"], 0)
                self.assertTrue(res["first_failure_preserved_required"])
                self.assertFalse(res["merge_authorized"])

    def test_contradictions_and_spoofing_fail_closed_to_unknown(self):
        cases = (
            ("uptime_regressed_same_boot_id", dict(
                adb_transport_dropped=True,
                guest_after={**base_evidence()["guest_before"], "uptime_ms": 1000},
            )),
            ("uptime_unreset_changed_boot_id", dict(
                elapsed_ms=5000,
                guest_before={**base_evidence()["guest_before"], "uptime_ms": 100000},
                guest_after={**base_evidence()["guest_after"], "uptime_ms": 200000},
            )),
            ("ro_boot_serialno_changed", dict(
                guest_after={**base_evidence()["guest_after"], "ro_boot_serialno": "EMULATOR_OTHER"},
            )),
            ("api_mismatch", dict(
                guest_after={**base_evidence()["guest_after"], "api": "28"},
            )),
            ("reboot_and_process_crash_contradiction", dict(
                runner_terminal="PROCESS_CRASH_SIGNATURE",
            )),
            ("host_exit_but_guest_online", dict(
                host_after={"pid": 3725, "start_ticks": 123456, "alive": False, "oom_killed": False, "exit_signal": 15},
                adb_state_after="device",
            )),
            ("pre_avd_with_guest_state", dict(
                instrumentation_ran=False,
                pre_avd_media_stage="APT_DOWNLOAD",
                pre_avd_media_outcome="FIXTURE_FAIL",
                pre_avd_media_rc=124,
            )),
            ("boot_pipe_rejected_as_boot_hint", dict(
                logcat_boot_hints=["boot_pipe"],
            )),
        )
        for name, overrides in cases:
            with self.subTest(case=name):
                res = sig.classify(base_evidence(**overrides))
                self.assertEqual(res["classification"], "UNKNOWN", res)
                self.assertFalse(res["retry_eligible"])
                self.assertEqual(res["max_retries"], 0)
                self.assertFalse(res["merge_authorized"])

    def test_classify_file_rejects_duplicate_keys_symlinks_and_oversize(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            good = root / "good.json"
            good.write_text(json.dumps(base_evidence()), encoding="utf-8")
            self.assertEqual(sig.classify_file(good)["classification"], "CONFIRMED_GUEST_REBOOT")

            dup = root / "dup.json"
            dup.write_text('{"schema":1,"schema":1}', encoding="utf-8")
            with self.assertRaises(ValueError):
                sig.classify_file(dup)

            link = root / "link.json"
            os.symlink(good, link)
            with self.assertRaises(OSError):
                sig.classify_file(link)

            big = root / "big.json"
            big.write_bytes(b" " * (sig.MAX_INPUT_BYTES + 1))
            with self.assertRaises(ValueError):
                sig.classify_file(big)


class IndependentControls(unittest.TestCase):
    def test_invalid_or_incomplete_identity_cannot_issue_retry(self):
        original = base_evidence()
        missing = base_evidence()
        del missing["attempt"]
        for record in (
            missing, base_evidence(junit_has_failures=True),
            base_evidence(pre_avd_media_rc=124),
            base_evidence(adb_transport_dropped=True, guest_after=original["guest_before"]),
            base_evidence(runner_terminal="ADB_CLOSED_SIGNATURE", guest_after=original["guest_before"]),
            base_evidence(runner_terminal="ADB_CLOSED_SIGNATURE", adb_transport_dropped=True,
                          guest_after={**original["guest_before"], "init_start_ticks": 56}),
            base_evidence(host_after={**original["host_after"], "alive": False,
                                      "start_ticks": 789000, "oom_killed": True},
                          adb_state_after="missing", guest_after=None),
            base_evidence(runner_terminal="SYSTEM_CRASH_ABORT"),
            base_evidence(host_after={**original["host_after"], "oom_killed": True}),
            base_evidence(host_after={**original["host_after"], "exit_signal": 9}),
            base_evidence(host_after={**original["host_after"], "pid": 3726},
                          adb_state_after="missing", guest_after=None),
            base_evidence(guest_after={**original["guest_after"], "api": None}),
            base_evidence(guest_after={**original["guest_after"], "init_pid": True}),
            base_evidence(guest_after={**original["guest_after"], "uptime_ms": 80000},
                          elapsed_ms=1000),
            base_evidence(instrumentation_ran=False, instrumentation_exit=999,
                          guest_before=None, guest_after=None, pre_avd_media_rc=124,
                          pre_avd_media_stage="APT_DOWNLOAD", pre_avd_media_outcome="FIXTURE_FAIL"),
        ):
            res = sig.classify(record)
            self.assertEqual(res["classification"], "UNKNOWN")
            self.assertFalse(res["retry_eligible"] or res["max_retries"] or res["merge_authorized"])

    def test_bad_enum_types_are_unknown(self):
        for field in ("observed_abi", "runner_terminal", "adb_state_after"):
            res = sig.classify(base_evidence(**{field: []}))
            self.assertEqual(res["classification"], "UNKNOWN")
            self.assertFalse(res["retry_eligible"])

    def test_untrusted_file_cannot_supply_policy(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td)/"record.json"
            path.write_text(json.dumps(base_evidence()))
            result = sig.classify_file(path)
            self.assertEqual(result["classification"], "CONFIRMED_GUEST_REBOOT")
            self.assertFalse(result["retry_eligible"] or result["max_retries"] or result["merge_authorized"])

    def test_bound_receipt_only(self):
        lines = REAL_PR370_BEFORE_AVD.splitlines(keepends=True)
        for invalid in (lines[-1], REAL_PR370_BEFORE_AVD*2, REAL_PR370_BEFORE_AVD[:-1],
                        REAL_PR370_BEFORE_AVD.replace("53170523735", "53170523736", 1),
                        REAL_PR370_BEFORE_AVD.replace("attempt=1", "attempt=2", 1),
                        REAL_PR370_BEFORE_AVD.replace("small-phone", "round-watch", 1),
                        REAL_PR370_BEFORE_AVD.replace("sha=5", "sha=6", 1),
                        REAL_PR370_BEFORE_AVD.replace("hints=FETCH", "hints=PRIVATE"),
                        "".join(lines[:2]+lines[3:])):
            self.assertIsNone(sig.parse_media_tools_receipt(invalid))
        update = "".join(lines[:2]+[x.replace("APT_DOWNLOAD", "APT_UPDATE") for x in lines[-2:]])
        self.assertEqual(sig.parse_media_tools_receipt(update)["stage"], "APT_UPDATE")

    def test_unattributed_interruption_and_crash_classes_remain_distinct(self):
        for api in ("19", "21", "26"):
            ev = base_evidence(expected_api=api, guest_before=None, guest_after=None)
            self.assertEqual(sig.classify(ev)["classification"], "UNKNOWN")
            ev.update(runner_terminal="PROCESS_CRASH_SIGNATURE")
            self.assertFalse(sig.classify(ev)["retry_eligible"])
        for key in ("acore", "Email", "libart", "boot_pipe", "tail_native_fatal"):
            result = sig.classify(base_evidence(logcat_boot_hints=[key]))
            self.assertEqual(result["classification"], "UNKNOWN")
            self.assertFalse(result["retry_eligible"])


class EvidenceConsistency(unittest.TestCase):
    def assert_unknown(self, record):
        result = sig.classify(record)
        self.assertEqual(result["classification"], "UNKNOWN")
        self.assertFalse(result["retry_eligible"] or result["max_retries"] or result["merge_authorized"])

    def test_junit_does_not_override_mismatched_guest_observations(self):
        before = base_evidence()["guest_before"]
        for changed in ({"ro_boot_serialno": "OTHER"}, {"uptime_ms": 1}, {"init_start_ticks": 99}):
            with self.subTest(changed=changed):
                self.assert_unknown(base_evidence(junit_complete=True, junit_has_failures=True,
                                                  guest_after={**before, **changed}))

    def test_exit_with_observed_after_guest_and_unreadable_boot_id(self):
        ev = base_evidence()
        self.assert_unknown(base_evidence(host_after={**ev["host_after"], "alive": False},
                                          guest_after={**ev["guest_after"], "boot_id": None},
                                          adb_state_after="offline"))

    def test_missing_product_evidence_is_not_product_failure(self):
        for terminal in ("NONE_REPORTED", "RUNNER_END_REPORTED"):
            self.assert_unknown(base_evidence(junit_complete=True, junit_has_failures=False,
                                              guest_after=base_evidence()["guest_before"],
                                              runner_terminal=terminal))

    def test_preavd_sentinel_is_a_strict_integer(self):
        self.assert_unknown(dict(schema=1, serial="emulator-5554", expected_api="26", attempt=1,
                                 first_failure_preserved=True, policy_allows_retry=True,
                                 instrumentation_ran=False, instrumentation_exit=999.0,
                                 pre_avd_media_stage="APT_DOWNLOAD",
                                 pre_avd_media_outcome="FIXTURE_FAIL", pre_avd_media_rc=124))

    def test_successful_apt_stage_cannot_persist_red_hint(self):
        lines = REAL_PR370_BEFORE_AVD.splitlines(keepends=True)
        lines.insert(2, "CI_MEDIA_APT_HINT phase=BEFORE_AVD stage=APT_UPDATE hints=FETCH cause=UNVERIFIED\n")
        self.assertIsNone(sig.parse_media_tools_receipt("".join(lines)))


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
"""Diagnostic only, on a failed job. Never replay tests or grant a PASS."""
import json
import os
from pathlib import Path
import re

# Class is the location of the earliest known failure, not presumed root cause.
PRE_INSTALL = {
    "pair-identity": "CANDIDATE_OR_HANDOFF",
    "host-setup": "INFRASTRUCTURE_SETUP",
    "sdk-image": "INFRASTRUCTURE_SETUP",
    "avd-setup": "INFRASTRUCTURE_SETUP",
    "boot": "INFRASTRUCTURE_BOOT",
    "isolation": "INFRASTRUCTURE_ISOLATION",
    "guest-setup": "INFRASTRUCTURE_SETUP",
    "apk-install": "INSTALL_OR_ARTIFACT",
}


def diagnosis(producer, fetch, exercise, phase):
    if (producer, fetch, exercise) == ("failure", "skipped", "skipped"):
        return "producer", "CANDIDATE_OR_HANDOFF", "NOT_RUN"
    if (producer, fetch, exercise) == ("success", "failure", "skipped"):
        return "fetch", "ARTIFACT_TRANSPORT", "NOT_RUN"
    if (producer, fetch, exercise) == ("success", "success", "failure"):
        if phase in PRE_INSTALL:
            return phase, PRE_INSTALL[phase], "NOT_RUN"
        if phase == "device-exercise":
            # Device assertions, receipts, screenshots, teardown or transport may fail here.
            # Reporting a product regression (or permission to retry) needs independent evidence.
            return phase, "DEVICE_TEST_OR_EVIDENCE", "UNVERIFIED"
    return "unknown", "UNKNOWN", "UNVERIFIED"


def main():
    env = os.environ
    phase = ""
    try:
        with Path(env["CI_PHASE_FILE"]).open("rb") as stream:
            raw = stream.read(65)
        if len(raw) <= 64 and raw.endswith(b"\n"):
            phase = raw[:-1].decode("ascii")
    except (OSError, KeyError, UnicodeError):
        pass
    stage, category, result = diagnosis(env.get("PRODUCER"), env.get("FETCH"), env.get("EXERCISE"), phase)
    data = {"schema": 1, "stage": stage, "classification": category,
            "device_checks": result, "original_job": "FAILURE",
            "automatic_test_retry": False, "merge_authorized": False}
    for key, name, pat in (("sha", "GITHUB_SHA", r"[0-9a-f]{40}"),
                           ("run", "GITHUB_RUN_ID", r"[1-9][0-9]{0,19}"),
                           ("attempt", "GITHUB_RUN_ATTEMPT", r"[1-9][0-9]{0,9}"),
                           ("api", "API", "19|21|28")):
        value = env.get(name, "")
        data[key] = value if re.fullmatch(pat, value) else None
    report = Path("legacy-evidence")
    report.mkdir(exist_ok=True)
    (report / "triage.json").write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    with open(env["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
        out.write(f"\nLegacy failure: **{category}**, stage `{stage}`, device checks: **{result}**. "
                  "Original failure retained; no test retried. See triage.json and original evidence.\n")


if __name__ == "__main__":
    main()

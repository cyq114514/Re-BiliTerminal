"""Parse raw AndroidJUnitRunner protocol; adb successful exit is not a test verdict."""
import argparse
import json
import re
import sys

CLASS = "com.RobinNotBad.BiliClient.service.DownloadCacheAcceptanceDeviceTest"
METHOD = "realServicePersistsValidatedRangesAndRendersLongOfflineFile"
COMPLETE = ("short-default", "long-default", "long-explicit-on", "long-explicit-off",
            "long-no-validator", "long-wrong206", "long-changed-representation")

NORMAL_RESUME = {"candidate": {"short-default", "long-default", "long-explicit-on"},
                 "baseline": {"long-explicit-on"}}
FAILURE_FIELDS = {"stack", "error", "failure", "failed", "shortmsg", "longmsg"}


def diagnostic(raw):
    # The raw protocol's stream/stack may include a URL, account data or device paths.
    # Retain protocol order, safe case IDs and error classes only, even for a red job.
    events = []
    allowed_cases = set(COMPLETE) | {"long-270MiB", "offline-long", "dash-cache"}
    allowed_outcomes = {"COMPLETE_HASH", "PREFIX_ONLY", "PIXELS_CLOCK", "MUX_PIXELS_CLOCK", "NOT_RUN_API_LT25"}
    for line in raw.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: cacheCase="):
            name, _, result = line.split("=", 1)[1].partition(":")
            events.append("case " + (name if name in allowed_cases else "unknown") + " " +
                          (result if result in allowed_outcomes else "unknown"))
        elif line.startswith("INSTRUMENTATION_STATUS: cacheResume="):
            name = line.partition("=")[2]
            events.append("resume " + (name if name in NORMAL_RESUME["candidate"] else "unknown"))
        elif re.fullmatch(r"INSTRUMENTATION_STATUS: cacheRun=(baseline|candidate):[0-9]{2,3}", line):
            events.append("device-suite " + line.split("=", 1)[1])
        elif re.fullmatch(r"INSTRUMENTATION_(STATUS_)?CODE: -?[0-9]{1,3}", line):
            events.append(line)
        elif (line.startswith(("INSTRUMENTATION_FAILED:", "INSTRUMENTATION_ABORTED:")) or
              (line.startswith(("INSTRUMENTATION_STATUS: ", "INSTRUMENTATION_RESULT: ")) and
               line.partition(": ")[2].partition("=")[0].casefold() in FAILURE_FIELDS)):
            events.append(line.split(":", 1)[0] + " failure-detail-redacted")
    return events


def verdict(raw, sdk, suite):
    if sdk < 19 or suite not in ("candidate", "baseline"):
        raise ValueError("invalid SDK/suite")
    expected = {k: "COMPLETE_HASH" for k in COMPLETE}
    expected.update({"long-270MiB": "PREFIX_ONLY", "offline-long": "PIXELS_CLOCK",
                     "dash-cache": "MUX_PIXELS_CLOCK" if sdk >= 25 else "NOT_RUN_API_LT25"})
    data, cases, resumed = {}, {}, set()
    starts = ends = done = summary = run_header = result_stream = 0
    for line in raw.splitlines():
        if done and line.strip():
            raise ValueError("unexpected output after instrumentation finished")
        if line.startswith(("INSTRUMENTATION_FAILED:", "INSTRUMENTATION_ABORTED:",
                            "FAILURES!!!", "INSTRUMENTATION_RESULT: shortMsg=")):
            raise ValueError("instrumentation failed or aborted")
        if line.startswith("INSTRUMENTATION_STATUS: "):
            k, sep, v = line[len("INSTRUMENTATION_STATUS: "):].partition("=")
            if k.casefold() in FAILURE_FIELDS:
                raise ValueError("instrumentation failure field contradicts success")
            if not sep or k in data or ends:
                raise ValueError("malformed/duplicate status field")
            data[k] = v
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            if not re.fullmatch(r"INSTRUMENTATION_STATUS_CODE: -?[0-9]{1,3}", line):
                raise ValueError("malformed instrumentation status code")
            code = int(line.split(": ", 1)[1])
            if done:
                raise ValueError("status after termination")
            if code == 2 and data == {"cacheRun": f"{suite}:{sdk}"} and starts == 1 and not ends and not run_header:
                run_header += 1
            elif code == 2 and set(data) == {"cacheResume"} and run_header and starts == 1 and not ends:
                name = data["cacheResume"]
                if name not in NORMAL_RESUME[suite] or name in resumed or name in cases:
                    raise ValueError("unexpected, duplicate or late normal resume witness")
                resumed.add(name)
            elif code == 2 and set(data) == {"cacheCase"} and run_header:
                k, sep, v = data["cacheCase"].partition(":")
                if not sep or expected.get(k) != v or k in cases or starts != 1 or ends:
                    raise ValueError("unexpected or duplicate cache evidence")
                cases[k] = v
            elif code in (0, 1) and data.get("class") == CLASS and data.get("test") == METHOD:
                if data.get("numtests") != "1" or data.get("current") != "1":
                    raise ValueError("expected exactly one test")
                if code == 1 and not starts and not ends:
                    starts += 1
                elif code == 0 and starts == 1 and not ends and cases == expected and resumed == NORMAL_RESUME[suite]:
                    ends += 1
                else:
                    raise ValueError("out of order test lifecycle or missing case")
            else:
                raise ValueError(f"unexpected method, failure, skip or status code {code}")
            data = {}
        elif line.startswith("INSTRUMENTATION_RESULT: "):
            if not line.startswith("INSTRUMENTATION_RESULT: stream=") or not ends or result_stream or data:
                raise ValueError("unexpected result bundle or ordering")
            result_stream = 1
        elif re.fullmatch(r"\s*OK \(1 test\)\s*", line):
            if not result_stream or summary:
                raise ValueError("JUnit summary outside final result stream")
            summary += 1
        elif line.startswith("INSTRUMENTATION_CODE: "):
            if line.strip() != "INSTRUMENTATION_CODE: -1" or result_stream != 1 or summary != 1:
                raise ValueError("abnormal instrumentation result")
            done += 1
    if (starts, ends, done, summary) != (1, 1, 1, 1) or data:
        raise ValueError("incomplete or ambiguous instrumentation result")
    return {"sdk": sdk, "suite": suite, "executed_methods": 1, "scenarios": cases,
            "verified_normal_resume": sorted(resumed)}


if __name__ == "__main__":
    a = argparse.ArgumentParser(description=__doc__)
    a.add_argument("sdk", type=int)
    a.add_argument("suite", choices=("candidate", "baseline"))
    a.add_argument("--diagnostic-only", action="store_true", help="redacted trace only, never a verdict")
    args = a.parse_args()
    raw = sys.stdin.read()
    print(json.dumps({"cache_protocol": diagnostic(raw)}, sort_keys=True), file=sys.stderr)
    if args.diagnostic_only:
        sys.exit(0)
    try:
        print(json.dumps(verdict(raw, args.sdk, args.suite), sort_keys=True))
    except ValueError as err:
        sys.exit("Cache evidence rejected: " + str(err))

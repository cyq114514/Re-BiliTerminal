"""Parse raw AndroidJUnitRunner protocol; adb successful exit is not a test verdict."""
import argparse
import json
import re
import sys

CLASS = "com.RobinNotBad.BiliClient.service.DownloadCacheAcceptanceDeviceTest"
METHOD = "realServicePersistsValidatedRangesAndRendersLongOfflineFile"
COMPLETE = ("short-default", "long-default", "long-explicit-on", "long-explicit-off",
            "long-no-validator", "long-wrong206", "long-changed-representation")


def verdict(raw, sdk, suite):
    if sdk < 19 or suite not in ("candidate", "baseline"):
        raise ValueError("invalid SDK/suite")
    expected = {k: "COMPLETE_HASH" for k in COMPLETE}
    expected.update({"long-270MiB": "PREFIX_ONLY", "offline-long": "PIXELS_CLOCK",
                     "dash-cache": "MUX_PIXELS_CLOCK" if sdk >= 25 else "NOT_RUN_API_LT25"})
    data, cases = {}, {}
    starts = ends = done = summary = run_header = 0
    for line in raw.splitlines():
        if line.startswith(("INSTRUMENTATION_FAILED:", "INSTRUMENTATION_ABORTED:",
                            "FAILURES!!!", "INSTRUMENTATION_RESULT: shortMsg=")):
            raise ValueError("instrumentation failed or aborted")
        if line.startswith("INSTRUMENTATION_STATUS: "):
            k, sep, v = line[len("INSTRUMENTATION_STATUS: "):].partition("=")
            if not sep or k in data:
                raise ValueError("malformed/duplicate status field")
            data[k] = v
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            code = int(line.split(": ", 1)[1])
            if done:
                raise ValueError("status after termination")
            if code == 2 and data == {"cacheRun": f"{suite}:{sdk}"} and starts == 1 and not ends and not run_header:
                run_header += 1
            elif code == 2 and set(data) == {"cacheCase"} and run_header:
                k, sep, v = data["cacheCase"].partition(":")
                if not sep or expected.get(k) != v or k in cases or starts != 1 or ends:
                    raise ValueError(f"unexpected cache evidence {k!r}")
                cases[k] = v
            elif code in (0, 1) and data.get("class") == CLASS and data.get("test") == METHOD:
                if data.get("numtests") != "1" or data.get("current") != "1":
                    raise ValueError("expected exactly one test")
                if code == 1 and not starts and not ends:
                    starts += 1
                elif code == 0 and starts == 1 and not ends and cases == expected:
                    ends += 1
                else:
                    raise ValueError("out of order test lifecycle or missing case")
            else:
                raise ValueError(f"unexpected method, failure, skip or status code {code}")
            data = {}
        elif re.fullmatch(r"\s*OK \(1 test\)\s*", line):
            summary += 1
        elif line.startswith("INSTRUMENTATION_CODE: "):
            if line.strip() != "INSTRUMENTATION_CODE: -1" or not ends:
                raise ValueError("abnormal instrumentation result")
            done += 1
    if (starts, ends, done, summary) != (1, 1, 1, 1) or data:
        raise ValueError("incomplete or ambiguous instrumentation result")
    return {"sdk": sdk, "suite": suite, "executed_methods": 1, "scenarios": cases}


if __name__ == "__main__":
    a = argparse.ArgumentParser(description=__doc__)
    a.add_argument("sdk", type=int)
    a.add_argument("suite", choices=("candidate", "baseline"))
    args = a.parse_args()
    try:
        print(json.dumps(verdict(sys.stdin.read(), args.sdk, args.suite), sort_keys=True))
    except ValueError as err:
        sys.exit("Cache evidence rejected: " + str(err))

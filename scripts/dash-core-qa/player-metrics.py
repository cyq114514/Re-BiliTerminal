"""Extract descriptive observations from local, untrusted fixture artifacts.

Historical reports do not attest commit, run, runner image or job conclusion. No
comparison or latency gate is provided until CI itself binds those facts to the bytes.
"""
import argparse
import json
import re
import sys
from pathlib import Path

MILLIS = ("prepareMs", "startPixelMs", "seekPixelMs", "clockAdvanceMs", "videoBufferMs",
          "audioBufferMs", "procCpuMs")
KEYS = (*MILLIS, "rssBeforeKiB", "rssAfterKiB")
HASH = r"[a-fA-F0-9]{64}"
# Android can report unavailable (-1) for some observational counters. Do not coerce to zero.
OPTIONAL = {"videoBufferMs", "audioBufferMs", "rssBeforeKiB", "rssAfterKiB"}


def read_sample(path, sdk, lane):
    lines = [s.partition("PASS DASH-PIXELS ")[2] for s in path.read_text().splitlines()
             if "PASS DASH-PIXELS " in s]
    if len(lines) != 1:
        raise ValueError(f"{path.name}: expected exactly one device success record")
    pairs = re.findall(r"(\w+)=([^\s]+)", lines[0])
    row = dict(pairs)
    if len(row) != len(pairs):
        raise ValueError(f"{path.name}: duplicate evidence field")
    if (row["api"], row["lane"], row["observation"], row["decoder"], row["fixture"]) != (
            str(sdk), lane, "surface-pixel", "software", "320x180"):
        raise ValueError(f"{path.name}: wrong profile")
    warm = row["p2WarmFixture"]
    if warm not in {"true", "false"}:
        raise ValueError("invalid prewarm flag")
    values = {}
    for k in KEYS:
        n = int(row[k])
        if n < 0 and k not in OPTIONAL:
            raise ValueError(f"invalid {k}")
        values[k] = n if n >= 0 else None
    if values["clockAdvanceMs"] < 300:
        raise ValueError("clock evidence below functional fixture assertion")
    return {"lane": lane, "prewarmed": warm == "true", "values": values}


def extract(directory, sdk):
    if sdk not in (19, 21, 28):
        raise ValueError("unsupported SDK")
    fixture = json.loads((directory / "fixture.json").read_text())
    hashes = {k: fixture[k]["sha256"] for k in ("video", "audio")}
    if not all(re.fullmatch(HASH, v) for v in hashes.values()):
        raise ValueError("missing fixture hashes")
    lanes = ["default", "old", "indexed", "indexed302", "p2"]
    cases = [(l, l+".txt") for l in lanes]
    if sdk != 19:
        cases += [("p2rapid", f"p2rapid-{i}.txt") for i in (6, 7)]
    return {"schema": 1, "sdk": sdk, "reportedFixtureSha256": hashes,
            "provenance": "local_files_unattested", "comparison_eligible": False,
            "job_conclusion": "not_verified", "samples": [read_sample(directory / f, sdk, l) for l, f in cases]}


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("directory", type=Path, help="unpacked dash-core-api-N artifact")
    p.add_argument("--sdk", type=int, required=True)
    z = p.parse_args()
    try:
        print(json.dumps(extract(z.directory, z.sdk), sort_keys=True, indent=2))
    except (OSError, ValueError, TypeError, KeyError) as err:
        sys.exit(f"Invalid player evidence: {err}")

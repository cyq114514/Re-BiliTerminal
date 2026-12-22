"""Report existing IJK fixture observations. No fixed latency gate or production traffic."""
import argparse
import collections
import json
import re
import statistics
import sys
from pathlib import Path

MILLIS = ("prepareMs", "startPixelMs", "seekPixelMs", "clockAdvanceMs", "videoBufferMs",
          "audioBufferMs", "procCpuMs")
KEYS = (*MILLIS, "rssBeforeKiB", "rssAfterKiB")
ENV_KEYS = {"system_image_revision", "emulator_version", "abi", "renderer",
            "runner_image_version", "runner_cpu", "test_apk_variant"}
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


def env_meta(meta):
    if meta is not None and (not isinstance(meta, dict) or set(meta) != ENV_KEYS or not all(
            isinstance(v, str) and re.fullmatch(r"[a-zA-Z0-9._: +/@()-]{1,100}", v)
            for v in meta.values())):
        raise ValueError("incomplete or invalid environment identity")
    return meta


def extract(directory, sdk, sha, run, meta):
    if sdk not in (19, 21, 28) or not re.fullmatch(r"[a-f0-9]{40}", sha):
        raise ValueError("invalid SDK/SHA")
    if not re.fullmatch(r"[0-9]+-[0-9]+", run):
        raise ValueError("expected GitHub run ID-attempt")
    fixture = json.loads((directory / "fixture.json").read_text())
    hashes = {k: fixture[k]["sha256"] for k in ("video", "audio")}
    if not all(re.fullmatch(HASH, v) for v in hashes.values()):
        raise ValueError("missing fixture hashes")
    lanes = ["default", "old", "indexed", "indexed302", "p2"]
    cases = [(l, l+".txt") for l in lanes]
    if sdk != 19:
        cases += [("p2rapid", f"p2rapid-{i}.txt") for i in (6, 7)]
    return {"schema": 1, "sha": sha, "run": run, "sdk": sdk, "fixtureSha256": hashes,
            "environment": env_meta(meta), "samples": [read_sample(directory / f, sdk, l) for l, f in cases]}


def cohort(reports):
    seen = set()
    grouped = collections.defaultdict(list)
    for r in reports:
        identity = (r["run"].split("-")[0], r["sdk"])
        if identity in seen:
            raise ValueError("duplicate run ID/SDK (retries are not independent runs)")
        seen.add(identity)
        meta = env_meta(r["environment"])
        if r["schema"] != 1 or meta is None:
            raise ValueError("no comparable environment identity; raw observations only")
        by_run = collections.defaultdict(list)
        for s in r["samples"]:
            key = json.dumps([r["sdk"], r["fixtureSha256"], meta, s["lane"], s["prewarmed"]],sort_keys=True)
            by_run[key].append(s["values"])
        for key, rows in by_run.items():
            # Repetitions inside one device job count as one observation, not independent runs.
            grouped[key].append({k: statistics.median(v) if (v:=[r[k] for r in rows if r[k] is not None])
                                 else None for k in KEYS})
    return grouped


def compare(base, candidate):
    if len({r["sha"] for r in base}) != 1 or len({r["sha"] for r in candidate}) != 1:
        raise ValueError("do not pool different commits within a cohort")
    if {r["run"].split("-")[0] for r in base} & {r["run"].split("-")[0] for r in candidate}:
        raise ValueError("baseline and candidate are not independent runs")
    a, b = cohort(base), cohort(candidate)
    result = []
    for k in sorted(a.keys() | b.keys()):
        row = {"profile":json.loads(k), "baselineRuns":len(a[k]), "candidateRuns":len(b[k])}
        medians = {}
        for field in KEYS:
            x = [s[field] for s in a[k] if s[field] is not None]
            y = [s[field] for s in b[k] if s[field] is not None]
            if min(len(x),len(y)) < 5:
                continue
            mx, my = statistics.median(x), statistics.median(y)
            medians[field] = {"baselineMedian":mx, "candidateMedian":my, "delta":my-mx,
                              "baselineMedianAbsDev":statistics.median(abs(t-mx) for t in x),
                              "candidateMedianAbsDev":statistics.median(abs(t-my) for t in y)}
        row.update(status="descriptive_only" if medians else "insufficient_matched_samples", metrics=medians)
        result.append(row)
    return {"schema":1, "comparisons":result}


if __name__ == "__main__":
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest="command",required=True)
    e=sub.add_parser("extract",help="extract an unpacked dash-core-api-N artifact")
    e.add_argument("directory", type=Path); e.add_argument("--sdk",type=int,required=True)
    e.add_argument("--sha",required=True); e.add_argument("--run",required=True,help="numeric GitHub run ID-attempt")
    e.add_argument("--environment",type=Path,help="exact image/runner metadata JSON; omit for raw reporting")
    c=sub.add_parser("compare",help="matched descriptive medians; no pass/fail latency threshold")
    c.add_argument("--baseline",type=Path,nargs="+",required=True)
    c.add_argument("--candidate",type=Path,nargs="+",required=True)
    z=p.parse_args()
    try:
        if z.command=="extract":
            report=extract(z.directory,z.sdk,z.sha,z.run,json.loads(z.environment.read_text()) if z.environment else None)
        else:
            report=compare(*[[json.loads(f.read_text()) for f in files] for files in (z.baseline,z.candidate)])
        print(json.dumps(report,sort_keys=True,indent=2))
    except (OSError,ValueError,TypeError,KeyError) as err:
        sys.exit(f"Invalid player evidence: {err}")

"""Offline phase-B core (NOT a trusted producer or public admission endpoint).

The *integration* must resolve PlatformReceipt exclusively from authenticated
GitHub run/attempt/jobs/artifact/checkout records in a trusted default-branch
job. Never load that object from the PR, archive, a CLI claim or a report.
There is deliberately no CLI, gate or production receipt adapter yet.
"""
from collections import defaultdict
from dataclasses import dataclass
from hashlib import sha256
from io import BytesIO
import json
import re
import statistics
from zipfile import ZipFile

REPO = "cyq114514/Re-BiliTerminal"
WORKFLOW = ".github/workflows/indexed-dash-compat.yml"
CORE = ("default", "old", "indexed", "indexed302", "p2")
TIMES = ("prepareMs", "startPixelMs", "seekPixelMs")
PROFILE = {"guest_fingerprint", "system_image_revision", "emulator_build", "abi",
           "renderer", "runner_image_revision", "runner_cpu", "native_decoder_build"}
MISSING = {"unknown", "default", "latest", "none", "unavailable", "example", "placeholder"}


def need(ok, reason):
    if not ok:
        raise ValueError(reason)


def digest(x, size):
    return type(x) is str and bool(re.fullmatch(r"[a-f0-9]{%d}" % size, x))


@dataclass(frozen=True)
class PlatformReceipt:
    # Internal trusted-adapter result, distinct from runner manifest in downloaded ZIP.
    repo: str
    repo_id: int
    workflow: str
    workflow_id: int
    run: int
    attempt: int
    job: int
    artifact: int
    sdk: int
    conclusion: str
    head_sha: str
    tested_sha: str
    tested_base: str
    image_profile: dict             # independently resolved by trusted runner/capture step
    approved_protocol: str          # allowlisted hash of test/probe/fixture scripts
    fixture: dict                   # matched against deterministic protocol fixture hashes
    artifact_name: str
    artifact_digest: str            # from artifact REST, NOT self-hash in manifest
    merge_verified: bool            # event-specific checkout and parents verified
    job_owns_artifact: bool         # same attempt's device job + immutable upload id verified


def _profile(value):
    need(isinstance(value,dict) and set(value)==PROFILE, "incomplete execution profile")
    for v in value.values():
        need(isinstance(v,str) and 2<=len(v)<=200 and v.strip()==v and v.lower() not in MISSING,
             "missing execution profile field")
    return tuple(sorted(value.items()))


def receipt_and_manifest(receipt, archive):
    """Validate join using real ZIP bytes before reading bounded public members only."""
    r=receipt
    need(r.repo==REPO and r.workflow==WORKFLOW and all(type(n) is int and n>0 for n in
        (r.repo_id,r.workflow_id,r.run,r.attempt,r.job,r.artifact)), "wrong scope")
    need(r.sdk in (19,21,28) and r.conclusion=="success" and r.merge_verified is True
         and r.job_owns_artifact is True, "unbound job or candidate")
    need(all(digest(x,40) for x in (r.head_sha,r.tested_sha,r.tested_base)) and
         digest(r.approved_protocol,64), "invalid checkout or protocol")
    need(r.artifact_name==f"dash-core-api-{r.sdk}-r{r.run}-a{r.attempt}", "legacy or ambiguous attempt")
    need(len(archive)<=8*1024*1024 and r.artifact_digest=="sha256:"+sha256(archive).hexdigest(),
         "archive digest mismatch")
    profile=_profile(r.image_profile)
    need(isinstance(r.fixture,dict) and set(r.fixture)=={"audio","video"} and
         all(digest(x,64) for x in r.fixture.values()), "fixture identity missing")
    with ZipFile(BytesIO(archive)) as z:
        def read(name, limit):
            matches=[i for i in z.infolist() if i.filename==name]
            need(len(matches)==1 and 0<matches[0].file_size<=limit, "missing, duplicate or oversized evidence")
            return z.read(matches[0])
        # No extractall, shell command, executable/HTML, or expansion of unknown members.
        m=json.loads(read("platform-manifest-v1.json",8192))
        expected={"schema":1,"repo_id":r.repo_id,"workflow_id":r.workflow_id,"run":r.run,
            "attempt":r.attempt,"job":r.job,"sdk":r.sdk,"head_sha":r.head_sha,"tested_sha":r.tested_sha,
            "tested_base":r.tested_base,"protocol":r.approved_protocol,"profile":r.image_profile,"fixture":r.fixture}
        # Strict JSON wire types (True is otherwise equal to Python int 1).
        need(json.dumps(m,sort_keys=True)==json.dumps(expected,sort_keys=True),"manifest differs from platform")
        fixture=json.loads(read("fixture.json",8192))
        need(all(fixture[k]["sha256"]==r.fixture[k] for k in ("video","audio")),"unapproved media")
        cases=[(k,k+".txt") for k in CORE]
        if r.sdk>19: cases.extend([("p2rapid","p2rapid-6.txt"),("p2rapid","p2rapid-7.txt")])
        per_job=defaultdict(list)
        for lane, name in cases:
            lines=[s.partition("PASS DASH-PIXELS ")[2] for s in read(name,512*1024).decode().splitlines()
                   if "PASS DASH-PIXELS " in s]
            need(len(lines)==1,"missing/duplicate success marker")
            fields=re.findall(r"(\w+)=(\S+)",lines[0]); v=dict(fields)
            need(len(fields)==len(v) and (v["lane"],v["api"],v["decoder"],v["observation"],v["fixture"])==
                 (lane,str(r.sdk),"software","surface-pixel","320x180"), "wrong observed lane")
            warm=v["p2WarmFixture"]
            need(warm in ("true","false") and int(v["clockAdvanceMs"])>=300,"unverified clock/warm state")
            times=tuple(int(v[k]) for k in TIMES)
            need(all(0<=x<=3600_000 for x in times),"invalid timing")
            key=(r.repo_id,r.workflow_id,r.approved_protocol,r.sdk,profile,tuple(sorted(r.fixture.items())),lane,warm)
            per_job[key].append(times)
    # p2rapid's two on-device repetitions are not two independently queued jobs.
    return {k:tuple(statistics.median(y) for y in zip(*xs)) for k,xs in per_job.items()}


def describe(base, candidate):
    """Prototype: operate only on receipts+ZIPs from the trusted adapter, no importable report shortcut."""
    seen=set()
    def group(records):
        cohorts=defaultdict(list)
        need(records and len({r.tested_sha for r,_ in records})==1,"cannot pool different tested commits")
        for r,raw in records:
            ident=(r.repo_id,r.run,r.sdk)
            need(ident not in seen,"retry/duplicate run ID and SDK cannot add an independent sample")
            seen.add(ident)
            for k,v in receipt_and_manifest(r,raw).items():cohorts[k].append(v)
        return cohorts
    left,right=group(base),group(candidate)
    out=[]
    for k in sorted(left.keys() | right.keys()):
        a,b=left[k],right[k]
        row={"sdk":k[3],"profile":dict(k[4]),"lane":k[-2],"prewarmed":k[-1],"baseline_n":len(a),"candidate_n":len(b)}
        if min(len(a),len(b))<5:row["status"]="insufficient_matched_runs"
        else:
            stats={}
            for i,name in enumerate(TIMES):
                v,w=[x[i] for x in a],[x[i] for x in b]
                m,n=statistics.median(v),statistics.median(w)
                stats[name]={"baseline_median":m,"candidate_median":n,"delta":n-m,
                             "baseline_mad":statistics.median(abs(x-m) for x in v),
                             "candidate_mad":statistics.median(abs(x-n) for x in w)}
            row.update(status="descriptive_only",metrics=stats)
        out.append(row)
    return out

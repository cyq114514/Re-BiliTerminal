"""Verify both same-build API19 shards and export the compatibility report layout."""
import json
from pathlib import Path
import re
import shutil
import sys

def required(ok, msg):
    if not ok: raise ValueError(msg)

def j(p): return json.loads(p.read_text())
def identity(d):
    hs = (d/"apk-sha256.txt").read_text().splitlines()
    required(len(hs)==2 and len(set(hs))==2 and all(re.fullmatch(r"[0-9a-f]{64}",h) for h in hs),"missing APK identity")
    return hs
def stages(shard):
    return (["au-boot","pre-square","post-square","pre-round","post-round","au-end"] if shard=="au" else ["core-boot","core-end"])
def validate_shard(d, shard):
    dims = "240x240" if shard=="au" else "320x640"
    for phase in ("boot","end"):
        stage=shard+"-"+phase
        expected={"avd":"dash_"+shard+"19","serial":"emulator-"+("5554" if shard=="au" else "5556"),"geometry":[{"Physical":dims},{"Physical":"160"}],"stage":stage}
        required(j(d/("kitkat-geometry-"+stage+".json"))==expected,"unverified "+stage)
    required(not (d/"kitkat-os-failed.txt").exists(),"observed system crash")
    for stage in stages(shard):
        required(j(d/("kitkat-os-"+stage+".json"))=={"acore_crash":False,"os_dialog":False,"acore_frames":[]},"OS evidence "+stage)
    return identity(d)

def cases():
    for shape in ("square","round"):
        yield "au", "au-"+shape+".txt","PASS AU api=19 shape="+shape+" "
    yield "core","ugc-mirror.txt","PASS UGC-MIRROR api=19 "
    for file,marker in (("proxy","NATIVE-PROXY"),("proxy-fails","NATIVE-PROXY-STOP")):
        yield "core","native-single-file-"+file+".txt","PASS "+marker+" api=19 "
    for lane in ("default","old","indexed","indexed302","p2"):
        yield "core",lane+".txt","PASS DASH-PIXELS lane="+lane+" api=19 "
    for mode in ("transport","native-soft"):
        yield "core","short-"+mode+".txt","PASS SHORT-TRANSPORT api=19 pixels+clock credentials=0 mode="+mode

def contradicted(line):
    # adb shell-v1 / custom Instrumentation may omit a result code. Never invent one.
    # An explicit conflict, however, cannot be reconciled with an earlier PASS.
    t = line.strip()
    if "FAIL:" in t or t.startswith(("INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED")):
        return True
    if "Process crashed" in t or re.search(r"(?:^|[ :])shortMsg\s*=",t):
        return True
    return t.startswith("INSTRUMENTATION_CODE") and not re.fullmatch(r"INSTRUMENTATION_CODE:\s*-1",t)

def export(root):
    au,core=root/"au",root/"core"
    a,b=validate_shard(au,"au"),validate_shard(core,"core")
    required(a==b,"different APK pair")
    af,cf=j(au/"fixture.json"),j(core/"fixture.json")
    required(af==cf and all(re.fullmatch(r"[0-9a-f]{64}",af[k]["sha256"]) for k in ("audio","video")),"different/missing media fixture")
    copies=[(core,"fixture.json"),(core,"origin.jsonl"),(au,"au-screen.txt"),(au,"au-square-logcat.txt"),(au,"au-round-logcat.txt")]
    for shard,f,marker in cases():
        d=root/shard;lines=(d/f).read_text().splitlines()
        required(sum(s.startswith(marker) for s in lines)==1 and not any(contradicted(s) for s in lines),"missing/contradicted "+f)
        copies.append((d,f))
    # Only selected names from each shard project to the old single-directory contract.
    # Nested originals (incl. guest identities, logs, AU origin) remain in the artifact.
    for d,f in copies:
        required((d/f).is_file() and not (root/f).exists(),"missing or duplicate "+f)
    for d,f in copies: shutil.copyfile(d/f,root/f)
    (root/"kitkat-combined.json").write_text(json.dumps({"schema":1,"api":19,"apk_sha256":a,"cases":[f for _,f,_ in cases()],"gates":["au","core"]},sort_keys=True)+"\n")

if __name__=="__main__":export(Path(sys.argv[1]))

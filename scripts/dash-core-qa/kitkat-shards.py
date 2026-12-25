"""Verify both same-build native AU/core shards and export compatibility evidence."""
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

def cases(api=19):
    for shape in ("square","round"):
        yield "au", "au-"+shape+".txt",f"PASS AU api={api} shape={shape} "
        yield "au", "au-queue-"+shape+".txt",f"PASS AU-QUEUE api={api} shape={shape} deepLink=true card=true stalePageRejected=true pauseResume=true background=true completion=true credentials=0 gainBeforeStart=0:1 nativeSame=true oldSuccessRejected=true oldFailureRejected=true stalePartsRejected=true explicitRepeat=true independentModes=true coldStart=true"
    yield "au","au-round-animation.txt",f"PASS AU-ANIMATION api={api} shape=round viewport=240x240 density=288 horizontal+vertical-lock=true transition=true fastSwipe=true staleTapRejected=true gain=41:42"
    if api in (19,21):
        yield "core","ugc-mirror.txt",f"PASS UGC-MIRROR api={api} "
        for file,marker in (("proxy","NATIVE-PROXY"),("proxy-fails","NATIVE-PROXY-STOP")):
            yield "core","native-single-file-"+file+".txt",f"PASS {marker} api={api} "
    for lane in ("default","old","indexed","indexed302","p2"):
        yield "core",lane+".txt",f"PASS DASH-PIXELS lane={lane} api={api} "
    if api!=19:
        for i in (6,7):yield "core",f"p2rapid-{i}.txt",f"PASS DASH-PIXELS lane=p2rapid api={api} "
    for mode in (("transport","native-soft") if api in (19,21) else ("relay-refresh",)):
        yield "core","short-"+mode+".txt",f"PASS SHORT-TRANSPORT api={api} pixels+clock credentials=0 mode={mode}"

def contradicted(line):
    # adb shell-v1 / custom Instrumentation may omit a result code. Never invent one.
    # An explicit conflict, however, cannot be reconciled with an earlier PASS.
    t = line.strip()
    if "FAIL:" in t or t.startswith(("INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED")):
        return True
    if "Process crashed" in t or re.search(r"(?:^|[ :])shortMsg\s*=",t):
        return True
    return t.startswith("INSTRUMENTATION_CODE") and not re.fullmatch(r"INSTRUMENTATION_CODE:\s*-1",t)

def validate_native_shard(d,shard):
    boot=(d/"native-geometry-boot.txt").read_text()
    end=(d/"native-geometry-end.txt").read_text()
    required(boot==end,"native geometry changed")
    if shard=="au":
        required(boot=="Physical size: 240x240\nPhysical density: 160\n","wrong native AU viewport")
    else:
        m=re.fullmatch(r"Physical size: ([1-9][0-9]*)x([1-9][0-9]*)\nPhysical density: [1-9][0-9]*\n",boot)
        required(m and int(m[2])>int(m[1]),"wrong stock core viewport")
    return identity(d)

MORE_FRAMES = ("lyrics","more","lyrics-seek","lyrics-manual","lyrics-follow","sort-before","sort-after","more-order")
MORE_RECEIPTS = [
    "PLAYER_MORE_QA "+owner+" holdEarly=true holdOnce=true cancelled=true pageOwner=true focusOwner=true realSort=true applied=true refocus=true seekCancel=true"
    for owner in ("music","queue")
] + ["PLAYER_MORE_STALE_SEEK queue nativeReplacement=true deferredDown=true lateUp=true rejected=true"]

def raw_terminal(lines):
    clean=[s.strip() for s in lines if s.strip()]
    return (bool(clean) and clean[-1]=="INSTRUMENTATION_CODE: -1"
            and sum(s.startswith("INSTRUMENTATION_CODE:") for s in clean)==1
            and not any(re.search(r"^INSTRUMENTATION_STATUS_CODE: -|^INSTRUMENTATION_(?:STATUS|RESULT): (?:stack|Error|error|shortMsg)=|^FAIL |^java\..*(?:Exception|Error)",s) for s in clean))

def export(root,api=19):
    required(api in (19,21,28),"unknown API")
    au,core=root/"au",root/"core"
    if api==19:
        a,b=validate_shard(au,"au"),validate_shard(core,"core")
    else:
        a,b=validate_native_shard(au,"au"),validate_native_shard(core,"core")
    required(a==b,"different APK pair")
    af,cf=j(au/"fixture.json"),j(core/"fixture.json")
    required(af==cf and all(re.fullmatch(r"[0-9a-f]{64}",af[k]["sha256"]) for k in ("audio","video")),"different/missing media fixture")
    copies=[(core,"fixture.json"),(core,"origin.jsonl"),(au,"au-screen.txt"),(au,"au-square-logcat.txt"),(au,"au-round-logcat.txt")]
    for shard,f,marker in cases(api):
        d=root/shard;lines=(d/f).read_text().splitlines()
        required(sum(s.startswith(marker) for s in lines)==1 and not any(contradicted(s) for s in lines),"missing/contradicted "+f)
        if api!=19 or f=="au-round-animation.txt" or f.startswith("au-queue-"):required(raw_terminal(lines),"missing/contradicted raw terminal "+f)
        if f=="au-round-animation.txt":
            compact=[s.strip() for s in lines if s.strip()]
            terminal=compact.index("INSTRUMENTATION_CODE: -1")
            receipts=[]
            for index,line in enumerate(compact):
                if line.startswith(("PLAYER_MORE_QA ","PLAYER_MORE_STALE_SEEK ")):
                    required(0<index<terminal-1 and compact[index-1]=="INSTRUMENTATION_STATUS: stream="
                             and compact[index+1]=="INSTRUMENTATION_STATUS_CODE: 2",
                             "unpaired actual More / lyric receipt")
                    receipts.append(line)
            required(receipts==MORE_RECEIPTS, "missing, repeated or out-of-order actual More / lyric receipts")
        copies.append((d,f))
    for surface in ("music","queue"):
        for view in MORE_FRAMES + (("stale-seek",) if surface=="queue" else ()):
            f=f"au-animation-{surface}-{view}.png"
            b=(au/f).read_bytes()
            required(b.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and b.endswith(b"\0\0\0\0IEND\xaeB`\x82")
                     and (int.from_bytes(b[16:20],"big"),int.from_bytes(b[20:24],"big"))==(240,240),"wrong actual frame "+f)
            copies.append((au,f))
    copies.append((au,"au-round-animation-logcat.txt"))
    for shape in ("square","round"):
        copies.append((au,"au-queue-"+shape+"-logcat.txt"))
        for stage in ("pause","resume","repeat","once"):
            f=f"au-queue-{shape}-{stage}.png"
            b=(au/f).read_bytes()
            required(b.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and b.endswith(b"\0\0\0\0IEND\xaeB`\x82")
                     and (int.from_bytes(b[16:20],"big"),int.from_bytes(b[20:24],"big"))==(240,240),"wrong actual control frame "+f)
            copies.append((au,f))
    # Only selected names from each shard project to the old single-directory contract.
    # Nested originals (incl. guest identities, logs, AU origin) remain in the artifact.
    for d,f in copies:
        required((d/f).is_file() and not (root/f).exists(),"missing or duplicate "+f)
    for d,f in copies: shutil.copyfile(d/f,root/f)
    combined="kitkat-combined.json" if api==19 else "legacy-native-combined.json"
    (root/combined).write_text(json.dumps({"schema":1,"api":api,"apk_sha256":a,"cases":[f for _,f,_ in cases(api)],"gates":["au","core"]},sort_keys=True)+"\n")

if __name__=="__main__":export(Path(sys.argv[1]),int(sys.argv[2]) if len(sys.argv)>2 else 19)

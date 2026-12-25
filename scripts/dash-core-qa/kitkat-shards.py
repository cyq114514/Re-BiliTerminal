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
COVER_FRAMES = ("cover-a","cover-b","cover-pause-target","cover-resume-target","lyrics-wrap","lyrics-wrap-static","lyrics-wrap-boundary")
MORE_RECEIPTS = [
    "PLAYER_MORE_QA "+owner+" holdEarly=true holdOnce=true cancelled=true pageOwner=true focusOwner=true realSort=true applied=true refocus=true seekCancel=true"
    for owner in ("music","queue")
] + ["PLAYER_MORE_STALE_SEEK queue nativeReplacement=true deferredDown=true lateUp=true rejected=true"]

def raw_terminal(lines):
    clean=[s.strip() for s in lines if s.strip()]
    return (bool(clean) and clean[-1]=="INSTRUMENTATION_CODE: -1"
            and sum(s.startswith("INSTRUMENTATION_CODE:") for s in clean)==1
            and not any(re.search(r"^INSTRUMENTATION_STATUS_CODE: -|^INSTRUMENTATION_(?:STATUS|RESULT): (?:stack|Error|error|shortMsg)=|^FAIL |^java\..*(?:Exception|Error)",s) for s in clean))

def cover_transport_receipt(lines):
    # A separate sanitized threadtime section follows the original logcat;
    # overall PASS/PNG presence cannot substitute for ordered real input.
    tagged=[x for x in lines if x.startswith("COVER_DIAG")]
    summary="COVER_DIAG summary begin=1 end=1 malformed=0 complete=true"
    required(bool(tagged) and tagged[-1]==summary
             and sum(x.startswith("COVER_DIAG summary ") for x in tagged)==1,
             "incomplete cover lifecycle receipt")
    prefix=re.compile(r"COVER_DIAG \d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3} (.+)")
    matches=[prefix.fullmatch(x) for x in tagged[:-1]]
    required(all(matches),"malformed cover lifecycle record")
    rows=[m[1] for m in matches]
    num=r"-?\d+"
    boolval=r"(?:true|false)"
    stages=("fixture-start","pixel-pair","pause-before","pause-observation","pause-inject",
            "pause-after","pause-sample","resume-before","resume-observation","resume-inject","resume-after")
    native_pattern=re.compile(
        rf"COVER_NATIVE_STATE stage=(?P<stage>{'|'.join(stages)}) mono=(?P<mono>\d+)"
        rf" service=(?P<service>{num}) expected=(?P<expected>{num}) native=(?P<native>{num})"
        rf" song=(?P<song>{num}) expectedSong=(?P<expectedSong>{num}) queue=(?P<queue>{num})"
        rf" index=(?P<index>{num}) generation=(?P<generation>{num}) position=(?P<position>{num})"
        rf" duration=(?P<duration>{num}) remaining=(?P<remaining>{num})"
        rf" servicePlaying=(?P<servicePlaying>{boolval}) nativePlaying=(?P<nativePlaying>{boolval})"
        rf" readable=(?P<readable>{boolval})")
    rect=r"(-?\d+,-?\d+,-?\d+,-?\d+)"
    target_pattern=re.compile(rf"COVER_TOUCH_TARGET stage=(pause|resume) mono=(\d+) x=({num}) y=({num})"
                              rf" prev={rect} play={rect} next={rect}")
    event_pattern=re.compile(rf"COVER_TOUCH_EVENT stage=(pause|resume) action=(down|up|cancel)"
                             rf" hit=(prev|play|next|none|overlap) x=({num}) y=({num}) eventMono=(\d+)"
                             rf" receiveMono=(\d+) handled=({boolval})")
    done_pattern=re.compile(r"COVER_TOUCH_DONE stage=(pause|resume) elapsed=(\d+) down=(\d+) up=(\d+)"
                            r" cancel=(\d+) wrong=(\d+) handled=(\d+)")
    safe_audio=re.compile(r"event=(?:completion|completionIgnored position=\d+ duration=\d+"
        r"|error what=-?\d+ extra=-?\d+ local=(?:true|false) index=\d+"
        r"|prepare local=(?:true|false) index=\d+ candidates=\d+"
        r"|prepared duration=\d+ local=(?:true|false)"
        r"|track item=(?:coverFixture|other) index=\d+ size=\d+"
        r"|localOpen|serviceCreate|queueEnded|emptyQueue|seek position=\d+)")
    def records(pattern):
        return [(i,pattern.fullmatch(row)) for i,row in enumerate(rows) if pattern.fullmatch(row)]
    def one(items):
        required(len(items)==1,"missing/duplicate cover lifecycle receipt")
        return items[0]
    begins=records(re.compile(r"COVER_FIXTURE_BEGIN mono=(\d+)"))
    ends=records(re.compile(r"COVER_FIXTURE_END mono=(\d+)"))
    begin,bm=one(begins);end,em=one(ends)
    required(begin==0 and end==len(rows)-1,"out-of-order cover lifecycle boundary")
    begin_mono,end_mono=int(bm[1]),int(em[1])
    required(begin_mono<=end_mono,"reversed cover fixture clocks")
    state_records=records(native_pattern)
    target_records=records(target_pattern)
    event_records=records(event_pattern)
    done_records=records(done_pattern)
    audio_records=records(safe_audio)
    parsed={i for group in (begins,ends,state_records,target_records,event_records,done_records,audio_records)
            for i,_ in group}
    required(len(parsed)==len(rows),"unknown, rejected or malformed cover lifecycle record")
    owners=[]
    elapsed=[(begin,begin_mono),(end,end_mono)]
    states={stage:[] for stage in stages}
    rank={stage:i for i,stage in enumerate(stages)}
    # The before/observation screenshot probe may repeat, but never reorder
    # the actual one-tap stages or native ownership witnesses.
    rank["pause-observation"]=rank["pause-before"]
    rank["resume-observation"]=rank["resume-before"]
    last_rank=-1
    for i,match in state_records:
        f=match.groupdict();stage=f["stage"]
        required(rank[stage]>=last_rank,"out-of-order cover owner receipt")
        last_rank=rank[stage]
        states[stage].append((i,f))
        elapsed.append((i,int(f["mono"])))
        required(f["readable"]=="true" and f["service"]!="0"
                 and f["native"]==f["expected"]!="0" and f["song"]==f["expectedSong"]!="0"
                 and int(f["index"])>=0 and int(f["generation"])>=0 and int(f["queue"])>=0
                 and int(f["position"])>=0 and int(f["duration"])>=60000
                 and int(f["remaining"])==int(f["duration"])-int(f["position"])
                 and int(f["remaining"])>=0,"cover native owner or clock mismatch")
        owners.append((f["service"],f["native"],f["song"],f["queue"],f["generation"],f["index"]))
    required(len(set(owners))==1,"cover owner changed across actual transport receipt")
    start,sf=one(states["fixture-start"]);pair,pf=one(states["pixel-pair"])
    required(sf["servicePlaying"]==sf["nativePlaying"]==pf["servicePlaying"]==pf["nativePlaying"]=="true"
             and begin<start<pair<end,"missing playing native fixture/pixel pair")
    previous=pair
    last_event_uptime=-1
    for stage,playing in (("pause","true"),("resume","false")):
        before=states[stage+"-before"];observation=states[stage+"-observation"]
        inject,injected=one(states[stage+"-inject"])
        required(bool(before) and bool(observation)
                 and all(previous<i<inject for i,_ in before+observation)
                 and before[0][0]<observation[0][0]
                 and injected["servicePlaying"]==injected["nativePlaying"]==playing
                 and int(injected["remaining"])>=5000,"cover pre-input actual state/remaining mismatch")
        pending=False
        for _,f in sorted(before+observation):
            if f["stage"].endswith("-before"):pending=True
            else:
                required(pending,"unpaired cover compositor observation")
                pending=False
        required(not pending,"cover input lacked final compositor observation")
        ti,tm=one([(i,m) for i,m in target_records if m[1]==stage])
        target_mono,x,y=map(int,tm.groups()[1:4])
        elapsed.append((ti,target_mono))
        boxes=[tuple(map(int,b.split(","))) for b in tm.groups()[4:]]
        def hit(box):return box[0]<=x<box[2] and box[1]<=y<box[3]
        def overlaps(a,b):return a[0]<b[2] and b[0]<a[2] and a[1]<b[3] and b[1]<a[3]
        play=boxes[1]
        required(all(0<=b[0]<b[2]<=240 and 0<=b[1]<b[3]<=240 for b in boxes)
                 and x==(play[0]+play[2])//2 and y==(play[1]+play[3])//2
                 and hit(play) and not hit(boxes[0]) and not hit(boxes[2])
                 and not any(overlaps(boxes[i],boxes[j]) for i,j in ((0,1),(0,2),(1,2))),
                 "cover target was not exact exclusive center")
        events=[(i,m) for i,m in event_records if m[1]==stage]
        required(len(events)==2,"missing/duplicate cover pointer event")
        for (i,event),action in zip(events,("down","up")):
            _,actual,hit_name,ex,ey,event_uptime,receive_mono,handled=event.groups()
            required(actual==action and hit_name=="play" and (int(ex),int(ey))==(x,y)
                     and handled=="true","cover pointer wrong target or not handled")
            # Event uptime and elapsedRealtime are distinct domains. Compare
            # uptime only to uptime; receive times join the elapsed timeline.
            uptime=int(event_uptime)
            required(uptime>=last_event_uptime,"reversed cover event uptime")
            last_event_uptime=uptime
            elapsed.append((i,int(receive_mono)))
        after,_=one(states[stage+"-after"])
        done,dm=one([(i,m) for i,m in done_records if m[1]==stage])
        required(dm.groups()[2:]==("1","1","0","0","2")
                 and int(dm[2])<=end_mono-begin_mono,"invalid actual cover touch counts/time")
        required(previous<inject<ti<events[0][0]<events[1][0]<after<done<end,"out-of-order cover transport")
        if stage=="pause":
            samples=states["pause-sample"]
            required(len(samples)>=2 and all(done<i<end for i,_ in samples),"missing actual pause samples")
            required(all(f["nativePlaying"]==f["servicePlaying"]=="false" for _,f in samples[-2:]),
                     "missing stable actual native pause")
            previous=samples[-1][0]
        else:previous=done
    required(len(target_records)==2 and len(event_records)==4 and len(done_records)==2,
             "extra cover transport receipt")
    ordered=[mono for _,mono in sorted(elapsed)]
    required(all(first<=second for first,second in zip(ordered,ordered[1:])),
             "reversed cover elapsedRealtime receipt")

def lyric_boundary_receipt(compact,api,terminal):
    # One actual paired status after the original More witnesses. This does not
    # replace the complete real 240x240 PNG or Java full unclipped ink checks.
    # Recognize malformed/truncated members of this receipt family as well;
    # an extra partial marker must not be hidden alongside one valid witness.
    def is_boundary_line(line):
        token=line.split(maxsplit=1)[0]
        return (line.startswith("LYRIC_BOUNDARY") or
                (token.startswith("LYRIC") and "LYRIC_BOUNDARY_QA".startswith(token)))
    rows=[(i,x) for i,x in enumerate(compact) if is_boundary_line(x)]
    required(len(rows)==1,"missing/duplicate three-line geometry receipt")
    i,row=rows[0]
    final=[j for j,line in enumerate(compact) if line.startswith("PASS AU-ANIMATION ")]
    required(len(final)==1 and compact.index(MORE_RECEIPTS[-1])<i<terminal-1
             and i+1<final[0]<terminal
             and all(not line.startswith("INSTRUMENTATION_RESULT") for line in compact[:i+1])
             and compact[i-1]=="INSTRUMENTATION_STATUS: stream="
             and compact[i+1]=="INSTRUMENTATION_STATUS_CODE: 2","unpaired/out-of-order three-line receipt")
    num=r"-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?"
    m=re.fullmatch(rf"LYRIC_BOUNDARY_QA branch=(clamp|overflow-leading) lines=3 page=({num})"
                   rf" clip=(\d+),(\d+) block=({num}) center=({num}) expected=({num})"
                   rf" ink=(\d+),(\d+) rows=(\d+),(\d+),(\d+)"
                   rf" minRowScore=({num}) minRowContrast=({num})",row)
    required(m is not None,"malformed three-line geometry")
    branch=m[1];page=float(m[2]);top,bottom=int(m[3]),int(m[4])
    block,center,expected=map(float,m.group(5,6,7))
    ink_top,ink_bottom=map(int,m.group(8,9))
    counts=tuple(map(int,m.group(10,11,12)))
    score,contrast=map(float,m.group(13,14))
    required(0<=top<bottom<=240 and 118<=page<=122 and 0<block<=480
             and top<=ink_top<ink_bottom<=bottom
             and all(8<=n<=57600 for n in counts)
             and 0.45<=score<=1.000001 and 20<=contrast<=255,
             "invalid three-line ink or viewport")
    # Counts are disjoint physical pixels of the selected rows, all inside
    # this measured ink band and real screen circle. Contradictory total ink
    # cannot become valid just because each individual count is numeric.
    capacity=sum(1 for y in range(ink_top,ink_bottom) for x in range(240)
                 if (x-120)**2+(y-120)**2<=119**2)
    required(sum(counts)<=capacity,"impossible disjoint focus ink count")
    minimum=top+block/2;maximum=bottom-block/2
    fits=minimum<=maximum
    required((branch=="clamp")==fits and (api!=28 or fits),"wrong/missing fitting clamp branch")
    predicted=max(minimum,min(maximum,page)) if fits else (top+bottom)/2
    required(abs(predicted-page)>=3 and abs(predicted-expected)<=0.01
             and abs(center-expected)<=2 and abs((ink_top+ink_bottom-1)/2-expected)<=9,
             "incorrect actual focus center")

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
            lyric_boundary_receipt(compact,api,terminal)
        copies.append((d,f))
    for surface in ("music","queue"):
        for view in MORE_FRAMES + (COVER_FRAMES + ("stale-seek",) if surface=="queue" else ()):
            f=f"au-animation-{surface}-{view}.png"
            b=(au/f).read_bytes()
            required(b.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and b.endswith(b"\0\0\0\0IEND\xaeB`\x82")
                     and (int.from_bytes(b[16:20],"big"),int.from_bytes(b[20:24],"big"))==(240,240),"wrong actual frame "+f)
            copies.append((au,f))
    cover_transport_receipt((au/"au-round-animation-logcat.txt").read_text().splitlines())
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

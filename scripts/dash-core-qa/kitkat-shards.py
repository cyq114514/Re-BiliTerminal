"""Verify both same-build native AU/core shards and export compatibility evidence."""
import json
import hashlib
import struct
import zlib
from pathlib import Path
import re
import shutil
import sys
import cover_fixture
import short_reference_fixture
from kitkat_launcher_ack import verify as verify_launcher_ack, read as read_launcher_receipt, MAX_PNG, MAX_TRACE
from kitkat_email_ack import verify as verify_email_ack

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
    for lane in ("default","old","indexed","indexed302","p2","supply"):
        yield "core",lane+".txt",f"PASS DASH-PIXELS lane={lane} api={api} "
    if api!=19:
        for i in (6,7):yield "core",f"p2rapid-{i}.txt",f"PASS DASH-PIXELS lane=p2rapid api={api} "
    for suffix,indexed in (("","false"),("-indexed","true")):
        owner="samePlayer=true sameProxy=true" if suffix else "retired=true sameTracks=true"
        yield "core","midplay"+suffix+".txt",f"PASS DASH-MIDPLAY api={api} indexed={indexed} replay=true {owner} "
    for lane in ("short-ref-off",) if api==19 else short_reference_fixture.LANES:
        yield "core",lane+".txt",f"PASS DASH-SHORT-REFERENCE api={api} lane={lane} "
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
COVER_FRAMES = ("cover-a","cover-b","cover-pause-target","cover-resume-target",
                "lyrics-wrap","lyrics-wrap-first","lyrics-wrap-static","lyrics-wrap-static-first",
                "lyrics-wrap-boundary","lyrics-wrap-boundary-first")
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
    lines=list(lines)
    # Version 2 is mandatory on the actual export path. The old receipt
    # format did not witness the fixture before opening the round page.
    lifecycle=cover_fixture.validate_lifecycle(lines)
    tagged=[x for x in lines if x.startswith("COVER_DIAG")]
    summary=f"COVER_DIAG summary schema={cover_fixture.RECEIPT_SCHEMA} begin=1 end=1 malformed=0 complete=true"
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
    lease_records=records(cover_fixture.LEASE_PATTERN)
    lease_index,lease_match=one(lease_records)
    lease=lease_match.groupdict()
    parsed={i for group in (begins,ends,state_records,target_records,event_records,done_records,audio_records,lease_records)
            for i,_ in group}
    required(len(parsed)==len(rows),"unknown, rejected or malformed cover lifecycle record")
    owners=[]
    elapsed=[(begin,begin_mono),(end,end_mono),(lease_index,int(lease["mono"]))]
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
    # Link the actual pre-Activity singleton lease to every original owner
    # witness, rather than accepting a new owner pinned after natural EOF.
    lease_owner=tuple(lease[k] for k in ("service","native","song","queue","generation","index"))
    duration,position,remaining=(int(lease[k]) for k in ("duration","position","remaining"))
    required(begin<lease_index<start and lease_owner==owners[0] and lease["index"]=="0"
             and begin_mono<=int(lease["mono"])<=int(sf["mono"])
             and cover_fixture.MIN_DURATION_MS<=duration<=cover_fixture.MAX_DURATION_MS
             and 0<=position<=int(sf["position"])<duration and remaining==duration-position
             and remaining>=cover_fixture.INITIAL_REMAINING_MS
             and all(int(f["duration"])==duration for witness in states.values() for _,f in witness),
             "initial cover fixture lease not the same actual native owner/clock")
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
    return lifecycle


def lyric_geometry(row,api,stage):
    # Independent actual measured center/full-ink capacity checks, preserve
    # original three-line fitting API28 positive control.
    num=r"-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?"
    prefix="LYRIC_BOUNDARY_QA" if stage=="boundary" else "LYRIC_WRAPPED_QA stage="+stage
    m=re.fullmatch(rf"{re.escape(prefix)} branch=(clamp|overflow-leading) lines=(\d+) page=({num})"
                   rf" clip=(\d+),(\d+) block=({num}) center=({num}) expected=({num})"
                   rf" ink=(\d+),(\d+) rows=(\d+(?:,\d+)*)"
                   rf" minRowScore=({num}) minRowContrast=({num})",row)
    required(m is not None,"malformed wrapped lyric geometry")
    branch=m[1];lines=int(m[2]);page=float(m[3]);top,bottom=int(m[4]),int(m[5])
    block,center,expected=map(float,m.group(6,7,8))
    ink_top,ink_bottom=map(int,m.group(9,10))
    counts=tuple(map(int,m[11].split(",")))
    score,contrast=map(float,m.group(12,13))
    required((lines==3 if stage=="boundary" else lines==2)
             and len(counts)==lines
             and 0<=top<bottom<=240 and 118<=page<=122 and 0<block<=480
             and top<=ink_top<ink_bottom<=bottom
             and all(8<=n<=57600 for n in counts)
             and 0.45<=score<=1.000001 and 20<=contrast<=255,
             "invalid wrapped ink or viewport")
    capacity=sum(1 for y in range(ink_top,ink_bottom) for x in range(240)
                 if (x-120)**2+(y-120)**2<=119**2)
    required(sum(counts)<=capacity,"impossible disjoint focus ink count")
    minimum=top+block/2;maximum=bottom-block/2
    fits=minimum<=maximum
    required((branch=="clamp")==fits and (fits or (stage=="boundary" and api!=28)),
             "wrong/missing fitting clamp branch")
    predicted=max(minimum,min(maximum,page)) if fits else (top+bottom)/2
    required((abs(predicted-page)>=3 if stage=="boundary" else
              lines>2 or abs(predicted-page)<=2)
             and abs(predicted-expected)<=0.01 and abs(center-expected)<=2
             and abs((ink_top+ink_bottom-1)/2-expected)<=9,
             "incorrect actual focus center")
    geometry=row.rsplit(" minRowScore=",1)[0]
    return hashlib.sha256(geometry.encode("utf-8")).hexdigest(),score,contrast


def decoded_wrapped_grid(data):
    """Decode the six new *actual* Bitmap.compress PNGs, not just headers.
    RGB/RGBA noninterlaced native 240x240 screenshots only, all chunks CRC
    checked, bounded exact zlib stream and every scanline filter decoded."""
    required(len(data)<=1024*1024 and data.startswith(b"\x89PNG\r\n\x1a\n"),
             "invalid wrapped PNG")
    pos,channel,parts,ended=8,None,[],False
    idat_closed=False
    while pos<len(data):
        required(len(data)-pos>=12,"truncated wrapped PNG")
        size,kind=struct.unpack(">I4s",data[pos:pos+8])
        stop=pos+12+size
        required(stop<=len(data),"truncated wrapped PNG chunk")
        chunk=data[pos+8:stop-4]
        required(zlib.crc32(kind+chunk)==struct.unpack(">I",data[stop-4:stop])[0],
                 "invalid wrapped PNG CRC")
        if kind==b"IHDR":
            required(pos==8 and size==13,"invalid wrapped PNG header")
            w,h,depth,mode,comp,filt,interlace=struct.unpack(">IIBBBBB",chunk)
            required((w,h,depth,comp,filt,interlace)==(240,240,8,0,0,0) and mode in (2,6),
                     "invalid wrapped PNG geometry/mode")
            channel=3 if mode==2 else 4
        elif channel is None:
            raise ValueError("wrapped PNG header missing")
        elif kind==b"tRNS":
            raise ValueError("transparent wrapped PNG")
        elif kind==b"IDAT":
            required(not idat_closed,"nonconsecutive wrapped PNG image chunks")
            parts.append(chunk)
        elif kind==b"IEND":
            required(size==0 and stop==len(data),"invalid wrapped PNG terminal")
            ended=True
        else:
            if parts:idat_closed=True
            required(bool(kind[0]&32),"unexpected wrapped PNG critical chunk")
        pos=stop
    required(ended and channel is not None and bool(parts),"missing wrapped PNG data or end")
    stride=240*channel
    size=240*(stride+1)
    try:
        decoder=zlib.decompressobj()
        raw=decoder.decompress(b"".join(parts),size+1)
    except zlib.error as error:
        raise ValueError("invalid wrapped PNG compressed pixels") from error
    required(len(raw)==size and decoder.eof and not decoder.unused_data and not decoder.unconsumed_tail,
             "invalid wrapped PNG pixel stream")
    prior=bytearray(stride)
    grid=0
    for y in range(240):
        offset=y*(stride+1)
        mode=raw[offset]
        row=bytearray(raw[offset+1:offset+1+stride])
        required(mode<=4,"unknown wrapped PNG scan filter")
        for i in range(stride):
            a=row[i-channel] if i>=channel else 0
            b=prior[i]
            c=prior[i-channel] if i>=channel else 0
            if mode==1:pred=a
            elif mode==2:pred=b
            elif mode==3:pred=(a+b)//2
            elif mode==4:
                p=a+b-c;pa,pb,pc=abs(p-a),abs(p-b),abs(p-c)
                pred=a if pa<=pb and pa<=pc else b if pb<=pc else c
            else:pred=0
            row[i]=(row[i]+pred)&255
        if channel==4:
            required(all(alpha==255 for alpha in row[3::4]),"nonopaque wrapped compositor pixels")
        if y%4==0:
            for x in range(0,240,4):
                i=x*channel
                if max(row[i:i+3])>=100:grid+=1
        prior=row
    return grid


def lyric_boundary_receipt(compact,api,terminal,au):
    """All three naturally quiet, paired real captures are mandatory. The old
    terminal/More/cover validators stay separate and unchanged."""
    def is_wrapped_line(line):
        token=line.split(maxsplit=1)[0]
        return (line.startswith(("LYRIC_BOUNDARY","LYRIC_WRAPPED")) or
                (token.startswith("LYRIC") and any(mark.startswith(token) for mark in
                    ("LYRIC_BOUNDARY_QA","LYRIC_WRAPPED_FRAME","LYRIC_WRAPPED_QA"))))
    rows=[(i,x) for i,x in enumerate(compact) if is_wrapped_line(x)]
    required(len(rows)==9,"missing/duplicate wrapped lyric receipts")
    final=[j for j,line in enumerate(compact) if line.startswith("PASS AU-ANIMATION ")]
    required(len(final)==1 and final[0]<terminal,"missing final AU animation pass")
    previous=compact.index(MORE_RECEIPTS[-1])
    for i,row in rows:
        required(previous<i and i+1<final[0]
                 and all(not line.startswith("INSTRUMENTATION_RESULT") for line in compact[:i+1])
                 and compact[i-1]=="INSTRUMENTATION_STATUS: stream="
                 and compact[i+1]=="INSTRUMENTATION_STATUS_CODE: 2",
                 "unpaired/out-of-order wrapped lyric receipt")
        previous=i+1
    num=r"-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?"
    owner=r"-?\d+(?:,-?\d+){9}"
    pattern=re.compile(
        rf"LYRIC_WRAPPED_FRAME stage=(?P<stage>wrap|boundary|wrap-static) seq=(?P<seq>[12])"
        rf" attempt=(?P<attempt>\d+) action=(?P<action>\d+) initialHint=(?P<ih>[08]) initialShown=(?P<is>true|false)"
        rf" start=(?P<start>\d+) quiet=(?P<quiet>\d+) pre=(?P<pre>\d+) begin=(?P<begin>\d+)"
        rf" end=(?P<end>\d+) post=(?P<post>\d+) hintPre=8 shownPre=false hintPost=8 shownPost=false"
        rf" motion=(?P<motion>true|false) anchor=(?P<anchor>{owner}) before=(?P<before>{owner}) after=(?P<after>{owner})"
        rf" page=lyric paused=true focusSame=true geometry=(?P<geometry>[0-9a-f]{{64}})"
        rf" png=(?P<png>[0-9a-f]{{64}}) gridBright=(?P<grid>\d+)"
        rf" score=(?P<score>{num}) contrast=(?P<contrast>{num})"
        rf" contextScore=(?P<cs>{num}) contextContrast=(?P<cc>{num})"
        rf" minRowScore=(?P<rs>{num}) minRowContrast=(?P<rc>{num})")
    previous_post=-1
    all_anchor=None
    for offset,stage in enumerate(("wrap","boundary","wrap-static")):
        first,second,summary=(r[1] for r in rows[offset*3:offset*3+3])
        geometry,row_score,row_contrast=lyric_geometry(summary,api,stage)
        parsed=[]
        for seq,line in enumerate((first,second),1):
            m=pattern.fullmatch(line)
            required(m is not None,"malformed/not-quiet wrapped frame")
            d=m.groupdict()
            required(d["stage"]==stage and int(d["seq"])==seq and d["geometry"]==geometry
                     and (d["motion"]=="true")==(stage!="wrap-static")
                     and d["ih"]=="0" and d["is"]=="true",
                     "wrong stage, hint, motion or focus geometry")
            t={k:int(d[k]) for k in ("attempt","action","start","quiet","pre","begin","end","post")}
            required(1<=t["attempt"] and previous_post<t["action"]<=t["start"]<=t["quiet"]
                     <=t["pre"]<=t["begin"]<=t["end"]<=t["post"]<=t["start"]+3500
                     and t["start"]-t["action"]<=3500 and t["pre"]-t["quiet"]>=90,
                     "stale/unsettled wrapped frame clock")
            owners=[tuple(map(int,d[k].split(","))) for k in ("anchor","before","after")]
            anchor=owners[0]
            required(all(anchor[i]!=0 for i in (0,1,2,6,7))
                     and all(anchor[i]>=0 for i in (3,4,5))
                     and all(0<=o[8]<=o[9] and o[9]>0 and o[:8]==anchor[:8]
                             and o[9]==anchor[9] and abs(o[8]-anchor[8])<=150 for o in owners),
                     "wrong/stale paused owner or clock")
            if all_anchor is None:all_anchor=anchor
            required(anchor[:8]==all_anchor[:8] and anchor[9]==all_anchor[9]
                     and all(abs(o[8]-all_anchor[8])<=150 for o in owners),
                     "wrapped stage replaced real paused owner")
            required(8<=int(d["grid"])<=3600
                     and all(0.45<=float(d[k])<=1.000001 for k in ("score","cs","rs"))
                     and all(20<=float(d[k])<=255 for k in ("contrast","cc","rc")),
                     "wrapped frame compositor score failed")
            label="lyrics-wrap-boundary" if stage=="boundary" else "lyrics-"+stage
            if seq==1:label+="-first"
            png=(au/("au-animation-queue-"+label+".png")).read_bytes()
            required(hashlib.sha256(png).hexdigest()==d["png"],"wrapped frame PNG mismatch/stale")
            required(decoded_wrapped_grid(png)==int(d["grid"]),"wrapped PNG pixel/nonblank receipt mismatch")
            parsed.append((d,t,anchor))
        d1,t1,a1=parsed[0];d2,t2,a2=parsed[1]
        required(t1["attempt"]+1==t2["attempt"] and t1["post"]<t2["pre"]
                 and all(t1[k]==t2[k] for k in ("action","start","quiet"))
                 and all(d1[k]==d2[k] for k in ("ih","is","motion","geometry","anchor"))
                 and a1==a2 and float(d2["rs"])==row_score and float(d2["rc"])==row_contrast,
                 "wrapped frames not the same consecutive quiet witness")
        previous_post=t2["post"]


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
    copies=[(core,"fixture.json"),(core,"origin.jsonl"),(core,"short-reference-fixture.json"),
            (au,"au-screen.txt"),(au,"au-square-logcat.txt"),(au,"au-round-logcat.txt")]
    for shard,f,marker in cases(api):
        d=root/shard;lines=(d/f).read_text().splitlines()
        required(sum(s.startswith(marker) for s in lines)==1 and not any(contradicted(s) for s in lines),"missing/contradicted "+f)
        launcher_frame=core/"default-launcher-before.png"
        if api==19 and f=="default.txt" and (any("DASH_KITKAT_LAUNCHER" in line for line in lines)
                                               or launcher_frame.exists() or launcher_frame.is_symlink()):
            status=verify_launcher_ack(read_launcher_receipt(d/f,MAX_TRACE),read_launcher_receipt(launcher_frame,MAX_PNG))
            required(status=="ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION","invalid Launcher before-frame/actual switch receipt")
            copies.append((core,launcher_frame.name))
        elif any("DASH_KITKAT_LAUNCHER" in line for line in lines):
            required(False,"unexpected Launcher accommodation "+f)
        elif api!=19:
            required(not launcher_frame.exists() and not launcher_frame.is_symlink(),"unexpected Launcher accommodation frame")
        email_frame=core/"default-email-before.png"
        if api==19 and f=="default.txt" and (any("DASH_KITKAT_EMAIL" in line for line in lines)
                                              or email_frame.exists() or email_frame.is_symlink()):
            status=verify_email_ack(read_launcher_receipt(d/f,MAX_TRACE),read_launcher_receipt(email_frame,MAX_PNG))
            required(status=="ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION","invalid Email before-frame/actual switch receipt")
            copies.append((core,email_frame.name))
        elif any("DASH_KITKAT_EMAIL" in line for line in lines):
            required(False,"unexpected Email accommodation "+f)
        elif api!=19:
            required(not email_frame.exists() and not email_frame.is_symlink(),"unexpected Email accommodation frame")
        if api!=19 or f=="au-round-animation.txt" or f.startswith("au-queue-"):required(raw_terminal(lines),"missing/contradicted raw terminal "+f)
        if f in {lane+".txt" for lane in short_reference_fixture.LANES}:
            lane=f[:-4]
            origin=lane+"-origin.json"
            receipt=short_reference_fixture.verify_device(core,api,lane)
            required(j(core/origin)==receipt,"mismatched actual short-reference receipt "+f)
            copies.append((core,origin))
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
            lyric_boundary_receipt(compact,api,terminal,au)
        copies.append((d,f))
    for surface in ("music","queue"):
        for view in MORE_FRAMES + (COVER_FRAMES + ("stale-seek",) if surface=="queue" else ()):
            f=f"au-animation-{surface}-{view}.png"
            b=(au/f).read_bytes()
            required(b.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and b.endswith(b"\0\0\0\0IEND\xaeB`\x82")
                     and (int.from_bytes(b[16:20],"big"),int.from_bytes(b[20:24],"big"))==(240,240),"wrong actual frame "+f)
            copies.append((au,f))
    lifecycle=cover_transport_receipt((au/"au-round-animation-logcat.txt").read_text().splitlines())
    # Mandatory exact v2 preflight and actual native lease receipt from this
    # already-validated AU shard; never accept a former unbounded report.
    for name in ("au-cover-fixture.json","au-cover-lifecycle.json"):
        p=au/name
        required(p.is_file() and not p.is_symlink() and 0<p.stat().st_size<=4096,
                 "missing/oversized cover v2 receipt "+name)
        copies.append((au,name))
    cover_fixture.validate_host_receipt(j(au/"au-cover-fixture.json"))
    required(json.dumps(j(au/"au-cover-lifecycle.json"),sort_keys=True)==json.dumps(lifecycle,sort_keys=True),
             "mismatched actual cover v2 lifecycle receipt")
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

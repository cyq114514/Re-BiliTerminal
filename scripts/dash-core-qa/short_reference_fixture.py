#!/usr/bin/env python3
"""Synthetic, complete indexed DASH with 84/81 references and an internal one-frame video reference.

A short reference must not be confused with the end of the presentation. Native
old-vs-backport host reproduction uses analyzeduration=100, as PlayerActivity.
No real service, media, credentials, generated PASS, or external test dependency.
"""
import argparse
import json
import re
import struct
import subprocess
from pathlib import Path

from fixture import identity

TARGET_BYTES = 24430
SHORT_INDEX = 24
SHORT_TICKS = 1000
START_TICKS = 1916000  # 119.75 s in a 16000 Hz timescale
SPECS = {"video": (84, 16000, 6475000), "audio": (81, 48000, 19424224)}
LANES = ("short-ref-off", "short-ref-on")
MARKER = re.compile(
    r"PASS DASH-SHORT-REFERENCE api=(19|21|28) lane=(short-ref-off|short-ref-on)"
    r" analyzeduration=100 indexed=true startupMs=(\d+) crossedMs=(\d+) endSeekMs=(\d+)"
    r" completedMs=(\d+) durationMs=(\d+) framesAfterBoundary=(\d+) completionCount=1"
    r" seeks=2 redGreenBlue=true audio=true p2BeforeSeek=(true|false)"
    r" videoHits=(\d+) audioHits=(\d+) nativeError=0"
)

def require(ok, message):
    if not ok:
        raise ValueError(message)

def boxes(data, start=0, end=None):
    end = len(data) if end is None else end
    while start < end:
        require(start + 8 <= end, "truncated synthetic box")
        size, tag = struct.unpack_from(">I4s", data, start)
        require(8 <= size <= end-start, "invalid synthetic box size")
        yield tag, start, start+size
        start += size

def index(data):
    top = list(boxes(data))
    matches = [(lo, hi) for tag, lo, hi in top if tag == b"sidx"]
    require(len(matches) == 1, "single global SIDX required")
    lo, hi = matches[0]
    require(any(tag == b"moov" and end <= lo for tag, _, end in top), "no complete init")
    require(data[lo+8:lo+12] in (b"\0\0\0\0", b"\1\0\0\0"), "unsupported SIDX")
    version = data[lo+8]
    scale = struct.unpack_from(">I", data, lo+16)[0]
    width = 8 if version else 4
    fmt = ">QQ" if version else ">II"
    earliest, first_offset = struct.unpack_from(fmt, data, lo+20)
    reserved, count = struct.unpack_from(">HH", data, lo+20+2*width)
    table = lo+24+2*width
    require(reserved == 0 and scale > 0 and count > 0 and table+12*count == hi, "invalid SIDX table")
    cur = hi+first_offset
    parts = []
    by_start = {a: (tag, b) for tag, a, b in top}
    for i in range(count):
        size, duration, _sap = struct.unpack_from(">III", data, table+12*i)
        require(0 < size < 2**31 and duration > 0 and cur+size <= len(data), "invalid synthetic SIDX reference")
        require(by_start.get(cur, (None,))[0] == b"moof", "unaligned synthetic media reference")
        # Every reference contains only whole top-level boxes.
        list(boxes(data, cur, cur+size))
        parts.append([cur, cur+size-1, duration])
        cur += size
    require(cur == len(data) or by_start.get(cur) == (b"mfra", len(data)), "unexpected trailing media")
    return scale, earliest, parts, table, cur

def single_frame(data, part):
    lo, hi, _ = part
    moofs = [(a,b) for tag,a,b in boxes(data, lo, hi+1) if tag == b"moof"]
    require(len(moofs) == 1, "one-frame reference must have exactly one moof")
    a,b = moofs[0]
    trafs = [(x,y) for tag,x,y in boxes(data,a+8,b) if tag == b"traf"]
    require(len(trafs) == 1, "one-frame reference must have exactly one traf")
    a,b = trafs[0]
    samples = 0
    decode_time = None
    for tag, x, y in boxes(data,a+8,b):
        if tag == b"trun":
            require(y-x >= 16, "short trun")
            samples += struct.unpack_from(">I",data,x+12)[0]
        if tag == b"tfdt":
            require(decode_time is None, "duplicate tfdt")
            version = data[x+8]
            require(version in (0,1) and y-x >= (20 if version else 16), "bad tfdt")
            decode_time = struct.unpack_from(">Q" if version else ">I",data,x+12)[0]
    require(samples == 1 and decode_time == START_TICKS, "not a real one-frame boundary")

def pad_video(path):
    data = bytearray(path.read_bytes())
    scale, earliest, parts, table, end = index(data)
    validate_index("video", scale, earliest, parts)
    lo, hi, _ = parts[SHORT_INDEX]
    single_frame(data, parts[SHORT_INDEX])
    pad = TARGET_BYTES-(hi-lo+1)
    require(8 <= pad < TARGET_BYTES, "short reference does not permit exact-size free padding")
    # Omit optional mfra only (its absolute offsets would otherwise be stale).
    del data[end:]
    struct.pack_into(">I", data, table+12*SHORT_INDEX, TARGET_BYTES)
    # A valid free box after the entire original moof/mdat changes no media packet.
    data[hi+1:hi+1] = struct.pack(">I4s",pad,b"free")+bytes(pad-8)
    path.write_bytes(data)

def validate_index(track, scale, earliest, parts):
    count, expect_scale, ticks = SPECS[track]
    require(type(scale) is int and type(earliest) is int and scale == expect_scale and earliest == 0
            and type(parts) is list and len(parts) == count, f"{track}: invalid index identity")
    previous = None
    for part in parts:
        require(type(part) is list and len(part) == 3 and all(type(v) is int for v in part), "invalid range")
        lo, hi, duration = part
        require(0 <= lo <= hi < 64*1024*1024 and duration > 0 and (previous is None or lo == previous+1),
                "noncontiguous synthetic media")
        previous = hi
    require(sum(p[2] for p in parts) == ticks, f"{track}: presentation span mismatch")
    if track == "video":
        require(parts[SHORT_INDEX][2] == SHORT_TICKS and sum(p[2] for p in parts[:SHORT_INDEX]) == START_TICKS,
                "wrong short reference timing")

def describe(folder):
    result = {}
    for track in SPECS:
        path = folder/(track+".mp4")
        data = path.read_bytes()
        require(0 < len(data) < 64*1024*1024, "synthetic media too large")
        scale, earliest, parts, _, _ = index(data)
        validate_index(track, scale, earliest, parts)
        if track == "video":
            lo, hi, _ = parts[SHORT_INDEX]
            require(hi-lo+1 == TARGET_BYTES, "unexpected short-reference size")
            single_frame(data,parts[SHORT_INDEX])
        result[track] = {**identity(path),"timescale":scale,"earliest":earliest,"parts":parts}
    return result

def marker(video, seconds, color):
    rgb = subprocess.check_output(["ffmpeg","-nostdin","-loglevel","error","-i",str(video),"-ss",str(seconds),
                                   "-frames:v","1","-vf","format=rgb24,crop=1:1:iw/2:ih/2",
                                   "-f","rawvideo","-threads","1","-"],timeout=60)
    require(len(rgb) == 3 and rgb[color] > 155 and all(v < 100 for i,v in enumerate(rgb) if i != color),
            f"wrong independently decoded marker at {seconds}")

def create(folder):
    folder.mkdir(parents=True,exist_ok=False)
    video, audio = (folder/(n+".mp4") for n in SPECS)
    starts = [5*i for i in range(24)]+[119.75,119.8125]
    starts += [119.8125+round(i*(404.6875-119.8125)*16/59)/16 for i in range(1,59)]
    require(len(starts) == 84 and all(x < y for x,y in zip(starts, starts[1:])),"keyframe arithmetic")
    common = ["ffmpeg","-nostdin","-hide_banner","-loglevel","error"]
    subprocess.run(common+["-f","lavfi","-i","testsrc2=size=320x180:rate=16","-t","404.6875",
                    "-vf","drawbox=x=112:y=58:w=96:h=64:color=red:t=fill:enable='lt(t,119.8125)',"
                    "drawbox=x=112:y=58:w=96:h=64:color=lime:t=fill:enable='gte(t,119.8125)',"
                    "drawbox=x=112:y=58:w=96:h=64:color=blue:t=fill:enable='gte(t,400)'",
                    "-c:v","libx264","-threads","1","-preset","ultrafast","-crf","17","-g","100000",
                    "-sc_threshold","0","-bf","0","-force_key_frames",",".join(map(str,starts)),
                    "-video_track_timescale","16000","-an","-movflags","+frag_keyframe+empty_moov+default_base_moof+global_sidx",
                    str(video)],check=True,timeout=120)
    subprocess.run(common+["-f","lavfi","-i","anullsrc=r=48000:cl=mono","-t","404.65","-c:a","aac","-threads","1",
                    "-b:a","64k","-vn","-movflags","+empty_moov+default_base_moof+global_sidx",
                    "-frag_duration","5000000",str(audio)],check=True,timeout=120)
    pad_video(video)
    receipt = describe(folder)
    for seconds,color in ((110,0),(119.75,0),(121,1),(401,2)):
        marker(video,seconds,color)
    return receipt

def verify_receipt(receipt):
    require(type(receipt) is dict and set(receipt) == set(SPECS), "missing fixture tracks")
    for track, row in receipt.items():
        require(type(row) is dict and set(row) == {"sha256","bytes","initialization","indexRange","timescale","earliest","parts"},
                "malformed fixture receipt")
        require(type(row["sha256"]) is str and re.fullmatch(r"[a-f0-9]{64}",row["sha256"])
                and type(row["bytes"]) is int and 0 < row["bytes"] < 64*1024*1024, "invalid fixture identity")
        validate_index(track,row["timescale"],row["earliest"],row["parts"])
        init = re.fullmatch(r"0-(\d+)",row["initialization"])
        idx = re.fullmatch(r"(\d+)-(\d+)",row["indexRange"])
        require(init and idx and int(init[1])+1 == int(idx[1]) <= int(idx[2]) < row["parts"][0][0]
                and row["parts"][-1][1] < row["bytes"], "invalid fixture extent")
        if track == "video":
            lo, hi, _ = row["parts"][SHORT_INDEX]
            require(hi-lo+1 == TARGET_BYTES,"incorrect short-byte extent")

def verify_instrumentation(lines, api):
    # KitKat's shell-v1 may omit the final code. It is not allowed to erase
    # an explicit error, or to turn a prior PASS into a success after failure.
    compact=[line.strip() for line in lines if line.strip()]
    failure=re.compile(
        r"^INSTRUMENTATION_STATUS_CODE:\s*-"
        r"|^INSTRUMENTATION_(?:STATUS|RESULT):\s*(?:stack|error|shortMsg)\s*="
        r"|(?:^|[ :])shortMsg\s*="
        r"|^FAIL(?:\s|:|$)"
        r"|^(?:Caused by:\s*)?(?:java|javax|android)\..*(?:Exception|Error)(?:\s|:|$)",
        re.IGNORECASE)
    require(not any("FAIL:" in line or "process crashed" in line.lower()
                    or line.startswith(("INSTRUMENTATION_FAILED","INSTRUMENTATION_ABORTED"))
                    or failure.search(line) for line in compact),
            "contradicted short-reference result")
    terminals=[(i,line) for i,line in enumerate(compact) if line.startswith("INSTRUMENTATION_CODE")]
    require((not terminals and api==19) or
            terminals==[(len(compact)-1,"INSTRUMENTATION_CODE: -1")],
            "invalid instrumentation result")
    return compact

def verify_device(folder, api, lane):
    require(api in (19,21,28) and lane in LANES and not (api==19 and lane==LANES[1]),"unsupported lane")
    receipt = json.loads((folder/"short-reference-fixture.json").read_text())
    verify_receipt(receipt)
    lines = verify_instrumentation((folder/(lane+".txt")).read_text().splitlines(),api)
    hits = [MARKER.fullmatch(s) for s in lines if s.startswith("PASS DASH-SHORT-REFERENCE ")]
    require(len(hits)==1 and hits[0] is not None,"missing/ambiguous short-reference playback receipt")
    m=hits[0]
    require(m[1]==str(api) and m[2]==lane,"wrong native device scope")
    start,crossed,seek,end,duration,frames=map(int,m.groups()[2:8])
    require(109000 <= start <= 113000 and 122000 <= crossed < 130000 and 396000 <= seek <= 400000
            and 403000 <= end <= 406000 and 403000 <= duration <= 406000 and abs(duration-end) <= 1500
            and frames > 0,"not proven boundary progression and true end")
    expected = lane==LANES[1]
    require(m[9]==str(expected).lower() and ((int(m[10])>0 and int(m[11])>0) if expected
            else (int(m[10])==0 and int(m[11])==0)),"parallel witness mismatch")
    rows=[]
    for line in (folder/"origin.jsonl").read_text().splitlines():
        row=json.loads(line)
        if row.get("route")==lane:
            rows.append(row)
    # Full origin body for the boundary, the following reference and real last references.
    # A canceled speculative read is never counted as complete. Adjacent merged Range
    # can legally cover multiple complete references; no additional network request is forced.
    for track,witnesses in (("video",(24,25,83)),("audio",(23,24,80))):
        for i in witnesses:
            lo,hi,_=receipt[track]["parts"][i]
            require(any(row.get("track")==track and row.get("status")==206 and row.get("range_requested") is True
                        and type(row.get("lo")) is int and type(row.get("hi")) is int
                        and type(row.get("body_bytes")) is int and 0 <= row["lo"] <= lo <= hi <= row["hi"] < receipt[track]["bytes"]
                        and row["body_bytes"] == row["hi"]-row["lo"]+1 for row in rows),
                    f"complete {track} reference {i} not witnessed")
    return {"api":api,"lane":lane,"crossedMs":crossed,"completedMs":end,"durationMs":duration,
            "videoRefs":84,"audioRefs":81,"shortBytes":TARGET_BYTES,"fixtureSha256":{k:v["sha256"] for k,v in receipt.items()}}

if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    sub=parser.add_subparsers(dest="command",required=True)
    for name in ("create","inspect"):
        sub.add_parser(name).add_argument("folder",type=Path)
    verify=sub.add_parser("verify")
    verify.add_argument("folder",type=Path);verify.add_argument("api",type=int);verify.add_argument("lane",choices=LANES)
    args=parser.parse_args()
    print(json.dumps(create(args.folder) if args.command=="create" else describe(args.folder) if args.command=="inspect"
                     else verify_device(args.folder,args.api,args.lane),sort_keys=True))

"""Count bytes actually sent by the isolated fixture, including overlapping responses."""
import json
import re
from pathlib import Path
import sys


def measure(rows,track):
    ranges=[]
    for row in rows:
        if row["route"]!="supply" or row["track"]!=track or row["part"]<20:
            continue
        if row["status"]!=206 or not 0<=row["body_bytes"]<=row["hi"]-row["lo"]+1:
            raise ValueError("invalid fixture range")
        ranges.append((row["lo"],row["lo"]+row["body_bytes"]))
    high=total=unique=0
    for lo,end in sorted(ranges):
        total+=end-lo
        unique+=max(0,end-max(high,lo))
        high=max(high,end)
    return len(ranges),total,total-unique


def check_overlap(requests,total,overlap):
    if requests<=0 or total<=0 or not 0<=overlap<=total or overlap*5>total:
        raise ValueError("missing response or over 20% repeated bytes")


def check_playback(raw):
    reports=re.findall(
        r"PASS DASH-PIXELS lane=supply [^\n]* markers=7 audioPeriods=3 "
        r"measureStartMs=(\d+) measureEndMs=(\d+) supplyStart=(\d+) supplyEnd=(\d+) "
        r"wallMs=(\d+) surfaceFrames=(\d+) bufferStarts=(\d+) bufferMs=(\d+) "
        r"openBuffer=false pauseResume=true$",raw,re.M)
    if len(reports)!=1 or raw.count("PASS DASH-PIXELS lane=supply ")!=1:
        raise ValueError("missing or ambiguous completed playback")
    start,end,first,last,wall,frames,count,wait=map(int,reports[0])
    if not (8000<=first<=9500 and 38000<=last<=39500 and frames>=30
            and 26000<=wall==end-start<=42000 and count<=6 and wait<=9000):
        raise ValueError("sustained playback outside budget")
    events=re.findall(r"^BUFFER (\d+) (701|702)$",raw,re.M)
    if [code for _,code in events]!=["701","702"]*count:
        raise ValueError("unpaired buffering notifications")
    times=[int(t) for t,_ in events]
    if times!=sorted(times) or any(t<start or t>end for t in times) or sum(times[1::2])-sum(times[::2])!=wait:
        raise ValueError("inconsistent buffering duration")


if __name__=="__main__":
    root=Path(sys.argv[1])
    rows=[json.loads(line) for line in (root/"origin.jsonl").read_text().splitlines()]
    for track in ("video","audio"):
        requests,total,overlap=measure(rows,track)
        print(f"SUPPLY {track} requests={requests} sent={total} overlap={overlap}")
        if not requests or total<=overlap:raise ValueError("missing sustained response")
    gaps=[row for row in rows if row["route"]=="supply" and row["gap_ms"]==1400]
    if sorted(row["gap_id"] for row in gaps)!=[1,2]:
        raise ValueError("missing two midstream interruptions")
    for row in gaps:
        if not (row["track"]=="video" and row["headers_ns"]<row["paused_ns"]<row["continued_ns"]<row["end_ns"]
                and row["continued_ns"]-row["paused_ns"]>=1400000000 and row["body_bytes"]==row["hi"]-row["lo"]+1):
            raise ValueError("partial or mistimed gap")
        print("SUPPLY gap",row["gap_id"],"part",row["part"],"duration_ms",(row["continued_ns"]-row["paused_ns"])//1000000)
    raw=(root/"supply.txt").read_text()
    phases=re.findall(r"^GAP_REQUEST ([12]) ([0-9]+) ([0-9]+)$",raw,re.M)
    bounds=re.findall(r" markers=7 audioPeriods=3 measureStartMs=([0-9]+) measureEndMs=([0-9]+) ",raw)
    if len(bounds)!=1 or [x[0] for x in phases]!=["1","2"]:
        raise ValueError("missing device gap witnesses")
    start,end=map(int,bounds[0])
    if not start<int(phases[0][1])<int(phases[1][1])<end or not 11000<=int(phases[0][2])<int(phases[1][2])<38000 or int(phases[1][2])<19000:
        raise ValueError("gaps outside observed playback")

    check_playback(raw)
    for track in ("video","audio"):
        check_overlap(*measure(rows,track))

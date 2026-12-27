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

"""Count bytes actually sent by the isolated fixture, including overlapping responses."""
import json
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
    if sum(row["route"]=="supply" and row["gap_ms"]==1400 for row in rows)!=2:
        raise ValueError("missing two midstream interruptions")

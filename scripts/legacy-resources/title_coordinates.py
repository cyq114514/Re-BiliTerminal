"""Optional API21 square red-only scalar sidecar, bound to original REJ1.

No raw WMS dump or identity is accepted or transferred. This file is never
called by the success verifier and cannot authorise a test retry or merge.
"""
from hashlib import sha256
from pathlib import Path
import re
import struct
import sys

from evidence import hiwear_auto_failure_diagnostic
from rejected_title import verify as verify_rejected

SNAP = 49  # relative uptime, drawing age, 47 bounded geometry ints
WMS = 17
LIMIT = 4096


def check(ok):
    if not ok:
        raise ValueError("invalid title coordinate receipt")


def rect(values, offset, bound):
    l, t, r, b = values[offset:offset+4]
    return -bound <= l < r <= bound and -bound <= t < b <= bound


def verify(data, rejected, raw):
    pair = verify_rejected(rejected, raw, "square")
    check(0 < len(data) <= LIMIT and len(data) % 4 == 0 and len(data) > 32)
    check(sha256(data[:-32]).digest() == data[-32:])
    values = struct.unpack(">%di" % ((len(data)-32)//4), data[:-32])
    check(values[0] == 0x48574731 and values[1:30] == pair)
    marker = hiwear_auto_failure_diagnostic(raw, "hiwear-auto-square", "21")
    m = re.search(r" HIWEAR_AUTO_TITLE square recommend physical=480,800 counts=([0-9,]+) ", marker)
    check(m is not None)
    count = int(m[1].split(",")[-1])
    at = 30

    def take(n):
        nonlocal at
        check(at+n <= len(values))
        result = values[at:at+n]
        at += n
        return result

    def snap():
        result = take(SNAP)
        tm, age, *v = result
        check(0 <= tm <= 30000 and 0 <= age <= 30000)
        check(all(-4096 <= n <= 4096 for n in v))
        check(all(0 < v[i] <= 4096 for i in (4,5,12,13,20,21)))
        check(rect(v,24,4096) and v[39] < v[38] < v[40])
        check(all(v[i] >= 0 for i in (36,37,39,41,42,43,44)))
        return result

    def sample():
        meta = take(4)
        i, w, c, d = meta
        check(1 <= i <= count and 0 <= w <= 2147483647 and 0 <= c <= 1000
              and 0 <= d <= 255 and (c < 450 or d < 20))
        t,b,a = snap(),snap(),snap()
        check(t[0] <= b[0] <= a[0])
        return meta,t,b,a

    def optional_sample():
        present, = take(1)
        check(present in (0,1))
        return sample() if present else None

    best = sample()
    check(best[0] == pair[:4])
    v=best[1][2:]
    check((v[0],v[1],v[36],v[37],v[6],v[7],v[15]) == pair[8:15])
    check((v[1]+v[37]-v[7]+v[39],v[1]+v[37]-v[7]+v[40]) == pair[15:17])
    first,last=optional_sample(),optional_sample()
    if first is not None:
        check(first[0][0] == 1 and first[1][0] <= best[1][0])
        check(first[0][2:] <= best[0][2:])
        if best[0][0] == 1:
            check(first == best)
    if last is not None:
        check(last[0][0] == count and last[0][0] >= best[0][0] and last[1][0] >= best[1][0])
        check(last[0][2:] <= best[0][2:])
        if last[0][0] == best[0][0]:
            check(last == best)
    present, = take(1)
    check(present in (0,1))
    wms = None
    if present:
        # One later WMS server snapshot, never atomic with original compositor.
        # Require the best and last sample and pre/post diagnostic geometry to
        # agree exactly. The original Java owner checks are not replaced.
        check(last is not None and best[0][1] == last[0][1])
        before,after=snap(),snap()
        check(last[3][0] <= before[0] <= after[0] <= before[0]+3000)
        check(all(s[2:]==v for s in (*best[1:],*last[1:],before,after)))
        values_wms = take(WMS)
        check(rect(values_wms,0,4096) and rect(values_wms,4,4096000))
        check(all(abs(n)<=4096000 for n in values_wms[8:13]))
        check(0 < values_wms[8] <= 1000 and values_wms[11] > 0 and values_wms[12] > 0)
        check(values_wms[13] in (0,1) and values_wms[14:] == (1,1,1))
        wms=(before,after,values_wms)
    check(at==len(values))
    return best,first,last,wms


if __name__ == "__main__":
    try:
        folder=Path("legacy-evidence")
        stem=folder/"hiwear-auto-square-180"
        # Fixed maximum read, no output until original red + exact REJ1 +
        # scalar grammar, range, digest and sample binding all pass.
        data=sys.stdin.buffer.read(LIMIT+1)
        best,first,last,wms=verify(data,(folder/(stem.name+"-rejected.bin")).read_bytes(),
                                   stem.with_suffix(".txt").read_bytes())
        with (folder/(stem.name+"-coordinates.bin")).open("xb") as out:
            out.write(data)
        print("HIWEAR_API21_TITLE_COORDINATES_ONLY sample=%d first=%d last=%d wms=%d" %
              (best[0][0],int(first is not None),int(last is not None),int(wms is not None)))
    except (ValueError,OSError,IndexError,struct.error):
        sys.exit(1)

#!/usr/bin/env python3
"""Evidence for the single known API19 entry acknowledgement; never a test verdict."""
import hashlib
from pathlib import Path
import re
import sys
import struct
import zlib
from verify_short_hidden_receipts import decode_png

BEFORE = "OFFLINE_ACORE before=1 exactSystemCrash=true livePid=true sameOwner=true frameSaved=true frameSha256="
TAIL = " downstream=NOT_RUN"
ACTION = "OFFLINE_ACORE acknowledgement=1 downstream=NOT_RUN"
AFTER = "OFFLINE_ACORE after=1 sameOwner=true actualFocus=true downstream=NOT_RUN"

def paired(lines, i):
    return (i>=1 and i+2<len(lines) and lines[i-1]=="INSTRUMENTATION_STATUS: stream="
            and lines[i+1]=="" and lines[i+2]=="INSTRUMENTATION_STATUS_CODE: 2"
            and not (i>=2 and lines[i-2]=="INSTRUMENTATION_STATUS: stream=")
            and not (i+3<len(lines) and lines[i+3].startswith("INSTRUMENTATION_STATUS_CODE:")))

def verify(raw, api, terminal_pass, png, present=None):
    if present is None:
        present = bool(png)
    lines = raw.splitlines()
    positions = [i for i,line in enumerate(lines) if "OFFLINE_ACOR" in line.upper()]
    if not positions:
        return not present and not png
    if api != 19 or not 1 <= len(positions) <= 3:
        return False
    for i in positions:
        if not paired(lines,i):
            return False
    rows = [lines[i] for i in positions]
    before = re.fullmatch(re.escape(BEFORE)+r"([0-9a-f]{64})"+re.escape(TAIL), rows[0])
    if not before or rows[1:] not in ([], [ACTION], [ACTION, AFTER]):
        return False
    if not present or len(png)>1048576 or hashlib.sha256(png).hexdigest()!=before[1]:
        return False
    try:
        decode_png(png)
    except (ValueError, OverflowError, RuntimeError, struct.error, zlib.error):
        return False
    # Receipt does not authorize entry. Even the complete acknowledgement
    # requires the original physical touch and every original test/PNG gate.
    touches = [i for i,line in enumerate(lines) if line.startswith("OFFLINE_ENTRY_TOUCH ")]
    if touches and (len(positions)!=3 or positions[-1]>=touches[0] or not paired(lines,touches[0])):
        return False
    return not terminal_pass or (len(positions)==3 and bool(touches))

if __name__ == "__main__":
    try:
        transcript = Path(sys.argv[1])
        if transcript.stat().st_size > 4194304:
            raise ValueError("transcript oversized")
        raw = transcript.read_text(encoding="utf-8")
        png = Path(sys.argv[4])
        if png.is_file() and png.stat().st_size > 1048576:
            raise ValueError("PNG oversized")
        if sys.argv[3] not in ("true","false"):
            raise ValueError("unknown terminal state")
        present=png.is_file()
        ok = verify(raw, int(sys.argv[2]), sys.argv[3]=="true", png.read_bytes() if present else b"", present)
    except (OSError, ValueError, IndexError, UnicodeError):
        ok = False
    if not ok:
        print("invalid offline acore diagnostic evidence", file=sys.stderr)
        sys.exit(1)

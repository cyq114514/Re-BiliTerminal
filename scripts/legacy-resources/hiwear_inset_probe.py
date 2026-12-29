"""Strict numeric export of the API19 clean fixture only; not an acceptance receipt.

row: uptime,event,phase,login,layouts,focus,attached,editor,decorY,parentY,screenY,
localTop,height,scrollY,padTop,padBottom,childTop,childBottom,maxY,buttonY,canDown,
frameTop,frameBottom. event 0 attach,1 phase,2 layout,3 changed preDraw,4 original
retired,5 control baseline,6 offset+layout,7 position-only restore,8 next layout.
"""
import re
import sys
from pathlib import Path


def safe(raw):
    if not 0 < len(raw) <= 65536 or not raw.endswith(b"\n"):
        raise ValueError("size")
    # The old ADB shell may use a PTY with ONLCR. Normalize only an exact
    # line terminator; never delete embedded CR, repeated CR or other bytes.
    raw = raw.replace(b"\r\n", b"\n")
    rows = raw[:-1].split(b"\n")
    if not 1 <= len(rows) <= 384:
        raise ValueError("count")
    for row in rows:
        if not re.fullmatch(rb"[0-9]{1,15} [0-8] [0-6] [0-9] [0-9]{1,6} [01] [01] [01](?: -?[0-9]{1,6}){12} [01](?: -?[0-9]{1,6}){2}", row):
            raise ValueError("shape")
    return raw


if __name__ == "__main__":
    Path(sys.argv[2]).write_bytes(safe(Path(sys.argv[1]).read_bytes()))

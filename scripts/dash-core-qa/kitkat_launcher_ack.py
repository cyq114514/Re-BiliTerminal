"""Strict, bounded, diagnostic-only receipt for the unique API19 Launcher accommodation."""
import base64
import re
import struct
import sys
import zlib
from pathlib import Path

PREFIX = b"DASH_KITKAT_LAUNCHER "
MARKERS = (
    PREFIX+b"before=1 systemOwner=true uniqueHomeCrash=true targetAlive=true targetUnfocused=true frameSaved=true",
    PREFIX+b"acknowledgement=1",
    PREFIX+b"after=1 sameTarget=true focused=true actualSwitchOff=true",
)
MAX_PNG = 1024 * 1024
MAX_TRACE = 4 * 1024 * 1024

def check(ok):
    if not ok: raise ValueError("invalid scoped KitKat Launcher receipt")

def png_bytes(raw):
    check(0<len(raw)<=MAX_PNG and raw.startswith(b"\x89PNG\r\n\x1a\n")
          and len(raw)>=33 and struct.unpack(">II",raw[16:24])==(320,640))
    pos=8; image=False; ended=False
    while pos<len(raw):
        check(pos+12<=len(raw))
        size,kind=struct.unpack(">I4s",raw[pos:pos+8]); end=pos+8+size
        check(end+4<=len(raw) and zlib.crc32(raw[pos+4:end])&0xffffffff==struct.unpack(">I",raw[end:end+4])[0])
        if pos==8: check(kind==b"IHDR" and size==13)
        elif kind==b"IHDR": check(False)
        elif kind==b"IDAT": image |= size>0
        elif kind==b"IEND":
            check(size==0 and end+4==len(raw)); ended=True
        pos=end+4
    check(image and ended)
    return raw

def verify(trace, frame):
    check(0<len(trace)<=MAX_TRACE and trace.endswith(b"\n"))
    trace=re.sub(rb"\r{1,2}\n",b"\n",trace)
    check(b"\r" not in trace)
    lines=trace.splitlines()
    indexes=[i for i,x in enumerate(lines) if b"DASH_KITKAT_LAUNCHER" in x]
    rows=[lines[i] for i in indexes]
    if not rows:
        check(frame is None)
        return "NOT_USED"
    check(rows==list(MARKERS) and frame is not None)
    # This accommodation belongs before any later engine-choice/terminal
    # product result, never an appended marker masquerading as a test.
    later=[i for i,x in enumerate(lines) if x.startswith((b"DASH_SETTINGS_CARD ",b"PASS DASH-PIXELS ",b"INSTRUMENTATION_CODE:"))]
    if later: check(indexes[-1]<min(later))
    png_bytes(frame)
    return "ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION"

def read(path,limit):
    check(path.is_file() and not path.is_symlink() and path.stat().st_size<=limit)
    with path.open("rb") as f: data=f.read(limit+1)
    check(len(data)<=limit)
    return data

def main(args):
    if len(args)==2 and args[0]=="png":
        encoded=sys.stdin.buffer.read((MAX_PNG+2)//3*4+1)
        check(len(encoded)<=(MAX_PNG+2)//3*4)
        raw=png_bytes(base64.b64decode(encoded,validate=True))
        with Path(args[1]).open("xb") as f: f.write(raw)
    elif len(args)==3 and args[0]=="verify":
        path=Path(args[2])
        frame=read(path,MAX_PNG) if path.exists() or path.is_symlink() else None
        status=verify(read(Path(args[1]),MAX_TRACE),frame)
        print("KitKat Launcher accommodation: "+status)
    else: check(False)

if __name__=="__main__":
    try: main(sys.argv[1:])
    except (ValueError,OSError,TypeError,struct.error):
        sys.exit("invalid scoped KitKat Launcher receipt")

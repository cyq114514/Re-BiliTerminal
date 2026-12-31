"""Validate an actual stock Email accommodation; no CI retry or product verdict."""
import re
import sys
from pathlib import Path
from kitkat_launcher_ack import png_bytes, read, MAX_PNG, MAX_TRACE
from short_reference_fixture import verify_instrumentation

PREFIX=b"DASH_KITKAT_EMAIL "
MARKERS=(
    PREFIX+b"before=1 systemOwner=true uniqueEmailCrash=true stockSystemApp=true soleUid=true livePid=true targetAlive=true targetUnfocused=true frameSaved=true",
    PREFIX+b"acknowledgement=1",
    PREFIX+b"after=1 sameTarget=true focused=true actualSwitchOff=true",
)


def check(ok):
    if not ok:
        raise ValueError("invalid scoped KitKat Email receipt")


def verify(trace, frame):
    check(0<len(trace)<=MAX_TRACE and trace.endswith(b"\n"))
    trace=re.sub(rb"\r{1,2}\n",b"\n",trace)
    check(b"\r" not in trace)
    lines=trace.splitlines()
    indexes=[i for i,line in enumerate(lines) if b"DASH_KITKAT_EMAIL" in line]
    if not indexes:
        check(frame is None)
        return "NOT_USED"
    # One accommodation total. A successful receipt does not replace product
    # assertions or authorize re-running a failed original lane.
    check(not any(b"DASH_KITKAT_LAUNCHER" in line for line in lines))
    check([lines[i] for i in indexes]==list(MARKERS) and frame is not None)
    # Preserve legitimate KitKat shell-v1 omitted terminal, but reject every
    # explicit contradiction and malformed/duplicate/out-of-order terminal.
    # This additional strict check is scoped to Email accommodation only.
    verify_instrumentation(trace.decode("utf-8").splitlines(),19)
    later=[i for i,line in enumerate(lines) if line.startswith(
        (b"DASH_SETTINGS_CARD ",b"PASS DASH-PIXELS ",b"INSTRUMENTATION_CODE:",b"FAIL:"))]
    if later:
        check(indexes[-1]<min(later))
    png_bytes(frame)
    return "ACKNOWLEDGED_ORIGINAL_OFF_ASSERTION"


if __name__=="__main__":
    try:
        check(len(sys.argv)==3)
        path=Path(sys.argv[2])
        frame=read(path,MAX_PNG) if path.exists() or path.is_symlink() else None
        print("KitKat Email accommodation: "+verify(read(Path(sys.argv[1]),MAX_TRACE),frame))
    except (ValueError,OSError,TypeError):
        sys.exit("invalid scoped KitKat Email receipt")

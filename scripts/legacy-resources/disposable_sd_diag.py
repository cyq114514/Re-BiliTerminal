"""Bounded fixed-category evidence for disposable legacy AVD SD preflight."""
import re
import sys
from pathlib import Path

GUEST_PATTERNS = (
    r"SD_GUEST_BEGIN api=(19|21)",
    r"SD_QEMU kernel=[01] boot=[01]",
    r"SD_UID (root|shell|other)",
    r"SD_EXTERNAL (sdcard0|sdcard-alias|emulated|shell-emulated|primary-alias|missing|unexpected)",
    r"SD_BLOCK mmc=[01] vold=[01]",
    r"SD_MOUNTS exact=[01] primary=[01] secondary=[01] fuse=[01] rw=[01]",
    r"SD_ROOT exists=[01] dir=[01] writable=[01]",
    r"SD_(WRITE|READ|DELETE) ok",
    r"SD_FAILURE (identity|root-path|root-dir|mount-unproven|existing-probe|write|read|cleanup)",
    r"SD_RESIDUE uncertain",
    r"SD_GUEST_READY",
    r"SD_GUEST_EXIT=[0-9]{1,3}",
)
GUEST = re.compile("(?:"+"|".join(GUEST_PATTERNS)+")")


def guest_result(text, api):
    """No raw paths/errors in artifacts; even old adb false zero must not pass."""
    lines=[line for line in text.replace("\r", "").splitlines() if line]
    safe=[line for line in lines[:80] if GUEST.fullmatch(line)]
    unknown=len(lines)-len(safe)
    expected=(
        rf"SD_GUEST_BEGIN api={api}",
        r"SD_QEMU (?:kernel=1 boot=[01]|kernel=0 boot=1)",
        r"SD_UID (root|shell)",
        r"SD_EXTERNAL (sdcard0|sdcard-alias|emulated|shell-emulated|primary-alias)",
        r"SD_BLOCK mmc=[01] vold=[01]",
        r"SD_MOUNTS (?:exact=1 primary=[01]|exact=0 primary=1) secondary=[01] fuse=[01] rw=1",
        r"SD_ROOT exists=1 dir=1 writable=1",
        "SD_WRITE ok","SD_READ ok","SD_DELETE ok","SD_GUEST_READY","SD_GUEST_EXIT=0",
    )
    valid=api in ("19","21") and unknown==0 and len(safe)==len(expected) and all(
        re.fullmatch(pattern,line) for pattern,line in zip(expected,safe))
    return safe,unknown,valid


def waiting_for_mount(lines, unknown, api):
    """Retry only a witnessed pre-write, not-yet-mounted guest, never an
    ambiguous result or a potentially incomplete/unclean probe."""
    if unknown or len(lines)!=9 or lines[-1]!="SD_GUEST_EXIT=1":
        return False
    expected=(
        rf"SD_GUEST_BEGIN api={api}",
        r"SD_QEMU (?:kernel=1 boot=[01]|kernel=0 boot=1)",
        r"SD_UID (root|shell)",
        r"SD_EXTERNAL (sdcard0|sdcard-alias|emulated|shell-emulated|primary-alias|missing)",
        r"SD_BLOCK mmc=[01] vold=[01]",
        r"SD_MOUNTS exact=[01] primary=[01] secondary=[01] fuse=[01] rw=[01]",
        r"SD_ROOT exists=[01] dir=[01] writable=[01]",
        r"SD_FAILURE (root-dir|mount-unproven|root-path)",
        "SD_GUEST_EXIT=1",
    )
    return api in ("19","21") and all(re.fullmatch(p,l) for p,l in zip(expected,lines)) and (
        lines[7]!="SD_FAILURE root-path" or lines[3]=="SD_EXTERNAL missing")


def generated_config_categories(path, card):
    """Actual derived emulator hardware config, not the source AVD request.
    Paths (including an unexpected SD image path) never enter artifacts."""
    try:
        with path.open("rb") as stream:
            raw=stream.read(65537)
        if len(raw)>65536:return "emulator-generated-sd-config available=0 oversized=1"
        values={}
        for line in raw.decode("utf-8","replace").splitlines():
            key,sep,value=line.partition("=")
            if sep and key.strip().lower() in ("hw.sdcard","sdcard.path"):
                values.setdefault(key.strip().lower(),[]).append(value.strip())
        card_on=values.get("hw.sdcard",[])
        path_values=values.get("sdcard.path",[])
        enabled=card_on[0] if len(card_on)==1 and card_on[0] in ("yes","no") else "unknown"
        path_state="missing"
        if len(path_values)==1 and path_values[0]:
            observed=Path(path_values[0])
            path_state="expected" if observed.is_absolute() and observed==card else "other"
        elif len(path_values)>1:path_state="ambiguous"
        return f"emulator-generated-sd-config available=1 enabled={enabled} image={path_state}"
    except OSError:
        return "emulator-generated-sd-config available=0"


def emulator_categories(path):
    """Only aggregate known SD/MMC diagnostic categories; never raw log text/paths."""
    try:
        with path.open("rb") as stream:
            stream.seek(0,2);stream.seek(max(0,stream.tell()-524288))
            data=stream.read(524288).decode("utf-8","replace")
    except OSError:
        return "emulator-sd-log available=0"
    lines=data.lower().splitlines()
    relevant=[s for s in lines if re.search(r"sd.?card|mmcblk|mmc card|sd.?image",s)]
    faults=sum(bool(re.search(r"fail|error|cannot|could not|invalid|missing|not found|unable|denied",s)) for s in relevant)
    readonly=sum(bool(re.search(r"read.?only|not writ",s)) for s in relevant)
    absent=sum(bool(re.search(r"no (?:sd.?card|mmc)|not (?:present|attached|mounted)",s)) for s in relevant)
    return f"emulator-sd-log available=1 relevant={len(relevant)} fault={faults} readonly={readonly} absent={absent}"


if __name__=="__main__":
    if len(sys.argv)==4 and sys.argv[1]=="guest":
        path=Path(sys.argv[2])
        # Bounded; any oversized/extra output cannot count as success.
        with path.open("rb") as stream:
            raw=stream.read(32769)
        lines,unknown,valid=guest_result(raw[:32768].decode("utf-8","replace"),sys.argv[3])
        for line in lines:print(line)
        print("guest-output unknown="+str(unknown)+" oversized="+str(int(len(raw)>32768)))
        if len(raw)>32768:sys.exit(2)
        sys.exit(0 if valid else 1 if waiting_for_mount(lines,unknown,sys.argv[3]) else 2)
    elif len(sys.argv)==3 and sys.argv[1]=="emulator":
        print(emulator_categories(Path(sys.argv[2])))
    elif len(sys.argv)==4 and sys.argv[1]=="config":
        print(generated_config_categories(Path(sys.argv[2]),Path(sys.argv[3])))
    else:sys.exit(2)

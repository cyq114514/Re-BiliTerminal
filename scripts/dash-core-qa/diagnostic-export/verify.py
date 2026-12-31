#!/usr/bin/env python3
"""A real app-side witness and a single actual independent UID receipt are mandatory."""
import re
import sys
from pathlib import Path

HEX=r"[0-9a-f]{64}"
APP=re.compile(rf"DASH_EXPORT_APP_RECEIPT selectedBytes=([1-9][0-9]*) selectedSha=({HEX}) laterSha=({HEX})")
REC=re.compile(rf"PASS bytes=([1-9][0-9]*) sha256=({HEX}) readonly=true distinctUid=true")

def verify(raw,receiver,rc):
    lines=raw.splitlines()
    if rc!=0:
        raise ValueError("instrumentation transport failed")
    nonempty=[x for x in lines if x.strip()]
    if ([x for x in lines if x.startswith("INSTRUMENTATION_CODE:")]!=["INSTRUMENTATION_CODE: -1"]
            or len(nonempty)<3 or nonempty[-1]!="INSTRUMENTATION_CODE: -1"
            or nonempty[-3]!="INSTRUMENTATION_RESULT: stream=" or not APP.fullmatch(nonempty[-2])
            or len([x for x in lines if x.startswith("INSTRUMENTATION_RESULT: stream=")])!=1
            or any(re.search(r"INSTRUMENTATION_(FAILED|ABORTED)|^INSTRUMENTATION_STATUS_CODE: -|^FAIL[: ]|^java\..*(Exception|Error)",x) for x in lines)):
        raise ValueError("failed or ambiguous instrumentation result")
    for marker in ("DASH_EXPORT_STAGE SETTINGS actual=true indexed=true parallel=false diagnostics=true",
                   "DASH_EXPORT_STAGE EARLY_NATIVE_STOP sameCore=true rendered=true bothTracks=true",
                   "DASH_EXPORT_STAGE CHOOSER_READY exactOwner=true exactRecipient=true immutable=true",
                   "DASH_EXPORT_STAGE CHOOSER_TOUCH actual=true method=UiAutomation down=true up=true",
                   "DASH_EXPORT_STAGE RECEIVER_BEFORE_FINISH exactBytes=true exactDigest=true readonly=true distinctUid=true"):
        if lines.count(marker)!=1:raise ValueError("native/settings acceptance missing")
    app=[APP.fullmatch(x) for x in lines if x.startswith("DASH_EXPORT_APP_RECEIPT")]
    received=[REC.fullmatch(x) for x in receiver.splitlines() if x.strip()]
    if len(app)!=1 or not app[0] or len(received)!=1 or not received[0]:
        raise ValueError("app or independent receiver absent/ambiguous")
    size,selected,later=app[0].groups()
    ready="DASH_EXPORT_STAGE CHOOSER_READY exactOwner=true exactRecipient=true immutable=true"
    touch="DASH_EXPORT_STAGE CHOOSER_TOUCH actual=true method=UiAutomation down=true up=true"
    chosen=f"DASH_EXPORT_STAGE CHOOSER actual=true selectedBytes={size} selectedSha={selected} laterSha={later}"
    early="DASH_EXPORT_STAGE EARLY_NATIVE_STOP sameCore=true rendered=true bothTracks=true"
    received_while_alive="DASH_EXPORT_STAGE RECEIVER_BEFORE_FINISH exactBytes=true exactDigest=true readonly=true distinctUid=true"
    if lines.count(chosen)!=1 or not (
            lines.index(early)<lines.index(ready)<lines.index(touch)<lines.index(chosen)<lines.index(received_while_alive)
            <lines.index("INSTRUMENTATION_RESULT: stream=")<lines.index("INSTRUMENTATION_CODE: -1")):
        raise ValueError("actual authorized chooser input not verified in order")
    if not 1<=int(size)<=256*1024 or selected==later or received[0].groups()!=(size,selected):
        raise ValueError("immutable selected snapshot mismatch")
    return f"PASS DASH-DIAGNOSTIC-EXPORT api=28 early=true parallel=false pressure=true receiver=true bytes={size} sha256={selected}"

if __name__=="__main__":
    print(verify(Path(sys.argv[1]).read_text(),Path(sys.argv[2]).read_text(),int(sys.argv[3])))

#!/usr/bin/env python3
"""Seal only fresh offline AVD outputs, not an approval or a comparison with a baseline."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import sys

spec = importlib.util.spec_from_file_location("visual_contract", Path(__file__).with_name("visual-contract.py"))
v = importlib.util.module_from_spec(spec)
spec.loader.exec_module(v)
CASE = "com.RobinNotBad.BiliClient.ui.RecommendVisualEvidence#tapFirstTileOpensExpectedDetailAndReturn"


def seal(root, sha, run, attempt, job, api, shape):
    # Never emit a receipt when anything remains from an earlier collection.
    if {p.name for p in root.iterdir()} != {"results.xml","device.json","grid.png"}:
        raise ValueError("incomplete or previously sealed sample")
    real = v.device(v.read_json(root / "device.json"))
    expected = {19:"square",30:"native-round"}
    if (api not in expected or real["api"] != api or shape != expected[api] or real["shape"] != shape
            or real["abi"] != "x86" or real["width"] != 240 or real["height"] != 240
            or real["ui_scale"] != 180 or real["dpi"] != 160 or real["fixture"] != "recommend-grid-two-offline-v1"):
        raise ValueError("runtime and declared recommendation sample differ")
    xd = hashlib.sha256(v.read_bytes(root/"results.xml", 65536)).hexdigest()
    if v.cases(root/"results.xml",xd) != {CASE:"PASSED"}:
        raise ValueError("one executed passing coordinate case required")
    png = v.read_bytes(root/"grid.png",2*1024*1024)
    if (not png.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR")
            or tuple(int.from_bytes(png[i:i+4],"big") for i in (16,20)) != (240,240)):
        raise ValueError("invalid captured frame")
    # Host collector uses the existing container only. Validate CRCs and IEND without installing a decoder.
    import zlib
    offset, idat = 8, False
    while offset < len(png):
        length = int.from_bytes(png[offset:offset+4],"big")
        end = offset+12+length
        if end > len(png): raise ValueError("truncated frame")
        tag = png[offset+4:offset+8]
        if zlib.crc32(png[offset+4:end-4]) != int.from_bytes(png[end-4:end],"big"):
            raise ValueError("bad frame CRC")
        idat |= tag == b"IDAT" and length > 0
        offset=end
        if tag == b"IEND": break
    if tag != b"IEND" or length or offset != len(png) or not idat: raise ValueError("incomplete frame")
    origin = dict(sha=sha,run=run,attempt=attempt,job=job,sample=f"rec-api{api}-grid180")
    v.provenance(dict(origin,receipt_sha256="0"*64))
    receipt=dict(schema=1,**origin,device=real,junit_sha256=xd,captures={"grid":hashlib.sha256(png).hexdigest()})
    data=(json.dumps(receipt,ensure_ascii=True,sort_keys=True,indent=2)+"\n").encode()
    with (root/"evidence.json").open("xb") as f: f.write(data)
    return hashlib.sha256(data).hexdigest()


if __name__ == "__main__":
    root = Path(sys.argv[1])
    digest = seal(root,sys.argv[2],os.environ["GITHUB_RUN_ID"],int(os.environ["GITHUB_RUN_ATTEMPT"]),
                  os.environ["RECOMMEND_CHECK_RUN_ID"],int(sys.argv[3]),sys.argv[4])
    print("Real recommendation input and receipt collected; no approved visual baseline. receipt SHA-256:",digest)
    with open(os.environ["GITHUB_STEP_SUMMARY"],"a",encoding="utf-8") as f:
        f.write(f"### Recommendation coordinate test / no approved visual baseline\n"
                f"Checkout `{sys.argv[2]}`; run `{os.environ['GITHUB_RUN_ID']}` / attempt "
                f"`{os.environ['GITHUB_RUN_ATTEMPT']}` / job `{os.environ['RECOMMEND_CHECK_RUN_ID']}`. "
                f"Receipt SHA-256: `{digest}`. Device: API {int(sys.argv[3])}, {sys.argv[4]}, 240×240, 1.8×. "
                "This verifies fixture navigation, not visual equivalence or a physical watch.\n")

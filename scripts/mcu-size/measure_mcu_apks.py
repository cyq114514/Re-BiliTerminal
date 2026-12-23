"""Compare two already-built APKs. Does not build, sign, install or upload.
Usage: python3 measure_mcu_apks.py BASE.apk PR222.apk
A trusted build receipt must separately verify checkout, AGP/R8, variant, ABI,
unsigned output and toolchain. This script verifies only the supplied bytes.
"""
import hashlib
import json
import re
import struct
import sys
import zipfile
from pathlib import Path

LICENSE = "assets/licenses/material-color-utilities.txt"
LICENSE_HASH = "59d0e46a205f3f112386619e574e427f95d15307c77e033ae292736614ffd1b6"
DEX = re.compile(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex")
NUMERIC = ("apk_bytes", "dex_files", "dex_bytes", "dex_compressed_bytes", "method_refs", "license_bytes", "license_compressed_bytes")

def check(cond, desc):
    if not cond:
        raise ValueError(desc)

def metrics(path):
    p = Path(path)
    with p.open("rb") as f:
        digest = hashlib.file_digest(f, "sha256").hexdigest()
    with zipfile.ZipFile(p) as z:
        files = z.infolist()
        names = [e.filename for e in files]
        check(len(names) == len(set(names)), "duplicate ZIP entry")
        ds = sorted((e for e in files if DEX.fullmatch(e.filename)), key=lambda e: e.filename)
        check("classes.dex" in names and len(ds) > 0, "no primary DEX")
        dex = []
        for e in ds:
            with z.open(e) as src:
                head = src.read(112)
            check(len(head) == 112 and re.fullmatch(rb"dex\n0(?:35|37|38|39|40)\0", head[:8]), "unexpected DEX")
            size, header, endian = struct.unpack_from("<III", head, 32)
            methods, off = struct.unpack_from("<II", head, 88)
            check(size == e.file_size and header == 112 and endian == 0x12345678, "invalid DEX header")
            check((methods == 0 and off == 0) or (methods > 0 and off >= header and off + 8 * methods <= size), "invalid method table")
            dex.append(dict(name=e.filename, bytes=e.file_size, compressed=e.compress_size, method_refs=methods))
        lic = z.getinfo(LICENSE) if LICENSE in names else None
        check(lic is None or lic.file_size <= 65536, "unexpected license size")
        sha = hashlib.sha256(z.read(lic)).hexdigest() if lic else None
        abi = sorted({n.split("/")[1] for n in names if n.startswith("lib/") and n.endswith(".so") and len(n.split("/")) == 3})
        return dict(apk_sha256=digest, apk_bytes=p.stat().st_size, dex_files=len(dex), dex=dex,
                    dex_bytes=sum(d["bytes"] for d in dex), dex_compressed_bytes=sum(d["compressed"] for d in dex),
                    method_refs=sum(d["method_refs"] for d in dex), abi=abi,
                    license_bytes=lic.file_size if lic else 0, license_compressed_bytes=lic.compress_size if lic else 0,
                    license_sha256=sha)

def compare(a, b):
    check(a["abi"] == b["abi"] == ["armeabi-v7a"], "different or unexpected Release ABIs")
    check(b["license_sha256"] == LICENSE_HASH, "expected #222 original license bytes not bundled")
    return dict(baseline=a, candidate=b, delta={n:b[n]-a[n] for n in NUMERIC},
                scope="APK bytes only. Method refs sum DEX tables; not unique methods or proof of R8/device behavior.")

if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    print(json.dumps(compare(metrics(sys.argv[1]), metrics(sys.argv[2])), indent=2))

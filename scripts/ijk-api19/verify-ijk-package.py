#!/usr/bin/env python3
"""Reject drift in tracked native inputs and unexpected IJK sets in the APK."""
import hashlib
import re
import sys
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
LIBS = {f"libijk{part}.so" for part in ("ffmpeg", "sdl", "player")}
ABIS = {"armeabi-v7a", "x86"}


def check_inputs():
    for abi in ABIS:
        folder = HERE / "prebuilt" / abi
        rows = (folder / "SHA256SUMS").read_text().splitlines()
        hashes = dict((filename, digest) for digest, filename in (row.split() for row in rows))
        if len(hashes) != len(rows) or set(hashes) != LIBS | {"ffmpeg-config.h"}:
            raise ValueError(f"Unexpected checksum manifest for {abi}")
        for filename, expected in hashes.items():
            source = folder if filename == "ffmpeg-config.h" else ROOT / "app" / "libs" / abi
            if hashlib.sha256((source / filename).read_bytes()).hexdigest() != expected:
                raise ValueError(f"Unverified IJK build input: {abi}/{filename}")


def check_apk(path, abis):
    if not abis or set(abis) - ABIS or len(set(abis)) != len(abis):
        raise ValueError("Specify the exact expected IJK ABIs")
    with zipfile.ZipFile(path) as apk:
        entries = [name for name in apk.namelist() if re.fullmatch(r"lib/[^/]+/lib(?:ijk|rbd)[^/]*\.so", name)]
    expected = {f"lib/{abi}/{lib}" for abi in abis for lib in LIBS}
    if set(entries) != expected or len(entries) != len(expected):
        raise ValueError(f"Unexpected native IJK entries in {path}: {entries}")
    print(f"{path}: one verified IJK set per ABI ({', '.join(abis)})")


if __name__ == "__main__":
    try:
        check_inputs()
        check_apk(sys.argv[1], sys.argv[2:])
    except (OSError, ValueError, IndexError, zipfile.BadZipFile) as exc:
        sys.exit(str(exc))

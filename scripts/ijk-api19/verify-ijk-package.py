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
    # A changed native patch with the previous binary checksums is not evidence
    # that the patch was built. Require both committed ABI provenance receipts.
    patch_hash = hashlib.sha256((HERE / "ijk-api19-parity.patch").read_bytes()).hexdigest()
    for abi in ABIS:
        folder = HERE / "prebuilt" / abi
        fields = (folder / "build-info.txt").read_text().splitlines()
        info = dict(line.split("=", 1) for line in fields)
        if (len(info) != len(fields) or set(info) != {"ijkplayer", "wolfssl", "ndk", "app_api", "patch_sha256", "raw_ffmpeg_config_sha256"}
                or info["ijkplayer"] != "fcd780d737aa71ff4bd50f23353b77f73ab6a655"
                or info["wolfssl"] != "3c5eead44904df64e6a5a1f4ebdce377d35a849a"
                or info["ndk"] not in {"r10e (64-bit)", "r10e-rc4 (64-bit)"}
                or info["app_api"] != "19" or info["patch_sha256"] != patch_hash
                or not re.fullmatch(r"[a-f0-9]{64}", info["raw_ffmpeg_config_sha256"])):
            raise ValueError(f"Unverified IJK source/toolchain provenance: {abi}")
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

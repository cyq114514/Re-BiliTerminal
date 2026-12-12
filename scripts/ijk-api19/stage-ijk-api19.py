#!/usr/bin/env python3
"""Stage only checksum-verified API 19 IJK libraries and preserve other native inputs."""
import hashlib
import re
import runpy
import shutil
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ELF = runpy.run_path(str(HERE.parent / "stage-ijk-dash-sidecar.py"))
LIBS = tuple(name.decode() for name in ELF["NAMES"])
CHECKED = set(LIBS) | {"ffmpeg-config.h"}
ABIS = {"armeabi-v7a", "x86"}


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def validate(source, abi):
    folder = source / abi
    raw_info = (folder / "build-info.txt").read_text().splitlines()
    info = dict(line.split("=", 1) for line in raw_info)
    if len(info) != len(raw_info) or set(info) != {"ijkplayer", "wolfssl", "ndk", "app_api", "patch_sha256"}:
        raise ValueError(f"{abi}: unexpected provenance fields")
    if (info["ijkplayer"], info["wolfssl"], info["app_api"], info["patch_sha256"]) != (
            ELF["SOURCE_IJK"], ELF["SOURCE_WOLFSSL"], "19", sha(HERE / "ijk-api19-parity.patch")) \
            or info["ndk"] not in {"r10e (64-bit)", "r10e-rc4 (64-bit)"}:
        raise ValueError(f"{abi}: source, toolchain or patch mismatch")
    digests = {}
    for line in (folder / "SHA256SUMS").read_text().splitlines():
        match = re.fullmatch(r"([a-f0-9]{64})  ([a-z0-9.-]+)", line)
        if not match or match[2] in digests:
            raise ValueError(f"{abi}: invalid or duplicate checksum")
        digests[match[2]] = match[1]
    if set(digests) != CHECKED:
        raise ValueError(f"{abi}: unexpected files in checksum manifest")
    for name, digest in digests.items():
        if sha(folder / name) != digest:
            raise ValueError(f"{abi}: checksum mismatch: {name}")

    for name in LIBS:
        # Reuse the sidecar's ELF/SONAME/DT_NEEDED validation, not its renaming result.
        ELF["patch_elf"]((folder / name).read_bytes(), name.encode(), ELF["MACHINE"][abi])
    return folder


def stage(source, vendor, output, abis):
    if not abis or set(abis) - ABIS or len(set(abis)) != len(abis):
        raise ValueError("Expected a unique subset of armeabi-v7a and x86")
    verified = {abi: validate(source, abi) for abi in abis}
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        tree = Path(tmp) / "jni"
        for abi, folder in verified.items():
            dest = tree / abi
            dest.mkdir(parents=True)
            for path in (vendor / abi).glob("*.so"):
                if path.name not in LIBS:
                    shutil.copyfile(path, dest / path.name)
            for name in LIBS:
                shutil.copyfile(folder / name, dest / name)
        if output.exists():
            shutil.rmtree(output)
        tree.rename(output)


if __name__ == "__main__":
    try:
        stage(*(Path(value) for value in sys.argv[1:4]), sys.argv[4:])
    except (OSError, ValueError, IndexError) as exc:
        sys.exit(f"API 19 IJK staging failed: {exc}. See docs/modules/player.md.")

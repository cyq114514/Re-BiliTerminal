"""No native binary fallback is permitted on the source-built path."""
import hashlib
import json
import re

IJK = "8e83923cb51bc70e2ba51f6db98e6a3d6a7d9ecd"
MACHINES = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40), "x86": (1, 3)}
LIBS = ("libijkffmpeg.so", "libijkplayer.so", "libijksdl.so")


def digest(data):
    return hashlib.sha256(data).hexdigest()


def read_native(root, expected_patch, classic_baseline):
    if not root.is_dir() or root.is_symlink():
        raise ValueError("native source build directory must exist")
    wanted = {f"{abi}/{lib}" for abi in MACHINES for lib in LIBS}
    hashes = {}
    for line in (root / "SHA256SUMS").read_text().splitlines():
        match = re.fullmatch(r"([0-9a-f]{64})  ([a-z0-9_-]+/libijk[a-z]+\.so)", line)
        if not match or match[2] in hashes:
            raise ValueError("inconsistent or duplicate SHA256SUMS")
        hashes[match[2]] = match[1]
    if hashes.keys() != wanted or {str(x.relative_to(root)) for x in root.rglob("*.so")} != wanted:
        raise ValueError("missing or unexpected native library")
    approved = {}
    for abi, (bits, machine) in MACHINES.items():
        provenance = json.loads((root / "provenance" / (abi + ".json")).read_text())
        if (provenance.get("abi") != abi or provenance.get("source_commit") != IJK
                or provenance.get("patch_sha256") != digest(expected_patch.read_bytes())
                or provenance.get("with_wolfssl") is not False
                or provenance.get("biliclassic_profile") is not True
                or not re.fullmatch("[0-9a-f]{64}", str(provenance.get("ffmpeg_config_sha256", "")))
                or (abi == "x86" and provenance.get("ndk") != "r10e")):
            raise ValueError("mismatched native source provenance: " + abi)
        for lib in LIBS:
            rel = abi + "/" + lib
            path = root / rel
            if path.is_symlink() or path.parent.is_symlink() or not path.is_file():
                raise ValueError("native artifacts must be regular files")
            data = path.read_bytes()
            if digest(data) != hashes[rel]:
                raise ValueError("native checksum mismatch: " + rel)
            if (len(data) < 64 or data[:4] != b"\x7fELF" or data[4:6] != bytes([bits, 1])
                    or data[16:20] != bytes([3, 0, machine, 0])):
                raise ValueError("wrong Android ELF ABI: " + rel)
            if lib == "libijkplayer.so" and hashes[rel] in classic_baseline:
                raise ValueError("stock player cannot be labeled diagnostic")
            approved[rel] = data
    return approved

#!/usr/bin/env python3
"""Prepare coexisting DASH libraries without changing the vendored legacy IJK files."""
import hashlib
import json
import struct
import sys
from pathlib import Path

# BiliClassic 480e3a95e84aad23737156babf6256a24a0a4f36; verify the
# original before changing only DT_SONAME / DT_NEEDED strings.
PIN = {
    "armeabi-v7a": (
        "6086d3f2e244d6a24cd8a492dcaa7c57896e6d1e2a90318cfd05ac00dff51ed7",
        "31f063c830796227f05e5607954686c51450726e094a4d272037e0c5e446001a",
        "8a7f0b0c2042f27f8a9a9455f080e12c7c8a7b48a891cb6fa783ea0e8d2d4fd7",
    ),
    "x86": (
        "951bac93ddb8de842b82ec327b7a38058b5cb9bd348ecf2a6d43e80740914368",
        "8d49877f76164737cb6bb2f7f3e319483ef255e9b7bc15f0378174a9baf4cfc5",
        "3917f604d378fb030095cb653eeb9a2085591e80772bc6f93b3bdd076036779a",
    ),
    "arm64-v8a": (
        "357698a8c0574555a4adabf1bff2615b6c0ff3f32a7d63918c70f64a6280f778",
        "1681c9796b82c02f2bd48da64a4e68a1863f9c397f465adb8b9c3d9234805a61",
        "d8cf5e40d6927be8a7ed7f2ba7a7016ef92c30dc1544be7ffd60574d5f38a928",
    ),
}
SOURCE_IJK = "0ed5e6a44b32a706afc14764e3c28b23192f606a"
SOURCE_WOLFSSL = "3c5eead44904df64e6a5a1f4ebdce377d35a849a"
MACHINE = {"armeabi-v7a": 40, "x86": 3, "arm64-v8a": 183}
NAMES = [b"libijkffmpeg.so", b"libijksdl.so", b"libijkplayer.so"]
RENAME = {name: name.replace(b"libijk", b"librbd", 1) for name in NAMES}


def patch_elf(src, own_name, machine):
    """Rename the declared dynamic library names; leave JNI symbols and code alone."""
    if len(src) < 64 or src[:4] != b"\x7fELF" or src[4] not in (1, 2) or src[5] != 1:
        raise ValueError("expected little-endian ELF")
    if struct.unpack_from("<HH", src, 16) != (3, machine):
        raise ValueError("wrong ABI or not a shared library")
    is_64 = src[4] == 2
    header_offset = struct.unpack_from("<Q" if is_64 else "<I", src, 32 if is_64 else 28)[0]
    stride, count = struct.unpack_from("<HH", src, 54 if is_64 else 42)
    loads, dynamic = [], None
    for i in range(count):
        at = header_offset + i * stride
        if is_64:
            kind, _, offset, virtual, _, size = struct.unpack_from("<IIQQQQ", src, at)
        else:
            kind, offset, virtual, _, size = struct.unpack_from("<IIIII", src, at)
        if kind == 1:  # PT_LOAD
            loads.append((virtual, offset, size))
        elif kind == 2:  # PT_DYNAMIC
            dynamic = (offset, size)
    if dynamic is None:
        raise ValueError("missing dynamic segment")
    fmt = "<qQ" if is_64 else "<iI"
    offs, size = dynamic
    if size % struct.calcsize(fmt) or offs + size > len(src):
        raise ValueError("invalid dynamic segment")
    entries = []
    for kind, value in struct.iter_unpack(fmt, src[offs:offs + size]):
        if kind == 0:
            break
        entries.append((kind, value))
    strings = next((v for t, v in entries if t == 5), None)   # DT_STRTAB
    length = next((v for t, v in entries if t == 10), None)  # DT_STRSZ
    if strings is None or length is None:
        raise ValueError("missing dynamic strings")
    base = next((o + strings - v for v, o, n in loads if v <= strings < v + n
                 and strings + length <= v + n), None)
    if base is None or base + length > len(src):
        raise ValueError("dynamic strings outside loadable file")
    out, soname, deps = bytearray(src), [], set()
    for kind, value in entries:
        if kind not in (1, 14):  # DT_NEEDED / DT_SONAME
            continue
        if value >= length:
            raise ValueError("invalid dynamic string offset")
        start = base + value
        end = src.index(0, start, base + length)
        name = src[start:end]
        if kind == 14:
            soname.append(name)
        elif name in RENAME:
            deps.add(name)
        if name in RENAME:
            out[start:end] = RENAME[name]
    expect = set(NAMES[:NAMES.index(own_name)])
    if soname != [own_name] or deps != expect:
        raise ValueError(f"unexpected IJK linkage: soname={soname}, dependencies={deps}")
    return bytes(out)


def source_hashes(path):
    manifest = json.loads((path / "source.json").read_text())
    if (manifest.get("ijk"), manifest.get("wolfssl"), manifest.get("ndk"), manifest.get("profile")) != (
            SOURCE_IJK, SOURCE_WOLFSSL, "27.0.12077973", "vp9-webm-v1"):
        raise ValueError(f"{path.name}: rebuild with scripts/prepare-ijk-upstream.sh")
    hashes = manifest["sha256"]
    return tuple(hashes[name.decode()] for name in NAMES)


def stage(source, output, abis, upstream=False):
    writes = {}
    for abi in abis:
        digests = source_hashes(source / abi) if upstream else PIN[abi]
        for name, digest in zip(NAMES, digests):
            original = source / abi / name.decode()
            blob = original.read_bytes()
            if hashlib.sha256(blob).hexdigest() != digest:
                raise ValueError(f"unrecognized pinned binary: {abi}/{name.decode()}")
            writes[output / abi / RENAME[name].decode()] = patch_elf(blob, name, MACHINE[abi])
    for path, blob in writes.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        tmp.write_bytes(blob)
        tmp.replace(path)


if __name__ == "__main__":
    args = sys.argv[3:]
    upstream = args[:1] == ["--upstream"]
    stage(Path(sys.argv[1]), Path(sys.argv[2]), args[1:] if upstream else args, upstream)

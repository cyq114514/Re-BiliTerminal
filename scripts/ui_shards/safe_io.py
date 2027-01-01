#!/usr/bin/env python3
"""Root-confined, multi-segment O_NOFOLLOW + openat safe file reader & ISO-BMFF/MP4 verifier.

Security invariants:
- Every path component from the pinned root directory fd down to the final file or directory
  is traversed one segment at a time using `dir_fd` with `O_NOFOLLOW | O_CLOEXEC`.
- Symlink ancestors (e.g. symlinked `attempt-1/`, `screenshots/`, `clannad-recordings/`),
  absolute paths, `..` traversal, NUL/control bytes, hardlinks (`st_nlink != 1`), non-regular
  files (FIFOs, devices, sockets), oversize files, and concurrent write races (fstat before/after)
  all fail closed with `SafeIOError`.
"""
import hashlib
import json
import os
from pathlib import Path
import stat
import struct
import tempfile

MAX_DEFAULT_BYTES = 8 * 1024 * 1024
MAX_MP4_BYTES = 32 * 1024 * 1024
MIN_MP4_BYTES = 1001


class SafeIOError(ValueError):
    """Fail-closed confinement, symlink, race, or format violation."""


def _validate_rel_parts(rel_path):
    if isinstance(rel_path, Path):
        if rel_path.is_absolute():
            raise SafeIOError("absolute-path-forbidden")
        raw = rel_path.as_posix()
    elif isinstance(rel_path, str):
        raw = rel_path
    else:
        raise SafeIOError("invalid-path-type")
    if not raw or raw.startswith("/") or "\\" in raw or "\x00" in raw:
        raise SafeIOError("invalid-relative-path")
    if any(ord(ch) < 32 or ord(ch) == 127 for ch in raw):
        raise SafeIOError("control-char-in-path")
    parts = raw.split("/")
    for part in parts:
        if part in ("", ".", ".."):
            raise SafeIOError(f"path-traversal-or-empty-segment:{part!r}")
    return parts


class ConfinedRoot:
    """Pinned root directory fd enforcing per-segment O_NOFOLLOW openat traversal."""

    def __init__(self, root_path: Path):
        p = Path(root_path)
        if not p.is_dir() or p.is_symlink():
            raise SafeIOError("root-not-real-directory")
        flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW | os.O_CLOEXEC
        try:
            self._fd = os.open(p, flags)
        except OSError as exc:
            raise SafeIOError(f"cannot-pin-root:{exc.errno}") from exc
        info = os.fstat(self._fd)
        if not stat.S_ISDIR(info.st_mode):
            os.close(self._fd)
            self._fd = -1
            raise SafeIOError("root-fd-not-directory")
        self.path = p

    def close(self):
        if getattr(self, "_fd", -1) >= 0:
            os.close(self._fd)
            self._fd = -1

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        self.close()

    def _open_dir_chain(self, dir_parts):
        """Walk intermediate directory components strictly with O_DIRECTORY | O_NOFOLLOW."""
        if self._fd < 0:
            raise SafeIOError("closed-confined-root")
        cur_fd = self._fd
        owned = False
        try:
            for part in dir_parts:
                nxt = os.open(
                    part,
                    os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW | os.O_CLOEXEC,
                    dir_fd=cur_fd,
                )
                if owned:
                    os.close(cur_fd)
                cur_fd = nxt
                owned = True
            return cur_fd, owned
        except OSError as exc:
            if owned:
                os.close(cur_fd)
            raise SafeIOError(f"confined-dir-open-failed:{'/'.join(dir_parts)}:{exc.errno}") from exc

    def open_subroot(self, rel_dir):
        """Verify every component of rel_dir is a real non-symlink directory and return a ConfinedSubRoot."""
        parts = _validate_rel_parts(rel_dir)
        fd, owned = self._open_dir_chain(parts)
        assert owned
        return _FdDirView(fd, "/".join(parts))

    def list_dir(self, rel_dir=None):
        """List entry names of root or rel_dir without following any symlink component."""
        if rel_dir is None:
            if self._fd < 0:
                raise SafeIOError("closed-confined-root")
            return sorted(os.listdir(self._fd))
        parts = _validate_rel_parts(rel_dir)
        fd, owned = self._open_dir_chain(parts)
        try:
            return sorted(os.listdir(fd))
        finally:
            if owned:
                os.close(fd)

    def lstat_rel(self, rel_path):
        """Return os.lstat of rel_path while verifying all ancestor directories are non-symlinks."""
        parts = _validate_rel_parts(rel_path)
        parent_fd, owned = self._open_dir_chain(parts[:-1])
        try:
            return os.lstat(parts[-1], dir_fd=parent_fd)
        except OSError as exc:
            raise SafeIOError(f"lstat-failed:{rel_path}:{exc.errno}") from exc
        finally:
            if owned:
                os.close(parent_fd)

    def exists_or_link(self, rel_path):
        """Check whether rel_path exists (or is a symlink) inside verified non-symlink ancestors.

        If any ancestor is a symlink, raises SafeIOError (never silently treats symlinked ancestor as missing).
        """
        parts = _validate_rel_parts(rel_path)
        parent_fd, owned = self._open_dir_chain(parts[:-1])
        try:
            try:
                os.lstat(parts[-1], dir_fd=parent_fd)
                return True
            except FileNotFoundError:
                return False
            except OSError as exc:
                raise SafeIOError(f"stat-error:{rel_path}:{exc.errno}") from exc
        finally:
            if owned:
                os.close(parent_fd)

    def read_bytes(self, rel_path, max_bytes: int = MAX_DEFAULT_BYTES):
        """Read a regular non-symlink file confined to this root, detecting races and hardlinks."""
        parts = _validate_rel_parts(rel_path)
        parent_fd, owned = self._open_dir_chain(parts[:-1])
        try:
            try:
                fd = os.open(
                    parts[-1],
                    os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC,
                    dir_fd=parent_fd,
                )
            except OSError as exc:
                raise SafeIOError(f"unreadable-or-symlink:{rel_path}:{exc.errno}") from exc
            with os.fdopen(fd, "rb") as fp:
                before = os.fstat(fp.fileno())
                if (
                    not stat.S_ISREG(before.st_mode)
                    or before.st_nlink != 1
                    or before.st_size <= 0
                    or before.st_size > max_bytes
                ):
                    raise SafeIOError(f"invalid-regular-file:{rel_path}")
                chunks = []
                total = 0
                while True:
                    chunk = fp.read(min(65536, max_bytes + 1 - total))
                    if not chunk:
                        break
                    chunks.append(chunk)
                    total += len(chunk)
                    if total > max_bytes:
                        raise SafeIOError(f"oversize-file:{rel_path}")
                after = os.fstat(fp.fileno())
                data = b"".join(chunks)
                if (
                    len(data) != before.st_size
                    or before.st_size != after.st_size
                    or before.st_dev != after.st_dev
                    or before.st_ino != after.st_ino
                    or before.st_mtime_ns != after.st_mtime_ns
                    or after.st_nlink != 1
                ):
                    raise SafeIOError(f"concurrent-write-race:{rel_path}")
            return data, hashlib.sha256(data).hexdigest()
        finally:
            if owned:
                os.close(parent_fd)

    def read_text(self, rel_path, max_bytes: int = MAX_DEFAULT_BYTES):
        raw, digest = self.read_bytes(rel_path, max_bytes=max_bytes)
        return raw.decode("utf-8", "replace"), digest

    def read_json(self, rel_path, max_bytes: int = MAX_DEFAULT_BYTES):
        raw, digest = self.read_bytes(rel_path, max_bytes=max_bytes)
        return parse_strict_json(raw, str(rel_path)), digest


def compute_confined_tree_digest(view: ConfinedRoot, *, max_file_bytes: int = MAX_MP4_BYTES) -> str:
    """Compute a deterministic SHA-256 digest of all regular files under a ConfinedRoot.

    Strictly traverses with O_NOFOLLOW; rejects symlinks, hardlinks, and non-regular files.
    """
    file_hashes = {}

    def _walk(cur_view: ConfinedRoot, prefix: str):
        for name in cur_view.list_dir():
            rel = f"{prefix}/{name}" if prefix else name
            st = cur_view.lstat_rel(name)
            if stat.S_ISLNK(st.st_mode):
                raise SafeIOError(f"symlink-in-confined-tree:{rel}")
            if stat.S_ISDIR(st.st_mode):
                with cur_view.open_subroot(name) as sub:
                    _walk(sub, rel)
            elif stat.S_ISREG(st.st_mode):
                _, digest = cur_view.read_bytes(name, max_bytes=max_file_bytes)
                file_hashes[rel] = digest
            else:
                raise SafeIOError(f"non-regular-entry-in-confined-tree:{rel}")

    _walk(view, "")
    payload = json.dumps(
        {"schema": "confined-tree-v1", "files": file_hashes},
        sort_keys=True,
        separators=(",", ":"),
        ensure_ascii=True,
    ).encode("ascii")
    return hashlib.sha256(payload).hexdigest()


class _FdDirView(ConfinedRoot):
    """Sub-directory view already opened via confined dir_fd."""

    def __init__(self, fd: int, label: str):
        self._fd = fd
        self.path = Path(label)


def _unique_pairs(seq):
    obj = {}
    for key, val in seq:
        if key in obj:
            raise SafeIOError(f"duplicate-json-key:{key}")
        obj[key] = val
    return obj


def _reject_constant(_):
    raise SafeIOError("non-finite-json-constant")


def parse_strict_json(raw: bytes, label: str = "json"):
    try:
        return json.loads(
            raw.decode("utf-8", "strict"),
            object_pairs_hook=_unique_pairs,
            parse_constant=_reject_constant,
        )
    except (UnicodeError, ValueError) as exc:
        raise SafeIOError(f"invalid-json:{label}") from exc


def write_sealed_snapshot(files_by_rel: dict):
    """Materialize already-verified in-memory bytes into a private temp dir for external validators.

    Eliminates TOCTOU races between confined reading and existing repo validators that accept Path.
    Caller must clean up the returned TemporaryDirectory.
    """
    tmp = tempfile.TemporaryDirectory(prefix="rebili-sealed-verify-")
    root = Path(tmp.name)
    for rel, raw in files_by_rel.items():
        parts = _validate_rel_parts(rel)
        dest = root.joinpath(*parts)
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(raw)
    return tmp, root


# ---- ISO BMFF / MP4 container builder & strict binary verifier (for Clannad recordings) ----

def _mp4_box(box_type: bytes, payload: bytes) -> bytes:
    assert len(box_type) == 4
    return struct.pack(">I4s", 8 + len(payload), box_type) + payload


def _build_minimal_baseline_jpeg(width: int = 384, height: int = 384) -> bytes:
    """Build a standards-compliant decodable Baseline Grayscale JPEG frame (valid in AVFoundation & FFmpeg)."""
    if width <= 0 or height <= 0 or width % 8 != 0 or height % 8 != 0:
        raise SafeIOError("jpeg-dimensions-must-be-positive-multiples-of-8")
    soi = b"\xff\xd8"
    app0 = b"\xff\xe0" + struct.pack(">H", 16) + b"JFIF\x00\x01\x01\x00\x00\x01\x00\x01\x00\x00"
    dqt = b"\xff\xdb" + struct.pack(">HB", 67, 0) + bytes([16] * 64)
    sof0 = b"\xff\xc0" + struct.pack(">HBHHBBBB", 11, 8, height, width, 1, 1, 0x11, 0)
    dht_dc = b"\xff\xc4" + struct.pack(">HB", 20, 0x00) + bytes([1] + [0] * 15 + [0x00])
    dht_ac = b"\xff\xc4" + struct.pack(">HB", 20, 0x10) + bytes([1] + [0] * 15 + [0x00])
    sos = b"\xff\xda" + struct.pack(">HBBBBBB", 8, 1, 1, 0x00, 0, 63, 0)
    n_blocks = (width // 8) * (height // 8)
    scan = b"\x00" * ((n_blocks * 2 + 7) // 8)
    return soi + app0 + dqt + sof0 + dht_dc + dht_ac + sos + scan + b"\xff\xd9"


def build_valid_mp4_bytes(width: int = 384, height: int = 384, duration_seconds: float = 3.0) -> bytes:
    """Build a complete, decodable Photo-JPEG ISO BMFF MP4 container (valid under ffprobe & AVFoundation).

    Contains full box hierarchy: ftyp, moov(mvhd + trak(tkhd + mdia(mdhd + hdlr + minf(vmhd + dinf(dref)
    + stbl(stsd(jpeg) + stts + stsc + stsz + stco))))), and mdat with 2 real decodable JPEG frames.
    """
    frame = _build_minimal_baseline_jpeg(width, height)
    samples = [frame, frame]
    mdat_payload = b"".join(samples)
    ftyp = _mp4_box(b"ftyp", b"isom" + struct.pack(">I", 512) + b"isomiso2mp41")
    timescale = 1000
    sample_delta = max(1, int(round(duration_seconds * timescale)) // len(samples))
    duration_units = sample_delta * len(samples)

    def _build_moov(mdat_data_offset: int) -> bytes:
        mvhd = _mp4_box(b"mvhd", (
            struct.pack(">IIIII", 0, 0, 0, timescale, duration_units)
            + struct.pack(">IH", 0x00010000, 0x0100)
            + b"\x00" * 10
            + struct.pack(">9I", 0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000)
            + b"\x00" * 24
            + struct.pack(">I", 2)
        ))
        tkhd = _mp4_box(b"tkhd", (
            struct.pack(">IIIIII", 0x00000003, 0, 0, 1, 0, duration_units)
            + b"\x00" * 8
            + struct.pack(">hhhh", 0, 0, 0, 0)
            + struct.pack(">9I", 0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000)
            + struct.pack(">II", width << 16, height << 16)
        ))
        mdhd = _mp4_box(b"mdhd", struct.pack(">IIIIIHH", 0, 0, 0, timescale, duration_units, 0x55C4, 0))
        hdlr = _mp4_box(b"hdlr", struct.pack(">II", 0, 0) + b"vide" + b"\x00" * 12 + b"VideoHandler\x00")
        vmhd = _mp4_box(b"vmhd", struct.pack(">IHHHH", 1, 0, 0, 0, 0))
        dref = _mp4_box(b"dref", struct.pack(">II", 0, 1) + _mp4_box(b"url ", struct.pack(">I", 1)))
        dinf = _mp4_box(b"dinf", dref)
        jpeg_entry = _mp4_box(b"jpeg", (
            b"\x00" * 6 + struct.pack(">H", 1)
            + b"\x00" * 16
            + struct.pack(">HH", width, height)
            + struct.pack(">II", 0x00480000, 0x00480000)
            + struct.pack(">IH", 0, 1)
            + b"\x00" * 32
            + struct.pack(">HH", 24, 0xFFFF)
        ))
        stsd = _mp4_box(b"stsd", struct.pack(">II", 0, 1) + jpeg_entry)
        stts = _mp4_box(b"stts", struct.pack(">IIII", 0, 1, len(samples), sample_delta))
        stsc = _mp4_box(b"stsc", struct.pack(">IIIII", 0, 1, 1, len(samples), 1))
        stsz = _mp4_box(b"stsz", struct.pack(">III", 0, 0, len(samples)) + b"".join(struct.pack(">I", len(s)) for s in samples))
        stco = _mp4_box(b"stco", struct.pack(">III", 0, 1, mdat_data_offset))
        stbl = _mp4_box(b"stbl", stsd + stts + stsc + stsz + stco)
        minf = _mp4_box(b"minf", vmhd + dinf + stbl)
        mdia = _mp4_box(b"mdia", mdhd + hdlr + minf)
        trak = _mp4_box(b"trak", tkhd + mdia)
        return _mp4_box(b"moov", mvhd + trak)

    moov_placeholder = _build_moov(0)
    mdat_data_offset = len(ftyp) + len(moov_placeholder) + 8
    moov = _build_moov(mdat_data_offset)
    return ftyp + moov + _mp4_box(b"mdat", mdat_payload)


def _iter_mp4_boxes(buf: bytes, start: int, end: int):
    pos = start
    while pos < end:
        if pos + 8 > end:
            raise SafeIOError("truncated-mp4-box-header")
        size, btype = struct.unpack(">I4s", buf[pos:pos + 8])
        hdr = 8
        if size == 1:
            if pos + 16 > end:
                raise SafeIOError("truncated-mp4-largesize")
            size = struct.unpack(">Q", buf[pos + 8:pos + 16])[0]
            hdr = 16
        elif size == 0:
            size = end - pos
        if size < hdr or pos + size > end:
            raise SafeIOError("invalid-mp4-box-size")
        yield btype, pos + hdr, pos + size
        pos += size


def inspect_mp4_container(data: bytes):
    """Strictly parse full ISO BMFF MP4 video track chain and return (width, height, duration_seconds).

    Requires ftyp, moov, mdat, mvhd, and a unique video trak with matching tkhd + mdhd + hdlr(vide)
    + minf(vmhd + stbl(stsd visual entry + stts + stsz + stco/co64 pointing into mdat)).
    Rejects hollow tkhd-only skeletons, non-MP4 data, size outside (1000, 32_000_000], or mismatches.
    """
    if not (MIN_MP4_BYTES <= len(data) <= MAX_MP4_BYTES):
        raise SafeIOError("mp4-size-out-of-bounds")
    top = {}
    first = True
    for btype, s, e in _iter_mp4_boxes(data, 0, len(data)):
        if first and btype != b"ftyp":
            raise SafeIOError("mp4-missing-leading-ftyp")
        first = False
        top.setdefault(btype, []).append((s, e))
    if b"ftyp" not in top or b"moov" not in top or b"mdat" not in top:
        raise SafeIOError("mp4-missing-required-boxes")
    if len(top[b"moov"]) != 1:
        raise SafeIOError("mp4-ambiguous-moov")
    mdat_ranges = [(s, e) for s, e in top[b"mdat"] if e > s]
    if not mdat_ranges:
        raise SafeIOError("mp4-empty-mdat")

    moov_s, moov_e = top[b"moov"][0]
    mvhd_dur = None
    video_tracks = []

    for btype, s, e in _iter_mp4_boxes(data, moov_s, moov_e):
        if btype == b"mvhd":
            if e - s < 20:
                raise SafeIOError("mp4-truncated-mvhd")
            version = data[s]
            if version == 0:
                timescale, dur = struct.unpack(">II", data[s + 12:s + 20])
            elif version == 1:
                if e - s < 32:
                    raise SafeIOError("mp4-truncated-mvhd-v1")
                timescale, dur = struct.unpack(">IQ", data[s + 20:s + 32])
            else:
                raise SafeIOError("mp4-unsupported-mvhd-version")
            if timescale <= 0 or dur <= 0:
                raise SafeIOError("mp4-invalid-mvhd-duration")
            mvhd_dur = dur / float(timescale)
        elif btype == b"trak":
            tk_w = tk_h = None
            is_video = False
            mdhd_dur = None
            mdhd_timescale = None
            has_vmhd = False
            stsd_dims = None
            stts_units = 0
            stsz_total_bytes = 0
            stsz_samples = 0
            chunk_offsets = []

            for tb, ts, te in _iter_mp4_boxes(data, s, e):
                if tb == b"tkhd":
                    if te - ts < 84:
                        raise SafeIOError("mp4-truncated-tkhd")
                    ver = data[ts]
                    w_off = ts + (76 if ver == 0 else 88)
                    if w_off + 8 > te:
                        raise SafeIOError("mp4-truncated-tkhd-dims")
                    w_fixed, h_fixed = struct.unpack(">II", data[w_off:w_off + 8])
                    tk_w, tk_h = w_fixed >> 16, h_fixed >> 16
                elif tb == b"mdia":
                    for mb, ms, me in _iter_mp4_boxes(data, ts, te):
                        if mb == b"mdhd":
                            if me - ms < 20:
                                raise SafeIOError("mp4-truncated-mdhd")
                            mver = data[ms]
                            if mver == 0:
                                mdhd_timescale, md_d = struct.unpack(">II", data[ms + 12:ms + 20])
                            elif mver == 1:
                                if me - ms < 32:
                                    raise SafeIOError("mp4-truncated-mdhd-v1")
                                mdhd_timescale, md_d = struct.unpack(">IQ", data[ms + 20:ms + 32])
                            else:
                                raise SafeIOError("mp4-unsupported-mdhd-version")
                            if mdhd_timescale <= 0 or md_d <= 0:
                                raise SafeIOError("mp4-invalid-mdhd-duration")
                            mdhd_dur = md_d / float(mdhd_timescale)
                        elif mb == b"hdlr" and me - ms >= 12 and data[ms + 8:ms + 12] == b"vide":
                            is_video = True
                        elif mb == b"minf":
                            for nb, ns, ne in _iter_mp4_boxes(data, ms, me):
                                if nb == b"vmhd":
                                    has_vmhd = True
                                elif nb == b"stbl":
                                    for sb, ss, se in _iter_mp4_boxes(data, ns, ne):
                                        if sb == b"stsd":
                                            if se - ss < 8:
                                                raise SafeIOError("mp4-truncated-stsd")
                                            entry_cnt = struct.unpack(">I", data[ss + 4:ss + 8])[0]
                                            if entry_cnt < 1:
                                                raise SafeIOError("mp4-empty-stsd")
                                            for _, es, ee in _iter_mp4_boxes(data, ss + 8, se):
                                                # VisualSampleEntry: 24 bytes offset to width(2), height(2) inside entry payload
                                                if ee - es < 78:
                                                    raise SafeIOError("mp4-truncated-visual-sample-entry")
                                                sw, sh = struct.unpack(">HH", data[es + 24:es + 28])
                                                if sw > 0 and sh > 0:
                                                    stsd_dims = (sw, sh)
                                                    break
                                        elif sb == b"stts":
                                            if se - ss < 8:
                                                raise SafeIOError("mp4-truncated-stts")
                                            ec = struct.unpack(">I", data[ss + 4:ss + 8])[0]
                                            if se - ss < 8 + ec * 8:
                                                raise SafeIOError("mp4-truncated-stts-entries")
                                            for idx in range(ec):
                                                sc, sd = struct.unpack(">II", data[ss + 8 + idx * 8:ss + 16 + idx * 8])
                                                stts_units += sc * sd
                                        elif sb == b"stsz":
                                            if se - ss < 12:
                                                raise SafeIOError("mp4-truncated-stsz")
                                            fixed_sz, cnt = struct.unpack(">II", data[ss + 4:ss + 12])
                                            stsz_samples = cnt
                                            if fixed_sz > 0:
                                                stsz_total_bytes = fixed_sz * cnt
                                            else:
                                                if se - ss < 12 + cnt * 4:
                                                    raise SafeIOError("mp4-truncated-stsz-entries")
                                                stsz_total_bytes = sum(
                                                    struct.unpack(">I", data[ss + 12 + i * 4:ss + 16 + i * 4])[0]
                                                    for i in range(cnt)
                                                )
                                        elif sb == b"stco":
                                            if se - ss < 8:
                                                raise SafeIOError("mp4-truncated-stco")
                                            ec = struct.unpack(">I", data[ss + 4:ss + 8])[0]
                                            if se - ss < 8 + ec * 4:
                                                raise SafeIOError("mp4-truncated-stco-entries")
                                            chunk_offsets.extend(
                                                struct.unpack(">I", data[ss + 8 + i * 4:ss + 12 + i * 4])[0]
                                                for i in range(ec)
                                            )
                                        elif sb == b"co64":
                                            if se - ss < 8:
                                                raise SafeIOError("mp4-truncated-co64")
                                            ec = struct.unpack(">I", data[ss + 4:ss + 8])[0]
                                            if se - ss < 8 + ec * 8:
                                                raise SafeIOError("mp4-truncated-co64-entries")
                                            chunk_offsets.extend(
                                                struct.unpack(">Q", data[ss + 8 + i * 8:ss + 16 + i * 8])[0]
                                                for i in range(ec)
                                            )

            if is_video:
                if (
                    not tk_w or not tk_h
                    or stsd_dims is None
                    or (tk_w, tk_h) != stsd_dims
                    or mdhd_dur is None
                    or not has_vmhd
                    or stts_units <= 0
                    or stsz_samples <= 0
                    or stsz_total_bytes <= 0
                    or not chunk_offsets
                ):
                    raise SafeIOError("mp4-incomplete-video-sample-table")
                # Verify every chunk offset points inside an actual mdat payload range.
                if not all(any(ms <= off < me for ms, me in mdat_ranges) for off in chunk_offsets):
                    raise SafeIOError("mp4-chunk-offset-outside-mdat")
                stts_dur = stts_units / float(mdhd_timescale)
                if abs(stts_dur - mdhd_dur) > 0.25:
                    raise SafeIOError("mp4-stts-mdhd-duration-mismatch")
                video_tracks.append((stsd_dims[0], stsd_dims[1], mdhd_dur))

    if mvhd_dur is None or len(video_tracks) != 1:
        raise SafeIOError("mp4-missing-unique-video-track-or-duration")
    w, h, track_dur = video_tracks[0]
    if min(w, h) <= 0 or abs(track_dur - mvhd_dur) > 0.25:
        raise SafeIOError("mp4-invalid-video-dimensions-or-duration-mismatch")
    return w, h, mvhd_dur

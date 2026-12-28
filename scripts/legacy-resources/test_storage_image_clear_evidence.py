import hashlib
from pathlib import Path
import struct
import tempfile
import unittest
import zlib

from storage_image_clear_evidence import PROFILES, failure_diagnostic, receipts, verify


def chunk(tag, data):
    return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))


def png(width, height, seed):
    # Deterministic synthetic RGB fixture for the host parser only; never a device witness.
    row = b"\0" + bytes((0, 0, 0, 225, seed, 225)) * (width // 2)
    raw = row * height
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


def transcript(api, hashes=None):
    width, height = PROFILES[api]
    if hashes is None:
        hashes = [c * 64 for c in "abcd"]
    status = []
    for i, (shape, scale, dpi) in enumerate((("square", 100, 160), ("round", 180, 288))):
        status.extend(("INSTRUMENTATION_STATUS: stream=",
                       f"STORAGE_IMAGE_CLEAR api={api} shape={shape} scale={scale} dpi={dpi} "
                       f"px={width}x{height} pid=123 cancel=true confirm=true rebuilt=true sentinel=true "
                       f"before={hashes[i*2]} after={hashes[i*2+1]} retired=true warning=false",
                       "INSTRUMENTATION_STATUS_CODE: 0"))
    status.extend((f"INSTRUMENTATION_RESULT: stream=PASS legacy resources SDK {api}", "INSTRUMENTATION_CODE: -1"))
    return ("\n".join(status) + "\n").encode()


class StorageImageClearEvidenceTest(unittest.TestCase):
    def test_two_cases_use_actual_legacy_profiles(self):
        for api, dims in PROFILES.items():
            raw = transcript(api)
            names, observed = receipts(raw, api)
            self.assertEqual(dims, observed)
            self.assertEqual(4, len(names))
            self.assertEqual((names, observed), receipts(raw.replace(b"\n", b"\r\n"), api))

    def test_only_first_api28_page_may_acknowledge_warning(self):
        raw = transcript("28")
        receipts(raw.replace(b"warning=false", b"warning=true", 1), "28")
        for api in PROFILES:
            raw = transcript(api)
            for bad in (raw.replace(b"retired=true", b"retired=false", 1),
                        raw.replace(b"warning=false", b"warning=true", 1 if api != "28" else 2)):
                with self.assertRaises(ValueError):
                    receipts(bad, api)

    def test_corrupt_missing_duplicate_or_out_of_order_receipts_fail(self):
        raw = transcript("19")
        lines = raw.splitlines(keepends=True)
        malformed = (b"".join(lines[3:]),                  # no square
                     b"".join(lines[3:6] + lines[:3] + lines[6:]), # order
                     b"".join(lines[:3] + lines[:3] + lines[3:]), # duplicate
                     raw.replace(b"INSTRUMENTATION_STATUS_CODE: 0", b"INSTRUMENTATION_STATUS_CODE: -1", 1),
                     raw.replace(b"px=240x240", b"px=360x360", 1),
                     raw.replace(b"cancel=true", b"cancel=false", 1),
                     raw.replace(b"dpi=160", b"dpi=288", 1),
                     raw.replace(b"before=", b"bef\r ore=", 1),
                     raw.replace(b"pid=123", b"pid=456", 1),
                     raw.replace(b"after=" + b"b"*64, b"after=" + b"a"*64, 1),
                     raw.replace(b"INSTRUMENTATION_CODE: -1", b"INSTRUMENTATION_CODE: 0"),
                     raw + lines[1],
                     raw.replace(b"INSTRUMENTATION_STATUS: stream=", b"garbage", 1))
        for index, case in enumerate(malformed):
            with self.subTest(case=index), self.assertRaises(ValueError):
                receipts(case, "19")

    def test_failure_diagnostic_is_fixed_and_bound_to_primary_frame_only(self):
        value = "STORAGE_CLEAR_READY shape=round dpi=288 focus=false finishing=false destroyed=false rows=10 owner=android"
        header = "INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: "
        frame = "\tat com.RobinNotBad.BiliClient.ui.LegacyResourcesAcceptance.reachStorageView(LegacyResourcesAcceptance.java:321)"
        finish = "INSTRUMENTATION_CODE: 0"
        raw = ("\n".join((header + value, frame, finish)) + "\n").encode()
        self.assertEqual(value, failure_diagnostic(raw, "28"))
        for bad in (
            raw.replace(b"owner=android", b"owner=private.example"),
            raw.replace(b"reachStorageView", b"touchConfirmation"),
            raw.replace(b"INSTRUMENTATION_CODE: 0", b"INSTRUMENTATION_CODE: -1"),
            raw.replace(b"\tat ", b"Caused by: java.lang.AssertionError\n\tat "),
            raw.replace(b"rows=10", b"rows=secret")):
            self.assertEqual("", failure_diagnostic(bad, "28"))
        action = "STORAGE_CLEAR_ACTION shape=square dpi=160 action=cancel owner=app target=true size=80x48 clip=80x12 viewport=180x120 scroll=true y=0 up=false down=true settled=true"
        raw = ("\n".join((header + action, frame.replace("reachStorageView", "touchConfirmation"), finish)) + "\n").encode()
        self.assertEqual(action, failure_diagnostic(raw, "19"))

    def test_frames_bound_to_actual_checks_not_just_png_headers(self):
        names, _ = receipts(transcript("19"), "19")
        frames = [png(240, 240, c) for c in (50, 90, 130, 170)]
        raw = transcript("19", [hashlib.sha256(data).hexdigest() for data in frames])
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            for name, data in zip(names, frames):
                (folder / name).write_bytes(data)
            verify(folder, raw, "19")
            first = folder / next(iter(names))
            first.write_bytes(frames[1]) # valid PNG, wrong frame
            with self.assertRaises(ValueError):
                verify(folder, raw, "19")
            first.write_bytes(frames[0][:-12]) # truncated and no valid digest
            with self.assertRaises(ValueError):
                verify(folder, raw, "19")
            # A truthful hash is necessary, not sufficient: retain real geometry
            # and complete PNG decoding as distinct mandatory conditions.
            wrong = png(240, 242, 50)
            first.write_bytes(wrong)
            wrong_raw = transcript("19", [hashlib.sha256(wrong).hexdigest()] +
                                   [hashlib.sha256(data).hexdigest() for data in frames[1:]])
            with self.assertRaises(ValueError):
                verify(folder, wrong_raw, "19")


if __name__ == "__main__":
    unittest.main()

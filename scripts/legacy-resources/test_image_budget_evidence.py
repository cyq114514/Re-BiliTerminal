"""Host verifier negatives for real image-budget receipts, not device-test substitutes."""
import hashlib
import struct
import tempfile
import unittest
import zlib
from pathlib import Path
from evidence import verify_result, verify_image_budget_pair


def png(color):
    def chunk(tag, payload):
        return struct.pack(">I", len(payload)) + tag + payload + struct.pack(">I", zlib.crc32(tag + payload))
    raw = (b"\0" + bytes(color) * 240) * 240
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 240, 240, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


def result(phase, shape, scale, pid, hashes, api="19"):
    dpi = "160" if scale == "100" else "288"
    beginning = f"IMAGE_BUDGET {phase} api={api} shape={shape} scale={scale} dpi={dpi} pid={pid} px=240x240"
    if phase == "set":
        end = f" entry=true default=64 stored=1 canceled=true oldFactory=64 back=true before={hashes[0]} selected={hashes[1]}"
    else:
        end = f" entry=true stored=1 factory=16 back=true migration=2 restored=true reopened={hashes[0]}"
    return ("INSTRUMENTATION_STATUS: stream=\n" + beginning + end + "\n\nINSTRUMENTATION_STATUS_CODE: 0\n"
            + f"INSTRUMENTATION_RESULT: stream=PASS image budget {phase} {shape} SDK {api}\nINSTRUMENTATION_CODE: -1\n")


class ImageBudgetEvidenceTest(unittest.TestCase):
    def test_pair_binds_distinct_real_process_receipts_and_frames(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            stages = ("before", "selected", "reopened")
            frames = [png([i, 0, 0]) for i in (12, 34, 56)]
            hashes = [hashlib.sha256(frame).hexdigest() for frame in frames]
            for stage, frame in zip(stages, frames):
                (directory / f"image-budget-square-100-{stage}.png").write_bytes(frame)
            set_file = directory / "image-budget-set-square-100.txt"
            cold_file = directory / "image-budget-cold-square-100.txt"
            initial = result("set", "square", "100", 100, hashes[:2])
            final = result("cold", "square", "100", 200, hashes[2:])
            set_file.write_text(initial)
            cold_file.write_text(final)
            verify_image_budget_pair(directory, "19", "square", "100")

            cold_file.write_text(final.replace("pid=200", "pid=100"))
            with self.assertRaises(ValueError):
                verify_image_budget_pair(directory, "19", "square", "100")
            cold_file.write_text(final)
            selected = directory / "image-budget-square-100-selected.png"
            selected.write_bytes(frames[0])
            with self.assertRaises(ValueError):
                verify_image_budget_pair(directory, "19", "square", "100")

    def test_reject_missing_malformed_extra_wrong_state_and_wrong_geometry(self):
        raw = result("set", "round", "180", 100, ["a" * 64, "b" * 64])
        verify_result(raw, "19", "image-budget-set-round", "180")
        witness = raw.splitlines()[1]
        for invalid in (raw.replace(witness + "\n", ""), raw.replace("stored=1", "stored=2"),
                        raw.replace("default=64", "default=16"), raw.replace("canceled=true", "canceled=false"),
                        raw.replace("px=240x240", "px=240x239"), raw.replace("dpi=288", "dpi=160"),
                        raw.replace("oldFactory=64", "oldFactory=16"), raw.replace("pid=100", "pid=0"),
                        raw.replace("pid=100", "pid=1\r00"), raw.replace("INSTRUMENTATION_STATUS_CODE: 0", "INSTRUMENTATION_STATUS_CODE: 2"),
                        raw.replace(witness, witness + "\n" + witness), raw.replace("INSTRUMENTATION_CODE: -1", "INSTRUMENTATION_CODE: 0")):
            with self.subTest(invalid=invalid):
                with self.assertRaises(ValueError):
                    verify_result(invalid, "19", "image-budget-set-round", "180")
        with self.assertRaises(ValueError):
            verify_result(raw, "19", "image-budget-set-square", "100")


if __name__ == "__main__":
    unittest.main()

"""Deterministic API19 transport gates. No device, account, filesystem or network required."""
import base64
import contextlib
import hashlib
import io
import json
import struct
import tempfile
from pathlib import Path
import subprocess
import unittest
from unittest import mock
from types import SimpleNamespace
import zlib

import qookie_transfer as q
from evidence import screenshot


def chunk(kind, data):
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind+data))


def png(rgb):
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"\0"+rgb)) + chunk(b"IEND", b""))


def receipt(payload):
    return len(payload), hashlib.sha256(payload).hexdigest()


class SourceTest(unittest.TestCase):
    def test_real_preflight_vectors_are_distinct_and_cover_binary_boundaries(self):
        proof = q.expected_preflight()
        self.assertEqual([row["length"] for row in proof], list(q.SIZES))
        self.assertEqual(len({row["sha256"] for row in proof}), 6)
        for row in proof:
            payload = bytes((i*131+17)&255 for i in range(row["length"]))
            self.assertTrue(set(b"\0\r\n\xff").issubset(set(payload)))
            q.verify_source(payload, (row["length"], row["sha256"]))

    def test_valid_equal_length_alternate_is_not_the_source(self):
        first = base64.b64encode(png(b"\x00\x01\x02"))
        other = base64.b64encode(png(b"\x01\x02\x03"))
        self.assertEqual(len(first), len(other))
        self.assertNotEqual(first, other)
        self.assertEqual(screenshot(other), png(b"\x01\x02\x03"))
        q.verify_source(first, receipt(first))
        for data in (first[:-3], first[:-1], other, first+b"\r\n"):
            with self.subTest(length=len(data)), self.assertRaises(q.TransportFailure):
                q.verify_source(data, receipt(first))
        for expected in ((len(first), "x"*64), (q.MAX_BYTES+1, receipt(first)[1])):
            with self.assertRaises(q.TransportFailure):
                q.verify_source(first, expected)

    def test_independent_hash_does_not_weaken_original_decoder(self):
        bad_crc = bytearray(png(b"\0\1\2"))
        bad_crc[45] ^= 1
        for data in (base64.b64encode(png(b"\0\1\2")[:-12]), base64.b64encode(bad_crc)):
            q.verify_source(data, receipt(data))
            with self.assertRaises(ValueError):
                screenshot(data)
            with self.assertRaises(q.TransportFailure):
                q.validate_png(q.SHOTS[0], data)

    def test_preflight_framing_stays_red_with_bounded_shape_only(self):
        rows = [("INSTRUMENTATION_STATUS: stream=LEGACY_QOOKIE_SOURCE " + r["name"] +
                 " length=" + str(r["length"]) + " sha=" + r["sha256"] +
                 "\nINSTRUMENTATION_STATUS_CODE: 0\n").encode() for r in q.expected_preflight()]
        terminal = b"INSTRUMENTATION_RESULT: stream=PASS qookie transfer preflight SDK 19\n"
        code = b"INSTRUMENTATION_CODE: -1\n"
        raw = b"".join(rows) + terminal + code
        self.assertEqual(len(q.source_receipts(raw, fixture=True)), 6)
        self.assertEqual(q.source_receipts(raw.replace(b"\n", b"\r\n"), fixture=True), q.source_receipts(raw, fixture=True))
        warning = (b"WARNING: linker: libdvm.so has text relocations. "
                   b"This is wasting memory and is a security risk. Please fix.\n")
        cases = (
            (rows[0]+warning+b"".join(rows[1:])+terminal+code,
             {"unknownNonWhitespaceBefore": 1, "unknownNonWhitespaceAtFirst": False,
              "unknownNonWhitespaceAfterFirst": 1, "sourcePairsBefore": 6,
              "exactLibdvmLinkerWarningBefore": 1, "exactLibdvmLinkerWarningAtFirst": False,
              "exactLibdvmLinkerWarningAfterFirst": 1}),
            (warning+warning+raw, {"unknownNonWhitespaceBefore": 2, "exactLibdvmLinkerWarningBefore": 2,
                                  "exactLibdvmLinkerWarningAtFirst": True, "exactLibdvmLinkerWarningAfterFirst": 1}),
            (warning.replace(b"libdvm.so", b"another.so")+raw,
             {"unknownNonWhitespaceBefore": 1, "exactLibdvmLinkerWarningBefore": 0}),
            (warning.rstrip(b"\n")+b" extra\n"+raw,
             {"unknownNonWhitespaceBefore": 1, "exactLibdvmLinkerWarningBefore": 0}),
            (b" "+warning+raw, {"unknownNonWhitespaceBefore": 1, "exactLibdvmLinkerWarningBefore": 0}),
            (warning.replace(b"WARNING:", b"warning:")+raw,
             {"unknownNonWhitespaceBefore": 1, "exactLibdvmLinkerWarningBefore": 0}),
            (warning.rstrip(b"\n")+b"\x1b\n"+raw,
             {"unknownNonWhitespaceBefore": 1, "exactLibdvmLinkerWarningBefore": 0, "controlLines": 1}),
            (warning+b"unexpected-private-line\n"+raw,
             {"unknownNonWhitespaceBefore": 2, "exactLibdvmLinkerWarningBefore": 1}),
            (b"unexpected-private-line\n"+warning+raw,
             {"unknownNonWhitespaceBefore": 2, "exactLibdvmLinkerWarningAfterFirst": 1}),
            (b"".join(rows)+warning+terminal+code,
             {"unknownNonWhitespaceBefore": 1, "exactLibdvmLinkerWarningAfterFirst": 1}),
            (b"".join(rows)+terminal+warning+code, {"nonemptyBetweenTerminal": 1}),
            (b"\n"+raw, {"emptyBefore": 1, "sourcePairsBefore": 6}),
            (raw+ b"\n", {"emptyAfterCode": 1, "sourcePairsBefore": 6}),
            (b"".join(rows)+terminal+b"\n"+code, {"emptyBetweenTerminal": 1}),
            (b"synthetic-sensitive-value\x1b\n"+raw, {"unknownNonWhitespaceBefore": 1, "controlLines": 1}),
            (raw.replace(b"INSTRUMENTATION_STATUS_CODE: 0\n", b"", 1),
             {"sourceRecordsBefore": 6, "sourcePairsBefore": 5, "statusZeroBefore": 5}),
            (rows[0]+raw, {"sourceRecordsBefore": 7, "sourceOrderMatches": False}),
            (b"".join(rows[:-1])+terminal+code, {"sourceRecordsBefore": 5, "sourceOrderMatches": False}),
        )
        prefix = "Legacy Qookie preflight framing diagnostic "
        for bad, expected in cases:
            with self.subTest(expected=expected):
                out = io.StringIO()
                with contextlib.redirect_stderr(out), mock.patch.object(q, "transfer_once") as transfer:
                    with self.assertRaises(q.TransportFailure) as caught:
                        q.run_preflight(bad, Path("/synthetic/not-used"))
                self.assertEqual(caught.exception.stage, "preflight-framing")
                transfer.assert_not_called()
                msg = out.getvalue()
                self.assertTrue(msg.startswith(prefix))
                self.assertNotIn("synthetic-sensitive-value", msg)
                self.assertNotIn("unexpected-private-line", msg)
                self.assertNotIn("text relocations", msg)
                self.assertNotIn("bytes-", msg)
                self.assertNotIn(q.expected_preflight()[0]["sha256"], msg)
                actual = json.loads(msg[len(prefix):])
                self.assertTrue(all(type(value) in (int, bool) for value in actual.values()))
                for key, value in expected.items():
                    self.assertEqual(actual[key], value)

    def test_only_one_exact_platform_prefix_can_precede_complete_preflight(self):
        expected = {r["name"]: (r["length"], r["sha256"]) for r in q.expected_preflight()}
        records = "".join(f"INSTRUMENTATION_STATUS: stream=LEGACY_QOOKIE_SOURCE {name}"
                          f" length={size} sha={sha}\nINSTRUMENTATION_STATUS_CODE: 0\n"
                          for name, (size, sha) in expected.items()).encode()
        terminal = b"INSTRUMENTATION_RESULT: stream=PASS qookie transfer preflight SDK 19\n"
        code = b"INSTRUMENTATION_CODE: -1\n"
        warning = (b"WARNING: linker: libdvm.so has text relocations. "
                   b"This is wasting memory and is a security risk. Please fix.\n")
        raw = records+terminal+code
        for prefix, accepted in ((b"", 0), (warning, 1)):
            for candidate in (prefix+raw, (prefix+raw).replace(b"\n", b"\r\n")):
                out = io.StringIO()
                with contextlib.redirect_stderr(out):
                    self.assertEqual(q.source_receipts(candidate, fixture=True), expected)
                self.assertEqual(out.getvalue(),
                                 f"Legacy Qookie preflight platform prefix recognized={accepted}\n")
        # A perfectly recognized prefix cannot replace an incomplete source,
        # invalid hash, omitted status, terminal, or extra text after it.
        for candidate in (raw+warning, warning+raw+warning,
                          warning+raw.replace(b"INSTRUMENTATION_STATUS_CODE: 0\n", b"", 1),
                          warning+raw.replace(b"INSTRUMENTATION_CODE: -1", b"INSTRUMENTATION_CODE: 0"),
                          warning+raw.replace(q.PREFLIGHT[0].encode(), b"bad-source.bin", 1),
                          warning+raw.replace(expected[q.PREFLIGHT[0]][1].encode(), b"x"*64, 1),
                          warning+raw.replace(q.PREFLIGHT[1].encode(), q.PREFLIGHT[0].encode(), 1),
                          warning+raw+b"\n"):
            with mock.patch.object(q, "transfer_once") as transfer, \
                    contextlib.redirect_stderr(io.StringIO()), self.assertRaises(q.TransportFailure):
                q.run_preflight(candidate, Path("/synthetic/not-used"))
            transfer.assert_not_called()


    def test_receipt_is_fixed_complete_ordered_and_bound(self):
        rows = [("INSTRUMENTATION_STATUS: stream=LEGACY_QOOKIE_SOURCE "+name+
                 " length=92 sha="+"a"*64+"\nINSTRUMENTATION_STATUS_CODE: 0\n").encode()
                for name in q.SHOTS]
        end = b"INSTRUMENTATION_RESULT: stream=PASS legacy resources SDK 19\nINSTRUMENTATION_CODE: -1\n"
        raw = b"".join(rows)+end
        self.assertEqual(len(q.source_receipts(raw)), 69)
        self.assertEqual(q.source_receipts(raw.replace(b"\n", b"\r\n")), q.source_receipts(raw))
        bad = (
            b"".join(rows[:-1])+end,  # missing
            rows[0]+raw,  # duplicate
            rows[1]+rows[0]+b"".join(rows[2:])+end,
            raw.replace(q.SHOTS[0].encode(), b"../private.png", 1),
            raw.replace(q.SHOTS[0].encode(), b"qookie-unexpected.png", 1),
            raw.replace(b" length=92", b" length=9999999", 1),
            raw.replace(b"a"*64, b"x"*64, 1),
            raw.replace(b"INSTRUMENTATION_STATUS_CODE: 0", b"INSTRUMENTATION_STATUS_CODE: 2", 1),
            raw.replace(b" length=", b"\r length=", 1),
            raw.replace(b"INSTRUMENTATION_CODE: -1", b"INSTRUMENTATION_CODE: 0"),
            end+raw,
        )
        for data in bad:
            with self.assertRaises(q.TransportFailure):
                q.source_receipts(data)


class Fake:
    def __init__(self, payload, broken=None, cleanup_bad=False):
        self.payload = payload
        self.broken = broken
        self.cleanup_bad = cleanup_bad
        self.calls = []

    def shell(self, args, **kw):
        self.calls.append(args[-1])
        # The stock KitKat AOSP mksh/toolbox has no printf implementation.
        # adb's old PTY may report host success while carrying a guest error.
        if "printf " in args[-1]:
            return subprocess.CompletedProcess(args, 0, b"/system/bin/sh: printf: not found\r\n", b"")
        if "mkdir " in args[-1]:
            basename = args[-1].split("ls -ldn ")[1].split()[0].split("/")[-1].encode()
            raw = b"drwx------ 2000     2000              2026-12-28 05:20 "+basename+b"\r\nREBILI_CREATED\r\n"
            if self.broken == "create":
                raw = b"unexpected stdout\r\n"
            if self.broken == "missing-create-marker":
                raw = raw.replace(b"REBILI_CREATED\r\n", b"/system/bin/sh: printf: not found\r\n")
            if self.broken == "extra-create-line":
                raw = b"synthetic-sensitive-value\r\n" + raw
            if self.broken == "create-warning":
                raw = q.KITKAT_LIBDVM_LINKER_PREFIX.encode("ascii") + b"\r\n" + raw
            if self.broken == "foreign-owner":
                raw = raw.replace(b"2000", b"0")
        elif "run-as " in args[-1]:
            raw = (b"-rw------- 2000     2000     %8d 2026-12-28 05:20 payload\r\nREBILI_COPIED\r\n" % len(self.payload))
            if self.broken == "copy":
                raw = b"permission denied\r\n"
            if self.broken == "stage-file-oversize":
                raw = raw.replace(b"%8d" % len(self.payload), b" 4194305")
            if self.broken == "stage-file-zero":
                raw = raw.replace(b"%8d" % len(self.payload), b"       0")
        elif args[-1].startswith("ls -ldn "):
            basename = args[-1].split("ls -ldn ")[1].split()[0].split("/")[-1].encode()
            raw = b"drwx------ 2000 2000 2026-12-28 05:20 " + basename + b"\r\nREBILI_CREATED\r\n"
            if self.broken == "cleanup-dir-owner":
                raw = raw.replace(b"2000", b"0")
            if self.broken == "cleanup-dir-mode":
                raw = raw.replace(b"drwx------", b"lrwxrwxrwx")
            if self.broken == "cleanup-dir-name":
                raw = raw.replace(basename, b"wrong-stage")
        elif args[-1].startswith("ls -ln "):
            raw = b"-rw------- 2000 2000 %d 2026-12-28 05:20 payload\r\nREBILI_COPIED\r\n" % len(self.payload)
            if self.broken == "cleanup-file-owner":
                raw = raw.replace(b"2000", b"0")
            if self.broken == "cleanup-file-mode":
                raw = raw.replace(b"-rw-------", b"lrwxrwxrwx")
            if self.broken == "cleanup-file-size":
                raw = raw.replace(str(len(self.payload)).encode() + b" 2026", b"2 2026")
        elif "rmdir " in args[-1]:
            raw = b"REBILI_CLEANED\r\n"
            if self.cleanup_bad:
                raw = b"unexpected stdout\r\n"
        else:
            raise AssertionError("unexpected command")
        return subprocess.CompletedProcess(args, 0, raw, b"")

    def pull(self, runner, path):
        self.calls.append("pull " + path)
        if self.broken == "pull":
            raise q.TransportFailure("pull-once", self.payload)
        return self.payload


class OneTransferTest(unittest.TestCase):
    def perform(self, fake, correct=b"A\r\n\x00\xff"):
        return q.transfer_once(q.SHOTS[0], receipt(correct), run=fake.shell, pull=fake.pull)

    def test_kitkat_numeric_metadata_and_no_cleanup_of_unknown_directory(self):
        row = b"-rw------- 2000 2000 40885 2026-12-28 05:20 payload"
        def parse(line):
            return q.permission_witness([line, b"REBILI_COPIED"], "payload", directory=False)
        self.assertEqual(40885, parse(row))
        for invalid in (row.replace(b"2000 2000", b"2000 1000"), row.replace(b"2000", b"shell"),
                        row.replace(b"-rw-------", b"lrwxrwxrwx"), row.replace(b"40885", b"0"),
                        row.replace(b"40885", b"4194305"), row+b" -> other", row+b"2", row+b"\x0b"):
            with self.assertRaises(q.TransportFailure):
                parse(invalid)
        fake = Fake(b"A", broken="foreign-owner")
        with self.assertRaises(q.TransportFailure):
            self.perform(fake)
        self.assertEqual(len(fake.calls), 1)

    def test_real_six_source_receipts_match_before_one_receive(self):
        data = {r["name"]: bytes((i*131+17)&255 for i in range(r["length"])) for r in q.expected_preflight()}
        raw = "".join(f"INSTRUMENTATION_STATUS: stream=LEGACY_QOOKIE_SOURCE {k} length={len(v)} sha={receipt(v)[1]}\n"
                      "INSTRUMENTATION_STATUS_CODE: 0\n" for k,v in data.items()).encode()
        raw += b"INSTRUMENTATION_RESULT: stream=PASS qookie transfer preflight SDK 19\nINSTRUMENTATION_CODE: -1\n"
        transfer = q.transfer_once
        def send(name, expected):
            fake = Fake(data[name])
            result = transfer(name, expected, run=fake.shell, pull=fake.pull)
            self.assertEqual(len(fake.calls), 6)
            return result
        warning = (b"WARNING: linker: libdvm.so has text relocations. "
                   b"This is wasting memory and is a security risk. Please fix.\n")
        for prefix in (b"", warning):
            with tempfile.TemporaryDirectory() as folder, mock.patch.object(q, "transfer_once", side_effect=send) as once:
                q.run_preflight(prefix+raw, Path(folder))
                self.assertEqual(once.call_count, 6)
                self.assertEqual(json.loads((Path(folder)/"qookie-transfer-preflight.json").read_text()),
                                 q.expected_preflight())
                with self.assertRaises(q.TransportFailure):
                    q.run_preflight(prefix+raw.replace(b"length=32767", b"length=32766"), Path(folder))
                self.assertEqual(once.call_count, 6)

    def test_exact_once_and_no_permission_expansion(self):
        fake = Fake(b"A\r\n\x00\xff")
        self.assertEqual(self.perform(fake), fake.payload)
        self.assertEqual(len(fake.calls), 6)
        self.assertEqual(sum(x.startswith("pull ") for x in fake.calls), 1)
        self.assertEqual(sum("run-as " in x for x in fake.calls), 1)
        self.assertIn("umask 077; mkdir /data/local/tmp/rebili-qookie-", fake.calls[0])
        self.assertIn("umask 077; run-as "+q.APP+" cat files/qookie-geometry/", fake.calls[1])
        self.assertTrue(fake.calls[3].startswith("ls -ldn "))
        self.assertTrue(fake.calls[4].startswith("ls -ln "))
        self.assertTrue(fake.calls[5].startswith("rm "))
        for i, marker in ((0, "REBILI_CREATED"), (1, "REBILI_COPIED"), (3, "REBILI_CREATED"),
                          (4, "REBILI_COPIED"), (5, "REBILI_CLEANED")):
            self.assertTrue(fake.calls[i].endswith(" && echo " + marker))
        for command in fake.calls:
            self.assertFalse(any(bad in command for bad in ("printf", "chmod", "adb root", "rm -rf", "/sdcard")))

    def test_stage_listings_reject_missing_marker_and_extra_text_without_pull_or_cleanup(self):
        for broken, expected in (
                ("missing-create-marker", {"lineCount": 2, "markerCount": 0, "markerAtLast": False,
                                           "expectedPathListingCount": 1, "unknownNonWhitespaceCount": 1}),
                ("extra-create-line", {"lineCount": 3, "markerCount": 1, "markerAtLast": True,
                                       "expectedPathListingCount": 1, "unknownNonWhitespaceCount": 1}),
                ("create-warning", {"lineCount": 3, "markerCount": 1, "markerAtLast": True,
                                    "expectedPathListingCount": 1, "exactLibdvmWarningCount": 1})):
            fake = Fake(b"A", broken=broken)
            out = io.StringIO()
            with self.subTest(broken=broken), contextlib.redirect_stderr(out), self.assertRaises(q.TransportFailure) as caught:
                self.perform(fake)
            self.assertEqual(caught.exception.stage, "stage-dir-framing")
            self.assertEqual(len(fake.calls), 1)
            self.assertTrue(fake.calls[0].endswith(" && echo REBILI_CREATED"))
            msg = out.getvalue()
            prefix = "Legacy Qookie stage listing diagnostic "
            self.assertTrue(msg.startswith(prefix))
            self.assertNotIn("/system/bin/sh", msg)
            self.assertNotIn("synthetic-sensitive-value", msg)
            self.assertNotIn("text relocations", msg)
            self.assertNotIn("/data/local/tmp", msg)
            actual = json.loads(msg[len(prefix):])
            self.assertEqual(actual.pop("stage"), "stage-dir-framing")
            self.assertTrue(all(type(value) in (int, bool) for value in actual.values()))
            for key, value in expected.items():
                self.assertEqual(actual[key], value)

    def test_partial_and_cleanup_preserve_original_reason_no_retry(self):
        fake = Fake(b"A", cleanup_bad=True)
        with self.assertRaises(q.TransportFailure) as caught:
            self.perform(fake)
        self.assertEqual(caught.exception.stage, "source-length")
        self.assertEqual(caught.exception.payload, b"A")
        self.assertEqual(sum(x.startswith("pull ") for x in fake.calls), 1)
        self.assertEqual(sum("run-as " in x for x in fake.calls), 1)

    def test_copy_and_pull_fail_closed(self):
        for break_stage, expected, pulls in (("create", "stage-dir-framing", 0), ("foreign-owner", "stage-dir-owner", 0),
                                               ("copy", "stage-file-framing", 0), ("pull", "pull-once", 1)):
            fake = Fake(b"A", broken=break_stage)
            with self.assertRaises(q.TransportFailure) as caught:
                self.perform(fake)
            self.assertEqual(caught.exception.stage, expected)
            self.assertEqual(sum(x.startswith("pull ") for x in fake.calls), pulls)
        fake = Fake(b"A\r\n\x00\xff", cleanup_bad=True)
        with self.assertRaises(q.TransportFailure) as caught:
            self.perform(fake)
        self.assertEqual(caught.exception.stage, "cleanup")

    def test_cleanup_revalidates_without_deleting_unknown_path(self):
        for broken in ("cleanup-dir-owner", "cleanup-dir-mode", "cleanup-dir-name",
                       "cleanup-file-owner", "cleanup-file-mode", "cleanup-file-size"):
            fake = Fake(b"A\r\n\x00\xff", broken=broken)
            with self.subTest(broken=broken), self.assertRaises(q.TransportFailure) as caught:
                self.perform(fake)
            self.assertEqual(caught.exception.stage, "cleanup")
            self.assertEqual(sum(x.startswith("pull ") for x in fake.calls), 1)
            self.assertEqual(sum("run-as " in x for x in fake.calls), 1)
            self.assertFalse(any("rmdir " in x or x.startswith("rm ") for x in fake.calls))
        fake = Fake(b"A", broken="cleanup-dir-owner")
        with self.assertRaises(q.TransportFailure) as caught:
            self.perform(fake)
        self.assertEqual(caught.exception.stage, "source-length")
        self.assertEqual(caught.exception.payload, b"A")
        self.assertFalse(any("rmdir " in x or x.startswith("rm ") for x in fake.calls))

    def test_unvalidated_payload_is_never_unlinked(self):
        for broken, stage in (("copy", "stage-file-framing"),
                              ("stage-file-oversize", "stage-file-size"),
                              ("stage-file-zero", "stage-file-size")):
            fake = Fake(b"A", broken=broken)
            with self.subTest(broken=broken), self.assertRaises(q.TransportFailure) as caught:
                self.perform(fake)
            self.assertEqual(caught.exception.stage, stage)
            self.assertEqual(sum(x.startswith("pull ") for x in fake.calls), 0)
            self.assertTrue(fake.calls[2].startswith("ls -ldn "))
            self.assertTrue(fake.calls[3].startswith("rmdir "))
            self.assertFalse(any(x.startswith("rm ") for x in fake.calls))

    def test_actual_sync_receive_attempt_count_and_partial_bytes_mock(self):
        calls = []
        class Local:
            def __truediv__(self, name): return self
            def __str__(self): return "/synthetic/payload"
            def is_file(self): return True
            def stat(self): return SimpleNamespace(st_size=2)
            def read_bytes(self): return b"xy"
        def run(args, **kw):
            calls.append(args)
            return subprocess.CompletedProcess(args, 1, b"", b"synthetic transfer failed")
        with mock.patch.object(q.tempfile, "TemporaryDirectory", lambda **kw: contextlib.nullcontext("/synthetic")), \
             mock.patch.object(q, "Path", lambda name: Local()):
            with self.assertRaises(q.TransportFailure) as caught:
                q.pull_once(run, "/data/local/tmp/rebili-qookie-fixture/payload")
            self.assertEqual(caught.exception.stage, "pull-once")
            self.assertEqual(caught.exception.payload, b"xy")
        self.assertEqual(calls, [["adb", "-s", q.SERIAL, "pull",
                                  "/data/local/tmp/rebili-qookie-fixture/payload", "/synthetic/payload"]])

    def test_private_path_scope(self):
        fake = Fake(b"A")
        for path in ("../file.png", "account-data.bin", "/data/private", "hiwear-default.png"):
            with self.assertRaises(q.TransportFailure):
                q.transfer_once(path, receipt(b"A"), run=fake.shell, pull=fake.pull)
        self.assertEqual(fake.calls, [])


if __name__ == "__main__":
    unittest.main()

"""Deterministic API19 transport gates. No device, account, filesystem or network required."""
import base64
import contextlib
import hashlib
import io
import json
import os
import stat
import struct
import tempfile
from pathlib import Path
import subprocess
import sys
import socket
import threading
import time
import unittest
from unittest import mock
from types import SimpleNamespace
import zlib

import qookie_transfer as q
import qookie_socket_transport as channel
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
                with contextlib.redirect_stderr(out), mock.patch.object(q, "receive_originals") as transfer:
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
            with mock.patch.object(q, "receive_originals") as transfer, \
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



def patterns():
    return {r["name"]: bytes((i*131+17)&255 for i in range(r["length"])) for r in q.expected_preflight()}


def receive(sock, n):
    data = bytearray()
    while len(data) < n:
        part = sock.recv(n-len(data))
        if not part:
            raise EOFError("fixture peer closed")
        data.extend(part)
    return bytes(data)


class SocketProtocolTest(unittest.TestCase):
    def session(self, mode, payloads, fault=None):
        records = {name: receipt(data) for name, data in payloads.items()}
        token = b"A"*32
        host, peer = socket.socketpair(socket.AF_UNIX, socket.SOCK_STREAM)
        peer.settimeout(4)
        accepted, failures, got_ack = [], [], []
        def producer():
            try:
                expected = (channel.REQUEST + token + bytes([0 if mode == "preflight" else 1]) +
                            struct.pack(">I", len(records)))
                for name, (length, sha) in records.items():
                    expected += struct.pack(">I", length) + bytes.fromhex(sha)
                self.assertEqual(receive(peer, len(expected)), expected)
                peer.sendall(channel.DATA + struct.pack(">I", len(records)))
                for i, (name, data) in enumerate(payloads.items()):
                    if i == 0 and fault == "size":
                        peer.sendall(struct.pack(">II", i, channel.MAX_BYTES+1))
                        return
                    if i == 1 and fault == "duplicate":
                        peer.sendall(struct.pack(">II", 0, len(data)))
                        return
                    peer.sendall(struct.pack(">II", i, len(data)))
                    if i == 0 and fault == "truncated":
                        peer.sendall(data[:19])
                        return
                    if i == 0 and fault == "hash":
                        peer.sendall(bytes([(data[0]+1) & 255])+data[1:])
                        return
                    peer.sendall(data)
                if fault == "extra":
                    peer.sendall(b"BADBYTES")
                    return
                peer.sendall(channel.DONE)
                got_ack.append(receive(peer, len(channel.ACK)))
                self.assertEqual(peer.recv(1), b"")
                if fault == "trailer":
                    peer.sendall(b"?")
                peer.shutdown(socket.SHUT_WR)
            except (OSError, EOFError):
                if fault is None:
                    failures.append("peer-io")
            except BaseException as ex:
                failures.append(ex)
            finally:
                peer.close()
        t = threading.Thread(target=producer)
        t.start()
        failure = None
        try:
            channel.exchange(host, mode, records, token, time.monotonic()+10,
                             lambda n, data, expected: accepted.append((n, data, expected)))
        except channel.SocketFailure as ex:
            failure = ex
        finally:
            host.close()
            t.join(5)
        self.assertFalse(t.is_alive())
        self.assertEqual(failures, [])
        return accepted, got_ack, failure

    def test_real_unix_socket_six_binary_boundaries_and_fixed_69_order(self):
        for mode, payloads in (("preflight", patterns()),
                               ("capture", {n: b"fixed-original-"+n.encode("ascii") for n in q.SHOTS})):
            accepted, ack, failure = self.session(mode, payloads)
            self.assertIsNone(failure)
            self.assertEqual(ack, [channel.ACK])
            self.assertEqual(accepted, [(n, data, receipt(data)) for n, data in payloads.items()])

    def test_partial_duplicate_wrong_length_hash_and_extra_fail_closed(self):
        payloads = patterns()
        for fault, stage, passed, ack_count in (
                ("size", "socket-frame-header", 0, 0),
                ("duplicate", "socket-frame-header", 1, 0),
                ("truncated", "socket-frame-bytes", 0, 0),
                ("hash", "socket-source-sha256", 0, 0),
                ("extra", "socket-end", 6, 0),
                ("trailer", "socket-eof", 6, 1)):
            with self.subTest(fault=fault):
                accepted, ack, failure = self.session("preflight", payloads, fault)
                self.assertIsNotNone(failure)
                self.assertEqual(failure.stage, stage)
                self.assertEqual(len(accepted), passed)
                self.assertEqual(len(ack), ack_count)
                if fault == "truncated":
                    self.assertEqual(failure.payload, payloads[q.PREFLIGHT[0]][:19])
                if fault == "hash":
                    self.assertEqual(len(failure.payload), len(payloads[q.PREFLIGHT[0]]))
                    self.assertNotEqual(failure.payload, payloads[q.PREFLIGHT[0]])

    def test_unexpected_inventory_paths_lengths_or_duplicates_not_requested(self):
        records = {n: receipt(v) for n, v in patterns().items()}
        for bad in ({"../private.bin": (8, "a"*64)},
                    {**records, "account.bin": (8, "a"*64)},
                    {n: (channel.MAX_BYTES+1, "a"*64) if i == 0 else v
                     for i, (n, v) in enumerate(records.items())},
                    {n: (0, "a"*64) if i == 0 else v for i, (n, v) in enumerate(records.items())},
                    dict(list(records.items())[::-1])):
            sock = mock.Mock()
            with self.assertRaises(channel.SocketFailure):
                channel.exchange(sock, "preflight", bad, b"A"*32, time.monotonic()+10, mock.Mock())
            sock.sendall.assert_not_called()

    def test_transfer_terminal_is_exact_and_independent_of_original(self):
        runner = object.__new__(channel.TransferRunner)
        runner.mode = "preflight"
        ready = channel.ready_rows("preflight")
        terminal = channel.terminal_rows("preflight")
        exact = ready+terminal
        warning = channel.KITKAT_LIBDVM_LINKER_PREFIX.encode("ascii")
        valid = runner.variants(True)
        self.assertEqual(valid, (exact, [warning]+exact))
        for invalid in (terminal, ready, exact+[b"unknown"], [warning,warning]+exact,
                        ready+[warning]+terminal, exact[:-1]+[b"INSTRUMENTATION_CODE: 0"],
                        ready+[b"INSTRUMENTATION_RESULT: stream=PASS legacy resources SDK 19", terminal[1]]):
            self.assertNotIn(invalid, valid)
        self.assertEqual(channel.lines(b"\r\n".join(exact)+b"\r\n", "receipt"), exact)


class MetadataFake:
    def __init__(self, records, fault=None):
        self.records, self.fault, self.calls = records, fault, []

    def run(self, args, **kwargs):
        self.calls.append(args)
        script = args[-1]
        app = "run-as "+q.APP+" "
        if script == app+"id && echo REBILI_APP_META":
            row = b"uid=10057(u0_a57) gid=10057(u0_a57) groups=3003(inet) context=u:r:untrusted_app:s0"
            if self.fault == "root":
                row = b"uid=0(root) gid=0(root)"
            if self.fault == "shell":
                row = b"uid=2000(shell) gid=2000(shell)"
            if self.fault == "wrongid":
                row = row.replace(b"gid=10057", b"gid=10058")
        else:
            assert script.startswith(app+"ls -ldn ") and script.endswith(" && echo REBILI_APP_META")
            # run-as <app> ls -ldn <path>
            file = script.split(" ")[4].split("/")[-1]
            if file == "qookie-transfer-fixture":
                row = b"drwx------ 10057 10057 2026-12-28 05:20 "+file.encode()
            else:
                row = b"-rw------- 10057 10057 %d 2026-12-28 05:20 " % self.records[file][0]+file.encode()
                if self.fault == "owner":
                    row = row.replace(b"10057 10057", b"0 0")
                if self.fault == "mode":
                    row = row.replace(b"-rw-------", b"lrwxrwxrwx")
                if self.fault == "size":
                    row = row.replace(str(self.records[file][0]).encode()+b" 2026", b"4194305 2026")
        raw = row+b"\r\nREBILI_APP_META\r\n"
        if self.fault == "extra":
            raw = b"untrusted metadata\r\n"+raw
        if self.fault == "marker":
            raw = row+b"\r\nNOT_THE_MARKER\r\n"
        return subprocess.CompletedProcess(args, 0, raw, b"")


class MetadataTest(unittest.TestCase):
    def test_numeric_app_owner_and_only_fixed_metadata_commands(self):
        records = {n: receipt(v) for n,v in patterns().items()}
        fake = MetadataFake(records)
        self.assertEqual(channel.metadata_witness("preflight", records, run=fake.run), b"10057")
        self.assertEqual(len(fake.calls), 8)  # app id, directory, six fixed files
        for args in fake.calls:
            self.assertIn("run-as "+q.APP+" ", args[-1])
            self.assertNotIn("cat ", args[-1])
            self.assertNotIn("chmod", args[-1])
            self.assertNotIn("adb root", args[-1])
            self.assertEqual(args[:4], ["adb", "-s", q.SERIAL, "shell"])
        with self.assertRaises(channel.SocketFailure):
            channel.metadata_witness("preflight", records, run=fake.run, expected_uid=b"10058")

    def test_root_shell_foreign_owner_symlink_size_and_unknown_metadata_rejected(self):
        records = {n: receipt(v) for n,v in patterns().items()}
        for fault, stage in (("root","app-owner-id"), ("shell","app-owner-id"), ("wrongid","app-owner-id"),
                             ("owner","app-meta-owner"), ("mode","app-meta-mode"), ("size","app-meta-size"),
                             ("extra","app-owner-id"), ("marker","app-owner-id")):
            fake = MetadataFake(records, fault)
            out = io.StringIO()
            with self.subTest(fault=fault), contextlib.redirect_stderr(out), self.assertRaises(channel.SocketFailure) as caught:
                channel.metadata_witness("preflight", records, run=fake.run)
            self.assertEqual(caught.exception.stage, stage)
            self.assertLessEqual(len(fake.calls), 3)
            for private in ("10057", "10058", "uid=0", "shell)", "untrusted metadata", "files/"):
                self.assertNotIn(private, out.getvalue())


class ForwardTest(unittest.TestCase):
    def fake(self):
        fwd = object.__new__(channel.Forward)
        fwd.local, fwd.remote = "localfilesystem:/synthetic/private/socket", "localabstract:rebili-qookie-name"
        fwd.row = (q.SERIAL, fwd.local, fwd.remote)
        fwd.root, fwd.path = mock.Mock(), mock.Mock()
        fwd.path.exists.return_value = False
        fwd.path.is_symlink.return_value = False
        fwd.path.__fspath__ = lambda self: "/synthetic/private/socket"
        fwd.root_witness, fwd.socket_witness = mock.Mock(), mock.Mock()
        fwd.attempted, fwd.run = False, mock.Mock()
        fwd.socket_identity = None
        return fwd

    def test_no_rebind_exact_mapping_and_only_our_remove(self):
        fwd = self.fake()
        fwd.matching = mock.Mock(side_effect=[[], [fwd.row], [fwd.row], []])
        with mock.patch.object(channel, "command", return_value=b"") as action:
            fwd.start()
            fwd.close()
        self.assertEqual(action.call_args_list, [
            mock.call(["forward", "--no-rebind", fwd.local, fwd.remote], "forward-add", run=fwd.run),
            mock.call(["forward", "--remove", fwd.local], "forward-remove", run=fwd.run),
        ])
        fwd.root.rmdir.assert_called_once()

    def test_foreign_or_stale_mapping_never_removed(self):
        fwd = self.fake()
        fwd.attempted = True
        fwd.matching = mock.Mock(return_value=[("emulator-5556", fwd.local, fwd.remote)])
        with mock.patch.object(channel, "command") as action, self.assertRaises(channel.SocketFailure):
            fwd.close()
        action.assert_not_called()
        fwd.path.unlink.assert_not_called()
        fwd.root.rmdir.assert_not_called()

    def test_real_private_host_unix_listener_and_exact_inode_witness(self):
        # Real filesystem/AF_UNIX on host only; adb mapping is deliberately
        # simulated. The natural API19 workflow verifies the actual forward.
        fwd = channel.Forward("rebili-qookie-"+"a"*24)
        fwd.attempted = True
        fwd.matching = mock.Mock(return_value=[])
        listener = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        try:
            fwd.root_witness()
            listener.bind(str(fwd.path))
            listener.listen(1)
            fwd.socket_witness()
            with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as client:
                client.connect(str(fwd.path))
                accepted, _ = listener.accept()
                with accepted:
                    client.sendall(b"\x00\r\n\xff")
                    self.assertEqual(receive(accepted, 4), b"\x00\r\n\xff")
            listener.close()
            fwd.close()
            self.assertFalse(fwd.root.exists())
        finally:
            listener.close()
            # Only this test's own unique directory, not production guest paths.
            if fwd.path.exists():
                fwd.path.unlink()
            if fwd.root.exists():
                fwd.root.rmdir()

    def test_runner_start_error_never_exports_capability(self):
        token = b"A"*32
        def broken(*args, **kwargs):
            raise OSError("synthetic-private-token-"+token.hex())
        with self.assertRaises(channel.SocketFailure) as caught:
            channel.TransferRunner("preflight", "rebili-qookie-"+"a"*24, token, popen=broken)
        self.assertEqual(str(caught.exception), "socket-runner-start")
        self.assertNotIn(token.hex(), str(caught.exception))

    def test_exact_host_adb_list_envelopes(self):
        row = b"emulator-5554 localfilesystem:/tmp/rebili-private/socket localabstract:rebili-qookie-a"
        foreign = b"emulator-5556 tcp:12345 tcp:54321"
        for raw, expected in ((b"", []), (b"\n", []),
                              (row+b"\n", [row]), (row+b"\n\n", [row]),
                              (row+b"\n"+foreign+b"\n", [row,foreign]),
                              (row+b"\n"+foreign+b"\n\n", [row,foreign])):
            with self.subTest(raw=raw), mock.patch.object(channel, "command", return_value=raw):
                self.assertEqual(channel.forwarding_rows(mock.Mock()),
                                 [tuple(line.decode("ascii").split(" ")) for line in expected])

    def test_untrusted_forward_list_line_rejected(self):
        row = b"emulator-5554 localfilesystem:/tmp/rebili-private/socket localabstract:rebili-qookie-a"
        for output in (b"private\n", b"emu a b extra\n", b"emu a b\x01\n", b"\r\n", b"\n\n",
                       row+b"\n\n\n", b"\n"+row+b"\n", row+b"\n\n"+row+b"\n",
                       row+b"\r\n", row, row+b" \n", row+b"\x7f\n",
                       b"not-emulator tcp:1 tcp:2\n", b"emulator-5554 unknown:1 tcp:2\n",
                       b"emulator-5554 tcp:0 tcp:65536\n",
                       b"emulator-5554 localfilesystem:relative/socket localabstract:name\n",
                       b"emulator-5554 localfilesystem:/tmp/../socket localabstract:name\n",
                       row+b"\n"+row+b"\n", row+b"\n"+row.replace(b"qookie-a", b"qookie-b")+b"\n"):
            out = io.StringIO()
            with self.subTest(output=output), mock.patch.object(channel, "command", return_value=output), \
                    contextlib.redirect_stderr(out), self.assertRaises(channel.SocketFailure) as caught:
                channel.forwarding_rows(mock.Mock())
            self.assertEqual(caught.exception.stage, "forward-list")
            self.assertNotIn("/tmp/rebili-private", out.getvalue())
            self.assertNotIn("rebili-qookie", out.getvalue())


class OriginalProofTest(unittest.TestCase):
    def test_preflight_exact_original_receipts_and_second_session_required(self):
        data = patterns()
        raw = "".join(f"INSTRUMENTATION_STATUS: stream=LEGACY_QOOKIE_SOURCE {name} length={len(value)} sha={receipt(value)[1]}\n"
                      "INSTRUMENTATION_STATUS_CODE: 0\n" for name,value in data.items()).encode()
        raw += b"INSTRUMENTATION_RESULT: stream=PASS qookie transfer preflight SDK 19\nINSTRUMENTATION_CODE: -1\n"
        def receive_originals(mode, records, out, consume):
            self.assertEqual(mode, "preflight")
            self.assertEqual(tuple(records), q.PREFLIGHT)
            for name, value in data.items():
                self.assertEqual(records[name], receipt(value))
                consume(name, value, records[name])
        with tempfile.TemporaryDirectory() as folder, mock.patch.object(Path, "cwd", return_value=Path(folder)), \
                mock.patch.object(q, "receive_originals", side_effect=receive_originals) as receive:
            out = Path(folder) / "legacy-evidence"
            out.mkdir()
            q.run_preflight(raw, out)
            self.assertEqual(receive.call_count, 1)
            self.assertEqual(json.loads((out/"qookie-transfer-preflight.json").read_text()),
                             q.expected_preflight())
            with self.assertRaises(q.TransportFailure):
                q.run_preflight(raw.replace(b"length=32767", b"length=32766"), out)
            self.assertEqual(receive.call_count, 1)
        with tempfile.TemporaryDirectory() as folder, mock.patch.object(Path, "cwd", return_value=Path(folder)), \
                mock.patch.object(q, "receive_originals", side_effect=channel.SocketFailure("socket-runner-terminal")):
            out = Path(folder) / "legacy-evidence"
            out.mkdir()
            with self.assertRaises(q.TransportFailure):
                q.run_preflight(raw, out)
            self.assertFalse((out/"qookie-transfer-preflight.json").exists())
            self.assertTrue((out/"qookie-transport-failure/receipt.json").exists())



class HostEvidenceBoundaryPureTest(unittest.TestCase):
    def test_outside_rejected_before_open_or_archive(self):
        outside = Path("/synthetic-outside-root")
        records = {name: receipt(value) for name,value in patterns().items()}
        with mock.patch.object(channel.os, "open") as opened, mock.patch.object(q, "receive_originals") as transfer:
            with self.assertRaises(channel.SocketFailure) as caught:
                channel.read_producer_receipt("preflight", outside/"qookie-transfer-preflight.txt", outside)
            self.assertEqual(caught.exception.stage, "socket-evidence-dir")
            with self.assertRaises(q.TransportFailure):
                q.checked_session("preflight", records, outside, mock.Mock())
            q.archive_failure(outside, q.PREFLIGHT[0], records[q.PREFLIGHT[0]],
                              channel.SocketFailure("socket-frame-bytes", q.PREFLIGHT[0], b"x"))
            opened.assert_not_called()
            transfer.assert_not_called()

    def test_unverified_entry_or_replaced_inode_never_read(self):
        for mode, count in ((stat.S_IFLNK | 0o777, 1), (stat.S_IFDIR | 0o700, 1),
                            (stat.S_IFIFO | 0o600, 1), (stat.S_IFREG | 0o600, 2)):
            fake = SimpleNamespace(st_mode=mode, st_uid=os.getuid(), st_nlink=count)
            with self.subTest(mode=mode, links=count), mock.patch.object(channel.os, "stat", return_value=fake), \
                    mock.patch.object(channel.os, "open") as opened, self.assertRaises(channel.SocketFailure):
                channel.read_regular_at(8, "qookie-transfer-preflight.txt", 1024, "producer-receipt-path")
            opened.assert_not_called()
        before = SimpleNamespace(st_mode=stat.S_IFREG | 0o600, st_uid=os.getuid(), st_nlink=1,
                                 st_dev=1, st_ino=1)
        changed = SimpleNamespace(st_mode=stat.S_IFREG | 0o600, st_uid=os.getuid(), st_nlink=1,
                                  st_dev=1, st_ino=2)
        with mock.patch.object(channel.os, "stat", return_value=before), \
                mock.patch.object(channel.os, "open", return_value=9), \
                mock.patch.object(channel.os, "fstat", return_value=changed), \
                mock.patch.object(channel.os, "fdopen") as opened, \
                mock.patch.object(channel.os, "close") as closed, self.assertRaises(channel.SocketFailure):
            channel.read_regular_at(8, "qookie-transfer-preflight.txt", 1024, "producer-receipt-path")
        opened.assert_not_called()
        closed.assert_called_once_with(9)


class HostEvidenceBoundaryTest(unittest.TestCase):
    ENV = {"GITHUB_ACTIONS": "true", "RUNNER_ENVIRONMENT": "github-hosted",
           "API": "19", "ANDROID_SERIAL": "emulator-5554"}

    def invoke(self, mode, producer, out):
        output = io.StringIO()
        with mock.patch.dict(os.environ, self.ENV), \
                mock.patch.object(sys, "argv", ["qookie_transfer.py", mode, str(producer), str(out)]), \
                contextlib.redirect_stderr(output), mock.patch.object(q, "receive_originals") as transfer:
            self.assertEqual(q.main(), 1)
            transfer.assert_not_called()
        return output.getvalue()

    def test_invalid_root_never_opens_receipt_archives_or_transfers(self):
        with tempfile.TemporaryDirectory() as folder, tempfile.TemporaryDirectory() as other:
            parent, external = Path(folder), Path(other)
            root = parent/"legacy-evidence"
            outside_receipt = external/"qookie-transfer-preflight.txt"
            outside_receipt.write_bytes(b"synthetic outside sentinel")
            records = {name: receipt(value) for name, value in patterns().items()}
            real_open = os.open
            with mock.patch.object(Path, "cwd", return_value=parent):
                for kind in ("outside", "symlink", "regular-file"):
                    if kind == "outside":
                        out = external
                    elif kind == "symlink":
                        root.symlink_to(external, target_is_directory=True)
                        out = root
                    else:
                        root.write_bytes(b"not a directory")
                        out = root
                    with self.subTest(kind=kind), mock.patch.object(channel.os, "open", wraps=real_open) as opened:
                        message = self.invoke("preflight", out/"qookie-transfer-preflight.txt", out)
                        self.assertEqual(message.strip(),
                                         "Legacy Qookie transport rejected stage=socket-evidence-dir")
                        with mock.patch.object(q, "receive_originals") as transfer, \
                                self.assertRaises(q.TransportFailure) as caught:
                            q.checked_session("preflight", records, out, mock.Mock())
                        self.assertEqual(caught.exception.stage, "socket-evidence-dir")
                        transfer.assert_not_called()
                        q.archive_failure(out, q.PREFLIGHT[0], records[q.PREFLIGHT[0]],
                                          channel.SocketFailure("socket-frame-bytes", q.PREFLIGHT[0], b"x"))
                        # Rejected roots are not opened at all, even by archive catch paths.
                        opened.assert_not_called()
                    if kind != "outside":
                        root.unlink()
                    self.assertFalse((external/"qookie-transport-failure").exists())
                    self.assertEqual(outside_receipt.read_bytes(), b"synthetic outside sentinel")

    def test_receipt_path_regular_only_and_no_open_of_symlink_directory_fifo(self):
        with tempfile.TemporaryDirectory() as folder, tempfile.TemporaryDirectory() as other:
            parent, external = Path(folder), Path(other)
            root = parent/"legacy-evidence"
            root.mkdir()
            target = root/"qookie-transfer-preflight.txt"
            outside = external/target.name
            outside.write_bytes(b"outside sentinel")
            real_open = os.open
            with mock.patch.object(Path, "cwd", return_value=parent):
                with mock.patch.object(channel.os, "open", wraps=real_open) as opened:
                    message = self.invoke("preflight", outside, root)
                    self.assertEqual(message.strip(),
                                     "Legacy Qookie transport rejected stage=producer-receipt-path")
                    self.assertEqual([c.args[0] for c in opened.call_args_list], [root])
                for kind in ("symlink", "hardlink", "directory", "fifo"):
                    if kind == "symlink":
                        target.symlink_to(outside)
                    elif kind == "hardlink":
                        os.link(outside, target)
                    elif kind == "directory":
                        target.mkdir()
                    else:
                        os.mkfifo(target)
                    with self.subTest(kind=kind), mock.patch.object(channel.os, "open", wraps=real_open) as opened:
                        message = self.invoke("preflight", target, root)
                        self.assertEqual(message.strip(),
                                         "Legacy Qookie transport rejected stage=producer-receipt-path")
                        # Only the validated root dirfd may be opened, never
                        # the symlink, directory, FIFO, or outside raw file.
                        self.assertEqual([c.args[0] for c in opened.call_args_list], [root])
                    if kind == "directory":
                        target.rmdir()
                    else:
                        target.unlink()
                target.write_bytes(b"valid fixed source")
                self.assertEqual(channel.read_producer_receipt("preflight", target, root),
                                 b"valid fixed source")
                with self.assertRaises(channel.SocketFailure):
                    channel.read_producer_receipt("capture", target, root)
            self.assertEqual(outside.read_bytes(), b"outside sentinel")
            self.assertFalse((root/"qookie-transport-failure").exists())

    def test_isolation_and_proof_symlinks_fail_before_transfer_without_archive(self):
        with tempfile.TemporaryDirectory() as folder, tempfile.TemporaryDirectory() as other:
            parent, external = Path(folder), Path(other)
            root = parent/"legacy-evidence"
            root.mkdir()
            outside = external/"sentinel"
            outside.write_bytes(b"outside sentinel")
            proof = root/"qookie-transfer-preflight.json"
            isolation = root/"isolation.txt"
            proof.symlink_to(outside)
            isolation.symlink_to(outside)
            records = {name: receipt(value) for name, value in patterns().items()}
            real_open = os.open
            with mock.patch.object(Path, "cwd", return_value=parent), mock.patch.dict(os.environ, self.ENV):
                with mock.patch.object(channel.os, "open", wraps=real_open) as opened, \
                        mock.patch.object(q, "receive_originals") as transfer, self.assertRaises(q.TransportFailure) as caught:
                    q.run_capture(b"unused", root)
                self.assertEqual(caught.exception.stage, "preflight-required")
                transfer.assert_not_called()
                self.assertEqual([c.args[0] for c in opened.call_args_list], [root])
                adb = mock.Mock()
                with mock.patch.object(channel.os, "open", wraps=real_open) as opened, \
                        self.assertRaises(channel.SocketFailure) as caught:
                    channel.action_identity(root, run=adb)
                self.assertEqual(caught.exception.stage, "socket-fence")
                adb.assert_not_called()
                self.assertEqual([c.args[0] for c in opened.call_args_list], [root])
                for stage in ("socket-runner", "socket-evidence-dir", "socket-fence"):
                    with mock.patch.object(q, "receive_originals", side_effect=channel.SocketFailure(stage)), \
                            self.assertRaises(q.TransportFailure) as caught:
                        q.checked_session("preflight", records, root, mock.Mock())
                    self.assertEqual(caught.exception.stage, stage)
                    self.assertFalse((root/"qookie-transport-failure").exists())
            self.assertEqual(outside.read_bytes(), b"outside sentinel")
            self.assertFalse((external/"qookie-transport-failure").exists())

    def test_existing_archive_and_output_symlinks_are_never_followed_or_replaced(self):
        with tempfile.TemporaryDirectory() as folder, tempfile.TemporaryDirectory() as other:
            parent, external = Path(folder), Path(other)
            root = parent/"legacy-evidence"
            root.mkdir()
            outside = external/"image.png"
            outside.write_bytes(b"outside image sentinel")
            (root/"qookie-transport-failure").symlink_to(external, target_is_directory=True)
            target = root/q.SHOTS[0]
            target.symlink_to(outside)
            with mock.patch.object(Path, "cwd", return_value=parent):
                q.archive_failure(root, q.SHOTS[0], receipt(b"bad"),
                                  channel.SocketFailure("socket-source-sha256", q.SHOTS[0], b"bad"))
                with self.assertRaises(channel.SocketFailure):
                    channel.write_evidence(root, q.SHOTS[0], b"image", "png-evidence-output")
            self.assertTrue(target.is_symlink())
            self.assertTrue((root/"qookie-transport-failure").is_symlink())
            self.assertEqual(outside.read_bytes(), b"outside image sentinel")
            self.assertEqual(list(external.iterdir()), [outside])


if __name__ == "__main__":
    unittest.main()

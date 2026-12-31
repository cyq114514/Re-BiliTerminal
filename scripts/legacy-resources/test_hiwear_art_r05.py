"""No device, real trace, or system image is needed for these controls."""
import hashlib
import io
import os
import struct
import subprocess
import sys
import unittest
from unittest.mock import patch

import hiwear_art_r05 as art
import hiwear_native as native
import test_hiwear_native as fixture


class R05(unittest.TestCase):
    def setUp(self):
        self.lib = bytearray(24000)
        self.sites = {}
        self.base = {}
        self.names = {}
        for i, (key, (_, _, mask)) in enumerate(art.SITES.items()):
            base = 1024 + 2048*i
            struct.pack_into("<II", self.lib, 328 + 16*i + 4, base, 2048)
            self.base[key] = base
            name = {"ordinary": "ProcessMarkStack(bool)", "parallel": "ProcessMarkStackParallel(unsigned int)",
                    "reach": "MarkReachableObjects()", "mark": "MarkingPhase()"}.get(key)
            name = "art::gc::collector::MarkSweep::"+name if name else "SyntheticPrivate"+key+"()"
            self.names[key] = name
            self.sites[key] = (i, hashlib.sha256(name.encode()).hexdigest(), mask)
        for context in (patch.dict(os.environ, art.ENV, clear=True),
                        patch.multiple(art, SITES=self.sites, SIZE=len(self.lib),
                                       DIGEST=hashlib.sha256(self.lib).hexdigest())):
            context.start()
            self.addCleanup(context.stop)
        self.packet = art.HEADER+self.lib+art.END
        self.raw = self.trace()

    def trace(self, key="reference-visit", delta=0, named=True):
        t = fixture.IntegratedCollectorSequence
        raw = (t.prefix(native.NATURAL_STEPS, "square", 4321)
               + t.prefix(native.NATURAL_STEPS, "round", 1234, "recommend-feed")
               + t.debug.split("    #00")[0].replace("RenderThread", "GCDaemon"))
        for i, (site, off) in enumerate(((key, delta), *art.PATHS[key])):
            symbol = self.names[site]+("+"+str(off) if off else "")
            tag = "I/DEBUG   (   99): " if i else ""
            raw += tag+f"    #0{i} pc {self.base[site]+off:08x}  /system/lib/libart.so"
            raw += (" ("+symbol+")" if named or i else "")+"\n"
        return raw

    def check(self, raw, suffix="", *, packet=None, status=0, error=None, read=True):
        # A bounded local pipe stands in for exec-out. Preserve the real host
        # read/EOF/exit checks, including shell-v1 false success on truncation.
        popen = subprocess.Popen
        if packet is None:
            packet = self.packet
        def fake(command, **kwargs):
            self.assertEqual(command, ["adb", "-s", "emulator-5554", "exec-out", art.READ])
            if error:
                raise error
            return popen([sys.executable, "-c",
                          "import sys;sys.stdout.buffer.write(bytes.fromhex(sys.argv[1]));sys.exit(int(sys.argv[2]))",
                          packet.hex(), str(status)], **kwargs)
        old = native.classify(fixture.RESULT, fixture.SUITE, raw)
        with patch.object(subprocess, "check_output", return_value=raw.encode()), \
                patch.object(subprocess, "Popen", side_effect=fake) as pull:
            actual = native.collect(fixture.RESULT, fixture.SUITE)
        self.assertEqual(actual, old+suffix if suffix else old)
        if not read or suffix:
            self.assertEqual(pull.call_count, int(read))
        else:
            self.assertLessEqual(pull.call_count, 1)
        if actual:
            self.assertNotIn("SyntheticPrivate", actual)
            self.assertNotIn("libart.so", actual)

    def test_exact_paths(self):
        self.assertEqual(native.classify(fixture.RESULT, fixture.SUITE, self.raw),
                         "API21 native lastStep=recommend-feed thread=gc signal=SIGSEGV"
                         " libs=libart,libart,libart,libart art=1-gc,2-gc,3-gc"
                         " gcScope=1-collector,2-collector,3-collector"
                         " fault=unmapped gcSites=1-ms-stack,2-ms-mark,3-ms-mark")
        for key in ("reference-visit", "timing-start", "timing-end", "pool-wait"):
            stack = "parallel" if key == "pool-wait" else "ordinary"
            for named in (False, True):
                self.check(self.trace(key, named=named), " frame0="+key+" markStack="+stack)
        tag = "I/DEBUG   (   99): "
        build = "generic_x86/sdk_phone_x86/generic_x86:5.0.2/LSY66K/4174711:eng/test-keys"
        preamble = "".join(tag+s+"\n" for s in (" ".join(["***"]*16), "Build fingerprint: '"+build+"'",
                                                "Revision: '0'", "ABI: 'x86'"))
        self.check(self.raw.replace(tag, preamble+tag, 1), " frame0=reference-visit markStack=ordinary")
        # Also cover nonzero offset and a supported site with no symbol.
        mask = self.sites["reference-visit"][2]
        next_start = next(i for i in range(1, mask.bit_length()) if (mask >> i) & 1)
        self.check(self.trace(delta=next_start), " frame0=reference-visit markStack=ordinary")
        with self.assertRaises(ValueError):
            fixture.verify_result(fixture.RESULT, "21", fixture.SUITE, "180")

    def test_read_failures(self):
        for packet in (b"", self.packet[:-1], self.packet+b"x", self.packet.replace(b"21 x86", b"19 x86"),
                       self.packet.replace(b"x86", b"arm"), art.HEADER+self.lib[:-1]+art.END,
                       art.HEADER+self.lib[:-1]+b"x"+art.END):
            self.check(self.raw, packet=packet)
        self.check(self.raw, status=1)
        self.check(self.raw, error=FileNotFoundError("private"))
        self.check(self.raw, error=subprocess.TimeoutExpired("adb", 2))
        with patch.object(art.select, "select", return_value=([], [], [])):
            self.check(self.raw)

    def test_unreaped_child_preserves_receipt(self):
        # Use CPython's own context methods so the former implicit wait is
        # observable without actually blocking or leaving a child behind.
        waits, kills = [], []
        class Stuck:
            __enter__ = subprocess.Popen.__enter__
            __exit__ = subprocess.Popen.__exit__
            stdin = stderr = None
            stdout = io.BytesIO()

            def poll(self):
                return None

            def kill(self):
                kills.append(True)

            def wait(self, timeout=None):
                waits.append(timeout)
                raise subprocess.TimeoutExpired("adb", timeout)

        child = Stuck()
        old = native.classify(fixture.RESULT, fixture.SUITE, self.raw)
        with patch.object(subprocess, "check_output", return_value=self.raw.encode()), \
                patch.object(subprocess, "Popen", return_value=child) as spawn, \
                patch.object(art.select, "select", return_value=([], [], [])):
            self.assertEqual(native.collect(fixture.RESULT, fixture.SUITE), old)
        spawn.assert_called_once()
        self.assertTrue(child.stdout.closed)
        self.assertEqual(kills, [True])
        self.assertEqual(waits, [0.05])

    def test_allocation_fallback(self):
        old = native.classify(fixture.RESULT, fixture.SUITE, self.raw)
        with patch.object(subprocess, "check_output", return_value=self.raw.encode()), \
                patch.object(art, "guest", return_value=self.lib) as guest, \
                patch.object(art, "mapped", side_effect=MemoryError):
            self.assertEqual(native.collect(fixture.RESULT, fixture.SUITE), old)
            guest.assert_called_once()
            guest.side_effect = MemoryError
            self.assertEqual(native.collect(fixture.RESULT, fixture.SUITE), old)

    def test_no_extra_read(self):
        tag = "I/DEBUG   (   99): "
        preamble = "".join(tag+s+"\n" for s in (" ".join(["***"]*16), "Build fingerprint: 'foreign'",
                                              "Revision: '0'", "ABI: 'x86'"))
        self.check(self.raw.replace(tag, preamble+tag, 1), read=False)
        for name in art.ENV:
            with patch.dict(os.environ, {name: "wrong"}):
                self.check(self.raw, read=False)
        for a, b in (("tid: 1235", "tid: 99"), ("pid: 1234", "pid: 1235"),
                     ("    #02", "    #03"), ("    #01", "\n    #01"),
                     ("/system/lib/", "/foreign/lib/"), ("GCDaemon", "RenderThread"),
                     ("1 (SEGV_MAPERR)", "2 (SEGV_ACCERR)")):
            self.assertIn(a, self.raw)
            self.check(self.raw.replace(a, b,1), read=False)
        with patch.object(art, "guest") as read, patch.object(subprocess, "check_output") as log:
            self.assertIsNone(native.collect(fixture.RESULT*2, fixture.SUITE))
            read.assert_not_called()
            log.assert_not_called()

    def test_conflicting_evidence(self):
        for a, b in (("SyntheticPrivate", "Different"), ("+253", "+254"),
                     ("ProcessMarkStack(bool)", "ProcessMarkStackParallel(unsigned int)"),
                     ("MarkReachableObjects()", "MarkingPhase()")):
            self.assertIn(a, self.raw)
            self.check(self.raw.replace(a, b))
        mask = self.sites["reference-visit"][2]
        middle = next(i for i in range(mask.bit_length()) if not (mask >> i) & 1)
        self.check(self.trace(delta=middle))
        self.check(self.trace(delta=2047, named=False))
        # A correct method name at a different instruction is not the
        # audited return site, even if its supplied offset agrees.
        ordinary = self.base["ordinary"]
        wrong = self.raw.replace(f"{ordinary+253:08x}", f"{ordinary+79:08x}").replace("+253", "+79")
        self.check(wrong)
        with patch.dict(self.sites, {"timing-end": self.sites["reference-visit"]}):
            self.check(self.raw)

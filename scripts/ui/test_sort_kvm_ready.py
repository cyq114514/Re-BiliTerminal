import errno
import os
import stat
import types
import unittest
from sort_kvm_ready import ready


class SortKvmReadyTests(unittest.TestCase):
    def observe(self, failures=(), mode=stat.S_IFCHR, permanent=None):
        clock = [0.0]
        calls, closes, records = [], [], []
        pending = list(failures)

        def open_device(path, flags):
            calls.append((path, flags))
            if pending:
                raise OSError(pending.pop(0), "fixture")
            if permanent is not None:
                raise OSError(permanent, "fixture")
            return 7

        rc = ready(open_device, lambda fd: types.SimpleNamespace(st_mode=mode),
                   closes.append, lambda: clock[0],
                   lambda delay: clock.__setitem__(0, clock[0] + delay),
                   lambda line, **kwargs: records.append(line))
        self.assertTrue(calls)
        self.assertTrue(all(path == "/dev/kvm" for path, _ in calls))
        self.assertTrue(all(flags == (os.O_RDWR | os.O_CLOEXEC | os.O_NONBLOCK | os.O_NOFOLLOW)
                            for _, flags in calls))
        return rc, records, closes, clock[0], len(calls)

    def test_immediate_nonprivileged_char_open(self):
        self.assertEqual(self.observe(),
                         (0, ["KVM_READY nonprivileged_open=true"], [7], 0, 1))

    def test_missing_then_denied_then_ready(self):
        self.assertEqual(self.observe([errno.ENOENT, errno.EACCES]),
                         (0, ["KVM_READY nonprivileged_open=true"], [7], 0.4, 3))

    def test_setup_observation_deadline(self):
        for err in (errno.ENOENT, errno.EACCES, errno.EPERM):
            with self.subTest(err=err):
                rc, lines, closes, elapsed, calls = self.observe(permanent=err)
                self.assertEqual(rc, 1)
                self.assertEqual(lines, ["KVM_NOT_READY reason=" + errno.errorcode[err]])
                self.assertEqual(closes, [])
                self.assertEqual(elapsed, 13)
                self.assertLessEqual(calls, 67)

    def test_unexpected_open_failure_never_poll(self):
        self.assertEqual(self.observe(permanent=errno.EIO),
                         (1, ["KVM_OPEN_ERROR errno=5"], [], 0, 1))

    def test_non_char_fails_and_closes(self):
        self.assertEqual(self.observe(mode=stat.S_IFREG),
                         (1, ["KVM_WRONG_DEVICE"], [7], 0, 1))

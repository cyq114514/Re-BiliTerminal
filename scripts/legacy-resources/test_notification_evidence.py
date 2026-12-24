import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("notification_evidence", Path(__file__).with_name("notification-evidence.py"))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class NotificationEvidence(unittest.TestCase):
    HEADER = "Current Notification Manager state:\n"
    READY = " mSystemReady=true\n"

    def test_old_and_new_record_formats_and_archives(self):
        dump = self.HEADER + f""" Notification List:
 NotificationRecord{{a pkg={module.APP} id={module.FEED:x} tag=null}}
 NotificationRecord(0x123: pkg={module.APP} user=UserHandle{{0}} id={module.PRIVATE} tag=null)
 NotificationRecord(0x124: pkg=other.app id=1380339032 tag=null)

 Lights List:
 NotificationRecord{{a pkg={module.APP} id={module.FEED:x} tag=null}}

""" + self.READY + f" mArchive=Archive\n NotificationRecord(0x123: pkg={module.APP} id={module.PRIVATE} tag=null)\n"
        self.assertEqual(module.active_ids(dump), {module.FEED, module.PRIVATE})
        self.assertEqual(module.active_ids(self.HEADER + self.READY + " mArchive=Archive\n"
                       + f"    NotificationRecord{{pkg={module.APP} id={module.FEED:x}}}"), set())

    def test_single_record_same_indent_on_kitkat(self):
        text = self.HEADER + f" Notification List:\n NotificationRecord{{a pkg={module.APP} id={module.FEED:x} tag=null}}\n \n" + self.READY
        self.assertEqual(module.active_ids(text), {module.FEED})

    def test_fail_closed(self):
        for dump in ("", self.HEADER, self.HEADER + " Notification List:\n Notification List:\n" + self.READY,
                     self.HEADER + f" Notification List:\n NotificationRecord{{pkg={module.APP} tag=null}}\n \n" + self.READY,
                     self.HEADER + " Notification List:\n" + self.READY):
            with self.subTest(dump=dump), self.assertRaises(ValueError):
                module.active_ids(dump)


if __name__ == "__main__":
    unittest.main()

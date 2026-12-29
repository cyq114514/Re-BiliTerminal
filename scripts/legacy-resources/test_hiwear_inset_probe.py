import unittest
from hiwear_inset_probe import safe


class NumericOnly(unittest.TestCase):
    def test_exact_shape_only_and_bounded(self):
        line = b"101 3 2 1 7 1 1 1"+b" 0"*12+b" 1 0 240\n"
        self.assertEqual(line, safe(line))
        self.assertEqual(line, safe(line.replace(b"\n", b"\r\n")))
        self.assertEqual(line*2, safe(line + line.replace(b"\n", b"\r\n")))
        for invalid in [line.replace(b" 1 7 ", b" 1 user "),
                        line.replace(b"101 3 ", b"101 9 "), line.replace(b"101 ", b"1000000000000000 "), line[:-1], line+b"\n", line*385, b'0'*65537,
                        line[:-1]+b"\r\r\n", line[:-1]+b"\r", line[:-1]+b" 0\n", line.replace(b" 240\n", b" 2\r40\n")]:
            with self.assertRaises(ValueError):
                safe(invalid)

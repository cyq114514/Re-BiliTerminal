"""Run with python3 scripts/ui/api19-cache-ab/test-installed-apk-path.py."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'installed_path', Path(__file__).with_name('installed-apk-path.py'))
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)

PKG = 'com.RobinNotBad.BiliClient.re.test'
LEGACY = f'/data/app/{PKG}-1.apk'
MODERN = f'/data/app/~~j58nv==/{PKG}-k_2x==/base.apk'


class InstalledApkPath(unittest.TestCase):
    def test_legacy(self):
        self.assertEqual(mod.select(PKG, f'package:{LEGACY}\r\n'.encode()), LEGACY)

    def test_legacy_stdout_chatter(self):
        raw = f'WARNING (emulator)\r\n  package:{LEGACY} \r\n\r\nunrelated\n'
        self.assertEqual(mod.select(PKG, raw.encode()), LEGACY)

    def test_modern_nested(self):
        self.assertEqual(mod.select(PKG, f'package:{MODERN}\n'.encode()), MODERN)

    def test_modern_flat(self):
        path = f'/data/app/{PKG}-2/base.apk'
        self.assertEqual(mod.select(PKG, f'package:{path}'.encode()), path)

    def test_multiple_paths_are_not_assumed_to_be_single_apk(self):
        with self.assertRaisesRegex(ValueError, 'package-lines=2'):
            mod.select(PKG, f'package:{MODERN}\npackage:/data/app/{PKG}-2/split_a.apk\n'.encode())

    def test_rejects_wrong_package_path_payload_traversal_and_empty(self):
        for raw in (b'package:/data/app/different.pkg-1.apk', b'package:/etc/private.apk',
                    f'package:{LEGACY}\t;data'.encode(),
                    f'package:/data/app/{PKG}-1/../base.apk'.encode(), b''):
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                mod.select(PKG, raw)

    def test_raw_diagnostic_does_not_echo_device_traces(self):
        with self.assertRaises(ValueError) as err:
            mod.select(PKG, b'private trace\npackage:/other/private.apk')
        self.assertIn('raw-shape=', str(err.exception))
        self.assertNotIn('private', str(err.exception))

    def test_input_cap(self):
        with self.assertRaisesRegex(ValueError, 'exceeds 4096'):
            mod.select(PKG, b'x' * 4097)


if __name__ == '__main__':
    unittest.main()

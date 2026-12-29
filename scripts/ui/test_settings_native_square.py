"""The API19 Settings upgrade must use native pixels, not a size override."""
from pathlib import Path
import subprocess
import unittest


ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/ui/settings-acceptance.sh"
WORKFLOW = ROOT / ".github/workflows/settings-acceptance.yml"
WARNING = "WARNING: linker: libdvm.so has text relocations. This is wasting memory and is a security risk. Please fix."


class SettingsNativeSquareTest(unittest.TestCase):
    def check_geometry(self, size, density, expected):
        # Execute the actual fixture's gate only. No ADB or emulator is started.
        script = SCRIPT.read_text()
        gate = script.split("# BEGIN SETTINGS NATIVE SQUARE GEOMETRY\n", 1)[1].split(
            "# END SETTINGS NATIVE SQUARE GEOMETRY", 1)[0]
        result = subprocess.run(
            ["bash", "-c", gate + '\nverify_native_square "$1" "$2"', "geometry", size, density],
            capture_output=True, text=True, timeout=5)
        self.assertEqual(result.returncode == 0, expected, result.stderr)
        if expected:
            self.assertEqual(result.stdout, "Verified native API19 240x240 dpi160 (no overrides)\n")
        else:
            self.assertIn("without overrides", result.stderr)
            self.assertNotIn("Verified native", result.stdout)

    def test_native_square_exact_positive(self):
        for terminator in ("\n", "\r\n", "\r\r\n"):
            with self.subTest(terminator=repr(terminator)):
                # Bash command substitution strips trailing LF: model the actual inputs.
                for prefix in ("", WARNING + terminator):
                    self.check_geometry((prefix + "Physical size: 240x240" + terminator).rstrip("\n"),
                                        (prefix + "Physical density: 160" + terminator).rstrip("\n"), True)

    def test_observed_letterboxed_fixture_and_unknown_inputs_fail(self):
        # Exact raw geometry from full regression Settings API19 job 162205811806.
        failed_size = WARNING + "\r\r\nPhysical size: 480x800\r\r\nOverride size: 240x240\r\r"
        failed_density = WARNING + "\r\r\nPhysical density: 240\r\r\nOverride density: 160\r\r"
        self.check_geometry(failed_size, failed_density, False)
        for size, density in (
            ("Physical size: 480x800", "Physical density: 160"),
            ("Physical size: 240x240\nOverride size: 240x240", "Physical density: 160"),
            ("Physical size: 240x240", "Physical density: 240"),
            ("Physical size: 240x240", "Physical density: 160\nOverride density: 160"),
            ("Physical size: 24\r0x240", "Physical density: 160"),
            ("Physical size: 240x240\nPhysical size: 240x240", "Physical density: 160"),
            ("WARNING: linker: unexpected\nPhysical size: 240x240", "Physical density: 160"),
            (WARNING + "\n" + WARNING + "\nPhysical size: 240x240", "Physical density: 160"),
            ("Physical size: 240x240", "Physical density: 160\nother output"),
            ("", "Physical density: 160"),
            ("Physical size: 240x240", ""),
        ):
            with self.subTest(size=size, density=density):
                self.check_geometry(size, density, False)

    def test_native_boot_and_pre_install_gate_remain_scoped(self):
        workflow = WORKFLOW.read_text()
        self.assertIn("none" + "${{ matrix.api == 19 && ' -skin 240x240 -dpi-device 160' || '' }}", workflow)
        script = SCRIPT.read_text()
        setup = script.split("# END SETTINGS NATIVE SQUARE GEOMETRY", 1)[1].split("install_apk() {", 1)[0]
        self.assertIn('if [[ "$api/$shape" != 19/legacy-square ]]; then\n'
                      '    if [[ "$shape" != phone ]]; then\n'
                      '        device shell wm size 240x240\n'
                      '    fi\n'
                      '    device shell wm density 160\nfi', setup)
        self.assertIn('if [[ "$api/$shape" == 19/legacy-square ]]; then\n'
                      '    verify_native_square "$native_size" "$native_density" | tee -a "$dest/results.txt"\nfi', setup)
        self.assertIn('install_apk -r "$apk/debug/app-debug.apk"', script)
        self.assertIn('for scale in 100 150 180; do run_stage before "$scale"; done', script)
        self.assertIn('for scale in 100 150 180; do run_stage after "$scale"; done', script)
        self.assertIn('for scale in 100 150 180; do run_codename "$scale"; done', script)
        self.assertIn("workflow_dispatch:", workflow)
        self.assertIn("branches: [feature/settings-reglass]", workflow)
        self.assertIn("pull_request:\n    branches: [main]\n    paths:\n"
                      "      - '.github/workflows/settings-acceptance.yml'\n"
                      "      - 'scripts/ui/settings-acceptance.sh'\n"
                      "      - 'scripts/ui/test_settings_native_square.py'\n", workflow)


if __name__ == "__main__":
    unittest.main()

"""Host control tests for the Clannad recording route, not rendered media.
Only the adb/ffprobe producers are synthetic; the actual bounded shell gates
from run-on-device.sh are exercised. The device and original videos remain CI evidence.
"""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
SCRIPT = (ROOT / "scripts/ui/run-on-device.sh").read_text()
PRE = SCRIPT[SCRIPT.index("CLANNAD_RECORD=false"):
             SCRIPT.index("# Prepare Clannad native MP4 verifier")]
PROVISION = SCRIPT[SCRIPT.index("# Prepare Clannad native MP4 verifier"):
                   SCRIPT.index("# Separate API30 test-only IME")]
COLLECT = SCRIPT[SCRIPT.index("CLANNAD_RECORD_EXIT=0"):
                 SCRIPT.index("# Classified existing exporter errors")]
EXIT = 'if (( CLANNAD_RECORD_EXIT != 0 )); then exit "$CLANNAD_RECORD_EXIT"; fi'


class ClannadRecordingControlTest(unittest.TestCase):
    @staticmethod
    def execute(script, directory, mode, **params):
        env = dict(os.environ, MODE=mode, GITHUB_ACTIONS="true",
                   RUNNER_ENVIRONMENT="github-hosted", UI_DEVICE_ID="round-watch",
                   PKG="com.RobinNotBad.BiliClient.re.test", REPORT=str(directory / "report"))
        env.update(params)
        return subprocess.run(["bash", "-c", script], cwd=directory, env=env,
                              capture_output=True, text=True, timeout=15)

    def test_fresh_recording_paths_use_only_bounded_host_shell(self):
        harness = r"""
set -Eeuo pipefail
TEST_ARGS=(-e p2_fixture 1)
stage(){ echo "$1"; }
timeout(){
    [[ "$1" == -k && "$2" == 2 && "$3" == 6 ]]
    shift 3
    "$@"
}
adb(){
    if [[ "$1" == get-serialno ]]; then echo emulator-5554; return; fi
    [[ "$1" == shell && "$#" == 2 ]]
    printf '%s\n' "$2" >> requests.txt
    case "$MODE" in
        stale) return 1 ;;
        ambiguous) printf 'CLANNAD_FRESH\nUNKNOWN\n' ;;
        *) printf 'CLANNAD_FRESH\r\n' ;;
    esac
}
""" + PRE + r"""
printf '%s\n' "$CLANNAD_RECORD"
printf '%s\n' "${TEST_ARGS[@]}"
"""
        expected = [f"test ! -e '/data/local/tmp/rebili-clannad-{theme}-180.mp4' && printf '%s\\n' CLANNAD_FRESH"
                    for theme in ("day", "night")]
        for mode, status in (("clean", 0), ("stale", 2), ("ambiguous", 2)):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as folder:
                directory = Path(folder)
                result = self.execute(harness, directory, mode)
                self.assertEqual(result.returncode, status, result.stderr)
                requests = (directory / "requests.txt").read_text().splitlines()
                self.assertEqual(requests, expected if status == 0 else expected[:1])
                if status == 0:
                    self.assertIn("true\n-e\np2_fixture\n1\n-e\nclannadRecord\nround-watch", result.stdout)
        with tempfile.TemporaryDirectory() as folder:
            directory = Path(folder)
            result = self.execute(harness, directory, "stale", UI_DEVICE_ID="small-phone")
            self.assertEqual(result.returncode, 0)
            self.assertIn("false", result.stdout)
            self.assertFalse((directory / "requests.txt").exists())

    def test_enabled_recording_explicitly_provisions_missing_verifier(self):
        harness = r"""
set -Eeuo pipefail
CLANNAD_RECORD="${RECORD_ENABLED:-true}"
stage(){ echo "$1"; }
installed=false
[[ "$MODE" == present ]] && installed=true || :
command(){
    [[ "$1" == -v && "$2" == ffprobe ]]
    if [[ "$installed" == true && "$MODE" != missing_after_install ]]; then return 0; fi
    return 1
}
timeout(){
    [[ "$1" == -k && "$2" == 5 && "$3" == 180 ]]
    shift 3
    "$@"
}
sudo(){
    printf '%s\n' "$*" >> provisioning.txt
    [[ "$1" == apt-get ]]
    if [[ "$2" == update ]]; then
        [[ "$3" == -qq && "$#" == 3 ]]
    elif [[ "$2" == install ]]; then
        [[ "$3" == -y && "$4" == -qq && "$5" == ffmpeg && "$#" == 5 ]]
        if [[ "$MODE" == failed_install ]]; then return 1; fi
        installed=true
    else
        return 1
    fi
}
""" + PROVISION
        for mode, status in (("present",0),("missing",0),("failed_install",2),("missing_after_install",2)):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as folder:
                directory = Path(folder)
                result = self.execute(harness, directory, mode)
                self.assertEqual(result.returncode, status, result.stderr)
                log = directory / "provisioning.txt"
                if mode == "present":
                    self.assertFalse(log.exists())
                else:
                    self.assertEqual(log.read_text().splitlines(), [
                        "apt-get update -qq",
                        "apt-get install -y -qq ffmpeg"])
                if status == 0:
                    self.assertIn("Clannad native recording verifier ready", result.stdout)
                else:
                    self.assertNotIn("Clannad native recording verifier ready", result.stdout)
        with tempfile.TemporaryDirectory() as folder:
            directory = Path(folder)
            result = self.execute(harness, directory, "failed_install", RECORD_ENABLED="false")
            self.assertEqual(result.returncode, 0)
            self.assertFalse((directory / "provisioning.txt").exists())

    def test_missing_short_or_unprobeable_recording_stays_red(self):
        self.assertEqual(SCRIPT.count(EXIT), 1)
        harness = r"""
set -Eeuo pipefail
CLANNAD_RECORD=true
stage(){ echo "$1"; }
timeout(){
    [[ "$1" == -k && "$2" == 2 && "$3" == 20 ]]
    shift 3
    "$@"
}
adb(){
    [[ "$1" == pull && "$#" == 3 ]]
    [[ "$2" == /data/local/tmp/rebili-clannad-day-180.mp4 ||
       "$2" == /data/local/tmp/rebili-clannad-night-180.mp4 ]]
    printf '%s\n' "$2" >> pulled.txt
    if [[ "$MODE" == missing && "$2" == *night* ]]; then return 1; fi
    # Host fixture bytes only: no fake image/video is ever saved as an artifact.
    if [[ "$MODE" == short ]]; then head -c 1000 /dev/zero > "$3"
    else head -c 2048 /dev/zero > "$3"; fi
}
command(){
    [[ "$1" == -v && "$2" == ffprobe ]]
    [[ "$MODE" != noverifier ]]
}
ffprobe(){
    if [[ "$MODE" == badprobe ]]; then return 1; fi
    printf '%s\n' "$*" >> probes.txt
    # Only synthetic ffprobe JSON; the actual verifier and exit gate run unchanged.
    case "$MODE" in
        wrongduration) printf '{"streams":[{"width":384,"height":384}],"format":{"duration":"0.2"}}' ;;
        longduration) printf '{"streams":[{"width":384,"height":384}],"format":{"duration":"15.01"}}' ;;
        nan) printf '{"streams":[{"width":384,"height":384}],"format":{"duration":"NaN"}}' ;;
        inf) printf '{"streams":[{"width":384,"height":384}],"format":{"duration":"Inf"}}' ;;
        neginf) printf '{"streams":[{"width":384,"height":384}],"format":{"duration":"-Inf"}}' ;;
        zero_streams) printf '{"streams":[],"format":{"duration":"12.0"}}' ;;
        two_streams) printf '{"streams":[{"width":384,"height":384},{"width":384,"height":384}],"format":{"duration":"12.0"}}' ;;
        zero_dim) printf '{"streams":[{"width":0,"height":384}],"format":{"duration":"12.0"}}' ;;
        negative_dim) printf '{"streams":[{"width":384,"height":-1}],"format":{"duration":"12.0"}}' ;;
        nan_dim) printf '{"streams":[{"width":NaN,"height":384}],"format":{"duration":"12.0"}}' ;;
        string_dim) printf '{"streams":[{"width":"384","height":"384"}],"format":{"duration":"12.0"}}' ;;
        missing_dim) printf '{"streams":[{"width":384}],"format":{"duration":"12.0"}}' ;;
        missing_duration) printf '{"streams":[{"width":384,"height":384}],"format":{}}' ;;
        malformed_value) printf '{"streams":[{"width":384,"height":384}],"format":{"duration":"DO_NOT_PRINT_RAW"}}' ;;
        malformed_json) printf 'DO_NOT_PRINT_RAW' ;;
        lower_boundary) printf '{"streams":[{"width":384,"height":384}],"format":{"duration":"1"}}' ;;
        upper_boundary) printf '{"streams":[{"width":384,"height":384}],"format":{"duration":"15"}}' ;;
        *) printf '{"streams":[{"width":384,"height":384}],"format":{"duration":"12.0"}}' ;;
    esac
}
""" + COLLECT + "\n" + EXIT
        reasons = {
            "wrongduration": "DURATION_LT_1", "longduration": "DURATION_GT_15",
            "nan": "DURATION_NONFINITE", "inf": "DURATION_NONFINITE", "neginf": "DURATION_NONFINITE",
            "zero_streams": "STREAM_COUNT", "two_streams": "STREAM_COUNT",
            "zero_dim": "DIMENSIONS", "negative_dim": "DIMENSIONS", "nan_dim": "DIMENSIONS",
            "string_dim": "SCHEMA_OR_VALUE", "missing_dim": "SCHEMA_OR_VALUE",
            "missing_duration": "SCHEMA_OR_VALUE", "malformed_value": "SCHEMA_OR_VALUE",
            "malformed_json": "SCHEMA_OR_VALUE",
        }
        cases = [(mode, 0) for mode in ("fixture_valid", "lower_boundary", "upper_boundary")]
        cases += [(mode, 2) for mode in ("missing", "short", "noverifier", "badprobe", *reasons)]
        for mode, status in cases:
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as folder:
                directory = Path(folder)
                result = self.execute(harness, directory, mode)
                self.assertEqual(result.returncode, status, result.stderr)
                pulled = (directory / "pulled.txt").read_text().splitlines()
                self.assertEqual(pulled, [f"/data/local/tmp/rebili-clannad-{theme}-180.mp4"
                                          for theme in ("day", "night")])
                receipt = (directory / "report/clannad-recordings/status.txt").read_text()
                if status:
                    self.assertIn("native recording NOT VERIFIED", receipt)
                    expected = "invalid-metadata" if mode in reasons else {
                        "missing": "pull-failed", "short": "invalid-size",
                        "noverifier": "ffprobe-missing", "badprobe": "ffprobe-failed"}[mode]
                    self.assertIn(expected, receipt)
                    self.assertIn(f"recording NOT VERIFIED ({expected})", result.stdout)
                else:
                    self.assertEqual(receipt.count("verified original video container"), 2)
                lines = [line for line in result.stderr.splitlines() if line.startswith("CLANNAD_METADATA_V1 ")]
                self.assertEqual(lines, [
                    f"CLANNAD_METADATA_V1 theme={theme} reason={reasons[mode]}"
                    for theme in ("day", "night")
                ] if mode in reasons else [])
                self.assertNotIn("DO_NOT_PRINT_RAW", result.stdout + result.stderr)
                if mode in reasons or status == 0:
                    probes = (directory / "probes.txt").read_text().splitlines()
                    self.assertEqual(probes, [
                        f"-v error -select_streams v:0 -show_entries stream=width,height:format=duration -of json {directory / 'report/clannad-recordings' / ('rebili-clannad-'+theme+'-180.mp4')}"
                        for theme in ("day", "night")
                    ])


if __name__ == "__main__":
    unittest.main()

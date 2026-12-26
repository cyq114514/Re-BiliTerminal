import json
import os
from pathlib import Path
import subprocess
import struct
import zlib
import sys
import tempfile
import textwrap
import unittest
from check_offline_feed_log import audit as audit_capture, READY as READY_MARKER, BEGIN, END, DRAIN as DRAIN_MARKER
from verify_short_hidden_receipts import verify as verify_hidden_receipts, verify_artifacts as verify_hidden_artifacts, expected_pixels

ROOT = Path(__file__).resolve().parents[2]
CAPTURE_ID = "Ab12Cd"
READY = READY_MARKER + ":" + CAPTURE_ID
DRAIN = DRAIN_MARKER + ":" + CAPTURE_ID


MP4_SEEK = "OFFLINE_SEEK format=MP4 before=2200 requested=14000 landed=13700 clock=advanced"
TS_SEEK = "OFFLINE_SEEK format=TS before=2600 requested=14000 landed=13900 clock=advanced"
HIDDEN_ARM = "OFFLINE_HIDDEN_CONTROL_ARM seek=real nativeSame=true naturalHide=true elapsedMs=3810 earlyShownMs=550"
HIDDEN_TOUCH = "OFFLINE_HIDDEN_CONTROL_TOUCH overlap=true realReveal=1 visiblePause=true visibleResume=true nativeSame=true clock=advanced"
HIDDEN_GEOMETRY = "OFFLINE_HIDDEN_HIT_GEOMETRY rawHidden=Rect(0, 40 - 240, 240) actualVideo=Rect(0, 30 - 240, 210) point=120,120"
VIDEO = (0, 30, 240, 210)


def hidden_visual(shape):
    radius = 118 if shape == "round" else 0
    red, black = expected_pixels(VIDEO, radius)
    return (f"OFFLINE_HIDDEN_CONTROL_VISUAL frames=2 sameOwner=true fullRegion=true width=240 height=240 "
            f"radius={radius} video=0,30,240,210 red={red} black={black} bad=0 firstMs=3900 secondMs=4100 budget=6000")


def hidden_fixture_png(fault="none"):
    # Synthetic host-only file, never real visual evidence. RGB, no external decoder dependency.
    data = bytearray()
    for y in range(240):
        data.append(0)
        for x in range(240):
            color = (254, 0, 0) if 30 <= y < 210 else (0, 0, 0)
            if fault == "stale" and 48 <= x < 160 and 153 <= y < 160:
                color = (255, 100, 150)  # stale visible seek track
            if fault == "back" and 70 <= x < 82 and 22 <= y < 29:
                color = (245, 245, 245)  # stale Back outside video but within circle
            if fault == "occluded" and 50 <= x < 200 and 90 <= y < 150:
                color = (24, 24, 24)  # modal covers the red native video
            data.extend(color)
    def chunk(kind, value):
        return struct.pack(">I", len(value)) + kind + value + struct.pack(">I", zlib.crc32(kind+value))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 240, 240, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(data)) + chunk(b"IEND", b""))


def status2(line):
    # Exact real sendStatus envelope observed in raw Android 4.4 instrumentation artifacts.
    return "INSTRUMENTATION_STATUS: stream=\n" + line + "\n\nINSTRUMENTATION_STATUS_CODE: 2\n"


def audit(lines, status):
    return audit_capture(lines, status, CAPTURE_ID)


class OfflineFeedLogTest(unittest.TestCase):
    def test_actual_markers_and_native_pseudoprotocol(self):
        result = audit([READY, BEGIN, 'ijkmp_set_data_source(url="ijkmediadatasource:42")',
                        END, DRAIN], "ok")
        self.assertEqual(result["result"], "PASS")
        self.assertEqual(result["native_source_log_records"], 1)
        self.assertEqual(result["captured_lines"], 3)
        self.assertTrue(result["complete_window"])
        self.assertEqual(result["marker_counts"], {"ready": 1, "begin": 1, "end": 1, "drain": 1})

    def test_complete_markers_without_native_source_are_not_masking_evidence(self):
        r = audit([READY, BEGIN, END, DRAIN], "ok")
        self.assertTrue(r["complete_window"])
        self.assertEqual(r["native_source_log_records"], 0)
        self.assertEqual(r["result"], "FAIL")

    def test_private_path_and_basename_fail_without_echo(self):
        for leak in ["native /data/local/offline-feed-private-path-fixture/episode/video.mp4",
                     'ijkmp_set_data_source(url="video.mp4")']:
            result = audit([READY, BEGIN, leak, END, DRAIN], "ok")
            self.assertEqual(result["result"], "FAIL")
            self.assertNotIn(leak, json.dumps(result))

    def test_reject_incomplete_or_ambiguous_live_window(self):
        for logs in [[], [READY, BEGIN, END], [BEGIN, END, DRAIN], [READY, DRAIN],
                     [READY, BEGIN, DRAIN], [READY, END, BEGIN, DRAIN],
                     [READY, BEGIN, DRAIN, END], [READY, BEGIN, BEGIN, END, DRAIN],
                     [READY, BEGIN, END, END, DRAIN], [READY, READY, BEGIN, END, DRAIN],
                     [READY, BEGIN, END, DRAIN, DRAIN], [READY, BEGIN + BEGIN, END, DRAIN]]:
            with self.subTest(logs=logs):
                result = audit(logs, "ok")
                self.assertEqual(result["result"], "FAIL")
                self.assertFalse(result["complete_window"])
                self.assertEqual(result["raw_line_count"], len(logs))
        self.assertEqual(audit([READY, BEGIN, BEGIN, DRAIN], "ok")["marker_counts"],
                         {"ready": 1, "begin": 2, "end": 0, "drain": 1})

    def test_reject_old_mismatched_and_duplicate_harness_sentinels(self):
        old_ready, old_drain = READY_MARKER + ":old123", DRAIN_MARKER + ":old123"
        for logs in [[old_ready, BEGIN, END, old_drain],
                     [old_ready, BEGIN, END, DRAIN], [READY, BEGIN, END, old_drain],
                     [old_ready, READY, BEGIN, END, DRAIN],
                     [READY, BEGIN, END, old_drain, DRAIN],
                     [READY, BEGIN, END, BEGIN, END, DRAIN],
                     [READY + "X", BEGIN, END, DRAIN]]:
            with self.subTest(logs=logs):
                result = audit(logs, "ok")
                self.assertEqual(result["result"], "FAIL")
                self.assertFalse(result["complete_window"])

    def test_capture_failure_cannot_pass_even_with_all_markers(self):
        for stage in ["clear", "ready", "end", "drain", "reader", "invalid"]:
            with self.subTest(stage=stage):
                result = audit([READY, BEGIN, END, DRAIN], stage)
                self.assertEqual(result["result"], "FAIL")
                self.assertFalse(result["complete_window"])

    def test_runner_summary_respects_enabled_lane_after_capture_cleanup(self):
        # Execute the real summary condition under nounset, not a copy of it.
        lines = (ROOT / "scripts/ui/run-on-device.sh").read_text().splitlines()
        idx = [i for i, line in enumerate(lines) if "Offline cached feed private-path audit:" in line]
        self.assertEqual(len(idx), 1)
        block = "\n".join(lines[idx[0]-1:idx[0]+2])
        with tempfile.TemporaryDirectory() as temp:
            report = Path(temp) / "job-summary.md"
            for enabled in ("false", "true"):
                if report.exists():
                    report.unlink()
                prefix = ("set -euo pipefail; unset OFFLINE_LOG_PID; OFFLINE_CAPTURE_ENABLED=" + enabled +
                          "; OFFLINE_PATH_EXIT=1; " + ("OFFLINE_LOG_PID=; " if enabled == "true" else ""))
                subprocess.run(["bash", "-c", prefix + "\n" + block],
                               env=dict(os.environ, REPORT=temp), check=True, capture_output=True)
                self.assertEqual(report.exists(), enabled == "true")
                if enabled == "true":
                    self.assertIn("audit: exit 1; see offline-feed-path-audit.json", report.read_text())

    def test_hidden_control_receipts_require_actual_paired_order_and_bounds(self):
        visual = hidden_visual("round")
        good = "".join(map(status2, (TS_SEEK, MP4_SEEK, HIDDEN_ARM, HIDDEN_GEOMETRY, visual, HIDDEN_TOUCH, TS_SEEK)))
        verify_hidden_receipts(good)
        verify_hidden_receipts("".join(map(status2, (MP4_SEEK, HIDDEN_ARM, HIDDEN_GEOMETRY, visual, HIDDEN_TOUCH, TS_SEEK))))
        bad = (
            good.replace(status2(MP4_SEEK), ""),
            good.replace(status2(HIDDEN_ARM), HIDDEN_ARM + "\n"),
            good.replace(status2(HIDDEN_ARM), status2(HIDDEN_ARM).replace("STATUS_CODE: 2", "STATUS_CODE: -2")),
            good.replace(status2(HIDDEN_TOUCH), status2(HIDDEN_TOUCH).replace("stream=\n", "stream=extra\n")),
            good + "OFFLINE_HIDDEN_CONTROL_ARM malformed\n",
            good + status2("OFFLINE_HIDDEN_CONTROL_TOUCH truncated"),
            good + status2("OFFLINE_SEEK format=MP4 garbage"),
            good + status2("OFFLINE_HIDDEN_CONTROL_AR"),
            good + status2("OFFLINE_HIDDEN_CONTROL_UNKNOWN"),
            good.replace(status2(HIDDEN_ARM), status2(HIDDEN_ARM).replace("\n\nINSTRUMENTATION_STATUS_CODE: 2","\nINSTRUMENTATION_STATUS_CODE: 2")),
            good + status2("OFFLINE_SEE"),
            good + status2(HIDDEN_ARM),
            good + status2(HIDDEN_TOUCH),
            good + status2(MP4_SEEK),
            good + status2(TS_SEEK),
            good.replace(HIDDEN_ARM, HIDDEN_ARM.replace("3810", "3499")),
            good.replace(HIDDEN_ARM, HIDDEN_ARM.replace("550", "3500")),
            good.replace(status2(MP4_SEEK) + status2(HIDDEN_ARM), status2(HIDDEN_ARM) + status2(MP4_SEEK)),
            good.replace(MP4_SEEK, MP4_SEEK.replace("landed=13700", "landed=2201")),
            good.replace(HIDDEN_TOUCH, HIDDEN_TOUCH+" unexpected"),
            good.replace(status2(HIDDEN_TOUCH), "INSTRUMENTATION_STATUS: stream=\n"+HIDDEN_TOUCH+"\n"),
            good.replace(status2(visual), ""),
            good + status2(visual),
            good.replace(status2(HIDDEN_GEOMETRY), ""),
            good + status2(HIDDEN_GEOMETRY),
            good.replace(visual, visual.replace("frames=2", "frames=1")),
            good.replace(visual, visual.replace("secondMs=4100", "secondMs=6001")),
            good.replace(visual, visual.replace("secondMs=4100", "secondMs=3901")),
            good.replace(visual, visual.replace("bad=0", "bad=1")),
            good.replace(visual, visual.replace("video=0,30,240,210", "video=0,31,240,210")),
            good.replace(status2(visual) + status2(HIDDEN_TOUCH), status2(HIDDEN_TOUCH) + status2(visual)),
        )
        for transcript in bad:
            with self.subTest(transcript=bad.index(transcript)):
                with self.assertRaises(ValueError):
                    verify_hidden_receipts(transcript)

    def test_hidden_pixels_reject_stale_occluded_letterbox_and_missing_export(self):
        with tempfile.TemporaryDirectory() as tmp:
            for shape in ("square", "round"):
                path = Path(tmp) / ("short-result-offline-" + shape)
                path.write_text("".join(map(status2, (MP4_SEEK, HIDDEN_ARM, HIDDEN_GEOMETRY,
                                                       hidden_visual(shape), HIDDEN_TOUCH, TS_SEEK)))
                                + f"INSTRUMENTATION_RESULT: stream=PASS offline-cache-feed {shape} SDK 19\n"
                                + "INSTRUMENTATION_CODE: -1\n")
                first = Path(str(path) + "-controls-hidden-overlap-first.png")
                second = Path(str(path) + "-controls-hidden-overlap.png")
                first.write_bytes(hidden_fixture_png())
                second.write_bytes(hidden_fixture_png())
                verify_hidden_artifacts(path)
                # The legacy coarse red vote would pass these actual visual overlays.
                for fault in ("stale", "back", "occluded"):
                    with self.subTest(shape=shape, fault=fault):
                        second.write_bytes(hidden_fixture_png(fault))
                        with self.assertRaises(ValueError):
                            verify_hidden_artifacts(path)
                        second.write_bytes(hidden_fixture_png())
                        first.write_bytes(hidden_fixture_png(fault))
                        with self.assertRaises(ValueError):
                            verify_hidden_artifacts(path)
                        first.write_bytes(hidden_fixture_png())
                second.write_bytes(hidden_fixture_png()[:-12])
                with self.assertRaises(ValueError):
                    verify_hidden_artifacts(path)
                second.unlink()
                with self.assertRaises(OSError):
                    verify_hidden_artifacts(path)
    def test_hidden_artifact_terminal_rejects_late_paired_receipts_and_bad_order(self):
        # Real raw ADB grammar, correct genuine-shaped PNGs; only terminal ordering
        # changes. Previously receipt-only verification accepted these stale statuses.
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "short-result-offline-round"
            visual = hidden_visual("round")
            body = "".join(map(status2, (MP4_SEEK, HIDDEN_ARM, HIDDEN_GEOMETRY, visual, HIDDEN_TOUCH, TS_SEEK)))
            mark = "INSTRUMENTATION_RESULT: stream=PASS offline-cache-feed round SDK 19\n"
            code = "INSTRUMENTATION_CODE: -1\n"
            for suffix in ("-controls-hidden-overlap-first.png", "-controls-hidden-overlap.png"):
                Path(str(path) + suffix).write_bytes(hidden_fixture_png())
            path.write_text(body + mark + code)
            verify_hidden_artifacts(path)
            split = mark.replace("stream=PASS", "stream=\nPASS")
            path.write_text(body + split + code)
            verify_hidden_artifacts(path)
            hostile = [
                # Every receipt's exact paired envelope remains valid and in order,
                # but the result was prematurely emitted before all proof finished.
                body.replace(status2(visual), mark + status2(visual)) + code,
                body.replace(status2(HIDDEN_TOUCH), mark + status2(HIDDEN_TOUCH)) + code,
                body.replace(status2(TS_SEEK), mark + status2(TS_SEEK)) + code,
                body.replace(status2(visual), split + status2(visual)) + code,
                body + mark + mark + code,
                body + "PASS offline-cache-feed round SDK 19\n" + mark + code,
                body + code + mark,
                body + mark + code + code,
                body + mark + code + status2(HIDDEN_TOUCH),
                body + mark + "INSTRUMENTATION_CODE: 0\n",
                body + mark.replace("round", "square") + code,
                body + mark.replace("SDK 19", "SDK 28") + code,
                body + code,
                body + mark,
            ]
            for i, transcript in enumerate(hostile):
                with self.subTest(i=i):
                    path.write_text(transcript)
                    with self.assertRaises(ValueError):
                        verify_hidden_artifacts(path)
    def test_api21_aggregate_rejects_missing_or_mismatched_fresh_shards(self):
        # Execute the actual workflow's final host gate on synthetic receipts, not a duplicate validator.
        lines = (ROOT / ".github/workflows/short-video-legacy.yml").read_text().splitlines()
        start = lines.index("      - name: Require both Android 5 shape terminals and identical APK/media")
        begin = lines.index("        run: |", start) + 1
        end = next(i for i in range(begin, len(lines)) if lines[i].startswith("      - name:"))
        gate = textwrap.dedent("\n".join(lines[begin:end]))
        for fault in ("none", "outcome", "apk", "fixture", "identity", "screen", "terminal", "geometry", "marker", "zero-native", "hidden-control", "repeated-hidden-control", "seek", "arm", "early-arm", "repeated-arm", "out-of-order-arm", "early-shown", "malformed-paired", "orphan-arm", "wrong-arm-code", "stale-visual", "occluded-visual", "missing-visual-png",
                      "late-visual", "late-touch", "late-ts", "duplicate-result", "wrong-order-terminal"):
            with self.subTest(fault=fault), tempfile.TemporaryDirectory() as temp:
                d = Path(temp)
                def put(name, value):
                    (d / name).write_text(value)
                put("short-result-fixture-sha256.txt", "fixture-A\nfixture-B\n")
                for shape, port in (("square", 5554), ("round", 5556)):
                    prefix = "short-result-" + shape
                    identity = f"serial=emulator-{port}\navd=cached_short_21_{shape}\napi=21\n"
                    screen = "Physical size: 240x240\nPhysical density: 160\n"
                    put(prefix + "-fence.txt", f"Verified clean offline emulator (emulator-{port}); loopback fixture port: 0\n")
                    put(prefix + "-apk-sha256.txt", "apk-A\napk-B\n")
                    put(prefix + "-fixture-sha256.txt", "fixture-A\nfixture-B\n")
                    for phase in ("boot", "end"):
                        put(prefix + f"-{phase}-identity.txt", identity)
                        put(prefix + f"-{phase}-screen.txt", screen)
                    base = "short-result-offline-" + shape
                    put(base, f"OFFLINE_GEOMETRY width=240 height=240 density=288 round={str(shape == 'round').lower()}\n"
                              + status2(MP4_SEEK) + status2(HIDDEN_ARM) + status2(HIDDEN_GEOMETRY) + status2(hidden_visual(shape))
                              + status2(HIDDEN_TOUCH) + status2(TS_SEEK)
                              + f"INSTRUMENTATION_RESULT: stream=PASS offline-cache-feed {shape} SDK 21\n"
                              "INSTRUMENTATION_CODE: -1\n")
                    (d / (base + "-controls-hidden-overlap-first.png")).write_bytes(hidden_fixture_png())
                    (d / (base + "-controls-hidden-overlap.png")).write_bytes(hidden_fixture_png())
                    put(base + "-path-audit.json", json.dumps(audit(
                        [READY, BEGIN, 'ijkmp_set_data_source(url="ijkmediadatasource:42")', END, DRAIN], "ok")))
                env = dict(os.environ, RUNNER_TEMP=temp, SQUARE="success", ROUND="success")
                put("short-result-api21-combined.json", "stale")
                if fault == "outcome":
                    env["ROUND"] = "failure"
                elif fault == "apk":
                    put("short-result-round-apk-sha256.txt", "different\n")
                elif fault == "fixture":
                    put("short-result-round-fixture-sha256.txt", "different\n")
                elif fault == "identity":
                    put("short-result-round-boot-identity.txt", (d / "short-result-square-boot-identity.txt").read_text())
                elif fault == "screen":
                    put("short-result-round-end-screen.txt", "Physical size: 240x240\nOverride density: 288\n")
                elif fault == "terminal":
                    with (d / "short-result-offline-round").open("a") as out:
                        out.write("INSTRUMENTATION_CODE: 0\n")
                elif fault == "geometry":
                    put("short-result-offline-round", (d / "short-result-offline-round").read_text().replace("density=288", "density=160"))
                elif fault == "zero-native":
                    a = json.loads((d / "short-result-offline-round-path-audit.json").read_text())
                    a["native_source_log_records"] = 0
                    put("short-result-offline-round-path-audit.json", json.dumps(a))
                elif fault in ("hidden-control", "repeated-hidden-control"):
                    name = "short-result-offline-round"
                    source = (d/name).read_text()
                    marker = status2(HIDDEN_TOUCH)
                    put(name, source.replace(marker, "" if fault == "hidden-control" else marker*2))
                elif fault in ("seek", "arm", "early-arm", "repeated-arm", "out-of-order-arm",
                               "early-shown", "malformed-paired", "orphan-arm", "wrong-arm-code"):
                    name = "short-result-offline-round"
                    source = (d/name).read_text()
                    seek, arm = status2(MP4_SEEK), status2(HIDDEN_ARM)
                    if fault == "seek": source = source.replace(seek, "")
                    elif fault == "arm": source = source.replace(arm, "")
                    elif fault == "early-arm": source = source.replace(arm, arm.replace("3810", "3499"))
                    elif fault == "early-shown": source = source.replace(arm, arm.replace("550", "3500"))
                    elif fault == "repeated-arm": source = source.replace(arm, arm*2)
                    elif fault == "out-of-order-arm": source = source.replace(seek+arm, arm+seek)
                    elif fault == "malformed-paired": source = source.replace(arm, arm+status2("OFFLINE_HIDDEN_CONTROL_ARM truncated"))
                    elif fault == "orphan-arm": source = source.replace(arm, HIDDEN_ARM+"\n")
                    else: source = source.replace(arm, arm.replace("STATUS_CODE: 2", "STATUS_CODE: -2"))
                    put(name, source)
                elif fault in ("late-visual", "late-touch", "late-ts", "duplicate-result", "wrong-order-terminal"):
                    name = "short-result-offline-round"
                    source = (d/name).read_text()
                    result = "INSTRUMENTATION_RESULT: stream=PASS offline-cache-feed round SDK 21\n"
                    terminal = "INSTRUMENTATION_CODE: -1\n"
                    if fault.startswith("late-"):
                        line = {"late-visual": hidden_visual("round"), "late-touch": HIDDEN_TOUCH,
                                "late-ts": TS_SEEK}[fault]
                        source = source.replace(result, "").replace(status2(line), result + status2(line))
                    elif fault == "duplicate-result":
                        source = source.replace(result, result+result)
                    else:
                        source = source.replace(result+terminal, terminal+result)
                    put(name, source)
                elif fault in ("stale-visual", "occluded-visual", "missing-visual-png"):
                    target = d / "short-result-offline-round-controls-hidden-overlap.png"
                    if fault == "missing-visual-png":
                        target.unlink()
                    else:
                        target.write_bytes(hidden_fixture_png("stale" if fault == "stale-visual" else "occluded"))
                elif fault == "marker":
                    put("short-result-offline-round-path-audit.json", json.dumps(audit([READY, BEGIN, END, READY, BEGIN, END, DRAIN], "ok")))
                proc = subprocess.run(["bash", "-c", gate], env=env, cwd=ROOT, capture_output=True, timeout=10)
                combined = d / "short-result-api21-combined.json"
                if fault == "none":
                    self.assertEqual(proc.returncode, 0)
                    self.assertTrue(json.loads(combined.read_text())["both_strict"])
                else:
                    self.assertNotEqual(proc.returncode, 0)
                    self.assertFalse(combined.exists())

    def run_capture_stub(self, clear_fail=False, transient_clear=False):
        # Host-only synthetic reader, no real adb/device/account or log records.
        # Delay readiness and END (longer than the discarded fixed 0.2s sleep).
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            fake = directory / "adb"
            fake.write_text("#!" + sys.executable + "\n" + r"""import os, sys, time
from pathlib import Path
f = Path(os.environ["STUB_LOG"])
args = sys.argv[1:]
if args == ["logcat", "-c"]:
    if os.environ.get("STUB_CLEAR_FAIL") == "yes": sys.exit(1)
    if os.environ["STUB_TRANSIENT_CLEAR"] == "yes" and not f.with_suffix(".attempt").exists():
        f.with_suffix(".attempt").touch(); sys.exit(1)
    f.write_text("")
elif args == ["logcat", "-v", "brief"]:
    time.sleep(.4)
    with f.open() as src:
        while True:
            line = src.readline()
            if line:
                print(line, end="", flush=True)
            else:
                time.sleep(.03)
elif args[:6] == ["shell", "log", "-p", "i", "-t", "RBOfflineHarness"]:
    with f.open("a") as out: out.write(args[6] + " \n")
else:
    sys.exit(3)
""")
            fake.chmod(0o700)
            env = dict(os.environ, PATH=temp + os.pathsep + os.environ["PATH"], RUNNER_TEMP=temp,
                       STUB_TRANSIENT_CLEAR="yes" if transient_clear else "no",
                       STUB_LOG=str(directory / "log"), STUB_CLEAR_FAIL="yes" if clear_fail else "no")
            script = """set -euo pipefail
source scripts/ui/offline-feed-log-capture.sh
trap offline_log_cleanup EXIT
offline_log_start
raw="$OFFLINE_LOG_RAW"
if [[ "$STUB_CLEAR_FAIL" != yes ]]; then
    test "$OFFLINE_CAPTURE_STATUS" = ok
    grep -Fq "RB_OFFLINE_CAPTURE_READY:$OFFLINE_CAPTURE_ID" "$raw"
    printf 'RB_OFFLINE_PROOF_BEGIN\nijkmp_set_data_source(url="ijkmediadatasource:42")\n' >> "$STUB_LOG"
    (sleep 0.7; printf 'RB_OFFLINE_PROOF_END\n' >> "$STUB_LOG") &
fi
rc=0
offline_log_finish "$RUNNER_TEMP/receipt.json" || rc=$?
test ! -e "$raw"
test -z "$OFFLINE_LOG_PID"
exit "$rc"
"""
            run = subprocess.run(["bash", "-c", script], cwd=ROOT, env=env,
                                 capture_output=True, timeout=20)
            receipt = json.loads((directory / "receipt.json").read_text())
            return run.returncode, receipt

    def test_live_capture_waits_for_ready_and_delayed_end(self):
        code, evidence = self.run_capture_stub()
        self.assertEqual(code, 0)
        self.assertEqual(evidence["result"], "PASS")
        self.assertEqual(evidence["native_source_log_records"], 1)

    def test_transient_clear_still_requires_complete_live_receipt(self):
        code, evidence = self.run_capture_stub(transient_clear=True)
        self.assertEqual(code, 0)
        self.assertTrue(evidence["complete_window"])
        self.assertEqual(evidence["native_source_log_records"], 1)

    def test_failed_clear_never_claims_complete_capture(self):
        code, evidence = self.run_capture_stub(clear_fail=True)
        self.assertEqual(code, 1)
        self.assertEqual(evidence["capture_status"], "clear")
        self.assertFalse(evidence["complete_window"])


if __name__ == "__main__":
    unittest.main()

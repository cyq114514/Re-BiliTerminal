"""Exercise the actual (test-only) Java preference fixture; no Android/network/account."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
PKG = "com.RobinNotBad.BiliClient.ui"
SRC = ROOT / "app/src/androidTest/java" / PKG.replace(".", "/") / "SettingsUpgradeConsentFixture.java"
HARNESS = """package com.RobinNotBad.BiliClient.ui;
import java.util.*;
public class ConsentContract {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        Map<String, Boolean> expected = new HashMap<String, Boolean>();
        for (String k : new String[]{"crash_report_opt_in", "usage_stats_opt_in",
                "crash_report_enabled_v2", "usage_stats_enabled_v2"}) expected.put(k, false);
        for (String k : new String[]{"crash_report_opt_in_asked", "crash_report_notice_v2"})
            expected.put(k, true);
        check(expected.equals(SettingsUpgradeConsentFixture.declined()));
        check(SettingsUpgradeConsentFixture.isExplicitlyDeclined(expected));
        for (String k : expected.keySet()) {
            Map<String, Object> copy = new HashMap<String, Object>(expected);
            copy.remove(k); check(!SettingsUpgradeConsentFixture.isExplicitlyDeclined(copy));
            copy.put(k, !expected.get(k)); check(!SettingsUpgradeConsentFixture.isExplicitlyDeclined(copy));
            copy.put(k, expected.get(k).toString()); check(!SettingsUpgradeConsentFixture.isExplicitlyDeclined(copy));
        }
    }
}
"""


class SettingsUpgradeConsentTest(unittest.TestCase):
    def test_exact_decline_not_missing_enabled_or_string(self):
        with tempfile.TemporaryDirectory() as tmp:
            harness = Path(tmp) / "ConsentContract.java"
            harness.write_text(HARNESS)
            javac = shutil.which("javac")
            compiler = [javac] if javac else ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compiler + ["-d", tmp, str(SRC), str(harness)], check=True, timeout=30)
            subprocess.run(["java", "-cp", tmp, PKG + ".ConsentContract"], check=True, timeout=10)

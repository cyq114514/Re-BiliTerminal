"""Source integrity guard for the one owned reset-draft Back operation.

No Android device or window is simulated here. The mandatory device method must
still actually witness the dialog and return, and the original JUnit gate rules apply.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"


class SettingsHomeResetBackContract(unittest.TestCase):
    def test_back_cannot_follow_only_the_retiring_reset_click(self):
        source = (UI / "SettingsHomeLayoutContract.java").read_text(encoding="utf-8")
        editor = (ROOT / "app/src/main/java/com/RobinNotBad/BiliClient/activity/settings/SettingsHomeLayoutEditor.java").read_text(encoding="utf-8")
        # The real app creates a separate staged dialog with a Save item only
        # after the draft differs from its original order.
        self.assertIn("if (draft.encode().equals(initial)) return;", editor)
        self.assertIn('options.add("保存排列",', editor)
        self.assertIn('draft = new SettingsHomeOrder(defaults, "");\n                home();', editor)

        def guarded_transition(body):
            reset = body.index('window = pick(inst, home, -1, "恢复默认排列");')
            terminal = body.index('awaitHomeAfterResetBack(inst, home);', reset)
            transition = body[reset:terminal]
            self.assertIn("cancelResetDraftWithBack(inst, home, window, prefs, savedLayout);", transition)
            self.assertNotIn("sendKeyDownUpSync", transition)
            self.assertIn("savedLayout.equals(prefs.getString(KEY, null))", transition)
            return terminal

        terminal = guarded_transition(source)
        # The old immediate key path, even with the same original post-Back
        # assertion, cannot satisfy the new source integrity guard.
        unguarded = source.replace("cancelResetDraftWithBack(inst, home, window, prefs, savedLayout);",
                                   "inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);", 1)
        with self.assertRaises(AssertionError):
            guarded_transition(unguarded)
        self.assertIn("assertOrder(inst, home, true);", source[terminal:])
        self.assertIn('check(savedLayout.equals(prefs.getString(KEY, null)), "Back must preserve saved layout");',
                      source[terminal:])
        # Same exact observer and original seven-second deadline. No direct
        # dismiss, retry, fake layout mutation or programmatic Back fallback.
        self.assertIn("private static void awaitHomeAfterResetBack(Instrumentation inst, Activity home) throws Exception {\n"
                      "        PlayerMoreSortTouch.ownedWindow(inst, home);\n    }", source)
        old = (UI / "PlayerMoreSortTouch.java").read_text(encoding="utf-8")
        self.assertIn('},7000,"no two same-window focused application observations");', old)
        self.assertIn('dialogAction(inst, owner, retiringWindow, "保存排列", prefs, savedLayout);', source)
        self.assertIn("root.getWindowId() == previousWindow) continue;", source)
        self.assertIn("hardwareBack && !focusedApplication(root, current)", source)
        self.assertIn("lastTargetPoll == poll - 1", source)
        self.assertIn("now.isVisibleToUser() && focusedApplication(now, current)", source)
        self.assertIn("window.isActive() && window.isFocused()", source)
        self.assertIn("AccessibilityWindowInfo.TYPE_APPLICATION", source)
        self.assertNotIn(".dismiss()", source)
        self.assertNotIn(".onBackPressed()", source)
        self.assertEqual(2, len(re.findall(r"inst\.sendKeyDownUpSync\(android\.view\.KeyEvent\.KEYCODE_BACK\);", source)))
        # One key remains the earlier move-route return; only the gated branch
        # of dialogAction may inject the reset cancellation.
        branch = re.search(r"if \(hardwareBack\) \{\s+check\(savedLayout\.equals\(backPrefs.*?\n\s+inst\.sendKeyDownUpSync\(android\.view\.KeyEvent\.KEYCODE_BACK\);",
                           source, re.S)
        self.assertIsNotNone(branch)
        self.assertIn("!owner.hasWindowFocus()", branch.group(0))


if __name__ == "__main__":
    unittest.main()

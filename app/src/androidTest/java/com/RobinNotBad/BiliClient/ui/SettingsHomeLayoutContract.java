package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingSearchActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

/** Real Standard settings search, dialog touch, moved page navigation and reset on the disposable guest. */
final class SettingsHomeLayoutContract {
    private static final String TITLE = "自定义设置首页";
    private static final String KEY = SharedPreferencesUtil.SETTINGS_HOME_LAYOUT;

    static void run(Instrumentation inst) throws Exception {
        Context context = inst.getTargetContext();
        check(BuildConfig.DEBUG && "com.RobinNotBad.BiliClient.re.test".equals(context.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)),
                "disposable debug emulator only");
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        check(prefs.getLong("mid", 0L) == 0 && prefs.getString("cookies", "").isEmpty(), "signed-out fixture only");
        String previous = prefs.getString(KEY, null);
        check(prefs.edit().remove(KEY).commit(), "seed original home");
        Activity home = null;
        Activity player = null;
        PlayerMoreSortTouch.Capture capture =
                (a, stage, frame) -> PlayerMoreSortTouch.save(inst, "settings-home-" + stage, false, frame);
        Instrumentation.ActivityMonitor homeMonitor = inst.addMonitor(SettingMainActivity.class.getName(), null, false);
        Instrumentation.ActivityMonitor playerMonitor = inst.addMonitor(SettingTerminalPlayerActivity.class.getName(), null, false);
        ActivityScenario<SettingSearchActivity> scenario = null;
        try {
            scenario = ActivityScenario.launch(SettingSearchActivity.class);
            AtomicReference<SettingSearchActivity> search = new AtomicReference<>();
            scenario.onActivity(a -> {
                search.set(a);
                EditText input = a.findViewById(R.id.searchInput);
                input.setText(TITLE); // deterministic non-secret search text; selection below is physical touch
                input.clearFocus();
                ((InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(input.getWindowToken(), 0);
            });
            // The input deliberately still contains exactly TITLE. An unrestricted text
            // search returns the EditText before the visible RecyclerView result.
            // This witnesses the old ambiguity, rather than avoiding it with a shorter query.
            verifySearchTarget(inst, search.get());
            PlayerMoreSortTouch.tapScopedLabel(inst, search.get(), R.id.recyclerView, R.id.resultTitle,
                    TITLE, capture, "search-entry");
            home = inst.waitForMonitorWithTimeout(homeMonitor, 10000);
            check(home != null && home.getClass() == SettingMainActivity.class, "actual search route");
            int window = -1;
            window = pick(inst, home, window, "播放与音频");
            window = pick(inst, home, window, "音量与音频");
            window = pick(inst, home, window, "移动到其他分类");
            window = pick(inst, home, window, "外观与交互");
            check(!prefs.contains(KEY), "draft must not write layout");
            pick(inst, home, window, "保存排列");
            PlayerMoreSortTouch.ownedWindow(inst, home);
            check(prefs.contains(KEY), "real save must persist layout");
            String savedLayout = prefs.getString(KEY, null);
            check(savedLayout != null, "persisted layout witness");
            assertOrder(inst, home, true);

            PlayerMoreSortTouch.tapLabel(inst, home, "音量与音频", capture, "moved-audio");
            player = inst.waitForMonitorWithTimeout(playerMonitor, 10000);
            check(player != null && "音量与音频".equals(player.getIntent().getStringExtra("settings_group")),
                    "the moved original card must still open the original audio group");
            PlayerMoreSortTouch.ownedWindow(inst, player);
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            PlayerMoreSortTouch.ownedWindow(inst, home);

            // Subscribe before opening the editor and keep reporting through the final restore.
            // The observer is not itself window ownership and is never toggled after Back to
            // manufacture a favorable sample. Reuse the existing scoped subscription.
            try (HiwearWindowObserver ignored = HiwearWindowObserver.open(inst.getUiAutomation())) {
                // The reset click returns the retiring dialog ID, not proof of the new draft.
                PlayerMoreSortTouch.tapLabel(inst, home, TITLE, capture, "fixed-editor");
                window = pick(inst, home, -1, "恢复默认排列");
                check(savedLayout.equals(prefs.getString(KEY, null)), "reset is only a draft");
                cancelResetDraftWithBack(inst, home, window, prefs, savedLayout);
                awaitHomeAfterResetBack(inst, home);
                assertOrder(inst, home, true);
                check(savedLayout.equals(prefs.getString(KEY, null)), "Back must preserve saved layout");

                PlayerMoreSortTouch.tapLabel(inst, home, TITLE, null, null);
                window = pick(inst, home, -1, "恢复默认排列");
                pick(inst, home, window, "保存排列");
                PlayerMoreSortTouch.ownedWindow(inst, home);
                check(!prefs.contains(KEY), "explicit reset save removes only order");
                assertOrder(inst, home, false);
            }
        } finally {
            inst.removeMonitor(homeMonitor);
            inst.removeMonitor(playerMonitor);
            Activity ownedHome = home, ownedPlayer = player;
            try {
                inst.runOnMainSync(() -> {
                    if (ownedPlayer != null && !ownedPlayer.isDestroyed()) ownedPlayer.finish();
                    if (ownedHome != null && !ownedHome.isDestroyed()) ownedHome.finish();
                    SharedPreferences.Editor restore = prefs.edit();
                    if (previous == null) restore.remove(KEY); else restore.putString(KEY, previous);
                    check(restore.commit(), "restore layout fixture");
                });
            } finally {
                if (scenario != null) scenario.close();
            }
        }
    }

    private static void verifySearchTarget(Instrumentation inst, Activity search) throws Exception {
        PlayerMoreSortTouch.await(() -> {
            AtomicBoolean ready = new AtomicBoolean();
            inst.runOnMainSync(() -> {
                EditText field = search.findViewById(R.id.searchInput);
                RecyclerView list = search.findViewById(R.id.recyclerView);
                if (list == null || list.getAdapter() == null || list.isComputingLayout()
                        || list.hasPendingAdapterUpdates()) return;
                check(field != null && field.isShown() && TITLE.contentEquals(field.getText()),
                        "synthetic same-text input witness");
                check(list.getAdapter().getItemCount() == 1, "one real editor search result expected");
                View result = PlayerMoreSortTouch.findText(list, R.id.resultTitle, TITLE);
                if (result == null) return; // await real attached row layout
                check(PlayerMoreSortTouch.findText(search.findViewById(android.R.id.content), TITLE) == field,
                        "unscoped selection must witness the original wrong input target");
                check(result instanceof TextView && result != field && !(result instanceof EditText)
                        && result.isShown(), "scoped selection must resolve the separate actual result label");
                ready.set(true);
            });
            return ready.get();
        },5000,"real same-text search target witness unavailable");
    }

    private static void assertOrder(Instrumentation inst, Activity owner, boolean moved) {
        inst.runOnMainSync(() -> {
            LinearLayout rows = owner.findViewById(R.id.settingsHomeRows);
            int boundary = moved ? R.id.homeGroupAccount : R.id.homeGroupAppearance;
            check(rows.indexOfChild(owner.findViewById(R.id.audioSetting))
                    == rows.indexOfChild(owner.findViewById(boundary)) - 1, "actual card order");
            check(rows.indexOfChild(owner.findViewById(R.id.searchSetting)) == 0
                    && rows.indexOfChild(owner.findViewById(R.id.editSettingsHome)) == rows.getChildCount() - 1,
                    "fixed entries");
            check(owner.findViewById(R.id.login_cookie).getVisibility() == View.GONE, "account gate");
        });
    }

    // Separate diagnostic callsite; retain the original exact same-window observation and deadline.
    private static void awaitHomeAfterResetBack(Instrumentation inst, Activity home) throws Exception {
        PlayerMoreSortTouch.ownedWindow(inst, home);
    }

    private static void cancelResetDraftWithBack(Instrumentation inst, Activity owner, int retiringWindow,
                                                  SharedPreferences prefs, String savedLayout) {
        // "保存排列" is absent in an untouched editor, and appears only after the reset was
        // staged. Never send Back to an old dialog, obscured dialog or the Settings page.
        check(retiringWindow >= 0 && savedLayout != null, "reset source witness");
        dialogAction(inst, owner, retiringWindow, "保存排列", prefs, savedLayout);
    }

    /** Scroll only the exact active app dialog list. Its Cancel may be offscreen in compact mode. */
    private static int pick(Instrumentation inst, Activity owner, int previousWindow, String label) {
        return dialogAction(inst, owner, previousWindow, label, null, null);
    }

    private static int dialogAction(Instrumentation inst, Activity owner, int previousWindow, String label,
                                     SharedPreferences backPrefs, String savedLayout) {
        boolean hardwareBack = backPrefs != null;
        String pkg = owner.getPackageName();
        Rect last = null;
        int lastWindow = -1, settled = 0, poll = 0, lastTargetPoll = -1;
        long end = SystemClock.uptimeMillis() + 16000;
        do {
            SystemClock.sleep(180);
            poll++;
            if (owner.hasWindowFocus() || owner.isFinishing() || owner.isDestroyed()) continue;
            AccessibilityNodeInfo root = inst.getUiAutomation().getRootInActiveWindow();
            if (root == null) continue;
            try {
                if (!root.refresh() || !root.isVisibleToUser() || !samePackage(root, pkg)
                        || root.getWindowId() == previousWindow) continue;
                int current = root.getWindowId();
                if (hardwareBack && !focusedApplication(root, current)) continue;
                List<AccessibilityNodeInfo> lists = root.findAccessibilityNodeInfosByViewId(pkg + ":id/dialog_list");
                try {
                    if (lists.size() != 1) continue;
                    AccessibilityNodeInfo list = lists.get(0);
                    if (!list.refresh() || !list.isVisibleToUser() || list.getWindowId() != current) continue;
                    Rect clip = new Rect();
                    list.getBoundsInScreen(clip);
                    Rect rootClip = new Rect(); root.getBoundsInScreen(rootClip);
                    if (!clip.intersect(rootClip)) continue;
                    Rect target = null;
                    for (AccessibilityNodeInfo node : list.findAccessibilityNodeInfosByViewId(pkg + ":id/choice_text")) {
                        try {
                            if (!node.refresh() || !samePackage(node, pkg)) continue;
                            Rect bounds = new Rect(); node.getBoundsInScreen(bounds);
                            if (label.contentEquals(node.getText() == null ? "" : node.getText())
                                    && node.getWindowId() == current && node.isVisibleToUser()
                                    && bounds.intersect(clip) && bounds.width() >= 12 && bounds.height() >= 12
                                    && OfflineFeedDeviceEvidence.inside(owner, bounds.centerX(), bounds.centerY())) {
                                check(target == null, "ambiguous dialog action: " + label);
                                target = bounds;
                            }
                        } finally { node.recycle(); }
                    }
                    if (target != null) {
                        if (current == lastWindow && target.equals(last)
                                && (!hardwareBack || lastTargetPoll == poll - 1)) settled++;
                        else settled = 1;
                        last = target; lastWindow = current;
                        lastTargetPoll = poll;
                        if (settled < 2) continue;
                        // The exact dialog still owns the visible coordinate immediately before real touch.
                        AccessibilityNodeInfo now = inst.getUiAutomation().getRootInActiveWindow();
                        if (now == null) continue;
                        boolean same;
                        try {
                            same = now.refresh() && current == now.getWindowId() && samePackage(now, pkg)
                                    && (!hardwareBack || (now.isVisibleToUser() && focusedApplication(now, current)));
                        } finally { now.recycle(); }
                        if (!same) continue;
                        if (hardwareBack) {
                            check(savedLayout.equals(backPrefs.getString(KEY, null)), "reset draft must not persist");
                            check(!owner.hasWindowFocus() && !owner.isFinishing() && !owner.isDestroyed(),
                                    "reset draft lost owner before hardware Back");
                            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
                        } else {
                            check(UiDevice.getInstance(inst).click(target.centerX(), target.centerY()), "real dialog touch");
                        }
                        return current;
                    }
                    last = null; settled = 0;
                    // Each editor action opens a fresh dialog at the start. Traverse forward only,
                    // using the list's real accessibility scroll action, not a test-side position jump.
                    if (list.isScrollable()) list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                } finally { for (AccessibilityNodeInfo list : lists) list.recycle(); }
            } finally { root.recycle(); }
        } while (SystemClock.uptimeMillis() < end);
        if (hardwareBack) throw new AssertionError("new focused reset draft not confirmed before Back");
        throw new AssertionError("owned editor action not reachable: " + label);
    }

    private static boolean focusedApplication(AccessibilityNodeInfo node, int expected) {
        AccessibilityWindowInfo window = node.getWindow();
        if (window == null) return false;
        try {
            return window.getId() == expected && window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                    && window.isActive() && window.isFocused();
        } finally { window.recycle(); }
    }

    private static boolean samePackage(AccessibilityNodeInfo node, String pkg) {
        CharSequence name = node.getPackageName();
        return name != null && pkg.contentEquals(name);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}

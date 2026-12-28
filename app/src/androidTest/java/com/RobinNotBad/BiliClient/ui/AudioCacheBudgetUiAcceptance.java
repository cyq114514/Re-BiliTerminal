package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.util.Xml;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.DownloadStorageSettingsActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Real compact setting row, physical choice touch, cancel and disk persistence. */
public final class AudioCacheBudgetUiAcceptance {
    private static final String KEY = SharedPreferencesUtil.CACHE_AUDIO_LIMIT;
    private static final String NAME = "音频缓存上限";
    private static final String DEFAULT = "80MB";
    private final Instrumentation inst;
    private final Context target;
    private final SharedPreferences prefs;
    private final boolean round;
    private final String stem;

    private AudioCacheBudgetUiAcceptance(Instrumentation inst, boolean round) {
        this.inst = inst;
        target = inst.getTargetContext();
        prefs = target.getSharedPreferences("default", Context.MODE_PRIVATE);
        this.round = round;
        stem = "audio-budget-" + (round ? "round" : "square");
    }

    /** Leaves the actual UI-selected 16MB value for the isolated functional fixture. */
    public static void run(Instrumentation inst, boolean round) throws Exception {
        new AudioCacheBudgetUiAcceptance(inst, round).run();
    }

    private void run() throws Exception {
        require("com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)),
                "disposable debug emulator required");
        require(prefs == SharedPreferencesUtil.getSharedPreferences() && prefs.getLong("mid", 0) == 0,
                "actual signed-out preference owner required");
        require(!prefs.contains(KEY), "fixture budget must initially be absent");
        Object previousImage = prefs.getAll().get("cache_image_limit_index");
        String[] keys = {"dpi", ScreenProfile.KEY_ROUND_ENABLED, ScreenProfile.KEY_MODE, "ui_landscape",
                "save_path_video", "save_path_pictures"};
        Map<String, Object> previous = new HashMap<>();
        for (String key : keys) previous.put(key, prefs.getAll().get(key));
        boolean previousForce = BiliTerminal.DPI_FORCE_CHANGE;
        float scale = round ? 1.8f : 1f;
        File noDownloads = new File(target.getCacheDir(), "audio-budget-unused-downloads-" + System.nanoTime());
        Activity child = null;
        android.accessibilityservice.AccessibilityServiceInfo observer = inst.getUiAutomation().getServiceInfo();
        require(observer != null, "accessibility observer unavailable");
        int originalFlags = observer.flags;
        observer.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        if (Build.VERSION.SDK_INT == 19)
            observer.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        if (Build.VERSION.SDK_INT >= 21)
            observer.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        inst.getUiAutomation().setServiceInfo(observer);
        PlayerMoreSortTouch.Pages pages = new PlayerMoreSortTouch.Pages(inst);
        Throwable primary = null;
        try {
            inst.runOnMainSync(() -> {
                require(prefs.edit().putFloat("dpi", scale)
                        .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, round)
                        .putString(ScreenProfile.KEY_MODE, round ? ScreenProfile.MODE_NAME_ROUND : ScreenProfile.MODE_NAME_SQUARE)
                        .putBoolean("ui_landscape", false)
                        .putString("save_path_video", new File(noDownloads, "video").getPath())
                        .putString("save_path_pictures", new File(noDownloads, "pictures").getPath()).commit(),
                        "audio budget UI fixture layout");
                BiliTerminal.DPI_FORCE_CHANGE = true;
            });
            Activity parent = inst.startActivitySync(new Intent(target, SettingMainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            require(pages.await(inst, SettingMainActivity.class, null) == parent, "actual settings parent");
            int before = pages.createdCount(DownloadStorageSettingsActivity.class);
            PlayerMoreSortTouch.tapLabel(inst, parent, "下载与存储", null, null);
            child = pages.await(inst, DownloadStorageSettingsActivity.class, null);
            require(pages.createdCount(DownloadStorageSettingsActivity.class) == before + 1, "settings route opened more than once");
            require(ScreenProfile.current(child).roundUi == round, "logical shape mismatch");
            android.util.DisplayMetrics m = new android.util.DisplayMetrics();
            child.getWindowManager().getDefaultDisplay().getRealMetrics(m);
            require(m.widthPixels == 240 && m.heightPixels == 240 && m.densityDpi == 160
                    && child.getResources().getDisplayMetrics().densityDpi == Math.round(160f * scale),
                    "actual compact screen/density mismatch");

            int dialog = open(child, pages, DEFAULT, "initial");
            awaitDisk(null);
            select(child, pages, dialog, DEFAULT, "80");
            awaitDisk(4);
            require(pages.await(inst, DownloadStorageSettingsActivity.class, null) == child, "explicit80 selection returned wrong page");

            dialog = open(child, pages, DEFAULT, null);
            select(child, pages, dialog, "16MB", "16");
            awaitDisk(1);
            require(pages.await(inst, DownloadStorageSettingsActivity.class, null) == child, "16MB selection returned wrong page");

            dialog = open(child, pages, "16MB", "selected");
            SettingsAcceptance choice = new SettingsAcceptance(inst);
            int min = Math.max(12, Math.round(12f * child.getResources().getDisplayMetrics().density));
            Rect reachable = ownedChoiceOrEvidence(child, pages, dialog, choice, "32MB", min);
            require(OfflineFeedDeviceEvidence.inside(child, reachable.centerX(), reachable.centerY()), "cancel fixture choice outside screen");
            verifyDialog(child, pages, dialog);
            save("cancel", inst.getUiAutomation().takeScreenshot(), true);
            verifyDialog(child, pages, dialog);
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            require(pages.await(inst, DownloadStorageSettingsActivity.class, null) == child, "cancel did not return to exact page");
            awaitDisk(1);
            requireCurrent(child, "16MB");
            require(Objects.equals(previousImage, prefs.getAll().get("cache_image_limit_index")), "audio choice changed image budget");
            PlayerMoreSortTouch.ownedWindow(inst, child);
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            require(pages.await(inst, SettingMainActivity.class, null) == parent, "actual Back did not return to parent");
            awaitDisk(1);
            android.util.Log.i("AU-QA", "PASS AUDIO-CACHE-BUDGET-UI api=" + Build.VERSION.SDK_INT
                    + " shape=" + (round ? "round" : "square")
                    + " scale=" + (round ? 180 : 100)
                    + " defaultAbsent=true explicit80=true stored16=true canceled=true disk=true back=true isolated=true");
        } catch (Exception | Error failed) {
            primary = failed;
            throw failed;
        } finally {
            // Finish only the fixture pages, restore only their layout/path preferences.
            try {
                Activity active = child == null ? pages.resumed.get() : child;
                if (active instanceof DownloadStorageSettingsActivity) {
                    inst.runOnMainSync(() -> { if (!active.isDestroyed() && !active.isFinishing()) active.finish(); });
                    PlayerMoreSortTouch.await(() -> {
                        boolean[] done = {false};
                        inst.runOnMainSync(() -> done[0] = active.isDestroyed()
                                && !active.getWindow().getDecorView().isAttachedToWindow());
                        return done[0];
                    }, 7000, "fixture child did not close");
                }
                pages.close();
            } catch (Exception | Error cleanup) {
                if (primary == null) throw cleanup;
                primary.addSuppressed(cleanup);
            } finally {
                try {
                    observer.flags = originalFlags;
                    inst.getUiAutomation().setServiceInfo(observer);
                    require(inst.getUiAutomation().getServiceInfo().flags == originalFlags,
                            "restore original accessibility flags");
                } finally {
                    inst.runOnMainSync(() -> {
                        SharedPreferences.Editor edit = prefs.edit();
                        for (String key : keys) restore(edit, key, previous.get(key));
                        require(edit.commit(), "restore audio budget UI fixture preferences");
                        try {
                            BiliTerminal.DPI_FORCE_CHANGE = true;
                            BiliTerminal.getFitDisplayContext(target);
                        } finally { BiliTerminal.DPI_FORCE_CHANGE = previousForce; }
                    });
                }
            }
        }
    }

    private int open(Activity child, PlayerMoreSortTouch.Pages pages, String current, String stage) throws Exception {
        int host = PlayerMoreSortTouch.ownedWindow(inst, child);
        String expectedStage = stage == null ? "check" : stage;
        PlayerMoreSortTouch.tapLabel(inst, child, NAME, (activity, label, frame) -> {
            if (!expectedStage.equals(label)) return;
            requireCurrent(activity, current);
            if (stage != null) save(stage, frame, false);
        }, expectedStage);
        final int[] dialog = {-1};
        PlayerMoreSortTouch.await(() -> {
            if (!childAttached(child, pages)) return false;
            AccessibilityNodeInfo root = inst.getUiAutomation().getRootInActiveWindow();
            if (root == null) return false;
            try {
                if (!root.refresh() || !root.isVisibleToUser() || root.getWindowId() < 0
                        || root.getWindowId() == host || !target.getPackageName().contentEquals(
                        root.getPackageName() == null ? "" : root.getPackageName())
                        || !exactText(root, NAME, true) || !exactText(root, "取消", false)) return false;
                dialog[0] = root.getWindowId();
                return true;
            } finally { root.recycle(); }
        }, 7000, "exact titled audio budget dialog never became active");
        return dialog[0];
    }

    private void select(Activity child, PlayerMoreSortTouch.Pages pages, int dialog, String label,
                        String frame) throws Exception {
        verifyDialog(child, pages, dialog);
        int min = Math.max(12, Math.round(12f * child.getResources().getDisplayMetrics().density));
        SettingsAcceptance choice = new SettingsAcceptance(inst);
        Rect targetRect = ownedChoiceOrEvidence(child, pages, dialog, choice, label, min);
        require(OfflineFeedDeviceEvidence.inside(child, targetRect.centerX(), targetRect.centerY()),
                "audio budget choice outside actual screen");
        verifyDialog(child, pages, dialog);
        save(frame, inst.getUiAutomation().takeScreenshot(), true);
        verifyDialog(child, pages, dialog);
        if (Build.VERSION.SDK_INT >= 21)
            Windows21.requirePath(inst, dialog, targetRect.centerX(), targetRect.centerY());
        long down = SystemClock.uptimeMillis();
        OfflineFeedDeviceEvidence.pointer(inst, down, MotionEvent.ACTION_DOWN, targetRect.centerX(), targetRect.centerY());
        OfflineFeedDeviceEvidence.pointer(inst, down, MotionEvent.ACTION_UP, targetRect.centerX(), targetRect.centerY());
        inst.waitForIdleSync();
    }

    /** On failure keep a real screenshot only while the same synthetic dialog
     * is still visibly owned both before and after capture. The original
     * assertion is never converted into a successful receipt.
     */
    private Rect ownedChoiceOrEvidence(Activity child, PlayerMoreSortTouch.Pages pages, int dialog,
                                       SettingsAcceptance choice, String label, int min) throws Exception {
        try {
            return choice.awaitOwnedChoice(label, dialog, min);
        } catch (RuntimeException | AssertionError failed) {
            Bitmap frame = null;
            try {
                verifyDialog(child, pages, dialog);
                if (Build.VERSION.SDK_INT >= 21) Windows21.requireDialogFrame(inst, dialog);
                frame = inst.getUiAutomation().takeScreenshot();
                verifyDialog(child, pages, dialog);
                if (Build.VERSION.SDK_INT >= 21) Windows21.requireDialogFrame(inst, dialog);
                save("dialog-failure", frame, false);
                android.util.Log.i("AU-QA", "AUDIO_BUDGET_DIALOG_FAILURE_FRAME owner=" + dialog
                        + " label=" + label + " actualCompositor=true");
            } catch (Exception | AssertionError noVerifiedFrame) {
                // Do not export an ambiguous/system-window screenshot or hide the original fail.
                android.util.Log.i("AU-QA", "AUDIO_BUDGET_DIALOG_FAILURE_FRAME unavailable sameOwnerUnverified");
                failed.addSuppressed(noVerifiedFrame);
            } finally {
                if (frame != null) frame.recycle();
            }
            throw failed;
        }
    }

    private void verifyDialog(Activity child, PlayerMoreSortTouch.Pages pages, int dialog) throws Exception {
        require(childAttached(child, pages), "audio budget dialog lost its actual activity owner");
        AccessibilityNodeInfo root = inst.getUiAutomation().getRootInActiveWindow();
        require(root != null, "audio budget dialog has no active root");
        try {
            require(root.refresh() && root.isVisibleToUser() && root.getWindowId() == dialog
                    && target.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())
                    && exactText(root, "取消", false), "audio budget dialog identity/visibility changed");
        } finally { root.recycle(); }
    }

    // API 19 does not expose the interactive window list. Its exact active root
    // and Activity identity are still required; modern profiles additionally
    // reject an ambiguous/higher window intersecting the actual touch point.
    @android.annotation.TargetApi(21)
    private static final class Windows21 {
        static void requireDialogFrame(Instrumentation inst, int dialog) {
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows = inst.getUiAutomation().getWindows();
            require(windows != null, "audio setting dialog frame windows unavailable");
            try {
                int ownerLayer = Integer.MIN_VALUE, ownerCount = 0;
                Rect ownerBounds = new Rect(), bounds = new Rect();
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                    if (w.getId() != dialog) continue;
                    w.getBoundsInScreen(ownerBounds);
                    require(w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                            && w.isActive() && w.isFocused() && !ownerBounds.isEmpty(),
                            "actual audio setting frame dialog is not active/focused/visible");
                    ownerCount++;
                    ownerLayer = w.getLayer();
                }
                require(ownerCount == 1, "actual audio setting frame dialog absent or ambiguous");
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                    if (w.getId() == dialog || w.getLayer() < ownerLayer) continue;
                    w.getBoundsInScreen(bounds);
                    require(!bounds.isEmpty() && !Rect.intersects(bounds, ownerBounds),
                            "audio setting frame overlaps higher/ambiguous window");
                }
            } finally {
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) w.recycle();
            }
        }

        static void requirePath(Instrumentation inst, int dialog, int x, int y) {
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows = inst.getUiAutomation().getWindows();
            require(windows != null, "audio setting dialog window list unavailable");
            try {
                int ownerLayer = Integer.MIN_VALUE, ownerCount = 0;
                Rect bounds = new Rect();
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                    if (w.getId() != dialog) continue;
                    w.getBoundsInScreen(bounds);
                    require(w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                            && w.isActive() && w.isFocused() && bounds.contains(x, y),
                            "actual audio setting touch outside active dialog");
                    ownerLayer = w.getLayer();
                    ownerCount++;
                }
                require(ownerCount == 1, "actual audio setting dialog absent or ambiguous");
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                    if (w.getId() == dialog || w.getLayer() < ownerLayer) continue;
                    w.getBoundsInScreen(bounds);
                    require(!bounds.isEmpty() && !bounds.contains(x, y),
                            "audio setting choice overlaps higher/ambiguous window");
                }
            } finally {
                for (android.view.accessibility.AccessibilityWindowInfo w : windows) w.recycle();
            }
        }
    }

    private boolean childAttached(Activity child, PlayerMoreSortTouch.Pages pages) {
        boolean[] ok = {false};
        inst.runOnMainSync(() -> ok[0] = pages.resumed.get() == child && !child.isFinishing()
                && !child.isDestroyed() && child.getWindow().getDecorView().isAttachedToWindow()
                && !child.hasWindowFocus());
        return ok[0];
    }

    private static boolean exactText(AccessibilityNodeInfo root, String label, boolean mustBeVisible) {
        boolean found = false;
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(label)) {
            if ((!mustBeVisible || node.isVisibleToUser())
                    && label.contentEquals(node.getText() == null ? "" : node.getText())) found = true;
            node.recycle();
        }
        return found;
    }

    private void requireCurrent(Activity activity, String expected) throws Exception {
        PlayerMoreSortTouch.await(() -> {
            boolean[] ok = {false};
            inst.runOnMainSync(() -> {
                View title = findTitle(activity.findViewById(android.R.id.content));
                for (View cursor = title; cursor != null;) {
                    View desc = cursor.findViewById(R.id.setting_open_desc);
                    if (desc instanceof TextView) {
                        ok[0] = ((TextView) desc).getText().toString().startsWith("当前：" + expected + "\n");
                        return;
                    }
                    ViewParent parent = cursor.getParent();
                    cursor = parent instanceof View ? (View) parent : null;
                }
            });
            return ok[0];
        }, 7000, "actual attached budget row did not show " + expected);
    }

    private static View findTitle(View root) {
        if (root instanceof TextView && root.getId() == R.id.setting_open_name
                && NAME.contentEquals(((TextView) root).getText())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = findTitle(group.getChildAt(i));
                if (result != null) return result;
            }
        }
        return null;
    }

    private void awaitDisk(Integer expected) throws Exception {
        File file = new File(target.getApplicationInfo().dataDir, "shared_prefs/default.xml");
        long deadline = SystemClock.uptimeMillis() + 6000;
        do {
            try (FileInputStream input = new FileInputStream(file)) {
                XmlPullParser xml = Xml.newPullParser();
                xml.setInput(input, null);
                Integer found = null;
                int count = 0;
                for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
                    if (event != XmlPullParser.START_TAG || !KEY.equals(xml.getAttributeValue(null, "name"))) continue;
                    count++;
                    if ("int".equals(xml.getName())) found = Integer.valueOf(xml.getAttributeValue(null, "value"));
                }
                if (expected == null ? count == 0 && !prefs.contains(KEY)
                        : count == 1 && expected.equals(found) && prefs.getInt(KEY, -1) == expected) return;
            } catch (java.io.IOException | org.xmlpull.v1.XmlPullParserException unavailable) {
                // Atomic settings-file writes may briefly replace the file.
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("actual audio budget preference did not reach disk");
    }

    private void save(String stage, Bitmap frame, boolean recycle) throws Exception {
        require(frame != null && frame.getWidth() == 240 && frame.getHeight() == 240, "actual compact budget screenshot missing");
        try (FileOutputStream raw = new FileOutputStream(new File(target.getFilesDir(), stem + "-" + stage + ".b64"));
             android.util.Base64OutputStream out = new android.util.Base64OutputStream(raw, android.util.Base64.NO_WRAP)) {
            require(frame.compress(Bitmap.CompressFormat.PNG, 100, out), "save actual frame");
        } finally { if (recycle) frame.recycle(); }
    }

    private static void restore(SharedPreferences.Editor edit, String key, Object value) {
        if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
        else if (value instanceof String) edit.putString(key, (String) value);
        else if (value instanceof Float) edit.putFloat(key, (Float) value);
        else if (value instanceof Integer) edit.putInt(key, (Integer) value);
        else if (value instanceof Long) edit.putLong(key, (Long) value);
        else edit.remove(key);
    }

    private static void require(boolean value, String detail) {
        if (!value) throw new AssertionError(detail);
    }
}

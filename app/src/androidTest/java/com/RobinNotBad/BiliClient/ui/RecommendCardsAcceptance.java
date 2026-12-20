package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.RecommendSearchSettingsActivity;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.RecommendationLayout;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** Offline: navigation/settings/RecyclerView are real; only video data are fixtures. */
final class RecommendCardsAcceptance {
    final Instrumentation i;
    final Context target;
    RecommendCardsAcceptance(Instrumentation i) { this.i = i; target = i.getTargetContext(); }
    static void require(boolean condition, String reason) { if (!condition) throw new AssertionError(reason); }

    // Fixed component/window information from the disposable AVD only. A post-mortem
    // dumpsys would show the launcher after instrumentation exits, hiding the cause.
    private String activeWindow() {
        android.view.accessibility.AccessibilityNodeInfo root = i.getUiAutomation().getRootInActiveWindow();
        String owner = "none";
        if (root != null) {
            owner = root.getPackageName() + "/" + root.getClassName();
            for (String text : new String[]{"Detected problems with API compatibility", "This app was built for an older version of Android",
                    "Allow", "Start", "取消", "推荐页卡片布局", "双列卡片"}) {
                if (!root.findAccessibilityNodeInfosByText(text).isEmpty()) owner += " [" + text + "]";
            }
            root.recycle();
        }
        return owner + (Build.VERSION.SDK_INT >= 21 ? SettingsAcceptance.Focus21.components(i) : "");
    }

    // Main-thread AssertionError must reach the test runner, not terminate the target process
    // and replace the failing condition with an uninformative "Process crashed".
    private void ui(Runnable check) {
        final Throwable[] error = {null};
        i.runOnMainSync(() -> {
            try { check.run(); } catch (Throwable t) { error[0] = t; }
        });
        if (error[0] != null) throw new AssertionError("recommendation fixture UI", error[0]);
    }

    private void stage(String msg) {
        Bundle status = new Bundle();
        status.putString("stream", "\nrecommendation fixture: " + msg + "\n");
        i.sendStatus(0, status);
    }

    // Cold Wear AVDs can leave the onboarding/launcher window foreground even after
    // ActivityMonitor observed the app's onResume. Select only our already-existing
    // task, as from Recents; never tap through onboarding or a permission prompt.
    @android.annotation.TargetApi(30)
    private boolean foregroundFromWearStart(android.app.Activity own) throws java.io.IOException {
        if (Build.VERSION.SDK_INT != 30 || own.isDestroyed() || own.isFinishing()
                || !target.getPackageName().equals(own.getPackageName()) || own.getTaskId() < 0) return false;
        android.view.accessibility.AccessibilityNodeInfo root = i.getUiAutomation().getRootInActiveWindow();
        if (root == null) return false;
        boolean wearStart = false;
        try {
            if (!"com.google.android.wearable.sysui".contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return false;
            for (android.view.accessibility.AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("Start")) {
                // This is an identity signal, not a click target: Wear may expose the prompt as a
                // content description. We do not click or dismiss any system window.
                wearStart = true;
                node.recycle();
            }
        } finally { root.recycle(); }
        if (!wearStart) return false;
        // AOSP 11 ActivityManagerShellCommand.runTaskFocus selects this task ID.
        int task = own.getTaskId();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                new android.os.ParcelFileDescriptor.AutoCloseInputStream(i.getUiAutomation()
                        .executeShellCommand("am task focus " + task)), "UTF-8"))) {
            require(("Setting focus to task " + task).equals(reader.readLine()), "could not select our own emulator task");
            while (reader.readLine() != null) { /* wait for shell to close */ }
        }
        stage("selected app task from foreground Wear Start");
        return true;
    }

    void run(Bundle args) throws Exception {
        i.waitForIdleSync();
        require(("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE))
                && "com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName()), "test emulator only");
        android.accessibilityservice.AccessibilityServiceInfo info = i.getUiAutomation().getServiceInfo();
        info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                | android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        i.getUiAutomation().setServiceInfo(info);
        int scale = Integer.parseInt(args.getString("scale"));
        SharedPreferences p = target.getSharedPreferences("default", Context.MODE_PRIVATE);
        require(!p.contains("mid") || p.getLong("mid", 0L) == 0, "empty account required");
        require(p.edit().putFloat("dpi", scale/100f).putBoolean("player_ui_round", "round".equals(args.getString("shape")))
                .putBoolean("setup", true).putBoolean("crash_report_enable", false).putBoolean("crash_report_asked", true)
                .putBoolean("crash_report_notice_121", true).putBoolean("update_check_on_start", false)
                .putBoolean("night_reminder_enable", false).putBoolean("usage_stats_enable", false)
                .putBoolean("disclaimer_shown", true).putInt("tutorial_ver_recommend", 999)
                .putInt("update_log_seen_code", Integer.MAX_VALUE).remove(RecommendationLayout.KEY)
                .putBoolean("ui_landscape", false).putBoolean(SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, false).commit(), "seed");
        // Match the project's passing round-watch smoke setup: a real launcher activation
        // establishes a visible task before instrumented in-app navigation on Android 11.
        if (Build.VERSION.SDK_INT == 30 && "round".equals(args.getString("shape"))) {
            String component = target.getPackageName() + "/com.RobinNotBad.BiliClient.LauncherDefault";
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new android.os.ParcelFileDescriptor.AutoCloseInputStream(i.getUiAutomation().executeShellCommand(
                            "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n " + component)), "UTF-8"))) {
                boolean ok = false;
                for (String line; (line = reader.readLine()) != null;) if ("Status: ok".equals(line.trim())) ok = true;
                require(ok, "emulator could not launch our normal home entry");
            }
            i.waitForIdleSync();
        }
        stage("launching feed, scale=" + scale);
        final RecommendActivity feed = (RecommendActivity) i.startActivitySync(new Intent(target, RecommendActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        require(feed.getResources().getDisplayMetrics().densityDpi == (int)(160*(scale / 100f)), "app did not apply UI scale");
        List<VideoCard> sample = new ArrayList<>();
        for (int n = 0; n < 12; n++) {
            VideoCard card = new VideoCard("推荐视频 " + n + "：这是一条较长的测试标题", "作者 " + n, "1.6 万观看", "", n+1, "", "video");
            card.duration = 123;
            sample.add(card);
        }
        final VideoCardAdapter[] adapter = new VideoCardAdapter[1];
        ui(() -> {
            feed.setOnLoadMoreListener(null);
            feed.hideEmptyView();
            feed.setRefreshing(false);
            adapter[0] = new VideoCardAdapter(feed, sample, true);
            feed.setAdapter(adapter[0]);
        });
        for (int mode : new int[]{2, 1, 0}) {
            Instrumentation.ActivityMonitor monitor = i.addMonitor(RecommendSearchSettingsActivity.class.getName(), null, false);
            final RecommendSearchSettingsActivity settings;
            try {
                ui(() -> feed.startActivity(new Intent(feed, RecommendSearchSettingsActivity.class)));
                settings = (RecommendSearchSettingsActivity)i.waitForMonitorWithTimeout(monitor, 12000);
            } finally {
                i.removeMonitor(monitor);
            }
            require(settings != null, "settings launch timed out: " + activeWindow());
            stage("settings launched, mode=" + mode);
            long focusDeadline = SystemClock.elapsedRealtime() + 15000;
            boolean[] interactive = {false};
            boolean selectedTask = false;
            do {
                ui(() -> interactive[0] = settings.hasWindowFocus() && settings.recyclerView != null
                        && settings.recyclerView.isLaidOut() && settings.recyclerView.getLayoutManager() != null);
                if (!interactive[0]) {
                    if (!selectedTask && Build.VERSION.SDK_INT == 30) selectedTask = foregroundFromWearStart(settings);
                    SystemClock.sleep(100);
                }
            } while (!interactive[0] && SystemClock.elapsedRealtime() < focusDeadline);
            require(interactive[0], "settings is not interactive; destroyed=" + settings.isDestroyed() + " " + activeWindow());
            RecyclerView list = settings.recyclerView;
            ui(() -> ((LinearLayoutManager)list.getLayoutManager()).scrollToPositionWithOffset(1,0));
            i.waitForIdleSync();
            long deadline = SystemClock.elapsedRealtime() + 8000;
            boolean[] opened = {false};
            do {
                ui(() -> {
                    RecyclerView.ViewHolder vh = list.findViewHolderForAdapterPosition(1);
                    if (vh == null || !settings.hasWindowFocus()) return;
                    TextView name = vh.itemView.findViewById(R.id.setting_open_name);
                    require(name != null && "推荐页卡片布局".contentEquals(name.getText()), "settings entry");
                    opened[0] = vh.itemView.performClick();
                });
                if (!opened[0]) SystemClock.sleep(100);
            } while (!opened[0] && SystemClock.elapsedRealtime() < deadline);
            if (!opened[0]) throw new AssertionError("did not open chooser; settingsFocus=" + settings.hasWindowFocus()
                    + " destroyed=" + settings.isDestroyed() + " feedFocus=" + feed.hasWindowFocus() + " " + activeWindow());
            stage("tapping mode=" + mode);
            new SettingsAcceptance(i).tapVisibleChoice(mode == 2 ? "双列卡片" : mode == 1 ? "单列大卡" : "跟随原设置");
            require(p.getInt(RecommendationLayout.KEY, -1) == mode, "choice not persisted");
            ui(settings::finish);
            i.waitForIdleSync();
            stage("return to feed, mode=" + mode);
            SystemClock.sleep(300);
            ui(() -> {
                feed.hideEmptyView();
                feed.setRefreshing(false);
                RecyclerView rv = feed.recyclerView;
                require(adapter[0] == rv.getAdapter(), "feed adapter replaced on navigation");
                require(adapter[0].getItemViewType(0) == mode, "card presentation");
                require(new VideoCardAdapter(feed, sample).getItemViewType(0) == 0, "other lists changed");
                require(mode == 2 ? rv.getLayoutManager() instanceof GridLayoutManager
                        && ((GridLayoutManager)rv.getLayoutManager()).getSpanCount() == 2
                        : !(rv.getLayoutManager() instanceof GridLayoutManager), "column count");
                ((LinearLayoutManager)rv.getLayoutManager()).scrollToPositionWithOffset(0,0);
            });
            i.waitForIdleSync();
            SystemClock.sleep(250);
            ui(() -> {
                RecyclerView rv = feed.recyclerView;
                View first = rv.getLayoutManager().findViewByPosition(0);
                require(first != null && first.getWidth() > 0, "no visible card");
                if (mode == 2) {
                    View second = rv.getLayoutManager().findViewByPosition(1);
                    require(second != null && first.getTop() == second.getTop() && first.getRight() <= second.getLeft()
                            && first.getLeft() >= 0 && second.getRight() <= rv.getWidth(), "grid bounds");
                    TextView title = first.findViewById(R.id.text_title);
                    View frame = first.findViewById(R.id.grid_cover_frame);
                    Rect t = new Rect(), f = new Rect();
                    require(title.getGlobalVisibleRect(t) && frame.getGlobalVisibleRect(f) && t.top >= f.bottom && t.width() >= 20,
                            "title and cover overlap/clipped");
                } else if (mode == 1) {
                    require(first.findViewById(R.id.cover_shade) != null && first.getWidth() > rv.getWidth()*0.7f, "not a full cover");
                }
            });
            if (mode != 0) {
                // The real feed makes its normal offline request. Let the resulting transient
                // Snackbar dismiss itself; don't hide it or clear the production failure state.
                long until = SystemClock.elapsedRealtime() + 8000;
                long cleanSince = 0;
                while (SystemClock.elapsedRealtime() < until) {
                    boolean[] clean = {false};
                    ui(() -> {
                        View snack = feed.findViewById(com.google.android.material.R.id.snackbar_text);
                        clean[0] = feed.hasWindowFocus() && (snack == null || !snack.isShown());
                    });
                    if (clean[0]) {
                        if (cleanSince == 0) cleanSince = SystemClock.elapsedRealtime();
                        if (SystemClock.elapsedRealtime() - cleanSince >= 500) break;
                    } else cleanSince = 0;
                    SystemClock.sleep(100);
                }
                require(cleanSince != 0 && SystemClock.elapsedRealtime() - cleanSince >= 500,
                        "feed still obscured; not a valid layout screenshot");
                Bitmap shot = i.getUiAutomation().takeScreenshot();
                require(shot != null && shot.getWidth() == 240 && shot.getHeight() == 240, "expected 240px screen");
                File file = new File(target.getFilesDir(), "rec-" + scale + "-" + mode + ".png.b64");
                try (Base64OutputStream out = new Base64OutputStream(new FileOutputStream(file), Base64.NO_WRAP)) {
                    require(shot.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot");
                } finally { shot.recycle(); }
            }
        }
        ui(feed::finish);
    }

}

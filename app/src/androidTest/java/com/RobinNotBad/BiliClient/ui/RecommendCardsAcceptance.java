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
import android.view.accessibility.AccessibilityNodeInfo;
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
        i.runOnMainSync(() -> {
            feed.setOnLoadMoreListener(null);
            feed.hideEmptyView();
            feed.setRefreshing(false);
            adapter[0] = new VideoCardAdapter(feed, sample, true);
            feed.setAdapter(adapter[0]);
        });
        for (int mode : new int[]{2, 1, 0}) {
            RecommendSearchSettingsActivity settings = (RecommendSearchSettingsActivity)i.startActivitySync(
                    new Intent(target, RecommendSearchSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            RecyclerView list = settings.recyclerView;
            i.runOnMainSync(() -> ((LinearLayoutManager)list.getLayoutManager()).scrollToPositionWithOffset(1,0));
            i.waitForIdleSync();
            long deadline = SystemClock.elapsedRealtime() + 5000;
            boolean[] opened = {false};
            do {
                i.runOnMainSync(() -> {
                    RecyclerView.ViewHolder vh = list.findViewHolderForAdapterPosition(1);
                    if (vh == null) return;
                    TextView name = vh.itemView.findViewById(R.id.setting_open_name);
                    require(name != null && "推荐页卡片布局".contentEquals(name.getText()), "settings entry");
                    opened[0] = vh.itemView.performClick();
                });
                if (!opened[0]) SystemClock.sleep(100);
            } while (!opened[0] && SystemClock.elapsedRealtime() < deadline);
            require(opened[0], "did not open layout chooser");
            choose(mode == 2 ? "双列卡片" : mode == 1 ? "单列大卡" : "跟随原设置");
            require(p.getInt(RecommendationLayout.KEY, -1) == mode, "choice not persisted");
            i.runOnMainSync(settings::finish);
            i.waitForIdleSync();
            SystemClock.sleep(300);
            i.runOnMainSync(() -> {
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
            i.runOnMainSync(() -> {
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
                Bitmap shot = i.getUiAutomation().takeScreenshot();
                require(shot != null && shot.getWidth() == 240 && shot.getHeight() == 240, "expected 240px screen");
                File file = new File(target.getFilesDir(), "rec-" + scale + "-" + mode + ".png.b64");
                try (Base64OutputStream out = new Base64OutputStream(new FileOutputStream(file), Base64.NO_WRAP)) {
                    require(shot.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot");
                } finally { shot.recycle(); }
            }
        }
        i.runOnMainSync(feed::finish);
    }

    private void choose(String label) {
        long end = SystemClock.elapsedRealtime() + 8500;
        do {
            SystemClock.sleep(150);
            AccessibilityNodeInfo root = i.getUiAutomation().getRootInActiveWindow();
            if (root == null) continue;
            try {
                if (!target.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) continue;
                boolean dialog = !root.findAccessibilityNodeInfosByViewId(target.getPackageName() + ":id/dialog_list").isEmpty();
                if (!dialog) continue;
                for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText(label)) {
                    if (!label.contentEquals(n.getText() == null ? "" : n.getText())) continue;
                    for (AccessibilityNodeInfo v = n; v != null; v = v.getParent())
                        if (v.isVisibleToUser() && v.isClickable() && v.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                            i.waitForIdleSync(); return;
                        }
                }
                for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByViewId(target.getPackageName() + ":id/dialog_list"))
                    n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            } finally { root.recycle(); }
        } while (SystemClock.elapsedRealtime() < end);
        throw new AssertionError("choice inaccessible: " + label);
    }
}

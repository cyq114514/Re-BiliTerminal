package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.widget.TextView;

import androidx.collection.LruCache;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity;
import com.RobinNotBad.BiliClient.model.ContentType;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.Stats;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.TerminalContext;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Real recommendation row → production detail fragment. No external media or account. */
final class RecommendDetailStability {
    private final Instrumentation i;
    RecommendDetailStability(Instrumentation i) { this.i = i; }

    private static String title(int length) {
        char[] chars = new char[length];
        Arrays.fill(chars, '海');
        return new String(chars);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    void check(RecommendActivity feed, boolean round) throws Exception {
        check(feed, round, null);
    }

    // Same offline lookup, activity, and bound title; only the input is different.
    @SuppressWarnings("unchecked")
    void check(RecommendActivity feed, boolean round, Runnable tap) throws Exception {
        feed.getSharedPreferences("default", Context.MODE_PRIVATE).edit()
                .putBoolean("screen_center_scroll_enable", true)
                .putInt("tutorial_ver_video", 999).putBoolean("tutorial_pager_VideoInfoActivity", false)
                .putBoolean("related_enable", false).putBoolean("tags_enable", false).commit();
        VideoInfo info = new VideoInfo() {
            @Override public PlayerData toPlayerData(int index) {
                PlayerData p = super.toPlayerData(index);
                p.videoUrl = "https://example.invalid/watch-fixture.mp4";
                p.timeStamp = System.currentTimeMillis();
                return p;
            }
        };
        info.aid = 1L; // first row of the existing offline recommendation feed
        info.bvid = "BV1Fixture01";
        info.epid = -1;
        info.title = title(60);
        info.duration = "04:32";
        info.description = info.cover = info.timeDesc = info.argueMsg = "";
        info.stats = new Stats();
        info.cids.add(2L);
        info.pagenames.add(info.title);
        Field f = TerminalContext.class.getDeclaredField("contentLruCache");
        f.setAccessible(true);
        LruCache<String, Object> cache = (LruCache<String, Object>) f.get(TerminalContext.getInstance());
        String key = ContentType.Video.getTypeCode() + "_" + info.aid;
        cache.put(key, info);
        Instrumentation.ActivityMonitor monitor = i.addMonitor(VideoInfoActivity.class.getName(), null, false);
        VideoInfoActivity detail;
        try {
            if (tap != null) {
                tap.run();
            } else {
                boolean[] clicked = {false};
                i.runOnMainSync(() -> {
                    View row = feed.recyclerView.getLayoutManager().findViewByPosition(0);
                    clicked[0] = row != null && row.isShown() && row.performClick();
                });
                require(clicked[0], "recommendation row not clickable");
            }
            detail = (VideoInfoActivity) i.waitForMonitorWithTimeout(monitor, 12000);
        } finally { i.removeMonitor(monitor); }
        require(detail != null, "recommendation did not open video detail");
        try {
            require(ScreenProfile.isRoundUi(detail) == round, "detail screen did not apply the requested shape");
            TextView[] label = {null};
            long until = SystemClock.uptimeMillis() + 10000;
            do {
                i.runOnMainSync(() -> {
                    TextView v = detail.findViewById(R.id.text_title);
                    if (v != null && v.isShown() && info.title.contentEquals(v.getText())) label[0] = v;
                });
                if (label[0] == null) SystemClock.sleep(40);
            } while (label[0] == null && SystemClock.uptimeMillis() < until);
            require(label[0] != null, "detail failed to bind the selected recommendation");
            if (tap != null) {
                require(detail.getIntent().getLongExtra("aid", -1L) == info.aid && detail.hasWindowFocus(),
                        "touch did not reach the expected focused fixture detail");
                i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
                long endedBy = SystemClock.uptimeMillis() + 5000;
                while (!detail.isFinishing() && !detail.isDestroyed() && SystemClock.uptimeMillis() < endedBy)
                    SystemClock.sleep(50);
                require(detail.isFinishing() || detail.isDestroyed(), "system back did not close detail");
                i.waitForIdleSync();
                return;
            }
            // Check the actual loaded title first, then rebinding across wrapping thresholds.
            for (int length : new int[]{60, 12, 24, 36, 48, 72, 96}) {
                if (length != 60) i.runOnMainSync(() -> label[0].setText(title(length)));
                sample(detail, label[0], length);
            }
        } finally {
            if (tap == null || !detail.isFinishing()) i.runOnMainSync(detail::finish);
            cache.remove(key);
        }
    }

    private void sample(VideoInfoActivity activity, TextView title, int length) throws Exception {
        final int[] widths = new int[60], heights = new int[60];
        final CountDownLatch done = new CountDownLatch(1);
        i.runOnMainSync(() -> {
            View cover = activity.findViewById(R.id.video_detail_cover_frame);
            Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
                int n;
                public void doFrame(long now) {
                    widths[n] = cover.getWidth();
                    heights[n] = title.getHeight();
                    if (++n == widths.length) done.countDown();
                    else Choreographer.getInstance().postFrameCallback(this);
                }
            });
        });
        require(done.await(12, TimeUnit.SECONDS), "detail did not draw 60 frames");
        int changes = 0;
        for (int k = 15; k < widths.length; k++)
            if (widths[k] != widths[k-1] || heights[k] != heights[k-1]) changes++;
        String evidence = "detail title=" + length + " changesAfterSettle=" + changes
                + " sampledCoverWidths=" + Arrays.toString(widths);
        Bundle status = new Bundle();
        status.putString("stream", "\n" + evidence + "\n");
        i.sendStatus(0, status);
        require(changes == 0 && widths[59] > 0 && heights[59] > 0, evidence);
        boolean[] layout = {false};
        i.runOnMainSync(() -> {
            View col = activity.findViewById(R.id.video_detail_column);
            layout[0] = title.getLayout() != null && title.getLineCount() > 0
                    && title.getLayout().getLineEnd(title.getLineCount()-1) == length
                    && widths[59] >= Math.min(col.getWidth() - col.getPaddingLeft() - col.getPaddingRight(),
                            (int) Math.ceil(4 * title.getTextSize()))
                    && (ScreenProfile.isRoundUi(activity)
                    || widths[59] == col.getWidth() - col.getPaddingLeft() - col.getPaddingRight());
        });
        require(layout[0], "truncated detail title or changed square width");
    }
}

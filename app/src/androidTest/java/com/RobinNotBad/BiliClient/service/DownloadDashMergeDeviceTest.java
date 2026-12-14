package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;

import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;

import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;

import com.RobinNotBad.BiliClient.util.MediaMerger;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class DownloadDashMergeDeviceTest {
    @Test public void mergesOfflineFixturesWithMeasurableProgressAndTwoTracks() throws Exception {
        // Pass -e downloadDashFixture true and copy video-only MP4 / AAC M4A
        // into the debug app's files/ directory before running this offline test.
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("downloadDashFixture")));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File video = new File(context.getFilesDir(), "dash-cache-video.mp4");
        File audio = new File(context.getFilesDir(), "dash-cache-audio.m4a");
        assertTrue(video.isFile());
        assertTrue(audio.isFile());
        File output = File.createTempFile("dash-cache-merged-", ".mp4", context.getCacheDir());
        List<Float> progress = new ArrayList<>();
        List<Integer> finalization = new ArrayList<>();
        try {
            assertEquals(MediaMerger.RESULT_OK,
                    MediaMerger.mergeAv(video, audio, output, ratio -> progress.add(
                            DownloadService.dashMergePercent(ratio)), () -> false,
                            () -> finalization.add(progress.size())));
            assertFalse(progress.isEmpty());
            assertEquals(java.util.Collections.singletonList(progress.size()), finalization);
            float previous = -1f;
            for (float update : progress) {
                assertTrue(update >= previous && update < 1f);
                previous = update;
            }
            assertTrue(previous > 0);
            MediaExtractor extractor = new MediaExtractor();
            try {
                extractor.setDataSource(output.getAbsolutePath());
                boolean hasVideo = false, hasAudio = false;
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                    if (mime == null) continue;
                    hasVideo |= mime.startsWith("video/");
                    hasAudio |= mime.startsWith("audio/");
                }
                assertTrue(hasVideo && hasAudio);
            } finally {
                extractor.release();
            }
            assertEquals(MediaMerger.RESULT_NO_TRACK,
                    MediaMerger.mergeAv(video, video, output, null, () -> false));
            assertFalse(output.exists());
            assertTrue(video.isFile() && audio.isFile());
        } finally {
            output.delete();
        }
    }

    @Test public void resumingCachePageFindsNewlyPublishedMediaButNotCoverOnly() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("downloadDashFixture")));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        String oldPath = prefs.getString("save_path_video", null);
        File root = File.createTempFile("cache-resume-", "", context.getCacheDir());
        assertTrue(root.delete() && root.mkdir());
        File item = new File(root, "缓存回归测试");
        assertTrue(item.mkdir());
        File cover = new File(item, "cover.png");
        assertTrue(cover.createNewFile());
        File media = new File(item, "video.mp4");
        prefs.edit().putString("save_path_video", root.getAbsolutePath()).commit();
        try (ActivityScenario<LocalListActivity> page = ActivityScenario.launch(
                new Intent(context, LocalListActivity.class))) {
            assertEquals("封面不能成为缓存条目", 1, cacheRowCountWhenLoaded(page));
            page.moveToState(Lifecycle.State.STARTED);
            try (java.io.InputStream in = new java.io.FileInputStream(
                    new File(context.getFilesDir(), "dash-cache-video.mp4"));
                 java.io.OutputStream out = new java.io.FileOutputStream(media)) {
                byte[] bytes = new byte[8192];
                int n;
                while ((n = in.read(bytes)) != -1) out.write(bytes, 0, n);
            }
            page.moveToState(Lifecycle.State.RESUMED);
            assertEquals("返回缓存页后应列出刚保存的文件", 2, cacheRowCountWhenLoaded(page));
        } finally {
            prefs.edit().putString("save_path_video", oldPath).commit();
            media.delete();
            cover.delete();
            item.delete();
            new File(root, ".nomedia").delete();
            root.delete();
        }
    }

    private int cacheRowCountWhenLoaded(ActivityScenario<LocalListActivity> page) {
        java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger(-1);
        long until = SystemClock.uptimeMillis() + 10000;
        do {
            page.onActivity(activity -> {
                androidx.swiperefreshlayout.widget.SwipeRefreshLayout refresh =
                        activity.findViewById(R.id.swipeRefreshLayout);
                if (!refresh.isRefreshing()) {
                    RecyclerView list = activity.findViewById(R.id.recyclerView);
                    count.set(list.getAdapter().getItemCount());
                }
            });
            if (count.get() >= 0) return count.get();
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < until);
        return count.get();
    }
}

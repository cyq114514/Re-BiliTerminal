package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import androidx.test.platform.app.InstrumentationRegistry;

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
        try {
            assertEquals(MediaMerger.RESULT_OK,
                    MediaMerger.mergeAv(video, audio, output, ratio -> progress.add(
                            DownloadService.dashMergePercent(ratio)), () -> false));
            assertFalse(progress.isEmpty());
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
}

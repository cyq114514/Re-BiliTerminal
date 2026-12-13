package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.app.PendingIntent;
import android.content.Intent;

import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class DownloadDashProgressTest {
    @Test public void queueWithSkippedLinksDoesNotClaimAllDownloadsSucceeded() {
        assertEquals("全部下载完成", DownloadService.drainedQueueMessage(0));
        assertEquals("队列处理结束，2 项下载链接获取失败", DownloadService.drainedQueueMessage(2));
    }

    @Test public void completionRoutesVideoAndAudioToSeparateCacheLists() {
        DownloadService service = Robolectric.buildService(DownloadService.class).get();
        PendingIntent video = service.cacheIntent(false);
        PendingIntent audio = service.cacheIntent(true);
        Intent videoTarget = shadowOf(video).getSavedIntent();
        Intent audioTarget = shadowOf(audio).getSavedIntent();
        assertNotEquals(video, audio);
        assertEquals(LocalListActivity.class.getName(), videoTarget.getComponent().getClassName());
        assertEquals(videoTarget.getComponent(), audioTarget.getComponent());
        assertFalse(videoTarget.getBooleanExtra(LocalListActivity.EXTRA_AUDIO_ONLY, false));
        assertTrue(audioTarget.getBooleanExtra(LocalListActivity.EXTRA_AUDIO_ONLY, false));
    }

    @Test public void onlyMuxFinalizationAndSavingUseUnmeasurableProgress() {
        assertTrue(DownloadService.isFinalStage(DownloadService.FINALIZING));
        assertTrue(DownloadService.isFinalStage(DownloadService.SAVING));
        assertFalse(DownloadService.isFinalStage("合并音视频"));
        assertFalse(DownloadService.isFinalStage(null));
    }

    @Test public void mergeShowsTransferredFractionWithoutPrematurelyFinishing() {
        assertEquals(0f, DownloadService.dashMergePercent(-1f), 0f);
        assertEquals(.42f, DownloadService.dashMergePercent(.42f), 0f);
        assertEquals(.99f, DownloadService.dashMergePercent(1f), 0f);
    }
}

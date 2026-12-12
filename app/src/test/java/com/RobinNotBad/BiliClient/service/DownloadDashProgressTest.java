package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertEquals;

import android.app.Application;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class DownloadDashProgressTest {
    @Test public void mergeShowsTransferredFractionWithoutPrematurelyFinishing() {
        assertEquals(0f, DownloadService.dashMergePercent(-1f), 0f);
        assertEquals(.42f, DownloadService.dashMergePercent(.42f), 0f);
        assertEquals(.99f, DownloadService.dashMergePercent(1f), 0f);
    }
}

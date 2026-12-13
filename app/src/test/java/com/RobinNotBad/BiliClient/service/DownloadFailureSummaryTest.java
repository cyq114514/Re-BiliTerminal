package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.*;

import org.junit.Test;

public class DownloadFailureSummaryTest {
    @Test public void defaultRetainsIndividualAlertsAndOriginalExitMessage() {
        assertTrue(DownloadFailureSummary.reportIndividualLinkFailure(false));
        assertEquals("下载失败，网络错误",
                DownloadFailureSummary.onTerminalFailure(false, 3, "下载失败，网络错误"));
    }

    @Test public void optInSkipsIndividualLinkAlerts() {
        assertFalse(DownloadFailureSummary.reportIndividualLinkFailure(true));
    }

    @Test public void terminalFailureDoesNotHidePreviouslySkippedLinksWhenOptedIn() {
        assertEquals("下载失败，网络错误；另有 3 项下载链接获取失败",
                DownloadFailureSummary.onTerminalFailure(true, 3, "下载失败，网络错误"));
    }

    @Test public void noEarlierFailureKeepsOriginalMessage() {
        assertEquals("下载失败，文件错误",
                DownloadFailureSummary.onTerminalFailure(true, 0, "下载失败，文件错误"));
    }
}

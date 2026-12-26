package com.RobinNotBad.BiliClient.activity.announcement;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 附件下载进度文案口径：百分比夹取、未知总大小退回不确定进度、速度叠已下载量。 */
public class HiwearAttachmentViewsTest {

    @Test
    public void formatsByteSizes() {
        assertEquals("0 B", HiwearAttachmentViews.formatBytes(0));
        assertEquals("512 B", HiwearAttachmentViews.formatBytes(512));
        assertEquals("1.0 KB", HiwearAttachmentViews.formatBytes(1024));
        assertEquals("1.5 MB", HiwearAttachmentViews.formatBytes(1536L * 1024));
        assertEquals("--", HiwearAttachmentViews.formatBytes(-1));
    }

    @Test
    public void clampsPercentAndHandlesUnknownTotal() {
        assertEquals(0, HiwearAttachmentViews.progressPercent(0, 1000));
        assertEquals(45, HiwearAttachmentViews.progressPercent(450, 1000));
        assertEquals(100, HiwearAttachmentViews.progressPercent(1200, 1000));
        //总大小未知（Content-Length 缺失）：返回 -1，界面换成不确定进度条
        assertEquals(-1, HiwearAttachmentViews.progressPercent(450, -1));
        assertEquals(-1, HiwearAttachmentViews.progressPercent(450, 0));
        //极大文件也不能溢出成负数
        assertEquals(50, HiwearAttachmentViews.progressPercent(5_000_000_000L, 10_000_000_000L));
    }

    @Test
    public void buildsProgressLine() {
        assertEquals("1.2 MB/s · 1.0 KB/2.0 KB",
                HiwearAttachmentViews.formatProgressText(1024, 2048, "1.2 MB/s"));
        assertEquals("-- · 已下载 512 B",
                HiwearAttachmentViews.formatProgressText(512, -1, ""));
        assertEquals("2.0 MB/s · 已下载 1.5 MB",
                HiwearAttachmentViews.formatProgressText(1536L * 1024, -1, "2.0 MB/s"));
    }
}

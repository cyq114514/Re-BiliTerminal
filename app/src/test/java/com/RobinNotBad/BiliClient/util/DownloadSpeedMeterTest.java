package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 下载速度计的回归测试：窗口平滑、断点续传建基线、停滞与回退的处理。
 *
 * <p>这些行为直接决定更新页上那个「xx KB/s」的数字是否可信，属于纯逻辑，必须在 JVM 侧钉死。
 */
@RunWith(RobolectricTestRunner.class)
public class DownloadSpeedMeterTest {

    private static final long WINDOW = 1000L;

    @Test
    public void firstSampleOnlyBuildsBaseline() {
        DownloadSpeedMeter meter = new DownloadSpeedMeter(WINDOW);
        assertEquals(0.0, meter.update(0L, 5_000_000L), 0.001);
        //首包含续传分片，若直接除会得到巨大假速度；这里必须是 0
        assertEquals(0.0, meter.getBytesPerSecond(), 0.001);
    }

    @Test
    public void speedIsComputedAfterWindowElapses() {
        DownloadSpeedMeter meter = new DownloadSpeedMeter(WINDOW);
        meter.reset(0L, 0L);
        //窗口未满：不产出速度
        assertEquals(0.0, meter.update(500L, 500_000L), 0.001);
        //满 1 秒、增量 1MB → 约 1MB/s
        double speed = meter.update(1000L, 1_048_576L);
        assertEquals(1_048_576.0, speed, 1.0);
    }

    @Test
    public void stalledTransferFallsBackToZero() {
        DownloadSpeedMeter meter = new DownloadSpeedMeter(WINDOW);
        meter.reset(0L, 0L);
        meter.update(1000L, 2_000_000L);          //先有一秒的有效速度
        assertTrue(meter.getBytesPerSecond() > 0);
        //下一秒字节数完全没动：应判定停滞归零，而不是沿用旧值
        assertEquals(0.0, meter.update(2000L, 2_000_000L), 0.001);
    }

    @Test
    public void invalidateRebuildsBaselineOnResume() {
        DownloadSpeedMeter meter = new DownloadSpeedMeter(WINDOW);
        meter.reset(0L, 0L);
        meter.update(1000L, 1_000_000L);
        assertTrue(meter.getBytesPerSecond() > 0);

        //新一轮开始：首包带着上次已落盘的 12MB 分片
        meter.invalidate();
        assertEquals(0.0, meter.update(5000L, 12_000_000L), 0.001);   //只建基线，不产出速度
        assertEquals(0.0, meter.getBytesPerSecond(), 0.001);
        //再满一个窗口、增量 1MB → 约 1MB/s，旧分片不计入
        assertEquals(1_048_576.0, meter.update(6000L, 13_048_576L), 1.0);
    }

    @Test
    public void byteCountGoingBackwardsRebuildsBaseline() {
        DownloadSpeedMeter meter = new DownloadSpeedMeter(WINDOW);
        meter.reset(0L, 10_000_000L);
        meter.update(1000L, 12_000_000L);
        //文件被删重下 / 换源：字节数回退，必须重建基线且不报假速度
        assertEquals(0.0, meter.update(2000L, 0L), 0.001);
        assertEquals(0L, meter.update(2001L, 0L), 1L);
    }

    @Test
    public void zeroWindowFallsBackToDefault() {
        DownloadSpeedMeter meter = new DownloadSpeedMeter(0L);
        meter.reset(0L, 0L);
        //窗口参数非法时回退到 1 秒，500ms 内不应产出速度
        assertEquals(0.0, meter.update(500L, 1_000_000L), 0.001);
    }

    @Test
    public void formatSpeedUsesReadableUnits() {
        assertEquals("--", DownloadSpeedMeter.formatSpeed(0));
        assertEquals("--", DownloadSpeedMeter.formatSpeed(-1));
        assertEquals("512 B/s", DownloadSpeedMeter.formatSpeed(512));
        assertEquals("1.5 KB/s", DownloadSpeedMeter.formatSpeed(1536));
        assertEquals("2.0 MB/s", DownloadSpeedMeter.formatSpeed(2 * 1024 * 1024));
    }
}

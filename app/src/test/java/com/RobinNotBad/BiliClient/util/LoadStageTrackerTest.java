package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 加载阶段可视化追踪的 JVM 断言（纯逻辑，不碰 Android）。
 *
 * <p>钉住的是「卡在哪一步、各步花了多久」这件事本身：假时钟可精确推进，
 * 不依赖真实时间流逝，因此断言稳定可复现。
 */
public class LoadStageTrackerTest {

    /** 可手动推进的时钟，毫秒为单位。 */
    private static final class FakeClock implements LoadStageTracker.Clock {
        long now;

        @Override
        public long now() {
            return now;
        }

        void advance(long ms) {
            now += ms;
        }
    }

    @Test
    public void resetClearsOldTrailAndRecordsFirstStep() {
        FakeClock clock = new FakeClock();
        LoadStageTracker t = new LoadStageTracker(clock);
        t.stage("旧阶段");
        assertEquals(1, t.size());

        t.reset("点击播放");
        assertEquals("reset 后只剩第一步", 1, t.size());
        assertEquals("点击播放", t.currentStage());
        assertEquals(0L, t.currentElapsedMs());
    }

    @Test
    public void stepsCarryElapsedTimeBetweenThem() {
        FakeClock clock = new FakeClock();
        LoadStageTracker t = new LoadStageTracker(clock);
        t.reset("进入播放页");           // t=0
        clock.advance(120);
        t.stage("解析播放地址");          // t=120，距上一步 120ms
        clock.advance(830);
        t.stage("地址已就绪");            // t=950，距上一步 830ms

        String out = t.format();
        assertTrue(out.contains("进入播放页"));
        assertTrue(out.contains("解析播放地址 (+120ms)"));
        assertTrue(out.contains("地址已就绪 (+830ms)"));
        assertTrue(out.contains("当前：地址已就绪"));
    }

    @Test
    public void tPlusUsesNonZeroWallClockStart() {
        //生产环境是真实毫秒时间戳（startMs>0），此前 8 例都从 0 起跑，恒走 T+=0 的假分支。
        //这里从非 0 起点验证 format() 的 T+ 绝对值真正减去会话起点。
        FakeClock clock = new FakeClock();
        clock.now = 10_000L;             // 会话起点不是 0
        LoadStageTracker t = new LoadStageTracker(clock);
        t.reset("进入播放页");           // T+0
        clock.advance(120);
        t.stage("解析播放地址");          // T+120ms
        clock.advance(830);
        t.stage("地址已就绪");            // T+950ms

        String out = t.format();
        assertTrue("T+ 应减去非零起点，而非恒为 0：" + out,
                out.contains("1. T+0ms 进入播放页"));
        assertTrue(out.contains("2. T+120ms 解析播放地址 (+120ms)"));
        assertTrue(out.contains("3. T+950ms 地址已就绪 (+830ms)"));
        assertTrue(out.contains("当前：地址已就绪"));
    }

    @Test
    public void currentElapsedGrowsWhileStuck() {
        FakeClock clock = new FakeClock();
        LoadStageTracker t = new LoadStageTracker(clock);
        t.reset("设置数据源");
        clock.advance(5000);
        assertEquals("卡在数据源 5 秒要如实反映", 5000L, t.currentElapsedMs());
        assertTrue(t.format().contains("已停 5.0s"));
    }

    @Test
    public void durationFormatsMsAndSeconds() {
        assertEquals("0ms", LoadStageTracker.duration(0));
        assertEquals("999ms", LoadStageTracker.duration(999));
        assertEquals("1.0s", LoadStageTracker.duration(1000));
        assertEquals("1.5s", LoadStageTracker.duration(1500));
        assertEquals("12.3s", LoadStageTracker.duration(12345));
    }

    @Test
    public void negativeClockSkewIsClamped() {
        FakeClock clock = new FakeClock();
        LoadStageTracker t = new LoadStageTracker(clock);
        t.reset("某步");
        clock.now = -100; // 时钟回拨（多线程/系统校时），停留时间不能变负
        assertEquals(0L, t.currentElapsedMs());
    }

    @Test
    public void emptyTrackerFormatsPlaceholder() {
        LoadStageTracker t = new LoadStageTracker(new FakeClock());
        assertEquals(0, t.size());
        assertEquals("", t.currentStage());
        assertTrue(t.format().contains("等待打点"));
    }

    @Test
    public void blankStageNamesAreIgnored() {
        FakeClock clock = new FakeClock();
        LoadStageTracker t = new LoadStageTracker(clock);
        t.reset("起点");
        t.stage(null);
        t.stage("");
        assertEquals("空名字不该占一步", 1, t.size());
    }

    @Test
    public void trailIsCapped() {
        FakeClock clock = new FakeClock();
        LoadStageTracker t = new LoadStageTracker(clock);
        t.reset("0");
        for (int i = 1; i < 100; i++) {
            clock.advance(1);
            t.stage(String.valueOf(i));
        }
        assertEquals("轨迹应被截断到上限", 24, t.size());
        assertEquals("99", t.currentStage());
    }
}

package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.util.music.LrcParser;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** 逐字高亮进度桶、颜色混合与平滑时钟的纯 JVM 单测。 */
public class KaraokeLyricTest {

    private static List<LrcParser.WordSpan> spans(LrcParser.WordSpan... items) {
        return Arrays.asList(items);
    }

    @Test
    public void bucketsAdvancePerCharacterAndBlendColor() {
        String text = "小黄花";
        List<LrcParser.WordSpan> words = spans(new LrcParser.WordSpan(1000, 1900, "小黄花"));
        int[] start = KaraokeLyric.buckets(text, words, 1000);
        assertEquals(3, start.length);
        assertEquals(0, start[0]);
        assertEquals(0, start[1]);
        assertEquals(0, start[2]);

        // 三字均分 900ms（每字 300ms）：position 1000+300+150=1450 时第 1 字满，第 2 字一半，第 3 字 0
        int[] mid = KaraokeLyric.buckets(text, words, 1450);
        assertEquals(KaraokeLyric.BUCKET_MAX, mid[0]);
        assertEquals(KaraokeLyric.BUCKET_MAX / 2, mid[1]);
        assertEquals(0, mid[2]);

        int[] end = KaraokeLyric.buckets(text, words, 2000);
        assertArrayEquals(new int[]{16, 16, 16}, end);

        assertEquals(KaraokeLyric.blendColor(0xFF000000, 0xFFFFFFFF, 0), 0xFF000000);
        assertEquals(KaraokeLyric.blendColor(0xFF000000, 0xFFFFFFFF, 16), 0xFFFFFFFF);
        assertEquals(KaraokeLyric.blendColor(0xFF000000, 0xFFFFFFFF, 8), 0xFF808080);
    }

    @Test
    public void bucketsHandleMultiWordLineAndSpacesWithoutFakeProgress() {
        String line = "First line";
        List<LrcParser.WordSpan> words = spans(
                new LrcParser.WordSpan(0, 500, "First "),
                new LrcParser.WordSpan(500, 1000, "line"));
        int[] before = KaraokeLyric.buckets(line, words, 0);
        assertArrayEquals(new int[line.length()], before);
        int[] mid = KaraokeLyric.buckets(line, words, 500);
        // 前 6 个字符（含空格）已点亮，后面 4 个未点亮
        for (int i = 0; i < 6; i++) assertEquals(KaraokeLyric.BUCKET_MAX, mid[i]);
        for (int i = 6; i < line.length(); i++) assertEquals(0, mid[i]);
        // 无逐字信息返回空数组
        assertEquals(0, KaraokeLyric.buckets(line, null, 500).length);
        assertFalse(KaraokeLyric.sameBuckets(before, mid));
    }

    @Test
    public void clockAdvancesContinuouslyWith200msSamplesAnd100msUiTicks() {
        KaraokeLyric.Clock clock = new KaraokeLyric.Clock();
        long startAt = 10000L;
        long prev = -1L;
        int stuckTicksInARow = 0;
        int maxStuckInARow = 0;
        for (int tick = 0; tick < 30; tick++) {
            long now = startAt + tick * 100L;
            // 模拟后台每 200ms 采样一次的真实位置（播放器真实位置与 now 同步）
            long reported = (Math.max(0, (now - startAt)) / 200L) * 200L + 20000L;
            long pos = clock.position(reported, true, 1f, 300000L, now);
            assertTrue("位置必须单调不减", pos >= prev);
            long delta = prev < 0 ? 0 : pos - prev;
            if (delta == 0) {
                stuckTicksInARow++;
                maxStuckInARow = Math.max(maxStuckInARow, stuckTicksInARow);
            } else {
                stuckTicksInARow = 0;
            }
            // 任意两个相邻 100ms UI 帧之间绝不出现大跳（不超过 250ms）
            assertTrue("相邻帧不应跳变: delta=" + delta, delta <= 250L);
            prev = pos;
        }
        // 播放 3 秒，位置应推进约 3 秒（不冻结 1.2 秒再猛跳），连续停滞帧不超过 1 帧
        assertTrue("结束时位置应接近真实 3 秒进度，实际 " + (prev - 20000L), prev - 20000L >= 2850L);
        assertTrue("连续停滞帧不应过多: " + maxStuckInARow, maxStuckInARow <= 1);
    }

    @Test
    public void clockFreezesOnPauseResumesAndSnapsOnSeek() {
        KaraokeLyric.Clock clock = new KaraokeLyric.Clock();
        clock.position(10000, true, 1f, 300000, 1000);
        // 100ms 后位置按单调时钟平滑推进
        assertEquals(10100L, clock.position(10000, true, 1f, 300000, 1100));
        // 新采样 10200 到达且符合预期：继续向前
        assertEquals(10200L, clock.position(10200, true, 1f, 300000, 1200));
        // 暂停：冻结在 10300，不往回跳到 10200
        assertEquals(10300L, clock.position(10200, false, 1f, 300000, 1300));
        assertEquals(10300L, clock.position(10200, false, 1f, 300000, 9000));
        // 恢复播放瞬间停在冻结位置 10300，过 200ms 后以 1.5 倍速推进 300ms 到 10600
        assertEquals(10300L, clock.position(10200, true, 1.5f, 300000, 9200));
        assertEquals(10600L, clock.position(10200, true, 1.5f, 300000, 9400));
        // seek 大幅跳变：立刻对齐（支持往回跳）
        assertEquals(5000L, clock.position(5000, true, 1f, 300000, 9450));
        // 结尾限制不超过 duration
        clock.reset();
        clock.position(299800, true, 1f, 300000, 10000);
        assertEquals(300000L, clock.position(299800, true, 1f, 300000, 20000));
    }

}

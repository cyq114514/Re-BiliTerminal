package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.util.music.LrcParser;

import java.util.Arrays;
import java.util.List;

/**
 * 逐字歌词（卡拉 OK 高亮）的纯逻辑计算：把逐字时间标签折算成每个字符的点亮进度桶，
 * 并提供基于单调时钟的平滑位置估算（服务侧播放位置每 2 秒采样一次，逐字点亮靠它在两次采样间平滑推进）。
 *
 * <p>本类不依赖任何 Android 类型，纯 JVM 单测可直接覆盖。
 */
public final class KaraokeLyric {

    /** 单个字符进度的离散桶数（0..BUCKET_MAX）：量化后只有桶变化才重设文本 span，省电且平滑 */
    public static final int BUCKET_MAX = 16;

    /** 两次位置采样之间最多外推的毫秒数（采样间隔 200ms，500ms 余量足够，同时防止卡死狂奔） */
    private static final long MAX_EXTRAPOLATE_MS = 500L;

    /** 连续播放时判定为跳变（seek/换曲）的阈值：超过则立即对齐，否则保持单调向前不回退 */
    private static final long JUMP_THRESHOLD_MS = 400L;

    private KaraokeLyric() {
    }

    /**
     * 计算 {@code lineText} 每个字符在 {@code positionMs} 时刻的点亮桶（0..{@link #BUCKET_MAX}）。
     * 返回数组长度等于 {@code lineText.length()}；无逐字时间或空文本返回长度 0 数组。
     *
     * <p>若酷我的一个「词」里包含多个字（如双字词或英文单词），在该词持续时间内按字数均分进度，
     * 实现真正的逐字推进；词与词之间的空格跟随前一个字的进度。
     */
    public static int[] buckets(String lineText, List<LrcParser.WordSpan> words, long positionMs) {
        int len = lineText == null ? 0 : lineText.length();
        if (len == 0 || words == null || words.isEmpty()) return new int[0];
        float[] progress = new float[len];
        boolean[] mapped = new boolean[len];

        int cursor = 0;
        for (LrcParser.WordSpan word : words) {
            if (word == null || word.text == null || word.text.isEmpty()) continue;
            int wLen = word.text.length();
            int idx = lineText.indexOf(word.text, cursor);
            if (idx < 0 || idx + wLen > len) idx = cursor;
            int end = Math.min(len, idx + wLen);
            if (end <= idx) continue;
            long start = word.startMs;
            long dur = Math.max(1L, word.endMs - start);
            int n = end - idx;
            for (int c = idx; c < end; c++) {
                int k = c - idx;
                long cStart = start + dur * k / n;
                long cEnd = start + dur * (k + 1) / n;
                if (cEnd <= cStart) cEnd = cStart + 40L;
                progress[c] = clamp01((positionMs - cStart) / (float) (cEnd - cStart));
                mapped[c] = true;
            }
            cursor = end;
        }

        // 未直接落在词里的字符（如词间空格）沿用前面最近一个已映射字符的进度
        float carry = 0f;
        for (int i = 0; i < len; i++) {
            if (mapped[i]) carry = progress[i];
            else progress[i] = carry;
        }

        int[] out = new int[len];
        for (int i = 0; i < len; i++) {
            out[i] = Math.round(clamp01(progress[i]) * BUCKET_MAX);
        }
        return out;
    }

    public static boolean sameBuckets(int[] a, int[] b) {
        return Arrays.equals(a, b);
    }

    /** 按桶值在 {@code from} 与 {@code to} 颜色之间线性插值（纯 ARGB 位运算，不依赖 Android Color）。 */
    public static int blendColor(int from, int to, int bucket) {
        int b = Math.max(0, Math.min(BUCKET_MAX, bucket));
        float t = b / (float) BUCKET_MAX;
        int a = Math.round(((from >>> 24) & 0xFF) * (1 - t) + ((to >>> 24) & 0xFF) * t);
        int r = Math.round(((from >>> 16) & 0xFF) * (1 - t) + ((to >>> 16) & 0xFF) * t);
        int g = Math.round(((from >>> 8) & 0xFF) * (1 - t) + ((to >>> 8) & 0xFF) * t);
        int bl = Math.round((from & 0xFF) * (1 - t) + (to & 0xFF) * t);
        return (a << 24) | (r << 16) | (g << 8) | bl;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (Math.min(1f, v));
    }

    /**
     * 逐字高亮用的平滑位置时钟：每次服务采样位置变化（2 秒一次或拖动 seek）时对齐一次锚点，
     * 两次采样之间按单调时钟 × 播放倍速推进，并限制最大外推量防止缓冲卡顿时冲过头。
     */
    public static final class Clock {
        private long anchorPosMs = -1L;
        private long anchorAtUptimeMs;
        private long lastReportedMs = -1L;
        private long lastReturnedMs = -1L;
        private boolean lastPlaying;

        public void reset() {
            anchorPosMs = -1L;
            anchorAtUptimeMs = 0L;
            lastReportedMs = -1L;
            lastReturnedMs = -1L;
            lastPlaying = false;
        }

        public long position(long reportedPosMs, boolean playing, float speed,
                             long durationMs, long nowUptimeMs) {
            long reported = Math.max(0L, reportedPosMs);
            float rate = speed > 0f ? speed : 1f;

            if (anchorPosMs < 0L) {
                anchorPosMs = reported;
                anchorAtUptimeMs = nowUptimeMs;
            } else {
                long expected = extrapolate(nowUptimeMs, rate);
                if (durationMs > 0) expected = Math.min(expected, durationMs);
                if (playing && lastPlaying && Math.abs(reported - expected) > JUMP_THRESHOLD_MS) {
                    //连续播放中突然大幅偏离（用户拖动 seek）：立即对齐，允许往回跳
                    anchorPosMs = reported;
                    anchorAtUptimeMs = nowUptimeMs;
                    lastReturnedMs = reported; // seek 跳变同步放开单调下界，允许回跳
                } else if (!playing && lastPlaying) {
                    //暂停瞬间：冻结在当前插值位置，不回跳
                    anchorPosMs = expected;
                    anchorAtUptimeMs = nowUptimeMs;
                } else if (playing && !lastPlaying) {
                    //恢复播放：从冻结位置按当前时刻重新起步
                    anchorAtUptimeMs = nowUptimeMs;
                } else if (playing && reported != lastReportedMs) {
                    //新的采样值到达：更新锚点（往回的小幅偏差由下面的 lastReturnedMs 单调保护兜住）
                    anchorPosMs = reported;
                    anchorAtUptimeMs = nowUptimeMs;
                }
            }
            lastReportedMs = reported;
            lastPlaying = playing;

            long pos = playing ? extrapolate(nowUptimeMs, rate) : anchorPosMs;
            //播放中保持单调不减：杜绝任何逐字往回退造成的闪烁
            if (playing && lastReturnedMs >= 0L) pos = Math.max(pos, lastReturnedMs);
            if (durationMs > 0) pos = Math.min(pos, durationMs);
            pos = Math.max(0L, pos);
            lastReturnedMs = pos;
            return pos;
        }

        private long extrapolate(long nowUptimeMs, float rate) {
            long deltaMs = Math.max(0L, nowUptimeMs - anchorAtUptimeMs);
            long advance = Math.min(MAX_EXTRAPOLATE_MS, (long) (deltaMs * rate));
            return anchorPosMs + advance;
        }
    }
}

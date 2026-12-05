package com.RobinNotBad.BiliClient.util;

import java.util.Locale;

/**
 * 下载速度估算器：按固定时间窗口做差分，把零散的进度回调折算成稳定的「字节/秒」。
 *
 * <p>为什么不直接用「本次回调的增量 / 距上次回调的时间」：更新包下载的进度回调间隔
 * 并不均匀（受 TCP 缓冲、镜像限速、UI 线程排队影响），逐次相除会让数字在
 * 0.2MB/s 与 3MB/s 之间来回跳，看起来像卡顿或抽风。这里改为每满一个窗口
 * （默认 1 秒）才重算一次，窗口内多次回调一律沿用上次结果，读数自然平滑。
 *
 * <p>断点续传的第一包必须特殊处理：入参的 {@code bytes} 里含着上次已落盘的分片，
 * 若直接拿它跟 0 做差，会算出几十 MB/s 的假峰值。所以调用方应先用 {@link #reset}
 * 建立基线，{@link #update} 也内置了「首次调用 / 数值回退」自动建基线的兜底。
 */
public class DownloadSpeedMeter {

    /** 默认统计窗口：1 秒。进度回调约 200ms 一次，一窗内约 5 个样本，足够平滑又不迟钝 */
    public static final long DEFAULT_WINDOW_MS = 1000L;

    private final long windowMs;

    /** 当前窗口的起点时刻与起点字节数 */
    private long windowStartMs;
    private long windowStartBytes;
    /** 最近一次观测到的字节数；-1 表示尚未建立基线 */
    private long lastBytes = -1;
    /** 最近一次算出的速度（字节/秒） */
    private double bytesPerSecond;

    public DownloadSpeedMeter() {
        this(DEFAULT_WINDOW_MS);
    }

    /**
     * @param windowMs 统计窗口（毫秒），必须为正数；非正数回退到 {@link #DEFAULT_WINDOW_MS}
     */
    public DownloadSpeedMeter(long windowMs) {
        this.windowMs = windowMs > 0 ? windowMs : DEFAULT_WINDOW_MS;
    }

    /**
     * 建立新基线并清零速度。开始下载 / 重新下载 / 切换更新源时调用，
     * 避免把上一次下载的字节数当成本次的起点。
     */
    public void reset(long nowMs, long bytes) {
        windowStartMs = nowMs;
        windowStartBytes = bytes;
        lastBytes = bytes;
        bytesPerSecond = 0;
    }

    /**
     * 作废当前基线，回到「从未采样」状态：下一次 {@link #update} 用当时的字节数重新建基线。
     *
     * <p>新一轮下载应调这个而不是 {@code reset(now, 0)}：断点续传的首包带着上次已落盘的分片，
     * 若把基线钉在 0，第一个窗口就会算出几十 MB/s 的假峰值。
     */
    public void invalidate() {
        windowStartMs = 0L;
        windowStartBytes = 0L;
        lastBytes = -1L;
        bytesPerSecond = 0;
    }

    /**
     * 喂入一次进度观测，返回当前估算速度（字节/秒）。
     *
     * @param nowMs 单调时钟毫秒（建议 {@code SystemClock.elapsedRealtime()}）
     * @param bytes 已下载总字节数
     * @return 平滑后的速度；窗口未满或刚建基线时为 0
     */
    public double update(long nowMs, long bytes) {
        //首次调用、或字节数回退（文件被删重下 / 换了数据源）时重建基线，不产出假速度
        if (lastBytes < 0 || bytes < windowStartBytes) {
            reset(nowMs, bytes);
            return bytesPerSecond;
        }
        lastBytes = bytes;

        long elapsed = nowMs - windowStartMs;
        if (elapsed >= windowMs) {
            long deltaBytes = bytes - windowStartBytes;
            if (elapsed > 0 && deltaBytes > 0) {
                bytesPerSecond = deltaBytes * 1000.0 / elapsed;
            } else {
                bytesPerSecond = 0;   //窗口内没有增长：判定为停滞，不要沿用旧值
            }
            windowStartMs = nowMs;
            windowStartBytes = bytes;
        }
        return bytesPerSecond;
    }

    /** 当前估算速度（字节/秒），不推进窗口。 */
    public double getBytesPerSecond() {
        return bytesPerSecond;
    }

    /**
     * 把字节/秒格式化成界面文案：{@code 512 B/s}、{@code 1.5 KB/s}、{@code 2.3 MB/s}。
     * 0 或负值返回 {@code --}（刚建立基线、或窗口内完全没动）。
     *
     * <p>用 {@link Locale#ROOT} 固定小数点，避免部分区域设置把 1.5 显示成 1,5。
     */
    public static String formatSpeed(double bytesPerSecond) {
        if (bytesPerSecond <= 0) return "--";
        if (bytesPerSecond < 1024) {
            return String.format(Locale.ROOT, "%.0f B/s", bytesPerSecond);
        }
        if (bytesPerSecond < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB/s", bytesPerSecond / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0));
    }
}

package com.RobinNotBad.BiliClient.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 加载阶段可视化追踪：把 {@link PlayerSentinel} 已有的全链路打点按时间串起来，
 * 让「视频一直卡在载入中」时能直接看到停在哪一步、每步花了多久。
 *
 * <p>只留内存、不落盘、不上传——它是给用户当场看的调试视图，不进崩溃上报。
 * 所有读写都加锁：{@code PlayerSentinel.stage()} 既跑在主线程也跑在线程池，
 * 不加锁在切P/重试这种并发打点时会出现丢步或错序。
 */
public final class LoadStageTracker {

    /** 时钟可注入，便于单测精确验证耗时，而不必真的 sleep。 */
    public interface Clock {
        long now();
    }

    private static final Clock SYSTEM_CLOCK = System::currentTimeMillis;
    private static final LoadStageTracker INSTANCE = new LoadStageTracker(SYSTEM_CLOCK);

    /** 轨迹上限：整条播放链路的打点远小于这个数，留足余量防止异常重入撑爆内存。 */
    private static final int MAX_STEPS = 24;

    private final Clock clock;
    private final List<Step> steps = new ArrayList<>();
    /** 会话起点（毫秒），用于算 T+ 相对时间。 */
    private long startMs = 0;

    public static LoadStageTracker get() {
        return INSTANCE;
    }

    /** 供单测注入假时钟；生产代码一律用 {@link #get()}。 */
    public LoadStageTracker(Clock clock) {
        this.clock = clock;
    }

    /** 开新会话：清空旧轨迹，记下第一步。 */
    public synchronized void reset(String firstStage) {
        steps.clear();
        startMs = clock.now();
        if (firstStage != null && !firstStage.isEmpty()) add(firstStage);
    }

    /** 追加一个阶段。空名字忽略，避免把崩溃上报里的空串记成一步。 */
    public synchronized void stage(String name) {
        if (name == null || name.isEmpty()) return;
        add(name);
    }

    private void add(String name) {
        long now = clock.now();
        long delta = steps.isEmpty() ? 0 : now - steps.get(steps.size() - 1).atMs;
        steps.add(new Step(name, now, delta));
        if (steps.size() > MAX_STEPS) steps.remove(0);
    }

    /** 步数（0 表示本会话还没有打点）。 */
    public synchronized int size() {
        return steps.size();
    }

    /** 当前停在哪个阶段；没有打点返回空串。 */
    public synchronized String currentStage() {
        if (steps.isEmpty()) return "";
        return steps.get(steps.size() - 1).name;
    }

    /** 在当前阶段已停留的毫秒数。 */
    public synchronized long currentElapsedMs() {
        if (steps.isEmpty()) return 0;
        long last = steps.get(steps.size() - 1).atMs;
        long d = clock.now() - last;
        return d < 0 ? 0 : d;
    }

    /**
     * 生成给用户看的多行轨迹：每行一步，括号里是距上一步的耗时；
     * 末行单列「当前」与停留时长——这一行是「卡在哪」的直接答案。
     */
    /** Only constant startup labels may leave the screen in a diagnostics export. */
    public synchronized String startupExport() {
        StringBuilder out = new StringBuilder();
        for (Step step : steps) {
            switch (step.name) {
                case "点击播放": case "进入跳转页": case "跳转页布局完成":
                case "解析播放地址": case "地址已就绪": case "启动内置播放页":
                case "进入播放页": case "布局完成": case "UI初始化完成": case "加载ijk库":
                case "配置显示": case "设置数据源": case "已提交准备": case "播放器已准备": case "首帧就绪":
                    out.append("click_ms=").append(Math.max(0L, step.atMs - startMs))
                            .append(' ').append(step.name).append('\n');
                    break;
                default: break;
            }
        }
        return out.toString();
    }

    public synchronized String format() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            if (i > 0) sb.append('\n');
            long t = startMs > 0 ? s.atMs - startMs : 0;
            sb.append(i + 1).append(". T+").append(duration(t)).append(' ').append(s.name);
            if (i > 0) sb.append(" (+").append(duration(s.deltaMs)).append(')');
        }
        if (steps.isEmpty()) {
            sb.append("等待打点…");
        } else {
            sb.append("\n当前：").append(currentStage())
                    .append(" · 已停 ").append(duration(currentElapsedMs()));
        }
        return sb.toString();
    }

    /** 毫秒转人话：不足 1 秒显示 ms，否则显示秒（一位小数）。 */
    static String duration(long ms) {
        if (ms < 0) ms = 0;
        if (ms < 1000) return ms + "ms";
        return String.format(Locale.ROOT, "%.1fs", ms / 1000f);
    }

    private static final class Step {
        final String name;
        final long atMs;
        final long deltaMs;

        Step(String name, long atMs, long deltaMs) {
            this.name = name;
            this.atMs = atMs;
            this.deltaMs = deltaMs;
        }
    }
}

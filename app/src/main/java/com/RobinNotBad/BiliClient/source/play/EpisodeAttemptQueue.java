package com.RobinNotBad.BiliClient.source.play;

import java.util.ArrayList;
import java.util.List;

/**
 * One chooser action, including every provider and line. Owned by one thread (Android main
 * looper in production). Async replies carry their original ticket, never a mutable list index.
 * The clock is monotonic; deferred callbacks cannot commit after the deadline.
 */
final class EpisodeAttemptQueue<T> {
    enum Stage { RESOLVE, PREPARE, READY, STOPPED }
    enum Failure {
        NO_EPISODE("其他线路没有对应的剧集"),
        NO_ROUTE("没有可用的线路，可检查已启用的源"),
        BLOCKED("可用线路都已被临时停用，可在选集页恢复"),
        UNSUPPORTED("本机不支持此来源的规则或媒体格式"),
        DENIED("站点拒绝访问或要求登录验证"),
        RATE_LIMIT("站点限制访问频率，请稍后重试"),
        NOT_FOUND("站点没有这集的播放资源"),
        NETWORK("未能连接到来源"),
        WEB_DISABLED("未找到直链。可在「第三方数据源」开启「网页解析」后重新选集"),
        WEB_UNAVAILABLE("本机无法使用 WebView，请检查系统组件或换线路"),
        WEB_BUDGET("本次网页解析次数已用完，请单独选择该线路重试"),
        WEB_EMPTY("网页解析已运行，但未匹配到视频请求，请换线路"),
        INVALID_MANIFEST("媒体响应不是有效的播放清单，请换线路"),
        NO_MEDIA("播放页面没有匹配到媒体"),
        PREPARATION("已解析到媒体，但播放准备失败"),
        TIMEOUT("本次选集等待超时"),
        OPEN("未能打开播放器");
        final String label;
        Failure(String label) { this.label = label; }

        boolean countsAgainstRoute() {
            return this == NOT_FOUND || this == NO_MEDIA || this == WEB_EMPTY;
        }
    }

    static final class Ticket<T> {
        final T target;
        final int index;
        Stage stage = Stage.RESOLVE;
        private boolean refreshed;
        Ticket(T target, int index) { this.target = target; this.index = index; }
    }

    private final List<T> plan;
    private final List<Ticket<T>> active = new ArrayList<>(2);
    private final long deadline;
    private final int[] failures = new int[Failure.values().length];
    private int next;
    private boolean stopped;
    EpisodeAttemptQueue(List<T> plan, long now, long budget) {
        this.plan = new ArrayList<>(plan);
        this.deadline = now + budget;
    }

    long remaining(long now, long reserve) { return Math.max(0, deadline - now - reserve); }
    boolean expired(long now) { return now >= deadline; }
    boolean done() { return stopped || (next == plan.size() && active.isEmpty()); }
    int count() { return plan.size(); }
    Ticket<T> take(long now, int parallelism) {
        if (stopped || expired(now) || active.size() >= Math.min(2, parallelism) || next >= plan.size()) return null;
        Ticket<T> ticket = new Ticket<>(plan.get(next), next++);
        active.add(ticket);
        return ticket;
    }
    boolean live(Ticket<T> t, Stage stage, long now) {
        return !stopped && !expired(now) && t.stage == stage && active.contains(t);
    }
    boolean prepare(Ticket<T> t, long now) {
        if (!live(t, Stage.RESOLVE, now)) return false;
        t.stage = Stage.PREPARE;
        return true;
    }
    // A cache miss on the server is still the same attempt, with the same deadline and slot.
    boolean refresh(Ticket<T> t, boolean cached, boolean root, int status, long now) {
        if (!cached || !root || (status != 404 && status != 410)
                || !live(t, Stage.PREPARE, now) || t.refreshed) return false;
        t.refreshed = true;
        t.stage = Stage.RESOLVE;
        return true;
    }
    boolean win(Ticket<T> t, long now) {
        if (!live(t, Stage.PREPARE, now)) return false;
        stop();
        t.stage = Stage.READY;
        return true;
    }
    boolean fail(Ticket<T> t, Failure why, long now) {
        if (stopped || expired(now) || !active.remove(t)) return false;
        t.stage = Stage.STOPPED;
        record(why);
        return true;
    }
    void record(Failure why) { failures[why.ordinal()]++; }
    String explanation() {
        StringBuilder b = new StringBuilder();
        for (Failure f : Failure.values()) {
            if (failures[f.ordinal()] == 0) continue;
            if (b.length() > 0) b.append('\n');
            b.append(f.label);
            if (failures[f.ordinal()] > 1) b.append("（").append(failures[f.ordinal()]).append(" 条）");
        }
        return b.length() == 0 ? Failure.NO_ROUTE.label : b.toString();
    }
    void stop() {
        stopped = true;
        for (Ticket<T> ticket : active) ticket.stage = Stage.STOPPED;
        active.clear();
    }
}

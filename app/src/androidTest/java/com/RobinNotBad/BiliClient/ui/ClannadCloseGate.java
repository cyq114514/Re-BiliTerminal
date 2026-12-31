package com.RobinNotBad.BiliClient.ui;

/** Test-only policy: a lifecycle event is a hint, never proof of closure. */
final class ClannadCloseGate {
    static final long CLOSE_MS = 8000;
    // One safety observation for a silent/missed relevant event, still inside
    // the original absolute gate. Leave 500 ms for the ordinary main queue.
    static final long FINAL_SAMPLE_LEAD_MS = 500;
    private final Object page, about, root, family;
    private boolean backIssued, begun, cancelled, queued, sampling, rejected;
    private boolean finalConsidered, finalPosted;
    private long backAt, beganAt, deadline, sampleStart, signalAt, queuedAt;
    private long completeAt = -1, lastSampleAt = -1, maxQueueMs, maxReadMs;
    private int signals, posts, samples;
    private String pending = "尚未检查", lastSignal = "none";

    ClannadCloseGate(Object page, Object about, Object root, Object family) {
        this.page = page;
        this.about = about;
        this.root = root;
        this.family = family;
    }

    synchronized void beforeBack(long now) {
        if (backIssued || cancelled) throw new AssertionError("duplicate close observation");
        backIssued = true;
        backAt = now;
    }

    /** Start exactly at the existing after-About-resume checkpoint. */
    synchronized void begin(long now) {
        if (!backIssued || begun || cancelled || now < backAt)
            throw new AssertionError("invalid close observation start");
        begun = true;
        beganAt = now;
        deadline = now + CLOSE_MS;
    }

    /** A real event or the single initial snapshot permits one coalesced main post. */
    synchronized boolean signal(String cause, long now) {
        signals++;
        lastSignal = cause;
        signalAt = now;
        if (!begun || cancelled || rejected || now < beganAt || now >= deadline) return false;
        // Do not return a stale complete snapshot after a newer relevant event.
        completeAt = -1;
        if (queued) return false;
        queued = true;
        queuedAt = now;
        posts++;
        return true;
    }

    /** At most one final observation; never replay a pending/complete event. */
    synchronized boolean requestFinalSample(long now) {
        if (!begun || cancelled || rejected || finalConsidered || now >= deadline
                || now < deadline - FINAL_SAMPLE_LEAD_MS || complete(now)) return false;
        finalConsidered = true;
        if (queued || sampling) return false; // existing actual observation suffices
        finalPosted = signal("final-before-deadline", now);
        return finalPosted;
    }

    /** Wake once at the last bounded observation point, otherwise at the original deadline. */
    synchronized long waitBudget(long now) {
        long left = remaining(now);
        if (left <= 0 || finalConsidered) return left;
        long untilFinal = deadline - FINAL_SAMPLE_LEAD_MS - now;
        return untilFinal > 0 ? Math.min(left, untilFinal) : left;
    }

    synchronized void postRejected() {
        queued = false;
        rejected = true;
        pending = "主线程无法提交退出检查";
        notifyAll();
    }

    /** Expired/cancelled callbacks cannot inspect views. */
    synchronized boolean startSample(long now) {
        if (!queued) return false;
        queued = false;
        if (!begun || cancelled || rejected || now < beganAt || now >= deadline) {
            if (!cancelled && !rejected) pending = "主线程检查已过期";
            notifyAll();
            return false;
        }
        sampling = true;
        sampleStart = now;
        maxQueueMs = Math.max(maxQueueMs, now - queuedAt);
        return true;
    }

    synchronized void observe(Object actualPage, Object actualAbout, Object actualRoot,
                              Object actualFamily, boolean aboutResumed, boolean destroyed,
                              boolean finishing, boolean attached, boolean focused,
                              boolean motion, long startedAt, long finishedAt) {
        if (!sampling || sampleStart != startedAt || cancelled || rejected) return;
        sampling = false;
        completeAt = -1;
        samples++;
        lastSampleAt = finishedAt;
        maxReadMs = Math.max(maxReadMs, finishedAt - startedAt);
        if (startedAt < beganAt || finishedAt < startedAt || finishedAt >= deadline)
            pending = "主线程检查已过期";
        else if (page != actualPage || about != actualAbout || root != actualRoot || family != actualFamily)
            pending = "页面观察对象已变化";
        else if (!aboutResumed) pending = "关于页未保持 RESUMED";
        else if (!destroyed) pending = "页面还没有销毁（isFinishing=" + finishing + "）";
        else if (attached) pending = "页面视图仍挂在窗口上";
        else if (focused) pending = "页面仍持有窗口焦点";
        else if (motion) pending = "页面仍有动画运行中";
        else {
            pending = null;
            completeAt = finishedAt;
        }
        notifyAll();
    }

    synchronized void sampleFailed() {
        sampling = false;
        rejected = true;
        pending = "主线程退出检查异常";
        notifyAll();
    }

    synchronized boolean complete(long now) {
        return begun && !cancelled && !rejected && !queued && !sampling
                && completeAt >= beganAt && now >= completeAt && now < deadline;
    }

    synchronized long remaining(long now) {
        return begun && !cancelled && !rejected ? Math.max(0L, deadline - now) : 0L;
    }

    synchronized String failure(long now) {
        if (cancelled) return "退出观察已取消";
        if (rejected) return pending;
        if (completeAt >= beganAt && now >= deadline) return "退出检查结果已过期";
        if (queued || sampling) return "主线程未及时返回退出检查";
        return pending == null ? "退出检查结果已过期" : pending;
    }

    synchronized String diagnostics() {
        return "back=" + backAt + " begin=" + beganAt + " deadline=" + deadline
                + " signals=" + signals + " posts=" + posts + " samples=" + samples
                + " lastSignal=" + lastSignal + " signalAt=" + signalAt
                + " lastSampleStart=" + sampleStart + " lastSample=" + lastSampleAt
                + " maxQueueMs=" + maxQueueMs + " maxReadMs=" + maxReadMs
                + " pending=" + pending + " queued=" + queued + " sampling=" + sampling
                + " complete=" + completeAt + " finalConsidered=" + finalConsidered
                + " finalPosted=" + finalPosted;
    }

    synchronized void cancel() {
        cancelled = true;
        queued = false;
        sampling = false;
        completeAt = -1;
        notifyAll();
    }
}

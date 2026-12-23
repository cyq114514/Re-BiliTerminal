package com.RobinNotBad.BiliClient.activity.player;

/** 主线程持有。每次失败都使当前连接和迟到的取 token 回调失效。 */
final class LiveDanmuSession {
    static final long HEARTBEAT_MS = 25_000;
    private int generation;
    private int failures;
    private long lastReply;
    private boolean authenticated;

    int start() {
        failures = 0;
        return next();
    }

    private int next() {
        authenticated = false;
        return ++generation;
    }

    boolean current(int id) {
        return id == generation;
    }

    boolean authenticate(int id, long now) {
        if (!current(id) || authenticated) return false;
        authenticated = true;
        lastReply = now;
        return true;
    }

    void reply(int id, long now) {
        if (current(id) && authenticated) {
            lastReply = now;
            failures = 0;
        }
    }

    boolean expired(int id, long now) {
        return current(id) && (!authenticated || now - lastReply >= 2 * HEARTBEAT_MS);
    }

    long retryDelay(int id) {
        if (!current(id)) return -1;
        next();
        long delay = Math.min(30_000L, 1000L << failures);
        failures = Math.min(5, failures + 1);
        return delay;
    }

    int generation() {
        return generation;
    }
}

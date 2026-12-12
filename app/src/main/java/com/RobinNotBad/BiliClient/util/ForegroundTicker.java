package com.RobinNotBad.BiliClient.util;

import android.os.Handler;
import android.os.Looper;

/** 只由页面的主线程生命周期启停；退出后不保留待执行的周期任务。 */
public final class ForegroundTicker {
    interface Scheduler {
        void post(Runnable callback, long delay);
        void remove(Runnable callback);
    }

    private final Scheduler scheduler;
    private final long period;
    private final Runnable action;
    private final Runnable tick = this::runTick;
    private boolean running;

    public ForegroundTicker(long period, Runnable action) {
        this(mainScheduler(), period, action);
    }

    ForegroundTicker(Scheduler scheduler, long period, Runnable action) {
        this.scheduler = scheduler;
        this.period = period;
        this.action = action;
    }

    public void start(boolean immediately) {
        if (running) return;
        running = true;
        scheduler.post(tick, immediately ? 0 : period);
    }

    public void stop() {
        running = false;
        scheduler.remove(tick);
    }

    private void runTick() {
        if (!running) return;
        action.run();
        if (running) {
            // action 可能触发停止再启动；确保队列中始终只留一个下一轮。
            scheduler.remove(tick);
            scheduler.post(tick, period);
        }
    }

    private static Scheduler mainScheduler() {
        Handler handler = new Handler(Looper.getMainLooper());
        return new Scheduler() {
            @Override public void post(Runnable callback, long delay) {
                handler.postDelayed(callback, delay);
            }
            @Override public void remove(Runnable callback) {
                handler.removeCallbacks(callback);
            }
        };
    }
}

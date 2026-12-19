package com.RobinNotBad.BiliClient.activity.player;

import android.os.Handler;
import android.os.SystemClock;

/** 主线程使用。取流和准备分别计时，每次起播最多自动重取一次单文件。 */
final class PlaybackStartup {
    static final long TIMEOUT_MS = 25_000;
    private final Handler handler;
    private Runnable pending;
    private long started;
    private boolean retried;

    PlaybackStartup(Handler handler) {
        this.handler = handler;
    }

    void watch(Runnable timeout) {
        cancel();
        started = SystemClock.uptimeMillis();
        pending = () -> {
            pending = null;
            timeout.run();
        };
        handler.postDelayed(pending, TIMEOUT_MS);
    }

    /**
     * IJK's JNI throws OutOfMemoryError for native prepare allocation failures,
     * including when it cannot start a worker. Do not spend more resources on
     * an automatic retry; the caller retires the failed instance.
     */
    boolean submitNativePrepare(Runnable prepare) {
        try {
            prepare.run();
            return true;
        } catch (OutOfMemoryError nativeResourceFailure) {
            cancel();
            retried = true;
            return false;
        }
    }

    boolean canRetryEarly() {
        return pending != null && SystemClock.uptimeMillis() - started >= 5_000;
    }

    void cancel() {
        if (pending != null) handler.removeCallbacks(pending);
        pending = null;
    }

    boolean takeRetry() {
        if (retried) return false;
        retried = true;
        return true;
    }

    void reset() {
        cancel();
        retried = false;
    }
}

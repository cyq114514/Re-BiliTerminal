package com.RobinNotBad.BiliClient.activity.player;

import android.os.Handler;

/** 主线程起播占位。独立于网络缓冲，避免 BUFFERING_END 比画面先到时提前收起。 */
final class FirstFrameLoading {
    private final Handler handler;
    private final Runnable onFinished;
    private final Runnable timeout = this::finish;
    private boolean pending;
    private boolean texture;

    FirstFrameLoading(Handler handler, Runnable onFinished) {
        this.handler = handler;
        this.onFinished = onFinished;
    }

    void begin(boolean texture) {
        cancel();
        this.texture = texture;
        pending = true;
        // 无视频轨或设备漏发回调时不要永久挡住播放器。
        handler.postDelayed(timeout, 5000);
    }

    boolean active() {
        return pending;
    }

    void update(boolean layoutReady, boolean textureUpdated, boolean rendered) {
        if (pending && layoutReady && (texture ? textureUpdated : rendered)) finish();
    }

    void finish() {
        if (!pending) return;
        cancel();
        onFinished.run();
    }

    void cancel() {
        if (pending) handler.removeCallbacks(timeout);
        pending = false;
    }
}

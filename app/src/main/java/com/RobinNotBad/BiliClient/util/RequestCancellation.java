package com.RobinNotBad.BiliClient.util;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一次加载/请求的取消令牌（对齐 Revival 的 RequestCancellation 思路：取消属于单次请求，
 * 不属于共享的 HTTP client）。
 *
 * <p>本项目的网络层（{@link NetWorkUtil}）对外只暴露「请求→响应」，不暴露 {@code okhttp3.Call}，
 * 所以这里不提供 {@code Call.cancel()}：真正被取消的是<b>多段循环</b>与<b>后续排队工作</b>。
 * 以弹幕为例，长视频要串行拉 10~40 个分段，退出播放页后不该继续把剩下的段拉完。
 */
public final class RequestCancellation {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public boolean isCancelled() {
        return cancelled.get();
    }

    /** 取消；可重复调用 */
    public void cancel() {
        cancelled.set(true);
    }

    /** 检查点：已取消就抛 {@link InterruptedException}，把调用栈交还给调用方 */
    public void throwIfCancelled() throws InterruptedException {
        if (cancelled.get()) throw new InterruptedException("cancelled");
    }
}

package com.RobinNotBad.BiliClient.activity.player;

import com.RobinNotBad.BiliClient.util.LyricProvider;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;

/**
 * 播放器歌词后台任务协调器：每个播放页实例持有一个。
 *
 * <p>所有文件读取、歌词解析、网络请求、写本地 sidecar 都在固定线程池执行，主线程只更新
 * 状态和提交任务。每次请求带递增代际与曲目 key；切歌、清空或退出页面会取消旧任务并
 * 使旧代际失效——旧曲目迟到的结果既不写本地歌词，也不回填到新曲目的 UI。
 */
final class LyricLoadCoordinator {

    interface Poster {
        void post(Runnable task);
    }

    interface Cancelled {
        boolean isCancelled();
    }

    interface Loader {
        /** 后台执行加载；通过 cancelled 在耗时步骤之间及时放弃过期请求。 */
        LyricProvider.Lyrics load(Cancelled cancelled);

        /** 仅当请求仍为当前代际时在后台调用；可写本地歌词 sidecar 等副作用。 */
        void commit(LyricProvider.Lyrics lyrics);
    }

    interface Callback {
        void onLoaded(int generation, String key, LyricProvider.Lyrics lyrics);
    }

    private final Poster poster;
    private final ExecutorService executor;
    private final Object commitLock = new Object();
    private final Object stateLock = new Object();
    private volatile int generation;
    private volatile String activeKey = "";
    private volatile boolean closed;
    private Future<?> running;

    LyricLoadCoordinator(Poster poster) {
        this.poster = poster;
        this.executor = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "player-lyrics");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** 开始新请求：取消上一请求并使旧代际失效。返回本次代际，页面已关闭时返回 0。 */
    int start(final String key, final Loader loader, final Callback callback) {
        final String requestKey = key == null ? "" : key;
        synchronized (commitLock) {
            synchronized (stateLock) {
                if (closed) return 0;
                cancelRunningLocked();
                activeKey = requestKey;
                final int gen = generation + 1;
                generation = gen;
                try {
                    running = executor.submit(() -> execute(gen, requestKey, loader, callback));
                } catch (RejectedExecutionException ignored) {
                    running = null;
                }
                return gen;
            }
        }
    }

    /** 清空当前曲目歌词时取消未完成任务，旧代际之后的提交与回填都会被拒绝。 */
    void cancelPending() {
        synchronized (commitLock) {
            synchronized (stateLock) {
                cancelRunningLocked();
                activeKey = "";
                generation = generation + 1;
            }
        }
    }

    /** 播放页销毁：取消任务、拒绝后续提交并关闭线程池；之后旧结果不会提交或回填。 */
    void close() {
        synchronized (commitLock) {
            synchronized (stateLock) {
                closed = true;
                activeKey = "";
                generation = generation + 1;
                cancelRunningLocked();
            }
        }
        executor.shutdownNow();
    }

    private void cancelRunningLocked() {
        if (running != null) {
            running.cancel(true);
            running = null;
        }
    }

    private boolean isCurrent(int gen, String key) {
        return !closed && gen == generation && key != null && key.equals(activeKey);
    }

    private void execute(final int gen, final String key, final Loader loader, final Callback callback) {
        if (!isCurrent(gen, key)) return;
        LyricProvider.Lyrics loaded = null;
        boolean failed = false;
        try {
            loaded = loader.load(() -> !isCurrent(gen, key) || Thread.currentThread().isInterrupted());
        } catch (Throwable ignored) {
            failed = true;
        }
        if (!isCurrent(gen, key)) return;
        if (loaded == null) loaded = new LyricProvider.Lyrics();
        final LyricProvider.Lyrics result = loaded;
        synchronized (commitLock) {
            if (!isCurrent(gen, key)) return;
            if (!failed && loader != null) {
                try {
                    loader.commit(result);
                } catch (Throwable ignored) {
                }
            }
            if (!isCurrent(gen, key)) return;
        }
        try {
            poster.post(() -> {
                if (!isCurrent(gen, key)) return;
                try {
                    callback.onLoaded(gen, key, result);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }
}

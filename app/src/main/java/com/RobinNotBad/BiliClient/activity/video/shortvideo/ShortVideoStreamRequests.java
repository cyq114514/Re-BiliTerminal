package com.RobinNotBad.BiliClient.activity.video.shortvideo;

import com.RobinNotBad.BiliClient.api.ShortVideoFeedApi.StreamResult;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/** 单个短视频视图会话的取流调度器：状态只在主线程读写，后台只返回不可变结果。 */
final class ShortVideoStreamRequests {
    private static final int CACHE_LIMIT = 12;
    private static final int MAX_RUNNING = 2;

    static final class Key {
        final long aid;
        final long cid;
        final int quality;

        Key(long aid, long cid, int quality) {
            this.aid = aid;
            this.cid = cid;
            this.quality = quality;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Key)) return false;
            Key key = (Key) other;
            return aid == key.aid && cid == key.cid && quality == key.quality;
        }

        @Override public int hashCode() {
            return ((int) (aid ^ (aid >>> 32)) * 31 + (int) (cid ^ (cid >>> 32))) * 31 + quality;
        }
    }

    interface Loader {
        StreamResult load(Key key);
    }

    interface Completion {
        void accept(StreamResult result);
    }

    private final Executor worker;
    private final Executor main;
    private final Loader loader;
    private final Set<Key> running = new HashSet<>();
    private final LinkedHashSet<Key> upcoming = new LinkedHashSet<>();
    private final Set<Key> speculativeAttempted = new HashSet<>();
    private final LinkedHashMap<Key, StreamResult> cache = new LinkedHashMap<>(16, 0.75f, true);
    private Key currentKey;
    private Completion current;
    private Key bufferedKey;
    private Completion buffered;
    private volatile boolean closed;

    ShortVideoStreamRequests(Executor worker, Executor main, Loader loader) {
        this.worker = worker;
        this.main = main;
        this.loader = loader;
    }

    void requestCurrent(Key key, Completion completion) {
        if (closed) return;
        currentKey = key;
        current = completion;
        StreamResult existing = cache.get(key);
        if (existing != null) deliver(key, existing);
        pump();
    }

    void setUpcoming(List<Key> keys) {
        if (closed) return;
        upcoming.clear();
        upcoming.addAll(keys);
        speculativeAttempted.retainAll(upcoming);
        if (bufferedKey != null && !upcoming.contains(bufferedKey)) clearPrebuffer();
        // 下一次 foreground request 才调度；不让旧可见条目之后的窗口抢跑。
    }

    void requestPrebuffer(Key key, Completion completion) {
        if (closed) return;
        if (speculativeAttempted.contains(key) && !running.contains(key) && !cache.containsKey(key)) return;
        bufferedKey = key;
        buffered = completion;
        StreamResult existing = cache.get(key);
        if (existing != null) deliver(key, existing);
        pump();
    }

    /** An exhausted signed response must not satisfy a retry or its cid=0 alias. */
    void forget(StreamResult exhausted) {
        if (exhausted == null) return;
        java.util.Iterator<StreamResult> it = cache.values().iterator();
        while (it.hasNext()) if (it.next() == exhausted) it.remove();
    }

    void clearPrebuffer() {
        bufferedKey = null;
        buffered = null;
    }

    void clearWindow() {
        currentKey = null;
        current = null;
        clearPrebuffer();
        upcoming.clear();
        speculativeAttempted.clear();
    }

    void close() {
        closed = true;
        clearWindow();
        cache.clear();
        running.clear();
    }

    private void pump() {
        if (closed || running.size() >= MAX_RUNNING) return;
        if (current != null && !running.contains(currentKey)) start(currentKey);
        if (running.size() >= MAX_RUNNING) return;

        // 同时最多一个非当前条目的任务，给新可见条目保留一个名额。
        for (Key key : running) {
            if (!key.equals(currentKey)) return;
        }
        if (buffered != null && startSpeculative(bufferedKey)) return;
        for (Key key : upcoming) {
            if (startSpeculative(key)) return;
        }
    }

    private boolean startSpeculative(Key key) {
        if (running.contains(key) || cache.containsKey(key) || !speculativeAttempted.add(key)) return false;
        start(key);
        return true;
    }

    private void start(Key key) {
        running.add(key);
        worker.execute(() -> {
            if (closed) return;
            StreamResult result;
            try {
                result = loader.load(key);
            } catch (RuntimeException e) {
                result = StreamResult.failure("取流失败：" + e.getClass().getSimpleName());
            }
            StreamResult loaded = result;
            main.execute(() -> finish(key, loaded));
        });
    }

    private void finish(Key key, StreamResult result) {
        if (closed) return;
        running.remove(key);
        if (result.isSuccess()) {
            cache.put(key, result);
            // 同一条目补齐 cid 后，也应命中已经取过的结果。
            if (key.cid == 0 && result.cid > 0) {
                cache.put(new Key(key.aid, result.cid, key.quality), result);
            }
            while (cache.size() > CACHE_LIMIT) cache.remove(cache.keySet().iterator().next());
        }
        deliver(key, result);
        pump();
    }

    private void deliver(Key key, StreamResult result) {
        if (key.equals(currentKey) && current != null) {
            Completion receiver = current;
            current = null;
            receiver.accept(result);
        }
        if (key.equals(bufferedKey) && buffered != null) {
            Completion receiver = buffered;
            clearPrebuffer();
            receiver.accept(result);
        }
    }
}

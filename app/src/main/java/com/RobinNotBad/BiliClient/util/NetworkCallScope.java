package com.RobinNotBad.BiliClient.util;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/** Lets a bounded background task cancel only the OkHttp calls it owns, including response reads. */
public final class NetworkCallScope {
    private final List<Call> active = new ArrayList<>();
    private static final ThreadLocal<NetworkCallScope> CURRENT = new ThreadLocal<>();
    private final CountDownLatch cancelled = new CountDownLatch(1);

    public interface Binding extends AutoCloseable {
        @Override void close();
    }

    /** 在同一 worker 上嵌套时，离开作用域恢复上层任务。 */
    public Binding bind() {
        NetworkCallScope previous = CURRENT.get();
        CURRENT.set(this);
        return () -> {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        };
    }

    public static Call scopedCall(OkHttpClient client, Request request) {
        NetworkCallScope scope = CURRENT.get();
        return scope == null ? client.newCall(request) : scope.newCall(client, request);
    }

    public static boolean cancellingScope() {
        NetworkCallScope scope = CURRENT.get();
        return scope != null && scope.isCancelled();
    }

    static void retryDelay(long millis) throws InterruptedException, IOException {
        NetworkCallScope scope = CURRENT.get();
        if (scope == null) Thread.sleep(millis);
        else if (scope.cancelled.await(millis, TimeUnit.MILLISECONDS)) throw new IOException("请求已取消");
    }

    public Call newCall(OkHttpClient client, Request request) {
        Call call = client.newCall(request);
        synchronized (active) {
            if (!isCancelled()) {
                active.add(call);
                return call;
            }
        }
        call.cancel();
        return call;
    }

    public boolean isCancelled() { return cancelled.getCount() == 0; }

    public void cancel() { cancelWith(Runnable::run); }

    /** Mark cancelled immediately (including retry waits); close active TLS sockets on cleanup. */
    public void cancelWith(java.util.concurrent.Executor cleanup) {
        List<Call> calls;
        synchronized (active) {
            if (isCancelled()) return;
            cancelled.countDown();
            calls = new ArrayList<>(active);
            active.clear();
        }
        if (!calls.isEmpty()) cleanup.execute(() -> {
            for (Call call : calls) call.cancel();
        });
    }

    public void finish() {
        synchronized (active) {
            active.clear();
        }
    }
}

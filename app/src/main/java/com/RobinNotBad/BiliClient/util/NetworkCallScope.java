package com.RobinNotBad.BiliClient.util;

import java.util.ArrayList;
import java.util.List;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/** Lets a bounded background task cancel only the OkHttp calls it owns, including response reads. */
public final class NetworkCallScope {
    private final List<Call> active = new ArrayList<>();
    private volatile boolean cancelled;

    public Call newCall(OkHttpClient client, Request request) {
        Call call = client.newCall(request);
        synchronized (active) {
            if (!cancelled) {
                active.add(call);
                return call;
            }
        }
        call.cancel();
        return call;
    }

    public boolean isCancelled() { return cancelled; }

    public void cancel() {
        List<Call> calls;
        synchronized (active) {
            if (cancelled) return;
            cancelled = true;
            calls = new ArrayList<>(active);
            active.clear();
        }
        for (Call call : calls) call.cancel();
    }

    public void finish() {
        synchronized (active) {
            active.clear();
        }
    }
}

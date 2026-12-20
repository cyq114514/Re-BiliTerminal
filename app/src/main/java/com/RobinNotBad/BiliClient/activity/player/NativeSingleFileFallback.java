package com.RobinNotBad.BiliClient.activity.player;

import okhttp3.HttpUrl;

/** One startup transport retry per playback selection; automatic URL refresh cannot rearm it. */
final class NativeSingleFileFallback {
    private boolean spent;
    private String pending;

    boolean claim(String url, boolean directSingleFile, boolean prepared, boolean startupError) {
        if (spent || !directSingleFile || prepared || !startupError) return false;
        HttpUrl parsed = url == null ? null : HttpUrl.parse(url);
        if (parsed == null || !parsed.username().isEmpty() || !parsed.password().isEmpty()
                || parsed.fragment() != null) return false;
        spent = true;
        pending = url;
        return true;
    }

    boolean consume(String url) {
        boolean match = pending != null && pending.equals(url);
        pending = null;
        return match;
    }

    void sourceChanged() {
        pending = null;
    }

    void reset() {
        spent = false;
        pending = null;
    }
}

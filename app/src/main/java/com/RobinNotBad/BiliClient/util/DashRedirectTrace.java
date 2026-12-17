package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.SystemClock;
import java.io.File;
import java.util.UUID;

/** Local-only, bounded experiment journal. There is deliberately no URL or free-text field. */
public final class DashRedirectTrace {
    public static final String KEY_REUSE = "dash_redirect_lab_reuse";
    public static final int SESSION = 0, SOURCE = 1, PREPARED = 2, SEEK = 3,
            BUFFER_START = 4, BUFFER_END = 5, VIDEO_NOTIFICATION = 6, VIDEO_SEEK_NOTIFICATION = 7,
            SIZE = 8, CLOSED = 9, GET = 10, HEADERS = 11, FIRST_BODY = 12, TRANSFER = 13,
            DNS = 14, TCP = 15, TLS = 16, CONNECTION = 17, REDIRECT_DECISION = 18,
            CACHE_DECISION = 19, FAILURE = 20;
    private static final int MAX_EVENTS = 700;

    private final Context context;
    private final String id = UUID.randomUUID().toString();
    private final long startedMs = SystemClock.elapsedRealtime();
    private final StringBuilder records = new StringBuilder(4096);
    private int events;
    private int dropped;
    private long lastSaveMs;

    public DashRedirectTrace(Context context) {
        this.context = context.getApplicationContext();
        records.append("elapsed_ms,type,track,request,route,hop,x,y,z\n");
    }

    public static File directory(Context context) {
        return new File(context.getFilesDir(), "terminal");
    }

    public synchronized void event(int type, int track, long request, int route, int hop,
                                   long x, long y, long z) {
        if (events >= MAX_EVENTS) {
            dropped++;
            return;
        }
        records.append(SystemClock.elapsedRealtime() - startedMs).append(',').append(type)
                .append(',').append(track).append(',').append(request).append(',').append(route)
                .append(',').append(hop).append(',').append(x).append(',').append(y).append(',').append(z).append('\n');
        events++;
    }

    public void player(int type, long x, long y, long z) {
        event(type, -1, 0, -1, -1, x, y, z);
    }

    /** Snapshots are rate-limited on network events; playback milestones can force a checkpoint. */
    public synchronized void checkpoint(boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastSaveMs < 2000L) return;
        lastSaveMs = now;
        PlaybackDiagnosticsLog.save(directory(context), id, records.toString() + "dropped=" + dropped, null);
    }
}

package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.SystemClock;
import java.io.File;
import java.util.UUID;

/** Only fixed event names and numeric fields; no headers, IDs of videos, URLs or account fields. */
public final class DashCoreTrace {
    public static final String KEY_PARALLEL = "player_dash_parallel_prefetch";
    public static final String KEY_MODE = "player_dash_core";
    public static final String KEY_DIAGNOSTICS = "player_dash_core_diagnostics";
    public static final int INDEXED_MODE = 1;
    private static final int MAX_EVENTS = 1800;
    private final Context app;
    private final String id = UUID.randomUUID().toString();
    private final long start = SystemClock.elapsedRealtime();
    private final StringBuilder rows = new StringBuilder("elapsed_ms,event,track,request,a,b,c\n");
    private int events, dropped;
    private long checkpoint;

    public DashCoreTrace(Context context) { app = context.getApplicationContext(); }
    public static File directory(Context context) { return new File(context.getFilesDir(), "terminal"); }

    public synchronized void player(String name, long a, long b, long c) {
        append(name, '-', 0, a, b, c);
        persist(true);
    }
    public synchronized void network(String name, boolean video, long id, long a, long b, long c) {
        append(name, video ? 'v' : 'a', id, a, b, c);
        persist(false);
    }
    private void append(String name, char track, long request, long a, long b, long c) {
        if (events >= MAX_EVENTS) { dropped++; return; }
        rows.append(SystemClock.elapsedRealtime() - start).append(',').append(name)
                .append(',').append(track).append(',').append(request).append(',')
                .append(a).append(',').append(b).append(',').append(c).append('\n');
        events++;
    }
    private void persist(boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && now - checkpoint < 2000L) return;
        checkpoint = now;
        DashCoreDiagnosticsLog.save(directory(app), id, rows.toString() + "dropped=" + dropped, null);
    }
}

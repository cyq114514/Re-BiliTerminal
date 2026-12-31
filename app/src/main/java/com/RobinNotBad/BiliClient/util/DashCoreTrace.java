package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.SystemClock;
import java.io.File;
import java.util.UUID;

/** Only fixed event names and numeric fields; no headers, IDs of videos, URLs or account fields. */
public final class DashCoreTrace {
    public static final String KEY_PARALLEL = "player_dash_parallel_prefetch";
    public static final String KEY_DIAGNOSTICS = "player_dash_core_diagnostics";
    private final Context app;
    private final String id = UUID.randomUUID().toString();
    private final long start = SystemClock.elapsedRealtime();
    private final DashCoreTraceRows rows = new DashCoreTraceRows();
    private long checkpoint;
    private boolean sealed;

    public DashCoreTrace(Context context) { app = context.getApplicationContext(); }
    public static File directory(Context context) { return new File(context.getFilesDir(), "terminal"); }

    public synchronized void player(String name, long a, long b, long c) {
        if (sealed) return;
        if ("closed".equals(name)) sealed = true;
        append(name, '-', 0, a, b, c);
        persist(true);
    }
    public synchronized void network(String name, boolean video, long id, long a, long b, long c) {
        if (sealed) return;
        append(name, video ? 'v' : 'a', id, a, b, c);
        persist(false);
    }
    /** The duration is the onPrepared native sample; no new blocking JNI clock lookup. */
    public synchronized void nativeCompletion(long position, long nativeDuration, long declaredDuration,
                                              long state, long generation, long videoGap, long audioGap) {
        if (sealed) return;
        append("native_completion", '-', 0, position, nativeDuration, declaredDuration);
        append("native_completion_state", '-', 0, state, videoGap, audioGap);
        append("native_completion_generation", '-', 0, generation, 0, 0);
        persist(true);
    }
    private void append(String name, char track, long request, long a, long b, long c) {
        rows.add(SystemClock.elapsedRealtime() - start, name, track, request, a, b, c);
    }
    private void persist(boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && now - checkpoint < 2000L) return;
        checkpoint = now;
        DashCoreDiagnosticsLog.save(directory(app), id, rows.snapshot(), null);
    }
}

package com.RobinNotBad.BiliClient.classic.diag;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Experimental, local-only telemetry. The app's ordinary crash/sync/upload services are NOT
 * output sinks. The caller pays for a timestamp and bounded enqueue, never JSON, device probes,
 * log formatting, compression or disk writes. A saturated queue discards samples, not playback.
 */
public final class ClassicDiag {
    private ClassicDiag() {}
    private static final String PREFS = "classic_lab_diagnostics_v1";
    private static final int MAX_PENDING = 256;
    private static final long MIB = 1024L * 1024;
    private static final AtomicInteger pending = new AtomicInteger();
    private static final AtomicReference<String> current = new AtomicReference<>("");
    private static final ScheduledThreadPoolExecutor writer = new ScheduledThreadPoolExecutor(1, task -> {
        Thread t = new Thread(task, "classic-diagnostics");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.setDaemon(true);
        return t;
    });
    private static final Map<String, SessionJournal> sessions = new LinkedHashMap<>(); // writer thread only
    private static final java.util.concurrent.ConcurrentMap<String,AtomicInteger> lost =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean on = true;
    private static volatile int detail = 1;
    private static volatile int limit = 16;
    private static volatile Context app;
    private static SharedPreferences prefs;
    private static File root;
    private static volatile boolean failed;
    private static volatile Thread worker;
    private static volatile Map<String,Object> device;
    private static int ticks;
    private static boolean scheduled;

    /** The Application calls this once in its normal process, after its normal crash handler. */
    public static synchronized void install(Context context) {
        if (app != null || context == null) return;
        Context application = context.getApplicationContext();
        if (application == null) application = context;
        prefs = application.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        on = prefs.getBoolean("enabled", true);
        detail = clampLevel(prefs.getInt("detail", 1));
        limit = clampLimit(prefs.getInt("limit_mib", 16));
        root = new File(application.getFilesDir(), "classic-lab-sessions");
        final Context source = application;
        writer.execute(() -> {
            worker = Thread.currentThread();
            try {
                SessionJournal.recover(root);
                prune(false);
            } catch (RuntimeException problem) { failed = true; }
        });
        app = source;
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        if (old != null) Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                if (on && thread != worker && !active().isEmpty()) {
                    String id = active();
                    long now = System.nanoTime();
                    Future<?> fatal = writer.submit(() -> {
                        record(id, "fatal", now, SafeEvent.failure("fatal", error));
                        finish(id, "crash", false);
                    });
                    // Only the already-failing thread may briefly wait. Never indefinitely delay the app handler.
                    fatal.get(180, TimeUnit.MILLISECONDS);
                }
            } catch (Throwable ignored) {
                // The existing uncaught-exception policy must always run.
            } finally { old.uncaughtException(thread, error); }
        });
    }

    // Do not wake the watch twice per second when nobody is playing or recording.
    private static void scheduleFlush() {
        if (scheduled || sessions.isEmpty()) return;
        scheduled = true;
        writer.schedule(() -> {
            scheduled = false;
            if (sessions.isEmpty()) return;
            try {
                flush();
                if ((++ticks % 8) == 0) prune(false);
            } catch (IOException | RuntimeException problem) { failed = true; }
            finally { scheduleFlush(); }
        }, 500, TimeUnit.MILLISECONDS);
    }

    private static long fileBudget() {
        // Two generations, seven streams, up to two players plus atomic JSON snapshots.
        return Math.min(MIB, limit * MIB / 36);
    }

    private static int clampLevel(int level) { return level >= 0 && level <= 2 ? level : 1; }
    private static int clampLimit(int mib) { return mib == 8 || mib == 32 || mib == 64 ? mib : 16; }
    public static boolean enabled() { return on; }
    public static int level() { return detail; }
    public static int limitMiB() { return limit; }
    public static String active() { return current.get(); }
    public static boolean writeFailed() { return failed; }

    public static void setEnabled(boolean enabled) {
        on = enabled;
        prefs.edit().putBoolean("enabled", enabled).apply();
        if (!enabled) {
            current.set("");
            writer.execute(() -> {
                for (String id : new ArrayList<>(sessions.keySet())) finish(id, "disabled", true);
            });
        }
    }

    public static void setLevel(int value) {
        detail = clampLevel(value);
        prefs.edit().putInt("detail", detail).apply();
    }

    public static void setLimitMiB(int value) {
        limit = clampLimit(value);
        prefs.edit().putInt("limit_mib", limit).apply();
        writer.execute(() -> {
            for (SessionJournal session : sessions.values()) {
                try { session.resize(fileBudget()); }
                catch (IOException | RuntimeException failure) { failed = true; }
            }
            prune(false);
        });
    }

    /** Returns an opaque ID. Do not use account IDs, media keys, or resource URLs as IDs. */
    public static String begin(Context context, String kind) {
        if (app == null) install(context);
        if (!on || app == null) return "";
        long now = System.nanoTime();
        long wall = System.currentTimeMillis();
        String id = String.format(java.util.Locale.ROOT, "%013d", wall) + "-" +
                UUID.randomUUID().toString().replace("-", "").substring(0,16);
        current.set(id);
        lost.put(id, new AtomicInteger());
        writer.execute(() -> {
            try {
                if (!on) { lost.remove(id); return; }
                while (sessions.size() >= 2) finish(sessions.keySet().iterator().next(), "replaced", true);
                long perFile = fileBudget();
                Map<String,Object> info = device;
                if (info == null) {
                    info = ClassicDevice.base();
                }
                SessionJournal session = new SessionJournal(root, id, kind, wall, now,
                        ClassicDevice.withMemory(app, info), perFile);
                sessions.put(id, session);
                scheduleFlush();
                failed = false;
                if (device == null) {
                    try {
                        device = ClassicDevice.capture();
                        session.updateDevice(ClassicDevice.withMemory(app, device));
                    } catch (IOException | RuntimeException failure) { failed = true; }
                }
                prune(false);
            } catch (IOException | RuntimeException problem) {
                lost.remove(id);
                clearIfActive(id);
                failed = true;
            }
        });
        return id;
    }

    public static void event(String id, String type, Object... attrs) {
        if (!on || id == null || id.isEmpty() || type == null || !SafeEvent.EVENTS.contains(type)) return;
        if ("frame".equals(type) && (detail == 0 || (detail == 1 && !SafeEvent.frameMilestone(attrs)))) return;
        if (detail == 0 && ("sample".equals(type) || "sync".equals(type) || "option".equals(type))) return;
        AtomicInteger losses = lost.get(id);
        if (losses == null) return;
        int max = SessionJournal.CRITICAL.contains(type) ? MAX_PENDING : MAX_PENDING-32;
        if (pending.incrementAndGet() > max) {
            pending.decrementAndGet();
            losses.incrementAndGet();
            return;
        }
        long now = System.nanoTime();
        Object[] copy = attrs == null ? null : Arrays.copyOf(attrs, Math.min(96, attrs.length));
        writer.execute(() -> {
            try {
                record(id, type, now, SafeEvent.clean(copy));
            } catch (RuntimeException problem) { failed = true; }
            finally { pending.decrementAndGet(); }
        });
    }

    public static void error(String id, String phase, Throwable error) {
        if (!on || id == null || id.isEmpty() || error == null) return;
        AtomicInteger losses = lost.get(id);
        if (losses == null) return;
        if (pending.incrementAndGet() > MAX_PENDING) {
            pending.decrementAndGet();
            losses.incrementAndGet();
            return;
        }
        long now = System.nanoTime();
        writer.execute(() -> {
            try { record(id, "error", now, SafeEvent.failure(phase, error)); }
            catch (RuntimeException problem) { failed = true; }
            finally { pending.decrementAndGet(); }
        });
    }

    public static void end(String id, String reason) {
        if (id == null || id.isEmpty()) return;
        clearIfActive(id);
        writer.execute(() -> finish(id, reason, true));
    }

    private static void clearIfActive(String id) {
        String now = current.get();
        if (now.equals(id)) current.compareAndSet(now, "");
    }

    private static void record(String id, String type, long now, Map<String,Object> data) {
        SessionJournal journal = sessions.get(id);
        if (journal == null) return;
        try { journal.append(type, now, data); }
        catch (IOException | RuntimeException e) { failed = true; }
    }

    private static void tally(String id, SessionJournal journal) {
        AtomicInteger losses = lost.get(id);
        if (losses != null) journal.recordLoss(losses.getAndSet(0));
    }

    private static void finish(String id, String reason, boolean normal) {
        SessionJournal journal = sessions.remove(id);
        if (journal == null) { lost.remove(id); return; }
        tally(id, journal);
        lost.remove(id);
        try (SessionJournal close = journal) {
            if (normal) close.append("end", System.nanoTime(), SafeEvent.clean(new Object[]{"reason", reason}));
        } catch (IOException | RuntimeException problem) { failed = true; }
        prune(false);
    }

    private static void flush() throws IOException {
        for (Map.Entry<String,SessionJournal> entry : sessions.entrySet()) {
            tally(entry.getKey(), entry.getValue());
            entry.getValue().flush();
        }
    }

    private static void prune(boolean clear) {
        SessionJournal.prune(root, sessions.keySet(), limit * MIB, clear);
    }

    static <T> T barrier(Callable<T> task) throws IOException {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) throw new IOException("off UI only");
        try { return writer.submit(task).get(20, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
        catch (ExecutionException | TimeoutException e) { throw new IOException("journal not available"); }
    }

    public static final class History {
        public final String id, state;
        public final long bytes, startedMs;
        History(File dir) {
            id = dir.getName();
            state = SessionJournal.state(dir);
            bytes = SessionJournal.bytesIn(dir);
            startedMs = Long.parseLong(id.substring(0,13));
        }
    }

    /** Run on an I/O executor. Also acts as a barrier for events accepted before this invocation. */
    public static List<History> history() throws IOException {
        return barrier(() -> {
            flush();
            List<History> result = new ArrayList<>();
            for (File dir : SessionJournal.list(root)) result.add(new History(dir));
            return result;
        });
    }

    public static void clearHistory() throws IOException {
        barrier(() -> { prune(true); return null; });
    }

    static SessionJournal.Snapshot snapshot(boolean all) throws IOException {
        return barrier(() -> {
            flush();
            prune(false);
            return new SessionJournal.Snapshot(root, all);
        });
    }
}

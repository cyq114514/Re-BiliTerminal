package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.Looper;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.cache.DiskCache;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/** Explicit, owner-scoped cleanup of only Glide's private image disk cache. */
public final class GlideImageCacheCleaner {
    public enum Result {
        EMPTY, REMAINING, UNVERIFIED, REFUSED, FAILED, BUSY
    }

    private enum DiskState {
        EMPTY, NONEMPTY, UNSAFE
    }

    interface DirectoryAccess { boolean accessible(File directory); }
    interface ManualAction { Result run(); }

    public interface Completion { void done(Result result); }

    private static final Runner MANUAL = new Runner();
    // No startup thread or task. An explicitly confirmed request gets a single
    // short-lived worker, with a visible BUSY result rather than an unbounded queue.
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(0, 1, 0L,
            TimeUnit.SECONDS, new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "glide-manual-cleanup");
                thread.setDaemon(true);
                return thread;
            });
    private static final int MAX_ENTRIES = 4096;
    // Glide 4.13 uses one DiskLruCache value per SHA-256 key. Never follow directories,
    // symlinks or unexpected file names if the otherwise private cache has been corrupted.
    private static final Pattern VALUE = Pattern.compile("[a-f0-9]{64}\\.0(?:\\.tmp)?");

    private GlideImageCacheCleaner() {}

    /** May do disk IO; never call from the UI thread. No automatic startup work. */
    public static Result clear(Context context) {
        if (context == null || Looper.myLooper() == Looper.getMainLooper()) return Result.FAILED;
        try {
            Context app = context.getApplicationContext();
            if (app == null || app.getApplicationInfo() == null
                    || app.getApplicationInfo().dataDir == null) return Result.REFUSED;
            return MANUAL.run(new File(app.getApplicationInfo().dataDir), app.getCacheDir(),
                    () -> Glide.get(app).clearDiskCache());
        } catch (RuntimeException | OutOfMemoryError failure) {
            return Result.FAILED;
        }
    }

    /** Only the explicitly confirmed UI calls this; completion may be on any thread. */
    public static void submit(Context app, Completion completion) {
        dispatch(WORKER, () -> clear(app), completion);
    }

    static void dispatch(Executor worker, ManualAction action, Completion completion) {
        try {
            worker.execute(() -> {
                Result result = Result.FAILED;
                try {
                    result = action.run();
                } catch (RuntimeException | OutOfMemoryError failure) {
                    // A failed cleanup still produces a terminal receipt.
                } finally {
                    completion.done(result);
                }
            });
        } catch (RejectedExecutionException busy) {
            completion.done(Result.BUSY);
        } catch (RuntimeException | OutOfMemoryError failure) {
            completion.done(Result.FAILED);
        }
    }

    static final class Runner {
        private final AtomicBoolean running = new AtomicBoolean();
        private final DirectoryAccess access;

        Runner() {
            this(directory -> directory.isDirectory() && directory.canRead() && directory.canExecute());
        }

        Runner(DirectoryAccess access) {
            this.access = access;
        }

        Result run(File dataDir, File root, Runnable clearDiskCache) {
            if (!running.compareAndSet(false, true)) return Result.BUSY;
            boolean started = false, returned = false;
            try {
                DiskState before = inspect(dataDir, root, access);
                if (before == DiskState.UNSAFE) return Result.REFUSED;
                if (before == DiskState.EMPTY) return Result.EMPTY;
                // Trust Glide's own private directory contract; these filesystem checks
                // are not an atomic lock against a compromised process changing paths.
                started = true;
                clearDiskCache.run();
                returned = true;
                // Glide's void API can log an IOException instead of throwing it. Do not
                // promise deletion or freed bytes based solely on a normal return. Other
                // requests can also legitimately repopulate the disk cache immediately.
                DiskState after = inspect(dataDir, root, access);
                if (after == DiskState.UNSAFE) return Result.UNVERIFIED;
                return after == DiskState.EMPTY ? Result.EMPTY : Result.REMAINING;
            } catch (RuntimeException | OutOfMemoryError failure) {
                return returned ? Result.UNVERIFIED : started ? Result.FAILED : Result.REFUSED;
            } finally {
                running.set(false);
            }
        }
    }

    private static DiskState inspect(File dataDir, File cacheRoot, DirectoryAccess access) {
        try {
            if (dataDir == null || cacheRoot == null || !dataDir.isAbsolute() || !cacheRoot.isAbsolute()
                    || cacheRoot.getParentFile() == null || !"cache".equals(cacheRoot.getName()))
                return DiskState.UNSAFE;
            // Accept platform aliases of dataDir, not symlinks at its cache child.
            File data = dataDir.getCanonicalFile();
            File root = new File(data, "cache");
            if (!access.accessible(data) || !root.equals(root.getCanonicalFile())
                    || !data.equals(cacheRoot.getParentFile().getCanonicalFile())
                    || !root.equals(cacheRoot.getCanonicalFile()) || !access.accessible(root))
                return DiskState.UNSAFE;
            File dir = new File(root, DiskCache.Factory.DEFAULT_DISK_CACHE_DIR);
            if (!dir.equals(dir.getCanonicalFile()) || !access.accessible(dir)) return DiskState.UNSAFE;
            String[] names = dir.list();
            if (names == null || names.length > MAX_ENTRIES) return DiskState.UNSAFE;
            for (String name : names) {
                if (!isCacheName(name)) return DiskState.UNSAFE;
                File child = new File(dir, name);
                if (!child.equals(child.getCanonicalFile()) || !child.isFile())
                    return DiskState.UNSAFE;
            }
            return names.length == 0 ? DiskState.EMPTY : DiskState.NONEMPTY;
        } catch (IOException | RuntimeException failure) {
            return DiskState.UNSAFE;
        }
    }

    private static boolean isCacheName(String name) {
        return "journal".equals(name) || "journal.tmp".equals(name) || "journal.bkp".equals(name)
                || VALUE.matcher(name).matches();
    }
}

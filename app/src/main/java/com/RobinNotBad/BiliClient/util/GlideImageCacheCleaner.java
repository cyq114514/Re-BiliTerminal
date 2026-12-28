package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.Looper;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.cache.DiskCache;

import java.io.File;
import java.io.IOException;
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

    private static final Runner MANUAL = new Runner();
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
            if (app == null) return Result.FAILED;
            return MANUAL.run(app.getCacheDir(), () -> Glide.get(app).clearDiskCache());
        } catch (RuntimeException failure) {
            return Result.FAILED;
        }
    }

    static final class Runner {
        private final AtomicBoolean running = new AtomicBoolean();

        Result run(File root, Runnable clearDiskCache) {
            if (!running.compareAndSet(false, true)) return Result.BUSY;
            try {
                if (inspect(root) == DiskState.UNSAFE) return Result.REFUSED;
                try {
                    clearDiskCache.run();
                } catch (RuntimeException failure) {
                    return Result.FAILED;
                }
                // Glide's void API can log an IOException instead of throwing it. Do not
                // promise deletion or freed bytes based solely on a normal return. Other
                // requests can also legitimately repopulate the disk cache immediately.
                DiskState after = inspect(root);
                if (after == DiskState.UNSAFE) return Result.UNVERIFIED;
                return after == DiskState.EMPTY ? Result.EMPTY : Result.REMAINING;
            } finally {
                running.set(false);
            }
        }
    }

    private static DiskState inspect(File cacheRoot) {
        try {
            if (cacheRoot == null || !cacheRoot.isDirectory() || !cacheRoot.canRead()) return DiskState.UNSAFE;
            File root = cacheRoot.getCanonicalFile();
            File dir = new File(root, DiskCache.Factory.DEFAULT_DISK_CACHE_DIR);
            if (!dir.equals(dir.getCanonicalFile())) return DiskState.UNSAFE;
            if (!dir.exists()) return DiskState.EMPTY;
            if (!dir.isDirectory()) return DiskState.UNSAFE;
            String[] names = dir.list();
            if (names == null || names.length > MAX_ENTRIES) return DiskState.UNSAFE;
            for (String name : names) {
                if (!isCacheName(name)) return DiskState.UNSAFE;
                File child = new File(dir, name);
                if (!child.equals(child.getCanonicalFile()) || (child.exists() && !child.isFile()))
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

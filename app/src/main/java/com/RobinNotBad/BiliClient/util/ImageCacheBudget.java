package com.RobinNotBad.BiliClient.util;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Looper;
import android.os.StatFs;

import com.bumptech.glide.load.engine.cache.DiskCache;
import com.bumptech.glide.load.engine.cache.DiskLruCacheFactory;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;

import java.io.File;

/**
 * Explicit Glide disk-cache budget, adapted from qqcumber100's #294.
 * Keeps the former 64 MiB behavior unless the user chooses another valid index.
 * This class never enumerates, removes or opens cache files.
 */
public final class ImageCacheBudget {
    private static final long MIB = 1024L * 1024L;
    static final int AUTO = 0;
    public static final int DEFAULT_INDEX = 3;
    static final long DEFAULT_BYTES = 64 * MIB;
    private static final long LOW_SPACE = 512 * MIB;
    static final long UNKNOWN_SPACE = -1L;

    private ImageCacheBudget() {}

    public static String[] labels() {
        return new String[]{"自动（推荐）", "16MB", "32MB", "64MB（默认）"};
    }

    public static DiskCache.Factory factory(Context context) {
        int choice = SharedPreferencesUtil.getInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, DEFAULT_INDEX);
        if (choice != AUTO) return new InternalCacheDiskCacheFactory(context, fixedBytes(choice));

        // Glide 4.13.2's Engine.LazyDiskCacheProvider calls build on its disk/source executor;
        // Glide.clearDiskCache also requires a background thread. applyOptions itself may be on UI.
        // Freeze the explicit choice now, then probe storage only at the existing lazy build.
        return () -> {
            if (Looper.myLooper() == Looper.getMainLooper()) return null;
            File cache;
            try { cache = context.getCacheDir(); }
            catch (RuntimeException unavailable) { return null; }
            if (cache == null) return null;
            long limit = automaticBytes(lowMemory(context), usableBytes(cache));
            // Same directory and underlying official DiskLruCacheFactory as the fixed choice.
            // Reuse the already obtained directory; no scan or manual eviction.
            return new DiskLruCacheFactory(cache.getAbsolutePath(),
                    DiskCache.Factory.DEFAULT_DISK_CACHE_DIR, limit).build();
        };
    }

    static long fixedBytes(int choice) {
        if (choice == 1) return 16 * MIB;
        if (choice == 2) return 32 * MIB;
        return DEFAULT_BYTES;
    }

    static long automaticBytes(boolean lowMemory, long usableBytes) {
        return lowMemory || (usableBytes >= 0 && usableBytes < LOW_SPACE) ? 16 * MIB : 32 * MIB;
    }

    private static boolean lowMemory(Context context) {
        try {
            ActivityManager service = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (service == null) return false;
            int memoryClass = service.getMemoryClass();
            return service.isLowRamDevice() || (memoryClass > 0 && memoryClass <= 64);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static long usableBytes(File cache) {
        try {
            // Both long-byte accessors were introduced in API 19 (the app's minSdk).
            StatFs stats = new StatFs(cache.getAbsolutePath());
            long total = stats.getTotalBytes();
            long available = stats.getAvailableBytes();
            // A known full disk (zero available, positive total) differs from an unavailable stat.
            return total > 0 && available >= 0 && available <= total ? available : UNKNOWN_SPACE;
        } catch (RuntimeException unavailable) {
            return UNKNOWN_SPACE;
        }
    }
}

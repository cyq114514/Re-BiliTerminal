package com.RobinNotBad.BiliClient.util;

import android.app.ActivityManager;
import android.content.Context;
import android.os.StatFs;

import java.io.File;

/** Explicit audio prefix budget, adapted from qqcumber100's #294. No cache-file reads or deletion. */
public final class AudioCacheBudget {
    private static final long MIB = 1024L * 1024L;
    public static final int AUTO = 0;
    public static final int DEFAULT_INDEX = 4;
    public static final long DEFAULT_BYTES = 80 * MIB;
    public static final long MIN_BYTES = 16 * MIB;
    static final long UNKNOWN_SPACE = -1L;
    private static final long LOW_SPACE = 512 * MIB;

    private AudioCacheBudget() {}

    public static String[] labels() {
        // Preserve the exact original #294 indices. Append the previous default.
        return new String[]{"自动", "16MB", "32MB", "64MB", "80MB"};
    }

    public static int selectedIndex() {
        return normalize(SharedPreferencesUtil.getInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, DEFAULT_INDEX));
    }

    static int normalize(int index) {
        return index >= AUTO && index <= DEFAULT_INDEX ? index : DEFAULT_INDEX;
    }

    /**
     * Called only by existing background cache maintenance. A fixed choice never
     * queries system services or disk; the explicitly selected automatic choice
     * evaluates the known private cache filesystem at that same maintenance pass.
     */
    public static long limitBytes(int index, Context context, File ownedCacheDirectory) {
        int choice = normalize(index);
        if (choice != AUTO) return resolve(choice, false, UNKNOWN_SPACE);
        return resolve(choice, lowMemory(context), availableBytes(ownedCacheDirectory));
    }

    static long resolve(int index, boolean lowMemory, long availableBytes) {
        switch (normalize(index)) {
            case AUTO:
                return lowMemory || (availableBytes >= 0 && availableBytes < LOW_SPACE)
                        ? 16 * MIB : 32 * MIB;
            case 1: return 16 * MIB;
            case 2: return 32 * MIB;
            case 3: return 64 * MIB;
            default: return DEFAULT_BYTES;
        }
    }

    private static boolean lowMemory(Context context) {
        try {
            ActivityManager service = context == null ? null
                    : (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (service == null) return false;
            try { if (service.isLowRamDevice()) return true; }
            catch (RuntimeException unavailable) { /* still try memoryClass */ }
            int memoryClass = service.getMemoryClass();
            return memoryClass > 0 && memoryClass <= 64;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static long availableBytes(File cache) {
        if (cache == null) return UNKNOWN_SPACE;
        try {
            // Long-byte accessors are public from API 19. Known full != unknown.
            StatFs stats = new StatFs(cache.getAbsolutePath());
            long total = stats.getTotalBytes(), available = stats.getAvailableBytes();
            return total > 0 && available >= 0 && available <= total ? available : UNKNOWN_SPACE;
        } catch (RuntimeException unavailable) {
            return UNKNOWN_SPACE;
        }
    }
}

package com.RobinNotBad.BiliClient.util;

import android.app.ActivityManager;
import android.content.Context;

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

    private ImageCacheBudget() {}

    public static String[] labels() {
        return new String[]{"自动（推荐）", "16MB", "32MB", "64MB（默认）"};
    }

    public static long limitBytes(Context context) {
        int choice = SharedPreferencesUtil.getInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, DEFAULT_INDEX);
        // Do not probe resources on the default/fixed path. The automatic choice is opt-in.
        return choice == AUTO ? automaticBytes(lowMemory(context), usableBytes(context))
                : fixedBytes(choice);
    }

    static long fixedBytes(int choice) {
        if (choice == 1) return 16 * MIB;
        if (choice == 2) return 32 * MIB;
        return DEFAULT_BYTES;
    }

    static long automaticBytes(boolean lowMemory, long usableBytes) {
        return lowMemory || (usableBytes > 0 && usableBytes < LOW_SPACE) ? 16 * MIB : 32 * MIB;
    }

    private static boolean lowMemory(Context context) {
        try {
            if (context == null) return false;
            ActivityManager service = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (service == null) return false;
            int memoryClass = service.getMemoryClass();
            return service.isLowRamDevice() || (memoryClass > 0 && memoryClass <= 64);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static long usableBytes(Context context) {
        try {
            if (context == null) return 0;
            File cache = context.getCacheDir();
            return cache == null ? 0 : cache.getUsableSpace();
        } catch (RuntimeException unavailable) {
            return 0;
        }
    }
}

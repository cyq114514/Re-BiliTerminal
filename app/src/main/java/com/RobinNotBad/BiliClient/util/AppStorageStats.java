package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 应用占用的只读统计。
 *
 * <p>只统计、不删除：清理涉及用户文件与账号数据，必须单独走删除确认流程，
 * 不在这个类里做任何写操作。
 *
 * <p>统计范围刻意只覆盖「确定属于本应用」的目录：视频缓存目录、图片下载目录、
 * 应用缓存目录、缓存目录里的安装包。用户自定义的其他目录不扫，避免把别人的文件算进来。
 */
public final class AppStorageStats {

    public long videoBytes;
    public long pictureBytes;
    public long cacheBytes;
    public long apkBytes;
    public long availableBytes;
    public long totalBytes;

    private AppStorageStats() {
    }

    public static AppStorageStats collect(Context context) {
        AppStorageStats stats = new AppStorageStats();
        if (context == null) return stats;

        stats.videoBytes = sizeOf(FileUtil.getVideoDownloadPath());
        stats.pictureBytes = sizeOf(FileUtil.getPicturePath());

        List<File> cacheRoots = new ArrayList<>();
        try {
            if (context.getCacheDir() != null) cacheRoots.add(context.getCacheDir());
        } catch (Throwable ignored) {
        }
        try {
            if (context.getExternalCacheDir() != null) cacheRoots.add(context.getExternalCacheDir());
        } catch (Throwable ignored) {
        }
        long cache = 0;
        long apk = 0;
        for (File root : cacheRoots) {
            cache += sizeOf(root);
            apk += apkSizeOf(root);
        }
        stats.cacheBytes = Math.max(0, cache - apk);
        stats.apkBytes = apk;

        try {
            File data = Environment.getDataDirectory();
            StatFs statFs = new StatFs(data.getAbsolutePath());
            stats.availableBytes = statFs.getAvailableBytes();
            stats.totalBytes = statFs.getTotalBytes();
        } catch (Throwable ignored) {
        }
        return stats;
    }

    /** 递归求和的深度上限：缓存目录层级很浅，设 8 层足够，同时兜住异常目录结构 */
    private static final int MAX_DEPTH = 8;

    /** 递归求和；深度封顶，单文件读失败直接跳过 */
    private static long sizeOf(File file) {
        return sizeOf(file, 0);
    }

    private static long sizeOf(File file, int depth) {
        if (file == null || depth > MAX_DEPTH) return 0;
        try {
            if (file.isFile()) return Math.max(0, file.length());
            if (!file.isDirectory()) return 0;
        } catch (Throwable ignored) {
            return 0;
        }
        File[] children = file.listFiles();
        if (children == null) return 0;
        long total = 0;
        for (File child : children) {
            if (child == null) continue;
            try {
                if (child.isFile()) total += Math.max(0, child.length());
                else if (child.isDirectory()) total += sizeOf(child, depth + 1);
            } catch (Throwable ignored) {
            }
        }
        return total;
    }

    /** 缓存目录里的安装包（更新下载的 .apk）单独统计，方便用户判断能不能回收 */
    private static long apkSizeOf(File dir) {
        if (dir == null || !dir.isDirectory()) return 0;
        File[] children = dir.listFiles();
        if (children == null) return 0;
        long total = 0;
        for (File child : children) {
            if (child == null) continue;
            try {
                if (child.isFile() && child.getName().toLowerCase(Locale.US).endsWith(".apk"))
                    total += Math.max(0, child.length());
            } catch (Throwable ignored) {
            }
        }
        return total;
    }

    /** 人类可读的体积：B / KB / MB / GB，保留一位小数 */
    public static String formatBytes(long bytes) {
        if (bytes <= 0) return "0B";
        if (bytes < 1024) return bytes + "B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.CHINA, "%.0fKB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.CHINA, "%.1fMB", mb);
        return String.format(Locale.CHINA, "%.2fGB", mb / 1024.0);
    }
}

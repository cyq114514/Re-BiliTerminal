package com.RobinNotBad.BiliClient.util;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

import java.io.File;

/**
 * 本地缓存上限的统一预算口径。
 *
 * <p>反馈：用了三天「应用缓存」就到了 100MB。根因是图片缓存（Glide）和音频缓存各自把上限
 * 拉得很高（64MB / 80MB），再加上更新包等临时文件，低存储设备很快就吃满。这里把上限收敛到
 * 可配置的档位（自动 / 16MB / 32MB / 64MB），「自动」按设备内存与可用空间取 16MB 或 32MB。
 *
 * <p>只负责计算字节数，不读写缓存目录；设置项分别是
 * {@link SharedPreferencesUtil#CACHE_IMAGE_LIMIT} 与 {@link SharedPreferencesUtil#CACHE_AUDIO_LIMIT}，
 * 存的是 {@link #OPTION_LABELS} 的数组下标（≥3 项的 choose 按 int 下标存）。
 */
public final class CacheBudget {

    private static final long MIB = 1024L * 1024L;

    public static final int OPTION_AUTO = 0;
    public static final int OPTION_16MB = 1;
    public static final int OPTION_32MB = 2;
    public static final int OPTION_64MB = 3;

    /** 设置页「图片缓存上限」「音频缓存上限」的选项（下标即存储值，顺序不可改）。 */
    public static final String[] OPTION_LABELS = {"自动（推荐）", "16MB", "32MB", "64MB"};

    /** 自动档的普通上限与低存储/低内存上限。 */
    public static final long AUTO_NORMAL_BYTES = 32 * MIB;
    public static final long AUTO_LOW_BYTES = 16 * MIB;
    /** 可用空间低于此值时自动档降为 16MB。 */
    static final long LOW_SPACE_THRESHOLD_BYTES = 512 * MIB;
    /** memoryClass 不超过 64MB（低端手表）时自动档降为 16MB。 */
    static final int LOW_MEMORY_CLASS_MB = 64;

    private CacheBudget() {
    }

    /** Glide 图片磁盘缓存上限（字节）。 */
    public static long imageLimitBytes(Context context) {
        return resolve(optionIndex(context, SharedPreferencesUtil.CACHE_IMAGE_LIMIT), autoBytes(context));
    }

    /** 音频落盘缓存上限（字节）。 */
    public static long audioLimitBytes(Context context) {
        return resolve(optionIndex(context, SharedPreferencesUtil.CACHE_AUDIO_LIMIT), autoBytes(context));
    }

    /** 读设置里的档位下标；越界/非法值回落「自动」。 */
    static int optionIndex(Context context, String key) {
        int index = SharedPreferencesUtil.getInt(key, OPTION_AUTO);
        return index >= OPTION_AUTO && index <= OPTION_64MB ? index : OPTION_AUTO;
    }

    /** 档位下标 → 字节数；自动档由调用方传入 autoBytes（便于测试）。 */
    static long resolve(int optionIndex, long autoBytes) {
        switch (optionIndex) {
            case OPTION_16MB:
                return 16 * MIB;
            case OPTION_32MB:
                return 32 * MIB;
            case OPTION_64MB:
                return 64 * MIB;
            default:
                return autoBytes;
        }
    }

    /** 自动档：低内存/低可用空间取 16MB，其余 32MB。 */
    public static long autoBytes(Context context) {
        return autoBytes(isLowMemory(context), usableBytes(context));
    }

    static long autoBytes(boolean lowMemory, long usableBytes) {
        if (lowMemory || (usableBytes > 0 && usableBytes < LOW_SPACE_THRESHOLD_BYTES)) {
            return AUTO_LOW_BYTES;
        }
        return AUTO_NORMAL_BYTES;
    }

    private static boolean isLowMemory(Context context) {
        try {
            if (context == null) return false;
            ActivityManager am = (ActivityManager) context
                    .getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT && am.isLowRamDevice()) {
                return true;
            }
            return am.getMemoryClass() <= LOW_MEMORY_CLASS_MB;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static long usableBytes(Context context) {
        try {
            if (context == null) return 0;
            File dir = context.getCacheDir();
            return dir == null ? 0 : dir.getUsableSpace();
        } catch (Throwable ignored) {
            return 0;
        }
    }
}

package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.util.Log;

import com.RobinNotBad.BiliClient.service.AudioCacheProxy;
import com.bumptech.glide.Glide;

import java.io.File;

/**
 * 手动「清理缓存」：只清可再生的缓存与临时文件，不动账号、设置、消息和用户下载到公共目录的文件。
 *
 * <p>清理项：Glide 图片磁盘缓存、音频落盘缓存（跳过正在播放的那首）、过期/临时目录
 * （歌词、第三方弹幕、播放页弹幕、导入视频临时文件、旧版音频缓冲、日志导出临时文本）、
 * 更新安装包（下载中跳过）。
 */
public final class CacheCleaner {

    private static final String TAG = "cache-clean";
    private static final String IMAGE_CACHE_DIR = "image_manager_disk_cache";

    private CacheCleaner() {
    }

    /** 清理全部可回收缓存，返回释放的字节数。可能做磁盘 IO，请在后台线程调用。 */
    public static long clearAll(Context context) {
        if (context == null) return 0;
        Context app = context.getApplicationContext();
        long freed = 0;
        freed += clearImageCache(app);
        freed += clearAudioCache(app);
        freed += clearTemporary(app);
        return freed;
    }

    /**
     * 清理 Glide 图片磁盘缓存。必须在后台线程调用（Glide 的 clearDiskCache 禁止主线程）。
     */
    public static long clearImageCache(Context context) {
        if (context == null) return 0;
        Context app = context.getApplicationContext();
        File dir = null;
        long before = 0;
        try {
            dir = new File(app.getCacheDir(), IMAGE_CACHE_DIR);
            before = CacheJanitor.dirSize(dir);
        } catch (Throwable ignored) {
        }
        try {
            Glide.get(app).clearDiskCache();
        } catch (Throwable t) {
            Log.w(TAG, "清理图片缓存失败", t);
            return 0;
        }
        long after = 0;
        try {
            after = CacheJanitor.dirSize(dir);
        } catch (Throwable ignored) {
        }
        return Math.max(0, before - after);
    }

    /** 清理音频落盘缓存（保留正在播放的那一首）。 */
    public static long clearAudioCache(Context context) {
        if (context == null) return 0;
        try {
            return AudioCacheProxy.discardCache(context);
        } catch (Throwable t) {
            Log.w(TAG, "清理音频缓存失败", t);
            return 0;
        }
    }

    /** 清理临时目录（歌词、弹幕、导入视频临时文件、旧音频缓冲、日志导出文本、更新包）。 */
    public static long clearTemporary(Context context) {
        if (context == null) return 0;
        try {
            return CacheJanitor.purgeTemporary(context, System.currentTimeMillis());
        } catch (Throwable t) {
            Log.w(TAG, "清理临时缓存失败", t);
            return 0;
        }
    }
}

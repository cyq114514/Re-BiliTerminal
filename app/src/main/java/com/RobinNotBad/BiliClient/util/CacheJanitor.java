package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.util.Log;

import java.io.File;

/**
 * 临时缓存管家：冷启动时按 TTL 回收过期或可再生的临时缓存。
 *
 * <p>背景：用户反馈三天「应用缓存」就到 100MB，而部分目录只增不减或只靠懒清理。
 * 图片缓存（Glide）与音频缓存（audio_cache_v2）各自有上限并由 LRU 管理，不在这里删；
 * 这里只处理：歌词、第三方弹幕、播放页弹幕、导入视频临时文件、旧版音频兜底缓冲、
 * 日志导出临时文件、更新安装包。
 *
 * <p>红线：只动 {@code cacheDir} 与旧版 {@code externalCacheDir/update} 下白名单目录里的普通文件，
 * 不碰账号、设置、数据库与用户下载到公共目录的文件；清理失败不影响启动。
 * 由「下载与存储 → 自动清理过期缓存」开关控制，默认关闭。
 */
public final class CacheJanitor {

    private static final String TAG = "cache-janitor";
    private static final long MINUTE = 60L * 1000L;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;

    /** 与 PlayerActivity.DANMAKU_CACHE_TTL_MS 一致（30 分钟）。 */
    static final long DANMAKU_MAX_AGE_MS = 30 * MINUTE;
    /** 歌词网络缓存 TTL 24 小时，落盘文件多留几天方便离线。 */
    static final long LYRICS_MAX_AGE_MS = 7 * DAY;
    /** 与 ThirdPartyDanmaku.TTL_MS 一致（7 天）。 */
    static final long THIRD_DANMAKU_MAX_AGE_MS = 7 * DAY;
    /** 与 IncomingVideoCache.MAX_AGE_MS 一致（24 小时）。 */
    static final long INCOMING_VIDEO_MAX_AGE_MS = DAY;
    /** 旧版兜底缓冲目录没有 LRU，过期即清。 */
    static final long LEGACY_AUDIO_MAX_AGE_MS = 7 * DAY;
    /** 日志导出的临时文本。 */
    static final long TERMINAL_MAX_AGE_MS = DAY;
    /** 未安装的更新包保留一天；刚下载一小时内不动，避开正在下载/安装器读取。 */
    static final long UPDATE_APK_MIN_AGE_MS = HOUR;
    static final long UPDATE_APK_MAX_AGE_MS = DAY;
    /** 暂存类目录保留最近一小时的文件，避免删掉正在写入/正在播放的临时内容。 */
    static final long ACTIVE_FILE_GUARD_MS = HOUR;

    /** 文件名过滤（比 FilenameFilter 更直接，避免与目录参数混淆）。 */
    interface NameFilter {
        boolean accept(String name);
    }

    private CacheJanitor() {
    }

    /** 冷启动后台调用；「自动清理过期缓存」关闭（默认）时直接返回 0（不做任何删除）。 */
    public static long runIfEnabled(Context context) {
        if (context == null) return 0;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, false)) return 0;
        try {
            return purgeExpired(context.getApplicationContext(), System.currentTimeMillis());
        } catch (Throwable t) {
            Log.w(TAG, "自动清理过期缓存失败", t);
            return 0;
        }
    }

    /** 按 TTL 清理过期临时缓存，返回释放的字节数。 */
    public static long purgeExpired(Context context, long now) {
        Context app = appContext(context);
        if (app == null) return 0;
        File cacheDir = app.getCacheDir();
        if (cacheDir == null) return 0;
        long freed = 0;
        freed += purgeFiles(new File(cacheDir, "lyrics"), now, LYRICS_MAX_AGE_MS, 0, null);
        freed += purgeFiles(cacheDir, now, LYRICS_MAX_AGE_MS, 0, name ->
                name.startsWith("lyrics_") && name.endsWith(".json"));
        freed += purgeFiles(new File(cacheDir, "third_danmaku"), now, THIRD_DANMAKU_MAX_AGE_MS, 0, null);
        freed += purgeFiles(cacheDir, now, DANMAKU_MAX_AGE_MS, 0, name -> name.startsWith("danmaku_pb_"));
        freed += purgeFiles(new File(cacheDir, "incoming_video"), now, INCOMING_VIDEO_MAX_AGE_MS,
                ACTIVE_FILE_GUARD_MS, null);
        freed += purgeFiles(new File(cacheDir, "audio_cache"), now, LEGACY_AUDIO_MAX_AGE_MS,
                ACTIVE_FILE_GUARD_MS, null);
        freed += purgeFiles(new File(cacheDir, "terminal"), now, TERMINAL_MAX_AGE_MS, 0, null);
        freed += purgeUpdatePackages(app, now);
        freed += purgeFiles(externalUpdateDir(app), now, UPDATE_APK_MAX_AGE_MS, UPDATE_APK_MIN_AGE_MS,
                name -> name.endsWith(".apk"));
        return freed;
    }

    /**
     * 更新包：已经安装完成的当前版本包直接回收（新版本首次启动就能释放）；其余过期包按 24 小时清理。
     * 下载/校验进行中时整个目录跳过，避免删掉正在续传的文件。
     */
    private static long purgeUpdatePackages(Context context, long now) {
        if (UpdateManager.isDownloadActive()) return 0;
        long freed = 0;
        File installed = UpdateManager.installedVersionApkFile(context);
        if (installed != null && installed.isFile()) {
            long length = installed.length();
            try {
                if (installed.delete()) freed += length;
            } catch (Throwable ignored) {
            }
        }
        freed += purgeFiles(new File(context.getCacheDir(), "update"), now, UPDATE_APK_MAX_AGE_MS,
                UPDATE_APK_MIN_AGE_MS, name -> name.endsWith(".apk"));
        return freed;
    }

    private static File externalUpdateDir(Context context) {
        try {
            File external = context.getExternalCacheDir();
            return external == null ? null : new File(external, "update");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Context appContext(Context context) {
        if (context == null) return null;
        Context app = context.getApplicationContext();
        return app == null ? context : app;
    }

    /**
     * 删除目录里满足过滤条件、且已经过期的普通文件（不递归子目录）。
     *
     * @param maxAgeMs 0 表示不限年龄（全部删除，仍受 minAgeMs 保护）
     * @param minAgeMs 最近这段时间内修改过的文件保留（0 表示不保护）
     */
    static long purgeFiles(File dir, long now, long maxAgeMs, long minAgeMs, NameFilter filter) {
        if (dir == null) return 0;
        File[] files;
        try {
            files = dir.listFiles();
        } catch (Throwable ignored) {
            return 0;
        }
        if (files == null) return 0;
        long freed = 0;
        long keepNewerThan = now - minAgeMs;
        for (File file : files) {
            if (file == null) continue;
            boolean isFile;
            try {
                isFile = file.isFile();
            } catch (Throwable ignored) {
                continue;
            }
            if (!isFile) continue;
            String name = file.getName();
            if (filter != null && !filter.accept(name)) continue;
            long modified = file.lastModified();
            if (minAgeMs > 0 && modified > keepNewerThan) continue;
            if (maxAgeMs > 0 && modified > now - maxAgeMs) continue;
            long length;
            try {
                length = file.length();
                if (file.delete()) freed += length;
            } catch (Throwable ignored) {
            }
        }
        return freed;
    }
}

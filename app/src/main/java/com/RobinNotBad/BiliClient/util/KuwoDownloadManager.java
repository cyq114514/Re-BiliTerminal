package com.RobinNotBad.BiliClient.util;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;

import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.model.KuwoSong;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 酷我音乐下载/缓存管理：
 * <ul>
 *   <li>{@link #download}：长按歌曲「下载」，保存到应用专属目录 {@code <externalFilesDir|filesDir>/kuwo_music/}；</li>
 *   <li>{@link #cache}：播放器「更多 → 缓存音频」，优先写公共 {@code Music/Re-BiliTerminal/}，
 *       无存储权限/不可写时回落应用私有目录；</li>
 *   <li>{@link #exportToPublicMusic}：把私有目录里的缓存导出到公共 Music 目录（下载页长按「导出」）。</li>
 * </ul>
 * 支持加密音质（mflac/mgg）：下载时由 {@link KuwoAudioDownloader} 解密为 flac/ogg 后再落盘。
 * 索引文件 {@code downloads.json} 保存在应用私有根目录，下载在单线程队列顺序执行。
 */
public final class KuwoDownloadManager {

    private static final String DIR_NAME = "kuwo_music";
    private static final String INDEX_FILE = "downloads.json";
    /** 上次下载/缓存选择的品质键（下次弹窗默认勾中） */
    public static final String PREF_DOWNLOAD_QUALITY = "kuwo_download_quality_preference";
    /** 公共 Music 下的应用子目录（缓存音频默认落点） */
    public static final String PUBLIC_MUSIC_SUB_DIR = "Re-BiliTerminal";

    /** 导出结果 */
    public static class ExportResult {
        public boolean ok;
        public boolean already;
        public File file;
        public String message = "";
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "kuwo-download");
        thread.setDaemon(true);
        return thread;
    });
    private static final Set<Long> ACTIVE = Collections.synchronizedSet(new HashSet<Long>());
    /** 进行中的酷我下载/缓存任务（含排队中），按入队顺序排列；界面轮询展示速度/大小/进度 */
    private static final Map<Long, ActiveTask> TASKS =
            Collections.synchronizedMap(new LinkedHashMap<Long, ActiveTask>());
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 正在下载/缓存的任务快照（酷我下载与管理器缓存；B 站 au 缓存由页面合并） */
    public static class ActiveTask {
        public String source = "kuwo"; // "kuwo" 或 "bili"（DownloadService 音频缓存）
        public long id;
        public String name = "";
        public String artist = "";
        public String cover = "";
        public String label = "";      // 当前品质标签，如 无损 FLAC / 320K MP3
        public String status = "排队中"; // 排队中 / 取流中 / 下载中 / 下载并解密 / 保存中 等
        public long doneBytes;
        public long totalBytes = -1L;  // <=0 表示总大小未知
        public double speedBps;        // 平滑后的下载速度（字节/秒）
        public boolean queuedOnly;     // B 站任务专用：仅在队列中尚未开始（可安全移出队列）
        public volatile boolean cancelRequested;
        transient DownloadSpeedMeter meter = new DownloadSpeedMeter();

        public ActiveTask(long id) {
            this.id = id;
        }

        public String key() {
            return source + ":" + id;
        }

        ActiveTask copy() {
            ActiveTask out = new ActiveTask(id);
            out.source = source;
            out.name = name;
            out.artist = artist;
            out.cover = cover;
            out.label = label;
            out.status = status;
            out.doneBytes = doneBytes;
            out.totalBytes = totalBytes;
            out.speedBps = speedBps;
            out.queuedOnly = queuedOnly;
            out.cancelRequested = cancelRequested;
            return out;
        }
    }

    /** 已下载的一首歌曲 */
    public static class DownloadedSong {
        public long id;
        public String name = "";
        public String artist = "";
        public String cover = "";
        public String filePath = "";
        public String format = "";
        public String label = "";
        public int bitrate;
        public int durationSec;
        public long sizeBytes;
    }

    private KuwoDownloadManager() {
    }

    /** 下载目录（应用专属，无需存储权限）。 */
    public static File baseDir(Context context) {
        File external = context.getExternalFilesDir(null);
        File base = external != null ? external : context.getFilesDir();
        return new File(base, DIR_NAME);
    }

    private static File indexFile(Context context) {
        return new File(baseDir(context), INDEX_FILE);
    }

    /** 已下载列表（最新下载在前），自动过滤文件已丢失的条目。 */
    public static synchronized List<DownloadedSong> list(Context context) {
        if (context == null) return new ArrayList<>();
        List<DownloadedSong> all = loadIndex(indexFile(context));
        List<DownloadedSong> alive = new ArrayList<>();
        for (DownloadedSong song : all) {
            if (song == null || song.filePath == null || song.filePath.isEmpty()) continue;
            if (new File(song.filePath).isFile()) alive.add(song);
        }
        return alive;
    }

    /** 是否有下载任务正在进行（下载页据此轮询刷新）。 */
    public static boolean hasActiveDownloads() {
        return !ACTIVE.isEmpty();
    }

    public static boolean isDownloading(long id) {
        return ACTIVE.contains(id);
    }

    /** 当前进行中的酷我任务快照（按入队顺序，深拷贝字段，界面可安全读取）。 */
    public static List<ActiveTask> activeTasks() {
        List<ActiveTask> out = new ArrayList<>();
        synchronized (TASKS) {
            for (ActiveTask task : TASKS.values()) {
                if (task != null) {
                    synchronized (task) {
                        out.add(task.copy());
                    }
                }
            }
        }
        return out;
    }

    /**
     * 请求取消一个正在排队或下载中的酷我任务：排队中的立即移除；下载中的设置取消标记，
     * 下载循环在下一块写入前中止并清理临时文件。
     */
    public static boolean cancelDownload(long id) {
        ActiveTask task;
        synchronized (TASKS) {
            task = TASKS.get(id);
        }
        if (task == null) return false;
        synchronized (task) {
            task.cancelRequested = true;
            task.status = "正在取消";
            task.speedBps = 0;
        }
        // 若还在队列里没轮到（ACTIVE 已占位但状态仍是排队中），直接由执行线程立刻跳过；
        // 标记在 worker 的 downloadNow 入口也会检查并直接返回。
        return true;
    }

    /** 品质键对应的品质展示标签（下载弹窗/进行中卡片共用）。 */
    public static String labelForKey(KuwoSong song, String key) {
        if (key == null) return "自动";
        int dot = key.lastIndexOf('.');
        if (dot <= 0 || dot == key.length() - 1) return "自动";
        try {
            int bitrate = Integer.parseInt(key.substring(0, dot));
            String format = key.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
            return labelFor(song, bitrate, format);
        } catch (NumberFormatException e) {
            return "自动";
        }
    }

    /** 已下载大小文案：总量已知 → "12.3MB / 45.6MB"，未知 → "已下 12.3MB"。 */
    public static String formatSizeText(long doneBytes, long totalBytes) {
        long done = Math.max(0L, doneBytes);
        if (totalBytes > 0) {
            return AppStorageStats.formatBytes(done) + " / " + AppStorageStats.formatBytes(totalBytes);
        }
        return "已下 " + AppStorageStats.formatBytes(done);
    }

    /** 进度百分比 0~100；总大小未知返回 -1（界面显示不确定进度条）。 */
    public static int progressPercent(long doneBytes, long totalBytes) {
        if (totalBytes <= 0) return -1;
        return (int) Math.max(0L, Math.min(100L, doneBytes * 100L / totalBytes));
    }

    /** 状态 + 速度文案：排队中直接显示「排队中」；有速度时拼「状态 · 2.3 MB/s」，无速度只显示状态。 */
    public static String statusSpeedText(String status, double speedBps) {
        String stage = status == null || status.isEmpty() ? "下载中" : status;
        if ("排队中".equals(stage)) return stage;
        String speed = DownloadSpeedMeter.formatSpeed(speedBps);
        return "--".equals(speed) ? stage : stage + " · " + speed;
    }

    /** 上次选择的下载/缓存品质键；未选过返回空串。 */
    public static String getPreferredDownloadQuality() {
        String key = SharedPreferencesUtil.getString(PREF_DOWNLOAD_QUALITY, "");
        return key == null ? "" : key.trim();
    }

    /** 记录用户选择的下载/缓存品质键，供下次弹窗预选。 */
    public static void setPreferredDownloadQuality(String key) {
        if (SharedPreferencesUtil.getSharedPreferences() == null) return;
        SharedPreferencesUtil.putString(PREF_DOWNLOAD_QUALITY, key == null ? "" : key.trim());
    }

    /**
     * 下载到应用私有目录（异步）：{@code qualityKey} 指定时优先按该品质下载，失败再回落其它可用档。
     * 已下载过的歌曲允许换品质重下（成功后替换旧文件）；正在下载/缓存的同一首不重复入队。
     */
    public static void download(final Context context, final KuwoSong song) {
        download(context, song, null);
    }

    public static void download(final Context context, final KuwoSong song, String qualityKey) {
        enqueue(context, song, false, qualityKey, "下载");
    }

    /**
     * 播放器「缓存音频」：优先写公共 {@code Music/Re-BiliTerminal/}，存储权限不可用或目录不可写
     * 时自动回落应用私有目录；完成后可在下载页单独导出。{@code qualityKey} 为用户选择的品质。
     */
    public static void cache(final Context context, final KuwoSong song) {
        cache(context, song, null);
    }

    public static void cache(final Context context, final KuwoSong song, String qualityKey) {
        enqueue(context, song, true, qualityKey, "缓存");
    }

    private static void enqueue(final Context context, final KuwoSong song,
                                final boolean preferPublicMusic, final String qualityKey,
                                final String verb) {
        if (context == null || song == null || song.id <= 0) return;
        final Context app = context.getApplicationContext();
        if (ACTIVE.contains(song.id)) {
            toast("正在" + verb + "中：" + song.name);
            return;
        }
        ACTIVE.add(song.id);
        final String chosen = qualityKey == null ? "" : qualityKey.trim();
        ActiveTask task = new ActiveTask(song.id);
        task.name = song.name == null ? "" : song.name;
        task.artist = song.artist == null ? "" : song.artist;
        task.cover = song.coverUrl == null ? "" : song.coverUrl;
        task.label = chosen.isEmpty() ? "自动" : labelForKey(song, chosen);
        task.status = "排队中";
        TASKS.put(song.id, task);
        toast("开始" + verb + "：" + song.name);
        EXECUTOR.execute(() -> {
            try {
                if (!task.cancelRequested) {
                    downloadNow(app, song, preferPublicMusic, chosen, verb, task);
                }
            } finally {
                ACTIVE.remove(song.id);
                synchronized (TASKS) {
                    if (TASKS.get(song.id) == task) TASKS.remove(song.id);
                }
            }
        });
    }

    /** 下载品质顺序：把用户指定的品质放最前，其余可用档依次作为失败回退。 */
    static List<String> qualityOrderForDownload(List<String> baseKeys, String requestedKey) {
        List<String> out = new ArrayList<>();
        if (requestedKey != null && !requestedKey.trim().isEmpty()) out.add(requestedKey.trim());
        if (baseKeys != null) {
            for (String key : baseKeys) {
                if (key != null && !key.isEmpty() && !out.contains(key)) out.add(key);
            }
        }
        return out;
    }

    /**
     * 公共 Music 目录（需存储权限且真实可写）；不可用返回 null，调用方回落私有目录。
     */
    public static File publicMusicDir(Context context) {
        try {
            if (context == null) return null;
            if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) return null;
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) return null;
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    PUBLIC_MUSIC_SUB_DIR);
            if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) return null;
            File probe = new File(dir, ".write_test_" + System.nanoTime());
            if (!probe.createNewFile()) return null;
            probe.delete();
            return dir;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 把已缓存/下载的文件导出到公共 Music 目录；已在公共目录直接返回 already。
     * 私有文件复制成功后更新索引指向公共文件并删除私有原文件（不占双份空间）。
     */
    public static ExportResult exportToPublicMusic(Context context, long id) {
        ExportResult result = new ExportResult();
        if (context == null || id <= 0) {
            result.message = "导出失败";
            return result;
        }
        Context app = context.getApplicationContext();
        File publicDir = publicMusicDir(app);
        if (publicDir == null) {
            result.message = "无法写入公共 Music 目录（请授予存储权限）";
            return result;
        }
        DownloadedSong target = null;
        synchronized (KuwoDownloadManager.class) {
            for (DownloadedSong item : loadIndex(indexFile(app))) {
                if (item != null && item.id == id) {
                    target = item;
                    break;
                }
            }
        }
        if (target == null || target.filePath == null || target.filePath.isEmpty()) {
            result.message = "找不到缓存文件";
            return result;
        }
        File source = new File(target.filePath);
        if (!source.isFile()) {
            result.message = "缓存文件不存在";
            return result;
        }
        if (isInside(source, publicDir)) {
            result.ok = true;
            result.already = true;
            result.file = source;
            result.message = "已在公共 Music 目录：" + source.getAbsolutePath();
            return result;
        }
        String ext = target.format == null || target.format.isEmpty() ? "mp3" : target.format;
        String base = safeBaseName(target.name, target.artist);
        File dest = new File(publicDir, base + "." + ext);
        if (dest.exists()) dest = new File(publicDir, base + " (" + id + ")." + ext);
        File part = new File(publicDir, dest.getName() + ".part");
        try {
            copyFile(source, part);
            if (dest.exists() && !dest.delete()) throw new IOException("无法覆盖目标文件");
            if (!part.renameTo(dest)) throw new IOException("保存导出文件失败");
        } catch (Exception e) {
            if (part.exists()) part.delete();
            result.message = "导出失败：" + (e.getMessage() == null ? "存储不可写" : e.getMessage());
            return result;
        }
        synchronized (KuwoDownloadManager.class) {
            File index = indexFile(app);
            List<DownloadedSong> all = loadIndex(index);
            for (DownloadedSong item : all) {
                if (item != null && item.id == id) {
                    item.filePath = dest.getAbsolutePath();
                    item.sizeBytes = dest.length();
                    break;
                }
            }
            saveIndex(index, all);
        }
        if (!source.getAbsolutePath().equals(dest.getAbsolutePath())) source.delete();
        result.ok = true;
        result.file = dest;
        result.message = "已导出到 " + dest.getAbsolutePath();
        return result;
    }

    /** 删除一条已下载歌曲（文件 + 索引）；失败返回 false。 */
    public static synchronized boolean delete(Context context, long id) {
        if (context == null) return false;
        File index = indexFile(context);
        List<DownloadedSong> all = loadIndex(index);
        boolean removed = false;
        Iterator<DownloadedSong> iterator = all.iterator();
        while (iterator.hasNext()) {
            DownloadedSong song = iterator.next();
            if (song != null && song.id == id) {
                if (song.filePath != null && !song.filePath.isEmpty()) {
                    File file = new File(song.filePath);
                    if (file.exists()) file.delete();
                }
                iterator.remove();
                removed = true;
            }
        }
        if (removed) saveIndex(index, all);
        return removed;
    }

    // ==================== 实际下载 ====================

    private static void downloadNow(Context app, KuwoSong song, boolean preferPublicMusic,
                                    String requestedKey, String verb, ActiveTask task) {
        File publicDir = preferPublicMusic ? publicMusicDir(app) : null;
        final boolean publicDest = publicDir != null;
        File dir = publicDest ? publicDir : baseDir(app);
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
            toast(verb + "失败：" + song.name + "：无法创建目录");
            return;
        }
        // 下载品质不受播放音质偏好影响：优先用户本次选的档，失败回落到音质从优的可用档
        List<String> keys = qualityOrderForDownload(KuwoApi.playableQualityKeys(song), requestedKey);
        if (keys.isEmpty()) keys = Arrays.asList("320.mp3", "128.mp3");

        Exception lastError = null;
        int tried = 0;
        for (String key : keys) {
            if (task.cancelRequested) {
                toast("已取消下载：" + song.name);
                return;
            }
            if (tried >= 6) break; // 最多尝试 6 个品质，避免坏歌反复请求
            int dot = key.lastIndexOf('.');
            if (dot <= 0 || dot == key.length() - 1) continue;
            int bitrate;
            try {
                bitrate = Integer.parseInt(key.substring(0, dot));
            } catch (NumberFormatException e) {
                continue;
            }
            String format = key.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
            if (!isSafeToken(format)) continue;
            tried++;
            String ext = KuwoApi.decryptedExtension(format);
            File target = targetFile(app, dir, song, ext, publicDest);
            File part = new File(dir, target.getName() + ".part");
            try {
                synchronized (task) {
                    task.label = labelFor(song, bitrate, format);
                    task.status = "取流中";
                    task.doneBytes = 0L;
                    task.totalBytes = -1L;
                    task.speedBps = 0;
                    task.meter.invalidate();
                }
                KuwoAudioDownloader.download(song.id, key, part, (bytes, total) -> {
                    synchronized (task) {
                        task.doneBytes = bytes;
                        task.totalBytes = total;
                        task.status = KuwoApi.isEncryptedQualityKey(key) ? "下载并解密" : "下载中";
                        task.speedBps = task.meter.update(SystemClock.elapsedRealtime(), bytes);
                    }
                }, () -> task.cancelRequested);
                synchronized (task) {
                    task.status = "保存中";
                    task.speedBps = 0;
                }
                if (task.cancelRequested) throw new IOException("已取消");
                if (target.exists() && !target.equals(part) && !target.delete()) {
                    throw new IOException("无法覆盖旧文件");
                }
                if (!part.renameTo(target)) throw new IOException("保存" + verb + "文件失败");
                DownloadedSong downloaded = new DownloadedSong();
                downloaded.id = song.id;
                downloaded.name = song.name;
                downloaded.artist = song.artist;
                downloaded.cover = song.coverUrl;
                downloaded.durationSec = song.durationSec;
                downloaded.bitrate = bitrate;
                downloaded.format = ext;
                downloaded.label = labelFor(song, bitrate, format);
                downloaded.filePath = target.getAbsolutePath();
                downloaded.sizeBytes = target.length();
                synchronized (KuwoDownloadManager.class) {
                    File index = indexFile(app);
                    List<DownloadedSong> all = loadIndex(index);
                    Iterator<DownloadedSong> iterator = all.iterator();
                    while (iterator.hasNext()) {
                        DownloadedSong old = iterator.next();
                        if (old != null && old.id == song.id) {
                            if (old.filePath != null && !old.filePath.equals(downloaded.filePath)) {
                                File oldFile = new File(old.filePath);
                                if (oldFile.exists()) oldFile.delete();
                            }
                            iterator.remove();
                        }
                    }
                    all.add(0, downloaded);
                    saveIndex(index, all);
                }
                toast(verb + "完成：" + song.name + "（" + downloaded.label + "）"
                        + (publicDest ? "，已保存到公共 Music" : ""));
                return;
            } catch (Exception e) {
                lastError = e;
                if (part.exists()) part.delete();
                if (task.cancelRequested) {
                    toast("已取消下载：" + song.name);
                    return;
                }
            }
        }
        String reason = lastError == null || lastError.getMessage() == null ? "" : "：" + lastError.getMessage();
        toast(verb + "失败：" + song.name + reason);
    }

    private static File targetFile(Context app, File dir, KuwoSong song, String ext, boolean publicDest) {
        if (!publicDest) return new File(dir, song.id + "." + ext);
        String base = safeBaseName(song.name, song.artist);
        File candidate = new File(dir, base + "." + ext);
        if (!candidate.exists()) return candidate;
        // 同名文件可能属于别的歌曲/用户文件：带 rid 区分，避免覆盖
        if (belongsTo(app, song.id, candidate)) return candidate;
        return new File(dir, base + " (" + song.id + ")." + ext);
    }

    private static boolean belongsTo(Context context, long songId, File file) {
        String path = file.getAbsolutePath();
        synchronized (KuwoDownloadManager.class) {
            for (DownloadedSong item : loadIndex(indexFile(context))) {
                if (item != null && item.id == songId && path.equals(item.filePath)) return true;
            }
        }
        return false;
    }

    private static String safeBaseName(String name, String artist) {
        String title = name == null ? "" : name.trim();
        String who = artist == null ? "" : artist.trim();
        String raw = who.isEmpty() ? title : (title.isEmpty() ? who : title + " - " + who);
        String safe = FileUtil.stringToFile(raw);
        if (safe == null || safe.trim().isEmpty()) safe = "未命名";
        if (safe.length() > 80) safe = safe.substring(0, 80).trim();
        return safe.isEmpty() ? "未命名" : safe;
    }

    private static boolean isInside(File file, File dir) {
        try {
            String parent = dir.getCanonicalPath();
            String path = file.getCanonicalPath();
            return path.startsWith(parent + File.separator);
        } catch (IOException e) {
            return file.getAbsolutePath().startsWith(dir.getAbsolutePath() + File.separator);
        }
    }

    private static void copyFile(File source, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("无法创建目录");
        try (InputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            out.getFD().sync();
        }
    }

    private static String labelFor(KuwoSong song, int bitrate, String format) {
        for (KuwoSong.Quality quality : song.qualities) {
            if (quality != null && quality.bitrate == bitrate && format.equalsIgnoreCase(quality.format)
                    && quality.label != null && !quality.label.isEmpty()) {
                return quality.label;
            }
        }
        return bitrate + "K " + format.toUpperCase(java.util.Locale.ROOT);
    }

    private static boolean isSafeToken(String value) {
        if (value == null || value.isEmpty()) return false;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (!((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9'))) return false;
        }
        return true;
    }

    private static void toast(String message) {
        MAIN.post(() -> MsgUtil.showMsg(message));
    }

    // ==================== 索引文件（包内可见，单测直接测） ====================

    static List<DownloadedSong> loadIndex(File file) {
        List<DownloadedSong> list = new ArrayList<>();
        if (file == null || !file.exists()) return list;
        try {
            String text = readUtf8(file);
            if (text.trim().isEmpty()) return list;
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                DownloadedSong song = new DownloadedSong();
                song.id = o.optLong("id", 0);
                if (song.id <= 0) continue;
                song.name = o.optString("name", "");
                song.artist = o.optString("artist", "");
                song.cover = o.optString("cover", "");
                song.filePath = o.optString("filePath", "");
                song.format = o.optString("format", "");
                song.label = o.optString("label", "");
                song.bitrate = o.optInt("bitrate", 0);
                song.durationSec = o.optInt("duration", 0);
                song.sizeBytes = o.optLong("size", 0);
                list.add(song);
            }
        } catch (Throwable ignored) {
            return new ArrayList<>();
        }
        return list;
    }

    static boolean saveIndex(File file, List<DownloadedSong> list) {
        if (file == null) return false;
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) return false;
            JSONArray array = new JSONArray();
            if (list != null) {
                for (DownloadedSong song : list) {
                    if (song == null || song.id <= 0) continue;
                    JSONObject o = new JSONObject();
                    o.put("id", song.id);
                    o.put("name", song.name == null ? "" : song.name);
                    o.put("artist", song.artist == null ? "" : song.artist);
                    o.put("cover", song.cover == null ? "" : song.cover);
                    o.put("filePath", song.filePath == null ? "" : song.filePath);
                    o.put("format", song.format == null ? "" : song.format);
                    o.put("label", song.label == null ? "" : song.label);
                    o.put("bitrate", song.bitrate);
                    o.put("duration", song.durationSec);
                    o.put("size", song.sizeBytes);
                    array.put(o);
                }
            }
            File temp = new File(file.getAbsolutePath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(array.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (file.exists() && !file.delete()) return false;
            return temp.renameTo(file);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}

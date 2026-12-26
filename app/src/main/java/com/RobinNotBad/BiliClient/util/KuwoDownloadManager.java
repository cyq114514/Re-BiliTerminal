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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.Call;

/**
 * 酷我音乐下载/缓存管理：
 * <ul>
 *   <li>{@link #download}：长按歌曲「下载」，保存到应用专属目录 {@code <externalFilesDir|filesDir>/kuwo_music/}；</li>
 *   <li>{@link #cache}：播放器「更多 → 缓存音频」，优先写公共 {@code Music/Re-BiliTerminal/}，
 *       无存储权限/不可写时回落应用私有目录；</li>
 *   <li>{@link #exportToPublicMusic}：把私有目录里的缓存导出到公共 Music 目录（下载页长按「导出」）。</li>
 * </ul>
 * 支持加密音质（mflac/mgg）：下载时由 {@link KuwoAudioDownloader} 解密为 flac/ogg 后再落盘。
 * 索引文件 {@code downloads.json} 保存在应用私有根目录，下载按入队顺序串行执行（同一时刻一条）。
 *
 * <p>可靠性约定：
 * <ul>
 *   <li>取消即时生效：已开始的 OkHttp 请求会被 {@link Call#cancel()} 打断并唤醒工作线程，
 *       排队任务立即移出队列；旧任务的临时文件带独立后缀，不会污染后续新任务；</li>
 *   <li>每个品质网络失败自动重试一次，仍失败再回落到下一档品质；</li>
 *   <li>全部品质失败后任务进入「下载失败」列表（可重试/移除），不再只弹一次 toast 就消失；</li>
 *   <li>进行中任务与失败任务写入 {@code pending_downloads.json}：进程被杀后重新进入，
 *       遗留任务会以「下载中断」展示并可一键重试，不会留下无响应的僵尸任务或堵住队列。</li>
 * </ul>
 */
public final class KuwoDownloadManager {

    private static final String DIR_NAME = "kuwo_music";
    private static final String INDEX_FILE = "downloads.json";
    /** 进行中/失败任务日志：进程重启后据此恢复「下载中断」的失败任务供用户重试 */
    private static final String JOURNAL_FILE = "pending_downloads.json";
    /** 失败列表上限，避免长期积累占满界面与文件 */
    private static final int MAX_FAILED_ENTRIES = 20;
    /** 单次任务最多尝试的品质档数 */
    private static final int MAX_QUALITY_KEYS = 6;
    /** 单次任务网络请求总次数上限（含重试），避免弱网下长时间占着队列 */
    private static final int MAX_ATTEMPTS = 10;
    private static final int MAX_RETRY_PER_KEY = 2;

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

    /** 统一守卫：任务表、失败表、队列、运行中任务及任务可变字段都由它保护。 */
    private static final Object LOCK = new Object();
    /** 排队中/下载中的任务（按入队顺序） */
    private static final LinkedHashMap<Long, ActiveTask> TASKS = new LinkedHashMap<>();
    /** 下载失败/被中断的任务（按失败顺序，持久化到 JOURNAL_FILE） */
    private static final LinkedHashMap<Long, ActiveTask> FAILED = new LinkedHashMap<>();
    /** 等待执行的队列（任务可能已被取消/替换，轮到时会跳过） */
    private static final ArrayDeque<ActiveTask> QUEUE = new ArrayDeque<>();
    private static ActiveTask runningTask;
    private static boolean failedLoaded;
    private static final AtomicLong TOKEN = new AtomicLong();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 任务快照（排队/进行中/失败统一结构；界面只读深拷贝） */
    public static class ActiveTask {
        public String source = "kuwo"; // "kuwo" 或 "bili"（DownloadService 音频缓存）
        public long id;
        public String name = "";
        public String artist = "";
        public String cover = "";
        public String label = "";      // 当前品质标签，如 无损 FLAC / 320K MP3
        public String status = "排队中"; // 排队中 / 取流中 / 下载中 / 下载并解密 / 保存中 / 下载失败 等
        public long doneBytes;
        public long totalBytes = -1L;  // <=0 表示总大小未知
        public double speedBps;        // 平滑后的下载速度（字节/秒）
        public boolean queuedOnly;     // B 站任务专用：仅在队列中尚未开始（可安全移出队列）
        public boolean failed;         // 下载失败或上次被中断，等待用户重试/移除
        public boolean interrupted;    // 进程重启/服务掉线后遗留的任务（尚未真正尝试失败）
        public String error = "";      // 失败原因
        public String qualityKey = ""; // 用户请求的品质键（重试时沿用）
        public boolean cache;          // true = 缓存音频（偏好公共 Music），false = 下载
        public volatile boolean cancelRequested;

        transient KuwoSong song;
        transient Context app;
        transient String verb = "下载";
        transient long token;
        transient volatile Call activeCall;
        transient volatile Thread workerThread;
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
            out.failed = failed;
            out.interrupted = interrupted;
            out.error = error;
            out.qualityKey = qualityKey;
            out.cache = cache;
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

    private static File journalFile(Context context) {
        return new File(baseDir(context), JOURNAL_FILE);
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

    /** 是否有下载任务正在排队或进行中（下载页据此轮询刷新）。 */
    public static boolean hasActiveDownloads() {
        synchronized (LOCK) {
            return !TASKS.isEmpty();
        }
    }

    public static boolean isDownloading(long id) {
        synchronized (LOCK) {
            return TASKS.containsKey(id);
        }
    }

    /** 当前排队/进行中的酷我任务快照（按入队顺序，深拷贝字段，界面可安全读取）。 */
    public static List<ActiveTask> activeTasks() {
        synchronized (LOCK) {
            List<ActiveTask> out = new ArrayList<>();
            for (ActiveTask task : TASKS.values()) {
                if (task != null) out.add(task.copy());
            }
            return out;
        }
    }

    /** 失败/被中断的酷我任务（首次调用会从磁盘恢复上次进程遗留的未完成任务）。 */
    public static List<ActiveTask> failedTasks(Context context) {
        if (context == null) return new ArrayList<>();
        Context app = context.getApplicationContext();
        synchronized (LOCK) {
            ensureFailedLoadedLocked(app);
            List<ActiveTask> out = new ArrayList<>();
            for (ActiveTask task : FAILED.values()) {
                if (task != null) out.add(task.copy());
            }
            return out;
        }
    }

    /**
     * 重试一条失败/中断的任务（沿用歌曲、下载类型与原音质偏好）。
     * 返回是否成功重新入队。
     */
    public static boolean retryFailed(Context context, long id) {
        if (context == null) return false;
        Context app = context.getApplicationContext();
        String verb;
        String name;
        synchronized (LOCK) {
            ensureFailedLoadedLocked(app);
            ActiveTask failed = FAILED.get(id);
            if (failed == null || failed.song == null) return false;
            verb = failed.verb == null || failed.verb.isEmpty()
                    ? (failed.cache ? "缓存" : "下载") : failed.verb;
            name = failed.name;
            if (TASKS.containsKey(id)) {
                toast("正在" + verb + "中：" + name);
                return false;
            }
            FAILED.remove(id);
            ActiveTask task = newTask(failed.song, app, failed.cache, failed.qualityKey, verb);
            TASKS.put(id, task);
            QUEUE.addLast(task);
            persistLocked(app);
            scheduleLocked();
        }
        toast("重新开始" + verb + "：" + name);
        return true;
    }

    /** 移除一条失败/中断的任务记录（不改动已下载文件）。 */
    public static boolean dismissFailed(Context context, long id) {
        if (context == null) return false;
        Context app = context.getApplicationContext();
        synchronized (LOCK) {
            ensureFailedLoadedLocked(app);
            ActiveTask removed = FAILED.remove(id);
            if (removed == null) return false;
            persistLocked(app);
            return true;
        }
    }

    /**
     * 请求取消一个正在排队或下载中的酷我任务：
     * <ul>
     *   <li>排队中的立即从队列与界面移除；</li>
     *   <li>下载中的立即移出界面、打断当前 OkHttp 请求并唤醒工作线程，
     *       同时立刻调度下一条排队任务，不再出现「正在取消」卡死或堵住新下载。</li>
     * </ul>
     */
    public static boolean cancelDownload(long id) {
        Call call = null;
        Thread thread = null;
        boolean wasRunning = false;
        String name;
        synchronized (LOCK) {
            ActiveTask task = TASKS.get(id);
            if (task == null) return false;
            task.cancelRequested = true;
            task.speedBps = 0;
            name = task.name;
            if (task == runningTask) {
                wasRunning = true;
                task.status = "正在取消";
                runningTask = null;
                call = task.activeCall;
                thread = task.workerThread;
            } else {
                task.status = "已取消";
            }
            TASKS.remove(id);
            persistLocked(task.app);
            // 若是运行中任务被取消，立即让后续排队任务开跑，不受旧线程收尾速度影响
            scheduleLocked();
        }
        if (call != null) {
            try {
                call.cancel();
            } catch (Throwable ignored) {
            }
        }
        if (wasRunning && thread != null) {
            try {
                thread.interrupt();
            } catch (Throwable ignored) {
            }
        }
        toast("已取消下载：" + (name == null ? "" : name));
        return true;
    }

    /** 品质键对应的品质展示标签（下载弹窗/进行中卡片共用）。 */
    public static String labelForKey(KuwoSong song, String key) {
        if (key == null) return "自动";
        int dot = key.lastIndexOf('.');
        if (dot <= 0 || dot == key.length() - 1) return "自动";
        try {
            int bitrate = Integer.parseInt(key.substring(0, dot));
            String format = key.substring(dot + 1).toLowerCase(Locale.ROOT);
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

    private static ActiveTask newTask(KuwoSong song, Context app, boolean preferPublicMusic,
                                      String qualityKey, String verb) {
        String chosen = qualityKey == null ? "" : qualityKey.trim();
        ActiveTask task = new ActiveTask(song.id);
        task.song = song;
        task.app = app;
        task.verb = verb == null || verb.isEmpty() ? (preferPublicMusic ? "缓存" : "下载") : verb;
        task.cache = preferPublicMusic;
        task.qualityKey = chosen;
        task.name = song.name == null ? "" : song.name;
        task.artist = song.artist == null ? "" : song.artist;
        task.cover = song.coverUrl == null ? "" : song.coverUrl;
        task.label = chosen.isEmpty() ? "自动" : labelForKey(song, chosen);
        task.status = "排队中";
        task.token = TOKEN.incrementAndGet();
        return task;
    }

    private static void enqueue(final Context context, final KuwoSong song,
                                final boolean preferPublicMusic, final String qualityKey,
                                final String verb) {
        if (context == null || song == null || song.id <= 0) return;
        final Context app = context.getApplicationContext();
        final String chosen = qualityKey == null ? "" : qualityKey.trim();
        boolean duplicate = false;
        synchronized (LOCK) {
            ensureFailedLoadedLocked(app);
            if (TASKS.containsKey(song.id)) {
                duplicate = true;
            } else {
                ActiveTask task = newTask(song, app, preferPublicMusic, chosen, verb);
                // 新请求替换同一首歌旧的失败/中断记录
                FAILED.remove(song.id);
                TASKS.put(song.id, task);
                QUEUE.addLast(task);
                persistLocked(app);
                scheduleLocked();
            }
        }
        if (duplicate) {
            toast("正在" + verb + "中：" + song.name);
            return;
        }
        toast("开始" + verb + "：" + song.name);
    }

    // ==================== 队列与失败记录持久化 ====================

    /** 在 LOCK 内调用：若当前没有运行中任务，取出下一条有效任务启动工作线程。 */
    private static void scheduleLocked() {
        while (runningTask == null) {
            ActiveTask next = QUEUE.pollFirst();
            if (next == null) return;
            if (next.cancelRequested) continue;
            if (TASKS.get(next.id) != next) continue;
            runningTask = next;
            final ActiveTask task = next;
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    runTask(task);
                }
            }, "kuwo-download-" + task.id);
            worker.setDaemon(true);
            task.workerThread = worker;
            worker.start();
            return;
        }
    }

    private static final int OUTCOME_OK = 0;
    private static final int OUTCOME_CANCELLED = 1;
    private static final int OUTCOME_FAILED = 2;

    private static final class Outcome {
        int code = OUTCOME_FAILED;
        String error = "";
        String successText = null;
        /** 已在 downloadNow 的 LOCK 临界区内完成文件改名、索引落盘与 TASKS 移除 */
        boolean committed;
    }

    private static void runTask(ActiveTask task) {
        Outcome outcome = new Outcome();
        try {
            outcome = downloadNow(task.app, task);
        } catch (Throwable t) {
            if (task.cancelRequested) {
                outcome.code = OUTCOME_CANCELLED;
            } else {
                outcome.code = OUTCOME_FAILED;
                outcome.error = t.getMessage() == null
                        ? "未知错误(" + t.getClass().getSimpleName() + ")" : t.getMessage();
            }
        }
        boolean toastSuccess = false;
        boolean toastFailed = false;
        String failText = null;
        synchronized (LOCK) {
            if (task.workerThread == Thread.currentThread()) task.workerThread = null;
            if (runningTask == task) runningTask = null;
            boolean current = TASKS.get(task.id) == task;
            task.activeCall = null;
            if (task.cancelRequested) {
                // 取消通常已由 cancelDownload 移出并持久化；这里兜底清理
                if (current) {
                    TASKS.remove(task.id);
                    persistLocked(task.app);
                }
            } else if (outcome.code == OUTCOME_OK) {
                if (outcome.committed) {
                    // 文件与索引已在 downloadNow 的 LOCK 内提交并移出 TASKS，这里只负责完成提示
                    toastSuccess = outcome.successText != null;
                } else if (current) {
                    TASKS.remove(task.id);
                    persistLocked(task.app);
                    toastSuccess = outcome.successText != null;
                }
            } else if (outcome.code == OUTCOME_FAILED) {
                if (current) {
                    TASKS.remove(task.id);
                    task.failed = true;
                    task.interrupted = false;
                    task.status = "下载失败";
                    task.error = outcome.error == null || outcome.error.isEmpty()
                            ? "下载失败" : outcome.error;
                    task.speedBps = 0;
                    task.doneBytes = 0L;
                    FAILED.remove(task.id);
                    FAILED.put(task.id, task);
                    trimFailedLocked();
                    persistLocked(task.app);
                    toastFailed = true;
                    failText = "下载失败：" + task.name + "（" + task.error + "）";
                }
            } else if (current) {
                TASKS.remove(task.id);
                persistLocked(task.app);
            }
            scheduleLocked();
        }
        if (toastSuccess && outcome.successText != null) toast(outcome.successText);
        if (toastFailed && failText != null) toast(failText);
    }

    private static void trimFailedLocked() {
        Iterator<Map.Entry<Long, ActiveTask>> iterator = FAILED.entrySet().iterator();
        while (FAILED.size() > MAX_FAILED_ENTRIES && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }

    private static void addJournalEntry(JSONArray array, ActiveTask task, boolean active) {
        if (array == null || task == null) return;
        JSONObject songJson = KuwoFavoriteStore.songToJson(task.song);
        if (songJson == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("id", task.id);
            o.put("song", songJson);
            o.put("cache", task.cache);
            o.put("qualityKey", task.qualityKey == null ? "" : task.qualityKey);
            o.put("label", task.label == null ? "" : task.label);
            o.put("active", active);
            o.put("error", task.error == null ? "" : task.error);
            array.put(o);
        } catch (Throwable ignored) {
        }
    }

    /** 在 LOCK 内调用：把当前进行中任务（active=true）与失败任务写入日志文件。 */
    private static void persistLocked(Context app) {
        if (app == null) return;
        try {
            File file = journalFile(app);
            JSONArray array = new JSONArray();
            for (ActiveTask task : TASKS.values()) {
                addJournalEntry(array, task, true);
            }
            for (ActiveTask task : FAILED.values()) {
                addJournalEntry(array, task, false);
            }
            if (array.length() == 0) {
                if (file.exists()) file.delete();
                return;
            }
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) return;
            File temp = new File(file.getAbsolutePath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(array.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!temp.renameTo(file)) temp.delete();
        } catch (Throwable ignored) {
            // 日志写失败不影响下载主流程
        }
    }

    /**
     * 在 LOCK 内调用：首次使用时载入日志文件中的失败任务；
     * 上次进程遗留的 active=true 任务视为「下载中断」并转为可重试的失败任务。
     */
    private static void ensureFailedLoadedLocked(Context app) {
        if (failedLoaded || app == null) return;
        failedLoaded = true;
        File file = journalFile(app);
        if (!file.isFile()) return;
        boolean normalized = false;
        try {
            String text = readUtf8(file);
            if (text.trim().isEmpty()) {
                file.delete();
                return;
            }
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                boolean wasActive = o.optBoolean("active", false);
                KuwoSong song = KuwoFavoriteStore.songFromJson(o.optJSONObject("song"));
                if (song == null || song.id <= 0) continue;
                ActiveTask task = newTask(song, app, o.optBoolean("cache", false),
                        o.optString("qualityKey", ""), null);
                String savedLabel = o.optString("label", "");
                if (!savedLabel.isEmpty()) task.label = savedLabel;
                task.failed = true;
                task.interrupted = wasActive;
                task.status = wasActive ? "下载中断" : "下载失败";
                String savedError = o.optString("error", "");
                if (wasActive) {
                    task.error = savedError.isEmpty() ? "上次下载被中断，点击重试" : savedError;
                } else {
                    task.error = savedError.isEmpty() ? "下载失败" : savedError;
                }
                if (wasActive) normalized = true;
                if (!TASKS.containsKey(task.id) && !FAILED.containsKey(task.id)) {
                    FAILED.put(task.id, task);
                }
            }
            trimFailedLocked();
            if (normalized) persistLocked(app);
        } catch (Throwable ignored) {
            // 记录损坏时忽略，不阻断下载与页面展示
        }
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
        final long capturedLength = source.length();
        String token = String.valueOf(TOKEN.incrementAndGet());
        File part = new File(publicDir, ".export-" + id + "-" + token + ".part");
        try {
            copyFile(source, part);
            Runnable hook = exportCopyHookForTests;
            if (hook != null) hook.run();
        } catch (Exception e) {
            if (part.exists()) part.delete();
            result.message = "导出失败：" + (e.getMessage() == null ? "存储不可写" : e.getMessage());
            return result;
        }
        synchronized (KuwoDownloadManager.class) {
            File index = indexFile(app);
            List<DownloadedSong> all = loadIndex(index);
            DownloadedSong current = null;
            for (DownloadedSong item : all) {
                if (item != null && item.id == id) {
                    current = item;
                    break;
                }
            }
            if (current == null || current.filePath == null || current.filePath.isEmpty()) {
                part.delete();
                result.message = "导出失败：缓存文件已变更";
                return result;
            }
            File currentFile = new File(current.filePath);
            if (isInside(currentFile, publicDir) && currentFile.isFile()) {
                part.delete();
                result.ok = true;
                result.already = true;
                result.file = currentFile;
                result.message = "已在公共 Music 目录：" + currentFile.getAbsolutePath();
                return result;
            }
            if (!currentFile.getAbsolutePath().equals(source.getAbsolutePath())
                    || !currentFile.isFile() || currentFile.length() != capturedLength) {
                part.delete();
                result.message = "导出失败：缓存文件已变更，请重试";
                return result;
            }
            File dest = allocateUniqueExportFile(publicDir, base, id, ext);
            if (dest.exists() || !part.renameTo(dest) || !dest.isFile()) {
                part.delete();
                result.message = "导出失败：保存导出文件失败";
                return result;
            }
            current.filePath = dest.getAbsolutePath();
            current.sizeBytes = dest.length();
            if (!saveIndex(index, all)) {
                // 索引未持久化：回滚本次新导出的文件，源音频与索引保持原样
                dest.delete();
                part.delete();
                result.message = "导出失败：保存下载索引失败";
                return result;
            }
            // 索引已持久化成功：更新 sidecar 的 media 文件名并迁移到新路径，再删除私有源文件
            boolean sidecarMigrated = LyricProvider.migrateLocalSidecarForExport(
                    source.getAbsolutePath(), dest.getAbsolutePath());
            if (!source.getAbsolutePath().equals(dest.getAbsolutePath())) {
                source.delete();
                if (!sidecarMigrated) {
                    LyricProvider.deleteLocalSidecarForMedia(source.getAbsolutePath());
                }
            }
            result.ok = true;
            result.file = dest;
            result.message = "已导出到 " + dest.getAbsolutePath();
            return result;
        }
    }

    private static File allocateUniqueTargetFile(File dir, KuwoSong song, String ext, boolean publicDest) {
        if (!publicDest) {
            File preferred = new File(dir, song.id + "." + ext);
            if (!preferred.exists()) return preferred;
            long n = TOKEN.incrementAndGet();
            File candidate = new File(dir, song.id + " (" + n + ")." + ext);
            while (candidate.exists()) {
                n = TOKEN.incrementAndGet();
                candidate = new File(dir, song.id + " (" + n + ")." + ext);
            }
            return candidate;
        }
        return allocateUniqueExportFile(dir, safeBaseName(song.name, song.artist), song.id, ext);
    }

    /** 永不覆盖已有文件：依次尝试 base.ext、base (id).ext、base (id - n).ext。 */
    private static File allocateUniqueExportFile(File dir, String base, long id, String ext) {
        File candidate = new File(dir, base + "." + ext);
        if (!candidate.exists()) return candidate;
        candidate = new File(dir, base + " (" + id + ")." + ext);
        if (!candidate.exists()) return candidate;
        int n = 2;
        while (true) {
            candidate = new File(dir, base + " (" + id + " - " + n + ")." + ext);
            if (!candidate.exists()) return candidate;
            n++;
        }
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
                    LyricProvider.deleteLocalSidecarForMedia(song.filePath);
                }
                iterator.remove();
                removed = true;
            }
        }
        if (removed) saveIndex(index, all);
        return removed;
    }

    // ==================== 实际下载 ====================

    private static Outcome downloadNow(Context app, ActiveTask task) {
        Outcome out = new Outcome();
        final KuwoSong song = task.song;
        if (song == null || song.id <= 0) {
            out.error = "歌曲信息丢失";
            return out;
        }
        if (task.cancelRequested) {
            out.code = OUTCOME_CANCELLED;
            return out;
        }
        File publicDir = task.cache ? publicMusicDir(app) : null;
        final boolean publicDest = publicDir != null;
        File dir = publicDest ? publicDir : baseDir(app);
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
            out.error = "无法创建目录";
            return out;
        }
        // 下载品质不受播放音质偏好影响：优先用户本次选的档，失败回落到音质从优的可用档
        List<String> keys = qualityOrderForDownload(KuwoApi.playableQualityKeys(song), task.qualityKey);
        if (keys.isEmpty()) keys = Arrays.asList("320.mp3", "128.mp3");

        Exception lastError = null;
        int tried = 0;
        int attempts = 0;
        for (String key : keys) {
            if (task.cancelRequested) {
                out.code = OUTCOME_CANCELLED;
                return out;
            }
            if (tried >= MAX_QUALITY_KEYS) break; // 最多尝试若干品质，避免坏歌反复请求
            int dot = key.lastIndexOf('.');
            if (dot <= 0 || dot == key.length() - 1) continue;
            int bitrate;
            try {
                bitrate = Integer.parseInt(key.substring(0, dot));
            } catch (NumberFormatException e) {
                continue;
            }
            String format = key.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (!isSafeToken(format)) continue;
            tried++;
            String ext = KuwoApi.decryptedExtension(format);
            File target = targetFile(app, dir, song, ext, publicDest);
            // 每个任务使用独立临时文件名：被取消的旧线程即使稍后才退出，也只会删自己的 part
            File part = new File(dir, target.getName() + "." + task.token + ".part");
            for (int attempt = 1; attempt <= MAX_RETRY_PER_KEY; attempt++) {
                if (task.cancelRequested) {
                    if (part.exists()) part.delete();
                    out.code = OUTCOME_CANCELLED;
                    return out;
                }
                if (attempts >= MAX_ATTEMPTS) break;
                attempts++;
                final String qualityKey = key;
                try {
                    synchronized (LOCK) {
                        task.label = labelFor(song, bitrate, format);
                        task.status = "取流中";
                        task.doneBytes = 0L;
                        task.totalBytes = -1L;
                        task.speedBps = 0;
                        task.error = "";
                        task.meter.invalidate();
                        task.activeCall = null;
                    }
                    KuwoAudioDownloader.CancelCheck check = new KuwoAudioDownloader.CancelCheck() {
                        @Override
                        public boolean isCancelled() {
                            return task.cancelRequested;
                        }

                        @Override
                        public void attach(Call call) {
                            task.activeCall = call;
                            if (task.cancelRequested) {
                                try {
                                    call.cancel();
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    };
                    KuwoAudioDownloader.download(song.id, qualityKey, part, (bytes, total) -> {
                        synchronized (LOCK) {
                            task.doneBytes = bytes;
                            task.totalBytes = total;
                            task.status = KuwoApi.isEncryptedQualityKey(qualityKey) ? "下载并解密" : "下载中";
                            task.speedBps = task.meter.update(SystemClock.elapsedRealtime(), bytes);
                        }
                    }, check);
                    DownloadedSong downloaded = new DownloadedSong();
                    downloaded.id = song.id;
                    downloaded.name = song.name;
                    downloaded.artist = song.artist;
                    downloaded.cover = song.coverUrl;
                    downloaded.durationSec = song.durationSec;
                    downloaded.bitrate = bitrate;
                    downloaded.format = ext;
                    downloaded.label = labelFor(song, bitrate, format);

                    // 测试钩子放在锁外调用，允许钩子里调用 cancelDownload（其内部也要抢 LOCK）。
                    BeforeCommitHookForTests hook = beforeCommitHookForTests;
                    if (hook != null) hook.beforeCommit(task.id);

                    // 取消与文件提交互斥：cancelDownload 也在 LOCK 内写 cancelRequested 并移出 TASKS。
                    // 检查取消 + part 改名 + 写索引 + 移出 TASKS 必须在同一临界区完成，杜绝
                    // 「检查后取消又提交文件」或「文件已改名但索引未写/任务状态悬置」。
                    final long taskGeneration = task.token;
                    synchronized (LOCK) {
                        if (task.cancelRequested || TASKS.get(task.id) != task || runningTask != task
                                || task.token != taskGeneration || Thread.currentThread().isInterrupted()) {
                            throw new IOException("已取消");
                        }
                        task.activeCall = null;
                        task.status = "保存中";
                        task.speedBps = 0;
                        // 代际复核 + 独立无覆盖目标路径 + 索引持久化成功后才清理旧文件。
                        // 与导出共用 KuwoDownloadManager.class 锁，串行化目标路径分配/索引提交，
                        // 仍保持 LOCK -> class 的单向锁顺序。
                        synchronized (KuwoDownloadManager.class) {
                            if (task.cancelRequested || TASKS.get(task.id) != task || runningTask != task
                                    || task.token != taskGeneration) {
                                throw new IOException("已取消");
                            }
                            if (!part.isFile() || part.length() <= 0) {
                                throw new IOException("临时文件不存在");
                            }
                            File finalFile = allocateUniqueTargetFile(dir, song, ext, publicDest);
                            if (finalFile.exists()) throw new IOException("目标文件已存在");
                            if (!part.renameTo(finalFile) || !finalFile.isFile()) {
                                throw new IOException("保存文件失败");
                            }
                            downloaded.filePath = finalFile.getAbsolutePath();
                            downloaded.sizeBytes = finalFile.length();
                            List<File> obsolete = new ArrayList<>();
                            File index = indexFile(app);
                            List<DownloadedSong> all = loadIndex(index);
                            Iterator<DownloadedSong> iterator = all.iterator();
                            while (iterator.hasNext()) {
                                DownloadedSong old = iterator.next();
                                if (old != null && old.id == song.id) {
                                    if (old.filePath != null
                                            && !old.filePath.equals(downloaded.filePath)) {
                                        obsolete.add(new File(old.filePath));
                                    }
                                    iterator.remove();
                                }
                            }
                            all.add(0, downloaded);
                            if (!saveIndex(index, all)) {
                                // 索引未持久化：只删除本次新建的唯一路径文件，旧音频与旧索引原样保留
                                finalFile.delete();
                                throw new IOException("保存下载索引失败");
                            }
                            // 索引已持久化成功：才清理旧路径文件与旧歌词 sidecar
                            TASKS.remove(task.id);
                            persistLocked(app);
                            for (File oldFile : obsolete) {
                                try {
                                    if (oldFile.getAbsolutePath().equals(finalFile.getAbsolutePath())) continue;
                                    boolean stillReferenced = false;
                                    for (DownloadedSong remain : all) {
                                        if (remain != null
                                                && oldFile.getAbsolutePath().equals(remain.filePath)) {
                                            stillReferenced = true;
                                            break;
                                        }
                                    }
                                    if (!stillReferenced) {
                                        if (oldFile.exists()) oldFile.delete();
                                        LyricProvider.deleteLocalSidecarForMedia(oldFile.getAbsolutePath());
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                            out.code = OUTCOME_OK;
                            out.committed = true;
                            out.successText = task.verb + "完成：" + song.name + "（" + downloaded.label + "）"
                                    + (publicDest ? "，已保存到公共 Music" : "");
                            return out;
                        }
                    }
                } catch (Exception e) {
                    boolean removed;
                    synchronized (LOCK) {
                        task.activeCall = null;
                        removed = TASKS.get(task.id) != task;
                    }
                    if (part.exists()) part.delete();
                    if (task.cancelRequested || removed) {
                        out.code = OUTCOME_CANCELLED;
                        return out;
                    }
                    lastError = e;
                    // 同一品质遇瞬时网络错误先重试一次，仍失败再回落到下一档品质
                    if (attempt < MAX_RETRY_PER_KEY && isRetryable(e)) {
                        try {
                            Thread.sleep(250L);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            if (task.cancelRequested) {
                                out.code = OUTCOME_CANCELLED;
                                return out;
                            }
                        }
                        continue;
                    }
                    break;
                }
            }
        }
        if (task.cancelRequested) {
            out.code = OUTCOME_CANCELLED;
            return out;
        }
        out.code = OUTCOME_FAILED;
        out.error = lastError == null || lastError.getMessage() == null
                ? "没有可用音质" : lastError.getMessage();
        return out;
    }

    /** 判断失败是否值得对同一品质立即重试（取消、音质不可用、4xx 参数类错误不重试）。 */
    private static boolean isRetryable(Exception e) {
        if (!(e instanceof IOException)) return false;
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (msg.contains("已取消") || msg.contains("音质不可用") || msg.contains("无效音质")
                || msg.contains("无效码率") || msg.contains("缺少 ekey") || msg.contains("解密密钥无效")
                || msg.contains("HTTP 400") || msg.contains("HTTP 401") || msg.contains("HTTP 403")
                || msg.contains("HTTP 404")) {
            return false;
        }
        return true;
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
        if (song != null && song.qualities != null) {
            for (KuwoSong.Quality quality : song.qualities) {
                if (quality != null && quality.bitrate == bitrate && format.equalsIgnoreCase(quality.format)
                        && quality.label != null && !quality.label.isEmpty()) {
                    return quality.label;
                }
            }
        }
        return bitrate + "K " + format.toUpperCase(Locale.ROOT);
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
            boolean ok = temp.renameTo(file);
            if (!ok) temp.delete();
            return ok;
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

    // ==================== 测试辅助（仅包内单测使用） ====================

    interface BeforeCommitHookForTests {
        void beforeCommit(long taskId) throws Exception;
    }

    /** 仅单测注入：在文件提交临界区（LOCK）之前调用，用于确定性模拟「取消与提交同时到达」。 */
    static volatile BeforeCommitHookForTests beforeCommitHookForTests;

    /** 仅单测注入：导出复制完成、提交临界区之前调用，用于确定性并发导出测试。 */
    static volatile Runnable exportCopyHookForTests;

    /** 清空内存任务状态并允许重新从磁盘载入（单测隔离用，生产代码不调用）。 */
    static void resetStateForTests() {
        beforeCommitHookForTests = null;
        exportCopyHookForTests = null;
        Call call = null;
        synchronized (LOCK) {
            for (ActiveTask task : TASKS.values()) {
                task.cancelRequested = true;
                if (task.activeCall != null) call = task.activeCall;
            }
            TASKS.clear();
            FAILED.clear();
            QUEUE.clear();
            runningTask = null;
            failedLoaded = false;
        }
        if (call != null) {
            try {
                call.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 单测模拟"上次进程留下进行中任务"：直接写入日志文件条目。 */
    static boolean writeJournalForTests(Context context, ActiveTask task, boolean active, String error) {
        if (context == null || task == null) return false;
        JSONArray array = new JSONArray();
        addJournalEntry(array, task, active);
        try {
            File file = journalFile(context);
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) return false;
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(array.toString().getBytes(StandardCharsets.UTF_8));
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}

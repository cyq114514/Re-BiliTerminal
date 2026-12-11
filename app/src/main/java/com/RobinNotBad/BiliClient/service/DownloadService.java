package com.RobinNotBad.BiliClient.service;

import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.api.BgmApi;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.helper.sql.DownloadSqlHelper;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.model.bgm.BgmSubject;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.SubtitleLink;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.source.model.SourceMedia;
import com.RobinNotBad.BiliClient.source.play.HlsDownloader;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.LyricProvider;
import com.RobinNotBad.BiliClient.util.MediaMerger;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.Inflater;

import okhttp3.HttpUrl;
import okhttp3.Response;
import okio.BufferedSink;
import okio.Okio;
import okio.Sink;

public class DownloadService extends Service {
    public static volatile boolean started;
    /** 同一时刻只允许一个下载 worker：START_STICKY 重投递/失败重试/重复 start 都会再进 onStartCommand */
    private static final AtomicBoolean WORKER_RUNNING = new AtomicBoolean(false);
    public static volatile int exitCode;
    public static volatile float percent = -1;
    public static volatile String state;
    public static volatile DownloadSection section;
    private static long firstDown;

    /**
     * 下载库常驻单例。原来每个静态方法都新建一次 DownloadSqlHelper 并在结束时 close，
     * 下载 worker 每取一条任务就要重新 open 一次库（读表结构、恢复 journal）。
     * SQLiteDatabase 自身线程安全，这里复用同一 helper 与连接，关闭交给进程退出。
     */
    private static DownloadSqlHelper downloadDbHelper;

    private static synchronized DownloadSqlHelper getDownloadDbHelper() {
        if (downloadDbHelper == null)
            downloadDbHelper = new DownloadSqlHelper(BiliTerminal.context);
        return downloadDbHelper;
    }

    final String NOTIFICATION_CHANNEL_ID = "biliterminal_download";
    final int FOREGROUND_ID = 1027;
    NotificationCompat.Builder statusBuilder, completionBuilder;
    NotificationManager notifyManager;

    private String exitMessage = null;

    private Timer notifyTimer;

    private static final int NORMAL = 0;
    private static final int ERR_NETWORK = -1;
    private static final int ERR_JSON = -2;
    private static final int ERR_FILE = -3;
    private static final int ERR_DATABASE = -4;
    private static final int ERR_UNKNOWN = -7;

    public DownloadService() {
    }

    @Override
    public void onCreate() {
        super.onCreate();

        Logu.d("onCreate");

        notifyManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(NOTIFICATION_CHANNEL_ID, "Re：哔哩终端下载服务",
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("Re：哔哩终端下载服务");
            channel.setSound(null, null);
            channel.enableVibration(false);

            notifyManager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(this, DownloadListActivity.class);
        @SuppressLint("UnspecifiedImmutableFlag")
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent, 0);
        statusBuilder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle("下载视频中")
                .setProgress(100, 0, false)
                .setContentIntent(pendingIntent)
                .setSound(null)
                .setVibrate(null)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);

        completionBuilder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle("下载完成")
                .setContentIntent(pendingIntent)
                .setOngoing(false)
                .setSound(null)
                .setVibrate(null)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @SuppressLint("MutatingSharedPrefs")
    @Override
    public int onStartCommand(Intent serviceIntent, int flags, int startId) {
        Logu.d("onStartCommand");
        startForeground(FOREGROUND_ID, statusBuilder.build());

        //START_STICKY 进程级重启时 intent 为 null：static 标记已复位，若不恢复 started，
        //下面的 worker 会立即空转退出，队列永久卡在 downloading 且服务空占前台
        if (serviceIntent == null) {
            started = true;
        }

        exitCode = ERR_UNKNOWN;
        startNotifyProgress();

        //重复进入 onStartCommand（START_STICKY 进程级重启、失败重试、重复 start）时不再起第二个 worker：
        //两个 worker 会同时扫同一张 download 表，重复下载同一条目、互相删对方正在写的目录
        if (!WORKER_RUNNING.compareAndSet(false, true)) {
            Logu.w("download", "已有下载 worker 在运行，忽略重复启动");
            return Service.START_STICKY;
        }

        CenterThreadPool.run(() -> {
            try {
            boolean failed = false;
            while (!failed && started) {
                DownloadSection section_tmp = getFirst();
                if (section_tmp == null)
                    break;

                section = section_tmp;
                //本轮的任务引用：onDestroy 会把静态 section 置 null，worker 必须只认这个局部值
                final DownloadSection task = section_tmp;
                long mediaDurationMs = 0;   //歌词匹配用：本条的媒体时长（取流时拿到）
                //第三方源直链：不取 B 站流、不带 B 站 Cookie，地址与请求头都在任务里（见 startDownloadThird）
                final boolean thirdCache = task.isThirdCache();

                // 获取视频链接（候选列表：官方 CDN 优先、PCDN 垫底，见 PlayerApi.buildMediaCandidates）
                List<String> urls_video, urls_audio;
                String url_danmaku;
                try {
                    PlayerData data = task.toPlayerData();

                    // 第三方源直链（download_type=third_mp4）：地址与请求头随任务落库，
                    // 绝不能走 PlayerApi —— 那是 B 站取流接口，aid/cid 为 0 只会拿到错误
                    if (thirdCache) {
                        urls_video = new ArrayList<>(1);
                        urls_video.add(task.mediaUrl);
                        urls_audio = null;
                        url_danmaku = null;   //第三方没有 cid，落盘分支会跳过字幕与弹幕
                    } else if (task.isAudioOnly()) {
                        PlayerApi.getVideoDash(data);
                        //优先用刚拉取的新链接：数据库里持久化的 URL 数小时就过期，
                        //重试/延迟下载的音频必然 403
                        urls_audio = new ArrayList<>(data.audioUrls);
                        if (urls_audio.isEmpty() && data.audioUrl != null && !data.audioUrl.isEmpty())
                            urls_audio.add(data.audioUrl);
                        if (urls_audio.isEmpty() && task.audioUrl != null && !task.audioUrl.isEmpty())
                            urls_audio.add(task.audioUrl);
                        urls_video = null; // 仅音频模式不需要视频
                    } else if ("video_dash".equals(task.downloadType)) {
                        // DASH 双流下载（1080P 高码率/4K 等 durl 拿不到的清晰度）：
                        // 视频、音频各下一份后在本地 remux 成单个 MP4
                        PlayerApi.getVideoDash(data);
                        urls_video = new ArrayList<>(data.videoUrls);
                        if (urls_video.isEmpty() && data.videoUrl != null && !data.videoUrl.isEmpty())
                            urls_video.add(data.videoUrl);
                        urls_audio = new ArrayList<>(data.audioUrls);
                        if (urls_audio.isEmpty() && data.audioUrl != null && !data.audioUrl.isEmpty())
                            urls_audio.add(data.audioUrl);
                        if (urls_video.isEmpty()) {
                            // DASH 没给视频流（不该发生）：退回普通单文件取流兜底
                            PlayerApi.getVideo(data, true);
                            urls_video = new ArrayList<>(data.videoUrls);
                            if (urls_video.isEmpty() && data.videoUrl != null && !data.videoUrl.isEmpty())
                                urls_video.add(data.videoUrl);
                            urls_audio = null;
                        }
                    } else if ("video_pgc".equals(task.downloadType)) {
                        //番剧缓存：pgc/player/web/v2/playurl（PiliPlus 同款），返回 durl 分段 mp4，
                        //音视频已混合，不需要 remux。落盘仍走 type=video_single 的既有分支。
                        //注意 getBangumi 目前只暴露 durl 第 1 段的 CDN 候选列表（与在线播放同口径），
                        //多分段番剧可能只下到第一段，见变更记录「已知限制」。
                        PlayerApi.getBangumi(data);
                        urls_video = new ArrayList<>(data.videoUrls);
                        if (urls_video.isEmpty() && data.videoUrl != null && !data.videoUrl.isEmpty())
                            urls_video.add(data.videoUrl);
                        urls_audio = null;
                    } else {
                        PlayerApi.getVideo(data, true);
                        urls_video = new ArrayList<>(data.videoUrls);
                        if (urls_video.isEmpty() && data.videoUrl != null && !data.videoUrl.isEmpty())
                            urls_video.add(data.videoUrl);
                        urls_audio = null;
                    }
                    url_danmaku = data.danmakuUrl;
                    mediaDurationMs = data.durationMs;
                } catch (JSONException e) {
                    setState(task.id, "error");
                    notifyCompletion("下载链接获取失败：\n" + task.name_short, (int) task.id);
                    section = null;
                    refreshDownloadList();
                    continue;
                } catch (IOException e) {
                    failed = true;
                    exitCode = ERR_NETWORK;
                    setState(task.id, "none");
                    continue;
                }

                try {
                    setState(task.id, "downloading");
                    percent = 0;
                    refreshDownloadList();

                    File file_sign = null;

                    int result;

                    switch (task.type) {
                        case "video_single": // 单集视频
                            File path_single = task.getPath();

                            file_sign = new File(path_single, ".DOWNLOADING");
                            if (!file_sign.exists() && !file_sign.createNewFile()) {
                                failed = true;
                                exitCode = ERR_FILE;
                                setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                continue;
                            }

                            toastState("下载封面");
                            //第三方单集的媒体目录是「作品/集」，而缓存列表只读「作品/cover.png」；
                            //由 DownloadSection.coverFile 统一决定落点（B 站条目不受影响）
                            File coverFile = task.coverFile(path_single);
                            result = thirdCache
                                    ? downloadThirdCover(task, coverFile)
                                    : downFile(task.url_cover, coverFile);
                            //第三方封面来自源站/图片代理，随时可能 403：少一张封面不该让整集作废
                            if (result != NORMAL && !thirdCache) {
                                failed = true;
                                exitCode = result;
                                setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                continue;
                            }

                            // 仅音频模式不下载字幕和弹幕；第三方源没有 cid/弹幕地址，同样跳过
                            if (!task.isAudioOnly() && !thirdCache) {
                                toastState("下载字幕");
                                downSubtitles(task.aid, task.cid, path_single);

                                toastState("下载弹幕");
                                result = downDanmaku(url_danmaku, new File(path_single, "danmaku.xml"));
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            }

                            // 根据下载类型选择下载内容
                            if (task.isAudioOnly()) {
                                toastState("下载音频");
                                result = downFile(urls_audio, new File(path_single, "audio.m4a"), true);
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            } else if ("video_dash".equals(task.downloadType)) {
                                result = downloadDashPair(urls_video, urls_audio, path_single);
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            } else {
                                toastState("下载视频");
                                result = thirdCache
                                        ? downloadThirdMedia(task, path_single)
                                        : downFile(urls_video, new File(path_single, "video.mp4"), true);
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            }

                            //第三方源：把弹弹play 弹幕一并存进本集目录，离线播放才有弹幕。
                            //没配 AppSecret 时 available() 为 false，这里静默跳过（不影响下载）
                            if (thirdCache) saveThirdDanmaku(task, path_single);

                            break;
                        case "video_multi": // 多集视频
                            File path_page = task.getPath();
                            File path_parent = path_page.getParentFile();

                            if (!path_page.exists() && !path_page.mkdirs()) {
                                failed = true;
                                exitCode = ERR_FILE;
                                setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                continue;
                            }

                            file_sign = new File(path_page, ".DOWNLOADING");
                            if (!file_sign.exists() && !file_sign.createNewFile()) {
                                failed = true;
                                exitCode = ERR_FILE;
                                setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                continue;
                            }

                            toastState("下载封面");
                            File cover_multi = new File(path_parent, "cover.png");
                            if (!cover_multi.exists()) {
                                result = downFile(task.url_cover, cover_multi);
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            }

                            // 仅音频模式不下载字幕和弹幕
                            if (!task.isAudioOnly()) {
                                toastState("下载字幕");
                                downSubtitles(task.aid, task.cid, path_page);

                                toastState("下载弹幕");
                                result = downDanmaku(url_danmaku, new File(path_page, "danmaku.xml"));
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            }

                            // 根据下载类型选择下载内容
                            if (task.isAudioOnly()) {
                                toastState("下载音频");
                                result = downFile(urls_audio, new File(path_page, "audio.m4a"), true);
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            } else if ("video_dash".equals(task.downloadType)) {
                                result = downloadDashPair(urls_video, urls_audio, path_page);
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            } else {
                                toastState("下载视频");
                                result = downFile(urls_video, new File(path_page, "video.mp4"), true);
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            }

                            break;
                    }

                    //仅音频缓存：把歌词一并写进缓存目录，听歌模式离线时直接读（2026-11-21 反馈）
                    final DownloadSection doneSection = task;
                    final long doneDuration = mediaDurationMs;
                    if (doneSection.isAudioOnly()) {
                        CenterThreadPool.run(() -> saveLyricsToCache(doneSection, doneDuration));
                    }

                    notifyCompletion("下载成功：\n" + task.name_short, (int) task.id);

                    if (file_sign != null && file_sign.exists())
                        file_sign.delete();

                    deleteSection(task.id);

                    refreshLocalList();
                    section = null;
                } catch (IOException e) {
                    failed = true;
                    exitCode = ERR_FILE;
                    setState(task.id, "error");
                }
            }

            section = null;
            refreshDownloadList();

            if (!failed) {
                exitCode = NORMAL;
                exitMessage = "全部下载完成";
            } else
                switch (exitCode) {
                    case ERR_NETWORK:
                        exitMessage = "下载失败，网络错误";
                        break;
                    case ERR_JSON:
                        exitMessage = "下载失败，视频链接获取错误";
                        break;
                    case ERR_FILE:
                        exitMessage = "下载失败，文件错误";
                        break;
                    case ERR_DATABASE:
                        exitMessage = "下载失败，数据库错误";
                        break;
                    default:
                        exitMessage = "下载失败，未知错误";
                }
            } catch (Throwable t) {
                //worker 内任何未预料的异常都必须在这里收口：交给线程池只会弹个提示，
                //而 started 会一直为 true，之后所有下载入口都提示"队列已在进行中"，只能杀进程恢复
                exitCode = ERR_UNKNOWN;
                exitMessage = "下载失败：" + t;
                Logu.e("download", "下载 worker 异常退出：" + t);
                t.printStackTrace();
                section = null;
                refreshDownloadList();
            } finally {
                //无论正常/异常/被取消，都必须复位状态并让服务退出，否则前台通知常驻
                started = false;
                WORKER_RUNNING.set(false);
                //收尾瞬间可能刚好有新任务插入（插入线程与 worker 抢跑）：直接 stopSelf 会让那条任务
                //永远没人处理（现象是「点了缓存没反应」）。先看一眼队列，还有活就接着干。
                DownloadSection pending = null;
                try {
                    pending = getFirst();
                } catch (Throwable ignored) {
                }
                if (pending != null && exitCode == NORMAL) {
                    Logu.w("download", "收尾时发现新任务，继续处理 id=" + pending.id);
                    started = true;
                    start(-1);
                } else {
                    stopSelf();
                }
            }
        });

        return Service.START_STICKY;
    }

    private void toastState(String newState) {
        state = newState;
        percent = 0;
    }

    private void startNotifyProgress() {
        //多次 start（START_STICKY 重投递、失败重试）会重复走到这里：新建前必须取消旧实例，
        //否则旧 Timer 线程泄漏并重复发通知
        if (notifyTimer != null)
            notifyTimer.cancel();
        notifyTimer = new Timer();
        notifyTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                try {
                    DownloadSection currentSection = section;
                    String currentState = state;
                    if (currentSection == null || notifyTimer == null)
                        return;

                    statusBuilder.setContentText(currentState + "：" + currentSection.name_short);
                    statusBuilder.setProgress(100, (int) Math.max(0, Math.min(percent, 1f) * 100), false);
                    notifyManager.notify(FOREGROUND_ID, statusBuilder.build());
                } catch (Exception e) {
                    //TimerTask 抛未捕获异常会永久终止整个 Timer，进度通知从此静默失效
                    e.printStackTrace();
                }
            }
        }, 500, 500);
    }

    private void notifyExit(String content) {
        MsgUtil.showMsg(content);
        notifyManager.cancel(FOREGROUND_ID);
        completionBuilder.setContentTitle("下载结束");
        completionBuilder.setContentText(content);
        completionBuilder.setProgress(0, 0, false);
        notifyManager.notify(2, completionBuilder.build());
    }

    private void notifyCompletion(String content, int id) {
        MsgUtil.showMsg(content);
        completionBuilder.setContentText(content);
        notifyManager.notify(id % 100 + 100, completionBuilder.build());
    }

    private void refreshDownloadList() {
        java.lang.ref.WeakReference<DownloadListActivity> ref = DownloadListActivity.weakRef;
        DownloadListActivity page = ref == null ? null : ref.get();
        if (page != null) page.refreshList();
    }

    private void refreshLocalList() {
        InstanceActivity instance = BiliTerminal.getInstanceActivityOnTop();
        if (instance instanceof LocalListActivity && !instance.isDestroyed())
            ((LocalListActivity) (instance)).refresh();
    }

    private int downSubtitles(long aid, long cid, File folder) {
        try {
            SubtitleLink[] subtitleLinks = PlayerApi.getSubtitleLinks(aid, cid);
            if (subtitleLinks.length <= 1)
                return NORMAL;

            File subtitleFolder = new File(folder, "subtitles");
            //mkdirs 在目录已存在时返回 false，不能当失败；重下/残目录场景会误杀整个下载单
            if (!subtitleFolder.isDirectory() && !subtitleFolder.mkdirs())
                return ERR_FILE;
            for (SubtitleLink subtitleLink : subtitleLinks) {
                if (subtitleLink.id != -1) {
                    File subtitleFile = new File(subtitleFolder, subtitleLink.lang + ".json");
                    if (!subtitleFile.exists() && !subtitleFile.createNewFile())
                        return ERR_FILE;
                    int result = downFile(subtitleLink.url, subtitleFile);
                    if (result != NORMAL)
                        return result;
                }
            }
        } catch (IOException e) {
            return ERR_NETWORK;
        } catch (JSONException e) {
            return ERR_JSON;
        }
        return NORMAL;
    }

    /** 一条可下载的媒体地址 + 它是否属于 B 站自有域名（决定能否携带登录 Cookie）。 */
    private static final class MediaSource {
        final String url;
        final boolean trusted;

        MediaSource(String url, boolean trusted) {
            this.url = url;
            this.trusted = trusted;
        }
    }

    /**
     * 把服务端下发的地址解析成可下载的 {@link MediaSource}（两档策略）。
     *
     * <p><b>为什么改</b>：B 站现在对 1080P 的 mp4（format=mp4720）与 DASH 流下发的首地址
     * 大量是 PCDN —— {@code *.mcdn.bilivideo.cn:8082}（B 站自有）与
     * {@code *.edge.mountaintoys.cn:4483}（第三方 PCDN）。改造前这里只放行 bilivideo.com，
     * 于是下载第一步就返回 ERR_NETWORK，用户看到的就是「下载失败，网络错误」；
     * 而 backup_url 里一直带着官方 {@code upos-sz-*.bilivideo.com}。
     *
     * <p><b>策略</b>：
     * <ul>
     *   <li>B 站自有域：与改造前一致，带完整请求头（含 Cookie），http 升级为 https；</li>
     *   <li>非 B 站域：只有"确实来自 playurl 响应"（fromPlayUrl）才放行，且<b>一律不带 Cookie</b>，
     *       只保留 UA/Referer/Origin —— 第三方 PCDN 是合法播放地址，但不是 B 站资产；</li>
     *   <li>其余（用户输入、未知来源）仍然拒绝。</li>
     * </ul>
     */
    private static MediaSource resolveMediaSource(String url, boolean fromPlayUrl) {
        if (url == null || url.isEmpty()) return null;
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) return null;
        boolean trusted = NetWorkUtil.isBilibiliHost(parsed.host());
        if (trusted) {
            if (!parsed.isHttps()) parsed = parsed.newBuilder().scheme("https").build();
            return new MediaSource(parsed.toString(), true);
        }
        if (!fromPlayUrl) return null;
        //第三方 PCDN 节点：保持原 scheme（部分节点只在特定端口上监听 http），且永远拿不到 Cookie
        return new MediaSource(parsed.toString(), false);
    }

    private static String hostOf(String url) {
        try {
            HttpUrl parsed = HttpUrl.parse(url);
            return parsed != null ? parsed.host() : "?";
        } catch (Exception e) {
            return "?";
        }
    }

    /**
     * DASH 双流下载：视频、音频各下一份，再用 MediaMerger remux 成单个 video.mp4。
     *
     * <p>临时文件统一在 finally 里清理——合并失败保留分轨没有消费方（本地列表只认 video.mp4），
     * 反而会占空间；任务已按 error 落库，重新下载即可。
     *
     * @return NORMAL 成功；否则返回错误码（由调用方落 error 状态）
     */
    private int downloadDashPair(List<String> urls_video, List<String> urls_audio, File targetDir) throws IOException {
        File videoTmp = new File(targetDir, "video_dash_tmp.mp4");
        File audioTmp = new File(targetDir, "audio_dash_tmp.m4a");
        File merged = new File(targetDir, "video.mp4");
        try {
            toastState("下载视频");
            int result = downFile(urls_video, videoTmp, true);
            if (result != NORMAL) return result;

            if (urls_audio == null || urls_audio.isEmpty()) {
                //无音轨（极少见）：视频临时文件直接转正
                if (!videoTmp.renameTo(merged)) return ERR_FILE;
                return NORMAL;
            }

            toastState("下载音频");
            int audioResult = downFile(urls_audio, audioTmp, true);
            if (audioResult != NORMAL) return audioResult;

            toastState("合并音视频");
            int mergeResult = MediaMerger.mergeAv(videoTmp, audioTmp, merged, null, () -> !started);
            if (mergeResult != MediaMerger.RESULT_OK) {
                Logu.e("download", "DASH 合并失败（" + mergeResult + "）");
                if (mergeResult == MediaMerger.RESULT_UNSUPPORTED) {
                    // API 25 以下 MediaMuxer 不支持 B 帧，重试同样失败，不误导用户反复重新下载
                    MsgUtil.showMsg("系统版本过低（需 Android 7.1 以上），无法合并音视频，该视频无法下载");
                } else {
                    MsgUtil.showMsg("音视频合并失败（" + mergeResult + "），请重新下载");
                }
                return ERR_UNKNOWN;
            }
            return NORMAL;
        } finally {
            videoTmp.delete();
            audioTmp.delete();
        }
    }

    /** 下载单一可信地址（封面、字幕等）。 */
    private int downFile(String url, File file) throws IOException {
        ArrayList<String> one = new ArrayList<>(1);
        one.add(url);
        return downFile(one, file, false);
    }

    /**
     * 下载播放媒体（视频/音频）：逐个候选地址尝试，带 Range 断点续传。
     *
     * <p>候选列表由 {@link PlayerApi#buildMediaCandidates} 整理：官方 CDN 在前、PCDN 在后。
     * 任何一个候选成功即返回，全部失败才报 ERR_NETWORK —— 这样既不会被自家域名校验拦死，
     * 又能优先走快的官方线路（实测 PCDN 拉 200KB 要 5 秒，官方 CDN 约 1 秒）。
     *
     * @param urls        候选地址
     * @param fromPlayUrl 是否直接来自 playurl 响应（决定非 B 站域能否放行）
     */
    private int downFile(List<String> urls, File file, boolean fromPlayUrl) throws IOException {
        if (urls == null || urls.isEmpty()) return ERR_NETWORK;
        int lastResult = ERR_NETWORK;
        for (int i = 0; i < urls.size(); i++) {
            if (!started) return ERR_UNKNOWN;
            MediaSource source = resolveMediaSource(urls.get(i), fromPlayUrl);
            if (source == null) {
                Logu.w("download", "候选 " + (i + 1) + "/" + urls.size() + " 被域名策略拒绝");
                continue;
            }
            int result = downloadFrom(source, file);
            if (result == NORMAL) return NORMAL;
            lastResult = result;
            Logu.e("download", "候选 " + (i + 1) + "/" + urls.size() + " 失败(" + result + ") host=" + hostOf(source.url));
        }
        return lastResult;
    }

    /**
     * 第三方源缓存：按类型分派到直链或 HLS。
     *
     * @param dir 本集的落盘目录（产物固定叫 video.mp4，本地列表靠它识别）
     */
    private int downloadThirdMedia(DownloadSection section, File dir) throws IOException {
        if (section.isThirdHls()) return downloadHls(section, dir);
        return downloadThird(section, new File(dir, "video.mp4"));
    }

    /**
     * 第三方源直链下载：任意域 + 源站请求头（防盗链）。
     *
     * <p>与 {@link #downFile} 的区别只有两点：不做 B 站域名白名单判断（源站是任意域），
     * 请求头用源站白名单头（Referer/UA/Origin/Cookie…）<b>替换</b>默认头。
     */
    /**
     * 第三方封面：源站是任意域，且图片往往校验 Referer。
     *
     * <p>原来复用 {@link #downFile} 会被域名策略拒（非 B 站域 + fromPlayUrl=false），
     * 表现就是「缓存下来的视频卡片没有封面」。
     */
    private int downloadThirdCover(DownloadSection section, File file) throws IOException {
        String url = section.url_cover == null ? "" : section.url_cover.trim();
        if (url.isEmpty()) {
            //入库时兜底失败（或该列没写进去）的第二次兜底：下载时按作品名再查一次。
            //这条 W 日志是唯一的取证点——没有它就只能靠猜「为什么没封面」。
            url = resolveThirdCover(section.title, "");
            Logu.w("download", "封面 URL 缺失，运行时兜底：" + (url.isEmpty() ? "仍无" : briefUrl(url)));
        } else {
            Logu.w("download", "封面 URL 来自任务：" + briefUrl(url));
        }
        if (url.isEmpty()) return ERR_NETWORK;

        int result = downloadThirdCoverUrl(section, file, url);
        if (result == NORMAL) {
            Logu.w("download", "封面已缓存 size=" + file.length() + " path=" + file.getAbsolutePath());
            return NORMAL;
        }
        //下载被取消（started=false）时不要再发起兜底查询，否则用户点了取消还要多等一次网络
        if (result == ERR_UNKNOWN || !started) return result;

        //源站封面可能过期/防盗链/代理抽风：按作品名去 Bangumi 兜一张再试一次。
        String fallback = resolveThirdCover(section.title, "");
        Logu.w("download", "封面下载失败(" + result + ")，Bangumi 兜底："
                + (fallback.isEmpty() ? "无结果" : briefUrl(fallback)));
        //同一地址已经试过反代 + 直连两条路，原样重试没有意义
        if (fallback.isEmpty() || fallback.equals(url)) return result;

        //两次请求的是不同图片，不能把上一次的半截文件当续传起点
        if (file.exists() && !file.delete()) return result;
        int retry = downloadThirdCoverUrl(section, file, fallback);
        Logu.w("download", "封面兜底下载结果=" + retry + " size=" + file.length());
        return retry;
    }

    /**
     * 一条封面地址的完整尝试。
     *
     * <p>Bangumi 图床先走 {@code /rbp} 反代（wsrv.nl 在部分国内移动网络被 TLS reset/403，
     * 2026-11-29 真机取证），反代失败再按原地址直下；第三方源封面没有反代映射，直接走原地址。
     */
    private int downloadThirdCoverUrl(DownloadSection section, File file, String url) throws IOException {
        if (!BgmApi.coverProxyUrl(url).isEmpty()) {
            if (BgmApi.downloadCover(url, file)) {
                Logu.w("download", "反代封面下载成功 size=" + file.length());
                return NORMAL;
            }
            Logu.w("download", "反代封面失败，改试原地址：" + briefUrl(url));
        }
        return downloadThirdCoverFrom(section, file, url);
    }

    /** 下载一次封面并校验非空：0 字节响应（代理限流/空 200）不能当成功 */
    private int downloadThirdCoverFrom(DownloadSection section, File file, String url) throws IOException {
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) {
            Logu.w("download", "封面 URL 无法解析：" + briefUrl(url));
            return ERR_NETWORK;
        }
        int result = downloadFrom(new MediaSource(parsed.toString(), false), file, section.mediaHeaderMap());
        if (result == NORMAL && (!file.exists() || file.length() == 0)) {
            Logu.w("download", "封面响应为空：" + briefUrl(url));
            return ERR_NETWORK;
        }
        return result;
    }

    /** 日志里只留 80 字符，避免把带签名的长 URL 整条写进 logcat */
    private static String briefUrl(String url) {
        if (url == null) return "";
        return url.length() <= 80 ? url : url.substring(0, 80) + "…";
    }

    private int downloadThird(DownloadSection section, File file) throws IOException {
        String url = section.mediaUrl == null ? "" : section.mediaUrl.trim();
        if (url.isEmpty()) return ERR_NETWORK;
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) return ERR_NETWORK;
        Logu.w("download", "第三方直链 host=" + parsed.host() + " 头=" + section.mediaHeaderMap().keySet());
        //trusted=false：绝不带 B 站 Cookie（源站拿到 SESSDATA 是事故）
        return downloadFrom(new MediaSource(parsed.toString(), false), file, section.mediaHeaderMap());
    }

    /**
     * 第三方源 HLS 下载：交给 {@link HlsDownloader}（并发拉分片 + AES-128 解密 + 顺序拼接）。
     *
     * <p>分片落在本集目录下的 {@code segments/}：失败时保留，下次按分片续传；
     * 成功后删除，避免占空间。产物仍是 {@code video.mp4}（TS 拼接的容器由 ijk 按内容探测）。
     */
    private int downloadHls(DownloadSection section, File dir) {
        String url = section.mediaUrl == null ? "" : section.mediaUrl.trim();
        if (url.isEmpty()) return ERR_NETWORK;
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) return ERR_NETWORK;

        SourceMedia media = new SourceMedia();
        media.mediaUrl = parsed.toString();
        for (Map.Entry<String, String> entry : section.mediaHeaderMap().entrySet()) {
            //走 addHeader 的白名单，避免把任意头带给源站
            media.addHeader(entry.getKey(), entry.getValue());
        }

        File segments = new File(dir, "segments");
        File target = new File(dir, "video.mp4");
        toastState("下载分片");
        Logu.w("download", "第三方 HLS host=" + parsed.host() + " 头=" + media.headers.keySet());
        int result = HlsDownloader.download(media, target, segments, (done, total) -> {
            if (total > 0) percent = Math.min(0.999f, 1f * done / total);
        }, () -> !started);

        if (result == HlsDownloader.RESULT_OK) {
            deleteRecursively(segments);
            return NORMAL;
        }
        if (result == HlsDownloader.RESULT_CANCEL) return ERR_UNKNOWN;
        //失败原因直接上屏：笼统的「网络错误」没法判断是防盗链 403、返回 HTML 还是分片全挂
        String why = HlsDownloader.lastError();
        if (why != null && !why.isEmpty()) MsgUtil.showMsgLong("缓存失败：" + why);
        if (result == HlsDownloader.RESULT_UNSUPPORTED) return ERR_FILE;
        return result == HlsDownloader.RESULT_FILE ? ERR_FILE : ERR_NETWORK;
    }

    /**
     * 第三方源的弹幕缓存：按「作品名 + 集号」去弹弹play 匹配，写成 danmaku.xml 放进本集目录。
     *
     * <p>播放页的第三方弹幕是「起播后再去拉」，离线时没有网络就拿不到；缓存时把它一并存下来，
     * 本地列表点开就自动读这个文件。匹配不到/没配凭据都只是没有弹幕，不能让下载失败。
     */
    private void saveThirdDanmaku(DownloadSection section, File dir) {
        try {
            File target = new File(dir, "danmaku.xml");
            if (target.exists() && target.length() > 0) return;
            if (!com.RobinNotBad.BiliClient.source.danmaku.ThirdPartyDanmaku.available()) return;

            int episode = section.episodeNumber();
            String title = section.title == null ? "" : section.title.trim();
            if (title.isEmpty()) return;
            toastState("下载弹幕");
            File fetched = com.RobinNotBad.BiliClient.source.danmaku.ThirdPartyDanmaku
                    .fetch(this, title, episode <= 0 ? 1 : episode);
            if (fetched == null || !fetched.exists() || fetched.length() == 0) return;

            try (FileInputStream in = new FileInputStream(fetched);
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[16 * 1024];
                int len;
                while ((len = in.read(buffer)) != -1) out.write(buffer, 0, len);
            }
            Logu.w("download", "第三方弹幕已缓存：" + target.length() + " 字节");
        } catch (Throwable t) {
            //弹幕是附加物：任何异常都不影响已经下好的视频
            Logu.w("download", "第三方弹幕缓存失败：" + t.getClass().getSimpleName());
        }
    }

    /** 递归删除（只为清理分片临时目录；失败忽略） */
    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /**
     * 默认请求头 + 源站覆盖项。
     *
     * <p>同名键必须<b>替换</b>：{@link NetWorkUtil#get(String, ArrayList)} 用 {@code addHeader}
     * 逐条添加，重复的 User-Agent/Referer 会让服务端取到 B 站那一份，盗链站点直接 403。
     */
    private static ArrayList<String> buildDownloadHeaders(boolean trusted, Map<String, String> override) {
        ArrayList<String> base = trusted
                ? new ArrayList<>(NetWorkUtil.webHeaders)
                : NetWorkUtil.webHeadersWithoutCookie();
        if (override == null || override.isEmpty()) return base;
        for (int i = base.size() - 2; i >= 0; i -= 2) {
            if (overrideKey(override, base.get(i)) != null) {
                base.remove(i);
                base.remove(i);
            }
        }
        for (Map.Entry<String, String> entry : override.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            base.add(entry.getKey());
            base.add(entry.getValue());
        }
        return base;
    }

    /** 大小写不敏感地找覆盖项的键，找不到返回 null */
    private static String overrideKey(Map<String, String> override, String key) {
        for (String candidate : override.keySet()) {
            if (candidate != null && candidate.equalsIgnoreCase(key)) return candidate;
        }
        return null;
    }

    private int downloadFrom(MediaSource source, File file) throws IOException {
        return downloadFrom(source, file, null);
    }

    /**
     * @param override 源站白名单请求头（第三方源下载用）：与默认头同名时**替换**而不是追加。
     *                 {@link NetWorkUtil#get(String, ArrayList)} 是用 {@code addHeader} 拼请求的，
     *                 追加会出现重复的 User-Agent/Referer，服务端取哪一个不可控 —— 防盗链站点会直接 403。
     */
    private int downloadFrom(MediaSource source, File file, Map<String, String> override) throws IOException {
        ArrayList<String> headers = buildDownloadHeaders(source.trusted, override);

        long existing = file.exists() ? file.length() : 0;
        boolean resume = existing > 0;
        if (resume) {
            headers.add("Range");
            headers.add("bytes=" + existing + "-");
        }

        Response response;
        try {
            response = NetWorkUtil.get(source.url, headers);
        } catch (IOException e) {
            return ERR_NETWORK;
        }

        InputStream inputStream = null;
        FileOutputStream fileOutputStream = null;
        try {
            int code = response.code();
            boolean append;
            if (resume && code == 206) {
                append = true;
            } else if (resume && code == 416) {
                //Range 超出文件末尾：本地那份其实已经完整
                response.close();
                return NORMAL;
            } else if (response.isSuccessful()) {
                //200：服务端忽略了 Range（或不支持续传）→ 从头覆盖写
                append = false;
                existing = 0;
            } else {
                //B 站错误响应多为 JSON：不校验状态码会把错误页写进 video.mp4，本地列表显示可播放
                Logu.e("download", "HTTP " + code + " host=" + hostOf(source.url));
                response.close();
                //403/412 多为地址过期，换下一个候选比原地重试更有意义
                return ERR_NETWORK;
            }

            if (!append) {
                if (file.exists() && !file.delete()) return ERR_FILE;
                if (!file.createNewFile()) return ERR_FILE;
            } else if (!file.exists() && !file.createNewFile()) {
                return ERR_FILE;
            }

            if (response.body() == null) {
                //没有响应体（服务端异常/被拦截）：当网络错误处理，交给下一个候选
                return ERR_NETWORK;
            }
            long bodyLength = response.body().contentLength();
            long total = bodyLength > 0 ? existing + bodyLength : -1;
            percent = (total > 0 && existing > 0) ? 1f * existing / total : 0;

            inputStream = Objects.requireNonNull(response.body()).byteStream();
            fileOutputStream = new FileOutputStream(file, append);
            int len;
            byte[] bytes = new byte[1024 * 10];
            long written = existing;
            while ((len = inputStream.read(bytes)) != -1 && started) {
                fileOutputStream.write(bytes, 0, len);
                written += len;
                //长度未知（chunked/-1）时不算百分比，避免负数/NaN
                if (total > 0) percent = 1f * written / total;
            }
            fileOutputStream.flush();
            if (!started) return ERR_UNKNOWN;

            //完整性校验：PCDN 节点偶尔提前断流，长度对不上就判本次候选失败，
            //交给下一个候选（或下次下载从断点续传）
            if (total > 0 && file.length() < total) {
                Logu.e("download", "长度不足 " + file.length() + "/" + total + " host=" + hostOf(source.url));
                return ERR_FILE;
            }
            return NORMAL;
        } catch (IOException e) {
            return ERR_FILE;
        } finally {
            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (IOException ignored) {
                }
            }
            if (fileOutputStream != null) {
                try {
                    fileOutputStream.close();
                } catch (IOException ignored) {
                }
            }
            if (response.body() != null) response.body().close();
            response.close();
        }
    }

    private int downDanmaku(String danmaku, File danmakuFile) throws IOException {
        //弹幕地址固定是 comment.bilibili.com，属于 B 站自有域，不允许走"第三方 PCDN"那档
        MediaSource source = resolveMediaSource(danmaku, false);
        if (source == null) return ERR_NETWORK;
        String safeUrl = source.url;
        Response response;
        try {
            response = NetWorkUtil.get(safeUrl);
        } catch (IOException e) {
            return ERR_NETWORK;
        }
        BufferedSink bufferedSink = null;
        try {
            if (!danmakuFile.exists() && !danmakuFile.createNewFile())
                return ERR_FILE;
            else if (!danmakuFile.delete() || !danmakuFile.createNewFile())
                return ERR_FILE;

            Sink sink = Okio.sink(danmakuFile);
            byte[] decompressBytes = decompress(Objects.requireNonNull(response.body()).bytes());// 调用解压函数进行解压，返回包含解压后数据的byte数组
            bufferedSink = Okio.buffer(sink);
            bufferedSink.write(decompressBytes);// 将解压后数据写入文件（sink）中
            bufferedSink.close();
        } catch (IOException e) {
            return ERR_FILE;
        } finally {
            if (bufferedSink != null)
                bufferedSink.close();
            if (response.body() != null)
                response.body().close();
            response.close();
        }
        return NORMAL;
    }

    @Override
    public void onDestroy() {
        Logu.d("结束");

        //只有"用户主动取消"（stopService）时 started 才仍为 true：worker 正常/异常收尾都会先把它
        //置 false 再 stopSelf。原实现无条件清理目录，会把"下载失败待重试"的半成品也一并删掉，
        //在双 worker 场景下更会删掉另一个 worker 正在写的目录（表现为"下载到一半自己没了"）
        final boolean canceledByUser = started;
        started = false;
        percent = -1;
        state = null;

        if (notifyTimer != null)
            notifyTimer.cancel();
        notifyTimer = null;

        if (exitMessage == null)
            exitMessage = "下载服务已退出";

        Logu.d("退出下载服务");
        //无论是否还有未完成条目都要发总结通知：worker 正常收尾时会把 section 置 null，
        //此前只有 section != null 才通知，成功/失败汇总全部丢失
        final DownloadSection pendingSection = section;
        section = null;

        CenterThreadPool.run(() -> {
            if (pendingSection != null && canceledByUser) {
                //用户取消：残留条目恢复为可重试状态并清理半成品
                //（异常退出不删：失败的条目已由 worker 置 error，留着文件供下次续传）
                setState(pendingSection.id, "none");
                FileUtil.deleteFolder(pendingSection.getPath());
            }
            notifyExit(exitMessage);
            refreshDownloadList();
        });

        super.onDestroy();
    }

    public static byte[] decompress(byte[] data) {
        byte[] output;
        Inflater decompresser = new Inflater(true);// 这个true是关键
        decompresser.reset();
        decompresser.setInput(data);
        ByteArrayOutputStream o = new ByteArrayOutputStream(data.length);
        try {
            byte[] buf = new byte[2048];
            while (!decompresser.finished()) {
                //数据截断/损坏时 inflate 恒返回 0 且 finished() 恒 false，不 break 会 100% CPU 死循环卡死整个下载服务
                if (decompresser.needsInput() || decompresser.needsDictionary()) break;
                int i = decompresser.inflate(buf);
                if (i == 0) break;
                o.write(buf, 0, i);
            }
            output = o.toByteArray();
        } catch (Exception e) {
            output = data;
            e.printStackTrace();
        } finally {
            try {
                o.close();
                decompresser.end();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return output;
    }

    /**
     * 把歌词落到缓存条目目录（与 audio.m4a 同级的 lyrics.json）。
     *
     * <p>听歌模式的歌词默认「B 站字幕优先、网易云兜底」，两条都要联网；下载完成时取一次
     * 并落盘，离线播放直接读本地（2026-11-21 反馈：缓存音频后无网没有歌词）。
     * 失败静默：没写成时播放侧仍会按联网逻辑再试。
     */
    private void saveLyricsToCache(DownloadSection done, long durationMs) {
        if (done == null || done.cid <= 0) return;
        try {
            VideoCard card = new VideoCard();
            card.aid = done.aid;
            card.cid = done.cid;
            //多P 的歌名通常写在分P名里；单集用视频标题
            card.title = (done.child != null && !done.child.isEmpty()) ? done.child : done.title;
            LyricProvider.Lyrics lyrics = LyricProvider.load(
                    this, card, (int) Math.min(Integer.MAX_VALUE, durationMs));
            if (lyrics != null && !lyrics.isEmpty()) {
                LyricProvider.writeLocal(done.getPath(), lyrics);
            }
        } catch (Throwable ignored) {
        }
    }

    public static DownloadSection getFirst() {
        Cursor cursor = null;
        try {
            SQLiteDatabase database = getDownloadDbHelper().getReadableDatabase();

            if (firstDown >= 0) {
                cursor = database.rawQuery("select * from download where id=? limit 1",
                        new String[]{String.valueOf(firstDown)});
                if (cursor != null && cursor.getCount() == 0) {
                    //指定的行已被删除（如刚被用户移除）：必须回退全表查询继续队列，
                    //否则直接 return null 让整个下载静默停止
                    cursor.close();
                    cursor = null;
                }
            }
            if (cursor == null)
                cursor = database.rawQuery("select * from download where state!=? limit 1", new String[]{"error"});

            firstDown = -1;

            if (cursor == null || cursor.getCount() == 0)
                return null;

            cursor.moveToFirst();
            return new DownloadSection(cursor);
        } catch (Exception e) {
            MsgUtil.err(e);
            return null;
        } finally {
            if (cursor != null)
                cursor.close();
        }
    }

    public static ArrayList<DownloadSection> getAll() {
        Cursor cursor = null;
        try {
            SQLiteDatabase database = getDownloadDbHelper().getReadableDatabase();
            cursor = database.rawQuery("select * from download", null);
            if (cursor == null || cursor.getCount() == 0)
                return null;

            ArrayList<DownloadSection> list = new ArrayList<>();
            while (cursor.moveToNext()) {
                list.add(new DownloadSection(cursor));
            }
            return list;
        } catch (Exception e) {
            MsgUtil.err(e);
            return new ArrayList<>();
        } finally {
            if (cursor != null)
                cursor.close();
        }
    }

    public static void deleteSection(long id) {
        try {
            getDownloadDbHelper().getWritableDatabase()
                    .execSQL("delete from download where id=?", new Object[]{id});
        } catch (Exception e) {
            MsgUtil.err(e);
        }
    }

    public static void clear() {
        try {
            getDownloadDbHelper().getWritableDatabase().execSQL("delete from download", new Object[]{});
        } catch (Exception e) {
            MsgUtil.err(e);
        }
    }

    public static void setState(long id, String state) {
        try {
            getDownloadDbHelper().getWritableDatabase()
                    .execSQL("update download set state=? where id=?", new Object[]{state, id});
        } catch (Exception e) {
            MsgUtil.err(e);
        }
    }

    /**
     * 番剧单集缓存入库：与 UGC 共用同一张表、同一个 worker、同一种 {@code type=video_single} 落盘，
     * 只在 {@code download_type} 上区分取流接口（pgc/player/web/v2/playurl）。
     *
     * <p>{@code epid}/{@code season_id}/{@code season_type} 必须落库：PGC 按集定位，
     * 且国创/电视剧等分区用错 season_type 服务端会按错误的剧集类型取流。
     * 播放地址不落库（几小时就过期），worker 每次下载前现取。
     */
    public static void startDownloadBangumi(String title, long aid, long cid, long epid,
                                            long seasonId, int seasonType, String cover, int qn) {
        CenterThreadPool.run(() -> {
            Cursor cursor = null;
            try {
                SQLiteDatabase database = getDownloadDbHelper().getWritableDatabase();
                cursor = database.rawQuery("select * from download where aid=? and cid=?",
                        new String[]{String.valueOf(aid), String.valueOf(cid)});
                if (cursor != null && cursor.getCount() > 0) {
                    MsgUtil.showMsg("该集已在下载队列中");
                    return;
                }

                database.execSQL(
                        "insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url,epid,season_id,season_type) values(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{"video_single", "none", aid, cid, qn, title, "", GlideUtil.url(cover),
                                "video_pgc", "", epid, seasonId, seasonType});

                File path = FileUtil.getVideoDownloadPath(title, null);
                path.mkdirs();
                File sign = new File(path, ".DOWNLOADING");
                if (!sign.exists()) sign.createNewFile();

                MsgUtil.showMsg("已添加番剧缓存");
                start(-1);
            } catch (Exception e) {
                MsgUtil.err(e);
            } finally {
                if (cursor != null) cursor.close();
            }
        });
    }

    /**
     * 第三方封面兜底：规则类源（MacCMS/Kazumi 规则）的搜索解析只产出标题、不产出封面，
     * 于是 {@code url_cover} 是空串，下完卡片就是占位图。
     *
     * <p>封面为空时按作品名去 Bangumi 查一次，取第一张封面并走 wsrv 代理（境内可达）。
     * 只在为空时触发；任何失败都返回空串 —— 少一张封面不影响下载。
     */
    private static String resolveThirdCover(String title, String cover) {
        String raw = cover == null ? "" : cover.trim();
        if (!raw.isEmpty()) return raw;
        String keyword = title == null ? "" : title.trim();
        if (keyword.isEmpty()) return "";
        try {
            List<BgmSubject> found = BgmApi.searchSubjects(keyword, 0, true);
            if (found == null || found.isEmpty()) return "";
            BgmSubject subject = found.get(0);
            String image = subject.coverLarge != null && !subject.coverLarge.isEmpty()
                    ? subject.coverLarge
                    : (subject.coverCommon != null && !subject.coverCommon.isEmpty()
                    ? subject.coverCommon : subject.coverGrid);
            if (image == null || image.isEmpty()) return "";
            Logu.w("download", "第三方封面兜底：按标题命中 Bangumi 封面");
            return BgmApi.imageFor(image, 0);
        } catch (Throwable t) {
            Logu.w("download", "第三方封面兜底失败：" + t.getClass().getSimpleName());
            return "";
        }
    }

    /**
     * 第三方源直链缓存入库（{@code download_type=third_mp4}）。
     *
     * <p>与 B 站条目最大的区别：<b>地址与请求头随任务落库</b>。第三方源的解析结果没有可重复调用的
     * 接口，且链接通常几小时就过期，所以只能在插入后立刻下；失败就报错重来（重新解析一次），
     * 不能像 B 站那样"每次下载前现取地址"。
     *
     * @param title    作品名（目录第一层）
     * @param child    集名（目录第二层，可空）
     * @param cover    封面链接（可空；下载失败不会影响该集）
     * @param mediaUrl 源站直链（仅单文件，如 mp4）
     * @param headers  {@link SourceMedia#headersForIntent()} 的扁平串（可空）
     * @param hls      true = m3u8 分片流（由 {@link HlsDownloader} 下载拼接），false = 单文件直链
     */
    public static void startDownloadThird(String title, String child, String cover,
                                          String mediaUrl, String headers, boolean hls) {
        CenterThreadPool.run(() -> {
            Cursor cursor = null;
            try {
                String url = mediaUrl == null ? "" : mediaUrl.trim();
                if (url.isEmpty()) {
                    MsgUtil.showMsg("这条线路没有直链地址，无法缓存");
                    return;
                }
                SQLiteDatabase database = getDownloadDbHelper().getWritableDatabase();
                cursor = database.rawQuery("select id from download where media_url=? limit 1", new String[]{url});
                if (cursor != null && cursor.getCount() > 0) {
                    MsgUtil.showMsg("该集已在下载队列中");
                    return;
                }
                database.execSQL("insert into download(type,state,aid,cid,qn,title,child,cover,download_type,"
                                + "audio_url,epid,season_id,season_type,media_url,media_headers) "
                                + "values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{"video_single", "none", 0L, 0L, 0,
                                title == null ? "" : title,
                                child == null ? "" : child,
                                //规则类源不产出封面（coverUrl 为空）→ 按标题去 Bangumi 兜一张；
                                //有值时也不能套 GlideUtil.url（B 站图片参数会让源站 404）
                                resolveThirdCover(title, cover),
                                hls ? "third_hls" : "third_mp4", "", 0L, 0L, 0, url,
                                headers == null ? "" : headers});

                File path = FileUtil.getVideoDownloadPath(title, child);
                path.mkdirs();
                File sign = new File(path, ".DOWNLOADING");
                if (!sign.exists()) sign.createNewFile();

                MsgUtil.showMsg("已添加缓存任务");
                start(-1);
            } catch (Exception e) {
                MsgUtil.err(e);
            } finally {
                if (cursor != null) cursor.close();
            }
        });
    }

    public static void startDownload(String title, long aid, long cid, String cover, int qn, String downloadType,
                                     String audioUrl) {
        CenterThreadPool.run(() -> {
            Cursor cursor = null;
            try {
                SQLiteDatabase database = getDownloadDbHelper().getWritableDatabase();

                cursor = database.rawQuery("select * from download where aid=? and cid=?",
                        new String[]{String.valueOf(aid), String.valueOf(cid)});
                if (cursor != null && cursor.getCount() > 0) {
                    MsgUtil.showMsg("该视频已在下载队列中");
                    return;
                }
                if (cursor != null)
                    cursor.close();

                database.execSQL(
                        "insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url) values(?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{"video_single", "none", aid, cid, qn, title, "", GlideUtil.url(cover),
                                downloadType, audioUrl});

                File path_single = FileUtil.getVideoDownloadPath(title, null);
                path_single.mkdirs();

                File file_sign = new File(path_single, ".DOWNLOADING");
                if (!file_sign.exists())
                    file_sign.createNewFile();

                String msg = "audio_only".equals(downloadType) ? "已添加音频下载" : "已添加下载";
                MsgUtil.showMsg(msg);

                start(-1);
            } catch (Exception e) {
                MsgUtil.err(e);
            } finally {
                if (cursor != null)
                    cursor.close();
            }
        });
    }

    public static void startDownload(String parent, String child, long aid, long cid, String cover, int qn,
                                     String downloadType, String audioUrl) {
        CenterThreadPool.run(() -> {
            Cursor cursor = null;
            try {
                SQLiteDatabase database = getDownloadDbHelper().getWritableDatabase();

                cursor = database.rawQuery("select * from download where aid=? and cid=?",
                        new String[]{String.valueOf(aid), String.valueOf(cid)});
                if (cursor != null && cursor.getCount() > 0) {
                    MsgUtil.showMsg("该视频已在下载队列中");
                    return;
                }
                if (cursor != null)
                    cursor.close();

                database.execSQL(
                        "insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url) values(?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{"video_multi", "none", aid, cid, qn, parent, child, GlideUtil.url(cover),
                                downloadType, audioUrl});

                File path_page = FileUtil.getVideoDownloadPath(parent, child);
                path_page.mkdirs();

                File file_sign = new File(path_page, ".DOWNLOADING");
                if (!file_sign.exists())
                    file_sign.createNewFile();

                String msg = "audio_only".equals(downloadType) ? "已添加音频下载" : "已添加下载";
                MsgUtil.showMsg(msg);

                start(-1);
            } catch (Exception e) {
                MsgUtil.err(e);
            } finally {
                if (cursor != null)
                    cursor.close();
            }
        });
    }

    /**
     * 批量加入下载（收藏夹「下载全部」用）。
     *
     * <p>不能逐条调 {@link #startDownload}：那是异步插库，worker 可能在全部插完前
     * 就因为队列空而退出，后面的条目要等用户手动再点一次下载。这里同步插完这一页再启动。
     *
     * @param items        一页或已加载的条目，内部按 aid+cid 去重（已存在的跳过）
     * @param qn           清晰度；音频下载用 16 即可
     * @param downloadType video / audio_only
     */
    public static void startDownloadBatch(List<VideoCard> items, int qn, String downloadType) {
        if (items == null || items.isEmpty()) return;
        CenterThreadPool.run(() -> startDownloadBatchSync(items, qn, downloadType, 0));
    }

    /** 兼容旧调用：收藏夹「下载全部（音频）」 */
    public static void startDownloadBatch(List<VideoCard> items, int qn) {
        startDownloadBatch(items, qn, "audio_only");
    }

    /**
     * 同步版批量入队：插完这一页并启动 worker，返回本次新增条数。
     *
     * <p><b>必须在后台线程调用</b>（会直接读写 download.db）。收藏夹整夹缓存要按条数截断，
     * 所以需要拿回每页真正新增了多少，而不是笼统地「点了就全塞」。
     *
     * <p>跳过三类：库里已有（队列中 / 失败待重试）、本地已经缓存过、无效条目
     * （aid/cid 非法或已失效）。本地判断必须看具体产物文件——音频是 {@code audio.m4a}、
     * 视频是 {@code video.mp4}，只看目录是否存在会把「先缓存音频、再缓存视频」误判成已缓存。
     *
     * @param maxAdd 本次最多新增多少条，&lt;=0 表示不限
     */
    public static int startDownloadBatchSync(List<VideoCard> items, int qn, String downloadType, int maxAdd) {
        if (items == null || items.isEmpty()) return 0;
        Cursor cursor = null;
        int added = 0;
        try {
            SQLiteDatabase database = getDownloadDbHelper().getWritableDatabase();
            String doneName = "audio_only".equals(downloadType) ? "audio.m4a" : "video.mp4";
            for (VideoCard item : items) {
                if (maxAdd > 0 && added >= maxAdd) break;
                if (item == null || item.aid <= 0 || item.cid <= 0 || item.invalid) continue;
                cursor = database.rawQuery("select aid from download where aid=? and cid=?",
                        new String[]{String.valueOf(item.aid), String.valueOf(item.cid)});
                boolean exists = cursor != null && cursor.getCount() > 0;
                if (cursor != null) {
                    cursor.close();
                    cursor = null;
                }
                if (exists) continue;

                File path = FileUtil.getVideoDownloadPath(item.title, null);
                //本地已有同类型产物：不重复占空间（换清晰度重下请走单条下载）
                if (new File(path, doneName).exists()) continue;

                database.execSQL(
                        "insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url) values(?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{"video_single", "none", item.aid, item.cid, qn, item.title, "",
                                GlideUtil.url(item.cover), downloadType, null});

                path.mkdirs();
                File sign = new File(path, ".DOWNLOADING");
                if (!sign.exists()) sign.createNewFile();
                added++;
            }
            if (added > 0) {
                Logu.d("批量加入 " + added + " 条下载（" + downloadType + "）");
                startQuiet(-1);
            }
        } catch (Exception e) {
            Logu.e("批量加入下载失败: " + e);
        } finally {
            if (cursor != null) cursor.close();
        }
        return added;
    }

    /**
     * 多分P视频批量入队（选集页「下载全部分P」用）。
     *
     * <p>与 {@link #startDownloadBatch} 同一个理由：同步插完再启动 worker，否则 worker 会
     * 在插完前因队列空退出，剩下的分P要用户手动再点一次。
     *
     * <p>跳过两类已存在的分P：库里已有（队列中 / 失败待重试）与本地已下载完成
     * （目录存在且没有 {@code .DOWNLOADING} 标记）。
     *
     * @param downloadType video / video_dash / audio_only
     */
    public static void startDownloadBatchMultiP(String parent, List<String> children, List<Long> cids,
                                                long aid, String cover, int qn, String downloadType) {
        if (children == null || cids == null || children.isEmpty()) return;
        CenterThreadPool.run(() -> {
            Cursor cursor = null;
            try {
                SQLiteDatabase database = getDownloadDbHelper().getWritableDatabase();
                int added = 0;
                int skipped = 0;
                for (int i = 0; i < children.size() && i < cids.size(); i++) {
                    long cid = cids.get(i);
                    if (cid <= 0) {
                        skipped++;
                        continue;
                    }
                    String child = children.get(i);
                    cursor = database.rawQuery("select aid from download where aid=? and cid=?",
                            new String[]{String.valueOf(aid), String.valueOf(cid)});
                    boolean exists = cursor != null && cursor.getCount() > 0;
                    if (cursor != null) {
                        cursor.close();
                        cursor = null;
                    }
                    if (exists) {
                        skipped++;
                        continue;
                    }
                    File path = FileUtil.getVideoDownloadPath(parent, child);
                    if (path.exists() && !new File(path, ".DOWNLOADING").exists()) {
                        skipped++;
                        continue;
                    }
                    database.execSQL(
                            "insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url) values(?,?,?,?,?,?,?,?,?,?)",
                            new Object[]{"video_multi", "none", aid, cid, qn, parent, child,
                                    GlideUtil.url(cover), downloadType, ""});
                    path.mkdirs();
                    File sign = new File(path, ".DOWNLOADING");
                    if (!sign.exists()) sign.createNewFile();
                    added++;
                }
                if (added > 0) {
                    Logu.d("分P批量加入 " + added + " 条，跳过 " + skipped + " 条");
                    MsgUtil.showMsg("已加入 " + added + " 个分P"
                            + (skipped > 0 ? "，跳过 " + skipped + " 个已存在" : ""));
                    startQuiet(-1);
                } else {
                    MsgUtil.showMsg(skipped > 0 ? "全部分P都已下载或已在队列中" : "没有可下载的分P");
                }
            } catch (Exception e) {
                Logu.e("分P批量加入失败: " + e);
            } finally {
                if (cursor != null) cursor.close();
            }
        });
    }

    /** 静默启动：worker 已在跑时不弹「下载队列已在进行中」 */
    private static void startQuiet(long first) {
        if (started) return;
        start(first);
    }

    public static synchronized void start(long first) {
        if (started) {
            //onDestroy 不保证执行（进程级回收），此时再 start 会永远卡在 started=true：
            //不重复启动第二条下载循环，但给出可感知的提示而不是静默失效
            MsgUtil.showMsg("下载队列已在进行中");
            return;
        }
        started = true;
        Logu.d("start");
        firstDown = first;

        Context context = BiliTerminal.context;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            context.startForegroundService(new Intent(context, DownloadService.class));
        else
            context.startService(new Intent(context, DownloadService.class));
    }

}
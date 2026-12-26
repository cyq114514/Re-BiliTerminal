package com.RobinNotBad.BiliClient.service;

import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.api.AudioApi;
import com.RobinNotBad.BiliClient.api.BgmApi;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.helper.sql.DownloadSqlHelper;
import com.RobinNotBad.BiliClient.model.AudioStream;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.model.bgm.BgmSubject;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.SubtitleLink;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.source.model.SourceMedia;
import com.RobinNotBad.BiliClient.source.play.HlsDownloader;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.CompletedDownload;
import com.RobinNotBad.BiliClient.util.Mp4Resume;
import com.RobinNotBad.BiliClient.util.NetworkCallScope;
import com.RobinNotBad.BiliClient.util.DownloadDestination;
import com.RobinNotBad.BiliClient.util.DashTrackCheckpoint;
import com.RobinNotBad.BiliClient.util.DownloadSpeedMeter;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.LegacyDanmakuXml;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.LyricProvider;
import com.RobinNotBad.BiliClient.util.music.LrcParser;
import com.RobinNotBad.BiliClient.util.MediaMerger;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONException;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;

import okhttp3.HttpUrl;
import okhttp3.Response;

public class DownloadService extends Service {
    public static volatile boolean started;
    /** 同一时刻只有一个 worker；新服务等旧 worker 结束后接管，而不是丢掉其启动请求。 */
    private static final DownloadWorkerGate<DownloadService> WORKERS = new DownloadWorkerGate<>();
    private int latestStartId;
    public static volatile int exitCode;
    public static volatile float percent = -1;
    public static volatile String state;
    /** 当前下载文件的实时字节进度与平滑速度（供音乐下载页「正在下载」卡片展示 au/仅音频任务） */
    public static volatile long doneBytes = 0L;
    public static volatile long totalBytes = -1L;
    public static volatile double speedBps = 0;
    private static final DownloadSpeedMeter DOWNLOAD_SPEED_METER = new DownloadSpeedMeter();
    public static volatile DownloadSection section;
    private static long firstDown = -1;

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
    static final String FINALIZING = "正在封装";
    static final String SAVING = "正在保存";
    private PendingIntent queueIntent;
    NotificationCompat.Builder statusBuilder;
    NotificationManager notifyManager;

    private String exitMessage = null;
    private PendingIntent latestCacheIntent;

    private Timer notifyTimer;

    private static final int NORMAL = 0;
    private static final int ERR_NETWORK = -1;
    private static final int ERR_JSON = -2;
    private static final int ERR_FILE = -3;
    private static final int ERR_DATABASE = -4;
    private static final int ERR_UNKNOWN = -7;
    private static final int ERR_DASH_UNSUPPORTED = -8;
    private static final int ERR_DASH_NO_SPACE = -9;
    private static final int ERR_DASH_NO_TRACK = -10;
    private static final int ERR_DASH_MERGE = -11;
    private static final int ERR_DASH_PUBLISH = -12;

    private volatile boolean stopping;
    // 仅在取出和删除队列行时持有类锁，网络和文件复制均在锁外。
    private static Mp4Resume currentMp4;
    // 服务销毁时不能误取消下一实例的任务。
    private volatile Mp4Resume ownedMp4;
    private static DashQueueTransfer currentDash;
    private volatile DashQueueTransfer ownedDash;

    static boolean resumeEnabled(DownloadSection task) {
        return task != null && "video".equals(task.downloadType)
                && ("video_single".equals(task.type) || "video_multi".equals(task.type))
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.DOWNLOAD_MP4_RESUME, true);
    }

    private boolean transferActive() {
        return !stopping;
    }

    private boolean attemptActive(Mp4Resume mp4, DashQueueTransfer dash) {
        return transferActive() && (mp4 == null || mp4.get()) && (dash == null || dash.get());
    }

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
        queueIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);
        statusBuilder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle("下载视频中")
                .setProgress(100, 0, false)
                .setContentIntent(queueIntent)
                .setSound(null)
                .setVibrate(null)
                .setOngoing(true)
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

        synchronized (DownloadService.class) {
            latestStartId = startId;
            started = true;
            if (!WORKERS.acquire(this)) return Service.START_STICKY;
        }
        runWorker();
        return Service.START_STICKY;
    }

    private void runWorker() {
        exitCode = ERR_UNKNOWN;
        exitMessage = null;
        latestCacheIntent = null;
        startNotifyProgress();
        final boolean summarizeFailures = SharedPreferencesUtil.getBoolean(DownloadFailureSummary.PREF_KEY, false);

        CenterThreadPool.run(() -> {
            boolean queueDrained = false;
            int skippedLinks = 0;
            try {
            boolean failed = false;
            while (!failed && transferActive()) {
                DownloadSection section_tmp;
                final Mp4Resume resume;
                final DashQueueTransfer dash;
                synchronized (DownloadService.class) {
                    section_tmp = getFirst(true);
                    resume = resumeEnabled(section_tmp)
                            ? new Mp4Resume(getCacheDir(), section_tmp.id, this::transferActive) : null;
                    dash = section_tmp != null && "video_dash".equals(section_tmp.downloadType)
                            ? new DashQueueTransfer(section_tmp.id, this::transferActive) : null;
                    currentMp4 = ownedMp4 = resume;
                    currentDash = ownedDash = dash;
                    if (section_tmp != null) toastState("获取下载链接");
                    section = section_tmp;
                }
                long mp4Size = 0;
                if (section_tmp == null) {
                    queueDrained = true;
                    break;
                }

                // 作用域覆盖取流、附件、候选重试及最后一次读响应体，所有 continue 也必须解绑。
                try (NetworkCallScope.Binding ignored = resume != null ? resume.bind() : dash != null ? dash.bind() : null) {
                if (!attemptActive(resume, dash)) continue;
                setState(section_tmp.id, "downloading");
                refreshDownloadList();
                //本轮的任务引用：onDestroy 会把静态 section 置 null，worker 必须只认这个局部值
                final DownloadSection task = section_tmp;
                long mediaDurationMs = 0;   //歌词匹配用：本条的媒体时长（取流时拿到）
                //第三方源直链：不取 B 站流、不带 B 站 Cookie，地址与请求头都在任务里（见 startDownloadThird）
                final boolean thirdCache = task.isThirdCache();
                final boolean dashCache = "video_dash".equals(task.downloadType);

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
                    } else if (task.isAuAudio()) {
                        // B 站 au 音频条目：cid=0，不走 playurl，直接按 auid 取音频流，
                        // 落盘仍走「仅音频」缓存方案（audio.m4a + cover + lyrics）
                        AudioStream stream;
                        try {
                            stream = AudioApi.getStream(task.aid);
                        } catch (Exception webError) {
                            stream = AudioApi.getStream(task.aid, AudioApi.QUALITY_HIGH);
                        }
                        urls_audio = stream == null || stream.cdns == null
                                ? new ArrayList<>() : new ArrayList<>(stream.cdns);
                        urls_video = null;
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
                    } else if (dashCache) {
                        // DASH 双流下载（1080P 高码率/4K 等 durl 拿不到的清晰度）：
                        // 视频、音频各下一份后在本地 remux 成单个 MP4
                        PlayerApi.getVideoDashForDownload(data);
                        urls_video = new ArrayList<>(data.videoUrls);
                        if (urls_video.isEmpty() && data.videoUrl != null && !data.videoUrl.isEmpty())
                            urls_video.add(data.videoUrl);
                        urls_audio = new ArrayList<>(data.audioUrls);
                        if (urls_audio.isEmpty() && data.audioUrl != null && !data.audioUrl.isEmpty())
                            urls_audio.add(data.audioUrl);
                    } else if ("video_pgc".equals(task.downloadType)) {
                        // 番剧缓存必须是完整混流单文件；播放用地址不能直接当完整缓存。
                        PlayerApi.getBangumiForDownload(data);
                        urls_video = new ArrayList<>(data.videoUrls);
                        if (urls_video.isEmpty() && data.videoUrl != null && !data.videoUrl.isEmpty())
                            urls_video.add(data.videoUrl);
                        urls_audio = null;
                    } else {
                        if (resume != null) {
                            mp4Size = PlayerApi.getMp4ForDownload(data);
                        } else {
                            PlayerApi.getVideo(data, true);
                        }
                        urls_video = new ArrayList<>(data.videoUrls);
                        if (urls_video.isEmpty() && data.videoUrl != null && !data.videoUrl.isEmpty())
                            urls_video.add(data.videoUrl);
                        urls_audio = null;
                    }
                    url_danmaku = data.danmakuUrl;
                    mediaDurationMs = data.durationMs;
                } catch (JSONException e) {
                    if (!attemptActive(resume, dash)) continue;
                    setState(task.id, "error");
                    skippedLinks++;
                    String reason = e instanceof PlayerApi.DownloadQualityUnavailable || e instanceof PlayerApi.SegmentedDownload
                            ? e.getMessage() : "下载链接获取失败";
                    if (DownloadFailureSummary.reportIndividualLinkFailure(summarizeFailures)) {
                        notifyResult("下载失败", reason + "：\n" + task.name_short,
                                (int) (task.id % 100) + 100, queueIntent);
                    }
                    section = null;
                    refreshDownloadList();
                    continue;
                } catch (IOException e) {
                    if (!attemptActive(resume, dash)) continue;
                    failed = true;
                    exitCode = ERR_NETWORK;
                    setState(task.id, "none");
                    continue;
                }

                if (!attemptActive(resume, dash)) continue;
                // 已入队或重试的任务也要在写封面、拉双轨之前检查。
                if (dashCache && urls_audio != null && !urls_audio.isEmpty()
                        && !MediaMerger.supportsBFrameMuxing()) {
                    failed = true;
                    exitCode = ERR_DASH_UNSUPPORTED;
                    setState(task.id, "error");
                    continue;
                }

                try {
                    File file_sign = null;
                    File coverFile = null;

                    int result;

                    switch (task.type) {
                        case "video_single": // 单集视频
                            File path_single = task.getPath();

                            if (!path_single.isDirectory() && !path_single.mkdirs()) {
                                failed = true;
                                exitCode = ERR_FILE;
                                setState(task.id, "error");
                                continue;
                            }
                            DownloadDestination.mark(path_single);
                            if (path_single.getParentFile() != null && task.child != null && !task.child.isEmpty())
                                DownloadDestination.mark(path_single.getParentFile());
                            file_sign = startMarker(path_single);
                            if (file_sign == null) {
                                failed = true;
                                exitCode = ERR_FILE;
                                setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                continue;
                            }

                            coverFile = task.coverFile(path_single);

                            // 仅音频模式不下载字幕和弹幕；第三方源没有 cid/弹幕地址，同样跳过
                            if (!task.isAudioOnly() && !thirdCache) {
                                toastState("下载字幕");
                                downSubtitles(task.aid, task.cid, path_single);
                                if (!attemptActive(resume, dash)) continue;

                                toastState("下载弹幕");
                                downDanmaku(url_danmaku, new File(path_single, "danmaku.xml"));
                                if (!attemptActive(resume, dash)) continue;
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
                                result = downloadDashPair(urls_video, urls_audio, path_single, task, dash);
                                if (result != NORMAL && !attemptActive(resume, dash)) continue;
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
                                        : downFile(urls_video, new File(path_single, "video.mp4"), true,
                                                resume, task, mp4Size);
                                if (resume != null && result != NORMAL && !resume.get()) {
                                    setState(task.id, "none");
                                    continue;
                                }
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

                            DownloadDestination.mark(path_parent);
                            DownloadDestination.mark(path_page);
                            file_sign = startMarker(path_page);
                            if (file_sign == null) {
                                failed = true;
                                exitCode = ERR_FILE;
                                setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                continue;
                            }

                            coverFile = new File(path_parent, "cover.png");

                            // 仅音频模式不下载字幕和弹幕
                            if (!task.isAudioOnly()) {
                                toastState("下载字幕");
                                downSubtitles(task.aid, task.cid, path_page);
                                if (!attemptActive(resume, dash)) continue;

                                toastState("下载弹幕");
                                downDanmaku(url_danmaku, new File(path_page, "danmaku.xml"));
                                if (!attemptActive(resume, dash)) continue;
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
                                result = downloadDashPair(urls_video, urls_audio, path_page, task, dash);
                                if (result != NORMAL && !attemptActive(resume, dash)) continue;
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            } else {
                                toastState("下载视频");
                                result = downFile(urls_video, new File(path_page, "video.mp4"), true,
                                        resume, task, mp4Size);
                                if (result != NORMAL && !attemptActive(resume, dash)) continue;
                                if (result != NORMAL) {
                                    failed = true;
                                    exitCode = result;
                                    setState(task.id, "error");   //失败落库，否则该条目永久停留在 downloading 被误锁
                                    continue;
                                }
                            }

                            break;
                        default:
                            failed = true;
                            exitCode = ERR_DATABASE;
                            setState(task.id, "error");
                            continue;
                    }

                    // 已经替换的成品必须移除标记，即使停止或删除恰好发生在 rename 之后。
                    if (resume == null && dash == null && !transferActive()) break;
                    state = SAVING;
                    if (file_sign != null && file_sign.exists() && !file_sign.delete()) {
                        failed = true;
                        exitCode = ERR_FILE;
                        setState(task.id, "error");
                        continue;
                    }

                    if (task.isAudioOnly()) {
                        final long duration = mediaDurationMs;
                        final File destination = file_sign.getParentFile();
                        CenterThreadPool.run(() -> saveLyricsToCache(task, destination, duration));
                    }
                    if (!completeSection(task.id, resume, dash)) continue;
                    latestCacheIntent = cacheIntent(task.isAudioOnly());
                    notifyResult("下载完成", "下载成功：\n" + task.name_short,
                            (int) (task.id % 100) + 100, latestCacheIntent);

                    refreshLocalList();
                    section = null;
                    // 可播放文件已发布，取消或下载不到封面都不能让它重新变成失败任务。
                    if (coverFile != null && saveOptionalCover(task, coverFile)) refreshLocalList();
                } catch (IOException e) {
                    if (!transferActive() || (resume != null && resume.isDeleted())
                            || (dash != null && dash.isDeleted())) continue;
                    failed = true;
                    exitCode = ERR_FILE;
                    setState(task.id, "error");
                }
                } finally {
                    if (resume != null) resume.stop();
                    if (dash != null) dash.stop();
                    synchronized (DownloadService.class) {
                        // 删除可能恰好发生在写入之间，写入方退出后再清自己那份暂存。
                        if (dash != null && dash.isDeleted()) DashTrackCheckpoint.discard(getFilesDir(), dash.id);
                        currentMp4 = ownedMp4 = null;
                        currentDash = ownedDash = null;
                        section = null;
                    }
                }
            }

            section = null;
            refreshDownloadList();

            if (stopping) {
                exitCode = ERR_UNKNOWN;
                exitMessage = "下载已停止";
            } else if (!failed) {
                exitCode = skippedLinks == 0 ? NORMAL : ERR_JSON;
                exitMessage = drainedQueueMessage(skippedLinks);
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
                    case ERR_DASH_UNSUPPORTED:
                        exitMessage = "合并音视频需要 Android 7.1 以上，请选普通清晰度缓存";
                        break;
                    case ERR_DASH_NO_SPACE:
                        exitMessage = "缓存音视频失败：空间不足，请清理空间或选择较低清晰度";
                        break;
                    case ERR_DASH_NO_TRACK:
                        exitMessage = "合并音视频失败：找不到可用的音轨或视频轨";
                        break;
                    case ERR_DASH_MERGE:
                        exitMessage = "合并音视频失败：文件不完整或格式不兼容，可试普通清晰度";
                        break;
                    case ERR_DASH_PUBLISH:
                        exitMessage = "音视频已合并，但保存视频文件失败";
                        break;
                    default:
                        exitMessage = "下载失败，未知错误";
                }
            } catch (Throwable t) {
                //worker 内任何未预料的异常都必须在这里收口：交给线程池只会弹个提示，
                //而 started 会一直为 true，之后所有下载入口都提示"队列已在进行中"，只能杀进程恢复
                exitCode = ERR_UNKNOWN;
                exitMessage = "下载中断，请在下载列表重试";
                Logu.e("download", "下载 worker 异常退出：" + t.getClass().getSimpleName());
                section = null;
                refreshDownloadList();
            } finally {
                // The drained-queue message already includes skipped links. Append that count
                // only when a later terminal failure would otherwise hide earlier failures.
                if (!queueDrained && !stopping && exitMessage != null) {
                    exitMessage = DownloadFailureSummary.onTerminalFailure(summarizeFailures, skippedLinks, exitMessage);
                }
                finishWorker(queueDrained);
            }
        });
    }

    private void finishWorker(boolean queueDrained) {
        final DownloadService successor;
        synchronized (DownloadService.class) {
            // 查询和释放 lease 都在 start/retry 的同一锁内。已插入但尚未来得及 start 的行，
            // 不是本 worker 继续处理，就是随后的 start 拿到一份新 lease。
            // Later terminal failure must not strand a retry the user already queued.
            boolean keep = (queueDrained || firstDown >= 0) && !stopping && !WORKERS.hasSuccessor()
                    && getFirst(false) != null;
            successor = WORKERS.finish(this, keep);
            started = successor != null;
            if (successor == null) stopSelfResult(latestStartId);
        }
        if (successor != null) {
            if (queueDrained && exitCode == ERR_JSON) notifyResult("下载结束", exitMessage, 2, queueIntent);
            successor.runWorker();
        }
    }

    private void toastState(String newState) {
        state = newState;
        percent = 0;
        doneBytes = 0L;
        totalBytes = -1L;
        speedBps = 0;
        DOWNLOAD_SPEED_METER.invalidate();
    }

    private static void onDownloadBytes(long done, long total) {
        doneBytes = Math.max(0L, done);
        totalBytes = total;
        speedBps = DOWNLOAD_SPEED_METER.update(SystemClock.elapsedRealtime(), doneBytes);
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
                    statusBuilder.setProgress(100, (int) Math.max(0, Math.min(percent, 1f) * 100),
                            isFinalStage(currentState));
                    notifyManager.notify(FOREGROUND_ID, statusBuilder.build());
                } catch (Exception e) {
                    //TimerTask 抛未捕获异常会永久终止整个 Timer，进度通知从此静默失效
                    e.printStackTrace();
                }
            }
        }, 500, 500);
    }

    private void notifyExit(String content) {
        notifyManager.cancel(FOREGROUND_ID);
        PendingIntent destination = exitCode == NORMAL && latestCacheIntent != null
                ? latestCacheIntent : queueIntent;
        notifyResult("下载结束", content, 2, destination);
    }

    static String drainedQueueMessage(int skippedLinks) {
        return skippedLinks == 0 ? "全部下载完成"
                : "队列处理结束，" + skippedLinks + " 项下载链接获取失败";
    }

    public static boolean isFinalStage(String stage) {
        return FINALIZING.equals(stage) || SAVING.equals(stage);
    }

    PendingIntent cacheIntent(boolean audioOnly) {
        Intent intent = new Intent(this, LocalListActivity.class)
                .putExtra(LocalListActivity.EXTRA_AUDIO_ONLY, audioOnly);
        return PendingIntent.getActivity(this, audioOnly ? 2 : 1, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    private void notifyResult(String title, String content, int id, PendingIntent destination) {
        MsgUtil.showMsg(content);
        notifyManager.notify(id, new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle(title)
                .setContentText(content)
                .setContentIntent(destination)
                .setAutoCancel(true)
                .setSound(null)
                .setVibrate(null)
                .build());
    }

    private void refreshDownloadList() {
        java.lang.ref.WeakReference<DownloadListActivity> ref = DownloadListActivity.weakRef;
        DownloadListActivity page = ref == null ? null : ref.get();
        if (page != null) page.refreshList();
        InstanceActivity top = BiliTerminal.getInstanceActivityOnTop();
        if (top instanceof LocalListActivity && !top.isDestroyed())
            ((LocalListActivity) top).refreshQueueFailureCount();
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

    /** Retain each verified track until the paired output has been published successfully. */
    private int downloadDashPair(List<String> urlsVideo, List<String> urlsAudio, File targetDir,
                                 DownloadSection task, CompletedDownload.Active active) throws IOException {
        final boolean paired = urlsAudio != null && !urlsAudio.isEmpty();
        final File merged = new File(targetDir, "video.mp4");
        final File mergedPart = new File(targetDir, ".dash-merge-" + task.id + ".mp4");
        DashTrackCheckpoint video = dashTrack(task, paired ? DashTrackCheckpoint.Track.VIDEO
                : DashTrackCheckpoint.Track.MUXED, active);
        try {
            toastState("下载视频");
            int videoResult = downloadDashTrack(urlsVideo, video, active);
            if (videoResult != NORMAL) return videoResult;
            if (!active.get()) return ERR_UNKNOWN;

            if (!paired) {
                // The exact-quality API fallback already contains both tracks.
                state = SAVING;
                CompletedDownload.Result result = video.publishMuxed(merged, null);
                if (result == CompletedDownload.Result.OK) return NORMAL;
                return result == CompletedDownload.Result.CANCELED ? ERR_UNKNOWN : ERR_DASH_PUBLISH;
            }

            DashTrackCheckpoint audio = dashTrack(task, DashTrackCheckpoint.Track.AUDIO, active);
            toastState("下载音频");
            int audioResult = downloadDashTrack(urlsAudio, audio, active);
            if (audioResult != NORMAL) return audioResult;
            if (!active.get()) return ERR_UNKNOWN;

            toastState("合并音视频");
            int mergeResult = MediaMerger.mergeAv(video.sourceFile(), audio.sourceFile(), mergedPart,
                    ratio -> percent = dashMergePercent(ratio), () -> !active.get(),
                    () -> state = FINALIZING);
            if (mergeResult != MediaMerger.RESULT_OK) {
                Logu.e("download", "DASH 合并失败（" + mergeResult + "）");
                switch (mergeResult) {
                    case MediaMerger.RESULT_UNSUPPORTED: return ERR_DASH_UNSUPPORTED;
                    case MediaMerger.RESULT_NO_SPACE: return ERR_DASH_NO_SPACE;
                    case MediaMerger.RESULT_NO_TRACK: return ERR_DASH_NO_TRACK;
                    case MediaMerger.RESULT_STOPPED: return ERR_UNKNOWN;
                    default: return ERR_DASH_MERGE;
                }
            }
            state = SAVING;
            synchronized (active) {
                if (!active.get()) return ERR_UNKNOWN;
                if (mergedPart.length() <= 0 || !mergedPart.renameTo(merged)) return ERR_DASH_PUBLISH;
                active.onPublished();
                return NORMAL;
            }
        } finally {
            mergedPart.delete();
        }
    }

    private DashTrackCheckpoint dashTrack(DownloadSection task, DashTrackCheckpoint.Track track,
                                           CompletedDownload.Active active) {
        return new DashTrackCheckpoint(getFilesDir(), task.id, task.aid, task.cid, task.qn, track, active);
    }

    private int downloadDashTrack(List<String> urls, DashTrackCheckpoint track, CompletedDownload.Active active) {
        if (urls == null || urls.isEmpty()) return ERR_NETWORK;
        ArrayList<MediaSource> sources = new ArrayList<>(urls.size());
        MediaSource resume = null;
        for (String url : urls) {
            MediaSource source = resolveMediaSource(url, true);
            if (source == null) continue;
            HttpUrl parsed = HttpUrl.parse(source.url);
            if (parsed == null) continue;
            if (resume == null && track.canContinue(parsed)) resume = source;
            else sources.add(source);
        }
        // Candidate ordering can change on a fresh playurl. Prefer the same representation.
        if (resume != null) sources.add(0, resume);
        for (MediaSource source : sources) {
            if (!active.get()) return ERR_UNKNOWN;
            final HttpUrl url = HttpUrl.parse(source.url);
            if (url == null) continue;
            DashTrackCheckpoint.Fetch fetch = extra -> {
                ArrayList<String> headers = buildDownloadHeaders(source.trusted, null);
                headers.addAll(extra);
                return NetWorkUtil.getMediaOnce(source.url, headers);
            };
            CompletedDownload.Progress progress = (done, total) ->
                    percent = total > 0 ? dashMergePercent((float) ((double) done / total)) : 0;
            DashTrackCheckpoint.Result result = track.download(url, fetch, progress);
            if (result == DashTrackCheckpoint.Result.INTERRUPTED && active.get())
                result = track.download(url, fetch, progress); // same URL, at most one immediate resume
            switch (result) {
                case OK: return NORMAL;
                case CANCELED: return ERR_UNKNOWN;
                case FILE_ERROR: return ERR_FILE;
                case NO_SPACE: return ERR_DASH_NO_SPACE;
                // Preserve the verifiable prefix for the next queue retry instead of
                // discarding almost an entire track to start an unrelated candidate.
                case INTERRUPTED: return ERR_NETWORK;
                default: break;
            }
        }
        return ERR_NETWORK;
    }

    // 尚未写完 MP4 文件尾或发布最终文件时，不提前显示 100%。
    static float dashMergePercent(float ratio) {
        return Math.max(0f, Math.min(.99f, ratio));
    }

    private boolean saveOptionalCover(DownloadSection task, File cover) {
        if (!transferActive() || (cover.isFile() && cover.length() > 0)) return false;
        try {
            return (task.isThirdCache() ? downloadThirdCover(task, cover)
                    : downFile(task.url_cover, cover)) == NORMAL;
        } catch (IOException | RuntimeException ignored) {
            // 封面为可选内容，不能让已保存的媒体变成失败任务。
            return false;
        }
    }

    /** 下载单一可信地址（封面、字幕等）。 */
    private int downFile(String url, File file) throws IOException {
        ArrayList<String> one = new ArrayList<>(1);
        one.add(url);
        return downFile(one, file, false);
    }

    /**
     * 下载播放媒体（视频/音频）：逐个候选地址独立下载，验证完成后再替换。
     *
     * <p>候选列表由 {@link PlayerApi#buildMediaCandidates} 整理：官方 CDN 在前、PCDN 在后。
     * 任何一个候选成功即返回，全部失败才报 ERR_NETWORK —— 这样既不会被自家域名校验拦死，
     * 又能优先走快的官方线路（实测 PCDN 拉 200KB 要 5 秒，官方 CDN 约 1 秒）。
     *
     * @param urls        候选地址
     * @param fromPlayUrl 是否直接来自 playurl 响应（决定非 B 站域能否放行）
     */
    private int downFile(List<String> urls, File file, boolean fromPlayUrl) throws IOException {
        return downFile(urls, file, fromPlayUrl, null, null, 0);
    }

    private int downFile(List<String> urls, File file, boolean fromPlayUrl,
                         Mp4Resume resume, DownloadSection task, long size) throws IOException {
        if (urls == null || urls.isEmpty()) return ERR_NETWORK;
        int lastResult = ERR_NETWORK;
        for (int i = 0; i < urls.size(); i++) {
            if (!transferActive()) return ERR_UNKNOWN;
            MediaSource source = resolveMediaSource(urls.get(i), fromPlayUrl);
            if (source == null) {
                Logu.w("download", "候选 " + (i + 1) + "/" + urls.size() + " 被域名策略拒绝");
                continue;
            }
            int result;
            if (resume == null) {
                result = downloadFrom(source, file);
            } else {
                if (!resume.get()) return ERR_UNKNOWN;
                // 备用 CDN 只做整份下载，不覆盖首选源留下的可恢复前缀。
                CompletedDownload.Result saved = resume.download(HttpUrl.parse(source.url),
                        task.aid, task.cid, task.qn, size, i == 0,
                        extra -> {
                            ArrayList<String> headers = buildDownloadHeaders(source.trusted, null);
                            headers.addAll(extra);
                            return NetWorkUtil.getMediaOnce(source.url, headers);
                        }, file, (done, total) -> {
                            percent = total > 0 ? Math.min(.99f, 1f * done / total) : 0;
                            onDownloadBytes(done, total);
                        });
                if (saved == CompletedDownload.Result.CANCELED) return ERR_UNKNOWN;
                if (saved == CompletedDownload.Result.FILE_ERROR) return ERR_FILE;
                result = saved == CompletedDownload.Result.OK ? NORMAL : ERR_NETWORK;
            }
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
        if (result == ERR_UNKNOWN || !transferActive()) return result;

        //源站封面可能过期/防盗链/代理抽风：按作品名去 Bangumi 兜一张再试一次。
        String fallback = resolveThirdCover(section.title, "");
        Logu.w("download", "封面下载失败(" + result + ")，Bangumi 兜底："
                + (fallback.isEmpty() ? "无结果" : briefUrl(fallback)));
        //同一地址已经试过反代 + 直连两条路，原样重试没有意义
        if (fallback.isEmpty() || fallback.equals(url)) return result;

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
        if (target.isFile() && target.length() > 0
                && !new File(dir, ".DOWNLOADING").exists()) return NORMAL;
        toastState("下载分片");
        Logu.w("download", "第三方 HLS host=" + parsed.host() + " 头=" + media.headers.keySet());
        int result = HlsDownloader.download(media, target, segments, (done, total) -> {
            if (total > 0) percent = Math.min(0.999f, 1f * done / total);
        }, () -> !transferActive());

        if (result == HlsDownloader.RESULT_OK) {
            if (!transferActive() || !target.isFile() || target.length() == 0) return ERR_FILE;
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
        String name = file.getName();
        boolean binary = name.endsWith(".mp4") || name.endsWith(".m4a") || name.endsWith(".png");
        try (Response response = NetWorkUtil.get(source.url, headers)) {
            CompletedDownload.Result result = CompletedDownload.save(response, file, binary,
                    this::transferActive, (done, total) -> {
                        percent = total > 0 ? 1f * done / total : 0;
                        onDownloadBytes(done, total);
                    });
            switch (result) {
                case OK: return NORMAL;
                case CANCELED: return ERR_UNKNOWN;
                case FILE_ERROR: return ERR_FILE;
                default:
                    Logu.e("download", "响应无完整文件 HTTP " + response.code() + " host=" + hostOf(source.url));
                    return ERR_NETWORK;
            }
        } catch (IOException e) {
            return ERR_NETWORK;
        }
    }

    private static File startMarker(File dir) throws IOException {
        File marker = new File(dir, ".DOWNLOADING");
        // A refresh must not hide an earlier complete cache while an atomic replacement is attempted.
        if (new File(dir, "video.mp4").isFile() || new File(dir, "audio.m4a").isFile()
                || marker.isFile() || marker.createNewFile()) return marker;
        return null;
    }

    private void downDanmaku(String danmaku, File danmakuFile) {
        // 弹幕是可选内容：保留已有文件，并让主媒体在弹幕失败时继续下载。
        MediaSource source = resolveMediaSource(danmaku, false);
        if (source == null) return;
        try (Response response = NetWorkUtil.get(source.url)) {
            if (!response.isSuccessful() || response.body() == null) return;
            LegacyDanmakuXml.write(response.body().byteStream(), response.body().contentLength(),
                    danmakuFile, this::transferActive);
        } catch (IOException | RuntimeException e) {
            Logu.w("下载弹幕", "跳过不可用的弹幕：" + e.getClass().getSimpleName());
        }
    }

    @Override
    public void onDestroy() {
        Logu.d("结束");

        stopping = true;
        final Mp4Resume pendingMp4;
        final DashQueueTransfer pendingDash;
        synchronized (DownloadService.class) {
            pendingMp4 = ownedMp4;
            pendingDash = ownedDash;
            WORKERS.stopWaiting(this);
            if (WORKERS.owner() == this) {
                started = WORKERS.hasSuccessor();
                percent = -1;
                state = null;
                section = null;
            }
        }
        if (pendingMp4 != null) pendingMp4.stop();
        if (pendingDash != null) pendingDash.stop();

        if (notifyTimer != null) notifyTimer.cancel();
        notifyTimer = null;
        if (exitMessage == null) exitMessage = "下载服务已退出";

        // 崩溃或停服务留下的下载中行仍可重试；旧服务不能异步把新 worker 的进度写回 none。
        CenterThreadPool.run(() -> {
            synchronized (DownloadService.class) {
                if (!started) notifyExit(exitMessage);
            }
            refreshDownloadList();
        });

        super.onDestroy();
    }

    /**
     * 把歌词落到缓存条目目录（与 audio.m4a 同级的 lyrics.json）。
     *
     * <p>听歌模式的歌词默认「B 站字幕优先、网易云兜底」，两条都要联网；下载完成时取一次
     * 并落盘，离线播放直接读本地（2026-11-21 反馈：缓存音频后无网没有歌词）。
     * 失败静默：没写成时播放侧仍会按联网逻辑再试。
     */
    private void saveLyricsToCache(DownloadSection done, File destination, long durationMs) {
        if (done == null) return;
        if (done.isAuAudio()) {
            try {
                String lrc = AudioApi.getLyric(done.aid);
                if (lrc != null && !lrc.isEmpty()) {
                    LyricProvider.Lyrics lyrics = new LyricProvider.Lyrics();
                    for (LrcParser.Line line : LrcParser.parse(lrc)) {
                        LyricProvider.Line out = new LyricProvider.Line();
                        out.timeMs = line.timeMs;
                        out.text = line.text;
                        lyrics.lines.add(out);
                    }
                    if (!lyrics.lines.isEmpty()) {
                        lyrics.source = "B站歌词";
                        LyricProvider.writeLocal(destination, lyrics);
                    }
                }
            } catch (Throwable ignored) {
            }
            return;
        }
        if (done.cid <= 0) return;
        try {
            VideoCard card = new VideoCard();
            card.aid = done.aid;
            card.cid = done.cid;
            //多P 的歌名通常写在分P名里；单集用视频标题
            card.title = (done.child != null && !done.child.isEmpty()) ? done.child : done.title;
            LyricProvider.Lyrics lyrics = LyricProvider.load(
                    this, card, (int) Math.min(Integer.MAX_VALUE, durationMs));
            if (lyrics != null && !lyrics.isEmpty()) {
                LyricProvider.writeLocal(destination, lyrics);
            }
        } catch (Throwable ignored) {
        }
    }

    private static DownloadSection getFirst(boolean consumePriority) {
        long preferred = firstDown;
        if (consumePriority) firstDown = -1;
        try (Cursor cursor = DownloadSqlHelper.nextTask(getDownloadDbHelper().getReadableDatabase(), preferred)) {
            return cursor.moveToFirst() ? new DownloadSection(cursor) : null;
        } catch (Exception e) {
            MsgUtil.err(e);
            return null;
        }
    }

    /** Read only. A missing snapshot is not the same as a confirmed zero failures. */
    public static int queueFailureCount() {
        try {
            return DownloadSqlHelper.countFailed(getDownloadDbHelper().getReadableDatabase());
        } catch (RuntimeException e) {
            Logu.w("download", "读取下载队列计数失败: " + e.getClass().getSimpleName());
            return -1;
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

    public static boolean isTaskRunning(long id) {
        DownloadSection active = section;
        return started && active != null && active.id == id;
    }

    /** MP4、DASH 可按 ID 取消，其余下载类型仍由旧服务停止路径处理。 */
    public static synchronized boolean needsServiceStop(long id) {
        return isTaskRunning(id) && currentMp4 == null && currentDash == null;
    }

    /** 下载中是持久化状态，不代表进程仍持有该任务；只禁止重启实际进行中的这一项。 */
    public static synchronized void retry(long id) {
        if (isTaskRunning(id)) {
            MsgUtil.showMsg("这项正在下载");
            return;
        }
        try {
            int changed = DownloadSqlHelper.requeue(getDownloadDbHelper().getWritableDatabase(), id);
            if (changed == 0) {
                MsgUtil.showMsg("下载任务已移除");
                return;
            }
        } catch (RuntimeException failure) {
            MsgUtil.err(failure);
            return;
        }
        if (started) {
            firstDown = id;
            MsgUtil.showMsg("已排入重试");
        } else {
            start(id);
        }
    }

    private static synchronized boolean completeSection(long id, Mp4Resume resume, DashQueueTransfer dash) {
        // 用户删除先拿到锁时不再发成功通知。正常出队仍允许下载可选封面。
        if ((resume != null && resume.isDeleted()) || (dash != null && dash.isDeleted())) return false;
        return removeRow(id, true);
    }

    public static synchronized void deleteSection(long id) {
        if (currentMp4 != null) currentMp4.cancel(id);
        final boolean dashActive = currentDash != null && currentDash.id == id;
        if (dashActive) currentDash.delete();
        removeRow(id, !dashActive);
    }

    private static boolean removeRow(long id, boolean discardDash) {
        boolean removed = getDownloadDbHelper().getWritableDatabase()
                .delete("download", "id=?", new String[]{String.valueOf(id)}) != 0;
        Mp4Resume.discard(BiliTerminal.context.getCacheDir(), id);
        if (discardDash) DashTrackCheckpoint.discard(BiliTerminal.context.getFilesDir(), id);
        return removed;
    }

    public static synchronized void clear() {
        ArrayList<DownloadSection> items = getAll();
        if (items == null) return;
        for (DownloadSection item : items) deleteSection(item.id);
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

    // AU 缓存入队：同一把锁串行化「查重 + 插入 + 启动」，并在 SQLite 事务中落库，
    // 防止快速连点两个后台任务都查不到旧行而插入重复缓存记录。
    private static final Object AU_AUDIO_LOCK = new Object();

    static final class AuAudioReservation {
        final long existingId;
        final String existingState;
        final boolean inserted;

        AuAudioReservation(long existingId, String existingState, boolean inserted) {
            this.existingId = existingId;
            this.existingState = existingState;
            this.inserted = inserted;
        }
    }

    /** 原子查重并预留 AU 缓存行：已有记录返回最新 id/state，否则在同一事务内插入一行。 */
    static AuAudioReservation reserveAuAudioRow(SQLiteDatabase database, long auid,
                                                 String title, String cover) {
        if (database == null || auid <= 0) return new AuAudioReservation(-1L, "", false);
        synchronized (AU_AUDIO_LOCK) {
            database.beginTransaction();
            try {
                long existingId = -1L;
                String existingState = "";
                Cursor cursor = null;
                try {
                    cursor = database.rawQuery("select id,state from download where aid=? and cid=0"
                                    + " order by id desc limit 1",
                            new String[]{String.valueOf(auid)});
                    if (cursor != null && cursor.moveToFirst()) {
                        existingId = cursor.getLong(0);
                        existingState = cursor.getString(1) == null ? "" : cursor.getString(1);
                    }
                } finally {
                    if (cursor != null) cursor.close();
                }
                if (existingId > 0) {
                    database.setTransactionSuccessful();
                    return new AuAudioReservation(existingId, existingState, false);
                }
                ContentValues values = new ContentValues();
                values.put("type", "video_single");
                values.put("state", "none");
                values.put("aid", auid);
                values.put("cid", 0L);
                values.put("qn", 0);
                values.put("title", title == null ? "" : title);
                values.put("child", "");
                values.put("cover", GlideUtil.url(cover));
                values.put("download_type", "au_audio");
                values.put("audio_url", "");
                long id = database.insertOrThrow("download", null, values);
                database.setTransactionSuccessful();
                return new AuAudioReservation(id, "none", true);
            } finally {
                database.endTransaction();
            }
        }
    }

    /**
     * 缓存 B 站 au 音频条目：与视频「仅音频」共用同一缓存方案
     * （{@code audio.m4a} + cover.png + lyrics.json），完成后可在缓存/听歌模式页导出 MP3。
     *
     * @param title 标题（目录名）
     * @param auid  音频 auid（写库到 aid，cid=0）
     * @param cover 封面地址
     */
    public static void startDownloadAuAudio(final String title, final long auid, final String cover) {
        if (auid <= 0) return;
        CenterThreadPool.run(() -> {
            try {
                SQLiteDatabase database = getDownloadDbHelper().getWritableDatabase();
                synchronized (AU_AUDIO_LOCK) {
                    File cached = DownloadDestination.media(FileUtil.getVideoDownloadPath(), title, null,
                            auid, 0, 0, true, "");
                    boolean cachedDone = new File(cached, "audio.m4a").isFile()
                            && !new File(cached, ".DOWNLOADING").exists();
                    if (cachedDone) {
                        MsgUtil.showMsg("该音频已缓存");
                        return;
                    }
                    AuAudioReservation reservation = reserveAuAudioRow(database, auid, title, cover);
                    if (!reservation.inserted) {
                        if ("error".equals(reservation.existingState)) {
                            // 旧失败记录不再阻断重新缓存：改走重试队列（requeue + 启动/排队）
                            retry(reservation.existingId);
                            return;
                        }
                        if (!started) {
                            // 服务未运行（进程重启/被系统回收）留下的 none/downloading 僵尸行：
                            // 用户再次点缓存时重新入队并启动服务，而不是只提示"已在队列中"
                            retry(reservation.existingId);
                            return;
                        }
                        MsgUtil.showMsg("该音频已在缓存队列中");
                        return;
                    }
                    MsgUtil.showMsg("已加入音频缓存");
                    start(-1);
                }
            } catch (Exception e) {
                MsgUtil.err(e);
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
                if (item == null || item.aid <= 0 || item.invalid) continue;
                boolean auAudio = "audio_only".equals(downloadType) && "audio".equals(item.type)
                        && (item.audioSource == null || item.audioSource.isEmpty()) && item.cid <= 0;
                if (item.cid <= 0 && !auAudio) continue;
                cursor = database.rawQuery("select aid from download where aid=? and cid=?",
                        new String[]{String.valueOf(item.aid), String.valueOf(item.cid)});
                boolean exists = cursor != null && cursor.getCount() > 0;
                if (cursor != null) {
                    cursor.close();
                    cursor = null;
                }
                if (exists) continue;

                File path = DownloadDestination.media(FileUtil.getVideoDownloadPath(), item.title, null,
                        item.aid, item.cid, 0, "audio_only".equals(downloadType), "");
                //本地已有同类型产物：不重复占空间（换清晰度重下请走单条下载）
                if (new File(path, doneName).isFile() && !new File(path, ".DOWNLOADING").exists()) continue;

                database.execSQL(
                        "insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url) values(?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{"video_single", "none", item.aid, item.cid, qn, item.title, "",
                                GlideUtil.url(item.cover), auAudio ? "au_audio" : downloadType, null});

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
                    boolean audio = "audio_only".equals(downloadType);
                    File path = DownloadDestination.media(FileUtil.getVideoDownloadPath(), parent, child,
                            aid, cid, 0, audio, "");
                    if (new File(path, audio ? "audio.m4a" : "video.mp4").isFile()
                            && !new File(path, ".DOWNLOADING").exists()) {
                        skipped++;
                        continue;
                    }
                    database.execSQL(
                            "insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url) values(?,?,?,?,?,?,?,?,?,?)",
                            new Object[]{"video_multi", "none", aid, cid, qn, parent, child,
                                    GlideUtil.url(cover), downloadType, ""});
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
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                context.startForegroundService(new Intent(context, DownloadService.class));
            else
                context.startService(new Intent(context, DownloadService.class));
        } catch (RuntimeException startFailure) {
            started = false;
            firstDown = -1;
            MsgUtil.showMsg("未能启动下载，请进入下载列表重试");
            Logu.w("download", "无法启动下载服务：" + startFailure.getClass().getSimpleName());
        }
    }

}
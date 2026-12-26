package com.RobinNotBad.BiliClient.service;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.api.AudioApi;
import com.RobinNotBad.BiliClient.api.AudioQueueApi;
import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.helper.MediaSessionHelper;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.AudioSong;
import com.RobinNotBad.BiliClient.model.AudioStream;
import com.RobinNotBad.BiliClient.model.DashAudioStream;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.AudioProgressStore;
import com.RobinNotBad.BiliClient.util.AudioTrackPicker;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.KuwoAudioDownloader;
import com.RobinNotBad.BiliClient.util.LyricProvider;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.NetworkCallScope;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.audio.AudioEffectPrefs;
import com.RobinNotBad.BiliClient.util.audio.AudioEqController;
import com.RobinNotBad.BiliClient.util.audio.AudioEqPreset;
import com.RobinNotBad.BiliClient.util.audio.AudioLoudnessController;
import com.RobinNotBad.BiliClient.util.audio.AudioLoudnessPolicy;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * 收藏夹音频播放的独立前台服务。
 *
 * <p>与视频播放完全解耦：本服务自己持有 IjkMediaPlayer（vn=1 纯音频解码）、
 * 自己的 MediaSession、自己的通知与通知渠道，不依赖任何 Activity 存活；
 * 因此可以边放音频边做别的事，也可以与 PlayerActivity 的视频同时出声。
 *
 * <p>按产品要求（真混音）：本服务**不请求音频焦点**，避免抢占视频播放的焦点；
 * 只在耳机拔出（ACTION_AUDIO_BECOMING_NOISY）时暂停，防止突然外放。
 *
 * <p>稳定性与加载速度：
 * <ul>
 *     <li>一首歌的 playurl 会下发多个候选 CDN 地址，逐个重试，单个节点 403 不再直接失败；</li>
 *     <li>解析结果按 cid 缓存 10 分钟，重播/来回切歌不再重复请求；</li>
 *     <li>当前首开始播放后预取下一首地址，切歌时直接命中；</li>
 *     <li>候选全部失败才退回「OkHttp 缓冲到本地再播」兜底。</li>
 * </ul>
 */
public class AudioPlayerService extends Service {

    public static final String ACTION_START = "com.RobinNotBad.BiliClient.action.AUDIO_START";
    public static final String ACTION_TOGGLE = "com.RobinNotBad.BiliClient.action.AUDIO_TOGGLE";
    public static final String ACTION_NEXT = "com.RobinNotBad.BiliClient.action.AUDIO_NEXT";
    public static final String ACTION_PREV = "com.RobinNotBad.BiliClient.action.AUDIO_PREV";
    public static final String ACTION_STOP = "com.RobinNotBad.BiliClient.action.AUDIO_STOP";
    public static final String ACTION_SEEK = "com.RobinNotBad.BiliClient.action.AUDIO_SEEK";
    /** 音质切换：按新偏好重新解析当前曲目，并从 EXTRA_POSITION 处继续播放 */
    public static final String ACTION_RELOAD = "com.RobinNotBad.BiliClient.action.AUDIO_RELOAD";
    /** 定时关闭：只暂停并保留队列（不 stopPlayback），分钟数放在 {@link #EXTRA_SLEEP_MINUTES}，&lt;=0 表示取消 */
    public static final String ACTION_SLEEP_TIMER = "com.RobinNotBad.BiliClient.action.AUDIO_SLEEP_TIMER";
    public static final String EXTRA_SLEEP_MINUTES = "sleep_minutes";
    public static final String EXTRA_POSITION = "position";
    private static final String EXTRA_START_QUEUE = "audio_start_queue_generation";

    private static final String TAG = "audio-diag";
    private static final String CHANNEL_ID = "audio_playback_channel";
    private static final int NOTIFICATION_ID = 1029;    //1027 下载、1028 视频后台播放
    private static final int MAX_CONSECUTIVE_FAILURES = 3;
    private static final long URL_CACHE_TTL_MS = 10 * 60 * 1000L;
    private static final long PREFETCH_TTL_MS = 5 * 60 * 1000L;
    private static final long NOTIFY_INTERVAL_MS = 2000;
    /**
     * 起播看门狗：prepareAsync 之后这么久还没 onPrepared 就主动判这条地址失败、换下一条。
     *
     * <p>真机日志里正常 prepare 中位 284ms、最慢 1453ms，3 秒有 2 倍余量；
     * 而坏节点上 ijk 自己的 onError 不可靠（实测最坏 15.2 秒），不能只依赖它。
     * 6 秒会把"第一条候选卡死"的体感放大成 6 秒以上（实测 7.5s / 9.7s），故收紧到 3 秒。
     */
    private static final long NETWORK_STARTUP_WATCHDOG_MS = 3000;
    // Cold demux/decoder startup for saved media exceeded 3 s on API 19.
    // Give file sources more time without slowing CDN failover or making the wait unbounded.
    private static final long LOCAL_STARTUP_WATCHDOG_MS = 8000;

    /** 音频状态变化回调（UI 线程） */
    public interface Listener {
        void onAudioStateChanged();
    }

    /** 单首的候选地址缓存 */
    private static class CachedUrls {
        final List<String> urls;
        final long time;

        CachedUrls(List<String> urls) {
            this.urls = urls;
            this.time = System.currentTimeMillis();
        }

        boolean valid() {
            return !urls.isEmpty() && System.currentTimeMillis() - time < URL_CACHE_TTL_MS;
        }
    }

    private static AudioPlayerService sInstance;
    /**
     * 当前播放实例：无极调音面板要实时改音量，原实现里播放器只是 prepareAndPlay 的局部变量，
     * 外部拿不到（用户反馈 2026-11-07：听歌页也要能长按调出无极调音）
     */
    private volatile IjkMediaPlayer currentPlayer;
    private volatile float gainPreview = Float.NaN;
    /** 当前播放实例的音频会话 id（onPrepared 时取得；0=未就绪/已释放）。 */
    private volatile int currentAudioSessionId = 0;
    /** 听歌音效控制器：整个服务生命周期复用，切歌/释放时销毁重绑。 */
    private final AudioEqController eqController = new AudioEqController();
    private final AudioLoudnessController loudnessController = new AudioLoudnessController();

    /** 设备音效支持状态（供音效页展示；未知=未尝试，OK=已应用，UNAVAILABLE=设备不支持已降级）。 */
    public static final int SUPPORT_UNKNOWN = 0;
    public static final int SUPPORT_OK = 1;
    public static final int SUPPORT_UNAVAILABLE = -1;
    private static volatile int eqSupportState = SUPPORT_UNKNOWN;
    private static volatile int loudnessSupportState = SUPPORT_UNKNOWN;
    //支持多个 UI 同时监听（全屏页 + 队列页）
    private static final List<Listener> sListeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    /**
     * 续播起点（毫秒）：由 {@link #startQueue} 在服务真正启动前写入，onPrepared 时消费一次。
     * 只能是静态字段——组装队列发生在 startService 之前，那时服务实例还不存在。
     */
    private static volatile int pendingStartMs = 0;
    /**
     * 待补全标题/封面等元信息的 au 单曲 sid：外链进入时只有 sid，先起播占位卡片，
     * 起播后在取流线程里补一次 {@link AudioApi#getSong(long)}，避免点击后等网络才响应。
     */
    private static volatile long pendingMetaSid = 0;
    // Production always resolves the verified CDN URL through the existing proxy. Only
    // the test APK may substitute a loopback fixture after the parser accepted it.
    interface AuProxyFactory {
        DashPlaybackProxy open(String url) throws IOException;
        // Only the installed offline debug fixture receives this callback after native
        // setVolume succeeds, before explicit start. It observes, never substitutes IJK.
        default void gainAppliedBeforeStart(IjkMediaPlayer actual, float appliedGain) {}
        default void staleTrackIgnored(String stage, long fixtureAid) {}
    }
    private static volatile AuProxyFactory auFixtureProxy;
    static void setAuFixtureProxy(AuProxyFactory factory) {
        if (!com.RobinNotBad.BiliClient.BuildConfig.DEBUG) throw new SecurityException("debug fixture only");
        auFixtureProxy = factory;
    }
    private static DashPlaybackProxy openAuProxy(String url) throws IOException {
        AuProxyFactory fixture = com.RobinNotBad.BiliClient.BuildConfig.DEBUG ? auFixtureProxy : null;
        return fixture == null ? DashPlaybackProxy.singleFileStartupRetry(url) : fixture.open(url);
    }

    private static DashPlaybackProxy openKuwoProxy(String url) throws IOException {
        AuProxyFactory fixture = com.RobinNotBad.BiliClient.BuildConfig.DEBUG ? auFixtureProxy : null;
        return fixture == null ? DashPlaybackProxy.kuwoSingleFile(url) : fixture.open(url);
    }


    public static void addListener(Listener listener) {
        if (listener != null && !sListeners.contains(listener)) sListeners.add(listener);
    }

    public static void removeListener(Listener listener) {
        sListeners.remove(listener);
    }

    private volatile IjkMediaPlayer player;
    // Main-thread ownership of the actual claimed native player, not merely the mutable queue snapshot.
    private VideoCard nativeOwnerItem;
    private long nativeOwnerQueueGeneration;
    private int nativeOwnerResolving;
    /** 音频 au 条目（cid=0）的本机回环代理：绕开 IJK wolfSSL 握手失败 */
    private volatile DashPlaybackProxy audioStreamProxy;
    /**
     * 播放器生命周期专用单线程：native stop/release 内部要停解码/消息线程并 join，
     * 低端手表上可能秒级阻塞——此前在服务主线程同步调用是退出/切歌 ANR 的直接来源
     * （视频页已由 PlayerActivity 的 PLAYER_OPS 修复，服务层此前未跟随）。
     * 单线程 FIFO 保证「旧实例 release 完成」先于后续操作，且不占主线程。
     */
    private static final ExecutorService AUDIO_OPS = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "audio-player-ops");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    /** diag 文件写盘专用线程：主线程只 Log.e + 入队，避免切歌路径同步 FileWriter */
    private static final ExecutorService DIAG_OPS = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "audio-diag-writer");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    // Foreground resolution and speculative work have independent latest-only lanes.
    private static final ThreadPoolExecutor RESOLVE_OPS = LatestAudioWork.executor("audio-resolver", 1, 2);
    private static final ThreadPoolExecutor PREFETCH_OPS = LatestAudioWork.executor("audio-prefetch", 1, 2);
    private static final ThreadPoolExecutor PROBE_OPS = LatestAudioWork.executor("audio-cdn-probe", 4, 8);
    private final LatestAudioWork foregroundWork = new LatestAudioWork(RESOLVE_OPS);
    private final LatestAudioWork prefetchWork = new LatestAudioWork(PREFETCH_OPS);
    private long prefetchingCid;

    private MediaSessionHelper mediaSessionHelper;
    private NotificationManager notifyManager;
    private Handler mainHandler;
    private Timer progressTimer;
    /** 播放位置专用后台采样器：每 200ms 刷一次 positionMs，供歌词逐字高亮/进度条平滑使用 */
    private Timer positionSampleTimer;
    /** 位置采样锁：暂停落定位与后台采样写 positionMs 互斥，保证暂停后不被迟到的采样覆盖 */
    private final Object positionSampleLock = new Object();
    /** seek 后给原生解码器的生效保护窗：这段时间内不用可能还是旧值的 getCurrentPosition() 覆盖 positionMs */
    private volatile long positionSampleHoldUntilMs;

    //volatile：三个标志都被后台线程读（全量拉取循环、取流回调、静态访问器），主线程写——
    //非 volatile 时后台可能长时间读到旧值（服务销毁了拉取循环还在跑）
    private volatile boolean prepared, playing, destroyed;
    private volatile AudioAbLoop abLoop = AudioAbLoop.OFF;
    private TimerTask abLoopTick;
    // Main-thread only: buffer stale positions while native seek is taking effect.
    private long abSeekPendingUntil;
    private volatile int seekRevision;
    private volatile int positionMs, durationMs;
    private volatile int resolvingGeneration = 0;
    private int consecutiveFailures = 0;
    /** 队列本页播完、正在等懒加载补页时置位，补到后自动续播 */
    private boolean waitingForMore = false;
    /** 当前这首是否已经尝试过「缓冲到本地再播」兜底 */
    private boolean triedDownload = false;
    /** 起播看门狗（主线程投递，换歌/换线/成功起播时都要撤销） */
    private Runnable startupWatchdog;

    /**
     * 定时关闭的到期时刻（{@link SystemClock#elapsedRealtime()}，0 = 未启用）。
     *
     * <p>静态 + volatile：听歌页与全站悬浮胶囊要在同一进程内读剩余时间，而定时器的宿主必须是服务
     * ——挂在页面上时用户退出听歌页（回桌面继续听）计时就断了。
     * 进程被杀时定时一并失效（无 Alarm 兜底，与项目「不引入 AlarmManager/WorkManager」一致）。
     */
    private static volatile long sleepDeadlineAt = 0;
    private final Runnable sleepRunnable = () -> onSleepTimerFired();

    //候选地址与缓存
    private final List<String> currentUrls = new ArrayList<>();
    /**
     * cid → 候选地址（10 分钟有效）。
     * get 在主线程（起播）与后台（预取）都有，put 全在解析线程：并发容器是必须的，
     * 否则并发写会丢条目。过期条目由读取路径顺手 remove（见 playCurrent / prefetchNext），
     * 不然服务存活期内按 cid 只增不减
     */
    private final Map<Long, CachedUrls> urlCache = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 通知里的 4 个按钮意图 + 点正文回播放页意图：组件、action、requestCode 在服务存活期内都不变，
     * 建一次复用。原先每次 buildNotification() 都新建 5 个 PendingIntent，而进度 tick 每 2 秒跑一次
     */
    private PendingIntent prevPending, togglePending, nextPending, stopPending, contentPending;
    /**
     * 上一次真正 notify 出去的内容快照：暂停时 title/进度/按钮全不变，
     * 没必要每 2 秒重建 Builder 并重发（主线程读写，全部调用点都在主线程）
     */
    private String lastNotificationSnapshot;
    private long prefetchCid = 0;
    private List<String> prefetchUrls = null;
    private long prefetchTime = 0;

    private BroadcastReceiver noisyReceiver;
    private boolean noisyRegistered = false;

    // ==================== 对外静态入口 ====================

    public static boolean isRunning() {
        AudioPlayerService s = sInstance;
        return s != null && !s.destroyed;
    }

    public static boolean isActive() {
        AudioPlayerService s = sInstance;
        return s != null && !s.destroyed && s.prepared;
    }

    public static boolean isResolving() {
        AudioPlayerService s = sInstance;
        return s != null && !s.destroyed && !s.prepared;
    }

    public static boolean isPlaying() {
        AudioPlayerService s = sInstance;
        return s != null && !s.destroyed && s.playing;
    }

    public static int getPositionMs() {
        AudioPlayerService s = sInstance;
        return s != null ? s.positionMs : 0;
    }

    public static int getDurationMs() {
        AudioPlayerService s = sInstance;
        return s != null ? s.durationMs : 0;
    }

    public static VideoCard getCurrentItem() {
        return AudioQueue.get().current();
    }

    public static void startQueue(Context context, List<VideoCard> items, long mediaId,
                                  String order, String folderName) {
        startQueue(context, items, mediaId, order, folderName, 0, 0);
    }

    /**
     * 带续播位置的启动：{@code startIndex} 指向当前列表里的哪一首，{@code startPositionMs} 是
     * 上次听到的毫秒位置（0 表示从头）。定位不到时调用方传 0，不会错 seek 到别的歌。
     */
    public static void startQueue(Context context, List<VideoCard> items, long mediaId,
                                  String order, String folderName,
                                  int startIndex, int startPositionMs) {
        startQueueInternal(context, items, mediaId, order, folderName,
                startIndex, startPositionMs, 0);
    }

    private static void startQueueInternal(Context context, List<VideoCard> items, long mediaId,
                                           String order, String folderName,
                                           int startIndex, int startPositionMs, long metaSid) {
        AudioQueue queue = AudioQueue.get();
        queue.setQueue(items, mediaId, order, folderName);
        queue.setIndex(startIndex);
        pendingStartMs = Math.max(0, startPositionMs);
        pendingMetaSid = metaSid;
        sendAction(context, ACTION_START);
    }

    /**
     * 单曲 au 入口（外链 / au 链接）：起一个只有这一首的队列，与「听全部」共用同一套播放器。
     *
     * <p>{@code mediaId=-1} 表示没有收藏夹分页可懒加载，也不会写「听全部」的续播记录；
     * 点击时只有 sid，先用占位标题立即起播，再异步补全标题/封面/UP 主。
     */
    public static void startSingleAudio(Context context, long sid) {
        if (context == null || sid <= 0) return;
        VideoCard card = new VideoCard();
        card.aid = sid;
        card.type = "audio";
        card.title = "音频 au" + sid;
        startSingleAudioInternal(context, card, sid);
    }

    /** 列表里已有完整音频卡片时直接复用，省去一次 getSong 请求与占位标题闪烁 */
    public static void startSingleAudio(Context context, VideoCard card) {
        if (context == null || card == null || !"audio".equals(card.type) || card.aid <= 0) return;
        VideoCard copy = new VideoCard();
        copy.aid = card.aid;
        copy.type = "audio";
        copy.title = card.title;
        copy.upName = card.upName;
        copy.cover = card.cover;
        copy.duration = card.duration;
        copy.upMid = card.upMid;
        // 第三方音源字段必须一起带过去，否则单曲队列里解析不到酷我音源/音质
        copy.audioSource = card.audioSource;
        copy.audioQualities = card.audioQualities;
        copy.localPath = card.localPath;
        startSingleAudioInternal(context, copy, 0);
    }

    private static void startSingleAudioInternal(Context context, VideoCard card, long metaSid) {
        AudioQueue.get().setSingleAudio(card, SharedPreferencesUtil.getInt(AudioQueue.KEY_SINGLE_AUDIO_PLAY_MODE, 0));
        pendingStartMs = 0;
        pendingMetaSid = metaSid;
        sendAction(context, ACTION_START);
    }

    public static void playIndex(Context context, int index) {
        AudioQueue.get().setIndex(index);
        //手动点队列里的另一首：不能把上次「听全部」留下的续播位置用到这首上
        pendingStartMs = 0;
        sendAction(context, ACTION_START);
    }

    public static void toggle(Context context) {
        sendAction(context, ACTION_TOGGLE);
    }

    public static void next(Context context) {
        sendAction(context, ACTION_NEXT);
    }

    public static void previous(Context context) {
        sendAction(context, ACTION_PREV);
    }

    /**
     * 无极调音：把软件增益立刻套到当前播放实例（面板拖动时调用）。
     * 下一次 onPrepared 仍会按偏好重新套一遍，所以换歌不会丢。
     */
    public static void setGain(Context context, float gain) {
        AudioPlayerService s = sInstance;
        if (s == null) return;
        float g = Math.max(0f, Math.min(1f, gain));
        s.gainPreview = g;
        IjkMediaPlayer p = s.currentPlayer;
        if (p == null) return;
        try {
            p.setVolume(g, g);
        } catch (Throwable t) {
            Logu.e(TAG, "套用音量增益失败: " + t);
        }
    }

    /** The shared gain dialog persists before dismissing, so subsequent starts use saved gain. */
    public static void clearGainPreview() {
        AudioPlayerService s = sInstance;
        if (s != null) s.gainPreview = Float.NaN;
    }

    public static int getEqSupportState() {
        return eqSupportState;
    }

    public static int getLoudnessSupportState() {
        return loudnessSupportState;
    }

    /**
     * 音效设置变更后立刻套到当前播放实例（音效页点击时调用）。
     * 解析中/无播放器时不操作：下一次 onPrepared 会按最新偏好自动套用；
     * 设备不支持时控制器内部安全降级并更新支持状态，不影响播放。
     */
    public static void refreshAudioEffects() {
        AudioPlayerService s = sInstance;
        if (s == null || s.destroyed || s.mainHandler == null) return;
        s.mainHandler.post(() -> {
            if (s.destroyed) return;
            IjkMediaPlayer mp = s.player;
            if (mp == null) return;
            int sessionId = s.currentAudioSessionId;
            if (sessionId <= 0) {
                try {
                    sessionId = mp.getAudioSessionId();
                    s.currentAudioSessionId = sessionId;
                } catch (Throwable ignored) {
                }
            }
            if (sessionId > 0) s.applyAudioEffects(sessionId);
        });
    }

    /**
     * 音乐倍速：把倍速写偏好并立刻套到当前播放实例（面板选择时调用）。
     * 下一次 onPrepared 会按偏好重套，所以换歌不会丢。
     *
     * <p>范围夹在 0.25~3.0，与视频播放器 speed_values 口径一致；ijk 的 setSpeed 是
     * 实例级属性，必须套到 currentPlayer 而非早已 release 的旧实例。
     */
    public static void setSpeed(Context context, float speed) {
        float s = clampSpeed(speed);
        SharedPreferencesUtil.putFloat(SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED, s);
        AudioPlayerService svc = sInstance;
        if (svc == null) return;
        applySpeedTo(svc.currentPlayer, s);
    }

    /**
     * 读取当前倍速偏好（默认 1.0），供播放页展示与 onPrepared 套用。
     *
     * <p>历史越界值（外部注入/旧版本写入的 5.0 等）必须在这里就夹取：否则按钮显示 5.00x、
     * 对话框高亮 3.0 档、实际播放 5.0，三处口径分裂。读到越界值时顺手回写夹取后的值，
     * 一次性把脏数据纠正过来；正常值不写盘。
     */
    public static float getSpeed() {
        float raw = SharedPreferencesUtil.getFloat(SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED, 1f);
        float safe = clampSpeed(raw);
        if (Float.compare(raw, safe) != 0) {
            SharedPreferencesUtil.putFloat(SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED, safe);
        }
        return safe;
    }

    /** 倍速夹取到 0.25~3.0，越界值收敛到边界；NaN 按 1.0 处理 */
    public static float clampSpeed(float speed) {
        if (Float.isNaN(speed)) return 1.0f;
        return Math.max(0.25f, Math.min(3.0f, speed));
    }

    /** 倍速面板常用档位（音频播放页口径），与视频播放器档位一致。 */
    public static final float[] SPEED_PRESETS = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f};

    /**
     * 构造倍速面板档位：历史偏好若落在常用档之外（如 0.5/2.5/3.0），把当前值作为一项
     * 按升序插入，避免单选高亮落在别的档、而倍速按钮却显示当前值——两者对不上。
     * 精确命中常用档时仍返回固定 5 档，正常操作路径不受影响。
     */
    public static float[] speedValuesWithCurrent(float cur) {
        float safe = clampSpeed(cur);
        for (float preset : SPEED_PRESETS) {
            if (Math.abs(preset - safe) < 0.01f) return SPEED_PRESETS.clone();
        }
        float[] values = new float[SPEED_PRESETS.length + 1];
        int at = 0;
        boolean inserted = false;
        for (float preset : SPEED_PRESETS) {
            if (!inserted && safe < preset) {
                values[at++] = safe;
                inserted = true;
            }
            values[at++] = preset;
        }
        if (!inserted) values[at] = safe;
        return values;
    }

    /** 当前倍速在给定档位数组中的下标（供单选高亮），找不到时回落到 0。 */
    public static int speedCheckedIndex(float[] values, float cur) {
        float safe = clampSpeed(cur); //与 speedValuesWithCurrent 同一口径，超界历史值也能命中插入档
        for (int i = 0; i < values.length; i++) {
            if (Math.abs(values[i] - safe) < 0.01f) return i;
        }
        return 0;
    }

    private static void applySpeedTo(IjkMediaPlayer player, float speed) {
        if (player == null) return;
        try {
            player.setSpeed(speed);
        } catch (Throwable t) {
            Logu.e(TAG, "设置倍速失败: " + t);
        }
    }

    public static void seekTo(Context context, int positionMs) {
        Intent intent = new Intent(context, AudioPlayerService.class)
                .setAction(ACTION_SEEK)
                .putExtra(EXTRA_POSITION, positionMs);
        startCompat(context, intent);
    }

    /**
     * 重新解析当前曲目（例如播放器里切换了酷我音质），解析成功后从 {@code positionMs}
     * 继续播；服务未运行或没有当前曲目时忽略。
     */
    public static void reloadCurrent(Context context, int positionMs) {
        if (context == null || sInstance == null) return;
        Intent intent = new Intent(context, AudioPlayerService.class)
                .setAction(ACTION_RELOAD)
                .putExtra(EXTRA_POSITION, Math.max(0, positionMs));
        startCompat(context, intent);
    }

    /** Local round-page seek owner. Capture at actual tracking start, never across track/player changes. */
    public static final class RoundPlaybackOwner {
        private final AudioPlayerService service;
        private final IjkMediaPlayer nativePlayer;
        private final int resolving;
        private final int revision;
        private final long queueGeneration;
        private final VideoCard item;

        private RoundPlaybackOwner(AudioPlayerService service) {
            this.service = service;
            nativePlayer = service.player;
            resolving = service.resolvingGeneration;
            revision = service.seekRevision;
            AudioQueue queue = AudioQueue.get();
            synchronized (queue) {
                queueGeneration = queue.generation();
                item = queue.current();
            }
        }

        public boolean sameTrack(RoundPlaybackOwner other) {
            return other != null && service == other.service && resolving == other.resolving
                    && queueGeneration == other.queueGeneration && item == other.item;
        }
    }

    public static RoundPlaybackOwner currentRoundPlaybackOwner() {
        AudioPlayerService service = sInstance;
        return service == null || service.destroyed ? null : new RoundPlaybackOwner(service);
    }

    private static boolean ownsRoundSeek(RoundPlaybackOwner owner) {
        AudioPlayerService service = sInstance;
        return android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
                && owner != null && service != null && service == owner.service && !service.destroyed
                && service.prepared && service.player != null && service.player == owner.nativePlayer
                && service.resolvingGeneration == owner.resolving && service.seekRevision == owner.revision
                && service.nativeOwnerItem == owner.item && service.nativeOwnerQueueGeneration == owner.queueGeneration
                && service.nativeOwnerResolving == owner.resolving
                && ownsTrack(owner.queueGeneration, owner.item);
    }

    /** Capture at real DOWN, before a ScrollView can defer the SeekBar's tracking callback. */
    public static RoundPlaybackOwner beginRoundSeek() {
        RoundPlaybackOwner owner=currentRoundPlaybackOwner();
        return ownsRoundSeek(owner) ? owner : null;
    }

    /** Returns true only after the same current native seek accepted. Square/other routes retain their Intent. */
    public static boolean seekFromRoundPage(RoundPlaybackOwner owner, int positionMs) {
        return ownsRoundSeek(owner) && owner.service.seekInternal(positionMs);
    }

    public static int getAbStartMs() {
        AudioPlayerService service = sInstance;
        return service == null ? -1 : service.abLoop.start;
    }

    public static int getAbEndMs() {
        AudioPlayerService service = sInstance;
        return service == null ? -1 : service.abLoop.end;
    }

    /** Called by the local playback UI, not an exported Intent or notification action. */
    public static void cycleAbLoop() {
        AudioPlayerService service = sInstance;
        if (service != null) service.mainHandler.post(() -> {
            if (service.destroyed) return;
            service.cycleAbLoopInternal();
        });
    }

    public static void cancelAbLoop() {
        AudioPlayerService service = sInstance;
        if (service != null) service.mainHandler.post(() -> {
            if (service.destroyed) return;
            service.clearAbLoop();
            service.notifyState();
        });
    }

    public static void stopService(Context context) {
        sendAction(context, ACTION_STOP);
    }

    /**
     * 设置定时关闭：{@code minutes <= 0} 取消。
     *
     * <p>到点只做「暂停」：不调 {@link #stopPlayback()}，因为后者会先
     * {@code AudioQueue.clear()} 再落盘，用户的队列和「上次听到哪」会一起丢。
     */
    public static void setSleepTimer(Context context, int minutes) {
        startCompat(context, new Intent(context, AudioPlayerService.class)
                .setAction(ACTION_SLEEP_TIMER)
                .putExtra(EXTRA_SLEEP_MINUTES, minutes));
    }

    /** 距离定时关闭还剩多少毫秒；0 表示未启用。同进程可直接读（服务未起来时返回 0） */
    public static long getSleepRemainingMs() {
        long deadline = sleepDeadlineAt;
        if (deadline <= 0) return 0;
        long left = deadline - SystemClock.elapsedRealtime();
        return left > 0 ? left : 0;
    }

    private static void sendAction(Context context, String action) {
        Intent intent = new Intent(context, AudioPlayerService.class).setAction(action);
        if (ACTION_START.equals(action)) intent.putExtra(EXTRA_START_QUEUE, AudioQueue.get().generation());
        startCompat(context, intent);
    }

    private static void startCompat(Context context, Intent intent) {
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (Throwable t) {
            Logu.e("audio-service", "启动音频服务失败: " + t);
        }
    }

    // ==================== 生命周期 ====================

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        mainHandler = new Handler(Looper.getMainLooper());
        notifyManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "音频播放",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            notifyManager.createNotificationChannel(channel);
        }
        initNotificationIntents();
        try {
            startForeground(NOTIFICATION_ID, buildNotification());
            //刚发出去的就是最新内容：进度 tick 第一次比较时才不会白重建一次
            lastNotificationSnapshot = notificationSnapshot();
        } catch (Throwable t) {
            Logu.e("audio-service", "startForeground 失败: " + t);
        }
        registerNoisyReceiver();
        initMediaSession();
        //前台通知先启动；缓存清理在专用磁盘线程，连开服务时只排一份。
        if (!fastLoadEnabled()) AudioCacheProxy.cleanWhenDisabled(this);
        diag("service onCreate 快速加载=" + fastLoadEnabled());
    }

    @SuppressLint("UnspecifiedImmutableFlag")
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(NOTIFICATION_ID, buildNotification());
            //与 onCreate 同口径：刚发出去的内容视为最新，避免下一次 tick 白重建
            lastNotificationSnapshot = notificationSnapshot();
        } catch (Throwable ignored) {
        }

        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            stopPlayback();
            return START_NOT_STICKY;
        }
        //定时关闭必须排在「player==null 就收摊」之前：否则解析中/暂停态点定时会被吞掉
        if (ACTION_SLEEP_TIMER.equals(action)) {
            applySleepTimer(intent.getIntExtra(EXTRA_SLEEP_MINUTES, 0));
            startProgressTimer();
            return START_NOT_STICKY;
        }
        //音质切换重载：要在「player==null 就收摊」之前，解析中切音质也不能被吞掉
        if (ACTION_RELOAD.equals(action)) {
            reloadCurrentInternal(intent.getIntExtra(EXTRA_POSITION, 0));
            startProgressTimer();
            return START_NOT_STICKY;
        }
        if (action == null) {
            startProgressTimer();
            return START_NOT_STICKY;
        }

        //除 START 外，没有播放器时：解析中要忽略控制动作（不能 stopSelf，否则会打断正在解析的播放）；
        //只有队列也为空（真正没有播放任务）时才收摊，避免挂空通知
        if (!ACTION_START.equals(action) && player == null) {
            if (AudioQueue.get().current() != null) {
                MsgUtil.showMsg("正在加载音源，请稍候");
                startProgressTimer();
                return START_NOT_STICKY;
            }
            stopSelf();
            return START_NOT_STICKY;
        }

        switch (action) {
            case ACTION_START:
                // An earlier queued start intent must not start the replacement queue.
                if (intent.getLongExtra(EXTRA_START_QUEUE, AudioQueue.get().generation()) != AudioQueue.get().generation())
                    break;
                // Switching from a folder to an individual AU must not leave the old
                // track playing beneath the new title while the AU stream is resolving.
                if (AudioQueue.get().isStandaloneAudio()) releasePlayer();
                playCurrent(0);
                break;
            case ACTION_TOGGLE:
                toggleInternal();
                break;
            case ACTION_NEXT:
                nextInternal(true);
                break;
            case ACTION_PREV:
                previousInternal();
                break;
            case ACTION_SEEK:
                seekInternal(intent.getIntExtra(EXTRA_POSITION, 0));
                break;
            default:
                break;
        }

        startProgressTimer();
        return START_NOT_STICKY;
    }

    /**
     * 用户在最近任务里划掉应用 = 明确的「退出」意图。之前前台服务继续存活，
     * 重开应用后顶部悬浮胶囊按 {@code isRunning()} 又出现，且应用内没有任何关闭入口。
     * 这里选择停止播放并收摊（与「清理后台」的预期一致）；想继续后台听歌请用通知栏控制，别划卡片。
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        Logu.i(TAG, "onTaskRemoved: 用户清理后台，停止播放");
        try {
            stopPlayback();
        } catch (Throwable t) {
            Logu.e(TAG, "onTaskRemoved 停止失败: " + t);
        }
    }

    @Override
    public void onDestroy() {
        //先落盘再销毁：此刻 positionMs 还是最后一次轮询到的有效值
        persistProgressNow();
        destroyed = true;
        cancelTrackWork();
        //定时关闭随服务一起结束：留着 deadline 会让下次进页面显示一个永远不会触发的倒计时
        if (mainHandler != null) mainHandler.removeCallbacks(sleepRunnable);
        sleepDeadlineAt = 0;
        stopProgressTimer();
        releasePlayer();
        unregisterNoisyReceiver();
        if (mediaSessionHelper != null) {
            mediaSessionHelper.release();
            mediaSessionHelper = null;
        }
        if (sInstance == this) sInstance = null;
        sListeners.clear();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ==================== 播放主流程 ====================

    /**
     * 多P 稿件：把除当前分P 之外的其它分P 插到当前项之后。
     *
     * <p>队列条目来自收藏夹接口，只带**第一P**的 cid，所以此前听歌模式对多P 视频
     * 永远只播 P1、其余分P 根本没有进过队列。这里按 aid 拉一次分P 列表补全；
     * 每个稿件只拉一次（{@link AudioQueue#markExpanded}），重播不会重复插入。
     *
     * <p>异步执行且失败只记日志：分P 列表拉不到时退化成"只播 P1"，不影响当前播放。
     */
    private void expandMultiPartIfNeeded(final VideoCard item) {
        if (item == null || item.aid <= 0 || item.cid <= 0) return;
        final AudioQueue queue = AudioQueue.get();
        final long owner = queue.generation();
        if (!queue.markExpanded(item.aid)) return;
        new Thread(() -> {
            try {
                java.util.List<PlayerApi.PageInfo> pages = PlayerApi.getPageList(item.aid);
                if (pages == null || pages.size() <= 1) {
                    //留一条日志：分P 列表只拿到 0/1 条时（合集不是分P、接口受限）也能从日志看出来
                    diag("多P 展开 aid=" + item.aid + " 分P=" + (pages == null ? -1 : pages.size()) + "（无需展开）");
                    return;
                }
                java.util.List<VideoCard> parts = new java.util.ArrayList<>();
                for (PlayerApi.PageInfo page : pages) {
                    if (page.cid == item.cid) continue;
                    VideoCard card = new VideoCard();
                    card.aid = item.aid;
                    card.bvid = item.bvid;
                    card.cid = page.cid;
                    card.upName = item.upName;
                    card.cover = item.cover;
                    card.title = item.title + " · P" + page.page
                            + (page.part == null || page.part.isEmpty() ? "" : " " + page.part);
                    parts.add(card);
                }
                int added;
                synchronized (queue) {
                    if (destroyed || queue.generation() != owner) return;
                    if (queue.current() != item) { queue.unmarkExpanded(item.aid); return; }
                    added = queue.insertAfterCurrent(parts);
                }
                diag("多P 展开 aid=" + item.aid + " 分P=" + pages.size() + " 插入=" + added);
            } catch (Exception e) {
                //失败就撤销标记：否则这个稿件在本次队列里永远不再尝试展开
                synchronized (queue) {
                    if (!destroyed && queue.generation() == owner) queue.unmarkExpanded(item.aid);
                }
                diag("多P 展开失败 aid=" + item.aid + " : " + errorCategory(e));
            }
        }).start();
    }

    private static boolean ownsTrack(long queueGeneration, VideoCard item) {
        AudioQueue queue = AudioQueue.get();
        synchronized (queue) {
            return item != null && queue.generation() == queueGeneration && queue.current() == item;
        }
    }

    /** Queue replacement happens before the service receives ACTION_START. The resolving
     *  generation alone does not reject a result in that interval. Check both owners. */
    private boolean acceptResolvedTrack(NetworkCallScope scope, int generation, long queueGeneration,
                                        VideoCard item, String stage) {
        if (destroyed || scope.isCancelled() || generation != resolvingGeneration) return false;
        if (ownsTrack(queueGeneration, item)) return true;
        if (com.RobinNotBad.BiliClient.BuildConfig.DEBUG) {
            AuProxyFactory witness = auFixtureProxy;
            if (witness != null) witness.staleTrackIgnored(stage, item.aid);
        }
        return false;
    }

    /** 音质切换：记下要续播的位置，重新走一遍取流/准备流程（同一首重载不清用户的 A-B 复读） */
    private void reloadCurrentInternal(int positionMs) {
        if (AudioQueue.get().current() == null) return;
        pendingReloadSeekMs = Math.max(0, positionMs);
        diag("音质切换重载，从 " + pendingReloadSeekMs + "ms 继续");
        playCurrent(0, false);
    }

    /** 供 RequestControl 复用：同时绑定当前线程 NetworkCallScope（OkHttp Call 已由 scopedCall 注册）。 */
    private static KuwoAudioDownloader.CancelCheck scopeControl(final NetworkCallScope scope) {
        return new KuwoAudioDownloader.CancelCheck() {
            @Override public boolean isCancelled() {
                return scope.isCancelled() || Thread.currentThread().isInterrupted();
            }
            @Override public void attach(okhttp3.Call call) {
                if (scope.isCancelled()) call.cancel();
            }
        };
    }

    private static List<String> kuwoPlainKeysOf(VideoCard item) {
        List<String> plainKeys = new ArrayList<>();
        if (item == null) return plainKeys;
        List<String> qualityKeys = KuwoApi.orderQualityKeys(
                KuwoApi.availableQualityKeys(item.audioQualities),
                KuwoApi.preferredQualityKey(item.audioQualities));
        for (String key : qualityKeys) {
            if (!KuwoApi.isEncryptedQualityKey(key) && !plainKeys.contains(key)) plainKeys.add(key);
        }
        return plainKeys;
    }

    private int kuwoPlainFallbackGeneration = -1;

    /**
     * 解密后的临时本地文件起播失败/超时：作者承诺回退明文档，不能在 bad cache/ekey 错误时直接跳下一首。
     * 每个 resolvingGeneration 最多自动回落一次；若后台已杀或切歌则拒绝执行。仅主线程调用。
     */
    private boolean fallbackKuwoLocalToPlain(final VideoCard item, long owner, final int generation,
                                             boolean local, final String failMessage) {
        if (!local || item == null || !"audio".equals(item.type) || !"kuwo".equals(item.audioSource)) return false;
        if (item.localPath != null && !item.localPath.isEmpty()) return false; // 用户已下载文件不是临时解密缓存
        if (kuwoPlainFallbackGeneration == generation) return false;
        if (destroyed || generation != resolvingGeneration || !ownsTrack(owner, item)) return false;
        final List<String> plainKeys = kuwoPlainKeysOf(item);
        if (plainKeys.isEmpty()) return false;
        final int targetPos = reloadSeekMs >= 0 ? reloadSeekMs : Math.max(0, positionMs);
        kuwoPlainFallbackGeneration = generation;
        diag("酷我本地解密文件播放失败，回退明文档: " + failMessage);
        MsgUtil.showMsg("无损解密播放失败，切换明文档");
        // 异步解析明文档可能要数秒：立刻释放失败的本地实例、取消旧看门狗并轮换 resolvingGeneration。
        // 否则这段窗口内旧实例迟到的 onPrepared/onCompletion/onError/旧看门狗仍能通过守卫去 start
        // 旧文件或推进/跳过队列；返回时已确定的 targetPos 由新明文实例 onPrepared 恢复（A-B 与调音也保留）。
        releasePlayer();
        cancelTrackWork();
        final int fallbackGeneration = resolvingGeneration;
        foregroundWork.submit(scope -> NetWorkUtil.withCallScope(scope, () -> {
            try {
                List<String> plainUrls = KuwoApi.resolvePlayUrls(item.aid, plainKeys, scopeControl(scope));
                if (scope.isCancelled() || fallbackGeneration != resolvingGeneration) return;
                mainHandler.post(() -> {
                    if (destroyed || scope.isCancelled() || fallbackGeneration != resolvingGeneration
                            || !ownsTrack(owner, item)) return;
                    currentUrls.clear();
                    currentUrls.addAll(plainUrls);
                    reloadSeekMs = targetPos;
                    prepareAndPlay(currentUrls, item, false, 0);
                });
            } catch (Exception e) {
                if (scope.isCancelled() || fallbackGeneration != resolvingGeneration) return;
                mainHandler.post(() -> {
                    if (destroyed || scope.isCancelled() || fallbackGeneration != resolvingGeneration
                            || !ownsTrack(owner, item)) return;
                    skipAfterFailure(0, failMessage);
                });
            }
        }));
        return true;
    }

    /** 内部 seek 与位置采样互斥，并开启 hold 窗口防止迟到旧采样覆盖目标位置。 */
    private void seekAndHoldPosition(tv.danmaku.ijk.media.player.IMediaPlayer mp, int targetMs) {
        int safe = Math.max(0, targetMs);
        synchronized (positionSampleLock) {
            mp.seekTo(safe);
            positionMs = safe;
            positionSampleHoldUntilMs = SystemClock.uptimeMillis() + 400L;
        }
    }

    private void playCurrent(int skipped) {
        playCurrent(skipped, true);
    }

    private void playCurrent(int skipped, boolean resetAbLoop) {
        if (resetAbLoop) clearAbLoop();
        final AudioQueue queue = AudioQueue.get();
        waitingForMore = false;
        final long queueGeneration = queue.generation();
        //播放模式在每次换歌时从存档同步一次：设置页/播放页改完立即生效，无需重启服务
        queue.setPlayMode(SharedPreferencesUtil.getInt(queue.playModePreference(), AudioQueue.MODE_LIST_LOOP));
        final VideoCard item = queue.current();
        if (item == null) {
            diag("playCurrent: 队列为空，停止");
            stopPlayback();
            return;
        }
        if (!ownsTrack(queueGeneration, item)) return;
        diag("playCurrent: " + item.title + " aid=" + item.aid + " cid=" + item.cid
                + " index=" + queue.getIndex() + "/" + queue.size());

        //换歌必须清掉 seek 恢复状态：否则上一首拖动的目标位置会被用到新歌上
        resumeAfterSeekMs = -1;
        reloadSeekMs = pendingReloadSeekMs;
        pendingReloadSeekMs = -1;
        seekRecoverCount = 0;
        seekGraceUntil = 0L;

        //多P 展开挪到 onPrepared 之后（见 prepareAndPlay）：它要发一次 x/player/pagelist，
        //和起播首包是同一个网络，弱网下并发会把起播拖慢几十到几百毫秒。

        triedDownload = false;
        kuwoPlainFallbackGeneration = -1;
        currentUrls.clear();
        cancelTrackWork();
        final int generation = resolvingGeneration;

        //0) 本地文件条目（1.3.3 反馈：缓存的音频用听歌模式听，不利用可惜）：
        //直读下载目录里的 media 文件，不走取流/URL缓存/缓存代理（cid=0 时它们天然旁路），
        //local=true 跳过网络超时与请求头选项。多P展开/预取对 aid=0 的条目本来就有守卫
        if (item.localPath != null && !item.localPath.isEmpty()
                && new java.io.File(item.localPath).exists()) {
            diag("本地直读 " + item.localPath);
            currentUrls.add(item.localPath);
            prepareAndPlay(currentUrls, item, true, 0);
            return;
        }

        //0.5) 听歌模式音频：B 站 au（aid=auid）与酷我音源（audioSource=kuwo，aid=rid）共用同一套队列/后台服务
        if ("audio".equals(item.type)) {
            final boolean kuwo = "kuwo".equals(item.audioSource);
            foregroundWork.submit(scope -> NetWorkUtil.withCallScope(scope, () -> {
                try {
                    final List<String> urls = new ArrayList<>();
                    boolean localPlayback = false;
                    String trackKind;
                    if (kuwo) {
                        // 酷我：默认 320K MP3；用户手动选过音质则优先所选档，本曲没有该档则回落默认
                        final KuwoAudioDownloader.CancelCheck cancelControl = scopeControl(scope);
                        List<String> qualityKeys = KuwoApi.orderQualityKeys(
                                KuwoApi.availableQualityKeys(item.audioQualities),
                                KuwoApi.preferredQualityKey(item.audioQualities));
                        String firstKey = qualityKeys.isEmpty() ? "" : qualityKeys.get(0);
                        if (KuwoApi.isEncryptedQualityKey(firstKey)) {
                            // 加密无损（mflac/mgg）：先下载并解密到 cacheDir，再用本地文件播放；
                            // 解密/下载失败时回退到明文档位（不会让整首播不了）
                            try {
                                File decrypted = KuwoAudioDownloader.resolvePlaybackFile(
                                        getApplicationContext(), item.aid, firstKey, cancelControl);
                                if (scope.isCancelled()) return;
                                urls.add(decrypted.getAbsolutePath());
                                localPlayback = true;
                                trackKind = "酷我解密(" + firstKey + ")";
                                diag("酷我加密音质解密完成 " + firstKey + " size=" + decrypted.length());
                            } catch (Exception encError) {
                                if (cancelControl.isCancelled()) return;
                                diag("酷我加密音质失败，回退明文: " + errorCategory(encError));
                                urls.addAll(KuwoApi.resolvePlayUrls(item.aid, kuwoPlainKeysOf(item), cancelControl));
                                trackKind = "酷我";
                            }
                        } else {
                            // 明文：最多两条候选，首条失败由候选地址机制自动切换
                            urls.addAll(KuwoApi.resolvePlayUrls(item.aid, qualityKeys, cancelControl));
                            trackKind = "酷我";
                        }
                    } else {
                        AudioStream stream;
                        try {
                            stream = AudioApi.getStream(item.aid);
                        } catch (Exception webError) {
                            stream = AudioApi.getStream(item.aid, AudioApi.QUALITY_HIGH);
                        }
                        if (scope.isCancelled()) return;
                        if (stream != null && stream.cdns != null) urls.addAll(stream.cdns);
                        trackKind = "音频";
                    }
                    if (scope.isCancelled()) return;
                    if (urls.isEmpty()) throw new IllegalStateException("没有可用的音频地址");
                    final String tag = kuwo ? "kuwo-success" : "au-success";
                    final boolean useLocalFile = localPlayback;
                    diag(trackKind + "解析成功 " + (kuwo ? "rid=" : "sid=") + item.aid + " 候选=" + urls.size());
                    mainHandler.post(() -> {
                        if (!acceptResolvedTrack(scope, generation, queueGeneration, item, tag)) return;
                        currentUrls.clear();
                        currentUrls.addAll(urls);
                        prepareAndPlay(currentUrls, item, useLocalFile, 0);
                    });
                    //外链单曲只有 sid：起播已投递，同线程补一次歌曲信息，不阻塞起播（酷我卡片自带元信息，不需要补）
                    if (!kuwo && pendingMetaSid == item.aid && queue.generation() == queueGeneration) {
                        applySingleAudioMetadata(item.aid, scope, generation, queueGeneration);
                    }
                } catch (Exception e) {
                    if (scope.isCancelled()) return;
                    diag((kuwo ? "酷我解析失败 " : "音频解析失败 ") + item.title
                            + (kuwo ? " rid=" : " sid=") + item.aid + " : " + errorCategory(e));
                    mainHandler.post(() -> {
                        if (!acceptResolvedTrack(scope, generation, queueGeneration, item,
                                kuwo ? "kuwo-failure" : "au-failure")) return;
                        skipAfterFailure(skipped, "无法获取音乐音源");
                    });
                }
            }));
            return;
        }

        //1) 命中预取（下一首已经解析好，切歌秒开）
        if (prefetchUrls != null && prefetchCid == item.cid
                && System.currentTimeMillis() - prefetchTime < PREFETCH_TTL_MS) {
            diag("使用预取地址 cid=" + item.cid + " 候选=" + prefetchUrls.size());
            currentUrls.addAll(prefetchUrls);
            prefetchUrls = null;
            prefetchCid = 0;
            prepareAndPlay(currentUrls, item, false, 0);
            return;
        }

        //2) 命中 URL 缓存（10 分钟内重播不再请求 playurl）
        CachedUrls cached = urlCache.get(item.cid);
        if (cached != null && cached.valid()) {
            diag("命中URL缓存 cid=" + item.cid + " 候选=" + cached.urls.size());
            currentUrls.addAll(cached.urls);
            prepareAndPlay(currentUrls, item, false, 0);
            return;
        }
        //过期条目读时绕过就顺手摘掉：否则服务存活期内按 cid 单调累积
        if (cached != null) urlCache.remove(item.cid);

        //3) 重新解析
        foregroundWork.submit(scope -> NetWorkUtil.withCallScope(scope, () -> {
            try {
                if (item.cid <= 0) throw new IllegalStateException("缺少 cid");
                PlayerData data = new PlayerData(PlayerData.TYPE_VIDEO);
                data.aid = item.aid;
                data.cid = item.cid;
                data.title = item.title;
                data.bvid = item.bvid != null ? item.bvid : "";
                data.qn = 16;
                long startAt = System.currentTimeMillis();
                PlayerApi.getVideoDash(data, 16);
                if (scope.isCancelled()) return;
                DashAudioStream track = AudioTrackPicker.pick(data.dashData);
                if (track == null) throw new IllegalStateException("没有可用的音频流");

                List<String> urls = new ArrayList<>(data.audioUrls);
                if (urls.isEmpty() && track.baseUrl != null) urls.add(track.baseUrl);
                if (urls.isEmpty()) throw new IllegalStateException("没有可用的音频地址");

                long cost = System.currentTimeMillis() - startAt;
                //拿到地址后先按"上次成功的 CDN 优先 + 快速探活"重排，避免 ijk 在坏节点上等满超时
                List<String> ordered = healthOrder(urls);
                if (scope.isCancelled()) return;
                diag("解析成功 cid=" + item.cid + " id=" + track.id
                        + " 候选=" + urls.size() + " 首选=" + safeLogHost(ordered.get(0))
                        + " 解析耗时=" + cost + "ms");
                mainHandler.post(() -> {
                    if (!acceptResolvedTrack(scope, generation, queueGeneration, item, "video-success")) return;
                    urlCache.put(item.cid, new CachedUrls(ordered));
                    currentUrls.clear();
                    currentUrls.addAll(ordered);
                    prepareAndPlay(currentUrls, item, false, 0);
                });
            } catch (Exception e) {
                if (scope.isCancelled()) return;
                diag("解析失败 " + item.title + " aid=" + item.aid + " cid=" + item.cid + " : " + errorCategory(e));
                mainHandler.post(() -> {
                    if (!acceptResolvedTrack(scope, generation, queueGeneration, item, "video-failure")) return;
                    skipAfterFailure(skipped, "无法获取音源");
                });
            }
        }));
    }

    /**
     * 外链单曲只有 sid：在已经投递起播的取流线程里补一次歌曲信息，填回队列当前项。
     *
     * <p>不另起 {@link #foregroundWork} 任务（那会取消当前 scope）；播放页每秒刷新、
     * 通知栏每 2 秒比对快照，这里再主动推一次即可立刻显示真标题。
     */
    private void applySingleAudioMetadata(long sid, NetworkCallScope scope, int generation, long queueGeneration) {
        try {
            AudioSong song = AudioApi.getSong(sid);
            if (song == null || scope.isCancelled()) return;
            mainHandler.post(() -> {
                if (destroyed || scope.isCancelled() || generation != resolvingGeneration) return;
                if (pendingMetaSid != sid || AudioQueue.get().generation() != queueGeneration) return;
                pendingMetaSid = 0;
                VideoCard cur = AudioQueue.get().current();
                if (cur == null || !"audio".equals(cur.type) || cur.aid != sid) return;
                if (song.title != null && !song.title.isEmpty()) cur.title = song.title;
                String up = song.uname != null && !song.uname.isEmpty() ? song.uname : song.author;
                if (up != null && !up.isEmpty()) cur.upName = up;
                if (song.cover != null && !song.cover.isEmpty()) cur.cover = song.cover;
                if (song.duration > 0) cur.duration = song.duration;
                if (song.uid > 0) cur.upMid = song.uid;
                refreshNotification();
                notifyState();
            });
        } catch (Exception ignored) {
            mainHandler.post(() -> {
                if (!destroyed && !scope.isCancelled() && generation == resolvingGeneration
                        && AudioQueue.get().generation() == queueGeneration && pendingMetaSid == sid)
                    pendingMetaSid = 0;
            });
        }
    }

    /**
     * seek 之后的读超时宽限期。拖动到未缓冲位置时 ffmpeg 必然重建连接、重读索引，
     * 这段时间的 onError 属于正常现象；以前它会被当成"这首播不了"直接跳下一首，
     * 分P 视频上的表现就是"拖一下进度条就到下一个P"。
     */
    private volatile long seekGraceUntil = 0L;
    /** seek 宽限期内的重试次数（同一地址最多 2 次，防死循环） */
    private int seekRecoverCount = 0;
    /** 重试起播后要回到的位置；-1 表示不需要 */
    private int resumeAfterSeekMs = -1;
    /** 音质切换重载请求的位置：下一次 playCurrent 取走；-1 表示无 */
    private int pendingReloadSeekMs = -1;
    /** 本次 prepareAndPlay 在 onPrepared 后要跳回的位置（音质切换用）；-1 表示不跳 */
    private int reloadSeekMs = -1;

    /**
     * 本进程内被判定过的坏地址（URL → 失败时间），10 分钟内排到最后。
     *
     * <p>真机日志里同一首歌来回切会反复踩同一条卡死地址（同 host、不同 URL 参数，
     * 一条卡 6 秒一条 300ms），只按 host 记忆不够，必须按完整 URL 记。
     */
    private final Map<String, Long> failedUrls = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long FAILED_URL_TTL_MS = 10 * 60 * 1000L;

    private void markUrlFailed(String url) {
        if (url != null && !url.isEmpty()) failedUrls.put(url, System.currentTimeMillis());
    }

    private boolean isUrlFailed(String url) {
        Long time = url == null ? null : failedUrls.get(url);
        if (time == null) return false;
        if (System.currentTimeMillis() - time > FAILED_URL_TTL_MS) {
            failedUrls.remove(url);
            return false;
        }
        return true;
    }

    /**
     * 候选地址健康排序：并发探活 + 第一个能出数据的排第一。
     *
     * <p>这是切歌快慢的关键。此前只探前两个、只等 350ms，而 CDN 首字节经常 400-800ms，
     * 探不出结论就按接口给的顺序盲试——而接口顺序的第一条经常是坏的，于是要等
     * 3-10 秒才换线（真机日志实测 3.7s / 7.5s / 9.7s）。
     *
     * <p>现在：所有候选（最多 4 条）同时探活，谁先吐出首字节谁排第一，最多等 1.5 秒。
     * 已知坏地址不再探活、直接沉底。
     */
    private List<String> healthOrder(List<String> urls) {
        if (urls == null || urls.size() < 2) return urls;

        //① 已知坏地址沉底（保持其余地址的相对顺序）
        List<String> ordered = new ArrayList<>();
        List<String> dead = new ArrayList<>();
        for (String url : urls) {
            if (isUrlFailed(url)) dead.add(url);
            else ordered.add(url);
        }
        if (ordered.isEmpty()) {
            diag("候选排序：全部为已知坏地址，按原顺序重试");
            return urls;
        }
        if (!dead.isEmpty()) {
            diag("候选排序：已知坏地址 " + dead.size() + " 条沉底");
            ordered.addAll(dead);
        }
        if (ordered.size() < 2) return ordered;

        // 全进程最多四个探活；胜出、换歌或截止时取消真实 HTTP 调用和排队任务。
        int probeCount = Math.min(4, ordered.size());
        CountDownLatch firstOkOrDone = new CountDownLatch(1);
        AtomicInteger winner = new AtomicInteger(-1);
        AtomicInteger remaining = new AtomicInteger(probeCount);
        NetworkCallScope probes = new NetworkCallScope();
        List<FutureTask<Void>> tasks = new ArrayList<>(probeCount);
        for (int i = 0; i < probeCount; i++) {
            final int idx = i;
            final String candidate = ordered.get(i);
            if (isUrlFailed(candidate)) {
                if (remaining.decrementAndGet() == 0) firstOkOrDone.countDown();
                continue;
            }
            FutureTask<Void> task = new FutureTask<>(() -> {
                try {
                    if (!probes.isCancelled() && probeReachable(candidate, probes)
                            && winner.compareAndSet(-1, idx)) firstOkOrDone.countDown();
                } finally {
                    if (remaining.decrementAndGet() == 0) firstOkOrDone.countDown();
                }
                return null;
            });
            try {
                PROBE_OPS.execute(task);
                tasks.add(task);
            } catch (RejectedExecutionException overloaded) {
                if (remaining.decrementAndGet() == 0) firstOkOrDone.countDown();
            }
        }
        try {
            firstOkOrDone.await(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            probes.cancel();
            for (FutureTask<Void> task : tasks) {
                task.cancel(true);
                PROBE_OPS.remove(task);
            }
        }
        final int best = winner.get();
        if (best < 0) {
            //1.5 秒内一条都没吐数据：保持原顺序交给 ijk，由读超时 + 起播看门狗兜底
            diag("候选探活 1.5s 内无结论，按原顺序开播");
            return ordered;
        }
        diag("候选探活 首选 host=" + safeLogHost(ordered.get(best))
                + "（原第 " + (best + 1) + " 个）");
        return moveToFront(ordered, best);
    }

    private static List<String> moveToFront(List<String> urls, int index) {
        if (index <= 0 || index >= urls.size()) return urls;
        List<String> reordered = new ArrayList<>(urls);
        String pick = reordered.remove(index);
        reordered.add(0, pick);
        return reordered;
    }

    /** 探活专用客户端：整体超时 2.5 秒，死节点不会占着线程拖住排序 */
    private static volatile okhttp3.OkHttpClient probeClient;

    private static okhttp3.OkHttpClient probeClient() {
        okhttp3.OkHttpClient client = probeClient;
        if (client == null) {
            client = NetWorkUtil.getOkHttpInstance().newBuilder()
                    .connectTimeout(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
                    .readTimeout(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
                    .callTimeout(2500, java.util.concurrent.TimeUnit.MILLISECONDS)
                    .build();
            probeClient = client;
        }
        return client;
    }

    /**
     * 探活：拿响应头 + 真读 1 字节。
     *
     * <p>只看状态码不够——部分 CDN 节点会先回 200/206，正文迟迟不出数据，
     * 到了 ijk 那边就变成"连接建好了但起播卡住"。这里必须把首字节读出来才算可用。
     * 只读 1 个字节（不用 {@code body.bytes()}：有的节点忽略 Range 会回整个文件，
     * 那样会把整首 3-5MB 都读进内存）。
     */
    private static boolean probeReachable(String url, NetworkCallScope scope) {
        try {
            okhttp3.Request.Builder builder = new okhttp3.Request.Builder()
                    .url(url)
                    .header("Range", "bytes=0-1");
            for (Map.Entry<String, String> entry : PlayerApi.mediaHeadersFor(url).entrySet()) {
                builder.header(entry.getKey(), entry.getValue());
            }
            okhttp3.Call call = scope.newCall(probeClient(), builder.build());
            try (okhttp3.Response response = call.execute()) {
                if (!response.isSuccessful() && response.code() != 206) return false;
                okhttp3.ResponseBody body = response.body();
                if (body == null) return false;
                return body.byteStream().read() >= 0;
            }
        } catch (Throwable t) {
            return false;
        }
    }

    private void prepareAndPlay(List<String> urls, VideoCard item, boolean local, int index) {
        final long owner = AudioQueue.get().generation();
        if (!ownsTrack(owner, item)) return;
        if (urls == null || urls.isEmpty()) {
            skipAfterFailure(0, "没有可用的音源");
            return;
        }
        final int generation = resolvingGeneration;
        final String source = urls.get(Math.min(index, urls.size() - 1));
        cancelStartupWatchdog();
        releasePlayer();
        DashPlaybackProxy proxy = null;
        // B 站 au 与酷我音源共用本机回环代理的 OkHttp TLS 回源；酷我走独立 Referer/重定向策略分支
        if (!local && "audio".equals(item.type)) {
            try {
                proxy = "kuwo".equals(item.audioSource) ? openKuwoProxy(source) : openAuProxy(source);
                audioStreamProxy = proxy;
            } catch (Throwable proxyFailure) {
                proxy = null;
                audioStreamProxy = null;
                diag("音频代理启动失败: " + errorCategory(proxyFailure));
            }
        }
        diag("prepareAndPlay local=" + local + " index=" + index + "/" + urls.size()
                + " host=" + safeLogHost(source));
        try {
            IjkMediaPlayer mp = IjkBackend.createPlayer();
            // Claim ownership before options, data source or prepare can throw.
            player = mp;
            nativeOwnerItem = item;
            nativeOwnerQueueGeneration = owner;
            nativeOwnerResolving = generation;
            currentPlayer = mp;
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "vn", 1);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_frame", 48);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", 48);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0);
            //不做协议层自动重连：ffmpeg 的 reconnect 会在坏节点上「超时→重连→再超时」，
            //真机日志里最坏一次 15.2 秒才报错（8 秒超时 × 2 轮），用户看到的就是"点了没反应"。
            //坏节点应该由下面的 4 秒读超时 + 起播看门狗快速判死、立刻换候选地址。
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 0);
            //起播不等缓冲：ijk 默认 packet-buffering=1，要等缓冲够一段才出声，
            //体感就是"点了要等一两秒"。音频流码率低，关掉后 prepared 即出声。
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering", 0);
            //拖动进度条时按索引直接定位（DASH 分片 MP4 尤其需要），否则要顺序读到大跨度位置
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "fflags", "fastseek");
            //缩小探测窗口：DASH 音频结构简单，64KB/200ms 足够，省掉起播前的探测等待
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "probesize", 65536);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzeduration", 200000);
            if (!local) {
                //网络超时收紧：音频正常 prepare 的中位数 284ms、观测最慢 1453ms（真机日志 66 个样本），
                //4 秒还拿不到数据一定是坏节点。配合关闭 reconnect，最坏等待从 15.2 秒降到 4 秒，
                //然后立刻换下一个候选地址（不再让 ffmpeg 自己重连）。
                mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "timeout", 4000000);
                mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "rw_timeout", 4000000);
                //ffmpeg 的 http 专用选项：部分 CDN（bcache/移动节点）只认这两个；
                //setDataSource 的 headers 字典在 ijkplayer 里不一定覆盖到协议层
                mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "user_agent", NetWorkUtil.USER_AGENT_WEB);
                mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "referer", "https://www.bilibili.com/");
            }

            //实例守卫：换候选/换歌时旧播放器是先 release 再新建，但 release 触发的
            //onError/onCompletion 仍会投递到主线程。没有这层判断，旧播放器的迟到回调
            //会把队列往后推一格（日志里出现过两次 playCurrent 相隔 133ms、却没有对应 onError 记录）
            final IjkMediaPlayer thisPlayer = mp;
            final long prepareStartAt = System.currentTimeMillis();
            mp.setOnPreparedListener(mediaPlayer -> {
                if (mediaPlayer != thisPlayer) return;
                mainHandler.post(() -> {
                //旧实例的 prepared 迟到（已换线/换歌）不能覆盖当前状态
                if (!PlaybackCallbackGuard.owns(destroyed, generation, resolvingGeneration,
                        thisPlayer, player, ownsTrack(owner, item))) return;
                cancelStartupWatchdog();
                prepared = true;
                playing = false;
                durationMs = (int) Math.max(0, mediaPlayer.getDuration());
                synchronized (positionSampleLock) {
                    positionMs = 0;
                    positionSampleHoldUntilMs = 0L;
                }
                diag("onPrepared duration=" + durationMs + " local=" + local
                        + " host=" + safeLogHost(source)
                        + " 准备耗时=" + (System.currentTimeMillis() - prepareStartAt) + "ms");
                //seek 触发的重试：起播后立刻回到用户拖到的位置，否则会从 0 开始放
                if (resumeAfterSeekMs >= 0) {
                    int target = resumeAfterSeekMs;
                    resumeAfterSeekMs = -1;
                    try {
                        seekAndHoldPosition(mediaPlayer, target);
                        diag("seek 重试后回到位置 " + target + "ms");
                    } catch (Throwable ignored) {
                    }
                }
                //续播：点「听全部」时带了上次的进度，首次起播后跳回去（只消费一次）
                if (pendingStartMs > 0) {
                    int target = pendingStartMs;
                    pendingStartMs = 0;
                    try {
                        seekAndHoldPosition(mediaPlayer, target);
                        diag("续播 seek=" + target + "ms");
                    } catch (Throwable ignored) {
                    }
                }
                //音质切换重载：回到切换前的位置，而不是从 0 重播
                if (reloadSeekMs >= 0) {
                    int target = reloadSeekMs;
                    reloadSeekMs = -1;
                    try {
                        int safeTarget = durationMs > 0
                                ? Math.min(target, Math.max(0, durationMs - 500)) : target;
                        seekAndHoldPosition(mediaPlayer, safeTarget);
                        diag("音质切换后回到位置 " + safeTarget + "ms");
                    } catch (Throwable ignored) {
                    }
                }
                //无极调音：与播放页共用 player_volume_gain（0~100，换算成 0~1 软件增益）。
                //ijk 的 setVolume 是实例级采样乘算，听歌每次换歌都重建实例，必须每次重套
                try {
                    float gain = com.RobinNotBad.BiliClient.util.VolumeGainPanel.currentGain();
                    if (!Float.isNaN(gainPreview)) gain = gainPreview;
                    if (Float.isNaN(gain)) gain = 1f;
                    thisPlayer.setVolume(gain, gain); // zero and 100% are explicit, too
                    if (com.RobinNotBad.BiliClient.BuildConfig.DEBUG && AudioQueue.get().isStandaloneAudio()) {
                        AuProxyFactory witness = auFixtureProxy;
                        if (witness != null) witness.gainAppliedBeforeStart(thisPlayer, gain);
                    }
                } catch (Throwable t) {
                    // Never start a replacement instance at unknown/full gain.
                    releasePlayer();
                    skipAfterFailure(0, "无法应用音量增益");
                    return;
                }
                //倍速：ijk setSpeed 是实例级属性，换歌重建实例必须每次重套（与音量增益同一口径）。
                //走 getSpeed() 而非直接读原始 SP，保证越界历史值先夹取，播放档位与按钮/对话框一致。
                try {
                    float speed = getSpeed();
                    applySpeedTo(thisPlayer, speed);
                } catch (Throwable t) {
                    Logu.e(TAG, "套用倍速失败: " + t);
                }
                //听歌音效：均衡器/响度增强绑定到本实例的音频会话，放在 start 前应用避免起播音量跳变。
                //切歌/重建播放器都会重新走这里，按持久化偏好恢复；不支持时控制器内部静默降级。
                try {
                    int sessionId = mediaPlayer.getAudioSessionId();
                    currentAudioSessionId = sessionId;
                    applyAudioEffects(sessionId);
                } catch (Throwable t) {
                    Logu.e(TAG, "套用听歌音效失败: " + t);
                }
                try {
                    thisPlayer.start();
                    playing = true;
                    consecutiveFailures = 0;
                } catch (Throwable t) {
                    releasePlayer();
                    skipAfterFailure(0, "无法开始播放");
                    return;
                }
                refreshNotification();
                updateMediaSession();
                notifyState();
                ensureMoreItems();
                prefetchNext();
                //起播成功后再展开多P：这时候首包已经拿到，pagelist 请求不会再和起播抢带宽
                expandMultiPartIfNeeded(item);
                });
            });

            mp.setOnCompletionListener(mediaPlayer -> {
                if (mediaPlayer != thisPlayer) return;
                mainHandler.post(() -> {
                //双重校验：旧实例被 release 时也会投递一次 completion，若此时已经换歌，
                //player 指向新实例——不拦住就会把新歌当成"播完了"，连切好几首。
                if (!PlaybackCallbackGuard.owns(destroyed, generation, resolvingGeneration,
                        thisPlayer, player, ownsTrack(owner, item))) return;
                diag("onCompletion");
                //播完的判据必须是"真的到结尾"：拖动进度条后 ijk 偶尔会误报 completion，
                //此时位置离结尾还很远，若照常切歌就成了"拖一下就到下一个分P"
                long posNow = 0;
                try {
                    posNow = mediaPlayer.getCurrentPosition();
                } catch (Throwable ignored) {
                }
                if (durationMs > 0 && posNow + 1500 < durationMs) {
                    diag("onCompletion 位置=" + posNow + "/" + durationMs + "，忽略（误报）");
                    return;
                }
                if (playing && repeatAbLoop(true)) return;
                AudioQueue queue = AudioQueue.get();
                if (queue.getPlayMode() == AudioQueue.MODE_SINGLE_LOOP) {
                    //单曲循环：原地重播（播到结尾按"听完"口径存 0，下次从头）
                    if (queue.isStandaloneAudio()) {
                        // Already-prepared single AU: repeat the same native source, no extra resolution.
                        try { thisPlayer.seekTo(0); thisPlayer.start(); positionMs = 0; playing = true; }
                        catch (RuntimeException e) { releasePlayer(); skipAfterFailure(0,"无法重复播放"); }
                    } else {
                        persistProgressNow();
                        playCurrent(0);
                    }
                    return;
                }
                //懒加载还有下一页且本页已见底：先等页拉完再切，否则列表循环会把
                //没加载出来的歌永远绕过去（绕着已加载区间打转，其余页再也不播）
                //mediaId<=0（本地缓存队列）根本没有"下一页"，不能进等待分支：
                //进去之后补页必然失败，waitingForMore 永不复位，列表循环就停在最后一首
                if (queue.getMediaId() > 0 && queue.hasMore() && !queue.hasNext()) {
                    diag("本页播完，等待懒加载下一页");
                    waitingForMore = true;
                    ensureMoreItems();
                    return;
                }
                if (queue.next() != null) {
                    //播完自动切歌：先把这首落盘（next() 内部处理随机/列表循环回卷）
                    persistProgressNow();
                    playCurrent(0);
                } else {
                    //队列播完就收摊：以前只置 playing=false，服务带着"暂停"通知永远挂着，
                    //顶部悬浮胶囊按 isRunning() 判定也就永远不消失
                    diag("队列播完，停止服务");
                    stopPlayback();
                }
                });
            });

            mp.setOnErrorListener((mediaPlayer, what, extra) -> {
                if (mediaPlayer != thisPlayer) return true;
                mainHandler.post(() -> {
                    //旧实例的迟到 onError 不能作用到新歌上：否则会把正在正常起播的新歌
                    //当成失败去换线/跳过（真机日志里出现过 prepareAndPlay 后 55ms 就 onError）
                    if (!PlaybackCallbackGuard.owns(destroyed, generation, resolvingGeneration,
                            thisPlayer, player, ownsTrack(owner, item))) return;
                    diag("onError what=" + what + " extra=" + extra
                            + " local=" + local + " index=" + index);
                    //拖动进度条后的读超时是正常重连，不能当成整首失败：
                    //留在当前这首歌、用同一条地址重来，并在起播后回到用户拖到的位置
                    if (!local && System.currentTimeMillis() < seekGraceUntil && seekRecoverCount < 2) {
                        seekRecoverCount++;
                        diag("seek 后读超时，重试当前地址（第 " + seekRecoverCount + " 次）");
                        prepareAndPlay(urls, item, false, index);
                        return;
                    }
                    if (fallbackKuwoLocalToPlain(item, owner, generation, local, "播放出错")) return;
                    //候选地址逐个重试：换一个 CDN 往往就能播
                    if (!local && index + 1 < urls.size()) {
                        markUrlFailed(source);   //记进本进程黑名单，10 分钟内不再优先
                        MsgUtil.showMsg("当前线路失败，切换下一个");
                        prepareAndPlay(urls, item, false, index + 1);
                    } else if (!local && !"audio".equals(item.type) && !triedDownload) {
                        triedDownload = true;
                        MsgUtil.showMsg("直连失败，改为缓冲后播放");
                        downloadAndPlay(source, item);
                    } else {
                        skipAfterFailure(0, "播放出错");
                    }
                });
                return true;
            });

            if (local) {
                mp.setDataSource(source);
            } else if ("audio".equals(item.type)) {
                if (proxy == null) throw new IOException("音频代理不可用");
                mp.setDataSource(proxy.url());
            } else {
                //「快速加载」开启时走本地缓存代理（读穿缓存，拖回已播位置不再回源）；
                //关闭或代理不可用时回退直连，行为与改造前完全一致
                String proxyUrl = fastLoadProxyUrl(item.cid, source);
                if (proxyUrl != null) {
                    mp.setDataSource(proxyUrl);
                } else {
                    mp.setDataSource(source, PlayerApi.mediaHeadersFor(source));
                }
            }
            mp.prepareAsync();
            synchronized (positionSampleLock) {
                positionMs = 0;
                positionSampleHoldUntilMs = 0L;
            }
            durationMs = 0;
            notifyState();

            //起播看门狗：ijk 在部分坏节点上迟迟不回调 onPrepared/onError，只靠 4 秒读超时不够保险。
            // 线上尽快换线；本地没有 CDN 可换，保留更长的解码准备时间。
            final long watchdogMs = local ? LOCAL_STARTUP_WATCHDOG_MS : NETWORK_STARTUP_WATCHDOG_MS;
            final IjkMediaPlayer watchedPlayer = thisPlayer;
            final Runnable watchdog = () -> {
                if (!PlaybackCallbackGuard.owns(destroyed, generation, resolvingGeneration,
                        watchedPlayer, player, !prepared && ownsTrack(owner, item))) return;
                startupWatchdog = null;
                diag("起播看门狗超时 " + watchdogMs + "ms 未 prepared local=" + local
                        + " index=" + index + "/" + urls.size() + " host=" + safeLogHost(source));
                if (fallbackKuwoLocalToPlain(item, owner, generation, local, "音频加载超时")) return;
                if (!local && index + 1 < urls.size()) {
                    markUrlFailed(source);   //确认这条地址在限定时间内出不来数据，下次不再优先
                    MsgUtil.showMsg("当前线路加载超时，切换下一个");
                    prepareAndPlay(urls, item, false, index + 1);
                } else if (!local && !"audio".equals(item.type) && !triedDownload) {
                    triedDownload = true;
                    MsgUtil.showMsg("直连超时，改为缓冲后播放");
                    downloadAndPlay(source, item);
                } else {
                    skipAfterFailure(0, "音频加载超时");
                }
            };
            startupWatchdog = watchdog;
            mainHandler.postDelayed(watchdog, watchdogMs);
        } catch (Throwable t) {
            // Detach failed instances even when falling back to buffering, without waiting on JNI.
            releasePlayer();
            diag("创建播放器失败: " + errorCategory(t));
            if (!ownsTrack(owner, item)) return;
            if (!(t instanceof OutOfMemoryError)
                    && fallbackKuwoLocalToPlain(item, owner, generation, local, "无法打开音源")) return;
            if (t instanceof OutOfMemoryError && AudioQueue.get().isStandaloneAudio()) {
                skipAfterFailure(0, "设备内存不足");
            } else if (!local && index + 1 < urls.size()) {
                prepareAndPlay(urls, item, false, index + 1);
            } else if (!local && !"audio".equals(item.type) && !triedDownload) {
                triedDownload = true;
                downloadAndPlay(source, item);
            } else {
                skipAfterFailure(0, "无法打开音源");
            }
        }
    }

    /** 兜底：用项目成熟的 OkHttp 链路（带完整请求头）把音频流缓冲到本地，再用 ijk 播本地文件 */
    private void downloadAndPlay(String url, VideoCard item) {
        final long owner = AudioQueue.get().generation();
        if (!ownsTrack(owner, item)) return;
        // 切到缓冲后播放同样属于播放源切换：立刻摘除失败实例并轮换 generation，
        // 防止缓冲期间旧播放器回调在 generation 未变的情况下通过守卫。
        releasePlayer();
        cancelTrackWork();
        MsgUtil.showMsg("正在缓冲音频…");
        final int generation = resolvingGeneration;
        foregroundWork.submit(scope -> NetWorkUtil.withCallScope(scope, () -> {
            File dir = new File(getCacheDir(), "audio_cache");
            //音频条目没有 cid（为 0），按 auid 命名，避免多首音乐共用 0.m4s 互相覆盖
            String cacheKey = item.cid > 0 ? String.valueOf(item.cid) : ("au" + item.aid);
            File file = new File(dir, cacheKey + ".m4s");
            File partial = new File(dir, cacheKey + ".part");
            try {
                if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
                    throw new IOException("cannot create audio buffer directory");
                }
                ArrayList<String> headers = new ArrayList<>();
                for (Map.Entry<String, String> entry : PlayerApi.mediaHeadersFor(url).entrySet()) {
                    headers.add(entry.getKey());
                    headers.add(entry.getValue());
                }
                long startAt = System.currentTimeMillis();
                long total;
                try (okhttp3.Response response = NetWorkUtil.get(url, headers)) {
                    if (!response.isSuccessful() || response.body() == null) {
                        throw new IOException("HTTP " + response.code());
                    }
                    total = response.body().contentLength();
                    try (InputStream in = response.body().byteStream();
                         FileOutputStream out = new FileOutputStream(partial)) {
                        byte[] buffer = new byte[64 * 1024];
                        int len;
                        while (!scope.isCancelled() && generation == resolvingGeneration
                                && (len = in.read(buffer)) > 0) out.write(buffer, 0, len);
                    }
                }
                if (scope.isCancelled() || generation != resolvingGeneration || !ownsTrack(owner, item)) return;
                if (!partial.renameTo(file)) throw new IOException("cannot finalize audio buffer");
                File[] old = dir.listFiles();
                if (old != null) {
                    for (File f : old) {
                        if (!ownsTrack(owner, item) || scope.isCancelled()) return;
                        if (!f.equals(file) && f.getName().endsWith(".m4s")) f.delete();
                    }
                }
                diag("缓冲完成 " + file.length() + "/" + total
                        + " 耗时=" + (System.currentTimeMillis() - startAt) + "ms");
                mainHandler.post(() -> {
                    if (!acceptResolvedTrack(scope, generation, owner, item, "download-success")) return;
                    List<String> localUrls = new ArrayList<>();
                    localUrls.add(file.getAbsolutePath());
                    prepareAndPlay(localUrls, item, true, 0);
                });
            } catch (Exception e) {
                if (scope.isCancelled()) return;
                diag("缓冲音频失败: " + errorCategory(e));
                mainHandler.post(() -> {
                    if (!acceptResolvedTrack(scope, generation, owner, item, "download-failure")) return;
                    skipAfterFailure(0, "缓冲失败");
                });
            } finally {
                if (partial.exists()) partial.delete();
            }
        }));
    }

    /** 预取下一首地址：当前首开始播放后调用，切歌时直接命中 */
    private void prefetchNext() {
        final AudioQueue queue = AudioQueue.get();
        final long owner = queue.generation();
        final VideoCard current = queue.current();
        if (!queue.hasNext() || !ownsTrack(owner, current)) return;
        List<VideoCard> items = queue.getItems();
        int nextIndex = queue.getIndex() + 1;
        if (nextIndex >= items.size()) return;
        final VideoCard next = items.get(nextIndex);
        if (next == null || next.cid <= 0 || !ownsTrack(owner, current)) return;
        if (prefetchingCid == next.cid || (prefetchUrls != null && prefetchCid == next.cid)) return;
        CachedUrls cached = urlCache.get(next.cid);
        if (cached != null && cached.valid()) {
            prefetchCid = next.cid;
            prefetchUrls = cached.urls;
            prefetchTime = cached.time;
            return;
        }
        //与 playCurrent 同口径：过期条目顺手摘掉
        if (cached != null) urlCache.remove(next.cid);

        final int generation = resolvingGeneration;
        prefetchingCid = next.cid;
        prefetchWork.submit(scope -> NetWorkUtil.withCallScope(scope, () -> {
            try {
                PlayerData data = new PlayerData(PlayerData.TYPE_VIDEO);
                data.aid = next.aid;
                data.cid = next.cid;
                data.qn = 16;
                long startAt = System.currentTimeMillis();
                PlayerApi.getVideoDash(data, 16);
                if (scope.isCancelled()) return;
                DashAudioStream track = AudioTrackPicker.pick(data.dashData);
                if (track == null) return;
                List<String> urls = new ArrayList<>(data.audioUrls);
                if (urls.isEmpty() && track.baseUrl != null) urls.add(track.baseUrl);
                if (urls.isEmpty()) return;
                //预取时就把候选排好，切歌时可以直接开播，不必再等探活
                final List<String> ordered = healthOrder(urls);
                if (scope.isCancelled()) return;
                mainHandler.post(() -> {
                    if (!acceptResolvedTrack(scope, generation, owner, current, "prefetch-success")) return;
                    prefetchCid = next.cid;
                    prefetchUrls = ordered;
                    prefetchTime = System.currentTimeMillis();
                    urlCache.put(next.cid, new CachedUrls(ordered));
                });
                diag("预取下一首完成 cid=" + next.cid + " 候选=" + urls.size()
                        + " 耗时=" + (System.currentTimeMillis() - startAt) + "ms");
                //快速加载：把下一首开头 1.5MB 落盘，切歌时第一段直接从磁盘出（等价 NeriPlayer 的字节预取）
                if (scope.isCancelled() || !ownsTrack(owner, current)) return;
                if (fastLoadEnabled()) {
                    try {
                        AudioCacheProxy proxy = AudioCacheProxy.get(AudioPlayerService.this);
                        if (proxy != null && ownsTrack(owner, current)) proxy.prefetch(next.cid, ordered.get(0), scope);
                    } catch (Throwable t) {
                        diag("预取落盘失败 cid=" + next.cid + " : " + errorCategory(t));
                    }
                }
                //歌词也提前取好：切歌时直接命中本地缓存，界面不用等
                if (scope.isCancelled() || !ownsTrack(owner, current)) return;
                try {
                    LyricProvider.prefetch(AudioPlayerService.this, next, durationMs);
                } catch (Throwable ignored) {
                }
            } catch (Exception e) {
                if (!scope.isCancelled()) diag("预取下一首失败 cid=" + next.cid + " : " + errorCategory(e));
            } finally {
                mainHandler.post(() -> {
                    if (acceptResolvedTrack(scope, generation, owner, current, "prefetch-final")
                            && prefetchingCid == next.cid) prefetchingCid = 0;
                });
            }
        }));
    }

    /**
     * 全量拉取：从已加载页的下一页起，串行翻页直到收藏夹到底，把整夹内容一次性装进队列。
     *
     * <p>起播不等它：第一页（列表页已加载的内容）够立即开播，翻页在后台跑，
     * 每页到达即追加并通知——队列页实时变长，进度文案（3/57）随之变准。
     * 串行单页请求，与原懒加载同样的限速口径，避免触发 412 风控。
     *
     * <p>失败重试：单页最多 3 次（间隔 1.5s），仍失败则停住——已有内容照常播放，
     * 下一首歌的 onPrepared 会再次进入本方法，从断点页续拉。
     */
    private void ensureMoreItems() {
        final AudioQueue queue = AudioQueue.get();
        final long mediaId, owner;
        final String order;
        synchronized (queue) {
            if (!queue.isActive() || !queue.hasMore() || queue.isLoadingMore()) return;
            mediaId = queue.getMediaId();
            //本地缓存队列没有分页来源：直接收尾，别拿 -1 去请求收藏夹再白等 3 轮重试
            if (mediaId <= 0) {
                queue.setHasMore(false);
                return;
            }
            queue.setLoadingMore(true);
            owner = queue.generation();
            order = queue.getOrder();
        }
        new Thread(() -> {
            int attempts = 0;
            int pagesFetched = 0;
            try {
                //安全上限：100 页 = 2000 条，正常收藏夹远达不到；仅防接口异常时死循环
                while (!destroyed && pagesFetched < 100) {
                    AudioQueue q = AudioQueue.get();
                    if (q.generation() != owner || !q.isActive() || !q.hasMore()) break;
                    final int nextPage = q.getLoadedPage() + 1;
                    AudioQueueApi.Page page;
                    try {
                        page = AudioQueueApi.loadPage(mediaId, nextPage, order);
                        attempts = 0;
                    } catch (Exception e) {
                        attempts++;
                        diag("全量拉取失败 page=" + nextPage + " 第" + attempts + "次 : " + errorCategory(e));
                        if (attempts >= 3) break;
                        try {
                            Thread.sleep(1500);
                        } catch (InterruptedException ie) {
                            break;
                        }
                        continue;
                    }
                    int added;
                    synchronized (q) {
                        if (destroyed || q.generation() != owner) break;
                        added = q.append(page.items);
                        q.setLoadedPage(nextPage);
                        q.setHasMore(page.hasMore);
                    }
                    pagesFetched++;
                    diag("全量拉取 page=" + nextPage + " 追加=" + added
                            + " 总数=" + q.size() + " hasMore=" + page.hasMore);
                    mainHandler.post(() -> {
                        if (destroyed || q.generation() != owner) return;
                        notifyState();
                        //播完等待补页的场景：每页到达都尝试续播，不必等整个收藏夹拉完
                        if (waitingForMore) {
                            waitingForMore = false;
                            if (AudioQueue.get().hasNext()) {
                                AudioQueue.get().next();
                                playCurrent(0);
                            }
                        }
                    });
                    if (!page.hasMore) break;
                }
            } finally {
                synchronized (queue) {
                    if (queue.generation() == owner) queue.setLoadingMore(false);
                }
                diag("全量拉取结束 本轮=" + pagesFetched + " 页 总数=" + AudioQueue.get().size());
            }
        }).start();
    }

    private void skipAfterFailure(int skipped, String message) {
        consecutiveFailures++;
        if (consecutiveFailures > MAX_CONSECUTIVE_FAILURES) {
            MsgUtil.toastLong("连续多首播放失败，已停止");
            stopPlayback();
            return;
        }
        if (AudioQueue.get().hasNext()) {
            MsgUtil.showMsg(message + "，已跳过");
            AudioQueue.get().next();
            playCurrent(skipped + 1);
        } else {
            // Activity closes when the service stops; a system toast survives the closing window.
            MsgUtil.toastLong(message + "，已停止");
            //最后一首也失败了：没有可播的内容，收摊而不是挂着一个"暂停"服务永远留着
            stopPlayback();
        }
    }

    private void toggleInternal() {
        IjkMediaPlayer mp = player;
        if (mp == null || !prepared) {
            MsgUtil.showMsg("正在加载音源，请稍候");
            return;
        }
        try {
            if (playing) {
                mp.pause();
                synchronized (positionSampleLock) {
                    playing = false;
                    //暂停瞬间落定一次精确位置；此后暂停期间后台定时器不再改 positionMs（拖动 seek 仍会更新）
                    try {
                        positionMs = (int) Math.max(0, mp.getCurrentPosition());
                    } catch (Throwable ignored) {
                    }
                }
                //暂停是最容易"退出应用"的时刻：立刻落盘，不等 5 秒节流
                persistProgressNow();
            } else {
                mp.start();
                playing = true;
            }
        } catch (Throwable t) {
            Logu.e("audio-service", "toggle 失败: " + t);
        }
        refreshNotification();
        updateMediaSession();
        notifyState();
    }

    /**
     * 应用定时关闭设置。重复设置会先撤掉上一次的投递（单一定时器语义）。
     */
    private void applySleepTimer(int minutes) {
        if (mainHandler == null) return;
        mainHandler.removeCallbacks(sleepRunnable);
        if (minutes <= 0) {
            sleepDeadlineAt = 0;
            MsgUtil.showMsg("已取消定时关闭");
            notifyState();
            return;
        }
        long delay = minutes * 60_000L;
        sleepDeadlineAt = SystemClock.elapsedRealtime() + delay;
        mainHandler.postDelayed(sleepRunnable, delay);
        MsgUtil.showMsg("已设置 " + minutes + " 分钟后暂停播放");
        notifyState();
    }

    /**
     * 定时到点：暂停并保留队列与续播位置。
     *
     * <p>只调 {@link #toggleInternal()} 的暂停分支——它在 {@code playing == false} 时会开始播放，
     * 所以必须先判断；解析中（player == null）则什么都不做，避免误起播。
     */
    private void onSleepTimerFired() {
        sleepDeadlineAt = 0;
        if (playing) toggleInternal();
        MsgUtil.showMsg("定时关闭：已暂停播放");
        notifyState();
    }

    private void restartStandalone() {
        if (seekPlayer(0) && !playing) toggleInternal();
    }

    private void nextInternal(boolean userAction) {
        if (AudioQueue.get().isStandaloneAudio()) { restartStandalone(); return; }
        if (!AudioQueue.get().hasNext()) {
            if (userAction) MsgUtil.showMsg("已经是最后一首");
            return;
        }
        //切歌前把当前这首的位置落盘（切完 current 就变成下一首了）
        persistProgressNow();
        AudioQueue.get().next();
        playCurrent(0);
    }

    private void previousInternal() {
        if (AudioQueue.get().isStandaloneAudio()) { restartStandalone(); return; }
        if (!AudioQueue.get().hasPrevious()) {
            MsgUtil.showMsg("已经是第一首");
            return;
        }
        persistProgressNow();
        AudioQueue.get().previous();
        playCurrent(0);
    }

    private boolean seekInternal(int ms) {
        if (abLoop.isActive() && (ms < abLoop.start || ms >= abLoop.end)) clearAbLoop();
        return seekPlayer(ms);
    }

    private boolean seekPlayer(int ms) {
        IjkMediaPlayer mp = player;
        if (mp == null || !prepared) return false;
        try {
            seekRevision++;
            seekAndHoldPosition(mp, Math.max(0, ms));
            //开一个宽限期：这期间若因重连报 onError，走"同曲重试"而不是跳下一首
            seekGraceUntil = System.currentTimeMillis() + 6000L;
            seekRecoverCount = 0;
            resumeAfterSeekMs = Math.max(0, ms);
            diag("seek 到 " + positionMs + "ms，宽限期 6s");
        } catch (Throwable ignored) {
            return false;
        }
        notifyState();
        return true;
    }

    private void cycleAbLoopInternal() {
        if (abLoop.isActive()) {
            clearAbLoop();
            notifyState();
            return;
        }
        if (!prepared || durationMs <= AudioAbLoop.MIN_SPAN_MS || player == null) {
            MsgUtil.showMsg("音频尚未准备好");
            return;
        }
        final AudioAbLoop previous = abLoop;
        final IjkMediaPlayer activePlayer = player;
        // Read the actual clock off the UI thread, not the 2s notification snapshot.
        AUDIO_OPS.execute(() -> {
            if (destroyed || player != activePlayer || abLoop != previous) return;
            long position;
            try {
                position = activePlayer.getCurrentPosition();
            } catch (RuntimeException ignored) {
                return;
            }
            mainHandler.post(() -> {
                if (destroyed || player != activePlayer || !prepared || abLoop != previous) return;
                AudioAbLoop updated = previous.next((int) Math.max(0, Math.min(Integer.MAX_VALUE, position)),
                        durationMs);
                if (updated == previous) {
                    MsgUtil.showMsg("A、B 两点至少间隔 1 秒");
                    return;
                }
                abLoop = updated;
                if (updated.isActive()) {
                    startAbLoopTick(updated);
                    if (updated.reachedEnd(position)) repeatAbLoop(false);
                }
                notifyState();
            });
        });
    }

    private void clearAbLoop() {
        abLoop = AudioAbLoop.OFF;
        abSeekPendingUntil = 0;
        if (abLoopTick != null) {
            abLoopTick.cancel();
            abLoopTick = null;
        }
    }

    private void startAbLoopTick(final AudioAbLoop expected) {
        startProgressTimer();
        abLoopTick = new TimerTask() {
            @Override public void run() {
                final IjkMediaPlayer sampled = player;
                if (destroyed || !prepared || !playing || sampled == null || abLoop != expected) return;
                try {
                    final int revision = seekRevision;
                    final long position = sampled.getCurrentPosition();
                    mainHandler.post(() -> {
                        if (destroyed || player != sampled || !prepared || !playing
                                || abLoop != expected || seekRevision != revision) return;
                        if (!expected.reachedEnd(position)) {
                            abSeekPendingUntil = 0;
                        } else if (abSeekPendingUntil == 0) {
                            repeatAbLoop(false);
                        } else if (SystemClock.elapsedRealtime() >= abSeekPendingUntil) {
                            // An unconfirmed seek must not trigger an infinite seek storm.
                            clearAbLoop();
                            notifyState();
                        }
                    });
                } catch (RuntimeException ignored) {
                    // The track may be replaced while a timer sample is in flight.
                }
            }
        };
        progressTimer.schedule(abLoopTick, 250, 250);
    }

    private boolean repeatAbLoop(boolean completed) {
        final IjkMediaPlayer mp = player;
        AudioAbLoop loop = abLoop;
        if (mp == null || !prepared || !loop.isActive()) return false;
        if (abSeekPendingUntil != 0) {
            if (SystemClock.elapsedRealtime() < abSeekPendingUntil) return true;
            clearAbLoop();
            return false;
        }
        abSeekPendingUntil = SystemClock.elapsedRealtime() + 4000;
        if (seekPlayer(loop.start)) {
            try {
                if (completed && playing) mp.start();
                return true;
            } catch (RuntimeException ignored) {
                // Fall through to normal completion if the native player rejected restart.
            }
        }
        clearAbLoop();
        return false;
    }

    private void cancelTrackWork() {
        resolvingGeneration++;
        foregroundWork.cancel();
        prefetchWork.cancel();
        prefetchingCid = 0;
    }

    private void stopPlayback() {
        clearAbLoop();
        cancelTrackWork();
        releasePlayer();
        AudioQueue.get().clear();
        stopProgressTimer();
        if (mediaSessionHelper != null) {
            mediaSessionHelper.release();
            mediaSessionHelper = null;
        }
        notifyState();
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        stopSelf();
    }

    /** 「听歌快速加载」开关：预取 + 本地缓存代理；关闭后完全走直连、不占本地空间 */
    private boolean fastLoadEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true);
    }

    /**
     * 快速加载开启时把远程地址换成 127.0.0.1 的缓存代理；关闭或代理启动失败返回 null（回退直连）。
     *
     * <p>换线时 URL 会变，但缓存键是 cid——同一分P 的不同 CDN 内容一致，已缓存的前缀可以直接复用。
     */
    private String fastLoadProxyUrl(long cid, String source) {
        if (!fastLoadEnabled()) {
            AudioCacheProxy.cleanWhenDisabled(this);
            return null;
        }
        if (cid <= 0 || source == null || source.isEmpty()) return null;
        try {
            AudioCacheProxy proxy = AudioCacheProxy.get(this);
            if (proxy == null) return null;
            proxy.setPlayingCid(cid);
            return proxy.localUrl(cid, source);
        } catch (Throwable t) {
            diag("缓存代理不可用，回退直连: " + errorCategory(t));
            return null;
        }
    }

    /** 撤销起播看门狗：换歌、换线、成功起播、释放播放器时都必须调，避免旧定时器误伤新播放器 */
    private void cancelStartupWatchdog() {
        if (startupWatchdog != null) {
            mainHandler.removeCallbacks(startupWatchdog);
            startupWatchdog = null;
        }
    }

    private void applyAudioEffects(int sessionId) {
        boolean eqEnabled = AudioEffectPrefs.isEqEnabled();
        AudioEqPreset preset = AudioEffectPrefs.getPreset();
        int[] custom = AudioEffectPrefs.getCustomBands();
        boolean eqApplied = eqController.attach(sessionId, eqEnabled, preset, custom);
        if (sessionId > 0 && eqEnabled && preset != AudioEqPreset.ORIGINAL) {
            eqSupportState = eqApplied ? SUPPORT_OK : SUPPORT_UNAVAILABLE;
        }
        int boostMb = AudioLoudnessPolicy.boostMillibels(AudioEffectPrefs.getLoudnessBoostPercent());
        boolean loudApplied = loudnessController.attach(sessionId, boostMb);
        if (sessionId > 0 && boostMb > 0) {
            loudnessSupportState = loudApplied ? SUPPORT_OK : SUPPORT_UNAVAILABLE;
        }
    }

    /** 少数设备 onPrepared 时 audioSessionId 仍是 0：进度轮询里补一次获取并应用，避免音效永远不生效。 */
    private void retryAudioEffectAttachIfNeeded() {
        if (currentAudioSessionId > 0 || !prepared) return;
        IjkMediaPlayer mp = player;
        if (mp == null) return;
        try {
            int sessionId = mp.getAudioSessionId();
            if (sessionId > 0) {
                currentAudioSessionId = sessionId;
                applyAudioEffects(sessionId);
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseAudioEffects() {
        currentAudioSessionId = 0;
        eqSupportState = SUPPORT_UNKNOWN;
        loudnessSupportState = SUPPORT_UNKNOWN;
        eqController.release();
        loudnessController.release();
    }

    private void releasePlayer() {
        cancelStartupWatchdog();
        DashPlaybackProxy proxy = audioStreamProxy;
        audioStreamProxy = null;
        if (proxy != null) {
            try {
                proxy.close();
            } catch (Throwable ignored) {
            }
        }
        //先释放上一实例的音效（绑在旧 audioSessionId 上），新实例 prepared 时会重新创建并套用偏好
        releaseAudioEffects();
        IjkMediaPlayer mp = player;
        player = null;
        nativeOwnerItem = null;
        prepared = false;
        playing = false;
        if (mp == null) return;
        if (currentPlayer == mp) currentPlayer = null;
        //只摘引用，native stop/release 交给 AUDIO_OPS：主线程不再等待解码线程 join。
        //旧实例与新实例可能短暂重叠，所有回调都用 thisPlayer/player 守卫（见 prepareAndPlay），
        //不会把旧实例的完成/错误推给新歌；听歌没有 Surface 单实例约束。
        retireNativePlayer(mp);
    }

    /** Serial native teardown shared by the queue service and the single-song page. */
    public static void retireNativePlayer(IjkMediaPlayer mp) {
        if (mp == null) return;
        AUDIO_OPS.execute(() -> {
            try {
                mp.stop();
            } catch (Throwable ignored) {
            }
            try {
                mp.release();
            } catch (Throwable ignored) {
            }
        });
    }

    // ==================== 通知 / MediaSession ====================

    @SuppressLint("UnspecifiedImmutableFlag")
    private Notification buildNotification() {
        VideoCard item = AudioQueue.get().current();
        String title = item != null && item.title != null ? item.title : "音频播放";

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle(title)
                .setContentText(notificationText(item))
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW);

        builder.addAction(0, "上一首", prevPending);
        builder.addAction(playing ? R.drawable.btn_player_pause : R.drawable.btn_player_play,
                playing ? "暂停" : "播放", togglePending);
        builder.addAction(0, "下一首", nextPending);
        builder.addAction(0, "关闭", stopPending);

        builder.setContentIntent(contentPending);
        return builder.build();
    }

    /** 通知正文（标题与进度）：buildNotification 与内容快照共用，保证两处永远同源 */
    private String notificationText(VideoCard item) {
        if (item == null) return "";
        return AudioQueue.get().positionText()
                + (item.upName != null && !item.upName.isEmpty() ? " · " + item.upName : "")
                + "  " + formatTime(positionMs) + " / " + formatTime(durationMs);
    }

    /**
     * 通知内容快照：内容没变就不重建、不重发（暂停挂后台时每 2 秒一次纯属浪费）。
     *
     * <p>位置只按 10 秒量化：此前直接把 {@link #notificationText}（含毫秒级进度）放进快照，
     * 播放中每 2 秒必变，等于每 2 秒一次 NotificationManager.notify() binder + 完整通知重建，
     * 后台听歌时是持续的主线程背压（ANR 放大器）。
     */
    private String notificationSnapshot() {
        VideoCard item = AudioQueue.get().current();
        String title = item != null && item.title != null ? item.title : "音频播放";
        String up = item != null && item.upName != null ? item.upName : "";
        int positionBucket = positionMs / 10000;
        return (playing ? 1 : 0) + "|"
                + title + "|"
                + AudioQueue.get().positionText() + "|"
                + up + "|"
                + positionBucket + "/" + durationMs;
    }

    /**
     * 5 个 PendingIntent 只在服务创建时建一次：系统内部按 (组件, action, requestCode) 复用，
     * 每次 getXxx 仍是一次 binder 往返，而进度 tick 每 2 秒就会走一遍 buildNotification
     */
    @SuppressLint("UnspecifiedImmutableFlag")
    private void initNotificationIntents() {
        prevPending = actionPending(ACTION_PREV, 1);
        togglePending = actionPending(ACTION_TOGGLE, 2);
        nextPending = actionPending(ACTION_NEXT, 3);
        stopPending = actionPending(ACTION_STOP, 4);
        Intent content = new Intent(this, AudioPlayerActivity.class);
        content.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        contentPending = PendingIntent.getActivity(this, 5, content,
                PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent actionPending(String action, int requestCode) {
        Intent intent = new Intent(this, AudioPlayerService.class).setAction(action);
        return PendingIntent.getService(this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void refreshNotification() {
        try {
            String snapshot = notificationSnapshot();
            if (snapshot.equals(lastNotificationSnapshot)) return;
            lastNotificationSnapshot = snapshot;
            notifyManager.notify(NOTIFICATION_ID, buildNotification());
        } catch (Throwable ignored) {
        }
    }

    private void initMediaSession() {
        if (Build.VERSION.SDK_INT < 21 || mediaSessionHelper != null) return;
        try {
            mediaSessionHelper = new MediaSessionHelper(this, "BiliClientAudio", new MediaSessionHelper.Callback() {
                @Override
                public void onPlay() {
                    mainHandler.post(() -> {
                        if (!playing && prepared) toggleInternal();
                    });
                }

                @Override
                public void onPause() {
                    mainHandler.post(() -> {
                        if (playing) toggleInternal();
                    });
                }

                @Override
                public void onSeekTo(long positionMs) {
                    mainHandler.post(() -> seekInternal((int) positionMs));
                }

                @Override
                public void onSkipToNext() {
                    mainHandler.post(() -> nextInternal(true));
                }

                @Override
                public void onSkipToPrevious() {
                    mainHandler.post(AudioPlayerService.this::previousInternal);
                }
            });
        } catch (Throwable t) {
            Logu.e("audio-service", "MediaSession 初始化失败: " + t);
        }
    }

    private void updateMediaSession() {
        if (mediaSessionHelper == null) return;
        VideoCard item = AudioQueue.get().current();
        mediaSessionHelper.setMetadata(item != null ? item.title : "", durationMs);
        mediaSessionHelper.setPlaybackState(playing, positionMs,
                AudioQueue.get().hasNext(), AudioQueue.get().hasPrevious());
    }

    // ==================== 进度轮询 / 耳机拔出 / 诊断 ====================

    private void startPositionSampleTimer() {
        if (positionSampleTimer != null) return;
        positionSampleTimer = new Timer("audio-position-sampler", true);
        positionSampleTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                try {
                    IjkMediaPlayer mp = player;
                    if (mp == null || !prepared || !playing || destroyed) return;
                    if (SystemClock.uptimeMillis() < positionSampleHoldUntilMs) return;
                    synchronized (positionSampleLock) {
                        if (!playing || destroyed) return;
                        if (SystemClock.uptimeMillis() < positionSampleHoldUntilMs) return;
                        positionMs = (int) Math.max(0, mp.getCurrentPosition());
                    }
                } catch (Throwable ignored) {
                    // 后台采样失败时保留上次值，下一轮（200ms 后）再试
                }
            }
        }, 100L, 200L);
    }

    private void startProgressTimer() {
        startPositionSampleTimer();
        if (progressTimer != null) return;
        progressTimer = new Timer();
        progressTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                try {
                    IjkMediaPlayer mp = player;
                    if (mp != null && prepared) {
                        //只在播放中刷新 positionMs：暂停时冻结时钟（否则 ijk 声道上冲会让暂停位置继续往前走）
                        if (playing) {
                            synchronized (positionSampleLock) {
                                if (playing) positionMs = (int) Math.max(0, mp.getCurrentPosition());
                            }
                        }
                        int d = (int) mp.getDuration();
                        if (d > 0) durationMs = d;
                    }
                } catch (Throwable ignored) {
                }
                //通知降频到 2 秒，避免每秒重建通知导致通知栏/锁屏卡顿
                mainHandler.post(() -> {
                    if (destroyed) return;
                    retryAudioEffectAttachIfNeeded();
                    refreshNotification();
                    updateMediaSession();
                    notifyState();
                    persistProgressIfDue();
                });
            }
        }, 1000, NOTIFY_INTERVAL_MS);
    }

    private void stopProgressTimer() {
        clearAbLoop();
        if (positionSampleTimer != null) {
            positionSampleTimer.cancel();
            positionSampleTimer = null;
        }
        if (progressTimer != null) {
            progressTimer.cancel();
            progressTimer = null;
        }
    }

    /** 进度落盘节流：5 秒一次，避免每秒写 SharedPreferences */
    private long lastPersistAt = 0L;

    private void persistProgressIfDue() {
        long now = System.currentTimeMillis();
        if (now - lastPersistAt < 5000) return;
        lastPersistAt = now;
        persistProgressNow();
    }

    /**
     * 写本地续播记录：下次在同一收藏夹点「听全部」时用来定位到这首、这个位置。
     *
     * <p>只存 aid/cid/位置这类标识，不存播放地址（会过期）；隐私模式、位置过小、
     * 已经播到结尾的判断都在 {@link AudioProgressStore#save} 里。
     */
    private void persistProgressNow() {
        try {
            AudioQueue queue = AudioQueue.get();
            VideoCard item = queue.current();
            if (item == null || !queue.isActive() || item.cid <= 0) return;
            AudioProgressStore.Progress progress = new AudioProgressStore.Progress();
            progress.mediaId = queue.getMediaId();
            progress.order = queue.getOrder();
            progress.folderName = queue.getFolderName();
            progress.index = queue.getIndex();
            progress.aid = item.aid;
            progress.cid = item.cid;
            progress.positionMs = positionMs;
            progress.durationMs = durationMs;
            progress.title = item.title;
            progress.upName = item.upName;
            progress.cover = item.cover;
            AudioProgressStore.save(progress);
        } catch (Throwable t) {
            diag("保存听歌进度失败: " + errorCategory(t));
        }
    }

    private void registerNoisyReceiver() {
        if (noisyRegistered) return;
        noisyReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())
                        && playing && prepared) {
                    mainHandler.post(AudioPlayerService.this::toggleInternal);
                }
            }
        };
        try {
            registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyRegistered = true;
        } catch (Throwable t) {
            Logu.e("audio-service", "注册耳机拔出监听失败: " + t);
        }
    }

    private void unregisterNoisyReceiver() {
        if (!noisyRegistered || noisyReceiver == null) return;
        try {
            unregisterReceiver(noisyReceiver);
        } catch (Throwable ignored) {
        }
        noisyRegistered = false;
        noisyReceiver = null;
    }

    private void notifyState() {
        for (Listener listener : sListeners) {
            try {
                listener.onAudioStateChanged();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 诊断日志：logcat 立即写；文件写盘入 DIAG_OPS 单线程，避免主线程同步 FileWriter（ANR 放大器） */
    private void diag(String message) {
        Log.e(TAG, message);
        final String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date())
                + " " + message + "\n";
        final Context appContext = getApplicationContext();
        DIAG_OPS.execute(() -> writeDiagLine(appContext, line));
    }

    private static void writeDiagLine(Context context, String line) {
        try {
            File file = new File(context.getExternalFilesDir(null), "audio-debug.log");
            if (file.length() > 512 * 1024) file.delete();
            FileWriter writer = new FileWriter(file, true);
            writer.write(line);
            writer.close();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 只记录脱敏后的安全主机名：不输出 userinfo、路径、查询串或签名参数；
     * 主机名出现可疑字符时直接返回占位符，避免日志夹带原始 URL 片段。
     */
    private static String safeLogHost(String url) {
        if (url == null) return "null";
        try {
            okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(url);
            if (parsed == null || parsed.host() == null) return "?";
            String host = parsed.host();
            if (host.isEmpty() || host.length() > 253) return "?";
            for (int i = 0; i < host.length(); i++) {
                char c = host.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == '.' || c == '-';
                if (!ok) return "?";
            }
            return host;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 固定错误类别：只按异常类型归类，不拼接可能含签名 URL/跳转地址/响应体的异常 message。 */
    private static String errorCategory(Throwable t) {
        if (t == null) return "unknown";
        if (t instanceof OutOfMemoryError) return "out_of_memory";
        if (t instanceof java.net.SocketTimeoutException) return "timeout";
        if (t instanceof java.net.UnknownHostException) return "unknown_host";
        if (t instanceof java.net.ConnectException) return "connect";
        if (t instanceof javax.net.ssl.SSLException) return "tls";
        if (t instanceof java.io.FileNotFoundException) return "file_missing";
        if (t instanceof java.io.IOException) return "io";
        if (t instanceof org.json.JSONException) return "json";
        if (t instanceof SecurityException) return "security";
        if (t instanceof IllegalArgumentException) return "invalid_argument";
        if (t instanceof IllegalStateException) return "illegal_state";
        String name = t.getClass().getSimpleName();
        return name.isEmpty() ? "error" : name;
    }

    private static String formatTime(int ms) {
        int totalSec = Math.max(ms, 0) / 1000;
        return String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60);
    }
}

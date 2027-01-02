package com.RobinNotBad.BiliClient.activity.player;

import static android.media.AudioManager.STREAM_MUSIC;
import static com.RobinNotBad.BiliClient.util.NetWorkUtil.USER_AGENT_WEB;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.ActivityNotFoundException;
import android.net.Uri;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.PorterDuff;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.AnimationDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.player.PlayerLayout;
import com.RobinNotBad.BiliClient.ui.player.PlayerButtonLayer;
import com.RobinNotBad.BiliClient.ui.player.PlayerSideButtonSizing;
import com.RobinNotBad.BiliClient.source.play.LiveHttpsRelay;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.RequestCancellation;
import com.RobinNotBad.BiliClient.service.DashPlaybackProxy;
import com.RobinNotBad.BiliClient.service.dash.IndexedDashCore;
import com.RobinNotBad.BiliClient.service.dash.DashReadFailure;
import com.RobinNotBad.BiliClient.service.dash.IndexedDashSeekQueue;
import com.RobinNotBad.BiliClient.model.DashPlaybackSelection;
import com.RobinNotBad.BiliClient.util.DashCoreTrace;
import com.RobinNotBad.BiliClient.activity.InteractionDebugActivity;
import com.RobinNotBad.BiliClient.activity.cast.CastRemoteActivity;
import com.RobinNotBad.BiliClient.adapter.QualitySelectorAdapter;
import com.RobinNotBad.BiliClient.adapter.ViewPointAdapter;
import com.RobinNotBad.BiliClient.api.CastApi;
import com.RobinNotBad.BiliClient.api.ConfInfoApi;
import com.RobinNotBad.BiliClient.cast.CastDeviceDialog;
import com.RobinNotBad.BiliClient.cast.CastSession;
import com.RobinNotBad.BiliClient.helper.MediaSessionHelper;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.api.VideoPollApi;
import com.RobinNotBad.BiliClient.model.VideoPoll;
import com.RobinNotBad.BiliClient.util.KeyActionBinder;
import com.RobinNotBad.BiliClient.util.NetworkPlaybackQuality;
import com.RobinNotBad.BiliClient.util.PlaybackQualityPolicy;
import com.RobinNotBad.BiliClient.util.FixedPlaybackQuality;
import com.RobinNotBad.BiliClient.util.PlayerSeekPolicies;
import com.RobinNotBad.BiliClient.util.PlayerViewportPolicy;
import com.RobinNotBad.BiliClient.util.VideoMetaManager;
import com.RobinNotBad.BiliClient.api.BangumiApi;
import com.RobinNotBad.BiliClient.api.DanmakuApi;
import com.RobinNotBad.BiliClient.api.HistoryApi;
import com.RobinNotBad.BiliClient.api.InteractionVideoApi;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.api.PlaybackQualityInventory;
import com.RobinNotBad.BiliClient.api.VideoInfoApi;
import com.RobinNotBad.BiliClient.event.SnackEvent;
import com.RobinNotBad.BiliClient.model.Collection;
import com.RobinNotBad.BiliClient.model.DanmakuElem;
import com.RobinNotBad.BiliClient.model.DmSegMobileReply;
import com.RobinNotBad.BiliClient.model.HighEnergyData;
import com.RobinNotBad.BiliClient.model.InteractionVideoData;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.Subtitle;
import com.RobinNotBad.BiliClient.model.SubtitleLink;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.model.ViewPoint;
import com.RobinNotBad.BiliClient.service.PlaybackService;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.StateLayer;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.HighEnergyProgressBar;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.CookieGenerator;
import com.RobinNotBad.BiliClient.util.LoadStageTracker;
import com.RobinNotBad.BiliClient.util.LegacyDanmakuXml;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MediaVolumeRestorer;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.NetworkCallScope;
import com.RobinNotBad.BiliClient.util.PlayerSentinel;
import com.RobinNotBad.BiliClient.util.PressFeedback;
import com.RobinNotBad.BiliClient.util.ProgressDiag;
import com.RobinNotBad.BiliClient.util.ProtobufParser;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.RobinNotBad.BiliClient.util.MediaStreamVolume;
import com.RobinNotBad.BiliClient.util.VolumeKeyHelper;
import com.google.android.material.snackbar.Snackbar;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Timer;
import java.util.TimerTask;
import java.util.regex.Pattern;

import master.flame.danmaku.controller.DrawHandler;
import master.flame.danmaku.controller.IDanmakuView;
import master.flame.danmaku.danmaku.loader.ILoader;
import master.flame.danmaku.danmaku.loader.android.DanmakuLoaderFactory;
import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.Duration;
import master.flame.danmaku.danmaku.model.DanmakuTimer;
import master.flame.danmaku.danmaku.model.IDanmakuIterator;
import master.flame.danmaku.danmaku.model.IDanmakus;
import master.flame.danmaku.danmaku.model.IDisplayer;
import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.danmaku.model.android.Danmakus;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.danmaku.util.DanmakuUtils;
import master.flame.danmaku.danmaku.parser.IDataSource;
import master.flame.danmaku.danmaku.parser.android.BiliDanmukuParser;
import master.flame.danmaku.danmaku.parser.android.BiliProtobufDanmakuParser;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import com.RobinNotBad.BiliClient.model.ClipInfo;
import com.RobinNotBad.BiliClient.util.DanmakuTimestampUtil;
import com.RobinNotBad.BiliClient.util.SegmentSkipController;
import com.RobinNotBad.BiliClient.util.SegmentSkipMode;
import master.flame.danmaku.ui.widget.DanmakuTouchHelper;
import master.flame.danmaku.ui.widget.DanmakuView;
import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

public class PlayerActivity extends Activity implements IjkMediaPlayer.OnPreparedListener {
    //主线程写、DFM 绘制线程与缓存线程读：不加 volatile 时回调线程可能读到过期值
    //（旧代码里表现出来就是 prepared 回调读到 null 的 mDanmakuView，线上 2 例 NPE）
    private volatile boolean destroyed = false;

    private volatile IjkMediaPlayer ijkPlayer;
    private volatile DanmakuView mDanmakuView;
    private volatile DanmakuContext mContext;

    private SurfaceView surfaceView;
    private TextureView textureView;
    // Only this Activity instance; never change the selected display mode in preferences.
    private boolean legacyStartupSurfaceFallback;
    private SurfaceTexture mSurfaceTexture;
    //TextureView 模式下包给 IjkMediaPlayer 的 Surface 必须显式释放：
    //每次换源/切P/清晰度都会 new 一个，只依赖 finalizer 回收会累积 BufferQueue（native 显存 + fd），
    //长时间切换后进程地址空间被吃光，新线程的 4MB 栈 mmap 失败即 OOM: pthread_create failed
    private Surface ijkSurface;

    private SubtitleLink[] subtitleLinks = null;
    private volatile Subtitle[] subtitles = null;
    private volatile int subtitle_curr_index;
    private volatile float subtitle_delta;
    private final PlayerSubtitlePreference.Session subtitleSession = new PlayerSubtitlePreference.Session();

    private RelativeLayout layout_control, layout_top, layout_video, layout_card_bg, layout_audio_only;
    private RelativeLayout bottom_text_bar;
    /**
     * 控制层是否使用 1.3.9 的旧版布局（设置项 {@code player_ui_legacy_control}）。
     * 只影响布局与换肤，不参与任何播放/交互逻辑。
     */
    private boolean legacy_control_layout;
    private LinearLayout layout_speed, layout_volume, right_control, loading_info, left_control, bottom_control;
    private RelativeLayout bottom_buttons;
    private HorizontalScrollView right_second;
    private LinearLayout card_subtitle, card_danmaku_send, card_page_selector, card_quality_selector, card_viewpoint_selector;

    private ImageView img_loading;
    private AnimationDrawable anim_loading;
    private ImageButton btn_control, btn_danmaku, btn_loop, btn_rotate, btn_menu, btn_subtitle, btn_danmaku_send,
            btn_audio_only, btn_page_selector, btn_auto_next, btn_quality, btn_viewpoint, btn_debug;
    private HighEnergyProgressBar seekbar_progress;
    private SeekBar seekbar_speed, seekbar_volume;
    private TextView text_progress, text_online, text_volume, loading_text0, loading_text1, text_speed, text_newspeed,
            text_newvolume, button_seek_back, button_seek_forward;
    /** 加载阶段可视化卡片（实验室开关，默认隐藏）：显示当前卡在哪个环节及各步耗时 */
    private View loading_trace;
    private TextView loading_trace_text;
    public TextView text_title, text_subtitle, text_audio_title, text_audio_subtitle;

    private Timer progressTimer, speedTimer, loadingTimer, onlineTimer;
    private Handler mainHandler;
    private final PlaybackStartup startup = new PlaybackStartup(new Handler(Looper.getMainLooper()));
    private boolean refreshingSource;
    private long prepareStarted;
    private boolean waitingForFrame;
    private final FirstFrameLoading firstFrameLoading = new FirstFrameLoading(
            new Handler(Looper.getMainLooper()), this::hideLoadingIfIdle);
    /** 定时关闭到期时刻（elapsedRealtime，0 = 未启用）；视频播放归本页所有，到点直接 finish() */
    private long sleepTimerDeadline = 0;
    private final Runnable sleepTimerRunnable = () -> {
        sleepTimerDeadline = 0;
        MsgUtil.showMsg("定时关闭：退出播放");
        //与用户手动返回同一路径（finish 里会暂停、回传进度、停 PlaybackService）
        finish();
    };
    private String video_url, danmaku_url;
    private String dashAudio;
    private java.util.List<String> videoCandidates, audioCandidates;
    // Per resolved representation, not per IJK instance: decoder retry must not reset this.
    private final LegacyUgcMirror legacyUgcMirror = new LegacyUgcMirror();
    private final NativeSingleFileFallback nativeSingleFileFallback = new NativeSingleFileFallback();


    private void adoptVideoSource(PlayerData data) {
        nativeSingleFileFallback.sourceChanged();
        video_url = data.videoUrl;
        actualQuality = data.actualQn;
        currentQuality = actualQuality > 0 ? actualQuality : data.qn;
        if (data.requestedQn > 0) requestedQuality = data.requestedQn;
        dashAudio = data.dashData == null ? null : data.audioUrl;
        videoCandidates = data.videoUrls;
        bindLegacyUgcMirror();
        audioCandidates = data.audioUrls;
        indexedDash = data.indexedDash;
    }
    private DashPlaybackProxy dashProxy;
    private DashPlaybackSelection indexedDash;
    private IndexedDashCore indexedDashCore;
    private IndexedDashSeekQueue indexedDashSeekQueue;
    private IjkMediaPlayer indexedDashSeekPlayer;
    private DashCoreTrace dashCoreTrace;

    private long dashStartupPositionMs() {
        if (pendingExplicitSeekMs > 0) return pendingExplicitSeekMs;
        boolean explicit = pendingProgressHint != null && !pendingProgressHint.isEmpty();
        return progress_history > 5 && (explicit || SharedPreferencesUtil.getBoolean("player_from_last", true))
                ? progress_history : 0;
    }

    private static IndexedDashCore.Track coreTrack(DashPlaybackSelection.Track track) {
        return new IndexedDashCore.Track(track.urls, track.bandwidth, track.codecs, track.initialization, track.indexRange);
    }

    private void attachIndexedDashSeekQueue(IjkMediaPlayer player) {
        clearIndexedDashSeekQueue();
        if (indexedDashCore == null || !indexedDashCore.optedIntoParallelExperiment()) return;
        final Handler handler = mainHandler == null ? new Handler(Looper.getMainLooper()) : mainHandler;
        IndexedDashSeekQueue q = new IndexedDashSeekQueue(position -> {
            if (!destroyed && ijkPlayer == player) player.seekTo(position);
        }, new IndexedDashSeekQueue.Timer() {
            @Override public void schedule(Runnable task, long delayMs) { handler.postDelayed(task, delayMs); }
            @Override public void cancel(Runnable task) { handler.removeCallbacks(task); }
        }, (kind, position) -> dashCoreEvent(kind, position, 0, 0));
        indexedDashSeekPlayer = player;
        indexedDashSeekQueue = q;
        player.setOnSeekCompleteListener(m -> {
            if (!destroyed && ijkPlayer == player && indexedDashSeekQueue == q) q.onNativeComplete();
        });
    }

    private void clearIndexedDashSeekQueue() {
        IndexedDashSeekQueue q = indexedDashSeekQueue;
        indexedDashSeekQueue = null;
        indexedDashSeekPlayer = null;
        if (q != null) q.close();
    }

    private DashReadFailure dashDemand() {
        if (dashAudio == null) return null;
        return indexedDashCore != null ? indexedDashCore.demand() : dashProxy != null ? dashProxy.demand() : null;
    }

    /** Sample eligibility applies ONLY to the current Indexed DASH native/proxy pair. */
    private boolean mayObserveIndexedCompletion(IjkMediaPlayer player, IndexedDashCore core, long generation) {
        if (core == null || core != indexedDashCore || player == null || player != ijkPlayer
                || destroyed || !isPrepared || !isPlaying || userPaused || finishWatching || playerError
                || refreshingSource || !isOnlineVideo || isLiveMode || isThirdPartyPlayback || isAudioOnlyMode
                || dashAudio == null || castStarted || questionShown || pendingPausedSeekMs >= 0 || foregroundRepaintResumePosition >= 0
                || pausedRepaintPlayer != null || seekHoldTargetMs >= 0 || !seekGuard.isSettled(generation)) return false;
        IndexedDashSeekQueue q = indexedDashSeekQueue;
        return q == null || indexedDashSeekPlayer == player && !q.isAwaitingNative();
    }

    private DashReadFailure prematureIndexedStop() {
        DashReadFailure demand = indexedDashCore == null || ijkPlayer == null ? null : dashDemand();
        return demand != null && demand.isPrematureNativeStop() ? demand : null;
    }

    private void submitNativeSeek(IjkMediaPlayer player,long position) {
        DashReadFailure demand = dashDemand();
        if (demand != null && player == ijkPlayer) demand.reset();
        IndexedDashSeekQueue q = indexedDashSeekQueue;
        if (q != null && indexedDashSeekPlayer == player) q.request(position);
        else player.seekTo(position);
    }

    private void dashCoreEvent(String kind, long a, long b, long c) {
        if (dashCoreTrace != null) dashCoreTrace.player(kind, a, b, c);
    }
    //MediaSession 的类型被隔离在 MediaSessionHelper 里（API21+ 才加载）：
    //PlayerActivity 自身不能再出现 android.media.session.* 签名，否则 EventBus 反射会在 4.4 上崩
    private MediaSessionHelper mediaSessionHelper;

    private boolean isPlaying, isPrepared, hasDanmaku,
            isOnlineVideo, isLiveMode, isDanmakuVisible;
    private final PlaybackSeekGuard seekGuard = new PlaybackSeekGuard();
    private boolean menu_opened = false;
    /**
     * 本页是否发起过投屏。
     *
     * <p>发起过之后不再写本地进度：手机端是暂停状态，退出播放页时报的位置是"投屏前"的旧位置，
     * 会把电视上已经看到的进度覆盖回去。投屏期间的观看进度留给后续版本用电视位置上报。
     */
    private boolean castStarted = false;
    private boolean isAudioOnlyMode = false;
    private boolean isLocalAudioFile = false; // 标记是否为本地音频文件

    private int video_all, video_now_last;
    //画面区域尺寸缓存：上一次已知有效的源视频宽高 + 上一次真正落盘的布局尺寸
    //（回前台补算时源尺寸可能报 0；尺寸没变则不重排，避免闪一下）
    private int lastSourceVideoWidth, lastSourceVideoHeight;
    private int lastAppliedVideoWidth, lastAppliedVideoHeight;
    private int lastAppliedScreenWidth, lastAppliedScreenHeight;
    //进入视频默认缩放倍率：每个新视频（MPPrepare 重建时重置）只应用一次，
    //之后用户的手动缩放/复位不受影响，换P/重进重新按设置值应用。
    private boolean defaultZoomApplied = false;
    //video_now 由 progressTimer 在后台线程写，退出路径（onPause/onStop/onDestroy，主线程）要读它做兜底上报，
    //必须 volatile，否则主线程可能读到 0 或旧值，上报的位置就是错的
    private volatile int video_now;
    //无极调音：0~1 的软件增益，和系统音量是乘算关系（系统音量 100% 时，50% 增益就是半音量）
    //只在 ijk 侧出手，不碰系统音量——手表上系统音量往往只有 3~15 档，靠它调不出"35%"这种值
    private float volumeGain = 1f;
    /** 静音起播（系统音量置零模式）保存的原媒体音量，>=0 表示退出时需要还原；用户一旦主动调音即置 -1 放弃还原 */
    private int savedMediaVolumeForMute = -1;
    /** 音量键：短按系统音量 ±1 档 + 居中提示，按住 600ms 弹无极调音 */
    private VolumeKeyHelper volumeKeyHelper;
    private boolean surfaceNeedsRebind;
    private IjkMediaPlayer playingSurfaceForegroundPlayer;
    private boolean stoppedInBackground;
    private boolean checkTextureOnPlay;
    private boolean hasTextureFrame;
    private boolean hasRenderedVideo;
    private IjkMediaPlayer pausedLocalForegroundPlayer;
    private boolean pausedForegroundRepaint;
    private boolean pausedRepaintWaitForTexture;
    private boolean pausedRepaintSeekSettled;
    private long retainedPausedFrameTarget = -1;
    // Keep native audio muted even after the asynchronous pause of this probe.
    private boolean probedRetainedPausedFrame;
    private final Runnable retainedPausedFrameFallback = this::seekAfterRetainedPausedFrameProbe;
    private final PausedSurfaceRenderTail pausedSurfaceRenderTail = new PausedSurfaceRenderTail();
    private long textureFrameSerial;
    private Runnable textureResumeProbe;
    private boolean awaitingPlaybackSurface;
    private IjkMediaPlayer pausedRepaintPlayer;
    private long foregroundRepaintResumePosition = -1;
    private IjkMediaPlayer mutedAfterRepaintPauseFailure;
    private IjkMediaPlayer mutedAfterSurfaceRenderTail;
    private final Runnable finishPausedRepaintCallback = this::finishPausedRepaint;
    private final Runnable pausedRepaintTimeout = this::finishPausedRepaint;
    private boolean livePausedForBackground;
    private boolean liveReconnectPending;
    private LiveRouteAttempt liveRouteAttempt;
    private LiveOpenEvidence liveOpenEvidence;
    private interface LiveRelayFactory { LiveHttpsRelay start(String route) throws IOException; }
    private LiveRelayFactory liveRelayFactory = LiveHttpsRelay::start;
    private LiveHttpsRelay liveRelay;
    private boolean liveReconnectDeferred;
    private final MidstreamPlaybackWatchdog midstreamWatchdog = new MidstreamPlaybackWatchdog();
    private boolean isBuffering;
    private boolean bufferingOverlayVisible;
    private int bufferingStartPosition;
    private View videoAspectMask;
    private boolean videoAspectKnown;
    /**
     * 用户是否主动处于暂停态。
     *
     * <p>不能用 isPlaying 代替：onPrepared 里 isPlaying 要到最后才置 true，起播那一刻它也是 false。
     * DFM 的 start()/seekTo() 在 DrawHandler 里都会落到 RESUME 分支、把绘制线程重新拉起来，
     * 所以暂停态下每次动它的时间轴之后，都要按这个标记把它再压回去——否则就是"暂停了弹幕还在滚"。
     */
    private boolean userPaused = false;
    /** 页面是否在后台：onPrepared 迟到时用它兜住"弱网下退后台/熄屏后自动起播出声"（B-01） */
    private volatile boolean inBackground = false;
    /** 暂停态跳转的目标位置：部分 ijk 版本对"暂停中 seek"只记住不落地，恢复播放前再补一次 */
    private long pendingPausedSeekMs = -1;
    private long retirementGeneration;
    private long progress_history;
    /**
     * 「从指定时刻起播」的目标（毫秒，0 = 没有）。来自评论区时间戳、章节这类用户明确点的时间点，
     * 与观看历史不是一回事：优先级更高，且只在第一次 onPrepared 用一次。
     */
    private long pendingExplicitSeekMs;

    private String progress_str;
    /** 评论时间戳跳转的专属提示；非空时起播后跳到指定位置并显示它，用完清空 */
    private String pendingProgressHint;
    /** 调音面板打开时是否由本面板暂停了播放（决定关闭面板时是否恢复） */
    private boolean pausedByVolumePanel = false;
    /** 静音起播：起播后提示一次「当前静音播放」 */
    private boolean muteStartHint = false;

    //番剧维度随 Intent 进入，播放中周期上报需要（epid=0 即普通视频）
    private boolean isBangumi;
    private long epid = 0;
    private long seasonId = 0;
    private int seasonType = 0;
    private String bvid = "";

    /**
     * 第三方番剧源播放：请求头与 B 站链路完全隔离。
     *
     * <p>为空表示走原来的 {@code PlayerApi.mediaHeadersFor}（B 站 Referer/UA/Cookie），字节不变。
     * 非空时只用这份白名单头，绝不附加 B 站 Cookie。
     */
    private java.util.Map<String, String> thirdPartyHeaders = java.util.Collections.emptyMap();
    /** 是否第三方播放（失败文案与重试提示要与 B 站区分） */
    private boolean isThirdPartyPlayback = false;
    private boolean isImportedVideo;
    /** 第三方播放失败提示只弹一次，避免错误码刷屏 */
    private boolean thirdPartyErrorHintShown = false;
    /** 本次播放对应的线路 ID：播放器报错时据此自动屏蔽线路 */
    private String thirdChannelKey = "";
    /** 自动选线模式：播放报错时回传选集页，自动换下一条可用线路重试同一集 */
    private boolean thirdAutoRetry = false;
    /** 已经请求过自动换线：finish() 时把失败标记带回上一页，且避免错误码重复触发 */
    private boolean thirdAutoRetryRequested = false;
    private boolean thirdFirstFrameConfirmed;
    private long thirdSessionSequence;
    private long nextThirdMetadataCheck;
    /** 第三方弹幕匹配参数（番剧名 + 集号）；为空表示不尝试 */
    private String thirdDanmakuTitle = "";
    private int thirdDanmakuEpisode = 0;
    private boolean thirdDanmakuTried = false;
    /** 第三方弹幕首次拉取失败后的补拉延迟；只补拉一次，不是定时重试 */
    private static final long THIRD_DANMAKU_RETRY_MS = 10_000L;
    /** 挂在 layout_control 上的第三方弹幕补拉任务：退出页面必须摘掉，否则 10s 内持有整棵 View 树。 */
    private volatile Runnable thirdDanmakuRetryRunnable;

    //番剧片头/片尾跳过：片段随取流结果经 Intent 进入，档位来自设置项。
    //判定挂在既有的 250ms 进度 tick 上（见 progressChange），不新增定时器、不新增网络请求
    private SegmentSkipController clipSkipController = null;
    private View clipSkipCard;
    private TextView clipSkipText;
    //「仅显示」档位下已经提示过的片段结束位置，避免每个 tick 都弹一次
    //（volatile：写它的进度 tick 与换清晰度/换P后新建的 Timer 不是同一个线程）
    private volatile long clipHintShownForMs = -1;
    //跳过按钮当前是否已显示：只有状态变化时才更新 UI，避免每 250ms 都往主线程投任务
    private volatile boolean clipCardShown = false;

    //空降弹幕：最近一次弹幕命中回调解析出的目标位置（-1 表示这次没有可跳转的时间点）
    private long danmakuHitTargetMs = -1;

    //「新版弹幕获取失败」提示只弹一次：downdanmu() 会在每次 onPrepared 上重跑
    //（换P/换清晰度/重试都会触发），每次都弹就变成"一直弹窗"
    private boolean danmakuFallbackTipShown = false;

    /** 超大弹幕保护的阈值（条）：只在设置里打开「超大弹幕保护」时生效，默认不改变行为 */
    private static final int DANMAKU_AUTO_LOAD_LIMIT = 5000;
    /** 已因保护跳过自动加载，等用户点弹幕按钮手动加载 */
    private boolean danmakuLoadSuppressed = false;
    /** 本次装载是用户手动点出来的：不再受保护阈值拦截 */
    private boolean danmakuManualLoadRequested = false;
    /** 当前弹幕分段拉取的取消令牌：退出播放页时取消，不再请求剩余分段 */
    private volatile RequestCancellation danmakuCancellation;

    /**
     * 空降弹幕的样式：琥珀金 + 「[跳]」前缀 + 字号放大 15%。
     * 目的是让含时间点的弹幕一眼能从普通弹幕里分出来——否则用户根本不知道该点哪一条。
     * 颜色选琥珀金而不是应用主题粉：弹幕要压在视频画面上，需要与常见画面色都拉开对比。
     */
    private static final BiliProtobufDanmakuParser.TimestampHighlighter AIRBORNE_HIGHLIGHTER =
            new BiliProtobufDanmakuParser.TimestampHighlighter() {
                @Override
                public boolean isTimestamp(String text) {
                    return DanmakuTimestampUtil.hasTimestamp(text);
                }

                @Override
                public int color() {
                    return 0xFFFFD24D;
                }

                @Override
                public String prefix() {
                    //用纯文本前缀而不是 emoji/箭头符号：minSdk 19 的老设备上 emoji 有渲染成方块的风险
                    return "[跳]";
                }

                @Override
                public float sizeScale() {
                    return 1.15f;
                }
            };
    //周期上报节流：记录上次上报的视频位置，推进超过阈值才再报，避免 250ms tick 打爆接口
    private long lastReportedProgressMs = -1;
    //5 秒与 PiliPlus 一致（它按播放位置每 +5s 发一次心跳），服务端记录更接近"退出那一刻"
    private static final long PROGRESS_REPORT_INTERVAL_MS = 5000;
    /**
     * 番剧进度的最小上报位置（秒）。低于它的位置没有续播价值，写上去只会把服务端已有记录覆盖掉。
     *
     * <p>这条守卫来自真机诊断日志：攻壳 SAC（整季共享 aid）续播失败 → 从头播 → 用户很快退出 →
     * 上报 progress=1 把观看记录里原本 691s 的那条覆盖成了 1s，之后连"回落到观看记录"这条
     * 兜底路径也一起失效，形成不可自愈的循环。不拦的话，任何一次"打开即退出"都会破坏记录。
     */
    private static final long MIN_PGC_REPORT_SECONDS = 5;
    //兜底上报（onPause/onStop/onDestroy）去重：记录已上报的秒数，避免三连发写同一个位置
    private long lastReportedProgressSec = -1;
    //未登录只提示一次，否则每隔一个上报周期刷一条日志
    private boolean notLoggedInWarned = false;
    //进度端到端自检：播放到 25 秒时回读一次服务端，确认上报是否真的落库（诊断用，只做一次）
    private boolean diagReadbackDone = false;

    //弹幕跳转请求：弹幕尚未 prepare 时 DanmakuView.seekTo 会被丢弃，先记住位置等 prepared 回调补做
    private long pendingDanmakuSeekMs = -1;
    //弹幕校正冷却：seekDanmakuTo 会刷新它，避免 seek 期间反被拉回旧位置
    private long lastDanmakuSyncMs = 0;
    //兜底纠偏：只有"极端偏差"（>2s）且持续 3 秒（12 个 250ms tick）才动一次手，20 秒内不再纠。
    //阈值这么宽是因为每纠一次都会被用户看成"弹幕整体跳一下"——2s 以内的小偏差宁可不纠
    private static final long DANMAKU_EXTREME_DRIFT_MS = 2000;
    private static final int DANMAKU_EXTREME_CONFIRM = 12;
    private static final long DANMAKU_EXTREME_COOLDOWN_MS = 20000;
    private int danmakuExtremeTickCount = 0;
    //停顿检测：DFM 的时钟是墙钟驱动的（mTimeBase + SystemClock），画面卡住（缓冲）时它照走，
    //恢复后整场就多走一段、且不会自己回来。靠"播放器位置有没有前进"识别停顿，恢复时重 base 一次。
    private long lastDanmakuTickPos = -1;
    private long lastDanmakuTickWall = 0;
    private boolean danmakuStalled = false;
    //同步诊断日志节流：每 5 秒一条，真机上直接看两个时间差多少
    private long lastDanmakuDiagMs = 0;
    //诊断（同上日志）：上一次采样的两个位置，用来算"这段时间里各自走了多少"，
    //只有增量才看得出"弹幕时钟速度是否等于 播放器速度×倍速"
    private long lastDanmakuDiagPlayer = -1;
    private long lastDanmakuDiagDanmaku = -1;
    //seek 落点校正：ijk 的 seek 会落在目标位置前最近的关键帧上并从关键帧起播（本工程预编译
    //native 无 accurate-seek），而 seekDanmakuTo 把弹幕对齐到"请求位置"——真机实测续播 28000ms
    //时播放器实际从 24872ms 起播，弹幕因此整体超前 3.4s，且因 20s 冷却一直无人纠偏。
    //窗口期内检测到真实偏差就立即按实际落点重新对齐，不等冷却
    private static final long DANMAKU_LANDING_WINDOW_MS = 8000;
    //窗口开头的宽限期：ijkPlayer.seekTo 返回后旧解码流水线还会推进几百毫秒，这期间
    //getCurrentPosition 报的是旧流位置而非落点，不能拿去对齐。
    //提到 1200ms：DFM 的 seek 要等一次 RESUME 把 mTimeBase 重新定好，600ms 时读到的有时还是旧值
    private static final long DANMAKU_LANDING_GRACE_MS = 1200;
    //落点校正与卡顿纠偏共用的最小有效偏差：实测两个时钟差低于它时弹幕其实没偏，
    //此时 seek 只会白白清一次屏（真机观测到启动期 431ms"卡顿"的误触发）
    private static final long DANMAKU_REALIGN_MIN_DRIFT_MS = 800;
    //===== 跳转落地保持（对齐 RE 2026-12-05 的 SeekSettleHoldPolicy 判据）=====
    /** 读数离目标在这个范围以内就算"已落地"，与弹幕落点容差同一量级 */
    private static final int SEEK_HOLD_TOLERANCE_MS = 3000;
    /** 最多钉多久：seek 真失败时不能一直骗自己，超时就认账 */
    private static final long SEEK_HOLD_MAX_MS = 4000L;
    /** 最近一次用户跳转的目标位置（负数 = 没有待落地的跳转） */
    private long seekHoldTargetMs = -1L;
    /** 发起跳转时的位置：用来判断读数是否还在起点那一侧 */
    private long seekHoldFromMs;
    /** 保持截止时刻（elapsedRealtime 口径） */
    private long seekHoldUntilWall;
    //单次 seek 会话里落点校正的最多次数：连纠这么多次仍不收敛就判定"seek 修不掉这条偏移"
    private static final int DANMAKU_LANDING_MAX_CORRECTIONS = 2;
    //落点校正窗口截止时刻：seekDanmakuTo 里刷新，progressTimer 的 tick 里消费
    private long danmakuLandingCheckUntil = 0;
    //落点校正止损状态（真机 PJZ110 实测：弹幕时钟恒定超前 41s，每纠一次 1 秒内又回到 41s，
    //0.5~1.5 秒清一次屏 —— 说明"读到的弹幕时钟"和"seekTo 修的时钟"不是同一个源，再纠也没用）
    private int landingCorrectionCount = 0;
    private long landingLastCorrectionDiff = 0;
    private boolean landingCorrectionDisabled = false;
    //缓冲期弹幕暂停标记：只有 BUFFERING_START 真的把弹幕暂停了才置位，
    //BUFFERING_END 按这个标记恢复，而不是再看 isPlaying——两个事件的时序与
    //isPlaying 的改写交叉时，会出现"暂停了没人恢复"，表现为弹幕突然不再滚动
    private boolean danmakuPausedByBuffering = false;

    // ---------- 弹幕消失取证与自愈（2026-11-05）----------
    //现场：播放中整屏弹幕消失、不会自行恢复、手动开关一次弹幕按钮就回来。
    //开关按钮做的是 show()（清掉 DFM 的隐藏态 mIsHidden）+ seekTo()（重置 mTimeBase、重启更新线程），
    //所以"能靠开关恢复"说明数据仍在 danmakuList 里，问题出在引擎状态（暂停/隐藏/时钟停摆）。
    //心跳每 5 秒一条 W 级日志；看门狗在"播放中但弹幕时钟连续 3 秒不前进"时自动做一次同样的事。
    private static final long DM_HEARTBEAT_INTERVAL_MS = 5000;
    private static final long DM_CLOCK_STALL_MS = 3000;
    private static final long DM_WATCHDOG_COOLDOWN_MS = 60000;
    private static final int DM_WATCHDOG_MAX_TIMES = 5;
    private long dmHeartbeatAt = 0;
    private long dmClockLastMs = -1;
    private long dmClockStallSince = 0;
    private long dmWatchdogLastAt = 0;
    private int dmWatchdogCount = 0;
    //弹幕装载/渲染失败提示只弹一次，避免换P/换清晰度时连续弹窗
    private boolean danmakuRenderFailedTipShown = false;
    //当前倍速缓存：DFM 的 prepared 回调跑在弹幕线程上，那里不能去读 SeekBar（跨线程碰 View）
    private volatile float currentSpeed = 1.0f;

    // ---------- 位置驱动的弹幕投放（1.3.6 根治"弹幕整屏消失又出现"）----------
    //原先由 DFM 自己按墙钟走时间轴，再用 seek 纠偏；因为 seek 必然清屏，一旦时钟分叉就表现为
    //"消失→出现"。这里改成：出现时机由播放位置决定，DFM 只负责飘动。开关置 false 可回退旧链路。
    private static final String KEY_DANMAKU_FEED_MODE = "player_danmaku_feed_mode";
    private DanmakuFeedController danmakuFeeder;
    /** 本次弹幕装载是否走位置驱动（和 danmakuFeeder 同时置位，供不持有台账的路径做分支） */
    private volatile boolean danmakuFeedMode = false;
    /** seek/起播后需要补投一屏历史弹幕：交给下一个 tick 做，避开"清屏消息还在队列里"的竞态 */
    private volatile boolean danmakuFeedWarmup = false;
    /** 「强制为滚动弹幕」开关快照：旧链路在解析器里做，位置驱动只能在这里补同样的语义 */
    private boolean danmakuForceR2L = false;
    /** 当前生效的滚动时长因子（基础速度 × 播放倍速）：变速时要拿它算新旧比例 */
    private volatile float danmakuFactor = 1.0f;
    /** 屏蔽词原始串缓存：位置驱动是逐条判定，每次读 SharedPreferences 会拖慢 tick */
    private String blockedWordsCache;
    /** 屏蔽词切分结果，随 blockedWordsCache 同生命周期 */
    private java.util.List<String> blockedWordsParsed;
    /** 单次投放达到这个条数按"突发"记 W 级日志（正常 250ms tick 只有几条）：真机验收直接看突发是否被摊平 */
    private static final int DANMAKU_FEED_BURST_LOG = 10;

    private int screen_width, screen_height;
    /** 取流响应的真实时长（毫秒）：换P/换清晰度取流成功后回填（F4），0=未取得 */
    private long videoDurationMs = 0;
    /** 当前视频内容版本。切 P / 互动跳转发布新字段后更新，拦住迟到弹幕。 */
    private volatile int danmakuContentGeneration;
    private int video_width, video_height;
    /** 方屏左侧纵列当前被夹到的高度：右侧三键跟它同尺寸，避免左小右大 */
    private int seekColumnButtonSizePx;
    /** 底排按钮原始左右 margin（px）：fitBottomButtons 会按比例缩放，重排前必须还原 */
    private int[][] bottomButtonBaseMargins;

    //===== 倍速音画同步守护（对齐 PiliPlus 的 autosync 思路，见 maybeResyncAvDrift）=====
    /** ijk 属性 id：FFP_PROP_FLOAT_AVDIFF（秒，正=画面时钟超前音频主时钟） */
    private static final int IJK_PROP_FLOAT_AVDIFF = 10005;
    /** 超过这个错位（秒）才算"音画不同步"：ijk 自身帧调度的正常抖动在 ±80ms 内 */
    private static final float AV_DRIFT_RESYNC_SEC = 0.30f;
    /** 采样间隔：250ms tick × 8 = 2s；连续 2 次超标（约 4s）才动手，避免误伤 */
    private static final int AV_DRIFT_SAMPLE_TICKS = 8;
    private static final int AV_DRIFT_STRIKES_TO_FIX = 2;
    /** 两次自动纠偏的最小间隔：seek 会重新起播，不能太频繁 */
    private static final long AV_DRIFT_RESYNC_COOLDOWN_MS = 20000L;
    private java.lang.reflect.Method ijkPropFloatMethod;
    private boolean ijkPropFloatLookupDone;
    private int avDriftSampleTick;
    private int avDriftStrikes;
    private volatile long avDriftLastFixWall;

    private AudioManager audioManager;

    //收藏夹音频队列模式专用：音频焦点与耳机拔出处理（普通视频播放不注册，避免改变既有行为）
    private boolean audioFocusHeld = false;
    private boolean noisyReceiverRegistered = false;
    private final AudioManager.OnAudioFocusChangeListener audioFocusListener = focusChange -> runOnUiThread(() -> {
        if (destroyed || isFinishing()) return;
        //来电/其他应用抢占时暂停；AUDIOFOCUS_GAIN 不自动恢复，避免用户已手动暂停后被抢播
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (isPlaying) playerPause();
            if (hasMediaSession()) updateMediaSessionPlaybackState();
        }
    });
    private final BroadcastReceiver becomingNoisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()) && isPlaying) {
                runOnUiThread(() -> {
                    if (!destroyed) playerPause();
                });
            }
        }
    };

    private ScaleGestureDetector scaleGestureDetector;
    private ViewScaleGestureListener scaleGestureListener;
    private GestureDetector doubleTapGestureDetector;
    private float previousX, previousY;
    private boolean gesture_moved, gesture_scaled, gesture_click_disabled;
    //双击挂起：第二下按下时只登记，抬手时确认"没有拖动/缩放"再执行。
    //quick scale 同样在第二下按下时进入锚定缩放，按下即执行会让复位/暂停/快进和缩放互相踩
    //（2026-11-21 反馈："双击后有时乱动"、"双击单指缩放会同时触发其它双击手势"）
    private boolean doubleTapPending;
    private long doubleTapPendingAt;
    private float doubleTapPendingX, doubleTapPendingY;
    //双击快进是否开启：没开时左右双击仍按老语义走复位/暂停
    private boolean doubleTapSeekEnabled;
    private int doubleTapSeekSeconds;
    private boolean doubleTapResetFirst;
    //拖动起步阈值：不达 touchSlop 不动画面，双击第二下的微抖不会把画面挪走
    private int touchSlop;
    private boolean dragActivated;
    private float dragStartX, dragStartY;
    //横滑调进度：单指水平拖动超过阈值才接管；画面被放大时让位给"拖动画布"（videoMoveBy）
    private boolean seekDragActive = false;
    private float seekDragStartX, seekDragStartY;
    private long seekDragStartPos, seekDragTargetPos, seekDragSpanMs;
    private long timestamp_click;
    private long doubleTapSeekTimestamp;
    private boolean onLongClick = false;

    private final float[] speed_values = {0.5F, 0.75F, 1.0F, 1.25F, 1.5F, 1.75F, 2.0F, 3.0F};
    private final String[] speed_strs = {"x 0.5", "x 0.75", "x 1.0", "x 1.25", "x 1.5", "x 1.75", "x 2.0", "x 3.0"};

    private boolean finishWatching = false;
    //播放器错误态：onError 置位，点播放按钮触发重新载入（见 controlVideo / retryAfterPlayerError）
    private boolean playerError = false;
    private boolean hidePlaybackButton;
    /**
     * 本次会话是否已经因为硬解失败降级过软解，以及降级是否生效。
     *
     * <p>只降一次：软解也失败就说明不是解码器的问题，再降只会掩盖真实错误（对齐 BiliClassic
     * 的 SYSTEM→IJK_SOFT 单次降级，那边用的是 mAllowDecoderFallback）。
     */
    private boolean decodeFallbackTried = false;
    private boolean decodeFallbackActive = false;
    private boolean loop_enabled;
    private boolean auto_next_enabled = false;
    private boolean watchLaterQueue, watchLaterHasNext, watchLaterAdvance, watchLaterForeground;

    private TextView batteryText;
    //电量广播只在 onStart~onStop 之间注册/注销：不常驻、不轮询，也不改系统状态栏
    private boolean batteryReceiverRegistered = false;
    private final PlayerBatteryAudioPolicy batteryAudioPolicy = new PlayerBatteryAudioPolicy();
    private int batteryOfferPercent = -1;
    private boolean batteryOfferCharging;
    private long batteryOfferOrdinaryAid, batteryOfferOrdinaryCid;
    private View batteryAudioOffer;
    private IjkMediaPlayer batteryOfferPlayer;
    private int batteryOfferMediaToken;
    private IjkMediaPlayer batteryAudioSeekPlayer;
    private long batteryAudioSeekMs = -1;
    private final Runnable expireBatteryAudioOffer = this::hideBatteryAudioOffer;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) return;
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level < 0 || scale <= 0) return;
            int percent = Math.round(level * 100f / scale);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
            updateBatteryUi(percent, charging);
            batteryOfferPercent = PlayerBatteryAudioPolicy.percent(level, scale);
            batteryOfferCharging = charging || intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            maybeOfferBatteryAudio();
        }
    };

    private File danmakuFile;

    private boolean screen_landscape, screen_round;

    /** qookie 圆形表盘 HUD：仅 PLAYER_UI_STYLE==2 时创建并覆盖到控制层上 */
    private boolean qookie_layout;
    private CompactSquarePlayerChrome compactSquarePlayerChrome;
    private boolean compactSquareChromeEnabled;
    private PlayerButtonLayer buttonLayer;
    private PlayerSideButtonSizing sideButtonSizing;
    private String appliedButtonProfile;
    private QookieHudView qookieHud;
    /** qookie 控制栏收起时贴屏幕下边缘的极细进度条（独立于 HUD 淡入淡出） */
    private QookieEdgeBar qookieEdgeBar;
    /** qookie 弹窗类动作（倍速/定时/跳转/详情）当前打开的面板或 Dialog，用于再次点击关闭 */
    private View qookieOpenPanel;
    private Dialog qookieOpenDialog;

    public String online_number = "0";

    private long aid, cid;
    //mid 在 getExtras（主线程）与上传前兜底解析（主线程）里写，却会被 progressTimer 线程读，故 volatile
    private volatile long mid;
    //视频 UP 主的 mid：从 intent 快照，独立于会被进度上报覆盖成登录用户的 mid，
    //供 qookie 视频详情弹窗显示真实的「UP主 ID」。
    private long upMid;

    private ArrayList<String> pagenames;
    private ArrayList<Long> cids;
    private int currentPageIndex = 0;
    private String videoTitle;

    private String[] qnStrList;
    private int[] qnValueList;
    private int currentQuality = 0;
    private int requestedQuality = -1, actualQuality = 0;
    private volatile int fixedOnlineQuality;

    private void offerCompatibleOnce(String reason, int token, Runnable playCompatible) {
        if (destroyed || isFinishing() || token != switchToken) return;
        new AdaptiveDialog.Builder(this)
                .setTitle("强制画质无法播放")
                .setMessage(reason)
                .setNegativeButton("取消", null)
                .setPositiveButton("仅本次用兼容画质", (dialog, which) -> {
                    if (!destroyed && !isFinishing() && token == switchToken) playCompatible.run();
                })
                .show();
    }

    private volatile InteractionVideoData interactionData;
    private final InteractionBacktrack interactionBacktrack = new InteractionBacktrack();
    private InteractionBacktrack.Checkpoint pendingInteractionRewind;
    private InteractionRewindOrigin rewindOrigin, pendingInteractionRecovery;
    private boolean interactionBusy, isReopenedInteractionQuestion;
    private int interactionRequest;
    private long interactionQuestionPositionMs;
    private View interactionBacktrackButton;
    private View videoPollButton;
    private long loadedPollAid, loadedPollCid;
    private int pollRequestToken;
    private List<VideoPoll> videoPolls = java.util.Collections.emptyList();
    private VideoPoll visibleVideoPoll;
    private Dialog videoPollDialog;
    private long interactionGraphVersion = 0;
    private long currentEdgeId = 0;
    private long initialEdgeId = 0;
    private InteractionVideoData.InteractionQuestion currentQuestion = null;
    private boolean questionShown = false;
    //互动选项 2×2 网格（用户要求：限制在屏幕下半部分、两列排布）
    private android.widget.GridLayout interactionChoiceLayout;
    //选项外层套的 ScrollView：选项一多就在下半屏内滚动，不会顶出屏幕
    private ScrollView interactionChoiceScroll;
    //底部「隐藏/显示选项」按钮：点一下收起/展开选项，避免遮挡视频
    private TextView interactionToggleBtn;
    private boolean interactionChoicesHiddenByUser = false;
    //「互动选项自动竖屏」是否正由本功能临时转着竖屏（选完整要还原回横屏）
    private boolean interactionPortraitTemp = false;

    @Override
    public void onBackPressed() {
        if (SharedPreferencesUtil.getBoolean("back_disable", false)) return;
        //弹层（字幕/弹幕发送/选P/画质/查看点/倍速面板）打开时，返回键只收起弹层——
        //此前直接 super.onBackPressed() 销毁整个播放页，弹层唯一关闭途径是点遮罩（B-02）
        if (layout_card_bg != null && layout_card_bg.getVisibility() == View.VISIBLE) {
            layout_card_bg.setVisibility(View.GONE);
            card_subtitle.setVisibility(View.GONE);
            card_danmaku_send.setVisibility(View.GONE);
            card_page_selector.setVisibility(View.GONE);
            card_quality_selector.setVisibility(View.GONE);
            card_viewpoint_selector.setVisibility(View.GONE);
            return;
        }
        if (layout_speed != null && layout_speed.getVisibility() == View.VISIBLE) {
            hidePlayerPanel(layout_speed);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(BiliTerminal.getFitDisplayContext(newBase));
    }

    private boolean getExtras() {
        Intent intent = getIntent();
        if (intent == null)
            return false;

        video_url = intent.getStringExtra("url");
        isImportedVideo = intent.getBooleanExtra(IncomingVideoCache.EXTRA_IMPORTED_VIDEO, false);
        if (isImportedVideo) {
            try {
                IncomingVideoCache.checkedCacheFile(this, video_url);
            } catch (IOException ignored) {
                MsgUtil.showMsg(getString(R.string.incoming_video_unreadable));
                return false;
            }
        }
        videoCandidates = intent.getStringArrayListExtra("videoCandidates");
        audioCandidates = intent.getStringArrayListExtra("audioCandidates");
        dashAudio = IjkBackend.supportsDash() ? intent.getStringExtra("dashAudio") : null;
        indexedDash = DashPlaybackSelection.fromBundle(intent.getBundleExtra(DashPlaybackSelection.EXTRA));
        bindLegacyUgcMirror();
        danmaku_url = intent.getStringExtra("danmaku");
        String title = intent.getStringExtra("title");

        if (video_url == null)
            return false;
        if (danmaku_url != null)
            Logu.v("弹幕", danmaku_url);
        Logu.v("视频", dashAudio == null ? "单流" : "DASH");
        Logu.v("标题", title);
        text_title.setText(title);
        videoTitle = title;

        aid = intent.getLongExtra("aid", 0);
        cid = intent.getLongExtra("cid", 0);
        mid = intent.getLongExtra("mid", 0);
        upMid = mid; //快照 UP 主 mid：下方 mid 会被进度上报覆盖为登录用户 mid，详情弹窗须用此值
        //番剧维度（jumpToPlayer 补传），播放中的周期进度上报依赖这几个值
        epid = intent.getLongExtra("epid", 0);
        seasonId = intent.getLongExtra("seasonId", 0);
        seasonType = intent.getIntExtra("seasonType", 0);
        isBangumi = intent.getBooleanExtra("isBangumi", epid > 0);
        //取流响应的真实时长（jumpToPlayer 补传，F4）：首播路径没有 playerData 可回查，
        //缺了它 downdanmuNew 会退回 1 小时兜底 → 66 分钟后弹幕消失
        videoDurationMs = intent.getLongExtra("durationMs", 0);
        bvid = intent.getStringExtra("bvid");
        if (bvid == null) bvid = "";

        //第三方源：白名单请求头 + 来源标记。为空时下面的分支一律不生效，B 站行为不变
        thirdPartyHeaders = com.RobinNotBad.BiliClient.source.model.SourceMedia
                .headersFromIntent(intent.getStringExtra("headers"));
        isThirdPartyPlayback = intent.getBooleanExtra("third_party", false)
                || !thirdPartyHeaders.isEmpty();
        thirdDanmakuTitle = intent.getStringExtra("third_danmaku_title");
        if (thirdDanmakuTitle == null) thirdDanmakuTitle = "";
        thirdSessionSequence = intent.getLongExtra("third_session_seq", 0L);
        thirdChannelKey = intent.getStringExtra("third_channel_key");
        if (thirdChannelKey == null) thirdChannelKey = "";
        thirdAutoRetry = intent.getBooleanExtra("third_auto_retry", false);
        thirdDanmakuEpisode = intent.getIntExtra("third_danmaku_ep", 0);

        //片头/片尾片段（取不到就是 null，跳过能力整体不生效）。档位只读一次，
        //播放页中途改设置不生效，避免一次播放内行为前后不一致
        java.util.ArrayList<ClipInfo> clipList = intent.getParcelableArrayListExtra("clipInfoList");
        //按「下标」读，与设置页写入的下标同源；默认档位统一取自 SegmentSkipMode.DEFAULT
        SegmentSkipMode clipMode = SegmentSkipMode.fromIndex(
                SharedPreferencesUtil.getInt(SegmentSkipController.KEY_MODE, SegmentSkipMode.defaultIndex()));
        clipSkipController = new SegmentSkipController(clipList, clipMode);
        Logu.d("clip-skip", "片段数=" + (clipList != null ? clipList.size() : 0) + " 档位=" + clipMode.label);

        //在线/直播判定必须早于本地续播读取：isLocalVideoForResume() 依赖这两个字段，
        //原先在读取之后赋值，导致在线视频与直播也会拿播放 URL 去拼本地目录（读不到数据，但守卫形同失效）
        isLiveMode = intent.getBooleanExtra("live_mode", false);
        isOnlineVideo = !isImportedVideo && video_url.contains("http");
        ArrayList<String> liveRoutes = intent.getStringArrayListExtra("liveRoutes");
        if (isLiveMode && isOnlineVideo && !isThirdPartyPlayback && liveRoutes != null) {
            ArrayList<String> trusted = new ArrayList<>();
            for (String route : liveRoutes) {
                if (route == null) continue;
                String normalized = upgradeMediaUrlToHttps(route);
                okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(normalized);
                // Automatic retries must not expand the trust boundary to a server-provided PCDN host.
                if (parsed != null && parsed.isHttps() && parsed.encodedUsername().isEmpty()
                        && parsed.encodedPassword().isEmpty() && parsed.encodedFragment() == null
                        && NetWorkUtil.isBilibiliHost(parsed.host())) trusted.add(normalized);
            }
            liveRouteAttempt = new LiveRouteAttempt(trusted);
        }

        progress_history = intent.getIntExtra("progress", 0);
        //评论时间戳跳转：外部强制指定的起播位置优先，并记录提示文案供起播后显示
        int forcedProgressMs = intent.getIntExtra("force_progress_ms", -1);
        if (forcedProgressMs > 0) {
            progress_history = forcedProgressMs;
            pendingProgressHint = intent.getStringExtra("progress_hint");
        }
        Logu.d("history", String.valueOf(progress_history));
        //显式定位只读一次 Intent：后续 onPrepared（切P/换清晰度）复用同一 Intent，不能再取一遍
        pendingExplicitSeekMs = intent.getLongExtra("seek_to_ms", 0L);

        //本地缓存视频断点续播：在线视频走服务端历史，本地视频从视频目录的 .video_meta.json 读。
        //隐私模式不读不写，保持“不记录观看”语义；开关默认开。
        if (progress_history == 0 && isLocalVideoForResume()) {
            if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVACY_MODE, false)
                    && SharedPreferencesUtil.getBoolean("player_local_resume", true)) {
                File folder = localVideoFolder();
                if (folder != null) {
                    progress_history = VideoMetaManager.readResumeMs(folder);
                    Logu.d("本地续播", "读到的续播位置=" + progress_history + "ms");
                }
            }
        }

        hasDanmaku = danmaku_url != null && !danmaku_url.isEmpty();   //本地视频/直播路径可能不传 danmaku extra，getStringExtra 可为 null

        if (intent.hasExtra("pagenames") && intent.hasExtra("cids")) {
            pagenames = intent.getStringArrayListExtra("pagenames");
            ArrayList<Long> cidList = new ArrayList<>();
            long[] cidArray = intent.getLongArrayExtra("cids");
            if (cidArray != null) {
                for (long c : cidArray) {
                    cidList.add(c);
                }
            }
            cids = cidList;
            currentPageIndex = intent.getIntExtra("currentPageIndex", 0);
        }

        initialEdgeId = intent.getLongExtra("edgeId", 0);
        if (initialEdgeId > 0) {
            currentEdgeId = initialEdgeId;
        }

        if (intent.hasExtra("qnStrList") && intent.hasExtra("qnValueList")) {
            qnStrList = intent.getStringArrayExtra("qnStrList");
            qnValueList = intent.getIntArrayExtra("qnValueList");
        }
        fixedOnlineQuality = intent.getIntExtra(FixedPlaybackQuality.EXTRA, 0);
        requestedQuality = intent.getIntExtra("requestedQuality", -1);
        actualQuality = intent.getIntExtra("actualQuality", 0);
        if (actualQuality > 0) {
            currentQuality = actualQuality;
        } else if (intent.hasExtra("currentQuality") || qnValueList != null) {
            currentQuality = intent.getIntExtra("currentQuality", NetworkPlaybackQuality.defaultQuality(this));
        }

        //投屏只支持 B 站在线视频与番剧：直播（FLV/DASH）、本地文件、第三方源都没有可投的片源
        if (!isOnlineVideo || isLiveMode || isThirdPartyPlayback) {
            View castButton = findViewById(R.id.cast_btn);
            if (castButton != null) castButton.setVisibility(View.GONE);
        }

        return true;
    }

    /**
     * 横屏时把窗口铺进屏幕短边的挖孔安全区。
     *
     * <p>本项目 targetSdk 26，Android 在横屏下默认按挖孔宽度给整个窗口做 letterbox
     * （一加13 横屏左侧 160px），窗口里的顶栏/底栏再怎么 {@code match_parent} 也只能贴到
     * 窗口边缘，看起来就是两条横条被整体推离屏幕左缘。这里只在横屏把 cutout mode 改成
     * {@code SHORT_EDGES}；竖屏保持 {@code DEFAULT}，避免顶栏标题钻到屏幕顶部的挖孔下面。
     *
     * <p>API 28 以下没有挖孔 API，直接跳过（真机上挖孔设备也都 ≥28）。
     */
    private void applyDisplayCutoutMode(boolean landscape) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            int mode = landscape
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            if (lp.layoutInDisplayCutoutMode == mode) return;
            lp.layoutInDisplayCutoutMode = mode;
            getWindow().setAttributes(lp);
            Logu.d("player_ui", "挖孔模式：" + (landscape ? "shortEdges（横屏）" : "default（竖屏）"));
        } catch (Throwable t) {
            //个别 ROM 不认这个属性：保持默认 letterbox，不影响播放
            Logu.w("player_ui", "设置挖孔模式失败：" + t);
        }
    }

    @SuppressLint("SimpleDateFormat")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        //哨兵最早打点：崩溃若发生在布局加载阶段，这里是唯一还能留下线索的地方
        PlayerSentinel.beginOrContinue("进入播放页");
        Logu.v("加载", "加载");
        super.onCreate(savedInstanceState);

        //横屏时允许窗口铺进挖孔安全区：Android 对 targetSdk<28 的应用默认在横屏按挖孔宽度
        //做 letterbox（一加13 左侧 160px），顶栏/底栏会被整体推离屏幕左缘。竖屏仍保持
        //DEFAULT，避免顶栏标题钻到屏幕顶部挖孔下面。
        screen_landscape = SharedPreferencesUtil.getBoolean("player_autolandscape", false)
                || SharedPreferencesUtil.getBoolean("ui_landscape", false);
        boolean softwareRotate = SharedPreferencesUtil.getBoolean("dev_player_rotate_software", false);
        applyDisplayCutoutMode(screen_landscape && !softwareRotate);

        if (softwareRotate) {
            //软件旋屏（旋屏兼容方案）下画面由 softwareRotate() 自己转，系统方向必须固定竖屏；
            //原来这里会把"自动横屏"掰回竖屏并弹「不支持默认横屏！」，于是开了兼容方案的设备
            //反而永远横不了，只能每次手动点旋转按钮（2026-11-27 反馈）。现在保留 screen_landscape，
            //等 onPrepared 时再转（softwareRotate 在 isPrepared 之前只会改尺寸、不转画面）
            safeSetRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } else {
            safeSetRequestedOrientation(screen_landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        }

        //控制层布局三选一：0=新版悬浮底卡、1=旧版 1.3.9、2=qookie 圆形表盘 HUD。
        //qookie 沿用新版 XML（id 集合最全），在其 control_layout 上覆盖一层自绘 HUD 并隐藏原矩形控件，
        //因此 findview()/initUI() 完全不用改；旧样式迁移：仅当新键从未设置过时读旧 boolean。
        int uiStyle = SharedPreferencesUtil.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1);
        if (uiStyle < 0) {
            //新键未设置过：从旧开关迁移（开→旧版 1，关→新版 0），并落盘固定，避免以后反复迁移。
            uiStyle = SharedPreferencesUtil.getBoolean(
                    SharedPreferencesUtil.PLAYER_UI_LEGACY_CONTROL, false) ? 1 : 0;
            SharedPreferencesUtil.putInt(SharedPreferencesUtil.PLAYER_UI_STYLE, uiStyle);
        }
        if (uiStyle < 0 || uiStyle > 2) uiStyle = 0;
        uiStyle = com.RobinNotBad.BiliClient.util.RoundQookie.effectivePlayerStyle(
                SharedPreferencesUtil.getSharedPreferences(), uiStyle);
        legacy_control_layout = (uiStyle == 1);
        qookie_layout = (uiStyle == 2);
        setContentView(legacy_control_layout ? R.layout.activity_player_legacy : R.layout.activity_player);
        //哨兵打点收敛到「能区分崩溃阶段」的最小集合：每调用一次 stage 就是一次 commit（同步落盘），
        //原来 8 次打点在低端机上光 fsync 就要几十毫秒，这里把相邻的快速步骤合并
        PlayerSentinel.stage("布局完成");
        findview();
        if (!getExtras()) {
            finish();
            return;
        }

        initUI();
        PlayerSentinel.stage("UI初始化完成");

        if (qookie_layout) initQookieHud();
        else applyButtonProfile();
        hidePlaybackButton = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_HIDE_PLAY_BUTTON, false);
        syncPlaybackButtonVisibility();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_MEDIA_SESSION_ENABLE, false)) {
            initMediaSession();
        }

        //电量改由 ACTION_BATTERY_CHANGED 粘性广播更新（API 1+）：
        //原先的 BatteryManager.getIntProperty 只有 API21+ 可用，minSdk19 设备会直接隐藏电量

        loop_enabled = SharedPreferencesUtil.getBoolean("player_loop", false);
        //自动续播初始值从设置读取（qookie 更多/随心按钮里的开关也用这个值）
        watchLaterQueue = getIntent().getBooleanExtra(
                com.RobinNotBad.BiliClient.activity.video.WatchLaterQueue.EXTRA_ACTIVE, false);
        watchLaterHasNext = getIntent().getBooleanExtra(
                com.RobinNotBad.BiliClient.activity.video.WatchLaterQueue.EXTRA_HAS_NEXT, false);
        auto_next_enabled = watchLaterQueue || SharedPreferencesUtil.getBoolean("player_auto_next_default", false);
        // 从设置读取听视频模式的默认值
        isAudioOnlyMode = SharedPreferencesUtil.getBoolean("player_audio_only", false);
        // 从Intent读取是否为仅音频模式（用于播放本地音频文件）
        isLocalAudioFile = getIntent().getBooleanExtra("audio_only", false);
        if (isLocalAudioFile) {
            isAudioOnlyMode = true;
        }
        View liveResync = findViewById(R.id.live_reconnect_btn);
        if (liveResync != null && isAudioOnlyMode) liveResync.setVisibility(View.GONE);
        //initUI 在读取这几个默认值之前就跑过了，监听/听视频模式下 ±N 秒按钮要按最终状态再刷一次
        updateSeekButtons();
        img_loading.setImageResource(R.drawable.loading_tv_shaking);
        anim_loading = (AnimationDrawable) img_loading.getDrawable();
        anim_loading.start();

        File cachepath = getCacheDir();
        if (!cachepath.exists())
            cachepath.mkdirs();

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        //视频播放参与音频焦点管理：来电/其他应用播放时自动暂停；耳机拔出自动暂停。
        //收藏夹音频服务按产品要求不请求焦点，因此两者可以同时出声（真混音）
        requestAudioFocusForPlayback();
        registerNoisyReceiver();
        mainHandler = new Handler(Looper.getMainLooper());
        startLoadTrace();

        setVideoGestures();
        autohideReset();

        initSeekbars();

        if (isLiveMode) {
            btn_control.setVisibility(View.GONE); // 直播模式隐藏暂停按钮，使用GONE而不是INVISIBLE以保持UI布局正确
            seekbar_progress.setVisibility(View.GONE);
            seekbar_progress.setEnabled(false);
            streamDanmaku(null); // 用来初始化一下弹幕层
        }

        // 点播地址已就绪。先准备播放器，弹幕分段、字幕和互动信息不阻塞首帧。
        final boolean startBeforeExtras = canRefreshSource();
        final int initialGeneration = danmakuContentGeneration;
        if (startBeforeExtras) {
            danmakuFile = new File(cachepath, "danmaku.xml");
            layout_control.postDelayed(() -> {
                startInitialPlayer(initialGeneration);
            }, 60);
        }
        layout_control.postDelayed(() -> CenterThreadPool.run(() -> { // 等界面加载完成
            if (destroyed || initialGeneration != danmakuContentGeneration) return;
            if (isLiveMode) {
                runOnUiThread(() -> {
                    //「更多」在直播下必须留着：直播发弹幕的入口（danmaku_send_btn）就在它展开的
                    //右侧菜单里。此前这里把 btn_menu 一起隐藏，等于把直播发弹幕功能藏死
                    //（用户反馈 2026-11-07：能不能加直播发弹幕——其实早就写了，只是点不到）
                    btn_menu.setVisibility(View.VISIBLE);
                    //直播没有进度/字幕，这两个入口一并收起来，右侧菜单只剩发弹幕
                    View jumpBtn = findViewById(R.id.jump_time_btn);
                    if (jumpBtn != null) jumpBtn.setVisibility(View.GONE);
                    View subBtn = findViewById(R.id.subtitle_btn);
                    if (subBtn != null) subBtn.setVisibility(View.GONE);
                    // 直播模式隐藏清晰度按钮
                    btn_quality.setVisibility(View.GONE);
                    // 直播模式隐藏循环按钮
                    btn_loop.setVisibility(View.GONE);
                    // 直播模式隐藏听视频模式按钮
                    btn_audio_only.setVisibility(View.GONE);
                    // 直播模式隐藏自动下一个按钮
                    btn_auto_next.setVisibility(View.GONE);
                    // 直播模式隐藏分P选择器按钮
                    btn_page_selector.setVisibility(View.GONE);
                    //隐藏完再按剩下的按钮重算一次宽度：否则行宽还按 7 个按钮算，
                    //只剩一个发弹幕按钮时会被拉成横贯屏幕的长条
                    clampQuickMenuWidth();
                });
                startInitialPlayer(initialGeneration);
                return;
            }

            if (!startBeforeExtras) runOnUiThread(() -> {
                loading_text0.setText("装填弹幕中");
                loading_text1.setText("(≧∇≦)");
            });
            if (isOnlineVideo) {
                if (!startBeforeExtras) danmakuFile = new File(cachepath, "danmaku.xml");
                if (isThirdPartyPlayback && (danmaku_url == null || danmaku_url.isEmpty())) {
                    //第三方源没有 cid：按番剧名+集号去外部弹幕源匹配，拿到 XML 再走同一条渲染链路
                    loadThirdPartyDanmaku();
                } else {
                    downdanmu();
                }
            } else {
                runOnUiThread(() -> btn_danmaku_send.setVisibility(View.GONE));
                //本地缓存的弹幕必须在主线程渲染：streamDanmaku 会直接操作 DanmakuView，
                //在 CenterThreadPool 的协程线程（Dispatchers.IO，线程名 DefaultDispatcher-worker-N）
                //上调用会抛 CalledFromWrongThreadException。此前只修了在线路径
                //（downdanmuOld / streamDanmakuOnUi），这条本地分支被漏掉，表现为
                //「播放缓存视频弹错误框、停在装填弹幕中且进度 00:00/00:00」——
                //因为异常把同一个 lambda 后面的 setDisplay() 一起中断了。
                File localDanmaku = (danmaku_url == null || danmaku_url.isEmpty()) ? null : new File(danmaku_url);
                danmakuFile = localDanmaku;
                if (localDanmaku != null && localDanmaku.exists()) {
                    //再包一层 try/catch：弹幕文件损坏只该"没有弹幕"，不该让整段加载失败
                    runOnUiThread(() -> {
                        try {
                            streamDanmaku(localDanmaku.toString());
                        } catch (Throwable t) {
                            hasDanmaku = false;
                            Logu.e("本地弹幕", "渲染失败: " + t);
                        }
                    });
                } else {
                    hasDanmaku = false;
                }
            }

            if (destroyed || initialGeneration != danmakuContentGeneration) return;
            maybeAutoSubtitle();
            if (destroyed || initialGeneration != danmakuContentGeneration) return;

            //高能进度条不在这里算：它依赖已解析的弹幕，由 streamDanmaku 在解析完成时调用
            if (!destroyed && isOnlineVideo && aid > 0 && cid > 0 && SharedPreferencesUtil.getBoolean("player_show_viewpoints", false)) {
                loadViewPoints();
            }

            if (!destroyed && isOnlineVideo && aid > 0 && cid > 0) {
                loadInteractionVideo();
            }

            if (!startBeforeExtras && !destroyed)
                startInitialPlayer(initialGeneration);
        }), 60);
    }

    private void startInitialPlayer(int generation) {
        final Runnable start = () -> {
            if (destroyed || isFinishing() || generation != danmakuContentGeneration
                    || ijkPlayer != null) return;
            PlayerSentinel.stage("加载ijk库");
            try {
                IjkBackend.loadLibraries();
                ijkPlayer = IjkBackend.createPlayer();
            } catch (Throwable t) {
                // ABI/so 初始化失败不能越过主线程；仍保留外部播放器提示。
                Logu.e("player", "内置播放器初始化失败：" + t);
                MsgUtil.showMsg("此设备无法使用内置播放器\n请在设置中改用外部播放器");
                finish();
                return;
            }
            setDisplay();
        };
        if (canRefreshSource()) {
            onlineReleaseWait.await(start, () -> {
                if (destroyed || isFinishing() || generation != danmakuContentGeneration
                        || ijkPlayer != null) return;
                onOnlinePlayerReleaseTimeout();
            });
        } else {
            runAfterPlayerReleased(start);
        }
    }

    private void findview() {
        layout_control = findViewById(R.id.control_layout);
        layout_top = findViewById(R.id.top);
        right_control = findViewById(R.id.right_control);
        right_second = findViewById(R.id.right_second);
        layout_card_bg = findViewById(R.id.card_bg);
        card_subtitle = findViewById(R.id.subtitle_card);
        card_danmaku_send = findViewById(R.id.danmaku_send_card);
        card_page_selector = findViewById(R.id.page_selector_card);
        card_quality_selector = findViewById(R.id.quality_selector_card);
        card_viewpoint_selector = findViewById(R.id.viewpoint_selector_card);
        layout_audio_only = findViewById(R.id.audio_only_layout);

        loading_info = findViewById(R.id.loading_info);

        img_loading = findViewById(R.id.circle);
        text_progress = findViewById(R.id.text_progress);
        text_online = findViewById(R.id.text_online);
        bottom_text_bar = findViewById(R.id.bottom_text_bar);
        btn_danmaku = findViewById(R.id.danmaku_btn);
        btn_loop = findViewById(R.id.loop_btn);
        btn_rotate = findViewById(R.id.rotate_btn);
        btn_menu = findViewById(R.id.menu_btn);
        btn_danmaku_send = findViewById(R.id.danmaku_send_btn);
        btn_subtitle = findViewById(R.id.subtitle_btn);
        btn_audio_only = findViewById(R.id.audio_only_btn);
        btn_control = findViewById(R.id.button_video);
        // 首次 prepare 也可能失败，不能等 onPrepared 才绑定重试入口。
        btn_control.setOnClickListener(view -> controlVideo());
        btn_page_selector = findViewById(R.id.button_page_selector);
        btn_auto_next = findViewById(R.id.auto_next_btn);
        btn_quality = findViewById(R.id.button_quality);
        btn_viewpoint = findViewById(R.id.viewpoint_btn);
        //第三方源没有 B 站 cid，发弹幕必然失败：直接把入口藏掉，避免用户白打一段字
        if (isThirdPartyPlayback && btn_danmaku_send != null)
            btn_danmaku_send.setVisibility(View.GONE);
        clipSkipCard = findViewById(R.id.clip_skip_card);
        clipSkipText = findViewById(R.id.clip_skip_text);
        //手动跳过档位用：点了才跳，不自动干预播放
        if (clipSkipCard != null) clipSkipCard.setOnClickListener(v -> {
            if (clipSkipController == null) return;
            long target = clipSkipController.skipNow(video_now);
            if (target > 0) {
                seekToPosition(target);
                Logu.w("clip-skip", "手动跳过至 " + target + "ms");
            }
        });
        seekbar_progress = findViewById(R.id.videoprogress);
        if (!legacy_control_layout && !qookie_layout
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)) {
            seekbar_progress.useSegmentedTrack();
        }
        //「跳过片头/片尾」胶囊紧贴进度条（用户反馈：原来按"卡片上方 40dp"摆，离进度条约 38dp，
        //看起来是焊在播放器右侧中间）。进度条是底栏卡片内第一个子 View（卡片 paddingTop 仅 2dp），
        //胶囊底边贴住卡片上沿就等于紧贴进度条。按实测布局算而不是写死 dp：
        //旧版控制栏、圆屏内缩、字体放大都会改变卡片与进度条的相对位置，写死就会再次"飘"。
        //post 一次等首帧布局完成（圆屏分支此时已改过 rightMargin）；并监听底栏卡片布局变化，
        //横竖屏重建/控制栏高度变化时重新贴合。胶囊显隐不跟着进度条走（见 syncClipSkipPosition 注释）
        if (clipSkipCard != null) {
            clipSkipCard.post(this::syncClipSkipPosition);
            View bottomCard = findViewById(R.id.bottom_control);
            if (bottomCard != null) bottomCard.addOnLayoutChangeListener(
                    //post 出去再算：回调发生在 layout 过程中，直接 setLayoutParams 会触发
                    //"requestLayout() improperly called during layout"，部分 ROM 上这一帧不生效
                    (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                            clipSkipCard.post(this::syncClipSkipPosition));
        }
        loading_text0 = findViewById(R.id.loading_text0);
        loading_text1 = findViewById(R.id.loading_text1);
        loading_trace = findViewById(R.id.loading_trace);
        loading_trace_text = findViewById(R.id.loading_trace_text);
        text_title = findViewById(R.id.text_title);
        text_volume = findViewById(R.id.showsound);
        layout_video = findViewById(R.id.videoArea);
        videoAspectMask = findViewById(R.id.video_aspect_mask);
        layout_video.addOnLayoutChangeListener((v, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            videoMoveBy(0, 0);
            if (videoAspectKnown && isPrepared && video_width > 0 && video_height > 0
                    && right - left == video_width && bottom - top == video_height) {
                revealVideo();
            }
        });
        mDanmakuView = findViewById(R.id.sv_danmaku);
        batteryText = findViewById(R.id.battery_text);

        text_speed = findViewById(R.id.text_speed);
        layout_speed = findViewById(R.id.layout_speed);
        seekbar_speed = findViewById(R.id.seekbar_speed);
        text_newspeed = findViewById(R.id.text_newspeed);
        layout_volume = findViewById(R.id.layout_volume);
        seekbar_volume = findViewById(R.id.seekbar_volume);
        text_newvolume = findViewById(R.id.text_newvolume);
        bottom_buttons = findViewById(R.id.bottom_buttons);
        bottom_control = findViewById(R.id.bottom_control);
        button_seek_back = findViewById(R.id.button_seek_back);
        button_seek_forward = findViewById(R.id.button_seek_forward);
        left_control = findViewById(R.id.left_control);
        btn_debug = findViewById(R.id.btn_debug);

        //无极调音：恢复上次的增益，并把 0~100 的滑条初始位置对上
        volumeGain = Math.max(0f, Math.min(1f, SharedPreferencesUtil.getFloat("player_volume_gain", 100f) / 100f));
        //静音起播（1.4.5）：详情页「静音播放」/「默认静音」写的一次性标记。
        //放在恢复增益之后、应用之前，播放器首帧就是静音；用户在播放页拉滑条仍能随时恢复。
        //标志随本次播放的 Intent 传进来（PlayerData.muteOnStart），不再读写 SP——
        //SP 方案会在"进分P页后取消"时把标记留到下一次无关播放上
        if (getIntent().getBooleanExtra("mute_on_start", false)) {
            // 设置页的两档选项按布尔值保存，第一档的软件增益为默认。
            if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_MUTE_MODE, true)) {
                try {
                    android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                    if (am != null) {
                        //静音只作用于本次播放：记下原音量，退出时还原；用户主动调音则放弃还原。
                        //同时同步落盘一份：崩溃/被系统回收/退出时 killProcess 都可能跳过 onDestroy，
                        //由 MediaVolumeRestorer 在下次启动或退出前兜底还原，避免整机媒体音量停在 0
                        savedMediaVolumeForMute = am.getStreamVolume(STREAM_MUSIC);
                        MediaVolumeRestorer.remember(savedMediaVolumeForMute);
                        am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0);
                    }
                } catch (Throwable ignored) {
                    savedMediaVolumeForMute = -1;
                    volumeGain = 0f;   //改系统音量失败则退回软件增益静音
                }
            } else {
                volumeGain = 0f;
            }
            muteStartHint = true;   //起播后提示「当前静音播放」
        }
        if (seekbar_volume != null) seekbar_volume.setProgress(Math.round(volumeGain * 100));
        if (text_newvolume != null) text_newvolume.setText(Math.round(volumeGain * 100) + "%");

        //调音面板确认键（1.4.5）：立即落盘并收起，不用等 4 秒自动隐藏
        View volumeConfirm = findViewById(R.id.text_volume_confirm);
        if (volumeConfirm != null) {
            volumeConfirm.setOnClickListener(v -> {
                if (layout_volume != null) layout_volume.removeCallbacks(hideVolumePanel);
                //统一走 hideVolumePanel：落盘 + 恢复因调音而暂停的播放
                hideVolumePanel.run();
            });
        }
        //百分比可点：直接输入目标音量（可在设置里关掉，避免误触）
        if (text_newvolume != null
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_VOLUME_KEY_ADJUST, true)) {
            text_newvolume.setOnClickListener(v -> showVolumeInputDialog());
        }

        //±N 秒按钮：文案跟随「快进快退秒数」设置，显隐跟随「显示快进快退按钮」；直播没有可 seek 的进度条
        updateSeekButtons();

        text_subtitle = findViewById(R.id.text_subtitle);
        text_audio_title = findViewById(R.id.audio_title);
        text_audio_subtitle = findViewById(R.id.audio_subtitle);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setVideoGestures() {
        doubleTapSeekEnabled = SharedPreferencesUtil.getBoolean("player_doubletap_seek", false);
        doubleTapSeekSeconds = SharedPreferencesUtil.getInt("player_doubletap_seek_seconds", 10);
        doubleTapResetFirst = SharedPreferencesUtil.getBoolean("player_doubletap_reset_first", true);
        boolean scaleEnabled = SharedPreferencesUtil.getBoolean("player_scale", true);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        //缩放开启时也要有双击仲裁器：quick scale 会把"双击后拖拽"解释成缩放，
        //只靠 clickUI 的连点判定会让双击复位与拖拽缩放同时发生（2026-11-21 反馈）
        if (doubleTapSeekEnabled || scaleEnabled) {
            doubleTapGestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    if (ijkPlayer == null || !isPrepared || isLiveMode) return false;
                    //这里只登记，动作留到 ACTION_UP 由 consumePendingDoubleTap 决定
                    doubleTapPending = true;
                    doubleTapPendingAt = System.currentTimeMillis();
                    doubleTapPendingX = e.getX();
                    doubleTapPendingY = e.getY();
                    return true;
                }
            });
        }
        
        if (scaleEnabled) {
            Runnable zoomBoundaryHaptic = SharedPreferencesUtil.getBoolean("player_zoom_boundary_haptic", false)
                    ? () -> {
                        if (!qookieLocked) PressFeedback.haptic(layout_video);
                    } : null;
            scaleGestureListener = new ViewScaleGestureListener(layout_video, zoomBoundaryHaptic);
            scaleGestureDetector = new ScaleGestureDetector(this, scaleGestureListener);

            boolean doublemove_enabled = SharedPreferencesUtil.getBoolean("player_doublemove", true);

            layout_control.setOnTouchListener((v, event) -> {
                if (consumeLockedTouch(event)) return true;
                if (doubleTapGestureDetector != null) {
                    doubleTapGestureDetector.onTouchEvent(event);
                }
                //横滑调进度优先：被它接管时后续的缩放/移动/单击都不再处理
                if (handleSeekDrag(event)) {
                    //横滑调进度说明这一划不是干净的双击（抬手才真正 seek），挂起的双击动作作废
                    doubleTapPending = false;
                    return false;
                }
                int action = event.getActionMasked();
                int pointerCount = event.getPointerCount();
                boolean singleTouch = pointerCount == 1;
                boolean doubleTouch = pointerCount == 2;

                // Logu.v("gesture", event.getEventTime() + "");
                float previousScale = layout_video.getScaleX();
                scaleGestureDetector.onTouchEvent(event);
                // 原地捏合或关闭双指移动时不会进入拖动分支，缩放后也要立即校正偏移。
                if (layout_video.getScaleX() != previousScale) videoMoveBy(0, 0);

                //空降弹幕：干净的单击命中含时间点的弹幕时跳转，并吞掉这次单击（不切控制层）
                if (action == MotionEvent.ACTION_UP && !gesture_moved && !gesture_scaled
                        && !doubleTapPending && tryAirborneDanmaku(event)) {
                    gesture_click_disabled = true;
                    return false;
                }
                boolean gesture_scaling = scaleGestureListener.scaling;

                if (!gesture_scaled && gesture_scaling)
                    gesture_scaled = true;

                // Logu.v("gesture", (scaling ? "scaled-yes" : "scaled-no"));

                switch (action) {
                    case MotionEvent.ACTION_MOVE:
                        if (singleTouch) {
                            if (!gesture_scaling && !(gesture_scaled && !doublemove_enabled)) {
                                float currentX = event.getX(0); // 单指移动
                                float currentY = event.getY(0);
                                //起步阈值：双击第二下的手指微抖不算拖动，否则画面会被挪走
                                if (!dragActivated) {
                                    if (distanceFromDragStart(currentX, currentY) < touchSlop) break;
                                    dragActivated = true;
                                    gesture_moved = true;
                                    previousX = currentX;
                                    previousY = currentY;
                                    break;
                                }
                                float deltaX = currentX - previousX;
                                float deltaY = currentY - previousY;
                                if (deltaX != 0f || deltaY != 0f) {
                                    videoMoveBy(deltaX, deltaY);
                                    previousX = currentX;
                                    previousY = currentY;
                                }
                            }
                        }
                        if (doubleTouch && doublemove_enabled) {
                            float currentX = (event.getX(0) + event.getX(1)) / 2;
                            float currentY = (event.getY(0) + event.getY(1)) / 2;
                            if (!dragActivated) {
                                if (distanceFromDragStart(currentX, currentY) < touchSlop) break;
                                dragActivated = true;
                                gesture_moved = true;
                                previousX = currentX;
                                previousY = currentY;
                                break;
                            }
                            float deltaX = currentX - previousX;
                            float deltaY = currentY - previousY;
                            if (deltaX != 0f || deltaY != 0f) {
                                videoMoveBy(deltaX, deltaY);
                                previousX = currentX;
                                previousY = currentY;
                            }
                        }
                        break;

                    case MotionEvent.ACTION_DOWN:
                        if (singleTouch) { // 如果是单指按下，设置起始位置为当前手指位置
                            previousX = event.getX(0);
                            previousY = event.getY(0);
                            dragStartX = previousX;
                            dragStartY = previousY;
                            dragActivated = false;
                            // Logu.v("gesture", "touch_start:" + previousX + "," + previousY);
                        }
                        break;

                    case MotionEvent.ACTION_POINTER_DOWN:
                        if (doubleTouch) { // 如果是双指按下，设置起始位置为两指连线的中心点
                            previousX = (event.getX(0) + event.getX(1)) / 2;
                            previousY = (event.getY(0) + event.getY(1)) / 2;
                            if (!dragActivated) {
                                dragStartX = previousX;
                                dragStartY = previousY;
                            }
                            // Logu.v("gesture","double_touch");
                        }
                        break;

                    case MotionEvent.ACTION_POINTER_UP:
                        if (doubleTouch) {
                            int index = event.getActionIndex(); // actionIndex是抬起来的手指位置
                            previousX = event.getX((index == 0 ? 1 : 0));
                            previousY = event.getY((index == 0 ? 1 : 0));
                            if (!dragActivated) {
                                dragStartX = previousX;
                                dragStartY = previousY;
                            }
                            // Logu.v("gesture","single_touch");
                        }
                        break;

                    case MotionEvent.ACTION_UP:
                        if (onLongClick) {
                            onLongClick = false;
                            float normalSpeed = speed_values[seekbar_speed.getProgress()];
                            applySpeed(normalSpeed, "长按加速结束");
                            text_speed.setText(speed_strs[seekbar_speed.getProgress()]);
                            //松手也要给反馈：3x 期间控制栏是隐藏的，用户看不到倍速文字变化（1.3.4 反馈）
                            flashCenterText("已恢复 " + speed_strs[seekbar_speed.getProgress()], 1200);
                        }
                        //抬手才执行双击动作：这一划若已拖动/缩放，就说明是"双击后拖拽缩放"，
                        //动作让位，不再复位/暂停/快进
                        consumePendingDoubleTap();
                        if (gesture_moved)
                            gesture_moved = false;
                        if (gesture_scaled)
                            gesture_scaled = false;
                        dragActivated = false;
                        break;

                    case MotionEvent.ACTION_CANCEL:
                        doubleTapPending = false;
                        gesture_moved = false;
                        gesture_scaled = false;
                        dragActivated = false;
                        break;
                }

                if (!gesture_click_disabled && (gesture_moved || gesture_scaled)) {
                    gesture_click_disabled = true;
                    hidecon.run();
                }

                return false;
            });
        } else {
            layout_control.setOnTouchListener((view, motionEvent) -> {
                if (consumeLockedTouch(motionEvent)) return true;
                if (doubleTapGestureDetector != null) {
                    doubleTapGestureDetector.onTouchEvent(motionEvent);
                }
                //横滑调进度（不允许缩放的分支）：同样优先接管
                if (handleSeekDrag(motionEvent)) {
                    doubleTapPending = false;   //同上：拖动接管后不再是双击
                    return false;
                }
                int action = motionEvent.getActionMasked();
                //空降弹幕：同上，这里是不允许缩放时的分支
                if (action == MotionEvent.ACTION_UP && !gesture_moved && !gesture_scaled
                        && !doubleTapPending && tryAirborneDanmaku(motionEvent)) {
                    gesture_click_disabled = true;
                    return false;
                }
                if (action == MotionEvent.ACTION_UP) {
                    if (onLongClick) {
                        onLongClick = false;
                        float normalSpeed = speed_values[seekbar_speed.getProgress()];
                        applySpeed(normalSpeed, "手势加速结束");
                        text_speed.setText(speed_strs[seekbar_speed.getProgress()]);
                    }
                    consumePendingDoubleTap();
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    doubleTapPending = false;
                }
                return false;
            });
        }

        // 这个管普通点击
        layout_control.setOnClickListener(view -> {
            if (gesture_click_disabled) {
                gesture_click_disabled = false;
                return;
            }
            if (doubleTapGestureDetector != null && System.currentTimeMillis() - doubleTapSeekTimestamp < 400) {
                return;
            }
            clickUI();
        });
        // 这个管长按开始
        layout_control.setOnLongClickListener(view -> {
            if (qookieLocked) return true;
            if (SharedPreferencesUtil.getBoolean("player_longclick", true) && ijkPlayer != null && isPlaying
                    && !isLiveMode) {
                if (!onLongClick && !gesture_click_disabled) {
                    hidecon.run();
                    //长按一旦成立就不是双击了，丢掉挂起的双击动作
                    doubleTapPending = false;
                    applySpeed(3.0f, "长按加速开始");
                    text_speed.setText("x 3.0");
                    //控制栏已被 hidecon 收起，倍速文字跟着一起看不见，必须在屏幕中间补一条提示
                    //（用户反馈 2026-11-08：长按倍速时没有任何反馈，不知道生没生效）
                    flashCenterText("3x 加速中，松手恢复", 1200);
                    onLongClick = true;
                    Logu.v("gesture", "longclick_down");
                    return true;
                }
                return false;
            }
            return false;
        });

    }

    // 子控件（解锁键）优先分发；画面上的其余手势在进入双击、缩放、横滑和长按前截断。
    private boolean consumeLockedTouch(MotionEvent event) {
        if (!qookieLocked || qookieHud == null) return false;
        if (event.getActionMasked() == MotionEvent.ACTION_UP) qookieHud.peekLockButton();
        return true;
    }

    private void autohideReset() {
        layout_control.removeCallbacks(hidecon);
        if (shouldAutohideControls(playerError, menu_opened,
                qookieHud != null && qookieHud.isMoreOpened())) {
            layout_control.postDelayed(hidecon, 4000);
        }
    }

    static boolean shouldAutohideControls(boolean error, boolean quickMenuOpen, boolean qookieMoreOpen) {
        return !error && !quickMenuOpen && !qookieMoreOpen;
    }

    private void setQuickMenuOpened(boolean opened) {
        menu_opened = opened;
        right_second.setVisibility(opened ? View.VISIBLE : View.GONE);
        setPlayerToggleIcon(btn_menu, R.drawable.icon_more_square, opened);
        btn_menu.setAlpha(1f);
    }

    /**
     * 执行挂起的双击动作（只在 ACTION_UP 调用）。
     *
     * <p>为什么不在第二下按下的瞬间执行：quick scale 也是从「第二下按下」开始进入锚定缩放，
     * 两边同时动手就会出现「复位刚做完又被缩走」「缩放和快进同时触发」（2026-11-21 反馈）。
     * 抬手时以「这一划有没有拖动/缩放」做唯一裁决：没拖 = 双击动作，拖了 = 快速缩放。
     */
    private void consumePendingDoubleTap() {
        if (!doubleTapPending) return;
        doubleTapPending = false;
        if (System.currentTimeMillis() - doubleTapPendingAt > 800L) return; // 按住太久，不算双击
        if (ijkPlayer == null || !isPrepared || isLiveMode) return;
        if (qookieLocked) return; // qookie 锁定态：双击快进/暂停一律不生效，只响应点屏幕唤出锁头
        if (gesture_moved || gesture_scaled) return; // 拖过/缩过：这一划让位给快速缩放

        doubleTapSeekTimestamp = System.currentTimeMillis();

        boolean center = isDoubleTapCenter(doubleTapPendingX, doubleTapPendingY);
        //没开双击快进时，左右双击沿用老语义（复位/暂停），不引入区域差异
        if (center || !doubleTapSeekEnabled) {
            boolean canReset = scaleGestureListener != null && scaleGestureListener.can_reset;
            if (canReset && doubleTapResetFirst) {
                resetVideoZoom();
            } else if (hidePlaybackButton) {
                controlVideo();
            } else if (isPlaying) {
                playerPause();
            } else {
                playerResume(true);
            }
            return;
        }

        long seekOffset = doubleTapSeekSeconds * 1000L;
        long newPosition;
        boolean forward = doubleTapPendingX > layout_control.getWidth() / 2.0f;
        if (forward) {
            newPosition = video_now + seekOffset;
            long duration = ijkPlayer.getDuration();
            if (newPosition > duration) newPosition = duration;
        } else {
            newPosition = video_now - seekOffset;
            if (newPosition < 0) newPosition = 0;
        }
        seekToPosition(newPosition);
        PressFeedback.haptic(layout_control);
        //双击快进/快退此前完全没有视觉确认（用户只能看进度条猜）：复用中间提示，
        //带目标时间，和长按加速/音量提示同一套位置
        flashCenterText(getString(R.string.player_double_tap_seek,
                getString(forward ? R.string.player_seek_forward : R.string.player_seek_backward),
                doubleTapSeekSeconds, StringUtil.toTime((int) (newPosition / 1000))), 1000);
    }

    /** 复位画面：缩放归 1、位置回原始居中；同时清掉"可复位"标记，避免重复复位 */
    private void resetVideoZoom() {
        if (scaleGestureListener != null) scaleGestureListener.can_reset = false;
        layout_video.setScaleX(1.0f);
        layout_video.setScaleY(1.0f);
        videoMoveBy(0, 0);
    }

    private float distanceFromDragStart(float x, float y) {
        return (float) Math.hypot(x - dragStartX, y - dragStartY);
    }

    private void clickUI() {
        //qookie 锁定态：锁头 2 秒后自动隐藏，点画面临时唤出以解锁；
        //此时不切换控制栏显隐、不触发双击快进/暂停。
        if (qookieLocked && qookieHud != null) {
            qookieHud.peekLockButton();
            return;
        }
        long now_timestamp = System.currentTimeMillis();
        if (now_timestamp - timestamp_click < 300) {
            boolean canReset = SharedPreferencesUtil.getBoolean("player_scale", true)
                    && scaleGestureListener != null
                    && scaleGestureListener.can_reset;
            boolean doubleTapResetFirst = SharedPreferencesUtil.getBoolean("player_doubletap_reset_first", true);

            if (canReset && doubleTapResetFirst) {
                resetVideoZoom();
            } else if (!isLiveMode) {
                if (hidePlaybackButton)
                    controlVideo();
                else if (isPlaying)
                    playerPause();
                else
                    playerResume(true);
                showcon();
            }
        } else {
            timestamp_click = now_timestamp;
            if (!controlsShown)
                showcon();
            else
                hidecon.run();
        }
    }

    // ---------------------------------------------------------------- 横滑调进度

    /**
     * 单指左右滑动调进度。
     *
     * <p>返回 true 表示这次事件已被进度拖动接管，调用方不要再走缩放/移动/单击那一套。
     *
     * <p>接管条件：单指、未放大画面、不是长按 3x、不是双指缩放；水平位移先超过 8dp，
     * 且横向位移要达到纵向的 1.5 倍（防止斜着滑时误触）。放大画面后单指拖动仍然是拖动画布，
     * 否则"缩放后想挪画面"就没法用了。
     *
     * <p>按下时记住当前播放位置，拖动中只更新提示文字，**松手才真正 seek**——
     * 边拖边 seek 会让播放器不停重建缓冲，手表上直接卡成幻灯片。
     */
    private boolean handleSeekDrag(MotionEvent event) {
        if (!SharedPreferencesUtil.getBoolean("player_swipe_seek", true)) return false;
        if (isLiveMode || !isPrepared || ijkPlayer == null) return false;
        final int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            seekDragActive = false;
            seekDragStartX = event.getX(0);
            seekDragStartY = event.getY(0);
            seekDragStartPos = video_now;
            return false;
        }

        if (action == MotionEvent.ACTION_MOVE) {
            if (event.getPointerCount() != 1) {    //中途多指：退出拖动状态，交给缩放分支
                if (seekDragActive) {
                    seekDragActive = false;
                    hideVolume.run();
                }
                return false;
            }
            if (onLongClick || gesture_scaled) return false;
            float dx = event.getX(0) - seekDragStartX;
            float dy = event.getY(0) - seekDragStartY;
            if (!seekDragActive) {
                float slop = ToolsUtil.dp2px(8f);
                if (Math.abs(dx) < slop || Math.abs(dx) < Math.abs(dy) * 1.5f) return false;
                if (isVideoZoomed()) return false;
                seekDragActive = true;
                gesture_click_disabled = true;   //别让松手后的那次单击把控制栏切走
                layout_control.removeCallbacks(hidecon);
                seekDragSpanMs = computeSeekSpanMs();
                Logu.d("gesture", "横滑调进度开始 pos=" + seekDragStartPos + " span=" + seekDragSpanMs);
            }
            long duration = currentDurationMs();
            long target = seekDragStartPos
                    + (long) (dx / Math.max(1f, layout_control.getWidth()) * seekDragSpanMs);
            if (target < 0) target = 0;
            if (duration > 0 && target > duration) target = duration;
            seekDragTargetPos = target;
            showSeekDragHint(duration);
            return true;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (!seekDragActive) return false;
            seekDragActive = false;
            if (action == MotionEvent.ACTION_UP) {
                seekToPosition(seekDragTargetPos);
                showCenterText("已跳转到 " + StringUtil.toTime((int) (seekDragTargetPos / 1000)));
                Logu.d("gesture", "横滑调进度结束 target=" + seekDragTargetPos);
            } else {
                hideVolume.run();
            }
            gesture_click_disabled = true;
            autohideReset();
            return true;
        }
        return seekDragActive;
    }

    /** 满屏宽度对应的可拖动时长：短视频整屏就是全片，长视频按 1/6 且夹在 30s~300s，再乘灵敏度档位 */
    private long computeSeekSpanMs() {
        long duration = currentDurationMs();
        long base;
        if (duration <= 0) {
            base = 60000L;
        } else {
            base = Math.max(30000L, Math.min(300000L, duration / 6));
        }
        //灵敏度在设置页是 input_float（putFloat 写入），必须用 getFloat 读：
        //getString 读 float 存档会抛 ClassCastException，横滑一触发就崩（1.2.9 实测）
        float scale = PlayerSeekPolicies.swipeScale(
                SharedPreferencesUtil.getFloat(PlayerSeekPolicies.KEY_SWIPE_SEEK_SCALE, PlayerSeekPolicies.DEFAULT_SCALE));
        return (long) (base * scale);
    }

    private long currentDurationMs() {
        long duration = video_all;
        if (duration <= 0 && ijkPlayer != null) {
            try {
                duration = ijkPlayer.getDuration();
            } catch (Throwable ignored) {
            }
        }
        return Math.max(duration, 0);
    }

    /** 是否是本地缓存视频（非在线、非直播、非本地音频文件），只有这类才走本地续播。 */
    private boolean isLocalVideoForResume() {
        //isLocalAudioFile 在 onCreate 里才赋值，而本方法在 getExtras（更早）就会被调用，
        //所以这里直接读 intent 里的 audio_only，避免本地音频文件被当成视频写进度
        return !isImportedVideo && !isOnlineVideo && !isLiveMode && !isLocalAudioFile
                && !getIntent().getBooleanExtra("audio_only", false)
                && video_url != null && !video_url.isEmpty();
    }

    /** 本地视频所在目录，用于读写 .video_meta.json；取不到返回 null。 */
    private File localVideoFolder() {
        if (video_url == null || video_url.isEmpty()) return null;
        File file = new File(video_url);
        File parent = file.getParentFile();
        return parent != null ? parent : null;
    }

    /** 退出/切后台时保存本地视频进度；隐私模式或开关关闭时不写。 */
    private void saveLocalProgressNow() {
        if (!isLocalVideoForResume()) return;
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVACY_MODE, false)) return;
        if (!SharedPreferencesUtil.getBoolean("player_local_resume", true)) return;
        if (ijkPlayer == null || !isPrepared) return;
        File folder = localVideoFolder();
        if (folder == null) return;
        long position = video_now;
        long duration = currentDurationMs();
        CenterThreadPool.run(() -> VideoMetaManager.saveProgress(folder, position, duration));
    }

    /** 画面是否被放大过（放大后单指拖动要留给"拖动画布"） */
    private boolean isVideoZoomed() {
        return layout_video != null
                && (layout_video.getScaleX() > 1.02f || layout_video.getScaleY() > 1.02f);
    }

    /** 拖动中的提示：目标时间 / 总时长（+/- 秒数） */
    private void showSeekDragHint(long duration) {
        if (text_volume == null) return;
        long delta = seekDragTargetPos - seekDragStartPos;
        String arrow = delta >= 0 ? "快进 " : "快退 ";
        String text = arrow + StringUtil.toTime((int) (seekDragTargetPos / 1000));
        if (duration > 0) text += " / " + StringUtil.toTime((int) (duration / 1000));
        text += "（" + (delta >= 0 ? "+" : "-") + Math.abs(delta) / 1000 + "s）";
        text_volume.setText(text);
        text_volume.setVisibility(View.VISIBLE);
        text_volume.removeCallbacks(hideVolume);
    }

    /** 中间闪一条提示（1.2 秒后自动消失），用于松手后的"已跳转到 xx" */
    private void showCenterText(String text) {
        if (text_volume == null) return;
        text_volume.setText(text);
        text_volume.setVisibility(View.VISIBLE);
        text_volume.removeCallbacks(hideVolume);
        text_volume.postDelayed(hideVolume, 1200);
    }

    /**
     * “跳到指定时间”：弹出输入框，输入秒数或 mm:ss / hh:mm:ss 后直接 seek。
     *
     * <p>直播没有时间点，不显示入口；时长未知时也不让跳，避免跳到非法位置。
     */
    /**
     * 定时关闭（视频）：到点直接退出播放页。
     *
     * <p>视频播放的所有权在本页（持有 ijkPlayer），页面销毁即停播，所以定时也挂本页
     * mainHandler；进程被回收时一并失效（未引入 AlarmManager/WorkManager）。
     */
    private Dialog showSleepTimerDialog() {
        final int[] minutes = {0, 15, 30, 45, 60, 90, 120};
        final String[] items = {"关闭定时", "15 分钟", "30 分钟", "45 分钟", "60 分钟", "90 分钟",
                "120 分钟", "自定义…"};
        int checked = 0;
        long left = sleepTimerDeadline > 0
                ? sleepTimerDeadline - SystemClock.elapsedRealtime() : 0;
        if (left > 0) {
            int current = (int) Math.round(left / 60000.0);
            for (int i = 1; i < minutes.length; i++) {
                if (Math.abs(current - minutes[i]) <= 7) {
                    checked = i;
                    break;
                }
            }
        }
        return new AdaptiveDialog.Builder(this)
                .setTitle("定时关闭")
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    dialog.dismiss();
                    //最后一项是「自定义…」：预设档位只有 minutes.length 个
                    if (which >= minutes.length) {
                        showCustomSleepTimerDialog();
                        return;
                    }
                    applySleepTimer(minutes[which]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 自定义定时（分钟）：1-600，越界只提示不生效 */
    private void showCustomSleepTimerDialog() {
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHint("分钟（1-600）");
        new AdaptiveDialog.Builder(this)
                .setTitle("自定义定时关闭")
                .setView(input)
                .setPositiveButton("确定", (dialog, which) -> {
                    int minutes;
                    try {
                        minutes = Integer.parseInt(input.getText().toString().trim());
                    } catch (Throwable t) {
                        MsgUtil.showMsg("请输入分钟数");
                        return;
                    }
                    if (minutes < 1 || minutes > 600) {
                        MsgUtil.showMsg("请输入 1-600 之间的分钟数");
                        return;
                    }
                    applySleepTimer(minutes);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 投屏入口：已在投屏就直接回遥控器，否则搜索同一局域网内的电视。
     *
     * <p>只支持 B 站在线视频与番剧：直播是 FLV/DASH，电视端吃不下；本地文件电视也拿不到；
     * 第三方源没有 B 站 cid，取不到 TV 接口的片源。
     */
    private void showCastDevices() {
        if (CastSession.get().isCasting()) {
            startActivity(new Intent(this, CastRemoteActivity.class));
            return;
        }
        if (!isOnlineVideo || isLiveMode) {
            MsgUtil.showMsg("直播和本地视频暂不支持投屏");
            return;
        }
        if (isThirdPartyPlayback) {
            MsgUtil.showMsg("第三方源暂不支持投屏");
            return;
        }
        if (aid == 0 && epid == 0) {
            MsgUtil.showMsg("当前视频没有可投屏的稿件信息");
            return;
        }

        final long castAid = aid, castCid = cid, castEpid = epid;
        final int castQn = currentQuality;
        final String castTitle = videoTitle;
        final long castDuration = video_all;
        final long castPosition = video_now;

        new CastDeviceDialog(this, device -> {
            MsgUtil.showMsg("正在准备投屏…");
            CenterThreadPool.run(() -> {
                try {
                    CastApi.CastSource source = CastApi.getCastSource(castAid, castCid, castEpid, castQn);
                    long duration = source.durationMs > 0 ? source.durationMs : castDuration;
                    // 分段片源只能播第一段：进度条按第一段时长算，避免拖到电视播不到的位置
                    if (source.segments > 1 && source.firstSegmentMs > 0)
                        duration = source.firstSegmentMs;
                    final long castMediaDuration = duration;
                    final int segmentCount = source.segments;
                    final long firstSegmentMs = source.firstSegmentMs;
                    CastSession.get().start(device, source.url, castTitle, castMediaDuration, castPosition,
                            new CastSession.ResultCallback() {
                                @Override
                                public void onSuccess() {
                                    castStarted = true;
                                    if (isPlaying) playerPause();
                                    if (segmentCount > 1) {
                                        long minutes = firstSegmentMs / 60000;
                                        MsgUtil.showMsgLong("该视频分成 " + segmentCount
                                                + " 段，电视上只会播放第一段"
                                                + (minutes > 0 ? "（约 " + minutes + " 分钟）" : ""));
                                    }
                                    MsgUtil.showMsg("已投屏到 " + device.displayName());
                                    startActivity(new Intent(PlayerActivity.this, CastRemoteActivity.class));
                                }

                                @Override
                                public void onError(String message) {
                                    MsgUtil.showMsgLong(message);
                                }
                            });
                } catch (Exception e) {
                    MsgUtil.showMsgLong("投屏失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()));
                }
            });
        });
    }

    private void applySleepTimer(int minutes) {
        if (mainHandler != null) mainHandler.removeCallbacks(sleepTimerRunnable);
        if (minutes <= 0) {
            sleepTimerDeadline = 0;
            MsgUtil.showMsg("已取消定时关闭");
            return;
        }
        long delay = minutes * 60_000L;
        sleepTimerDeadline = SystemClock.elapsedRealtime() + delay;
        if (mainHandler != null) mainHandler.postDelayed(sleepTimerRunnable, delay);
        MsgUtil.showMsg("已设置 " + minutes + " 分钟后退出播放");
    }

    private Dialog showJumpTimeDialog() {
        if (isLiveMode || !isPrepared || ijkPlayer == null) {
            MsgUtil.showMsg("当前视频不支持跳转到指定时间");
            return null;
        }
        long duration = currentDurationMs();
        if (duration <= 0) {
            MsgUtil.showMsg("还没获取到视频时长，稍后再试");
            return null;
        }
        JumpTimeInputView input = new JumpTimeInputView(this, PlayerSeekPolicies.jumpHint(duration));
        AdaptiveDialog.Builder builder = new AdaptiveDialog.Builder(this)
                .setTitle("跳到指定时间")
                .setMessage("输入秒数或 mm:ss / hh:mm:ss")
                .setView(input)
                .setPositiveButton("跳转", (dialog, which) -> {
                    Long seconds = PlayerSeekPolicies.parseJumpSeconds(input.enteredTime());
                    if (seconds == null) {
                        MsgUtil.showMsg("时间格式不正确");
                        return;
                    }
                    Long targetMs = PlayerSeekPolicies.clampJumpMs(seconds * 1000L, duration);
                    if (targetMs == null) {
                        MsgUtil.showMsg("当前视频不支持跳转");
                        return;
                    }
                    seekToPosition(targetMs);
                    showCenterText("已跳转到 " + StringUtil.toTime((int) (targetMs / 1000)));
                })
                .setNegativeButton("取消", null);
        Dialog d = builder.show();
        autohideReset();
        return d;
    }

    private boolean isDoubleTapCenter(float x, float y) {
        float viewWidth = layout_control.getWidth();
        float viewHeight = layout_control.getHeight();
        float centerWidth = viewWidth * 0.4f;
        float centerHeight = viewHeight * 0.4f;
        float centerLeft = (viewWidth - centerWidth) / 2.0f;
        float centerTop = (viewHeight - centerHeight) / 2.0f;
        return x >= centerLeft && x <= centerLeft + centerWidth
                && y >= centerTop && y <= centerTop + centerHeight;
    }

    // ======================== qookie 圆形表盘 HUD ========================
    /**
     * 创建 qookie HUD 覆盖到 control_layout 上，并把原矩形控件隐藏。
     * 只做一次，布局尺寸由 HUD 自己按短边计算。所有点击回调到本类复用既有方法。
     */
    private void initQookieHud() {
        if (layout_control == null || qookieHud != null) return;
        try {
            qookieHud = new QookieHudView(this);
            //control_layout 是 RelativeLayout，用 addView 直接铺满
            RelativeLayout.LayoutParams rlp = new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT);
            layout_control.addView(qookieHud, rlp);

            //收起态沿圆屏下边缘的极细弧形进度条：铺满容器以便按圆屏几何画弧，
            //独立于 HUD 淡入淡出，初始隐藏（控制栏默认展开）
            qookieEdgeBar = new QookieEdgeBar(this);
            RelativeLayout.LayoutParams ebp = new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT);
            layout_control.addView(qookieEdgeBar, ebp);
            qookieEdgeBar.setVisibility(View.GONE);

            qookieHud.setActions(new QookieHudView.QookieActions() {
                @Override public void qookiePlayPause() { controlVideo(); }
                @Override public void qookieVolumeUp() { changeVolume(true); }
                @Override public void qookieVolumeDown() { changeVolume(false); }
                @Override public void qookieSeekForward() { seekBySeconds(1); }
                @Override public void qookieSeekBack() { seekBySeconds(-1); }
                @Override public void qookieToggleDanmaku() {
                    if (btn_danmaku != null) btn_danmaku.performClick();
                }
                @Override public void qookieSendDanmaku() {
                    if (btn_danmaku_send != null) btn_danmaku_send.performClick();
                }
                @Override public void qookieToggleSubtitle() {
                    if (btn_subtitle != null) btn_subtitle.performClick();
                }
                @Override public void qookieToggleLoop() {
                    if (btn_loop != null) btn_loop.performClick();
                }
                @Override public void qookieSleepTimer() { qookieTogglePopup(POPUP_SLEEP); }
                @Override public void qookieJumpTime() { qookieTogglePopup(POPUP_JUMP); }
                @Override public void qookieVideoPoll() { showVideoPoll(); }
                @Override public void qookieInteractionBacktrack() { rewindInteractionChoice(); }
                @Override public void qookieShowInfo() { qookieTogglePopup(POPUP_INFO); }
                @Override public void qookieToggleLock() { toggleQookieLock(); }
                @Override public void qookieBack() { onBackPressed(); }
                @Override public void qookieToggleMore() { toggleQookieMore(); }
                @Override public void qookieSpeed() { qookieTogglePopup(POPUP_SPEED); }
                @Override public void qookiePageSelector() {
                    if (btn_page_selector != null) btn_page_selector.performClick();
                    else MsgUtil.showMsg("当前视频无分P");
                }
                @Override public void qookieAutoNext() { toggleAutoNext(); }
                @Override public void qookieViewPoint() { showViewPointSelectorCard(); }
                @Override public void qookieRotate() {
                    if (btn_rotate != null) btn_rotate.performClick();
                }
                @Override public void qookieQuality() {
                    if (isLiveMode) MsgUtil.showMsg("直播无清晰度选项");
                    else if (!isOnlineVideo || isThirdPartyPlayback) MsgUtil.showMsg("当前视频不支持切换清晰度");
                    else showQualitySelectorCard();
                }
                @Override public void qookieCast() { showCastDevices(); }
                @Override public void qookieCapAction() {
                    //本轮：点顶部标题默认=返回（左上按钮已让位给随心按钮）
                    int cap = SharedPreferencesUtil.getInt(SharedPreferencesUtil.PLAYER_QOOKIE_CAP_ACTION,
                            QookieHudView.CAP_EXIT);
                    if (cap == QookieHudView.CAP_EXIT) onBackPressed();
                    else if (cap == QookieHudView.CAP_INFO) qookieTogglePopup(POPUP_INFO);
                }
                @Override public void qookieScrollActive(boolean active) {
                    //滚动展开区期间暂停控制栏自动隐藏，松手后恢复计时，避免「滚着滚着消失」
                    if (layout_control == null) return;
                    if (active) layout_control.removeCallbacks(hidecon);
                    else autohideReset();
                }
                @Override public void qookieVolumeLongPress() {
                    //长按音量键呼出无极调音（面板置顶在 showPlayerPanel 里统一处理）
                    showVolumePanel();
                }
            });

            //随心按钮（左上+三个加号）功能绑定 + 直播态默认布局
            qookieHud.setPlusActions(
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_LEFT,
                            QookieHudView.DEFAULT_PLUS_ACTION_LEFT),
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP,
                            QookieHudView.DEFAULT_PLUS_ACTION),
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM,
                            QookieHudView.DEFAULT_PLUS_ACTION_BOTTOM),
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT,
                            QookieHudView.DEFAULT_PLUS_ACTION_RIGHT));
            //四个随心按钮/锁头分别开关（默认全开）
            qookieHud.setPlusEnable(
                    SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_LEFT_ENABLE, true),
                    SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP_ENABLE, true),
                    SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM_ENABLE, true),
                    SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT_ENABLE, true),
                    SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_LOCK_ENABLE, true));
            //按钮显示顺序串（空=全部默认）
            qookieHud.setButtonOrder(SharedPreferencesUtil.getString(
                    SharedPreferencesUtil.PLAYER_QOOKIE_BUTTON_ORDER, ""));
            //「更多」菜单顺序与显隐（更多菜单设置页配置）：把各功能独立 show key 为 false 的
            //组装成隐藏串传给 HUD（设置页与 HUD 解耦，默认值全开）。
            StringBuilder moreHidden = new StringBuilder();
            for (String id : com.RobinNotBad.BiliClient.activity.settings.SettingQookieMoreActivity.MORE_IDS_FOR_HOST) {
                if (!SharedPreferencesUtil.getBoolean(
                        com.RobinNotBad.BiliClient.activity.settings.SettingQookieMoreActivity.showKey(id), true)) {
                    if (moreHidden.length() > 0) moreHidden.append(",");
                    moreHidden.append(id);
                }
            }
            qookieHud.setMoreConfig(
                    SharedPreferencesUtil.getString(SharedPreferencesUtil.PLAYER_QOOKIE_MORE_ORDER, ""),
                    moreHidden.toString());
            //「更多」展开列表左右显示（0=右默认 / 1=左，设置页可切）
            qookieHud.setMoreSide(SharedPreferencesUtil.getInt(
                    SharedPreferencesUtil.PLAYER_QOOKIE_MORE_SIDE, 0));
            //顶部胶囊操作（默认=返回）+ 背景透明度
            qookieHud.setCapAction(SharedPreferencesUtil.getInt(
                    SharedPreferencesUtil.PLAYER_QOOKIE_CAP_ACTION, QookieHudView.CAP_EXIT));
            qookieHud.setBgAlpha(SharedPreferencesUtil.getInt(
                    SharedPreferencesUtil.PLAYER_QOOKIE_BG_ALPHA, 100));
            //按钮轨道半径（图纸单位，默认 135，夹取 135~150）
            qookieHud.setOrbitUnits(SharedPreferencesUtil.getFloat(
                    SharedPreferencesUtil.PLAYER_QOOKIE_ORBIT_RADIUS, QookieHudView.DORBIT));
            //直播态：右上详情/左下发弹幕/右下弹幕开关
            qookieHud.setLiveMode(isLiveMode);
            //分段跳转：分段数据异步加载，加载成功后由 loadViewPoints 置 true
            qookieHud.setViewpointAvailable(false);

            //进度拖动：进度条单位是 ms，直接用 seekToPosition
            qookieHud.setSeekListener(progressMs -> {
                seekToPosition(progressMs);
                autohideReset();
            });

            //隐藏原矩形控件：顶栏/左列/右列/底栏/返回热区/进度文字条
            int[] hideIds = {R.id.top, R.id.back_hot, R.id.left_control, R.id.right_control,
                    R.id.bottom_control, R.id.bottom_text_bar};
            for (int id : hideIds) {
                View v = findViewById(id);
                if (v != null) v.setVisibility(View.GONE);
            }
            //字幕在 XML 里锚在 bottom_text_bar 之上；qookie 把该锚点 GONE 后 layout_above
            //失效，字幕会弹到屏幕顶部。改为贴底居中 + 留白，让字幕显示在圆盘下方区域。
            if (text_subtitle != null && text_subtitle.getLayoutParams()
                    instanceof android.widget.RelativeLayout.LayoutParams) {
                android.widget.RelativeLayout.LayoutParams lp =
                        (android.widget.RelativeLayout.LayoutParams) text_subtitle.getLayoutParams();
                lp.removeRule(android.widget.RelativeLayout.ABOVE);
                lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_BOTTOM);
                lp.addRule(android.widget.RelativeLayout.CENTER_HORIZONTAL);
                lp.bottomMargin = ToolsUtil.dp2px(96f);
                text_subtitle.setLayoutParams(lp);
            }
            //应用用户自定义字幕字号/竖直偏移（在基准 96dp 之上叠加）
            applySubtitleStyle();
            //初始播放状态和时钟显隐。
            qookieHud.setPlaying(isPlaying);
            qookieHud.setClockShown(SharedPreferencesUtil.getBoolean("player_show_clock", true));
            qookieHud.setProgressText(progress_str != null ? progress_str : "");
            //人数显隐跟随「显示实时人数」开关：关掉时 qookie HUD 不再显示人数（此前无视开关一直显示）
            qookieHud.setOnlineShown(SharedPreferencesUtil.getBoolean("player_show_online", false));
            qookieHud.setOnline(online_number != null ? online_number : "");
            syncQookieToggleStates();
        } catch (Throwable t) {
            //HUD 初始化失败不能拖垮播放页：退化成新版控制栏并恢复被隐藏的控件
            qookieHud = null;
            qookie_layout = false;
            for (int id : new int[]{R.id.top, R.id.left_control, R.id.right_control,
                    R.id.bottom_control, R.id.bottom_text_bar}) {
                View v = findViewById(id);
                if (v != null) v.setVisibility(View.VISIBLE);
            }
        }
    }

    /** 把当前进度/时长/人数/播放态同步到 qookie HUD（在播放 tick 里调用）。 */
    private void syncQookieProgress() {
        if (qookieHud == null) return;
        try {
            qookieHud.setProgress(video_now, Math.max(video_all, 1));
            qookieHud.setPlaying(isPlaying);
            qookieHud.setProgressText(formatPlaybackProgress(video_now));
            qookieHud.setOnline(online_number != null ? online_number : "0");
            syncQookieToggleStates();
            if (qookieEdgeBar != null) qookieEdgeBar.setProgressValue(video_now, Math.max(video_all, 1));
        } catch (Throwable ignored) { }
    }

    /** 把弹幕/字幕/循环的开关态同步到 qookie HUD：开=主题色，关=白色。 */
    private void syncQookieToggleStates() {
        if (qookieHud == null) return;
        qookieHud.setToggleState(QookieHudView.ACT_DANMAKU, isDanmakuVisible);
        qookieHud.setToggleState(QookieHudView.ACT_SUBTITLE, subtitles != null && subtitles.length > 0);
        qookieHud.setToggleState(QookieHudView.ACT_LOOP, loop_enabled);
        qookieHud.setToggleState(QookieHudView.ACT_AUTONEXT, auto_next_enabled);
    }

    //qookie 弹窗类动作类型：再次点击同一个即关闭（只打开不关闭会卡住控制盘）
    private static final int POPUP_SPEED = 1, POPUP_SLEEP = 2, POPUP_JUMP = 3, POPUP_INFO = 4;

    /**
     * qookie 弹窗/面板统一 toggle：已打开同类则关闭，否则关掉旧弹窗再开新的。
     * 倍速走 showPlayerPanel/hidePlayerPanel（View），定时/跳转/详情走 AdaptiveDialog（Dialog）。
     */
    private void qookieTogglePopup(int kind) {
        hideBatteryAudioOffer();
        //同类已开 → 关掉
        if (kind == POPUP_SPEED) {
            if (qookieOpenPanel != null && qookieOpenPanel.getVisibility() == View.VISIBLE) {
                hidePlayerPanel(qookieOpenPanel);
                qookieOpenPanel = null;
                return;
            }
        } else {
            if (qookieOpenDialog != null && qookieOpenDialog.isShowing()) {
                qookieOpenDialog.dismiss();
                qookieOpenDialog = null;
                return;
            }
        }
        //不同类已开 → 先关旧的
        closeQookiePopup();

        switch (kind) {
            case POPUP_SPEED:
                if (isLiveMode) { MsgUtil.showMsg("直播不支持倍速"); return; }
                if (layout_speed != null) {
                    qookieOpenPanel = layout_speed;
                    showPlayerPanel(layout_speed);
                }
                break;
            case POPUP_SLEEP:
                qookieOpenDialog = showSleepTimerDialog();
                break;
            case POPUP_JUMP:
                qookieOpenDialog = showJumpTimeDialog();
                break;
            case POPUP_INFO:
                qookieOpenDialog = showQookieVideoInfo();
                break;
        }
        autohideReset();
    }

    /** 关掉当前由 qookie 打开的任意弹窗（不区分类型）。 */
    private void closeQookiePopup() {
        if (qookieOpenPanel != null) {
            if (qookieOpenPanel.getVisibility() == View.VISIBLE) hidePlayerPanel(qookieOpenPanel);
            qookieOpenPanel = null;
        }
        if (qookieOpenDialog != null) {
            if (qookieOpenDialog.isShowing()) qookieOpenDialog.dismiss();
            qookieOpenDialog = null;
        }
    }

    /** 弓形「更多」展开/收起（qookie 专用，与矩形菜单互不影响）。 */
    private void toggleQookieMore() {
        if (qookieHud == null) return;
        qookieHud.setMoreOpened(!qookieHud.isMoreOpened());
        autohideReset();
    }

    /** 锁定/解锁 qookie 控制层：锁定后只留锁头可点（点它解锁），其余隐藏防误触。 */
    private boolean qookieLocked = false;
    private void toggleQookieLock() {
        hideBatteryAudioOffer();
        qookieLocked = !qookieLocked;
        if (qookieHud != null) {
            doubleTapPending = false;
            seekDragActive = false;
            gesture_click_disabled = false;
            qookieHud.setLocked(qookieLocked);
            //锁定态锁头要一直可见，不能被自动隐藏；解锁后恢复常规自动隐藏节奏
            qookieHud.animate().cancel();
            qookieHud.setAlpha(1f);
            qookieHud.setVisibility(View.VISIBLE);
        }
        if (qookieEdgeBar != null) qookieEdgeBar.setVisibility(qookieLocked ? View.VISIBLE : View.GONE);
        MsgUtil.showMsg(qookieLocked ? "已锁定控制盘\n点屏幕唤出锁头解锁" : "已解除锁定");
        if (!qookieLocked) autohideReset();
    }

    /** 视频详细信息弹窗（每行可单独复制，UP 主显示 ID/MID）。 */
    private Dialog showQookieVideoInfo() {
        String[] rows = {
                "标题：" + (videoTitle != null ? videoTitle : "-"),
                //按反馈：UP 主要显示 ID（MID）而不是名称。用 upMid 快照值，
                //避免 mid 被进度上报覆盖成登录用户自己（播放中点开弹窗时）。
                "UP主 ID：" + upMid,
                "BV号：" + (bvid != null && !bvid.isEmpty() ? bvid : "-"),
                "AV号：" + aid,
                "CID：" + cid,
                (epid != 0 ? "EP号：" + epid : null),
                "时长：" + (progress_str != null ? progress_str : "-"),
                "清晰度：" + qualityLabelOrDash(),
                "画质值(qn)：" + (actualQuality > 0 ? Integer.toString(actualQuality) : "-")
        };

        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = com.RobinNotBad.BiliClient.util.ToolsUtil.dp2px(2);
        for (String row : rows) {
            if (row == null) continue;
            android.widget.TextView tv = new android.widget.TextView(this);
            tv.setText(row);
            tv.setTextSize(14f);
            tv.setPadding(pad, pad, pad, pad);
            //每行单独复制：长按走项目统一的复制页（含 value 纯值，方便只取 BV/CID 等）
            final String value = row.contains("：") ? row.substring(row.indexOf("：") + 1) : row;
            tv.setOnLongClickListener(v -> {
                com.RobinNotBad.BiliClient.util.StringUtil.copyText(this, value);
                com.RobinNotBad.BiliClient.util.MsgUtil.showMsg("已复制：" + value);
                return true;
            });
            box.addView(tv);
        }
        //可竖向滚动，行多时不溢出
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        AdaptiveDialog.Builder info = new AdaptiveDialog.Builder(this)
                .setTitle("视频详细信息（长按复制每项）");
        boolean offersResync = canManuallyResyncLive();
        if (offersResync) {
            // AdaptiveDialog already scrolls its content; avoid a nested ScrollView in
            // the height-constrained live confirmation (especially a zoomed round watch).
            LiveManualResync.Request request = liveManualResync.begin(ijkPlayer, retirementGeneration);
            info.fitWatchConfirmationBeforeDetails().setView(box)
                    .setMessage("音画不同步？可尝试重连。")
                    .setNegativeButton("重连直播", (dialog, which) ->
                            openLiveResyncFromInfo(request, dialog))
                    .setPositiveButton("关闭", (dialog, which) -> liveManualResync.cancel(request))
                    .setOnCancelListener(dialog -> liveManualResync.cancel(request))
                    .setOnDismissListener(dialog -> {
                        if (liveResyncInfoDialog == dialog) liveResyncInfoDialog = null;
                        liveManualResync.cancel(request);
                    });
        } else {
            scroll.addView(box);
            info.setView(scroll).setPositiveButton("关闭", null);
        }
        Dialog d = info.show();
        if (offersResync) liveResyncInfoDialog = d;
        autohideReset();
        return d;
    }

    private String qualityLabelOrDash() {
        String qualityName = PlaybackQualityPolicy.qualityLabel(actualQuality);
        return qualityName == null ? "-" : qualityName;
    }

    //控制栏显隐统一走 150ms 透明度过渡（ViewPropertyAnimator 硬件合成）：
    //此前是硬切换 GONE/VISIBLE，观感生硬；取消挂起动画再切，快速连点不串
    private static final long CONTROL_FADE_MS = 150;

    //淡入淡出的"目标"状态：淡出动画期间容器可见性仍是 VISIBLE（endAction 未跑），
    //所有读 layout_top.getVisibility() 做决策的地方（点击切换/onPrepared/debug按钮）
    //必须读这个字段而不是真实可见性，否则会拿到中间态
    private boolean controlsShown = true;

    private void applyButtonProfile() {
        if (qookie_layout || layout_control == null) return;
        String profile = PlayerLayout.profile(legacy_control_layout, screen_round, screen_width > screen_height);
        if (profile.equals(appliedButtonProfile)) {
            updateCompactSquareChrome();
            return;
        }
        appliedButtonProfile = profile;
        if (sideButtonSizing != null) {
            sideButtonSizing.restore();
            sideButtonSizing = null;
        }
        if (buttonLayer != null) {
            buttonLayer.restore();
            buttonLayer = null;
            seekColumnButtonSizePx = -1;
        }
        PlayerLayout layout = PlayerLayout.read(profile);
        if (layout == null) {
            updateCompactSquareChrome();
            return;
        }
        // Only actual layout edits should move views out of their original rows.
        boolean customLayer = layout.needsCustomLayer();
        if (customLayer) {
            buttonLayer = new PlayerButtonLayer(layout_control, layout, legacy_control_layout, screen_round);
            buttonLayer.setVisibility(controlsShown ? View.VISIBLE : View.GONE);
        }
        sideButtonSizing = new PlayerSideButtonSizing(layout_control, layout, customLayer);
        updateCompactSquareChrome();
    }

    private void updateCompactSquareChrome() {
        boolean enable = false;
        if (!legacy_control_layout && !qookie_layout && !screen_round && !screen_landscape
                && getResources().getConfiguration().orientation != Configuration.ORIENTATION_LANDSCAPE
                && screen_width <= screen_height && buttonLayer == null
                && !com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundScreen(this)) {
            DisplayMetrics real = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(real);
            enable = SquareWatchButtonPosition.isCompactWatchRectangle(real.widthPixels, real.heightPixels, real.density);
        }
        if (enable == compactSquareChromeEnabled) return;
        if (compactSquarePlayerChrome == null) {
            compactSquarePlayerChrome = new CompactSquarePlayerChrome(right_control, text_progress);
        }
        compactSquareChromeEnabled = enable;
        compactSquarePlayerChrome.setEnabled(enable);
        View menu = findViewById(R.id.menu_btn);
        if (menu != null && menu.getParent() instanceof View
                && menu.getParent().getParent() == right_control) {
            ((View) menu.getParent()).setTranslationY(0f);
        }
    }

    private void fadeControls(boolean show) {
        if (buttonLayer != null) buttonLayer.setVisibility(show ? View.VISIBLE : View.GONE);
        controlsShown = show;
        //qookie 圆盘：整层 HUD 跟随控制栏显隐（锁定态除外）；原矩形控件已在 initQookieHud 里隐藏
        //收起时显示屏幕下边缘极细进度条（锁定态也显示），展开时隐藏
        if (qookieEdgeBar != null)
            qookieEdgeBar.setVisibility((!show || qookieLocked) ? View.VISIBLE : View.GONE);
        if (qookieHud != null && !qookieLocked) {
            qookieHud.animate().cancel();
            if (!show && qookieHud.isMoreOpened()) qookieHud.setMoreOpened(false);
            if (show) {
                if (qookieHud.getVisibility() != View.VISIBLE) {
                    qookieHud.setAlpha(0f);
                    qookieHud.setVisibility(View.VISIBLE);
                }
                qookieHud.animate().alpha(1f).setDuration(CONTROL_FADE_MS);
            } else {
                qookieHud.animate().alpha(0f).setDuration(CONTROL_FADE_MS)
                        .withEndAction(() -> qookieHud.setVisibility(View.GONE));
            }
        }
        //左侧纵列（±N 秒 + 倍速）跟控制栏一起显隐：点一下画面出来、再点收回，
        //不再常驻挡在画面上（原来是独立于控制栏的常驻元素）。
        //顶/底改成悬浮卡片后，卡片底必须和内容一起淡出：直接淡 bottom_control，
        //不再单独淡它的两个子 View，否则父子 alpha 相乘、过渡会明显偏快。
        //底栏卡片用 INVISIBLE 而不是 GONE：时间/观看人数、字幕条、左侧按钮都以底栏上方为锚点，
        //底栏一旦 GONE 这些锚点会瞬间失效，加载态呼出控制栏时表现为文字「飞」到别处。
        //INVISIBLE 保留原高度，视频从透明卡片区域透出，不影响观感。
        View[] controls = {right_control, layout_top, bottom_control, left_control};

        //返回热区现在是 top 的兄弟，必须手动跟控制层一起显隐：
        //否则控制栏收起后，左上角还留着一块透明可点区域，点画面唤不出控制栏、反而直接退出。
        View backHot = findViewById(R.id.back_hot);
        if (backHot != null && !qookie_layout)
            backHot.setVisibility(show && !screen_round ? View.VISIBLE : View.GONE);
        for (View control : controls) {
            //qookie 模式：原矩形控件必须始终保持隐藏，不能随 showcon 被重新点亮盖住 HUD
            if (qookie_layout) continue;
            if (control == null) continue;
            control.animate().cancel();
            if (show) {
                if (control.getVisibility() != View.VISIBLE) {
                    control.setAlpha(0f);
                    control.setVisibility(View.VISIBLE);
                }
                control.animate().alpha(1f).setDuration(CONTROL_FADE_MS);
            } else {
                final int hiddenVisibility = control == bottom_control ? View.INVISIBLE : View.GONE;
                if (control.getVisibility() == View.VISIBLE && control.getAlpha() > 0f) {
                    control.animate().alpha(0f).setDuration(CONTROL_FADE_MS)
                            .withEndAction(() -> control.setVisibility(hiddenVisibility));
                } else {
                    control.setVisibility(hiddenVisibility);
                }
            }
        }

        positionBottomText(show, true);

        //互动视频「显示/隐藏选项」开关：控制栏显示(showcon)与隐藏(hidecon)两条路径都经过
        //fadeControls，只要有互动题就保持按钮可见。按钮加在 root_layout 而非 control_layout，
        //本就不随淡出消失；这里只兜底可见性，不再 bringToFront——它已插在 layout_control 之前，
        //图层低于 qookie 圆盘，强制置顶会盖住圆盘底部正中的播放键（用户反馈"挡住播放按钮"）。
        if (questionShown && interactionToggleBtn != null) {
            interactionToggleBtn.setVisibility(View.VISIBLE);
        }
    }

    private boolean needsRoundBottomTextClearance() {
        return screen_round && !isLiveMode && !qookie_layout;
    }

    private void positionBottomText(boolean show, boolean animate) {
        // Controls are INVISIBLE (not GONE) on collapse; preserve their un-translated anchor.
        View anchor = PlayerBottomTextPolicy.stickAnchor(bottom_text_bar, text_progress);
        int height = layout_control != null ? layout_control.getHeight() : 0;
        int anchorBottom = anchor != null ? anchor.getBottom() : 0;
        int inset = ToolsUtil.dp2px(6f);
        float delta = 0f;
        if (!show && !keepsRoundLiveTimeAboveControls()) {
            if (needsRoundBottomTextClearance() && layout_control != null) {
                // Both TextViews fill the same row. The widest span is bounded by the
                // left progress padding and right viewer padding (including when viewers are hidden).
                int rowLeft = bottom_text_bar != null ? bottom_text_bar.getLeft() : 0;
                int rowRight = bottom_text_bar != null ? bottom_text_bar.getRight()
                        : layout_control.getWidth();
                int left = rowLeft + text_progress.getTotalPaddingLeft();
                int right = rowRight - text_online.getTotalPaddingRight();
                delta = PlayerBottomTextPolicy.roundStickDelta(layout_control.getWidth(), height,
                        anchorBottom, inset, left, right, ToolsUtil.dp2px(4f));
            } else {
                delta = PlayerBottomTextPolicy.stickDelta(height, anchorBottom, inset);
            }
        }
        if (PlayerBottomTextPolicy.movesItemsIndividually(bottom_text_bar)) {
            moveBottomText(text_progress, delta, animate);
            moveBottomText(text_online, delta, animate);
        } else {
            moveBottomText(bottom_text_bar, delta, animate);
        }
        // Qookie subtitles have an independent anchor and never follow the hidden stock bar.
        if (!qookie_layout) moveBottomText(text_subtitle, delta, animate);
    }

    private boolean keepsRoundLiveTimeAboveControls() {
        return isLiveMode && screen_round && !qookie_layout;
    }

    private void insetRoundLiveTime() {
        // 直播隐藏进度条后，底栏变矮；计时和人数需要自己的圆弧留白，
        // 不能依赖进度条占位。收起控制栏时继续沿用上方锚点。
        int inset = Math.round(Math.min(screen_width, screen_height) * 0.08f);
        int side = Math.round(screen_width * 0.24f);
        if (bottom_text_bar != null) {
            addRoundLiveBottomMargin(bottom_text_bar, inset);
        } else {
            addRoundLiveBottomMargin(text_progress, inset);
            addRoundLiveBottomMargin(text_online, inset);
        }
        text_progress.setPadding(side, 0, 0, 0);
        text_online.setPadding(0, 0, side, 0);
    }

    private static void addRoundLiveBottomMargin(View view, int inset) {
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
        params.bottomMargin += inset;
        view.setLayoutParams(params);
    }

    /** 底部文字条 / CC 字幕的贴底平移：0 = 回到控制栏上方，与卡片淡出同一时长 */
    private void moveBottomText(View view, float delta, boolean animate) {
        if (view == null) return;
        view.animate().cancel();
        if (animate) view.animate().translationY(delta).setDuration(CONTROL_FADE_MS);
        else view.setTranslationY(delta);
    }

    static boolean shouldHidePlaybackButton(boolean preference, boolean live, boolean error) {
        return preference && !live && !error;
    }

    private void syncPlaybackButtonVisibility() {
        if (!hidePlaybackButton || isLiveMode) return;
        boolean hide = shouldHidePlaybackButton(hidePlaybackButton, isLiveMode, playerError);
        // INVISIBLE deliberately reserves the stock or edited button slot without intercepting taps.
        if (btn_control != null) btn_control.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
        if (qookieHud != null) qookieHud.setPlaybackButtonHidden(hide);
    }

    @SuppressLint("SetTextI18n")
    private void showcon() {
        syncPlaybackButtonVisibility();
        fadeControls(true);
        seekbar_progress.setEnabled(false);
        seekbar_progress.postDelayed(progressbarEnable, 200);
        if (isPrepared && (!isLiveMode) && (!isAudioOnlyMode)) {
            text_speed.setVisibility(View.VISIBLE);
            updateDebugButtonVisibility();
        }
        //「跳过片头」胶囊可见时右侧这条带让给胶囊（两者都在卡片上沿上方右对齐，会互相压住）
        if (onlineTimer != null && !clipCardShown) text_online.setVisibility(View.VISIBLE);
        //底栏时间/观看人数不再随控制栏切换 gravity/padding：
        //1.4.0 圆屏分支在 hidecon 里把进度文字改成 CENTER，再在 showcon 改回 start，
        //加载态反复呼出/收起控制栏时文字会横向跳到屏幕中间。这里保持 initUI 的圆屏内缩口径不变。

        autohideReset();
    }

    /** 电量 UI：只显示百分比（充电时追加 +；不引入新权限，也不做后台轮询）。
     *  电池图形已删（用户反馈 2026-11-07：时间/图形/数字叠在一起） */
    @SuppressLint("SetTextI18n")
    private boolean batteryAudioOfferEnabled() {
        return SharedPreferencesUtil.getBoolean(PlayerBatteryAudioPolicy.KEY_OPT_IN, false)
                && SharedPreferencesUtil.getBoolean("battery_low_alert_enable", true);
    }

    private boolean batteryAudioEligible() {
        return !destroyed && !isFinishing() && !inBackground && !isLiveMode && isOnlineVideo
                && !isBangumi && epid == 0 && !isThirdPartyPlayback && aid > 0 && cid > 0
                && aid == batteryOfferOrdinaryAid && cid == batteryOfferOrdinaryCid
                && !isAudioOnlyMode && !isLocalAudioFile && !castStarted && !CastSession.get().isCasting()
                && isPrepared && isPlaying && ijkPlayer != null && video_all > 0
                && !playerError && !finishWatching && !seekGuard.isSeeking() && !isBuffering && !refreshingSource
                && !qookieLocked && !questionShown && !interactionBusy && interactionData == null
                && currentEdgeId == 0 && initialEdgeId == 0
                && (layout_card_bg == null || layout_card_bg.getVisibility() != View.VISIBLE);
    }

    private void maybeOfferBatteryAudio() {
        final boolean enabled = batteryAudioOfferEnabled();
        final int threshold = com.RobinNotBad.BiliClient.util.BatteryLowAlert.thresholdPercent();
        final boolean eligible = enabled && mainHandler != null && batteryAudioEligible();
        boolean newlyOffered = batteryAudioPolicy.claim(enabled, eligible, batteryOfferPercent,
                batteryOfferCharging, threshold);
        if (!PlayerBatteryAudioPolicy.canOffer(enabled, eligible, batteryOfferPercent, batteryOfferCharging, threshold)) {
            hideBatteryAudioOffer();
        } else if (newlyOffered) {
            RelativeLayout root = findViewById(R.id.root_layout);
            if (root == null) return;
            batteryAudioOffer = getLayoutInflater().inflate(R.layout.player_battery_audio_offer, root, false);
            int screenWidth = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
            int offerWidth = Math.min(ToolsUtil.dp2px(232), Math.round(screenWidth * (screen_round ? 0.68f : 0.80f)));
            RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                    offerWidth, RelativeLayout.LayoutParams.WRAP_CONTENT);
            params.addRule(RelativeLayout.CENTER_IN_PARENT);
            TextView message = batteryAudioOffer.findViewById(R.id.player_battery_offer_text);
            message.setText(getString(R.string.player_battery_offer_text, batteryOfferPercent));
            batteryAudioOffer.findViewById(R.id.player_battery_offer_switch)
                    .setOnClickListener(view -> acceptBatteryAudioOffer());
            batteryAudioOffer.findViewById(R.id.player_battery_offer_dismiss)
                    .setOnClickListener(view -> hideBatteryAudioOffer());
            batteryOfferPlayer = ijkPlayer;
            batteryOfferMediaToken = switchToken;
            root.addView(batteryAudioOffer, params);
            mainHandler.postDelayed(expireBatteryAudioOffer, PlayerBatteryAudioPolicy.OFFER_MS);
        }
    }

    private void hideBatteryAudioOffer() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            final View oldOffer = batteryAudioOffer;
            if (oldOffer != null) runOnUiThread(() -> {
                if (batteryAudioOffer == oldOffer) hideBatteryAudioOffer();
            });
            return;
        }
        if (mainHandler != null) mainHandler.removeCallbacks(expireBatteryAudioOffer);
        if (batteryAudioOffer != null && batteryAudioOffer.getParent() instanceof ViewGroup) {
            ((ViewGroup) batteryAudioOffer.getParent()).removeView(batteryAudioOffer);
        }
        batteryAudioOffer = null;
        batteryOfferPlayer = null;
    }

    private void acceptBatteryAudioOffer() {
        int threshold = com.RobinNotBad.BiliClient.util.BatteryLowAlert.thresholdPercent();
        boolean valid = batteryAudioOffer != null && batteryOfferPlayer == ijkPlayer
                && batteryOfferMediaToken == switchToken && PlayerBatteryAudioPolicy.canOffer(
                batteryAudioOfferEnabled(), batteryAudioEligible(), batteryOfferPercent, batteryOfferCharging, threshold);
        hideBatteryAudioOffer();
        if (!valid) return;
        final long position = PlayerBatteryAudioPolicy.resumeMs(video_now, video_all);
        final int requestedToken = ++switchToken;
        if (hasDanmaku && mDanmakuView != null) mDanmakuView.pause();
        isPrepared = false;
        isPlaying = false;
        retirePlayer();
        isAudioOnlyMode = true;
        loading_info.setVisibility(View.VISIBLE);
        anim_loading.start();
        loading_text0.setText(R.string.player_battery_offer_switching);
        updateAudioOnlyButton();
        updateAudioOnlyUI();

        // Queue recreation only after retiring the old instance on the existing native FIFO.
        runAfterPlayerReleased(() -> {
            if (destroyed || isFinishing() || requestedToken != switchToken) return;
            try {
                ijkPlayer = IjkBackend.createPlayer();
                progress_history = position;
                batteryAudioSeekPlayer = ijkPlayer;
                batteryAudioSeekMs = position;
                setDisplay();
            } catch (RuntimeException failure) {
                batteryAudioSeekPlayer = null;
                batteryAudioSeekMs = -1;
                retirePlayer();
                isAudioOnlyMode = false;
                playerError = true;
                updateAudioOnlyButton();
                updateAudioOnlyUI();
                syncPlaybackButtonVisibility();
                if (btn_control != null) btn_control.setImageResource(playIconRes(false));
                if (qookieHud != null) qookieHud.setPlaying(false);
                loading_info.setVisibility(View.GONE);
                anim_loading.stop();
                MsgUtil.showMsg(getString(R.string.player_battery_offer_failed));
            }
        });
    }

    private void updateBatteryUi(int percent, boolean charging) {
        String txt = percent + "%" + (charging ? "+" : "");
        if (batteryText != null) {
            batteryText.setText(txt);
        }
        if (qookieHud != null) qookieHud.setBattery(txt);
    }

    private final Runnable progressbarEnable = () -> seekbar_progress.setEnabled(true);

    private final Runnable hidecon = () -> {
        fadeControls(false);
        if (isPrepared && (!isAudioOnlyMode)) {
            // 倍速在左列（自定义布局时在 buttonLayer）内，父层已经负责显隐。
            // 此处单独 GONE 会在 150ms 淡出中途从三行变两行，连带右列重算尺寸。
            btn_debug.setVisibility(View.GONE);
        }
        //进度/在线人数保持与显示态相同的位置和显隐（圆屏内缩已在 initUI 里设好），
        //不再在收起时改 CENTER / 隐藏 text_online，避免下一次呼出控制栏时出现跳位。
        if (menu_opened) setQuickMenuOpened(false);
    };

    // ===== 播放器生命周期专用线程 =====
    // native 的 release 内部要停掉解码/消息线程并 join，低端手表上可能秒级阻塞——
    // 此前 stop/release 全部在主线程同步调用，是"退出播放页/切换清晰度 ANR"的直接来源。
    // 改为捕获引用置空后投递到本线程执行；静态共享保证全进程只此一条线程（32 位进程的
    // 线程/栈地址空间红线，见 pthread OOM 事故）。单线程 FIFO 同时保证顺序：
    // 旧实例 release 完成（归还 ijkSurface）之后，才允许经 runAfterPlayerReleased 重建新实例。
    private static final java.util.concurrent.ThreadPoolExecutor PLAYER_OPS =
            new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "player-ops");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private final PlaybackReleaseWait onlineReleaseWait = new PlaybackReleaseWait(PLAYER_OPS,
            new PlaybackReleaseWait.UiQueue() {
                private final Handler handler = new Handler(Looper.getMainLooper());
                @Override public void post(Runnable callback) { handler.post(callback); }
                @Override public void postDelayed(Runnable callback, long delayMs) {
                    handler.postDelayed(callback, delayMs);
                }
                @Override public void remove(Runnable callback) { handler.removeCallbacks(callback); }
            });

    /**回收当前播放器：立即置空字段（后续主线程代码与各定时器读到的都是 null），
     * native release 在 player-ops 线程执行。release 内部含 stop 的清理动作，
     * 不必再单独调 stop（少一次 native join，阻塞面减半）。*/
    private void retirePlayer() {
        retirementGeneration++;
        liveManualResync.invalidate();
        seekGuard.reset();
        hideBatteryAudioOffer();
        batteryAudioSeekPlayer = null;
        batteryAudioSeekMs = -1;
        startup.cancel();
        firstFrameLoading.cancel();
        waitingForFrame = false;
        cancelTextureResumeProbe();
        hasTextureFrame = false;
        hasRenderedVideo = false;
        playingSurfaceForegroundPlayer = null;
        pausedLocalForegroundPlayer = null;
        checkTextureOnPlay = false;
        finishPausedRepaint();
        foregroundRepaintResumePosition = -1;
        mutedAfterRepaintPauseFailure = null;
        mutedAfterSurfaceRenderTail = null;
        awaitingPlaybackSurface = false;
        clearBuffering();
        clearIndexedDashSeekQueue();
        closeLiveRelay(); // Cancel Java origin/loopback I/O before old IJK waits for release.
        dashCoreEvent("closed", 0, 0, 0);
        dashCoreTrace = null;
        if (indexedDashCore != null) {
            indexedDashCore.close();
            indexedDashCore = null;
        }
        if (dashProxy != null) {
            dashProxy.close();
            dashProxy = null;
        }
        final IjkMediaPlayer old = ijkPlayer;
        if (old == null) return;
        ijkPlayer = null;
        PLAYER_OPS.execute(() -> {
            try {
                old.release();
            } catch (Throwable t) {
                Logu.e("player-ops", "release 异常: " + t);
            }
        });
    }

    /**在旧播放器 release 完成（FIFO）之后回到主线程执行 r。
     * ijkSurface 是单实例，两个 native 播放器不能同时挂同一 Surface，
     * 重建必须排在 release 之后；放回主线程是因为重建要触碰 View。*/
    private void runAfterPlayerReleased(Runnable r) {
        PLAYER_OPS.execute(() -> runOnUiThread(r));
    }

    // ---------------------------------------------------------------- 回前台画面恢复

    private void installPlaybackSurfaceView() {
        surfaceView = new SurfaceView(this);
        surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(@NonNull SurfaceHolder holder) {
                // 部分设备重建时只收到 created；等到首次准备布置 Surface 则不额外重挂。
                if (ijkPlayer != null && isPrepared) surfaceNeedsRebind = true;
                onPlaybackSurfaceAvailable();
            }

            @Override
            public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
                onPlaybackSurfaceAvailable();
            }

            @Override
            public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
                onPlaybackSurfaceLost();
            }
        });
        layout_video.addView(surfaceView, new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private boolean hasPlaybackSurface() {
        if (isAudioOnlyMode) return true;
        if (useTextureView()) return mSurfaceTexture != null;
        if (surfaceView == null) return false;
        Surface surface = surfaceView.getHolder().getSurface();
        return surface != null && surface.isValid();
    }

    private void attachPlaybackSurface() {
        if (isAudioOnlyMode) return;
        if (useTextureView()) {
            Surface surface = new Surface(mSurfaceTexture);
            Surface oldSurface = ijkSurface;
            ijkSurface = surface;
            try {
                ijkPlayer.setSurface(surface);
            } finally {
                if (oldSurface != null) oldSurface.release();
            }
        } else {
            ijkPlayer.setDisplay(surfaceView.getHolder());
        }
    }

    private void onPlaybackSurfaceAvailable() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            IjkMediaPlayer expected = ijkPlayer;
            runOnUiThread(() -> {
                if (expected == ijkPlayer) onPlaybackSurfaceAvailable();
            });
            return;
        }
        if (destroyed || isFinishing() || !hasPlaybackSurface()) return;
        if (ijkPlayer != null && awaitingPlaybackSurface) {
            awaitingPlaybackSurface = false;
            surfaceNeedsRebind = false;
            try {
                attachPlaybackSurface();
                MPPrepare(video_url);
            } catch (RuntimeException e) {
                startup.cancel();
                Logu.e("surface", "启动播放器失败：" + e.getClass().getSimpleName());
                if (rewindOrigin != null) {
                    recoverInteractionOrigin();
                    return;
                }
                pendingInteractionRecovery = null;
                playerError = true;
                if (isLiveMode) btn_control.setVisibility(View.VISIBLE);
                loading_text0.setText("播放初始化失败，请点播放键重试");
                anim_loading.stop();
                showcon();
            }
        } else {
            scheduleSurfaceRecovery();
        }
    }

    private void onPlaybackSurfaceLost() {
        if (destroyed) return;
        finishPausedRepaint();
        cancelTextureResumeProbe();
        checkTextureOnPlay = false;
        surfaceNeedsRebind = true;
        if (ijkPlayer == null || awaitingPlaybackSurface || isAudioOnlyMode) return;
        try {
            if (useTextureView()) ijkPlayer.setSurface(null);
            else ijkPlayer.setDisplay(null);
        } catch (RuntimeException e) {
            Logu.e("surface", "解除挂载 surface 失败：" + e);
        }
    }

    // IJK needs to run the decoder briefly to queue a frame for a replacement Surface.
    private void repaintPausedFrame() {
        repaintPausedFrame(false);
    }

    private void repaintPausedFrame(boolean confirmForegroundFrame) {
        if (destroyed || inBackground || !isPrepared || isPlaying || isLiveMode
                || isAudioOnlyMode || !hasPlaybackSurface() || ijkPlayer == null
                || prematureIndexedStop() != null) return;
        finishPausedRepaint();
        long position = pendingPausedSeekMs >= 0 ? pendingPausedSeekMs : video_now;
        long target = video_all > 0 ? Math.min(position, video_all - 1L) : position;
        // 静帧可以让 native 时间走几帧，下次明确开播时回到原位；不改用户的跳转请求。
        if (confirmForegroundFrame) foregroundRepaintResumePosition = target;
        else if (pendingPausedSeekMs < 0) pendingPausedSeekMs = target;
        pausedRepaintPlayer = ijkPlayer;
        pausedForegroundRepaint = confirmForegroundFrame;
        pausedRepaintWaitForTexture = confirmForegroundFrame && useTextureView();
        pausedSurfaceRenderTail.begin(Build.VERSION.SDK_INT,
                confirmForegroundFrame && isLocalVideoForResume(),
                !useTextureView() && surfaceView != null && surfaceView.isShown());
        pausedRepaintSeekSettled = false;
        try {
            pausedRepaintPlayer.setVolume(0, 0);
            if (!seekGuard.isSeeking() && LegacyPausedFramePolicy.isEligible(Build.VERSION.SDK_INT, confirmForegroundFrame,
                    isLocalVideoForResume(), pausedRepaintWaitForTexture, pendingPausedSeekMs)
                    && LegacyPausedFramePolicy.isNearTarget(target, pausedRepaintPlayer.getCurrentPosition())) {
                // A new surface can draw from the already-paused decoder without throwing
                // away its position. On legacy devices a repeat seek can time out near
                // the preceding keyframe, many seconds before this exact position.
                retainedPausedFrameTarget = target;
                probedRetainedPausedFrame = true;
                mainHandler.postDelayed(retainedPausedFrameFallback, LegacyPausedFramePolicy.PROBE_MS);
            } else {
                submitNativeSeek(pausedRepaintPlayer, target);
            }
            mainHandler.postDelayed(pausedRepaintTimeout, confirmForegroundFrame ? 2000 : 1500);
            pausedRepaintPlayer.start();
        } catch (RuntimeException e) {
            Logu.e("surface", "暂停帧重绘失败：" + e);
            finishPausedRepaint();
        }
    }

    private void seekAfterRetainedPausedFrameProbe() {
        if (retainedPausedFrameTarget < 0 || pausedRepaintPlayer == null
                || pausedRepaintPlayer != ijkPlayer || destroyed || inBackground) return;
        long target = retainedPausedFrameTarget;
        retainedPausedFrameTarget = -1;
        pausedRepaintSeekSettled = false;
        try {
            // The original hard deadline still applies; never repeatedly seek an old decoder.
            submitNativeSeek(pausedRepaintPlayer, target);
        } catch (RuntimeException e) {
            Logu.e("surface", "暂停帧补跳失败：" + e);
            finishPausedRepaint();
        }
    }

    private void onPausedRepaintDecodedSeek(IMediaPlayer player) {
        if (player != pausedRepaintPlayer || retainedPausedFrameTarget >= 0) return;
        if (pausedForegroundRepaint) {
            // seek 完成不等于画面到达，继续等实际纹理更新或 Surface 的一次短补帧。
            pausedRepaintSeekSettled = true;
            if (pausedSurfaceRenderTail.afterSeek()) queuePausedSurfaceRenderTail();
            return;
        }
        mainHandler.removeCallbacks(finishPausedRepaintCallback);
        mainHandler.postDelayed(finishPausedRepaintCallback, 180);
    }

    private void queuePausedSurfaceRenderTail() {
        // IJK 的 seek-render 事件表示尝试输出，并不保证 Surface 已有一帧可显示。
        // 只让静音解码短暂多提交几帧，绝不重置原有 2 秒硬上限。
        mainHandler.postDelayed(finishPausedRepaintCallback, PausedSurfaceRenderTail.DRAIN_MS);
    }

    private void finishPausedRepaint() {
        IjkMediaPlayer repainting = pausedRepaintPlayer;
        if (repainting == null) return;
        boolean keepMutedUntilPlay = pausedSurfaceRenderTail.isActive() || probedRetainedPausedFrame;
        retainedPausedFrameTarget = -1;
        probedRetainedPausedFrame = false;
        mainHandler.removeCallbacks(retainedPausedFrameFallback);
        pausedSurfaceRenderTail.clear();
        pausedRepaintPlayer = null;
        pausedForegroundRepaint = false;
        pausedRepaintWaitForTexture = false;
        pausedRepaintSeekSettled = false;
        mainHandler.removeCallbacks(finishPausedRepaintCallback);
        mainHandler.removeCallbacks(pausedRepaintTimeout);
        if (repainting != ijkPlayer) return;
        // 原生 pause 经队列异步处理：短补帧结束后不要抢在 pause 生效前恢复音量。
        if (keepMutedUntilPlay) mutedAfterSurfaceRenderTail = repainting;
        try {
            repainting.pause();
            mutedAfterRepaintPauseFailure = null;
        } catch (RuntimeException e) {
            // 未确认已暂停时宁可维持静音，不能让仅为补帧的内部 start 漏出声音。
            mutedAfterRepaintPauseFailure = repainting;
            Logu.e("surface", "暂停帧重绘结束时暂停失败：" + e);
        }
        applyVolumeGain();
    }

    private void scheduleSurfaceRecovery() {
        if (destroyed || inBackground || mainHandler == null) return;
        if (isLiveMode ? !shouldReconnectLive()
                : isAudioOnlyMode || (!surfaceNeedsRebind && pausedLocalForegroundPlayer == null
                        && playingSurfaceForegroundPlayer == null)) return;
        mainHandler.removeCallbacks(recoverSurfaceRunnable);
        mainHandler.postDelayed(recoverSurfaceRunnable, 250);
    }

    private boolean shouldReconnectLive() {
        return livePausedForBackground || liveReconnectDeferred
                || (isPlaying && (surfaceNeedsRebind || isBuffering));
    }

    private final Runnable recoverSurfaceRunnable = this::recoverSurfaceAfterResume;

    private void recoverSurfaceAfterResume() {
        if (destroyed || isFinishing() || inBackground || !hasPlaybackSurface()) return;
        if (isLiveMode) {
            if (shouldReconnectLive()) reconnectLiveAfterBackground();
            return;
        }
        if (ijkPlayer == null || awaitingPlaybackSurface) return;
        boolean pausedLocalForeground = pausedLocalForegroundPlayer == ijkPlayer
                && !isPlaying && isPrepared && !playerError && !finishWatching && !isAudioOnlyMode && !castStarted;
        boolean playingSurfaceForeground = playingSurfaceForegroundPlayer == ijkPlayer
                && isPlaying && isPrepared && !playerError && !finishWatching && !isAudioOnlyMode && !castStarted;
        // 同一次回前台只消费一次；真 Surface 丢失仍走已有的恢复路径。
        playingSurfaceForegroundPlayer = null;
        pausedLocalForegroundPlayer = null;
        boolean replacedSurface = surfaceNeedsRebind;
        if (!replacedSurface && !pausedLocalForeground && !playingSurfaceForeground) return;
        try {
            attachPlaybackSurface();
            surfaceNeedsRebind = false;
            if (!isPrepared || playerError) return;
            if (!isPlaying) {
                repaintPausedFrame(pausedLocalForeground);
            } else if (useTextureView() && hasTextureFrame) {
                // TextureView 可以确认新帧，先让原播放继续；只在仍没收到帧时补 seek。
                watchTextureResume(true);
            } else if (replacedSurface) {
                // 没收到丢失回调时只恢复绑定，不打断音频、不改变进度。
                submitNativeSeek(ijkPlayer, video_now);
            }
        } catch (RuntimeException e) {
            Logu.e("surface", "回前台重挂 surface 失败：" + e);
        }
    }

    private void cancelTextureResumeProbe() {
        if (textureResumeProbe == null) return;
        mainHandler.removeCallbacks(textureResumeProbe);
        textureResumeProbe = null;
    }

    private boolean canWatchTextureResume() {
        return !destroyed && !isFinishing() && !inBackground && !isLiveMode && !isAudioOnlyMode
                && useTextureView() && hasPlaybackSurface() && !awaitingPlaybackSurface
                && ijkPlayer != null && isPrepared && isPlaying && !castStarted
                && !finishWatching && !playerError;
    }

    private void watchTextureResume(boolean alreadyRebound) {
        cancelTextureResumeProbe();
        if (!canWatchTextureResume()) return;
        IjkMediaPlayer player = ijkPlayer;
        SurfaceTexture texture = mSurfaceTexture;
        long frameSerial = textureFrameSerial;
        int position = video_now;
        // Total wait is bounded: at most 4.5s before rebind, then only one 1.5s check.
        long deadline = SystemClock.uptimeMillis() + (alreadyRebound ? 1500L : 4500L);
        textureResumeProbe = new Runnable() {
            @Override
            public void run() {
                textureResumeProbe = null;
                if (!canWatchTextureResume() || player != ijkPlayer || texture != mSurfaceTexture
                        || surfaceNeedsRebind || frameSerial != textureFrameSerial) return;
                // 回前台时缓冲/拖动可能尚未结束。保留一次有上限的新帧检查，
                // 而不是遇到暂态就永久放弃；不在缓冲或用户跳转时重挂画面。
                if (isBuffering || seekGuard.isSeeking() || (!alreadyRebound && (long) video_now - position < 250)) {
                    if (SystemClock.uptimeMillis() + 250L <= deadline) {
                        textureResumeProbe = this;
                        mainHandler.postDelayed(this, 250);
                    }
                    return;
                }
                if (!alreadyRebound) {
                    surfaceNeedsRebind = true;
                    recoverSurfaceAfterResume();
                    return;
                }
                try {
                    submitNativeSeek(player, video_now);
                } catch (RuntimeException e) {
                    Logu.e("surface", "回前台刷新画面失败：" + e);
                }
            }
        };
        mainHandler.postDelayed(textureResumeProbe, 1500);
    }

    private boolean tryLiveJavaRecovery() {
        if (!isLiveMode || !isOnlineVideo || isThirdPartyPlayback || liveRouteAttempt == null
                || isFinishing() || liveReconnectPending || liveOpenEvidence == null) return false;
        String sameRoute = upgradeMediaUrlToHttps(video_url);
        if (!liveRouteAttempt.claimJava(sameRoute, isPrepared, liveOpenEvidence.sawIoBeforeStatus())) return false;
        Logu.w("live-java", "state=recovering_same_https_route kind=" + LiveRouteAttempt.mediaKind(sameRoute));
        reconnectLiveAfterBackground();
        return true;
    }

    private void closeLiveRelay() {
        LiveHttpsRelay retiring = liveRelay;
        liveRelay = null;
        if (retiring != null) {
            // Wake this relay's own accept worker first; cancellation cannot depend on a
            // previously stuck native release. The FIFO also drains before the next player.
            retiring.requestClose();
            PLAYER_OPS.execute(retiring::closeBeforeNativeRelease);
        }
    }

    private boolean tryNextLiveRoute(IMediaPlayer source, boolean nativeOpenFailure) {
        if (liveRouteAttempt == null || source != ijkPlayer || destroyed || isFinishing()
                || liveReconnectPending) return false;
        String next = liveRouteAttempt.takeAlternate(upgradeMediaUrlToHttps(video_url), isPrepared,
                nativeOpenFailure, liveOpenEvidence == null ? -1 : liveOpenEvidence.elapsedMs());
        if (next == null) return false;
        video_url = next;
        MsgUtil.showMsg("当前直播线路不可用，正在尝试备用线路");
        reconnectLiveAfterBackground();
        return true;
    }

    private void liveStartupFailed(IMediaPlayer source, String reason) {
        if (source != ijkPlayer || destroyed || isFinishing() || isPrepared) return;
        if (liveOpenEvidence != null)
            Logu.w("live-open", reason + " " + liveRouteAttempt.routeSummary(upgradeMediaUrlToHttps(video_url))
                    + " " + liveOpenEvidence.summary());
        if (tryNextLiveRoute(source, false)) return;
        closeLiveDanmaku();
        retirePlayer();
        playerError = true;
        isPlaying = false;
        loading_info.setVisibility(View.VISIBLE);
        loading_text0.setText(reason + "\n点播放重试，或返回更换线路");
        anim_loading.stop();
        View circle = findViewById(R.id.circle);
        if (circle != null) circle.setVisibility(View.GONE);
        btn_control.setImageResource(playIconRes(false));
        btn_control.setVisibility(View.VISIBLE);
        showcon();
    }

    private Dialog liveResyncDialog, liveResyncInfoDialog;
    private final LiveManualResync liveManualResync = new LiveManualResync();

    private boolean canManuallyResyncLive() {
        return LiveManualResync.supports(isLiveMode, isOnlineVideo, isThirdPartyPlayback) && !isAudioOnlyMode
                && !destroyed && !isFinishing() && !inBackground && ijkPlayer != null
                && isPrepared && isPlaying && !userPaused && !playerError
                && !liveReconnectPending && !liveReconnectDeferred
                && !awaitingPlaybackSurface && hasPlaybackSurface();
    }

    private void showLiveResyncDialog() {
        if (liveResyncDialog != null && liveResyncDialog.isShowing()) return;
        if (!canManuallyResyncLive()) {
            MsgUtil.showMsg("请在直播播放中重连");
            return;
        }
        LiveManualResync.Request request = liveManualResync.begin(ijkPlayer, retirementGeneration);
        liveResyncDialog = new AdaptiveDialog.Builder(this).fitWatchConfirmation()
                .setTitle("重新连接直播")
                .setMessage("短暂中断播放，尝试恢复音画同步。仍有偏差时可能需要更换线路。")
                .setNegativeButton("取消", (dialog, which) -> liveManualResync.cancel(request))
                .setPositiveButton("重连", (dialog, which) ->
                        confirmLiveResync(request, dialog, liveResyncDialog))
                .setOnCancelListener(dialog -> liveManualResync.cancel(request))
                .setOnDismissListener(dialog -> {
                    if (liveResyncDialog == dialog) liveResyncDialog = null;
                    if (qookieOpenDialog == dialog) qookieOpenDialog = null;
                    liveManualResync.cancel(request);
                }).show();
    }

    /** The detail action only opens a new, compact confirmation, never reconnects.
     * Consume the info request before dismissing it: a queued stale info tap
     * cannot open a second modal or authorize a different native player. */
    private void openLiveResyncFromInfo(LiveManualResync.Request request, DialogInterface caller) {
        Dialog info = liveResyncInfoDialog;
        if (!claimLiveResyncRequest(request, caller, info)) return;
        liveResyncInfoDialog = null;
        if (qookieOpenDialog == info) qookieOpenDialog = null;
        info.dismiss();
        showLiveResyncDialog();
        if (liveResyncDialog != null && liveResyncDialog.isShowing())
            qookieOpenDialog = liveResyncDialog;
    }

    private boolean claimLiveResyncRequest(LiveManualResync.Request request,
                                           DialogInterface caller, Dialog expected) {
        // Android posts dismiss/cancel listeners. A queued click before either
        // listener runs must not authorize a closed or superseded modal.
        boolean owned = LiveManualResync.matchesShownDialog(caller, expected,
                expected != null && expected.isShowing());
        if (!liveManualResync.claim(request, ijkPlayer, retirementGeneration,
                owned && canManuallyResyncLive())) {
            if (owned && !destroyed && !isFinishing() && !inBackground)
                MsgUtil.showMsg("直播状态已变化，请重新打开重连");
            return false;
        }
        return true;
    }

    private void confirmLiveResync(LiveManualResync.Request request,
                                   DialogInterface caller, Dialog expected) {
        if (!claimLiveResyncRequest(request, caller, expected)) return;
        // Keep the working route and relay choice. Do not reset retry budgets, seek,
        // or change playback settings; the existing reconnect owns all native teardown.
        Logu.i("live-sync", "user_requested_same_route_reconnect");
        if (menu_opened) setQuickMenuOpened(false);
        reconnectLiveAfterBackground();
        autohideReset();
    }

    private void reconnectLiveAfterBackground() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            IjkMediaPlayer expected = ijkPlayer;
            runOnUiThread(() -> {
                if (expected == ijkPlayer) reconnectLiveAfterBackground();
            });
            return;
        }
        if (destroyed || isFinishing() || liveReconnectPending) return;
        if (inBackground || !hasPlaybackSurface()) {
            liveReconnectDeferred = true;
            return;
        }

        liveReconnectPending = true;
        liveReconnectDeferred = false;
        livePausedForBackground = false;
        playerError = false;
        isPlaying = false;
        isPrepared = false;
        closeLiveDanmaku();
        onPlaybackSurfaceLost();
        retirePlayer();

        loading_info.setVisibility(View.VISIBLE);
        loading_text0.setText("正在重连直播");
        loading_text1.setText("");
        anim_loading.start();
        final long retirement = retirementGeneration;
        runAfterPlayerReleased(() -> {
            liveReconnectPending = false;
            if (destroyed || isFinishing() || retirement != retirementGeneration || ijkPlayer != null) return;
            if (inBackground || !hasPlaybackSurface()) {
                liveReconnectDeferred = true;
                return;
            }
            ijkPlayer = IjkBackend.createPlayer();
            setDisplay();
        });
    }

    /** 本机设置 + 本次会话的降级状态共同决定是否硬解 */
    private boolean hardwareDecodeEnabled() {
        return !decodeFallbackActive && SharedPreferencesUtil.getBoolean("player_codec", true);
    }

    private void setDisplay() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            IjkMediaPlayer player = ijkPlayer;
            runOnUiThread(() -> {
                if (player == ijkPlayer) setDisplay();
            });
            return;
        }
        if (destroyed || isFinishing() || ijkPlayer == null) return;
        videoAspectKnown = false;
        videoAspectMask.setVisibility(isAudioOnlyMode ? View.GONE : View.VISIBLE);
        PlayerSentinel.stage("配置显示");
        Logu.v("创建播放器");
        prepareStarted = SystemClock.elapsedRealtime();
        waitingForFrame = !isAudioOnlyMode;
        if (canRefreshSource()) startup.watch(this::onStartupTimeout);

        loading_text0.setText("初始化播放");

        if (isAudioOnlyMode) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "vn", 1); // 禁用视频
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_frame", 48); // 跳过所有视频帧
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", 48);
        } else {
            int hardware = hardwareDecodeEnabled() ? 1 : 0;
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", hardware);
            if (IjkBackend.supportsDash() && dashAudio != null) {
                ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-hevc", hardware);
                // IJK 在选择硬解管线前就打开 FFmpeg 解码器。仅限制该实例的视频解码线程。
                int threads = DashDecoderPolicy.videoThreads(actualQuality, currentQuality, hardware != 0);
                if (threads > 0) {
                    ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "threads:v", threads);
                    Logu.i("ijk-load", "4K DASH 请求硬解，FFmpeg threads:v=" + threads);
                }
            }
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", 48);
        }

        if (!isLiveMode && !isAudioOnlyMode) IjkBackend.configureVideoSeek(ijkPlayer);

        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "opensles",
                (SharedPreferencesUtil.getBoolean("player_audio", false) ? 1 : 0));
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-auto-rotate", 1);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-handle-resolution-change", 1);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "framedrop", 4);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzeduration", 100);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "soundtouch", 1);
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "dns_cache_clear", 1);

        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "fflags", "flush_packets");
        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 1);

        // 这个坑死我！请允许我为解决此问题而大大地兴奋一下ohhhhhhhhhhhhhhhhhhhhhhhhhhhh
        // ijkplayer是自带一个useragent的，要把默认的改掉才能用！
        if (isOnlineVideo) {
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering", 1);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "max-buffer-size", 15 * 1024 * 1024);
            ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "user_agent", USER_AGENT_WEB);
            Logu.v("设置ua");
        }

        awaitingPlaybackSurface = true;
        maybeFallbackLegacyStartupSurface();
        onPlaybackSurfaceAvailable();
    }

    private void maybeFallbackLegacyStartupSurface() {
        if (destroyed || isFinishing() || inBackground || ijkPlayer == null
                || !awaitingPlaybackSurface || isPrepared || isLiveMode || isAudioOnlyMode
                || castStarted || dashAudio != null || legacyStartupSurfaceFallback
                || SharedPreferencesUtil.getBoolean("dev_player_rotate_software", false)) return;

        TextureView pending = textureView;
        if (pending == null || pending.getParent() != layout_video
                || !LegacyStartupSurfacePolicy.shouldFallback(Build.VERSION.SDK_INT,
                        pending.isAttachedToWindow() && pending.isShown() && pending.hasWindowFocus(),
                        pending.isHardwareAccelerated(),
                        pending.isAvailable() || mSurfaceTexture != null || ijkSurface != null)) return;

        // TextureView cannot create a Surface in this software-rendered window. No native output
        // is attached yet; keep the current instance waiting for the normal SurfaceHolder callback.
        legacyStartupSurfaceFallback = true;
        textureView = null;
        pending.setSurfaceTextureListener(null);
        layout_video.removeView(pending);
        Logu.w("surface", "Android 5 窗口无图形加速，本次改用 SurfaceView");
        installPlaybackSurfaceView();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // setDisplay can run before the view is attached or gains focus. Check again only when
        // Android reports foreground focus, never on a timeout or transient missing Surface.
        if (hasFocus) maybeFallbackLegacyStartupSurface();
    }

    /**B 站媒体域的 http:// 播放地址升级为 https；非 B 站域或已是 https 的原样返回。*/
    private static String upgradeMediaUrlToHttps(String url) {
        if (url == null) return null;
        okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(url);
        if (parsed == null || parsed.isHttps()) return url;
        if (NetWorkUtil.isBilibiliHost(parsed.host()))
            return parsed.newBuilder().scheme("https").build().toString();
        return url;
    }

    private void configureImportedVideo(IjkMediaPlayer player, String path) throws IOException {
        File copy = IncomingVideoCache.checkedCacheFile(this, path);
        // This restricted source cannot turn into an HLS/concat playlist, follow MOV
        // external data references, or open any network/file protocol in libavformat.
        player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "iformat", "mov");
        player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "format_whitelist", "mov");
        player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "protocol_whitelist", "ijkmediadatasource");
        player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "enable_drefs", 0);
        player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "use_absolute_path", 0);
        ImportedMp4DataSource source = new ImportedMp4DataSource(copy);
        boolean accepted = false;
        try {
            player.setDataSource(source);
            accepted = true;
        } finally {
            if (!accepted) source.close();
        }
    }

    private void deleteImportedVideoOnFinish() {
        if (!isImportedVideo || !isFinishing()) return;
        final String path = video_url;
        final Context app = getApplicationContext();
        // FIFO with retired native players. Retain the copy across activity recreation.
        PLAYER_OPS.execute(() -> {
            try {
                IncomingVideoCache.checkedCacheFile(app, path).delete();
            } catch (IOException ignored) {
            }
        });
    }

    private void MPPrepare(String nowurl) {
        final IjkMediaPlayer source = ijkPlayer;
        if (source == null || destroyed || isFinishing()) return;
        seekGuard.reset();
        finishPausedRepaint();
        clearBuffering();
        //进入视频默认缩放：每个新实例（换P/清晰度/重试）重新应用一次配置倍率
        defaultZoomApplied = false;
        ijkPlayer.setOnPreparedListener(this);
        //事件门：release 已异步化的旧实例仍可能滞后回调（onCompletion/onError/onInfo），
        // 旧实例的回调按播放器身份过滤。弱网下的真实宽高可能晚于 onPrepared。
        ijkPlayer.setOnVideoSizeChangedListener((mp, width, height, sarNum, sarDen) -> {
            if (mp == ijkPlayer && width > 1 && height > 1) changeVideoSize();
        });
        playerError = false;   //任何新的载入（切P/切清晰度/重试）都清除错误态

        //重试路径恢复加载占位：错误态曾把转圈藏掉、文案换成错误提示，每次重新载入统一复位（X-08）
        runOnUiThread(() -> {
            syncPlaybackButtonVisibility();
            loading_text0.setText(isLiveMode ? "载入直播中" : "载入视频中");
            View circle = findViewById(R.id.circle);
            if (circle != null) circle.setVisibility(View.VISIBLE);
        });
        if (isLiveMode) {
            if (liveRouteAttempt != null) {
                liveOpenEvidence = new LiveOpenEvidence();
                ijkPlayer.setOnNativeInvokeListener(liveOpenEvidence);
            }
        }
        PlayerSentinel.stage("设置数据源");
        boolean openedNativeSingleFile = false;
        try {
            if (isImportedVideo) {
                configureImportedVideo(ijkPlayer, nowurl);
            } else if (isOnlineVideo) {
                String playUrl = upgradeMediaUrlToHttps(nowurl);
                //请求头统一走 PlayerApi.mediaHeadersFor：登录 Cookie 只发给 B 站自有媒体域，
                //第三方 PCDN 地址不再携带 SESSDATA/bili_jct（下载链路一直这么做，播放器此前遗漏）
                //第三方番剧源则用解析阶段得到的白名单头（Referer/UA/Origin/规则 Cookie），
                //绝不把 B 站登录态发给外站
                final boolean retryViaProxy = isNativeSingleFileCandidate()
                        && nativeSingleFileFallback.consume(playUrl);
                if (retryViaProxy) {
                    try {
                        dashProxy = DashPlaybackProxy.singleFileStartupRetry(playUrl);
                    } catch (RuntimeException | OutOfMemoryError proxyUnavailable) {
                        throw new IOException("单文件重试代理不可用", proxyUnavailable);
                    }
                    ijkPlayer.setDataSource(dashProxy.url());
                } else if (isLiveMode && !isThirdPartyPlayback && liveRouteAttempt != null && liveRouteAttempt.usesJava(playUrl)) {
                    final LiveHttpsRelay open;
                    try {
                        open = liveRelayFactory.start(playUrl);
                    } catch (RuntimeException | OutOfMemoryError relayUnavailable) {
                        throw new IOException("直播安全连接不可用");
                    }
                    if (source != ijkPlayer || destroyed || isFinishing() || liveRouteAttempt == null
                            || !liveRouteAttempt.usesJava(upgradeMediaUrlToHttps(video_url))) {
                        open.requestClose();
                        PLAYER_OPS.execute(open::closeBeforeNativeRelease);
                        return;
                    }
                    liveRelay = open;
                    // The media origin lives only in Java. Native I/O may open only capability
                    // URLs returned by the loopback relay; never carry upstream login headers.
                    ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "protocol_whitelist", "http,tcp");
                    ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "enable_drefs", 0);
                    ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "use_absolute_path", 0);
                    boolean flv = "flv".equals(LiveRouteAttempt.mediaKind(playUrl));
                    ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "format_whitelist",
                            flv ? "flv,live_flv" : "hls,mpegts,mov");
                    if (flv) ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "seekable", 0L);
                    ijkPlayer.setDataSource(liveRelay.url());
                } else if (!isLiveMode && !isThirdPartyPlayback && (dashAudio != null
                        || (IjkBackend.proxySingleFile() && (epid > 0 || (aid > 0 && cid > 0))))) {
                    final boolean chooseIndexed = dashAudio != null && IjkBackend.useIndexedDash();
                    if (dashAudio != null && SharedPreferencesUtil.getBoolean(DashCoreTrace.KEY_DIAGNOSTICS, false)) {
                        dashCoreTrace = new DashCoreTrace(this);
                        dashCoreEvent("source", chooseIndexed ? 1 : 0, currentQuality, progress_history);
                    }
                    if (chooseIndexed && indexedDash != null) {
                        final DashCoreTrace trace = dashCoreTrace;
                        try {
                            indexedDashCore = IndexedDashCore.start(coreTrack(indexedDash.video),
                                    coreTrack(indexedDash.audio), videoDurationMs, dashStartupPositionMs(),
                                    trace == null ? null : trace::network,
                                    SharedPreferencesUtil.getBoolean(DashCoreTrace.KEY_PARALLEL, false),
                                    Build.VERSION.SDK_INT);
                        } catch (IOException | RuntimeException error) {
                            dashCoreEvent("indexed_init_fallback", 0, 0, 0);
                        }
                    } else if (chooseIndexed) {
                        dashCoreEvent("indexed_metadata_unavailable", 0, 0, 0);
                    }
                    // Keep TLS and per-host headers in OkHttp, including the single-file fallback.
                    if (indexedDashCore == null) try {
                        dashProxy = new DashPlaybackProxy(playUrl, upgradeMediaUrlToHttps(dashAudio),
                                videoDurationMs, videoCandidates, audioCandidates);
                    } catch (RuntimeException proxyError) {
                        // 旧系统的 TLS 初始化也可能失败，走与代理连接失败相同的单文件回退。
                        if (dashAudio == null) throw proxyError;
                        throw new IOException("DASH 代理初始化失败", proxyError);
                    }
                    if (indexedDashCore != null) {
                        int capMb = currentQuality >= 120 ? 10 : currentQuality >= 64 ? 2 : 1;
                        ijkPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "max-buffer-size", capMb * 1024 * 1024);
                        dashCoreEvent("indexed_source", capMb, 0, 0);
                        attachIndexedDashSeekQueue(ijkPlayer);
                        ijkPlayer.setDataSource(indexedDashCore.url());
                    } else {
                        dashCoreEvent("legacy_source", 0, 0, 0);
                        ijkPlayer.setDataSource(dashProxy.url());
                    }
                } else {
                    ijkPlayer.setDataSource(playUrl, !thirdPartyHeaders.isEmpty() ? thirdPartyHeaders
                            : legacyUgcMirror.isMirror(video_url) ? PlayerApi.anonymousMediaHeaders()
                            : PlayerApi.mediaHeadersFor(playUrl));
                    openedNativeSingleFile = isNativeSingleFileCandidate();
                }
            } else
                ijkPlayer.setDataSource(nowurl);
        } catch (IOException e) {
            if (liveRouteAttempt != null) {
                liveStartupFailed(ijkPlayer, "直播数据源不可用");
                return;
            }
            if (canRefreshSource()) {
                onSourceFailure("数据源设置失败");
                return;
            }
            throw new IllegalStateException("设置数据源失败", e);
        }

        ijkPlayer.setOnCompletionListener(iMediaPlayer -> {
            if (iMediaPlayer != ijkPlayer || destroyed) return;
            // Native accurate seek to duration emits completion, not MEDIA_SEEK_COMPLETE.
            // If the user already moved away from the end, honor that target before auto-advance.
            IndexedDashSeekQueue q = indexedDashSeekQueue;
            boolean indexedSeekWasPending = q != null && indexedDashSeekPlayer == iMediaPlayer && q.isAwaitingNative();
            if (q != null && indexedDashSeekPlayer == iMediaPlayer && q.onNativeComplete()) {
                if (isPlaying && !userPaused) iMediaPlayer.start();
                return;
            }
            // 回到暂停画面时补帧可能碰到片尾；迟到的 native 完成事件也不能触发循环/连播。
            if (PausedSurfaceRenderTail.isRepaintCompletion(iMediaPlayer == pausedRepaintPlayer,
                    iMediaPlayer == mutedAfterSurfaceRenderTail, isPlaying)) {
                finishPausedRepaint();
                return;
            }
            // Repeated completion on an already-latched Indexed decoder is not a new episode end.
            if (prematureIndexedStop() != null) return;
            firstFrameLoading.finish();
            clearBuffering();
            if (isLiveMode) {
                isPlaying = false;
                userPaused = true;
                closeLiveDanmaku();
                if (mDanmakuView != null) mDanmakuView.pause();
                btn_control.setImageResource(playIconRes(false));
                btn_control.setVisibility(View.VISIBLE);
                if (qookieHud != null) qookieHud.setPlaying(false);
                if (hasMediaSession()) updateMediaSessionPlaybackState();
                showcon();
                return;
            }
            // IJK can drain both queues after a failed DASH range and emit COMPLETED
            // instead of ERROR. A bare start() then seeks to zero. Keep the last sampled
            // position on this proxy, without auto-advancing or
            // reporting a finished episode. Only a user action will resume playback.
            int observed = video_now;
            DashReadFailure failed = recoverableDash();
            if (failed != null && pendingPausedSeekMs < 0
                    && failed.stopIfInterrupted(observed, video_all, videoDurationMs)) {
                finishWatching = false;
                playerPause(false);
                dashCoreEvent("interrupted", observed, video_all, 0);
                return;
            }
            final IndexedDashCore completedCore = indexedDashCore;
            final long completedSeek = seekGuard.generation();
            // A completed demuxer can also drain cleanly with no outstanding Range gap.
            // Use the existing background samples, not a synchronous native read here.
            if (failed != null && completedCore != null && failed == completedCore.demand()
                    && !indexedSeekWasPending && mayObserveIndexedCompletion(ijkPlayer, completedCore, completedSeek)) {
                int recovery = -1;
                synchronized (failed) {
                    if (iMediaPlayer == ijkPlayer && completedCore == indexedDashCore && seekGuard.isSettled(completedSeek)) {
                        recovery = failed.stopIfPrematureIndexedCompletion(failed.generation(), completedSeek,
                                video_all, videoDurationMs, SystemClock.elapsedRealtime());
                        if (recovery >= 0) {
                            video_now = recovery;
                            video_now_last = recovery;
                        }
                    }
                }
                if (recovery >= 0) {
                    finishWatching = false;
                    playerPause(false);
                    dashCoreEvent("premature_completion", recovery, video_all, 0);
                    return;
                }
            }
            finishWatching = true;
            
            if (interactionData != null && interactionData.edges != null && 
                interactionData.edges.questions != null && !questionShown) {
                checkEndInteractionQuestions();
                if (questionShown) {
                    isPlaying = false;
                    userPaused = true;
                    if (hasDanmaku && mDanmakuView != null) {
                        mDanmakuView.pause();
                    }
                    btn_control.setImageResource(playIconRes(false));
                    return;
                }
            }
            
            if (loop_enabled) {
                submitNativeSeek(ijkPlayer, 0);
                seekDanmakuTo(0L, "LOOP");
                ijkPlayer.start();
            } else if (auto_next_enabled && hasMultiplePages() && currentPageIndex < pagenames.size() - 1) {
                switchToPage(currentPageIndex + 1);
            } else if (com.RobinNotBad.BiliClient.activity.video.WatchLaterQueue.shouldAdvanceOnCompletion(
                    auto_next_enabled, watchLaterQueue, watchLaterHasNext, watchLaterForeground)) {
                // 当前稿件的分 P 优先播完。整稿完成后返回原跳转页，重建下一条的播放身份与取流。
                reportProgressNow(true);
                watchLaterAdvance = true;
                finish();
            } else if (auto_next_enabled && !watchLaterQueue && canFollowCollection()) {
                //「自动连播」打开时，这条视频属于某个 UGC 合集就接合集里的下一集。
                //此前只认多P，合集里的第 5 集播完就停，用户还得回详情页自己找第 6 集
                maybePlayNextCollectionEpisode();
            } else {
                isPlaying = false;
                userPaused = true;   //播完之后再横滑：弹幕不能跟着跑起来
                //看完上报：官方口径 played_time=-1（已看完）。不报的话服务端只知道"看到最后一秒"，
                //官方客户端的"已看完/未看完"标记与续播入口都会不一致。
                //只对番剧(PGC)用这个约定值，普通投稿视频的 history/report 没有 -1 语义。
                if (epid != 0) {
                    lastReportedProgressSec = HistoryApi.PROGRESS_FINISHED;
                    lastReportedProgressMs = video_now;
                    sendProgressReport(HistoryApi.PROGRESS_FINISHED, "看完上报");
                }
                if (hasDanmaku && mDanmakuView != null) {
                    mDanmakuView.pause();
                }
                btn_control.setImageResource(playIconRes(false));
                if (hasMediaSession()) {
                    updateMediaSessionPlaybackState();
                }
            }
        });

        final boolean nativeDirectAttempt = openedNativeSingleFile;
        ijkPlayer.setOnErrorListener((iMediaPlayer, what, extra) -> {
            if (iMediaPlayer != ijkPlayer || destroyed) return true;
            clearIndexedDashSeekQueue();
            startup.cancel();
            if (rewindOrigin != null) {
                runOnUiThread(() -> {
                    if (iMediaPlayer == ijkPlayer && !destroyed) recoverInteractionOrigin();
                });
                return true;
            }
            // 原片段自己也无法重开时交回现有错误/重试界面，不持续锁住切 P/清晰度。
            pendingInteractionRecovery = null;
            finishPausedRepaint();
            firstFrameLoading.finish();
            clearBuffering();
            String EReport = "播放器可能遇到错误！\n错误码：" + what + "\n附加：" + extra;
            //日志里补上地址摘要（不带 query/token）与来源标记，toast 文案保持原样不变
            if (isLiveMode && liveRouteAttempt != null && liveOpenEvidence != null) {
                Logu.e("live-open", "stage=" + (isPrepared ? "playback" : "open")
                        + " transport=" + (liveRelay == null ? "native" : "java") + " what=" + what
                        + " extra=" + extra + " " + liveRouteAttempt.routeSummary(upgradeMediaUrlToHttps(video_url))
                        + " " + liveOpenEvidence.summary());
            } else Logu.e("ijk-err", isThirdPartyPlayback ? EReport + " | 来源=第三方"
                    : EReport + " | 第三方=" + isThirdPartyPlayback
                    + " | url=" + com.RobinNotBad.BiliClient.source.resolve.MediaUrls.summarize(video_url)
                    + " | 头=" + thirdPartyHeaders.keySet());
            dashCoreEvent("native_error", what, extra, 0);
            // Native IJK reports generic source/open failures as MEDIA_ERROR_IJK_PLAYER (-10000).
            // Only before preparation: do not disrupt active playback for a later decoder error.
            if (LiveRouteAttempt.isNativeOpenFailure(what, extra)
                    && (tryNextLiveRoute(iMediaPlayer, true) || tryLiveJavaRecovery())) return true;
            if (LiveRouteAttempt.isNativeOpenFailure(what, extra) && tryLegacyUgcMirror()) return true;
            // -10000 is generic. Only a failure before preparation on this actual native
            // single-file attempt can recover through Java, after eligible native mirrors.
            if (!isFinishing() && !inBackground && !refreshingSource
                    && nativeSingleFileFallback.claim(upgradeMediaUrlToHttps(nowurl), nativeDirectAttempt,
                            isPrepared, LiveRouteAttempt.isNativeOpenFailure(what, extra))) {
                Logu.i("ijk-load", "单文件起播直连失败，使用 Java 传输重试一次");
                retryAfterPlayerError();
                return true;
            }
            if (isLiveMode && liveRelay != null) closeLiveRelay();
            if (canRefreshSource() && (fixedOnlineQuality > 0
                    || ((dashProxy != null || indexedDashCore != null) && dashAudio != null))) {
                onSourceFailure(dashAudio == null ? "所选画质播放失败" : "DASH 播放失败");
                return true;
            }
            //第三方线路实测播不了：自动屏蔽，返回选集页后这条不会再出现，也不再为它等超时。
            //屏蔽有 12h 期限且可在选集页「恢复」，一次 CDN 抖动不会永久丢线路。
            if (isThirdPartyPlayback && !thirdChannelKey.isEmpty()) {
                com.RobinNotBad.BiliClient.source.play.ThirdPartyPlayback.forget(thirdSessionSequence);
                Logu.w("third-session", "session=" + thirdSessionSequence + " stage=render result=native_error code=" + what);
                com.RobinNotBad.BiliClient.source.SourceChannelHealth.get()
                        .notePlaybackFailure(thirdChannelKey);
                //自动选线：这条已屏蔽，直接回选集页让引擎换下一条重试同一集。
                //必须带线路 ID 才重试，否则同一线路不进入屏蔽列表会造成死循环。
                if (thirdAutoRetry && !thirdAutoRetryRequested && !destroyed) {
                    thirdAutoRetryRequested = true;
                    runOnUiThread(() -> {
                        MsgUtil.showMsgLong("这条线路播放失败，正在自动换线…");
                        finish();
                    });
                    return true;
                }
            }
            //硬解失败自动降级软解（只降一次）：低端设备/个别编码上硬解会直接报错，
            //此前用户只能自己进设置关掉硬解再回来重播。直播与第三方线路不在这里降级——
            //直播重连代价高、第三方线路该走换线逻辑
            if (!decodeFallbackTried && hardwareDecodeEnabled()
                    && !isLiveMode && !isAudioOnlyMode && !isThirdPartyPlayback) {
                decodeFallbackTried = true;
                decodeFallbackActive = true;
                Logu.w("ijk-err", "硬解失败，降级软解重试一次");
                if (!destroyed) MsgUtil.showMsgLong("硬解播放失败，已改用软解重试");
                retryAfterPlayerError();
                return true;
            }
            //原来返回 false，错误会继续走到 onCompletion 被当成“播放完毕”，用户会误以为视频播完了；
            //改为标记错误态并提示，点播放按钮重新载入重试（controlVideo 里分发）
            playerError = true;
            if (!destroyed) {
                MsgUtil.showMsgLong(EReport);
                runOnUiThread(() -> {
                    if (iMediaPlayer != ijkPlayer || destroyed) return;
                    isPlaying = false;
                    userPaused = true;
                    if (isLiveMode) closeLiveDanmaku();
                    //错误态可视化：收起转圈、换成常驻错误文案——
                    //此前只有一闪而过的 toast，首轮 prepare 失败时「载入视频中」转圈永挂、
                    //控制栏 4s 自动隐藏后连重试入口都看不见（X-08）
                    loading_info.setVisibility(View.VISIBLE);
                    anim_loading.stop();
                    View circle = findViewById(R.id.circle);
                    if (circle != null) circle.setVisibility(View.GONE);
                    //第三方源没有「切清晰度重取流」这条退路，失败就是这条线路不通：
                    //文案要直接指到「返回换线路」，否则用户只能反复点重试
                    loading_text0.setText(isThirdPartyPlayback
                            ? "这条线路播不了\n返回上一页可换线路，或点播放键重试"
                            : isLiveMode ? "直播播放出错\n点播放重试，或返回更换线路"
                            : "播放出错\n点屏幕中央的播放键重试");
                    if (isThirdPartyPlayback && !thirdPartyErrorHintShown) {
                        thirdPartyErrorHintShown = true;
                        MsgUtil.showMsgLong("该线路播放失败，返回上一页可以换线路");
                    }
                    if (hasDanmaku && mDanmakuView != null) {
                        mDanmakuView.pause();
                    }
                    btn_control.setImageResource(playIconRes(false));
                    if (isLiveMode) btn_control.setVisibility(View.VISIBLE);
                    showcon();
                    if (hasMediaSession()) {
                        updateMediaSessionPlaybackState();
                    }
                });
            }
            return true;
        });

        ijkPlayer.setOnBufferingUpdateListener(
                (mp, percent) -> {
                    if (mp != ijkPlayer || destroyed) return;
                    seekbar_progress.setSecondaryProgress(percent * video_all / 100);
                });

        ijkPlayer.setOnInfoListener((mp, what, extra) -> {
            if (mp != ijkPlayer || destroyed) return false;
            if (what == IMediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START
                    || what == IMediaPlayer.MEDIA_INFO_VIDEO_SEEK_RENDERING_START) {
                if (what == IMediaPlayer.MEDIA_INFO_VIDEO_SEEK_RENDERING_START) {
                    dashCoreEvent("video_seek_notification", 0, 0, 0);
                }
                hasRenderedVideo = true;
                if (mp == pausedRepaintPlayer) {
                    if (pausedRepaintWaitForTexture) {
                        if (retainedPausedFrameTarget < 0) pausedRepaintSeekSettled = true;
                    } else if (pausedSurfaceRenderTail.isActive()) {
                        if (what == IMediaPlayer.MEDIA_INFO_VIDEO_SEEK_RENDERING_START
                                && pausedSurfaceRenderTail.afterRenderAttempt()) {
                            queuePausedSurfaceRenderTail();
                        }
                    } else {
                        finishPausedRepaint();
                    }
                }
                if (what == IMediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    if (isThirdPartyPlayback && !thirdFirstFrameConfirmed && !thirdAutoRetryRequested
                            && !thirdChannelKey.isEmpty()) {
                        thirdFirstFrameConfirmed = true;
                        com.RobinNotBad.BiliClient.source.play.ThirdPartyPlayback.firstFrame(thirdSessionSequence, thirdChannelKey);
                        Logu.w("third-session", "session=" + thirdSessionSequence + " stage=render result=first_frame");
                    }
                    if (waitingForFrame) {
                        waitingForFrame = false;
                        dashCoreEvent("video_render_notification", SystemClock.elapsedRealtime() - prepareStarted, 0, 0);
                        Logu.i("ijk-load", "首帧 ms=" + (SystemClock.elapsedRealtime() - prepareStarted));
                        PlayerSentinel.stage("首帧就绪");
                    }
                    changeVideoSize();
                }
                updateFirstFrameLoading();
            } else if (what == IMediaPlayer.MEDIA_INFO_MEDIA_ACCURATE_SEEK_COMPLETE) {
                // Demux acknowledgement alone can arrive before either stream has decoded
                // a new sample. Wait for this event or actual seek rendering before stopping.
                onPausedRepaintDecodedSeek(mp);
            } else if (what == IMediaPlayer.MEDIA_INFO_BUFFERING_START) {
                dashCoreEvent("buffer_start", 0, 0, 0);
                showBuffering();
            } else if (what == IMediaPlayer.MEDIA_INFO_BUFFERING_END) {
                dashCoreEvent("buffer_end", 0, 0, 0);
                clearBuffering();
            }
            return false;
        });

        ijkPlayer.setScreenOnWhilePlaying(true);
        IjkMediaPlayer preparing = ijkPlayer;
        try {
            if (!startup.submitNativePrepare(preparing::prepareAsync)) {
                if (isLiveMode) closeLiveDanmaku();
                showSourceError("播放器资源不足");
                Logu.e("ijk-load", "native_prepare_resource_failure");
                return;
            }
        } catch (IllegalStateException e) {
            if (liveRouteAttempt == null) throw e;
            liveStartupFailed(preparing, "直播初始化失败");
            return;
        }
        if (liveRouteAttempt != null) {
            startup.watch(() -> liveStartupFailed(preparing, "直播线路载入超时"));
        }
        PlayerSentinel.stage("已提交准备");
        Logu.v("开始准备");
    }

    @SuppressLint("SetTextI18n")
    @Override
    public void onPrepared(IMediaPlayer mediaPlayer) {
        if (mediaPlayer == ijkPlayer) dashCoreEvent("prepared", SystemClock.elapsedRealtime() - prepareStarted, 0, 0);
        if (mediaPlayer != ijkPlayer || destroyed) return;
        if (liveOpenEvidence != null && liveRouteAttempt != null) {
            ijkPlayer.setOnNativeInvokeListener(null); // no work on continuing HLS segment opens
            if (Logu.isFileLoggingEnabled()) Logu.w("live-open", "stage=prepared "
                    + liveRouteAttempt.routeSummary(upgradeMediaUrlToHttps(video_url)) + " " + liveOpenEvidence.summary());
        }
        //播放视频时暂停后台音乐（1.3.2 反馈：视频一起放音乐是刻意设计，按约定加开关、默认开）。
        //放在 onPrepared：真的要出声了才动音乐；isPlaying 兜住"本来就没在放"的情况，toggle 不会误开
        if (SharedPreferencesUtil.getBoolean("player_pause_bg_music", true)
                && AudioPlayerService.isPlaying()) {
            AudioPlayerService.toggle(this);
        }
        isPrepared = true;
        if (surfaceNeedsRebind) scheduleSurfaceRecovery();
        //新实例准备完就自动开播（本方法末尾会 start()），暂停态已不复存在：
        //不重置的话，上一段播放里按下的暂停会让新实例刚 prepared 就把弹幕压住（声音在走、弹幕不动）
        userPaused = false;
        pendingPausedSeekMs = -1;
        //新实例不继承上一段播放的缓冲暂停标记，否则首帧后会被误 resume/pause
        danmakuPausedByBuffering = false;
        startup.reset();
        PlayerSentinel.stage("播放器已准备");
        Logu.i("ijk-load", (dashAudio == null ? "单流" : "DASH") + " 准备 ms="
                + (SystemClock.elapsedRealtime() - prepareStarted));
        //换清晰度/切听视频会复用同一个 video_now 字段：重建期间它还是旧实例的位置，
        //不清掉的话新实例刚 prepared 的头 250ms 里，updateTimer 会拿旧位置把弹幕拽过去、
        //再被新位置拽回来（两次可见跳变）。这里连同"变化检测"一起复位
        video_now = 0;
        video_now_last = -1;
        //重建播放器（换清晰度/切P/切听视频）后旧的跳转目标已无意义，不清掉会把进度钉在上一实例的位置
        seekHoldTargetMs = -1L;
        //换P/换清晰度后按新视频重新判定超大弹幕保护（手动加载只对当前这一集有效）
        danmakuLoadSuppressed = false;
        danmakuManualLoadRequested = false;
        video_all = (int) ijkPlayer.getDuration();

        //软件旋屏（兼容方案）下系统方向被固定在竖屏，横屏画面全靠 View 自己转；
        //不在这里补一次的话，"自动横屏"对这类设备等于失效（2026-11-27 反馈）。
        //必须放在 isPrepared=true 之后：softwareRotate() 内部有 isPrepared 守卫
        if (SharedPreferencesUtil.getBoolean("dev_player_rotate_software", false) && screen_landscape) {
            softwareRotate();
        }

        changeVideoSize();

        //新实例必须重新套一遍软件增益：切清晰度/换P/听视频模式都会走这里重建播放器
        applyVolumeGain();

        //记住倍速：上个会话手动调过速的话，新实例（含换P/换清晰度重建）自动应用；
        //长按 3x 属临时加速不走这里，不会污染记忆值；直播流不应用倍速（倍速按钮在直播本来就隐藏）
        if (!isLiveMode && SharedPreferencesUtil.getBoolean("player_speed_remember", false)) {
            float savedSpeed = SharedPreferencesUtil.getFloat("player_speed_value", 1.0f);
            for (int i = 0; i < speed_values.length; i++) {
                if (speed_values[i] == savedSpeed && i != 2) {
                    ijkPlayer.setSpeed(speed_values[i]);
                    currentSpeed = speed_values[i];
                    //位置驱动模式下弹幕时钟恒 1.0；此时 streamDanmaku 可能还没跑（mContext 为 null），
                    //滚动速度因子由 prepared 回调统一补设，所以这里只管旧的时钟驱动链路
                    if (mDanmakuView != null && !isDanmakuFeedMode())
                        mDanmakuView.setSpeed(speed_values[i]);
                    text_speed.setText(speed_strs[i]);
                    seekbar_speed.setProgress(i);   //fromUser=false，监听器不会重复应用
                    break;
                }
            }
        }

        if ((isLiveMode || hasDanmaku) && mDanmakuView != null && mContext != null) {
            startDanmakuEngine(-1);
        }
        if (SharedPreferencesUtil.getBoolean("player_ui_showDanmakuBtn", true)) {
            isDanmakuVisible = !SharedPreferencesUtil.getBoolean("pref_switch_danmaku", true);
            btn_danmaku.setOnClickListener(view -> {
                if (mDanmakuView == null)
                    return;
                //超大弹幕保护跳过过自动装载：这里当成「手动加载」入口，而不是开关可见性
                if (danmakuLoadSuppressed) {
                    danmakuLoadSuppressed = false;
                    danmakuManualLoadRequested = true;
                    CenterThreadPool.run(this::downdanmu);
                    return;
                }
                if (isDanmakuVisible) {
                    Logu.w("弹幕控制", "hide(用户点关闭弹幕) 弹幕时钟=" + safeDanmakuTime());
                    mDanmakuView.hide();
                } else {
                    Logu.w("弹幕控制", "show(用户点开启弹幕) 弹幕时钟=" + safeDanmakuTime());
                    mDanmakuView.show();
                    //DFM 在隐藏期间时钟停走，重新显示时必须按当前播放位置重新对齐，否则弹幕会整体错位
                    if (isPrepared && ijkPlayer != null) {
                        seekDanmakuTo(video_now, "SHOW");   //同上：主线程读原生锁有卡死风险
                    }
                }
                isDanmakuVisible = !isDanmakuVisible;
                applyDanmakuButtonIcon();
                SharedPreferencesUtil.putBoolean("pref_switch_danmaku", isDanmakuVisible);
            });
            btn_danmaku.performClick();
            //按钮图标与真实状态对齐：mDanmakuView 尚未就绪时上面的点击回调会在第一行提前 return，
            //图标会停在 XML 默认的"弹幕关"上，与实际是否显示弹幕不一致
            applyDanmakuButtonIcon();

            btn_danmaku.setVisibility(View.VISIBLE);
        } else {
            //按钮隐藏时也要把状态位与用户开关对齐，否则弹幕卡死校正会因为"以为弹幕关着"而不生效
            isDanmakuVisible = !SharedPreferencesUtil.getBoolean("pref_switch_danmaku", true);
            btn_danmaku.setVisibility(View.GONE);
        }
        // 原作者居然把旋转按钮命名为danmaku_btn，也是没谁了...我改过来了 ----RobinNotBad
        // 他大抵是觉得能用就行

        if (!isLiveMode) {
            if (loop_enabled)
                setPlayerToggleIcon(btn_loop, R.drawable.icon_loop_one, true);
            else
                setPlayerToggleIcon(btn_loop, R.drawable.icon_loop, false);
            btn_loop.setOnClickListener(view -> {
                loop_enabled = !loop_enabled;
                setPlayerToggleIcon(btn_loop,
                        loop_enabled ? R.drawable.icon_loop_one : R.drawable.icon_loop,
                        loop_enabled);
            });
            btn_loop.setVisibility(View.VISIBLE);

            // 听视频模式按钮
            // 如果是本地音频文件，隐藏听视频开关（因为已经是纯音频了）
            if (isLocalAudioFile) {
                btn_audio_only.setVisibility(View.GONE);
            } else {
                updateAudioOnlyButton();
                btn_audio_only.setOnClickListener(view -> toggleAudioOnlyMode());
                btn_audio_only.setVisibility(View.VISIBLE);
            }

            if (hasMultiplePages()) {
                btn_page_selector.setVisibility(View.VISIBLE);
                btn_page_selector.setOnClickListener(view -> showPageSelectorCard());
                btn_auto_next.setVisibility(View.VISIBLE);
                updateAutoNextButton();
                btn_auto_next.setOnClickListener(view -> toggleAutoNext());
            } else {
                btn_page_selector.setVisibility(View.GONE);
                btn_auto_next.setVisibility(View.GONE);
            }

            if (SharedPreferencesUtil.getBoolean("player_ui_showQualityBtn", true) && isOnlineVideo) {
                btn_quality.setVisibility(View.VISIBLE);
                btn_quality.setOnClickListener(view -> showQualitySelectorCard());
            } else {
                btn_quality.setVisibility(View.GONE);
            }

            if (!SharedPreferencesUtil.getBoolean("player_ui_showPageBtn", true))
                btn_page_selector.setVisibility(View.GONE);
        } else {
            // 直播模式下隐藏这些按钮
            btn_loop.setVisibility(View.GONE);
            btn_audio_only.setVisibility(View.GONE);
            btn_page_selector.setVisibility(View.GONE);
            btn_auto_next.setVisibility(View.GONE);
            btn_quality.setVisibility(View.GONE);
        }

        //qookie「更多」菜单里的分P项：非分P视频不显示（与底部选集按钮口径一致）
        if (qookieHud != null) qookieHud.setPageAvailable(!isLiveMode && hasMultiplePages());

        //底排的「选P / 画质」显隐是在这里才定的，initUI 那次 fit 还看不到它们；
        //先按当前模式恢复基准尺寸再重算一次，避免实际只有 4 个键却按 5 个缩一圈
        applyCompactLandscapeUi();
        fitBottomButtons();
        alignSideColumns();
        //倍速文字在这里才变可见：左列从 2 行变 3 行，按新的可用高度重新夹一次；
        //右侧三键会跟着左列同步尺寸并重新对齐
        if (left_control != null) left_control.post(this::clampSeekColumnHeight);

        // Set the duration before setMax can dispatch onProgressChanged.
        progress_str = StringUtil.toTime(Math.max(0, video_all) / 1000);
        seekbar_progress.setMax(video_all);
        if (!isLiveMode) {
            String progress = formatPlaybackProgress(seekbar_progress.getProgress());
            text_progress.setText(progress);
            if (qookieHud != null) qookieHud.setProgressText(progress);
        }

        //显式定位（评论区时间戳 / 章节起播）：优先级最高，压过观看历史与「从上次位置播放」开关，
        //也不受下面「>5 秒才跳」的过滤——评论区里 0:02 这种短时间戳也是用户明确指的。
        //只取用一次：切P/换清晰度会再走一次 onPrepared，不清零会把用户反复拽回同一秒
        if (pendingExplicitSeekMs > 0) {
            progress_history = pendingExplicitSeekMs;
            pendingExplicitSeekMs = 0L;
            pendingProgressHint = "已跳转到指定位置";
        }

        if (isAudioOnlyMode) {
            updateAudioOnlyUI();
        }

        boolean jumpFromComment = pendingProgressHint != null && !pendingProgressHint.isEmpty();
        //评论时间戳跳转是用户明确指定的位置，不受「从上次位置播放」开关影响
        if (mediaPlayer == batteryAudioSeekPlayer) {
            long audioTarget = PlayerBatteryAudioPolicy.resumeMs(batteryAudioSeekMs, video_all);
            batteryAudioSeekPlayer = null;
            batteryAudioSeekMs = -1;
            if (audioTarget > 0) submitNativeSeek(ijkPlayer, audioTarget);
        } else if ((jumpFromComment || SharedPreferencesUtil.getBoolean("player_from_last", true)) && !isLiveMode) {
            if (progress_history > 5) {
                dashCoreEvent("startup_seek_requested", progress_history, 0, 0);
                if(indexedDashCore!=null)indexedDashCore.startupSeekTarget(progress_history);
                submitNativeSeek(ijkPlayer, progress_history);
                seekDanmakuTo(progress_history, "START");
                Logu.d("进度跳转", String.valueOf(progress_history));
                final String hint = pendingProgressHint;
                runOnUiThread(() -> MsgUtil.showMsg(hint != null ? hint : "已从上次的位置播放"));
                pendingProgressHint = null;   //只提示一次
            }
        }

        //静音起播提示（1.4.4fix #21）：告诉用户当前处于静音，避免误以为没声音是故障
        if (muteStartHint) {
            muteStartHint = false;
            runOnUiThread(() -> seekbar_progress.postDelayed(
                    () -> MsgUtil.showMsg("当前静音播放，可在内置播放器调音恢复"), 900));
        }

        // prepared 只表示可以启动，首帧和画面布局可能都还没到。
        if (!isAudioOnlyMode && !inBackground && pendingInteractionRewind == null
                && pendingInteractionRecovery == null) {
            firstFrameLoading.begin(useTextureView());
            updateFirstFrameLoading();
        } else {
            hideLoadingIfIdle();
        }
        isPlaying = true;
        btn_control.setImageResource(playIconRes(true));
        if (isLiveMode) btn_control.setVisibility(View.GONE);

        // The parent controls presentation; local visibility describes media availability only.
        text_speed.setVisibility(isLiveMode || isAudioOnlyMode ? View.GONE : View.VISIBLE);
        text_speed.setOnClickListener(view -> showPlayerPanel(layout_speed));
        layout_speed.setOnClickListener(view -> hidePlayerPanel(layout_speed));

        btn_debug.setOnClickListener(view -> showInteractionDebugDialog());
        updateDebugButtonVisibility();

        progressChange();
        onlineChange();

        //弱网下 onPrepared 可能迟到：此时页面可能已经 onPause（用户离开/熄屏）。
        //无条件 start 会变成"后台/熄屏后开始出声"，与 playerPause 的暂停策略相悖（B-01）。
        //仅在前台（或用户主动开启后台播放）且没有主动暂停时才自动起播；
        //被拦下的，回前台由用户点播放。isPlaying/按钮态在这里回正，别等下一次 tick。
        if (pendingInteractionRewind != null) {
            InteractionBacktrack.Checkpoint checkpoint = pendingInteractionRewind;
            pendingInteractionRewind = null;
            try {
                reopenInteractionQuestion(checkpoint, false);
                rewindOrigin = null;
            } catch (RuntimeException e) {
                if (rewindOrigin == null) throw e;
                recoverInteractionOrigin();
                return;
            }
        } else if (pendingInteractionRecovery != null) {
            InteractionRewindOrigin original = pendingInteractionRecovery;
            pendingInteractionRecovery = null;
            restoreInteractionOrigin(original);
        } else if ((!inBackground || SharedPreferencesUtil.getBoolean("player_background", false)) && !userPaused) {
            ijkPlayer.start();
            if (isLiveMode && !inBackground) danmuSocketConnect();
        } else {
            isPlaying = false;
            if (isLiveMode) {
                livePausedForBackground = true;
                btn_control.setVisibility(View.VISIBLE);
            }
            btn_control.setImageResource(playIconRes(false));
        }

        if (hasMediaSession()) {
            updateMediaSessionMetadata();
            updateMediaSessionPlaybackState();
        }

        updateInteractionBacktrackVisibility();
        loadVideoPolls();
        maybeOfferBatteryAudio();
        btn_subtitle.setOnClickListener(view -> requestSubtitles(PlayerSubtitlePreference.Action.PICK, true));
    }

    /**
     * 加载阶段可视化（实验室开关 {@code player_load_trace}）：
     * 用 mainHandler 循环刷新底部卡片，把 {@link LoadStageTracker} 的阶段轨迹 + 实时进度、
     * 缓冲速度、播放器/弹幕状态画出来，直到视频真正开始播放且弹幕出现为止，全程可读进度。
     * 主线程 Handler、无额外线程；页面销毁走 cancelAllTimers() 里的 removeCallbacksAndMessages 自动停。
     */
    private void startLoadTrace() {
        if (loading_trace == null || loading_trace_text == null) return;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_LOAD_TRACE, false)) return;
        loading_trace.setVisibility(View.VISIBLE);
        View hideBtn = findViewById(R.id.loading_trace_hide);
        if (hideBtn != null) hideBtn.setOnClickListener(v -> {
            loading_trace.setVisibility(View.GONE);
            if (mainHandler != null) mainHandler.removeCallbacks(traceRefresh);
        });
        traceRefresh.run();
    }

    /** 加载可视化刷新任务：每 500ms 读一次进度，播放+弹幕都正常后打终态标记并停刷（保留卡片供查看）。 */
    private final Runnable traceRefresh = new Runnable() {
        @Override
        public void run() {
            if (destroyed || loading_trace == null || loading_trace_text == null) return;
            if (loading_trace.getVisibility() != View.VISIBLE) return; //用户点了隐藏
            boolean done = false;
            try {
                StringBuilder sb = new StringBuilder(LoadStageTracker.get().format());
                sb.append("\n———— 实时 ————");
                sb.append("\n进度 ").append(StringUtil.toTime(video_now))
                        .append(" / ").append(StringUtil.toTime(video_all));
                if (isOnlineVideo && ijkPlayer != null) {
                    sb.append("  网速 ").append(String.format(Locale.CHINA, "%.0f",
                            ijkPlayer.getTcpSpeed() / 1024f)).append(" KB/s");
                }
                sb.append("\n播放器 ").append(playerError ? "出错" : (isPrepared ? "已就绪" : "准备中"))
                        .append(" · 播放 ").append(isPlaying ? "中" : "未开始")
                        .append("\n弹幕 ").append(!hasDanmaku ? "本视频无弹幕"
                                : (mDanmakuView != null && mDanmakuView.isPrepared() && isDanmakuVisible
                                    ? "已出现" : "加载中"));

                //「视频正常播放 + 弹幕出现」判定：无弹幕视频把弹幕条件视为已满足。
                boolean videoOK = isPrepared && isPlaying && video_now > 0;
                boolean danmakuOK = !hasDanmaku
                        || (mDanmakuView != null && mDanmakuView.isPrepared() && isDanmakuVisible);
                if (videoOK && danmakuOK) {
                    done = true;
                    LoadStageTracker.get().stage("播放与弹幕正常");
                    sb.append("\n✅ 起播完成");
                }
                loading_trace_text.setText(sb.toString());
            } catch (Throwable t) {
                Logu.e("加载可视化", t.toString());
            }
            if (!done && mainHandler != null) mainHandler.postDelayed(this, 500);
        }
    };

    private void checkMidstreamPlayback(IjkMediaPlayer player, int position, long sampledAt) {
        if (player != ijkPlayer || destroyed) return;
        if (isFinishing() || inBackground || !isPrepared || !isPlaying || userPaused
                || seekGuard.isSeeking() || shouldHoldSeekPosition(position) || refreshingSource || playerError
                || finishWatching || questionShown || castStarted || isAudioOnlyMode
                || pausedRepaintPlayer != null || !canRefreshSource()) {
            midstreamWatchdog.resetObservation();
            return;
        }
        MidstreamPlaybackWatchdog.Action action =
                midstreamWatchdog.sample(player, position, video_all, sampledAt);
        if (action == MidstreamPlaybackWatchdog.Action.NONE) return;

        clearBuffering();
        if (action == MidstreamPlaybackWatchdog.Action.RELOAD) {
            // The same recovery entry used by a manual retry owns release and resumes video_now.
            Logu.w("ijk-load", "播放进度停滞，自动重取一次地址");
            PlayerSentinel.stage("播放中途缓冲超时");
            switchQuality(currentQuality, Reload.RETRY);
        } else {
            showSourceError("播放缓冲超时");
        }
    }

    private void revealVideo() {
        videoAspectMask.setVisibility(View.GONE);
        updateFirstFrameLoading();
    }

    private void updateFirstFrameLoading() {
        firstFrameLoading.update(videoAspectMask.getVisibility() == View.GONE,
                hasTextureFrame, hasRenderedVideo);
    }

    private void hideLoadingIfIdle() {
        if (bufferingOverlayVisible || firstFrameLoading.active()) return;
        loading_info.setVisibility(View.GONE);
        anim_loading.stop();
    }

    private void showBuffering() {
        if ((!isOnlineVideo && !isLiveMode) || !isPrepared || !isPlaying
                || pausedRepaintPlayer != null || isBuffering) return;
        isBuffering = true;
        bufferingStartPosition = video_now;
        seekGuard.resetBufferProgress();
        if (inBackground) return;
        bufferingOverlayVisible = true;
        loading_info.setVisibility(View.VISIBLE);
        anim_loading.start();
        loading_text0.setText("正在缓冲");
        showLoadingSpeed();
        if (hasDanmaku && mDanmakuView != null) {
            mDanmakuView.pause();
            danmakuPausedByBuffering = true;
        }
    }

    private void clearBuffering() {
        seekGuard.resetBufferProgress();
        isBuffering = false;
        if (loadingTimer != null) {
            loadingTimer.cancel();
            loadingTimer = null;
        }
        if (!bufferingOverlayVisible) return;
        bufferingOverlayVisible = false;
        hideLoadingIfIdle();
        loading_text1.setText("");
        if (danmakuPausedByBuffering && hasDanmaku && mDanmakuView != null
                && isPlaying && !userPaused) {
            mDanmakuView.resume();
        }
        danmakuPausedByBuffering = false;
    }

    private void showLoadingSpeed() {
        //缓冲可以反复开始，先取消上一个定时器，避免攒出一堆读播放器的任务
        if (loadingTimer != null) {
            loadingTimer.cancel();
            loadingTimer = null;
        }
        loadingTimer = newTimerOrNull("缓冲速度");
        if (loadingTimer == null) return;
        loadingTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                try {
                    IjkMediaPlayer player = ijkPlayer;
                    if (destroyed || player == null) return;
                    String text = String.format(Locale.CHINA, "%.1f", player.getTcpSpeed() / 1024f) + "KB/s";
                    runOnUiThread(() -> {
                        if (!destroyed && player == ijkPlayer && bufferingOverlayVisible) {
                            loading_text1.setText(text);
                        }
                    });
                } catch (Throwable t) {
                    Logu.e("缓冲速度", t.toString());
                }
            }
        }, 0, 500);
    }

    private void changeVideoSize() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(this::changeVideoSize);
            return;
        }
        if (destroyed || !isPrepared || ijkPlayer == null)
            return;
        int liveWidth = ijkPlayer.getVideoWidth();
        int liveHeight = ijkPlayer.getVideoHeight();
        Logu.v("screen", screen_width + "x" + screen_height);
        Logu.v("video", liveWidth + "x" + liveHeight);

        //<=1 按未就绪处理：个别弱网流在 prepare 阶段会先给出 1×1，若照着缩，
        //Surface 又会回到 1px（表现是黑屏但有声音）；窗口重建期也可能报 0。
        //此时用上一次已知有效的源尺寸兜底，而不是直接早退把歪掉的旧布局留在屏幕上
        PlayerViewportPolicy.Size source = PlayerViewportPolicy.resolveSource(
                liveWidth, liveHeight, lastSourceVideoWidth, lastSourceVideoHeight);
        if (source == null) {
            Logu.v("视频尺寸", "视频宽高未就绪且无缓存（" + liveWidth + "x" + liveHeight + "），保留全屏 Surface");
            return;
        }
        if (PlayerViewportPolicy.isValid(liveWidth, liveHeight)) {
            lastSourceVideoWidth = liveWidth;
            lastSourceVideoHeight = liveHeight;
        }
        int width = source.width;
        int height = source.height;

        //圆屏形态统一由 ScreenProfile 判定（API 19 安全、支持自动/强制三态）
        boolean roundLayout = com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundLayoutEnabled(this);
        //A 方案（2026-12-06 华为 Watch 4 反馈「视频偏上、底排悬浮出圆、左列偏上被裁」）：
        //不再按「标题栏~底排」带状排版。466 圆表上顶栏 + 底栏 + 15% 底边距会把可视带压到
        //约 200px，16:9 视频只能贴在上半屏；改为「圆内安全矩形 + 几何居中」：
        //左右仍给按钮列让位，高度取该宽度在圆内可容纳的最大高度（四角不出圆）再留 6% 余量，
        //视频整屏居中，控制层作为浮层压在画面上（与 1.4.2 同思路，但补了抗圆弧裁切的安全余量）。
        double aspect = (double) width / height;
        int sarNum = ijkPlayer.getVideoSarNum();
        int sarDen = ijkPlayer.getVideoSarDen();
        if (sarNum > 0 && sarDen > 0) aspect *= (double) sarNum / sarDen;
        int availW = screen_width;
        int availH = screen_height;
        boolean longRound = Math.max(screen_width, screen_height)
                > Math.min(screen_width, screen_height) * 1.3f;

        if (roundLayout) {
            int sidePad = ToolsUtil.dp2px(longRound ? 32f : 26f);
            availW = Math.max(ToolsUtil.dp2px(80f), screen_width - sidePad * 2);
            int safeBandH = com.RobinNotBad.BiliClient.util.RoundGeometry
                    .maxHeightForWidth(screen_width, screen_height, availW);
            availH = safeBandH > 0
                    ? Math.round(safeBandH * 0.94f)
                    : Math.min(screen_width, screen_height) - ToolsUtil.dp2px(52f);
            availH = Math.max(ToolsUtil.dp2px(60f), availH);
        }
        if (availW <= 0 || availH <= 0) return;
        videoAspectKnown = true;
        double fittedWidth = Math.min(availW, availH * aspect);
        video_width = Math.max(1, (int) Math.round(fittedWidth));
        video_height = Math.max(1, (int) Math.round(fittedWidth / aspect));

        // 新实例即使尺寸与上一条相同，也要应用一次默认倍率。
        applyDefaultZoomOnce();

        //尺寸（含屏幕）都没变就不重排：回前台会主动补一次调用，重复设 layoutParams 会闪一下
        if (video_width == lastAppliedVideoWidth && video_height == lastAppliedVideoHeight
                && screen_width == lastAppliedScreenWidth && screen_height == lastAppliedScreenHeight) {
            Logu.v("视频尺寸", "尺寸未变，跳过重排");
            //布局已稳定就把遮罩收掉（与下方 params 命中分支同语义）
            if (layout_video.getWidth() == video_width && layout_video.getHeight() == video_height
                    && !layout_video.isLayoutRequested()) {
                revealVideo();
            }
            return;
        }

        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) layout_video.getLayoutParams();
        if (params.width != video_width || params.height != video_height) {
            params.width = video_width;
            params.height = video_height;
            params.addRule(RelativeLayout.CENTER_IN_PARENT);
            layout_video.setLayoutParams(params);
        } else if (layout_video.getWidth() == video_width && layout_video.getHeight() == video_height
                && !layout_video.isLayoutRequested()) {
            revealVideo();
        }
        lastAppliedVideoWidth = video_width;
        lastAppliedVideoHeight = video_height;
        lastAppliedScreenWidth = screen_width;
        lastAppliedScreenHeight = screen_height;
    }

    /** 视频首次尺寸确定后按设置应用一次默认缩放倍率；1.0（默认）时不动画面。 */
    private void applyDefaultZoomOnce() {
        if (defaultZoomApplied || layout_video == null) return;
        float configured = SharedPreferencesUtil.getFloat(
                SharedPreferencesUtil.PLAYER_DEFAULT_ZOOM, com.RobinNotBad.BiliClient.util.PlayerZoomDefaults.DEFAULT_ZOOM);
        float zoom = com.RobinNotBad.BiliClient.util.PlayerZoomDefaults.clamp(configured);
        defaultZoomApplied = true;   //无论是否缩放都标记，避免回前台/重复尺寸回调再次应用
        if (!SharedPreferencesUtil.getBoolean("player_scale", true)
                || !com.RobinNotBad.BiliClient.util.PlayerZoomDefaults.shouldApply(configured)) return;
        layout_video.setScaleX(zoom);
        layout_video.setScaleY(zoom);
        layout_video.setTranslationX(0);
        layout_video.setTranslationY(0);
        if (scaleGestureListener != null) scaleGestureListener.can_reset = true;
        Logu.v("player", "应用进入视频默认缩放倍率=" + zoom);
    }

    private void progressChange() {
        //换P/换清晰度/切听视频模式都会再次触发 onPrepared，不先取消旧 Timer 就会同时跑起多个定时任务，
        //旧任务还持有已释放的播放器实例，一旦抛异常整条进度与上报链路就废了
        if (progressTimer != null) {
            progressTimer.cancel();
            progressTimer = null;
        }
        progressTimer = newTimerOrNull("进度定时器");
        if (progressTimer == null) return;   //线程耗尽的最后一道防线：目标线程本就不该崩（详见 newTimerOrNull 注释）
        TimerTask task = new TimerTask() {
            private long lastMidstreamSample;
            @SuppressLint("SetTextI18n")
            @Override
            public void run() {
                try {
                    IjkMediaPlayer player = ijkPlayer;
                    long generation = seekGuard.generation();
                    if (destroyed || player == null || !isPrepared || !isPlaying
                            || !seekGuard.isSettled(generation)) return;
                    final IndexedDashCore sampledCore = indexedDashCore;
                    final DashReadFailure sampledDemand = sampledCore == null ? null : sampledCore.demand();
                    final long sampledTicket = sampledDemand == null ? -1 : sampledDemand.generation();
                    final boolean indexedEligible = sampledDemand != null
                            && mayObserveIndexedCompletion(player, sampledCore, generation);
                    final long readStartedAt = sampledDemand == null ? -1 : SystemClock.elapsedRealtime();
                    int position = (int) player.getCurrentPosition();
                    if (player != ijkPlayer || !seekGuard.isSettled(generation)) return;
                    long sampledAt = SystemClock.elapsedRealtime();
                    if (isOnlineVideo && !isLiveMode && !isThirdPartyPlayback) {
                        long now = sampledAt;
                        if (now - lastMidstreamSample >= 1000L) {
                            lastMidstreamSample = now;
                            runOnUiThread(() -> {
                                if (seekGuard.isSettled(generation)
                                        && SystemClock.elapsedRealtime() - now <= 1500L) {
                                    checkMidstreamPlayback(player, position, now);
                                }
                            });
                        }
                    }
                    if (shouldHoldSeekPosition(position) || !seekGuard.isSettled(generation)) return;
                    if (sampledDemand != null) {
                        // No queue or native lock while holding this per-proxy evidence lock.
                        final boolean settled = indexedEligible && mayObserveIndexedCompletion(player, sampledCore, generation);
                        synchronized (sampledDemand) {
                            if (player != ijkPlayer || sampledCore != indexedDashCore || !seekGuard.isSettled(generation)
                                    || sampledTicket != sampledDemand.generation() || sampledDemand.isPrematureNativeStop()) return;
                            if (settled) sampledDemand.observeIndexedPosition(sampledTicket, generation,
                                    position, readStartedAt, sampledAt);
                            else sampledDemand.discardIndexedPosition(sampledTicket);
                            video_now = position;
                        }
                    } else {
                        video_now = position;
                    }
                    if (video_now_last != video_now) { // 检测进度是否在变动
                        video_now_last = video_now;
                        maybeReportProgress();
                        diagReadbackIfNeeded();
                        maybeSkipClipSegment(video_now);
                        syncDanmakuIfDrifted(video_now);
                        maybeResyncAvDrift(video_now, player, generation);
                        float curr_sec = video_now / 1000f;
                        runOnUiThread(() -> {
                            if (destroyed || player != ijkPlayer || !seekGuard.isSettled(generation)) return;
                            if (isThirdPartyPlayback && !inBackground && isPlaying && !userPaused
                                    && !isBuffering && video_all > 0 && (long) position * 5 >= (long) video_all * 4
                                    && sampledAt >= nextThirdMetadataCheck) {
                                nextThirdMetadataCheck = sampledAt + 10_000L;
                                com.RobinNotBad.BiliClient.source.play.NextEpisodeWarmup.progress(
                                        PlayerActivity.this, thirdSessionSequence, position, video_all);
                            }
                            seekHoldTargetMs = -1L;
                            if (isBuffering && isPlaying && !userPaused
                                    && (isLiveMode ? position >= bufferingStartPosition + 500L
                                    : seekGuard.hasPlaybackProgress(generation, position, sampledAt, currentPlayerSpeed()))) {
                                clearBuffering();
                            }
                            if (isLiveMode) {
                                text_progress.setText(StringUtil.toTime((int) curr_sec));
                                text_online.setText(online_number);
                            } else {
                                seekbar_progress.setProgress(video_now);
                                // progressBar上有一个onProgressChange的监听器，文字更改在那里
                            }
                            syncQookieProgress();
                            updateVideoPollVisibility();
                        });
                        if (subtitles != null) showSubtitle(curr_sec + subtitle_delta);
                        
                        if (viewPointAdapter != null && viewPoints != null && !viewPoints.isEmpty()) {
                            viewPointAdapter.updateCurrentPosition((int) curr_sec);
                        }

                        if (hasMediaSession()) {
                            updateMediaSessionPlaybackState();
                        }
                    }
                } catch (Throwable t) {
                    //TimerTask 抛出未捕获异常会直接终止整个 Timer（此后进度条与上报静默失效），必须兜住
                    Logu.e("进度定时器", t.toString());
                }
            }
        };
        progressTimer.schedule(task, 0, 250);
    }

    /**
     * 番剧片头/片尾跳过判定，挂在既有的 250ms 进度 tick 上（<b>不新增定时器</b>）。
     *
     * <p>片段数据来自取流响应里的 {@code clip_info_list}（B 站官方下发，随响应一次返回），
     * 因此<b>零新增网络请求</b>，也不依赖任何第三方服务。
     *
     * <p>所有 seek 与 UI 更新都 post 到主线程执行，与其他 seek 调用点保持一致。
     * 跳过目标位置由 {@link SegmentSkipController} 按档位决定，控制器自带冷却
     * （seek 需要时间才到位，期间 tick 仍会读到区间内旧位置，不冷却会连续 seek 造成抖动）。
     */
    /**
     * 让「跳过片头/片尾」胶囊紧贴进度条上沿（卡上沿再留 4dp 间隙）。
     *
     * <p><b>只跟随进度条的位置，不跟随它的显隐</b>：底栏收起时 {@code bottom_control} 只是
     * INVISIBLE（保留布局高度，见 {@link #fadeControls} 注释），所以这里算出的位置在收起后
     * 依然成立，胶囊留在原地不动。
     *
     * <p>胶囊锚在卡片上方（{@code layout_above="@id/bottom_control"}），因此
     * {@code bottomMargin = (卡片顶 − 进度条顶) + 间隙}；两者都用窗口坐标，圆屏内缩与
     * 各种 padding 都不用手工折算。
     */
    private void syncClipSkipPosition() {
        if (clipSkipCard == null || bottom_control == null || seekbar_progress == null) return;
        if (!(clipSkipCard.getLayoutParams() instanceof RelativeLayout.LayoutParams)) return;
        //还没量好（首帧前 / 卡片被 GONE）：等 layout 回调再来，写 0 会把胶囊顶到屏幕上沿
        if (bottom_control.getHeight() <= 0 || seekbar_progress.getHeight() <= 0) return;
        int[] cardLoc = new int[2];
        int[] barLoc = new int[2];
        bottom_control.getLocationInWindow(cardLoc);
        seekbar_progress.getLocationInWindow(barLoc);
        int marginBottom = Math.max(0, cardLoc[1] - barLoc[1]) + ToolsUtil.dp2px(4f);
        RelativeLayout.LayoutParams lp = (RelativeLayout.LayoutParams) clipSkipCard.getLayoutParams();
        if (lp.bottomMargin != marginBottom) {
            lp.bottomMargin = marginBottom;
            clipSkipCard.setLayoutParams(lp);
        }
    }

    private void maybeSkipClipSegment(int positionMs) {
        final SegmentSkipController controller = clipSkipController;
        if (controller == null || !controller.isEnabled() || isLiveMode) return;
        //总时长要等 onPrepared 之后才知道，这里每次 tick 同步一次（幂等、无额外开销）；
        //控制器用它剔除"结束位置已经超出片长"的脏片段，避免跳过去直接把播放推到结尾
        if (video_all > 0) controller.setDurationMs(video_all);

        final long target = controller.onTick(positionMs);
        final ClipInfo manual = controller.manualButtonSegment(positionMs);
        final ClipInfo hint = controller.showOnlyHint(positionMs);
        final boolean hintNow = hint != null && hint.endMs() != clipHintShownForMs;
        if (hintNow) clipHintShownForMs = hint.endMs();

        final boolean wantCard = manual != null;
        //状态没变化、也没有跳转与提示时直接返回：不给主线程投无意义的任务
        if (wantCard == clipCardShown && target <= 0 && !hintNow) return;
        clipCardShown = wantCard;

        runOnUiThread(() -> {
            if (clipSkipCard != null) clipSkipCard.setVisibility(wantCard ? View.VISIBLE : View.GONE);
            //胶囊与「x人在看」同占右下这一条带：胶囊可见时把人数让出来，胶囊走了再还回去
            if (text_online != null) {
                if (wantCard) text_online.setVisibility(View.GONE);
                else if (onlineTimer != null) text_online.setVisibility(View.VISIBLE);
            }
            if (wantCard && manual != null && clipSkipText != null)
                clipSkipText.setText("跳过" + manual.displayName());
            if (hintNow && hint != null) MsgUtil.showMsg("即将进入" + hint.displayName() + "（仅显示，不自动跳过）");
            if (target > 0 && prematureIndexedStop() == null) {
                seekToPosition(target);
                Logu.w("clip-skip", "自动跳过至 " + target + "ms");
            }
        });
    }

    /**
     * 播放中周期性上报观看进度：进程被杀/异常退出时最多丢 5 秒进度（v6 起由 15s 收紧，对齐 PiliPlus）。
     * 复用 progressTimer 的 tick 做节流判断（按视频推进位置而非墙钟），网络 IO 抛到公共线程池，不拖慢 UI 更新。
     * 番剧(epid!=0)走心跳接口，普通视频走 history/report，与 JumpToPlayerActivity 的退出上报口径一致。
     */
    private void maybeReportProgress() {
        if (castStarted || CastSession.get().isCasting()) return;
        if (!isOnlineVideo || isLiveMode) return;
        if (!canReportProgress()) return;
        if (Math.abs((long) video_now - lastReportedProgressMs) < PROGRESS_REPORT_INTERVAL_MS) return;
        lastReportedProgressMs = video_now;
        long progressSec = video_now / 1000;
        lastReportedProgressSec = progressSec;
        sendProgressReport(progressSec, "周期上报");
    }

    /**
     * 退出/切后台时的兜底上报。
     * 这几条路径过去完全没有上报：只要不是"返回键 → 跳转页回调"，进度就永远写不进服务端，
     * 表现就是"看完了但观看记录与续播进度没更新"。
     */
    private void reportProgressNow(boolean force) {
        if (castStarted || CastSession.get().isCasting()) return;
        if (!isOnlineVideo || isLiveMode) return;
        if (!canReportProgress()) return;
        //看完之后再退出/切后台：必须继续报 -1（已看完），否则会把"已看完"覆盖成"看到最后一秒"，
        //官方客户端的看完标记就丢了。去重避免退出链路三连发（onPause/onStop/onDestroy）
        if (finishWatching && epid != 0) {
            if (lastReportedProgressSec != HistoryApi.PROGRESS_FINISHED) {
                lastReportedProgressSec = HistoryApi.PROGRESS_FINISHED;
                sendProgressReport(HistoryApi.PROGRESS_FINISHED, "看完·退出上报");
            }
            return;
        }
        //位置只取 progressTimer 在后台线程维护的 video_now，绝不能在主线程调 ijkPlayer.getCurrentPosition()：
        //那是会取播放器原生锁的 JNI 调用，seek/重新缓冲期间可能长时间不返回，
        //而本方法跑在 onPause/onStop/onDestroy 上——一旦卡住就是"退出播放后整个应用卡死"（ANR）。
        //250ms 的刷新粒度对进度上报完全够用。
        long positionMs = video_now;
        long progressSec = positionMs / 1000;
        if (progressSec <= 0) return;
        //非强制路径（onPause/onStop）只在进度确实前进时才写，避免一次退出重复写同一个位置
        if (!force && progressSec <= lastReportedProgressSec) return;
        lastReportedProgressSec = progressSec;
        lastReportedProgressMs = positionMs;
        sendProgressReport(progressSec, force ? "退出上报" : "切后台上报");
    }

    /**
     * 端到端自检（诊断用，一次播放只做一次，实验室里可用"进度上报回读自检"关闭）。
     *
     * 番剧进度上报走心跳接口，而该接口对"未登录/参数不对"的请求同样返回 code:0——
     * 只看返回码无法判断是否真的写进了服务端。这里在播放满 25 秒后回读一次观看记录、
     * 季级状态、v2 集级进度与 wbi 接口，把结果写进诊断文件：只要回读能读回刚上报的位置，
     * 就说明上报真的落库了；读不回来就是"静默失败"，据此才能定位。
     *
     * 判定必须把 v2 集级进度算进去（审计 P3-1）：观看记录 cursor 的 pgc 条目是"季级那一条"，
     * 本季最近看的是别的集时它读不回本集的位置，那是正常现象而不是上报失败——
     * v2 的 current_watch_progress 才是本集自己的位置。
     */
    private void diagReadbackIfNeeded() {
        if (diagReadbackDone || epid == 0) return;
        //默认关：与设置页开关的默认值保持一致（原来这里是 true，导致设置页显示"关闭"
        //但回读自检实际在跑，白付 4 个额外请求）
        if (!SharedPreferencesUtil.getBoolean("diag_readback", false)) return;
        if (video_now < 25000) return;
        diagReadbackDone = true;
        final long fAid = aid, fCid = cid, fEpid = epid, fSeasonId = seasonId;
        final int fSeasonType = seasonType;   //回读必须与取流用同一 season_type，否则非番剧分区会假阴性
        final long playedSec = video_now / 1000;
        CenterThreadPool.run(() -> {
            try {
                //触发点在播放 25 秒，而周期上报第一次发生在播放 15 秒，
                //中间隔了 10 秒，足够服务端落库，不需要再 sleep 占着线程池
                //观看记录只扫一页：刚上报的记录一定在第一页（审计 P3-6，把自检成本从最多 8 个请求压到 4 个）
                long historyMs = HistoryApi.findEpisodeProgressMs(fCid, fAid, fEpid, 1);
                BangumiApi.SeasonProgress sp = fSeasonId != 0
                        ? BangumiApi.getSeasonProgress(fSeasonId) : new BangumiApi.SeasonProgress();
                long wbiMs = PlayerApi.getLastPlayProgress(fAid, fCid, true);
                //v2 取流接口的 watch_progress 是本集自己的位置：它能否读回刚播到的位置，
                //直接决定下一次打开这一集能不能续播（current_watch_progress 就是续播数据源）
                PlayerApi.WatchProgress wp = fEpid != 0
                        ? PlayerApi.queryPgcWatchProgress(fAid, fCid, fEpid, fSeasonId, fSeasonType) : null;
                boolean v2Landed = wp != null && wp.current_watch_progress > 0;
                ProgressDiag.log("回读自检", "epid=" + fEpid + " 本次播放位置=" + playedSec + "s"
                        + " → 观看记录=" + historyMs + "ms"
                        + " / 季级(last_ep_id=" + sp.lastEpid + ", " + sp.lastProgressMs + "ms)"
                        + " / v2进度=" + PlayerApi.describeWatchProgress(wp)
                        + " / wbi=" + wbiMs + "ms"
                        + (historyMs > 0 || wbiMs > 0 || v2Landed
                        ? "  [上报已落库]" : "  [上报疑似未落库]"));
            } catch (Exception e) {
                ProgressDiag.log("回读自检", "失败: " + e);
            }
        });
    }

    /**
     * 上报前置条件检查：不满足时留下可见日志（Logu.e/w 不受调试开关控制），
     * 避免"静默没上报"这种在设备上完全无从排查的故障。
     */
    private boolean canReportProgress() {
        if (cid == 0) {
            Logu.e("进度上报", "跳过：cid 缺失 cid=0");
            return false;
        }
        //aid 缺失不再一票否决：番剧走的是带 epid/sid 的心跳接口，aid 只是附带字段，
        //只有"既没有 aid 也没有 epid"时才真的无从定位这条稿件
        if (aid == 0 && epid == 0) {
            Logu.e("进度上报", "跳过：aid/epid 均缺失（aid=0 epid=0 cid=" + cid + "）");
            return false;
        }
        //登录态一律以实时 Cookie 为准（本地快照 mid 会因切号/刷新 Cookie 而错位）
        mid = NetWorkUtil.getLoginMid();
        if (mid == 0) {
            if (!notLoggedInWarned) {
                notLoggedInWarned = true;
                Logu.e("进度上报", "跳过：未登录（mid=0），观看记录与续播进度无法写入");
            }
            return false;
        }
        return true;
    }

    private void sendProgressReport(long progressSec, String reason) {
        //番剧：过小的位置不上报，避免把服务端已有的较大进度覆盖成"刚开头"。
        //只拦"有值但过小"的情况：PROGRESS_FINISHED(-1) 与 0 仍走各自原有的分支
        if (epid != 0 && progressSec > 0 && progressSec < MIN_PGC_REPORT_SECONDS) {
            Logu.w("进度上报", "跳过：番剧位置过小 progress=" + progressSec
                    + "s（避免覆盖服务端已有记录）");
            return;
        }
        final long fAid = aid, fCid = cid, fEpid = epid, fSeasonId = seasonId;
        final int fSeasonType = seasonType;
        final String fBvid = bvid;
        Logu.w("进度上报", reason + " aid=" + fAid + " cid=" + fCid + " epid=" + fEpid
                + " sid=" + fSeasonId + " subType=" + fSeasonType + " progress=" + progressSec + "s");
        ProgressDiag.log("播放器上报", reason + " aid=" + fAid + " cid=" + fCid + " bvid=" + fBvid
                + " epid=" + fEpid + " sid=" + fSeasonId + " subType=" + fSeasonType
                + " progress=" + progressSec + "s mid=" + mid);
        CenterThreadPool.run(() -> {
            try {
                if (fEpid != 0)
                    HistoryApi.reportHistoryPgc(fBvid, fAid, fCid, fEpid, fSeasonId, fSeasonType, progressSec);
                else
                    HistoryApi.reportHistory(fAid, fCid, progressSec);
            } catch (Exception e) {
                //播放页不该因为一次后台上报失败就弹「网络错误」：播放流走 ijk，上报走 OkHttp，
                //两者互不影响，用户看到的是"视频明明在放却说网络错误"（1.3.5 反馈 R4）
                Logu.w("进度上报", "上报失败（不打扰用户）：" + e);
            }
        });
    }

    private void onlineChange() {
        if (!SharedPreferencesUtil.getBoolean("player_show_online", false) || isLiveMode || aid == 0 || cid == 0)
            return;

        if (onlineTimer != null) {
            onlineTimer.cancel();   //onPrepared 在切P/切清晰度/重试时会反复触发，不取消旧实例会叠出多个轮询线程
            onlineTimer = null;
        }
        onlineTimer = newTimerOrNull("在线人数");
        if (onlineTimer == null) return;
        TimerTask task = new TimerTask() {
            @SuppressLint("SetTextI18n")
            @Override
            public void run() {
                if (ijkPlayer != null) {
                    try {
                        online_number = VideoInfoApi.getWatching(aid, cid);
                        runOnUiThread(() -> {
                            if (!online_number.isEmpty())
                                text_online.setText(online_number + "人在看");
                            else
                                text_online.setText("");
                            //qookie HUD 的人数文本独立维护，拉取后立即同步（不依赖播放 tick）
                            if (qookieHud != null)
                                qookieHud.setOnline(online_number != null && !online_number.isEmpty()
                                        ? online_number : "0");
                        });
                    } catch (Exception e) {
                        //在看人数只是装饰信息，拉不到就隐藏，不弹「网络错误」（R4）
                        Logu.w("在看人数", "拉取失败（不打扰用户）：" + e);
                        runOnUiThread(() -> text_online.setVisibility(View.GONE));
                        this.cancel();
                    }
                }
            }
        };
        onlineTimer.schedule(task, 0, 5000);
    }

    private int subtitle_selected = -1;

    private void maybeAutoSubtitle() {
        int mode = SharedPreferencesUtil.getInt(PlayerSubtitlePreference.KEY_START_MODE,
                PlayerSubtitlePreference.DEFAULT_MANUAL);
        PlayerSubtitlePreference.Action action = PlayerSubtitlePreference.startAction(mode,
                SharedPreferencesUtil.getBoolean("player_subtitle_autoshow", true));
        if (action != PlayerSubtitlePreference.Action.NONE) requestSubtitles(action, false);
    }

    private void requestSubtitles(PlayerSubtitlePreference.Action action, boolean userAction) {
        final int contentGeneration = danmakuContentGeneration;
        final long requestedCid = cid;
        runOnUiThread(() -> {
            if (!isCurrentDanmaku(contentGeneration, requestedCid) || isFinishing()) return;
            int request = subtitleSession.begin(userAction);
            if (request < 0) return;
            final boolean online = isOnlineVideo;
            final long requestedAid = aid;
            final File subtitleFolder = !online && danmakuFile != null && danmakuFile.getParentFile() != null
                    ? new File(danmakuFile.getParentFile(), "subtitles") : null;
            if (isLiveMode || (online ? requestedAid <= 0 || requestedCid <= 0 || isThirdPartyPlayback
                    : subtitleFolder == null)) {
                if (userAction) MsgUtil.showMsg("本视频无字幕");
                return;
            }
            final SubtitleLink[] cached = subtitleLinks;
            if (cached != null) {
                onSubtitleOptions(cached, action, userAction, contentGeneration, requestedCid, request, online);
                return;
            }
            CenterThreadPool.run(() -> {
                try {
                    SubtitleLink[] links = online ? PlayerApi.getSubtitleLinks(requestedAid, requestedCid)
                            : PlayerApi.getSubtitleLinks(subtitleFolder);
                    runOnUiThread(() -> {
                        if (!subtitleRequestCurrent(contentGeneration, requestedCid, request)) return;
                        subtitleLinks = links;
                        onSubtitleOptions(links, action, userAction, contentGeneration, requestedCid, request, online);
                    });
                } catch (Exception e) {
                    reportSubtitleFailure(userAction, contentGeneration, requestedCid, request);
                }
            });
        });
    }

    private void onSubtitleOptions(SubtitleLink[] links, PlayerSubtitlePreference.Action action,
                                   boolean userAction, int contentGeneration, long requestedCid,
                                   int request, boolean online) {
        if (!subtitleRequestCurrent(contentGeneration, requestedCid, request)) return;
        final boolean aiAllowed = SharedPreferencesUtil.getBoolean("player_subtitle_ai_allowed", false);
        if (action == PlayerSubtitlePreference.Action.CHINESE) {
            int index = PlayerSubtitlePreference.pickChinese(links, aiAllowed);
            if (index >= 0) loadSubtitleTrack(links[index], index, false,
                    contentGeneration, requestedCid, request, online);
            return;
        }
        boolean available = false;
        boolean humanAvailable = false;
        for (SubtitleLink item : links) {
            if (!PlayerSubtitlePreference.usable(item)) continue;
            available = true;
            if (!PlayerSubtitlePreference.isAi(item)) humanAvailable = true;
        }
        if (!available) {
            if (userAction) MsgUtil.showMsg("本视频无字幕");
            return;
        }
        if (!userAction && !humanAvailable && !aiAllowed) return;
        subtitle_delta = SharedPreferencesUtil.getFloat("player_subtitle_delta", 0.3f);
        RecyclerView subtitleRecycler = findViewById(R.id.subtitle_list);
        SubtitleAdapter adapter = new SubtitleAdapter();
        adapter.setLegacyStyle(legacy_control_layout);
        adapter.setData(links);
        adapter.setSelectedItemIndex(subtitle_selected >= 0 ? subtitle_selected : links.length - 1);
        adapter.setOnItemClickListener(index -> {
            if (!subtitleRequestCurrent(contentGeneration, requestedCid, request)
                    || index < 0 || index >= links.length || links[index] == null) return;
            closeSubtitlePicker();
            int selection = subtitleSession.begin(true);
            if (links[index].id == -1) {
                subtitle_selected = index;
                clearSubtitleTrack();
            } else if (PlayerSubtitlePreference.usable(links[index])) {
                loadSubtitleTrack(links[index], index, true, contentGeneration, requestedCid, selection, online);
            }
        });
        subtitleRecycler.setLayoutManager(new CustomLinearManager(this, LinearLayoutManager.HORIZONTAL, false));
        subtitleRecycler.setHasFixedSize(true);
        subtitleRecycler.setAdapter(adapter);
        showFloatingCard(card_subtitle);
    }

    private void loadSubtitleTrack(SubtitleLink item, int index, boolean userAction,
                                   int contentGeneration, long requestedCid, int request, boolean online) {
        CenterThreadPool.run(() -> {
            try {
                Subtitle[] track = online ? PlayerApi.getSubtitle(item.url) : PlayerApi.getSubtitle(new File(item.url));
                runOnUiThread(() -> {
                    if (!subtitleRequestCurrent(contentGeneration, requestedCid, request)) return;
                    if (track == null || track.length == 0) {
                        if (userAction) MsgUtil.showMsg("字幕加载失败");
                        return;
                    }
                    subtitle_delta = SharedPreferencesUtil.getFloat("player_subtitle_delta", 0.3f);
                    subtitle_curr_index = 0;
                    subtitle_selected = index;
                    subtitles = track;
                    setPlayerToggleIcon(btn_subtitle, R.drawable.icon_subtitle, true);
                    showSubtitle(video_now / 1000f + subtitle_delta);
                });
            } catch (Exception e) {
                reportSubtitleFailure(userAction, contentGeneration, requestedCid, request);
            }
        });
    }

    private boolean subtitleRequestCurrent(int contentGeneration, long requestedCid, int request) {
        return !isFinishing() && isCurrentDanmaku(contentGeneration, requestedCid) && subtitleSession.current(request);
    }

    private void reportSubtitleFailure(boolean userAction, int contentGeneration, long requestedCid, int request) {
        if (!userAction) return;
        runOnUiThread(() -> {
            if (subtitleRequestCurrent(contentGeneration, requestedCid, request)) MsgUtil.showMsg("字幕加载失败");
        });
    }

    private void clearSubtitleTrack() {
        subtitles = null;
        subtitle_curr_index = 0;
        if (text_subtitle != null) {
            text_subtitle.setText("");
            text_subtitle.setVisibility(View.GONE);
        }
        if (btn_subtitle != null) setPlayerToggleIcon(btn_subtitle, R.drawable.icon_subtitle, false);
    }

    private void closeSubtitlePicker() {
        if (card_subtitle == null || card_subtitle.getVisibility() != View.VISIBLE) return;
        card_subtitle.animate().cancel();
        card_subtitle.setVisibility(View.GONE);
        layout_card_bg.animate().cancel();
        layout_card_bg.setVisibility(View.GONE);
    }

    private void resetSubtitleForContent() {
        subtitleSession.reset();
        closeSubtitlePicker();
        subtitleLinks = null;
        subtitle_selected = -1;
        clearSubtitleTrack();
    }

    private void showSubtitle(float currSec) {
        final Subtitle[] snapshot = subtitles;
        if (snapshot == null || snapshot.length == 0) return;
        int index = Math.max(0, Math.min(subtitle_curr_index, snapshot.length - 1));
        while (index > 0 && currSec < snapshot[index].from) index--;
        while (index + 1 < snapshot.length && currSec > snapshot[index].to
                && currSec >= snapshot[index + 1].from) index++;
        final int selected = index;
        final Subtitle cue = snapshot[selected];
        runOnUiThread(() -> {
            // Ignore stale paint/clear work after turning off, changing tracks, or switching P.
            if (destroyed || subtitles != snapshot) return;
            subtitle_curr_index = selected;
            if (currSec >= cue.from && currSec <= cue.to) {
                text_subtitle.setText(cue.content);
                text_subtitle.setVisibility(View.VISIBLE);
            } else text_subtitle.setVisibility(View.GONE);
        });
    }

    private void downdanmu() {
        if (danmaku_url == null || danmaku_url.isEmpty()) {
            //这条分支以前完全静默：换P时若取流没带回弹幕地址，用户看到的就是"这个视频没有弹幕"
            Logu.w("弹幕装载", "danmaku_url 为空，跳过装载；cid=" + cid + " hasDanmaku=" + hasDanmaku);
            return;
        }

        final int generation = danmakuContentGeneration;
        final long requestCid = cid;
        final String requestUrl = danmaku_url;
        final File requestFile = danmakuFile;
        boolean useNewApi = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_DANMAKU_API, true);

        if (useNewApi) {
            downdanmuNew(generation, aid, requestCid, requestUrl, requestFile);
        } else {
            downdanmuOld(generation, requestCid, requestUrl, requestFile);
        }
    }

    /**
     * 第三方源弹幕：按「番剧名 + 集号」去弹弹play 匹配 → 转 B 站 XML → 走同一条渲染链路。
     *
     * <p>失败对用户静默：没凭据/没匹配到/网络失败都只是「没有弹幕」，播放与其它功能不受影响。
     * 但日志一律走 W 级，否则真机上「为什么这集没弹幕」无迹可查（正式包 D 级不输出）。
     */
    private void loadThirdPartyDanmaku() {
        if (thirdDanmakuTried) return;
        thirdDanmakuTried = true;
        fetchThirdPartyDanmaku(false);
    }

    /**
     * 真正去拉第三方弹幕，拉到了就装载并启动引擎。
     *
     * @param retry 是否为首次失败后的补拉；补拉只做一次
     */
    private void fetchThirdPartyDanmaku(boolean retry) {
        if (thirdDanmakuTitle.isEmpty()
                || !com.RobinNotBad.BiliClient.source.danmaku.ThirdPartyDanmaku.available()) {
            Logu.w("third-danmaku", "跳过：标题为空或未配置弹弹play凭据 title=" + thirdDanmakuTitle);
            return;
        }
        final String title = thirdDanmakuTitle;
        final int episode = thirdDanmakuEpisode;
        CenterThreadPool.run(() -> {
            final java.io.File file = com.RobinNotBad.BiliClient.source.danmaku.ThirdPartyDanmaku
                    .fetch(getApplicationContext(), title, episode);
            if (file == null) {
                //这条请求与取流是并发发起的，起播前后正是网络最紧张的时候，首次失败更可能是
                //超时而不是"这集真没有弹幕"；不补拉的话用户看到的就是"这场没弹幕"
                if (!retry && !destroyed) {
                    Logu.w("third-danmaku", "首次拉取失败，" + (THIRD_DANMAKU_RETRY_MS / 1000)
                            + "s 后补拉一次");
                    Runnable retryTask = () -> {
                        if (!destroyed) fetchThirdPartyDanmaku(true);
                    };
                    thirdDanmakuRetryRunnable = retryTask;
                    layout_control.postDelayed(retryTask, THIRD_DANMAKU_RETRY_MS);
                }
                return;
            }
            runOnUiThread(() -> {
                if (destroyed || mDanmakuView == null) return;
                try {
                    streamDanmaku(file.toString());
                    hasDanmaku = true;
                    //装载后必须显式启动：DFM 的 prepare 只装解析器、不启动渲染循环，
                    //而 onPrepared 里那次 start 在本路径上早被 hasDanmaku=false 挡掉了
                    startDanmakuEngine(video_now > 0 ? video_now : 0);
                } catch (Throwable t) {
                    Logu.e("third-danmaku", "渲染失败：" + t);
                }
            });
        });
    }

    private boolean isCurrentDanmaku(int generation, long requestCid) {
        return !destroyed && generation == danmakuContentGeneration && requestCid == cid;
    }

    private void downdanmuOld(int generation, long requestCid, String requestUrl, File requestFile) {
        if (!isCurrentDanmaku(generation, requestCid) || requestFile == null) return;
        try (Response response = NetWorkUtil.get(requestUrl, NetWorkUtil.webHeaders)) {
            if (!isCurrentDanmaku(generation, requestCid)) return;
            if (!response.isSuccessful() || response.body() == null) return;
            if (!LegacyDanmakuXml.write(response.body().byteStream(), response.body().contentLength(),
                    requestFile, () -> isCurrentDanmaku(generation, requestCid))) return;
            //同 downdanmuNew：这个方法也在后台线程跑，streamDanmaku 必须回主线程
            runOnUiThread(() -> {
                if (!isCurrentDanmaku(generation, requestCid)) return;
                try {
                    streamDanmaku(requestFile.toString());
                } catch (Exception t) {
                    Logu.e("旧版弹幕", "渲染弹幕失败: " + t);
                }
            });
        } catch (Exception e) {
            //弹幕拉取失败与播放无关，结果只是"这场没有弹幕"（R4）
            Logu.w("旧版弹幕", "下载失败（不打扰用户）：" + e);
        }
    }

    //弹幕磁盘缓存时效：30 分钟内重进/换P不再重新下载（1小时视频逐段串行要 11 个请求）
    private static final long DANMAKU_CACHE_TTL_MS = 30 * 60 * 1000L;

    private void downdanmuNew(int generation, long requestAid, long requestCid,
                              String requestUrl, File requestFile) {
        if (!isCurrentDanmaku(generation, requestCid)) return;
        try {
            //时长取值链（用户反馈 2026-11-07：长视频 66 分钟后弹幕消失）：此前兜底 3600 秒，
            //prepared 未就绪时 getDuration()=0 直接走兜底 → 只拉 11 段 = 66 分钟截断。
            //改为优先用取流响应的真实时长（PlayerData.durationMs），播放器时长次之，兜底最后
            int estimatedDuration = 0;

            if (videoDurationMs > 0) {
                estimatedDuration = (int) (videoDurationMs / 1000);
            } else if (isPrepared && video_all > 0) {
                estimatedDuration = video_all / 1000;
            }
            if (estimatedDuration <= 0) estimatedDuration = 3600;
            //磁盘缓存命中：直接读本地，省掉逐段网络请求
            File cacheFile = getDanmakuCacheFile(requestAid, requestCid, estimatedDuration);
            if (cacheFile != null) {
                List<DmSegMobileReply> cached = readDanmakuCache(cacheFile);
                if (cached != null && !cached.isEmpty()) {
                    int cachedElems = 0;
                    for (DmSegMobileReply seg : cached) {
                        if (seg != null) cachedElems += seg.elems.size();
                    }
                    Logu.w("弹幕缓存", "命中磁盘缓存：" + cached.size() + " 段 / " + cachedElems + " 条");
                    streamDanmakuOnUi(generation, requestCid, cached);
                    return;
                }
            }

            if (!isCurrentDanmaku(generation, requestCid)) return;
            Logu.d("新版弹幕", "开始获取新版弹幕，aid=" + requestAid + ", cid=" + requestCid);

            RequestCancellation token = new RequestCancellation();
            danmakuCancellation = token;
            if (!isCurrentDanmaku(generation, requestCid)) return;
            DanmakuApi.DanmakuSegments downloaded = DanmakuApi.getAllVideoDanmakuWithRaw(requestAid, requestCid, estimatedDuration, token);

            if (downloaded.parsed.isEmpty()) {
                Logu.w("新版弹幕", "未获取到弹幕，尝试使用旧版接口");
                downdanmuOld(generation, requestCid, requestUrl, requestFile);
                return;
            }

            if (cacheFile != null) writeDanmakuCache(cacheFile, downloaded.rawSegments);

            Logu.d("新版弹幕", "成功获取 " + downloaded.parsed.size() + " 个弹幕分段");

            streamDanmakuOnUi(generation, requestCid, downloaded.parsed);
        } catch (Exception e) {
            if (!isCurrentDanmaku(generation, requestCid)) return;
            Logu.e("新版弹幕", "获取失败: " + e.getMessage() + "，回退到旧版接口");
            //只提示一次（见字段注释）：否则换P/换清晰度/重试都会再弹一遍，看起来像"一直弹窗"
            if (!danmakuFallbackTipShown) {
                danmakuFallbackTipShown = true;
                runOnUiThread(() -> {
                    if (isCurrentDanmaku(generation, requestCid))
                        MsgUtil.toast("新版弹幕获取失败，已改用旧版接口");
                });
            }
            downdanmuOld(generation, requestCid, requestUrl, requestFile);
        }
    }

    /**
     * 回主线程渲染弹幕。
     *
     * <p>downdanmuNew/readDanmakuCache 都在后台线程跑（网络与磁盘 IO），而 streamDanmaku 会直接
     * 操作 DanmakuView。原来直接调用会抛
     * {@code Only the original thread that created a view hierarchy can touch its views}，
     * 被上层的 catch 当成"弹幕获取失败"→ 弹提示 + 白回退一次 XML 下载——而弹幕其实已经拿到了。
     * 这是"一直弹窗显示切回旧版弹幕"的真正原因，与接口本身无关。
     *
     * <p>这里再包一层 try/catch：切到主线程后抛出的异常不再能被 downdanmuNew 的 catch 捕获，
     * 必须就地兜住，否则会冒到主线程导致崩溃。
     */
    private void streamDanmakuOnUi(int generation, long requestCid, List<DmSegMobileReply> segments) {
        if (!isCurrentDanmaku(generation, requestCid)) return;
        if (!danmakuManualLoadRequested && shouldSuppressDanmakuLoad(segments)) {
            runOnUiThread(() -> {
                if (!isCurrentDanmaku(generation, requestCid)) return;
                danmakuLoadSuppressed = true;
                MsgUtil.showMsg("弹幕超过 5000 条，已跳过自动加载；点弹幕按钮可加载");
            });
            return;
        }
        // 此方法由请求/缓存线程调用。摊平和稳定排序先做完，UI 只挂载现成台账。
        DanmakuFeedController preparedFeed = isDanmakuFeedMode()
                ? DanmakuFeedController.fromSegments(segments) : null;
        List<DmSegMobileReply> parserSegments = preparedFeed == null ? segments : null;
        runOnUiThread(() -> {
            if (!isCurrentDanmaku(generation, requestCid)) return;
            try {
                streamDanmaku(null, parserSegments, preparedFeed);
            } catch (Exception t) {
                //只吞 Exception：Error 上抛，避免把 OOM/StackOverflow 伪装成"弹幕渲染失败"
                Logu.e("新版弹幕", "渲染弹幕失败: " + t);
                //之前只写日志，用户侧完全无感；只提示一次，避免换P/换清晰度连续弹窗
                if (!danmakuRenderFailedTipShown) {
                    danmakuRenderFailedTipShown = true;
                    MsgUtil.showMsg("弹幕渲染失败，本视频可能无弹幕");
                }
            }
        });
    }

    /**
     * 这批弹幕是否该被「超大弹幕保护」拦下。
     *
     * <p>判据只有两条：开关打开 + 总条数超过阈值。条数按分段里的 elems 求和，
     * 与最终台账的条数一致（分段之间不重叠）。
     */
    private boolean shouldSuppressDanmakuLoad(List<DmSegMobileReply> segments) {
        if (!SharedPreferencesUtil.getBoolean("danmaku_auto_load_limit", false)) return false;
        if (segments == null) return false;
        int total = 0;
        for (DmSegMobileReply segment : segments) {
            if (segment == null || segment.elems == null) continue;
            total += segment.elems.size();
            if (total > DANMAKU_AUTO_LOAD_LIMIT) return true;
        }
        return false;
    }

    /**
     * 当前视频的弹幕缓存文件（含 cid 隔离）。取用时顺带清理其他视频的过期缓存。
     */
    private File getDanmakuCacheFile(long requestAid, long requestCid, int durationSec) {
        if (!isOnlineVideo || requestAid <= 0 || requestCid <= 0) return null;
        File dir = getCacheDir();
        cleanExpiredDanmakuCache(dir);
        //缓存键纳入时长（按分钟取整防抖）：修复前被 66 分钟截断的旧缓存文件
        //键与新时长对不上，自然失效重拉；旧文件由 TTL 清理回收
        int durationBucket = ((durationSec + 59) / 60) * 60;
        return new File(dir, "danmaku_pb_" + requestCid + "_" + durationBucket);
    }

    /**
     * 清理已超过 TTL 的弹幕缓存（含当前 cid 的过期文件，避免缓存无限堆积；
     * 内部缓存目录系统空间不足时本身也会回收，这里只做主动的过期清理）。
     */
    private void cleanExpiredDanmakuCache(File dir) {
        File[] files = dir.listFiles((d, name) -> name.startsWith("danmaku_pb_"));
        if (files == null) return;
        long now = System.currentTimeMillis();
        for (File f : files) {
            if (now - f.lastModified() > DANMAKU_CACHE_TTL_MS && f.delete())
                Logu.d("弹幕缓存", "清理过期缓存 " + f.getName());
        }
    }

    /**
     * 读缓存：格式为连续的 [4字节大端长度][protobuf bytes] 块。
     * 任何异常都按未命中处理，走重新下载路径，不影响弹幕装载。
     */
    private List<DmSegMobileReply> readDanmakuCache(File cacheFile) {
        if (!cacheFile.exists()) return null;
        if (System.currentTimeMillis() - cacheFile.lastModified() > DANMAKU_CACHE_TTL_MS) return null;
        DataInputStream in = null;
        try {
            in = new DataInputStream(new FileInputStream(cacheFile));
            List<DmSegMobileReply> segments = new ArrayList<>();
            while (true) {
                int len;
                try {
                    len = in.readInt();
                } catch (EOFException eof) {
                    break;
                }
                if (len <= 0 || len > 50 * 1024 * 1024) throw new IOException("损坏的分段长度 " + len);
                byte[] raw = new byte[len];
                in.readFully(raw);
                segments.add(ProtobufParser.parseDmSegMobileReply(raw));
            }
            return segments;
        } catch (Exception e) {
            Logu.e("弹幕缓存", "读取失败，将重新下载: " + e.getMessage());
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /**
     * 写缓存：先写临时文件再改名，保证不会留下被半截写入污染的缓存文件。
     */
    private void writeDanmakuCache(File cacheFile, List<byte[]> rawSegments) {
        if (rawSegments == null || rawSegments.isEmpty()) return;
        File tmp = new File(cacheFile.getParent(), cacheFile.getName() + ".tmp");
        DataOutputStream out = null;
        try {
            out = new DataOutputStream(new FileOutputStream(tmp));
            for (byte[] raw : rawSegments) {
                out.writeInt(raw.length);
                out.write(raw);
            }
            out.close();
            out = null;
            if (cacheFile.exists()) cacheFile.delete();
            if (!tmp.renameTo(cacheFile)) Logu.w("弹幕缓存", "缓存改名失败 " + tmp.getName());
        } catch (Exception e) {
            Logu.e("弹幕缓存", "写入失败: " + e.getMessage());
            tmp.delete();
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private BaseDanmakuParser createParser(String stream) {
        return createParser(stream, null);
    }

    private BaseDanmakuParser createParser(String stream, java.util.List<DmSegMobileReply> protobufSegments) {
        if (protobufSegments != null && !protobufSegments.isEmpty()) {
            BiliProtobufDanmakuParser parser = new BiliProtobufDanmakuParser();
            parser.sharedPreferences = SharedPreferencesUtil.getSharedPreferences();
            parser.setDanmakuSegments(protobufSegments);
            //空降弹幕醒目标识：关掉「空降弹幕」开关时置 null，弹幕按服务端原样渲染
            parser.timestampHighlighter = SharedPreferencesUtil.getBoolean("player_danmaku_airborne", true)
                    ? AIRBORNE_HIGHLIGHTER : null;
            return parser;
        }

        // 兼容性回退
        if (stream == null) {
            return new BaseDanmakuParser() {
                @Override
                protected Danmakus parse() {
                    return new Danmakus();
                }
            };
        }

        ILoader loader = DanmakuLoaderFactory.create(DanmakuLoaderFactory.TAG_BILI);

        assert loader != null;
        loader.load(stream);
        BaseDanmakuParser parser = new BiliDanmukuParser();
        parser.sharedPreferences = SharedPreferencesUtil.getSharedPreferences();
        IDataSource<?> dataSource = loader.getDataSource();
        parser.load(dataSource);
        return parser;
    }

    /** 位置驱动开关（实验室项）：关掉即回退"整包装载 + 时钟纠偏"的旧链路 */
    private static boolean isDanmakuFeedMode() {
        return SharedPreferencesUtil.getBoolean(KEY_DANMAKU_FEED_MODE, true);
    }

    /** 空解析器：位置驱动模式下弹幕由 {@link #feedDanmaku} 逐条投放，引擎里不预装任何条目 */
    private BaseDanmakuParser createEmptyParser() {
        return new BaseDanmakuParser() {
            @Override
            protected Danmakus parse() {
                return new Danmakus();
            }
        };
    }

    /**
     * 按播放位置投放弹幕（位置驱动模式的核心，挂在既有的 250ms 进度 tick 上）。
     *
     * <p>为什么这样就不会"整屏消失"：弹幕的可见性不再由引擎时钟决定，而是每次 tick 把
     * {@code (上次位置, 当前位置]} 区间内的弹幕投进去，{@code time} 一律设成"引擎时钟+1"。
     * 引擎时钟跑快跑慢都只影响飘动速度，不会出现"该出现的没出现"。
     *
     * <p>暂停/缓冲时进度 tick 本身不跑（见 startProgressTimer 的 isPlaying 判断），
     * 所以恢复后游标仍停在暂停前的位置，不会漏投也不会补投一大段。
     */
    private void feedDanmaku(long positionMs) {
        DanmakuFeedController feeder = danmakuFeeder;
        IDanmakuView view = mDanmakuView;
        if (!danmakuFeedMode || feeder == null || view == null || destroyed) return;
        if (!view.isPrepared()) return;
        //用户关掉弹幕时不投放，只把游标跟上：重新打开时从当前位置开始，
        //而不是把关闭期间攒下的几百条一次性倒出来
        if (!isDanmakuVisible) {
            feeder.reset(positionMs);
            danmakuFeedWarmup = true;
            return;
        }
        boolean warmup = danmakuFeedWarmup;
        danmakuFeedWarmup = false;
        java.util.List<DanmakuElem> batch = feeder.take(positionMs, warmup);
        if (batch.isEmpty()) return;
        long clock = safeDanmakuTime();
        if (clock < 0) clock = positionMs;
        //错峰投放：一批弹幕按各自的原始 progress 间隔排进引擎时间轴，而不是全部挤在
        //同一毫秒进场。正常 tick 窗口只有 250ms，错峰可忽略；tick 一旦被拖慢（线程调度、
        //getCurrentPosition 等原生锁、GC），窗口拉宽到数秒——没有错峰时这批会全部从右缘
        //同一瞬间涌出，就是反馈里"弹幕不是滚动过来，而是突然出现"的来源。warmup 补投
        //窗口最宽 8s（PREHEAT_MS），同理受益。
        long firstProgress = batch.get(0).progress;
        for (DanmakuElem e : batch) {
            //台账按 progress 升序，offset 理应非负；钳零防御乱序数据退回旧行为
            long offset = Math.max(0, e.progress - firstProgress);
            addDanmakuElem(view, e, clock + offset);
        }
        long spanMs = batch.get(batch.size() - 1).progress - firstProgress;
        if (batch.size() >= DANMAKU_FEED_BURST_LOG) {
            Logu.w("弹幕投放", (warmup ? "补投" : "投放") + "突发 " + batch.size()
                    + " 条、批内跨度 " + spanMs + "ms，已按原始间隔错峰");
        } else {
            Logu.v("弹幕投放", (warmup ? "补投 " : "投放 ") + batch.size()
                    + " 条 pos=" + positionMs + " 游标=" + feeder.cursor());
        }
    }

    /**
     * 把一条台账弹幕投进引擎。
     *
     * <p>{@code timeMs} 是"这条弹幕应该在引擎时间轴的哪个时刻进场"：常规投放为引擎当前时钟
     * （+错峰偏移），引擎只按 time 判断可见性，给一个恰好的时刻既不会跳帧也不会被判过期。
     */
    private void addDanmakuElem(IDanmakuView view, DanmakuElem e, long timeMs) {
        if (e == null || e.content == null || e.content.isEmpty()) return;
        int mode = e.mode;
        //高级弹幕(7)/代码弹幕(8)：DFM 没有对应的渲染实现，与旧链路一样直接丢弃
        if (mode == 7 || mode == 8) return;
        //「强制为滚动弹幕」：把顶部/底部弹幕也改成从右往左，语义与旧链路一致
        if (danmakuForceR2L) mode = 1;
        if (isBlockedDanmaku(e.content)) return;
        try {
            BaseDanmaku item = mContext.mDanmakuFactory.createDanmaku(mode, mContext);
            if (item == null) return;
            //倍速下的时长快照：DFM 的滚动 Duration 是**所有弹幕共享的一个对象**，
            //直接改 factor 会让在屏弹幕的位置当场跳变（加速瞬间整屏消失、减速时倒着退回去）。
            //每条弹幕投出时把当前时长拷一份，之后切倍速只影响新投的弹幕，新旧自然过渡。
            if (item.getDuration() > 0) item.setDuration(new Duration(item.getDuration()));
            item.time = timeMs + 1;

            String text = e.content;
            int color = e.color | 0xFF000000;
            int shadow = color <= Color.BLACK ? Color.WHITE : Color.BLACK;
            float sizeScale = 1f;
            //空降弹幕高亮：与整包装载时同一套钩子，开关关掉则按服务端原样渲染
            if (SharedPreferencesUtil.getBoolean("player_danmaku_airborne", true)
                    && AIRBORNE_HIGHLIGHTER.isTimestamp(text)) {
                color = AIRBORNE_HIGHLIGHTER.color();
                shadow = Color.BLACK;
                sizeScale = AIRBORNE_HIGHLIGHTER.sizeScale();
                String prefix = AIRBORNE_HIGHLIGHTER.prefix();
                if (prefix != null && !prefix.isEmpty()) text = prefix + text;
            }

            DanmakuUtils.fillText(item, text);
            item.textSize = e.fontsize * (mContext.getDisplayer().getDensity() - 0.6f) * sizeScale;
            item.textColor = color;
            item.textShadowColor = shadow;
            view.addDanmaku(item);
        } catch (Throwable t) {
            //单条失败只丢这一条：整批中断会让后面几十条一起消失
            Logu.e("弹幕投放", "单条投放失败: " + t);
        }
    }

    /**
     * 弹幕屏蔽匹配的文本归一化（2026-11-15 反馈：屏蔽「78」拦不住长串 78）：
     * NFKC 折叠全角/半角（７８→78）→ 剥变体选择符与键帽包裹符（7️⃣→7）→
     * 去所有空白（7 8→78）→ 转小写。关键词与弹幕两侧同规则，contains 语义不放宽。
     */
    private static String normalizeDanmakuText(String s) {
        if (s == null) return "";
        String n;
        try {
            n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC);
        } catch (Throwable t) {
            n = s;   //归一化失败按原文匹配，不影响播放
        }
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c == '\uFE0E' || c == '\uFE0F' || c == '\u20E3') continue;   //变体选择符/键帽包裹
            if (Character.isWhitespace(c) || c == '\u200B' || c == '\u00A0') continue;
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /** 读取并拆分+归一化屏蔽词；raw 缓存口径与旧 isBlockedDanmaku 相同 */
    private java.util.List<String> getBlockedWords() {
        String raw = blockedWordsCache;
        if (raw == null) {
            raw = SharedPreferencesUtil.getString("danmaku_blocked_words", "");
            blockedWordsCache = raw == null ? "" : raw;
            blockedWordsParsed = null;
        }
        if (raw.trim().isEmpty()) return java.util.Collections.emptyList();
        java.util.List<String> words = blockedWordsParsed;
        if (words == null) {
            words = new ArrayList<>();
            for (String w : raw.split("[,，、;；\\s]+")) {
                String nw = normalizeDanmakuText(w);
                if (!nw.isEmpty()) words.add(nw);
            }
            blockedWordsParsed = words;
        }
        return words;
    }

    /** 弹幕屏蔽词命中判定；每次调用读一次存档（与旧链路"每次装载读一次"的开销同量级）*/
    private boolean isBlockedDanmaku(String content) {
        if (content == null || content.isEmpty()) return false;
        java.util.List<String> words = getBlockedWords();
        if (words.isEmpty()) return false;
        String n = normalizeDanmakuText(content);
        for (int i = 0; i < words.size(); i++) {
            if (n.contains(words.get(i))) return true;
        }
        return false;
    }

    private void streamDanmaku(String danmakuFile) {
        streamDanmaku(danmakuFile, null, null);
    }

    private void streamDanmaku(String danmakuFile, List<DmSegMobileReply> protobufSegments,
                               DanmakuFeedController preparedFeed) {
        Logu.v("danmaku", "stream");
        int segCount = protobufSegments == null ? 0 : protobufSegments.size();
        int elemCount = preparedFeed == null ? 0 : preparedFeed.size();
        if (protobufSegments != null) {
            for (DmSegMobileReply seg : protobufSegments) {
                if (seg != null) elemCount += seg.elems.size();
            }
        }
        Logu.w("弹幕装载", "来源=" + (preparedFeed != null || protobufSegments != null ? "新版protobuf" : "旧版XML")
                + " 段数=" + segCount + " 条数=" + elemCount
                + " cid=" + cid + " 引擎就绪=" + (mDanmakuView != null && mDanmakuView.isPrepared()));
        //切P/换清晰度会先 release 并置空，再延迟重下弹幕；这里兜一次，
        //否则下面的 setCallback 直接 NPE，异常被上层 catch 吞掉后
        //用户看到的就是"弹幕静默消失"，既无提示也无重试入口
        if (mDanmakuView == null) {
            mDanmakuView = findViewById(R.id.sv_danmaku);
            if (mDanmakuView == null) {
                Logu.e("danmaku", "DanmakuView 不存在，跳过本次弹幕装载");
                if (!danmakuRenderFailedTipShown) {
                    danmakuRenderFailedTipShown = true;
                    MsgUtil.showMsg("弹幕加载失败，可退出重进重试");
                }
                return;
            }
        }
        //新一场弹幕：落点校正的止损状态归零（换视频/换P/换清晰度都走这里）
        landingCorrectionCount = 0;
        landingLastCorrectionDiff = 0;
        landingCorrectionDisabled = false;

        mContext = DanmakuContext.create();
        HashMap<Integer, Integer> maxLinesPair = new HashMap<>();
        //圆屏钳制 3 行：148px 弹幕带里塞 5 行太密，小屏上糊成一片（2026-11-27 圆表实测；
        //手表端成熟产品如腕上视频只做单行弹幕，这里取温和值 3）。仅圆屏生效，
        //用户设置值与设置页语义不变，手机/方屏路径照旧
        int maxlineRl = SharedPreferencesUtil.getInt("player_danmaku_maxline", 15);
        if (com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundLayoutEnabled(this))
            maxlineRl = Math.min(maxlineRl, 3);
        maxLinesPair.put(BaseDanmaku.TYPE_SCROLL_RL, maxlineRl);
        HashMap<Integer, Boolean> overlap = new HashMap<>();
        //allowoverlap 的 map 值传给 DFM 是"防重叠"语义（true=会撞的弹幕被拦）；
        //此前只有 LR/BOTTOM 在 map 里，主滚动弹幕（RL）完全不受该设置控制，这里补上
        overlap.put(BaseDanmaku.TYPE_SCROLL_RL, SharedPreferencesUtil.getBoolean("player_danmaku_allowoverlap", true));
        overlap.put(BaseDanmaku.TYPE_SCROLL_LR, SharedPreferencesUtil.getBoolean("player_danmaku_allowoverlap", true));
        overlap.put(BaseDanmaku.TYPE_FIX_BOTTOM, SharedPreferencesUtil.getBoolean("player_danmaku_allowoverlap", true));
        mContext.setDanmakuStyle(IDisplayer.DANMAKU_STYLE_STROKEN, 1)
                .setDuplicateMergingEnabled(SharedPreferencesUtil.getBoolean("player_danmaku_mergeduplicate", false))
                .setScrollSpeedFactor(SharedPreferencesUtil.getFloat("player_danmaku_speed", 1.0f))
                .setScaleTextSize(SharedPreferencesUtil.getFloat("player_danmaku_size", 0.7f))// 缩放值
                .setMaximumLines(maxLinesPair)
                .setDanmakuTransparency(SharedPreferencesUtil.getFloat("player_danmaku_transparency", 0.5f))
                .preventOverlapping(overlap);
        //同屏弹幕上限（2026-11-14 反馈：低性能设备弹幕滚动一卡一卡）：DFM 的数量过滤器在
        //同屏滚动弹幕满员后暂扣新弹幕（带防连丢豁免），直接砍低性能设备的每帧绘制量。
        //-1=引擎自动，0=不限制；解析失败回落 30。改完从下个视频生效（与其它弹幕设置同口径）
        int maxVisibleInScreen = SharedPreferencesUtil.getInt("player_danmaku_max_visible", 30);
        if (maxVisibleInScreen < -1) maxVisibleInScreen = -1;   //除 -1(自动)/0(不限) 外的负数无意义
        mContext.setMaximumVisibleSizeInScreen(maxVisibleInScreen);
        //记下当前因子：建context时已经按设置值设过一次，变速时要用它算新旧比例
        float initFactor = SharedPreferencesUtil.getFloat("player_danmaku_speed", 1.0f);
        danmakuFactor = initFactor > 0f ? initFactor : 1f;

        //位置驱动：protobuf 通道建立台账，DFM 只拿一个空解析器（不再把上万条灌进引擎）。
        //旧版 XML 通道没有 progress 维度上的现成结构，仍走原来的整包装载。
        danmakuFeedMode = preparedFeed != null;
        //强制滚动弹幕：旧链路在 BiliProtobufDanmakuParser 里改 mode，位置驱动在这里读同一份存档
        danmakuForceR2L = SharedPreferencesUtil.getBoolean("player_danmaku_forceR2L", false);
        if (danmakuFeedMode) {
            danmakuFeeder = preparedFeed;
            danmakuFeedWarmup = true;
            Logu.w("弹幕装载", "位置驱动：台账 " + danmakuFeeder.size() + " 条，引擎只做渲染");
        } else {
            danmakuFeeder = null;
        }

        BaseDanmakuParser mParser = danmakuFeedMode
                ? createEmptyParser()
                : createParser(danmakuFile, protobufSegments);

        IDanmakuView sessionView = mDanmakuView;
        DanmakuContext sessionContext = mContext;
        sessionView.setCallback(new DrawHandler.Callback() {
            @Override
            public void prepared() {
                if (destroyed || mDanmakuView != sessionView || mContext != sessionContext) return;
                Logu.v("danmaku", "prepared");
                //屏蔽词过滤必须在 seek/start 之前：prepared 回调里引擎还没开始渲染，
                //此时从 mParser 的集合里摘掉命中关键词的条目，高能条统计也随之排除
                filterBlockedDanmaku(mParser);
                // 过滤期间可能切换视频。迟到的回调不能接管新会话的视图。
                if (destroyed || mDanmakuView != sessionView || mContext != sessionContext) return;
                IDanmakuView danmakuView = sessionView;
                //弹幕下载通常慢于取流，onPrepared 里的 seek/start 会被 DanmakuView 直接丢弃（handler 未 prepared），
                //弹幕就会从 0 开始播。这里**无条件**按当前播放位置对齐一次：
                //只有 pendingDanmakuSeekMs 时补做是不够的——普通起播时它一直是 -1，
                //而 DFM 的零点此时才被 RESUME 定成"现在"，视频却已经播了 N 秒（整场固定偏后）
                //换清晰度/切听视频会重建播放器：此刻 video_now 还是旧实例的位置，不能再拿来当锚点
                long anchor = pendingDanmakuSeekMs >= 0 ? pendingDanmakuSeekMs
                        : (isPrepared ? video_now : 0);
                //引擎实际装载了多少条：0 条=数据层为空；>0 条而屏幕空白=渲染层停摆（看门狗负责捞）
                Logu.w("弹幕同步", "prepared 引擎条数=" + danmakuCount(mParser)
                        + " anchor=" + anchor + "ms 播放位置=" + video_now);
                if (danmakuFeedMode) {
                    //位置驱动：引擎时钟只负责"飘多快"，不再承担"何时出现"，所以这里不 seek。
                    //也不在这里定游标——此刻 video_now 可能是旧实例的位置（换清晰度/切听视频）甚至是 0，
                    //交给下一个 250ms tick 用真实播放位置初始化（见 DanmakuFeedController#take 的首调分支）
                    danmakuFeedWarmup = true;
                    Logu.w("弹幕投放", "prepared anchor=" + anchor + "ms 台账="
                            + (danmakuFeeder == null ? -1 : danmakuFeeder.size()) + " 等首个 tick 定游标");
                } else if (anchor > 0) {
                    Logu.w("弹幕跳转", "source=PREPARED pos=" + anchor + " 引擎条数=" + danmakuCount(mParser));
                    danmakuView.seekTo(anchor);
                    lastDanmakuSyncMs = System.currentTimeMillis();
                }
                pendingDanmakuSeekMs = -1;
                //高能进度条的密度统计放在这里：只有走到 prepared，弹幕集合才按正确视口解析完
                //（parse 依赖 DanmakuFactory 的 viewport，早于此时调用要么 NPE 要么算出错误速度）。
                //本回调就跑在 DFM 线程上，遍历弹幕集合不会与绘制线程互踩共享迭代器。
                if (danmakuFeedMode) loadHighEnergyData();
                else loadHighEnergyData(mParser);
                //prepare() 之后 handler 才 isPrepared，此前 onPrepared 里的 setSpeed 会被静默丢弃，
                //倍速播放时弹幕时钟就停在 1x——这里补一次。
                //位置驱动模式下时钟恒定 1.0，倍速由滚动时长因子体现（见 applyDanmakuScrollSpeed）
                if (danmakuFeedMode) {
                    danmakuView.setSpeed(1.0f);
                    applyDanmakuScrollSpeed(currentPlayerSpeed());
                } else {
                    danmakuView.setSpeed(currentPlayerSpeed());
                }
                Logu.d("倍速", "prepared 后同步弹幕倍速 " + currentPlayerSpeed() + "x");
                //弹幕通常晚于取流加载完：如果用户在这之前就按了暂停，上面的 seekTo 会顺带把
                //绘制线程拉起来（DFM 内部 SEEK_POS → RESUME），这里再压一次
                pauseDanmakuIfUserPaused();
                String msg = protobufSegments != null
                        ? "弹幕君准备完毕～(是新来的哦～)"
                        : "弹幕君准备完毕～(*≧ω≦)";
                runOnUiThread(() -> {
                    if (mDanmakuView == sessionView && mContext == sessionContext) addDanmaku(msg, Color.WHITE);
                });
            }

            @Override
            public void updateTimer(DanmakuTimer timer) {
                //这里**只读、绝不写**。两条红线：
                //1) 不要读 ijkPlayer.getCurrentPosition()：回调跑在 DFM 的同步/绘制线程上，
                //   而这个 JNI 调用会拿播放器原生锁，与 seek/release 并发时轻则时间轴被旧位置拽住，
                //   重则 DFM 线程彻底卡住，让主线程 release() 里的 join 永远等下去。
                //2) 不要在这里 timer.update(播放器位置) 强行改时间轴。DFM 的时钟是**墙钟驱动**的
                //   （DrawHandler.syncTimer 每帧按 SystemClock 推进 timer，基准是 mTimeBase），
                //   而 timer.update() 只改"当前值"、不改 base：下一帧 syncTimer 发现 timer 落后于墙钟，
                //   又按 mCordonTime 一帧一帧把时钟推回去。于是形成死循环——
                //   被拽回去（弹幕整体往右跳一下）→ 又被推回来（继续往左飘）→ 再拽……
                //   这正是"每隔几秒弹幕整体右跳一次"的根因，写时钟这条路必须整条删掉。
                //
                //真正的对齐只在**事件**上做：起播/prepared、用户跳转、隐藏后重新显示、卡顿恢复，
                //这些都由 seekDanmakuTo() 完成（它会顺手 rebase DFM 的 mTimeBase）。
            }

            @Override
            public void danmakuShown(BaseDanmaku danmaku) {
            }

            @Override
            public void drawingFinished() {
            }
        });
        mDanmakuView.enableDanmakuDrawingCache(true);
        mDanmakuView.prepare(mParser, mContext);
        // 官方点播可能已先出画。第三方源在自己的下载回调里启动。
        if (isPrepared && isOnlineVideo && !isLiveMode && !isThirdPartyPlayback && hasDanmaku) {
            startDanmakuEngine(Math.max(0, video_now));
        }

        //空降弹幕：登记点击回调。DFM 早就暴露了它，本应用此前从未注册过。
        //这里只记录命中弹幕里的时间点，真正的跳转由 tryAirborneDanmaku 在 control_layout 的
        //触摸链路里触发（原因见该方法注释：弹幕层被控制层盖住，收不到触摸事件）
        mDanmakuView.setOnDanmakuClickListener(new IDanmakuView.OnDanmakuClickListener() {
            @Override
            public void onDanmakuClick(BaseDanmaku latest) {
                danmakuHitTargetMs = (latest == null || latest.text == null)
                        ? -1 : DanmakuTimestampUtil.parseTimestampMs(latest.text.toString());
            }

            @Override
            public void onDanmakuClick(master.flame.danmaku.danmaku.model.IDanmakus danmakus) {
                //DFM 的触摸分发走的是单条重载（见 DanmakuTouchHelper.onTouchEvent），这里无需处理
            }
        });
    }

    /**
     * 空降弹幕：把触摸事件旁路喂给 DFM 的命中检测，点到含时间点的弹幕就跳过去。
     *
     * <p>为什么不用 DFM 官方推荐的 {@code setOnDanmakuClickListener} 直接收点击：
     * 本布局里 sv_danmaku 位于 control_layout 之下，触摸永远先落在 control_layout 上，
     * 弹幕层根本收不到点击事件。{@link DanmakuTouchHelper#onTouchEvent} 是 public 且
     * <b>恒返回 false（不消费事件）</b>，所以可以从现有的 control_layout 触摸链路里旁路调用它：
     * 既不影响原有手势，又能拿到弹幕自己的命中结果与现成的矩形命中算法。
     *
     * @return 是否命中了一条带时间点的弹幕（调用方应据此吞掉这次单击）
     */
    private boolean tryAirborneDanmaku(MotionEvent event) {
        if (event == null || mDanmakuView == null || isLiveMode) return false;
        if (!SharedPreferencesUtil.getBoolean("player_danmaku_airborne", true)) return false;

        danmakuHitTargetMs = -1;
        try {
            //坐标必须换算到弹幕层自己的坐标系：两者原点会因父容器/边距不同而错位
            int[] danmakuPos = new int[2];
            int[] controlPos = new int[2];
            //IDanmakuView 只是接口，屏幕坐标要经 View 取（实现类 DanmakuView 本身就是 View）
            ((View) mDanmakuView).getLocationOnScreen(danmakuPos);
            layout_control.getLocationOnScreen(controlPos);
            MotionEvent copy = MotionEvent.obtain(event);
            try {
                copy.offsetLocation(controlPos[0] - danmakuPos[0], controlPos[1] - danmakuPos[1]);
                DanmakuTouchHelper.instance(mDanmakuView).onTouchEvent(copy);
            } finally {
                //必须放在 finally：命中检测内部抛异常时这条分支也要回收，
                //否则每次异常都漏一个 MotionEvent（obtain 池空时要重新分配）
                copy.recycle();
            }
        } catch (Exception e) {
            //命中检测纯属增强能力，任何异常都不该影响播放。
            //这里只吞 Exception：Error（OOM/StackOverflow）应当继续上抛，吞掉只会掩盖真实故障
            Logu.e("danmaku-airborne", "弹幕命中检测失败：" + e);
            return false;
        }

        long target = danmakuHitTargetMs;
        danmakuHitTargetMs = -1;
        //点在空白处或弹幕里没有时间点时静默返回：随机点一下就弹提示会很吵
        if (target <= 0) return false;
        seekToPosition(target);
        MsgUtil.showMsg("已跳转到 " + StringUtil.toTime((int) (target / 1000)));
        return true;
    }

    /**
     * 弹幕屏蔽词（1.3.3 反馈：能不能加入弹幕屏蔽词）：设置里逗号/空白分隔的关键词，
     * 弹幕文本含任一关键词即整条摘除（两侧先经 normalizeDanmakuText 归一化，
     * 全角/键帽表情/夹空格都能命中）。只作用于批量装载的弹幕（prepared 回调里调用，
     * 此时引擎未开始渲染，从集合移除是安全的）；自己发送的弹幕不走这里。
     * 每次装载读一次存档，设置改完下个视频生效；过滤异常一律吞掉，不影响装载。
     */
    private void filterBlockedDanmaku(BaseDanmakuParser parser) {
        try {
            //批量装载以设置页最新值为准：置空缓存强制重读一次存档
            blockedWordsCache = null;
            java.util.List<String> words = getBlockedWords();
            if (words.isEmpty()) return;
            IDanmakus danmakus = parser.getDanmakus();
            java.util.List<BaseDanmaku> blocked = new ArrayList<>();
            IDanmakuIterator it = danmakus.iterator();
            while (it.hasNext()) {
                BaseDanmaku d = it.next();
                if (d == null || d.text == null) continue;
                String n = normalizeDanmakuText(d.text.toString());
                for (String w : words) {
                    if (n.contains(w)) {
                        blocked.add(d);
                        break;
                    }
                }
            }
            for (BaseDanmaku d : blocked) danmakus.removeItem(d);
            if (!blocked.isEmpty()) Logu.d("danmaku", "屏蔽词过滤 " + blocked.size() + " 条");
        } catch (Throwable t) {
            Logu.e("danmaku", "屏蔽词过滤失败: " + t);
        }
    }

    public void addDanmaku(String text, int color) {
        addDanmaku(text, color, 25, 1, 0);
    }

    public void addDanmaku(String text, int color, int textSize, int type, int backgroundColor) {
        IDanmakuView view = mDanmakuView;
        DanmakuContext context = mContext;
        if (text == null || view == null || context == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(() -> {
                if (view == mDanmakuView && context == mContext) {
                    addDanmaku(text, color, textSize, type, backgroundColor);
                }
            });
            return;
        }
        if (destroyed || ijkPlayer == null || !view.isPrepared()) return;
        BaseDanmaku danmaku = context.mDanmakuFactory.createDanmaku(type);
        if (danmaku == null) return;
        danmaku.text = text;
        danmaku.padding = 5;
        danmaku.priority = 1;
        danmaku.textColor = color;
        danmaku.backgroundColor = backgroundColor;
        danmaku.textSize = textSize * (context.getDisplayer().getDensity() - 0.6f);
        danmaku.isLive = isLiveMode;
        danmaku.time = view.getCurrentTime() + 100;
        view.addDanmaku(danmaku);
    }

    public void controlVideo() {
        //错误态下点播放＝重试。error 状态的实例上 resume 不会有任何反应，必须重新走载入链路
        if (isLiveMode) {
            if (isPlaying && !playerError) playerPause();
            else if (isPrepared || playerError || liveReconnectDeferred) {
                if (playerError && liveRouteAttempt != null) liveRouteAttempt.resetForManualRetry();
                reconnectLiveAfterBackground();
            }
            autohideReset();
            return;
        }
        if (refreshingSource) return;
        if (playerError || (!isPrepared && startup.canRetryEarly())) {
            startup.reset();
            if (canRefreshSource()) switchQuality(currentQuality, Reload.RETRY);
            else retryAfterPlayerError();
            autohideReset();
            return;
        }
        if (ijkPlayer == null || !isPrepared) return;
        if (isPlaying) {
            playerPause();
        } else {
            finishPausedRepaint();
            if (prematureIndexedStop() == null && video_all > 0 && video_now >= video_all - 250) {
                pendingPausedSeekMs = -1;
                if (interactionData != null && interactionData.edges != null &&
                    interactionData.edges.questions != null && !questionShown) {
                    if (!questionShown) {
                        submitNativeSeek(ijkPlayer, 0);
                        seekDanmakuTo(0L, "REPLAY");
                        Logu.v("播完重播");
                    }
                } else {
                    submitNativeSeek(ijkPlayer, 0);
                    seekDanmakuTo(0L, "REPLAY");
                    Logu.v("播完重播");
                }
            }
            playerResume(true);
        }
        autohideReset();
    }

    private boolean isNativeSingleFileCandidate() {
        return canRefreshSource() && !isImportedVideo && !isAudioOnlyMode && !IjkBackend.proxySingleFile()
                && dashAudio == null && indexedDash == null && thirdPartyHeaders.isEmpty();
    }

    private void bindLegacyUgcMirror() {
        legacyUgcMirror.bind(video_url, dashAudio == null && !IjkBackend.proxySingleFile() ? videoCandidates : null);
    }

    /** Old IJK reads single-file UGC directly; the newer proxy already tries its own mirrors. */
    private boolean tryLegacyUgcMirror() {
        if (isPrepared || isFinishing() || inBackground || IjkBackend.proxySingleFile()
                || !canRefreshSource() || isBangumi || epid != 0 || isAudioOnlyMode
                || dashAudio != null || !thirdPartyHeaders.isEmpty()) return false;
        String next = legacyUgcMirror.take(video_url);
        if (next == null) return false;
        video_url = next;
        Logu.w("ijk-err", "旧系统单文件起播失败，同码流备用地址重试一次");
        playerError = false;
        isPlaying = false;
        retirePlayer();
        loading_info.setVisibility(View.VISIBLE);
        anim_loading.start();
        loading_text0.setText("正在尝试备用线路");
        startInitialPlayer(danmakuContentGeneration);
        return true;
    }

    private void retryAfterPlayerError() {
        retryAfterPlayerError(isPrepared ? video_now : progress_history);
    }

    private void retryAfterPlayerError(long resumePosition) {
        playerError = false;
        syncPlaybackButtonVisibility();
        if (isPrepared && resumePosition > 5 && !isLiveMode) pendingProgressHint = "已恢复播放进度";
        isPrepared = false;
        isPlaying = false;
        retirePlayer();
        final long retirement = retirementGeneration;

        loading_info.setVisibility(View.VISIBLE);
        anim_loading.start();
        loading_text0.setText("重新载入");
        runAfterPlayerReleased(() -> {
            if (destroyed || isFinishing() || retirement != retirementGeneration || ijkPlayer != null) return;
            ijkPlayer = IjkBackend.createPlayer();
            progress_history = resumePosition;
            setDisplay();
        });
    }

    @SuppressLint("SetTextI18n")
    public void changeVolume(Boolean add_or_cut) {
        MediaStreamVolume result = MediaStreamVolume.step(this, add_or_cut ? 1 : -1);
        if (result == null) return;
        // Only a confirmed adjustment takes over from mute-on-start's pending restore.
        savedMediaVolumeForMute = -1;
        MediaVolumeRestorer.clear();
        int show = (int) (result.level / (float) result.max * 100);
        flashCenterText("音量：" + show + "%");
        autohideReset();
    }

/** 退出播放页时还原静音起播前的系统媒体音量；用户中途主动调过音量则不还原 */
    private void restoreMutedMediaVolume() {
        if (savedMediaVolumeForMute < 0) return;
        int target = savedMediaVolumeForMute;
        savedMediaVolumeForMute = -1;
        try {
            if (audioManager != null)
                audioManager.setStreamVolume(STREAM_MUSIC, target, 0);
        } catch (Throwable t) {
            Logu.e("volume", "还原静音前媒体音量失败：" + t);
        }
        //正常路径已还原：清掉落盘的兜底记录，避免下次冷启动再还原一次（此时用户可能已手动调过音量）
        MediaVolumeRestorer.clear();
    }

    private final Runnable hideVolume = this::hideCenterText;

    /** 屏幕中间闪一条提示（复用音量提示那个 TextView，3 秒后自动消失） */
    private void flashCenterText(String text) {
        flashCenterText(text, 3000);
    }

    /** 同上，可指定停留时长：长按加速这类"按住期间一直有用"的提示不需要挂 3 秒（用户反馈 2026-11-08） */
    private void flashCenterText(String text, long durationMs) {
        if (text_volume == null) return;
        text_volume.removeCallbacks(hideVolume);
        text_volume.animate().cancel();
        text_volume.setText(text);
        text_volume.setVisibility(View.VISIBLE);
        int fade = DesignTokens.duration(DesignTokens.DURATION_STATE_MS);
        if (fade > 0) {
            text_volume.setAlpha(0f);
            text_volume.animate().alpha(1f).setDuration(fade).start();
        } else {
            text_volume.setAlpha(1f);
        }
        text_volume.postDelayed(hideVolume, durationMs);
    }

    /** 中间提示淡出，避免长按加速/双击快进结束时文字硬切消失 */
    private void hideCenterText() {
        if (text_volume == null) return;
        text_volume.animate().cancel();
        int fade = DesignTokens.duration(DesignTokens.DURATION_EXIT_MS);
        if (fade <= 0) {
            text_volume.setAlpha(1f);
            text_volume.setVisibility(View.GONE);
            return;
        }
        text_volume.animate().alpha(0f).setDuration(fade).withEndAction(() -> {
            if (text_volume != null) {
                text_volume.setVisibility(View.GONE);
                text_volume.setAlpha(1f);
            }
        }).start();
    }

    // ---------------------------------------------------------------- 无极调音（软件增益）

    /**
     * 把 0~1 的软件增益应用到当前播放器。
     *
     * <p>ijk 的 {@code setVolume} 是采样级线性乘算（原生方法在 libijkplayer.so 里），
     * 所以能做到 1% 一档、和系统音量档位无关——手表上系统音量常常只有 3~15 档，靠它调不出 35% 这种值。
     * 上限卡在 1.0：超过 1.0 会削波失真，不做"增益放大"。
     *
     * <p>换清晰度/换P/切听视频模式都会重建播放器实例，所以 onPrepared 里要重新调一次。
     */
    private void applyVolumeGain() {
        if (ijkPlayer != null && ijkPlayer != pausedRepaintPlayer
                && ijkPlayer != mutedAfterRepaintPauseFailure && ijkPlayer != mutedAfterSurfaceRenderTail) {
            try {
                ijkPlayer.setVolume(volumeGain, volumeGain);
            } catch (Throwable t) {
                Logu.e("volume", "应用软件音量失败：" + t);
            }
        }
        if (text_newvolume != null) text_newvolume.setText(Math.round(volumeGain * 100) + "%");
    }

    private void persistVolumeGain() {
        SharedPreferencesUtil.putFloat("player_volume_gain", volumeGain * 100f);
    }

    /** 长按底部音量按钮打开无极调音；4 秒无操作自动收起并落盘 */
    private void showVolumePanel() {
        if (layout_volume == null) return;
        if (layout_speed != null) hidePlayerPanel(layout_speed);
        if (seekbar_volume != null) seekbar_volume.setProgress(Math.round(volumeGain * 100));
        if (text_newvolume != null) text_newvolume.setText(Math.round(volumeGain * 100) + "%");
        showPlayerPanel(layout_volume);
        layout_volume.removeCallbacks(hideVolumePanel);
        layout_volume.postDelayed(hideVolumePanel, 4000);
        autohideReset();
        //调音时自动暂停（1.4.5）：一边听声音一边拖滑条，很难判断调得准不准；
        //开关在「内置播放器设置」里，默认开。已暂停就不要再调一次，避免覆盖 userPaused 语义
        if (isPlaying
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_VOLUME_PAUSE_VIDEO, true)) {
            //记录「是调音面板导致的暂停」，关闭面板时才恢复；用户手动暂停的不会被误恢复
            pausedByVolumePanel = true;
            playerPause();
        }
    }

    /** 直接输入音量数值（1.4.5：「无极调音支持输入数值微调」） */
    private void showVolumeInputDialog() {
        if (isFinishing() || isDestroyed()) return;
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHint("0 ~ 100");
        input.setText(String.valueOf(Math.round(volumeGain * 100)));
        new AdaptiveDialog.Builder(this)
                .setTitle("输入音量")
                .setMessage("软件增益，0 为静音、100 为原始音量。")
                .setView(input)
                .setPositiveButton("确定", (dialog, which) -> {
                    try {
                        int percent = Integer.parseInt(input.getText().toString().trim());
                        volumeGain = Math.max(0, Math.min(100, percent)) / 100f;
                        applyVolumeGain();
                        persistVolumeGain();
                    } catch (Exception e) {
                        MsgUtil.showMsg("请输入 0～100 的数字");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private final Runnable hideVolumePanel = () -> {
        hidePlayerPanel(layout_volume);
        persistVolumeGain();
        //调音结束恢复播放：只恢复由调音面板自己暂停的那一次，不碰用户主动暂停
        if (pausedByVolumePanel) {
            pausedByVolumePanel = false;
            if (!isFinishing() && !isDestroyed()) playerResume();
        }
    };

    // ---------------------------------------------------------------- ±N 秒快进/快退

    /** 快进快退秒数：与「双击快进快退」共用同一个设置项，配成 0/负数时回落到 10 秒 */
    private int seekStepSeconds() {
        int step = SharedPreferencesUtil.getInt("player_doubletap_seek_seconds", 10);
        return step > 0 ? step : 10;
    }

    /**
     * ±N 秒按钮的文案与显隐。
     *
     * <p>按钮已从底部那一行挪到左侧纵列（和倍速同一列）：底部一排按钮在小屏上放不下，
     * ±N 秒这种文字按钮会被压成竖排、只露半个字。显隐由「显示快进快退按钮」控制，
     * 直播（没有可 seek 的时间轴）与听视频模式一律不显示。
     */
    private void updateSeekButtons() {
        boolean show = !isLiveMode && !isAudioOnlyMode
                && SharedPreferencesUtil.getBoolean("player_seek_buttons", true);
        int seekStep = seekStepSeconds();
        if (button_seek_back != null) {
            button_seek_back.setText("-" + seekStep + "s");
            button_seek_back.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (button_seek_forward != null) {
            button_seek_forward.setText("+" + seekStep + "s");
            button_seek_forward.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        //显隐一变列高就变，重新夹一次（post 到下一帧，等布局稳定）
        if (left_control != null) left_control.post(this::clampSeekColumnHeight);
    }

    // ---------------------------------------------------------------- 左侧纵列的小屏保护

    /**
     * 左侧纵列（±N 秒 + 倍速）在小屏上的高度夹取。
     *
     * <p>布局里已经用 below="top" + above="text_progress" 把整列夹在顶栏和进度文字之间；
     * 但控制区再矮一档时（点读笔/手表 240×180 这一级），三行内容照样会顶出可用区间，
     * 顶出去的那截就是压住进度条、拖进度时误触的元凶。这里按实际可用高度把两个秒数
     * 按钮一起压矮（下限 22dp），保证整列始终落在进度文字上方。
     *
     * <p>每次都会按各自基准重新算（新版 28dp、矮屏 24dp；旧版维持 1.3.9 的 34dp），
     * 反复调用（旋转 / 显隐切换 / 重新布局）不会越压越小。
     */
    private void clampSeekColumnHeight() {
        if (buttonLayer != null) return;
        //锚点：新版是底栏文字条容器 bottom_text_bar；旧版（1.3.9 布局）没有它，
        //回退到进度文字自身——1.3.9 的 clamp 正是以 text_progress.getTop() 为锚点。
        View anchor = bottom_text_bar != null ? bottom_text_bar : text_progress;
        if (left_control == null || layout_top == null || anchor == null) return;
        if (left_control.getVisibility() != View.VISIBLE) return;

        int available = anchor.getTop() - layout_top.getBottom();
        if (available <= 0) {   //还没完成布局
            //顶栏被异常撑高时这里恒为负、左右控件列会被压成 0 高（1.3.0 就是这么整列消失的）。
            //布局已完成（进度文字已有 top）却仍不够高度时留一条日志，下次一眼能定位
            if (layout_top.getHeight() > ToolsUtil.dp2px(80f) && anchor.getTop() > 0)
                Logu.w("player_ui", "顶栏高度异常 " + layout_top.getHeight() + "px，控件列可用高度 " + available + "px");
            return;
        }
        int budget = available - ToolsUtil.dp2px(4f);

        //旧版控制层沿用 1.3.9 的口径：±秒按钮 34dp 基准、只压这两颗，倍速是 wrap_content 单独估高。
        //不能只把锚点回退：1.4 的 28/24dp 基准会把旧布局 XML 的 34dp 按钮悄悄改小。
        if (legacy_control_layout) {
            int legacyDefaultHeight = ToolsUtil.dp2px(34f);
            boolean legacySpeedVisible = text_speed != null && text_speed.getVisibility() == View.VISIBLE;
            int speedHeight = legacySpeedVisible
                    ? Math.max(text_speed.getHeight(), ToolsUtil.dp2px(24f)) : 0;
            int legacyButtonHeight = legacyDefaultHeight;
            if (legacyDefaultHeight * 2 + speedHeight > budget) {
                legacyButtonHeight = Math.max(ToolsUtil.dp2px(22f), (budget - speedHeight) / 2);
            }
            applySeekButtonHeight(button_seek_back, legacyButtonHeight, legacyDefaultHeight);
            applySeekButtonHeight(button_seek_forward, legacyButtonHeight, legacyDefaultHeight);
            return;
        }

        //横屏矮屏再压一档：默认 24dp、下限 16dp，保证三行在 60dp 内放得下
        boolean compact = isCompactLandscapeScreen();
        int defaultHeight = ToolsUtil.dp2px(compact ? 24f : 28f);
        boolean speedVisible = text_speed != null && text_speed.getVisibility() == View.VISIBLE;
        int rows = speedVisible ? 3 : 2;
        int spacing = ToolsUtil.dp2px(6f);

        int buttonHeight = defaultHeight;
        if (defaultHeight * rows + spacing > budget) {
            buttonHeight = Math.max(ToolsUtil.dp2px(compact ? 16f : 20f), (budget - spacing) / rows);
        }
        //三颗按钮必须同一高度：倍速原先固定 30dp，而 ±秒 会被夹到 34/22dp，加载态最明显
        applySeekButtonHeight(button_seek_back, buttonHeight, defaultHeight);
        applySeekButtonHeight(text_speed, buttonHeight, defaultHeight);
        applySeekButtonHeight(button_seek_forward, buttonHeight, defaultHeight);
        //右侧三键跟左列同尺寸：原来右侧固定 32dp，放大界面后左边被夹到 20dp、
        //右边仍是 32dp，同一条屏上一边大一边小（1.4.3 反馈截图）。
        //但右列锚的是 bottom_control、比左列（above bottom_text_bar）多出一条文字条的高度，
        //不能直接照抄左列的夹取结果：矮屏上左列被压到 16~20dp 时，右列明明放得下 32dp 也被
        //一起压小（1.4.6 用户反馈“侧边按钮特别小，1.4.3 还能调缩放救回来”）。
        //这里先按右列自己的可用高度算上限：左列被夹小后，右列尽量保到 1.4.3 的 32dp；
        //两列都放得下时仍取左列尺寸，保持 1.4.4 的左右一致。
        int rightSize = buttonHeight;
        if (right_control != null && bottom_control != null) {
            int rightAvailable = (compactSquareChromeEnabled ? anchor : bottom_control).getTop()
                    - layout_top.getBottom();
            if (compactSquareChromeEnabled) {
                View menu = findViewById(R.id.menu_btn);
                if (menu != null && menu.getParent() instanceof LinearLayout) {
                    LinearLayout rowsView = (LinearLayout) menu.getParent();
                    int count = 0, margins = 0;
                    for (int i = 0; i < rowsView.getChildCount(); i++) {
                        View child = rowsView.getChildAt(i);
                        if (child.getVisibility() == View.GONE) continue;
                        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
                        count++;
                        margins += lp.topMargin + lp.bottomMargin;
                    }
                    int preferred = buttonHeight < ToolsUtil.dp2px(28f)
                            ? ToolsUtil.dp2px(32f) : buttonHeight;
                    rightSize = SquareWatchButtonPosition.fitRows(rightAvailable, preferred, count, margins);
                }
            } else if (rightAvailable > 0) {
                int rightBudget = rightAvailable - ToolsUtil.dp2px(4f);
                //右列三键 + 两段 4dp 间距；和左列一样留 16dp 下限
                int rightMax = Math.max(ToolsUtil.dp2px(16f),
                        (rightBudget - ToolsUtil.dp2px(8f)) / 3);
                int preferred = buttonHeight < ToolsUtil.dp2px(28f)
                        ? Math.max(buttonHeight, ToolsUtil.dp2px(32f))
                        : buttonHeight;
                rightSize = Math.min(preferred, rightMax);
            }
        }
        applyRightColumnSize(rightSize);
        alignSideColumns();
        Logu.d("player_ui", "侧列按钮：左=" + buttonHeight + "px 右=" + rightSize
                + "px，可用高度 左=" + available + "px 右="
                + (bottom_control != null ? (bottom_control.getTop() - layout_top.getBottom()) : -1)
                + "px，紧凑=" + compact);
    }

    /**
     * 方屏/手机：左右两列按中心对齐。
     *
     * <p>左列锚在 {@code bottom_text_bar} 上、右列锚在 {@code bottom_control} 上，
     * 而文字条本身就在底栏上方，两个可用区间的中心天然差了半个文字条高度；
     * 两侧按钮等高后就会呈现"左边整体偏上、右边整体偏下"。
     * 这里按两列实测中心把右列整体平移过去（圆屏/旧版各有自己的摆法，不动）。
     */
    private void alignSideColumns() {
        if (buttonLayer != null || screen_round || legacy_control_layout || compactSquareChromeEnabled) return;
        if (left_control == null || right_control == null) return;
        right_control.post(() -> {
            if (buttonLayer != null || compactSquareChromeEnabled || left_control == null || right_control == null) return;
            int leftHeight = left_control.getHeight();
            int rightHeight = right_control.getHeight();
            if (leftHeight <= 0 || rightHeight <= 0) return;
            //左列 getY 含已有位移；右列用 getTop 做基准，反复调用不会越挪越远
            float targetCenter = left_control.getY() + leftHeight / 2f;
            float rightCenter = right_control.getTop() + rightHeight / 2f;
            final float normalOffset = targetCenter - rightCenter;
            right_control.setTranslationY(normalOffset);
            adjustSquareWatchSideButtonPosition(normalOffset);
        });
    }

    /** 只补偿新版方表右侧三键的纵坐标，不移动「更多」弹层或改变命中区域的尺寸。 */
    private void adjustSquareWatchSideButtonPosition(float columnOffset) {
        View menuButton = findViewById(R.id.menu_btn);
        if (menuButton == null || !(menuButton.getParent() instanceof View)) return;
        View buttons = (View) menuButton.getParent();
        if (buttons.getParent() != right_control) return;

        float offset = 0f;
        if (!qookie_layout && !com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundScreen(this)
                && layout_top != null && bottom_control != null && buttons.getHeight() > 0) {
            // getRealMetrics 的屏幕尺寸不随播放器布局或多窗口调整；
            // 以小方形物理屏为限，不把手机的窄窗口当成方表。
            DisplayMetrics real = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(real);
            if (SquareWatchButtonPosition.isSmallSquare(real.widthPixels, real.heightPixels, real.density)) {
                float buttonsTop = right_control.getTop() + columnOffset + buttons.getTop();
                int gap = ToolsUtil.dp2px(2f);
                offset = SquareWatchButtonPosition.offset(
                        buttonsTop, buttonsTop + buttons.getHeight(),
                        layout_top.getBottom() + gap, bottom_control.getTop() - gap,
                        ToolsUtil.dp2px(4f));
            }
        }
        // 基于布局坐标重算，不累计上次对内部按钮列的 translationY。
        if (buttons.getTranslationY() != offset) buttons.setTranslationY(offset);
    }

    /**
     * 按背景圆角裁剪内容。{@code View#setClipToOutline} 是 API 21 才有的方法，
     * 而圆屏分支在 Android 4.4 手表（MiKidsWatch，crash 上报 2026-11-29 / id 19487）上也会走到：
     * 直接调用会抛 {@code NoSuchMethodError: HorizontalScrollView.setClipToOutline}，
     * 整个 onCreate 被带崩。API 19/20 上不裁圆角即可，功能不受影响。
     */
    private static void clipToOutlineIfSupported(View view) {
        if (view == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            view.setClipToOutline(true);
        }
    }

    /**
     * 方屏/手机：把右侧「弹幕 / 旋转 / 更多」三键同步成左侧当前尺寸。
     *
     * <p>左侧纵列会被 {@link #clampSeekColumnHeight()} 按可用高度夹小，右侧原先一直是
     * XML 的 32dp；界面放大后两者的差距会非常明显。圆屏分支自己定 26/32dp，
     * 旧版布局是 28dp 方键，都不走这里。
     */
    private void applyRightColumnSize(int sizePx) {
        if (screen_round || legacy_control_layout || sizePx <= 0) return;
        if (seekColumnButtonSizePx == sizePx) return;
        seekColumnButtonSizePx = sizePx;
        int[] ids = {R.id.danmaku_btn, R.id.rotate_btn, R.id.menu_btn};
        for (int id : ids) {
            View btn = findViewById(id);
            if (btn == null) continue;
            ViewGroup.LayoutParams lp = btn.getLayoutParams();
            if (lp == null) continue;
            if (lp.width != sizePx || lp.height != sizePx) {
                lp.width = sizePx;
                lp.height = sizePx;
                btn.setLayoutParams(lp);
            }
            //按钮变小后 7dp 内衬会把图标挤没，按比例收到 22%
            int pad = Math.max(ToolsUtil.dp2px(2f), Math.round(sizePx * 0.22f));
            if (btn.getPaddingLeft() != pad || btn.getPaddingTop() != pad
                    || btn.getPaddingRight() != pad || btn.getPaddingBottom() != pad) {
                btn.setPadding(pad, pad, pad, pad);
            }
        }
    }

    private void applySeekButtonHeight(TextView button, int height, int defaultHeight) {
        if (button == null) return;
        ViewGroup.LayoutParams params = button.getLayoutParams();
        if (params == null) return;
        //新版三颗都是圆钮：oval 背景只有落在正方形上才是圆。这里必须同时压宽，
        //否则「界面大小」放大、可用高度变紧后，32dp 宽会一路配着 20dp 高变成椭圆
        //（1.4.3 反馈截图）。旧版 1.3.9 是 wrap_content × 34dp 的文字胶囊，不能套用。
        int width = legacy_control_layout ? params.width : height;
        if (params.height == height && params.width == width) return;
        params.height = height;
        params.width = width;
        button.setLayoutParams(params);
        if (legacy_control_layout) {
            button.setTextSize(height < defaultHeight ? 11f : 12f);
            return;
        }
        //圆变小后文字按高度同比缩：20dp 圆里 11sp 的 "x 1.0" 会折成两行、
        //"-10s" 会被裁掉；8sp 起还能完整显示
        float density = getResources().getDisplayMetrics().density;
        float textSize = Math.min(12f, Math.max(8f, height / density * 0.42f));
        button.setTextSize(textSize);
        button.setIncludeFontPadding(false);
        //单个词放不下时 Android 会按字符硬折行（"+10s" 就变成 "+10"/"s" 两行，
        //截图里像多冒出一个按钮）；锁单行，宁可轻微裁边也不折行
        button.setSingleLine(true);
    }

    /** direction：1 快进、-1 快退；走 seekToPosition，弹幕零点会跟着对齐 */
    private void seekBySeconds(int direction) {
        if (ijkPlayer == null || !isPrepared || isLiveMode) return;
        int step = seekStepSeconds();
        long target = video_now + (long) direction * step * 1000L;
        if (target < 0) target = 0;
        long duration = video_all > 0 ? video_all : ijkPlayer.getDuration();
        if (duration > 0 && target > duration) target = duration;
        seekToPosition(target);
        flashCenterText((direction > 0 ? "快进 " : "快退 ") + step + " 秒");
        autohideReset();
    }

    /**
     * 是否使用 TextureView 显示画面。
     *
     * <p>软件旋屏靠旋转根布局实现，SurfaceView 是独立图层、不跟 View 一起转，
     * 所以只要开了「播放器旋屏兼容方案」就强制走 TextureView——不再要求用户
     * 自己去「设置 → 播放器 → 显示方式」手动切换（2026-11-27 反馈）。
     *
     * <p>三处使用必须同口径：创建视图、setDisplay 取 Surface、软件旋屏设变换。
     * 只要有一处不一致，就会出现"视图是 TextureView 但播放器往 SurfaceView 上画"的黑屏。
     */
    private boolean useTextureView() {
        return !legacyStartupSurfaceFallback
                && (SharedPreferencesUtil.getBoolean("player_display", Build.VERSION.SDK_INT < 26)
                || SharedPreferencesUtil.getBoolean("dev_player_rotate_software", false));
    }

    /**
     * 软件旋屏，给某些特殊设备用的。
     * 终端屎山又增高啦
     */
    private void softwareRotate() {
        DisplayMetrics displayMetrics = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(displayMetrics);
        screen_width = screen_landscape ? displayMetrics.heightPixels : displayMetrics.widthPixels;
        screen_height = screen_landscape ? displayMetrics.widthPixels : displayMetrics.heightPixels;

        ViewGroup root_layout = findViewById(R.id.root_layout);
        ViewGroup.LayoutParams params = root_layout.getLayoutParams();
        params.width = screen_width;
        params.height = screen_height;

        if (isPrepared && !destroyed)
            runOnUiThread(() -> {
                applyButtonProfile();
                root_layout.setLayoutParams(params);
                root_layout.setPivotX(0);
                root_layout.setPivotY(0);
                root_layout.setX(screen_landscape ? screen_height : 0);
                root_layout.setRotation(screen_landscape ? 90 : 0);
                if (useTextureView()) {
                    if (textureView != null) {
                        Matrix matrix = new Matrix();
                        textureView.getTransform(matrix);
                        matrix.postRotate(0);
                        textureView.setTransform(matrix);
                    }
                } else {
                    MsgUtil.showMsg("请切换为TextureView才能支持软件旋屏！");
                }
            });
        changeVideoSize();
    }

    private void videoMoveBy(float dx, float dy) {
        // videoArea 由父布局居中，平移量以实际布局中心为基准，旋转后也无需换算屏幕坐标。
        float x = PlayerViewportPolicy.clampOffset(layout_video.getTranslationX() + dx,
                layout_video.getWidth(), layout_video.getScaleX());
        float y = PlayerViewportPolicy.clampOffset(layout_video.getTranslationY() + dy,
                layout_video.getHeight(), layout_video.getScaleY());
        if (layout_video.getTranslationX() != x) layout_video.setTranslationX(x);
        if (layout_video.getTranslationY() != y) layout_video.setTranslationY(y);
    }

    private void playerPause() {
        playerPause(true);
    }

    /** 刚 onPrepared 尚未 start 时只同步暂停状态，不向 native 发送 pause。 */
    private void playerPause(boolean pauseNative) {
        hideBatteryAudioOffer();
        finishPausedRepaint();
        isPlaying = false;
        userPaused = true;
        if (isLiveMode) closeLiveDanmaku();
        midstreamWatchdog.resetObservation();
        firstFrameLoading.finish();
        clearBuffering();
        //用户主动暂停后，缓冲期的"待恢复"标记作废，避免缓冲结束时把弹幕又拉起来
        danmakuPausedByBuffering = false;
        if (ijkPlayer != null && isPrepared) {
            if (pauseNative) ijkPlayer.pause();
            if (hasDanmaku && mDanmakuView != null) {
                Logu.w("弹幕控制", "pause(用户暂停) 弹幕时钟=" + safeDanmakuTime());
                mDanmakuView.pause();
            }
        }
        if (btn_control != null) {
            btn_control.setImageResource(playIconRes(false));
            if (isLiveMode) btn_control.setVisibility(View.VISIBLE);
        }
        //qookie 播放键必须随播放态即时切换：此前只靠进度 tick 的 syncQookieProgress
        //同步，而暂停后进度不再变化 → setPlaying(false) 永不触发 → 图标卡在旧状态。
        //与旧版按钮同一入口同步，暂停时显示三角播放键。
        if (qookieHud != null) qookieHud.setPlaying(false);
        if (hasMediaSession()) {
            updateMediaSessionPlaybackState();
        }
    }

    private DashReadFailure recoverableDash() {
        return isPrepared && !playerError && !refreshingSource && !isAudioOnlyMode
                && !castStarted && !seekGuard.isSeeking() ? dashDemand() : null;
    }

    private void playerResume() {
        playerResume(false);
    }

    private void playerResume(boolean explicitPlay) {
        if (isLiveMode) {
            if (!isPlaying && (isPrepared || playerError || liveReconnectDeferred)) {
                if (playerError && liveRouteAttempt != null) liveRouteAttempt.resetForManualRetry();
                reconnectLiveAfterBackground();
            }
            return;
        }
        finishPausedRepaint();
        // A gapless premature native end leaves a drained demuxer, not a failed Range.
        // Rebuild the same stream on explicit play only. A newer paused seek takes priority.
        DashReadFailure premature = prematureIndexedStop();
        if (premature != null) {
            if (!explicitPlay || destroyed || isFinishing() || !isPrepared || !userPaused || finishWatching
                    || playerError || refreshingSource || isAudioOnlyMode || castStarted) return;
            IndexedDashSeekQueue q = indexedDashSeekQueue;
            if (q != null && (indexedDashSeekPlayer != ijkPlayer || q.isAwaitingNative())) return;
            if (seekGuard.isSeeking() && pendingPausedSeekMs < 0 && foregroundRepaintResumePosition < 0) return;
            long target = premature.prematureResumeTarget(pendingPausedSeekMs, foregroundRepaintResumePosition);
            if (target >= 0) retryAfterPlayerError(target);
            return;
        }
        // Seeking the drained single-file demuxer can leave its failed input
        // open without another Range. Reopen the same source once on resume,
        // after retiring its proxy and native owner via the normal retry path.
        DashReadFailure failed = userPaused && !finishWatching ? recoverableDash() : null;
        int recovery = failed == null ? -1 : failed.resumeTarget(video_now, video_all, videoDurationMs,
                pendingPausedSeekMs, foregroundRepaintResumePosition);
        if (recovery >= 0) {
            if (indexedDashCore == null) {
                retryAfterPlayerError(recovery);
                return;
            }
            if (destroyed || ijkPlayer == null) return;
            IndexedDashSeekQueue queue = indexedDashSeekQueue;
            try {
                if (queue == null) submitNativeSeek(ijkPlayer, recovery);
                else if (indexedDashSeekPlayer != ijkPlayer || !queue.submitRecovery(recovery, failed::reset)) {
                    return; // Still paused. An outstanding explicit seek owns the queue.
                }
            } catch (RuntimeException rejected) {
                failed.seekRejected(recovery);
                return;
            }
        }
        isPlaying = true;
        userPaused = false;
        //用户恢复播放：缓冲标记由新的 BUFFERING_START 重新置位
        danmakuPausedByBuffering = false;
        if (ijkPlayer != null && isPrepared) {
            //暂停期间的跳转可能只在暂停态"记了个位置"：start() 之前补发一次，
            //保证恢复后画面从用户拖动的位置继续，而不是回到暂停前的位置
            long resumePosition = pendingPausedSeekMs >= 0 ? pendingPausedSeekMs : foregroundRepaintResumePosition;
            if (resumePosition >= 0) {
                try {
                    submitNativeSeek(ijkPlayer, resumePosition);
                } catch (Throwable ignored) {
                }
            }
            pendingPausedSeekMs = -1;
            foregroundRepaintResumePosition = -1;
            if (mutedAfterRepaintPauseFailure == ijkPlayer || mutedAfterSurfaceRenderTail == ijkPlayer) {
                mutedAfterRepaintPauseFailure = null;
                mutedAfterSurfaceRenderTail = null;
                applyVolumeGain();
            }
            ijkPlayer.start();
            if (!inBackground && checkTextureOnPlay) {
                checkTextureOnPlay = false;
                if (!surfaceNeedsRebind) watchTextureResume(false);
            }
            if (hasDanmaku && mDanmakuView != null) {
                Logu.w("弹幕控制", "resume(用户继续) 弹幕时钟=" + safeDanmakuTime());
                mDanmakuView.resume();
            }
        }
        if (btn_control != null)
            btn_control.setImageResource(playIconRes(true));
        //qookie 播放键随播放态即时切换（与旧版按钮同入口）
        if (qookieHud != null) qookieHud.setPlaying(true);
        if (hasMediaSession()) {
            updateMediaSessionPlaybackState();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        Logu.v("开始旋转屏幕");

        //先切挖孔模式再读窗口尺寸：横屏取消 letterbox 后，可用宽度才是整块屏幕
        applyDisplayCutoutMode(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE);

        DisplayMetrics displayMetrics = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(displayMetrics);
        screen_width = displayMetrics.widthPixels;// 获取屏宽
        screen_height = displayMetrics.heightPixels;// 获取屏高
        changeVideoSize();

        applyButtonProfile();
        //横竖切换后控制层可用高度完全变了：紧凑模式按新方向重新结算
        //（applyCompactLandscapeUi 内部会先恢复默认，不会把压缩态带回去）
        applyCompactLandscapeUi();
        fitBottomButtons();
        fitRightControl();
        alignSideColumns();

        //横竖切换后控制区高度完全变了，左侧纵列要重新夹一次
        if (left_control != null) left_control.post(this::clampSeekColumnHeight);

        //「互动选项自动竖屏」会在这里才真正完成转向：选项面板的高度上限要按新方向重新算一遍，
        //否则竖屏下仍按横屏的 55% 屏高夹取，面板会偏矮、白白多出滚动
        if (questionShown && interactionChoiceScroll != null
                && interactionChoiceScroll.getVisibility() == View.VISIBLE) {
            clampInteractionChoiceHeight();
        }

        Logu.v("旋转屏幕结束");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Logu.v("onNewIntent");
        finish();
    }

    //======= PlaybackService 状态桥：后台通知读这些状态、动作统一回 UI 线程执行 =======

    public boolean serviceGone() {
        return destroyed;
    }

    public boolean serviceIsPlaying() {
        return isPlaying && isPrepared && !destroyed;
    }

    public String serviceTitle() {
        return videoTitle != null ? videoTitle : "";
    }

    public int servicePositionMs() {
        return video_now;
    }

    public int serviceDurationMs() {
        return video_all;
    }

    public void serviceTogglePlay() {
        runOnUiThread(() -> {
            if (!destroyed && !isFinishing()) controlVideo();
        });
    }

    public void serviceStopPlayback() {
        runOnUiThread(() -> {
            if (!isFinishing()) finish();
        });
    }

    public void serviceReportNow() {
        runOnUiThread(() -> reportProgressNow(true));
    }

    //======= 收藏夹音频队列：音频焦点 / 耳机拔出 / 通知栏切歌 =======

    private void requestAudioFocusForPlayback() {
        try {
            audioFocusHeld = audioManager.requestAudioFocus(audioFocusListener,
                    STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Throwable t) {
            Logu.e("audio-focus", "requestAudioFocus 失败: " + t);
        }
    }

    private void abandonAudioFocusIfNeeded() {
        if (!audioFocusHeld) return;
        try {
            audioManager.abandonAudioFocus(audioFocusListener);
        } catch (Throwable ignored) {
        }
        audioFocusHeld = false;
    }

    private void registerNoisyReceiver() {
        if (noisyReceiverRegistered) return;
        try {
            registerReceiver(becomingNoisyReceiver,
                    new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyReceiverRegistered = true;
        } catch (Throwable t) {
            Logu.e("audio-focus", "注册耳机拔出监听失败: " + t);
        }
    }

    private void unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return;
        try {
            unregisterReceiver(becomingNoisyReceiver);
        } catch (Throwable ignored) {
        }
        noisyReceiverRegistered = false;
    }

    /** 通知栏/MediaSession 下一集（仅分P，普通视频行为不变） */
    public void serviceSkipNext() {
        runOnUiThread(() -> {
            if (destroyed || isFinishing()) return;
            if (hasMultiplePages() && currentPageIndex < pagenames.size() - 1) {
                switchToPage(currentPageIndex + 1);
            }
        });
    }

    /** 通知栏/MediaSession 上一集（仅分P） */
    public void serviceSkipPrevious() {
        runOnUiThread(() -> {
            if (destroyed || isFinishing()) return;
            if (hasMultiplePages() && currentPageIndex > 0) {
                switchToPage(currentPageIndex - 1);
            }
        });
    }

    @Override
    protected void onPause() {
        watchLaterForeground = false;
        if (isThirdPartyPlayback) com.RobinNotBad.BiliClient.source.play.NextEpisodeWarmup.pause(thirdSessionSequence);
        super.onPause();
        Logu.v("onPause");
        inBackground = true;
        liveManualResync.invalidate();
        if (liveResyncDialog != null) {
            if (qookieOpenDialog == liveResyncDialog) qookieOpenDialog = null;
            liveResyncDialog.dismiss();
        }
        Dialog oldLiveInfo = liveResyncInfoDialog;
        liveResyncInfoDialog = null;
        if (oldLiveInfo != null) {
            if (qookieOpenDialog == oldLiveInfo) qookieOpenDialog = null;
            oldLiveInfo.dismiss();
        }
        if (isLiveMode) closeLiveDanmaku();
        midstreamWatchdog.resetObservation();
        hideBatteryAudioOffer();
        pausedLocalForegroundPlayer = null;
        playingSurfaceForegroundPlayer = null;
        cancelTextureResumeProbe();
        finishPausedRepaint();
        if (!SharedPreferencesUtil.getBoolean("player_background", false)) {
            livePausedForBackground |= isLiveMode && isPlaying;
            playerPause();
        } else if (!isFinishing() && isPrepared && !finishWatching) {
            //后台/熄屏继续播放：起前台服务保活并挂通知遥控（回前台/销毁时撤掉）
            PlaybackService.start(this, this);
        }
        //兜底上报：进程被系统回收、直接杀后台时 onDestroy 不保证执行，进度不能只依赖退出路径
        reportProgressNow(false);
        saveLocalProgressNow();
    }

    @Override
    protected void onResume() {
        super.onResume();
        watchLaterForeground = true;
        Logu.v("onResume");
        inBackground = false;
        //回到前台，后台播放通知没有存在的意义了
        PlaybackService.stop(this);
        if (stoppedInBackground) {
            if (!isPlaying && (hasRenderedVideo || hasTextureFrame) && isLocalVideoForResume()) {
                // 部分设备返回后 Surface 仍 valid、没有 destroyed 回调，已暂停的后缓冲却丢了。
                // 只对已出过画面的缓存视频，在真正离开页面后补一次静音帧。
                pausedLocalForegroundPlayer = ijkPlayer;
            } else if (!surfaceNeedsRebind && hasTextureFrame && useTextureView()) {
                if (isPlaying) watchTextureResume(false);
                else checkTextureOnPlay = true;
            } else if (isPlaying && hasRenderedVideo && !useTextureView() && !isLiveMode
                    && !isAudioOnlyMode && !castStarted) {
                // 某些 ROM 回前台时 Java Surface 仍有效，但 native 输出目标已脱离。
                // SurfaceView 没有 TextureView 的逐帧回调，恢复一次绑定，不盲目 seek。
                playingSurfaceForegroundPlayer = ijkPlayer;
            }
        }
        stoppedInBackground = false;
        if (isLiveMode && isPlaying && !shouldReconnectLive()) danmuSocketConnect();
        //返回播放页即复核「显示实时人数」开关：在设置里关掉后返回，HUD 人数立即隐藏。
        //setOnlineShown 会同步校正可见性，setOnline 的每次刷新也会再次按该状态校正。
        if (qookieHud != null) {
            qookieHud.setOnlineShown(SharedPreferencesUtil.getBoolean("player_show_online", false));
        }
        scheduleSurfaceRecovery();
        //回前台补算一次画面尺寸：切后台期间 Surface/窗口可能已重建，而布局还停在
        //onPrepared 当时算出的结果上（表现是「载入中切后台再回来画面比例奇怪」）。
        //等窗口重新布局完再算；尺寸没变时 changeVideoSize 内部会直接跳过，不会闪
        if (!destroyed && isPrepared && !isAudioOnlyMode) {
            View root = findViewById(R.id.root_layout);
            if (root != null) {
                root.removeCallbacks(resumeViewportRunnable);
                root.postDelayed(resumeViewportRunnable, 300);
            }
        }
    }

    private final Runnable resumeViewportRunnable = this::changeVideoSize;

    @Override
    protected void onStop() {
        super.onStop();
        Logu.v("onStop");
        stoppedInBackground = true;
        //离开页面立即注销，避免广播持有 Activity
        if (batteryReceiverRegistered) {
            try {
                unregisterReceiver(batteryReceiver);
            } catch (IllegalArgumentException ignored) {
                //重复注销/未注册：忽略，不影响退出
            }
            batteryReceiverRegistered = false;
        }
        //标记「已退到后台」：此后进程若被系统回收，不应算作播放异常退出
        PlayerSentinel.markBackgrounded(true);
        reportProgressNow(false);
        // 系统返回也可能走 finishAfterTransition 而非本类的 finish()。
        // onPause 已保存本地位置，这里尽早排队，不阻塞下一个页面。
        if (isFinishing() && ijkPlayer != null) retirePlayer();
    }

    //后台线程赋值、主线程 onDestroy 读取，volatile 保证关闭竞态判断的可见性
    volatile WebSocket liveWebSocket = null;
    // 直播弹幕独立于媒体线路。仅在主线程调度心跳和重连，不重启播放器。
    private boolean liveDanmuStarted;
    private NetworkCallScope liveMetadata;
    private final LiveDanmuSession liveSession = new LiveDanmuSession();
    private final Handler liveHandler = new Handler(Looper.getMainLooper());
    private PlayerDanmuClientListener liveDanmuListener;

    //换源竞态守卫：连续切 P/切清晰度时，先发出的请求可能后返回；
    //回调凭 token 判断自己是否仍是"最新一次切换"，过期请求整体放弃，避免旧响应覆盖新界面
    private volatile int switchToken = 0;

    @Override
    protected void onDestroy() {
        closeLiveRelay();
        if (isThirdPartyPlayback) com.RobinNotBad.BiliClient.source.play.NextEpisodeWarmup.exit(thirdSessionSequence);
        if (isThirdPartyPlayback && isFinishing()) com.RobinNotBad.BiliClient.source.play.ThirdPartyPlayback.forget(thirdSessionSequence);
        if (isThirdPartyPlayback && isFinishing() && getIntent().hasExtra("third_prepared_hls"))
            com.RobinNotBad.BiliClient.source.play.LocalHlsProxy.get().discard(getIntent().getStringExtra("third_prepared_hls"));
        hideBatteryAudioOffer();
        onlineReleaseWait.cancel();
        startup.cancel();
        if (videoPollDialog != null) videoPollDialog.dismiss();
        finishPausedRepaint();
        closeLiveDanmaku();
        //静音起播（系统音量置零模式）退出时还原原音量，避免永久改掉系统媒体音量
        restoreMutedMediaVolume();
        //走到这里说明是正常销毁（原生崩溃根本执行不到 onDestroy），哨兵可以收工了
        PlayerSentinel.finish();
        //停掉弹幕分段拉取：已取消后，后台线程拉完当前这一段就会退出循环
        RequestCancellation pendingDanmaku = danmakuCancellation;
        if (pendingDanmaku != null) pendingDanmaku.cancel();
        //音量键的长按计时器挂在主线程 Handler 上，页面销毁必须撤掉
        if (volumeKeyHelper != null) volumeKeyHelper.cancel();
        //部分设备/ROM 会在页面启动阶段先回调一次 onDestroy（isFinishing=false）：
        //此时播放器与定时器尚未建立，早退是安全的；
        //但若已经初始化过（系统回收内存、"不保留活动"等非 finish 销毁路径），
        //跳过清理会让 native 播放器与 5 个 Timer 全部泄漏，EventBus 也未反注册
        if (!isFinishing() && ijkPlayer == null && ijkSurface == null
                && progressTimer == null && loadingTimer == null) {
            //早退分支也要完成"零播放器路径"仍必需的收尾：EventBus 反注册、后台服务停掉、
            //destroyed 置位（后台回调据此判断页面已死），否则非 finish 销毁路径全部跳过
            //同时取消可能已经注册的回调，确保 Activity 和 View 树可以被回收。
            cancelAllTimers();
            //弹幕引擎/MediaSession 可能已早于播放器建立（直播/第三方源路径先 streamDanmaku）：
            //早退也按正常路径的收尾释放，否则非 finish 销毁会永久泄漏 DFM 线程与窗口回调。
            DanmakuView earlyDanmakuView = findViewById(R.id.sv_danmaku);
            mDanmakuView = null;
            mContext = null;
            if (earlyDanmakuView != null) earlyDanmakuView.releaseForPlaybackEnd();
            if (hasMediaSession()) {
                mediaSessionHelper.release();
                mediaSessionHelper = null;
            }
            if (eventBusInit) {
                EventBus.getDefault().unregister(this);
                eventBusInit = false;
            }
            PlaybackService.stop(this);
            abandonAudioFocusIfNeeded();
            unregisterNoisyReceiver();
            destroyed = true;
            super.onDestroy();
            return;
        }

        Logu.v("结束");

        //进度兜底上报要在播放器释放前取位置，这是退出路径最可靠的一道保险
        reportProgressNow(true);
        saveLocalProgressNow();
        //无论哪种退出原因，后台播放通知都不能留存
        PlaybackService.stop(this);
        abandonAudioFocusIfNeeded();
        unregisterNoisyReceiver();

        if (eventBusInit) {
            EventBus.getDefault().unregister(this);
            eventBusInit = false;
        }
        destroyed = true;
        isPrepared = false;
        isPlaying = false;
        pendingDanmakuSeekMs = -1;

        cancelAllTimers();

        if (mDanmakuView != null) {
            Logu.w("弹幕控制", "release(退出播放页) 弹幕时钟=" + safeDanmakuTime());
        }
        // 即使切集期间字段暂为空，也要取消对应 View 中排队的新解析器。
        DanmakuView danmakuView = findViewById(R.id.sv_danmaku);
        mDanmakuView = null;
        mContext = null;
        if (danmakuView != null) danmakuView.releaseForPlaybackEnd();
        //player 的 native release 移交 player-ops 线程（主线程同步 release 是 ANR 来源）；
        //ijkSurface.release() 只做引用计数递减，主线程原时序保留
        retirePlayer();
        if (ijkSurface != null) {
            ijkSurface.release();
            ijkSurface = null;
        }

        deleteImportedVideoOnFinish();

        if (isOnlineVideo && danmakuFile != null && danmakuFile.exists())
            danmakuFile.delete();

        if (hasMediaSession()) {
            mediaSessionHelper.release();
            mediaSessionHelper = null;
        }

        safeSetRequestedOrientation(SharedPreferencesUtil.getBoolean("ui_landscape", false)
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

        super.onDestroy();
    }

    /**
     * 创建 Timer 时兜住线程耗尽异常。
     * 进程线程/栈地址空间被吃满时 new Timer()（内部 Thread.start → pthread_create）会抛
     * OutOfMemoryError: pthread_create (4112KB stack) failed，直接崩掉正在播放的页面。
     * 定时器只是进度/在线人数/缓冲速度这类辅助刷新，缺了只影响对应 UI 更新，
     * 不该让整段播放陪葬：返回 null 让调用方跳过本次调度即可。
     */
    private static Timer newTimerOrNull(String tag) {
        try {
            return new Timer();
        } catch (Throwable t) {
            Logu.e(tag, "Timer 创建失败（进程线程耗尽），本次跳过刷新：" + t);
            return null;
        }
    }

    private void cancelAllTimers() {
        if (progressTimer != null) {
            progressTimer.cancel();
            progressTimer = null;
        }
        if (onlineTimer != null) {
            onlineTimer.cancel();
            onlineTimer = null;
        }
        if (loadingTimer != null) {
            loadingTimer.cancel();
            loadingTimer = null;
        }
        if (speedTimer != null) {
            speedTimer.cancel();
            speedTimer = null;
        }
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        //定时关闭随页面一起失效：残留的 deadline 会让下次进入时错误回显档位
        sleepTimerDeadline = 0;
        //视图在"启动阶段即被销毁"的早退分支里可能还没 inflate，判空后再摘回调
        if (layout_control != null) layout_control.removeCallbacks(hidecon);
        if (text_volume != null) text_volume.removeCallbacks(hideVolume);
        if (seekbar_progress != null) seekbar_progress.removeCallbacks(progressbarEnable);
        //无极调音面板的自动收起（showVolumePanel / 拖动续期都挂在 layout_volume 上）：
        //它走 View 自己的 handler 链，mainHandler.removeCallbacksAndMessages 摘不到，
        //漏了这一条，退出后最多 4 秒还有一条消息持有 Activity 与整棵 View 树
        if (layout_volume != null) layout_volume.removeCallbacks(hideVolumePanel);
        //第三方弹幕 10s 补拉挂在 layout_control 上：mainHandler.removeCallbacksAndMessages 摘不到
        if (layout_control != null && thirdDanmakuRetryRunnable != null) {
            layout_control.removeCallbacks(thirdDanmakuRetryRunnable);
        }
        thirdDanmakuRetryRunnable = null;
    }

    private void closeLiveDanmaku() {
        liveDanmuStarted = false;
        liveSession.start();
        releaseLiveSocket();
    }

    private void releaseLiveSocket() {
        liveHandler.removeCallbacksAndMessages(null);
        if (liveDanmuListener != null) {
            liveDanmuListener.destroy();
            liveDanmuListener = null;
        }
        if (liveMetadata != null) {
            liveMetadata.cancelWith(CenterThreadPool::run);
            liveMetadata = null;
        }
        if (liveWebSocket != null) {
            WebSocket retired = liveWebSocket;
            liveWebSocket = null;
            CenterThreadPool.run(retired::cancel);
        }
    }

    private void danmuSocketConnect() {
        if (liveDanmuStarted || aid <= 0 || inBackground || !isPlaying || userPaused) return;
        liveDanmuStarted = true;
        openLiveDanmu(liveSession.start(), ijkPlayer);
    }

    private boolean liveDanmuActive(int id) {
        return liveDanmuStarted && liveSession.current(id) && !destroyed && !isFinishing()
                && !inBackground && !userPaused && isPlaying && isLiveMode && ijkPlayer != null;
    }

    void retryLiveDanmu(int id) {
        if (!liveDanmuActive(id)) return;
        long delay = liveSession.retryDelay(id);
        releaseLiveSocket();
        int next = liveSession.generation();
        IjkMediaPlayer player = ijkPlayer;
        liveHandler.postDelayed(() -> openLiveDanmu(next, player), delay);
    }

    void liveDanmuAuthenticated(int id) {
        if (!liveDanmuActive(id) || !liveSession.authenticate(id, android.os.SystemClock.elapsedRealtime())) return;
        liveHandler.removeCallbacksAndMessages(null);
        sendLiveHeartbeat(id);
    }

    void liveDanmuReply(int id) {
        liveSession.reply(id, android.os.SystemClock.elapsedRealtime());
    }

    private void sendLiveHeartbeat(int id) {
        if (!liveDanmuActive(id)) return;
        if (liveSession.expired(id, android.os.SystemClock.elapsedRealtime())
                || !liveDanmuListener.heartbeat(liveWebSocket)) {
            retryLiveDanmu(id);
            return;
        }
        liveHandler.postDelayed(() -> sendLiveHeartbeat(id), LiveDanmuSession.HEARTBEAT_MS);
    }

    private void openLiveDanmu(int id, IjkMediaPlayer player) {
        if (!liveDanmuActive(id) || player != ijkPlayer) return;
        NetworkCallScope metadata = new NetworkCallScope();
        liveMetadata = metadata;
        CenterThreadPool.run(() -> {
            try (NetworkCallScope.Binding ignored = metadata.bind()) {
                if (metadata.isCancelled()) return;
                String url = "https://api.live.bilibili.com/xlive/web-room/v1/index/getDanmuInfo?type=0&id=" + aid;
                ArrayList<String> mHeaders = new ArrayList<>() {
                    {
                        add("Cookie");
                        add(CookieGenerator.getCookieString(true));
                        add("Referer");
                        add("https://live.bilibili.com/" + aid);
                        add("Origin");
                        add("https://live.bilibili.com");
                        add("User-Agent");
                        add(USER_AGENT_WEB);
                    }
                };
                JSONObject data;
                try (Response response = NetWorkUtil.get(ConfInfoApi.signWBI(url), mHeaders)) {
                    data = new JSONObject(Objects.requireNonNull(response.body()).string())
                            .getJSONObject("data");
                }
                JSONObject host = data.getJSONArray("host_list").getJSONObject(0);

                //host 来自服务端且即将携带 Cookie 连接：必须过 B 站域名白名单，
                //被劫持的响应把连接指到任意主机时直接放弃，不把 Cookie 交出去
                String wsHost = host.getString("host");
                if (!NetWorkUtil.isBilibiliHost(wsHost))
                    throw new IOException("直播弹幕服务器域名异常：" + wsHost);

                url = "wss://" + wsHost + ":" + host.getInt("wss_port") + "/sub";
                Logu.v("连接WebSocket", url);

                //复用全局客户端：裸 OkHttpClient 没有全局的 TLS 兼容配置（API≤22 默认不启用 TLS1.2，wss 握手会失败）、
                //超时和 IPv4 DNS，且每个直播间新建实例从不释放，线程池随连接次数累积
                Request request = new Request.Builder()
                        .url(url)
                        .header("Cookie", CookieGenerator.getCookieString(true))
                        .header("Origin", "https://live.bilibili.com")
                        .header("User-Agent", USER_AGENT_WEB)
                        .build();

                String token = data.getString("token");
                runOnUiThread(() -> {
                    if (!liveDanmuActive(id) || player != ijkPlayer) return;
                    PlayerDanmuClientListener listener = new PlayerDanmuClientListener(id);
                    listener.mid = mid;
                    listener.roomid = aid;
                    listener.key = token;
                    listener.setPlayerActivity(this);
                    liveDanmuListener = listener;
                    try {
                        liveWebSocket = NetWorkUtil.getOkHttpInstance().newWebSocket(request, listener);
                        liveHandler.postDelayed(() -> retryLiveDanmu(id), 20_000L);
                    } catch (RuntimeException failed) {
                        retryLiveDanmu(id);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (player == ijkPlayer) retryLiveDanmu(id);
                });
                if (!metadata.isCancelled()) Logu.e("live-danmaku", e.getClass().getSimpleName());
            } finally {
                metadata.finish();
            }
        });
    }


    /**
     * 是否真的存在 MediaSession。
     *
     * <p>SDK 判断必须放在前面做短路：API&lt;21 的设备上连 helper 字段都不要去读，
     * 免得虚拟机在解析字段类型时碰到 android.media.session.*（那正是老系统崩溃的来源）。
     */
    private boolean hasMediaSession() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mediaSessionHelper != null;
    }

    /** 实例化 MediaSession 隔离层；调用方已判过 SDK≥21（API21 以下本类不加载）。 */
    private void initMediaSession() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        mediaSessionHelper = new MediaSessionHelper(this, "BiliClientPlayer", new MediaSessionHelper.Callback() {
            @Override
            public void onPlay() {
                runOnUiThread(() -> {
                    if (!isPlaying) {
                        playerResume(true);
                        updateMediaSessionPlaybackState();
                    }
                });
            }

            @Override
            public void onPause() {
                runOnUiThread(() -> {
                    if (isPlaying) {
                        playerPause();
                        updateMediaSessionPlaybackState();
                    }
                });
            }

            @Override
            public void onSkipToNext() {
                serviceSkipNext();
            }

            @Override
            public void onSkipToPrevious() {
                serviceSkipPrevious();
            }

            @Override
            public void onSeekTo(long pos) {
                runOnUiThread(() -> {
                    seekToPosition(pos);
                    updateMediaSessionPlaybackState();
                });
            }
        });
    }

    private void updateMediaSessionMetadata() {
        if (mediaSessionHelper == null) return;
        mediaSessionHelper.setMetadata(videoTitle, video_all);
    }

    private void updateMediaSessionPlaybackState() {
        if (mediaSessionHelper == null) return;
        //这里既会被 progressTimer 线程调用，也会被 finish()→playerPause() 这条主线程退出链调用，
        //因此不能用 ijkPlayer.getCurrentPosition()（原生锁，seek 期间可能不返回），统一用后台维护的 video_now
        boolean hasNext = hasMultiplePages() && currentPageIndex < pagenames.size() - 1;
        boolean hasPrevious = hasMultiplePages() && currentPageIndex > 0;
        mediaSessionHelper.setPlaybackState(isPlaying, video_now, hasNext, hasPrevious);
    }

    /**
     * 「更多」展开出来的快速菜单行按可用宽度钳制（所有屏幕，不只圆屏）。
     *
     * <p>{@code right_second} 是 wrap_content 的 HorizontalScrollView，里面 7 个 34dp 按钮约 250dp；
     * 它和右侧主列在同一个居右的横向 LinearLayout 里，展开时会把整行顶出屏幕左缘——
     * 用户反馈 2026-11-07：视频内功能一多，按钮就溢出窗口点不到。
     * 钳死宽度后超出部分改成横向滚动。
     */
    private void clampQuickMenuWidth() {
        if (right_second == null || screen_width <= 0) return;
        //旧版右列是 28dp 方形图标（1.3.9 尺寸），且左列没有胶囊、无需为它让位
        int columnWidth = ToolsUtil.dp2px(legacy_control_layout ? 28f : 32f) + ToolsUtil.dp2px(8f);
        //同时给左侧"快进/倍速/快退"胶囊留出宽度：否则展开的快速行会横穿到左列上
        int leftColumnWidth = legacy_control_layout ? 0 : ToolsUtil.dp2px(48f) + ToolsUtil.dp2px(12f);
        int maxRowWidth = Math.max(screen_width - columnWidth - leftColumnWidth
                - ToolsUtil.dp2px(8f), ToolsUtil.dp2px(56f));

        //只钳"上限"：内容比屏宽窄时保持 wrap_content（直播下只剩一个发弹幕按钮，
        //写死 maxRowWidth 会把它拉成一条横贯屏幕、顶到对侧边缘的长条——用户反馈 2026-11-07）
        int target = maxRowWidth;
        View container = findViewById(R.id.right_second_container);
        if (container != null) {
            container.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int measured = container.getMeasuredWidth();
            if (measured > 0) target = Math.min(measured, maxRowWidth);
        }

        ViewGroup.LayoutParams lp = right_second.getLayoutParams();
        if (lp.width == target) return;
        lp.width = target;
        right_second.setLayoutParams(lp);
        Logu.d("player", "快速菜单行宽度=" + target + "px（上限 " + maxRowWidth + "，屏宽 " + screen_width + "）");
    }

    /**
     * 把底部按钮行收缩进可用宽度（只在放不下时生效，见 initUI 调用处注释）。
     *
     * <p><b>1.3.4 的实现在这里翻过车</b>：{@code bottom_buttons} 是 RelativeLayout，直接子视图
     * 只有一个宽度为 {@code wrap_content}(-2) 的居中 LinearLayout，真正的 5 个按钮在下一层。
     * 原代码遍历的是这一层，于是把 -2 乘上 scale 再取 max：
     * {@code (int)(-2 * scale)} 恒为 -1（MATCH_PARENT），最后被 max 抬到 {@code 24dp}——
     * 整排按钮的容器被压成 24dp 宽，5 个 38dp 的按钮全挤在里面被裁，
     * 界面上就是「底部按钮只剩中间一点残片、两头的都不见了」。
     * 而且只要触发一次就永久生效，不会随字体/密度回退恢复。
     *
     * <p>现在的口径：遍历真正的按钮层、按实测参数累加所需宽度（不再写死 38dp/6dp，
     * XML 改了这里自动跟），下限按「可用宽度均分」兜底而不是裸 dp，
     * 保证任何倍率下这一行都恰好塞得进屏幕，宽屏保持原尺寸不动。
     */
    /**
     * 真·横屏矮屏：横屏口径 且 短边 &lt; 300dp。
     *
     * <p>横屏口径 = prefs 派生的 {@code screen_landscape}（兼容软件旋屏：窗口竖着、内容自己转 90°）
     * **或窗口实际宽度 &gt; 高度**。后者为了原生横屏设备（词典笔/点读笔一类）被系统强制横屏、
     * 但「默认横屏 / 横屏模式」开关没开的场景——旧写法只看 prefs，会漏掉整层压缩，
     * 控件照旧互压（UI 巡检 2026-11-28）。软件旋屏模式下 {@code screen_width/height}
     * 已在 {@code softwareRotate()} 里按逻辑横屏换过轴，min() 口径不变。
     *
     * <p><b>短边换算必须用出厂密度</b>：{@link ToolsUtil#dp2px} 读的是当前 Resources 的 density，
     * 而「界面缩放」（{@code dpi} 偏好）会通过 {@code configuration.densityDpi} 把它整体放大
     * （见 {@code BiliTerminal#getFitDisplayContext} / {@code BaseActivity#setDensity}）。
     * 用缩放后的 density 折算 300dp，等于把阈值一起放大：1080p 手机在 1.4x 缩放下短边只剩
     * ~280「缩放 dp」，被误判成词典笔矮屏，于是电量/时钟被隐藏、底栏被压缩（1.4.3 反馈）。
     * 这里改用 {@link ToolsUtil#getStableDensityDpi} 把像素还原成真实 dp。
     *
     * <p><b>不要改回直接写 {@code DisplayMetrics.DENSITY_DEVICE_STABLE}</b>：那是 API 24
     * 才有的字段，4.4~6.0 的 framework.jar 里没有，第一次执行到 getstatic 就抛
     * {@link NoSuchFieldError}（Error，catch 不到）——1.4.4 在 4.4 设备上打开播放页必崩的
     * 根因，详见 {@link ToolsUtil#getStableDensityDpi} 的注释。
     */
    private boolean isCompactLandscapeScreen() {
        boolean landscape = screen_landscape || screen_width > screen_height;
        if (!landscape) return false;
        return isCompactLandscape(Math.min(screen_width, screen_height),
                ToolsUtil.getStableDensityDpi(this));
    }

    /**
     * 紧凑横屏且长宽比 ≥ 1.5：只有词典笔/点读笔这类细长屏才收起顶栏电量/时钟。
     * 手表短边同样 &lt; 300dp，但接近正方形；横屏后时间/电量要保留（OPPO Watch 2/3 反馈）。
     */
    private boolean isElongatedCompactLandscapeScreen() {
        if (!isCompactLandscapeScreen()) return false;
        return isElongatedCompactLandscape(Math.min(screen_width, screen_height),
                Math.max(screen_width, screen_height), ToolsUtil.getStableDensityDpi(this));
    }

    /**
     * 纯函数版矮屏判定：短边像素 + 出厂 dpi → 是否属于「短边 &lt; 300dp」。
     *
     * <p>抽出来是为了让 JVM 单测能直接断言阈值（{@code PlayerCompactLandscapeTest}）：
     * 这里曾经用 {@code ToolsUtil.dp2px(300f)}，把「界面缩放」叠加后的 density 当成物理密度，
     * 1080p 手机在 1.4x 缩放下会被误判成矮屏。
     */
    static boolean isCompactLandscape(int shortSidePx, int deviceDpi) {
        if (shortSidePx <= 0 || deviceDpi <= 0) return false;
        return shortSidePx * 160f / deviceDpi < 300f;
    }

    /**
     * 紧凑横屏里的「细长屏」：长宽比 ≥ 1.5（词典笔/点读笔）。
     *
     * <p>紧凑模式只看短边，手表短边同样不足 300dp；但手表接近正方形
     * （OPPO Watch 2 402×476 ≈1.18、Watch 3 378×496 ≈1.31），不能按细长屏
     * 把顶栏时间/电量收起——1.4.4 后大量手表用户反馈横屏后时间消失。
     *
     * <p>控件压缩仍对所有紧凑屏生效，这里只决定顶栏状态区是否收起。
     */
    static boolean isElongatedCompactLandscape(int shortSidePx, int longSidePx, int deviceDpi) {
        if (shortSidePx <= 0 || longSidePx <= 0 || deviceDpi <= 0) return false;
        //入参写反时按长/短边重新归位，避免比例判定悄悄失效
        if (longSidePx < shortSidePx) {
            int swap = shortSidePx;
            shortSidePx = longSidePx;
            longSidePx = swap;
        }
        return isCompactLandscape(shortSidePx, deviceDpi)
                && longSidePx >= shortSidePx * 1.5f;
    }

    /**
     * 横屏矮屏（词典笔/点读笔一类细长屏）的紧凑控制层（2026-11-22 反馈：控件互相压叠）。
     *
     * <p>控制层按 dp 叠加：顶栏约 40dp + 文字条约 18dp + 底栏约 70dp ≈ 130dp。
     * 横屏后短边不足 300dp 时中间只剩二三十 dp，左右按钮列会顶出可用区间，与字幕/进度条互压。
     * 这里只做“压缩”不做“隐藏”：按钮位置与功能一个不少，避免出现“藏了却没入口”的功能黑洞。
     */
    private void applyCompactLandscapeUi() {
        //1) 先恢复默认：旋转回竖屏/退出矮屏时不能把压缩态带回去
        if (seekbar_progress != null) setViewHeight(seekbar_progress, ToolsUtil.dp2px(20f));
        //恢复默认值要按各自基准：旧版底栏是通栏灰条、按钮 38×42 无内边距，
        //统一写成 38dp+7dp 会让"切横屏再转回来"把旧布局悄悄改成新版
        if (bottom_control != null) {
            bottom_control.setPadding(bottom_control.getPaddingLeft(),
                    legacy_control_layout ? 0 : ToolsUtil.dp2px(2f),
                    bottom_control.getPaddingRight(),
                    legacy_control_layout ? 0 : ToolsUtil.dp2px(4f));
        }
        if (bottom_buttons != null) {
            if (legacy_control_layout) {
                //1.3.9 的底栏按钮是 38×42（宽×高），不是正方形；只按高度写 42 会把整行拉宽、
                //图标被 fitCenter 按 min(宽,高) 放大 ~10%
                resizeBottomButtons(ToolsUtil.dp2px(38f), ToolsUtil.dp2px(42f), 0);
            } else {
                resizeBottomButtons(ToolsUtil.dp2px(38f), ToolsUtil.dp2px(7f));
            }
        }
        if (text_title != null) {
            //恢复默认要按各自基准：旧版标题是 1.3.9 的 12sp，新版是换肤后的 14sp
            text_title.setTextSize(legacy_control_layout ? 12f : 14f);
            text_title.setMaxLines(1);
        }
        //旧版顶栏是通栏灰条、XML 本来没有纵向内边距，这里的 6dp 是给新版悬浮卡片补的。
        //旧版照抄会让顶栏凭空高 12dp，而 back_hot 的高度回写（见 initUI 末尾）会把这份内边距
        //当成内容再撑一次高度，每过一次布局顶栏就再长 12dp——这就是"顶栏整体往下跑"的根因。
        //旧版不碰纵向内边距，保留 XML / 圆屏分支给出的值。
        if (layout_top != null && !legacy_control_layout) {
            layout_top.setPadding(layout_top.getPaddingLeft(), ToolsUtil.dp2px(6f),
                    layout_top.getPaddingRight(), ToolsUtil.dp2px(6f));
        }
        View battery = findViewById(R.id.battery_text);
        if (battery != null) battery.setVisibility(View.VISIBLE);
        View clock = findViewById(R.id.player_clock);
        if (clock != null) {
            clock.setVisibility(SharedPreferencesUtil.getBoolean("player_show_clock", true)
                    ? View.VISIBLE : View.GONE);
        }
        //圆屏的字幕宽度在圆屏分支里按 0.65 屏宽设置过，这里不能覆盖
        if (!screen_round && text_subtitle != null) {
            text_subtitle.setMaxWidth(Integer.MAX_VALUE);
            text_subtitle.setMaxLines(Integer.MAX_VALUE);
            text_subtitle.setTextSize(11f);
        }
        //字幕字号/竖直偏移由设置项驱动（在默认 size 之后覆盖）；非矮屏也要应用，故放在早退前。
        applySubtitleStyle();

        //2) 只对横屏 + 短边不足 300dp 的矮屏压缩（横屏口径见 isCompactLandscapeScreen）
        if (!isCompactLandscapeScreen()) return;

        //顶栏状态区只在「细长屏」上收起：手表短边同样 <300dp，但接近正方形（长宽比 <1.5），
        //横屏后时间/电量要保留（OPPO Watch 2/3 反馈：横屏后时间消失）。
        //控件压缩（标题字号、内边距、进度条）对所有矮屏生效；底栏按钮不参与（见下方底栏压缩注释）。
        boolean elongated = isElongatedCompactLandscapeScreen();
        if (elongated) {
            if (battery != null) battery.setVisibility(View.GONE);
            if (clock != null) clock.setVisibility(View.GONE);
        }
        Logu.d("player_ui", "横屏矮屏压缩：短边=" + Math.min(screen_width, screen_height)
                + "px 长边=" + Math.max(screen_width, screen_height)
                + "px dpi=" + ToolsUtil.getStableDensityDpi(this)
                + " 细长屏=" + elongated
                + " 时钟=" + (clock != null && clock.getVisibility() == View.VISIBLE ? "显示" : "隐藏"));
        if (text_title != null) text_title.setTextSize(12f);
        //旧版顶栏没有纵向内边距可压（见上），只在新版卡片上做矮屏压缩
        if (layout_top != null && !legacy_control_layout) {
            layout_top.setPadding(layout_top.getPaddingLeft(), ToolsUtil.dp2px(3f),
                    layout_top.getPaddingRight(), ToolsUtil.dp2px(3f));
        }

        //底栏压缩：只压进度条 20→14dp 与卡片内边距。
        //底栏按钮不再跟着缩（1.4.6 用户反馈：横屏后底部四键比右侧三键小一圈，图标尤其糊）——
        //紧凑屏缺的是垂直空间，缩按钮只能在垂直方向省 8dp，却把按钮从 38dp 压到 30dp，
        //放到 24dp 的宽度下限时再叠上 7dp 图标内边距，图标只剩 10dp。
        //水平放不下本来就由 fitBottomButtons() 按实测宽度兜底，这里不必预缩。
        if (seekbar_progress != null) setViewHeight(seekbar_progress, ToolsUtil.dp2px(14f));
        if (bottom_control != null) {
            bottom_control.setPadding(bottom_control.getPaddingLeft(), ToolsUtil.dp2px(1f),
                    bottom_control.getPaddingRight(), ToolsUtil.dp2px(2f));
        }

        //CC 字幕：宽度按短边收、最多三行，避免在极窄区域里逐字折行后压到控制层
        if (!screen_round && text_subtitle != null) {
            int shortSide = Math.min(screen_width, screen_height);
            text_subtitle.setMaxWidth((int) (shortSide * 0.86f));
            text_subtitle.setMaxLines(3);
            text_subtitle.setEllipsize(TextUtils.TruncateAt.END);
            text_subtitle.setTextSize(10f);
        }
        //矮屏压缩把 size 改成了 10f，用户自定义字号需再次覆盖
        applySubtitleStyle();
    }

    /**
     * 应用字幕字号与竖直偏移（设置项驱动）。
     * - 字号：input_float「player_subtitle_text_size」，单位 sp，钳制在 6~40 防呆；
     * - 竖直偏移：input_int「player_subtitle_offset_y」，单位 dp，正数上移、负数下移，
     *   钳制在 -300~300 防呆。
     *
     * <p>竖直偏移一律用 {@code bottomMargin} 表达（不改锚点）——因为控制栏淡出会用
     * {@code translationY} 平移字幕，两套位移必须走不同通道才不会互相覆盖：
     * qookie 字幕贴底，基准 bottomMargin=96dp；新版/旧版字幕锚在 bottom_text_bar 之上，
     * 基准 bottomMargin=2dp。bottomMargin 越大字幕越靠上，故「正数上移」= margin 增大，
     * 即 {@code base + offsetPx}。
     *
     * <p>测26 修复：原实现写的是 {@code base - offsetPx}，导致正数反而下移、与设置项
     * 文案「正数上移」相反（用户反馈「字幕竖直坐标反了」）。此处翻正为 +，真正上移。
     */
    private void applySubtitleStyle() {
        if (text_subtitle == null) return;
        float size = SharedPreferencesUtil.getFloat("player_subtitle_text_size", 11f);
        if (size < 6f) size = 6f;
        if (size > 40f) size = 40f;
        text_subtitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size);

        int offsetDp = SharedPreferencesUtil.getInt("player_subtitle_offset_y", 0);
        if (offsetDp < -300) offsetDp = -300;
        if (offsetDp > 300) offsetDp = 300;
        int offsetPx = ToolsUtil.dp2px(offsetDp);
        if (text_subtitle.getLayoutParams() instanceof android.widget.RelativeLayout.LayoutParams) {
            android.widget.RelativeLayout.LayoutParams lp =
                    (android.widget.RelativeLayout.LayoutParams) text_subtitle.getLayoutParams();
            int base = qookie_layout ? ToolsUtil.dp2px(96f) : ToolsUtil.dp2px(2f);
            int margin = base + offsetPx;
            if (margin < 0) margin = 0;
            lp.bottomMargin = margin;
            text_subtitle.setLayoutParams(lp);
        }
    }

    private void setViewHeight(View view, int height) {
        if (view == null) return;
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp == null || lp.height == height) return;
        lp.height = height;
        view.setLayoutParams(lp);
    }

    /** 底栏按钮行统一尺寸（按钮都在 bottom_buttons 的居中 LinearLayout 里） */
    private void resizeBottomButtons(int size, int iconPad) {
        resizeBottomButtons(size, size, iconPad);
    }

    /** 同上，但宽高可不同：旧版（1.3.9）按钮是 38×42，压成正方形会改变图标大小与整行宽度 */
    private void resizeBottomButtons(int width, int height, int iconPad) {
        if (bottom_buttons == null) return;
        for (int i = 0; i < bottom_buttons.getChildCount(); i++) {
            View child = bottom_buttons.getChildAt(i);
            if (!(child instanceof ViewGroup)) continue;
            ViewGroup group = (ViewGroup) child;
            for (int j = 0; j < group.getChildCount(); j++) {
                View button = group.getChildAt(j);
                ViewGroup.LayoutParams lp = button.getLayoutParams();
                if (lp == null) continue;
                if (lp.width != width || lp.height != height) {
                    lp.width = width;
                    lp.height = height;
                    button.setLayoutParams(lp);
                }
                //padding 必须无条件校正：播放键 XML 是 10dp（其余 7dp），若只在尺寸变化时
                //写 padding，首帧尺寸恰好等于基准 38dp 会直接 continue，播放键就留着 10dp，
                //图标被挤小一圈；转屏后尺寸变过一次才会被改成 7dp（"暂停键转屏后才正常"）
                if (button instanceof ImageButton
                        && (button.getPaddingLeft() != iconPad || button.getPaddingTop() != iconPad
                        || button.getPaddingRight() != iconPad || button.getPaddingBottom() != iconPad)) {
                    button.setPadding(iconPad, iconPad, iconPad, iconPad);
                }
            }
        }
    }

    private void fitBottomButtons() {
        if (buttonLayer != null) return;
        if (bottom_buttons == null || screen_width <= 0) return;
        if (bottom_buttons.getChildCount() == 0) return;
        //按钮行是 bottom_buttons 里那个居中的 LinearLayout（真按钮在它下面一层）
        View rowView = bottom_buttons.getChildAt(0);
        if (!(rowView instanceof ViewGroup)) return;
        ViewGroup row = (ViewGroup) rowView;
        int childCount = row.getChildCount();
        //fitBottomButtons 会按比例缩放 margin；重排（旋转/换P/显隐）时先从原始值还原，
        //否则 margin 越缩越小，同样的宽度会算出一次比一次大的按钮（暂停键首次小、转屏后变大）
        if (bottomButtonBaseMargins == null || bottomButtonBaseMargins.length != childCount) {
            bottomButtonBaseMargins = new int[childCount][2];
            for (int i = 0; i < childCount; i++) {
                ViewGroup.LayoutParams lp = row.getChildAt(i).getLayoutParams();
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    bottomButtonBaseMargins[i][0] = ((ViewGroup.MarginLayoutParams) lp).leftMargin;
                    bottomButtonBaseMargins[i][1] = ((ViewGroup.MarginLayoutParams) lp).rightMargin;
                }
            }
        } else {
            for (int i = 0; i < childCount; i++) {
                ViewGroup.LayoutParams lp = row.getChildAt(i).getLayoutParams();
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ((ViewGroup.MarginLayoutParams) lp).leftMargin = bottomButtonBaseMargins[i][0];
                    ((ViewGroup.MarginLayoutParams) lp).rightMargin = bottomButtonBaseMargins[i][1];
                }
            }
        }

        //顶/底改成悬浮卡片后，可用宽度还要扣掉 bottom_control 的左右外边距与内边距，
        //否则小屏仍按整屏宽计算，按钮行会被卡片内边缘裁掉。
        int insetPx = bottom_buttons.getPaddingLeft() + bottom_buttons.getPaddingRight();
        if (bottom_control != null) {
            insetPx += bottom_control.getPaddingLeft() + bottom_control.getPaddingRight();
            ViewGroup.LayoutParams clp = bottom_control.getLayoutParams();
            if (clp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams controlLp = (ViewGroup.MarginLayoutParams) clp;
                insetPx += controlLp.leftMargin + controlLp.rightMargin;
            }
        }
        int availPx = screen_width - insetPx;
        if (availPx <= 0) return;

        //圆屏兜底：按钮行不能超过它在屏幕底部的圆弦宽，否则最外侧按钮会落到表圈外
        //（466 圆表在底栏下沿的弦宽约 320px，比整屏宽少一大截）。
        //底边取底栏卡片下沿，越靠下弦宽越窄，用这条线判断足够保守。
        if (screen_round) {
            int bottomEdge = screen_height;
            if (bottom_control != null) {
                ViewGroup.LayoutParams clp = bottom_control.getLayoutParams();
                if (clp instanceof ViewGroup.MarginLayoutParams)
                    bottomEdge -= ((ViewGroup.MarginLayoutParams) clp).bottomMargin;
            }
            int radius = Math.min(screen_width, screen_height) / 2;
            int dy = Math.max(0, bottomEdge - screen_height / 2);
            int chord = 2 * (int) Math.sqrt(Math.max(0, radius * radius - dy * dy))
                    - ToolsUtil.dp2px(12f);
            if (chord > 0) availPx = Math.min(availPx, chord);
        }

        int needPx = 0, count = 0;
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            //GONE 按钮不参与排版（选P 单集/第三方无画质时都是 GONE）：以前按"满编 5 键"
            //预留宽度会把 4 个可见键白白缩一圈，暂停键首屏尤其明显
            if (child.getVisibility() != View.VISIBLE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            if (!(lp instanceof ViewGroup.MarginLayoutParams)) continue;
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            //wrap_content/match_parent 的按钮算不出确定宽度，跳过（不参与收缩，避免乘出负数）
            if (mlp.width <= 0) continue;
            needPx += mlp.width + mlp.leftMargin + mlp.rightMargin;
            count++;
        }
        if (count == 0 || needPx <= availPx) return;   //放得下：保持原尺寸

        float scale = (float) availPx / needPx;
        float density = getResources().getDisplayMetrics().density;
        //先把缩放后的左右外边距算出来：原下限只看 avail/count，没扣 margin，
        //极窄/放大场景会被"每颗至少 24dp"的最低下限重新顶出屏幕（两侧按钮被裁）。
        int scaledMargins = 0;
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            if (!(lp instanceof ViewGroup.MarginLayoutParams)) continue;
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            if (mlp.width <= 0) continue;
            scaledMargins += (int) (mlp.leftMargin * scale) + (int) (mlp.rightMargin * scale);
        }
        int fitWidth = Math.max(1, (availPx - scaledMargins) / count);
        //下限取「24dp」与「扣掉边距后均分」中更小的那个：放大到 24dp 本身就超宽时，
        //宁可按钮变小也要让 5 个都露出来（用户诉求是"能看见能点"）
        int minW = Math.min((int) (24 * density + 0.5f), fitWidth);
        //新版按钮本来就是正方形；旧版 1.3.9 才是 38×42
        int minH = legacy_control_layout ? Math.max(1, (int) (minW * 42f / 38f)) : minW;

        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            if (!(lp instanceof ViewGroup.MarginLayoutParams)) continue;
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            if (mlp.width <= 0) continue;
            mlp.width = Math.max((int) (mlp.width * scale), minW);
            mlp.height = Math.max((int) (mlp.height * scale), minH);
            mlp.leftMargin = (int) (mlp.leftMargin * scale);
            mlp.rightMargin = (int) (mlp.rightMargin * scale);
            child.setLayoutParams(mlp);
            //圆屏会把按钮压到 20dp 出头；7dp 固定 padding 会把图标挤没，这里按比例收到 2dp
            if (screen_round && child instanceof ImageButton) {
                int iconPad = ToolsUtil.dp2px(2f);
                child.setPadding(iconPad, iconPad, iconPad, iconPad);
            }
        }
        Logu.d("player_ui", "底部按钮行收缩：所需 " + needPx + "px / 可用 " + availPx
                + "px，缩放 " + String.format("%.2f", scale) + "，按钮宽 " + minW + "px");
    }

    /**
     * 右侧按钮列的高度兜底（弹幕/旋转/菜单 + 「更多」展开行）。
     *
     * <p>XML 里它用 {@code below=top + above=bottom_control} 被上下两条横条夹取，
     * 高度就是两者之间的剩余空间。「界面大小」放大后顶栏与底部控制区都按 density 成倍长高，
     * 中间剩下的高度可能小于整列内容所需（34dp 展开行 + 3×28dp 按钮），
     * 超出部分被父容器裁掉——表现为右侧按钮只露一部分、底下几个点不到（1.3.4 反馈）。
     *
     * <p>这里在真正布局完之后量一次：装不下就改成 wrap_content + 垂直居中，
     * 让整列按自身高度落在两条横条中间，而不是被夹成一条缝。圆屏分支此前已经这么处理，
     * 这里只补非圆屏（方屏/手机放大场景）。
     */
    private void fitRightControl() {
        if (right_control == null || screen_round) return;
        right_control.post(() -> {
            if (right_control == null || isFinishing() || isDestroyed()) return;
            int avail = right_control.getHeight();
            if (avail <= 0) return;
            right_control.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int needed = right_control.getMeasuredHeight();
            if (needed <= avail) return;
            ViewGroup.LayoutParams lp = right_control.getLayoutParams();
            if (!(lp instanceof RelativeLayout.LayoutParams)) return;
            RelativeLayout.LayoutParams rlp = (RelativeLayout.LayoutParams) lp;
            rlp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            rlp.addRule(RelativeLayout.CENTER_VERTICAL);
            rlp.removeRule(RelativeLayout.BELOW);
            rlp.removeRule(RelativeLayout.ABOVE);
            right_control.setLayoutParams(rlp);
            Logu.d("player_ui", "右侧按钮列高度不足（需 " + needed + "px / 可用 " + avail + "px），改为自适应居中");
        });
    }

    private void initUI() {
        DisplayMetrics displayMetrics = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(displayMetrics);
        screen_width = displayMetrics.widthPixels;// 获取屏宽
        screen_height = displayMetrics.heightPixels;// 获取屏高

        volumeKeyHelper = new VolumeKeyHelper(this, new VolumeKeyHelper.Host() {
            @Override
            public void showVolumePercent(int percent) {
                //实体音量键同样是在改系统媒体音量：用户一按就等于接管，放弃退出时还原静音前音量。
                //此前只有屏幕上的 changeVolume() 会清标记，实体会被退出还原覆盖掉用户的调整。
                savedMediaVolumeForMute = -1;
                MediaVolumeRestorer.clear();
                flashCenterText("音量：" + percent + "%");
            }

            @Override
            public void showVolumePanel() {
                //调音面板调的是软件增益（volumeGain），并不改动系统媒体音量，
                //所以打开面板**不算**接管系统音量：静音起播留下的待还原记录必须保留，
                //否则用户只是看一眼滑条，退出后系统音量就会永远停在 0。
                //（此前这里也清 -1，属于过度放弃还原。）
                //必须显式限定外层类：匿名类里未限定的同名调用会解析到自己，
                //按住音量键 600ms 后就会无限递归直到 StackOverflow（线上 7 例）。
                PlayerActivity.this.showVolumePanel();
            }
        });

        if (SharedPreferencesUtil.getBoolean("player_ui_showRotateBtn", true))
            btn_rotate.setVisibility(View.VISIBLE);
        else
            btn_rotate.setVisibility(View.GONE);

        //顶栏时间显隐（1.3.3 反馈：右上角只有电量，加时间显示开关）
        View playerClock = findViewById(R.id.player_clock);
        if (playerClock != null)
            playerClock.setVisibility(SharedPreferencesUtil.getBoolean("player_show_clock", true)
                    ? View.VISIBLE : View.GONE);

        //弹幕按钮的可见性必须和旋转按钮一样在 initUI 就定下来：原来它拖到 onPrepared 才下发，
        //观感就是"刚进页面按钮还在、开播瞬间凭空少一个"，也让"设置里关掉了"这种正常状态
        //表现得像 bug。默认值与原逻辑一致（true）
        btn_danmaku.setVisibility(SharedPreferencesUtil.getBoolean("player_ui_showDanmakuBtn", true)
                ? View.VISIBLE : View.GONE);

        screen_round = com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundLayoutEnabled(this);

        //弹层卡片底边距矮屏钳制（适配审计 20261107 P1 附属）：画质/选P等浮层 XML 贴底 56dp，
        //在 ~220dp 高的手表上起点就吃掉 1/4 屏。钳到屏高 10% 上限——手机屏高下 56dp 远小于该值，不受影响。
        //放在圆屏分支之前：圆屏内缩循环会沿用这里钳过的 bottomMargin
        //底栏改成悬浮卡片后，弹层只要贴着"屏高 10%"会被卡片盖住（卡片自身就有 ~64dp 高）。
        //≥230dp 高的屏幕把下限抬到 72dp，落在底卡上沿之上；更矮的圆屏（384×384）
        //如果也抬到 72dp，面板会被顶出屏幕，仍沿用 10%——此时面板盖住底排是可接受的。
        int maxOverlayBottom = legacy_control_layout
                ? (int) (screen_height * 0.10)
                : (screen_height >= ToolsUtil.dp2px(230f)
                ? Math.max((int) (screen_height * 0.10), ToolsUtil.dp2px(72f))
                : (int) (screen_height * 0.10));
        int[] overlayBottomIds = {R.id.subtitle_card, R.id.danmaku_send_card,
                R.id.page_selector_card, R.id.quality_selector_card,
                R.id.viewpoint_selector_card, R.id.layout_speed};
        for (int overlayId : overlayBottomIds) {
            View overlay = findViewById(overlayId);
            if (overlay == null) continue;
            ViewGroup.LayoutParams lp = overlay.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                if (mlp.bottomMargin > maxOverlayBottom) {
                    mlp.bottomMargin = maxOverlayBottom;
                    overlay.setLayoutParams(mlp);
                }
            }
        }

        //「更多」展开的快速菜单行按可用宽度钳制（所有屏幕，不只圆屏）：功能一多就会把整行顶出屏幕
        clampQuickMenuWidth();

        if (screen_round) {
            if (needsRoundBottomTextClearance()) {
                // Anchor positions are only reliable after measurement, including on rotation.
                layout_control.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
                    if (!controlsShown && needsRoundBottomTextClearance()) positionBottomText(false, false);
                });
            }
            int padding = (int) (screen_width * 0.03);

            LinearLayout.LayoutParams progressParams = (LinearLayout.LayoutParams) seekbar_progress.getLayoutParams();
            progressParams.leftMargin = padding * 4;
            //右端要躲开右列按钮：旧值 padding*4 时轨道右端到 ~x340，压在 menu 按钮（圆屏左缘 ~x280）上
            //（2026-11-27 圆表实测 videoprogress [44,340] 与 menu_btn [280,332] 重叠）
            progressParams.rightMargin = ToolsUtil.dp2px(56f);
            seekbar_progress.setLayoutParams(progressParams);

            if (legacy_control_layout) {
                text_online.setPadding(0, 0, padding * 3, 0);
                text_progress.setPadding(padding * 3, 0, 0, 0);
            } else {
                // 侧键仍放在圆盘中段。时间条和在线人数用独立的中间区域，
                // 避免小圆屏加载中或倍速键出现时，侧键压住时间。
                int gap = ToolsUtil.dp2px(3f);
                text_progress.setPadding(padding * 3
                        + ToolsUtil.dp2px(4f + 28f) + gap, 0, 0, 0);
                text_online.setPadding(0, 0, padding * 4 + ToolsUtil.dp2px(4f + 26f) + gap, 0);
            }

            if (keepsRoundLiveTimeAboveControls()) insetRoundLiveTime();

            //「手动跳过」按钮同样要落在可视圆内：它是该档位下唯一的跳过入口，
            //漏掉它就会掉进圆角外的触控死角（其余控件都在这里做过内缩）
            View clipCard = findViewById(R.id.clip_skip_card);
            if (clipCard != null && clipCard.getLayoutParams() instanceof RelativeLayout.LayoutParams) {
                RelativeLayout.LayoutParams clipParams = (RelativeLayout.LayoutParams) clipCard.getLayoutParams();
                clipParams.rightMargin = padding * 3;
                //bottomMargin 交给 syncClipSkipPosition() 按"进度条顶"实测算（贴进度条），
                //这里若再写 padding*2 会把胶囊重新推离进度条
                clipCard.setLayoutParams(clipParams);
            }

            //弹层卡片（字幕/弹幕发送/选P/画质/查看点/倍速面板）在圆屏下同样内缩：
            //它们此前只有 6dp 水平边距 + 贴底，左右两角会伸到可视圆之外（X-07）
            int[] overlayCardIds = {R.id.subtitle_card, R.id.danmaku_send_card,
                    R.id.page_selector_card, R.id.quality_selector_card,
                    R.id.viewpoint_selector_card, R.id.layout_speed};
            int sideInset = (int) (screen_width * 0.08);
            for (int overlayCardId : overlayCardIds) {
                View overlayCard = findViewById(overlayCardId);
                if (overlayCard == null) continue;
                ViewGroup.LayoutParams cardLp = overlayCard.getLayoutParams();
                if (cardLp instanceof ViewGroup.MarginLayoutParams) {
                    ((ViewGroup.MarginLayoutParams) cardLp).setMargins(
                            sideInset, 0, sideInset, ((ViewGroup.MarginLayoutParams) cardLp).bottomMargin);
                    overlayCard.setLayoutParams(cardLp);
                }
            }

            //圆屏底排：屏底弦宽只有 ~130px，5 键必须上移并加宽侧边距才落在圆内。
            //旧版控制栏（1.3.9 XML）本来就是通栏灰条，只内缩一个 padding。
            int roundSidePadding = legacy_control_layout ? padding : padding * 6;
            bottom_buttons.setPadding(roundSidePadding, 0, roundSidePadding, padding);

            //圆屏上下边缘的弦宽放不下完整卡片：顶/底不铺卡片底，回到浮动控件。
            //底部 5 个键各自套圆形卡底（播放键仍是强调色圆底，在 applyPlayerVisualTheme 里覆盖）；
            //文字补一层柔和阴影，亮画面下才读得清。
            if (bottom_control != null && !legacy_control_layout) {
                bottom_control.setBackground(null);
                bottom_control.setPadding(0, 0, 0, 0);
                ViewGroup.LayoutParams bcLp = bottom_control.getLayoutParams();
                if (bcLp instanceof RelativeLayout.LayoutParams) {
                    ((RelativeLayout.LayoutParams) bcLp).setMargins(0, 0, 0, padding * 5);
                    bottom_control.setLayoutParams(bcLp);
                }
            }
            if (!legacy_control_layout) {
                int[] bottomBtnIds = {R.id.button_quality, R.id.button_sound_cut,
                        R.id.button_sound_add, R.id.button_page_selector};
                for (int bottomBtnId : bottomBtnIds) {
                    View bottomBtn = findViewById(bottomBtnId);
                    if (bottomBtn != null)
                        bottomBtn.setBackgroundResource(R.drawable.player_circle_bg);
                }
            }

            //左右两列同样内缩：圆形屏在 y≈100 处的可用弦宽只有 ~330px
            //旧版左列是贴边胶囊组（1.3.9 无左侧内缩），右列只缩一个 padding
            if (!legacy_control_layout) left_control.setPadding(padding * 3, 0, 0, 0);
            right_control.setPadding(0, 0, legacy_control_layout ? padding : padding * 4, 0);

            //左列改为「自适应高度 + 垂直居中」：原来它锚在 top 与 bottom_text_bar 之间，
            //圆屏底栏上移后该区间中心比屏幕中心高约 80px（466 表按底栏 15% 底边距估算），
            //第一颗按钮左上角会出圆被表圈裁掉；与右列共用屏幕中心后回到圆盘最宽的中段。
            //旧版（1.3.9）左列是贴边胶囊组，保持原锚点不动。
            if (!legacy_control_layout) {
                try {
                    RelativeLayout.LayoutParams lcParams =
                            (RelativeLayout.LayoutParams) left_control.getLayoutParams();
                    lcParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    lcParams.addRule(RelativeLayout.CENTER_VERTICAL);
                    lcParams.removeRule(RelativeLayout.BELOW);
                    lcParams.removeRule(RelativeLayout.ABOVE);
                    left_control.setLayoutParams(lcParams);
                } catch (Throwable e) {
                    Logu.e("round", "左侧按钮列圆屏布局调整失败: " + e.getMessage());
                }
            }
            //右列：圆表缩到 26dp（底排上移后 32dp 整列会压到最下面那颗按钮）；
            //旧版右列本身就是 28dp 方键、底排也不上移，按 1.3.9 保持原尺寸
            if (!legacy_control_layout) {
                int[] roundRightBtnIds = {R.id.danmaku_btn, R.id.rotate_btn, R.id.menu_btn};
                for (int roundRightBtnId : roundRightBtnIds) {
                    View roundBtn = findViewById(roundRightBtnId);
                    if (roundBtn == null) continue;
                    ViewGroup.LayoutParams rp = roundBtn.getLayoutParams();
                    rp.width = ToolsUtil.dp2px(26f);
                    rp.height = ToolsUtil.dp2px(26f);
                    roundBtn.setLayoutParams(rp);
                }
            }

            //右侧按钮列在圆屏上要保证"整列都落在可视圆内"：
            //原实现用 layout_below/layout_above 让它被上下横条精确夹取，高度吃紧时最后一个按钮会被裁掉
            //（顶栏在圆屏下要变两行、底栏要加下内边距，余量只剩十几像素）。改成自适应高度 + 垂直居中，
            //既不受上下横条挤压，也自然落在圆盘最宽的中段；同时给可横向滚动的菜单行加宽度上限，
            //避免它把整列一起顶出屏幕右缘
            try {
                RelativeLayout.LayoutParams rcParams = (RelativeLayout.LayoutParams) right_control.getLayoutParams();
                rcParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                rcParams.addRule(RelativeLayout.CENTER_VERTICAL);
                rcParams.removeRule(RelativeLayout.BELOW);
                rcParams.removeRule(RelativeLayout.ABOVE);
                right_control.setLayoutParams(rcParams);
                right_control.setClipChildren(false);

                int columnWidth = legacy_control_layout
                        ? ToolsUtil.dp2px(28f) + padding
                        : ToolsUtil.dp2px(26f) + padding * 4;
                int maxRowWidth = Math.max(screen_width - columnWidth - ToolsUtil.dp2px(8f), ToolsUtil.dp2px(56f));
                ViewGroup.LayoutParams rowParams = right_second.getLayoutParams();
                rowParams.width = maxRowWidth;
                right_second.setLayoutParams(rowParams);
            } catch (Throwable e) {
                Logu.e("round", "右侧按钮列圆屏布局调整失败: " + e.getMessage());
            }

            RelativeLayout.LayoutParams danmakuParams = (RelativeLayout.LayoutParams) mDanmakuView.getLayoutParams();
            danmakuParams.setMargins(0, padding * 3, 0, padding * 3);
            mDanmakuView.setLayoutParams(danmakuParams);

            text_subtitle.setMaxWidth((int) (screen_width * 0.65));

            //圆屏顶部同样不铺卡片（卡片四角会出圆）：改回浮动文字 + 1px 阴影，
            //横向按 6 倍 padding（≈18% 屏宽）内缩，标题限宽 64% 后居中，避免长标题被圆边裁掉。
            //旧版顶栏本来就没有悬浮卡底（1.3.9 是通栏渐变），阴影/限宽都是为了
            //配合新卡片的圆角，回退时按 1.3.9 只保留 7 倍侧边内缩。
            if (legacy_control_layout) {
                layout_top.setPadding(padding * 7, padding, padding * 7, 0);
            } else {
                layout_top.setBackground(null);
                layout_top.setPadding(padding * 6, padding, padding * 6, padding / 2);
                text_title.setMaxWidth((int) (screen_width * 0.64));
                text_title.setShadowLayer(3f, 0f, 1f, 0xCC000000);
                View roundClock = findViewById(R.id.player_clock);
                if (roundClock instanceof TextView)
                    ((TextView) roundClock).setShadowLayer(3f, 0f, 1f, 0xCC000000);
                if (batteryText != null)
                    batteryText.setShadowLayer(3f, 0f, 1f, 0xCC000000);
            }

            LinearLayout clockLayout = findViewById(R.id.clock_layout);
            clockLayout.setOrientation(LinearLayout.HORIZONTAL);
            RelativeLayout.LayoutParams clockLayoutParams = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clockLayoutParams.addRule(RelativeLayout.CENTER_HORIZONTAL);
            clockLayout.setLayoutParams(clockLayoutParams);

            RelativeLayout.LayoutParams titleParams = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            titleParams.addRule(RelativeLayout.BELOW, R.id.clock_layout);
            titleParams.topMargin = padding / 2;
            text_title.setLayoutParams(titleParams);
            text_title.setGravity(Gravity.CENTER);
            //顶栏的时钟已随 TextClock 一并删除（定位见上一段），圆屏这里不再需要给它补间距

            //right_control 的右侧内边距是在本分支里才加的，宽度上限要按新值再算一次
            clampQuickMenuWidth();
        }

        //底部按钮行窄屏收缩（1.3.3 反馈截图：小屏/「界面大小」放大后一排图标被屏幕左右
        //边缘裁掉）。该行是居中 wrap_content，放不下时两侧对称外溢、被物理边缘裁切；
        //按满编 5 键（菜单/音量-/播放/音量+/选P）算所需宽度，放不下就整行等比收缩，
        //宽度足够的屏幕保持原尺寸。必须放在圆屏 padding 之后：padding 会吃掉可用宽度
        //横屏矮屏（词典笔/点读笔）先压缩控制层，再走宽度收缩，否则高度不够时左右列会互压
        applyCompactLandscapeUi();
        fitBottomButtons();
        fitRightControl();
        alignSideColumns();

        //主题色统一收口：播放键圆底、进度条、面板滑块、发送键都用 ThemeManager.getPrimary()。
        //放在 fit 之后：圆屏分支可能刚把底键背景换成圆卡，这里再给播放键盖强调色圆底。
        applyPlayerVisualTheme();

        if ((!SharedPreferencesUtil.getBoolean("player_show_online", false)) || aid == 0 || cid == 0)
            text_online.setVisibility(View.GONE);

        //退出热区收窄到标题+返回箭头：整条顶栏可退时，点电量/时钟区域（圆屏下在正中）
        //也会直接退出播放页，弹幕编辑框打开时误触即丢（X-41）
        text_title.setOnClickListener(view -> finish());
        text_title.setClickable(true);
        //1.4.5：返回判定区从「标题 + 返回箭头」扩大为整块顶栏，
        //标题、时间、电量这一片点哪都能退（原来只有标题文字那一条能点，小屏上很难命中）。
        View playerTopBar = findViewById(R.id.top);
        if (playerTopBar != null) {
            playerTopBar.setOnClickListener(view -> finish());
            playerTopBar.setClickable(true);
        }
        //固定宽度返回热区：标题宽度=屏宽-clock_layout，1.2.9 加电量百分比后右侧块变宽，
        //标题可点范围跟着缩水；热区钉在左侧 72dp 不随右侧宽度变化。
        //圆屏模式下标题换行居中、左缘没有视觉锚点，隐藏该热区避免出现"看不见的退出区"
        //新版布局的高度由 XML 的 alignTop/alignBottom 跟随 top 卡片，不回写：
        //回写 0dp 子 View 会在首次测量时把 wrap_content 的 top 撑成整屏（1.3.0 控制面板消失同因）
        View backHot = findViewById(R.id.back_hot);
        if (backHot != null) {
            backHot.setOnClickListener(view -> finish());
            backHot.setVisibility(screen_round ? View.GONE : View.VISIBLE);
            //旧版布局（1.3.9 原样）里 back_hot 是 layout_height=0dp 的固定宽度热区，
            //高度靠这段监听器跟随顶栏回写；不补回来旧样式下左上角返回热区高度为 0，点不到。
            //回写的是"顶栏高度 - 顶栏纵向内边距"，不能直接写父高度，否则 wrap_content 的顶栏会
            //把内边距算两次而逐次长高（旧版顶栏若被塞了纵向内边距，一播放顶栏就往下跑）。
            //圆屏下 back_hot 已 GONE（GONE 子 View 不参与 layout，getHeight() 恒为 0，
            //回写守卫永不成立），该热区本来就不可见，注册监听只会造成每次布局都
            //setLayoutParams→requestLayout 的空转，因此圆屏不注册。
            if (legacy_control_layout && !screen_round && layout_top != null) {
                layout_top.addOnLayoutChangeListener(
                        (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                            //必须减掉顶栏自身的内边距：back_hot 是 top 的子 View，回写父高度时
                            //wrap_content 的 top 会把内边距再算一遍，形成"越量越高"的反馈回路
                            int hotHeight = bottom - top - v.getPaddingTop() - v.getPaddingBottom();
                            if (hotHeight <= 0 || backHot.getHeight() == hotHeight) return;
                            ViewGroup.LayoutParams hotParams = backHot.getLayoutParams();
                            hotParams.height = hotHeight;
                            backHot.setLayoutParams(hotParams);
                        });
            }
        }

        //电量/时间区域恢复点击退出（1.3.2 反馈：旧版本点击此区域也可以返回）。
        //仅非圆屏开放：X-41 记录的误触（弹幕编辑框打开时一点就丢）只存在于圆屏——
        //圆屏的电量区在顶部正中，保持不可点
        if (!screen_round) {
            View clockBack = findViewById(R.id.clock_layout);
            if (clockBack != null) clockBack.setOnClickListener(view -> finish());
        }

        //左侧纵列的小屏保护：底栏文字条每次重新布局（首次布局/旋转/字号或按钮显隐变化）都重算一次。
        //监听条容器而不是内部 TextView：TextView 的 top 相对条容器恒为 0，量不到可用高度
        View seekAnchor = bottom_text_bar != null ? bottom_text_bar : text_progress;
        if (seekAnchor != null)
            seekAnchor.addOnLayoutChangeListener((v, left, top, right, bottom,
                                                  oldLeft, oldTop, oldRight, oldBottom)
                    -> clampSeekColumnHeight());

        if (useTextureView()) {
            textureView = new TextureView(this);
            textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int i, int i1) {
                    if (legacyStartupSurfaceFallback) return;
                    if (mSurfaceTexture != surfaceTexture && ijkPlayer != null && isPrepared) {
                        surfaceNeedsRebind = true;
                    }
                    mSurfaceTexture = surfaceTexture;
                    onPlaybackSurfaceAvailable();
                }

                @Override
                public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int i, int i1) {
                    Logu.v("surfacetexture", "sizechanged");
                }

                @Override
                public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
                    if (surfaceTexture != mSurfaceTexture) return true;
                    Logu.v("surfacetexture", "destroyed");
                    mSurfaceTexture = null;
                    onPlaybackSurfaceLost();
                    if (ijkSurface != null) {
                        ijkSurface.release();
                        ijkSurface = null;
                    }
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {
                    if (surfaceTexture != mSurfaceTexture || ijkPlayer == null || !isPrepared) return;
                    hasTextureFrame = true;
                    if (firstFrameLoading.active()) updateFirstFrameLoading();
                    textureFrameSerial++;
                    cancelTextureResumeProbe();
                    if (pausedRepaintPlayer != ijkPlayer || !pausedRepaintWaitForTexture) return;
                    if (retainedPausedFrameTarget >= 0) {
                        if (!LegacyPausedFramePolicy.isNearTarget(retainedPausedFrameTarget,
                                ijkPlayer.getCurrentPosition())) return;
                        // Fresh texture + nearby native position; don't re-seek when Play is pressed.
                        foregroundRepaintResumePosition = -1;
                        finishPausedRepaint();
                    } else if (pausedRepaintSeekSettled) {
                        finishPausedRepaint();
                    }
                }
            });
            layout_video.addView(textureView, new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            installPlaybackSurfaceView();
        }

        btn_rotate.setOnClickListener(view -> {
            Logu.v("点击旋转按钮");
            screen_landscape = !screen_landscape;
            if (SharedPreferencesUtil.getBoolean("dev_player_rotate_software", false))
                softwareRotate();
            else
                safeSetRequestedOrientation(screen_landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        });

        findViewById(R.id.button_sound_add).setOnClickListener(view -> changeVolume(true));
        findViewById(R.id.button_sound_cut).setOnClickListener(view -> changeVolume(false));
        //单击 = 系统音量 ±1 档（老习惯不变）；长按 = 打开无极调音面板（0~100% 软件增益）
        findViewById(R.id.button_sound_add).setOnLongClickListener(view -> {
            showVolumePanel();
            return true;
        });
        findViewById(R.id.button_sound_cut).setOnLongClickListener(view -> {
            showVolumePanel();
            return true;
        });

        //±N 秒按钮
        if (button_seek_back != null)
            button_seek_back.setOnClickListener(view -> seekBySeconds(-1));
        if (button_seek_forward != null)
            button_seek_forward.setOnClickListener(view -> seekBySeconds(1));

        btn_menu.setOnClickListener(view -> {
            setQuickMenuOpened(!menu_opened);
            autohideReset();
        });

        videoPollButton = findViewById(R.id.video_poll_btn);
        if (videoPollButton != null) videoPollButton.setOnClickListener(view -> showVideoPoll());
        interactionBacktrackButton = findViewById(R.id.interaction_backtrack_btn);
        if (interactionBacktrackButton != null)
            interactionBacktrackButton.setOnClickListener(view -> rewindInteractionChoice());

        findViewById(R.id.jump_time_btn).setOnClickListener(view -> showJumpTimeDialog());
        View liveResync = findViewById(R.id.live_reconnect_btn);
        if (liveResync != null && LiveManualResync.supports(isLiveMode, isOnlineVideo, isThirdPartyPlayback)) {
            liveResync.setVisibility(View.VISIBLE);
            liveResync.setOnClickListener(view -> showLiveResyncDialog());
        }
        findViewById(R.id.sleep_timer_btn).setOnClickListener(view -> showSleepTimerDialog());
        View castButton = findViewById(R.id.cast_btn);
        if (castButton != null) castButton.setOnClickListener(view -> showCastDevices());

        layout_card_bg.setOnClickListener(view -> {
            layout_card_bg.setVisibility(View.GONE);
            card_subtitle.setVisibility(View.GONE);
            card_danmaku_send.setVisibility(View.GONE);
            card_page_selector.setVisibility(View.GONE);
            card_quality_selector.setVisibility(View.GONE);
            card_viewpoint_selector.setVisibility(View.GONE);
        });
        btn_danmaku_send.setOnClickListener(view -> {
            showFloatingCard(card_danmaku_send);
        });
        findViewById(R.id.danmaku_send).setOnClickListener(view1 -> {
            EditText editText = findViewById(R.id.danmaku_send_edit);
            String text = editText.getText().toString();
            if (text.isEmpty()) {
                MsgUtil.showMsg("不能发送空弹幕喵");
            } else {
                layout_card_bg.setVisibility(View.GONE);
                card_danmaku_send.setVisibility(View.GONE);
                final long targetAid = aid;
                final long targetCid = cid;
                final boolean live = isLiveMode;
                final int progress = video_now;

                CenterThreadPool.run(() -> {
                    try {
                        MsgUtil.showMsg("正在发送~");

                        //直播模式走 live msg/send（aid 存的是 roomid，见 LiveInfoActivity），
                        //无 progress/color 语义；普通视频仍走 dm/post
                        int result = live
                                ? DanmakuApi.sendLiveDanmaku(targetAid, text)
                                : DanmakuApi.sendVideoDanmakuByAid(targetCid, text, targetAid,
                                        progress, ToolsUtil.getRgb888(Color.WHITE), 1);

                        if (result == 0) {
                            MsgUtil.showMsg("发送成功喵~");
                            runOnUiThread(() -> {
                                if (destroyed || targetAid != aid || targetCid != cid || live != isLiveMode) return;
                                addDanmaku(text, Color.WHITE);
                                if (text.contentEquals(editText.getText())) editText.setText("");
                            });
                        } else
                            MsgUtil.showMsg("发送失败：" + result);
                    } catch (Exception e) {
                        e.printStackTrace();
                        MsgUtil.err(e);
                    }
                });
            }
        });
    }

    /**
     * 播放器视觉主题收口：强调色只在这一处读 {@link ThemeManager}。
     *
     * <p>只改“能看到”的东西：播放键圆底、进度条/滑块 tint、发送键底色、开关态图标颜色。
     * 不改任何状态位与点击逻辑。API 21 以下 continue 用 XML 里的默认粉兜底。
     */
    private void applyPlayerVisualTheme() {
        //旧版控制层（1.3.9）自带按钮底与进度条配色，这里一律不动：
        //播放键要的不是主题色圆底，是原来的方形图标 + ripple 反馈。
        if (legacy_control_layout) return;

        int primary = ThemeManager.getPrimary();

        if (btn_control != null) {
            GradientDrawable playBg = new GradientDrawable();
            playBg.setShape(GradientDrawable.OVAL);
            playBg.setColor(primary);
            btn_control.setBackground(playBg);
            //圆底没有 ripple 了，按压缩放补反馈（API23+）
            ToolsUtil.applyPressScale(btn_control);
        }

        if (Build.VERSION.SDK_INT >= 21) {
            ColorStateList primaryList = ColorStateList.valueOf(primary);
            if (seekbar_progress != null)
                seekbar_progress.setProgressTintList(primaryList);
            if (seekbar_speed != null) {
                seekbar_speed.setProgressTintList(primaryList);
                seekbar_speed.setThumbTintList(primaryList);
            }
            if (seekbar_volume != null) {
                seekbar_volume.setProgressTintList(primaryList);
                seekbar_volume.setThumbTintList(primaryList);
            }
        }

        View send = findViewById(R.id.danmaku_send);
        if (send instanceof TextView) {
            GradientDrawable sendBg = new GradientDrawable();
            sendBg.setCornerRadius(getResources().getDimension(R.dimen.card_round_new));
            sendBg.setColor(primary);
            send.setBackground(sendBg);
            ((TextView) send).setTextColor(0xFF262626);
        }
    }

    /**
     * 播放/暂停键的图标资源。
     *
     * <p>新版是 1.4.0 重绘的 {@code player_icon_*}（细描边），旧版控制层沿用 1.3.9 的
     * {@code btn_player_*}（粗实心）。两套图标的视觉重量不同，混用会让旧版通栏灰条上
     * 出现“新图标配旧底栏”的割裂感，所以按控制层样式二选一。
     */
    private int playIconRes(boolean playing) {
        if (legacy_control_layout)
            return playing ? R.drawable.btn_player_pause : R.drawable.btn_player_play;
        return playing ? R.drawable.player_icon_pause : R.drawable.player_icon_play;
    }

    /**
     * 播放器浮层面板进入：scrim 淡入 + 内部卡片轻微放大。
     * 只做 alpha/scale，时长走 DesignTokens（关闭界面动画时直接落终态）。
     */
    private void showPlayerPanel(View root) {
        hideBatteryAudioOffer();
        if (root == null) return;
        //面板必须盖在 qookie HUD / 边缘进度条之上：这三个 View 都是运行时 addView 到
        //control_layout 末尾的，Z 序高于 XML 里的倍速/音量面板，会导致「进度条图层跑到
        //调节倍速窗口之上」。显示面板时置顶一次即可（hide 后下次再 show 仍会置顶）。
        if (qookie_layout && root.getParent() instanceof ViewGroup)
            ((ViewGroup) root.getParent()).bringChildToFront(root);
        View card = root instanceof ViewGroup && ((ViewGroup) root).getChildCount() > 0
                ? ((ViewGroup) root).getChildAt(0) : root;
        root.animate().cancel();
        card.animate().cancel();
        root.setVisibility(View.VISIBLE);
        int duration = DesignTokens.duration(DesignTokens.DURATION_ENTER_MS);
        if (duration <= 0) {
            root.setAlpha(1f);
            card.setAlpha(1f);
            card.setScaleX(1f);
            card.setScaleY(1f);
            return;
        }
        root.setAlpha(0f);
        card.setAlpha(0f);
        card.setScaleX(0.96f);
        card.setScaleY(0.96f);
        root.animate().alpha(1f).setDuration(duration)
                .setInterpolator(DesignTokens.standard()).start();
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(duration)
                .setInterpolator(DesignTokens.decelerate()).start();
    }

    /** 与 showPlayerPanel 对称的退出：淡出后置 GONE，下一次进入重新从终态起 */
    private void hidePlayerPanel(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) return;
        View card = root instanceof ViewGroup && ((ViewGroup) root).getChildCount() > 0
                ? ((ViewGroup) root).getChildAt(0) : root;
        root.animate().cancel();
        card.animate().cancel();
        int duration = DesignTokens.duration(DesignTokens.DURATION_EXIT_MS);
        if (duration <= 0) {
            root.setVisibility(View.GONE);
            root.setAlpha(1f);
            card.setAlpha(1f);
            card.setScaleX(1f);
            card.setScaleY(1f);
            return;
        }
        root.animate().alpha(0f).setDuration(duration)
                .setInterpolator(DesignTokens.standard())
                .withEndAction(() -> {
                    root.setVisibility(View.GONE);
                    root.setAlpha(1f);
                }).start();
        card.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(duration)
                .setInterpolator(DesignTokens.standard())
                .withEndAction(() -> {
                    card.setAlpha(1f);
                    card.setScaleX(1f);
                    card.setScaleY(1f);
                }).start();
    }

    /** 播放器底部浮卡片（选集/画质/分段/字幕/弹幕发送）统一的进入动效 */
    private void showFloatingCard(View card) {
        hideBatteryAudioOffer();
        if (layout_card_bg == null || card == null) return;
        layout_card_bg.animate().cancel();
        card.animate().cancel();
        layout_card_bg.setVisibility(View.VISIBLE);
        card.setVisibility(View.VISIBLE);
        int duration = DesignTokens.duration(DesignTokens.DURATION_ENTER_MS);
        if (duration <= 0) {
            layout_card_bg.setAlpha(1f);
            card.setAlpha(1f);
            card.setScaleX(1f);
            card.setScaleY(1f);
            return;
        }
        layout_card_bg.setAlpha(0f);
        card.setAlpha(0f);
        card.setScaleX(0.96f);
        card.setScaleY(0.96f);
        layout_card_bg.animate().alpha(1f).setDuration(duration)
                .setInterpolator(DesignTokens.standard()).start();
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(duration)
                .setInterpolator(DesignTokens.decelerate()).start();
    }

    /**
     * 播放器开关态图标：开启=主题强调色，关闭=textwhite + alpha 0.5。
     *
     * <p>旧资源里“开启态”是写死的 B 站蓝；统一换成可着色矢量后用 SRC_IN 染成主题色。
     *
     * <p>旧版控制层不染色、也不降 alpha：1.3.9 的开关态图标是原色满不透明，
     * 染色属于 1.4.0 换肤的一部分，回退时一并回退（图标资源两版相同，清掉滤镜即等价）。
     */
    private void setPlayerToggleIcon(ImageView view, int resId, boolean active) {
        if (view == null) return;
        //矢量图标在 API<24 走 compat 入口；旧实现是 PNG，直接 setImageResource 没有兼容问题
        ToolsUtil.setVectorIcon(view, resId);
        if (legacy_control_layout) {
            view.clearColorFilter();
            view.setAlpha(1f);
            return;
        }
        view.setColorFilter(active
                        ? ThemeManager.getPrimary()
                        : ContextCompat.getColor(this, R.color.textwhite),
                PorterDuff.Mode.SRC_IN);
        view.setAlpha(active ? 1f : 0.5f);
    }

    /**
     * 弹幕开关按钮图标（用户反馈 1.4.9 起旧播放器"点一下变成新UI按钮且不会变色"）。
     *
     * <p>根因：旧版控制层原本用 mipmap 的 danmakuoff/danmakuon 两张图区分开关，
     * 后来统一走 {@link #setPlayerToggleIcon} 被换成了新版矢量 icon_danmaku_toggle，
     * 而 legacy 分支又 clearColorFilter 不染色——新图标靠颜色区分开关，清色后完全看不出
     * 开没开。修复：旧版用回旧版两张图（形状/笔画不同，一眼可辨），新版仍用矢量+主题色。
     */
    private void applyDanmakuButtonIcon() {
        if (btn_danmaku == null) return;
        if (legacy_control_layout) {
            btn_danmaku.setImageResource(isDanmakuVisible
                    ? R.mipmap.danmakuon : R.mipmap.danmakuoff);
            btn_danmaku.clearColorFilter();
            btn_danmaku.setAlpha(1f);
        } else {
            setPlayerToggleIcon(btn_danmaku, R.drawable.icon_danmaku_toggle, isDanmakuVisible);
        }
    }

    private String formatPlaybackProgress(int positionMs) {
        String duration = StringUtil.toTime(Math.max(0, video_all) / 1000);
        return StringUtil.toTime(Math.max(0, positionMs) / 1000) + "/" + duration;
    }

    private void initSeekbars() {
        seekbar_progress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @SuppressLint("SetTextI18n")
            @Override
            public void onProgressChanged(SeekBar seekBar, int position, boolean fromUser) {
                runOnUiThread(() -> {
                    String progress = formatPlaybackProgress(position);
                    if (!isLiveMode) text_progress.setText(progress);
                    if (qookieHud != null && fromUser) qookieHud.setProgressText(progress);
                });
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                seekGuard.beginDrag();
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                seekGuard.endDrag();
                if (isPrepared && !destroyed) {
                    //统一走 seekToPosition：暂停态下它会同步进度条/时间文字并记下待恢复位置
                    seekToPosition(seekbar_progress.getProgress());
                    autohideReset();
                }
            }
        });

        seekbar_speed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int position, boolean fromUser) {
                if (fromUser) {
                    text_newspeed.setText(speed_strs[position]);
                    text_speed.setText(speed_strs[position]);
                    //拖动过程中<b>只预览文字，不真正改速率</b>：从 1.0 拖到 2.0 会连续经过
                    //1.25/1.5/1.75/2.0，每格一次 ijkPlayer.setSpeed() 会在极短时间内反复改
                    //SoundTouch 的 tempo，切换处残留的采样延迟累积成常量偏移，松手后就是
                    //"倍速音画不同步"（2026-11-29 反馈）。松手时只应用最终值，
                    //与 PiliPlus 的倍速菜单"选中才 setRate"一致。
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                if (speedTimer != null)
                    speedTimer.cancel();
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                //速率只在松手时落一次：见 onProgressChanged 里的说明
                int position = seekBar.getProgress();
                applySpeed(speed_values[position], "倍速面板");
                //记住倍速：手动调速才落盘；长按 3x 与 onPrepared 的恢复（fromUser=false）不会走到这里
                if (SharedPreferencesUtil.getBoolean("player_speed_remember", false))
                    SharedPreferencesUtil.putFloat("player_speed_value", speed_values[position]);

                speedTimer = newTimerOrNull("倍速提示");
                if (speedTimer == null) {
                    layout_speed.setVisibility(View.GONE);
                    return;
                }
                TimerTask timerTask = new TimerTask() {
                    @Override
                    public void run() {
                        runOnUiThread(() -> layout_speed.setVisibility(View.GONE));
                    }
                };
                speedTimer.schedule(timerTask, 200);
            }
        });

        seekbar_volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                volumeGain = progress / 100f;
                applyVolumeGain();
                //拖动期间持续续期，松手后再留 4 秒方便看数值
                if (layout_volume != null) {
                    layout_volume.removeCallbacks(hideVolumePanel);
                    layout_volume.postDelayed(hideVolumePanel, 4000);
                }
                //拖动期间别让控制栏自动隐藏，否则面板会跟着一起消失
                autohideReset();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                if (layout_volume != null) layout_volume.removeCallbacks(hideVolumePanel);
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                persistVolumeGain();
            }
        });

        //点面板空白处收起（与倍速面板一致）
        layout_volume.setOnClickListener(view -> {
            layout_volume.removeCallbacks(hideVolumePanel);
            hideVolumePanel.run();
        });
    }

    //联动按键（P2）：播放器直接 extends Activity，不走 BaseActivity 的 dispatchKeyEvent，
    //此前绑定的实体键在播放页无效，与「软件处于前台时」的文案不符。这里补上同一入口；
    //只有用户明确绑定的键才会被消费，未绑定的键照常进入下面的音量/快进逻辑。
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null && KeyActionBinder.handle(this, event.getKeyCode(), event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        //调音面板打开时，音量键改成 1% 微调（1.4.5，
        //「无极调音支持通过按键进行微调」；开关在内置播放器设置里）
        if (isVolumePanelVisible()
                && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            float delta = keyCode == KeyEvent.KEYCODE_VOLUME_UP ? 0.01f : -0.01f;
            volumeGain = Math.max(0f, Math.min(1f, volumeGain + delta));
            applyVolumeGain();
            persistVolumeGain();
            if (layout_volume != null) {
                layout_volume.removeCallbacks(hideVolumePanel);
                layout_volume.postDelayed(hideVolumePanel, 4000);
            }
            return true;
        }
        //音量键（含 D-pad 上下）：短按系统音量 ±1 档 + 居中提示，按住 600ms 弹无极调音
        if (isPrepared && volumeKeyHelper != null && volumeKeyHelper.onKeyDown(keyCode, event))
            return true;
        if (isPrepared)
            switch (keyCode) {
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                    controlVideo();
                    break;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    seekToPosition(video_now - 10000L);   //D-pad 快退：主线程读原生锁有卡死风险
                    break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    seekToPosition(video_now + 10000L);
                    break;
            }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (isVolumePanelVisible()
                && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            return true;
        }
        if (volumeKeyHelper != null && volumeKeyHelper.onKeyUp(keyCode, event)) return true;
        return super.onKeyUp(keyCode, event);
    }

    /** 调音面板是否可见、且允许按键微调 */
    private boolean isVolumePanelVisible() {
        return layout_volume != null
                && layout_volume.getVisibility() == View.VISIBLE
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_VOLUME_KEY_ADJUST, true);
    }

    /**
     * 旋转表冠缩放画面（用户反馈 2026-11-07）。开关见 设置 → 实验室 →「表冠缩放视频」。
     *
     * <p>走的是与双指捏合同一个 scale 值（{@link ViewScaleGestureListener} 缩放的
     * {@code layout_video}），所以双击复位、1x~5x 的边界与现有手势完全一致。
     */
    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryScroll(event)) {
            if (qookieLocked) return true;
            // qookie 更多菜单展开时独占表冠：全局关闭时不滚动，也绝不透传到独立的视频缩放。
            // 保持更多列表原方向与连续灵敏度；仅关闭更多列表后才允许独立缩放设置生效。
            if (qookie_layout && qookieHud != null && qookieHud.isMoreOpened()) {
                if (com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryEnabled(this)) {
                    float axis = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.rotaryAxisValue(event);
                    if (axis != 0f) qookieHud.onCrownScroll(axis);
                }
                return true;
            }
        }
        if (com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryScroll(event)
                && SharedPreferencesUtil.getBoolean("ui_rotatory_video_zoom", false)
                && layout_video != null) {
            float axis = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.rotaryAxisValue(event);
            if (axis != 0f) {
                //灵敏度可调（用户反馈 2026-11-08）：每格缩放倍数读实验室设置，0 表示没设过 → 沿用原来的 1.08
                float step = SharedPreferencesUtil.getFloat("ui_rotatory_video_zoom_step", 0f);
                if (step <= 0f) step = 1.08f;
                step = Math.max(1.01f, Math.min(3f, step));
                float next = layout_video.getScaleX() * (axis > 0 ? step : 1f / step);
                next = Math.max(1f, Math.min(5f, next));
                layout_video.setScaleX(next);
                layout_video.setScaleY(next);
                videoMoveBy(0, 0);
                if (scaleGestureListener != null) scaleGestureListener.can_reset = next != 1.0f;
                autohideReset();
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    /**
     * 这一帧的播放器读数要不要被「钉在目标位置」挡住。
     *
     * <p>判据不看"过了多久"，而看<b>读数在哪一侧</b>：读数已贴住目标 → 已落地，接受；
     * 读数仍在起点那一侧（正向跳转还没前进到目标 / 反向跳转还没退到目标）→ 没落地，钉住；
     * 读数越过目标 → 播放器确实到了别处，接受。超过 {@link #SEEK_HOLD_MAX_MS} 也不再钉。
     */
    private boolean shouldHoldSeekPosition(int rawMs) {
        if (seekHoldTargetMs < 0) return false;
        if (SystemClock.elapsedRealtime() >= seekHoldUntilWall) return false;
        if (Math.abs(rawMs - seekHoldTargetMs) <= SEEK_HOLD_TOLERANCE_MS) return false;
        return seekHoldTargetMs >= seekHoldFromMs ? rawMs < seekHoldTargetMs : rawMs > seekHoldTargetMs;
    }

    private void beginSeekGrace(IjkMediaPlayer player) {
        long token = seekGuard.beginGrace();
        Handler handler = mainHandler;
        if (handler == null || !handler.postDelayed(() -> {
            if (!destroyed && player == ijkPlayer) seekGuard.finishGrace(token);
        }, DANMAKU_LANDING_GRACE_MS)) {
            seekGuard.finishGrace(token);
        }
    }

    private void seekToPosition(long position) {
        midstreamWatchdog.resetObservation();
        if (!isLiveMode && ijkPlayer != null && isPrepared) {
            finishPausedRepaint();
            foregroundRepaintResumePosition = -1;
            pausedLocalForegroundPlayer = null;
            if (position < 0) position = 0;
            int duration = video_all > 0 ? video_all : (int) Math.max(0, currentDurationMs());
            if (duration > 0 && position > duration) position = duration;

            // 暂停进度采样和纠偏；只允许本次跳转自己的回调结束宽限期。
            beginSeekGrace(ijkPlayer);

            //记录这一次跳转"还没落地"：progressChange 的 tick 会据此把读数钉住，
            //避免进度条先弹回拖动前、等解码器重定位完再跳（本地大文件/慢存储上尤其明显）
            seekHoldFromMs = video_now;
            seekHoldTargetMs = position;
            seekHoldUntilWall = SystemClock.elapsedRealtime() + SEEK_HOLD_MAX_MS;

            //用户主动跳转=新的一次 seek 会话：恢复落点校正额度，
            //否则一次误判会让本视频剩余时间全部不再纠偏
            landingCorrectionCount = 0;
            landingLastCorrectionDiff = 0;
            landingCorrectionDisabled = false;
            //跳转前后位置是跳变的，旧的音画差采样没有参考价值
            avDriftSampleTick = 0;
            avDriftStrikes = 0;

            dashCoreEvent("seek_requested", position, 0, 0);
            if(indexedDashCore!=null)indexedDashCore.seekTarget(position);
            if (isPlaying || isAudioOnlyMode) submitNativeSeek(ijkPlayer, position);
            seekDanmakuTo(position, "USER");
            updateVideoPollVisibility((int) position);

            //播放中由 progressTimer 每 250ms 刷新进度条；它遇到 !isPlaying 会直接 early-return，
            //所以暂停态跳转后进度条、时间文字和画面都不会动——用户看到的就是"提示跳转了、进度没变"，
            //而且下一次横滑仍按旧位置算起点，越滑越偏。这里手动同步一次 UI 并强解一帧
            if (!isPlaying) {
                pendingPausedSeekMs = position;
                video_now = (int) position;
                video_now_last = video_now;
                final int uiPos = (int) position;
                runOnUiThread(() -> {
                    if (destroyed) return;
                    if (!isLiveMode) seekbar_progress.setProgress(uiPos);   //进度条的监听器会同步时间文字
                    else text_progress.setText(StringUtil.toTime(uiPos / 1000));
                });
                repaintPausedFrame();
            } else {
                pendingPausedSeekMs = -1;
            }
        }
    }

    /**
     * 跳转弹幕时间轴。
     * DanmakuView.seekTo 内部要求 handler 已 prepared，否则静默丢弃——弹幕还在下载时必然如此，
     * 因此这里记住目标位置，由 streamDanmaku 的 prepared 回调补做，保证断点续播弹幕与视频对齐。
     */
    private void seekDanmakuTo(long positionMs) {
        seekDanmakuTo(positionMs, "OTHER");
    }

    /**
     * 跳转弹幕时间轴，并记录**来源**。
     *
     * <p>来源是排查"弹幕消失"的关键：每一次 seek 都会让 DFM 清一次屏，
     * 只有知道是谁在跳、跳了几次，才能判断用户看到的是"纠偏抖动"还是"引擎停摆"。
     */
    private void seekDanmakuTo(long positionMs, String source) {
        if (!hasDanmaku || mDanmakuView == null) {
            Logu.w("弹幕跳转", "跳过 source=" + source + " pos=" + positionMs
                    + " hasDanmaku=" + hasDanmaku + " view=" + (mDanmakuView != null));
            return;
        }
        if (positionMs < 0) positionMs = 0;
        if (danmakuFeedMode) {
            //位置驱动：只清屏 + 重整游标，绝不碰引擎时钟（动它就会累积 mSpeedOffset 且无法回退）。
            //补投交给下一个 250ms tick：clearDanmakusOnScreen 是投递到 DFM 线程的异步消息，
            //这里立刻 addDanmaku 会被随后到达的清屏消息一起抹掉。
            resetDanmakuTick();
            if (danmakuFeeder != null) danmakuFeeder.reset(positionMs);
            danmakuFeedWarmup = true;
            if (mDanmakuView.isPrepared()) {
                pendingDanmakuSeekMs = -1;
                //两步都要做：removeAllDanmakus 清台账侧（danmakuList），否则旧弹幕会在下一帧
                //被 drawDanmakus 的窗口重新捞回屏幕；clearDanmakusOnScreen 清渲染器与当前屏集合
                mDanmakuView.removeAllDanmakus(true);
                mDanmakuView.clearDanmakusOnScreen();
                Logu.w("弹幕跳转", "source=" + source + " pos=" + positionMs + " 位置驱动：清屏并重整游标");
            } else {
                pendingDanmakuSeekMs = positionMs;
                Logu.w("弹幕跳转", "source=" + source + " pos=" + positionMs + " 引擎未就绪，记录待补投");
            }
            pauseDanmakuIfUserPaused();
            return;
        }
        //主动跳转后先进入冷却：播放器 seek 需要时间才真正到位，期间不能反过来把弹幕拉回旧位置
        lastDanmakuSyncMs = System.currentTimeMillis();
        //同时打开落点校正窗口：ijk 关键帧落点与请求位置的偏差由窗口期内的 tick 尽快修正
        danmakuLandingCheckUntil = lastDanmakuSyncMs + DANMAKU_LANDING_WINDOW_MS;
        resetDanmakuTick();
        if (mDanmakuView.isPrepared()) {
            //已经 prepared 就当场生效；pending 必须清掉，否则下次 reload 的 prepared 回调
            //会拿这个过期位置再跳一次（切P/换清晰度后弹幕莫名跳回旧位置就是这个原因）
            pendingDanmakuSeekMs = -1;
            Logu.w("弹幕跳转", "source=" + source + " pos=" + positionMs
                    + " 弹幕时钟=" + safeDanmakuTime() + " 播放位置=" + video_now
                    + " userPaused=" + userPaused);
            mDanmakuView.seekTo(positionMs);
        } else {
            Logu.w("弹幕跳转", "source=" + source + " pos=" + positionMs + " 引擎未就绪，挂起到 prepared");
            //handler 还没 prepared，seekTo 会被 DanmakuView 直接丢弃，等 prepared 回调补做
            pendingDanmakuSeekMs = positionMs;
        }
        //DFM 的 seekTo 在 DrawHandler 里会落到 RESUME 分支（SEEK_POS → RESUME），
        //暂停态下等于把弹幕又跑起来了，必须立刻压回去
        pauseDanmakuIfUserPaused();
    }

    /**
     * 启动弹幕引擎（并把零点对齐到指定位置）。
     *
     * <p><b>为什么必须显式调用</b>：DFM 的 {@code prepare(parser, config)} 只装载解析器，
     * 不会启动渲染循环——{@code DrawHandler} 的 PREPARE 分支只做 prepare + 回调，
     * 真正跑起来要 START（{@code DanmakuView.start}）打进 RESUME 分支才行。所以"装载了弹幕文件"
     * 与"弹幕在画"之间差一次 start。
     *
     * <p><b>为什么第三方源必须补这一次</b>：第三方源没有 {@code danmaku_url}，
     * 进入播放页时 {@code hasDanmaku} 是 false，{@code onPrepared} 里那次启动会被条件挡掉；
     * 而弹幕要等播放器 prepared 之后才异步拉回来，两者顺序天然错开。
     *
     * @param anchorMs 弹幕零点（毫秒）；<b>-1 表示按 B 站续播记忆自动决定</b>，
     *                 第三方源应传当前播放位置
     */
    private void startDanmakuEngine(long anchorMs) {
        if (mDanmakuView == null) return;
        long danmakuAnchor = anchorMs;
        if (danmakuAnchor < 0) {
            //零点必须跟播放器对齐：无参 start() 内部等价于 start(0)，会把弹幕零点定在
            //"DFM 准备好的那一刻"；弹幕下载/解析慢于取流时，整场就固定偏后（见 DanmakuView.start）
            danmakuAnchor = 0;
            if (!isLiveMode && progress_history > 5
                    && SharedPreferencesUtil.getBoolean("player_from_last", true)) {
                danmakuAnchor = progress_history;
            }
        }
        Logu.w("弹幕控制", "start 锚点=" + danmakuAnchor + "ms（progress_history="
                + progress_history + "）引擎就绪=" + mDanmakuView.isPrepared());
        mDanmakuView.start(danmakuAnchor);
        //起播时 isPlaying 还是 false（onPrepared 末尾才置 true），只有用户主动暂停过才需要压回去
        pauseDanmakuIfUserPaused();
    }

    /**
     * 暂停态下把弹幕绘制线程压回暂停。
     *
     * <p>DFM 的 {@code start()} 与 {@code seekTo()} 在 DrawHandler.handleMessage 里都会顺带执行
     * RESUME 分支（quitFlag=false、重建 mTimeBase、启动绘制线程），所以任何"对齐时间轴"的操作
     * 都会在用户暂停时把弹幕重新跑起来——这就是"暂停之后弹幕继续滚动"的根因。
     */
    private void pauseDanmakuIfUserPaused() {
        if (userPaused && hasDanmaku && mDanmakuView != null) {
            mDanmakuView.pause();
            Logu.w("弹幕控制", "pause(用户暂停后压回) 弹幕时钟=" + safeDanmakuTime());
        }
    }

    /** 解析器实际拿到的弹幕条数；-1=拿不到集合，-2=抛异常。 */
    private static int danmakuCount(BaseDanmakuParser parser) {
        try {
            IDanmakus danmakus = parser == null ? null : parser.getDanmakus();
            return danmakus == null ? -1 : danmakus.size();
        } catch (Throwable t) {
            return -2;
        }
    }

    /** 读 DFM 时钟；view 为空或抛异常时返回 -1，供日志与看门狗判空。 */
    private long safeDanmakuTime() {
        IDanmakuView view = mDanmakuView;
        if (view == null) return -1;
        try {
            return view.getCurrentTime();
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 弹幕 5 秒心跳：只打日志，不改状态。
     *
     * <p>一条日志就能区分两类现场：**弹幕时钟不动**（引擎暂停/停摆，E1）与
     * **弹幕时钟在走但屏幕是空的**（隐藏态或渲染窗口错位，E2）。
     */
    private void maybeDanmakuHeartbeat(long playerPositionMs, boolean engineNotPrepared) {
        long now = System.currentTimeMillis();
        if (dmHeartbeatAt != 0 && now - dmHeartbeatAt < DM_HEARTBEAT_INTERVAL_MS) return;
        dmHeartbeatAt = now;
        long clock = engineNotPrepared ? -1 : safeDanmakuTime();
        Logu.w("弹幕心跳", "播放位置=" + playerPositionMs + " 弹幕时钟=" + clock
                + " 差值=" + (clock < 0 ? "n/a" : String.valueOf(playerPositionMs - clock))
                + " 引擎就绪=" + !engineNotPrepared
                + " 播放中=" + isPlaying + " 用户暂停=" + userPaused
                + " 缓冲暂停=" + danmakuPausedByBuffering
                + " 可见=" + isDanmakuVisible + " 已自愈=" + dmWatchdogCount);
    }

    /**
     * 弹幕停摆看门狗：播放中、弹幕可见、引擎已就绪，但**弹幕时钟连续 3 秒不前进**时，
     * 自动执行一次"开关弹幕按钮"做的同一套动作（show + seek）。
     *
     * <p>为什么这样能救：{@code show()} 会走 {@code SHOW_DANMAKUS} → {@code drawTask.requestClear()}，
     * 把 DFM 的隐藏态 {@code mIsHidden} 清掉；{@code seekTo()} 走 {@code SEEK_POS → RESUME}，
     * 重建 {@code mTimeBase} 并重启更新线程。二者合起来覆盖"暂停卡死"与"隐藏卡死"两种状态。
     *
     * <p>限流：60 秒冷却、每视频最多 5 次——看门狗是兜底，不是每秒钟硬 seek。
     */
    private void checkDanmakuWatchdog(long playerPositionMs) {
        long clock = safeDanmakuTime();
        if (clock < 0) return;
        long now = System.currentTimeMillis();
        if (dmClockLastMs != clock) {
            dmClockLastMs = clock;
            dmClockStallSince = 0;
            return;
        }
        if (dmClockStallSince == 0) {
            dmClockStallSince = now;
            return;
        }
        if (now - dmClockStallSince < DM_CLOCK_STALL_MS) return;
        if (dmWatchdogCount >= DM_WATCHDOG_MAX_TIMES) return;
        if (dmWatchdogLastAt != 0 && now - dmWatchdogLastAt < DM_WATCHDOG_COOLDOWN_MS) return;

        dmWatchdogCount++;
        dmWatchdogLastAt = now;
        long stalledMs = now - dmClockStallSince;
        dmClockStallSince = 0;
        Logu.w("弹幕看门狗", "弹幕时钟停摆 " + stalledMs + "ms（播放位置=" + playerPositionMs
                + " 弹幕时钟=" + clock + "），执行 show+seek 自愈，第 " + dmWatchdogCount + " 次");
        try {
            mDanmakuView.show();
        } catch (Throwable t) {
            Logu.e("弹幕看门狗", "show 失败: " + t);
        }
        seekDanmakuTo(playerPositionMs, "WATCHDOG");
    }

    /**
     * 弹幕时间轴的纠偏（250ms tick，后台线程）。
     *
     * <p>只在两类情况下动时间轴，其余一律不碰——每动一次用户都会看到"弹幕整体跳一下"：
     * <ol>
     *   <li><b>卡顿恢复</b>：DFM 的时钟是墙钟驱动的，画面缓冲时它照走；恢复播放后整场就多走
     *       一段，而且不会自己回来。这个 tick 只在播放位置变化时才跑，所以"墙钟过了很久、
     *       播放位置却几乎没变"就等于中间卡过，按当前播放位置重 base 一次即可。</li>
     *   <li><b>极端偏差兜底</b>：>2s 且连续 3 秒都成立，才纠一次，20 秒冷却。</li>
     * </ol>
     *
     * <p>以前的实现是"绝对偏差 >800ms 就 seek"，结果时间轴只要有一点点系统性偏移就被每 2 秒
     * 拽一次，表现为"每隔几秒弹幕整体右跳一下"，已废弃。
     *
     * <p>只允许在后台定时任务里读播放器位置，绝不能在 DFM 的线程里读（见 updateTimer 的注释）。
     */
    private void syncDanmakuIfDrifted(long playerPositionMs) {
        if (danmakuFeedMode) {
            //位置驱动：没有第二套时钟，就没有可纠的偏差。这里只按位置投放，并保留心跳用于诊断。
            //卡顿/缓冲/倍速都走这条路径，全部不需要 seek。
            if (isPrepared && isPlaying && !seekGuard.isSeeking()) {
                IDanmakuView view = mDanmakuView;
                if (view != null && view.isPrepared()) {
                    feedDanmaku(playerPositionMs);
                    maybeDanmakuHeartbeat(playerPositionMs, false);
                }
            }
            return;
        }
        if (!isPrepared || !isPlaying || seekGuard.isSeeking() || !isDanmakuVisible) {
            resetDanmakuTick();
            return;
        }
        //未 prepared 时 getCurrentTime 固定返回 0，会误判；这种情况由 pendingDanmakuSeekMs 兜底
        if (!hasDanmaku || mDanmakuView == null) return;
        if (!mDanmakuView.isPrepared()) {
            //引擎没就绪：心跳照打（这正是"弹幕装载失败"的现场），但不做纠偏与自愈
            maybeDanmakuHeartbeat(playerPositionMs, true);
            return;
        }
        maybeDanmakuHeartbeat(playerPositionMs, false);
        //看门狗只在真正看画面时介入：听视频/后台时弹幕层不可见，时钟本来就不该走
        if (!isAudioOnlyMode && !inBackground) checkDanmakuWatchdog(playerPositionMs);

        long now = System.currentTimeMillis();

        //---------- 卡顿恢复 ----------
        if (lastDanmakuTickPos < 0) {
            lastDanmakuTickPos = playerPositionMs;
            lastDanmakuTickWall = now;
            return;
        }
        long wallGap = now - lastDanmakuTickWall;
        long posGap = playerPositionMs - lastDanmakuTickPos;
        lastDanmakuTickPos = playerPositionMs;
        lastDanmakuTickWall = now;
        //tick 长时间没跑（暂停、缓冲、切页、隐藏弹幕）说明这期间时间轴由 pause/resume 那条链路负责，
        //这里只重新建立基线，不要再补一次 seek——否则每次暂停恢复、缓冲结束都会看到弹幕抖一下
        if (wallGap > 2000) {
            return;
        }
        //正常情况下 250ms 一个 tick，墙钟与播放位置同步前进；缓冲时位置停住、墙钟照走，
        //差值就是这段卡顿被弹幕时钟"白走"掉的时间（阈值 400ms 只为吃掉 tick 抖动）。
        //posGap < 0（用户往回跳）不算卡顿，否则每次后退都会紧跟一次多余的 seek
        if (posGap >= 0 && wallGap - posGap > 400) {
            //卡顿期间 DFM 大多已被 BUFFERING 事件正确暂停、时钟没偏（真机观测到启动期 431ms
            //"卡顿"的误触发，白清一次屏）。先实测两个时钟的差，没偏就不纠
            long danmakuTimeStall = mDanmakuView.getCurrentTime();
            if (Math.abs(playerPositionMs - danmakuTimeStall) > DANMAKU_REALIGN_MIN_DRIFT_MS) {
                Logu.w("弹幕同步", "检测到卡顿 " + (wallGap - posGap) + "ms，按播放位置重对齐到 "
                        + playerPositionMs + "ms");
                seekDanmakuTo(playerPositionMs, "STALL");
            }
            return;
        }

        //---------- seek 落点校正 ----------
        //只在 seek 后的短窗口内做：偏差来源明确（ijk 关键帧落点 vs 弹幕对齐的请求位置，
        //真机实测可达 3s 以上），不必等 20s 冷却的极端偏差兜底。
        //能走到这里说明播放位置正在真实推进（tick 门控了位置变化），宽限期内除外——
        //seekTo 返回后旧解码流水线还会推进几百毫秒，那不是落点，拿去对齐会把弹幕拽回过去
        long sinceSync = now - lastDanmakuSyncMs;
        if (!landingCorrectionDisabled && sinceSync >= DANMAKU_LANDING_GRACE_MS
                && now < danmakuLandingCheckUntil) {
            long danmakuTimeLanding = mDanmakuView.getCurrentTime();
            long landingDiff = playerPositionMs - danmakuTimeLanding;
            if (Math.abs(landingDiff) > DANMAKU_REALIGN_MIN_DRIFT_MS) {
                if (landingCorrectionCount >= DANMAKU_LANDING_MAX_CORRECTIONS) {
                    //连纠仍未收敛，且每次纠完都在 1 秒内回到同一量级：这条偏移 seek 修不掉
                    disableLandingCorrection(landingDiff, "已连纠 " + landingCorrectionCount + " 次仍不收敛");
                    return;
                }
                //第一次纠偏之后又出现"同号、量级相近"的偏差 = 修好了立刻复原，不必再试第二次
                if (landingCorrectionCount > 0 && isSameDrift(landingDiff, landingLastCorrectionDiff)) {
                    disableLandingCorrection(landingDiff, "纠偏后立刻复现同一量级偏差（上次 "
                            + landingLastCorrectionDiff + "ms）");
                    return;
                }
                Logu.w("弹幕校正", "seek 落点偏差 " + landingDiff + "ms（弹幕=" + danmakuTimeLanding
                        + "，player=" + playerPositionMs + "），按实际落点重新对齐（第 "
                        + (landingCorrectionCount + 1) + " 次）");
                realignToLanding(playerPositionMs, landingDiff);
                return;
            }
        }

        //---------- 极端偏差兜底 ----------
        long danmakuTime = mDanmakuView.getCurrentTime();
        long diff = playerPositionMs - danmakuTime;
        if (now - lastDanmakuDiagMs >= 5000) {
            long playerDelta = lastDanmakuDiagPlayer < 0 ? -1 : playerPositionMs - lastDanmakuDiagPlayer;
            long danmakuDelta = lastDanmakuDiagDanmaku < 0 ? -1 : danmakuTime - lastDanmakuDiagDanmaku;
            long wallDelta = lastDanmakuDiagMs == 0 ? -1 : now - lastDanmakuDiagMs;
            lastDanmakuDiagMs = now;
            lastDanmakuDiagPlayer = playerPositionMs;
            lastDanmakuDiagDanmaku = danmakuTime;
            Logu.d("弹幕同步", "player=" + playerPositionMs + " danmaku=" + danmakuTime
                    + " diff=" + diff + "ms | 增量 player=" + playerDelta
                    + " danmaku=" + danmakuDelta + " wall=" + wallDelta
                    + " speed=" + currentSpeed);
        }
        if (Math.abs(diff) <= DANMAKU_EXTREME_DRIFT_MS) {
            danmakuExtremeTickCount = 0;
            return;
        }
        //这条偏移已判定为"seek 修不掉"（见 disableLandingCorrection）：极端兜底也别去碰它，
        //否则会退化成"每 20 秒清一次屏"
        if (landingCorrectionDisabled && isSameDrift(diff, landingLastCorrectionDiff)) {
            danmakuExtremeTickCount = 0;
            return;
        }
        if (++danmakuExtremeTickCount < DANMAKU_EXTREME_CONFIRM) return;
        danmakuExtremeTickCount = 0;
        if (now - lastDanmakuSyncMs < DANMAKU_EXTREME_COOLDOWN_MS) return;
        Logu.w("弹幕校正", "极端偏差 " + diff + "ms（danmaku=" + danmakuTime
                + "，player=" + playerPositionMs + "），重新对齐");
        seekDanmakuTo(playerPositionMs, "EXTREME");
    }

    /** 落点校正专用入口：除了对齐，还要记住"这是第几次纠"与"纠前偏差多大"（供止损判断） */
    private void realignToLanding(long positionMs, long diffMs) {
        int previous = landingCorrectionCount;
        landingLastCorrectionDiff = diffMs;
        seekDanmakuTo(positionMs, "LANDING");
        landingCorrectionCount = previous + 1;
    }

    /**
     * 两次偏差是否属于"同一条修不掉的偏移"：同号、量级相近（差 ≤ 25%，至少 1 秒容差）。
     *
     * <p>真机实测那种"恒定超前 41 秒"每次纠完 1 秒内就回到同一量级，靠这个判定停手。
     */
    private static boolean isSameDrift(long current, long previous) {
        if (previous == 0 || current == 0) return false;
        if ((current > 0) != (previous > 0)) return false;
        long tolerance = Math.max(1000L, Math.abs(previous) / 4);
        return Math.abs(Math.abs(current) - Math.abs(previous)) <= tolerance;
    }

    /**
     * 本视频内停用落点校正。
     *
     * <p>触发条件是"纠完立刻复现同一量级偏差"或"连纠到上限仍不收敛"：说明这台设备上
     * {@code DanmakuView.getCurrentTime()} 读到的时钟与 {@code seekTo()} 修正的不是同一个源，
     * 继续纠的唯一效果就是每 0.5~1.5 秒把整屏弹幕清一次（用户看到的是"弹幕一闪一闪"）。
     * 换视频 / 换 P / 换清晰度都会重新走 {@code streamDanmaku}，届时自动恢复。
     */
    private void disableLandingCorrection(long diffMs, String reason) {
        landingCorrectionDisabled = true;
        Logu.w("弹幕校正", "停用落点校正：偏差 " + diffMs + "ms，" + reason
                + "；本视频内不再用 seek 修弹幕时钟（换P/换清晰度后恢复）");
    }

    /** 清掉卡顿检测的基线（暂停/跳转/隐藏弹幕后重新开始采样） */
    private void resetDanmakuTick() {
        lastDanmakuTickPos = -1;
        lastDanmakuTickWall = 0;
        danmakuExtremeTickCount = 0;
        //跨过一次 seek 的增量没有诊断意义（播放位置是跳变的），下一次采样只重建基线
        lastDanmakuDiagPlayer = -1;
        lastDanmakuDiagDanmaku = -1;
    }

    /**
     * 当前倍速。读的是缓存字段而不是 SeekBar：{@code prepared()} 回调跑在弹幕线程上，
     * 跨线程读 View 属于未定义行为（个别 ROM 会直接抛异常）。
     */
    private float currentPlayerSpeed() {
        float speed = currentSpeed;
        return speed > 0 ? speed : 1.0f;
    }

    /**
     * 统一改倍速：播放器与弹幕必须同步改，并在日志里留一条。
     *
     * <p>诊断用（定位"弹幕时钟比画面跑得快"时，靠这条日志判断倍速有没有同步上），可整段删。
     */
    private void applySpeed(float speed, String source) {
        currentSpeed = speed;
        if (ijkPlayer != null) ijkPlayer.setSpeed(speed);
        if (danmakuFeedMode) {
            //位置驱动：引擎时钟恒 1.0——把倍速喂给时钟会累积 mSpeedOffset 且无法回退
            //（见 DrawHandler.syncTimer），这正是之前"弹幕整屏消失又出现"的根源。
            //"弹幕跟随视频倍速"改用滚动时长因子实现，只改飞行时长、不碰时间轴。
            applyDanmakuScrollSpeed(speed);
        } else if (mDanmakuView != null) {
            mDanmakuView.setSpeed(speed);
        }
        Logu.d("倍速", source + " -> " + speed + "x（弹幕"
                + (danmakuFeedMode ? "时钟 1.0x + 滚动时长 ×" + speed + "）" : "时钟同步）"));
        //旧速率下的 AVDIFF 采样作废：新速率要几百毫秒才在音频输出里生效，
        //拿切换瞬间的旧基线判漂移必然误判
        avDriftSampleTick = 0;
        avDriftStrikes = 0;
    }

    /**
     * 倍速音画漂移守护。
     *
     * <p>PiliPlus 用 mpv，倍速下靠 {@code autosync=30} + {@code video-sync=display-resample}
     * 让引擎持续把画面时钟拉回音频主时钟；ijkplayer 没有等价开关，但把同一个量暴露成了属性
     * {@code FFP_PROP_FLOAT_AVDIFF}（{@code ffp->stat.avdiff}，见 ijk 源码 {@code compute_target_delay}）。
     * 这里在 Java 侧补一个低频看门狗：连续两次采样都超出 300ms 才判定真漂移，
     * 再"原地 seek"让两路时钟一起重置。
     *
     * <p>为什么不学 mpv 做平滑纠偏：ijk 的纠偏只发生在帧调度里（超前丢帧、滞后拉长），
     * 而 SoundTouch 在倍速切换处残留的采样延迟是<b>常量偏移</b>，帧调度拉不回来；
     * 只有 seek 能清空音频输出缓冲，让音视频从同一关键帧重新起算。
     *
     * <p>只在倍速 ≠ 1x、非直播、非纯音频模式下生效：1x 没有 SoundTouch 参与，误伤没有收益。
     */
    private void maybeResyncAvDrift(int positionMs, IjkMediaPlayer player, long generation) {
        IndexedDashSeekQueue q = indexedDashSeekQueue;
        if (isLiveMode || isAudioOnlyMode || !isPlaying || seekGuard.isSeeking()
                || (q != null && indexedDashSeekPlayer == player && q.isAwaitingNative())) {
            avDriftStrikes = 0;
            return;
        }
        if (Math.abs(currentPlayerSpeed() - 1.0f) < 0.001f) {
            avDriftStrikes = 0;
            return;
        }
        if (++avDriftSampleTick < AV_DRIFT_SAMPLE_TICKS) return;
        avDriftSampleTick = 0;

        float diff = readAvDiffSec();
        if (Float.isNaN(diff) || Float.isInfinite(diff)) {
            avDriftStrikes = 0;
            return;
        }
        if (Math.abs(diff) < AV_DRIFT_RESYNC_SEC) {
            if (avDriftStrikes > 0) Logu.d("倍速", "音画错位已回落：" + diff + "s");
            avDriftStrikes = 0;
            return;
        }
        if (++avDriftStrikes < AV_DRIFT_STRIKES_TO_FIX) {
            Logu.w("倍速", "音画错位 " + diff + "s（第 " + avDriftStrikes + " 次采样，继续观察）");
            return;
        }
        long now = System.currentTimeMillis();
        if (avDriftLastFixWall > 0 && now - avDriftLastFixWall < AV_DRIFT_RESYNC_COOLDOWN_MS) {
            //已经纠过一次、还在冷却期：先记一笔，冷却结束后的下一次采样再决定。
            //strikes 清零而不是继续累加，否则冷却一结束就会立刻再 seek 一次
            avDriftStrikes = 0;
            Logu.w("倍速", "音画错位 " + diff + "s，距上次纠偏不足 "
                    + AV_DRIFT_RESYNC_COOLDOWN_MS / 1000 + "s，暂不动手");
            return;
        }
        avDriftStrikes = 0;
        final int target = Math.max(0, positionMs);
        Logu.w("倍速", "音画错位 " + diff + "s 持续 " + AV_DRIFT_STRIKES_TO_FIX
                + " 次采样，原地 seek 到 " + target + "ms 重置时钟");
        runOnUiThread(() -> {
            if (destroyed || player != ijkPlayer || !isPrepared || !isPlaying
                    || userPaused || !seekGuard.isSettled(generation)) return;
            IndexedDashSeekQueue activeQueue = indexedDashSeekQueue;
            if (activeQueue != null && indexedDashSeekPlayer == player && activeQueue.isAwaitingNative()) return;
            //不走 seekToPosition：它会清空并重拉弹幕，而这里只修 A/V，不该打断弹幕
            avDriftLastFixWall = now;
            beginSeekGrace(player);
            submitNativeSeek(player, target);
        });
    }

    /**
     * 读取 ijk 的 A/V 时钟差（秒，正=画面超前音频）。
     *
     * <p>{@code _getPropertyFloat} 在 ijkplayer-java 里是 private native：本仓库规定
     * {@code ijkplayer-java} 原样不改，所以用反射取。属性 id 不可用时 native 返回传入的
     * 默认值 {@code NaN}，看门狗会静默跳过——旧版 .so 上没有这个属性也不会误判。
     */
    private float readAvDiffSec() {
        IjkMediaPlayer player = ijkPlayer;
        if (player == null) return Float.NaN;
        if (!ijkPropFloatLookupDone) {
            ijkPropFloatLookupDone = true;
            try {
                java.lang.reflect.Method m = IjkMediaPlayer.class.getDeclaredMethod(
                        "_getPropertyFloat", int.class, float.class);
                m.setAccessible(true);
                ijkPropFloatMethod = m;
            } catch (Throwable t) {
                Logu.w("倍速", "无法读取 AVDIFF，自动纠偏停用：" + t);
            }
        }
        if (ijkPropFloatMethod == null) return Float.NaN;
        try {
            Object v = ijkPropFloatMethod.invoke(player, IJK_PROP_FLOAT_AVDIFF, Float.NaN);
            return v instanceof Float ? (Float) v : Float.NaN;
        } catch (Throwable t) {
            ijkPropFloatMethod = null;   //一次失败就别每 2s 抛一次异常
            Logu.w("倍速", "读取 AVDIFF 失败，自动纠偏停用：" + t);
            return Float.NaN;
        }
    }

    /**
     * 弹幕跟随视频倍速（位置驱动模式）。
     *
     * <p>等价于 PiliPlus 的 {@code duration / speed}：只改每条弹幕的飞行时长，
     * 不改变引擎时钟，所以既跟得上倍速，又不会产生任何累积偏移。
     *
     * <p>切换前先调 {@link #retimeOnScreenDanmaku} 把在屏弹幕按新旧时长重定基准，
     * 保证位置连续——加速时不会整屏消失重来，减速时也不会往回跳。
     */
    private void applyDanmakuScrollSpeed(float speed) {
        DanmakuContext ctx = mContext;
        if (ctx == null) return;
        float base = SharedPreferencesUtil.getFloat("player_danmaku_speed", 1.0f);
        if (base <= 0f) base = 1f;
        if (speed <= 0f) speed = 1f;
        float target = base * speed;
        float old = danmakuFactor > 0f ? danmakuFactor : base;
        if (Math.abs(target - old) < 0.001f) return;
        //顺序不能反：必须先用**旧时长**算出重定基准后的 time，再切因子；
        //切因子会触发全局重测量，那时新时长已经生效，位置才对得上
        retimeOnScreenDanmaku(old, target);
        ctx.setScrollSpeedFactor(target);
        danmakuFactor = target;
    }

    /**
     * 倍速切换时让**已经在屏的弹幕**也换速度，同时保持位置连续。
     *
     * <p>滚动弹幕的屏幕位置只取决于 {@code elapsed / duration} 这个比值
     * （{@code R2LDanmaku#getAccurateLeft}）。时长从 D 变成 D' 时，只要把基准时间
     * 反向挪成 {@code time' = now - elapsed × D'/D}，比值不变、位置不动，
     * 之后它就按新时长继续移动——这就是"原地变速"。
     *
     * <p>顶部/底部弹幕位置固定，只影响剩余停留时间，不动它们。
     */
    private void retimeOnScreenDanmaku(float oldFactor, float newFactor) {
        IDanmakuView view = mDanmakuView;
        if (view == null || newFactor <= 0f) return;
        IDanmakus visible;
        try {
            visible = view.getCurrentVisibleDanmakus();
        } catch (Throwable t) {
            return;
        }
        if (visible == null || visible.isEmpty()) return;
        long now = safeDanmakuTime();
        if (now < 0) return;
        float ratio = oldFactor / newFactor;
        if (ratio <= 0f) return;
        int changed = 0;
        try {
            IDanmakuIterator it = visible.iterator();
            while (it.hasNext()) {
                BaseDanmaku d = it.next();
                if (d == null) continue;
                int type = d.getType();
                if (type != BaseDanmaku.TYPE_SCROLL_RL && type != BaseDanmaku.TYPE_SCROLL_LR) continue;
                long dur = d.getDuration();
                if (dur <= 0) continue;
                //基准必须用弹幕自己的计时器（layout() 用的就是它）；getCurrentTime() 会扣掉
                //mRemainingTime，和 layout 的基准差几十毫秒，重定之后仍会有细小的横向跳变
                DanmakuTimer itemTimer = d.getTimer();
                long ref = itemTimer != null ? itemTimer.currMillisecond : now;
                long elapsed = ref - d.time;
                //刚投放（elapsed<=0）或已经过期的不动：没有位置需要守恒
                if (elapsed <= 0 || elapsed >= dur) continue;
                long newDur = (long) (dur * (double) ratio);
                if (newDur <= 0) continue;
                d.time = ref - (long) (elapsed * (double) newDur / dur);
                d.setDuration(new Duration(newDur));
                changed++;
            }
        } catch (Throwable t) {
            Logu.e("倍速", "在屏弹幕重定基准失败: " + t);
            return;
        }
        if (changed > 0) {
            Logu.d("倍速", "在屏弹幕变速 " + changed + " 条（系数 " + oldFactor + " -> " + newFactor + "）");
        }
    }

    private void toggleAudioOnlyMode() {
        hideBatteryAudioOffer();
        boolean oldMode = isAudioOnlyMode;
        isAudioOnlyMode = !isAudioOnlyMode;
        // 不保存状态，仅在当前播放会话中切换

        if (isPrepared && ijkPlayer != null) {
            final long currentPosition = video_now;

            MsgUtil.showMsg(isAudioOnlyMode ? "正在切换到听视频模式..." : "正在切换到普通模式...");

            CenterThreadPool.run(() -> {
                try {
                    runOnUiThread(() -> {
                        if (hasDanmaku && mDanmakuView != null) {
                            mDanmakuView.pause();
                        }
                        //先摘掉播放状态再释放播放器：250ms 进度定时器一旦在 release 期间读到已释放的实例，
                        //轻则抛异常打死定时器（进度条与进度上报从此静默失效），重则卡在播放器原生锁上
                        isPrepared = false;
                        isPlaying = false;
                        retirePlayer();

                        loading_info.setVisibility(View.VISIBLE);
                        anim_loading.start();
                        loading_text0.setText(isAudioOnlyMode ? "切换到听视频模式" : "切换到普通模式");

                        updateAudioOnlyButton();
                        updateAudioOnlyUI();
                    });

                    //旧实例 release 完成后再重建（ijkSurface 单实例，见 runAfterPlayerReleased 注释）
                    runAfterPlayerReleased(() -> {
                        //页面可能已退出：对已销毁的窗口 setDisplay 会创建无人认领的播放器实例（native 泄漏）
                        if (destroyed || isFinishing()) return;
                        ijkPlayer = IjkBackend.createPlayer();
                        progress_history = currentPosition;

                        setDisplay();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        MsgUtil.showMsg("切换失败，请重试");
                        isAudioOnlyMode = oldMode;
                        // 不保存状态
                        updateAudioOnlyButton();
                        updateAudioOnlyUI();
                        loading_info.setVisibility(View.GONE);
                        anim_loading.stop();
                    });
                }
            });
        } else {
            updateAudioOnlyButton();
            updateAudioOnlyUI();
            MsgUtil.showMsg(isAudioOnlyMode ? "已切换到听视频模式" : "已切换到普通模式");
        }
    }

    private void updateAudioOnlyButton() {
        if (btn_audio_only != null) {
            setPlayerToggleIcon(btn_audio_only,
                    isAudioOnlyMode ? R.drawable.icon_audio_only_on : R.drawable.icon_audio_only_off,
                    isAudioOnlyMode);
        }
    }

    private void updateAudioOnlyUI() {
        runOnUiThread(() -> {
            if (isAudioOnlyMode) {
                // 进入听视频模式
                text_speed.setVisibility(View.GONE);
                btn_debug.setVisibility(View.GONE);
                btn_danmaku.setVisibility(View.GONE);
                //听视频模式没有画面，快进快退按钮也没必要占着左侧一列
                updateSeekButtons();
                layout_video.setVisibility(View.GONE);
                layout_audio_only.setVisibility(View.VISIBLE);
                if (mDanmakuView != null) {
                    mDanmakuView.setVisibility(View.GONE);
                }
                if (text_audio_title != null) {
                    String title = text_title.getText().toString();
                    text_audio_title.setText(title.isEmpty() ? "听视频模式" : title);
                }
            } else {
                // 退出听视频模式
                text_speed.setVisibility(View.VISIBLE);
                updateSeekButtons();
                updateDebugButtonVisibility();
                //与 initUI/onPrepared 同一口径：用户关掉"显示弹幕按钮"时，退出听视频模式也不能把它放回来
                btn_danmaku.setVisibility(SharedPreferencesUtil.getBoolean("player_ui_showDanmakuBtn", true)
                        ? View.VISIBLE : View.GONE);
                layout_video.setVisibility(View.VISIBLE);
                layout_audio_only.setVisibility(View.GONE);
                if (mDanmakuView != null && isDanmakuVisible) {
                    mDanmakuView.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    private boolean eventBusInit = false;

    @Override
    protected void onStart() {
        super.onStart();
        //回到前台：撤销 onStop 打的「后台」标记
        PlayerSentinel.markBackgrounded(false);
        //粘性广播：注册即回调一次当前电量，之后随系统变化更新；离开页面即注销
        if (!batteryReceiverRegistered) {
            registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            batteryReceiverRegistered = true;
        }
        if (eventBusEnabled() && !eventBusInit) {
            EventBus.getDefault().register(this);
            Logu.v("event", "register");
            eventBusInit = true;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN, sticky = true)
    public void onEvent(SnackEvent snackEvent) {
        if (isFinishing())
            return;
        Logu.v("event", "onEvent");

        long currentTime = System.currentTimeMillis();

        int duration;
        if (snackEvent.getDuration() > 0)
            duration = snackEvent.getDuration();
        else if (snackEvent.getDuration() == Snackbar.LENGTH_SHORT)
            duration = 1950;
        else if (snackEvent.getDuration() == Snackbar.LENGTH_INDEFINITE)
            duration = Integer.MAX_VALUE;
        else
            duration = 2750;

        long endTime = snackEvent.getStartTime() + duration;
        if (currentTime >= endTime) {
            EventBus.getDefault().removeStickyEvent(snackEvent);
        } else {
            MsgUtil.toast(snackEvent.getMessage()); // 由于Theme.Black不支持，只能这样用了
        }
    }

    protected boolean eventBusEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, true);
    }

    /**
     * 高能进度条数据：从本地已解析的弹幕算密度，<b>不再走网络</b>。
     *
     * <p>为什么换数据源：旧源 {@code bvc…/pbp/data} 已 404；后来改用的
     * {@code x/player/wbi/v2} 的 {@code view_points} 是"名场面标记"（content/from/to/imgUrl，
     * 见 PlayerApi.ViewPointData），元素里<b>没有 score 字段</b>，按 score 取值恒为 0，
     * 归一化时 {@code maxValue<=0} 让波形一行都不画——这正是"高能进度条无法正常显示"的根因。
     *
     * <p>弹幕本来就要下载解析（见 {@link #streamDanmaku}），用它按 10s 分桶统计条数，
     * 语义正好就是"高能"（弹幕越密的一段越热），且不需要登录、不额外发请求、断网也能画。
     *
     * <p>只读两遍弹幕集合、不产生临时大数组：10 万条弹幕的 {@code long[]} 在 64MB heap 的手表上
     * 是不可接受的峰值。
     *
     * <p><b>只能在 {@code DrawHandler.Callback#prepared()} 里调用</b>（即 DFM 线程、且弹幕已按
     * 正确视口解析完）。更早调用时 {@code parser.getDanmakus()} 会因 {@code mContext} 尚未由
     * DrawHandler 设置而 NPE；从别的线程调用则会与绘制线程互踩 {@code Danmakus} 的共享迭代器。
     */
    private void loadHighEnergyData(BaseDanmakuParser parser) {
        if (seekbar_progress == null || parser == null || destroyed) return;
        if (!SharedPreferencesUtil.getBoolean("player_high_energy", false)) {
            //本方法在 DFM 线程上被调用，碰 View 必须回主线程
            runOnUiThread(() -> {
                if (seekbar_progress != null) seekbar_progress.clearHighEnergyData();
                if (qookieHud != null) qookieHud.clearHighEnergyData();
                if (qookieEdgeBar != null) qookieEdgeBar.clearHighEnergyData();
            });
            Logu.d("高能进度条", "功能已禁用");
            return;
        }
        final int stepSec = 10;
        float[] events;
        try {
            IDanmakus danmakus = parser.getDanmakus();
            if (danmakus == null || danmakus.size() == 0) {
                clearHighEnergyOnUi("没有弹幕，清掉波形");
                return;
            }
            //第一遍：找最大时间（决定桶数）
            long maxTime = 0;
            IDanmakuIterator it = danmakus.iterator();
            while (it.hasNext()) {
                BaseDanmaku d = it.next();
                if (d == null || d.time <= 0) continue;
                if (d.time > maxTime) maxTime = d.time;
            }
            if (maxTime <= 0) {
                clearHighEnergyOnUi("弹幕时间全为 0，清掉波形");
                return;
            }
            //桶数按"视频总时长"和"最后一条弹幕时间"的较大者算：只按弹幕时间算时，
            //片尾几分钟没人发弹幕，波形会在那里戛然而止（用户反馈：高能条要跟弹幕一起改）
            long spanMs = videoDurationMs > maxTime ? videoDurationMs : maxTime;
            int buckets = (int) (spanMs / (stepSec * 1000L)) + 1;
            events = new float[buckets];
            //第二遍：按时间落桶。iterator() 内部会 reset，可以安全地重新取一次
            it = danmakus.iterator();
            int total = 0;
            while (it.hasNext()) {
                BaseDanmaku d = it.next();
                if (d == null || d.time <= 0) continue;
                int b = (int) (d.time / (stepSec * 1000L));
                if (b >= 0 && b < buckets) {
                    events[b] += 1f;
                    total++;
                }
            }
            Logu.d("高能进度条", "本地弹幕密度：条数=" + total + " 桶数=" + buckets + " 步长=" + stepSec + "s");
        } catch (Throwable t) {
            //统计失败只该"没有波形"，不能让播放页崩
            Logu.e("高能进度条", "弹幕密度统计失败: " + t);
            return;
        }
        final float[] result = events;
        runOnUiThread(() -> {
            if (destroyed || seekbar_progress == null) return;
            seekbar_progress.setHighEnergyData(result, stepSec);
            if (qookieHud != null) qookieHud.setHighEnergyData(result, stepSec);
            if (qookieEdgeBar != null) qookieEdgeBar.setHighEnergyData(result, stepSec);
        });
    }

    /**
     * 高能进度条数据（位置驱动模式）：直接对台账按 10s 分桶统计。
     *
     * <p>语义与整包装载时完全一致（弹幕越密的一段越"热"），只是不再依赖解析器——
     * 位置驱动模式下解析器是空的，走原来那条路会得到一条空波形。
     */
    private void loadHighEnergyData() {
        if (seekbar_progress == null || destroyed) return;
        if (!SharedPreferencesUtil.getBoolean("player_high_energy", false)) {
            clearHighEnergyOnUi("功能已禁用");
            return;
        }
        DanmakuFeedController feeder = danmakuFeeder;
        if (feeder == null || feeder.isEmpty()) {
            clearHighEnergyOnUi("没有弹幕，清掉波形");
            return;
        }
        final int stepSec = 10;
        float[] events;
        try {
            java.util.List<DanmakuElem> ledger = feeder.ledger();
            //第一遍：最大时间（决定桶数）
            long maxTime = 0;
            for (int i = 0; i < ledger.size(); i++) {
                DanmakuElem e = ledger.get(i);
                if (e == null || e.progress <= 0) continue;
                if (e.progress > maxTime) maxTime = e.progress;
            }
            if (maxTime <= 0) {
                clearHighEnergyOnUi("弹幕时间全为 0，清掉波形");
                return;
            }
            //桶数与整包装载口径一致：取"视频总时长"和"最后一条弹幕时间"的较大者
            long spanMs = videoDurationMs > maxTime ? videoDurationMs : maxTime;
            int buckets = (int) (spanMs / (stepSec * 1000L)) + 1;
            events = new float[buckets];
            //第二遍：按时间落桶
            int total = 0;
            for (int i = 0; i < ledger.size(); i++) {
                DanmakuElem e = ledger.get(i);
                if (e == null || e.progress <= 0) continue;
                int b = e.progress / (stepSec * 1000);
                if (b >= 0 && b < buckets) {
                    events[b] += 1f;
                    total++;
                }
            }
            Logu.d("高能进度条", "位置驱动密度：条数=" + total + " 桶数=" + buckets + " 步长=" + stepSec + "s");
        } catch (Throwable t) {
            Logu.e("高能进度条", "位置驱动密度统计失败: " + t);
            return;
        }
        final float[] result = events;
        runOnUiThread(() -> {
            if (destroyed || seekbar_progress == null) return;
            seekbar_progress.setHighEnergyData(result, stepSec);
            if (qookieHud != null) qookieHud.setHighEnergyData(result, stepSec);
            if (qookieEdgeBar != null) qookieEdgeBar.setHighEnergyData(result, stepSec);
        });
    }

    private void clearHighEnergyOnUi(String reason) {
        Logu.d("高能进度条", reason);
        runOnUiThread(() -> {
            if (seekbar_progress != null) seekbar_progress.clearHighEnergyData();
            if (qookieHud != null) qookieHud.clearHighEnergyData();
            if (qookieEdgeBar != null) qookieEdgeBar.clearHighEnergyData();
        });
    }

    private boolean hasMultiplePages() {
        return pagenames != null && pagenames.size() > 1;
    }

    private void showPageSelectorCard() {
        if (!hasMultiplePages())
            return;

        runOnUiThread(() -> {
            RecyclerView pageSelectorRecycler = findViewById(R.id.page_selector_list);
            PageSelectorAdapter adapter = new PageSelectorAdapter();
            adapter.setLegacyStyle(legacy_control_layout);
            adapter.setData(pagenames, currentPageIndex);
            adapter.setOnItemClickListener(index -> {
                layout_card_bg.setVisibility(View.GONE);
                card_page_selector.setVisibility(View.GONE);
                if (index != currentPageIndex) {
                    switchToPage(index);
                }
            });
            pageSelectorRecycler.setLayoutManager(new CustomLinearManager(this));
            pageSelectorRecycler.setAdapter(adapter);
            showFloatingCard(card_page_selector);
        });
    }

    private void switchToPage(int pageIndex) {
        switchToPage(pageIndex, 0);
    }

    private void switchToPage(int pageIndex, int skippedFixed) {
        if (refreshingSource || pendingInteractionRewind != null || pendingInteractionRecovery != null) return;
        if (!hasMultiplePages())
            return;
        if (pageIndex < 0 || pageIndex >= pagenames.size())
            return;
        if (pageIndex == currentPageIndex)
            return;

        //切走前把旧P当前位置立即上报：周期上报粒度15s，不兜底的话旧P尾部进度会丢
        reportProgressNow(true);

        long newCid = cids.get(pageIndex);
        String newTitle = pagenames.get(pageIndex);

        MsgUtil.showMsg("切换到 P" + (pageIndex + 1));

        final int myToken = ++switchToken;
        final int fixed = skippedFixed > 0 ? 0 : FixedPlaybackQuality.savedQuality();

        CenterThreadPool.run(() -> {
            try {
                PlayerData playerData = new PlayerData();
                playerData.aid = aid;
                playerData.cid = newCid;
                playerData.title = newTitle;
                playerData.mid = mid;
                playerData.requestedQn = NetworkPlaybackQuality.preferredQuality(this);
                if (skippedFixed > 0) playerData.requestedQn = FixedPlaybackQuality.compatibleQuality(
                        skippedFixed, playerData.requestedQn);
                playerData.qn = PlaybackQualityPolicy.effective(playerData.requestedQn);
                playerData.pagenames = pagenames;
                playerData.cids = cids;
                playerData.currentPageIndex = pageIndex;

                if (isOnlineVideo) {
                    if (fixed > 0) PlayerApi.getOnlineVideoExact(playerData, fixed, false);
                    else PlayerApi.getOnlineVideo(playerData);
                } else {
                    runOnUiThread(() -> MsgUtil.showMsg("本地视频暂不支持切换分P"));
                    return;
                }

                runOnUiThread(() -> {
                    if (destroyed || myToken != switchToken)
                        return;

                    //先摘掉播放状态再释放播放器：250ms 进度定时器若在 release 期间读到已释放的实例，
                    //轻则抛异常打死定时器（进度条与上报从此静默失效），重则卡在播放器原生锁上
                    isPrepared = false;
                    isPlaying = false;
                    updateVideoPollVisibility();
                    if (videoPollDialog != null) videoPollDialog.dismiss();

                    retirePlayer();
                    if (mDanmakuView != null) {
                        Logu.w("弹幕控制", "release(切P) 弹幕时钟=" + safeDanmakuTime() + " 新cid=" + newCid);
                        DanmakuView oldDanmaku = mDanmakuView;
                        mDanmakuView = null;
                        mContext = null;
                        oldDanmaku.resetForPlayback();
                    }

                    cid = newCid;
                    currentPageIndex = pageIndex;
                    fixedOnlineQuality = fixed;
                    //节流字段按cid区分语义：切P后必须重置，否则新P前15s的上报会被旧P的进度数值拦掉
                    lastReportedProgressSec = -1;
                    lastReportedProgressMs = -1;
                    startup.reset();
                    nativeSingleFileFallback.reset();
                    adoptVideoSource(playerData);
                    videoDurationMs = playerData.durationMs;
                    danmaku_url = playerData.danmakuUrl;
                    final int danmakuGeneration = ++danmakuContentGeneration;
                    text_title.setText(newTitle);
                    videoTitle = newTitle;

                    qnStrList = playerData.qnStrList;
                    qnValueList = playerData.qnValueList;

                    loading_info.setVisibility(View.VISIBLE);
                    anim_loading.start();
                    loading_text0.setText("加载P" + (pageIndex + 1));
                    finishWatching = false;
                    progress_history = 0;
                    //换视频/换分P要丢掉上一集的待执行弹幕跳转，否则新弹幕起来会跳到上一集的位置
                    pendingDanmakuSeekMs = -1;
                    resetSubtitleForContent();
                    resetViewPoints();

                    resetInteractionBacktracking();
                    interactionData = null;
                    currentEdgeId = 0;
                    currentQuestion = null;
                    questionShown = false;
                    if (interactionChoiceLayout != null) {
                        setInteractionChoicesVisible(false);
                        interactionChoiceLayout.removeAllViews();
                    }

                    mDanmakuView = findViewById(R.id.sv_danmaku);

                    //旧实例 release 完成后再重建：ijkSurface 单实例，两个 native 播放器不能同时挂同一 Surface
                    runAfterPlayerReleased(() -> {
                        if (destroyed || myToken != switchToken) return;
                        ijkPlayer = IjkBackend.createPlayer();

                        setDisplay();
                    });

                    layout_control.postDelayed(() -> CenterThreadPool.run(() -> {
                        if (destroyed || myToken != switchToken || danmakuGeneration != danmakuContentGeneration)
                            return;

                        runOnUiThread(() -> {
                            loading_text0.setText("装填弹幕中");
                            loading_text1.setText("(≧∇≦)");
                        });

                        if (isOnlineVideo) {
                            danmakuFile = new File(getCacheDir(), "danmaku.xml");
                            if (danmakuFile.exists()) {
                                danmakuFile.delete();
                            }
                            downdanmu();
                        }

                        if (!destroyed) maybeAutoSubtitle();

                        if (!destroyed && isOnlineVideo && aid > 0 && cid > 0 && SharedPreferencesUtil.getBoolean("player_show_viewpoints", false)) {
                            loadViewPoints();
                        }

                        if (!destroyed && isOnlineVideo && aid > 0 && cid > 0) {
                            loadInteractionVideo();
                        }
                    }), 60);
                });
            } catch (Exception e) {
                //提示一次就够：再叠一条「网络错误」会让人以为整段播放都断了（R4）
                Logu.e("切P", "切换失败：" + e);
                runOnUiThread(() -> {
                    if (destroyed || myToken != switchToken) return;
                    if (e instanceof PlayerApi.PlaybackQualityUnavailable) {
                        offerCompatibleOnce(e.getMessage(), myToken, () -> switchToPage(pageIndex, fixed));
                    } else MsgUtil.showMsg("切换失败");
                });
            }
        });
    }

    private void toggleAutoNext() {
        auto_next_enabled = !auto_next_enabled;
        updateAutoNextButton();
        MsgUtil.showMsg(auto_next_enabled ? "已开启自动连播" : "已关闭自动连播");
    }

    private void updateAutoNextButton() {
        if (btn_auto_next != null) {
            setPlayerToggleIcon(btn_auto_next,
                    auto_next_enabled ? R.drawable.icon_auto_next_on : R.drawable.icon_auto_next_off,
                    auto_next_enabled);
        }
    }

    /**
     * 这条视频值不值得去查它所属的合集。
     *
     * <p>本地缓存/直播/第三方线路没有 UGC 合集；番剧连的是剧集列表（epid/seasonId），
     * 选集由番剧自己那套链路管，这里不接管。
     */
    private boolean canFollowCollection() {
        return isOnlineVideo && !isLiveMode && !isThirdPartyPlayback && epid == 0 && aid > 0;
    }

    /**
     * 合集自动接下一集（对齐 RE 2026-12-05 的 CollectionAutoPlayPolicy）。
     *
     * <p>只在用户主动打开「自动连播」时生效（默认关），因此不会改变默认行为；
     * 下一集用现有「跳转播放」链路另起一个播放页，而不是在当前实例里重置二十多个字段——
     * 换 aid 意味着取流/弹幕/选集/上报全部要重建，走已验证过的入口风险最低。
     */
    private void maybePlayNextCollectionEpisode() {
        final long currentAid = aid;
        CenterThreadPool.run(() -> {
            try {
                VideoInfo current = VideoInfoApi.getVideoInfo(currentAid);
                Collection.Episode next = nextCollectionEpisode(current, currentAid);
                if (next == null || next.aid <= 0 || destroyed) return;
                VideoInfo nextInfo = VideoInfoApi.getVideoInfo(next.aid);
                if (nextInfo == null || nextInfo.cids == null || nextInfo.cids.isEmpty()) return;
                PlayerData data = nextInfo.toPlayerData(0);
                data.progress = 0;
                runOnUiThread(() -> {
                    if (destroyed || isFinishing()) return;
                    MsgUtil.showMsg("自动连播合集下一集");
                    PlayerApi.startGettingUrl(data);
                    finish();
                });
            } catch (Throwable t) {
                //连播是锦上添花：接口失败就正常停在片尾，不弹错误打扰用户
                Logu.e("合集连播", t.toString());
            }
        });
    }

    /**
     * 当前稿件在所属合集里的下一集；不在合集里、已是最后一集、或合集数据缺失时返回 null。
     *
     * <p>合集可能分多个 section，这里把所有分段的剧集摊平成一条顺序列表再定位——
     * 与合集页「全部分段连成一条」的口径一致。
     */
    private static Collection.Episode nextCollectionEpisode(VideoInfo info, long currentAid) {
        if (info == null || info.collection == null || info.collection.sections == null) return null;
        ArrayList<Collection.Episode> episodes = new ArrayList<>();
        for (Collection.Section section : info.collection.sections) {
            if (section != null && section.episodes != null) episodes.addAll(section.episodes);
        }
        if (episodes.size() <= 1) return null;
        for (int i = 0; i < episodes.size(); i++) {
            Collection.Episode episode = episodes.get(i);
            if (episode != null && episode.aid == currentAid) {
                return i + 1 < episodes.size() ? episodes.get(i + 1) : null;
            }
        }
        return null;
    }

    private final class QualityProbe {
        final int mediaToken = switchToken;
        final long accountGeneration = NetWorkUtil.getAccountGeneration();
        final long videoAid = aid, videoCid = cid, videoEpid = epid;

        boolean isCurrent() {
            return mediaToken == switchToken && accountGeneration == NetWorkUtil.getAccountGeneration()
                    && videoAid == aid && videoCid == cid && videoEpid == epid;
        }
    }

    private QualityProbe pendingQualityProbe;

    private void showQualitySelectorCard() {
        runOnUiThread(() -> {
            if (destroyed || isFinishing()) return;
            RecyclerView list = findViewById(R.id.quality_selector_list);
            list.setLayoutManager(new CustomLinearManager(this, LinearLayoutManager.HORIZONTAL, false));
            boolean probe = canRefreshSource();
            renderQualitySelector(null, probe ? "正在探测服务端画质…" : null);
            showFloatingCard(card_quality_selector);
            if (probe) probeQualitySelector();
        });
    }

    private void probeQualitySelector() {
        if (pendingQualityProbe != null && pendingQualityProbe.isCurrent()) return;
        final QualityProbe request = new QualityProbe();
        pendingQualityProbe = request;

        PlayerData identity = new PlayerData();
        identity.aid = aid;
        identity.cid = cid;
        if (isBangumi) {
            identity.type = PlayerData.TYPE_BANGUMI;
            identity.epid = epid;
            identity.seasonId = seasonId;
            identity.seasonType = seasonType;
        }
        CenterThreadPool.run(() -> {
            List<PlaybackQualityInventory.Option> options = null;
            try {
                options = PlaybackQualityInventory.probe(identity);
            } catch (Exception ignored) {
                // Show only a generic error. Do not log URLs, headers or server payloads.
            }
            final List<PlaybackQualityInventory.Option> result = options;
            runOnUiThread(() -> {
                if (pendingQualityProbe != request) return;
                pendingQualityProbe = null;
                if (destroyed || isFinishing() || card_quality_selector.getVisibility() != View.VISIBLE) return;
                if (!request.isCurrent()) {
                    // Never display another P's or account's late result.
                    layout_card_bg.setVisibility(View.GONE);
                    card_quality_selector.setVisibility(View.GONE);
                    return;
                }
                if (result == null || result.isEmpty()) {
                    renderQualitySelector(null, "探测未成功 · 重新打开可重试");
                } else {
                    renderQualitySelector(result, null);
                }
            });
        });
    }

    private void renderQualitySelector(List<PlaybackQualityInventory.Option> live, String status) {
        RecyclerView list = findViewById(R.id.quality_selector_list);
        TextView title = findViewById(R.id.quality_selector_title);
        String actualLabel = PlaybackQualityPolicy.qualityLabel(actualQuality);
        if (actualLabel == null && actualQuality > 0) actualLabel = "档位 " + actualQuality;

        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Integer> values = new ArrayList<>();
        ArrayList<Integer> unverifiedDecoder = new ArrayList<>();
        ArrayList<Integer> incompatible = new ArrayList<>();
        ArrayList<Integer> unsupported = new ArrayList<>();
        java.util.Collection<Integer> supported = PlaybackQualityPolicy.choices(IjkBackend.dashEnabled()).values();
        if (live == null) {
            int size = qnValueList == null || qnStrList == null ? 0 : Math.min(qnValueList.length, qnStrList.length);
            for (int i = 0; i < size; i++) {
                labels.add(qnStrList[i]);
                values.add(qnValueList[i]);
            }
        } else {
            for (PlaybackQualityInventory.Option option : live) {
                String name = option.label;
                if (option.quality == actualQuality) actualLabel = name;
                else if (!supported.contains(option.quality)) {
                    name += " · 暂不支持";
                    unsupported.add(option.quality);
                } else if (option.state == PlaybackQualityInventory.State.DECODER_UNVERIFIED) {
                    name += " · 可尝试";
                    unverifiedDecoder.add(option.quality);
                } else if (option.state == PlaybackQualityInventory.State.INCOMPATIBLE) {
                    name += " · 不支持";
                    incompatible.add(option.quality);
                } else if (option.state == PlaybackQualityInventory.State.ADVERTISED_ONLY) {
                    name += " · 待验证";
                }
                labels.add(name);
                values.add(option.quality);
            }
            if (actualQuality > 0 && !values.contains(actualQuality)) {
                labels.add(0, actualLabel);
                values.add(0, actualQuality);
            }
        }

        String caption = actualLabel == null ? "选择清晰度" : "当前画质：" + actualLabel;
        if (title != null) title.setText(status == null ? caption : caption + "\n" + status);
        int[] qualities = new int[values.size()];
        for (int i = 0; i < qualities.length; i++) qualities[i] = values.get(i);
        QualitySelectorAdapter adapter = new QualitySelectorAdapter();
        adapter.setLegacyStyle(legacy_control_layout);
        adapter.setData(labels.toArray(new String[0]), qualities, actualQuality);
        final QualityProbe displayedFor = new QualityProbe();
        adapter.setOnItemClickListener(index -> {
            if (!displayedFor.isCurrent()) {
                layout_card_bg.setVisibility(View.GONE);
                card_quality_selector.setVisibility(View.GONE);
                return;
            }
            if (index < 0 || index >= qualities.length) return;
            int quality = qualities[index];
            if (unsupported.contains(quality)) {
                MsgUtil.showMsg("当前播放模式暂不支持该档位");
                return;
            }
            if (incompatible.contains(quality)) {
                MsgUtil.showMsg("没有可尝试播放的音视频流");
                return;
            }
            if (quality == currentQuality) {
                hideQualitySelector();
                return;
            }
            if (rejectManualSwitchWhileFixed()) return;
            if (unverifiedDecoder.contains(quality)) {
                confirmUnverifiedQuality(quality, displayedFor);
            } else {
                hideQualitySelector();
                switchQuality(quality, Reload.QUALITY);
            }
        });
        list.setAdapter(adapter);
    }

    private void hideQualitySelector() {
        layout_card_bg.setVisibility(View.GONE);
        card_quality_selector.setVisibility(View.GONE);
    }

    private void confirmUnverifiedQuality(int quality, QualityProbe context) {
        if (destroyed || isFinishing() || !context.isCurrent()
                || !canRefreshSource() || !IjkBackend.dashEnabled()) return;
        String label = PlaybackQualityPolicy.qualityLabel(quality);
        new AdaptiveDialog.Builder(this)
                .setTitle("尝试" + (label == null ? "该画质" : " " + label) + "？")
                .setMessage("该档未通过设备解码检查。尝试后可能卡顿、黑屏或无法播放，也可能更耗电、发热。只尝试本次，不更改默认画质。")
                .setNegativeButton("取消", null)
                .setPositiveButton("仍然尝试", (dialog, which) -> {
                    if (destroyed || isFinishing() || !context.isCurrent()
                            || !canRefreshSource() || !IjkBackend.dashEnabled()
                            || rejectManualSwitchWhileFixed()) return;
                    hideQualitySelector();
                    switchQuality(quality, Reload.CONFIRMED_QUALITY);
                })
                .show();
    }

    private enum Reload { QUALITY, CONFIRMED_QUALITY, RETRY, SINGLE_FILE }

    private boolean canRefreshSource() {
        return isOnlineVideo && !isLiveMode && !isThirdPartyPlayback
                && (isBangumi ? epid > 0 : aid > 0 && cid > 0)
                && pendingInteractionRewind == null && pendingInteractionRecovery == null;
    }

    private void onStartupTimeout() {
        if (destroyed || isFinishing() || isPrepared || !canRefreshSource()) return;
        if (inBackground) {
            startup.watch(this::onStartupTimeout);
            return;
        }
        onSourceFailure(awaitingPlaybackSurface ? "等待画面超时" : "载入视频超时");
    }

    private void onSourceFailure(String reason) {
        Logu.w("ijk-load", reason);
        PlayerSentinel.stage(reason);
        if (fixedOnlineQuality > 0 && !awaitingPlaybackSurface) {
            showSourceError(reason);
            final int failedQuality = fixedOnlineQuality;
            offerCompatibleOnce(reason, switchToken, () -> retryCompatibleOnce(failedQuality));
        } else if (!awaitingPlaybackSurface && startup.takeRetry()) {
            switchQuality(currentQuality, Reload.SINGLE_FILE);
        } else {
            showSourceError(reason);
        }
    }

    private void retryCompatibleOnce(int failedQuality) {
        fixedOnlineQuality = 0;
        startup.reset();
        int quality = FixedPlaybackQuality.compatibleQuality(failedQuality,
                NetworkPlaybackQuality.defaultQuality(this));
        requestedQuality = PlaybackQualityPolicy.effective(quality);
        switchQuality(requestedQuality, Reload.RETRY);
    }

    private void onOnlinePlayerReleaseTimeout() {
        Logu.w("ijk-load", "等待旧播放器释放超时");
        PlayerSentinel.stage("等待旧播放器释放超时");
        showSourceError("播放器资源尚未释放");
    }

    private void showSourceError(String reason) {
        onlineReleaseWait.cancel();
        refreshingSource = false;
        if (isPrepared) progress_history = video_now;
        isPrepared = isPlaying = false;
        retirePlayer();
        playerError = true;
        loading_info.setVisibility(View.VISIBLE);
        anim_loading.stop();
        View circle = findViewById(R.id.circle);
        if (circle != null) circle.setVisibility(View.GONE);
        loading_text0.setText(reason + "\n点播放键重试");
        btn_control.setImageResource(playIconRes(false));
        btn_control.setVisibility(View.VISIBLE);
        showcon();
    }

    private boolean rejectManualSwitchWhileFixed() {
        if (fixedOnlineQuality <= 0) return false;
        MsgUtil.showMsg("当前已强制 " + PlaybackQualityPolicy.qualityLabel(fixedOnlineQuality) + "，可在设置中关闭");
        return true;
    }

    private void switchQuality(int newQuality, Reload mode) {
        boolean confirmed = mode == Reload.CONFIRMED_QUALITY;
        boolean recovery = mode == Reload.RETRY || mode == Reload.SINGLE_FILE;
        boolean fallback = mode == Reload.SINGLE_FILE;
        if (!isOnlineVideo || refreshingSource || (!recovery && newQuality == currentQuality)
                || pendingInteractionRewind != null || pendingInteractionRecovery != null) return;

        onlineReleaseWait.cancel();
        final int myToken = ++switchToken;
        final QualityProbe requestContext = new QualityProbe();
        final long requestStart = SystemClock.elapsedRealtime();
        if (recovery) {
            refreshingSource = true;
            playerError = false;
            syncPlaybackButtonVisibility();
            if (isPrepared) {
                if (hasDanmaku && mDanmakuView != null) mDanmakuView.pause();
                progress_history = video_now;
                if (video_now > 5) pendingProgressHint = "已恢复播放进度";
            }
            isPrepared = isPlaying = false;
            retirePlayer();
            loading_info.setVisibility(View.VISIBLE);
            anim_loading.start();
            View circle = findViewById(R.id.circle);
            if (circle != null) circle.setVisibility(View.VISIBLE);
            loading_text0.setText(fallback && dashAudio != null ? "正在切换 MP4" : "重新获取播放地址");
            startup.watch(() -> {
                if (destroyed || myToken != switchToken) return;
                ++switchToken; // 丢弃迟到的取流结果
                Logu.w("ijk-load", "重取地址超时");
                showSourceError("重取地址超时");
            });
        }

        // 在主线程固定当前分P和番剧参数，不在网络任务里读 View。
        PlayerData playerData = new PlayerData();
        playerData.aid = aid;
        playerData.cid = cid;
        playerData.title = text_title.getText().toString();
        playerData.mid = mid;
        playerData.qn = newQuality;
        playerData.requestedQn = recovery && requestedQuality > 0 ? requestedQuality : newQuality;
        playerData.pagenames = pagenames;
        playerData.cids = cids;
        playerData.currentPageIndex = currentPageIndex;
        if (isBangumi) {
            playerData.type = PlayerData.TYPE_BANGUMI;
            playerData.epid = epid;
            playerData.seasonId = seasonId;
            playerData.seasonType = seasonType;
        }
        final int fixed = fixedOnlineQuality;
        CenterThreadPool.run(() -> {
            try {
                if (playerData.isBangumi()) {
                    if (recovery) PlayerApi.reloadBangumi(playerData, fallback);
                    else PlayerApi.reloadBangumiForManualQuality(playerData, confirmed);
                } else if (fixed > 0) PlayerApi.getOnlineVideoExact(playerData, fixed, fallback);
                else if (fallback) PlayerApi.getVideo(playerData, false);
                else if (confirmed) PlayerApi.getOnlineVideoWithConfirmedQuality(playerData, newQuality);
                else if (!recovery) PlayerApi.getOnlineVideoExact(playerData, newQuality, false);
                else PlayerApi.getOnlineVideo(playerData);
                if (!recovery && !FixedPlaybackQuality.matches(newQuality, playerData.actualQn))
                    throw PlayerApi.unavailableQuality(newQuality);

                runOnUiThread(() -> {
                    if (destroyed || myToken != switchToken
                            || (!recovery && !requestContext.isCurrent())) return;

                    Logu.i("ijk-load", mode + " 取流 ms=" + (SystemClock.elapsedRealtime() - requestStart));
                    final long currentPosition = !isPrepared ? progress_history : video_now;
                    if (!recovery) {
                        startup.reset();
                        nativeSingleFileFallback.reset();
                        isPrepared = isPlaying = false;
                        retirePlayer();
                    }

                    adoptVideoSource(playerData);
                    videoDurationMs = playerData.durationMs;
                    qnStrList = playerData.qnStrList;
                    qnValueList = playerData.qnValueList;

                    loading_info.setVisibility(View.VISIBLE);
                    anim_loading.start();
                    loading_text0.setText(recovery ? "重新载入" : "切换清晰度中");

                    // URL request has completed; waiting for native release is a separate stage.
                    if (canRefreshSource()) startup.cancel();
                    Runnable restart = () -> {
                        if (destroyed || isFinishing() || myToken != switchToken) return;
                        ijkPlayer = IjkBackend.createPlayer();
                        refreshingSource = false;
                        startup.cancel();
                        progress_history = currentPosition;
                        setDisplay();
                    };
                    if (canRefreshSource()) {
                        onlineReleaseWait.await(restart, () -> {
                            if (destroyed || isFinishing() || myToken != switchToken) return;
                            ++switchToken;
                            onOnlinePlayerReleaseTimeout();
                        });
                    } else {
                        runAfterPlayerReleased(restart);
                    }
                });
            } catch (Exception e) {
                //同上：只留一句准确的失败提示（R4）
                Logu.w("ijk-load", mode + " 失败 ms=" + (SystemClock.elapsedRealtime() - requestStart)
                        + " " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    if (destroyed || myToken != switchToken) return;
                    if (recovery) {
                        String reason = e instanceof PlayerApi.PlaybackQualityUnavailable
                                ? e.getMessage() : "重新获取播放地址失败";
                        showSourceError(reason);
                        if (fixed > 0) offerCompatibleOnce(reason, myToken, () -> retryCompatibleOnce(fixed));
                        return;
                    }
                    if (!requestContext.isCurrent()) return;
                    if (!confirmed && e instanceof PlayerApi.PlaybackQualityUnavailable
                            && ((PlayerApi.PlaybackQualityUnavailable) e).isDecoderCheckFailed()) {
                        confirmUnverifiedQuality(newQuality, requestContext);
                    } else {
                        MsgUtil.showMsg(e instanceof PlayerApi.PlaybackQualityUnavailable
                                ? e.getMessage() : "清晰度切换失败");
                    }
                });
            }
        });
    }

    private List<ViewPoint> viewPoints;
    private ViewPointAdapter viewPointAdapter;

    // 只随内容切换递增，同一 P 的清晰度切换不应作废正在返回的分段。
    private volatile int viewPointGeneration;

    private void resetViewPoints() {
        viewPointGeneration++;
        viewPoints = null;
        viewPointAdapter = null;
        if (btn_viewpoint != null) btn_viewpoint.setVisibility(View.GONE);
        if (qookieHud != null) qookieHud.setViewpointAvailable(false);
        if (card_viewpoint_selector != null && card_viewpoint_selector.getVisibility() == View.VISIBLE) {
            card_viewpoint_selector.setVisibility(View.GONE);
            layout_card_bg.setVisibility(View.GONE);
        }
    }

    private void loadViewPoints() {
        final int generation = viewPointGeneration;
        final long requestedAid = aid, requestedCid = cid;
        CenterThreadPool.run(() -> {
            try {
                Logu.d("视频分段", "开始加载分段数据 aid=" + requestedAid + " cid=" + requestedCid);
                List<ViewPoint> loaded = PlayerApi.getViewPoints(requestedAid, requestedCid);
                runOnUiThread(() -> {
                    if (destroyed || generation != viewPointGeneration || aid != requestedAid || cid != requestedCid) return;
                    if (loaded == null || loaded.isEmpty()) {
                        Logu.d("视频分段", "未获取到分段数据");
                        return;
                    }
                    viewPoints = loaded;
                    if (btn_viewpoint != null) {
                        btn_viewpoint.setVisibility(View.VISIBLE);
                        btn_viewpoint.setOnClickListener(view -> showViewPointSelectorCard());
                    }
                    if (qookieHud != null) qookieHud.setViewpointAvailable(true);
                    Logu.d("视频分段", "成功加载 " + loaded.size() + " 个分段");
                });
            } catch (Exception e) {
                Logu.e("视频分段", "加载失败: " + e.getMessage());
                e.printStackTrace();
            }
        });
    }

    private void showViewPointSelectorCard() {
        if (viewPoints == null || viewPoints.isEmpty())
            return;

        runOnUiThread(() -> {
            RecyclerView viewPointRecycler = findViewById(R.id.viewpoint_selector_list);
            if (viewPointAdapter == null) {
                viewPointAdapter = new ViewPointAdapter();
                viewPointAdapter.setLegacyStyle(legacy_control_layout);
                viewPointAdapter.setData(viewPoints);
                final int generation = viewPointGeneration;
                viewPointAdapter.setOnItemClickListener(index -> {
                    if (generation != viewPointGeneration || viewPoints == null) return;
                    layout_card_bg.setVisibility(View.GONE);
                    card_viewpoint_selector.setVisibility(View.GONE);
                    if (index >= 0 && index < viewPoints.size()) {
                        ViewPoint vp = viewPoints.get(index);
                        seekToPosition(vp.from * 1000L);
                        MsgUtil.showMsg("跳转到: " + vp.content);
                    }
                });
                viewPointRecycler.setLayoutManager(new CustomLinearManager(this, LinearLayoutManager.HORIZONTAL, false));
                viewPointRecycler.setAdapter(viewPointAdapter);
            }
            if (ijkPlayer != null && isPrepared) {
                int currentPos = video_now / 1000;
                viewPointAdapter.updateCurrentPosition(currentPos);
            }
            showFloatingCard(card_viewpoint_selector);
        });
    }





    // 再往下就是互动视频的天下了

    private void loadInteractionVideo() {
        runOnUiThread(() -> {
            if (destroyed || isFinishing()) return;
            final long sourceAid = aid, sourceCid = cid;
            final long edge = initialEdgeId > 0 ? initialEdgeId
                    : interactionData != null ? currentEdgeId : 0;
            initialEdgeId = 0;
            final int request = interactionRequest;
            CenterThreadPool.run(() -> {
                long graph = 0;
                boolean confirmedOrdinary = false;
                InteractionVideoData result = null;
                try {
                    PlayerApi.PlaybackInteractionGraph evidence = PlayerApi.getPlaybackInteractionGraph(sourceAid, sourceCid);
                    graph = evidence.graphVersion;
                    confirmedOrdinary = evidence.confirmedOrdinaryForBatteryAudio;
                    if (graph > 0) result = InteractionVideoApi.getEdgeInfo(sourceAid, null, graph, edge);
                } catch (Exception e) {
                    Logu.e("互动视频", "加载失败: " + e.getMessage());
                }
                final long loadedGraph = graph;
                final boolean ordinaryVideo = confirmedOrdinary;
                final InteractionVideoData loadedData = result;
                runOnUiThread(() -> {
                    if (destroyed || isFinishing() || aid != sourceAid || cid != sourceCid
                            || request != interactionRequest) return;
                    interactionGraphVersion = loadedGraph;
                    interactionData = loadedData;
                    currentEdgeId = loadedData != null ? loadedData.edgeId : 0;
                    batteryOfferOrdinaryAid = ordinaryVideo ? sourceAid : 0;
                    batteryOfferOrdinaryCid = ordinaryVideo ? sourceCid : 0;
                    maybeOfferBatteryAudio();
                    if (loadedData == null || loadedData.noBacktracking != 0) interactionBacktrack.clear();
                    setInteractionChoicesVisible(false);
                    currentQuestion = null;
                    if (interactionChoiceLayout != null) interactionChoiceLayout.removeAllViews();
                    updateDebugButtonVisibility();
                    updateInteractionBacktrackVisibility();
                });
            });
        });
    }

    private void updateDebugButtonVisibility() {
        if (btn_debug == null) return;
        boolean debugEnabled = SharedPreferencesUtil.getBoolean("player_interaction_debug", false);
        if (debugEnabled && interactionData != null && interactionData.hiddenVars != null && !interactionData.hiddenVars.isEmpty() && !isLiveMode && !isAudioOnlyMode) {
            btn_debug.setVisibility(controlsShown ? View.VISIBLE : View.GONE);
        } else {
            btn_debug.setVisibility(View.GONE);
        }
    }

    private void checkEndInteractionQuestions() {
        if (interactionData == null || interactionData.edges == null || 
            interactionData.edges.questions == null || questionShown) {
            return;
        }

        for (InteractionVideoData.InteractionQuestion question : interactionData.edges.questions) {
            if (question.type == 0) {
                if (question.choices != null && !question.choices.isEmpty()) {
                    for (InteractionVideoData.InteractionChoice choice : question.choices) {
                        if (choice.isHidden == 1) continue;
                        
                        if (choice.condition != null && !choice.condition.isEmpty()) {
                            if (!evaluateCondition(choice.condition)) {
                                continue;
                            }
                        }
                        
                        handleChoiceSelection(choice);
                        break;
                    }
                }
                continue;
            }
            showInteractionQuestion(question);
        }
    }

    private void showInteractionQuestion(InteractionVideoData.InteractionQuestion question) {
        if (questionShown || question.choices == null || question.choices.isEmpty()) {
            return;
        }

        runOnUiThread(() -> {
            questionShown = true;
            currentQuestion = question;
            interactionQuestionPositionMs = video_now;
            //新题默认展开选项（不继承上一题的手动收起状态）
            interactionChoicesHiddenByUser = false;

            if (question.pauseVideo == 1 && isPlaying && isPrepared) {
                ijkPlayer.pause();
                isPlaying = false;
                btn_control.setImageResource(playIconRes(false));
            }

            //低分辨率设备横屏时选项会被截断，先按设置把屏幕临时转成竖屏
            enterPortraitForInteractionIfNeeded();

            if (interactionChoiceLayout == null) {
                createInteractionChoiceLayout();
            }

            interactionChoiceLayout.removeAllViews();

            for (InteractionVideoData.InteractionChoice choice : question.choices) {
                if (choice.isHidden == 1) continue;

                if (choice.condition != null && !choice.condition.isEmpty()) {
                    if (!evaluateCondition(choice.condition)) {
                        continue;
                    }
                }

                TextView choiceView = createChoiceView(choice);
                //2×2 网格：每项占一列、等宽；外边距收窄避免两列挤出屏幕
                android.widget.GridLayout.LayoutParams gp = new android.widget.GridLayout.LayoutParams();
                gp.height = android.widget.GridLayout.LayoutParams.WRAP_CONTENT;
                if (Build.VERSION.SDK_INT >= 21) {
                    gp.width = 0;
                    gp.columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f);
                } else {
                    gp.width = Math.max(1, screen_width / 2 - ToolsUtil.dp2px(8f));
                    gp.columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED);
                }
                gp.setMargins(ToolsUtil.dp2px(4f), ToolsUtil.dp2px(5f),
                        ToolsUtil.dp2px(4f), ToolsUtil.dp2px(5f));
                choiceView.setLayoutParams(gp);
                interactionChoiceLayout.addView(choiceView);
            }

            if (interactionChoiceLayout.getChildCount() > 0) {
                clampInteractionChoiceHeight();
                setInteractionChoicesVisible(true);
            }
        });
    }

    private void setInteractionChoicesVisible(boolean visible) {
        questionShown = visible;
        if (!visible) interactionChoicesHiddenByUser = false;
        applyInteractionChoicesVisibility();
    }

    /**
     * 选项总高超过屏幕一半时给外层 ScrollView 定高，让它内部滚动；没超就按内容自然高度。
     *
     * <p>互动视频一道题最多能有五六个选项，小屏横屏时这一列会顶到屏幕上沿并继续被裁掉，
     * 排在最前面的选项连点都点不到。定高 + 滚动至少保证每一个都能选。
     */
    private void clampInteractionChoiceHeight() {
        if (interactionChoiceLayout == null || interactionChoiceScroll == null) return;
        View root = findViewById(R.id.root_layout);
        int width = root != null ? root.getWidth() : 0;
        if (width <= 0) width = getResources().getDisplayMetrics().widthPixels;
        //2×2 排布后选项更矮：容器上限压到半屏高，确保整块选项严格落在屏幕下半部分。
        //底部还留 48dp 给显隐按钮，可用高度再扣掉这部分，保证不重叠、不出屏。
        int bottomReserve = ToolsUtil.dp2px(56);
        int maxHeight = Math.max(ToolsUtil.dp2px(120),
                getResources().getDisplayMetrics().heightPixels / 2 - bottomReserve);
        try {
            //GridLayout 需要确定的宽度才能把 2 列算准，这里给 EXACTLY 屏宽。
            interactionChoiceLayout.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int contentHeight = interactionChoiceLayout.getMeasuredHeight();
            ViewGroup.LayoutParams lp = interactionChoiceScroll.getLayoutParams();
            lp.height = contentHeight > maxHeight ? maxHeight : ViewGroup.LayoutParams.WRAP_CONTENT;
            interactionChoiceScroll.setLayoutParams(lp);
        } catch (Throwable t) {
            Logu.e("互动视频", "计算选项高度失败：" + t);
        }
    }

    /**
     * 「互动选项自动竖屏」：显示选项前把横屏切成竖屏，让选项有足够的竖向空间。
     * 只在开关打开、当前确实横屏、且没用软件旋屏（自己转 View，不跟系统方向走）时才动。
     */
    private void enterPortraitForInteractionIfNeeded() {
        if (interactionPortraitTemp || destroyed) return;
        if (!SharedPreferencesUtil.getBoolean("player_interaction_portrait", false)) return;
        if (!screen_landscape) return;
        if (SharedPreferencesUtil.getBoolean("dev_player_rotate_software", false)) return;
        interactionPortraitTemp = true;
        screen_landscape = false;
        safeSetRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        Logu.v("互动视频", "显示选项，临时切竖屏");
    }

    /** 选项收起后把方向还原回横屏；只有临时切过才还原，用户自己的方向不动 */
    private void restoreLandscapeAfterInteraction() {
        if (!interactionPortraitTemp || destroyed) return;
        interactionPortraitTemp = false;
        screen_landscape = true;
        safeSetRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        Logu.v("互动视频", "选项收起，还原横屏");
    }

    /**
     * 设置屏幕方向的唯一入口，必须走这里，不要再直接调 {@code setRequestedOrientation}。
     *
     * <p>部分手表 ROM 把三方应用放进 <b>home 类型</b>的任务栈，AMS 会直接抛
     * {@code IllegalStateException: Can't change activity type once set: {... mActivityType=home}
     * activityType=standard}（线上 Mi Watch Android 9，点旋转按钮时 1 分钟内崩两次）。
     * 这是 ROM 侧的任务类型限制，应用层无法纠正，只能接住并保持当前方向。
     */
    private void safeSetRequestedOrientation(int orientation) {
        try {
            setRequestedOrientation(orientation);
        } catch (Throwable t) {
            Logu.w("player", "设置屏幕方向失败（保持当前方向）: " + t);
        }
    }

    private TextView createChoiceView(InteractionVideoData.InteractionChoice choice) {
        TextView choiceView = (TextView) LayoutInflater.from(this).inflate(R.layout.cell_interaction_choice, null);
        choiceView.setText(choice.option);
        float fontSize = SharedPreferencesUtil.getFloat("player_interaction_choice_size", 17.0f);
        choiceView.setTextSize(fontSize);
        //2×2 两列排布：cell XML 的 28dp 横向 padding 在半屏列宽里过宽，收窄防文字被挤没。
        choiceView.setPadding(ToolsUtil.dp2px(10f), ToolsUtil.dp2px(14f),
                ToolsUtil.dp2px(10f), ToolsUtil.dp2px(14f));
        choiceView.setMaxLines(3);
        choiceView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        choiceView.setOnClickListener(v -> {
            if (questionShown && currentQuestion != null && currentQuestion.choices.contains(choice))
                handleChoiceSelection(choice);
        });
        return choiceView;
    }

    private void createInteractionChoiceLayout() {
        RelativeLayout rootLayout = findViewById(R.id.root_layout);

        //底部「隐藏/显示选项」开关：贴在屏幕最底部、独立于选项容器，收起选项后仍可见可点。
        //放在 ScrollView 之下（后 addView 层级更高），bottomMargin=8dp 不贴屏幕物理边缘。
        interactionToggleBtn = new TextView(this);
        interactionToggleBtn.setId(View.generateViewId());
        interactionToggleBtn.setText("隐藏选项");
        interactionToggleBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
        interactionToggleBtn.setTextColor(ThemeManager.getOnSurface());
        interactionToggleBtn.setGravity(android.view.Gravity.CENTER);
        int padH = ToolsUtil.dp2px(18f), padV = ToolsUtil.dp2px(8f);
        interactionToggleBtn.setPadding(padH, padV, padH, padV);
        interactionToggleBtn.setBackground(StateLayer.pill(
                ContextCompat.getColor(this, R.color.player_chrome_bg), ThemeManager.getOutlineVariant(),
                getResources().getDimensionPixelSize(R.dimen.card_stroke_new),
                getResources().getDimension(R.dimen.card_round_new), ThemeManager.getOnSurface()));
        RelativeLayout.LayoutParams btnParams = new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.WRAP_CONTENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT);
        btnParams.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        btnParams.addRule(RelativeLayout.CENTER_HORIZONTAL);
        btnParams.setMargins(0, 0, 0, ToolsUtil.dp2px(8f));
        interactionToggleBtn.setVisibility(View.GONE);
        interactionToggleBtn.setOnClickListener(v -> {
            interactionChoicesHiddenByUser = !interactionChoicesHiddenByUser;
            applyInteractionChoicesVisibility();
        });

        //外层 ScrollView：选项 2×2 排布，超过下半屏容量时在容器内滚动，绝不顶出屏幕。
        //贴底、bottomMargin 给底部开关按钮留位（48dp），高度由 clamp 限制为最多半个屏高。
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(false);
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT
        );
        params.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        params.setMargins(0, 0, 0, ToolsUtil.dp2px(48f)); // 48dp 让开底部显隐按钮
        scroll.setLayoutParams(params);
        scroll.setVisibility(View.GONE);

        //2 列 GridLayout：每个选项等宽 (columnWeight=1)，整体水平居中。
        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(2);
        grid.setUseDefaultMargins(false);
        scroll.addView(grid, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));

        interactionChoiceLayout = grid;
        interactionChoiceScroll = scroll;
        //图层顺序（用户反馈"显示按钮挡住播放按钮"后的最终方案）：
        //① toggle 按钮插到 layout_control 之前——图层低于 qookie 圆盘 HUD 与其它控制，
        //   贴在底部正中也不会盖住圆盘 90° 槽位的播放键；点击时因为该区域圆盘无子 View，
        //   事件仍穿透到按钮。② 选项容器 scroll 追加到末尾（最高层），选项本身可正常点。
        if (qookie_layout) {
            //qookie：插到 control_layout 之前（低图层），不挡圆盘底部正中播放键。
            int ctrlIndex = rootLayout.indexOfChild(findViewById(R.id.control_layout));
            if (ctrlIndex >= 0) rootLayout.addView(interactionToggleBtn, ctrlIndex);
            else rootLayout.addView(interactionToggleBtn, 0);
        } else {
            //其它播放器样式：保持末尾（高位），避免被矩形控制栏盖住。
            rootLayout.addView(interactionToggleBtn);
        }
        rootLayout.addView(scroll);
    }

    /** 按「用户是否手动收起」决定选项容器与底部开关按钮的显示。 */
    private void applyInteractionChoicesVisibility() {
        if (interactionChoiceScroll != null) {
            interactionChoiceScroll.setVisibility(
                    questionShown && !interactionChoicesHiddenByUser ? View.VISIBLE : View.GONE);
        }
        if (interactionToggleBtn != null) {
            interactionToggleBtn.setVisibility(questionShown ? View.VISIBLE : View.GONE);
            interactionToggleBtn.setText(interactionChoicesHiddenByUser ? "显示选项" : "隐藏选项");
        }
    }

    private boolean evaluateCondition(String condition) {
        if (interactionData == null || interactionData.hiddenVars == null || condition == null || condition.isEmpty()) {
            return true;
        }
        
        try {
            String result = condition;
            for (InteractionVideoData.InteractionHiddenVar var : interactionData.hiddenVars) {
                if (var.idV2 != null && !var.idV2.isEmpty()) {
                    String pattern = "\\b" + Pattern.quote(var.idV2) + "\\b";
                    result = result.replaceAll(pattern, String.valueOf(var.value));
                }
                if (var.id != null && !var.id.isEmpty() && !var.id.equals(var.idV2)) {
                    String pattern = "\\b" + Pattern.quote(var.id) + "\\b";
                    result = result.replaceAll(pattern, String.valueOf(var.value));
                }
            }
            
            return evaluateExpression(result);
        } catch (Exception e) {
            Logu.e("互动视频", "条件判断失败: " + e.getMessage());
            return true;
        }
    }

    private boolean evaluateExpression(String expr) {
        try {
            expr = expr.trim();
            if (expr.contains(">=")) {
                String[] parts = expr.split(">=");
                long left = Long.parseLong(parts[0].trim());
                long right = Long.parseLong(parts[1].trim());
                return left >= right;
            } else if (expr.contains("<=")) {
                String[] parts = expr.split("<=");
                long left = Long.parseLong(parts[0].trim());
                long right = Long.parseLong(parts[1].trim());
                return left <= right;
            } else if (expr.contains(">")) {
                String[] parts = expr.split(">");
                long left = Long.parseLong(parts[0].trim());
                long right = Long.parseLong(parts[1].trim());
                return left > right;
            } else if (expr.contains("<")) {
                String[] parts = expr.split("<");
                long left = Long.parseLong(parts[0].trim());
                long right = Long.parseLong(parts[1].trim());
                return left < right;
            } else if (expr.contains("==")) {
                String[] parts = expr.split("==");
                long left = Long.parseLong(parts[0].trim());
                long right = Long.parseLong(parts[1].trim());
                return left == right;
            } else if (expr.contains("!=")) {
                String[] parts = expr.split("!=");
                long left = Long.parseLong(parts[0].trim());
                long right = Long.parseLong(parts[1].trim());
                return left != right;
            }
        } catch (Exception e) {
            Logu.e("互动视频", "表达式计算失败: " + expr);
        }
        return true;
    }

    private void handleChoiceSelection(InteractionVideoData.InteractionChoice choice) {
        if (interactionBusy || !isPrepared || destroyed || isFinishing() || interactionData == null) return;
        final InteractionVideoData source = interactionData;
        final InteractionVideoData.InteractionQuestion question = currentQuestion;
        final boolean shouldResume = isReopenedInteractionQuestion
                || (question != null && question.pauseVideo == 1);
        final InteractionBacktrack.Checkpoint checkpoint = InteractionBacktrack.capture(
                aid, cid, interactionGraphVersion, interactionQuestionPositionMs, source, question);
        final long sourceAid = aid, sourceCid = cid, version = interactionGraphVersion;
        final int mediaToken = switchToken;
        final PlayerData target = choice.cid > 0 && choice.cid != sourceCid
                ? interactionPageRequest(choice.cid, "") : null;
        final int request = beginInteractionTransition();
        CenterThreadPool.run(() -> {
            try {
                InteractionVideoData newData =
                        InteractionVideoApi.getEdgeInfo(sourceAid, null, version, choice.id);
                if (newData == null) throw new IOException("互动节点为空");
                if (target != null) {
                    target.title = newData.title;
                    fetchInteractionPage(target);
                }
                runOnUiThread(() -> {
                    if (!finishInteractionRequest(request, mediaToken, source)) return;
                    if (choice.nativeAction != null && !choice.nativeAction.isEmpty()) {
                        executeNativeAction(choice.nativeAction);
                    }
                    interactionBacktrack.record(checkpoint, newData);
                    hideInteractionChoices();
                    isReopenedInteractionQuestion = false;
                    if (target != null) {
                        applyInteractionPage(target, newData, null);
                    } else {
                        interactionData = newData;
                        currentEdgeId = newData.edgeId;
                        updateDebugButtonVisibility();
                        if (shouldResume && !isPlaying && !finishWatching
                                && (!inBackground || SharedPreferencesUtil.getBoolean("player_background", false))) {
                            playerResume();
                        }
                    }
                    updateInteractionBacktrackVisibility();
                });
            } catch (Exception e) {
                Logu.e("互动视频", "处理选择失败: " + e.getMessage());
                runOnUiThread(() -> {
                    if (finishInteractionRequest(request, mediaToken, source)) MsgUtil.showMsg("处理选择失败，请重试");
                });
            }
        });
    }

    private void hideInteractionChoices() {
        setInteractionChoicesVisible(false);
        currentQuestion = null;
        restoreLandscapeAfterInteraction();
    }

    private void resetInteractionBacktracking() {
        interactionRequest++;
        interactionBusy = false;
        isReopenedInteractionQuestion = false;
        pendingInteractionRewind = null;
        rewindOrigin = null;
        pendingInteractionRecovery = null;
        interactionBacktrack.clear();
        updateInteractionBacktrackVisibility();
    }

    private InteractionBacktrack.Checkpoint availableInteractionRewind() {
        if (!isPrepared || playerError || isLiveMode || isAudioOnlyMode || interactionBusy || pendingInteractionRewind != null
                || destroyed || isFinishing()) return null;
        return interactionBacktrack.available(aid, interactionGraphVersion, interactionData);
    }

    private void loadVideoPolls() {
        if (!isOnlineVideo || isLiveMode || isThirdPartyPlayback || epid != 0 || aid <= 0 || cid <= 0
                || (loadedPollAid == aid && loadedPollCid == cid)) {
            updateVideoPollVisibility();
            return;
        }
        final long requestAid = aid;
        final long requestCid = cid;
        final int requestToken = ++pollRequestToken;
        loadedPollAid = requestAid;
        loadedPollCid = requestCid;
        videoPolls = java.util.Collections.emptyList();
        if (videoPollDialog != null) videoPollDialog.dismiss();
        updateVideoPollVisibility();
        CenterThreadPool.run(() -> {
            try {
                List<VideoPoll> polls = VideoPollApi.get(requestAid, requestCid);
                runOnUiThread(() -> {
                    if (!destroyed && requestToken == pollRequestToken && requestAid == aid && requestCid == cid
                            && requestAid == loadedPollAid && requestCid == loadedPollCid) {
                        videoPolls = polls;
                        updateVideoPollVisibility();
                    }
                });
            } catch (IOException ignored) {
                // Votes are optional: no popup, retry loop, or playback failure on weak networks.
            }
        });
    }

    private void updateVideoPollVisibility() {
        updateVideoPollVisibility(seekHoldTargetMs >= 0 ? (int) seekHoldTargetMs : video_now);
    }

    private void updateVideoPollVisibility(int positionMs) {
        VideoPoll poll = null;
        if (isPrepared && aid == loadedPollAid && cid == loadedPollCid) {
            for (VideoPoll candidate : videoPolls) {
                if (candidate.isVisibleAt(positionMs)) {
                    poll = candidate;
                    break;
                }
            }
        }
        if (visibleVideoPoll == poll) return;
        visibleVideoPoll = poll;
        if (videoPollButton != null) {
            videoPollButton.setVisibility(poll == null ? View.GONE : View.VISIBLE);
            clampQuickMenuWidth();
        }
        if (qookieHud != null) qookieHud.setVideoPollAvailable(poll != null);
    }

    private void showVideoPoll() {
        updateVideoPollVisibility();
        VideoPoll poll = visibleVideoPoll;
        if (poll == null || destroyed || isFinishing()) return;
        if (videoPollDialog != null && videoPollDialog.isShowing()) return;
        // currentPageIndex changes before the async switch resolves. Use the active media CID.
        int activePartIndex = cids == null ? -1 : cids.indexOf(cid);
        int part = activePartIndex >= 0 ? activePartIndex + 1 : currentPageIndex + 1;
        String officialUrl = "https://www.bilibili.com/video/av" + aid + "?p=" + part + "&t=" + poll.startMs / 1000;
        StringBuilder details = new StringBuilder(getString(R.string.player_video_poll_read_only));
        for (VideoPoll.Option option : poll.options) {
            details.append("\n").append(option.label).append(" · ").append(option.count).append("票");
        }
        videoPollDialog = new AdaptiveDialog.Builder(this)
                .setTitle(poll.question)
                .setMessage(details)
                .setNegativeButton(R.string.player_video_poll_close, null)
                .setPositiveButton(R.string.player_video_poll_official, (dialog, which) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(officialUrl)));
                    } catch (ActivityNotFoundException ignored) {
                        MsgUtil.showMsg(getString(R.string.player_video_poll_no_handler));
                    }
                }).show();
    }

    private void updateInteractionBacktrackVisibility() {
        boolean available = availableInteractionRewind() != null;
        if (interactionBacktrackButton != null) {
            int visibility = available ? View.VISIBLE : View.GONE;
            if (interactionBacktrackButton.getVisibility() != visibility) {
                interactionBacktrackButton.setVisibility(visibility);
                clampQuickMenuWidth();
            }
        }
        if (qookieHud != null) qookieHud.setInteractionBacktrackAvailable(available);
    }

    private int beginInteractionTransition() {
        interactionBusy = true;
        updateInteractionBacktrackVisibility();
        return ++interactionRequest;
    }

    private boolean finishInteractionRequest(int request, int mediaToken, InteractionVideoData source) {
        if (destroyed || isFinishing() || request != interactionRequest) return false;
        interactionBusy = false;
        updateInteractionBacktrackVisibility();
        return mediaToken == switchToken && source == interactionData && isPrepared && !playerError;
    }

    private void rewindInteractionChoice() {
        InteractionBacktrack.Checkpoint checkpoint = availableInteractionRewind();
        if (checkpoint == null) return;
        final InteractionVideoData source = interactionData;
        final InteractionVideoData restored = checkpoint.restore();
        if (qookieHud != null && qookieHud.isMoreOpened()) toggleQookieMore();
        if (qookieHud == null && menu_opened && btn_menu != null) btn_menu.performClick();
        if (checkpoint.cid == cid) {
            interactionData = restored;
            currentEdgeId = restored.edgeId;
            reopenInteractionQuestion(checkpoint, true);
            return;
        }
        final PlayerData target = interactionPageRequest(checkpoint.cid, restored.title);
        final int mediaToken = switchToken;
        final int request = beginInteractionTransition();
        CenterThreadPool.run(() -> {
            try {
                fetchInteractionPage(target);
                runOnUiThread(() -> {
                    if (finishInteractionRequest(request, mediaToken, source)) {
                        rewindOrigin = snapshotInteractionOrigin();
                        hideInteractionChoices();
                        applyInteractionPage(target, restored, checkpoint);
                    }
                });
            } catch (Exception e) {
                Logu.w("互动视频", "回溯取流失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    if (finishInteractionRequest(request, mediaToken, source))
                        MsgUtil.showMsg(getString(R.string.player_interaction_backtrack_failed));
                });
            }
        });
    }

    private void reopenInteractionQuestion(InteractionBacktrack.Checkpoint checkpoint, boolean pauseNative) {
        hideInteractionChoices();
        finishWatching = false;
        playerPause(pauseNative);
        seekToPosition(checkpoint.positionMs);
        isReopenedInteractionQuestion = true;
        showInteractionQuestion(checkpoint.question);
        interactionBacktrack.consume(checkpoint);
        updateDebugButtonVisibility();
        updateInteractionBacktrackVisibility();
    }

    /** 备用入口：取流虽成功但目标在首帧前报错时，重新打开原片段，不消耗回溯记录。 */
    private InteractionRewindOrigin snapshotInteractionOrigin() {
        PlayerData media = interactionPageRequest(cid, videoTitle);
        media.currentPageIndex = currentPageIndex;
        media.videoUrl = video_url;
        media.audioUrl = dashAudio;
        if (videoCandidates != null) media.videoUrls.addAll(videoCandidates);
        if (audioCandidates != null) media.audioUrls.addAll(audioCandidates);
        media.durationMs = videoDurationMs;
        media.danmakuUrl = danmaku_url;
        media.qn = currentQuality;
        media.actualQn = actualQuality;
        media.requestedQn = requestedQuality;
        media.qnStrList = qnStrList;
        media.qnValueList = qnValueList;
        return new InteractionRewindOrigin(media, interactionData, currentQuestion, video_now,
                isPlaying, finishWatching, isReopenedInteractionQuestion);
    }

    private void recoverInteractionOrigin() {
        InteractionRewindOrigin original = rewindOrigin;
        if (original == null || destroyed || isFinishing()) return;
        rewindOrigin = null;
        pendingInteractionRecovery = original;
        applyInteractionPage(original.media, original.data, null);
        MsgUtil.showMsg("回溯片段无法播放，正在恢复原剧情");
    }

    private void restoreInteractionOrigin(InteractionRewindOrigin original) {
        finishWatching = original.finished;
        isReopenedInteractionQuestion = original.reopened;
        if (original.playing && (!inBackground || SharedPreferencesUtil.getBoolean("player_background", false))) {
            seekToPosition(original.positionMs);
            ijkPlayer.start();
        } else {
            playerPause(false);
            seekToPosition(original.positionMs);
        }
        if (original.question != null) showInteractionQuestion(original.question);
    }

    private static final class InteractionRewindOrigin {
        final PlayerData media;
        final InteractionVideoData data;
        final InteractionVideoData.InteractionQuestion question;
        final long positionMs;
        final boolean playing, finished, reopened;

        InteractionRewindOrigin(PlayerData media, InteractionVideoData data,
                InteractionVideoData.InteractionQuestion question, long positionMs,
                boolean playing, boolean finished, boolean reopened) {
            this.media = media;
            this.data = data;
            this.question = question;
            this.positionMs = positionMs;
            this.playing = playing;
            this.finished = finished;
            this.reopened = reopened;
        }
    }

    private PlayerData interactionPageRequest(long targetCid, String title) {
        PlayerData playerData = new PlayerData();
        playerData.aid = aid;
        playerData.cid = targetCid;
        playerData.title = title;
        playerData.mid = mid;
        playerData.requestedQn = PlaybackQualityPolicy.valid(requestedQuality)
                ? requestedQuality : NetworkPlaybackQuality.preferredQuality(this);
        playerData.qn = PlaybackQualityPolicy.effective(playerData.requestedQn);
        playerData.currentPageIndex = currentPageIndex;
        if (pagenames != null && cids != null) {
            playerData.pagenames = pagenames;
            playerData.cids = cids;
            int newPageIndex = cids.indexOf(targetCid);
            if (newPageIndex >= 0) playerData.currentPageIndex = newPageIndex;
        }
        return playerData;
    }

    private void fetchInteractionPage(PlayerData target) throws IOException, JSONException {
        if (fixedOnlineQuality > 0) PlayerApi.getOnlineVideoExact(target, fixedOnlineQuality, false);
        else PlayerApi.getOnlineVideo(target);
        if (target.videoUrl == null || target.videoUrl.isEmpty()) throw new IOException("互动片段无播放地址");
    }

    /** 地址准备好后才接管播放器；复用现有单 Surface 的释放、建播和弹幕流程。 */
    private void applyInteractionPage(PlayerData playerData, InteractionVideoData newData,
                                      InteractionBacktrack.Checkpoint checkpoint) {
        final int myToken = ++switchToken;
        //先摘掉播放状态再释放播放器，避免进度定时器在 release 期间读到已释放实例
        isPrepared = false;
        isPlaying = false;

        retirePlayer();
        if (mDanmakuView != null) {
            Logu.w("弹幕控制", "release(互动跳转) 弹幕时钟=" + safeDanmakuTime() + " 新cid=" + playerData.cid);
            DanmakuView oldDanmaku = mDanmakuView;
            mDanmakuView = null;
            mContext = null;
            oldDanmaku.resetForPlayback();
        }

        cid = playerData.cid;
        currentPageIndex = playerData.currentPageIndex;
        nativeSingleFileFallback.reset();
        adoptVideoSource(playerData);
        if (pendingInteractionRecovery != null && pendingInteractionRecovery.media == playerData) {
            dashAudio = playerData.audioUrl;
        }
        videoDurationMs = playerData.durationMs;
        danmaku_url = playerData.danmakuUrl;
        final int danmakuGeneration = ++danmakuContentGeneration;
        text_title.setText(newData.title);
        videoTitle = newData.title;
        currentEdgeId = newData.edgeId;

        qnStrList = playerData.qnStrList;
        qnValueList = playerData.qnValueList;

        loading_info.setVisibility(View.VISIBLE);
        anim_loading.start();
        loading_text0.setText("加载互动分P");
        finishWatching = false;
        progress_history = 0;
        //换视频/换分P要丢掉上一集的待执行弹幕跳转，否则新弹幕起来会跳到上一集的位置
        pendingDanmakuSeekMs = -1;
        resetSubtitleForContent();
        viewPoints = null;
        viewPointAdapter = null;
        if (btn_viewpoint != null) {
            btn_viewpoint.setVisibility(View.GONE);
        }

        interactionData = newData;
        pendingInteractionRewind = checkpoint;
        updateInteractionBacktrackVisibility();
        currentQuestion = null;
        questionShown = false;
        if (interactionChoiceLayout != null) {
            setInteractionChoicesVisible(false);
            interactionChoiceLayout.removeAllViews();
        }

        mDanmakuView = findViewById(R.id.sv_danmaku);

        //旧实例 release 完成后再重建：ijkSurface 单实例，两个 native 播放器不能同时挂同一 Surface
        runAfterPlayerReleased(() -> {
            if (destroyed || myToken != switchToken) return;
            ijkPlayer = IjkBackend.createPlayer();

            setDisplay();
        });

        layout_control.postDelayed(() -> CenterThreadPool.run(() -> {
            if (destroyed || myToken != switchToken || danmakuGeneration != danmakuContentGeneration)
                return;

            runOnUiThread(() -> {
                loading_text0.setText("装填弹幕中");
                loading_text1.setText("(≧∇≦)");
            });

            if (isOnlineVideo) {
                danmakuFile = new File(getCacheDir(), "danmaku.xml");
                if (danmakuFile.exists()) {
                    danmakuFile.delete();
                }
                downdanmu();
            }

            if (!destroyed) maybeAutoSubtitle();


            if (!destroyed && isOnlineVideo && aid > 0 && cid > 0 && SharedPreferencesUtil.getBoolean("player_show_viewpoints", false)) {
                loadViewPoints();
            }
        }), 60);
    }

    private void executeNativeAction(String nativeAction) {
        if (interactionData == null || interactionData.hiddenVars == null || nativeAction == null || nativeAction.isEmpty()) {
            return;
        }

        String[] actions = nativeAction.split(";");
        for (String action : actions) {
            action = action.trim();
            if (action.isEmpty()) continue;

            try {
                if (action.contains("=")) {
                    String[] parts = action.split("=");
                    if (parts.length == 2) {
                        String varId = parts[0].trim();
                        String valueExpr = parts[1].trim();
                        
                        long value = evaluateValueExpression(valueExpr);
                        
                        for (InteractionVideoData.InteractionHiddenVar var : interactionData.hiddenVars) {
                            if ((var.idV2 != null && var.idV2.equals(varId)) || 
                                (var.id != null && var.id.equals(varId))) {
                                var.value = value;
                                break;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                Logu.e("互动视频", "执行动作失败: " + action);
            }
        }
    }

    private long evaluateValueExpression(String expr) {
        try {
            expr = expr.trim();
            if (expr.contains("+")) {
                String[] parts = expr.split("\\+");
                long sum = 0;
                for (String part : parts) {
                    sum += evaluateValueExpression(part.trim());
                }
                return sum;
            } else if (expr.contains("-")) {
                String[] parts = expr.split("-");
                long result = evaluateValueExpression(parts[0].trim());
                for (int i = 1; i < parts.length; i++) {
                    result -= evaluateValueExpression(parts[i].trim());
                }
                return result;
            } else {
                if (interactionData != null && interactionData.hiddenVars != null) {
                    for (InteractionVideoData.InteractionHiddenVar var : interactionData.hiddenVars) {
                        if ((var.idV2 != null && expr.equals(var.idV2)) || 
                            (var.id != null && expr.equals(var.id))) {
                            return var.value;
                        }
                    }
                }
                if (expr.contains(".")) {
                    return (long) Double.parseDouble(expr);
                } else {
                    return Long.parseLong(expr);
                }
            }
        } catch (Exception e) {
            Logu.e("互动视频", "值表达式计算失败: " + expr + ", 错误: " + e.getMessage());
            return 0;
        }
    }

    private void showInteractionDebugDialog() {
        if (interactionData == null || interactionData.hiddenVars == null || interactionData.hiddenVars.isEmpty()) {
            MsgUtil.showMsg("当前没有互动视频变量");
            return;
        }

        InteractionDebugActivity.setInteractionData(interactionData);
        Intent intent = new Intent(this, InteractionDebugActivity.class);
        startActivity(intent);
    }

    @Override
    public void finish() {
        if (isFinishing()) return;
        if (isPlaying)
            playerPause();
        Intent result = null;
        if (ijkPlayer != null) {
            result = new Intent();
            //只回传后台定时器维护的 video_now。finish() 跑在主线程，而退出瞬间播放器往往还在收尾 seek，
            //此时 ijkPlayer.getCurrentPosition() 可能长时间不返回——它会直接卡死主线程（表现为"退出播放后整个应用卡死"），
            //且卡在这里连 setResult 都执行不到，连进度都会一起丢。250ms 的精度对续播足够。
            int progressMs = video_now;
            result.putExtra("progress", progressMs);
            //回传最终观看的 cid：播放中可能切过分P，跳转页(JumpToPlayerActivity)退出上报必须用这个 cid，
            //否则会用进入时的旧P cid + 新P的进度覆盖掉播放器已上报的正确记录
            result.putExtra("cid", cid);
            Logu.d("进度回传", String.valueOf(progressMs));
        }
        if (watchLaterAdvance) {
            if (result == null) result = new Intent();
            result.putExtra(com.RobinNotBad.BiliClient.activity.video.WatchLaterQueue.EXTRA_ADVANCE, true);
        }
        //自动换线：把「这条线路播放失败」带回选集页；即使播放器还没初始化出 ijkPlayer 也要回传
        if (thirdAutoRetryRequested) {
            if (result == null) result = new Intent();
            result.putExtra("third_playback_failed", true);
            result.putExtra("third_failed_channel_key", thirdChannelKey);
        }
        if (result != null)
            setResult(RESULT_OK, result);
        else
            setResult(RESULT_CANCELED);
        if (ijkPlayer != null) {
            // 在旧页完全销毁前就把 release 放进队列，快速返回再打开不会抢先创建 native 实例。
            // 先保存本地进度：常规 onPause/onDestroy 保存路径需要非空的播放器。
            saveLocalProgressNow();
            retirePlayer();
        }
        super.finish();
    }
}

package com.RobinNotBad.BiliClient.activity.player;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.style.AbsoluteSizeSpan;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.ViewTreeObserver;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.os.HandlerCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.FocusedLyricFrame;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.api.AudioApi;
import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.model.KuwoSong;
import com.RobinNotBad.BiliClient.util.KuwoDownloadDialogs;
import com.RobinNotBad.BiliClient.util.KuwoFavoriteDialogs;
import com.RobinNotBad.BiliClient.util.KuwoFavoriteStore;
import com.RobinNotBad.BiliClient.util.KaraokeLyric;
import com.RobinNotBad.BiliClient.util.LyricProvider;
import com.RobinNotBad.BiliClient.util.music.LrcParser;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PressFeedback;
import com.RobinNotBad.BiliClient.util.RoundMorePage;
import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;
import com.RobinNotBad.BiliClient.util.PlayerMoreHold;
import com.RobinNotBad.BiliClient.util.RoundLyricFocus;
import com.RobinNotBad.BiliClient.activity.settings.AudioPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.util.RoundVolumeOverlay;
import com.RobinNotBad.BiliClient.util.RoundPlayerUi;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;
import com.RobinNotBad.BiliClient.util.MediaStreamVolume;
import com.RobinNotBad.BiliClient.util.VolumeKeyHelper;
import com.RobinNotBad.BiliClient.util.audio.AudioEffectPrefs;
import com.RobinNotBad.BiliClient.util.audio.AudioEqPreset;
import com.RobinNotBad.BiliClient.util.audio.AudioLoudnessPolicy;
import com.google.android.material.card.MaterialCardView;

import java.util.List;
import java.util.Locale;

//收藏夹音频播放：全屏页
//2026-11-05
public class AudioPlayerActivity extends BaseActivity implements AudioPlayerService.Listener {
    //沉浸式页面：顶栏不挂「渐隐黑」页头遮罩（BaseActivity 全局开关的排除项）
    @Override
    protected boolean titlebarFadeEnabled() {
        return false;
    }


    private ImageView cover;
    private TextView title, upName, tvPosition, tvDuration, tvQueueInfo;
    private SeekBar seekBar;
    private SeekBar volumeBar;
    // SeekBar moves its thumb before delivering fromUser; never treat that position as confirmed.
    private int confirmedVolumeLevel = -1;
    /** 音量键之间的百分比数字（用户反馈 2026-11-08：键和滑条挤一行会互相遮挡，拆成两行后补个读数） */
    private TextView volPercent;
    private TextView btnPlayMode;
    private TextView btnAbLoop;
    private TextView btnSleepTimer;
    /** 顶栏倍速按钮文字：点开显示当前倍速，圆屏菜单标签走 contentDescription */
    private TextView speedText;
    /** 主页面倍速入口文字（与单曲循环并排），点击弹倍速选择 */
    private TextView speedMainText;
    /** 听歌音效入口：显示当前音效摘要，点击进音效页 */
    private TextView btnAudioEffect;
    private ImageButton btnPlay;
    /** 音量键：短按系统音量 ±1 档 + 提示，按住 600ms 弹无极调音（用户反馈 2026-11-07） */
    private VolumeKeyHelper volumeKeyHelper;

    private final Handler handler = new Handler(Looper.getMainLooper());
    /** 歌词后台任务：文件读写/解析/网络全在后台线程，代际与取消由协调器统一管理 */
    private final LyricLoadCoordinator lyricCoordinator = new LyricLoadCoordinator(handler::post);
    private final Runnable showLyricLoadingTask = this::showLyricLoading;
    private volatile boolean lyricTasksClosed;
    private boolean dragging = false;

    // ---------------------------- 圆屏播放页（仅圆屏适配开启时启用） ----------------------------
    private boolean roundMode;
    private boolean roundResumed;
    private PlayerMoreHold moreHold;
    private boolean roundSeekReleased;
    private int roundPage = 0; // 0 播放页 / 1 歌词页 / 2 更多页
    // 收藏夹归属异步读取结果：菜单构建（主线程）只读缓存，文件读取在后台
    private long favoriteFolderLookupSongId = -1L;
    private String favoriteFolderLookupName = "";
    /** 覆盖页「更多」：居中滚轮列表（表冠滚动 / 点按执行 / 右滑返回） */
    private RoundMorePage roundMorePage;
    /** 表冠调系统音量的临时浮层；播放器内部固定 100% */
    private RoundVolumeOverlay volumeOverlay;
    private Dialog fineGainDialog;
    private final RoundPlayerUi.CrownSteps crownSteps = new RoundPlayerUi.CrownSteps();
    private final RoundLyricFocus lyricFocus = new RoundLyricFocus();
    private AudioPlayerService.RoundPlaybackOwner roundSeekOwner, roundLyricOwner;
    private String roundLyricKey = "";
    /** 圆屏歌词状态：0 加载中 / 1 有歌词 / 2 无歌词 */
    private int roundLyricsState = 0;
    private ImageView btnVolume, btnMore, btnPlayModeIcon, tabPlay, tabLyric;
    private View pagePlay, pageLyric, pageMore, tabRow;
    private TextView crownHint;
    /** 圆屏歌词当前居中行：用于判断滚动方向并驱动滑入动效 */
    private int roundLyricCenter = -1;
    private FocusedLyricFrame roundLyricFrame;
    // Exact offsets of the logical lyric within the two styled text layers.
    // A logical lyric may itself contain newlines, so counting newline characters
    // from the preceding lyrics would select the wrong span.
    private int roundFocusStart, roundFocusEnd;
    private final RoundPlayerUi.LyricSwipe lyricSwipe = new RoundPlayerUi.LyricSwipe();
    private float lyricSwipeLastY = 0f;
    private boolean lyricSwipeTracking = false;
    private boolean lyricSwipeConsumed = false;
    private float swipeDownX, swipeDownY;
    private boolean swipeTracking = false;
    /** 本次手势已判定为横滑并消费：后续事件不再分发给按钮/列表行，防滑动时误触发点击 */
    private boolean swipeConsumed = false;
    /** 本次手势已经触发翻页/退出（在 MOVE 越过阈值时立刻响应，不等抬手） */
    private boolean swipeApplied = false;
    private Dialog fastLoadTip;
    private String lastCover = "";

    //R6 锁屏模式：纯黑覆盖层 + 时间/电量 + 常亮（手表熄屏会断网）+ 上滑解锁
    private View lockOverlay;
    private TextView lockClock, lockBattery, lockTitle;
    private GestureDetector lockGestureDetector;
    private float lockDownY;
    private boolean lockScreenActive = false;
    private boolean lockBatteryRegistered = false;
    private int lockDriftStep = 0;
    //「界面边距」会把内容容器整圈 padding 掉：锁屏要纯黑铺满，进入时暂存并清零，退出还原
    private View lockPaddingTarget;
    private int lockPadLeft, lockPadTop, lockPadRight, lockPadBottom;
    private boolean lockPaddingCleared = false;

    // 保留原封面呼吸；仅圆屏播放页新增匀速旋转。不可见时取消 animator，不挂后台帧回调。
    private static final int COVER_SPIN_MS = 12000;
    private View coverCard;
    private ObjectAnimator coverBreathe;
    private boolean coverBreatheRunning;
    private ObjectAnimator coverSpin;
    private boolean coverMotionDisposed;
    private final Rect coverVisibleRect = new Rect();
    private ViewTreeObserver coverVisibilityObserver;
    private final ViewTreeObserver.OnGlobalLayoutListener coverLayoutListener =
            this::syncCoverPlayingState;
    private final ViewTreeObserver.OnScrollChangedListener coverScrollListener =
            this::syncCoverPlayingState;
    private final View.OnAttachStateChangeListener coverAttachListener = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View view) {
            observeCoverVisibility();
            syncCoverPlayingState();
        }

        @Override public void onViewDetachedFromWindow(View view) {
            removeCoverVisibilityObserver();
            updateCoverPlayingState(false);
        }
    };

    /** 锁屏页电量：只在锁屏期间注册，和播放器页同一套粘性广播口径，不轮询 */
    private final BroadcastReceiver lockBatteryReceiver = new BroadcastReceiver() {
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
            if (lockBattery != null) {
                lockBattery.setText(percent + "%" + (charging ? "+" : ""));
            }
        }
    };

    //歌词：B站 CC 字幕优先，取不到再走网易云兜底
    private TextView lyricLine, lyricLineOld;
    private LyricProvider.Lyrics lyrics;
    // 逐字歌词（卡拉 OK）渲染状态：开关在「内置播放器设置 → 音量与音频 → 逐字歌词」，默认开
    private static final long KARAOKE_TICK_MS = 100L;
    private final KaraokeLyric.Clock karaokeClock = new KaraokeLyric.Clock();
    private boolean karaokeSettingLast = SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD_DEFAULT;
    private int[] lastKaraokeBuckets;
    private int karaokeRangeStart;
    private boolean karaokeActivityResumed;
    private final Runnable karaokeTicker = new Runnable() {
        @Override
        public void run() {
            if (!shouldRunKaraokeTicker()) return;
            if (wordLyricSettingEnabled() && lyrics != null && !lyrics.isEmpty()) {
                updateLyric(AudioPlayerService.getPositionMs());
            }
            handler.postDelayed(this, KARAOKE_TICK_MS);
        }
    };
    //单曲身份：在线条目是 cid，本地缓存条目是 media 路径（缓存条目通常没有 cid）
    private volatile String lyricKey = "";
    private int lastLyricIndex = -1;
    private int lyricWaitTicks = 0;

    /**
     * 封面按屏幕比例算边长，不再用布局里写死的 220dp。
     *
     * <p>「界面大小」的实现是把 densityDpi 乘倍数（BiliTerminal.java:302），
     * 屏幕可用宽度（dp）随之变小：手表或大字号下 220dp 约等于整屏宽，
     * 又因为是正方形，高度把标题、进度条、按钮全挤出视口——用户看到的就是"封面铺满整屏"。
     *
     * <p>取屏宽 58% 与屏高 34% 的较小值，并夹在「96dp（且不超过半屏宽）」到 240dp 之间，
     * 保证任何界面缩放下四周都有留白、控制区可见。底部仍由 ScrollView 兜底。
     */
    private void applyResponsiveLayout() {
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int widthPx = metrics.widthPixels, heightPx = metrics.heightPixels;
        float density = metrics.density;
        boolean compactStandalone = shouldPinStandaloneControls();
        // App density overrides may over-report resource dimensions on some watch ROMs.
        if (compactStandalone && getScreenProfile() != null) {
            widthPx = Math.min(widthPx, getScreenProfile().widthPx);
            heightPx = Math.min(heightPx, getScreenProfile().heightPx);
        }

        // 封面：取屏宽 56% 与屏高 30% 的较小值，夹在「96dp（且不超半屏宽）」~240dp
        int coverSide = (int) Math.min(widthPx * 0.56f, heightPx * 0.30f);
        int minSide = Math.min((int) (96 * density + 0.5f), (int) (widthPx * 0.4f));
        int maxSide = (int) (240 * density + 0.5f);
        coverSide = Math.max(minSide, Math.min(maxSide, coverSide));
        applySize(findViewById(R.id.coverCard), coverSide, coverSide);

        // 控制行：原先固定 52 + 68 + 52dp、间距 28dp×2，合计 228dp。
        // 窄屏或「界面大小」放大后总宽超过屏幕，右侧"下一首"会被截掉（用户截图可见）。
        // 改为按屏宽比例分配：两侧按钮各 20%、播放键 26%、间距各 5%，合计 76%，永远留白。
        int gap = (int) (widthPx * 0.05f);
        int minTouch = (int) (36 * density + 0.5f);      // 手表触控下限
        int sideBtn = Math.max((int) (widthPx * 0.20f), minTouch);
        int playBtn = Math.max((int) (widthPx * 0.26f), minTouch);
        VideoCard item = AudioQueue.get().current();
        boolean compactCache = item != null
                && CacheAudioControls.pinFirst(item.localPath, widthPx, heightPx, density);
        if (compactCache || compactStandalone) {
            int maxHeight = CacheAudioControls.heightCap(heightPx, density);
            sideBtn = Math.min(sideBtn, maxHeight);
            playBtn = Math.min(playBtn, maxHeight);
        }
        applySize(findViewById(R.id.btnPrev), sideBtn, sideBtn);
        applySize(findViewById(R.id.btnNext), sideBtn, sideBtn);
        applyPlayButtonSize(playBtn, gap);
        reorderSquareControls(compactCache, compactStandalone);
    }

    private boolean compactStandaloneControls;
    private int originalControlsIndex = -1, originalModeIndex = -1;

    private boolean shouldPinStandaloneControls() {
        if (roundMode) return false;
        ScreenProfile.Profile profile = getScreenProfile();
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        return CacheAudioControls.pinStandaloneFirst(AudioQueue.get().isStandaloneAudio(),
                profile == null ? metrics.widthPixels : profile.widthPx,
                profile == null ? metrics.heightPixels : profile.heightPx, metrics.density);
    }

    private void reorderSquareControls(boolean compactCache, boolean compactStandalone) {
        View row = findViewById(R.id.controls);
        View mode = findViewById(R.id.btnPlayMode);
        if (row == null || !(row.getParent() instanceof android.widget.LinearLayout)) return;
        android.widget.LinearLayout column = (android.widget.LinearLayout) row.getParent();
        if (mode == null || mode.getParent() != column) return;
        if (originalControlsIndex < 0) {
            originalControlsIndex = column.indexOfChild(row);
            originalModeIndex = column.indexOfChild(mode);
        }
        if (compactStandaloneControls && !compactStandalone) {
            // A retained Activity may see the queue change back to a folder. Restore the
            // existing XML order before applying the unchanged local-cache behavior.
            column.removeView(row);
            column.removeView(mode);
            column.addView(row, originalControlsIndex);
            column.addView(mode, originalModeIndex);
        }
        if (compactStandalone) {
            // No duplicate action or label: move the original primary controls together,
            // ahead of artwork, only on a very small standalone square playback page.
            if (column.indexOfChild(row) != 0 || column.indexOfChild(mode) != 1) {
                column.removeView(row);
                column.removeView(mode);
                column.addView(row, 0);
                column.addView(mode, 1);
            }
        } else if (compactCache && column.indexOfChild(row) > 0) {
            column.removeView(row);
            column.addView(row, 0);
        }
        compactStandaloneControls = compactStandalone;
    }

    private void applySize(android.view.View view, int width, int height) {
        if (view == null) return;
        android.view.ViewGroup.LayoutParams lp = view.getLayoutParams();
        lp.width = width;
        lp.height = height;
        view.setLayoutParams(lp);
    }

    private void applyPlayButtonSize(int size, int gap) {
        android.view.View play = findViewById(R.id.btnPlay);
        if (play == null) return;
        android.view.ViewGroup.LayoutParams lp = play.getLayoutParams();
        lp.width = size;
        lp.height = size;
        if (lp instanceof android.view.ViewGroup.MarginLayoutParams) {
            android.view.ViewGroup.MarginLayoutParams margins = (android.view.ViewGroup.MarginLayoutParams) lp;
            margins.leftMargin = gap;
            margins.rightMargin = gap;
            margins.setMarginStart(gap);
            margins.setMarginEnd(gap);
        }
        play.setLayoutParams(lp);
    }

    // Starting a standalone AU schedules the service and immediately opens this Activity.
    // On a loaded/old device the first UI refresh can beat Service.onCreate.
    private long serviceStartupUntil;
    private boolean observedService;

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            refreshUi();
            handler.postDelayed(this, 1000);
        }
    };

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!AudioPlayerService.isRunning() && AudioQueue.get().current() == null) {
            MsgUtil.showMsg("没有正在播放的音频");
            finish();
            return;
        }
        observedService = AudioPlayerService.isRunning();
        serviceStartupUntil = android.os.SystemClock.elapsedRealtime() + 10_000L;
        roundMode = getScreenProfile() != null && getScreenProfile().specialPagesRound;
        setContentView(roundMode ? R.layout.activity_audio_player_round : R.layout.activity_audio_player);

        cover = findViewById(R.id.cover);
        coverCard = findViewById(R.id.coverCard);
        title = findViewById(R.id.title);
        upName = findViewById(R.id.upName);
        tvPosition = findViewById(R.id.tvPosition);
        tvDuration = findViewById(R.id.tvDuration);
        tvQueueInfo = findViewById(R.id.tvQueueInfo);
        lyricLine = findViewById(R.id.lyricLine);
        lyricLineOld = findViewById(R.id.lyricLineOld);
        seekBar = findViewById(R.id.seekBar);
        btnPlay = findViewById(R.id.btnPlay);
        if (!roundMode) applyResponsiveLayout();

        //进度条强调色跟随主题：colorControlActivated 是主题属性，自定义主题下 XML 默认色换不了。
        //progressTintList 是 API 21+ 接口，以下保持系统默认渲染
        //圆屏布局用自带白色进度条（round_progress），不要被主题 tint 染色
        if (!roundMode && android.os.Build.VERSION.SDK_INT >= 21) {
            android.content.res.ColorStateList primary =
                    android.content.res.ColorStateList.valueOf(ThemeManager.getPrimary());
            seekBar.setProgressTintList(primary);
            seekBar.setThumbTintList(primary);
        }
        //顶栏「队列/停止」胶囊：图标跟主题 accent 走，和进度条强调色一致（新版美学）
        ((ImageView) findViewById(R.id.queueIcon)).setColorFilter(ThemeManager.getPrimary());
        ((ImageView) findViewById(R.id.stopIcon)).setColorFilter(ThemeManager.getPrimary());

        findViewById(R.id.top).setOnClickListener(v -> finish());
        findViewById(R.id.queueBtn).setOnClickListener(v ->
                startActivity(new Intent(this, AudioQueueActivity.class)));
        //停止并退出：停掉播放服务（顶部悬浮胶囊随之消失），不只是退出本页
        findViewById(R.id.stopBtn).setOnClickListener(v -> {
            AudioPlayerService.stopService(this);
            finish();
        });
        //倍速：顶栏胶囊 + 圆屏「页面操作」入口共用同一点击，弹倍速选择；档位与视频播放器同源
        speedText = findViewById(R.id.speedText);
        //测28：主页面也放入口（`btnSpeedMain`），与单曲循环等控制在一起；点击同样弹倍速选择。
        speedMainText = findViewById(R.id.btnSpeedMain);
        updateSpeedText();
        View speedBtn = findViewById(R.id.speedBtn);
        if (speedBtn != null) speedBtn.setOnClickListener(v -> showSpeedDialog());
        if (speedMainText != null) speedMainText.setOnClickListener(v -> showSpeedDialog());
        btnAudioEffect = findViewById(R.id.btnAudioEffect);
        if (btnAudioEffect != null) {
            btnAudioEffect.setOnClickListener(v -> startActivity(new Intent(this, AudioEffectActivity.class)));
        }
        updateAudioEffectText();
        initLockScreen();
        findViewById(R.id.btnPrev).setOnClickListener(v -> { if (playActionsAllowed()) AudioPlayerService.previous(this); });
        findViewById(R.id.btnNext).setOnClickListener(v -> { if (playActionsAllowed()) AudioPlayerService.next(this); });
        btnPlay.setOnClickListener(v -> { if (playActionsAllowed()) AudioPlayerService.toggle(this); });

        bindVolumeControls();

        //播放模式（1.3.2 反馈）：点击在 列表循环→单曲循环→随机 间轮换，立即存档并生效
        btnPlayMode = findViewById(R.id.btnPlayMode);
        if (btnPlayMode != null) {
            btnPlayMode.setOnClickListener(v -> {
                if (!playActionsAllowed()) return;
                int mode = AudioQueue.get().nextPlayMode();
                AudioQueue.get().setPlayMode(mode);
                SharedPreferencesUtil.putInt(AudioQueue.get().playModePreference(), mode);
                if (roundMode) {
                    updateRoundPlayModeIcon();
                    RoundPlayerUi.showHint(crownHint, AudioQueue.get().currentPlayModeName());
                } else {
                    btnPlayMode.setText(AudioQueue.get().currentPlayModeName());
                    MsgUtil.showMsg(AudioQueue.get().currentPlayModeName());
                }
                btnPlayMode.setContentDescription(AudioQueue.get().currentPlayModeName());
            });
            if (roundMode) updateRoundPlayModeIcon();
            else btnPlayMode.setText(AudioQueue.get().currentPlayModeName());
        }

        btnAbLoop = findViewById(R.id.btnAbLoop);
        if (btnAbLoop != null) {
            btnAbLoop.setOnClickListener(v -> AudioPlayerService.cycleAbLoop());
            btnAbLoop.setOnLongClickListener(v -> {
                if (AudioPlayerService.getAbStartMs() < 0) return false;
                AudioPlayerService.cancelAbLoop();
                return true;
            });
        }

        //定时关闭：计时在服务里跑（退出本页仍生效），本页只负责选择与显示剩余
        btnSleepTimer = findViewById(R.id.btnSleepTimer);
        if (btnSleepTimer != null) {
            btnSleepTimer.setOnClickListener(v -> showSleepTimerDialog());
        }

        //长按标题：把当前这首（仅本地缓存条目）导出成带标签的 mp3
        if (title != null) {
            title.setOnLongClickListener(v -> {
                if (!playActionsAllowed()) return false;
                exportCurrentMp3();
                return true;
            });
        }

        if (roundMode) seekBar.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    roundSeekReleased = false;
                    roundSeekOwner = roundPlayOwnsInput() && event.getPointerCount()==1
                            ? AudioPlayerService.beginRoundSeek() : null;
                    break;
                case MotionEvent.ACTION_UP:
                    roundSeekReleased = true;
                    break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_POINTER_UP:
                    roundSeekOwner = null;
                    roundSeekReleased = false;
                    break;
                default: break;
            }
            return false;
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && playActionsAllowed()) {
                    tvPosition.setText(formatTime(progress));
                    //圆屏布局把 tvPosition 藏成 1dp 占位，拖动时改用轻提示浮层显示时间
                    if (roundMode) showRoundSeekHint(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                dragging = playActionsAllowed();
                if (roundMode && dragging) {
                    showRoundSeekHint(bar.getProgress());
                }
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (!roundMode) {
                    //保留原有的播放操作保护：非圆屏下当前恒为 true，但避免以后扩展条件时漏判
                    if (playActionsAllowed()) {
                        AudioPlayerService.seekTo(AudioPlayerActivity.this, bar.getProgress());
                    }
                    return;
                }
                int target = bar.getProgress();
                AudioPlayerService.RoundPlaybackOwner owner = roundSeekOwner;
                roundSeekOwner = null;
                boolean released = roundSeekReleased;
                roundSeekReleased = false;
                if (released && roundPlayOwnsInput() && AudioPlayerService.seekFromRoundPage(owner, target)) {
                    lyricFocus.acceptedSeek(target, SystemClock.uptimeMillis());
                    roundLyricKey = "";
                    renderRoundLyrics(target);
                }
            }
        });

        if (roundMode) initRoundUi();
        if (coverCard != null) {
            coverCard.addOnAttachStateChangeListener(coverAttachListener);
            observeCoverVisibility();
        }
        AudioPlayerService.addListener(this);
        refreshUi();
        handler.postDelayed(refreshRunnable, 1000);
        maybeShowFastLoadTip();
    }

    /**
     * 首次进入听歌模式时提示「快速加载会占用本地存储」。
     *
     * <p>只在开关处于开启、且没提示过时弹一次：用户可以直接在弹窗里关掉，
     * 读写的与设置页是同一个 key（{@link SharedPreferencesUtil#AUDIO_FAST_LOAD}），
     * 关掉后下一次起播就退回直连，不需要重启应用。
     */
    private void maybeShowFastLoadTip() {
        if (isFinishing() || isDestroyed()) return;
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED, false)) return;
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED, true);
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true)) return;

        fastLoadTip = new AdaptiveDialog.Builder(this)
                .setTitle("听歌快速加载已开启")
                .setMessage("为了让你切歌、拖动进度条更快，会把听过的音频缓存到本地。\n\n"
                        + "最多占用约 80MB 存储空间，超出后自动清理最久没听的；"
                        + "可以随时在「设置 → 内置播放器设置 → 听歌快速加载」关闭。")
                .setPositiveButton("知道了", null)
                .setNegativeButton("关闭快速加载", (dialog, which) -> {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, false);
                    MsgUtil.showMsg("已关闭，可在设置里重新开启");
                })
                .setOnDismissListener(ignored -> fastLoadTip = null)
                .show();
    }

    @Override
    public void onAudioStateChanged() {
        handler.post(() -> {
            refreshUi();
            syncKaraokeTicker();
        });
    }

    private void refreshUi() {
        if (isFinishing() || isDestroyed()) return;
        // A queued cold start is allowed a bounded startup interval; an observed
        // service that stopped, an empty queue, or failed startup still closes the page.
        VideoCard item = AudioQueue.get().current();
        if (!AudioPlayerService.isRunning()) {
            if (observedService || item == null || android.os.SystemClock.elapsedRealtime() >= serviceStartupUntil) {
                finish();
            } else {
                title.setText(item.title);
                tvQueueInfo.setText("正在启动音频服务…");
            }
            return;
        }
        observedService = true;
        if (item == null) {
            finish();
            return;
        }

        if (!roundMode && shouldPinStandaloneControls() != compactStandaloneControls) {
            applyResponsiveLayout();
        }
        title.setText(item.title);
        String modeName = AudioQueue.get().currentPlayModeName();
        if (btnPlayMode != null && !modeName.contentEquals(btnPlayMode.getContentDescription() == null
                ? "" : btnPlayMode.getContentDescription())) {
            if (roundMode) updateRoundPlayModeIcon();
            else btnPlayMode.setText(modeName);
            btnPlayMode.setContentDescription(modeName);
        }
        upName.setText(item.upName != null ? item.upName : "");
        if (item.cover != null && !item.cover.equals(lastCover)) {
            lastCover = item.cover;
            if ("kuwo".equals(item.audioSource)) {
                //酷我封面是外站原图，不能拼 B 站 CDN 缩放后缀
                GlideUtil.requestCoverRaw(cover, item.cover, R.mipmap.placeholder);
            } else {
                GlideUtil.requestCover(cover, item.cover, R.mipmap.placeholder);
            }
        }

        int duration = Math.max(AudioPlayerService.getDurationMs(), 0);
        int position = Math.max(AudioPlayerService.getPositionMs(), 0);
        seekBar.setMax(Math.max(duration, 1));
        if (!dragging) {
            seekBar.setProgress(Math.min(position, Math.max(duration, 1)));
            tvPosition.setText(formatTime(position));
        }
        tvDuration.setText(formatTime(duration));
        if (btnAbLoop != null) {
            int start = AudioPlayerService.getAbStartMs();
            int end = AudioPlayerService.getAbEndMs();
            btnAbLoop.setEnabled(duration > 1000 || start >= 0);
            btnAbLoop.setText(end >= 0 ? getString(R.string.audio_ab_stop, formatTime(start), formatTime(end))
                    : start >= 0 ? getString(R.string.audio_ab_set_b, formatTime(start))
                    : getString(R.string.audio_ab_set_a));
        }
        boolean roundPlaying = AudioPlayerService.isPlaying();
        if (roundMode) {
            btnPlay.setImageResource(roundPlaying
                    ? R.drawable.icon_round_pause : R.drawable.icon_round_play);
        } else {
            btnPlay.setImageResource(roundPlaying
                    ? R.drawable.btn_player_pause : R.drawable.btn_player_play);
        }
        if (lockScreenActive && lockTitle != null) lockTitle.setText(item.title);
        updateCoverPlayingState(AudioPlayerService.isPlaying());
        //定时关闭的剩余时间：refreshUi 每秒跑一次，倒计时靠这里刷新
        //（漏了这一步会导致设了定时后按钮仍显示「定时关闭」，看起来像没生效）
        updateSleepTimerText();
        if (volumeBar != null && (!volumeBar.isEnabled() || !volumeBar.isPressed()))
            syncVolumeUi();

        String folder = AudioQueue.get().getFolderName();
        String info = AudioQueue.get().positionText()
                + (folder == null || folder.isEmpty() ? "" : " · " + folder);
        if (AudioPlayerService.isResolving()) {
            boolean cached = item.localPath != null && !item.localPath.isEmpty();
            info = (cached ? "正在加载缓存音频…  " : "正在解析音源…  ") + info;
        }
        tvQueueInfo.setText(info);

        if (roundMode) {
            AudioPlayerService.RoundPlaybackOwner current = AudioPlayerService.currentRoundPlaybackOwner();
            if (current != null && !current.sameTrack(roundLyricOwner)) {
                // An in-flight response for a replaced owner must not reset new manual reading,
                // even if the next track reuses its lyric key. Keep a completed same-key cache.
                if (lyrics == null && lyricKey != null && !lyricKey.isEmpty()) {
                    handler.removeCallbacks(showLyricLoadingTask);
                    lyricCoordinator.cancelPending();
                    lyricKey = "";
                }
                lyricFocus.reset();
                lyricSwipe.reset();
                lyricSwipeTracking = false;
                lyricSwipeConsumed = false;
                roundLyricKey = "";
                roundLyricOwner = current;
            }
        }
        ensureLyrics(item);
        updateLyric(position);
        updateSleepTimerText();
    }

    /**
     * 「更多 → 缓存音频」：把当前正在播的音频缓存到本地，供离线播放/后续导出。
     *
     * <ul>
     *   <li>酷我流媒体：先弹窗选择缓存音质（加密格式自动解密），优先写公共
     *       {@code Music/Re-BiliTerminal/}，不可写时回落应用私有目录；</li>
     *   <li>B 站 au 等音频条目：走视频缓存的「仅音频」方案（DownloadService，
     *       落 {@code audio.m4a} + 封面 + 歌词，可在缓存/下载页导出）；</li>
     *   <li>本地已有文件：直接提示已缓存。</li>
     * </ul>
     */
    private void cacheCurrentAudio() {
        VideoCard item = AudioQueue.get().current();
        if (item == null) return;
        if ("audio".equals(item.type) && "kuwo".equals(item.audioSource)) {
            if (item.localPath != null && !item.localPath.isEmpty()) {
                MsgUtil.showMsg("当前歌曲已在本地");
                return;
            }
            KuwoSong song = KuwoApi.toKuwoSong(item);
            if (song == null || song.id <= 0) {
                MsgUtil.showMsg("当前歌曲信息不完整，无法缓存");
                return;
            }
            KuwoDownloadDialogs.chooseCacheQuality(this, song);
            return;
        }
        if ("audio".equals(item.type)) {
            if (item.localPath != null && !item.localPath.isEmpty()) {
                MsgUtil.showMsg("当前歌曲已在本地缓存");
                return;
            }
            if (item.aid <= 0) {
                MsgUtil.showMsg("当前歌曲信息不完整，无法缓存");
                return;
            }
            DownloadService.startDownloadAuAudio(item.title, item.aid, item.cover);
            return;
        }
        MsgUtil.showMsg("当前歌曲不支持缓存音频");
    }

    /** 原「导出 MP3」能力：把本地已缓存的 audio.m4a 目录导出成带标签的 mp3（与缓存音频入口并存）。 */
    private void exportCurrentMp3() {
        VideoCard item = AudioQueue.get().current();
        if (item == null) return;
        if (!com.RobinNotBad.BiliClient.util.audio.AudioExportManager.isAvailable()) {
            MsgUtil.showMsg("当前设备不支持 mp3 导出（缺少编码库）");
            return;
        }
        if (item.localPath == null || item.localPath.isEmpty()) {
            MsgUtil.showMsg("只有已缓存的歌曲可以导出 mp3");
            return;
        }
        java.io.File dir = new java.io.File(item.localPath).getParentFile();
        if (dir == null) {
            MsgUtil.showMsg("缓存目录不可用");
            return;
        }
        final String upName = item.upName == null ? "" : item.upName;
        MsgUtil.showMsg("正在导出 mp3…");
        com.RobinNotBad.BiliClient.util.CenterThreadPool.run(() -> {
            com.RobinNotBad.BiliClient.util.audio.AudioExportManager.Result result =
                    com.RobinNotBad.BiliClient.util.audio.AudioExportManager.export(
                            dir, item.title, upName, null);
            MsgUtil.showMsg(result.ok
                    ? "导出完成\n" + result.output.getAbsolutePath()
                    : result.message);
        });
    }

    /** 音效入口摘要：均衡器预设 · 响度 N%；全默认时显示「音效」。 */
    private void updateAudioEffectText() {
        if (btnAudioEffect == null) return;
        StringBuilder label = new StringBuilder();
        if (AudioEffectPrefs.isEqEnabled()) {
            AudioEqPreset preset = AudioEffectPrefs.getPreset();
            if (preset != AudioEqPreset.ORIGINAL) label.append(preset.displayName);
        }
        int boost = AudioEffectPrefs.getLoudnessBoostPercent();
        if (boost > AudioLoudnessPolicy.BASE_PERCENT) {
            if (label.length() > 0) label.append(" · ");
            label.append("响度 ").append(boost).append('%');
        }
        btnAudioEffect.setText(label.length() == 0 ? "音效" : label.toString());
    }

    private void updateSpeedText() {
        String s = formatSpeed(AudioPlayerService.getSpeed());
        if (speedText != null) speedText.setText(s);
        if (speedMainText != null) speedMainText.setText("倍速 " + s);
    }

    private static String formatSpeed(float speed) {
        return (Math.round(speed * 100) == 100) ? "1.0x" : String.format(Locale.US, "%.2fx", speed);
    }

    /** 倍速选择：单选对话框，选完立即套到当前实例并写偏好（换歌按偏好重套，不会丢） */
    private void showSpeedDialog() {
        //历史偏好可能是面板 5 档之外的值（0.5/2.5/3.0），动态插入该值保证高亮档与按钮显示一致。
        float cur = AudioPlayerService.getSpeed();
        final float[] values = AudioPlayerService.speedValuesWithCurrent(cur);
        final String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) labels[i] = formatSpeed(values[i]);
        int checked = AudioPlayerService.speedCheckedIndex(values, cur);
        new AdaptiveDialog.Builder(this)
                .setTitle("播放倍速")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which >= 0 && which < values.length) {
                        AudioPlayerService.setSpeed(this, values[which]);
                        updateSpeedText();
                        MsgUtil.showMsg("倍速已设为 " + formatSpeed(values[which]));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 定时关闭的时长选择。
     *
     * <p>选择结果发给 {@link AudioPlayerService#setSleepTimer}，由服务的 Handler 计时——
     * 用户退出听歌页回桌面继续听时，定时仍然生效（挂在页面上的话退出就没了）。
     * 到点只暂停并保留队列，第二天还能接着听。
     */
    private void showSleepTimerDialog() {
        final int[] minutes = {0, 15, 30, 45, 60, 90, 120};
        final String[] items = {"关闭定时", "15 分钟", "30 分钟", "45 分钟", "60 分钟", "90 分钟",
                "120 分钟", "自定义…"};
        int checked = 0;
        long left = AudioPlayerService.getSleepRemainingMs();
        if (left > 0) {
            //按剩余时间反推档位（±7 分钟容差，避免用户刚设完看到"关闭定时"）
            int current = (int) Math.round(left / 60000.0);
            for (int i = 1; i < minutes.length; i++) {
                if (Math.abs(current - minutes[i]) <= 7) {
                    checked = i;
                    break;
                }
            }
        }
        new AdaptiveDialog.Builder(this)
                .setTitle("定时关闭")
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    dialog.dismiss();
                    //最后一项是「自定义…」：预设档位只有 minutes.length 个
                    if (which >= minutes.length) {
                        showCustomSleepTimerDialog();
                        return;
                    }
                    AudioPlayerService.setSleepTimer(this, minutes[which]);
                    handler.postDelayed(this::refreshUi, 200);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 自定义定时（分钟）：1-600，越界只提示不生效 */
    private void showCustomSleepTimerDialog() {
        android.widget.EditText input = new android.widget.EditText(this);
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
                    AudioPlayerService.setSleepTimer(this, minutes);
                    handler.postDelayed(this::refreshUi, 200);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 定时按钮文案：未启用显示「定时关闭」，启用后显示剩余（如「定时 42:15」） */
    private void updateSleepTimerText() {
        if (btnSleepTimer == null) return;
        long left = AudioPlayerService.getSleepRemainingMs();
        btnSleepTimer.setText(left > 0 ? "定时 " + formatTime((int) left) : "定时关闭");
    }

    /**
     * 歌词懒加载：切到新歌（cid 变化）时异步取一次。
     *
     * <p>起播头一两秒 duration 还是 0，此时去网易云匹配只能取搜索结果第一条
     * （很容易搜到翻唱/Live 版），所以最多等 5 个刷新周期拿到时长再匹配。
     * B 站字幕本身不依赖时长，但也一并等——歌词不是关键路径，晚一两秒无所谓。
     */
    private void ensureLyrics(VideoCard item) {
        if (lyricLine == null || item == null) return;
        //听歌模式音频（type="audio"）：B 站 au 按 aid 从音频接口取 LRC；酷我音源走酷我歌词接口
        if ("audio".equals(item.type)) {
            final boolean kuwoLyric = "kuwo".equals(item.audioSource);
            final String key = (kuwoLyric ? "k" : "a") + item.aid;
            if (key.equals(lyricKey)) return;
            lyricKey = key;
            final AudioPlayerService.RoundPlaybackOwner requestOwner = roundMode
                    ? AudioPlayerService.currentRoundPlaybackOwner() : null;
            lyrics = null;
            lastLyricIndex = -1;
            lyricWaitTicks = 0;
            handler.removeCallbacks(showLyricLoadingTask);
            //切到音乐条目时先把上一首视频的字幕清掉，别让它挂在屏幕上
            hideLyricImmediately();
            final VideoCard target = item;
            lyricCoordinator.start(key, new LyricLoadCoordinator.Loader() {
                @Override
                public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                    if (cancelled.isCancelled()) return new LyricProvider.Lyrics();
                    // 本地文件（已下载酷我/已缓存 au_audio）优先读同目录 sidecar，离线立即可用；
                    // 读取在后台线程执行，不再阻塞主线程。
                    if (target.localPath != null && !target.localPath.isEmpty()) {
                        LyricProvider.Lyrics local = LyricProvider.readLocal(target);
                        if (local != null && !local.isEmpty()) return local;
                    }
                    if (cancelled.isCancelled()) return new LyricProvider.Lyrics();
                    LyricProvider.Lyrics loaded = new LyricProvider.Lyrics();
                    if (kuwoLyric) {
                        //命中逐字歌词内存缓存：后台直接解析，零网络等待
                        String cachedElrc = KuwoApi.peekLyricElrc(target.aid);
                        if (cachedElrc != null && !cachedElrc.isEmpty()) {
                            fillKuwoLines(loaded, cachedElrc);
                            return loaded;
                        }
                        if (cancelled.isCancelled()) return loaded;
                        try {
                            String elrc = KuwoApi.fetchLyricElrc(target.aid);
                            if (elrc != null && !elrc.isEmpty()) fillKuwoLines(loaded, elrc);
                        } catch (Throwable ignored) {
                        }
                    } else {
                        try {
                            String lrc = AudioApi.getLyric(target.aid);
                            if (lrc != null && !lrc.isEmpty()) {
                                List<LrcParser.Line> parsed = LrcParser.parse(lrc);
                                for (LrcParser.Line line : parsed) {
                                    LyricProvider.Line out = new LyricProvider.Line();
                                    out.timeMs = line.timeMs;
                                    out.text = line.text;
                                    loaded.lines.add(out);
                                }
                                if (!loaded.lines.isEmpty()) loaded.source = "B站歌词";
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    return loaded;
                }

                @Override
                public void commit(LyricProvider.Lyrics loaded) {
                    // 协调器只在请求仍为当前代际时调用；本地下载歌曲顺带把逐字歌词写进
                    // 该曲自己的 sidecar，切歌后的旧任务不会迟到写入。
                    if (kuwoLyric && loaded != null && !loaded.isEmpty()
                            && target.localPath != null && !target.localPath.isEmpty()) {
                        LyricProvider.writeLocal(target, loaded);
                    }
                }
            }, (generation, callbackKey, loaded) -> {
                if (lyricTasksClosed || isFinishing() || isDestroyed()) return;
                if (roundMode) {
                    AudioPlayerService.RoundPlaybackOwner current = AudioPlayerService.currentRoundPlaybackOwner();
                    if (current == null || !current.sameTrack(requestOwner)) return;
                }
                applyLyrics(loaded);
            });
            return;
        }
        //本地缓存条目没有 cid：只要带 media 路径，就能读同目录的 lyrics.json（离线可用）
        if (item.cid <= 0 && !LyricProvider.hasLocalPath(item)) {
            final String key = "?" + item.aid;
            if (!key.equals(lyricKey)) {
                handler.removeCallbacks(showLyricLoadingTask);
                lyricCoordinator.cancelPending();
                lyricKey = key;
                applyLyrics(new LyricProvider.Lyrics());
            }
            return;
        }
        final String key = LyricProvider.keyOf(item);
        if (key.equals(lyricKey)) return;

        int duration = AudioPlayerService.getDurationMs();
        if (duration <= 0 && lyricWaitTicks < 1) {
            //只等一个刷新周期拿到时长：完全不等会让网易云只能取搜索结果第一条，容易搜到翻唱
            lyricWaitTicks++;
            return;
        }
        lyricWaitTicks = 0;
        lyricKey = key;
        lyrics = null;
        lastLyricIndex = -1;
        //本地/缓存命中通常很快返回：稍后才显示加载中，避免命中缓存时闪一下提示。
        handler.removeCallbacks(showLyricLoadingTask);
        handler.postDelayed(showLyricLoadingTask, 180L);

        final VideoCard target = item;
        final int targetDuration = duration;
        final AudioPlayerService.RoundPlaybackOwner requestOwner = roundMode
                ? AudioPlayerService.currentRoundPlaybackOwner() : null;
        lyricCoordinator.start(key, new LyricLoadCoordinator.Loader() {
            @Override
            public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                // LyricProvider.load 负责先查本地/缓存再联网；取消检查保证切歌/退出后不写缓存与本地歌词
                return LyricProvider.load(AudioPlayerActivity.this, target, targetDuration,
                        new LyricProvider.CancelCheck() {
                            @Override
                            public boolean isCancelled() {
                                return cancelled.isCancelled();
                            }
                        });
            }

            @Override
            public void commit(LyricProvider.Lyrics loaded) {
                // 写缓存/本地歌词在 LyricProvider.load 内已完成（带同一取消检查）
            }
        }, (generation, callbackKey, loaded) -> {
            handler.removeCallbacks(showLyricLoadingTask);
            if (lyricTasksClosed || isFinishing() || isDestroyed()) return;
            if (roundMode) {
                AudioPlayerService.RoundPlaybackOwner current = AudioPlayerService.currentRoundPlaybackOwner();
                if (current == null || !current.sameTrack(requestOwner)) return;
            }
            applyLyrics(loaded);
        });
    }

    /** 把酷我 ELRC 文本解析填充进播放器歌词模型（带逐字词区间；纯解析，可在任意线程执行） */
    private static void fillKuwoLines(LyricProvider.Lyrics loaded, String elrc) {
        if (elrc == null || elrc.isEmpty()) return;
        for (LrcParser.WordLine wl : LrcParser.parseElrc(elrc)) {
            LyricProvider.Line out = new LyricProvider.Line();
            out.timeMs = wl.timeMs;
            out.text = wl.text;
            out.words = wl.hasWordTiming ? wl.words : null;
            loaded.lines.add(out);
        }
        if (!loaded.lines.isEmpty()) loaded.source = "酷我歌词";
    }

    /** 立即隐藏当前歌词（切歌时清掉上一首残留，不经过淡出） */
    private void hideLyricImmediately() {
        if (lyricLine == null) return;
        handler.removeCallbacks(showLyricLoadingTask);
        resetKaraokeState();
        handler.removeCallbacks(karaokeTicker);
        if (roundMode) {
            lyrics = null;
            lastLyricIndex = -1;
            roundLyricsState = 0;
            lyricFocus.reset();
            roundLyricKey = "";
            roundLyricCenter = -1;
            hideRoundLyricOld();
            renderRoundLyrics(AudioPlayerService.getPositionMs());
            return;
        }
        lyricLine.animate().cancel();
        lyricLine.setText("");
        lyricLine.setAlpha(0f);
        lyricLine.setVisibility(View.GONE);
    }

    /** 加载中：淡入一行灰字，避免歌词区突然出现/一片空白 */
    private void showLyricLoading() {
        if (lyricLine == null) return;
        resetKaraokeState();
        handler.removeCallbacks(karaokeTicker);
        if (roundMode) {
            roundLyricsState = 0;
            lyricFocus.reset();
            roundLyricKey = "";
            roundLyricCenter = -1;
            hideRoundLyricOld();
            renderRoundLyrics(AudioPlayerService.getPositionMs());
            return;
        }
        lyricLine.animate().cancel();
        lyricLine.setText("歌词加载中…");
        lyricLine.setAlpha(0f);
        lyricLine.setVisibility(View.VISIBLE);
        lyricLine.animate().alpha(0.7f).setDuration(DesignTokens.duration(200)).start();
    }

    /** 歌词到达：有内容淡入，没有就淡出收起；两种都带过渡，不硬切 */
    private void applyLyrics(LyricProvider.Lyrics loaded) {
        if (lyricLine == null) return;
        lyrics = loaded;
        resetKaraokeState();
        lastLyricIndex = -1;
        if (roundMode) {
            lyricFocus.reset();
            roundLyricsState = (loaded == null || loaded.isEmpty()) ? 2 : 1;
            roundLyricKey = "";
            roundLyricCenter = -1;
            hideRoundLyricOld();
            renderRoundLyrics(AudioPlayerService.getPositionMs());
            syncKaraokeTicker();
            return;
        }
        lyricLine.animate().cancel();
        if (loaded == null || loaded.isEmpty()) {
            lyricLine.animate().alpha(0f).setDuration(DesignTokens.duration(160)).withEndAction(() -> {
                if (lyricLine != null) lyricLine.setVisibility(View.GONE);
            }).start();
            return;
        }
        lyricLine.setAlpha(0f);
        lyricLine.setVisibility(View.VISIBLE);
        updateLyric(AudioPlayerService.getPositionMs());
        lyricLine.animate().alpha(1f).setDuration(DesignTokens.duration(240)).start();
        syncKaraokeTicker();
    }

    /** 显示「上一行 / 当前行（高亮）/ 下一行」；开启逐字歌词且当前行有逐字时间时按字平滑点亮 */
    private void updateLyric(int positionMs) {
        if (lyricLine == null) return;
        if (roundMode) {
            updateRoundLyrics(positionMs);
            return;
        }
        if (lyrics == null || lyrics.isEmpty()) return;
        checkKaraokeSettingChanged();
        List<LyricProvider.Line> lines = lyrics.lines;
        LyricProvider.Line candidate = lines.get(Math.max(0, findLyricLine(lines, positionMs)));
        boolean probeKara = karaokeSettingLast && lineHasWordTiming(candidate);
        long smoothPos = probeKara ? karaokePositionMs(positionMs) : positionMs;
        int index = findLyricLine(lines, (int) Math.min(Integer.MAX_VALUE, smoothPos));
        //还没到第一行就显示第一行：整块消失会让歌词区忽隐忽现
        if (index < 0) index = 0;
        LyricProvider.Line currentLine = lines.get(index);
        boolean kara = karaokeSettingLast && lineHasWordTiming(currentLine);
        int[] buckets = kara
                ? KaraokeLyric.buckets(currentLine.text, currentLine.words, smoothPos)
                : null;
        if (index == lastLyricIndex) {
            //同一行只有逐字进度桶变化才原地替换颜色 span 并 invalidate（不走 setText、不重排版面）
            if (!kara || KaraokeLyric.sameBuckets(buckets, lastKaraokeBuckets)) return;
            lastKaraokeBuckets = buckets;
            refreshKaraokeSpansInPlace();
            return;
        }
        lastLyricIndex = index;
        lastKaraokeBuckets = buckets == null ? null : buckets.clone();
        lyricLine.setText(buildNonRoundLyricSpan(lines, index, kara, buckets),
                TextView.BufferType.SPANNABLE);
        lyricLine.setVisibility(View.VISIBLE);
        //换行时从下方轻微滑入：每行都硬切会很生硬；动画必须短，
        //否则歌词密集（一句两秒）时会糊成一片，反而看不清
        lyricLine.setTranslationY(dpToPx(6));
        lyricLine.animate().translationY(0f).setDuration(DesignTokens.duration(160)).start();
    }

    private SpannableString buildNonRoundLyricSpan(List<LyricProvider.Line> lines, int index,
                                                  boolean kara, int[] buckets) {
        int start = Math.max(0, index - 1);
        int end = Math.min(lines.size() - 1, index + 1);
        StringBuilder sb = new StringBuilder();
        int highlightStart = -1, highlightEnd = -1;
        for (int i = start; i <= end; i++) {
            if (i > start) sb.append('\n');
            if (i == index) {
                highlightStart = sb.length();
                sb.append(lines.get(i).text);
                highlightEnd = sb.length();
            } else {
                sb.append(lines.get(i).text);
            }
        }
        karaokeRangeStart = Math.max(0, highlightStart);
        SpannableString span = new SpannableString(sb.toString());
        if (highlightStart < 0) return span;
        span.setSpan(new StyleSpan(android.graphics.Typeface.BOLD),
                highlightStart, highlightEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (kara && buckets != null && buckets.length == highlightEnd - highlightStart) {
            addKaraokeRuns(span, highlightStart, buckets,
                    ThemeManager.getOnSurface(), ThemeManager.getPrimary());
        } else {
            span.setSpan(new ForegroundColorSpan(ThemeManager.getPrimary()),
                    highlightStart, highlightEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return span;
    }

    /** 把量化后的逐字桶按连续同值区间打成 ForegroundColorSpan（相邻字桶相同时合并，减少 span 数） */
    private static void addKaraokeRuns(android.text.Spannable span, int baseOffset,
                                       int[] buckets, int unsungColor, int sungColor) {
        if (buckets == null || buckets.length == 0) return;
        int runStart = 0;
        for (int i = 1; i <= buckets.length; i++) {
            if (i == buckets.length || buckets[i] != buckets[runStart]) {
                int color = KaraokeLyric.blendColor(unsungColor, sungColor, buckets[runStart]);
                span.setSpan(new ForegroundColorSpan(color), baseOffset + runStart, baseOffset + i,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                runStart = i;
            }
        }
    }

    /**
     * 原地更新当前卡拉 OK 行的颜色 span：只移除/新增当前行范围内的 ForegroundColorSpan，
     * 文字内容与布局宽度完全不变，所以只需 {@code invalidate()} 重绘，不会触发 {@code requestLayout} 抖动。
     */
    private void refreshKaraokeSpansInPlace() {
        CharSequence text = lyricLine.getText();
        if (!(text instanceof android.text.Spannable) || lastKaraokeBuckets == null) return;
        android.text.Spannable span = (android.text.Spannable) text;
        int from = karaokeRangeStart;
        int to = Math.min(span.length(), from + lastKaraokeBuckets.length);
        if (to <= from) return;
        ForegroundColorSpan[] old = span.getSpans(from, to, ForegroundColorSpan.class);
        for (ForegroundColorSpan existing : old) {
            if (span.getSpanStart(existing) >= from && span.getSpanEnd(existing) <= to) {
                span.removeSpan(existing);
            }
        }
        addKaraokeRuns(span, from, lastKaraokeBuckets,
                ThemeManager.getOnSurface(), ThemeManager.getPrimary());
        lyricLine.invalidate();
    }

    // ==================== 逐字歌词辅助与节拍 ====================

    private boolean wordLyricSettingEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD,
                SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD_DEFAULT);
    }

    private boolean lineHasWordTiming(LyricProvider.Line line) {
        return line != null && line.words != null && !line.words.isEmpty()
                && line.text != null && !line.text.isEmpty();
    }

    private boolean hasAnyWordLyric() {
        if (lyrics == null || lyrics.isEmpty()) return false;
        for (LyricProvider.Line line : lyrics.lines) {
            if (lineHasWordTiming(line)) return true;
        }
        return false;
    }

    private void checkKaraokeSettingChanged() {
        boolean enabled = wordLyricSettingEnabled();
        if (enabled == karaokeSettingLast) return;
        karaokeSettingLast = enabled;
        resetKaraokeState();
        lastLyricIndex = -1;
        roundLyricKey = "";
        syncKaraokeTicker();
    }

    private void resetKaraokeState() {
        karaokeClock.reset();
        lastKaraokeBuckets = null;
    }

    private long karaokePositionMs(int reportedMs) {
        return karaokeClock.position(reportedMs, AudioPlayerService.isPlaying(),
                AudioPlayerService.getSpeed(), AudioPlayerService.getDurationMs(),
                SystemClock.uptimeMillis());
    }

    private boolean shouldRunKaraokeTicker() {
        //暂停时位置已冻结，不跑 100ms 节拍省电；恢复播放由 onAudioStateChanged 重新拉起
        return karaokeActivityResumed && !lockScreenActive && AudioPlayerService.isPlaying()
                && wordLyricSettingEnabled() && hasAnyWordLyric();
    }

    private void syncKaraokeTicker() {
        if (shouldRunKaraokeTicker()) {
            //已在队列中的节拍不重复移除重排，保持 100ms 节拍相位稳定；
            //Handler.hasCallbacks 是 API 29 才进入公开 SDK 的方法，minSdk 19 必须走 androidx 兼容层
            if (!HandlerCompat.hasCallbacks(handler, karaokeTicker)) {
                handler.postDelayed(karaokeTicker, KARAOKE_TICK_MS);
            }
        } else {
            handler.removeCallbacks(karaokeTicker);
        }
    }

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 二分找最后一个 timeMs <= position 的行；没有就是还没到第一行 */
    private static int findLyricLine(List<LyricProvider.Line> lines, int positionMs) {
        int low = 0, high = lines.size() - 1, result = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (lines.get(mid).timeMs <= positionMs) {
                result = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return result;
    }

    private void bindVolumeControls() {
        //系统音量（1.3.2 反馈：听歌时要能调音量）：手表/点读笔没有音量键，给一条应用内音量条
        volumeBar = findViewById(R.id.volumeBar);
        if (volumeBar != null) {
            volumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    MediaStreamVolume from = MediaStreamVolume.read(AudioPlayerActivity.this);
                    if (from != null) {
                        confirmedVolumeLevel = from.level;
                        MediaStreamVolume result = from.apply(progress);
                        if (result != null) {
                            confirmedVolumeLevel = result.level;
                            return;
                        }
                    }
                    syncVolumeUi(); // Re-read, or roll the thumb back without another write.
                }

                @Override public void onStartTrackingTouch(SeekBar bar) { }
                @Override public void onStopTrackingTouch(SeekBar bar) { }
            });
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                android.content.res.ColorStateList primary =
                        android.content.res.ColorStateList.valueOf(ThemeManager.getPrimary());
                volumeBar.setProgressTintList(primary);
                volumeBar.setThumbTintList(primary);
            }
        }

        //单独的音量键（用户反馈 2026-11-07）：单击减/加一档，长按弹无极调音
        volPercent = findViewById(R.id.volPercent);
        syncVolumeUi();
        View volDown = findViewById(R.id.volDown);
        View volUp = findViewById(R.id.volUp);
        if (volDown != null) {
            volDown.setOnClickListener(v -> stepSystemVolumeUi(-1));
            volDown.setOnLongClickListener(v -> {
                showFineGain();
                return true;
            });
        }
        if (volUp != null) {
            volUp.setOnClickListener(v -> stepSystemVolumeUi(1));
            volUp.setOnLongClickListener(v -> {
                showFineGain();
                return true;
            });
        }

        //音量键（用户反馈 2026-11-07）：短按系统音量 ±1 档 + 提示，按住 600ms 弹无极调音，
        //与播放页、短视频是同一套实现
        volumeKeyHelper = new VolumeKeyHelper(this, new VolumeKeyHelper.Host() {
            @Override
            public void showVolumePercent(int percent) {
                MsgUtil.showMsg("音量：" + percent + "%");
            }

            @Override
            public void showVolumePanel() {
                showFineGain();
            }
        });
    }

    /** 界面上的音量键：调一档系统音量，滑条与百分比跟着同步 */
    private void showFineGain() {
        if (fineGainDialog == null || !fineGainDialog.isShowing()) {
            fineGainDialog = VolumeGainPanel.showFine(this, gain -> AudioPlayerService.setGain(this, gain),
                    AudioPlayerService::clearGainPreview);
        }
    }

    private void stepSystemVolumeUi(int dir) {
        int percent = VolumeKeyHelper.stepSystemVolume(this, dir);
        if (percent < 0) return;
        syncVolumeUi();
        MsgUtil.showMsg("音量：" + percent + "%");
    }

    /** Service failure leaves playback alone; a later refresh re-enables the slider. */
    private void syncVolumeUi() {
        MediaStreamVolume volume = MediaStreamVolume.read(this);
        if (volumeBar != null) {
            volumeBar.setEnabled(volume != null);
            if (volume != null) {
                confirmedVolumeLevel = volume.level;
                volumeBar.setMax(volume.max);
            }
            if (confirmedVolumeLevel >= 0) volumeBar.setProgress(confirmedVolumeLevel);
        }
        if (volPercent != null) volPercent.setText(volume == null ? "—" : volume.percent() + "%");
    }

    // ---------------------------------------------------------------- 锁屏模式（R6）

    private void initLockScreen() {
        lockOverlay = findViewById(R.id.lockOverlay);
        lockClock = findViewById(R.id.lockClock);
        lockBattery = findViewById(R.id.lockBattery);
        lockTitle = findViewById(R.id.lockTitle);
        View lockBtn = findViewById(R.id.btnLockScreen);
        if (lockBtn != null) lockBtn.setOnClickListener(v -> enterLockScreen());
        if (lockOverlay == null) return;

        lockGestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                //锁屏期间仍要能暂停/播放：手表没有音量键时也能操作
                AudioPlayerService.toggle(AudioPlayerActivity.this);
                return true;
            }
        });

        lockOverlay.setOnTouchListener((v, event) -> {
            if (lockGestureDetector != null) lockGestureDetector.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lockDownY = event.getY();
                    break;
                case MotionEvent.ACTION_UP:
                    if (lockDownY - event.getY() > dpToPx(72)) {
                        exitLockScreen();
                    }
                    lockDownY = 0;
                    break;
                case MotionEvent.ACTION_CANCEL:
                    lockDownY = 0;
                    break;
                default:
                    break;
            }
            return true;
        });
    }

    private void enterLockScreen() {
        cancelRoundPlayInput();
        if (lockOverlay == null || lockScreenActive) return;
        lockScreenActive = true;
        PressFeedback.haptic(lockOverlay);
        clearLockPadding();
        VideoCard item = AudioQueue.get().current();
        if (lockTitle != null) lockTitle.setText(item == null ? "" : item.title);
        lockOverlay.setVisibility(View.VISIBLE);
        int duration = DesignTokens.duration(DesignTokens.DURATION_ENTER_MS);
        if (duration > 0) {
            lockOverlay.setAlpha(0f);
            lockOverlay.animate().alpha(1f).setDuration(duration).start();
        } else {
            lockOverlay.setAlpha(1f);
        }
        //锁屏期间停止封面动效，留住旋转角度并省去绘制
        updateCoverPlayingState(false);
        startLockKeepAlive();
    }

    private void exitLockScreen() {
        if (!lockScreenActive) return;
        lockScreenActive = false;
        PressFeedback.haptic(lockOverlay);
        restoreLockPadding();
        stopLockKeepAlive();
        if (lockOverlay != null) {
            lockOverlay.animate().cancel();
            int duration = DesignTokens.duration(DesignTokens.DURATION_EXIT_MS);
            if (duration > 0) {
                lockOverlay.animate().alpha(0f).setDuration(duration).withEndAction(() -> {
                    if (lockOverlay != null) {
                        lockOverlay.setVisibility(View.GONE);
                        lockOverlay.setAlpha(1f);
                    }
                }).start();
            } else {
                lockOverlay.setVisibility(View.GONE);
                lockOverlay.setAlpha(1f);
            }
        }
        if (lockClock != null) {
            lockClock.setTranslationX(0f);
            lockClock.setTranslationY(0f);
        }
        updateCoverPlayingState(AudioPlayerService.isPlaying());
    }

    /** 锁屏期间保持屏幕常亮：手表熄屏会断网，在线听歌必须靠它撑着 */
    private void startLockKeepAlive() {
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Throwable ignored) {
        }
        if (!lockBatteryRegistered) {
            try {
                Intent sticky = registerReceiver(lockBatteryReceiver,
                        new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                lockBatteryRegistered = true;
                if (sticky != null) lockBatteryReceiver.onReceive(this, sticky);
            } catch (Throwable t) {
                Logu.e("audio", "注册锁屏电量广播失败：" + t);
            }
        }
        startLockDrift();
    }

    private void stopLockKeepAlive() {
        try {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Throwable ignored) {
        }
        if (lockBatteryRegistered) {
            try {
                unregisterReceiver(lockBatteryReceiver);
            } catch (Throwable ignored) {
            }
            lockBatteryRegistered = false;
        }
        handler.removeCallbacks(lockDriftRunnable);
    }

    /** 锁屏纯黑要铺满整屏：暂存「界面边距」的内容 padding 并清零，退出时原样还原 */
    private void clearLockPadding() {
        if (lockPaddingCleared) return;
        try {
            lockPaddingTarget = findViewById(android.R.id.content);
            if (lockPaddingTarget == null) return;
            lockPadLeft = lockPaddingTarget.getPaddingLeft();
            lockPadTop = lockPaddingTarget.getPaddingTop();
            lockPadRight = lockPaddingTarget.getPaddingRight();
            lockPadBottom = lockPaddingTarget.getPaddingBottom();
            lockPaddingTarget.setPadding(0, 0, 0, 0);
            lockPaddingCleared = true;
        } catch (Throwable t) {
            Logu.e("audio", "锁屏清零界面边距失败：" + t);
        }
    }

    private void restoreLockPadding() {
        if (!lockPaddingCleared || lockPaddingTarget == null) return;
        lockPaddingTarget.setPadding(lockPadLeft, lockPadTop, lockPadRight, lockPadBottom);
        lockPaddingCleared = false;
        lockPaddingTarget = null;
    }

    /** AMOLED 防烧屏：时钟每 60 秒在 3dp 范围内轻微漂移，不改变布局 */
    private final Runnable lockDriftRunnable = new Runnable() {
        @Override
        public void run() {
            if (!lockScreenActive) return;
            lockDriftStep = (lockDriftStep + 1) % 4;
            if (lockClock != null) {
                int step = dpToPx(3);
                switch (lockDriftStep) {
                    case 0:
                        lockClock.setTranslationX(0f);
                        lockClock.setTranslationY(0f);
                        break;
                    case 1:
                        lockClock.setTranslationX(step);
                        lockClock.setTranslationY(0f);
                        break;
                    case 2:
                        lockClock.setTranslationX(0f);
                        lockClock.setTranslationY(step);
                        break;
                    default:
                        lockClock.setTranslationX(-step);
                        lockClock.setTranslationY(0f);
                        break;
                }
            }
            handler.postDelayed(this, 60000);
        }
    };

    private void startLockDrift() {
        handler.removeCallbacks(lockDriftRunnable);
        handler.postDelayed(lockDriftRunnable, 60000);
    }

    private void observeCoverVisibility() {
        if (coverCard == null || !coverCard.isAttachedToWindow() || !roundResumed || coverMotionDisposed) return;
        ViewTreeObserver observer = coverCard.getViewTreeObserver();
        if (observer == coverVisibilityObserver || !observer.isAlive()) return;
        removeCoverVisibilityObserver();
        coverVisibilityObserver = observer;
        observer.addOnGlobalLayoutListener(coverLayoutListener);
        observer.addOnScrollChangedListener(coverScrollListener);
    }

    private void removeCoverVisibilityObserver() {
        if (coverVisibilityObserver != null && coverVisibilityObserver.isAlive()) {
            coverVisibilityObserver.removeOnGlobalLayoutListener(coverLayoutListener);
            coverVisibilityObserver.removeOnScrollChangedListener(coverScrollListener);
        }
        coverVisibilityObserver = null;
    }

    private void syncCoverPlayingState() {
        updateCoverPlayingState(AudioPlayerService.isPlaying());
    }

    /** Only a foreground, focused player displaying visible artwork may animate it. */
    private void updateCoverPlayingState(boolean playing) {
        if (coverCard == null) return;
        boolean shouldAnimate = playing && roundResumed && !coverMotionDisposed
                && hasWindowFocus() && !lockScreenActive && !isFinishing() && !isDestroyed()
                && (!roundMode || (roundPage == 0 && pagePlay != null && pagePlay.getAlpha() > 0f))
                && coverCard.isAttachedToWindow() && coverCard.isShown() && coverCard.getAlpha() > 0f
                && coverCard.getWindowVisibility() == View.VISIBLE
                && coverCard.getLocalVisibleRect(coverVisibleRect) && !coverVisibleRect.isEmpty();
        // In particular, hidden scroll/layout events do not query system motion
        // settings (which may call into the Settings provider on old devices).
        int breatheDuration = shouldAnimate ? DesignTokens.duration(1800) : 0;
        if (breatheDuration <= 0) {
            if (coverBreathe != null && coverBreatheRunning) coverBreathe.cancel();
            coverBreatheRunning = false;
            coverCard.setScaleX(1f);
            coverCard.setScaleY(1f);
            stopCoverSpin();
            return;
        }
        if (!coverBreatheRunning) {
            if (coverBreathe == null) {
                PropertyValuesHolder sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.02f);
                PropertyValuesHolder sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.02f);
                coverBreathe = ObjectAnimator.ofPropertyValuesHolder(coverCard, sx, sy);
                coverBreathe.setRepeatCount(ValueAnimator.INFINITE);
                coverBreathe.setRepeatMode(ValueAnimator.REVERSE);
                coverBreathe.setInterpolator(new AccelerateDecelerateInterpolator());
            }
            coverBreathe.setDuration(breatheDuration);
            coverBreathe.start();
            coverBreatheRunning = true;
        }
        if (roundMode) startCoverSpin();
    }

    private void startCoverSpin() {
        int duration = DesignTokens.duration(COVER_SPIN_MS);
        if (duration <= 0) {
            stopCoverSpin();
            return;
        }
        if (coverSpin != null && coverSpin.isStarted() && coverSpin.getDuration() == duration) return;
        stopCoverSpin();
        // Cancel, rather than pause an infinite animator: old Android must not retain a
        // hidden animation callback. Restart from the actual displayed angle, not from zero.
        float angle = coverCard.getRotation() % 360f;
        if (coverSpin == null) {
            coverSpin = ObjectAnimator.ofFloat(coverCard, View.ROTATION, angle, angle + 360f);
            coverSpin.setInterpolator(new LinearInterpolator());
            coverSpin.setRepeatCount(ValueAnimator.INFINITE);
            coverSpin.setRepeatMode(ValueAnimator.RESTART);
        } else {
            coverSpin.setFloatValues(angle, angle + 360f);
        }
        coverSpin.setDuration(duration);
        coverSpin.start();
    }

    private void stopCoverSpin() {
        if (coverSpin == null || !coverSpin.isStarted()) return;
        float angle = coverCard.getRotation();
        coverSpin.cancel();
        coverCard.setRotation(angle);
    }

    @Override
    protected void onResume() {
        super.onResume();
        favoriteFolderLookupSongId = -1L;
        favoriteFolderLookupName = "";
        karaokeActivityResumed = true;
        checkKaraokeSettingChanged();
        syncKaraokeTicker();
        if (lyrics != null && !lyrics.isEmpty()) updateLyric(AudioPlayerService.getPositionMs());
        roundResumed = true;
        observeCoverVisibility();
        syncCoverPlayingState();
        updateAudioEffectText();
        if (roundMode) applyRoundTheme();
    }

    @Override
    public void onBackPressed() {
        if (lockScreenActive) {
            exitLockScreen();
            return;
        }
        if (roundMode && roundPage == 2) {
            setRoundPage(0);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onStart() {
        super.onStart();
        //锁屏状态跨后台保留：回到前台重新挂常亮/电量/漂移
        if (lockScreenActive) startLockKeepAlive();
        updateCoverPlayingState(AudioPlayerService.isRunning() && AudioPlayerService.isPlaying());
    }

    @Override
    protected void onStop() {
        if (lockScreenActive) stopLockKeepAlive();
        roundResumed = false;
        removeCoverVisibilityObserver();
        updateCoverPlayingState(false);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        coverMotionDisposed = true;
        removeCoverVisibilityObserver();
        if (coverCard != null) coverCard.removeOnAttachStateChangeListener(coverAttachListener);
        updateCoverPlayingState(false);
        coverSpin = null;
        if (fineGainDialog != null) fineGainDialog.dismiss();
        if (fastLoadTip != null) {
            fastLoadTip.dismiss();
            fastLoadTip = null;
        }
        handler.removeCallbacks(refreshRunnable);
        handler.removeCallbacks(karaokeTicker);
        handler.removeCallbacks(lockDriftRunnable);
        handler.removeCallbacks(showLyricLoadingTask);
        lyricTasksClosed = true;
        lyricCoordinator.close();
        if (volumeKeyHelper != null) volumeKeyHelper.cancel();
        if (lockScreenActive) {
            stopLockKeepAlive();
            restoreLockPadding();
        }
        if (coverBreathe != null) coverBreathe.cancel();
        if (volumeOverlay != null) volumeOverlay.dismissNow();
        AudioPlayerService.removeListener(this);
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (volumeKeyHelper != null && volumeKeyHelper.onKeyDown(keyCode, event)) return true;
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, android.view.KeyEvent event) {
        if (volumeKeyHelper != null && volumeKeyHelper.onKeyUp(keyCode, event)) return true;
        return super.onKeyUp(keyCode, event);
    }

    // ================================================================ 圆屏播放页（播放 / 歌词两页）

    private void initRoundUi() {
        //不再涂黑内容层/窗口：BaseActivity 已在 DecorView 底部铺好自定义背景图或氛围光晕
        btnVolume = findViewById(R.id.btnVolume);
        btnMore = findViewById(R.id.btnMore);
        btnPlayModeIcon = findViewById(R.id.btnPlayModeIcon);
        tabPlay = findViewById(R.id.tabPlay);
        tabLyric = findViewById(R.id.tabLyric);
        tabRow = findViewById(R.id.tabRow);
        pagePlay = findViewById(R.id.pagePlay);
        pageLyric = findViewById(R.id.pageLyric);
        roundLyricFrame = findViewById(R.id.lyricBox);
        pageMore = findViewById(R.id.pageMore);
        crownHint = findViewById(R.id.crownHint);
        View volumeRoot = findViewById(R.id.volumeOverlay);
        if (volumeRoot != null) volumeOverlay = new RoundVolumeOverlay(this, volumeRoot);
        applyRoundCoverSize();
        applyRoundTheme();
        RoundPlayerUi.keepTinyAudioControlsReachable(pagePlay, btnVolume, findViewById(R.id.coverCard));
        //短按打开系统媒体音量；长按进入保存的独立软件增益
        if (btnVolume != null) {
            btnVolume.setOnClickListener(v -> { if (playActionsAllowed()) RoundPlayerUi.showVolumeDialog(this); });
            btnVolume.setOnLongClickListener(v -> { if (!playActionsAllowed()) return false; showFineGain(); return true; });
        }
        if (btnMore != null) {
            btnMore.setOnClickListener(v -> { if (playActionsAllowed()) showRoundMoreMenu(); });
            moreHold = new PlayerMoreHold(btnMore, this::roundPlayOwnsInput,
                    () -> startActivity(new Intent(this, AudioPlayerMoreSortActivity.class)));
        }
        if (tabPlay != null) tabPlay.setOnClickListener(v -> setRoundPage(0));
        if (tabLyric != null) tabLyric.setOnClickListener(v -> setRoundPage(1));
        if (pageMore != null) roundMorePage = new RoundMorePage(this, pageMore);
        setRoundPage(0);
    }

    /** 圆屏播放页统一用主题 token 上色：强调色播放键/进度条 + onSurface 文本 + 玻璃封面底 */
    private void applyRoundTheme() {
        if (!roundMode) return;
        int onSurface = ThemeManager.getOnSurface();
        int onSurfaceVariant = ThemeManager.getOnSurfaceVariant();
        if (title != null) title.setTextColor(onSurface);
        if (upName != null) upName.setTextColor(onSurfaceVariant);
        RoundPlayerUi.styleRoundPlayButton(btnPlay);
        RoundPlayerUi.styleRoundSeekBar(seekBar);
        updateRoundPlayModeIcon();
        if (coverCard instanceof MaterialCardView) {
            MaterialCardView card = (MaterialCardView) coverCard;
            card.setCardBackgroundColor(ThemeManager.getSurfaceContainer());
            card.setStrokeColor(ThemeManager.getOutlineVariant());
        }
    }

    /** 圆屏封面尺寸：短边 28% 的正方形 + 半径圆角（圆形封面） */
    private void applyRoundCoverSize() {
        if (coverCard == null) return;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int base = Math.min(dm.widthPixels, dm.heightPixels);
        float density = dm.density > 0 ? dm.density : 1f;
        int side = Math.max(Math.round(56 * density), Math.round(base * 0.28f));
        ViewGroup.LayoutParams lp = coverCard.getLayoutParams();
        lp.width = side;
        lp.height = side;
        coverCard.setLayoutParams(lp);
        if (coverCard instanceof MaterialCardView) ((MaterialCardView) coverCard).setRadius(side / 2f);
    }

    private boolean playActionsAllowed() {
        return !roundMode || roundPage == 0;
    }

    private boolean roundPlayOwnsInput() {
        return roundMode && roundPage == 0 && !lockScreenActive && roundResumed && hasWindowFocus()
                && !isFinishing() && !isDestroyed();
    }

    private void cancelRoundPlayInput() {
        if (moreHold != null) moreHold.cancel();
        roundSeekOwner = null;
        roundSeekReleased = false;
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) {
            cancelRoundPlayInput();
            lyricFocus.endTouch(SystemClock.uptimeMillis());
            lyricSwipeTracking = false;
            lyricSwipeConsumed = false;
        }
        updateCoverPlayingState(focused && AudioPlayerService.isPlaying());
    }

    @Override protected void onPause() {
        karaokeActivityResumed = false;
        handler.removeCallbacks(karaokeTicker);
        roundResumed = false;
        cancelRoundPlayInput();
        lyricFocus.endTouch(SystemClock.uptimeMillis());
        lyricSwipeTracking = false;
        lyricSwipeConsumed = false;
        removeCoverVisibilityObserver();
        updateCoverPlayingState(false);
        super.onPause();
    }

    private void setRoundPage(int page) {
        int target = page == 2 ? 2 : (page == 1 ? 1 : 0);
        int previous = roundPage;
        if (previous != target) {
            cancelRoundPlayInput();
            lyricFocus.endTouch(SystemClock.uptimeMillis());
        }
        roundPage = target;
        RoundPlayerUi.setPageActionOwner(pagePlay, target == 0);
        RoundPlayerUi.setPageActionOwner(pageLyric, target == 1);
        if (target != 0) dragging = false;
        crownSteps.reset();
        lyricSwipe.reset();
        lyricSwipeTracking = false;
        lyricSwipeConsumed = false;
        if (volumeOverlay != null) volumeOverlay.dismissNow();
        if (previous == target) {
            applyRoundPageImmediate(target);
            syncCoverPlayingState();
            if (roundMode && target == 1) updateRoundLyrics(AudioPlayerService.getPositionMs());
            return;
        }
        if (target == 2) {
            //「更多」是覆盖在播放页上的菜单，不是第三个分页：自下而上滑入
            View base = previous == 0 ? pagePlay : (previous == 1 ? pageLyric : null);
            if (roundMorePage != null) roundMorePage.show();
            RoundPlayerUi.showOverlayPage(pageMore, base);
            setRoundTabRowVisible(false, true);
        } else if (previous == 2) {
            if (roundMorePage != null) roundMorePage.deactivate();
            View incoming = target == 0 ? pagePlay : pageLyric;
            showRoundPageNow(target == 0 ? pageLyric : pagePlay, false);
            RoundPlayerUi.hideOverlayPage(pageMore, incoming);
            setRoundTabRowVisible(true, true);
            setRoundTabSelection(target);
        } else {
            View incoming = target == 0 ? pagePlay : pageLyric;
            View outgoing = target == 0 ? pageLyric : pagePlay;
            RoundPlayerUi.switchPager(incoming, outgoing, target > previous ? 1 : -1);
            setRoundTabRowVisible(true, true);
            setRoundTabSelection(target);
        }
        syncCoverPlayingState();
        if (roundMode && target == 1) updateRoundLyrics(AudioPlayerService.getPositionMs());
    }

    /** 首次进入或重复点当前页：直接落到终态，不播放动画 */
    private void applyRoundPageImmediate(int target) {
        showRoundPageNow(pagePlay, target == 0);
        showRoundPageNow(pageLyric, target == 1);
        if (roundMorePage != null) {
            if (target == 2) roundMorePage.show();
            else roundMorePage.hide();
        }
        if (pageMore != null) {
            pageMore.animate().cancel();
            pageMore.setAlpha(1f);
            pageMore.setTranslationY(0f);
            pageMore.setVisibility(target == 2 ? View.VISIBLE : View.GONE);
        }
        if (tabRow != null) {
            tabRow.animate().cancel();
            tabRow.setAlpha(1f);
            tabRow.setVisibility(target == 2 ? View.GONE : View.VISIBLE);
        }
        setRoundTabSelection(target);
    }

    private static void showRoundPageNow(View page, boolean visible) {
        if (page == null) return;
        page.animate().cancel();
        page.setAlpha(1f);
        page.setTranslationX(0f);
        page.setTranslationY(0f);
        page.setScaleX(1f);
        page.setScaleY(1f);
        page.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void setRoundTabSelection(int target) {
        View selected = target == 0 ? tabPlay : tabLyric;
        View other = target == 0 ? tabLyric : tabPlay;
        RoundPlayerUi.animateTabSelection(selected, other);
    }

    private void setRoundTabRowVisible(boolean visible, boolean animate) {
        if (tabRow == null) return;
        tabRow.animate().cancel();
        int duration = DesignTokens.duration(160);
        if (!animate || duration <= 0) {
            tabRow.setAlpha(1f);
            tabRow.setVisibility(visible ? View.VISIBLE : View.GONE);
            return;
        }
        if (visible) {
            if (tabRow.getVisibility() == View.VISIBLE && tabRow.getAlpha() >= 0.99f) {
                tabRow.setAlpha(1f);
                return;
            }
            tabRow.setVisibility(View.VISIBLE);
            tabRow.setAlpha(0f);
            tabRow.animate().alpha(1f).setDuration(duration).start();
        } else {
            tabRow.animate().alpha(0f).setDuration(DesignTokens.duration(140))
                    .withEndAction(() -> {
                        if (roundPage == 2) {
                            tabRow.setVisibility(View.GONE);
                            tabRow.setAlpha(1f);
                        }
                    }).start();
        }
    }

    private void updateRoundPlayModeIcon() {
        int mode = AudioQueue.get().getPlayMode();
        int res = mode == AudioQueue.MODE_SINGLE_LOOP ? R.drawable.icon_loop_one
                : (mode == AudioQueue.MODE_RANDOM ? R.drawable.icon_round_shuffle
                : (AudioQueue.get().isStandaloneAudio() ? R.drawable.icon_play_16 : R.drawable.icon_loop));
        if (btnPlayModeIcon != null) {
            btnPlayModeIcon.setImageResource(res);
            // API 19 uses the generated PNG for this vector. Rebind against the current
            // theme after each resource change (and after resume), not its baked fill.
            btnPlayModeIcon.setColorFilter(ThemeManager.getOnSurface(), PorterDuff.Mode.SRC_IN);
        }
        if (btnPlayMode != null) btnPlayMode.setText("");
    }

    /** 打开圆屏「更多」页：居中滚轮列表，表冠一格一项，点按居中项执行，右滑回播放页 */
    private void showRoundMoreMenu() {
        if (roundMorePage == null) return;
        List<RoundMorePage.Item> items = PlayerMoreOrder.apply(PlayerMoreOrder.Target.AUDIO,
                buildAudioMoreItems());
        roundMorePage.setItems(items, 0);
        setRoundPage(2);
    }

    /** 构建「更多」页全部动作：每次重建都读取最新播放状态（歌词页/音质/收藏/倍速等当前值） */
    private List<RoundMorePage.Item> buildAudioMoreItems() {
        final boolean toLyric = roundPage == 0;
        final VideoCard current = AudioQueue.get().current();
        final boolean kuwo = current != null && "kuwo".equals(current.audioSource) && current.aid > 0;
        final boolean localKuwo = kuwo && current.localPath != null && !current.localPath.isEmpty();

        String favoriteValue = "";
        if (kuwo) {
            final long lookupSongId = current.aid;
            if (favoriteFolderLookupSongId != lookupSongId) {
                favoriteFolderLookupSongId = lookupSongId;
                favoriteFolderLookupName = "";
                KuwoFavoriteStore.folderNameOfSongAsync(this, lookupSongId, folder -> {
                    if (isFinishing() || isDestroyed()) return;
                    VideoCard latest = AudioQueue.get().current();
                    if (latest == null || latest.aid != lookupSongId) return;
                    favoriteFolderLookupName = folder == null ? "" : folder;
                    if (roundMode && roundPage == 2) refreshRoundMoreMenu();
                });
            }
            String folder = favoriteFolderLookupName;
            favoriteValue = folder.isEmpty() ? "未收藏" : shortenValue(folder);
        }
        String qualityValue = "";
        if (localKuwo) {
            qualityValue = "本地";
        } else if (kuwo) {
            qualityValue = KuwoApi.effectiveQualityLabel(current.audioQualities);
        }

        List<RoundMorePage.Item> items = new java.util.ArrayList<>();
        items.add(new RoundMorePage.Item("lyric_page", R.drawable.icon_round_more_lyric,
                toLyric ? "歌词页" : "播放页",
                () -> setRoundPage(toLyric ? 1 : 0)));
        items.add(new RoundMorePage.Item("queue", R.drawable.icon_round_more_queue, "播放队列", () -> {
            setRoundPage(0);
            startActivity(new Intent(this, AudioQueueActivity.class));
        }));
        items.add(new RoundMorePage.Item("favorite", R.drawable.icon_round_more_favorite, "收藏",
                favoriteValue, this::openFavoriteDialog));
        items.add(new RoundMorePage.Item("quality", R.drawable.icon_round_more_quality, "音质",
                qualityValue, this::showQualityDialog));
        items.add(new RoundMorePage.Item("speed", R.drawable.icon_round_more_speed, "播放倍速",
                formatSpeed(AudioPlayerService.getSpeed()), () -> {
                    setRoundPage(0);
                    showSpeedDialog();
                }));
        items.add(new RoundMorePage.Item("effect", R.drawable.icon_round_more_effect, "听歌音效", () -> {
            setRoundPage(0);
            startActivity(new Intent(this, AudioEffectActivity.class));
        }));
        items.add(new RoundMorePage.Item("gain", R.drawable.icon_round_volume, "无极调音",
                Math.round(VolumeGainPanel.currentGain() * 100f) + "%", () -> {
                    setRoundPage(0);
                    showFineGain();
                }));
        items.add(new RoundMorePage.Item("sleep_timer", R.drawable.icon_round_more_timer, "定时关闭", () -> {
            setRoundPage(0);
            showSleepTimerDialog();
        }));
        items.add(new RoundMorePage.Item("ab_loop", R.drawable.icon_round_more_ab, "A-B 复读", () -> {
            setRoundPage(0);
            AudioPlayerService.cycleAbLoop();
        }));
        items.add(new RoundMorePage.Item("lock_screen", R.drawable.icon_round_more_lock, "锁屏模式", () -> {
            setRoundPage(0);
            enterLockScreen();
        }));
        items.add(new RoundMorePage.Item("cache_audio", R.drawable.icon_round_more_export, "缓存音频", () -> {
            setRoundPage(0);
            cacheCurrentAudio();
        }));
        items.add(new RoundMorePage.Item("export_mp3", R.drawable.icon_round_more_export, "导出 MP3", () -> {
            setRoundPage(0);
            exportCurrentMp3();
        }));
        items.add(new RoundMorePage.Item("stop_exit", R.drawable.icon_round_more_stop, "停止并退出", () -> {
            AudioPlayerService.stopService(this);
            finish();
        }));
        items.add(new RoundMorePage.Item("close", R.drawable.icon_round_more_close, "关闭页面",
                this::finish));
        return items;
    }

    /** 重建「更多」页并保持当前居中项不变（选完音质/收藏后刷新当前值） */
    private void refreshRoundMoreMenu() {
        if (roundMorePage == null) return;
        List<RoundMorePage.Item> oldItems = roundMorePage.getItems();
        int selected = roundMorePage.getSelected();
        String selectedId = oldItems != null && selected >= 0 && selected < oldItems.size()
                ? oldItems.get(selected).id : "";
        List<RoundMorePage.Item> items = PlayerMoreOrder.apply(PlayerMoreOrder.Target.AUDIO,
                buildAudioMoreItems());
        roundMorePage.setItems(items, PlayerMoreOrder.indexOfId(items, selectedId, selected));
    }

    private static String shortenValue(String text) {
        if (text == null) return "";
        return text.length() <= 8 ? text : text.substring(0, 7) + "…";
    }

    /** 「更多 → 收藏」：选收藏夹收藏当前酷我歌曲；选中其他收藏夹即迁移过去 */
    private void openFavoriteDialog() {
        VideoCard item = AudioQueue.get().current();
        if (item == null || !"kuwo".equals(item.audioSource) || item.aid <= 0) {
            MsgUtil.showMsg("当前歌曲不支持收藏到酷我收藏夹");
            return;
        }
        KuwoSong song = KuwoApi.toKuwoSong(item);
        if (song == null || song.id <= 0) {
            MsgUtil.showMsg("当前歌曲信息不完整，无法收藏");
            return;
        }
        KuwoFavoriteDialogs.pickFolderForSong(this, song, () -> {
            favoriteFolderLookupSongId = -1L;
            favoriteFolderLookupName = "";
            refreshRoundMoreMenu();
        });
    }

    /** 「更多 → 音质」：列出当前歌曲可用明文品质，切换后保存偏好并从当前位置重新解析播放 */
    private void showQualityDialog() {
        final VideoCard item = AudioQueue.get().current();
        if (item == null || !"kuwo".equals(item.audioSource) || item.aid <= 0) {
            MsgUtil.showMsg("当前歌曲不支持切换音质");
            return;
        }
        if (item.localPath != null && !item.localPath.isEmpty()) {
            MsgUtil.showMsg("本地已下载歌曲不支持切换音质");
            return;
        }
        final List<String> keys = KuwoApi.availableQualityKeys(item.audioQualities);
        final String[] labels = new String[keys.size()];
        for (int i = 0; i < keys.size(); i++) labels[i] = KuwoApi.qualityLabel(keys.get(i));
        String currentKey = KuwoApi.preferredQualityKey(item.audioQualities);
        int checked = keys.indexOf(currentKey);
        if (checked < 0) checked = 0;
        new AdaptiveDialog.Builder(this)
                .setTitle("音质")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which < 0 || which >= keys.size()) return;
                    String chosen = keys.get(which);
                    KuwoApi.setPreferredQuality(chosen);
                    if (KuwoApi.isEncryptedQualityKey(chosen)) {
                        MsgUtil.showMsg("已选「" + KuwoApi.qualityLabel(chosen) + "」，起播前需先下载并解密无损音频");
                    } else {
                        MsgUtil.showMsg("音质已切换为「" + KuwoApi.qualityLabel(chosen) + "」");
                    }
                    AudioPlayerService.reloadCurrent(this, AudioPlayerService.getPositionMs());
                    refreshRoundMoreMenu();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (roundMode && RotaryScrollHelper.isRotaryScroll(ev) && RotaryScrollHelper.isRotaryEnabled(this)) {
            handleRoundCrown(ev);
            return true;
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    /**
     * 圆屏表冠：第一页调系统媒体音量，第二页滚动歌词。
     * AXIS_SCROLL 正 = 内容向下（后续歌词）/ 音量增大。
     */
    private void handleRoundCrown(MotionEvent ev) {
        if (RotaryScrollHelper.rotaryAxisValue(ev) == 0f || lockScreenActive) return;
        if (roundPage == 1 || roundPage == 2) {
            int steps = RoundPlayerUi.takeCrownSteps(crownSteps, ev, RoundPlayerUi.CrownTarget.LIST);
            if (roundPage == 2) {
                if (steps != 0 && roundMorePage != null) roundMorePage.onCrown(steps);
            } else {
                scrollRoundLyrics(steps, false);
            }
            return;
        }
        int steps = RoundPlayerUi.takeCrownSteps(crownSteps, ev, RoundPlayerUi.CrownTarget.VOLUME);
        if (steps == 0) return;
        int percent = com.RobinNotBad.BiliClient.util.RoundSystemVolume.stepLevels(steps);
        if (percent < 0) return;
        if (volumeOverlay != null) volumeOverlay.onSteps(steps, percent);
    }

    private void scrollRoundLyrics(int steps, boolean touch) {
        if (lyrics == null || lyrics.isEmpty()) return;
        long now = SystemClock.uptimeMillis();
        int position = lyricFocus.position(AudioPlayerService.getPositionMs(), now);
        int current = Math.max(0, findLyricLine(lyrics.lines, position));
        int size = lyrics.lines.size();
        int previous = lyricFocus.center(current, size, now);
        if (touch) lyricFocus.touch(current, size, steps, now);
        else lyricFocus.crown(current, size, steps, now);
        int selected = lyricFocus.center(current, size, now);
        if (selected != previous) {
            int distance = selected - current;
            RoundPlayerUi.showHint(crownHint, distance == 0 ? "当前歌词"
                    : "歌词 " + (distance > 0 ? "+" : "") + distance);
        }
        renderRoundLyrics(AudioPlayerService.getPositionMs());
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (roundMode) {
            // ViewGroup may split pointers between two children; the Activity sees the original stream.
            if (ev.getPointerCount() > 1 || ev.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN)
                cancelRoundPlayInput();
            if (trackRoundSwipe(ev)) return true;
            if (trackRoundLyricSwipe(ev)) return true;
            if (roundPage == 2 && roundMorePage != null && roundMorePage.onTouchEvent(ev)) return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    /**
     * 圆屏歌词页手指上下滑动：上滑看后续歌词、下滑回看前面的歌词，每滑过 24dp 滚一行，
     * 手指认领纵滑后保持选中的绝对行，松手 5 秒后恢复跟随。
     * 与横滑切页互斥：纵滑认领后，直到手势结束都不可再触发横向翻页。
     */
    private boolean trackRoundLyricSwipe(MotionEvent ev) {
        if (roundPage != 1 || lockScreenActive || lyrics == null || lyrics.isEmpty()) {
            lyricSwipeTracking = false;
            lyricSwipeConsumed = false;
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lyricSwipeLastY = ev.getRawY();
                lyricSwipe.reset();
                lyricSwipeTracking = true;
                lyricSwipeConsumed = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!lyricSwipeTracking) return false;
                float density = getResources().getDisplayMetrics().density;
                if (!lyricSwipeConsumed) {
                    if (!RoundMorePage.startsVerticalDrag(ev.getRawX() - swipeDownX,
                            ev.getRawY() - swipeDownY, density)) return false;
                    lyricSwipeConsumed = true;
                    cancelChildGesture(ev);
                }
                //手指上滑 = 看后续歌词，与表冠 AXIS_SCROLL 正向语义一致
                float dy = lyricSwipeLastY - ev.getRawY();
                lyricSwipeLastY = ev.getRawY();
                int steps = lyricSwipe.take(dy, density);
                scrollRoundLyrics(steps, true);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean wasConsumed = lyricSwipeConsumed;
                if (wasConsumed) lyricFocus.endTouch(SystemClock.uptimeMillis());
                lyricSwipeTracking = false;
                lyricSwipeConsumed = false;
                lyricSwipe.reset();
                return wasConsumed;
            default:
                return false;
        }
    }

    /**
     * 圆屏左右滑动：播放页左滑 → 歌词页，歌词页/更多页右滑 → 回播放页，
     * 播放页右滑（从左往右）→ 退出播放页（很多品牌全智能手表没有系统返回手势）。
     * 锁屏模式与进度条拖动不参与；判定为横滑后向子控件补发 CANCEL 并吞掉后续事件，
     * 避免「更多」页横滑返回时列表行仍收到点击而误执行。
     *
     * @return true 表示本事件已被横滑手势消费
     */
    private boolean trackRoundSwipe(MotionEvent ev) {
        if (lockScreenActive) {
            swipeTracking = false;
            swipeConsumed = false;
            swipeApplied = false;
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                swipeDownX = ev.getRawX();
                swipeDownY = ev.getRawY();
                swipeConsumed = false;
                swipeApplied = false;
                swipeTracking = roundPage != 0 || seekBar == null || !seekBar.isShown() || !isTouchInView(seekBar, ev);
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!swipeTracking) return false;
                if (swipeConsumed) return true;
                if (isRoundSwipe(ev)) {
                    swipeConsumed = true;
                    cancelChildGesture(ev);
                    applyRoundSwipe(ev);
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
                if (!swipeTracking) return false;
                boolean wasConsumed = swipeConsumed;
                swipeTracking = false;
                swipeConsumed = false;
                swipeApplied = false;
                if (wasConsumed) return true;
                if (!isRoundSwipe(ev)) return false;
                cancelChildGesture(ev);
                applyRoundSwipe(ev);
                return true;
            case MotionEvent.ACTION_CANCEL:
                swipeTracking = false;
                swipeConsumed = false;
                swipeApplied = false;
                return false;
            default:
                return false;
        }
    }

    private void applyRoundSwipe(MotionEvent ev) {
        if (swipeApplied) return;
        swipeApplied = true;
        float dx = ev.getRawX() - swipeDownX;
        int target = RoundPlayerUi.swipePage(roundPage, dx > 0);
        if (target == RoundPlayerUi.PAGE_EXIT) finish();
        else if (target != roundPage) setRoundPage(target);
    }

    private boolean isRoundSwipe(MotionEvent ev) {
        float dx = ev.getRawX() - swipeDownX;
        float dy = ev.getRawY() - swipeDownY;
        boolean verticalClaimed = lyricSwipeConsumed || (roundPage == 2 && roundMorePage != null
                && roundMorePage.isTouchDragging());
        return RoundPlayerUi.isPageSwipe(dx, dy, getResources().getDisplayMetrics().density,
                verticalClaimed);
    }

    /** 给当前按住的子控件补发 CANCEL，清掉按压态，避免抬手仍算点击 */
    private void cancelChildGesture(MotionEvent ev) {
        try {
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
        } catch (Throwable ignored) {
        }
    }

    private static boolean isTouchInView(View view, MotionEvent ev) {
        if (view == null) return false;
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        float x = ev.getRawX(), y = ev.getRawY();
        return x >= loc[0] && x <= loc[0] + view.getWidth()
                && y >= loc[1] && y <= loc[1] + view.getHeight();
    }

    /** Round lyric focus is evaluated against the monotonic clock on regular refresh. */
    private void updateRoundLyrics(int positionMs) {
        if (roundMode) renderRoundLyrics(positionMs);
    }

    /** 圆屏歌词：7 行窗口（中心行 ±3），中间 3 行正常字号，外侧逐级缩小变淡；中心行支持逐字点亮 */
    private void renderRoundLyrics(int positionMs) {
        if (!roundMode || lyricLine == null) return;
        checkKaraokeSettingChanged();
        if (lyrics == null || lyrics.isEmpty()) {
            String msg = roundLyricsState == 0 ? "歌词加载中…" : "暂无歌词";
            roundLyricCenter = -1;
            hideRoundLyricOld();
            if (!msg.equals(roundLyricKey)) {
                roundLyricKey = msg;
                lyricLine.animate().cancel();
                lyricLine.setTranslationY(0f);
                lyricLine.setAlpha(1f);
                lyricLine.setVisibility(View.VISIBLE);
                lyricLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                lyricLine.setTextColor(ThemeManager.getOnSurfaceVariant());
                lyricLine.setText(msg);
                roundFocusStart = 0;
                roundFocusEnd = msg.length();
                roundLyricFrame.setFocusRange(lyricLine, roundFocusStart, roundFocusEnd);
            }
            return;
        }
        List<LyricProvider.Line> lines = lyrics.lines;
        long now = SystemClock.uptimeMillis();
        int cur = Math.max(0, findLyricLine(lines, lyricFocus.position(positionMs, now)));
        int size = lines.size();
        int center = lyricFocus.center(cur, size, now);
        boolean kara = karaokeSettingLast && lineHasWordTiming(lines.get(center));
        int[] buckets = kara
                ? KaraokeLyric.buckets(lines.get(center).text, lines.get(center).words,
                        karaokePositionMs(positionMs))
                : null;
        String key = center + "/" + size + "/" + lines.get(center).text + "/" + (kara ? "k" : "l");
        if (key.equals(roundLyricKey)
                && (!kara || KaraokeLyric.sameBuckets(buckets, lastKaraokeBuckets))) return;
        boolean structureChanged = !key.equals(roundLyricKey);
        if (!structureChanged) {
            //仅逐字进度变化：原地替换颜色 span + invalidate，不换行、不 setText、不做交叉动画
            lastKaraokeBuckets = buckets == null ? null : buckets.clone();
            refreshKaraokeSpansInPlace();
            return;
        }
        lastKaraokeBuckets = buckets == null ? null : buckets.clone();
        SpannableStringBuilder sb = buildRoundLyricWindow(lines, center, kara, buckets);

        int previousCenter = roundLyricCenter;
        roundLyricCenter = center;
        roundLyricKey = key;
        int onSurfaceVariant = ThemeManager.getOnSurfaceVariant();
        float density = getResources().getDisplayMetrics().density > 0
                ? getResources().getDisplayMetrics().density : 1f;
        int delta = previousCenter < 0 ? 0 : center - previousCenter;
        boolean animateOld = previousCenter >= 0 && delta != 0 && lyricLineOld != null;
        if (animateOld) {
            lyricLineOld.animate().cancel();
            lyricLineOld.setText(lyricLine.getText());
            roundLyricFrame.setFocusRange(lyricLineOld, roundFocusStart, roundFocusEnd);
            lyricLineOld.setTextSize(TypedValue.COMPLEX_UNIT_PX, lyricLine.getTextSize());
            lyricLineOld.setTextColor(lyricLine.getCurrentTextColor());
            lyricLineOld.setVisibility(View.VISIBLE);
            lyricLineOld.setTranslationY(0f);
            lyricLineOld.setAlpha(1f);
        } else {
            hideRoundLyricOld();
        }
        lyricLine.setVisibility(View.VISIBLE);
        lyricLine.setTextColor(onSurfaceVariant);
        lyricLine.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.round(15f * density));
        lyricLine.setText(sb, TextView.BufferType.SPANNABLE);
        roundLyricFrame.setFocusRange(lyricLine, roundFocusStart, roundFocusEnd);
        RoundPlayerUi.animateLyricSwap(lyricLine, animateOld ? lyricLineOld : null, delta);
    }

    private SpannableStringBuilder buildRoundLyricWindow(List<LyricProvider.Line> lines, int center,
                                                        boolean kara, int[] buckets) {
        int size = lines.size();
        int primary = ThemeManager.getPrimary();
        int onSurface = ThemeManager.getOnSurface();
        int onSurfaceVariant = ThemeManager.getOnSurfaceVariant();
        float density = getResources().getDisplayMetrics().density > 0
                ? getResources().getDisplayMetrics().density : 1f;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int from = Math.max(0, center - 3);
        int to = Math.min(size - 1, center + 3);
        int focusStart = 0, focusEnd = 0;
        for (int i = from; i <= to; i++) {
            if (i > from) sb.append('\n');
            int d = Math.abs(i - center);
            float sizeSp = d <= 1 ? 15f : (d == 2 ? 12.5f : 10.5f);
            int color = d == 0 ? (kara ? onSurface : primary)
                    : (d == 1 ? onSurface : (d == 2 ? onSurfaceVariant
                    : ((onSurfaceVariant & 0x00FFFFFF) | 0xB0000000)));
            int start = sb.length();
            sb.append(lines.get(i).text);
            int end = sb.length();
            if (i == center) {
                focusStart = start;
                focusEnd = end;
            }
            if (end > start) {
                sb.setSpan(new AbsoluteSizeSpan(Math.round(sizeSp * density)), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (d != 0 || !kara || buckets == null || buckets.length != end - start) {
                    sb.setSpan(new ForegroundColorSpan(color), start, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                if (d == 0) sb.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        if (kara && buckets != null && focusEnd - focusStart == buckets.length) {
            addKaraokeRuns(sb, focusStart, buckets, onSurface, primary);
        }
        karaokeRangeStart = focusStart;
        roundFocusStart = focusStart;
        roundFocusEnd = focusEnd;
        return sb;
    }

    /** 立即收起歌词过渡旧层（切歌、加载中、无歌词时调用） */
    private void hideRoundLyricOld() {
        if (lyricLineOld == null) return;
        lyricLineOld.animate().cancel();
        lyricLineOld.setVisibility(View.GONE);
        lyricLineOld.setTranslationY(0f);
        lyricLineOld.setAlpha(1f);
    }

    /** 圆屏拖动进度条时显示目标时间（连续拖动会重置 1.2 秒淡出计时，松手后短暂停留） */
    private void showRoundSeekHint(int progressMs) {
        if (crownHint == null || seekBar == null) return;
        RoundPlayerUi.showHint(crownHint, RoundPlayerUi.seekHintText(progressMs, seekBar.getMax()));
    }

    private static String formatTime(int ms) {
        return RoundPlayerUi.formatTime(ms);
    }
}

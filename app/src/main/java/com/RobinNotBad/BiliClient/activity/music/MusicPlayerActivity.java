package com.RobinNotBad.BiliClient.activity.music;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.api.AudioApi;
import com.RobinNotBad.BiliClient.service.DashPlaybackProxy;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.model.AudioSong;
import com.RobinNotBad.BiliClient.model.AudioStream;
import com.RobinNotBad.BiliClient.model.MusicQueue;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;
import com.RobinNotBad.BiliClient.util.RoundMorePage;
import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;
import com.RobinNotBad.BiliClient.util.PlayerMoreHold;
import com.RobinNotBad.BiliClient.util.RoundLyricFocus;
import com.RobinNotBad.BiliClient.activity.settings.MusicPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.util.RoundPlayerUi;
import com.RobinNotBad.BiliClient.util.RoundVolumeOverlay;
import com.RobinNotBad.BiliClient.util.RoundSystemVolume;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.music.LrcParser;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * B 站音乐（音频 au）播放器：按 sid 拉取歌曲信息 + web 音频流 + LRC 歌词。
 *
 * <p>播放器用 ijkplayer（与 {@code AudioPlayerService} 同套库）而不是系统 MediaPlayer：
 * {@code MediaPlayer.setDataSource(Context, Uri, headers)} 在 Android 13+ 会先经 ContentResolver
 * 尝试本地打开 http Uri，在主线程触发 NetworkOnMainThreadException；ijk 的 setDataSource(String, headers)
 * 只做配置、网络读取在 native 线程，支持 Referer/UA/Cookie 且不会卡主线程。队列顺序取 {@link MusicQueue}。
 *
 * <p>圆屏适配（{@code screenProfile.specialPagesRound}）时使用 {@code activity_music_player_round}：
 * 第一页播放（标题/歌手、圆形封面 + 中心播放、左右切歌、进度条、音量/模式/更多、底部分页），
 * 第二页 7 行歌词（中间 3 行正常字号、上下逐级缩小）；第一页表冠调音量，第二页表冠滚动歌词。
 * 非圆屏设备仍使用原布局与原交互。
 */
public class MusicPlayerActivity extends BaseActivity {

    public static final String EXTRA_SID = "sid";

    private static final long TICK_MS = 500L;
    /** 单曲循环存档键：0 列表循环 / 1 单曲循环 */
    private static final String SP_PLAY_MODE = "music_play_mode";
    /** 表冠手动滚动歌词后，多久没有操作就回到自动跟随当前句 */
    /** 圆屏歌词页显示行数：中间 3 行正常字号，上下各 2 行逐级变小 */
    private static final int LYRIC_VISIBLE_ROWS = 7;
    /** 单条候选地址起播看门狗：超时没 prepared 就换下一条 CDN（避免坏节点干等） */
    private static final long STARTUP_WATCHDOG_MS = 5000L;

    private final MusicQueue queue = MusicQueue.get();
    private final Handler handler = new Handler(Looper.getMainLooper());

    // 屏幕形态：圆屏适配才启用新播放页
    private boolean roundMode;
    private boolean roundResumed;
    private PlayerMoreHold moreHold;
    private boolean roundSeekReleased;
    private int roundPage = 0; // 0 播放页 / 1 歌词页 / 2 更多页
    private final RoundPlayerUi.CrownSteps crownSteps = new RoundPlayerUi.CrownSteps();
    private int playMode = 0; // 0 列表循环 / 1 单曲循环
    private final RoundLyricFocus lyricFocus = new RoundLyricFocus();
    private IjkMediaPlayer roundSeekOwner;
    private int roundSeekGeneration;
    private String roundLyricKey = "";
    /** 圆屏歌词当前居中行：用于判断滚动方向并驱动滑入动效 */
    private int roundLyricCenter = -1;
    private int lastPosMs = 0;
    private boolean roundLyricLoading = false;

    // 两个布局共用的 id
    private ImageView cover;
    private View btnPrev, btnNext;
    /** 旧布局 btnPlay 是 TextView，圆屏布局是 ImageView，分开持有 */
    private TextView btnPlayText;
    private ImageView btnPlayImage;
    private TextView titleText, authorText, lyricText, lyricTextOld, positionText, durationText;
    private SeekBar seekBar;

    // 仅圆屏布局
    private ImageView btnVolume, btnPlayMode, btnMore, tabPlay, tabLyric;
    private View pagePlay, pageLyric, pageMore, tabRow;
    private TextView crownHint;
    /** 覆盖页「更多」：居中滚轮列表（表冠滚动 / 点按执行 / 右滑返回） */
    private RoundMorePage roundMorePage;
    /** 表冠调系统媒体音量的临时浮层；播放器内部固定 100% */
    private RoundVolumeOverlay volumeOverlay;
    private Dialog fineGainDialog;
    private float editingGain;

    private IjkMediaPlayer player;
    /** 当前候选地址的本机回环代理（绕开 IJK wolfSSL 对部分音频 CDN 的握手失败） */
    private DashPlaybackProxy audioStreamProxy;
    /** 当前歌曲的全部候选 CDN 地址（web/url 的 cdns），首条失败自动换下一条 */
    private final List<String> candidateUrls = new ArrayList<>();
    private int candidateIndex = 0;
    private Runnable startupWatchdog;
    private boolean prepared = false;
    /** 上次渲染到按钮上的播放状态：ticker 发现外部暂停/恢复时据此刷新图标 */
    private Boolean lastPlayingState = null;
    /** 用户刚点按播放/暂停后的一小段时间内不按轮询结果覆盖图标（ijk 状态异步更新） */
    private long playPollHoldUntil = 0L;
    private boolean loading = false;
    private boolean dragging = false;
    private int loadGeneration = 0;
    private List<LrcParser.Line> lyricLines = Collections.emptyList();

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (isDestroyed() || isFinishing()) return;
            updateProgress();
            syncPlayState();
            handler.postDelayed(this, TICK_MS);
        }
    };

    public static void start(Context context, long sid) {
        if (context == null || sid <= 0) return;
        Intent intent = new Intent(context, MusicPlayerActivity.class);
        intent.putExtra(EXTRA_SID, sid);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        roundMode = getScreenProfile() != null && getScreenProfile().specialPagesRound;
        setContentView(roundMode ? R.layout.activity_music_player_round : R.layout.activity_music_player);
        setPageName("正在播放");
        View top = findViewById(R.id.top);
        if (top != null) top.setOnClickListener(v -> finish());

        cover = findViewById(R.id.cover);
        titleText = findViewById(R.id.titleText);
        authorText = findViewById(R.id.authorText);
        lyricText = findViewById(R.id.lyricText);
        lyricTextOld = findViewById(R.id.lyricTextOld);
        positionText = findViewById(R.id.positionText);
        durationText = findViewById(R.id.durationText);
        btnPrev = findViewById(R.id.btnPrev);
        btnNext = findViewById(R.id.btnNext);
        seekBar = findViewById(R.id.seekBar);

        playMode = SharedPreferencesUtil.getInt(SP_PLAY_MODE, 0) == 1 ? 1 : 0;

        //旧布局 btnPlay 是 TextView，圆屏布局是 ImageView：按当前布局取对应类型，避免 ClassCastException
        View playClick;
        if (roundMode) {
            btnPlayImage = findViewById(R.id.btnPlay);
            playClick = btnPlayImage;
            initRoundUi();
        } else {
            btnPlayText = findViewById(R.id.btnPlay);
            playClick = btnPlayText;
            findViewById(R.id.btnFineGain).setOnClickListener(v -> showFineGain());
        }
        if (playClick != null) playClick.setOnClickListener(v -> { if (playActionsAllowed()) togglePlay(); });
        if (btnPrev != null) btnPrev.setOnClickListener(v -> { if (playActionsAllowed()) moveBy(-1); });
        if (btnNext != null) btnNext.setOnClickListener(v -> { if (playActionsAllowed()) moveBy(1); });
        if (roundMode) seekBar.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    roundSeekReleased = false;
                    roundSeekOwner = roundPlayOwnsInput() && prepared && event.getPointerCount()==1 ? player : null;
                    roundSeekGeneration = loadGeneration;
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
                if (fromUser && playActionsAllowed() && positionText != null) positionText.setText(formatTime(progress));
                if (!roundMode && fromUser && playActionsAllowed()) lastPosMs = progress;
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                dragging = playActionsAllowed();

            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (!roundMode) {
                    if (prepared && player != null) {
                        try { player.seekTo(bar.getProgress()); } catch (Exception ignored) { }
                    }
                    return;
                }
                IjkMediaPlayer owner = roundSeekOwner;
                roundSeekOwner = null;
                boolean released = roundSeekReleased;
                roundSeekReleased = false;
                if (released && roundPlayOwnsInput() && prepared && owner != null
                        && owner == player && roundSeekGeneration == loadGeneration) {
                    try {
                        int target = bar.getProgress();
                        owner.seekTo(target);
                        lyricFocus.acceptedSeek(target, SystemClock.uptimeMillis());
                        roundLyricKey = "";
                        renderRoundLyric(true);
                    } catch (Exception ignored) { }
                }
            }
        });

        long sid = getIntent().getLongExtra(EXTRA_SID, 0);
        if (sid <= 0) {
            AudioSong current = queue.current();
            if (current != null) sid = current.sid;
        }
        if (sid <= 0) {
            MsgUtil.showMsg("没有可播放的音乐");
            finish();
            return;
        }
        updateControls();
        playSid(sid, true);
    }

    // ------------------------------------------------------------------ 圆屏布局初始化

    private void initRoundUi() {
        //不再涂黑内容层/窗口：让 BaseActivity 铺好的自定义背景图或氛围层透出来
        btnVolume = findViewById(R.id.btnVolume);
        btnPlayMode = findViewById(R.id.btnPlayMode);
        btnMore = findViewById(R.id.btnMore);
        tabPlay = findViewById(R.id.tabPlay);
        tabLyric = findViewById(R.id.tabLyric);
        tabRow = findViewById(R.id.tabRow);
        pagePlay = findViewById(R.id.pagePlay);
        pageLyric = findViewById(R.id.pageLyric);
        pageMore = findViewById(R.id.pageMore);
        crownHint = findViewById(R.id.crownHint);
        View volumeRoot = findViewById(R.id.volumeOverlay);
        if (volumeRoot != null) volumeOverlay = new RoundVolumeOverlay(this, volumeRoot);

        applyRoundCoverSize();
        applyRoundTheme();
        RoundPlayerUi.keepTinyAudioControlsReachable(pagePlay, btnVolume, findViewById(R.id.coverCard));

        //短按保留系统媒体音量；长按调整本播放器的软件增益。
        if (btnVolume != null) {
            btnVolume.setOnClickListener(v -> { if (playActionsAllowed()) RoundPlayerUi.showVolumeDialog(this); });
            btnVolume.setOnLongClickListener(v -> { if (!playActionsAllowed()) return false; showFineGain(); return true; });
        }
        if (btnPlayMode != null) btnPlayMode.setOnClickListener(v -> { if (playActionsAllowed()) togglePlayMode(); });
        if (btnMore != null) {
            btnMore.setOnClickListener(v -> { if (playActionsAllowed()) showRoundMoreMenu(); });
            moreHold = new PlayerMoreHold(btnMore, this::roundPlayOwnsInput,
                    () -> startActivity(new Intent(this, MusicPlayerMoreSortActivity.class)));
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
        if (titleText != null) titleText.setTextColor(onSurface);
        if (authorText != null) authorText.setTextColor(onSurfaceVariant);
        RoundPlayerUi.styleRoundPlayButton(btnPlayImage);
        RoundPlayerUi.styleRoundSeekBar(seekBar);
        View coverCard = findViewById(R.id.coverCard);
        if (coverCard instanceof MaterialCardView) {
            MaterialCardView card = (MaterialCardView) coverCard;
            card.setCardBackgroundColor(ThemeManager.getSurfaceContainer());
            card.setStrokeColor(ThemeManager.getOutlineVariant());
        }
    }

    /** 圆屏封面尺寸：按屏幕短边 28% 取正方形，圆角=半径（圆形封面） */
    private void applyRoundCoverSize() {
        View card = findViewById(R.id.coverCard);
        if (card == null) return;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int base = Math.min(dm.widthPixels, dm.heightPixels);
        float density = dm.density > 0 ? dm.density : 1f;
        int minSide = Math.round(56 * density);
        int side = Math.max(minSide, Math.round(base * 0.28f));
        ViewGroup.LayoutParams lp = card.getLayoutParams();
        lp.width = side;
        lp.height = side;
        card.setLayoutParams(lp);
        if (card instanceof MaterialCardView) ((MaterialCardView) card).setRadius(side / 2f);
    }

    private boolean playActionsAllowed() {
        return !roundMode || roundPage == 0;
    }

    private boolean roundPlayOwnsInput() {
        return roundMode && roundPage == 0 && roundResumed && hasWindowFocus()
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
    }

    @Override protected void onPause() {
        roundResumed = false;
        cancelRoundPlayInput();
        lyricFocus.endTouch(SystemClock.uptimeMillis());
        lyricSwipeTracking = false;
        lyricSwipeConsumed = false;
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
            if (roundMode && target == 1) renderRoundLyric(false);
            return;
        }
        if (target == 2) {
            //「更多」是覆盖页而不是第三页：自下而上滑入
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
        if (roundMode && target == 1) renderRoundLyric(false);
    }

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

    private void showFineGain() {
        if (fineGainDialog != null && fineGainDialog.isShowing()) return;
        editingGain = VolumeGainPanel.currentGain();
        fineGainDialog = VolumeGainPanel.showFine(this, gain -> {
            editingGain = gain;
            if (player != null && prepared) applyPlaybackGain(player, gain);
        });
    }

    // The service is not the owner of AU playback: apply gain on this Activity's IJK.
    protected void applyPlaybackGain(IjkMediaPlayer target, float gain) {
        try {
            target.setVolume(gain, gain);
        } catch (IllegalStateException retired) {
            // Never start a player at an unknown gain if its native state was retired.
            handlePlaybackFailure(0, 0, "音频输出已失效");
        }
    }

    private void togglePlayMode() {
        playMode = playMode == 1 ? 0 : 1;
        SharedPreferencesUtil.putInt(SP_PLAY_MODE, playMode);
        updateControls();
        RoundPlayerUi.showHint(crownHint, playMode == 1 ? "单曲循环" : "列表循环");
    }

    /** 打开圆屏「更多」页：居中滚轮列表，表冠一格一项，点按居中项执行，右滑回播放页 */
    private void showRoundMoreMenu() {
        if (roundMorePage == null) return;
        List<RoundMorePage.Item> items = new ArrayList<>();
        items.add(new RoundMorePage.Item("lyric_page", R.drawable.icon_round_more_lyric, "歌词页",
                () -> setRoundPage(1)));
        items.add(new RoundMorePage.Item("play_mode", R.drawable.icon_loop, "播放模式",
                playMode == 1 ? "单曲循环" : "列表循环",
                () -> {
                    togglePlayMode();
                    setRoundPage(0);
                }));
        int percent = RoundSystemVolume.currentPercent();
        items.add(new RoundMorePage.Item("volume", R.drawable.icon_round_volume, "音量",
                percent < 0 ? "—" : percent + "%",
                () -> {
                    setRoundPage(0);
                    RoundPlayerUi.showVolumeDialog(this);
                }));
        items.add(new RoundMorePage.Item("gain", R.drawable.icon_round_volume, "无极调音",
                Math.round(VolumeGainPanel.currentGain() * 100f) + "%", () -> {
                    setRoundPage(0);
                    showFineGain();
                }));
        items.add(new RoundMorePage.Item("close", R.drawable.icon_round_more_close, "关闭播放器",
                this::finish));
        items = PlayerMoreOrder.apply(PlayerMoreOrder.Target.MUSIC, items);
        roundMorePage.setItems(items, PlayerMoreOrder.indexOfId(items, "play_mode", 1));
        setRoundPage(2);
    }

    // ------------------------------------------------------------------ 表冠 & 横滑

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (roundMode && RotaryScrollHelper.isRotaryScroll(ev) && RotaryScrollHelper.isRotaryEnabled(this)) {
            handleRoundCrown(ev);
            return true;
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    /**
     * 圆屏表冠：播放页调系统媒体音量，歌词和更多页按行或菜单项滚动。
     */
    private void handleRoundCrown(MotionEvent ev) {
        if (RotaryScrollHelper.rotaryAxisValue(ev) == 0f) return;
        if (roundPage == 1 || roundPage == 2) {
            int steps = RoundPlayerUi.takeCrownSteps(crownSteps, ev, RoundPlayerUi.CrownTarget.LIST);
            if (roundPage == 2) {
                if (steps != 0 && roundMorePage != null) roundMorePage.onCrown(steps);
            } else {
                scrollRoundLyric(steps, false);
            }
            return;
        }
        int steps = RoundPlayerUi.takeCrownSteps(crownSteps, ev, RoundPlayerUi.CrownTarget.VOLUME);
        if (steps == 0) return;
        int percent = RoundSystemVolume.stepLevels(steps);
        if (percent < 0) return;
        if (volumeOverlay != null) volumeOverlay.onSteps(steps, percent);
    }

    private void scrollRoundLyric(int steps, boolean touch) {
        if (lyricLines == null || lyricLines.isEmpty()) return;
        long now = SystemClock.uptimeMillis();
        int current = currentLyricIndex(lyricFocus.position(lastPosMs, now));
        int size = lyricLines.size();
        int previous = lyricFocus.center(current, size, now);
        if (touch) lyricFocus.touch(current, size, steps, now);
        else lyricFocus.crown(current, size, steps, now);
        int selected = lyricFocus.center(current, size, now);
        if (selected != previous) {
            int distance = selected - current;
            RoundPlayerUi.showHint(crownHint, distance == 0 ? "当前歌词"
                    : "歌词 " + (distance > 0 ? "+" : "") + distance);
        }
        renderRoundLyric(false);
    }

    private final RoundPlayerUi.LyricSwipe lyricSwipe = new RoundPlayerUi.LyricSwipe();
    private float lyricSwipeLastY;
    private boolean lyricSwipeTracking, lyricSwipeConsumed;
    private float swipeDownX, swipeDownY;
    private boolean swipeTracking = false;
    /** 本次手势已判定为横滑并消费：后续事件不再分发给按钮/列表行，防滑动时误触发点击 */
    private boolean swipeConsumed = false;
    /** 本次手势已经触发翻页/退出（在 MOVE 越过阈值时立刻响应，不等抬手） */
    private boolean swipeApplied = false;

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
        if (roundPage != 1 || lyricLines == null || lyricLines.isEmpty()) {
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
                scrollRoundLyric(steps, true);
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
     * 落在进度条上的横向拖动不参与。
     *
     * <p>手指移动超过阈值就向子控件补发 ACTION_CANCEL 并吞掉后续事件，
     * 避免「更多」页横滑返回时列表行仍收到点击而误执行。
     *
     * @return true 表示本事件已被横滑手势消费
     */
    private boolean trackRoundSwipe(MotionEvent ev) {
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

    // ------------------------------------------------------------------ 播放

    private void playSid(final long sid, final boolean autoPlay) {
        final int generation = ++loadGeneration;
        int queueIndex = queue.indexOfSid(sid);
        AudioSong known = queueIndex >= 0 ? queue.get(queueIndex) : null;
        // 切歌/首次加载：先停掉旧播放器并禁用控制，避免旧音频在拉流期间继续响、按钮重复触发
        loading = true;
        prepared = false;
        releasePlayer();
        lyricLines = Collections.emptyList();
        cancelRoundPlayInput();
        lyricSwipe.reset();
        lyricSwipeTracking = false;
        lyricSwipeConsumed = false;
        lyricFocus.reset();
        crownSteps.reset();
        roundLyricLoading = true;
        roundLyricKey = "";
        roundLyricCenter = -1;
        lastPosMs = 0;
        if (roundMode) {
            renderRoundLyric(true);
        } else {
            lyricText.setText("加载中…");
        }
        if (known != null) {
            queue.setIndex(queueIndex);
            bindSong(known);
        } else {
            titleText.setText("音乐加载中…");
            authorText.setText("");
        }
        updateControls();
        final AudioSong knownSong = known;
        CenterThreadPool.run(() -> {
            try {
                AudioSong song = knownSong != null ? knownSong : AudioApi.getSong(sid);
                if (song == null) throw new Exception("歌曲不存在或已下架");
                //优先 web 通道（/web/url）：实测 api.../music-service-c/url 返回的 CDN 地址
                //即使带 UA+Referer 也固定 403（MediaPlayer/ijk 都会报播放失败），
                //web/url 的 192K 流带 Referer 可正常 206 播放；高音质 API 只在 web 失败时兜底
                AudioStream stream;
                try {
                    stream = AudioApi.getStream(sid);
                } catch (Exception webError) {
                    stream = AudioApi.getStream(sid, AudioApi.QUALITY_HIGH);
                }
                if (stream == null || stream.cdns.isEmpty()) throw new Exception("没有可用的音频流");
                final List<String> urls = new ArrayList<>();
                for (String candidate : stream.cdns) {
                    if (candidate != null && !candidate.isEmpty()) urls.add(candidate);
                }
                if (urls.isEmpty()) throw new Exception("没有可用的音频流");
                String lyric = "";
                try {
                    lyric = AudioApi.getLyric(sid, song.lyricUrl);
                } catch (Exception ignored) {
                }
                final AudioSong finalSong = song;
                final String finalLyric = lyric;
                runOnUiThread(() -> {
                    if (generation != loadGeneration || isDestroyed() || isFinishing()) return;
                    if (queue.indexOfSid(sid) < 0) queue.setSingle(finalSong);
                    else queue.setIndex(queue.indexOfSid(sid));
                    bindSong(finalSong);
                    startPlayback(finalSong.sid, urls, finalLyric, autoPlay);
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    if (generation != loadGeneration || isDestroyed() || isFinishing()) return;
                    loading = false;
                    roundLyricLoading = false;
                    lyricLines = Collections.emptyList();
                    updateControls();
                    if (roundMode) {
                        renderRoundLyric(true);
                        RoundPlayerUi.showHint(crownHint, "音乐加载失败");
                    } else {
                        lyricText.setText("加载失败");
                    }
                    MsgUtil.showMsg("音乐加载失败：" + (e.getMessage() == null ? "网络异常" : e.getMessage()));
                });
            }
        });
    }

    private void bindSong(AudioSong song) {
        if (song == null) return;
        titleText.setText(song.title == null || song.title.isEmpty() ? ("au" + song.sid) : song.title);
        String author = song.author;
        if (author == null || author.isEmpty()) author = song.uname;
        authorText.setText(author == null ? "" : author);
        GlideUtil.request(cover, song.cover, R.mipmap.akari);
    }

    private void startPlayback(final long sid, final List<String> urls, String lyric, final boolean autoPlay) {
        releasePlayer();
        prepared = false;
        loading = true;
        lyricLines = LrcParser.parse(lyric);
        roundLyricLoading = false;
        lyricFocus.reset();
        roundLyricKey = "";
        roundLyricCenter = -1;
        if (roundMode) {
            renderRoundLyric(true);
        } else {
            lyricText.setText(lyricLines.isEmpty() ? "暂无歌词" : "");
        }
        candidateUrls.clear();
        if (urls != null) candidateUrls.addAll(urls);
        candidateIndex = 0;
        updateProgress();
        updateControls();
        if (candidateUrls.isEmpty()) {
            handlePlaybackFailure(0, 0, "没有可用的音频流");
            return;
        }
        prepareCandidate(autoPlay);
    }

    /**
     * 尝试当前候选 CDN 地址：web/url 的 cdns 常有多条，第一条是 mcdn/edge 等坏节点时
     * ijk 会直接报 -10000/0。单个候选出错或 5 秒未 prepared 就自动换下一条，全部失败才提示。
     */
    private void prepareCandidate(final boolean autoPlay) {
        if (candidateIndex >= candidateUrls.size()) {
            handlePlaybackFailure(0, 0, null);
            return;
        }
        final String url = candidateUrls.get(candidateIndex);
        releasePlayer();
        prepared = false;
        loading = true;
        updateProgress();
        updateControls();
        try {
            IjkBackend.loadLibraries();
            IjkMediaPlayer mp = IjkBackend.createPlayer();
            player = mp; // own it before options or setDataSource can throw
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "vn", 1);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_frame", 48);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", 48);
            // Start only after the saved software gain has reached the prepared output.
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 0);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering", 0);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "fflags", "fastseek");
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "probesize", 65536);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzeduration", 200000);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "timeout", 4000000);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "rw_timeout", 4000000);
            // ijk 的 headers 字典不一定覆盖到协议层，UA/Referer 额外写进 format 选项
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "user_agent", NetWorkUtil.USER_AGENT_WEB);
            mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "referer", "https://www.bilibili.com/");
            // 通过 127.0.0.1 回环代理播放：IJK 的 wolfSSL 对部分音频 CDN 会握手失败
            // （WolfSSL error -232 → onError(-10000,0)）；代理用项目 OkHttp 回源并透传 Range。
            audioStreamProxy = openMediaProxy(url);
            mp.setDataSource(audioStreamProxy.url());

            final IjkMediaPlayer thisPlayer = mp;
            mp.setOnPreparedListener(mediaPlayer -> {
                if (mediaPlayer != thisPlayer || player != thisPlayer) return;
                if (isDestroyed() || isFinishing()) return;
                cancelStartupWatchdog();
                prepared = true;
                loading = false;
                // A new track / backup route gets a new native player. Also honor an
                // in-progress touch drag before its preference is committed on release.
                float gain = fineGainDialog != null && fineGainDialog.isShowing()
                        ? editingGain : VolumeGainPanel.currentGain();
                applyPlaybackGain(thisPlayer, gain);
                if (player != thisPlayer) return;
                try {
                    long duration = mediaPlayer.getDuration();
                    seekBar.setMax((int) Math.max(1, duration));
                    if (durationText != null) durationText.setText(formatTime(duration));
                } catch (Exception ignored) {
                }
                if (autoPlay) {
                    try {
                        mediaPlayer.start();
                    } catch (Exception ignored) {
                    }
                }
                updateControls();
                handler.removeCallbacks(ticker);
                handler.post(ticker);
            });
            mp.setOnCompletionListener(mediaPlayer -> {
                if (mediaPlayer != thisPlayer || player != thisPlayer) return;
                //单曲循环：重新从头播同一首
                if (playMode == 1) {
                    try {
                        mediaPlayer.seekTo(0);
                        mediaPlayer.start();
                    } catch (Exception ignored) {
                    }
                    updateControls();
                    return;
                }
                updateControls();
                if (queue.size() > 1) {
                    AudioSong next = queue.move(1);
                    if (next != null) playSid(next.sid, true);
                } else {
                    try {
                        mediaPlayer.seekTo(0);
                    } catch (Exception ignored) {
                    }
                    seekBar.setProgress(0);
                    if (roundMode) {
                        RoundPlayerUi.showHint(crownHint, "播放完毕");
                    } else {
                        if (positionText != null) positionText.setText("00:00");
                        lyricText.setText("播放完毕");
                    }
                }
            });
            mp.setOnErrorListener((mediaPlayer, what, extra) -> {
                if (mediaPlayer != thisPlayer || player != thisPlayer) return true;
                cancelStartupWatchdog();
                if (roundMode) {
                    RoundPlayerUi.showHint(crownHint, "当前线路失败，切换中…");
                }
                //切到下一条候选：放到下一帧执行，避免在 ijk 回调栈里同步 release
                handler.post(() -> {
                    if (mediaPlayer != thisPlayer || player != thisPlayer) return;
                    if (candidateIndex + 1 < candidateUrls.size()) {
                        candidateIndex++;
                        prepareCandidate(autoPlay);
                    } else {
                        handlePlaybackFailure(what, extra, null);
                    }
                });
                return true;
            });
            mp.prepareAsync();
            cancelStartupWatchdog();
            final Runnable watchdog = () -> {
                if (player != thisPlayer || prepared || isDestroyed() || isFinishing()) return;
                if (startupWatchdog == null) return;
                startupWatchdog = null;
                if (candidateIndex + 1 < candidateUrls.size()) {
                    if (roundMode) {
                        RoundPlayerUi.showHint(crownHint, "当前线路超时，切换中…");
                    }
                    candidateIndex++;
                    prepareCandidate(autoPlay);
                } else {
                    handlePlaybackFailure(-10000, 0, "加载超时");
                }
            };
            startupWatchdog = watchdog;
            handler.postDelayed(watchdog, STARTUP_WATCHDOG_MS);
        } catch (Exception | OutOfMemoryError e) {
            if (!(e instanceof OutOfMemoryError) && candidateIndex + 1 < candidateUrls.size()) {
                candidateIndex++;
                prepareCandidate(autoPlay);
            } else {
                handlePlaybackFailure(0, 0, e.getMessage() == null ? "无法打开音频流" : e.getMessage());
            }
        }
    }

    private void handlePlaybackFailure(int what, int extra, String message) {
        cancelStartupWatchdog();
        releasePlayer();
        loading = false;
        prepared = false;
        updateControls();
        if (roundMode) {
            RoundPlayerUi.showHint(crownHint, "播放失败");
        } else {
            lyricText.setText("播放失败");
        }
        if (message != null) MsgUtil.showMsg("播放失败：" + message);
        else MsgUtil.showMsg("播放失败（" + what + "/" + extra + "）");
    }

    private void cancelStartupWatchdog() {
        if (startupWatchdog != null) {
            handler.removeCallbacks(startupWatchdog);
            startupWatchdog = null;
        }
    }

    private void togglePlay() {
        if (loading) return;
        if (!prepared || player == null) {
            AudioSong current = queue.current();
            if (current != null) playSid(current.sid, true);
            return;
        }
        try {
            if (player.isPlaying()) {
                player.pause();
                //ijk 的 pause 是异步下发的，立即查 isPlaying 可能还是 true；先按用户意图改图标，
                //短暂屏蔽轮询回写，之后由 ticker 的 syncPlayState 与真实状态对齐
                playPollHoldUntil = SystemClock.uptimeMillis() + 800L;
                applyPlayState(false);
            } else {
                player.start();
                handler.removeCallbacks(ticker);
                handler.post(ticker);
                playPollHoldUntil = SystemClock.uptimeMillis() + 800L;
                applyPlayState(true);
            }
        } catch (Exception ignored) {
            updateControls();
        }
    }

    /**
     * 只负责把播放/暂停状态同步到按钮图标与常亮标记：
     * 稳态下 playing=真实 isPlaying()；刚点按/外部暂停时用于立即给出正确图标。
     */
    private void applyPlayState(boolean playing) {
        lastPlayingState = playing;
        if (roundMode) {
            if (btnPlayImage != null) {
                btnPlayImage.setImageResource(playing ? R.drawable.icon_round_pause : R.drawable.icon_round_play);
            }
        } else if (btnPlayText != null) {
            btnPlayText.setText(playing ? "暂停" : "播放");
        }
        try {
            if (playing) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        } catch (Exception ignored) {
        }
    }

    /** ticker 轮询：外部暂停/恢复、播放结束或缓冲状态变化时，把图标同步成真实状态 */
    private void syncPlayState() {
        if (loading || !prepared || player == null) return;
        if (SystemClock.uptimeMillis() < playPollHoldUntil) return;
        boolean playing;
        try {
            playing = player.isPlaying();
        } catch (Exception ignored) {
            return;
        }
        if (lastPlayingState != null && lastPlayingState == playing) return;
        updateControls();
    }

    private void moveBy(int delta) {
        if (loading) return;
        if (queue.size() <= 1) {
            if (prepared && player != null) {
                try {
                    player.seekTo(0);
                    if (!player.isPlaying()) player.start();
                } catch (Exception ignored) {
                }
                updateControls();
            }
            return;
        }
        AudioSong target = queue.move(delta);
        if (target != null) playSid(target.sid, true);
    }

    private void updateProgress() {
        if (!prepared || player == null) return;
        try {
            int pos = (int) Math.max(0, player.getCurrentPosition());
            lastPosMs = pos;
            if (roundMode) {
                if (!dragging) seekBar.setProgress(pos);
                if (roundPage == 1) renderRoundLyric(false);
                return;
            }
            if (!dragging) {
                seekBar.setProgress(pos);
                if (positionText != null) positionText.setText(formatTime(pos));
                if (!lyricLines.isEmpty()) lyricText.setText(LrcParser.lineAt(lyricLines, pos));
            }
        } catch (Exception ignored) {
        }
    }

    private void updateControls() {
        if (btnPlayText == null && btnPlayImage == null) return;
        if (loading) {
            lastPlayingState = null;
            if (roundMode) {
                if (btnPlayImage != null) {
                    btnPlayImage.setImageResource(R.drawable.icon_round_play);
                    btnPlayImage.setEnabled(false);
                }
            } else if (btnPlayText != null) {
                btnPlayText.setText("加载中");
                btnPlayText.setEnabled(false);
            }
            if (btnPrev != null) btnPrev.setEnabled(false);
            if (btnNext != null) btnNext.setEnabled(false);
            return;
        }
        if (roundMode) {
            if (btnPlayImage != null) btnPlayImage.setEnabled(true);
        } else if (btnPlayText != null) {
            btnPlayText.setEnabled(true);
        }
        if (btnPrev != null) btnPrev.setEnabled(true);
        if (btnNext != null) btnNext.setEnabled(true);
        boolean playing = false;
        if (prepared && player != null) {
            try {
                playing = player.isPlaying();
            } catch (Exception ignored) {
            }
        }
        if (roundMode && btnPlayMode != null) {
            btnPlayMode.setImageResource(playMode == 1 ? R.drawable.icon_loop_one : R.drawable.icon_loop);
        }
        applyPlayState(prepared && playing);
    }

    // ------------------------------------------------------------------ 圆屏歌词渲染（7 行）

    private int currentLyricIndex(int posMs) {
        if (lyricLines == null || lyricLines.isEmpty()) return -1;
        int idx = LrcParser.findLine(lyricLines, posMs);
        return idx < 0 ? 0 : idx;
    }

    /**
     * 圆屏歌词：一次显示 7 行（中心行 ±3），中间 3 行正常字号，外侧逐级变小变淡；
     * 中心行 = 当前播放句 + 手动滚动偏移（表冠滚动歌词）；自动跟随期间偏移为 0。
     */
    private void renderRoundLyric(boolean force) {
        if (!roundMode || lyricText == null) return;
        if (lyricLines == null || lyricLines.isEmpty()) {
            String msg = roundLyricLoading ? "歌词加载中…" : "暂无歌词";
            roundLyricCenter = -1;
            hideRoundLyricOld();
            if (force || !msg.equals(roundLyricKey)) {
                roundLyricKey = msg;
                lyricText.animate().cancel();
                lyricText.setTranslationY(0f);
                lyricText.setAlpha(1f);
                lyricText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                lyricText.setTextColor(ThemeManager.getOnSurfaceVariant());
                lyricText.setText(msg);
            }
            return;
        }
        long now = SystemClock.uptimeMillis();
        int cur = currentLyricIndex(lyricFocus.position(lastPosMs, now));
        int size = lyricLines.size();
        int center = lyricFocus.center(cur, size, now);
        String key = center + "/" + size + "/" + lyricLines.get(center).text;
        if (!force && key.equals(roundLyricKey)) return;
        roundLyricKey = key;
        int previousCenter = roundLyricCenter;
        roundLyricCenter = center;

        int primary = ThemeManager.getPrimary();
        int onSurface = ThemeManager.getOnSurface();
        int onSurfaceVariant = ThemeManager.getOnSurfaceVariant();
        float density = getResources().getDisplayMetrics().density > 0
                ? getResources().getDisplayMetrics().density : 1f;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int half = LYRIC_VISIBLE_ROWS / 2;
        int from = Math.max(0, center - half);
        int to = Math.min(size - 1, center + half);
        for (int i = from; i <= to; i++) {
            if (i > from) sb.append('\n');
            int d = Math.abs(i - center);
            float sizeSp = d <= 1 ? 15f : (d == 2 ? 12.5f : 10.5f);
            int color = d == 0 ? primary
                    : (d == 1 ? onSurface : (d == 2 ? onSurfaceVariant
                    : ((onSurfaceVariant & 0x00FFFFFF) | 0xB0000000)));
            int start = sb.length();
            sb.append(lyricLines.get(i).text);
            int end = sb.length();
            if (end > start) {
                sb.setSpan(new AbsoluteSizeSpan(Math.round(sizeSp * density)), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (d == 0) sb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        int delta = previousCenter < 0 ? 0 : center - previousCenter;
        boolean animateOld = previousCenter >= 0 && delta != 0 && lyricTextOld != null;
        if (animateOld) {
            lyricTextOld.animate().cancel();
            lyricTextOld.setText(lyricText.getText());
            lyricTextOld.setTextSize(TypedValue.COMPLEX_UNIT_PX, lyricText.getTextSize());
            lyricTextOld.setTextColor(lyricText.getCurrentTextColor());
            lyricTextOld.setVisibility(View.VISIBLE);
            lyricTextOld.setTranslationY(0f);
            lyricTextOld.setAlpha(1f);
        } else {
            hideRoundLyricOld();
        }
        lyricText.setTextColor(onSurfaceVariant);
        lyricText.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.round(15f * density));
        lyricText.setText(sb);
        RoundPlayerUi.animateLyricSwap(lyricText, animateOld ? lyricTextOld : null, delta);
    }

    /** 立即收起歌词过渡旧层（切歌、加载中、无歌词时调用） */
    private void hideRoundLyricOld() {
        if (lyricTextOld == null) return;
        lyricTextOld.animate().cancel();
        lyricTextOld.setVisibility(View.GONE);
        lyricTextOld.setTranslationY(0f);
        lyricTextOld.setAlpha(1f);
    }

    /** Transport factory after the API has selected the signed CDN. */
    protected DashPlaybackProxy openMediaProxy(String url) throws java.io.IOException {
        return DashPlaybackProxy.singleFileStartupRetry(url);
    }

    private void releasePlayer() {
        cancelStartupWatchdog();
        handler.removeCallbacks(ticker);
        if (audioStreamProxy != null) {
            try {
                audioStreamProxy.close();
            } catch (Throwable ignored) {
            }
            audioStreamProxy = null;
        }
        IjkMediaPlayer mp = player;
        player = null;
        prepared = false;
        if (mp == null) return;
        try {
            mp.setOnPreparedListener(null);
            mp.setOnCompletionListener(null);
            mp.setOnErrorListener(null);
        } catch (Exception ignored) {
        }
        com.RobinNotBad.BiliClient.service.AudioPlayerService.retireNativePlayer(mp);
    }

    private static String formatTime(long ms) {
        if (ms < 0) ms = 0;
        long totalSec = ms / 1000L;
        long min = totalSec / 60L;
        long sec = totalSec % 60L;
        return String.format(Locale.US, "%02d:%02d", min, sec);
    }

    @Override
    protected void onResume() {
        super.onResume();
        roundResumed = true;
        if (roundMode) applyRoundTheme();
    }

    @Override
    public void onBackPressed() {
        if (roundMode && roundPage == 2) {
            setRoundPage(0);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (fineGainDialog != null) fineGainDialog.dismiss();
        loadGeneration++;
        handler.removeCallbacks(ticker);
        if (volumeOverlay != null) volumeOverlay.dismissNow();
        releasePlayer();
        super.onDestroy();
    }
}

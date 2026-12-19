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
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.LyricProvider;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PressFeedback;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;
import com.RobinNotBad.BiliClient.util.VolumeKeyHelper;
import com.RobinNotBad.BiliClient.util.audio.AudioEffectPrefs;
import com.RobinNotBad.BiliClient.util.audio.AudioEqPreset;
import com.RobinNotBad.BiliClient.util.audio.AudioLoudnessPolicy;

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
    private AudioManager audioManager;
    /** 音量键：短按系统音量 ±1 档 + 提示，按住 600ms 弹无极调音（用户反馈 2026-11-07） */
    private VolumeKeyHelper volumeKeyHelper;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean dragging = false;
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

    //封面播放态：轻微呼吸（scale 1.0↔1.02），暂停即停；不引入旋转/位移
    private View coverCard;
    private ObjectAnimator coverBreathe;
    private boolean coverBreatheRunning = false;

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
    private TextView lyricLine;
    private LyricProvider.Lyrics lyrics;
    //单曲身份：在线条目是 cid，本地缓存条目是 media 路径（缓存条目通常没有 cid）
    private String lyricKey = "";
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
        if (compactCache) {
            int maxHeight = CacheAudioControls.heightCap(heightPx, density);
            sideBtn = Math.min(sideBtn, maxHeight);
            playBtn = Math.min(playBtn, maxHeight);
        }
        applySize(findViewById(R.id.btnPrev), sideBtn, sideBtn);
        applySize(findViewById(R.id.btnNext), sideBtn, sideBtn);
        applyPlayButtonSize(playBtn, gap);
        if (compactCache) {
            View row = findViewById(R.id.controls);
            if (row != null && row.getParent() instanceof android.widget.LinearLayout) {
                android.widget.LinearLayout column = (android.widget.LinearLayout) row.getParent();
                if (column.indexOfChild(row) > 0) {
                    column.removeView(row);
                    column.addView(row, 0);
                }
            }
        }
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
        setContentView(R.layout.activity_audio_player);

        cover = findViewById(R.id.cover);
        coverCard = findViewById(R.id.coverCard);
        title = findViewById(R.id.title);
        upName = findViewById(R.id.upName);
        tvPosition = findViewById(R.id.tvPosition);
        tvDuration = findViewById(R.id.tvDuration);
        tvQueueInfo = findViewById(R.id.tvQueueInfo);
        lyricLine = findViewById(R.id.lyricLine);
        seekBar = findViewById(R.id.seekBar);
        btnPlay = findViewById(R.id.btnPlay);
        applyResponsiveLayout();

        //进度条强调色跟随主题：colorControlActivated 是主题属性，自定义主题下 XML 默认色换不了。
        //progressTintList 是 API 21+ 接口，以下保持系统默认渲染
        if (android.os.Build.VERSION.SDK_INT >= 21) {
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
        findViewById(R.id.btnPrev).setOnClickListener(v -> AudioPlayerService.previous(this));
        findViewById(R.id.btnNext).setOnClickListener(v -> AudioPlayerService.next(this));
        btnPlay.setOnClickListener(v -> AudioPlayerService.toggle(this));

        //系统音量（1.3.2 反馈：听歌时要能调音量）：手表/点读笔没有音量键，给一条应用内音量条
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        volumeBar = findViewById(R.id.volumeBar);
        if (audioManager != null && volumeBar != null) {
            //进页面读一次系统音量：AudioService 已经挂掉/正在重启时这几个调用会抛
            //DeadSystemException 或 Parcel 读取 NPE（线上 M9U 8.1、PRO 6 7.1.1 各 1 条），
            //读不到就先让滑条保持布局里的默认值，不影响播放
            try {
                volumeBar.setMax(audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                volumeBar.setProgress(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC));
            } catch (Throwable t) {
                Logu.e("audio", "读取系统音量失败: " + t);
            }
            volumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser || audioManager == null) return;
                    try {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                    } catch (Throwable t) {
                        Logu.e("audio", "设置系统音量失败: " + t);
                    }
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
                VolumeGainPanel.show(AudioPlayerActivity.this,
                        gain -> AudioPlayerService.setGain(AudioPlayerActivity.this, gain));
                return true;
            });
        }
        if (volUp != null) {
            volUp.setOnClickListener(v -> stepSystemVolumeUi(1));
            volUp.setOnLongClickListener(v -> {
                VolumeGainPanel.show(AudioPlayerActivity.this,
                        gain -> AudioPlayerService.setGain(AudioPlayerActivity.this, gain));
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
                VolumeGainPanel.show(AudioPlayerActivity.this,
                        gain -> AudioPlayerService.setGain(AudioPlayerActivity.this, gain));
            }
        });

        //播放模式（1.3.2 反馈）：点击在 列表循环→单曲循环→随机 间轮换，立即存档并生效
        btnPlayMode = findViewById(R.id.btnPlayMode);
        if (btnPlayMode != null) {
            btnPlayMode.setOnClickListener(v -> {
                int mode = (AudioQueue.get().getPlayMode() + 1) % 3;
                AudioQueue.get().setPlayMode(mode);
                SharedPreferencesUtil.putInt(AudioQueue.KEY_AUDIO_PLAY_MODE, mode);
                btnPlayMode.setText(AudioQueue.playModeName(mode));
                MsgUtil.showMsg(AudioQueue.playModeName(mode));
            });
            btnPlayMode.setText(AudioQueue.playModeName(AudioQueue.get().getPlayMode()));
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
                exportCurrentMp3();
                return true;
            });
        }

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) tvPosition.setText(formatTime(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                AudioPlayerService.seekTo(AudioPlayerActivity.this, bar.getProgress());
            }
        });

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
        handler.post(this::refreshUi);
    }

    private void refreshUi() {
        if (isFinishing() || isDestroyed()) return;
        //只在服务彻底不存在时退出；解析阶段（isRunning 但未 prepared）继续显示加载态
        if (!AudioPlayerService.isRunning()) {
            finish();
            return;
        }
        VideoCard item = AudioQueue.get().current();
        if (item == null) {
            finish();
            return;
        }

        title.setText(item.title);
        upName.setText(item.upName != null ? item.upName : "");
        if (item.cover != null && !item.cover.equals(lastCover)) {
            lastCover = item.cover;
            GlideUtil.requestCover(cover, item.cover, R.mipmap.placeholder);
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
        btnPlay.setImageResource(AudioPlayerService.isPlaying()
                ? R.drawable.btn_player_pause : R.drawable.btn_player_play);
        if (lockScreenActive && lockTitle != null) lockTitle.setText(item.title);
        updateCoverPlayingState(AudioPlayerService.isPlaying());
        //定时关闭的剩余时间：refreshUi 每秒跑一次，倒计时靠这里刷新
        //（漏了这一步会导致设了定时后按钮仍显示「定时关闭」，看起来像没生效）
        updateSleepTimerText();
        if (audioManager != null && volumeBar != null && !volumeBar.isPressed())
            syncVolumeUi();

        String folder = AudioQueue.get().getFolderName();
        String info = AudioQueue.get().positionText()
                + (folder == null || folder.isEmpty() ? "" : " · " + folder);
        if (AudioPlayerService.isResolving()) {
            boolean cached = item.localPath != null && !item.localPath.isEmpty();
            info = (cached ? "正在加载缓存音频…  " : "正在解析音源…  ") + info;
        }
        tvQueueInfo.setText(info);

        ensureLyrics(item);
        updateLyric(position);
        updateSleepTimerText();
    }

    /**
     * 导出当前曲为 mp3（仅本地缓存条目有 audio.m4a）。
     *
     * <p>在线播放的条目没有本地文件，直接提示而不去先下载——导出是「把缓存转成通用格式」，
     * 不是第二个下载入口。
     */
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
        //本地缓存条目没有 cid：只要带 media 路径，就能读同目录的 lyrics.json（离线可用）
        if (item.cid <= 0 && !LyricProvider.hasLocalPath(item)) return;
        final String key = LyricProvider.keyOf(item);
        if (key.equals(lyricKey)) return;

        //本地歌词/网络缓存命中就不进「加载中」：切歌时歌词直接出现，不闪提示
        LyricProvider.Lyrics cached = LyricProvider.readCache(this, item);
        if (cached != null && !cached.isEmpty()) {
            lyricWaitTicks = 0;
            lyricKey = key;
            applyLyrics(cached);
            return;
        }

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
        showLyricLoading();

        final VideoCard target = item;
        new Thread(() -> {
            LyricProvider.Lyrics loaded = LyricProvider.load(this, target, duration);
            handler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!key.equals(lyricKey)) return;
                applyLyrics(loaded);
            });
        }).start();
    }

    /** 加载中：淡入一行灰字，避免歌词区突然出现/一片空白 */
    private void showLyricLoading() {
        if (lyricLine == null) return;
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
        lastLyricIndex = -1;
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
    }

    /** 显示「上一行 / 当前行（高亮）/ 下一行」，当前行不变时不重复 setText */
    private void updateLyric(int positionMs) {
        if (lyricLine == null || lyrics == null || lyrics.isEmpty()) return;
        List<LyricProvider.Line> lines = lyrics.lines;
        int index = findLyricLine(lines, positionMs);
        //还没到第一行就显示第一行：整块消失会让歌词区忽隐忽现
        if (index < 0) index = 0;
        if (index == lastLyricIndex) return;
        lastLyricIndex = index;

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
        SpannableString span = new SpannableString(sb.toString());
        if (highlightStart >= 0) {
            span.setSpan(new ForegroundColorSpan(ThemeManager.getPrimary()),
                    highlightStart, highlightEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new StyleSpan(android.graphics.Typeface.BOLD),
                    highlightStart, highlightEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        lyricLine.setText(span);
        lyricLine.setVisibility(View.VISIBLE);
        //换行时从下方轻微滑入：每行都硬切会很生硬；动画必须短，
        //否则歌词密集（一句两秒）时会糊成一片，反而看不清
        lyricLine.setTranslationY(dpToPx(6));
        lyricLine.animate().translationY(0f).setDuration(DesignTokens.duration(160)).start();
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

    /** 界面上的音量键：调一档系统音量，滑条与百分比跟着同步 */
    private void stepSystemVolumeUi(int dir) {
        int percent = VolumeKeyHelper.stepSystemVolume(this, dir);
        if (percent < 0) return;
        syncVolumeUi();
        MsgUtil.showMsg("音量：" + percent + "%");
    }

    /**
     * 把系统音量同步到滑条与按钮之间的百分比文字（硬件音量键改动也会跟到）。
     *
     * <p>本方法被 {@code refreshUi()} 每秒调用一次，而 AudioService 一旦挂掉或正在重启，
     * {@link AudioManager#getStreamVolume} 会抛 {@code DeadSystemException}（包成 RuntimeException）
     * 或 Parcel 读取的 NPE——线上 M9U 8.1 / PRO 6 7.1.1 各 1 条。这类异常每轮都会复现，
     * 不接住就是"打开听歌页每秒崩一次"。读不到就跳过这一轮，界面保持上一次的值。
     */
    private void syncVolumeUi() {
        if (audioManager == null) return;
        int max;
        int now;
        try {
            max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            now = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        } catch (Throwable t) {
            Logu.w("audio", "同步系统音量失败，本轮跳过: " + t);
            return;
        }
        if (volumeBar != null) volumeBar.setProgress(now);
        if (volPercent != null)
            volPercent.setText((max > 0 ? Math.round(now * 100f / max) : 0) + "%");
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
        //锁屏期间不需要封面呼吸，停掉并可省一点绘制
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

    /** 封面播放态：轻微呼吸（1.0↔1.02），关闭界面动画时完全静止 */
    private void updateCoverPlayingState(boolean playing) {
        if (coverCard == null) return;
        boolean shouldBreathe = playing && !lockScreenActive
                && !isFinishing() && !isDestroyed()
                && DesignTokens.duration(1800) > 0;
        if (!shouldBreathe) {
            if (coverBreathe != null && coverBreatheRunning) coverBreathe.cancel();
            coverBreatheRunning = false;
            coverCard.setScaleX(1f);
            coverCard.setScaleY(1f);
            return;
        }
        if (coverBreatheRunning) return;
        if (coverBreathe == null) {
            PropertyValuesHolder sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.02f);
            PropertyValuesHolder sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.02f);
            coverBreathe = ObjectAnimator.ofPropertyValuesHolder(coverCard, sx, sy);
            coverBreathe.setDuration(DesignTokens.duration(1800));
            coverBreathe.setRepeatCount(ValueAnimator.INFINITE);
            coverBreathe.setRepeatMode(ValueAnimator.REVERSE);
            coverBreathe.setInterpolator(new AccelerateDecelerateInterpolator());
        }
        coverBreathe.start();
        coverBreatheRunning = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateAudioEffectText();
    }

    @Override
    public void onBackPressed() {
        if (lockScreenActive) {
            exitLockScreen();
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
        if (coverBreathe != null && coverBreatheRunning) {
            coverBreathe.cancel();
            coverBreatheRunning = false;
            if (coverCard != null) {
                coverCard.setScaleX(1f);
                coverCard.setScaleY(1f);
            }
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (fastLoadTip != null) {
            fastLoadTip.dismiss();
            fastLoadTip = null;
        }
        handler.removeCallbacks(refreshRunnable);
        handler.removeCallbacks(lockDriftRunnable);
        if (volumeKeyHelper != null) volumeKeyHelper.cancel();
        if (lockScreenActive) {
            stopLockKeepAlive();
            restoreLockPadding();
        }
        if (coverBreathe != null) coverBreathe.cancel();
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

    private static String formatTime(int ms) {
        int totalSec = Math.max(ms, 0) / 1000;
        return String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60);
    }
}

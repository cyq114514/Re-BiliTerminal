package com.RobinNotBad.BiliClient.activity.base;

import static com.RobinNotBad.BiliClient.activity.dynamic.DynamicActivity.getRelayDynamicLauncher;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.Lifecycle;
import androidx.fragment.app.Fragment;
import androidx.viewpager.widget.ViewPager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.cast.CastRemoteActivity;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.cast.CastSession;
import com.RobinNotBad.BiliClient.adapter.viewpager.ViewPagerFragmentAdapter;
import com.RobinNotBad.BiliClient.event.SnackEvent;
import com.RobinNotBad.BiliClient.event.NetworkRestoredEvent;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.ui.theme.CardRippleGuard;
import com.RobinNotBad.BiliClient.ui.theme.AccentSurface;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.RobinNotBad.BiliClient.ui.widget.AmbientBackground;
import com.RobinNotBad.BiliClient.ui.widget.MarqueeTextView;
import com.RobinNotBad.BiliClient.ui.widget.QookieQuickPanelView;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomGridManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.ForegroundTicker;
import com.RobinNotBad.BiliClient.util.AsyncLayoutInflaterX;
import com.RobinNotBad.BiliClient.util.BackgroundManager;
import com.RobinNotBad.BiliClient.util.CrashReportUtil;
import com.RobinNotBad.BiliClient.util.CrashTrace;
import com.RobinNotBad.BiliClient.util.KeyActionBinder;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.QookieQuickActions;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TitleNavigationPolicy;
import com.RobinNotBad.BiliClient.util.ResumePageUtil;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.RoundPlayerUi;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.ToolsUtil;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;


public class BaseActivity extends AppCompatActivity {
    public int window_width, window_height;
    public Context old_context;
    public final ActivityResultLauncher<Intent> relayDynamicLauncher = getRelayDynamicLauncher(this);
    public boolean force_single_column = false;

    /** 当前屏幕形态快照（见 {@link ScreenProfile}）：全类唯一形态数据源，onCreate 算一次 */
    protected ScreenProfile.Profile screenProfile;
    /** 是否按原版圆屏模式摆顶栏：沿用开关即生效，不再要求设备必须是圆屏 */
    private boolean roundUi;
    private int appliedPaddingH = -1;
    private int appliedPaddingV = -1;
    private boolean appliedPaddingExempt;

    /**
     * 测37：时间与标题置于所在容器的最顶层。
     * qookie 私信等页把 R.id.top 放在列表之后、音频/投屏胶囊挂在 DecorView 上层，
     * 某些层级顺序下时间/标题仍可能被内容或胶囊压住。这里把时钟与标题 bringToFront
     * 并抬升 elevation/translationZ，确保它们始终是顶栏内最靠上的图层。
     */
    private static final float TOP_TEXT_Z_DP = 4f;
    static float topTextElevationDp() { return TOP_TEXT_Z_DP; }
    private View topTextsRaisedOn;

    //顶部音频悬浮胶囊（音频服务活跃时显示，点击拉起全屏播放页）
    private View audioCapsule;
    private TextView audioCapsuleText;
    private ForegroundTicker audioCapsuleTicker;
    private boolean pageStarted;

    //顶部投屏悬浮胶囊（投屏会话活跃时显示，点击进入遥控器；可在设置里关闭）
    private View castCapsule;
    private TextView castCapsuleText;
    private Handler castCapsuleHandler;
    private Runnable castCapsuleRefresh;
    /** 胶囊默认垂直位置（顶栏底边下方），与音频胶囊叠加时在此基础上再下移 */
    private int castCapsuleBaseTop = -1;

    //测37：右缘左滑 qookie 快捷面板（替换旧 2×2 面板）。GestureDetector 只“旁听”，
    //不消费事件；面板本体展开时才 addView 到 DecorView 并接收触摸。
    private GestureDetector quickSwipeDetector;
    private QookieQuickPanelView quickPanel;
    //面板展开时「点空白/非面板区滑动/右滑」收起面板的手势旁听状态（不干扰页面原有滚动）
    // An outside DOWN stays here until we know the gesture belongs to the underlying list.
    private MotionEvent panelOutsideDown;
    private boolean swallowPanelGesture;
    private boolean panelForwardingScroll;
    private static final int QUICK_SENSITIVITY_DEFAULT = 70;
    static int quickSensitivityDefault() { return QUICK_SENSITIVITY_DEFAULT; }



    //调整应用内dpi的代码，其他Activity要继承于BaseActivity才能调大小
    @Override
    protected void attachBaseContext(Context newBase) {
        old_context = newBase;
        super.attachBaseContext(BiliTerminal.getFitDisplayContext(newBase));
    }

    //调整页面边距，参考了hankmi的方式
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        //关闭"新版美学设计"时，向当前主题追加 Classic 覆盖层恢复旧版卡片/按钮/激活色；
        //必须在 setContentView 之前，applyStyle 不会替换主题（Splash 等窗口背景得以保留）。
        //NoSwipe 全屏页（播放器/看图）不追加：与 ambientEnabled() 同一口径，
        //Classic 的 colorControlActivated 等属性会污染播放器自有视觉体系
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true) && !isNoSwipeThemedPage()) {
            getTheme().applyStyle(R.style.ThemeOverlay_BiliClient_Classic, true);
        }

        setRequestedOrientation(SharedPreferencesUtil.getBoolean("ui_landscape", false)
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

        super.onCreate(savedInstanceState);

        //冷启动页面栈恢复：可恢复页面在创建时入栈，销毁时出栈（见 ResumePageUtil），
        //进程被杀后由 Splash 按栈重建整个返回链，返回键才能逐级回退而不是直接退出。
        //token 是本实例的出栈凭证：同类页叠放时按凭证精确出栈，防止删错条目留幽灵页
        if (isRestorablePage() && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.RESUME_PAGE_ENABLE, false))
            resumeToken = ResumePageUtil.push(this);

        //尺寸统一走 ScreenProfile 的物理口径：与 ScreenProfile.current() 同源，
        //避免「根布局按物理尺寸内缩、列表按 resources 尺寸内缩」两套基准
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int[] physical = ScreenProfile.physicalScreenSizePx(this);
        int scrW = physical[0] > 0 ? physical[0] : metrics.widthPixels;
        int scrH = physical[1] > 0 ? physical[1] : metrics.heightPixels;

        //屏幕形态：全类只在这里判定一次（含 API 版本保护），后续一律读快照，不再各页各拍一个百分比。
        //roundUi（几何按圆处理）与 roundPref（特殊页按圆屏摆）是两个口径，具体含义见 ScreenProfile。
        screenProfile = ScreenProfile.of(scrW, scrH, metrics.density,
                ScreenProfile.isRoundScreen(this),
                ScreenProfile.parseMode(SharedPreferencesUtil.getString(
                        ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_AUTO)),
                SharedPreferencesUtil.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false));
        roundUi = screenProfile.specialPagesRound;

        refreshContentPadding();

        // 调整应用内密度：测33 qookie 主题豁免页跳过，避免自定义 density 破坏 qookie 图纸几何。
        // 注意 contentPaddingExempt() 此时依赖 isQookieStyledPage()，各 qookie 页的覆写只读 SP/字段，
        // 不依赖 onCreate 尚未完成的子页状态，故此处调用安全。
        int density;
        if (!contentPaddingExempt() && (density = SharedPreferencesUtil.getInt("density", -1)) >= 72) {
            setDensity(density);
        }

        installAmbient();

        //崩溃上报授权：挂在基类而不是引导页——引导页只有新用户会经过。
        //用 decorView.post 等到窗口真正可用再弹，避免在 onCreate 期间弹窗拿到失效的 window token；
        //CatchActivity（崩溃页）本身继承本类，必须在崩溃现场之外把这次询问挡掉
        if (!(this instanceof com.RobinNotBad.BiliClient.activity.CatchActivity)) {
            getWindow().getDecorView().post(() -> CrashReportUtil.askNoticeIfNeeded(this));
        }
    }

    //氛围背景：新版美学下在每个页面内容层之下铺一层装饰（黑底上的粉色氛围），
    //加到 DecorView 上而不是 content 上——setContentView 会清空 content 的子 View 但不会动 DecorView
    private AmbientBackground ambientBackground;
    //圆屏适配已经处理过的 pageName 视图：onStart 每次返回都会重调 setRound，用它判重
    private View roundAppliedOn;
    //时间居中：判重用的 timeText 视图 + 上次应用值。asyncInflate 页面会把 timeText 换成新视图，
    //视图变了或开关变了都要重设；否则跳过，避免每次 onStart 都触发 requestLayout。
    private View timeCenterAppliedOn;
    private Boolean timeCenterAppliedValue;

    /**
     * 主题判定的进程内缓存：{@code getActivityInfo} 是 binder IPC（低端机单次 0.3~2ms），
     * 而结果只跟 Activity 类有关。原来 onCreate 与每次 onStart 各查一次，返回页面时
     * 这笔 IPC 正好压在转场动画上。
     *
     * <p>缓存不需要失效：唯一会改主题的「新版美学设计」开关在设置里是"重启应用生效"。
     * 只缓存查询成功的结果——查询失败（如通过 activity-alias 启动时按别名查不到）
     * 不写入，避免一次失败把某个类永久判死。
     */
    private static final java.util.HashMap<String, Boolean> noSwipeThemeCache = new java.util.HashMap<>();

    //默认跟随"新版美学设计"总开关；播放器/图片查看器等 NoSwipe 全屏页通过主题判断排除，子类也可覆写关闭
    protected boolean ambientEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)
                && !isNoSwipeThemedPage();
    }

    /**
     * 当前页面是否挂 NoSwipe 系主题（播放器/看图等全屏页）。
     * 查询失败返回 false：Classic 覆盖层与氛围背景的排除口径都以"明确命中"为准，
     * 失败时维持各自原本的保守行为（覆盖层照加 / 氛围背景不装）。
     */
    /** qookie 主菜单（轮盘页）：用类名判断，避免基类依赖具体 Activity。 */
    protected boolean isMenuActivity() {
        return getClass().getName().endsWith(".MenuActivity");
    }

    private boolean isNoSwipeThemedPage() {
        String key = getClass().getName();
        Boolean cached = noSwipeThemeCache.get(key);
        if (cached != null) return cached;
        try {
            ActivityInfo info = getPackageManager().getActivityInfo(getComponentName(), 0);
            boolean noSwipe = info.theme == R.style.Theme_NoSwipe
                    || info.theme == R.style.Theme_NoSwipe_AppCompat;
            noSwipeThemeCache.put(key, noSwipe);
            return noSwipe;
        } catch (Throwable e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- 主题配色（强调色自定义）

    /**
     * 布局里的 {@code @color/bili_pink} 保持不动作为默认兜底，这里在内容就绪后统一换成用户主题色。
     * 默认主题下 {@link ThemeApplier#apply(View)} 首行即返回，等于没有这次调用。
     *
     * <p>只覆写 setContentView 而不是在几十个页面里各加一行：所有页面都走这三个入口，
     * 漏改的风险比重载一次更大。
     */
    @Override
    public void setContentView(int layoutResID) {
        super.setContentView(layoutResID);
        applyThemeColors();
        installAudioCapsule();
        installCastCapsule();
        applyScreenCenterFromRoot();
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        applyThemeColors();
        installAudioCapsule();
        installCastCapsule();
        applyScreenCenterFromRoot();
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        super.setContentView(view, params);
        applyThemeColors();
        installAudioCapsule();
        installCastCapsule();
        applyScreenCenterFromRoot();
    }

    /**
     * 屏幕正中滚动的「全页面统一接入」（测29）：此前类注释声称 BaseActivity 统一 apply，
     * 但实际没有任何调用点，导致只有三个 Refresh 基类与少数手动页面生效，其余页面无效。
     * 这里在 setContentView 后从内容根找主列表/滚动容器统一应用，覆盖所有 BaseActivity 页面；
     * {@link ScreenCenterScroll#apply} 幂等（tag 判重），与各页面已有的手动 apply 不冲突。
     */
    protected boolean applyScreenCenterInsets() { return true; }

    private void applyScreenCenterFromRoot() {
        if (!applyScreenCenterInsets() || !ScreenCenterScroll.enabled()) return;
        try {
            ScreenCenterScroll.applyFromRoot(findViewById(android.R.id.content));
        } catch (Throwable ignored) {
            //非 AppCompat 主题页 findViewById 可能抛，正中滚动是增强项，失败不影响页面可用
        }
    }

    /**
     * 顶部音频悬浮胶囊：挂在 DecorView 右上角、标题栏下方，音频服务活跃时显示。
     * 只作入口（点击拉起全屏播放页），不承载播放控制；播放器页/音频页/启动页不装。
     */
    private void installAudioCapsule() {
        if (audioCapsule != null) {
            //asyncInflate 场景：胶囊在加载占位布局时装上（无顶栏，停在原位），
            //真内容 setContentView 后必须重新定位，否则仍盖在标题上
            repositionAudioCapsule();
            return;
        }
        String cls = getClass().getSimpleName();
        //全屏视频/音频队列页也不装：胶囊会盖住短视频画面右上角与队列页顶栏（X-18）
        if ("AudioPlayerActivity".equals(cls) || "PlayerActivity".equals(cls)
                || "SplashActivity".equals(cls) || "ShortVideoPlayerActivity".equals(cls)
                || "AudioQueueActivity".equals(cls)) return;
        try {
            ViewGroup decor = (ViewGroup) getWindow().getDecorView();
            View capsule = LayoutInflater.from(this).inflate(R.layout.view_audio_capsule, decor, false);
            AccentSurface.bindCapsule(capsule, R.id.capsuleText, R.id.capsuleIcon);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            //水平居中：落在左侧标题与右侧时间之间；初始垂直位置在顶栏上方（4dp），
            //布局完成后由 repositionAudioCapsule 下移到顶栏底边之下
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.setMargins(0, (int) (4 * getResources().getDisplayMetrics().density + 0.5f), 0, 0);
            decor.addView(capsule, lp);
            audioCapsule = capsule;
            audioCapsuleText = capsule.findViewById(R.id.capsuleText);
            repositionAudioCapsule();
            //胶囊总宽上限 = 屏宽 38%：文字过长时省略，避免窄屏/大字号下被撑成一条横贯屏幕的横条，
            //把顶栏的标题和时钟挤掉（文本可用的宽度已扣掉 6dp×2 内边距 + 12dp 图标 + 4dp 间距）
            if (audioCapsuleText != null) {
                int reserved = (int) (28 * getResources().getDisplayMetrics().density + 0.5f);
                int maxText = (int) (getResources().getDisplayMetrics().widthPixels * 0.38f) - reserved;
                if (maxText > 0) audioCapsuleText.setMaxWidth(maxText);
            }
            capsule.setOnClickListener(v -> {
                if (AudioPlayerService.isRunning())
                    startActivity(new Intent(this, AudioPlayerActivity.class));
            });

            audioCapsuleTicker = new ForegroundTicker(1500, this::refreshAudioCapsule);
            refreshAudioCapsule();
            if (pageStarted) audioCapsuleTicker.start(false);
        } catch (Throwable t) {
            Logu.e("audio-capsule", "安装音频胶囊失败：" + t);
        }
    }

    /**
     * 把已挂上的音频胶囊下移到顶栏底边之下 2dp（适配审计 20261107 P2-5）：
     * 胶囊原来与顶栏同高，实色底会盖住跑马灯标题的滚动路径——音频播放期间
     * 全站带顶栏页面的标题中段被遮。页面没有顶栏（R.id.top 不存在）时维持原位。
     * 必须在 post 里做：调用时顶栏可能还没完成布局，拿不到真实高度。
     */
    private void repositionAudioCapsule() {
        if (audioCapsule == null) return;
        View capsule = audioCapsule;
        ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        float density = getResources().getDisplayMetrics().density;
        capsule.post(() -> {
            if (audioCapsule != capsule || isDestroyed()) return;
            View topBar = findViewById(R.id.top);
            if (topBar == null || topBar.getHeight() <= 0) return;
            int[] topLoc = new int[2];
            topBar.getLocationOnScreen(topLoc);
            int[] decorLoc = new int[2];
            decor.getLocationOnScreen(decorLoc);
            FrameLayout.LayoutParams capsuleLp = (FrameLayout.LayoutParams) capsule.getLayoutParams();
            capsuleLp.topMargin = topLoc[1] - decorLoc[1] + topBar.getHeight() + (int) (2 * density + 0.5f);
            capsule.setLayoutParams(capsuleLp);
        });
    }

    private void refreshAudioCapsule() {
        if (audioCapsule == null) return;
        try {
            boolean visible = AudioPlayerService.isRunning();
            int visibility = visible ? View.VISIBLE : View.GONE;
            if (audioCapsule.getVisibility() != visibility) audioCapsule.setVisibility(visibility);
            if (visible && audioCapsuleText != null) {
                String text = AudioQueue.get().positionText();
                if (AudioPlayerService.isResolving()) text = "…" + text;
                if (!TextUtils.equals(audioCapsuleText.getText(), text)) audioCapsuleText.setText(text);
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- 投屏胶囊

    /**
     * 顶部投屏悬浮胶囊：投屏会话活跃时显示，点击进入遥控器。
     *
     * <p>与音频胶囊用同一套挂载方式（DecorView + 1.5s 定时刷新），两者同时存在时上下叠放，
     * 不会互相遮挡。开关在「内置播放器设置 → 投屏状态胶囊」，关掉只影响胶囊，不影响投屏本身。
     */
    private void installCastCapsule() {
        if (castCapsule != null) {
            //asyncInflate 场景：真内容 setContentView 后要重新定位
            repositionCastCapsule();
            return;
        }
        String cls = getClass().getSimpleName();
        //遥控器页自身有完整控制；全屏页（播放器/音频/短视频/启动页）不挂，避免压住画面顶部
        if ("CastRemoteActivity".equals(cls) || "PlayerActivity".equals(cls)
                || "SplashActivity".equals(cls) || "AudioPlayerActivity".equals(cls)
                || "ShortVideoPlayerActivity".equals(cls) || "AudioQueueActivity".equals(cls)) return;
        try {
            ViewGroup decor = (ViewGroup) getWindow().getDecorView();
            View capsule = LayoutInflater.from(this).inflate(R.layout.view_cast_capsule, decor, false);
            AccentSurface.bindCapsule(capsule, R.id.castCapsuleText, R.id.castCapsuleIcon);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.setMargins(0, (int) (4 * getResources().getDisplayMetrics().density + 0.5f), 0, 0);
            decor.addView(capsule, lp);
            castCapsule = capsule;
            castCapsuleText = capsule.findViewById(R.id.castCapsuleText);
            repositionCastCapsule();
            capsule.setOnClickListener(v -> {
                if (CastSession.get().isCasting())
                    startActivity(new Intent(this, CastRemoteActivity.class));
            });

            castCapsuleHandler = new Handler(Looper.getMainLooper());
            castCapsuleRefresh = new Runnable() {
                @Override
                public void run() {
                    refreshCastCapsule();
                    if (castCapsuleHandler != null) castCapsuleHandler.postDelayed(this, 1500);
                }
            };
            if (pageStarted) castCapsuleHandler.post(castCapsuleRefresh);
        } catch (Throwable t) {
            Logu.e("cast-capsule", "安装投屏胶囊失败：" + t);
        }
    }

    private void repositionCastCapsule() {
        if (castCapsule == null) return;
        View capsule = castCapsule;
        ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        float density = getResources().getDisplayMetrics().density;
        capsule.post(() -> {
            if (castCapsule != capsule || isDestroyed()) return;
            int top = (int) (4 * density + 0.5f);
            View topBar = findViewById(R.id.top);
            if (topBar != null && topBar.getHeight() > 0) {
                int[] topLoc = new int[2];
                topBar.getLocationOnScreen(topLoc);
                int[] decorLoc = new int[2];
                decor.getLocationOnScreen(decorLoc);
                top = topLoc[1] - decorLoc[1] + topBar.getHeight() + (int) (2 * density + 0.5f);
            }
            castCapsuleBaseTop = top;
            applyCastCapsuleOffset();
        });
    }

    /** 音频胶囊也在时，投屏胶囊让到它下面，避免两个胶囊叠在一起 */
    private void applyCastCapsuleOffset() {
        if (castCapsule == null || castCapsuleBaseTop < 0) return;
        float density = getResources().getDisplayMetrics().density;
        int offset = 0;
        if (audioCapsule != null && audioCapsule.getVisibility() == View.VISIBLE)
            offset = (int) (40 * density + 0.5f);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) castCapsule.getLayoutParams();
        int target = castCapsuleBaseTop + offset;
        if (lp.topMargin != target) {
            lp.topMargin = target;
            castCapsule.setLayoutParams(lp);
        }
    }

    private void refreshCastCapsule() {
        if (castCapsule == null) return;
        try {
            boolean enabled = SharedPreferencesUtil.getBoolean("cast_capsule", true);
            boolean visible = enabled && CastSession.get().isCasting();
            castCapsule.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) {
                if (castCapsuleText != null) castCapsuleText.setText("投屏中");
                applyCastCapsuleOffset();
            }
        } catch (Throwable ignored) {
        }
    }

    private void applyThemeColors() {
        try {
            View content = findViewById(android.R.id.content);
            if (content != null) {
                ThemeApplier.apply(content);
                com.RobinNotBad.BiliClient.ui.theme.UiFontApplier.apply(content);
                //卡片/胶囊透明度：与主题色同一入口，默认 0 时 UiAlpha 直接返回
                UiAlpha.apply(content);
                UiAlpha.installOnLists(content);
                //低内存/手表上摘掉卡片涟漪：mask 位图按卡片尺寸分配，整屏高的卡片会 OOM
                CardRippleGuard.apply(content);
                CardRippleGuard.installOnLists(content);
            }
        } catch (Throwable t) {
            //换色失败只影响观感，绝不能连累页面启动
            Logu.e("theme", "应用主题色失败：" + t);
        }
    }

    /**
     * 安装氛围背景层（幂等：已在树上就复用，不重复 addView）。
     *
     * <p>onCreate 与 onStart 各调一次：装饰层一旦被系统摘掉（部分 ROM 在页面被覆盖期间
     * 会重建窗口装饰），只在 onCreate 装配就再也回不来——用户看到的就是"从别的页面返回后
     * 新版 UI 的背景没了、整页纯黑"。
     */
    private void installAmbient() {
        ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        //快路径：装饰层第 0 层已经是我们铺的层（氛围背景 / 自定义底图）→ 直接复用。
        //onStart 每次返回都会调本方法（用于"层被系统摘掉"的自愈），走快路径时
        //只做两次 getChildAt，不做 PackageManager IPC、不做文件探测。
        View first = decor.getChildCount() > 0 ? decor.getChildAt(0) : null;
        if (first instanceof AmbientBackground) {
            //字段必须指回它，否则 setAmbientBreathing 会作用在空引用上
            ambientBackground = (AmbientBackground) first;
            return;
        }
        if (BackgroundManager.isInstalledOn(decor)) {
            BackgroundManager.refreshFit(decor);
            return;
        }

        //慢路径：每页只在 onCreate（以及"层被摘掉"后的第一次 onStart）走一次
        //自定义背景底图优先：装上了就不再叠氛围层，
        //否则用户自己的图会被那层粉色氛围整体染色，等于白设
        if (BackgroundManager.install(this, decor)) return;
        if (!ambientEnabled()) return;
        //背景风格不随「圆屏适配」变化：圆屏适配只改布局，视觉沿用直屏那套粉色径向光晕
        ambientBackground = new AmbientBackground(this);
        decor.addView(ambientBackground, 0,
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Logu.d("背景诊断", getClassName() + " 新装氛围背景层");
    }

    protected void setAmbientBreathing(boolean breathing) {
        if (ambientBackground != null) ambientBackground.setBreathing(breathing);
    }

    /** 仅补首尾项滚到圆弧内所需的行程。滚动时仍可画满列表，不改变行宽和窗口大小。 */
    protected void allowRoundEdgeScroll(ViewGroup list) {
        if (list == null || screenProfile == null || !screenProfile.roundUi) return;
        int side = getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
        if (ScreenCenterScroll.applyRoundEdge(list, side)) return;
        int originalTop = list.getPaddingTop();
        int originalBottom = list.getPaddingBottom();
        list.setClipToPadding(false);
        list.addOnLayoutChangeListener((view, left, top, right, bottom, ol, ot, or, ob) -> {
            int[] location = new int[2];
            view.getLocationInWindow(location);
            int height = view.getHeight();
            int inset = RoundGeometry.verticalInsetForWidth(screenProfile.widthPx,
                    screenProfile.heightPx, Math.max(0, view.getWidth() - view.getPaddingLeft()
                            - view.getPaddingRight() - 2 * side));
            int start = Math.max(originalTop, inset - location[1]);
            int end = Math.max(originalBottom, location[1] + height + inset - screenProfile.heightPx);
            // 用户调大边距或窗口变矮时不能残留上次的滚动余量。
            if (start + end >= height) {
                start = originalTop;
                end = originalBottom;
            }
            if (view.getPaddingTop() != start || view.getPaddingBottom() != end) {
                view.setPadding(view.getPaddingLeft(), start, view.getPaddingRight(), end);
            }
        });
    }

    /** Fit an empty-state label without padding the containing list or changing its scroll area. */
    protected void fitRoundEmptyTip() {
        if (!screenProfile.roundUi) return;
        TextView tip = findViewById(R.id.emptyTip);
        if (tip == null || tip.getLayoutParams() == null) return;
        ViewGroup.LayoutParams params = tip.getLayoutParams();
        params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        tip.setLayoutParams(params);
        tip.setMaxWidth(Math.round(screenProfile.widthPx * 0.60f));
    }

    /**
     * 本页是否实际启用了 qookie 样式（测33）：由各 qookie 页覆写。
     * 默认 false——普通页永远不参与 qookie 主题豁免。
     */
    protected boolean isQookieStyledPage() {
        return false;
    }

    /**
     * 本页是否豁免「界面设置」（测33 统一为 qookie 主题全局自动豁免）：
     * qookie 主题全局开关开 + 本页实际启用 qookie 样式时，自动豁免
     * paddingH/V 边距与 density 密度（这两项会破坏 qookie 图纸几何）；
     * 主题色不在豁免范围，照常应用。旧的菜单/私信各自「边距豁免」开关已删除。
     */
    protected final boolean contentPaddingExempt() {
        return SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false)
                && isQookieStyledPage();
    }

    private void refreshContentPadding() {
        int horizontal = SharedPreferencesUtil.getInt("paddingH_percent", 0);
        int vertical = SharedPreferencesUtil.getInt("paddingV_percent", 0);
        boolean exempt = contentPaddingExempt();
        if (horizontal == appliedPaddingH && vertical == appliedPaddingV
                && exempt == appliedPaddingExempt) return;

        //豁免页面：忽略界面边距百分比，内容铺满（x/y 归零）
        if (exempt) { horizontal = 0; vertical = 0; }
        int x = screenProfile.widthPx * horizontal / 100;
        int y = screenProfile.heightPx * vertical / 100;
        window_width = screenProfile.widthPx - 2 * x;
        window_height = screenProfile.heightPx - 2 * y;
        // 首次零边距保留窗口原始布局，返回时允许把已有边距清零。
        if (appliedPaddingH != -1 || x != 0 || y != 0 || appliedPaddingExempt != exempt) {
            Logu.d("debug", "调整边距");
            applyContentPadding(x, y, x, y);
        }
        appliedPaddingH = exempt ? SharedPreferencesUtil.getInt("paddingH_percent", 0) : horizontal;
        appliedPaddingV = exempt ? SharedPreferencesUtil.getInt("paddingV_percent", 0) : vertical;
        appliedPaddingExempt = exempt;
        roundAppliedOn = null;
    }

    /**
     * 屏幕形态快照（圆屏判定/内容列宽/安全区的唯一数据源）。
     *
     * <p>子类与自绘控件要按形态摆布局时从这里取，<b>不要</b>再自己读
     * {@code player_ui_round} 或 {@code Configuration.isScreenRound()}——
     * 那正是改造前 13 处口径打架的来源。
     */
    public ScreenProfile.Profile getScreenProfile() {
        return screenProfile;
    }

    /**
     * 「界面边距」加到内容容器上，而不是 DecorView。
     *
     * <p>氛围背景层与自定义背景底图都是挂在 DecorView 上的装饰层，而 ViewGroup 的子 View
     * 一律排布在自己的 padding 之内——边距一旦加在 DecorView 上，装饰层就跟着被压进内容区，
     * 页面四周只剩窗口底色（黑），看上去就是"新版美学 UI 没铺满屏幕"：左右各露出边距宽的黑边，
     * 圆屏模式下内容区底边还会把左下那圈装饰圆硬切一刀（底部边距比顶部多 3%，切得最明显）。
     *
     * <p>把边距下沉到 {@code android.R.id.content}：内容依旧内缩，装饰层恢复整屏铺满。
     * 另：Snackbar 也改挂到内容容器上（见 {@link #onEvent(SnackEvent)}），否则它会跟着跑到
     * 贴屏底的位置，在圆屏设备上正好落进"下巴"。
     */
    private void applyContentPadding(int left, int top, int right, int bottom) {
        View content = null;
        try {
            //AppCompat 页面靠这一次 findViewById 把 subDecor 装好（后面的 setContentView 才有地方放）。
            //但主题不是 AppCompat 后代时它会抛 IllegalStateException（看图页那种 NoSwipe 页），
            //一个"界面边距"设置就能让整页启动即崩——这里必须兜住。
            content = findViewById(android.R.id.content);
        } catch (Throwable t) {
            Logu.e("padding", "取内容容器失败（主题可能不是 AppCompat）：" + t);
        }
        if (content == null) {
            try {
                //退化路径：不经主题代理，直接从窗口取内容容器。非 AppCompat 页面本来也就只有这一个。
                View decor = getWindow() != null ? getWindow().getDecorView() : null;
                if (decor != null) content = decor.findViewById(android.R.id.content);
            } catch (Throwable ignored) {
            }
        }
        if (content == null) {
            //理论上 super.onCreate 之后内容容器一定存在，兜底退回原来的做法
            getWindow().getDecorView().getRootView().setPadding(left, top, right, bottom);
            return;
        }
        content.setPadding(left, top, right, bottom);
    }

    @Override
    protected void onPause() {
        rotaryPixels.reset();
        quickPanelCrownSteps.reset();
        stopRotarySmoothing();
        //离开页面/切后台时停掉呼吸动画，不留空转的 ValueAnimator
        setAmbientBreathing(false);
        //测37：离开本页时收起快捷面板，返回时不会残留浮层
        dismissQuickPanel();
        super.onPause();
    }

    /**
     * 联动按键（1.4.5）：先给 {@link KeyActionBinder} 一次机会消费，命中就吃掉，
     * 不命中走默认分发（音量键、返回键等系统行为不受影响）。
     */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (event != null && KeyActionBinder.handle(this, event.getKeyCode(), event)) return true;
        return super.dispatchKeyEvent(event);
    }

    /**
     * 表冠滚动（重写版）：不再依赖焦点路由到 Rotary* 控件，而是在 Activity 层主动拦截，
     * 找到当前页面真正还能滚的容器即时跟手滚动，覆盖搜索框/开关抢焦点等所有页面。
     *
     * <p>播放器 / 看图页自己用表冠缩放画面（{@link #rotaryHandledByPage()}），这两页让它们
     * 自己处理，基类不重复滚动。其余页面统一走这里。
     */
    /** Subpixel carry belongs to one scope, target, direction and sensitivity. */
    private final RotaryScrollHelper.ScrollAccumulator rotaryPixels = new RotaryScrollHelper.ScrollAccumulator();

    /**
     * 逐帧平滑：真实表圈（尤其 Galaxy Watch Classic 这类物理分度表圈，一格一个整格事件）
     * 的整格像素分摊到多帧，避免像鼠标滚轮一样「一格一跳」；事件当帧先走一步保证跟手。
     */
    private final RotaryScrollHelper.ScrollSmoother rotarySmooth = new RotaryScrollHelper.ScrollSmoother();
    private boolean rotarySmoothPosted;
    private boolean rotarySmoothPageEdge;
    private final Runnable rotarySmoothFrame = new Runnable() {
        @Override
        public void run() {
            rotarySmoothPosted = false;
            View target = rotarySmooth.target() instanceof View ? (View) rotarySmooth.target() : null;
            if (target == null || !target.isAttachedToWindow()) {
                rotarySmooth.reset();
                return;
            }
            stepRotarySmooth(target);
            if (rotarySmooth.hasPending()) scheduleRotarySmoothFrame();
            else rotarySmooth.reset();
        }
    };

    /** 快捷面板表冠：复用离散步进（通用档灵敏度 + 鼠标式表冠爆发限速）。 */
    private final RoundPlayerUi.CrownSteps quickPanelCrownSteps = new RoundPlayerUi.CrownSteps();

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            rotaryPixels.reset();
            stopRotarySmoothing();
        }
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        boolean isRotary = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryScroll(ev);
        if (!isRotary) {
            rotaryPixels.reset();
            stopRotarySmoothing();
        }
        //表冠判定/轴常量均已编译期内联、API 19+ 安全：不再卡 API 26（老华为 Android Wear 2.0 等也能用）
        boolean sdkOk = true;
        boolean enabled = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryEnabled(this);
        boolean pageHandles = rotaryHandledByPage();

        //上游 #129（profile 表冠滚动）：分页容器可能保留可见状态的离屏子页。先锁定当前页
        //scope，避免焦点控件或整棵视图树搜索先把事件交给别的页；正在编辑时仍按系统方式分发。
        //无 scope 时回退到整棵视图树，作为下面 findScrollTarget 的搜索根。
        View root = rotaryScrollScope();
        if (root == null) {
            root = getWindow() != null ? getWindow().getDecorView().getRootView() : null;
        }
        // 切换了表冠作用域（例如详情页切到另一个子页）时，丢弃上一目标的平滑余量。
        if (rotarySmooth.scope() != null && rotarySmooth.scope() != root) stopRotarySmoothing();
        // Only inspect editor focus for crown events. Keep single-line input on Android's path.
        // TextView.isSingleLine() is not public before API 29; getMaxLines() is available on API 19.
        View focused = isRotary && root != null ? root.findFocus() : null;
        android.widget.EditText editor = focused instanceof android.widget.EditText
                ? (android.widget.EditText) focused : null;
        if (editor != null && editor.getMaxLines() == 1) {
            rotaryPixels.reset();
            stopRotarySmoothing();
            return super.dispatchGenericMotionEvent(ev);
        }

        //快捷面板展开时表冠优先沿弧滚动面板（与全局表冠开关一致：关闭表冠适配后不再响应）。
        //面板滚到头返回 false，事件继续走下面的页面滚动。
        //表冠步进复用 RoundPlayerUi.CrownSteps：按「通用」档灵敏度折算成整槽，
        //并对鼠标式表冠爆发限速；面板自身只消费折算后的槽位数。
        if (isRotary && sdkOk && enabled && isQuickPanelShowing()) {
            int axisPanel = RoundPlayerUi.takeCrownSteps(
                    quickPanelCrownSteps, ev, RoundPlayerUi.CrownTarget.LIST);
            if (axisPanel != 0 && quickPanel.onCrownScroll(axisPanel)) {
                rotaryPixels.reset();
                stopRotarySmoothing();
                return true;
            }
            // 面板滚到头（事件交还页面）时丢弃余量，避免反向旋转先消耗旧余量。
            if (axisPanel != 0) quickPanelCrownSteps.reset();
        }

        //普通页面独占消费表冠：只滚竖直目标，不再交给 super。
        //否则 super 默认分发会把 ACTION_SCROLL 同时分发给水平容器（如番剧页 tab 的
        //HorizontalScrollView、横向 RecyclerView），造成水平+竖直一起滚（用户反馈）。
        //播放器/看图页（pageHandles）必须走 super，让自身 onGenericMotionEvent 做画面缩放。
        //搜索根用上面锁定的 scope（有则只滚当前页，避免误滚离屏子页）。
        if (com.RobinNotBad.BiliClient.util.RotaryScrollHelper
                .shouldConsumeRotaryAlone(isRotary, sdkOk, enabled, pageHandles)) {
            float axis = RotaryScrollHelper.rotaryAxisValue(ev);
            if (axis == 0f) {
                rotaryPixels.reset();
                stopRotarySmoothing();
                return true;
            }
            // Select the real owner before rounding even a subpixel pulse. Fractional
            // movement from another scope or editor must never start list pagination.
            int direction = axis > 0f ? -1 : 1;
            View target = editor != null
                    ? RotaryScrollHelper.findEditorScrollTarget(root, editor, direction)
                    : RotaryScrollHelper.findScrollTarget(root, direction);
            // Only this normal page dispatch owns a pagination boundary. A consumed
            // quick-panel/editor event (or a different scrolling target) is not a list edge.
            boolean pageEdgeAllowed = editor == null && !isQuickPanelShowing();
            boolean atBoundary = target == null;
            if (atBoundary && pageEdgeAllowed) target = rotaryBoundaryTarget(root, direction);
            if (target == null) {
                rotaryPixels.reset();
                stopRotarySmoothing();
                return true;
            }
            // The final actual scroll owner (including a valid terminal target) determines
            // the tier. Only #260's page-owned, nonzero movement may advance pagination.
            RotaryScrollHelper.RotaryPage page = RotaryScrollHelper.pageOfScrollTarget(
                    target, currentRotaryPage(root));
            int percent = RotaryScrollHelper.sensitivityPercent(page);
            float delta = RotaryScrollHelper.rotaryDeltaPx(ev, this, percent / 100f);
            View scopeKey = editor != null ? editor : root;
            int dy = rotaryPixels.take(scopeKey, target, percent, delta);
            if (dy == 0) return true;
            if (!atBoundary) {
                if (RotaryScrollHelper.shouldFrameSmooth(ev)) {
                    // 真实表冠/表圈：逐帧平滑分摊（三星物理表圈每格一个整格事件，直接
                    // scrollBy 会像鼠标滚轮一样一跳一跳）；合成/注入事件仍一次性即时滚动。
                    startRotarySmooth(scopeKey, target, percent, dy, pageEdgeAllowed);
                } else {
                    RotaryScrollHelper.scrollBy(target, dy);
                    if (pageEdgeAllowed) onRotaryTargetScrolled(target, dy);
                }
            } else if (pageEdgeAllowed) {
                // 已经在列表边界：直接交给翻页钩子（不经过平滑，避免等一帧才翻页）。
                onRotaryTargetScrolled(target, dy);
            }
            return true;
        }

        // 非表冠事件、系统版本不支持、未开启表冠滚动或页面自行处理：走系统默认分发
        rotaryPixels.reset();
        stopRotarySmoothing();
        return super.dispatchGenericMotionEvent(ev);
    }

    /**
     * 开始/继续一次平滑滚动：同一 scope、target、灵敏度和方向的事件只累加到同一份
     * 待滚像素里，不会重启进度；动作在当帧立即走一步，其余由后续动画帧追赶。
     */
    private void startRotarySmooth(View scope, View target, int percent, int dy, boolean pageEdge) {
        if (scope == null || target == null || dy == 0) return;
        rotarySmoothPageEdge = pageEdge;
        rotarySmooth.add(scope, target, percent, dy);
        stepRotarySmooth(target);
        if (rotarySmooth.hasPending()) scheduleRotarySmoothFrame();
        else rotarySmooth.reset();
    }

    /** 应用当前一帧的平滑步长；目标到边界或不可滚动时清空余量。 */
    private void stepRotarySmooth(View target) {
        int direction = rotarySmooth.direction();
        if (target == null || direction == 0
                || !RotaryScrollHelper.canScrollForCrown(target, direction)) {
            rotarySmooth.reset();
            return;
        }
        int step = rotarySmooth.nextStep();
        if (step == 0) {
            rotarySmooth.reset();
            return;
        }
        RotaryScrollHelper.scrollBy(target, step);
        rotarySmooth.consume(step);
        if (rotarySmoothPageEdge) onRotaryTargetScrolled(target, step);
    }

    private void scheduleRotarySmoothFrame() {
        if (rotarySmoothPosted || getWindow() == null) return;
        View decor = getWindow().peekDecorView();
        if (decor == null) return;
        rotarySmoothPosted = true;
        decor.postOnAnimation(rotarySmoothFrame);
    }

    /** 取消未完成的表冠平滑滚动并丢弃余量（触摸、切页、收起面板、离开页面时调用）。 */
    private void stopRotarySmoothing() {
        rotarySmooth.reset();
        rotarySmoothPosted = false;
        if (getWindow() != null) {
            View decor = getWindow().peekDecorView();
            if (decor != null) decor.removeCallbacks(rotarySmoothFrame);
        }
    }

    /** Optional terminal scroll target, only after normal page routing found no movable target. */
    @Nullable
    protected View rotaryBoundaryTarget(@Nullable View root, int dy) {
        return null;
    }

    /** Observes one nonzero, page-owned crown movement (or its selected terminal target). */
    protected void onRotaryTargetScrolled(View target, int dy) {
    }

    /** Classify the selected scope, not another attached/resumed off-screen fragment. */
    private RotaryScrollHelper.RotaryPage currentRotaryPage(View selectedRoot) {
        for (Fragment f : getSupportFragmentManager().getFragments()) {
            if (f != null && selectedRoot != null && f.getView() == selectedRoot
                    && f.getClass().getName().endsWith(".reply.ReplyFragment")) {
                return RotaryScrollHelper.RotaryPage.COMMENT;
            }
        }
        return RotaryScrollHelper.pageOf(this);
    }

    /**
     * These detail screens keep multiple pager fragments attached. The current item is
     * authoritative even during loading or at its scroll boundary. Never use pager itself
     * as a fallback because that would include off-screen siblings.
     */
    @Nullable
    protected final View selectedPagerRotaryScope(@Nullable ViewPager pager, @Nullable View loading) {
        View tutorial = findViewById(R.id.text_tutorial_pager);
        if (tutorial != null && tutorial.getVisibility() == View.VISIBLE) return tutorial;
        if (pager != null && pager.getAdapter() instanceof ViewPagerFragmentAdapter) {
            ViewPagerFragmentAdapter adapter = (ViewPagerFragmentAdapter) pager.getAdapter();
            Fragment current = adapter.getFragment(pager.getCurrentItem());
            View page = current != null ? current.getView() : null;
            if (page != null && page.isShown()) return page;
        }
        // Every detail pager uses activity_simple_viewpager (with a non-scrolling loading view).
        // A temporarily unattached fragment must not hand the crown to another tab.
        return loading != null ? loading : findViewById(R.id.pageName);
    }

    /** 若页面主动限定表冠范围，只搜索此子树，到列表边界时也不滚动其他子页。 */
    @Nullable
    protected View rotaryScrollScope() {
        return null;
    }

    /**
     * 这些页面把表冠用于缩放（画面/图片），不是滚动，基类要让位。
     * 用类名判断而不是引用具体类，避免基类依赖播放器/看图模块。
     */
    protected boolean rotaryHandledByPage() {
        String name = getClass().getName();
        return name.endsWith(".player.PlayerActivity")
                || name.endsWith(".ImageViewerActivity");
    }

    @Override
    public void onBackPressed() {
        //本轮（开发者复核意见）：快捷面板展开时，系统返回应先收起面板而不是退出页面。
        if (isQuickPanelShowing()) {
            dismissQuickPanel();
            return;
        }
        if (!SharedPreferencesUtil.getBoolean("back_disable", false)) super.onBackPressed();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev != null && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            rotaryPixels.reset();
            stopRotarySmoothing();
        }
        if (handleQuickPanelDismissGesture(ev)) return true;
        // The opening detector never saw the held DOWN; do not give it a stray MOVE/UP
        // which could reopen the panel using the previous fling's DOWN as its origin.
        if (panelForwardingScroll) {
            if (ev.getActionMasked() == MotionEvent.ACTION_UP ||
                    ev.getActionMasked() == MotionEvent.ACTION_CANCEL) panelForwardingScroll = false;
            return super.dispatchTouchEvent(ev);
        }
        //测37：右缘左滑快捷面板（qookie 弧形，替换旧 2×2 面板）。只在非沉浸页旁听，
        //GestureDetector 不消费事件，页面原有横滑/返回手势不受影响。
        //qookie 主菜单（轮盘页）不再旁听右缘左滑：轮盘自身有翻页/点击手势，
        //快捷面板若在菜单弹出会与之冲突；按键呼出路径由 showQuickPanel 守卫兜底。
        if (!isMenuActivity() && !isNoSwipeThemedPage()
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, false)) {
            if (quickSwipeDetector == null) {
                quickSwipeDetector = new GestureDetector(this, new QuickSwipeListener());
            }
            quickSwipeDetector.onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    private void resetPanelTouch() {
        if (panelOutsideDown != null) panelOutsideDown.recycle();
        panelOutsideDown = null;
        swallowPanelGesture = false;
        panelForwardingScroll = false;
    }

    private boolean handleQuickPanelDismissGesture(MotionEvent ev) {
        final int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            resetPanelTouch();
            if (!isQuickPanelShowing() || quickPanel.getParent() == null
                    || quickPanel.isInInteractiveArea(ev.getX(), ev.getY())) return false;
            panelOutsideDown = MotionEvent.obtain(ev);
            return true; // no click or long-press may start underneath the open panel
        }
        if (swallowPanelGesture) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) resetPanelTouch();
            return true;
        }
        if (panelOutsideDown == null) return false;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (action == MotionEvent.ACTION_UP) dismissQuickPanel();
            resetPanelTouch();
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || !isQuickPanelShowing()) {
            dismissQuickPanel();
            resetPanelTouch();
            swallowPanelGesture = true;
            return true;
        }
        if (action != MotionEvent.ACTION_MOVE) return true;
        QookieQuickPanelView.DismissGesture gesture = QookieQuickPanelView.classifyDismissGesture(
                ev.getX() - panelOutsideDown.getX(), ev.getY() - panelOutsideDown.getY(),
                android.view.ViewConfiguration.get(this).getScaledTouchSlop(), ToolsUtil.dp2px(60));
        if (gesture == QookieQuickPanelView.DismissGesture.TAP ||
                gesture == QookieQuickPanelView.DismissGesture.NONE) return true;
        dismissQuickPanel();
        if (gesture == QookieQuickPanelView.DismissGesture.SCROLL) {
            // Hand the underlying hierarchy one balanced DOWN/MOVE/.../UP stream.
            super.dispatchTouchEvent(panelOutsideDown);
            resetPanelTouch();
            panelForwardingScroll = true;
            return false;
        }
        resetPanelTouch();
        swallowPanelGesture = true;
        return true;
    }

    /** 右缘左滑打开面板；面板已展开时右滑由面板自身处理收起，这里只管打开。 */
    private final class QuickSwipeListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
            if (isQuickPanelShowing() || e1 == null || e2 == null) return false;
            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            //必须从右边缘起手，且是明确的向左横滑；灵敏度决定所需最小横向距离。
            if (e1.getX() < screenWidth * 0.80f) return false;
            float dx = e1.getX() - e2.getX();
            float dy = Math.abs(e1.getY() - e2.getY());
            int thresholdDp = SharedPreferencesUtil.getInt(
                    SharedPreferencesUtil.QOOKIE_QUICK_SENSITIVITY, quickSensitivityDefault());
            thresholdDp = Math.max(20, Math.min(200, thresholdDp));
            if (dx < ToolsUtil.dp2px(thresholdDp) || dx < dy * 1.2f) return false;
            if (Math.abs(velocityX) < 200f) return false;
            showQuickPanel();
            return true;
        }
    }

    protected boolean isQuickPanelShowing() {
        return quickPanel != null && quickPanel.isShowing();
    }

    /** 展示 qookie 弧形快捷面板：懒加载挂到 DecorView 顶层，按配置重建动作。 */
    private void showQuickPanel() {
        //主菜单（轮盘页）禁止弹出：右缘左滑与按键呼出两条路径都经此守卫兜底。
        if (isMenuActivity()) return;
        if (isQuickPanelShowing() || isFinishing()) return;
        rotaryPixels.reset();
        quickPanelCrownSteps.reset();
        stopRotarySmoothing();
        try {
            ViewGroup decor = (ViewGroup) getWindow().getDecorView();
            if (quickPanel == null) {
                quickPanel = new QookieQuickPanelView(this);
                quickPanel.setOnActionClickListener(new QookieQuickPanelView.OnActionClickListener() {
                    @Override
                    public void onAction(String actionId) {
                        performQuickAction(actionId);
                    }
                    @Override
                    public void onDismiss() {
                        rotaryPixels.reset();
                        quickPanelCrownSteps.reset();
                        //面板收起动画结束后自行 GONE，这里无需再改 DecorView
                    }
                });
                decor.addView(quickPanel, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            int size = SharedPreferencesUtil.getInt(SharedPreferencesUtil.QOOKIE_QUICK_SIZE, 100);
            quickPanel.setSizePercent(size);
            //测39：名称右侧显示开关，默认开
            boolean labels = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.QOOKIE_QUICK_LABELS, true);
            quickPanel.setLabelsEnabled(labels);
            //本轮：整体水平偏移（可左/右移）与名称字号
            quickPanel.setHorizontalOffsetDp(
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.QOOKIE_QUICK_OFFSET_X, 0));
            quickPanel.setLabelTextSizeSp(
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.QOOKIE_QUICK_LABEL_SP, 11));
            quickPanel.setActions(buildQuickPanelActions());
            quickPanel.show();
        } catch (Throwable t) {
            Logu.e("quick", "快捷面板打开失败：" + t);
            MsgUtil.showMsg("快捷面板打开失败：" + t.getClass().getSimpleName());
        }
    }

    /** 供联动按键（KeyActionBinder）调用：呼出 qookie 快捷入口。 */
    public void showQuickPanelFromKeyBinding() {
        showQuickPanel();
    }

    /** 按配置串构造面板动作；给每个动作配上文案与图标。 */
    private java.util.List<QookieQuickPanelView.Action> buildQuickPanelActions() {
        java.util.List<String> ids = QookieQuickActions.parseConfig(
                SharedPreferencesUtil.getString(SharedPreferencesUtil.QOOKIE_QUICK_ACTIONS, null));
        java.util.List<QookieQuickPanelView.Action> out = new java.util.ArrayList<>();
        for (String id : ids) {
            if (QookieQuickActions.ACT_BACK.equals(id))
                out.add(new QookieQuickPanelView.Action(id, "返回", R.drawable.arrow_back));
            else if (QookieQuickActions.ACT_MENU.equals(id))
                out.add(new QookieQuickPanelView.Action(id, "打开菜单", R.drawable.icon_menu));
            else if (QookieQuickActions.ACT_REFRESH.equals(id))
                out.add(new QookieQuickPanelView.Action(id, "刷新", R.drawable.icon_refresh));
            else if (QookieQuickActions.ACT_TOP.equals(id))
                out.add(new QookieQuickPanelView.Action(id, "返回顶部", R.drawable.arrow_up));
            else if (QookieQuickActions.ACT_CLOSE.equals(id))
                out.add(new QookieQuickPanelView.Action(id, "关闭软件", R.drawable.icon_logout));
            else if (QookieQuickActions.isPageAction(id)) {
                String key = QookieQuickActions.pageKeyOf(id);
                android.util.Pair<String, Class<? extends com.RobinNotBad.BiliClient.activity.base.InstanceActivity>> entry =
                        com.RobinNotBad.BiliClient.activity.MenuActivity.btnNames.get(key);
                String label = entry != null ? entry.first : key;
                //本轮：消息入口显示未读角标（读本地缓存，不触发网络请求）。
                String badge = null;
                if ("message".equals(key)) {
                    badge = QookieQuickPanelView.unreadBadgeText(
                            com.RobinNotBad.BiliClient.api.MessageApi.getMenuUnreadCount());
                } else if ("announcement".equals(key)
                        && com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager.hasUnreadNotice()) {
                    badge = QookieQuickPanelView.unreadBadgeText(1);
                }
                out.add(new QookieQuickPanelView.Action(id, label,
                        com.RobinNotBad.BiliClient.activity.MenuActivity.menuIconRes(key), badge));
            }
        }
        return out;
    }

    /** 执行快捷动作。菜单由面板回调前收起、返回由这里收起；其余动作保持展开以便连续操作。 */
    private void performQuickAction(String id) {
        //测38：菜单动作由面板在点击时收起（QookieQuickPanelView.onSlotClick），返回动作在下面
        //显式收起；刷新/回顶等页内动作保持面板展开以便连续操作，离开本页由 onPause 统一收起。
        if (QookieQuickActions.ACT_BACK.equals(id)) {
            //测38：返回按钮也要收起面板（此前只有菜单按钮收起，返回时面板残留）。
            dismissQuickPanel();
            onBackPressed();
        } else if (QookieQuickActions.ACT_MENU.equals(id)) {
            startActivity(new Intent(this, com.RobinNotBad.BiliClient.activity.MenuActivity.class));
        } else if (QookieQuickActions.ACT_REFRESH.equals(id)) {
            //本轮（开发者复核意见）：刷新统一走 KeyActionBinder 入口，覆盖纯 Activity 承载的列表页。
            com.RobinNotBad.BiliClient.util.KeyActionBinder.triggerCurrentRefresh(this);
        } else if (QookieQuickActions.ACT_TOP.equals(id)) {
            scrollCurrentPageToTop();
        } else if (QookieQuickActions.ACT_CLOSE.equals(id)) {
            exitApp();
        } else if (QookieQuickActions.isPageAction(id)) {
            String key = QookieQuickActions.pageKeyOf(id);
            android.util.Pair<String, Class<? extends com.RobinNotBad.BiliClient.activity.base.InstanceActivity>> entry =
                    com.RobinNotBad.BiliClient.activity.MenuActivity.btnNames.get(key);
            if (entry != null) {
                Intent intent = new Intent(this, entry.second);
                intent.putExtra("from", key);
                intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(intent);
            }
        }
    }

    private void dismissQuickPanel() {
        if (quickPanel != null && quickPanel.isShowing()) {
            rotaryPixels.reset();
            quickPanelCrownSteps.reset();
            quickPanel.dismiss();
        }
    }

    /** 返回顶部：复用表冠的滚动目标查找，向前滚一大段到底部或顶部。 */
    private void scrollCurrentPageToTop() {
        View root = getWindow() != null ? getWindow().getDecorView().getRootView() : null;
        if (root == null) return;
        rotaryPixels.reset();
        stopRotarySmoothing();
        View target = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.findScrollTarget(root, -1);
        com.RobinNotBad.BiliClient.util.RotaryScrollHelper.scrollBy(target, -100000);
    }

    /** 关闭软件：清恢复栈 + 结束整个任务栈 + 杀进程，与菜单退出一致。 */
    private void exitApp() {
        try {
            com.RobinNotBad.BiliClient.util.MediaVolumeRestorer.restoreIfPending(this);
        } catch (Throwable ignored) {
        }
        com.RobinNotBad.BiliClient.util.ResumePageUtil.clear();
        try {
            finishAffinity();
        } catch (Throwable ignored) {
        }
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    public void setPageName(String name) {
        TextView textView = findViewById(R.id.pageName);
        if (textView != null) textView.setText(name);
    }

    public void setTopbarExit() {
        View view = findViewById(R.id.top);
        if (view == null) return;
        if (Build.VERSION.SDK_INT > 17 && view.hasOnClickListeners()) return;
        view.setOnClickListener(view1 -> {
            if (Build.VERSION.SDK_INT < 17 || !isDestroyed()) {
                finish();
            }
        });
        Logu.d("debug", "set_exit");
    }

    private View titleNavigationHost;

    private void setupTitleNavigation() {
        // Do not attach menu shortcuts to authentication, editing, player, or other transient screens.
        // Detail pages own their title actions, and existing long presses (e.g. refresh) always win.
        if (!isRestorablePage()) return;
        if (this instanceof com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity
                || this instanceof com.RobinNotBad.BiliClient.activity.MenuActivity) return;
        View top = findViewById(R.id.top);
        if (top == null || top == titleNavigationHost || top.isLongClickable()) return;
        if (!TitleNavigationPolicy.opensMenu(
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.TITLE_NAVIGATION_MODE, 0))) return;
        titleNavigationHost = top;
        top.setOnLongClickListener(v -> {
            if (!TitleNavigationPolicy.opensMenu(
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.TITLE_NAVIGATION_MODE, 0))) return false;
            if (this instanceof InstanceActivity) {
                // Preserve "from" as well as the existing title click and animations.
                ((InstanceActivity) this).menuClick.run();
            } else {
                startActivity(new Intent(this, com.RobinNotBad.BiliClient.activity.MenuActivity.class));
            }
            return true;
        });
    }

    /**
     * 顶栏是否挂「渐隐黑」页头遮罩（2026-11-14 反馈：私信页/下载页效果好，全局化）。
     * 沉浸式页面（图片查看/直播/听歌）重写返回 false 排除；播放页直接继承 Activity 天然不受影响。
     */
    protected boolean titlebarFadeEnabled() {
        return true;
    }

    /**
     * 测37：把时间与标题提到顶栏最上层并抬升 Z。
     * bringToFront 只改同父 View 的绘制/触摸顺序，抬 Z 进一步保证即便有平级装饰层
     * （如胶囊、渐隐遮罩）也不会盖住时钟与标题。幂等：判重由调用方 setRound 的
     * roundAppliedOn / applyTimeCenter 的双判重承担；这里只做无副作用的属性设置。
     */
    private void raiseTopTextsToFront() {
        TextView title = findViewById(R.id.pageName);
        //同一标题视图只做一次：bringToFront 会重排父容器子 View 顺序，
        //每次 onStart 都调会反复 requestLayout。asyncInflate 换新视图时判重自动失效。
        if (title == null || title == topTextsRaisedOn) return;
        topTextsRaisedOn = title;
        TextView clock = findViewById(R.id.timeText);
        float z = ToolsUtil.dp2px(TOP_TEXT_Z_DP);
        if (title != null) {
            title.bringToFront();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                title.setElevation(z);
                title.setTranslationZ(z);
            }
        }
        if (clock != null) {
            clock.bringToFront();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                clock.setElevation(z);
                clock.setTranslationZ(z);
            }
        }
    }

    public void setRound() {
        //顶栏渐隐黑全局化（2026-11-14 反馈）：私信页/下载页同款页头遮罩挂到所有普通页面。
        //放判重之前每次 onStart 都设：设置页切换开关后返回页面立即生效，setBackground 同值
        //重复调用开销可忽略。开关关闭时清掉背景，回到原先的透明顶栏
        View topBar = findViewById(R.id.top);
        if (topBar != null) {
            if (titlebarFadeEnabled() && SharedPreferencesUtil.getBoolean("titlebar_fade", true)) {
                topBar.setBackgroundResource(R.drawable.background_titlebar_fade);
            } else {
                topBar.setBackground(null);
            }
        }

        //圆屏适配
        TextView pagename = findViewById(R.id.pageName);
        if (pagename == null) return;
        //onStart 每次返回都会调到这里，asyncInflate 的页面还会在内容 setContentView 后再调一次。
        //同一个 pageName 视图只处理一遍：换成新视图（内容真正 inflate 出来）才重做，
        //避免每次返回都 findViewById + 读 SP + 重设 LayoutParams（后者会触发 requestLayout）。
        if (pagename != roundAppliedOn) {
            roundAppliedOn = pagename;
            //顶栏标题溢出时跑马灯（1.3.3 反馈：私信页效果好评，全局加入）；
            //口径与 MarqueeTextView 完全一致，短标题不溢出不会滚动
            MarqueeTextView.applyTo(pagename);

            TextView clock = findViewById(R.id.timeText);
            pagename.setMaxLines(1);
            pagename.setEllipsize(TextUtils.TruncateAt.END);
            if (screenProfile != null && screenProfile.specialPagesRound
                    && !(topBar instanceof com.RobinNotBad.BiliClient.ui.widget.CacheTopBar)) {
                if (clock == null) {
                    //布局没有 timeText（如投票/音频页旧版顶栏）：圆屏重排依赖时钟居中，
                    //缺它就跳过整套重排（返回箭头/标题维持原位置）
                    Logu.d("round", "skip (no timeText)");
                } else {
                    try {
                        ViewGroup.LayoutParams params = pagename.getLayoutParams();
                        if (params instanceof RelativeLayout.LayoutParams) {
                            //测36：原先把时钟整体下移 2dp，标题跟着下移、更贴圆下沿，看着像"溢出标题栏"。
                            //改回 0，把时钟+标题整体上移 2dp：顶栏更矮、标题离圆边更远，且不挤压列表布局。
                            int topShift = 0;
                            RelativeLayout.LayoutParams clockParams = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            clockParams.addRule(RelativeLayout.CENTER_HORIZONTAL);
                            clockParams.topMargin = topShift;
                            clock.setLayoutParams(clockParams);
                            clock.setAlpha(0.85f);
                            //setTextSize(float) 本就是 sp，这里显式写单位仅表意，字号不变。
                            clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);

                            RelativeLayout.LayoutParams pnParams = new RelativeLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            pnParams.addRule(RelativeLayout.CENTER_HORIZONTAL);
                            //测35：标题此前用硬编码 topMargin（sp2px(12)+2dp）摆位，而时钟实际高约
                            //12sp+行距（xhdpi 上 ~41px），结果标题顶部落在时钟底部之上、两者重叠，
                            //长标题再被挤到顶栏下沿之外。改为用 BELOW 规则锚在时钟正下方，
                            //顶栏 wrap_content 会自动把两者都包住，不再重叠/溢出。
                            pnParams.addRule(RelativeLayout.BELOW, R.id.timeText);
                            pnParams.topMargin = ToolsUtil.dp2px(2);
                            pagename.setLayoutParams(pnParams);
                            pagename.setPadding(0, 0, ToolsUtil.dp2px(5), 0);
                            //测35：标题按内容自动撑宽（WRAP_CONTENT），长标题会顶到圆边缘被表圈裁切。
                            //按标题顶边所在的 y 用圆几何算最大宽度，超长交给 END 截断，不越出圆安全区。
                            int radiusPx = RoundGeometry.radius(screenProfile.widthPx, screenProfile.heightPx);
                            int clockViewPx = ToolsUtil.sp2px(12) + ToolsUtil.dp2px(8); //时钟行高的近似上界
                            int titleTopPx = topShift + clockViewPx + ToolsUtil.dp2px(2);
                            int dyFromCenter = Math.max(0, radiusPx - titleTopPx);
                            int safeHalf = (int) Math.sqrt(Math.max(0,
                                    (float) radiusPx * radiusPx - (float) dyFromCenter * dyFromCenter));
                            int titleMaxWidth = Math.max(ToolsUtil.dp2px(80),
                                    2 * safeHalf - ToolsUtil.dp2px(8));
                            pagename.setMaxWidth(titleMaxWidth);

                            //「回首页」小房子原本锚在 timeText 左侧；圆屏把 timeText 和标题
                            //都改成居中后，它会压住标题左端的返回箭头。返回箭头已覆盖导航，
                            //圆屏下直接隐藏；非圆屏保持 XML 的原始位置。
                            View homeBtn = findViewById(R.id.home_btn);
                            if (homeBtn != null && homeBtn.getVisibility() == View.VISIBLE) {
                                homeBtn.setVisibility(View.GONE);
                            }

                            placeRoundTopbarAction(pagename, R.id.download_actions);
                            Logu.d("round", "ok");
                        }
                    } catch (Throwable e) {
                        MsgUtil.err("圆屏适配执行错误：", e);
                    }
                }
            }
        }

        //时间居中（界面设置）：与圆屏无关，普通页面也能把时间调到标题栏正中央。
        //放判重门外、每次 onStart 都复核，设置页切换返回即生效；内部自带幂等判重。
        applyTimeCenter();

        //测37：时间/标题提到顶栏最顶层 + 抬 Z，避免滚动内容/胶囊压住时钟标题。
        raiseTopTextsToFront();

        //卡片/胶囊透明度：onStart 每次返回都复核一次，设置页改完返回立即生效；
        //默认 0 且从未用过该设置时 apply/installOnLists 都在入口直接返回。
        View decor = getWindow().getDecorView();
        UiAlpha.apply(decor);
        UiAlpha.installOnLists(decor);
        //同上：低内存/手表每次回到页面都复核一次（新挂上的卡片也能覆盖到）
        CardRippleGuard.apply(decor);
        CardRippleGuard.installOnLists(decor);
        //ViewPager 的 Fragment 视图是在第一次 onMeasure 里才实例化的，onStart 这次遍历看不到；
        //补一个一次性 global-layout 监听，等首帧布局完成（卡片已进树）再摘一遍涟漪。
        //只在低内存/手表上注册，普通手机零开销。
        if (CardRippleGuard.isDisabled(this)) {
            final View decorForGuard = decor;
            decorForGuard.getViewTreeObserver().addOnGlobalLayoutListener(
                    new ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override
                        public void onGlobalLayout() {
                            decorForGuard.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                            CardRippleGuard.apply(decorForGuard);
                            CardRippleGuard.installOnLists(decorForGuard);
                        }
                    });
        }
    }

    /** 时钟居中后，其两侧放不下完整按钮。可见动作在标题下方单独占一行。 */
    private void placeRoundTopbarAction(TextView title, int actionId) {
        View action = findViewById(actionId);
        if (action == null || action.getParent() != title.getParent()) return;
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, action.getLayoutParams().height);
        params.addRule(RelativeLayout.BELOW, title.getId());
        params.addRule(RelativeLayout.CENTER_HORIZONTAL);
        params.bottomMargin = getResources().getDimensionPixelSize(R.dimen.list_margin_vertical);
        action.setLayoutParams(params);
    }

    /**
     * 时间居中（界面设置 {@link SharedPreferencesUtil#TIME_CENTER_TITLE}）：
     * 普通页面也能把标题栏时间调到正中央，默认关（时间贴右，保持原有观感）。
     *
     * <p>圆屏模式的居中由 {@link #setRound()} 判重门内的几何重排独占，这里直接跳过，
     * 避免两套逻辑互相覆盖。每次 onStart 都会复核，开关切换返回即生效；用 view + 上次值
     * 双判重，未变化时不碰 LayoutParams，不产生多余 requestLayout。
     */
    private void applyTimeCenter() {
        //圆屏下时间居中由 setRound 的圆屏重排负责，不归本开关管
        if (screenProfile != null && screenProfile.specialPagesRound) return;
        TextView clock = findViewById(R.id.timeText);
        if (clock == null) return;
        ViewGroup.LayoutParams lp = clock.getLayoutParams();
        if (!(lp instanceof RelativeLayout.LayoutParams)) return;

        boolean wantCenter = SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.TIME_CENTER_TITLE, false);
        if (timeCenterAppliedOn == clock && timeCenterAppliedValue == wantCenter) return;

        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) lp;
        int marginV = ToolsUtil.dp2px(3);
        if (wantCenter) {
            params.addRule(RelativeLayout.CENTER_HORIZONTAL);
            params.removeRule(RelativeLayout.ALIGN_PARENT_RIGHT);
            params.removeRule(RelativeLayout.ALIGN_PARENT_END);
            params.rightMargin = 0;
            params.topMargin = marginV;
            params.bottomMargin = marginV;
        } else {
            params.removeRule(RelativeLayout.CENTER_HORIZONTAL);
            params.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
            params.addRule(RelativeLayout.ALIGN_PARENT_END);
            params.rightMargin = ToolsUtil.dp2px(8);
            params.topMargin = marginV;
            params.bottomMargin = marginV;
        }
        clock.setLayoutParams(params);
        timeCenterAppliedOn = clock;
        timeCenterAppliedValue = wantCenter;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (Build.VERSION.SDK_INT < 17 || !isDestroyed()) {
                finish();
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    public void report(Exception e) {
        runOnUiThread(() -> MsgUtil.err(getClassName(), e));
    }

    private boolean eventBusInit = false;
    //本页面在恢复栈里的出栈凭证（push 时由 ResumePageUtil 发放）
    private long resumeToken = 0;

    @Override
    protected void onStart() {
        super.onStart();
        refreshContentPadding();
        pageStarted = true;
        if (castCapsuleHandler != null) castCapsuleHandler.post(castCapsuleRefresh);
        if (audioCapsuleTicker != null) audioCapsuleTicker.start(true);
        if (!(this instanceof InstanceActivity)) setTopbarExit();
        setupTitleNavigation();
        setRound();
        //全局常亮与页面自行申请的窗口常亮独立。
        applyGlobalKeepScreenOn();
        //每次回到前台都补一次（幂等）：装饰层若被系统摘掉/重建，这里能把它补回去
        installAmbient();
        if (eventBusEnabled() && !eventBusInit) {
            EventBus.getDefault().register(this);
            eventBusInit = true;
        }
        refreshUiFont();
    }

    // View keep-screen-on contributions are aggregated by Android. Owning a separate
    // non-interactive View avoids ever clearing a flag set by downloads/playback/updates.
    private View globalKeepScreenView;

    private void applyGlobalKeepScreenOn() {
        boolean keep = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SCREEN_KEEP_ON_ENABLE, false);
        if (keep && globalKeepScreenView == null && getWindow() != null
                && getWindow().getDecorView() instanceof ViewGroup) {
            View marker = new View(this);
            marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            marker.setKeepScreenOn(true);
            ((ViewGroup) getWindow().getDecorView()).addView(marker, new ViewGroup.LayoutParams(0, 0));
            globalKeepScreenView = marker;
        } else if (!keep && globalKeepScreenView != null) {
            if (globalKeepScreenView.getParent() instanceof ViewGroup) {
                ((ViewGroup) globalKeepScreenView.getParent()).removeView(globalKeepScreenView);
            }
            globalKeepScreenView = null;
        }
    }

    private boolean fragmentFontHook;

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onUiFontChanged(com.RobinNotBad.BiliClient.event.UiFontChangedEvent event) {
        if (pageStarted && !isFinishing()) refreshUiFont();
    }

    private void refreshUiFont() {
        com.RobinNotBad.BiliClient.ui.theme.UiFontApplier.apply(findViewById(android.R.id.content));
        if (!fragmentFontHook && com.RobinNotBad.BiliClient.ui.theme.UiFontStore.isActive()) {
            fragmentFontHook = true; // owned by this Activity's FragmentManager
            getSupportFragmentManager().registerFragmentLifecycleCallbacks(
                    new androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
                        @Override
                        public void onFragmentViewCreated(@androidx.annotation.NonNull androidx.fragment.app.FragmentManager manager,
                                @androidx.annotation.NonNull androidx.fragment.app.Fragment fragment,
                                @androidx.annotation.NonNull View view, Bundle state) {
                            com.RobinNotBad.BiliClient.ui.theme.UiFontApplier.apply(view);
                        }
                    }, true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (eventBusEnabled()) {
            SnackEvent snackEvent;
            if ((snackEvent = EventBus.getDefault().getStickyEvent(SnackEvent.class)) != null)
                onEvent(snackEvent);
        }
    }

    //冷启动时本页面能否被 Splash 恢复；默认否，可恢复的页面其全部状态必须能仅凭 intent 重建，
    //播放器/发帖编辑器/崩溃页这类有运行时状态或临时的页面不要打开这个开关
    public boolean isRestorablePage() {
        return false;
    }

    @Override
    protected void onStop() {
        resetPanelTouch();
        pageStarted = false;
        if (castCapsuleHandler != null) castCapsuleHandler.removeCallbacks(castCapsuleRefresh);
        if (audioCapsuleTicker != null) audioCapsuleTicker.stop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (isRestorablePage()) ResumePageUtil.pop(this, resumeToken);
        //快捷面板挂在 DecorView 上，Activity 销毁时摘掉，避免泄漏
        if (quickPanel != null && quickPanel.getParent() != null) {
            ((ViewGroup) quickPanel.getParent()).removeView(quickPanel);
        }
        quickPanel = null;
        if (audioCapsuleTicker != null) audioCapsuleTicker.stop();
        audioCapsuleTicker = null;
        super.onDestroy();
        if (eventBusInit) {
            EventBus.getDefault().unregister(this);
            eventBusInit = false;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN, sticky = true)
    public void onEvent(SnackEvent event) {
        if (isDestroyed()) return;
        //P2：Snackbar 开关只决定「是否显示提示条」，不再决定 EventBus 是否注册。
        //关闭时仍消费 sticky 事件，避免积压后在重新开启时集中弹出旧提示。
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, true)) {
            EventBus.getDefault().removeStickyEvent(event);
            return;
        }
        View host = findViewById(android.R.id.content);
        ScreenProfile.Profile profile = getScreenProfile();
        // A banner is fixed at the bottom, unlike the full-width scrolling content. Lift
        // just the banner by the cap of a circle at an 80%-diameter chord (0.4 * radius).
        int bottomInset = profile.roundUi ? Math.round(profile.radius * 0.4f) : 0;
        MsgUtil.processSnackEvent(event, host != null ? host : getWindow().getDecorView().getRootView(),
                bottomInset);
        //sticky 事件只应被消费一次：此前 onStart 注册与 onResume 各取一次，换页后还会把
        //上一页的"下载列表为空"之类提示重新弹出来（番剧详情页实测）
        EventBus.getDefault().removeStickyEvent(event);
    }

    /** 网络恢复事件：消费一次并让当前页自行刷新（列表页覆写 onNetworkRestored） */
    @Subscribe(threadMode = ThreadMode.MAIN, sticky = true)
    public void onEvent(NetworkRestoredEvent event) {
        if (isDestroyed()) return;
        EventBus.getDefault().removeStickyEvent(event);
        onNetworkRestored();
    }

    /** 网络从断开恢复时回调；列表页覆写以自动重新加载。 */
    protected void onNetworkRestored() {
        //默认实现：递归查找当前页面里的 RefreshListFragment 并触发刷新。
        //修复前这里是空实现，NetworkWatcher 发出的事件无人消费，等于空转。
        refreshListFragments(getSupportFragmentManager().getFragments());
    }

    private void refreshListFragments(java.util.List<androidx.fragment.app.Fragment> fragments) {
        if (fragments == null || fragments.isEmpty()) return;
        for (androidx.fragment.app.Fragment fragment : fragments) {
            if (fragment == null) continue;
            if (fragment instanceof RefreshListFragment) {
                ((RefreshListFragment) fragment).triggerRefresh();
            }
            try {
                //ViewPager 里的子 Fragment 挂在 childFragmentManager 下，需要递归一层才能找到
                refreshListFragments(fragment.getChildFragmentManager().getFragments());
            } catch (Throwable ignored) {
                //Fragment 尚未 attach 时取 childFragmentManager 可能抛，忽略即可
            }
        }
    }

    /**
     * 是否注册 EventBus。P2 修复：EventBus 同时承载 NetworkRestoredEvent（断网恢复刷新）、
     * SnackEvent 等多种事件，不能由 SNACKBAR_ENABLE 单独门控——否则用户关闭 Snackbar 后
     * 「断网恢复自动刷新」静默失效，但设置页仍显示已开启。Snackbar 显示开关已下沉到
     * {@link #onEvent(SnackEvent)} 内部，仅控制提示条本身。需要彻底禁用 EventBus 的页面
     * （如 CrashActivity）仍可覆写为 false。
     */
    protected boolean eventBusEnabled() {
        return true;
    }

    public void setDensity(int targetDensityDpi) {
        if (Build.VERSION.SDK_INT < 17) return;
        Resources resources = getResources();

        if (resources.getConfiguration().densityDpi == targetDensityDpi) return;

        Configuration configuration = resources.getConfiguration();
        //只在缩小密度时锁字体缩放（适配审计 P2-15）：缩小 UI 的意图是"更小的界面"，
        //保留系统字体放大会让文字相对界面显得巨大溢出；放大/不变密度时尊重系统字体缩放，
        //此前无条件锁 1.0 导致系统字体放大对整应用失效。注意比较必须在覆盖 densityDpi 之前
        boolean downscale = targetDensityDpi < configuration.densityDpi;
        configuration.densityDpi = targetDensityDpi;
        if (downscale) configuration.fontScale = 1f;
        resources.updateConfiguration(configuration, resources.getDisplayMetrics());
    }

    protected void asyncInflate(int id, InflateCallBack callBack) {
        setContentView(R.layout.activity_loading);
        // 加载占位也要能退出，尤其是异步布局尚未就绪的手表。
        if (this instanceof InstanceActivity
                && !(id == R.layout.activity_search && getIntent().getStringExtra("keyword") != null)) {
            ((InstanceActivity) this).setMenuClick();
        } else {
            setTopbarExit();
        }
        setAmbientBreathing(true); //加载期间氛围背景呼吸，内容就绪后停止
        new AsyncLayoutInflaterX(this).inflate(id, null, (view, layoutId, parent) -> {
            //低配设备 inflate 期间页面可能已被销毁，对已销毁窗口 setContentView 会崩
            if (isDestroyed() || isFinishing()) return;
            setContentView(view);

            //低性能设备（手表/低端机）上布局加载耗时可能超过转场动画时长：
            //转场期间显示的是加载占位屏，内容就绪时直接setContentView是硬切，
            //观感即"过渡动画丢失、短暂显示后直接跳到下一个界面"。
            //这里对内容做淡入把硬切变成过渡。
            //注意必须按"帧数"而非"时间"驱动：单帧绘制耗时可能超过动画时长（W527手表实测），
            //时间型淡入会在首帧绘制完成时就已经结束，依然表现为硬切；
            //时间上限仅用于防止极端情况下长时间半透明
            view.setAlpha(0f);
            final View fadeInView = view;
            android.view.Choreographer.getInstance().postFrameCallback(new android.view.Choreographer.FrameCallback() {
                final long startMs = android.os.SystemClock.uptimeMillis();
                int frameCount = 0;

                @Override
                public void doFrame(long frameTimeNanos) {
                    frameCount++;
                    long elapsed = android.os.SystemClock.uptimeMillis() - startMs;
                    float alpha = Math.min(Math.min(frameCount / 3f, elapsed / 300f), 1f);
                    fadeInView.setAlpha(alpha);
                    if (alpha < 1f && !isDestroyed()) {
                        android.view.Choreographer.getInstance().postFrameCallback(this);
                    } else {
                        fadeInView.setAlpha(1f);
                        setAmbientBreathing(false);
                    }
                }
            });

            if (this instanceof InstanceActivity) ((InstanceActivity) this).setMenuClick();
            else setTopbarExit();

            setRound();
            callBack.finishInflate(view, layoutId);
            setupTitleNavigation();
        });
    }

    protected interface InflateCallBack {
        void finishInflate(View view, int id);
    }

    public RecyclerView.LayoutManager getLayoutManager() {
        return SharedPreferencesUtil.getBoolean("ui_landscape", false) && !force_single_column
                ? new CustomGridManager(this, 3)
                : new CustomLinearManager(this);
    }

    public void setForceSingleColumn() {
        force_single_column = true;
    }

    @Override
    public boolean isDestroyed() {
        return getLifecycle().getCurrentState().equals(Lifecycle.State.DESTROYED) || isFinishing();
    }

    public String getClassName() {
        return this.getClass().getSimpleName();
    }

    // ---------------------------------------------------------------- 关闭界面过渡动画

    /**
     * 「关闭界面过渡动画」总开关（默认关闭，即动画照常）。
     *
     * <p>低配设备/晕动症用户可以在偏好设置里关掉：Activity 转场与页面渐入渐出都不再播放。
     * 覆写 {@code startActivity} 的各个重载而不是去几十个调用点逐个加判断——
     * {@code registerForActivityResult} 走的是三参版本，漏掉它就会出现"某些入口还有动画"。
     */
    private boolean animationsDisabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, false);
    }

    private void applyNoTransition() {
        if (!animationsDisabled()) return;
        try {
            overridePendingTransition(0, 0);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void startActivity(Intent intent) {
        try {
            super.startActivity(intent);
            applyNoTransition();
        } catch (ActivityNotFoundException e) {
            handleActivityNotFound(intent);
        }
    }

    @Override
    public void startActivity(Intent intent, @Nullable Bundle options) {
        try {
            super.startActivity(intent, options);
            applyNoTransition();
        } catch (ActivityNotFoundException e) {
            handleActivityNotFound(intent);
        }
    }

    /** Only a caller with its own synchronous fallback chain should opt in during launch. */
    protected boolean rethrowMissingResultHandler() { return false; }

    @Override
    public void startActivityForResult(Intent intent, int requestCode) {
        try {
            super.startActivityForResult(intent, requestCode);
            applyNoTransition();
        } catch (ActivityNotFoundException e) {
            if (rethrowMissingResultHandler()) throw e;
            handleActivityNotFound(intent);
        }
    }

    @Override
    public void startActivityForResult(Intent intent, int requestCode, @Nullable Bundle options) {
        try {
            super.startActivityForResult(intent, requestCode, options);
            applyNoTransition();
        } catch (ActivityNotFoundException e) {
            if (rethrowMissingResultHandler()) throw e;
            handleActivityNotFound(intent);
        }
    }

    /**
     * 隐式 Intent 在精简 ROM/手表上可能没有任何处理者，startActivity* 会同步抛
     * ActivityNotFoundException（线上本地视频选择器一条即此）。全局兜底只保证不闪退，
     * 需要业务回退的入口仍应在调用点做 resolveActivity/降级链。
     *
     * <p>只接 ActivityNotFoundException，SecurityException/业务异常照常抛出。
     */
    private void handleActivityNotFound(Intent intent) {
        String action = intent == null ? "null" : String.valueOf(intent.getAction());
        String type = intent == null ? null : intent.getType();
        CrashTrace.log("无处理者: " + action + (type == null || type.isEmpty() ? "" : "/" + type));
        MsgUtil.showMsg("这台设备没有可用的选择器/应用");
    }

    @Override
    public void finish() {
        super.finish();
        applyNoTransition();
    }
}

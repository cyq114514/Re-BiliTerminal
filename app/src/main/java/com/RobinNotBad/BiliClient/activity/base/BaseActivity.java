package com.RobinNotBad.BiliClient.activity.base;

import static com.RobinNotBad.BiliClient.activity.dynamic.DynamicActivity.getRelayDynamicLauncher;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.user.HistoryActivity;
import com.RobinNotBad.BiliClient.activity.user.WatchLaterActivity;
import com.RobinNotBad.BiliClient.api.HistoryApi;
import com.RobinNotBad.BiliClient.event.SnackEvent;
import com.RobinNotBad.BiliClient.event.NetworkRestoredEvent;
import com.RobinNotBad.BiliClient.model.ApiResult;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.ui.theme.CardRippleGuard;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.RobinNotBad.BiliClient.ui.widget.AmbientBackground;
import com.RobinNotBad.BiliClient.ui.widget.MarqueeTextView;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomGridManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AsyncLayoutInflaterX;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.BackgroundManager;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.CrashReportUtil;
import com.RobinNotBad.BiliClient.util.CrashTrace;
import com.RobinNotBad.BiliClient.util.KeyActionBinder;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ResumePageUtil;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.TerminalContext;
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
    /** 用户手设了「界面边距」时沿用旧逻辑：圆屏不再叠加自动内缩 */
    private boolean customPaddingApplied;
    /** 无顶栏弹窗式页面（Dialog/Tutorial/Catch）的圆屏几何安全内缩（px）。
     *  普通页面已改回贴边 + 顶部/底部空白行，只有弹窗页仍需几何内缩才能留在圆内。 */
    private int roundInsetH, roundInsetB, roundInsetT;

    //顶部音频悬浮胶囊（音频服务活跃时显示，点击拉起全屏播放页）
    private View audioCapsule;
    private TextView audioCapsuleText;
    private Handler audioCapsuleHandler;
    private Runnable audioCapsuleRefresh;

    //右边缘左滑快捷面板：GestureDetector 只“旁听”事件，不消费，页面原有滑动不受影响
    private GestureDetector quickSwipeDetector;
    private boolean quickSwipePanelShowing;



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

        int paddingH_percent = SharedPreferencesUtil.getInt("paddingH_percent", 0);
        int paddingV_percent = SharedPreferencesUtil.getInt("paddingV_percent", 0);

        WindowManager windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        Display display = windowManager.getDefaultDisplay();
        DisplayMetrics metrics = new DisplayMetrics();
        if (Build.VERSION.SDK_INT >= 17) display.getRealMetrics(metrics);
        else display.getMetrics(metrics);

        int scrW = metrics.widthPixels;
        int scrH = metrics.heightPixels;

        //屏幕形态：全类只在这里判定一次（含 API 版本保护），后续一律读快照，不再各页各拍一个百分比。
        //roundUi（几何按圆处理）与 roundPref（特殊页按圆屏摆）是两个口径，具体含义见 ScreenProfile。
        screenProfile = ScreenProfile.of(scrW, scrH, metrics.density,
                ScreenProfile.isRoundScreen(getResources().getConfiguration()),
                ScreenProfile.parseMode(SharedPreferencesUtil.getString(
                        ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_AUTO)),
                SharedPreferencesUtil.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false));
        roundUi = screenProfile.specialPagesRound;
        //圆屏几何口径：普通页四边使用可调留白（顶/底/左/右各可在界面设置页调节）；
        //无顶栏的弹窗式页面（Dialog/Tutorial/Catch）留白对其无效——内容左右贴到圆边会出圆，
        //仍按几何安全区内缩，见 applyRoundContentPadding()。顶栏口径 specialPagesRound 管不到内容区。
        boolean roundGeometry = screenProfile.roundUi;
        //可调留白由界面设置页的 dp 输入换算成 px：顶/底默认各 24dp，左/右默认各 0dp。
        int blankTopPx = Math.round(SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_TOP_DP, 24) * metrics.density);
        int blankBottomPx = Math.round(SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_BOTTOM_DP, 24) * metrics.density);
        int blankLeftPx = Math.round(SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_LEFT_DP, 0) * metrics.density);
        int blankRightPx = Math.round(SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_RIGHT_DP, 0) * metrics.density);
        //几何安全内缩量（所有圆屏页共用）：普通页作为留白下限，弹窗页由 applyRoundContentPadding 全量使用。
        //下限不可省：圆屏冒烟钉死 paddingLeft>=contentInsetH、可用宽<=contentWidth，
        //少一像素卡片四角就出圆；用户留白只能在此之上往里加。
        int geoInsetH = 0, geoInsetV = 0;
        if (roundGeometry && roundContentInset()) {
            roundInsetH = Math.max(1, screenProfile.contentInsetH);
            roundInsetB = Math.max(1, screenProfile.contentInsetV);
            roundInsetT = roundInsetB;
            geoInsetH = roundInsetH;
            geoInsetV = roundInsetB;
        }
        //圆屏普通页四边最终留白 = max(用户设定, 几何下限)
        int padL = Math.max(blankLeftPx, geoInsetH);
        int padR = Math.max(blankRightPx, geoInsetH);
        int padT = Math.max(blankTopPx, geoInsetV);
        int padB = Math.max(blankBottomPx, geoInsetV);

        if (paddingH_percent != 0 || paddingV_percent != 0) {
            Logu.d("debug", "调整边距");
            int paddingH = scrW * paddingH_percent / 100;
            int paddingT = scrH * paddingV_percent / 100;
            int paddingB = paddingT;
            if (roundGeometry) {
                //圆屏普通页：手设边距与四边留白取较大值，保证不比任何一者更小
                paddingH = Math.max(paddingH, Math.max(padL, padR));
                paddingT = Math.max(paddingT, padT);
                paddingB = Math.max(paddingB, padB);
            }
            window_width = scrW - paddingH * 2;
            window_height = scrH - paddingT - paddingB;
            applyContentPadding(paddingH, paddingT, paddingH, paddingB);
            customPaddingApplied = true;
        } else if (roundGeometry) {
            //圆屏普通页：左右/上下按四边留白（含几何下限），保证内容完整显示且四角不出圆
            window_width = scrW - padL - padR;
            window_height = scrH - padT - padB;
            applyContentPadding(padL, padT, padR, padB);
        } else {
            window_width = scrW;
            window_height = scrH;
        }

        // 随便加的
        int density;
        if ((density = SharedPreferencesUtil.getInt("density", -1)) >= 72) {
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
        applyRoundContentPadding();
        applyThemeColors();
        installAudioCapsule();
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        applyRoundContentPadding();
        applyThemeColors();
        installAudioCapsule();
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        super.setContentView(view, params);
        applyRoundContentPadding();
        applyThemeColors();
        installAudioCapsule();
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
            //胶囊底色跟随主题色：shape 里是实色打底，这里 setTint（SRC_IN 保留原 alpha 的 85% 观感）——
            //此前硬编码旧版粉 #D9FB7299，自定义主题下胶囊永远是旧粉
            android.graphics.drawable.Drawable capsuleBg = capsule.getBackground();
            if (capsuleBg != null) {
                capsuleBg.mutate().setTint(com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getPrimary());
                capsule.setBackground(capsuleBg);
            }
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
                int reserved = (int) (22 * getResources().getDisplayMetrics().density + 0.5f);
                int maxText = (int) (getResources().getDisplayMetrics().widthPixels * 0.38f) - reserved;
                if (maxText > 0) audioCapsuleText.setMaxWidth(maxText);
            }
            capsule.setOnClickListener(v -> {
                if (AudioPlayerService.isRunning())
                    startActivity(new Intent(this, AudioPlayerActivity.class));
            });

            audioCapsuleHandler = new Handler(Looper.getMainLooper());
            audioCapsuleRefresh = new Runnable() {
                @Override
                public void run() {
                    refreshAudioCapsule();
                    if (audioCapsuleHandler != null) audioCapsuleHandler.postDelayed(this, 1500);
                }
            };
            audioCapsuleHandler.post(audioCapsuleRefresh);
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
            audioCapsule.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible && audioCapsuleText != null) {
                String text = AudioQueue.get().positionText();
                if (AudioPlayerService.isResolving()) text = "…" + text;
                audioCapsuleText.setText(text);
            }
        } catch (Throwable ignored) {
        }
    }

    private void applyThemeColors() {
        try {
            View content = findViewById(android.R.id.content);
            if (content != null) {
                ThemeApplier.apply(content);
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
        if (BackgroundManager.isInstalledOn(decor)) return;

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

    /**
     * 圆屏内容区默认安全边距的页面级豁免口。
     *
     * <p>只豁免真正自己管圆屏布局的全屏页（播放器/短视频/看图），不再按 NoSwipe 主题一刀切：
     * DialogActivity（免责声明等提示框）与 TutorialActivity 也挂 NoSwipe 主题，但它们没有
     * 自己的圆屏布局，之前被误豁免后 0 内缩，标题直接顶到 12px、关闭按钮在首屏外。
     * 伪装计算器页刻意满屏，继续挡掉。
     */
    protected boolean roundContentInset() {
        String cls = getClass().getSimpleName();

        if ("PlayerActivity".equals(cls) || "ShortVideoPlayerActivity".equals(cls)
                || "ImageViewerActivity".equals(cls)) return false;
        //伪装计算器页刻意满屏（套边距反而露馅）。它 extends Activity 不经过本类，正常到不了这里，
        //防御性按类名挡一道（instanceof 会因类型不相干直接编译失败）
        return !"CalculatorActivity".equals(cls);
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
     * 内容真正 inflate 之后再给「弹窗式页面」补圆屏几何内缩。
     *
     * <p>普通页面在 onCreate 里走四边可调留白（含几何下限）；但无顶栏的提示页
     * （Dialog/Tutorial/Catch）没有顶栏可定位，留白只按默认值摆、左右仍可能贴到圆边出圆，
     * 必须按几何安全区四边内缩。这里靠 R.id.top 是否存在来识别弹窗页，
     * 而 onCreate 时还没法判断，故从 setContentView 的每个入口与 onStart 调用。
     */
    private void applyRoundContentPadding() {
        if (screenProfile == null || !screenProfile.roundUi || !roundContentInset()) return;
        View top = findViewById(R.id.top);
        boolean hasTopBar = top != null && top.getVisibility() == View.VISIBLE;
        if (hasTopBar) return; //普通页在 onCreate 里已加空白行，这里不叠加几何内缩
        //无顶栏弹窗页：空白行无效，四边按几何安全区内缩，保证内容完整落在圆内
        applyContentPadding(roundInsetH, roundInsetT, roundInsetH, roundInsetB);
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
        //离开页面/切后台时停掉呼吸动画，不留空转的 ValueAnimator
        setAmbientBreathing(false);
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
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        // 先把事件交给正常分发：播放器/看图页的 onGenericMotionEvent 可能要用表冠缩放
        boolean handled = super.dispatchGenericMotionEvent(ev);
        if (!com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryScroll(ev)) return handled;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return handled;
        if (!SharedPreferencesUtil.getBoolean("ui_rotatory_enable", false)) return handled;
        // 页面自己消费了（正在缩放画面/图片），不重复滚动
        if (handled || rotaryHandledByPage()) return true;

        float multiple = SharedPreferencesUtil.getFloat("ui_rotatory_recycler", 0f);
        if (multiple <= 0f) multiple = SharedPreferencesUtil.getFloat("ui_rotatory_scroll", 0f);
        if (multiple <= 0f) multiple = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.DEFAULT_MULTIPLIER;

        float axis = ev.getAxisValue(MotionEvent.AXIS_SCROLL);
        int dy = Math.round(-axis
                * androidx.core.view.ViewConfigurationCompat.getScaledVerticalScrollFactor(
                        android.view.ViewConfiguration.get(this), this) * 2f * multiple);
        if (dy == 0) return true;
        View root = getWindow() != null ? getWindow().getDecorView() : null;
        View target = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.findScrollTarget(root, dy);
        if (target == null) return true;
        com.RobinNotBad.BiliClient.util.RotaryScrollHelper.scrollBy(target, dy);
        return true;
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
        if (!SharedPreferencesUtil.getBoolean("back_disable", false)) super.onBackPressed();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        //只在非沉浸页旁听；播放器/看图/短视频自己管手势，不抢。
        //默认关闭（2026-11-22 用户要求）：右边缘左滑快捷面板容易被列表横滑/返回手势误触
        if (!isNoSwipeThemedPage()
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.QUICK_SWIPE_ENABLE, false)) {
            if (quickSwipeDetector == null) {
                quickSwipeDetector = new GestureDetector(this, new QuickSwipeListener());
            }
            quickSwipeDetector.onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    private final class QuickSwipeListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
            if (quickSwipePanelShowing || e1 == null || e2 == null) return false;
            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            //必须从右边缘起手，且是明确的向左横滑；避免和视频详情/收藏夹的左右翻页混淆
            if (e1.getX() < screenWidth * 0.80f) return false;
            float dx = e1.getX() - e2.getX();
            float dy = Math.abs(e1.getY() - e2.getY());
            if (dx < ToolsUtil.dp2px(70f) || dx < dy * 1.5f) return false;
            if (Math.abs(velocityX) < 250f) return false;
            showQuickPanel();
            return true;
        }
    }

    private void showQuickPanel() {
        if (quickSwipePanelShowing || isFinishing()) return;
        quickSwipePanelShowing = true;

        try {
        //4 个动作用 2×2 网格：AdaptiveDialog 的竖向列表在 384 圆屏上只分到一行高，
        //后三个要滚动才能看到；2×2 两行就能全部露出，且每格仍有 48dp 触摸区。
        final String[] labels = {"最近观看", "播放历史", "稍后再看", "搜索"};
        int gap = ToolsUtil.dp2px(3);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int row = 0; row < 2; row++) {
            LinearLayout rowView = new LinearLayout(this);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 2; col++) {
                TextView cell = new TextView(this);
                cell.setText(labels[row * 2 + col]);
                cell.setTextColor(0xFFFFFFFF);
                cell.setTextSize(12);
                cell.setGravity(Gravity.CENTER);
                cell.setClickable(true);
                cell.setFocusable(true);
                GradientDrawable bg = new GradientDrawable();
                //面板是临时浮层，不跟随全局卡片透明度：深色底保证任何页面/视频上都读得清
                bg.setColor(0xCC262626);
                bg.setCornerRadius(ToolsUtil.dp2px(8));
                bg.setStroke(ToolsUtil.dp2px(1), 0x33FFFFFF);
                cell.setBackground(bg);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ToolsUtil.dp2px(44), 1f);
                lp.setMargins(gap, gap, gap, gap);
                cell.setLayoutParams(lp);
                rowView.addView(cell);
            }
            grid.addView(rowView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        //面板由明确的右边缘左滑触发，不存在“手指抖动误触”的问题；允许点外/返回关闭，
        //省掉底部「取消」占的一整行，2×2 四格才能完整落在圆内。
        grid.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AdaptiveDialog.Builder builder = new AdaptiveDialog.Builder(this)
                .setCancelable(true)
                .setView(grid)
                .setOnDismissListener(d -> quickSwipePanelShowing = false);
        Dialog dialog = builder.create();
        for (int row = 0; row < 2; row++) {
            LinearLayout rowView = (LinearLayout) grid.getChildAt(row);
            for (int col = 0; col < 2; col++) {
                final int which = row * 2 + col;
                rowView.getChildAt(col).setOnClickListener(v -> {
                    dialog.dismiss();
                    if (which == 0) openRecentWatched();
                    else if (which == 1) startActivity(new Intent(this, HistoryActivity.class));
                    else if (which == 2) startActivity(new Intent(this, WatchLaterActivity.class));
                    else if (which == 3) startActivity(new Intent(this, SearchActivity.class));
                });
            }
        }
        dialog.show();
        } catch (Throwable t) {
            quickSwipePanelShowing = false;
            Logu.e("quick", "快捷面板打开失败：" + t);
            MsgUtil.showMsg("快捷面板打开失败：" + t.getClass().getSimpleName());
        }
    }

    private void openRecentWatched() {
        CenterThreadPool.run(() -> {
            ArrayList<VideoCard> list = new ArrayList<>();
            ApiResult result = new ApiResult();
            Exception error = null;
            try {
                result = HistoryApi.getHistory(result, list);
            } catch (Exception e) {
                error = e;
            }
            final ApiResult finalResult = result;
            final Exception finalError = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalError != null || finalResult.code != 0) {
                    String msg = finalResult.message == null ? "" : finalResult.message;
                    MsgUtil.showMsg("获取最近观看失败" + (msg.isEmpty() ? "" : "：" + msg));
                    return;
                }
                VideoCard target = null;
                for (VideoCard card : list) {
                    if (card != null && card.aid > 0 && !"media_bangumi".equals(card.type)) {
                        target = card;
                        break;
                    }
                }
                if (target == null) {
                    MsgUtil.showMsg("没有最近观看记录");
                    return;
                }
                TerminalContext.getInstance().enterVideoDetailPage(
                        this, target.aid, target.bvid, "video");
            });
        });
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

    /**
     * 顶栏是否挂「渐隐黑」页头遮罩（2026-11-14 反馈：私信页/下载页效果好，全局化）。
     * 沉浸式页面（图片查看/直播/听歌）重写返回 false 排除；播放页直接继承 Activity 天然不受影响。
     */
    protected boolean titlebarFadeEnabled() {
        return true;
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
        //顶栏动作的「更多」收纳要在每次 onStart 都复核（批量/听歌等按钮可能晚于首帧才点亮）。
        if (pagename != roundAppliedOn) {
            roundAppliedOn = pagename;
            //顶栏标题溢出时跑马灯（1.3.3 反馈：私信页效果好评，全局加入）；
            //口径与 MarqueeTextView 完全一致，短标题不溢出不会滚动
            MarqueeTextView.applyTo(pagename);

            TextView clock = findViewById(R.id.timeText);
            pagename.setMaxLines(1);
            pagename.setEllipsize(TextUtils.TruncateAt.END);
            if (screenProfile != null && screenProfile.specialPagesRound) {
                if (clock == null) {
                    //布局没有 timeText（如投票/音频页旧版顶栏）：圆屏重排依赖时钟居中，
                    //缺它就跳过整套重排，下面仍要执行顶栏动作收纳
                    Logu.d("round", "skip (no timeText)");
                } else {
                    try {
                        ViewGroup.LayoutParams params = pagename.getLayoutParams();
                        //顶栏标题左右留白沿用原版 18% 内容宽
                        int paddingH = (int) (window_width * 0.18);
                        int paddingV = (int) (window_width * 0.03);
                        pagename.setPadding(paddingH, paddingV, paddingH, 0);
                        if (params instanceof RelativeLayout.LayoutParams) {
                            //时钟原先贴着 y=0，圆屏顶部会切掉 1dp；整体下移 2dp，标题跟着下移同样距离，
                            //两者相对间距不变
                            int topShift = ToolsUtil.dp2px(2);
                            RelativeLayout.LayoutParams clockParams = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            clockParams.addRule(RelativeLayout.CENTER_HORIZONTAL);
                            clockParams.topMargin = topShift;
                            clock.setLayoutParams(clockParams);
                            clock.setAlpha(0.85f);
                            clock.setTextSize(12);

                            RelativeLayout.LayoutParams pnParams = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            pnParams.addRule(RelativeLayout.CENTER_HORIZONTAL);
                            pnParams.topMargin = (int) (window_height * 0.01) + ToolsUtil.sp2px(12) + topShift;
                            pnParams.bottomMargin = (int) (window_height * 0.01);
                            pagename.setLayoutParams(pnParams);
                            pagename.setPadding(0, 0, ToolsUtil.dp2px(5), 0);

                            //「回首页」小房子原本锚在 timeText 左侧；圆屏把 timeText 和标题
                            //都改成居中后，它会压住标题左端的返回箭头。圆屏上顶栏两端本来就在
                            //圆弧外，直接收进底部「⋮」；非圆屏保持 XML 的原始位置。
                            View homeBtn = findViewById(R.id.home_btn);
                            if (homeBtn != null && homeBtn.getVisibility() == View.VISIBLE) {
                                homeBtn.setTag(R.id.round_overflow_hidden, Boolean.TRUE);
                                homeBtn.setVisibility(View.GONE);
                            }

                            //顶栏左右两端的动作按钮（刷新/回首页/批量/听歌…）在圆屏上落在圆弧外，
                            //再往下挪也放不进 68px 高的顶栏。统一在 setRound 末尾收进圆内「更多」按钮，
                            //这里不再逐个把按钮对齐到父容器左右。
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

        if (roundUi && roundContentInset()) {
            //没有顶栏的弹窗页（Dialog/Tutorial/Catch）在这里补几何安全内缩；
            //有顶栏的普通页已用空白行，applyRoundContentPadding 内部会跳过。
            applyRoundContentPadding();
            //顶栏动作在圆屏上收进圆内「更多」按钮
            refreshRoundTopbarOverflow();
        } else if (roundOverflowButton != null) {
            //自己管圆屏布局的全屏页（播放器/看图/短视频）不接管顶栏动作
            roundOverflowButton.setVisibility(View.GONE);
        }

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

    // ---------------------------------------------------------------- 圆屏顶栏「更多」

    /** 圆内「更多」按钮：32dp 视觉 + 48dp 触摸区，落在底部安全带（距底 3dp） */
    private View roundOverflowButton;
    private ViewGroup roundOverflowTop;
    private final ArrayList<View> roundOverflowActions = new ArrayList<>();
    private final ArrayList<String> roundOverflowLabels = new ArrayList<>();
    private boolean roundOverflowRefreshScheduled;

    private void ensureRoundOverflowButton() {
        if (roundOverflowButton != null || !(getWindow().getDecorView() instanceof ViewGroup)) return;
        final ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        TextView fab = new TextView(this);
        fab.setText("⋮");
        fab.setTextSize(20);
        fab.setTextColor(0xFFFFFFFF);
        fab.setGravity(Gravity.CENTER);
        fab.setContentDescription("更多操作");
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x66000000);
        bg.setStroke(ToolsUtil.dp2px(1), 0x40FFFFFF);
        fab.setBackground(bg);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ToolsUtil.dp2px(32), ToolsUtil.dp2px(32),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        //18% 底边距（384 下 68px）刚好容下 32dp 按钮 + 3dp 边距，不压列表最后一行
        lp.bottomMargin = ToolsUtil.dp2px(3);
        fab.setVisibility(View.GONE);
        fab.setOnClickListener(v -> showRoundOverflowMenu());
        decor.addView(fab, lp);
        roundOverflowButton = fab;
        //32dp 视觉按钮触摸区补到 48dp（Wear 最小点击目标），视觉不变
        decor.post(() -> {
            if (roundOverflowButton == null) return;
            Rect hit = new Rect();
            roundOverflowButton.getHitRect(hit);
            int expand = ToolsUtil.dp2px(8);
            hit.inset(-expand, -expand);
            decor.setTouchDelegate(new TouchDelegate(hit, roundOverflowButton));
        });
    }

    private void refreshRoundTopbarOverflow() {
        ViewGroup top = findViewById(R.id.top);
        if (top == null) {
            if (roundOverflowButton != null) roundOverflowButton.setVisibility(View.GONE);
            return;
        }
        ensureRoundOverflowButton();
        if (top != roundOverflowTop) {
            roundOverflowTop = top;
            top.addOnLayoutChangeListener((v, left, topEdge, right, bottom,
                                           oldLeft, oldTop, oldRight, oldBottom) ->
                    scheduleRoundOverflowRefresh());
        }
        scheduleRoundOverflowRefresh();
    }

    private void scheduleRoundOverflowRefresh() {
        if (roundOverflowRefreshScheduled) return;
        final ViewGroup top = roundOverflowTop;
        if (top == null) return;
        roundOverflowRefreshScheduled = true;
        top.post(() -> {
            roundOverflowRefreshScheduled = false;
            collectRoundOverflowActions();
        });
    }

    /**
     * 把顶栏里落到圆弧外的可见动作收进「更多」。
     *
     * <p>只收 clickable 的子 View，pageName/timeText 按引用排除；已经收过的按钮用 tag 记住，
     * 避免 onStart 复核时把"自己收走的 GONE"当成"页面隐藏"而丢出菜单。
     */
    private void collectRoundOverflowActions() {
        ViewGroup top = roundOverflowTop;
        if (top == null) return;
        TextView pageName = findViewById(R.id.pageName);
        TextView clock = findViewById(R.id.timeText);
        View decor = getWindow().getDecorView();
        int screenW = decor.getWidth();
        int screenH = decor.getHeight();
        if (screenW <= 0 || screenH <= 0) return;
        int cx = screenW / 2;
        int cy = screenH / 2;
        int radius = RoundGeometry.radius(screenW, screenH);
        float tolerance = ToolsUtil.dp2px(2);

        ArrayList<View> actions = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        for (int i = 0; i < top.getChildCount(); i++) {
            View child = top.getChildAt(i);
            if (child == pageName || child == clock || child == roundOverflowButton) continue;
            boolean hiddenByUs = Boolean.TRUE.equals(child.getTag(R.id.round_overflow_hidden));
            if (child.getVisibility() != View.VISIBLE && !hiddenByUs) continue;
            if (!child.isClickable()) continue;
            if (hiddenByUs) {
                actions.add(child);
                labels.add(roundOverflowLabel(child, labels.size()));
                continue;
            }
            Rect rect = new Rect();
            if (!child.getGlobalVisibleRect(rect) || rect.isEmpty()) continue;
            if (RoundGeometry.maxCornerDepth(rect, cx, cy, radius) > tolerance) {
                actions.add(child);
                labels.add(roundOverflowLabel(child, labels.size()));
            }
        }

        //页面后来把某个动作放到圆内（或自己隐藏了）时，清掉"我们收走"的标记，不强行改可见性
        for (View old : roundOverflowActions) {
            if (!actions.contains(old)) old.setTag(R.id.round_overflow_hidden, null);
        }
        for (View action : actions) {
            action.setTag(R.id.round_overflow_hidden, Boolean.TRUE);
            if (action.getVisibility() == View.VISIBLE) action.setVisibility(View.GONE);
        }

        boolean changed = actions.size() != roundOverflowActions.size();
        if (!changed) {
            for (int i = 0; i < actions.size(); i++) {
                if (actions.get(i) != roundOverflowActions.get(i)
                        || !labels.get(i).equals(roundOverflowLabels.get(i))) {
                    changed = true;
                    break;
                }
            }
        }
        if (changed) {
            roundOverflowActions.clear();
            roundOverflowActions.addAll(actions);
            roundOverflowLabels.clear();
            roundOverflowLabels.addAll(labels);
        }
        if (roundOverflowButton != null) {
            roundOverflowButton.setVisibility(roundOverflowActions.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private String roundOverflowLabel(View view, int index) {
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (!TextUtils.isEmpty(text)) return text.toString();
        }
        CharSequence desc = view.getContentDescription();
        if (!TextUtils.isEmpty(desc)) return desc.toString();
        return "操作 " + (index + 1);
    }

    private void showRoundOverflowMenu() {
        if (roundOverflowActions.isEmpty()) return;
        final ArrayList<View> actions = new ArrayList<>(roundOverflowActions);
        //标签现场取：批量按钮会从「批量」变成「取消/删除(n)」，用收集时的旧标签会误导
        String[] labels = new String[actions.size()];
        for (int i = 0; i < actions.size(); i++) labels[i] = roundOverflowLabel(actions.get(i), i);
        AdaptiveDialog.Builder builder = new AdaptiveDialog.Builder(this)
                .setTitle("页面操作")
                //与私信长按菜单同一口径：小弹窗不允许点外/返回误取消
                .setCancelable(false);
        builder.setItems(labels, (dialog, which) -> {
                    dialog.dismiss();
                    if (which >= 0 && which < actions.size()) actions.get(which).performClick();
                })
                .setNegativeButton("取消", null);
        builder.show();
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
        if (!(this instanceof InstanceActivity)) setTopbarExit();
        setRound();
        //每次回到前台都补一次（幂等）：装饰层若被系统摘掉/重建，这里能把它补回去
        installAmbient();
        if (eventBusEnabled() && !eventBusInit) {
            EventBus.getDefault().register(this);
            eventBusInit = true;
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
    protected void onDestroy() {
        if (isRestorablePage()) ResumePageUtil.pop(this, resumeToken);
        //胶囊随页面销毁停止轮询（音频播放本身由 Service 承担，不受影响）
        if (audioCapsuleHandler != null) {
            audioCapsuleHandler.removeCallbacksAndMessages(null);
            audioCapsuleHandler = null;
        }
        audioCapsuleRefresh = null;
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
        //挂到内容容器上而不是 DecorView：内容容器带着「界面边距」的 padding，提示条才会跟着内缩，
        //不会掉进圆屏设备的下巴里（DecorView 现在没有 padding 了，见 applyContentPadding）
        View host = findViewById(android.R.id.content);
        //贴弧列表随圆屏回退一并移除（1.4.2 口径）：容器 padding 不会被清零，提示条无需补余量
        int bottomInset = 0;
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
        setAmbientBreathing(true); //加载期间氛围背景呼吸，内容就绪后停止
        new AsyncLayoutInflaterX(this).inflate(id, null, (view, layoutId, parent) -> {
            //低配设备 inflate 期间页面可能已被销毁，对已销毁窗口 setContentView 会崩
            if (isDestroyed()) return;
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

    @Override
    public void startActivityForResult(Intent intent, int requestCode) {
        try {
            super.startActivityForResult(intent, requestCode);
            applyNoTransition();
        } catch (ActivityNotFoundException e) {
            handleActivityNotFound(intent);
        }
    }

    @Override
    public void startActivityForResult(Intent intent, int requestCode, @Nullable Bundle options) {
        try {
            super.startActivityForResult(intent, requestCode, options);
            applyNoTransition();
        } catch (ActivityNotFoundException e) {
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

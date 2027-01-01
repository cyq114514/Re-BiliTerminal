package com.RobinNotBad.BiliClient.activity.player;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.appcompat.widget.AppCompatImageButton;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.HighEnergyProgressBar;
import com.RobinNotBad.BiliClient.ui.widget.TextClock;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * qookie 播放器样式 —— 圆形表盘 HUD（对应图纸 11-播放器 / 14-播放器）。
 *
 * <p>严格按图纸比例：圆心(220,220)、圆屏 R=175、默认按钮轨道 ORBIT=135、按钮半径 BTN_R=24。
 * 圆屏外圆就是屏幕边界——缩放基准取圆屏直径 2R=350（不是 viewBox 440），本 View 不绘制外圆。
 *
 * <p>所有点击通过 {@link QookieActions} 回调给 {@link PlayerActivity} 复用既有播放逻辑，
 * 本 View 只负责「画」与「布局」，不持有播放器状态。
 *
 * <p>本批新增：三个「随心按钮」（右上/左下/右下加号，右下默认=菜单）可分别开关与绑定功能；
 * 圆周按钮顺序与显隐可由顺序串配置；「更多」菜单显示全部功能（不再因随心按钮已绑定而剔除），
 * 其中分P/自动续播仅在分P视频显示、分段跳转仅在有分段的视频显示；
 * 直播态默认布局（右上详情/左下发弹幕/右下弹幕开关）；顶部时间胶囊可点（无/退出/详情）；
 * 按钮背景透明度可调（播放键免疫、始终不透明）；长按播放键呼出定时关闭；
 * 锁定后锁头 2 秒自动隐藏，点画面可临时唤出解锁；展开区整片可丝滑滚动且滚动时暂停自动隐藏。
 */
public class QookieHudView extends FrameLayout implements ThemeManager.OnThemeChangedListener {

    // ---------- 图纸基准 ----------
    private static final float DR = 175f;       // 圆屏半径 R（外圆即屏幕边界，不绘制）
    public static final float DSIDE = 2 * DR;   // 缩放基准=圆屏直径 350
    /** Preserve the original radius. Larger values, including 148, are explicit user choices. */
    public static final float DORBIT = 135f;
    // At the smallest radius the 21° chord is >48 (button diameter); the maximum leaves
    // the original physical circle clear even after pixel rounding.
    public static final float ORBIT_MIN = 135f, ORBIT_MAX = 150f;
    private static final float DBTN = 24f;      // 按钮半径 BTN_R
    private static final float DCAP = 38f;      // 顶部时间胶囊厚度
    /** 进度条半宽：加长到 88（原 78），两端仍在下侧随心按钮内缘之内不碰按钮。 */
    private static final float DBAR = 88f;

    // ---------- 随心按钮/圆周按钮可绑定功能（下标即 SP 存储值） ----------
    // 关键：0~16 为历史既有下标，绝不重排（老用户已存映射必须保持有效）。
    // 本批新增「自动续播(17)」「视频分段跳转(18)」只追加在末尾。
    public static final String[] PLUS_ACTIONS = {
            "展开更多菜单", "播放/暂停", "音量+", "音量-", "快进10秒", "快退10秒",
            "弹幕开关", "字幕", "循环", "定时关闭", "跳转时间", "视频详情", "锁定屏幕", "退出播放",
            "倍速", "发弹幕", "分P/选集", "自动续播", "视频分段跳转", "进度快进/快退"
    };
    public static final int ACT_MORE = 0, ACT_PLAY = 1, ACT_VOL_UP = 2, ACT_VOL_DOWN = 3,
            ACT_SEEK_FWD = 4, ACT_SEEK_BACK = 5, ACT_DANMAKU = 6, ACT_SUBTITLE = 7,
            ACT_LOOP = 8, ACT_SLEEP = 9, ACT_JUMP = 10, ACT_INFO = 11, ACT_LOCK = 12, ACT_BACK = 13,
            ACT_SPEED = 14, ACT_SEND = 15, ACT_PAGE = 16, ACT_AUTONEXT = 17, ACT_VIEWPOINT = 18,
            ACT_SEEK_PANEL = 19;

    /**
     * 「随心按钮」可选择绑定的功能值：从 {@link #PLUS_ACTIONS} 中剔除
     * 播放/暂停(1)、音量+(2)、音量-(3)、快进10秒(4)、快退10秒(5)、锁定屏幕(12)。
     * 本轮：退出播放(13, ACT_BACK)重新加入可选（用户要求左上随心按钮功能里能选、默认退出播放）。
     * 注意：这里只过滤「可供用户选择」的项，绝不改动 PLUS_ACTIONS 的下标——
     * 下标即 SP 存储值，老用户已保存的下标必须保持有效。
     */
    public static final int[] SELECTABLE_PLUS_VALUES = {
            ACT_MORE, ACT_DANMAKU, ACT_SUBTITLE, ACT_LOOP, ACT_SLEEP, ACT_JUMP,
            ACT_INFO, ACT_SPEED, ACT_SEND, ACT_PAGE, ACT_AUTONEXT, ACT_VIEWPOINT,
            ACT_SEEK_PANEL, ACT_BACK
    };
    public static String[] selectablePlusLabels() {
        String[] out = new String[SELECTABLE_PLUS_VALUES.length];
        for (int i = 0; i < SELECTABLE_PLUS_VALUES.length; i++)
            out[i] = PLUS_ACTIONS[SELECTABLE_PLUS_VALUES[i]];
        return out;
    }

    public static final int DEFAULT_PLUS_ACTION = ACT_DANMAKU;       // 右上默认弹幕开关
    public static final int DEFAULT_PLUS_ACTION_BOTTOM = ACT_SPEED;   // 左下默认倍速
    public static final int DEFAULT_PLUS_ACTION_RIGHT = ACT_MORE;     // 右下默认菜单
    /** 左上按钮(-142°)为第4个随心按钮，默认退出播放（用户更正）。退出也可点顶部标题触发。 */
    public static final int DEFAULT_PLUS_ACTION_LEFT = ACT_BACK;

    /** 圆周按钮 id（顺序串使用），与角度槽位一一对应。 */
    public static final String[] BUTTON_IDS = {
            "back", "plusTop", "menu", "volAdd", "play", "volCut", "plusBottom", "lock"
    };
    /** 每个按钮的中文名（对照表用）。 */
    public static final String[] BUTTON_NAMES = {
            "左上随心按钮", "右上随心按钮", "右下随心按钮(菜单)", "音量+", "播放/暂停", "音量-", "左下随心按钮", "锁定"
    };
    /** 图纸角度槽位（顺序串第 i 个按钮落到第 i 个角度）。 */
    private static final float[] BUTTON_SLOT_ANGLES = {-142f, -38f, 38f, 64f, 90f, 116f, 142f, 180f};
    /** Shared with the editor so dragging always targets the same physical slots. */
    public static float slotAngle(int slot) { return BUTTON_SLOT_ANGLES[slot]; }
    /** Only the canonical 180° lock may move away from the left More track.
     * Reordered lock/fixed slots retain their configured logical geometry. */
    public static float lockDisplayAngle(float logicalAngle, boolean moreLeft, boolean zeroOccupied) {
        return moreLeft && logicalAngle == 180f && !zeroOccupied ? 0f : logicalAngle;
    }
    /** 按短边尺寸换算按钮轨道半径（默认轨道），供布局编辑器的预览板与真机拖动复用同一几何。 */
    public static float orbitRadius(float side) { return orbitRadius(DORBIT, side); }

    /** 把按钮轨道半径夹到安全区间；纯函数供单测。 */
    public static float clampOrbitUnits(float units) {
        if (Float.isNaN(units)) return DORBIT;
        return Math.max(ORBIT_MIN, Math.min(ORBIT_MAX, units));
    }

    /** 按指定轨道半径（图纸单位）与短边尺寸换算像素轨道半径。 */
    public static float orbitRadius(float orbitUnits, float side) {
        return side * clampOrbitUnits(orbitUnits) / DSIDE;
    }

    /** 默认顺序串（缺省时全部按钮按默认顺序显示）。 */
    public static final String DEFAULT_BUTTON_ORDER = "back,plusTop,menu,volAdd,play,volCut,plusBottom,lock";

    /** 直播态三个加号默认功能：右上详情、左下发弹幕、右下弹幕开关。 */
    private static final int LIVE_TOP = ACT_INFO, LIVE_BOTTOM = ACT_SEND, LIVE_RIGHT = ACT_DANMAKU;

    /** 顶部胶囊点击：0=无，1=退出，2=视频详情。 */
    public static final int CAP_NONE = 0, CAP_EXIT = 1, CAP_INFO = 2;

    /** 动作回调宿主（PlayerActivity 实现）。 */
    public interface QookieActions {
        void qookiePlayPause();
        void qookieVolumeUp();
        void qookieVolumeDown();
        void qookieSeekForward();
        void qookieSeekBack();
        void qookieToggleDanmaku();
        void qookieSendDanmaku();
        void qookieToggleSubtitle();
        void qookieToggleLoop();
        void qookieSleepTimer();
        void qookieJumpTime();
        default void qookieVideoPoll() {}
        default void qookieInteractionBacktrack() {}
        void qookieShowInfo();
        void qookieToggleLock();
        void qookieBack();
        void qookieToggleMore();
        void qookieSpeed();
        void qookiePageSelector();
        /** 自动续播开关（复用播放器既有 toggleAutoNext）。 */
        void qookieAutoNext();
        /** 视频分段跳转面板（复用播放器既有分段选择卡片）。 */
        void qookieViewPoint();
        /** 旋转屏幕（复用播放器旋转按钮）。 */
        void qookieRotate();
        /** 清晰度选择（复用播放器清晰度按钮）。 */
        void qookieQuality();
        /** 投屏（复用播放器投屏入口；直播/本地/第三方源由宿主提示不支持）。 */
        default void qookieCast() {}
        /** 顶部胶囊点击操作（由配置决定具体动作）。 */
        void qookieCapAction();
        /** 展开区滚动开始/结束：用于暂停/恢复控制栏自动隐藏。 */
        void qookieScrollActive(boolean active);
        /** 长按音量键呼出无极调音面板（与旧版播放键一致）。 */
        void qookieVolumeLongPress();
    }

    private QookieActions actions;
    private boolean moreOpened = false;
    /** 「更多」展开弧显示在左侧还是右侧：false=右（默认，历史行为），true=左。 */
    private boolean moreSideLeft = false;
    /** 左侧「进度快进/快退」面板是否展开（与右侧 more 对称，仅 2 个按钮、不滚动）。 */
    private boolean seekPanelOpened = false;
    /** 展开左侧进度面板时是否盖住锁定按钮（锁头在 180°，两按钮在其两侧 ±17°）。 */
    private boolean seekPanelHidesLock = false;
    private boolean isLocked = false;
    private boolean liveMode = false;
    private boolean playbackButtonHidden;

    // 绘图
    private final Paint arcFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int cx, cy, radius, orbitR, btnR;
    /** 当前按钮轨道半径（图纸单位），默认 {@link #DORBIT}，可在播放器设置中调节。 */
    private float orbitUnits = DORBIT;

    // 圆周按钮
    private ImageButton btnBack, btnPlusTop, btnVolCut, btnPlay, btnVolAdd, btnMenu,
            btnPlusBottom, btnLock;
    /** 全部圆周按钮按 id 索引，便于顺序串/显隐配置（与 BUTTON_IDS 对应）。 */
    private final ImageButton[] orbitButtons = new ImageButton[BUTTON_IDS.length];

    // 「更多」展开弧槽：5 槽（2 缓冲 + 3 可见），对称布置在 ±38° 的固定按钮之间
    // 测33：间隔 17°→19°、渐隐 17~21°→19~24°；
    // 测35：19° 的弧长(约 45px)仍小于按钮直径(48px)，按钮依旧贴在一起——间隔再加到 23°
    //（弧长约 54px，留出 ~6px 空隙）。
    // 测35b（用户反馈「还隔着一个按钮就没消失」）：渐隐窗口 23~28°→26~33°。
    // 原先按钮滚到 28° 就没了，距 38° 弧边还差 10°（约半个按钮）；后移到 33° 后，
    // 按钮要滚到更贴弧边才消失，滚动中「旧按钮已没、新按钮未出」的空档从 28° 缩到 33°。
    // 33° 距固定键 38° 仍留 5°，不会盖住固定按钮；判定区见 SLOT_EDGE_TO_FIXED_GAP。
    // 测36（用户反馈「第一个按钮和上方按钮重叠、让它从中间开始」）：整组槽位偏移半槽 +11.5°，
    // 默认展开时按钮落在 ±11.5°（两槽中间）而非 ±23°——最上按钮距固定键 -38° 从 15° 拉到
    // 26.5°（弧距 62px > 按钮直径 48px），静止不再重叠；间距仍 23°、滚动/末项可达不变。
    // 代价：默认可见居中两颗（±11.5°），第三颗在 34.5° 超出渐隐终点自动隐藏，滚动时再出现。
    // 本轮（用户反馈「让右侧更多列表按钮间空隙小一些，但不要贴上」）：间隔 23°→21°、
    // 渐隐窗口 26~33°→25~31°、半槽偏移由 ±11.5° 收到 ±10.5°。
    // 21° 弧长 = 148 × 21° ≈ 54.2，仍大于按钮直径 48，留约 6 单位空隙不会贴上；
    // 第 4 槽基准角 31.5° ≥ 渐隐终点 31°，默认仍只显示居中两颗，滚动时再自然出现。
    private static final float[] MORE_SLOT_ANGLES = {-31.5f, -10.5f, 10.5f, 31.5f, 52.5f};
    private static final int MORE_VISIBLE = 3;
    private static final int MORE_SLOT_COUNT = MORE_SLOT_ANGLES.length;
    private static final float SLOT_STEP_DEG = 21f;
    private static final float SLOT_FADE_START = 25f;
    private static final float SLOT_FADE_END = 31f;
    /** 滚动判定环带的最小径向厚度：渐隐角加大后 fixedLimit 可能为负，保底避免判定区退化到 1px 无法滚动。 */
    private static final int SLOT_RADIUS_MIN = 8;
    private static final double SLOT_EDGE_TO_FIXED_GAP = Math.sin(Math.toRadians(38))
            - Math.sin(Math.toRadians(SLOT_FADE_END));
    private static final double SLOT_MIN_VERTICAL_STEP = Math.sin(Math.toRadians(SLOT_FADE_END))
            - Math.sin(Math.toRadians(SLOT_FADE_END - SLOT_STEP_DEG));

    /**
     * 相邻弧槽在轨道上的弧长（纯算术，供单测钉死「按钮之间确有空隙」）。
     * 按钮直径 = 2 * btnR；弧长需明显大于直径，展开时按钮才不会挤在一起。
     */
    static double slotArcLength(int orbitRadius) {
        return orbitRadius * Math.toRadians(SLOT_STEP_DEG);
    }

    /**
     * 槽内按钮在某绝对角度处的渐隐透明度（纯算术，供单测钉死「滚到更靠边才消失」）。
     * 角度 |a| <= FADE_START 完全显示，>= FADE_END 完全消失，之间线性渐隐。
     */
    static float slotFadeAlpha(float absAngleDeg) {
        return Math.max(0f, Math.min(1f,
                (SLOT_FADE_END - Math.abs(absAngleDeg)) / (SLOT_FADE_END - SLOT_FADE_START)));
    }

    //测29：收缩「更多」展开区滚动判定矩形。此前用 -52°~60° + orbitR±2btnR 的外接矩形，
    //几乎覆盖右侧半个屏幕（误触严重）。收紧到弧槽实际占据的 ±36°、半径 orbitR±1.3*slotRadius，
    //让判定区贴近按钮本身；按钮之间仍无缝可滚，但右半屏空白不再误判。
    static final float SCROLL_OVERLAY_ANGLE_DEG = 36f;
    static final float SCROLL_OVERLAY_RADIUS_FACTOR = 1.3f;

    /**
     * 滚动判定矩形（纯算术，供单测钉住判定区收缩）：返回 [left, top, width, height]。
     * cx/cy 圆心，orbitR 轨道半径，slotRadius 单个弧槽按钮半径。
     */
    static int[] scrollOverlayRect(int cx, int cy, int orbitR, int slotRadius) {
        double lo = Math.toRadians(-SCROLL_OVERLAY_ANGLE_DEG);
        double hi = Math.toRadians(SCROLL_OVERLAY_ANGLE_DEG);
        int rIn = (int) (orbitR - slotRadius * SCROLL_OVERLAY_RADIUS_FACTOR);
        int rOut = (int) (orbitR + slotRadius * SCROLL_OVERLAY_RADIUS_FACTOR);
        int left = (int) (cx + rIn * Math.cos(hi));
        int right = (int) (cx + rOut);
        int top = (int) (cy + rOut * Math.sin(lo));
        int bottom = (int) (cy + rOut * Math.sin(hi));
        return new int[]{left, top, Math.max(1, right - left), Math.max(1, bottom - top)};
    }
    /**
     * 角度左右镜像（纯函数，供单测钉死）：右侧角度 a 关于竖直轴翻转到左侧 = 180° - a。
     * 例：0°（正右）→180°（正左）；-38°→218°；38°→142°。归一化到 [-180,180] 便于比较。
     */
    static float mirrorAngleIfLeft(float angleDeg, boolean left) {
        if (!left) return angleDeg;
        float mirrored = 180f - angleDeg;
        while (mirrored > 180f) mirrored -= 360f;
        while (mirrored < -180f) mirrored += 360f;
        return mirrored;
    }

    /**
     * 判定矩形左右镜像（纯函数）：把右侧展开区的 [left,top,w,h] 以圆心 cx 翻到左侧。
     * 镜像后 left' = 2*cx - (left + width)，宽度不变。传 sideLeft=false 时原样返回。
     */
    static int[] mirrorRectX(int[] rect, int cx, boolean sideLeft) {
        if (!sideLeft || rect == null || rect.length < 4) return rect;
        return new int[]{2 * cx - (rect[0] + rect[2]), rect[1], rect[2], rect[3]};
    }

    private ImageButton[] moreSlots;
    //左侧进度面板：与右侧弧槽镜像的 2 个按钮（快进/快退 n 秒），只有两项、不滚动。
    //测32：移到锁定按钮（180°）两侧 ±17°，展开时盖住锁头——即 163°/-163°（等价于 197°）。
    //槽位顺序：SEEK_BACK 在下方 163°（逆时针向 -180°），SEEK_FWD 在上方 -163°（顺时针向 -180°）。
    private static final float[] SEEK_SLOT_ANGLES = {163f, -163f};
    private static final int SEEK_BACK = 0, SEEK_FWD = 1;
    private ImageButton[] seekSlots;
    private final float[] seekSlotAngles = new float[SEEK_SLOT_ANGLES.length];
    /** 供单测/外部读取的只读副本：左侧进度面板槽位角度（锁头两侧 ±17°）。 */
    public static float[] seekSlotAngles() { return SEEK_SLOT_ANGLES.clone(); }
    private final float[] slotAngles = new float[MORE_SLOT_COUNT];
    /** 槽位当前绑定的功能缓存：滚动逐帧只在「功能真的变了」时才重设图标/背景，
     * 避免每帧 setImageResource + setBackgroundResource 造成图标抖动、抽搐。 */
    private final int[] slotBoundIdx = new int[MORE_SLOT_COUNT];
    private final MoreAction[] slotBoundAction = new MoreAction[MORE_SLOT_COUNT];
    /** 更多菜单当前实际功能项（显示全部功能，仅按分P/分段/直播态门控）。 */
    private final List<MoreAction> moreActions = new ArrayList<>();
    private static final int[] MORE_ICONS = {R.drawable.icon_info, R.drawable.send,
            R.drawable.icon_subtitle, R.drawable.icon_loop, R.drawable.icon_time,
            R.drawable.icon_jump_time, R.drawable.icon_folder,
            R.drawable.icon_auto_next_off, R.drawable.icon_folder,
            //测28新增：弹幕开关/旋转沿用旧矢量；测31清晰度改用专用 HD 图标
            //（原来是 icon_menu 三横线，和右下角「更多」按钮图标完全撞车）
            R.drawable.icon_danmaku_toggle, R.drawable.icon_rotate, R.drawable.icon_quality_hd,
            R.drawable.icon_cast};
    private float moreScroll = 0f;
    private boolean interactionBacktrackAvailable;
    private float moreScrollMax() { return (float) Math.max(0, moreActions.size() - 1); }
    private float scrollDownY = -1f;
    private boolean scrollMoved = false;
    /** 覆盖整个展开弧区的透明滚动层：空白处也能滚，不打断。 */
    private View scrollOverlay;

    private TextClock textClock;
    private TextView textBattery;
    private boolean clockShown = true;
    /** 观看人数是否允许显示：跟随播放页「显示实时人数」开关（默认关），关时 HUD 不显示人数。 */
    private boolean onlineShown = false;
    private HighEnergyProgressBar seekBar;
    private TextView textProgress, textOnline;
    private int lastOnlineLayoutWidth = -1;
    /** 覆盖整条顶部胶囊弧的透明点击层：让点胶囊空白处（不只是时间/电量文字）也算点击。 */
    private View capHitArea;
    /** 用户正在拖动进度条：此时下方文字显示手指落点，播放 tick 不覆盖文字与 thumb。 */
    private boolean userSeeking = false;
    /** 缓存总时长文本（从 setProgressText 的 "当前/总" 中提取），供拖动落点复用同一格式。 */
    private String seekTotalText = "00:00";
    /** 播放 tick 去重：每 250ms 推送同一组值时不再 setText/requestLayout/重建 drawable。 */
    private Boolean lastPlaying = null;
    private String lastProgressText = null;
    private String lastOnlineText = null;
    private boolean lastOnlineVisible = false;
    private String lastBatteryText = null;

    private int plusTopAction = DEFAULT_PLUS_ACTION;
    private int plusBottomAction = DEFAULT_PLUS_ACTION_BOTTOM;
    private int plusRightAction = DEFAULT_PLUS_ACTION_RIGHT;
    private int plusLeftAction = DEFAULT_PLUS_ACTION_LEFT;
    private boolean plusTopEnable = true, plusBottomEnable = true, plusRightEnable = true;
    private boolean plusLeftEnable = true;
    private boolean lockBtnEnable = true;
    /** 当前视频是否有分P：非分P视频在「更多」里隐藏分P项。由宿主按选集按钮可见性传入。 */
    private boolean pageAvailable = true;
    /** 当前视频是否有分段：无分段视频隐藏分段跳转项。由宿主按分段数据是否加载成功传入。 */
    private boolean viewpointAvailable = true;
    private int capAction = CAP_EXIT;   //本轮：点顶部标题默认=返回
    private int bgAlpha = 100; // 0~100
    private String buttonOrder = ""; // 空=全部按钮默认顺序
    /** 「更多」菜单顺序串（逗号分隔 id）与隐藏集合，来自设置页配置。 */
    private String moreOrder = "";
    private final Set<String> moreHidden = new HashSet<>();

    private final boolean[] toggleStates = new boolean[PLUS_ACTIONS.length];
    private boolean isToggleAction(int action) {
        //自动续播是真正的开关（需同步开/关态）；分段跳转是一次性动作（弹出面板），非开关。
        return action == ACT_DANMAKU || action == ACT_SUBTITLE || action == ACT_LOOP
                || action == ACT_AUTONEXT;
    }
    private int moreActionToPlus(MoreAction ma) {
        switch (ma) {
            case SUBTITLE: return ACT_SUBTITLE;
            case LOOP: return ACT_LOOP;
            case INFO: return ACT_INFO;
            case SEND: return ACT_SEND;
            case SLEEP: return ACT_SLEEP;
            case JUMP: return ACT_JUMP;
            case PAGE: return ACT_PAGE;
            case AUTONEXT: return ACT_AUTONEXT;
            case VIEWPOINT: return ACT_VIEWPOINT;
            case DANMAKU: return ACT_DANMAKU;
            default: return -1;
        }
    }

    public QookieHudView(Context context) { super(context); init(); }
    public QookieHudView(Context context, AttributeSet attrs) { super(context, attrs); init(); }
    public QookieHudView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr); init();
    }

    private void init() {
        setClipChildren(false);
        setWillNotDraw(false);

        arcFillPaint.setStyle(Paint.Style.FILL);
        arcStrokePaint.setStyle(Paint.Style.STROKE);
        //轨道半径来自播放器设置（默认 135，夹取 135~150）；不随主题/按钮显隐变化
        orbitUnits = clampOrbitUnits(SharedPreferencesUtil.getFloat(
                SharedPreferencesUtil.PLAYER_QOOKIE_ORBIT_RADIUS, DORBIT));
        arcStrokePaint.setStrokeWidth(DesignTokens.STROKE_HAIRLINE_DP * getResources().getDisplayMetrics().density);
        arcStrokePaint.setStrokeJoin(Paint.Join.ROUND);

        btnBack = makeButton(iconForAction(DEFAULT_PLUS_ACTION_LEFT));
        btnPlusTop = makeButton(R.drawable.icon_plus_qookie);
        btnVolCut = makeButton(R.drawable.icon_sound_cut);
        //播放键沿用新版播放器的圆形实底和播放/暂停图标。
        btnPlay = makeButton(R.drawable.player_icon_pause);
        btnVolAdd = makeButton(R.drawable.icon_sound_add);
        btnMenu = makeButton(R.drawable.icon_menu); // 右下按钮（默认菜单）：三横线图标
        btnPlusBottom = makeButton(R.drawable.icon_plus_qookie);

        //左上按钮(-142°)本轮改为第4个随心按钮；返回改由点顶部标题承担（默认胶囊动作=退出）。
        btnBack.setOnClickListener(v -> performPlus(effectiveLeftAction()));
        //长按音量键呼出无极调音（与旧版播放键长按定时一致），返回 true 消费，避免松手再触发音量±
        btnVolCut.setOnLongClickListener(v -> { call(QookieActions::qookieVolumeLongPress); return true; });
        btnVolAdd.setOnLongClickListener(v -> { call(QookieActions::qookieVolumeLongPress); return true; });
        btnVolCut.setOnClickListener(v -> call(QookieActions::qookieVolumeDown));
        btnPlay.setOnClickListener(v -> {
            if (suppressPlayClick) { suppressPlayClick = false; return; }
            call(QookieActions::qookiePlayPause);
        });
        // 长按播放键 → 定时关闭（返回 true 消费，避免松手再次触发单击）
        btnPlay.setOnLongClickListener(v -> {
            suppressPlayClick = true;
            call(QookieActions::qookieSleepTimer);
            return true;
        });
        btnVolAdd.setOnClickListener(v -> call(QookieActions::qookieVolumeUp));
        //随心按钮点击必须走「当前生效功能」：直播态用 LIVE_* 覆盖，普通态用用户配置。
        //此前 onClick 固定用 plusXxxAction，导致直播态图标变了、点击仍是普通视频功能。
        btnMenu.setOnClickListener(v -> performPlus(effectiveRightAction()));
        btnPlusTop.setOnClickListener(v -> performPlus(effectiveTopAction()));
        btnPlusBottom.setOnClickListener(v -> performPlus(effectiveBottomAction()));

        btnLock = new CenteredIconButton(getContext());
        //锁定按钮：纯锁头图标，无圆形按钮背景（用户要求：就是一个锁头图标）
        //注意：不要用 setBackgroundResource(circle)+mutate(alpha=0) 再配合 SRC_IN 滤镜——
        //ImageButton 的 colorFilter 会连背景一起染色，且 alpha=0 的背景参与 SRC_IN 计算会
        //把图标几乎吃光，只剩一个小点。这里背景用纯透明色，图标用 tint 单独着色。
        btnLock.setBackgroundColor(Color.TRANSPARENT);
        btnLock.setImageResource(R.drawable.icon_lock);
        btnLock.setScaleType(ImageButton.ScaleType.FIT_CENTER);
        btnLock.setPadding(dp(5), dp(5), dp(5), dp(5)); //留白，锁头图标居中不贴边
        btnLock.setOnClickListener(v -> call(QookieActions::qookieToggleLock));

        orbitButtons[0] = btnBack; orbitButtons[1] = btnPlusTop; orbitButtons[2] = btnMenu;
        orbitButtons[3] = btnVolAdd; orbitButtons[4] = btnPlay; orbitButtons[5] = btnVolCut;
        orbitButtons[6] = btnPlusBottom; orbitButtons[7] = btnLock;

        // 「更多」弧槽：轻点执行功能；滚动交给覆盖整区的 scrollOverlay
        moreSlots = new ImageButton[MORE_SLOT_COUNT];
        for (int i = 0; i < MORE_SLOT_COUNT; i++) {
            ImageButton b = makeButton(MORE_ICONS[0]);
            b.setVisibility(View.GONE);
            b.setTag(i);
            attachScrollGesture(b); // 弧槽按钮本身也能滚动（覆盖 makeButton 的按压监听，内部已含缩放反馈）
            b.setOnClickListener(v -> {
                int idx = (int) v.getTag();
                if (idx >= 0 && idx < moreActions.size()) triggerMore(moreActions.get(idx));
            });
            moreSlots[i] = b;
        }

        // 覆盖整个展开弧区的透明滚动层：手势挂这里，空白处也能滚
        scrollOverlay = new View(getContext());
        scrollOverlay.setBackgroundColor(Color.TRANSPARENT);
        scrollOverlay.setClickable(true); // 关键：可点击才会成为 touch target，手指划出区域仍能收到 MOVE/UP
        attachScrollGesture(scrollOverlay);
        scrollOverlay.setVisibility(View.GONE);

        // 左侧「进度快进/快退」面板：与右侧 more 弧槽对称的 2 个按钮，只有两项、不滚动。
        // 秒数由宿主 seekBySeconds 读取「快进快退秒数」设置（player_doubletap_seek_seconds）。
        seekSlots = new ImageButton[SEEK_SLOT_ANGLES.length];
        for (int i = 0; i < seekSlots.length; i++) {
            //关键（测32）：此前 seekSlotAngles 声明后从未赋值，数组全为 0，
            //两个按钮实际都堆在 0°（正右），而非左侧锁头两侧。这里补上初始化。
            seekSlotAngles[i] = SEEK_SLOT_ANGLES[i];
            //测33：快退/快进改用双三角加竖线图标（⏮/⏭），不再是单三角箭头
            ImageButton b = makeButton(i == SEEK_BACK
                    ? R.drawable.icon_fast_rewind_qookie : R.drawable.icon_fast_forward_qookie);
            b.setVisibility(View.GONE);
            final int which = i;
            b.setOnClickListener(v -> {
                if (which == SEEK_BACK) call(QookieActions::qookieSeekBack);
                else call(QookieActions::qookieSeekForward);
            });
            seekSlots[i] = b;
        }

        textClock = new TextClock(getContext());
        styleText(textClock, 16, true);
        //顶栏胶囊宽度固定，12 小时制在部分 locale 下带上午/下午前缀会变宽、溢出胶囊被两侧按钮遮挡；
        //HUD 统一用紧凑 24 小时制（HH:mm），宽度稳定，不再被挡。仅作用于本 HUD，不影响其它页面的时钟。
        textClock.setFormatPattern("HH:mm");
        textBattery = makeText(16, true); // 时间/电量字号统一
        textProgress = makeText(12, true);
        textOnline = makeText(13, true);
        //观看人数：强制完整显示并居中，不单行截断
        textOnline.setSingleLine(false);
        textOnline.setMaxLines(2);
        textOnline.setEllipsize(null);
        Drawable eye = ContextCompat.getDrawable(getContext(), R.drawable.icon_eye_qookie);
        if (eye != null) {
            // Pre-21 generated PNGs may bake an unresolved color resource as black.
            // Tint just this HUD drawable, not the shared resource.
            eye = eye.mutate();
            int es = dp(13f);
            eye.setBounds(0, 0, es, es);
            textOnline.setCompoundDrawables(eye, null, null, null);
            textOnline.setCompoundDrawablePadding(dp(4f));
        }
        // 顶部整条时间胶囊可点：文字本身 + 覆盖整条弧的透明层，
        // 这样点胶囊空白（不只是时间/电量文字）也算点击。
        View.OnClickListener capClick = v -> call(QookieActions::qookieCapAction);
        textClock.setOnClickListener(capClick);
        textBattery.setOnClickListener(capClick);
        capHitArea = new View(getContext());
        capHitArea.setBackgroundColor(Color.TRANSPARENT);
        capHitArea.setOnClickListener(capClick);

        seekBar = new HighEnergyProgressBar(getContext());
        seekBar.setMax(100000);
        seekBar.setPadding(dp(6f), dp(2f), dp(6f), dp(4f));
        seekBar.setThumb(new com.RobinNotBad.BiliClient.ui.widget.CircleDrawable(
                dp(14), ContextCompat.getColor(getContext(), R.color.textwhite)));
        seekBar.setThumbOffset(dp(7));
        if (Build.VERSION.SDK_INT >= 21) {
            seekBar.setProgressBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(getContext(), R.color.text_transparent)));
            seekBar.setSecondaryProgressTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(getContext(), R.color.text_hint)));
        }
        seekBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar s, int p, boolean fromUser) {
                //仅在用户拖动时刷新：下方文字实时显示手指落点（"落点时间/总时长"），
                //不再等松手才跳。播放 tick 触发的 fromUser=false 不处理，避免抖动。
                if (fromUser) {
                    String dragText = StringUtil.toTime(p / 1000) + "/" + seekTotalText;
                    lastProgressText = dragText;   //同步去重缓存，松手后 tick 才不会把落点文字误判为"相同"而跳过刷新
                    textProgress.setText(dragText);
                    requestLayout();
                }
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar s) {
                userSeeking = true;
            }
            @Override public void onStopTrackingTouch(android.widget.SeekBar s) {
                userSeeking = false;
                if (seekListener != null) seekListener.onSeek(s.getProgress());
            }
        });

        // 层级：滚动层与展开槽底层，圆周按钮上层，文本/进度最上层
        addView(scrollOverlay);
        for (ImageButton b : moreSlots) addView(b);
        for (ImageButton b : seekSlots) addView(b);
        addView(btnBack); addView(btnPlusTop); addView(btnVolCut); addView(btnPlay);
        addView(btnVolAdd); addView(btnMenu); addView(btnPlusBottom); addView(btnLock);
        addView(textClock); addView(textBattery); addView(textProgress); addView(textOnline);
        addView(seekBar);
        addView(capHitArea); // 透明层最上层，覆盖胶囊弧整块区域接收点击

        rebuildMoreActions();
        applyButtonOrder();
        onThemeChanged();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ThemeManager.addListener(this);
        onThemeChanged();
        if (isLocked && btnLock.getVisibility() == View.VISIBLE) {
            removeCallbacks(hideLockHint);
            postDelayed(hideLockHint, LOCK_HINT_MS);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(crownIdle);
        removeCallbacks(hideLockHint);
        ThemeManager.removeListener(this);
        super.onDetachedFromWindow();
    }

    @Override
    public void onThemeChanged() {
        arcFillPaint.setColor(ContextCompat.getColor(getContext(), R.color.player_chrome_bg));
        arcStrokePaint.setColor(ThemeManager.getOutlineVariant());
        if (textOnline != null) {
            textOnline.setTextColor(ThemeManager.getOnSurface());
            Drawable eye = textOnline.getCompoundDrawables()[0];
            if (eye != null) eye.setColorFilter(textOnline.getCurrentTextColor(), android.graphics.PorterDuff.Mode.SRC_IN);
        }
        if (Build.VERSION.SDK_INT >= 21) {
            seekBar.setProgressTintList(ColorStateList.valueOf(ThemeManager.getPrimary()));
        }
        refreshAllButtonVisuals();
        invalidate();
    }

    /** 按当前绑定/开关态刷新全部圆周按钮视觉。 */
    private void refreshAllButtonVisuals() {
        for (int i = 0; i < orbitButtons.length; i++) {
            ImageButton b = orbitButtons[i];
            if (b == null) continue;
            applyButtonVisual(b, actionOfOrbitIndex(i));
        }
        Arrays.fill(slotBoundIdx, Integer.MIN_VALUE);
        refreshMoreSlots();
        //左侧进度面板展开时也要跟随主题重新着色
        if (seekPanelOpened && seekSlots != null) {
            for (int i = 0; i < seekSlots.length; i++)
                applyButtonVisual(seekSlots[i], i == SEEK_BACK ? ACT_SEEK_BACK : ACT_SEEK_FWD);
        }
    }

    private enum MoreAction { INFO, SEND, SUBTITLE, LOOP, SLEEP, JUMP, PAGE, AUTONEXT, VIEWPOINT,
        DANMAKU, ROTATE, QUALITY, CAST, VIDEO_POLL, INTERACTION_BACKTRACK }

    /** 「更多」菜单功能：id（顺序串/隐藏串用）、中文名、默认是否启用。顺序即默认显示顺序。 */
    public static final String[] MORE_IDS = {"info", "send", "danmaku", "subtitle", "loop",
            "sleep", "jump", "rotate", "quality", "page", "autonext", "viewpoint", "cast"};
    public static final String[] MORE_NAMES = {"视频详情", "发弹幕", "弹幕开关", "字幕", "循环播放",
            "定时关闭", "跳转时间", "旋转屏幕", "清晰度", "分P/选集", "自动续播", "分段时间跳转", "投屏"};
    /** 每个功能是"开关态"还是"一次性动作"（设置页分组展示用）。 */
    public static final boolean[] MORE_IS_TOGGLE = {false, false, true, true, true,
            false, false, false, false, false, true, false, false};

    /** MoreAction → 配置 id 下标。 */
    private static int moreIdIndex(MoreAction ma) {
        switch (ma) {
            case INFO: return 0;
            case SEND: return 1;
            case DANMAKU: return 2;
            case SUBTITLE: return 3;
            case LOOP: return 4;
            case SLEEP: return 5;
            case JUMP: return 6;
            case ROTATE: return 7;
            case QUALITY: return 8;
            case PAGE: return 9;
            case AUTONEXT: return 10;
            case VIEWPOINT: return 11;
            case CAST: return 12;
            default: return -1;
        }
    }
    private static MoreAction moreActionById(String id) {
        for (int i = 0; i < MORE_IDS.length; i++) if (MORE_IDS[i].equals(id)) {
            return moreActionByIndex(i);
        }
        return null;
    }
    private static MoreAction moreActionByIndex(int i) {
        switch (i) {
            case 0: return MoreAction.INFO;
            case 1: return MoreAction.SEND;
            case 2: return MoreAction.DANMAKU;
            case 3: return MoreAction.SUBTITLE;
            case 4: return MoreAction.LOOP;
            case 5: return MoreAction.SLEEP;
            case 6: return MoreAction.JUMP;
            case 7: return MoreAction.ROTATE;
            case 8: return MoreAction.QUALITY;
            case 9: return MoreAction.PAGE;
            case 10: return MoreAction.AUTONEXT;
            case 11: return MoreAction.VIEWPOINT;
            case 12: return MoreAction.CAST;
            default: return null;
        }
    }
    private interface ActionRef { void run(QookieActions a); }
    private void call(ActionRef ref) { if (actions != null) ref.run(actions); }
    private boolean suppressPlayClick = false;

    private ImageButton makeButton(int iconRes) {
        ImageButton b = new CenteredIconButton(getContext());
        b.setBackgroundResource(R.drawable.player_circle_bg);
        b.setImageResource(iconRes);
        b.setPadding(dp(6), dp(6), dp(6), dp(6));
        attachPressFeedback(b);
        return b;
    }

    /** 按钮内图标绘制区相对按钮短边的比例（保持原观感：饱满且不贴圆边）。 */
    static final float ICON_SIZE_RATIO = 0.78f;

    /**
     * 计算图标在按钮内的居中方形绘制区 {left, top, right, bottom}。
     * 以按钮中心为基准，与 padding、density、背景 drawable 是否带 padding 全部无关，
     * 保证任何屏幕密度/尺寸下图标都严格居中（修复高密度小屏上图标偏左上角）。
     */
    static int[] centeredIconBounds(int w, int h) {
        android.graphics.Rect bounds = new android.graphics.Rect();
        centeredIconBounds(w, h, 1, 1, bounds);
        return new int[]{bounds.left, bounds.top, bounds.right, bounds.bottom};
    }

    static void centeredIconBounds(int w, int h, int intrinsicW, int intrinsicH,
                                   android.graphics.Rect bounds) {
        int side = Math.max(1, Math.round(Math.min(w, h) * ICON_SIZE_RATIO));
        int dw = side, dh = side;
        if (intrinsicW > 0 && intrinsicH > 0) {
            if (intrinsicW > intrinsicH) dh = Math.max(1, Math.round(side * (float) intrinsicH / intrinsicW));
            else if (intrinsicH > intrinsicW) dw = Math.max(1, Math.round(side * (float) intrinsicW / intrinsicH));
        }
        int left = (w - dw) / 2, top = (h - dh) / 2;
        bounds.set(left, top, left + dw, top + dh);
    }

    /**
     * 圆形按钮：图标由自己按视图中心绘制，不交给 ImageView 的 FIT_CENTER。
     * 此前 FIT_CENTER 依赖 padding/density 推内容区，真机高密度或切换 toggle 背景
     * （player_play_bg shape 无 padding）时内容区与圆底不同心，图标看起来偏向左上角。
     * 背景仍由 View.draw 绘制，按压 scale 动画继续作用在整个按钮上。
     */
    private static final class CenteredIconButton extends AppCompatImageButton {
        private final android.graphics.Rect bounds = new android.graphics.Rect();
        CenteredIconButton(Context context) { super(context); }

        @Override
        protected void onDraw(Canvas canvas) {
            Drawable icon = getDrawable();
            if (icon == null) return;
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            // Same integer bounds as the geometry contract; preserve intrinsic aspect ratio.
            centeredIconBounds(w, h, icon.getIntrinsicWidth(), icon.getIntrinsicHeight(), bounds);
            icon.setBounds(bounds);
            icon.draw(canvas);
        }
    }

    /** 按压反馈：只做缩放动画，绝不动 setPressed（否则吞点击）。 */
    private void attachPressFeedback(View v) {
        v.setOnTouchListener((view, event) -> {
            applyPressScale(view, event.getActionMasked());
            return false;
        });
    }
    private void applyPressScale(View view, int action) {
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                view.animate().scaleX(0.88f).scaleY(0.88f).setDuration(DesignTokens.duration(90)).start();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                view.animate().scaleX(1f).scaleY(1f).setDuration(DesignTokens.duration(140)).start();
                break;
        }
    }

    private TextView makeText(int px, boolean bold) {
        TextView t = new TextView(getContext());
        styleText(t, px, bold);
        return t;
    }

    private void styleText(TextView t, int px, boolean bold) {
        t.setTextColor(ThemeManager.getOnSurface());
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(t.getTypeface(), Typeface.BOLD);
        t.setSingleLine(true);
        t.setShadowLayer(2f, 0f, 1f, ContextCompat.getColor(getContext(), R.color.bgblack));
    }
    private int dp(float v) { return DesignTokens.dp(getContext(), v); }

    /** 设置按钮轨道半径（图纸单位），内部夹取安全区间；改后重排重绘。 */
    public void setOrbitUnits(float units) {
        float clamped = clampOrbitUnits(units);
        if (clamped == orbitUnits) return;
        orbitUnits = clamped;
        requestLayout();
        invalidate();
    }

    public float getOrbitUnits() { return orbitUnits; }

    public void setActions(QookieActions actions) { this.actions = actions; }

    /** 随心按钮功能绑定（左上/右上/左下/右下）。 */
    public void setPlusActions(int left, int top, int bottom, int right) {
        //旧值校正：被删掉的可选功能（音量+/-、返回、播放/快进/快退/锁定）不再允许绑到随心按钮。
        //老用户 SP 若存了这些下标，统一回退到该位置的默认值，避免"删了还能用"的残留。
        this.plusLeftAction = sanitizePlusAction(left, DEFAULT_PLUS_ACTION_LEFT);
        this.plusTopAction = sanitizePlusAction(top, DEFAULT_PLUS_ACTION);
        this.plusBottomAction = sanitizePlusAction(bottom, DEFAULT_PLUS_ACTION_BOTTOM);
        this.plusRightAction = sanitizePlusAction(right, DEFAULT_PLUS_ACTION_RIGHT);
        syncPlusIcons();
        rebuildMoreActions();
        refreshMoreSlots();
    }
    private static int sanitizePlusAction(int value, int fallback) {
        for (int v : SELECTABLE_PLUS_VALUES) if (v == value) return value;
        return fallback;
    }
    /** 兼容旧调用（只有 top/bottom/right，左上沿用默认）。 */
    public void setPlusActions(int top, int bottom, int right) {
        setPlusActions(DEFAULT_PLUS_ACTION_LEFT, top, bottom, right);
    }
    /** 兼容旧调用（只有 top/bottom）。 */
    public void setPlusActions(int top, int bottom) { setPlusActions(top, bottom, DEFAULT_PLUS_ACTION_RIGHT); }

    /** 四个随心按钮分别开关 + 锁定按钮开关。 */
    public void setPlusEnable(boolean left, boolean top, boolean bottom, boolean right, boolean lock) {
        this.plusLeftEnable = left;
        this.plusTopEnable = top;
        this.plusBottomEnable = bottom;
        this.plusRightEnable = right;
        this.lockBtnEnable = lock;
        applyButtonOrder();
        rebuildMoreActions();
        refreshMoreSlots();
    }
    /** 兼容旧调用（无左上开关，默认开）。 */
    public void setPlusEnable(boolean top, boolean bottom, boolean right, boolean lock) {
        setPlusEnable(true, top, bottom, right, lock);
    }

    /** The play slot does not shift; retry and live playback can still reveal the action. */
    public void setPlaybackButtonHidden(boolean hidden) {
        if (playbackButtonHidden == hidden) return;
        playbackButtonHidden = hidden;
        if (!isLocked) applyButtonOrder();
    }

    /** 直播态：覆盖三个加号为 右上详情/左下发弹幕/右下弹幕开关，更多菜单同步过滤。 */
    public void setLiveMode(boolean live) {
        this.liveMode = live;
        syncPlusIcons();
        rebuildMoreActions();
        refreshMoreSlots();
    }

    /** 顶部胶囊点击操作。 */
    public void setCapAction(int action) { this.capAction = action; }

    /** 设置当前视频是否有分P；非分P时「更多」里不显示分P项。 */
    public void setPageAvailable(boolean available) {
        if (this.pageAvailable == available) return;
        this.pageAvailable = available;
        rebuildMoreActions();
        refreshMoreSlots();
    }

    /** 设置当前视频是否有分段信息；无分段时「更多」与随心按钮里不显示分段跳转项。 */
    public void setViewpointAvailable(boolean available) {
        if (this.viewpointAvailable == available) return;
        this.viewpointAvailable = available;
        rebuildMoreActions();
        refreshMoreSlots();
    }

    /** 按钮背景透明度 0~100。 */
    public void setBgAlpha(int alpha) {
        this.bgAlpha = Math.min(100, Math.max(0, alpha));
        refreshAllButtonVisuals();
    }

    /** 圆周按钮显示顺序串（逗号分隔 id），空=全部默认。 */
    public void setButtonOrder(String order) {
        this.buttonOrder = order == null ? "" : order.trim();
        applyButtonOrder();
    }

    /** 四个随心按钮当前真正生效的功能：直播态用 LIVE_* 覆盖，普通态用用户配置。 */
    private int effectiveTopAction() { return liveMode ? LIVE_TOP : plusTopAction; }
    private int effectiveBottomAction() { return liveMode ? LIVE_BOTTOM : plusBottomAction; }
    private int effectiveRightAction() { return liveMode ? LIVE_RIGHT : plusRightAction; }
    private int effectiveLeftAction() { return plusLeftAction; }

    /** 圆周按钮索引 → 当前绑定功能（加号取生效功能，其余为固定动作）。 */
    private int actionOfOrbitIndex(int i) {
        switch (i) {
            case 1: return effectiveTopAction();
            case 2: return effectiveRightAction();
            case 6: return effectiveBottomAction();
            case 0: return effectiveLeftAction();
            case 3: return ACT_VOL_UP;
            case 4: return ACT_PLAY;
            case 5: return ACT_VOL_DOWN;
            case 7: return ACT_LOCK;
            default: return -1;
        }
    }

    /** 按当前功能/直播态刷新四个随心按钮图标。 */
    private void syncPlusIcons() {
        int left = effectiveLeftAction();
        int top = effectiveTopAction();
        int bottom = effectiveBottomAction();
        int right = effectiveRightAction();
        if (btnBack != null) btnBack.setImageResource(iconForAction(left));
        btnPlusTop.setImageResource(iconForAction(top));
        btnPlusBottom.setImageResource(iconForAction(bottom));
        btnMenu.setImageResource(iconForAction(right));
        if (btnBack != null) applyButtonVisual(btnBack, left);
        applyButtonVisual(btnPlusTop, top);
        applyButtonVisual(btnPlusBottom, bottom);
        applyButtonVisual(btnMenu, right);
    }

    /**
     * 按按钮顺序串 + 各按钮开关，决定每个按钮是否显示、落在哪个角度槽位。
     * 三个加号/锁定按钮有独立开关；未在顺序串里的按钮隐藏；缺省顺序串=全部。
     */
    private void applyButtonOrder() {
        List<String> order;
        if (buttonOrder.isEmpty()) {
            order = Arrays.asList(BUTTON_IDS);
        } else {
            order = new ArrayList<>();
            for (String s : buttonOrder.split(",")) {
                String id = s.trim();
                if (!id.isEmpty()) order.add(id);
            }
        }
        // 先把所有圆周按钮隐藏
        for (ImageButton b : orbitButtons) if (b != null) b.setVisibility(View.GONE);
        // 关键（本批）：槽位严格按「顺序串中的位置」分配，关闭的按钮仍占住自己的槽位，
        // 只是隐藏（visibility=GONE），不再让后续按钮前移补位——避免「关闭随心按钮后按钮篡位」。
        // 未列出的按钮保持默认角度且隐藏，同样不影响已列出按钮的角度。
        int slot = 0;
        for (String id : order) {
            if (slot >= BUTTON_SLOT_ANGLES.length) break;
            int idx = indexOfButton(id);
            if (idx < 0) continue;
            ImageButton b = orbitButtons[idx];
            buttonAngles[idx] = BUTTON_SLOT_ANGLES[slot]; // 槽位只由 order 位置决定，与显隐无关
            b.setVisibility(isButtonEnabled(idx) ? View.VISIBLE : View.GONE);
            slot++;                                       // 无论显隐都占一个槽位
        }
        // 顺序串里没列出的按钮：隐藏，角度保持默认，不参与占位
        for (int i = 0; i < orbitButtons.length; i++) {
            if (orbitButtons[i] != null && !order.contains(BUTTON_IDS[i])) {
                orbitButtons[i].setVisibility(View.GONE);
            }
        }
        //测32：左侧进度面板展开时盖住锁头（即使顺序串重排也不让锁头冒出来）
        if (seekPanelHidesLock && btnLock != null) btnLock.setVisibility(View.GONE);
        refreshAllButtonVisuals();
        requestLayout();
        invalidate();
    }
    private final float[] buttonAngles = new float[]{-142, -38, 38, 64, 90, 116, 142, 180};
    private int indexOfButton(String id) {
        for (int i = 0; i < BUTTON_IDS.length; i++) if (BUTTON_IDS[i].equals(id)) return i;
        return -1;
    }
    private boolean isButtonEnabled(int idx) {
        switch (idx) {
            case 0: return plusLeftEnable;   // 左上随心按钮
            case 1: return plusTopEnable;
            case 2: return plusRightEnable;
            case 4: return !playbackButtonHidden;
            case 6: return plusBottomEnable;
            case 7: return lockBtnEnable;
            default: return true; // volAdd/volCut 始终显示
        }
    }

    /**
     * 重建「更多」功能列表：显示所有功能（不再因随心按钮已绑定而剔除）。
     * 特殊按钮按视频类型显示：分P/自动续播仅在分P视频显示，分段跳转仅在有分段的视频显示；
     * 直播态下这三类都不显示。
     */
    private void rebuildMoreActions() {
        //默认顺序（MoreAction 枚举声明的顺序）；再按用户配置的顺序串重排。
        List<MoreAction> all = new ArrayList<>(Arrays.asList(MoreAction.INFO, MoreAction.SEND,
                MoreAction.SUBTITLE, MoreAction.LOOP, MoreAction.SLEEP, MoreAction.JUMP,
                MoreAction.PAGE, MoreAction.AUTONEXT, MoreAction.VIEWPOINT,
                MoreAction.DANMAKU, MoreAction.ROTATE, MoreAction.QUALITY, MoreAction.CAST));
        if (!moreOrder.isEmpty()) {
            List<MoreAction> ordered = new ArrayList<>();
            for (String part : moreOrder.split(",")) {
                MoreAction ma = moreActionById(part.trim());
                if (ma != null && !ordered.contains(ma)) ordered.add(ma);
            }
            //顺序串里没列出的功能补到末尾（不丢失功能，只调前后）
            for (MoreAction ma : all) if (!ordered.contains(ma)) ordered.add(ma);
            all = ordered;
        }
        moreActions.clear();
        for (MoreAction ma : all) {
            //用户在「更多菜单设置」里隐藏的功能：不显示
            int idx = moreIdIndex(ma);
            if (idx >= 0 && moreHidden.contains(MORE_IDS[idx])) continue;
            //分P / 自动续播：非分P视频或直播不显示
            if ((ma == MoreAction.PAGE || ma == MoreAction.AUTONEXT)
                    && (!pageAvailable || liveMode)) continue;
            //分段跳转：无分段 / 直播不显示
            if (ma == MoreAction.VIEWPOINT && (!viewpointAvailable || liveMode)) continue;
            moreActions.add(ma);
        }
        // 首个位置仅在有可回溯的互动选择时出现；不挪动普通视频的菜单。
        if (videoPollAvailable && !liveMode) moreActions.add(0, MoreAction.VIDEO_POLL);
        if (interactionBacktrackAvailable && !liveMode) moreActions.add(0, MoreAction.INTERACTION_BACKTRACK);
        if (moreScroll > moreScrollMax()) moreScroll = moreScrollMax();
    }

    private boolean videoPollAvailable;

    public void setVideoPollAvailable(boolean available) {
        if (videoPollAvailable == available) return;
        videoPollAvailable = available;
        rebuildMoreActions();
        refreshMoreSlots();
    }

    public void setInteractionBacktrackAvailable(boolean available) {
        if (interactionBacktrackAvailable == available) return;
        interactionBacktrackAvailable = available;
        rebuildMoreActions();
        refreshMoreSlots();
    }

    /**
     * 「更多」展开列表显示在左侧还是右侧。0=右（默认历史行为），1=左。
     * 影响展开弧的会计角度/判定区/描边；列表移到左侧时锁定按钮也镜像到右侧，
     * 避免与左侧展开列表重叠；左侧进度面板不变。
     */
    public void setMoreSide(int side) {
        this.moreSideLeft = side == 1;
        refreshMoreSlots();
        requestLayout(); //锁定按钮左右镜像需要重新 onLayout
        invalidate();
    }

    public boolean isMoreSideLeft() { return moreSideLeft; }

    /** 「更多」菜单配置：顺序串（逗号分隔 id）+ 隐藏串（逗号分隔 id）。空=默认。 */
    public void setMoreConfig(String order, String hidden) {
        this.moreOrder = order == null ? "" : order.trim();
        this.moreHidden.clear();
        if (hidden != null) for (String part : hidden.split(",")) {
            String id = part.trim();
            if (!id.isEmpty()) moreHidden.add(id);
        }
        rebuildMoreActions();
        refreshMoreSlots();
    }
    private int moreActionIcon(MoreAction ma) {
        switch (ma) {
            case INFO: return MORE_ICONS[0];
            case SEND: return MORE_ICONS[1];
            case SUBTITLE: return MORE_ICONS[2];
            case LOOP: return MORE_ICONS[3];
            case SLEEP: return MORE_ICONS[4];
            case JUMP: return MORE_ICONS[5];
            case PAGE: return MORE_ICONS[6];
            //新增两项用旧版播放器图标：自动续播=icon_auto_next_off，分段跳转=icon_folder
            case AUTONEXT: return MORE_ICONS[7];
            case VIEWPOINT: return MORE_ICONS[8];
            case DANMAKU: return MORE_ICONS[9];
            case ROTATE: return MORE_ICONS[10];
            case QUALITY: return MORE_ICONS[11];
            case CAST: return MORE_ICONS[12];
            case VIDEO_POLL: return R.drawable.icon_poll;
            case INTERACTION_BACKTRACK: return R.drawable.icon_history;
            default: return R.drawable.icon_plus_qookie;
        }
    }

    public void setToggleState(int action, boolean active) {
        if (action < 0 || action >= toggleStates.length) return;
        if (toggleStates[action] == active) return;
        toggleStates[action] = active;
        refreshAllButtonVisuals();
    }

    private void applyButtonVisual(ImageButton b, int action) {
        if (b == null) return;
        boolean followTheme = SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.PLAYER_QOOKIE_ICON_FOLLOW_THEME, true);
        int foreground = followTheme ? ThemeManager.getPrimary() : Color.WHITE;
        int muted = ColorUtils.setAlphaComponent(foreground, 128);
        if (b == btnLock) {
            b.setColorFilter(isLocked ? ThemeManager.getPrimary() : muted, PorterDuff.Mode.SRC_IN);
            return;
        }

        boolean play = b == btnPlay;
        boolean toggle = isToggleAction(action);
        if (play || (toggle && toggleStates[action])) {
            b.setBackgroundResource(R.drawable.player_play_bg);
            GradientDrawable background = (GradientDrawable) b.getBackground().mutate();
            background.setColor(ThemeManager.getPrimary());
            background.setAlpha(play ? 255 : Math.round(255 * bgAlpha / 100f));
            if (play && ThemeManager.isDefault()) {
                b.clearColorFilter();
            } else {
                b.setColorFilter(ThemeManager.getOnPrimary(), PorterDuff.Mode.SRC_IN);
            }
        } else {
            b.setBackgroundResource(R.drawable.player_circle_bg);
            b.getBackground().mutate().setAlpha(Math.round(255 * bgAlpha / 100f));
            b.setColorFilter(foreground, PorterDuff.Mode.SRC_IN);
        }
    }

    private int iconForAction(int action) {
        switch (action) {
            //「展开更多菜单」用三横线图标（用户反馈：随心按钮默认=菜单时应显示三横线，不是加号）
            case ACT_MORE: return R.drawable.icon_menu;
            case ACT_PLAY: return R.drawable.qookie_icon_play;
            case ACT_VOL_UP: return R.drawable.icon_sound_add;
            case ACT_VOL_DOWN: return R.drawable.icon_sound_cut;
            case ACT_SEEK_FWD: return R.drawable.icon_fast_forward_qookie;
            case ACT_SEEK_BACK: return R.drawable.icon_fast_rewind_qookie;
            case ACT_DANMAKU: return R.drawable.icon_danmaku_toggle;
            case ACT_SEND: return R.drawable.send;
            case ACT_SUBTITLE: return R.drawable.icon_subtitle;
            case ACT_LOOP: return R.drawable.icon_loop;
            case ACT_SLEEP: return R.drawable.icon_time;
            case ACT_JUMP: return R.drawable.icon_jump_time;
            case ACT_INFO: return R.drawable.icon_info;
            case ACT_LOCK: return R.drawable.icon_lock;
            case ACT_BACK: return R.drawable.ic_arrow_back_centered; //居中版，避免圆形按钮里偏左
            case ACT_SPEED: return R.drawable.icon_speed_qookie;
            //分P选集图标改用旧版播放器资源 icon_folder（旧版 button_page_selector 用的就是它）
            case ACT_PAGE: return R.drawable.icon_folder;
            //新增两项用旧版图标：自动续播=icon_auto_next_off，分段跳转=icon_folder
            case ACT_AUTONEXT: return R.drawable.icon_auto_next_off;
            case ACT_VIEWPOINT: return R.drawable.icon_folder;
            case ACT_SEEK_PANEL: return R.drawable.icon_seek_panel_qookie;
            default: return R.drawable.icon_plus_qookie;
        }
    }

    public interface SeekListener { void onSeek(int progressMs); }
    private SeekListener seekListener;
    public void setSeekListener(SeekListener l) { this.seekListener = l; }

    private void performPlus(int action) {
        switch (action) {
            case ACT_PLAY: call(QookieActions::qookiePlayPause); break;
            case ACT_VOL_UP: call(QookieActions::qookieVolumeUp); break;
            case ACT_VOL_DOWN: call(QookieActions::qookieVolumeDown); break;
            case ACT_SEEK_FWD: call(QookieActions::qookieSeekForward); break;
            case ACT_SEEK_BACK: call(QookieActions::qookieSeekBack); break;
            case ACT_DANMAKU: call(QookieActions::qookieToggleDanmaku); break;
            case ACT_SEND: call(QookieActions::qookieSendDanmaku); break;
            case ACT_SUBTITLE: call(QookieActions::qookieToggleSubtitle); break;
            case ACT_LOOP: call(QookieActions::qookieToggleLoop); break;
            case ACT_SLEEP: call(QookieActions::qookieSleepTimer); break;
            case ACT_JUMP: call(QookieActions::qookieJumpTime); break;
            case ACT_INFO: call(QookieActions::qookieShowInfo); break;
            case ACT_LOCK: call(QookieActions::qookieToggleLock); break;
            case ACT_BACK: call(QookieActions::qookieBack); break;
            case ACT_SPEED: call(QookieActions::qookieSpeed); break;
            case ACT_PAGE: call(QookieActions::qookiePageSelector); break;
            case ACT_AUTONEXT: call(QookieActions::qookieAutoNext); break;
            case ACT_VIEWPOINT: call(QookieActions::qookieViewPoint); break;
            case ACT_SEEK_PANEL:
                //左侧进度面板与右侧「更多」对称，二者互斥，避免两侧同时展开显拥挤
                setSeekPanelOpened(!seekPanelOpened);
                if (seekPanelOpened && moreOpened) setMoreOpened(false);
                break;
            case ACT_MORE:
            default:
                //展开「更多」时收起左侧进度面板
                if (!moreOpened) setSeekPanelOpened(false);
                call(QookieActions::qookieToggleMore);
                break;
        }
    }
    private void triggerMore(MoreAction ma) {
        switch (ma) {
            case INFO: call(QookieActions::qookieShowInfo); break;
            case SEND: call(QookieActions::qookieSendDanmaku); break;
            case SUBTITLE: call(QookieActions::qookieToggleSubtitle); break;
            case LOOP: call(QookieActions::qookieToggleLoop); break;
            case SLEEP: call(QookieActions::qookieSleepTimer); break;
            case JUMP: call(QookieActions::qookieJumpTime); break;
            case PAGE: call(QookieActions::qookiePageSelector); break;
            case AUTONEXT: call(QookieActions::qookieAutoNext); break;
            case VIEWPOINT: call(QookieActions::qookieViewPoint); break;
            case DANMAKU: call(QookieActions::qookieToggleDanmaku); break;
            case ROTATE: call(QookieActions::qookieRotate); break;
            case QUALITY: call(QookieActions::qookieQuality); break;
            case CAST: call(QookieActions::qookieCast); break;
            case VIDEO_POLL: call(QookieActions::qookieVideoPoll); break;
            case INTERACTION_BACKTRACK: call(QookieActions::qookieInteractionBacktrack); break;
        }
    }

    /**
     * 展开区滚动手势：像素级跟手、松手即停（不吸附）；滚动期间通知宿主暂停自动隐藏。
     * 同时挂在覆盖层 scrollOverlay（整片展开区、含按钮与轨道边缘空白）与弧槽按钮上。
     *
     * <p>要点（本批修复「滚动抖动/抽搐」与「划出区域仍滚动」）：
     * - 位移一律用 getRawY()（屏幕绝对坐标）：槽位按钮每帧被 placeOnOrbit 移动，
     *   getY() 是相对按钮自身的坐标，按钮一动坐标基准就漂移，形成
     *   「手指动→按钮动→坐标漂移→过度补偿」的正反馈环——这正是剧烈抖动、
     *   以及向上滚动时按钮位移抵消手指位移而「很费劲」的根因；
     * - 滚动过程中绝不做按压缩放动画（此前 DOWN 里 applyPressScale 让覆盖层/按钮缩放，
     *   叠加逐帧 setImageResource 重排，视觉上就是抖动、抽搐）；
     * - scrollOverlay 设为 clickable，DOWN 会成为 touch target，手指划出区域后 MOVE/UP
     *   仍持续送达同一个监听，滚动不中断；
     * - DOWN 返回 false 放行轻点点击；真正滑动才返回 true 吞掉点击。
     */
    private void attachScrollGesture(View target) {
        //按系统 scaledTouchSlop（随密度/界面缩放变化）判定滑动，避免高密度屏上轻点抖动被误判成滚动而吞掉点击。
        final int touchSlop = Math.max(1, ViewConfiguration.get(getContext()).getScaledTouchSlop());
        target.setOnTouchListener((v, event) -> {
            if (!moreOpened) return false;
            int a = event.getActionMasked();
            switch (a) {
                case MotionEvent.ACTION_DOWN:
                    scrollDownY = event.getRawY();
                    scrollMoved = false;
                    // 关键：滚动手势不做任何缩放动画，避免抖动；按压反馈只保留给非滚动的轻点场景
                    return false;          // 放行，让按钮/覆盖层成为 touch target 并最终 click
                case MotionEvent.ACTION_MOVE:
                    if (scrollDownY < 0f) { scrollDownY = event.getRawY(); return false; }
                    float dy = event.getRawY() - scrollDownY;
                    if (!scrollMoved && Math.abs(dy) < touchSlop) return false;
                    if (!scrollMoved) {
                        scrollMoved = true;
                        // 一旦确认为滚动，清掉可能残留的按压缩放，防止缩放动画与滚动叠加抖动
                        v.animate().cancel();
                        v.setScaleX(1f); v.setScaleY(1f);
                        call(host -> host.qookieScrollActive(true)); // 开始滚动：暂停自动隐藏
                    }
                    float pxPerSlot = Math.max(1f, (float) (orbitR * Math.toRadians(SLOT_STEP_DEG)));
                    float delta = -dy / pxPerSlot;
                    // Left/right mirrors X only; the slots retain their vertical order.
                    setScrollOffset(moreScroll + delta);
                    scrollDownY = event.getRawY();  // 逐帧以当前位置为基准，跟手无跳动
                    return true;                 // 已消费滑动，不触发点击
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    boolean wasMoved = scrollMoved;
                    scrollDownY = -1f;
                    scrollMoved = false;
                    if (wasMoved) {
                        //取消滚动自动吸附：松手即停在当前位置，不再弹到整数槽。
                        call(host -> host.qookieScrollActive(false)); // 恢复自动隐藏
                        return true;   // 吞掉这次 click，避免滑动误触功能
                    }
                    return false;      // 轻点：放行给 OnClick
            }
            return false;
        });
    }
    private void setScrollOffset(float value) {
        moreScroll = Math.min(moreScrollMax(), Math.max(0f, value));
        refreshMoreSlots();
    }

    private void refreshMoreSlots() {
        int base = (int) Math.floor(moreScroll);
        float frac = moreScroll - base;
        for (int i = 0; i < MORE_SLOT_COUNT; i++) {
            int idx = base + i - 1;
            ImageButton b = moreSlots[i];
            float angle = (float) MORE_SLOT_ANGLES[i] - frac * SLOT_STEP_DEG;
            slotAngles[i] = angle;
            if (idx >= 0 && idx < moreActions.size() && moreOpened && !isLocked) {
                MoreAction ma = moreActions.get(idx);
                //仅当这一槽绑定的功能真的变化时才重设图标/背景：逐帧 setImageResource +
                //setBackgroundResource 是图标抖动、抽搐的根因；滚动时只更新角度与透明度，
                //图标保持静止才丝滑跟手。
                if (slotBoundIdx[i] != idx || slotBoundAction[i] != ma) {
                    b.setImageResource(moreActionIcon(ma));
                    b.setContentDescription(ma == MoreAction.INTERACTION_BACKTRACK
                            ? getResources().getString(R.string.player_interaction_backtrack)
                            : ma == MoreAction.VIDEO_POLL ? getResources().getString(R.string.player_video_poll) : null);
                    b.setTag(idx);
                    int plus = moreActionToPlus(ma);
                    applyButtonVisual(b, plus >= 0 ? plus : -1);
                    slotBoundIdx[i] = idx;
                    slotBoundAction[i] = ma;
                }
            } else {
                b.setVisibility(View.GONE);
                slotBoundIdx[i] = Integer.MIN_VALUE;
                slotBoundAction[i] = null;
            }
        }
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        int side = Math.min(w, h);
        float scale = side / DSIDE;
        radius = side / 2;
        orbitR = (int) (orbitUnits * scale);
        btnR = (int) (DBTN * scale);
        cx = w / 2;
        cy = h / 2;
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        float scale = radius / DR;
        int d = btnR * 2;
        // Only the canonical left lock moves to an empty right-centre slot.
        boolean rightCentreOccupied = false;
        for (int i = 0; i < orbitButtons.length; i++) {
            ImageButton other = orbitButtons[i];
            if (other != null && other != btnLock && other.getVisibility() == View.VISIBLE
                    && buttonAngles[i] == 0f) rightCentreOccupied = true;
        }
        // 圆周按钮：按配置角度槽位布局
        for (int i = 0; i < orbitButtons.length; i++) {
            ImageButton btn = orbitButtons[i];
            if (btn == null) continue;
            //锁定按钮：与其它按钮同尺寸(d)，锁头图标靠 padding 收缩显示，
            //此前 30*scale 偏小+背景滤镜问题导致"就剩一个小点"
            float angle = buttonAngles[i];
            //更多列表在左侧时，锁定按钮从左侧 180° 镜像到右侧 0°，避免与左侧展开列表重叠。
            if (btn == btnLock) angle = lockDisplayAngle(angle, moreSideLeft, rightCentreOccupied);
            placeOnOrbit(btn, angle, d, d);
        }
        // 用轴对齐触控矩形、最外侧仍可见的角度计算安全上限；预留 1px 给坐标取整。
        // 固定键在 ±38°，相邻槽等距，因此只要保证竖向分离就不会截走对方的触摸。
        int fixedLimit = (int) (orbitR * SLOT_EDGE_TO_FIXED_GAP) - btnR - 1;
        int adjacentLimit = ((int) (orbitR * SLOT_MIN_VERTICAL_STEP) - 1) / 2;
        //测35：渐隐角加大后 fixedLimit 可能为负；保底 SLOT_RADIUS_MIN 防止判定环带退化到
        //只剩 1px 宽导致滚动手势几乎无法触发。仍受 adjacentLimit 约束，不会误吞固定键点击。
        int slotRadius = Math.max(SLOT_RADIUS_MIN, Math.max(0, Math.min(fixedLimit, adjacentLimit)));
        for (int i = 0; i < MORE_SLOT_COUNT; i++) {
            ImageButton slot = moreSlots[i];
            //按反馈恢复：「更多」列表按钮与主圆周按钮完全同尺寸（d=btnR*2），内边距也一致 dp(6)。
            //此前测29 用 slotRadius*2 把展开按钮缩到约主按钮一半，用户明确要求改回同尺寸。
            slot.setPadding(dp(6), dp(6), dp(6), dp(6));
            //更多列表左右显示：左侧时把槽位角度以竖直轴镜像（0°↔180°）。
            float displayAngle = mirrorAngleIfLeft(slotAngles[i], moreSideLeft);
            placeOnOrbit(slot, displayAngle, d, d);
            if (slotBoundIdx[i] != Integer.MIN_VALUE) {
                // 固定键绘制在槽位之上。中心被遮住的槽位不能保留为可见、却点到固定键。
                // 只按中心判断：边缘相交但中心仍可达的槽位保持可点，靠近遮挡时渐隐。
                // 渐隐用原始右侧语义角度 slotAngles[i]（中心 0°）：左右镜像是等距变换，
                // 距展开中心的角差不变，故左右两侧渐隐完全一致，无需按 side 换算。
                float alpha = slotFadeAlpha(slotAngles[i]) * moreSlotCenterClearance(slot);
                slot.setAlpha(alpha);
                slot.setVisibility(alpha <= 0.01f ? View.INVISIBLE : View.VISIBLE);
            }
        }
        // 左侧进度面板：两个按钮与主按钮同尺寸，镜像布置在左侧 ±146°（与右侧弧槽对称）
        for (int i = 0; i < seekSlots.length; i++) {
            ImageButton slot = seekSlots[i];
            slot.setPadding(dp(6), dp(6), dp(6), dp(6));
            placeOnOrbit(slot, seekSlotAngles[i], d, d);
        }
        // 展开区滚动覆盖层（测29 收缩）：只覆盖弧槽按钮实际占据的窄带，不再外扩到右半屏。
        // 判定矩形见 scrollOverlayRect()（纯函数、单测钉住）；按钮之间仍无缝可滚，
        // 但右侧大块空白不再被判定为「更多」滚动区。它是最底层子 View，不挡按钮点击。
        int[] ov = scrollOverlayRect(cx, cy, orbitR, slotRadius);
        //更多列表移到左侧时，滚动判定矩形也以圆心翻到左侧。
        ov = mirrorRectX(ov, cx, moreSideLeft);
        placeRect(scrollOverlay, ov[0], ov[1], ov[2], ov[3]);
        // 顶部胶囊时间/电量：水平对齐（同一 topY + 相同基线偏移），字号统一
        int topY = cy - orbitR;
        measureText(textClock); measureText(textBattery);
        int capBaseline = topY + (int) (6 * scale);
        //时钟用固定紧凑格式后宽度稳定；两块文本整体以胶囊中心对称排布，
        //间距取两者实测宽度 + 固定留白，避免长时间文本（如带前缀）越界被两侧按钮遮挡。
        int capGap = (int) (10 * scale);
        int clockW = textClock.getMeasuredWidth(), battW = textBattery.getMeasuredWidth();
        int groupW = clockW + capGap + battW;
        int groupLeft = cx - groupW / 2;
        placeAt(textClock, groupLeft, capBaseline - textClock.getMeasuredHeight() / 2);
        placeAt(textBattery, groupLeft + clockW + capGap,
                capBaseline - textBattery.getMeasuredHeight() / 2);
        // 顶部胶囊透明点击层：覆盖弧段（-116°~-64°）外接矩形，厚度 DCAP*scale，
        // 让整条胶囊（含文字间空白）都可点击，而不只是时间/电量文字。
        int capThick = (int) (DCAP * scale);
        //注意：-116° 在左（cos 为负）、-64° 在右（cos 为正），不可写反，
        //否则 capR<capL 宽度被钳成 1px，点胶囊空白处不生效、只有点文字才触发。
        int capL = (int) (cx + orbitR * Math.cos(Math.toRadians(-116))) - capThick / 2;
        int capR = (int) (cx + orbitR * Math.cos(Math.toRadians(-64))) + capThick / 2;
        //热区高度只跟随可见弧带的实际厚度（DCAP*scale），不再向上下各多扩一倍——
        //否则点胶囊上下方的空白也会触发 capAction（默认=退出播放页）。
        int capCenterY = (int) (cy + orbitR * Math.sin(Math.toRadians(-90)));
        int capT = capCenterY - capThick / 2;
        int capB = capCenterY + capThick / 2;
        placeRect(capHitArea, capL, capT, Math.max(1, capR - capL), Math.max(1, capB - capT));
        // 进度条 + 时间码 + 人数：进度条上边缘与下方随心按钮（38°/142° 槽位）上边缘平齐，
        // 并加长到 DBAR=88（两端仍在按钮内缘之内，不碰按钮）；文字紧随其下保持紧凑，
        // 仍避让下方 90° 播放键（其中心在 cy+orbitR，上缘约 cy+124）。
        // 轨道半径调小后，下方随心按钮（±38° 槽位）内缘向中心收；进度条半宽必须跟着收短，
        // 否则两端会压进按钮（主动选择 148 时 148×cos38°−24=92.6 > 88，仍保持加长后的 DBAR=88）。
        int barW = (int) (DBAR * 2 * scale);
        float barInnerLimit = (float) (orbitR * Math.cos(Math.toRadians(38))) - btnR - 3f * scale;
        barW = Math.max(2, Math.min(barW, (int) (barInnerLimit * 2)));
        int barH = Math.max(1, (int) (20 * scale));
        // API 19–22 AbsSeekBar positions an oversized thumb at the top padding,
        // rather than centering it in the available height (corrected in API 23).
        // Reserve the actual drawable plus padding in this HUD only. The same
        // block layout lifts the bar without changing its horizontal seek range,
        // the user's orbit, thumb size, or the two measured text rows.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            Drawable thumb = seekBar.getThumb();
            if (thumb != null && thumb.getIntrinsicHeight() > 0) {
                barH = Math.max(barH, thumb.getIntrinsicHeight()
                        + seekBar.getPaddingTop() + seekBar.getPaddingBottom());
            }
        }
        // The old offsets implicitly assumed a large display and one line of viewer text.
        // Reserve the actual measured rows (including font padding and inline eye icon),
        // then lift the whole block when the bottom orbit buttons leave insufficient room.
        int gap = Math.max(1, (int) (2 * scale));
        fitProgressWidth(barW);
        measureInWidth(textProgress, barW);
        if (lastOnlineLayoutWidth != barW) {
            lastOnlineLayoutWidth = barW;
            if (textOnline.getTextScaleX() != 1f) textOnline.setTextScaleX(1f);
        }
        measureInWidth(textOnline, barW);
        // A real two-line count is measured at the same constrained width used for layout.
        // When an exceptionally long count would be cut off by maxLines, fit it instead.
        android.text.Layout onlineLayout = textOnline.getLayout();
        if (onlineLayout != null && onlineLayout.getLineCount() > 0
                && onlineLayout.getLineEnd(Math.min(2, onlineLayout.getLineCount()) - 1) < textOnline.length()) {
            fitTextWidth(textOnline, barW - textOnline.getCompoundPaddingLeft()
                    - textOnline.getCompoundPaddingRight());
            measureInWidth(textOnline, barW);
        }
        int onlineHeight = textOnline.getVisibility() == View.GONE ? 0 : textOnline.getMeasuredHeight();
        int blockHeight = barH + gap + textProgress.getMeasuredHeight()
                + (onlineHeight == 0 ? 0 : gap + onlineHeight);
        // Use physical slots, not the button identities: the layout editor can reorder them.
        int plusButtonTop = (int) (cy + orbitR * Math.sin(Math.toRadians(38))) - btnR;
        int minButtonTop = (int) (cy + orbitR * Math.sin(Math.toRadians(64))) - btnR;
        int barTop = Math.min(plusButtonTop, minButtonTop - gap - blockHeight);
        placeRect(seekBar, cx - barW / 2, barTop, barW, barH);
        int progressTop = barTop + barH + gap;
        placeAt(textProgress, cx - textProgress.getMeasuredWidth() / 2, progressTop);
        placeAt(textOnline, cx - textOnline.getMeasuredWidth() / 2,
                progressTop + textProgress.getMeasuredHeight() + gap);
    }

    private void fitProgressWidth(int width) {
        fitTextWidth(textProgress, width - textProgress.getCompoundPaddingLeft()
                - textProgress.getCompoundPaddingRight());
    }

    private static void fitTextWidth(TextView view, int width) {
        float current = view.getTextScaleX();
        // measureText reflects the existing TextPaint scale; derive its natural width.
        float natural = 0;
        String[] lines = view.getText().toString().split("\\n", -1);
        for (String line : lines)
            natural = Math.max(natural, view.getPaint().measureText(line) / Math.max(.01f, current));
        float fit = natural <= 0 ? 1f : Math.min(1f, Math.max(1, width - 1) / natural);
        if (Math.abs(current - fit) > .001f) view.setTextScaleX(fit);
    }

    private static void measureInWidth(TextView text, int width) {
        text.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
    }
    private void measureText(TextView t) { t.measure(0, 0); }
    private float moreSlotCenterClearance(View slot) {
        int x = slot.getLeft() + slot.getWidth() / 2;
        int y = slot.getTop() + slot.getHeight() / 2;
        int margin = Math.max(1, btnR / 3);
        for (ImageButton fixed : orbitButtons) {
            if (fixed == null || fixed.getVisibility() != View.VISIBLE || fixed.getWidth() <= 0) continue;
            int dx = Math.max(fixed.getLeft() - x, x - fixed.getRight() + 1);
            int dy = Math.max(fixed.getTop() - y, y - fixed.getBottom() + 1);
            // Android 触控矩形右侧与下侧为开区间。
            margin = Math.min(margin, Math.max(dx, dy));
        }
        return Math.max(0, margin) / (float) Math.max(1, btnR / 3);
    }

    private void placeOnOrbit(View v, int deg, int w, int h) { placeOnOrbit(v, (float) deg, w, h); }
    private void placeOnOrbit(View v, float deg, int w, int h) {
        double rad = Math.toRadians(deg);
        int x = (int) (cx + orbitR * Math.cos(rad));
        int y = (int) (cy + orbitR * Math.sin(rad));
        placeRect(v, x - w / 2, y - h / 2, w, h);
    }
    private void placeAt(View v, int x, int y) {
        placeRect(v, x, y, v.getMeasuredWidth(), v.getMeasuredHeight());
    }
    private void placeRect(View v, int x, int y, int w, int h) {
        v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        v.layout(x, y, x + w, y + h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        //锁定态：控制盘只剩锁头，胶囊底纹与展开轨道边缘都不能残留，否则锁屏后仍能看到弧线。
        if (isLocked) return;
        float scale = radius / DR;
        drawArcCap(canvas, cx, cy, orbitR, DCAP * scale, -116, -64, arcFillPaint, true);
        //展开轨道描边必须同时满足「已展开 且 未锁定」：只判 moreOpened 会在锁屏后留下弧边。
        //更多列表左右显示：左侧时把弧段以竖直轴镜像（-38~38 → 142~218）。
        if (moreOpened && !isLocked) {
            double center = moreTrackCenter(moreSideLeft);
            drawArcCap(canvas, cx, cy, orbitR, btnR * 2f,
                    center - 38, center + 38, arcStrokePaint, false);
        }
    }

    // Keep the endpoints on a single unwrapped sweep: 142° to 218°, not −142° to 142°.
    static double moreTrackCenter(boolean left) {
        return left ? 180d : 0d;
    }

    private static void drawArcCap(Canvas c, int cx, int cy, float rMid, float thick,
                                   double a1, double a2, Paint paint, boolean fill) {
        float ro = rMid + thick / 2f, ri = rMid - thick / 2f;
        Path p = new Path();
        for (double a = a1; a < a2; a += 2) {
            double rad = Math.toRadians(a);
            float x = (float) (cx + ro * Math.cos(rad));
            float y = (float) (cy + ro * Math.sin(rad));
            if (a == a1) p.moveTo(x, y); else p.lineTo(x, y);
        }
        p.lineTo((float) (cx + ro * Math.cos(Math.toRadians(a2))),
                (float) (cy + ro * Math.sin(Math.toRadians(a2))));
        double u2x = Math.cos(Math.toRadians(a2)), u2y = Math.sin(Math.toRadians(a2));
        double t2x = -u2y, t2y = u2x;
        double c2x = cx + rMid * u2x, c2y = cy + rMid * u2y;
        for (int k = 1; k <= 12; k++) {
            double th = Math.PI * k / 12;
            float x = (float) (c2x + thick / 2 * (Math.cos(th) * u2x + Math.sin(th) * t2x));
            float y = (float) (c2y + thick / 2 * (Math.cos(th) * u2y + Math.sin(th) * t2y));
            p.lineTo(x, y);
        }
        for (double a = a2; a > a1; a -= 2) {
            double rad = Math.toRadians(a);
            p.lineTo((float) (cx + ri * Math.cos(rad)), (float) (cy + ri * Math.sin(rad)));
        }
        p.lineTo((float) (cx + ri * Math.cos(Math.toRadians(a1))),
                (float) (cy + ri * Math.sin(Math.toRadians(a1))));
        double u1x = Math.cos(Math.toRadians(a1)), u1y = Math.sin(Math.toRadians(a1));
        double t1x = -u1y, t1y = u1x;
        double c1x = cx + rMid * u1x, c1y = cy + rMid * u1y;
        for (int k = 1; k <= 12; k++) {
            double th = Math.PI + Math.PI * k / 12;
            float x = (float) (c1x + thick / 2 * (Math.cos(th) * u1x + Math.sin(th) * t1x));
            float y = (float) (c1y + thick / 2 * (Math.cos(th) * u1y + Math.sin(th) * t1y));
            p.lineTo(x, y);
        }
        p.close();
        c.drawPath(p, paint);
    }

    public void setMoreOpened(boolean opened) {
        if (opened && isLocked) return;
        this.moreOpened = opened;
        if (!opened) removeCallbacks(crownIdle);
        if (opened) {
            moreScroll = 0f;
        }
        scrollOverlay.setVisibility(opened && !isLocked ? View.VISIBLE : View.GONE);
        refreshMoreSlots();
        invalidate();
    }
    public boolean isMoreOpened() { return moreOpened; }

    /**
     * 展开/收起左侧「进度快进/快退」面板（2 按钮、不滚动，与右侧 more 对称）。
     * 快进/快退图标分别用 ⏭/⏮（双三角加竖线，测33）；实际跳转秒数由宿主从「快进快退秒数」设置读取。
     */
    public void setSeekPanelOpened(boolean opened) {
        if (opened && isLocked) return;
        this.seekPanelOpened = opened;
        boolean show = opened && !isLocked;
        for (int i = 0; i < seekSlots.length; i++) {
            seekSlots[i].setImageResource(i == SEEK_BACK
                    ? R.drawable.icon_fast_rewind_qookie : R.drawable.icon_fast_forward_qookie);
            applyButtonVisual(seekSlots[i], i == SEEK_BACK ? ACT_SEEK_BACK : ACT_SEEK_FWD);
            seekSlots[i].setVisibility(show ? View.VISIBLE : View.GONE);
        }
        //测32：展开进度面板时盖住锁定按钮（两按钮落在锁头 180° 两侧），收起时恢复。
        //恢复走 applyButtonOrder 以尊重用户的按钮顺序串/锁定开关配置，不擅自常亮锁头。
        this.seekPanelHidesLock = show;
        if (btnLock != null) {
            if (show) btnLock.setVisibility(View.GONE);
            else if (!isLocked) applyButtonOrder();
        }
        invalidate();
    }
    public boolean isSeekPanelOpened() { return seekPanelOpened; }

    /** 表冠（旋转编码器）滚动更多展开区：一格对应一个槽位；返回 true 表示已消费。 */
    public boolean onCrownScroll(float axisValue) {
        if (!moreOpened || isLocked || getVisibility() != VISIBLE) return false;
        // 原版手感：直接按轴值连续平滑滚动（不折算成整格、不节流），只按「通用」档灵敏度缩放。
        float scaled = axisValue * RotaryScrollHelper.scrollMultiplier(RotaryScrollHelper.RotaryPage.GENERAL);
        // 镜像只改变 X，不改变纵向位置或表冠滚动方向。
        setScrollOffset(moreScroll - scaled);
        call(host -> host.qookieScrollActive(true));
        removeCallbacks(crownIdle);
        postDelayed(crownIdle, 400);
        return true;
    }
    private final Runnable crownIdle = () -> call(host -> host.qookieScrollActive(false));

    /** 锁定 2 秒后自动隐藏锁头：锁定态只短暂提示解锁入口，随后不再挡画面。 */
    private static final long LOCK_HINT_MS = 2000L;
    private final Runnable hideLockHint = () -> {
        if (isLocked && btnLock != null) btnLock.setVisibility(View.GONE);
    };
    /** 锁定态下点画面临时唤出锁头，重新计时 2 秒后再次隐藏。 */
    public void peekLockButton() {
        if (!isLocked || btnLock == null || !lockBtnEnable) return;
        removeCallbacks(hideLockHint);
        btnLock.setVisibility(View.VISIBLE);
        postDelayed(hideLockHint, LOCK_HINT_MS);
    }

    public void setLocked(boolean locked) {
        this.isLocked = locked;
        if (locked) setMoreOpened(false);
        if (locked) setSeekPanelOpened(false);
        removeCallbacks(hideLockHint);
        int hidden = locked ? View.GONE : View.VISIBLE;
        if (locked) {
            for (ImageButton b : orbitButtons) {
                if (b == null || b == btnLock) continue;
                b.setVisibility(View.GONE);
            }
        } else {
            // 解锁后严格按「顺序串 + 各按钮开关」恢复，不能一律 VISIBLE（会覆盖顺序串配置）
            applyButtonOrder();
        }
        seekBar.setVisibility(hidden);
        textClock.setVisibility(!locked && clockShown ? View.VISIBLE : View.GONE);
        textBattery.setVisibility(hidden);
        if (capHitArea != null) capHitArea.setVisibility(hidden);
        textProgress.setVisibility(hidden);
        //人数显隐除了锁屏，还要遵从「显示实时人数」开关：关掉时即使解锁也不显示
        textOnline.setVisibility((!locked && onlineShown) ? View.VISIBLE : View.GONE);
        scrollOverlay.setVisibility((!locked && moreOpened) ? View.VISIBLE : View.GONE);
        refreshMoreSlots();
        if (locked) for (ImageButton b : moreSlots) b.setVisibility(View.GONE);
        if (locked) {
            //锁头先显示 2 秒作为解锁提示，随后自动隐藏；期间点画面可重新唤出
            btnLock.setVisibility(lockBtnEnable ? View.VISIBLE : View.GONE);
            if (lockBtnEnable) postDelayed(hideLockHint, LOCK_HINT_MS);
        } else {
            btnLock.setVisibility(lockBtnEnable ? View.VISIBLE : View.GONE);
        }
        applyButtonVisual(btnLock, ACT_LOCK);
        invalidate();
    }
    public void setClockShown(boolean shown) {
        clockShown = shown;
        textClock.setVisibility(!isLocked && shown ? View.VISIBLE : View.GONE);
    }
    /** 跟随播放页「显示实时人数」开关：关掉时隐藏人数（含初始与运行中切换）。 */
    public void setOnlineShown(boolean shown) {
        onlineShown = shown;
        textOnline.setVisibility(!isLocked && shown ? View.VISIBLE : View.GONE);
    }
    public void setBattery(String s) {
        if (s != null && s.equals(lastBatteryText)) return;
        lastBatteryText = s;
        textBattery.setText(s);
        requestLayout();
    }
    public void setProgressText(String s) {
        if (s == null) return;
        //缓存分母（总时长）：拖动时用它把落点拼成"落点/总时长"。
        //格式由 PlayerActivity 统一为 "当前/总"，取最后一个 '/' 之后的部分。
        int slash = s.lastIndexOf('/');
        if (slash >= 0 && slash < s.length() - 1) seekTotalText = s.substring(slash + 1);
        //拖动中播放 tick 仍会推送当前播放位置：此时不能覆盖手指落点文字
        if (userSeeking) return;
        if (s.equals(lastProgressText)) return;   //播放 tick 每 250ms 重复同一进度时不重排
        lastProgressText = s;
        textProgress.setText(s);
        requestLayout();
    }
    public void setOnline(String s) {
        //人数是所有更新路径（初始化/播放tick/定时拉取）的汇聚点：每次刷新都按
        //「显示实时人数」开关与锁定态校正可见性，确保关闭开关后任何路径都无法把人数显示出来。
        boolean visible = !isLocked && onlineShown;
        if (s.equals(lastOnlineText) && visible == lastOnlineVisible
                && textOnline.getVisibility() == (visible ? View.VISIBLE : View.GONE)) return;
        lastOnlineText = s;
        lastOnlineVisible = visible;
        if (!s.contentEquals(textOnline.getText())) {
            lastOnlineLayoutWidth = -1;
        }
        textOnline.setText(s);
        textOnline.setVisibility(visible ? View.VISIBLE : View.GONE);
        requestLayout();
    }

    public void setProgress(int progressMs, int maxMs) {
        if (seekBar.getMax() != maxMs) seekBar.setMax(Math.max(maxMs, 1));
        //拖动中播放 tick 的 setProgress 会每帧把 thumb 拉回播放位置，造成"拖不动"：
        //跳过，让 thumb 停留在手指落点；松手后 seek 完成，下一帧 tick 自然续上。
        if (userSeeking) return;
        seekBar.setProgress(progressMs);
    }
    public void setHighEnergyData(float[] data, int stepSec) { seekBar.setHighEnergyData(data, stepSec); }
    public void clearHighEnergyData() { seekBar.clearHighEnergyData(); }

    public void setPlaying(boolean playing) {
        if (lastPlaying != null && lastPlaying == playing) return;   //同一播放态不重复换图标/背景
        lastPlaying = playing;
        //新版播放器样式：新版深色 glyph player_icon_pause/play，强调色圆底 player_play_bg
        btnPlay.setImageResource(playing ? R.drawable.player_icon_pause : R.drawable.player_icon_play);
        applyButtonVisual(btnPlay, ACT_PLAY);
    }
}

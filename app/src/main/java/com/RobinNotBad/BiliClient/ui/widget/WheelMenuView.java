package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;

import java.util.ArrayList;
import java.util.List;

/**
 * qookie 环形主菜单（-UI- 图纸 gen_第12次修正.py / gen_wheel() 轮盘式、gen_fan() 扇叶式）。
 *
 * <p>设计域 440×440、圆屏圆心 (220,220)、R=175。几何严格按图纸逐点还原：
 * <pre>
 *   最外圈 R=175 仅模拟圆屏边界，不绘制实体（用户要求：外圈是模拟圆屏的）
 *   8 按钮：中径 rr=111，角度 -90+i*45，按图纸半径 br=38 排布；
 *           按钮外观与原版主菜单一致（background_menu_button + 原版图标 drawable）
 *   中心关闭键：外圈 R=56 仅作分割线；内圈 R=48 才是按钮（复用周围按钮底 + X）
 * </pre>
 * 扇叶式（gen_fan）：8 等分扇形，每片扇形本身就是按钮（底形/命中都按扇形，不套圆形按钮）；
 * 扇形内缘 56、外缘 167，径向分隔线位于扇区之间。
 *
 * <p>交互：推荐按钮原位置长按保留经典菜单的刷新操作；长按拖动只显示名称，
 * 也不跳转；只有点击（按下与抬起都在同一按钮、且未进入长按拖动）才触发跳转。
 * 中心关闭按钮返回。
 *
 * <p>qookie 增强：按下按钮显示半透明填充 + 图标缩小，快速点击用脉冲动画补全反馈；
 * 动态/消息按钮支持未读红点角标。
 */
public class WheelMenuView extends View {

    // —— 图纸设计域常量（供测试断言）——
    public static final float DESIGN = 440f;
    public static final float CENTER = 220f;
    public static final float R_OUT = 175f;          // 圆屏半径（仅几何基准，不绘制外圈实体）
    public static final float R_INNER_LINE = 167f;   // R-8（扇叶式分隔线外缘）
    public static final float BUTTON_RING = 111f;    // 轮盘按钮中径
    public static final float BUTTON_R = 38f;        // 轮盘按钮半径（图纸尺寸）
    public static final float FAN_RING = 112f;       // 扇叶图标中径
    /** 扇叶式按钮（每一片扇形）的内半径：从中心分割线外缘起。 */
    public static final float FAN_INNER_R = 56f;
    /**
     * 扇叶式按钮（每一片扇形）的外半径。A1：从图纸的 167 扩展到模拟圆屏边界 R_OUT(175) 之外，
     * 放大 1.25 后覆盖到视图边缘之外（180*1.25=225 > 220），让扇叶按钮铺满并溢出屏幕边缘。
     */
    public static final float FAN_OUTER_R = 180f;
    public static final int BUTTON_COUNT = 8;
    public static final float START_ANGLE = -90f;
    public static final float STEP_ANGLE = 45f;
    public static final float CANCEL_R = 56f;        // 中心最外圈：仅作分割线，不是按钮
    public static final float CANCEL_INNER_R = 48f;  // 中心内圈：关闭按钮半径
    /** 中心关闭按钮实际可点半径（外圈只作分割线，不参与点击）。 */
    public static final float CANCEL_BUTTON_R = CANCEL_INNER_R;
    public static final float CANCEL_X = 27f;        // 取消键 X 半长
    public static final float ICON_SCALE = 1.4375f;  // 1.25 * ICON_SCALE(1.15)（保留兼容断言）
    /** qookie 主菜单按压：按下时图标与整个按钮一起缩小到该比例，替换原放大式反馈。 */
    private static final float PRESS_SHRINK = 0.86f;

    public static final int STYLE_WHEEL = 0; // gen_wheel 轮盘式
    public static final int STYLE_FAN = 1;   // gen_fan 扇叶式

    /**
     * 本轮（名称不压按钮修复）：名称中心半径 = ring + BUTTON_R + LABEL_GAP_OUT，
     * 即落在按钮外缘「之外」。上一版名称中心半径=143，落在按钮外缘(149)内侧，
     * 文字压在图标下沿。现外移到 161：名称矩形与按钮圆心最短距 39.6>按钮半径38 不压图标，
     * 斜向角点仍在圆屏半径 175 内不溢出，相邻间距足够不重叠。
     * 即贴在按钮外缘略内侧、图标正下方。初版把名称放到按钮外缘之外（ring+BUTTON_R+GAP+半高≈159），
     * 3~4 字水平绘制时斜向角点会超出圆屏半径 175（放大 1.25 后几乎贴屏幕边）而溢出、相邻重叠。
     * 内嵌到 143 后既仍是「按钮下方」，又远离屏幕边缘且相邻间距足够。
     */
    static final float LABEL_GAP_OUT = 12f;
    /** 名称最大宽度/高度（设计域）。简化后多为 2 字（10sp 约 20），取 20；相邻中心距 >120 远不重叠。 */
    static final float LABEL_MAX_W = 20f;
    static final float LABEL_H = 10f;
    /** 名称最多显示字符数：2 字（总排/短片/必刷/追更等），足够辨识且横向不越界。 */
    static final int LABEL_MAX_CHARS = 2;
    /** 常驻名称字号(sp)：10sp 比初版 12sp 小，避免小屏溢出。A2 的 LABEL_SP_DEFAULT 与本值同为 10。 */
    private static final float LABEL_TEXT_SP = 10f;

    /** 长按判定阈值：按下超过该时长仍未抬起即进入"悬停浏览"态，不触发跳转。 */
    private static final long LONG_PRESS_MS = 350;

    /**
     * 菜单放大系数：图纸按钮环外缘 111+38=149，设计域半径 220，原占比仅 68%，边缘留白过多。
     * 放大到 1.25 倍使按钮环外缘占比 ≈85%，菜单更饱满；绘制与命中共用同一 scale，几何常量不变。
     */
    public static final float MENU_SCALE_BOOST = 1.25f;

    public static class WheelItem {
        public final String key;
        public final String label;
        /** 原版图标 drawable 资源 id（0=无图标/占位）。 */
        public final int iconRes;
        /** 未读角标数（0=不显示）。 */
        public int badge;
        public WheelItem(String key, String label) { this(key, label, 0, 0); }
        public WheelItem(String key, String label, int iconRes) { this(key, label, iconRes, 0); }
        public WheelItem(String key, String label, int iconRes, int badge) {
            this.key = key;
            this.label = label;
            this.iconRes = iconRes;
            this.badge = badge;
        }

        /**
         * 空占位：分页时用来对齐相位（比如末页只放得下 4 项，尾部两格留空）。
         * 空项不画圆、不命中——旧实现照画圆底却不画图标，用户看到 5 个空白圆，点了也没反应。
         */
        public boolean isEmpty() {
            return (key == null || key.isEmpty()) && iconRes == 0;
        }
    }

    public interface Listener {
        void onItemClick(String key);
        void onCancel();
        default void onSwipeBack() { onCancel(); }
        default void onItemLongClick(String key) {}
        /**
         * 槽位点击：index 是轮盘上的位置（0..7），key 是当前该位置的按钮。
         * 供排序预览按「位置」重选按钮用；默认空实现，普通菜单消费者无需关心。
         */
        default void onSlotClick(int index, String key) {}
    }

    private final List<WheelItem> items = new ArrayList<>();
    private Listener listener;
    private int style = STYLE_WHEEL;

    private int hoverIndex = -1;      // 当前悬停/选中的按钮，-1=无
    // —— A5 修订：表冠「滚动按钮」= 整盘绕中心旋转（按钮跟着转，不再只挪高亮）——
    // wheelRotation 为当前旋转角(度)，绘制/命中/名称都带它；中心关闭键固定在圆心不旋转。
    private float wheelRotation = 0f;
    private float wheelRotationTarget;
    private ValueAnimator rotationAnimator;
    /** 表冠每拨一格旋转的角度：与槽位夹角一致，按钮正好转到相邻按钮的位置。 */
    public static final float CROWN_ROLL_STEP = STEP_ANGLE;
    private boolean cancelHover = false;
    private String selectedLabel = "";

    // —— 交互状态 ——
    private int downIndex = -1;       // 按下命中的按钮
    private boolean downOnCancel = false;
    private boolean multiTouch;
    private long downTime;
    private boolean longPressMode = false; // 已进入长按悬停浏览态（不跳转）
    private boolean movedOffDown = false;  // 手指移离了按下的按钮
    // qookie 按压反馈：当前实际按住的按钮/取消键（抬起或取消时清除）
    private int pressedIndex = -1;
    private boolean pressedCancel = false;

    // —— qookie 主菜单按压缩放动画（按下缩小、抬起回弹）——
    // 单一连续动画：按下从当前值缩到 PRESS_SHRINK，抬起从当前值平滑回弹到 1，
    // 不再另起 sin 脉冲把 pressScale 拉回 1 重来（那正是「闪两下」的根因）。
    private float pressScale = 1f;
    private ValueAnimator pressAnimator;
    private boolean pressedBefore;

    // —— 翻页转场：整盘内容柔和 alpha 淡入（不旋转/缩放，避免绕心旋转的抖动感）——
    private ValueAnimator pageTurnAnimator;
    private float pageTurnProgress = 1f; // 0=刚开始，1=完成
    private int pageTurnDir = 1;          // +1 下翻 / -1 上翻
    /** 翻页淡入层画笔：给整盘按钮层做 alpha 淡入时用作 saveLayer 的 paint。 */
    private final Paint pageFadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** 当前页面对应的按钮 key：绘制时给该按钮加强调色高亮环（用户反馈「当前页面按钮高亮」）。 */
    private String highlightedKey = null;
    /** 本轮：是否在按钮下方常驻显示名称（默认关；开后中心不再显示长按悬停名）。 */
    private boolean showLabels = false;

    private final Paint main = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeText = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 扇叶式按钮底：与周边圆形按钮同一套卡片底色/描边。 */
    private final Paint sectorFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sectorStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path sectorPath = new Path();
    private final RectF sectorOuter = new RectF();
    private final RectF sectorInner = new RectF();
    /** 图标 drawable 缓存：动画逐帧重绘时不再每帧新建 drawable/filter。 */
    private final Drawable[] iconCache = new Drawable[BUTTON_COUNT];
    private int iconFilterColor = 0;
    private PorterDuffColorFilter iconFilter;
    /** 本轮：常驻按钮名称文字（与长按悬停名分开，字号更小、不投影过重）。 */
    private final Paint namePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 测33：图标高亮当前主题色；每次绘制据此构造 filter（选中/当前页 tint 用）。 */
    private int highlightColor = 0xFFF25C7C;

    /** 原版按钮底 background_menu_button（复用系统主题颜色）。 */
    private Drawable buttonBg;
    /** 中心关闭键图标：与周围按钮一样用 drawable 绘制，只按半径缩小。 */
    private Drawable closeIcon;

    public WheelMenuView(Context context) { super(context); init(); }
    public WheelMenuView(Context context, @Nullable AttributeSet attrs) { super(context, attrs); init(); }
    public WheelMenuView(Context context, @Nullable AttributeSet attrs, int defStyle) { super(context, attrs, defStyle); init(); }

    private void init() {
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
        buttonBg = ContextCompat.getDrawable(getContext(), R.drawable.background_menu_button);
        closeIcon = ContextCompat.getDrawable(getContext(), R.drawable.icon_qookie_close);
        if (closeIcon != null) closeIcon = closeIcon.mutate();

        //原版轮盘的弧线与外环是固定白色(0xFFE0E0E0)，刻意不跟随主题强调色：
        //此前这里空调 ThemeManager.getPrimary() 又把返回值丢掉，注释却写"复用系统主题颜色"，
        //既误导又把无关注释放进单测环境，故直接删掉该调用。
        int mono = 0xFFE0E0E0; // 原版白：弧线/外环/分隔线统一用它
        main.setStyle(Paint.Style.STROKE);
        main.setColor(mono);
        main.setStrokeWidth(2.2f);
        main.setStrokeCap(Paint.Cap.ROUND);
        main.setStrokeJoin(Paint.Join.ROUND);
        light.setStyle(Paint.Style.STROKE);
        light.setColor(mono);
        light.setAlpha(140);
        light.setStrokeWidth(1.5f);
        light.setStrokeCap(Paint.Cap.ROUND);
        light.setStrokeJoin(Paint.Join.ROUND);
        labelPaint.setColor(0xFFFFFFFF);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTextSize(13f * getResources().getDisplayMetrics().density);
        labelPaint.setShadowLayer(3f, 0f, 0f, 0xFF000000);

        //本轮：常驻名称文字——居中、较小字号、轻微阴影保证在任意底色上可读
        namePaint.setColor(0xFFFFFFFF);
        namePaint.setTextAlign(Paint.Align.CENTER);
        namePaint.setTextSize(LABEL_TEXT_SP * getResources().getDisplayMetrics().density);
        namePaint.setShadowLayer(2f, 0f, 0f, 0xFF000000);

        //按压反馈：半透明白填充，按下时叠在按钮底上（透明度随按压动画渐变）
        pressFill.setStyle(Paint.Style.FILL);
        pressFill.setColor(0xFFFFFFFF);
        pressFill.setAlpha(0x45);
        //扇叶式按钮底：与 background_menu_button 的卡片底/描边同色，保证和圆形按钮风格统一
        sectorFill.setStyle(Paint.Style.FILL);
        sectorFill.setColor(0x4D262626);
        sectorStroke.setStyle(Paint.Style.STROKE);
        sectorStroke.setColor(0xFF363636);
        sectorStroke.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density * 0.5f));
        sectorStroke.setStrokeJoin(Paint.Join.ROUND);
        //未读红点：主题强调色（onDraw 中动态取），白字加粗
        badgeFill.setStyle(Paint.Style.FILL);
        badgeFill.setColor(0xFFF25C7C);
        badgeText.setColor(0xFFFFFFFF);
        badgeText.setTextAlign(Paint.Align.CENTER);
        badgeText.setFakeBoldText(true);
        for (int i = 0; i < BUTTON_COUNT; i++) nameRects[i] = new RectF();
    }

    /**
     * 测33：图标是否高亮（改为「图标本身变主题色」而非描边环）。
     * 选中（按下/悬停）与当前页面两种情形都算高亮。纯函数供单测钉死。
     */
    static boolean isIconHighlighted(int index, int hoverIndex, int pressedIndex,
                                     String highlightedKey, String itemKey) {
        if (index < 0) return false;
        if (index == hoverIndex || index == pressedIndex) return true;
        return highlightedKey != null && !highlightedKey.isEmpty() && highlightedKey.equals(itemKey);
    }

    /** 设置当前页面对应的菜单按钮 key；该按钮在轮盘上以强调色高亮。null/空=不高亮。 */
    public void setHighlightedKey(String key) {
        this.highlightedKey = (key == null || key.isEmpty()) ? null : key;
        invalidate();
    }

    public String getHighlightedKey() { return highlightedKey; }

    public void setItems(List<WheelItem> list) {
        labelItemsVersion++;
        items.clear();
        if (list != null) items.addAll(list);
        for (int i = 0; i < iconCache.length; i++) {
            iconCache[i] = null;
            drawnLabels[i] = i < items.size() ? clippedLabel(items.get(i).label) : "";
        }
        resetTouch();
        invalidate();
    }

    public void setListener(Listener l) { this.listener = l; }
    public void setStyle(int s) { this.style = (s == STYLE_FAN) ? STYLE_FAN : STYLE_WHEEL; invalidate(); }

    /**
     * 翻页转场：整盘内容柔和淡入（进度 0→1），只做 alpha 不做旋转/缩放。
     * 此前用整盘绕心旋转 9° + 缩放 0.86→1，圆形轮盘看起来像"抖一下"，观感差；
     * 现在方向仅保留给测试/语义，视觉上统一为无位移的淡入，稳定不晃。
     * 与按压动画相互独立；关界面动画时直接落终态。
     *
     * @param direction +1 下翻、-1 上翻
     */
    public void animatePageTurn(int direction) {
        if (pageTurnAnimator != null) {
            pageTurnAnimator.cancel();
            pageTurnAnimator = null;
        }
        pageTurnDir = direction >= 0 ? 1 : -1;
        int dur = DesignTokens.duration(240);
        if (dur <= 0) {
            pageTurnProgress = 1f;
            invalidate();
            return;
        }
        try {
            pageTurnProgress = 0f;
            pageTurnAnimator = ValueAnimator.ofFloat(0f, 1f);
            pageTurnAnimator.setDuration(dur);
            pageTurnAnimator.setInterpolator(new DecelerateInterpolator(1.4f));
            pageTurnAnimator.addUpdateListener(a -> {
                pageTurnProgress = (float) a.getAnimatedValue();
                invalidate();
            });
            pageTurnAnimator.start();
        } catch (RuntimeException ignored) {
            pageTurnProgress = 1f;
            invalidate();
        }
    }

    /** 本轮：设置是否在按钮下方常驻显示名称；开启后中心取消键不再显示长按悬停名。 */
    public void setShowLabels(boolean show) {
        if (this.showLabels == show) return;
        this.showLabels = show;
        invalidate();
    }

    public boolean isShowLabels() { return showLabels; }

    // —— A2：名称字号 / 名称轨道半径可自定义 ——
    /** 名称字号默认值(sp)，与图纸一致。 */
    public static final float LABEL_SP_DEFAULT = 10f;
    /** 名称轨道外扩默认值(相对按钮环)，与图纸 LABEL_GAP_OUT 一致。 */
    public static final float LABEL_RADIUS_DEFAULT = 12f;
    /** 字号可取值上限/下限，防止字号过大压按钮或过小看不清。 */
    public static final float LABEL_SP_MIN = 6f, LABEL_SP_MAX = 18f;
    /**
     * Preserve the historical 8..18 interval for user settings/import/export.
     * When a particular screen is tight, layout uses measured text rather than
     * rewriting the saved value or forcing the user back to the default.
     */
    public static final float LABEL_RADIUS_MIN = 8f, LABEL_RADIUS_MAX = 18f;

    private float labelSp = LABEL_SP_DEFAULT;
    private float labelGapOut = LABEL_RADIUS_DEFAULT;

    /** 把字号夹到安全区间；纯函数供单测。 */
    static float clampLabelSp(float sp) {
        if (Float.isNaN(sp)) return LABEL_SP_DEFAULT;
        return Math.max(LABEL_SP_MIN, Math.min(LABEL_SP_MAX, sp));
    }

    /** 把名称轨道外扩夹到安全区间；纯函数供单测。 */
    static float clampLabelRadius(float gap) {
        if (Float.isNaN(gap)) return LABEL_RADIUS_DEFAULT;
        return Math.max(LABEL_RADIUS_MIN, Math.min(LABEL_RADIUS_MAX, gap));
    }

    /** A2：设置名称字号(sp)，内部夹取安全区间。 */
    public void setLabelSp(float sp) {
        float clamped = clampLabelSp(sp);
        if (clamped == labelSp) return;
        labelSp = clamped;
        namePaint.setTextSize(labelSp * getResources().getDisplayMetrics().density);
        invalidate();
    }

    public float getLabelSp() { return labelSp; }

    /** A2：设置名称轨道相对按钮环的外扩距离(设计域单位)，内部夹取安全区间。 */
    public void setLabelRadius(float gap) {
        float clamped = clampLabelRadius(gap);
        if (clamped == labelGapOut) return;
        labelGapOut = clamped;
        invalidate();
    }

    public float getLabelRadius() { return labelGapOut; }

    // —— 本轮：按钮所在轨道半径可调（主菜单轮盘/扇叶共用）——
    /** 按钮环半径默认值（图纸 111）。 */
    public static final float BUTTON_RING_DEFAULT = BUTTON_RING;
    /**
     * 允许范围：8 个按钮的相邻中心距为 2r sin(π/8)，大于直径 76 需 r > 99.3，取 102 留出像素取整余量。
     * 上限受名称轨道约束——开启常驻名称时名称中心半径 = ring + BUTTON_R(38) + LABEL_GAP_OUT(12)，
     * 须不超过 {@link #LABEL_OUTER_MAX}(162)，否则文字会越出圆屏或压回按钮，故取 113。
     */
    public static final float BUTTON_RING_MIN = 102f, BUTTON_RING_MAX = 113f;
    private float buttonRing = BUTTON_RING;

    /** 把按钮轨道半径夹到安全区间；纯函数供单测。 */
    static float clampButtonRing(float ring) {
        if (Float.isNaN(ring)) return BUTTON_RING_DEFAULT;
        return Math.max(BUTTON_RING_MIN, Math.min(BUTTON_RING_MAX, ring));
    }

    /** 设置按钮所在轨道半径（图纸单位），内部夹取安全区间。 */
    public void setButtonRing(float ring) {
        float clamped = clampButtonRing(ring);
        if (clamped == buttonRing) return;
        buttonRing = clamped;
        invalidate();
    }

    public float getButtonRing() { return buttonRing; }

    /** 当前样式实际使用的轨道半径：扇叶式图标环保留与轮盘 1 单位的原始图纸差值。 */
    private float effectiveRing(int style) {
        return style == STYLE_FAN ? buttonRing + (FAN_RING - BUTTON_RING) : buttonRing;
    }

    // —— A5 修订：表冠「滚动按钮」= 整盘绕中心旋转（按钮跟着转，不再只挪高亮）——
    /** 把角度归一化到 [0,360)，纯函数供单测。 */
    static float normalizeRotation(float deg) {
        float r = deg % 360f;
        return r < 0f ? r + 360f : r;
    }

    /** 表冠拨一格的目标角（归一化，纯函数供单测）；dir=0 归一当前角。 */
    static float nextRotation(float current, int dir) {
        if (dir == 0) return normalizeRotation(current);
        return normalizeRotation(current + (dir > 0 ? 1f : -1f) * CROWN_ROLL_STEP);
    }

    /** 槽位 index 在旋转角 rotation 下的绘制角度（度）；纯函数供单测，绘制/命中共用。 */
    static float slotAngle(int index, float rotation) {
        return START_ANGLE + index * STEP_ANGLE + rotation;
    }

    /** 由屏幕角度反推槽位下标（纯函数供单测）；n<=0 返回 -1。 */
    static int slotFromAngle(float deg, float rotation, int n) {
        if (n <= 0) return -1;
        double rel = ((deg - START_ANGLE - rotation) % 360.0 + 360.0) % 360.0;
        return (int) Math.round(rel / STEP_ANGLE) % n;
    }

    /** 当前整盘旋转角(度)，供测试/状态读取。 */
    public float getWheelRotation() { return wheelRotation; }

    /**
     * 表冠「滚动按钮」：整盘绕中心旋转一格（按钮位置跟着转），dir>0 顺转、dir<0 倒转。
     *
     * <p>关键修复（用户反馈「顺时针永远滚不过去、会跳回来」）：旋转角必须在<b>不归一化</b>的
     * 连续角上累加和插值。此前每帧都把角度 normalize 到 [0,360)，当连续顺时针从 315° 累加
     * 跨过 360° 时，目标角被 snapRotation 折回 0°/45°，from=360-ε 而 to=45，ValueAnimator
     * 于是「反向倒退」一大圈——视觉上就是滚到某点就跳回、永远过不去。现在 wheelRotation
     * 保留连续值（可为负、可超 360），绘制/命中的 cos/sin 与取模天然处理任意角度。
     */
    public boolean crownRoll(int dir) {
        if (dir == 0) return false;
        int n = Math.min(items.size(), BUTTON_COUNT);
        if (n <= 0) return false;
        //在连续角上 +/− 一整格，绝不经 snapRotation/归一化折返，避免跨 360° 时反向跳回。
        float from = wheelRotation;
        float to = wheelRotationTarget += (dir > 0 ? CROWN_ROLL_STEP : -CROWN_ROLL_STEP);
        cancelCrownAnimation();
        int dur = DesignTokens.duration(200);
        if (dur <= 0) {
            wheelRotation = to;
            invalidate();
            return true;
        }
        try {
            rotationAnimator = ValueAnimator.ofFloat(from, to);
            rotationAnimator.setDuration(dur);
            rotationAnimator.setInterpolator(new DecelerateInterpolator());
            rotationAnimator.addUpdateListener(a -> {
                wheelRotation = (float) a.getAnimatedValue(); //连续角，不归一化
                invalidate();
            });
            rotationAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    if (rotationAnimator != a) return;
                    rotationAnimator = null;
                    wheelRotation = to;
                    invalidate();
                }
            });
            rotationAnimator.start();
        } catch (RuntimeException ignored) {
            wheelRotation = to;
            invalidate();
        }
        return true;
    }

    private void cancelCrownAnimation() {
        ValueAnimator old = rotationAnimator;
        rotationAnimator = null;
        if (old != null) old.cancel();
    }

    /**
     * 把任意角度吸附到最近的 STEP_ANGLE 整数倍（纯函数供单测）。
     *
     * <p>注意：此函数<b>只供测试/显示归一口径</b>，绝不参与 crownRoll 的动画插值——
     * 它把 360°→0° 的折返正是「顺时针跳回」的根因。
     */
    static float snapRotation(float deg) {
        float step = Math.round(deg / STEP_ANGLE) * STEP_ANGLE;
        return normalizeRotation(step);
    }

    public int getHoverIndex() { return hoverIndex; }

    /**
     * 本轮：常驻名称的绘制中心（设计域相对圆心的偏移 [dx,dy]）——沿按钮径向朝外，
     * 落在按钮外缘再往外 LABEL_GAP_OUT 处（不压图标）。纯函数供单测钉死「不压按钮/不重叠/不溢出/不压中心」几何。
     */
    static float[] labelOffset(int index, int style) {
        return labelOffset(index, style, LABEL_GAP_OUT, 0f);
    }

    /** A2：可传入自定义轨道外扩的 labelOffset；纯函数供单测钉死几何。 */
    static float[] labelOffset(int index, int style, float gapOut) {
        return labelOffset(index, style, gapOut, 0f);
    }

    /** A5：带整盘旋转角的 labelOffset，名称随按钮一起绕心转。 */
    static float[] labelOffset(int index, int style, float gapOut, float rotation) {
        float ring = (style == STYLE_FAN) ? FAN_RING : BUTTON_RING;
        return labelOffset(index, style, gapOut, rotation, ring);
    }

    /**
     * 名称中心相对圆心的安全上限（图纸单位）。
     *
     * <p>按名称最大宽 20、高 10 核出：斜向 45° 槽位最远角点
     * hypot(r·cos45 + 10, r·sin45 + 5) 在 r=162 时约 172.7 < 圆屏 175。
     * 按钮环/外扩调大时把名称中心夹在此半径内，避免任何设置组合下文字越出圆屏。
     */
    static final float LABEL_OUTER_MAX = 162f;

    /** 带自定义按钮轨道半径的 labelOffset：名称仍沿按钮环半径向外排布，旋转时随按钮绕心转。 */
    static float[] labelOffset(int index, int style, float gapOut, float rotation, float ring) {
        double a = Math.toRadians(slotAngle(index, rotation));
        float r = Math.min(ring + BUTTON_R + gapOut, LABEL_OUTER_MAX);
        return new float[]{(float) (r * Math.cos(a)), (float) (r * Math.sin(a))};
    }

    /**
     * 本轮：相邻两个名称中心的最小间距（设计域）。按钮环半径越大、夹角越大，间距越大；
     * 需大于 {@link #LABEL_MAX_W} 才不会横向重叠。纯函数供单测。
     */
    static float labelMinSpacing(int style) {
        float ring = (style == STYLE_FAN) ? FAN_RING : BUTTON_RING;
        float r = ring + BUTTON_R + LABEL_GAP_OUT;
        // 相邻槽位夹角 STEP_ANGLE，弦长 = 2*r*sin(theta/2)
        return (float) (2.0 * r * Math.sin(Math.toRadians(STEP_ANGLE / 2f)));
    }

    /** 本轮：名称离圆心最近距离（设计域），须大于取消键半径才不会压到中心。 */
    static float labelInnerRadius(int style) {
        float ring = (style == STYLE_FAN) ? FAN_RING : BUTTON_RING;
        return ring + BUTTON_R + LABEL_GAP_OUT - LABEL_H / 2f;
    }

    /** 本轮：名称文字截断到 LABEL_MAX_CHARS 个字符，控制宽度避免重叠/越界。 */
    static String clippedLabel(String label) {
        if (label == null) return "";
        return label.length() <= LABEL_MAX_CHARS ? label : label.substring(0, LABEL_MAX_CHARS);
    }

    /** 更新某个菜单项的未读角标（动态/消息），无变化则不重绘。 */
    public void setBadge(String key, int count) {
        if (key == null) return;
        boolean changed = false;
        for (WheelItem item : items) {
            if (key.equals(item.key) && item.badge != count) {
                item.badge = count;
                changed = true;
            }
        }
        if (changed) invalidate();
    }

    /** 当前按压的按钮下标（-1=无），供测试断言按压反馈状态。 */
    public int getPressedIndex() { return pressedIndex; }
    /** 当前是否按压在中心取消键上（供测试断言）。 */
    public boolean isPressedCancel() { return pressedCancel; }

    /** 设计域→像素的等比缩放与圆心（取较短边居中，含菜单放大系数）。 */
    private float scale() { return Math.min(getWidth(), getHeight()) / DESIGN * MENU_SCALE_BOOST; }
    private float cx() { return getWidth() / 2f; }
    private float cy() { return getHeight() / 2f; }

    // Fit the real horizontal glyph rectangle, not its half-diagonal in all directions.
    // Radial projection guarantees it stays outside the button; the outer equation
    // uses the furthest rectangle corner, so the same proof works in every rotation.
    static float labelFitScale(float radiusPx, float buttonOuterPx, float screenRadiusPx,
                               float widthPx, float heightPx, float ux, float uy) {
        float absX = Math.abs(ux), absY = Math.abs(uy);
        float hx = widthPx / 2f, hy = heightPx / 2f;
        float radial = absX * hx + absY * hy;
        float limit = screenRadiusPx - 1f;
        if (radial <= 0 || hx * hx + hy * hy <= 0) return 1f;
        if (radiusPx <= buttonOuterPx + 1 || radiusPx >= limit) return 0f;
        float inner = (radiusPx - buttonOuterPx - 1f) / radial;
        double b = radiusPx * radial;
        double c = (double) limit * limit - (double) radiusPx * radiusPx;
        float outer = (float) (c / (b + Math.sqrt(b * b + (hx * hx + hy * hy) * c)));
        return Math.max(0f, Math.min(1f, Math.min(inner, outer)));
    }

    /** Return a safe label radius, using the preferred placement if it fits.
     * Otherwise seek the best fit in the narrow annulus; no saved value changes.
     */
    static float fittedLabelRadius(float preferred, float buttonOuter, float screenRadius,
                                   float w, float h, float ux, float uy) {
        float bestRadius = preferred;
        float bestFit = labelFitScale(preferred, buttonOuter, screenRadius, w, h, ux, uy);
        if (bestFit >= 1f) return preferred;
        // The interval is small, and the midpoint is nearly optimal. Try a few
        // neighboring locations to account for the exact outer-circle corner bound.
        float room = screenRadius - buttonOuter;
        for (int i = 3; i <= 5; i++) {
            float candidate = buttonOuter + room * i / 8f;
            float fit = labelFitScale(candidate, buttonOuter, screenRadius, w, h, ux, uy);
            if (fit > bestFit + .001f) {
                bestFit = fit;
                bestRadius = candidate;
            }
        }
        return bestRadius;
    }

    private final android.graphics.Rect nameBounds = new android.graphics.Rect();
    // Cached draw-space geometry. Names stay in their own outer band; badges only
    // move/shrink if their normal upper-right location is unsafe on this frame.
    private final RectF[] nameRects = new RectF[BUTTON_COUNT];
    private final String[] drawnLabels = new String[BUTTON_COUNT];
    private final float[] nameFit = new float[BUTTON_COUNT], nameBaselineOffset = new float[BUTTON_COUNT];
    private final float[] nameGlyphHeight = new float[BUTTON_COUNT], nameGlyphWidth = new float[BUTTON_COUNT];
    private final float[] verticalFirstBaseline = new float[BUTTON_COUNT], verticalSecondBaseline = new float[BUTTON_COUNT];
    private final boolean[] nameVertical = new boolean[BUTTON_COUNT];
    private static final float NAME_SECTOR_TAN = (float) Math.tan(Math.toRadians(STEP_ANGLE / 2f));
    private static final float[] NAME_ANGLE_COS = new float[11], NAME_ANGLE_SIN = new float[11];
    static {
        for (int i=0; i<NAME_ANGLE_COS.length; i++) {
            double a=Math.toRadians(i==0 ? 0 : ((i+1)/2)*4*(i%2==1?-1:1));
            NAME_ANGLE_COS[i]=(float)Math.cos(a); NAME_ANGLE_SIN[i]=(float)Math.sin(a);
        }
    }
    private int labelItemsVersion, cachedItemsVersion=-1, cachedNameWidth=-1, cachedNameHeight=-1, cachedNameStyle=-1;
    private float cachedNameRing, cachedNameRotation, cachedNameTextSize, cachedNameGap;
    private boolean cachedShowNames;
    private float searchX, searchY, searchFit;
    private final float[] itemX = new float[BUTTON_COUNT], itemY = new float[BUTTON_COUNT];
    private final float[] badgeX = new float[BUTTON_COUNT], badgeY = new float[BUTTON_COUNT], badgeR = new float[BUTTON_COUNT];
    private final Paint.FontMetrics badgeMetrics = new Paint.FontMetrics();
    private static final float[] BADGE_DX = new float[16], BADGE_DY = new float[16];
    static {
        for (int i = 0; i < BADGE_DX.length; i++) {
            double a = i * Math.PI / 8;
            BADGE_DX[i] = (float) Math.cos(a);
            BADGE_DY[i] = (float) Math.sin(a);
        }
    }

    private boolean namesDirty(float ring) {
        boolean changed = cachedItemsVersion!=labelItemsVersion || cachedNameWidth!=getWidth()
                || cachedNameHeight!=getHeight() || cachedNameStyle!=style || cachedNameRing!=ring || cachedNameRotation!=wheelRotation
                || cachedNameTextSize!=namePaint.getTextSize() || cachedNameGap!=labelGapOut || cachedShowNames!=showLabels;
        if (changed) {
            cachedItemsVersion=labelItemsVersion; cachedNameWidth=getWidth(); cachedNameHeight=getHeight();
            cachedNameStyle=style; cachedNameRing=ring; cachedNameRotation=wheelRotation; cachedNameTextSize=namePaint.getTextSize();
            cachedNameGap=labelGapOut; cachedShowNames=showLabels;
        }
        return changed;
    }

    private void layoutName(int i, String name, float x, float y, float buttonOuterPx, float br, int n) {
        float dx = x - cx(), dy = y - cy();
        float radius = (float) Math.hypot(dx, dy);
        if (radius <= 0 || name.isEmpty()) return;
        float ux = dx / radius, uy = dy / radius;
        float screen = Math.min(cx(), cy());
        namePaint.getTextBounds(name, 0, name.length(), nameBounds);
        float advance = namePaint.measureText(name);
        float halfWidth = Math.max(Math.abs(nameBounds.left - advance / 2f),
                Math.abs(nameBounds.right - advance / 2f));
        float width = Math.max(advance, 2 * halfWidth), height = nameBounds.height();
        float baseline = -(nameBounds.top + nameBounds.bottom) / 2f;
        float minInkH=Float.POSITIVE_INFINITY, minInkW=Float.POSITIVE_INFINITY;
        float firstH=0, secondH=0, firstW=0, secondW=0, firstBaseline=0, secondBaseline=0;
        for (int j=0;j<name.length();j++) {
            namePaint.getTextBounds(name,j,j+1,nameBounds);
            if (nameBounds.isEmpty()) continue;
            minInkH=Math.min(minInkH,nameBounds.height()); minInkW=Math.min(minInkW,nameBounds.width());
            float charAdvance=namePaint.measureText(name,j,j+1);
            float charWidth=Math.max(charAdvance,2*Math.max(Math.abs(nameBounds.left-charAdvance/2),
                    Math.abs(nameBounds.right-charAdvance/2)));
            if(j==0){firstH=nameBounds.height(); firstW=charWidth; firstBaseline=-(nameBounds.top+nameBounds.bottom)/2f;}
            else if(j==1){secondH=nameBounds.height(); secondW=charWidth; secondBaseline=-(nameBounds.top+nameBounds.bottom)/2f;}
        }
        if (Float.isInfinite(minInkH) || Float.isInfinite(minInkW) || height<=0 || width<=0) return;
        float best = fittedLabelRadius(radius, buttonOuterPx, screen, width, height, ux, uy);
        float fit = labelFitScale(best, buttonOuterPx, screen, width, height, ux, uy);
        float oldX=cx()+ux*best,oldY=cy()+uy*best;
        // Keep normal, sufficiently readable labels exactly where their user setting placed
        // them. On tiny extreme rings the old full-annulus projection unnecessarily makes
        // 2 CJK characters 6-8 pixels high. Find a real non-overlapping upright position.
        float minFit = Math.max(Math.min(12f,minInkH)/minInkH, Math.min(10f,minInkW)/minInkW);
        if (fit >= minFit && labelBoxSafe(i,oldX,oldY,width*fit,height*fit,br,n,ux,uy)) {
            applyName(i,oldX,oldY,width,height,fit,minInkH,minInkW,baseline,false,0,0);
            return;
        }
        float stackedGap=Math.max(1f,namePaint.getTextSize()*.08f);
        float stackWidth=Math.max(firstW,secondW), stackHeight=firstH+secondH+stackedGap;
        boolean canStack=name.length()==2 && isCjk(name.charAt(0)) && isCjk(name.charAt(1)) && firstH>0 && secondH>0;
        for (int level=0;level<2;level++) {
            float minimum = level==0 ? minFit : Math.max(Math.min(11f,minInkH)/minInkH, Math.min(9f,minInkW)/minInkW);
            if (searchReadableName(i,x,y,width,height,minimum,br,n,ux,uy)) {
                applyName(i,searchX,searchY,width,height,searchFit,minInkH,minInkW,baseline,false,0,0);
                return;
            }
            // Never rotate Latin/mixed names. For two CJK characters only, the side
            // sector may support a vertical name at a readable size without moving a button.
            if (canStack && searchReadableName(i,x,y,stackWidth,stackHeight,minimum,br,n,ux,uy)) {
                applyName(i,searchX,searchY,stackWidth,stackHeight,searchFit,minInkH,minInkW,baseline,true,
                        -stackHeight/2+firstH/2+firstBaseline,
                        stackHeight/2-secondH/2+secondBaseline);
                return;
            }
        }
        // An unusual user-supplied very small/long label must still be safe rather than
        // overflow the screen. Keep the old radial fit if no readable alternative exists.
        applyName(i,oldX,oldY,width,height,fit,minInkH,minInkW,baseline,false,0,0);
    }

    private static boolean isCjk(char c) { return (c>=0x3400 && c<=0x9fff) || (c>=0xf900 && c<=0xfaff); }

    private void applyName(int i,float x,float y,float w,float h,float fit,float inkh,float inkw,
                           float baseline,boolean vertical,float base0,float base1) {
        nameFit[i]=fit; nameGlyphHeight[i]=inkh*fit; nameGlyphWidth[i]=inkw*fit;
        nameBaselineOffset[i]=baseline; nameVertical[i]=vertical;
        verticalFirstBaseline[i]=base0; verticalSecondBaseline[i]=base1;
        nameRects[i].set(x-w*fit/2,y-h*fit/2,x+w*fit/2,y+h*fit/2);
    }

    private boolean searchReadableName(int i,float px,float py,float width,float height,float minimum,
                                       float br,int n,float ux,float uy) {
        float itemRadius=(float)Math.hypot(itemX[i]-cx(),itemY[i]-cy());
        float start=itemRadius+br*.55f, end=Math.min(cx(),cy())-2f;
        float bestDist=Float.POSITIVE_INFINITY; searchFit=0;
        // Bounded, deterministic candidates within the same 45° sector. Draw-space
        // geometry is cached when rotation/size/settings/items are unchanged.
        for(int a=0;a<NAME_ANGLE_COS.length;a++) {
            float vx=ux*NAME_ANGLE_COS[a]-uy*NAME_ANGLE_SIN[a];
            float vy=uy*NAME_ANGLE_COS[a]+ux*NAME_ANGLE_SIN[a];
            for(int r=0;r<=8;r++) {
                float distance=start+(end-start)*r/8f;
                float x=cx()+vx*distance,y=cy()+vy*distance;
                if(!labelBoxSafe(i,x,y,width*minimum,height*minimum,br,n,ux,uy))continue;
                float d=(x-px)*(x-px)+(y-py)*(y-py);
                if(d<bestDist){bestDist=d;searchX=x;searchY=y;}
            }
        }
        if(Float.isInfinite(bestDist))return false;
        // The nearest viable position can still grow, but never leave its own
        // sector, overlap a button or obscure another label already placed.
        float lo=minimum,hi=1f;
        for(int k=0;k<7;k++) {
            float mid=(lo+hi)/2f;
            if(labelBoxSafe(i,searchX,searchY,width*mid,height*mid,br,n,ux,uy))lo=mid;else hi=mid;
        }
        searchFit=lo;
        return true;
    }

    private boolean labelBoxSafe(int i,float x,float y,float w,float h,float br,int n,float ux,float uy) {
        if(w<=0 || h<=0)return false;
        float l=x-w/2,t=y-h/2,r=x+w/2,b=y+h/2;
        float cx=cx(),cy=cy(),outer=Math.min(cx,cy)-1f;
        for(int a=0;a<4;a++) {
            float vx=((a&1)==0?l:r)-cx,vy=((a&2)==0?t:b)-cy;
            if(vx*vx+vy*vy>outer*outer)return false;
            float radial=ux*vx+uy*vy;
            if(radial<=0 || Math.abs(ux*vy-uy*vx)>radial*NAME_SECTOR_TAN)return false;
        }
        float close=CANCEL_R*scale()+1f, clear=br+1f;
        if(distanceSquaredFromRect(cx,cy,l,t,r,b)<close*close)return false;
        for(int j=0;j<n;j++) {
            if(items.get(j).isEmpty())continue;
            if(distanceSquaredFromRect(itemX[j],itemY[j],l,t,r,b)<clear*clear)return false;
            RectF box=nameRects[j];
            if(j!=i && !box.isEmpty() && l<box.right+1f && r>box.left-1f && t<box.bottom+1f && b>box.top-1f)return false;
        }
        return true;
    }

    private void drawName(Canvas canvas, int i, String name) {
        RectF box = nameRects[i];
        if (box.isEmpty()) return;
        float x = box.centerX(), y = box.centerY();
        int checkpoint = canvas.save();
        canvas.scale(nameFit[i], nameFit[i], x, y);
        if(nameVertical[i]) {
            canvas.drawText(name,0,1,x,y+verticalFirstBaseline[i],namePaint);
            canvas.drawText(name,1,2,x,y+verticalSecondBaseline[i],namePaint);
        } else canvas.drawText(name, x, y + nameBaselineOffset[i], namePaint);
        canvas.restoreToCount(checkpoint);
    }

    private static float distanceSquaredFromRect(float x,float y,float l,float t,float r,float b) {
        float dx=Math.max(0f,Math.max(l-x,x-r)),dy=Math.max(0f,Math.max(t-y,y-b));
        return dx*dx+dy*dy;
    }
    static float distanceFromRect(float x, float y, float l, float t, float r, float b) {
        return (float)Math.sqrt(distanceSquaredFromRect(x,y,l,t,r,b));
    }

    /** Maximum safe badge radius at one candidate point. Never steal a neighbour's
     * label, button or the centre-close affordance. The original upper-right chip
     * may overlap the edge of its own icon; displaced chips preserve that icon. */
    private float badgeClearance(int i, float x, float y, float desired, float br, float closeR,
                                 int n, boolean avoidOwnIcon) {
        float available = Math.min(desired, Math.min(cx(), cy()) - 1f - (float) Math.hypot(x - cx(), y - cy()));
        available = Math.min(available, (float) Math.hypot(x - cx(), y - cy()) - closeR - 1f);
        float ownDistance = (float) Math.hypot(x - itemX[i], y - itemY[i]);
        available = Math.min(available, ownDistance - 2f); // keep the icon centre readable
        if (avoidOwnIcon) {
            float half = br * .62f;
            available = Math.min(available, distanceFromRect(x, y, itemX[i] - half, itemY[i] - half,
                    itemX[i] + half, itemY[i] + half) - 1f);
        }
        for (int j = 0; j < n && available > 0f; j++) {
            if (items.get(j).isEmpty()) continue;
            RectF box = nameRects[j];
            if (!box.isEmpty()) available = Math.min(available,
                    distanceFromRect(x, y, box.left, box.top, box.right, box.bottom) - 2f);
            if (j != i) available = Math.min(available,
                    (float) Math.hypot(x - itemX[j], y - itemY[j]) - br - 1f);
            if (j < i && badgeR[j] > 0f) available = Math.min(available,
                    (float) Math.hypot(x - badgeX[j], y - badgeY[j]) - badgeR[j] - 1f);
        }
        // A chip must remain attached to its own button, not float over a neighbour.
        return ownDistance <= br + available ? Math.max(0f, available) : 0f;
    }

    private void layoutBadge(int i, float desired, float br, float closeR, int n) {
        float oldX = itemX[i] + br * .70f, oldY = itemY[i] - br * .70f;
        float best = badgeClearance(i, oldX, oldY, desired, br, closeR, n, false);
        float x = oldX, y = oldY;
        if (best < desired) {
            float nearest = Float.POSITIVE_INFINITY;
            for (int r = 0; r < 3; r++) {
                float distance = br * (1f + .2f * r);
                for (int a = 0; a < BADGE_DX.length; a++) {
                    float ax = itemX[i] + distance * BADGE_DX[a];
                    float ay = itemY[i] + distance * BADGE_DY[a];
                    float fit = badgeClearance(i, ax, ay, desired, br, closeR, n, true);
                    float away = (ax - oldX) * (ax - oldX) + (ay - oldY) * (ay - oldY);
                    if (fit > best + .01f || (fit > 0 && Math.abs(fit - best) <= .01f && away < nearest)) {
                        best = fit; x = ax; y = ay; nearest = away;
                    }
                }
            }
        }
        // Extremely constrained layouts may still allow the original style of
        // attached chip nearer the icon's edge. Do not drop a count merely
        // because the stricter full-icon clearance has no positive candidate.
        if (best <= 0f) {
            for (int r = 3; r <= 5; r++) {
                float distance = br * r / 5f;
                for (int a = 0; a < BADGE_DX.length; a++) {
                    float ax = itemX[i] + distance * BADGE_DX[a];
                    float ay = itemY[i] + distance * BADGE_DY[a];
                    float fit = badgeClearance(i, ax, ay, desired, br, closeR, n, false);
                    if (fit > best) { best = fit; x = ax; y = ay; }
                }
            }
        }
        badgeX[i] = x;
        badgeY[i] = y;
        badgeR[i] = best;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        syncPressAnimation();
        if (getWidth() <= 0 || getHeight() <= 0) return;
        float s = scale(), ox = cx(), cy0 = cy();
        float density = getResources().getDisplayMetrics().density;
        try {
            badgeFill.setColor(com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getUnreadIndicator());
            //测33：图标高亮色同步主题色
            highlightColor = com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getPrimary();
        } catch (Throwable ignored) { }
        int n = Math.min(items.size(), BUTTON_COUNT);
        float ring = effectiveRing(style);
        // 当前需要展示按压态的按钮/取消键（单一按压源，不再叠加点击脉冲）
        int activePressIndex = pressedIndex;
        boolean activePressCancel = pressedCancel;
        // 按压的视觉强度 0..1，用来同步驱动缩放与高亮透明度，让动画更平滑
        float pressAmount = PRESS_SHRINK >= 1f ? 0f
                : Math.max(0f, Math.min(1f, (1f - pressScale) / (1f - PRESS_SHRINK)));
        int pressAlpha = Math.round(0x45 * pressAmount);

        //翻页转场：整盘（扇叶+按钮，不含中心关闭键）柔和 alpha 淡入，不再旋转/缩放。
        //此前整盘绕心旋转 9° + 缩放 0.86→1，圆形轮盘看起来像"抖一下"；改为纯淡入后
        //内容从透明平滑过渡到不透明，落终态无残留变换，观感稳定不晃。
        //方向 pageTurnDir 仅保留给语义/测试，不参与几何变换。
        boolean pageFading = pageTurnProgress < 1f;
        canvas.save();
        if (pageFading) {
            //从 0.4 起淡入而非全透明，避免翻页瞬间"闪空"；收敛到 1 无残留。
            pageFadePaint.setAlpha(Math.round(255f * (0.4f + 0.6f * pageTurnProgress)));
            canvas.saveLayer(0f, 0f, getWidth(), getHeight(), pageFadePaint, Canvas.ALL_SAVE_FLAG);
        }

        if (style == STYLE_FAN) {
            // 扇叶式：每一片扇形就是按钮本体（不再是扇形里套圆形按钮）。
            // 先铺扇形底，再画径向分隔线，保证分隔线始终清晰。
            for (int i = 0; i < n; i++) {
                WheelItem item = items.get(i);
                if (item.isEmpty()) continue;
                double a = slotAngle(i, wheelRotation);
                buildSector(ox, cy0, s, a, FAN_INNER_R, FAN_OUTER_R);
                canvas.drawPath(sectorPath, sectorFill);
                if (i == activePressIndex) {
                    pressFill.setAlpha(pressAlpha);
                    canvas.drawPath(sectorPath, pressFill);
                }
                canvas.drawPath(sectorPath, sectorStroke);
            }
            for (int i = 0; i < BUTTON_COUNT; i++) {
                double a = Math.toRadians(slotAngle(i, wheelRotation) + STEP_ANGLE / 2f);
                float ix = ox + (float) (CANCEL_R * Math.cos(a)) * s;
                float iy = cy0 + (float) (CANCEL_R * Math.sin(a)) * s;
                //A1：分隔线随扇叶外缘一起延伸到屏幕外，避免扇形已铺满、线却停在 167 处断开
                float ix2 = ox + (float) (FAN_OUTER_R * Math.cos(a)) * s;
                float iy2 = cy0 + (float) (FAN_OUTER_R * Math.sin(a)) * s;
                canvas.drawLine(ix, iy, ix2, iy2, light);
            }
        }

        // Resolve all actual text rectangles and button centres before choosing any badges.
        float br = Math.round(BUTTON_R * s);
        boolean updateNames=namesDirty(ring);
        for (int i = 0; i < BUTTON_COUNT; i++) {
            if(updateNames) {nameRects[i].setEmpty(); nameGlyphHeight[i]=0f; nameGlyphWidth[i]=0f;}
            badgeR[i] = 0f;
            if (i >= n || items.get(i).isEmpty()) continue;
            double a = Math.toRadians(slotAngle(i, wheelRotation));
            itemX[i] = ox + (float) (ring * Math.cos(a)) * s;
            itemY[i] = cy0 + (float) (ring * Math.sin(a)) * s;
        }
        if(updateNames && showLabels) for(int i=0;i<n;i++) {
            if(items.get(i).isEmpty() || drawnLabels[i].isEmpty())continue;
            float[] off=labelOffset(i,style,labelGapOut,wheelRotation,ring);
            layoutName(i,drawnLabels[i],ox+off[0]*s,cy0+off[1]*s,ring*s+br,br,n);
        }
        for (int i = 0; i < n; i++) {
            WheelItem item = items.get(i);
            if (!item.isEmpty() && item.badge > 0) layoutBadge(i, (item.badge > 99 ? 12f : 10f) * density,
                    br, CANCEL_BUTTON_R * s, n);
        }

        //A3：名称单独一趟先画（低图层），按钮/图标/红点随后覆盖其上——名称绝不盖住按钮与红点。
        //几何上名称中心在按钮外缘之外，加上先绘制，双重保证不遮挡。字号/轨道取自定义值。
        if (showLabels) {
            for (int i = 0; i < n; i++) {
                WheelItem item = items.get(i);
                if (item.isEmpty() || item.label.isEmpty()) continue;
                boolean hi = isIconHighlighted(i, hoverIndex, activePressIndex, highlightedKey, item.key);
                namePaint.setColor(hi ? highlightColor : 0xFFFFFFFF);
                drawName(canvas, i, drawnLabels[i]);
            }
        }

        for (int i = 0; i < n; i++) {
            WheelItem item = items.get(i);
            if (item.isEmpty()) continue; //空占位只占相位，不画
            float bx = itemX[i], by = itemY[i];
            // 按压反馈（用户要求「缩小」而非放大）：被按下的按钮连同图标整体缩小。
            boolean pressed = (i == activePressIndex);
            float localScale = pressed ? pressScale : 1f;
            int brPx = Math.round(BUTTON_R * s * localScale);
            if (style == STYLE_WHEEL) {
                if (buttonBg != null) {
                    buttonBg.setBounds((int) bx - brPx, (int) by - brPx,
                            (int) bx + brPx, (int) by + brPx);
                    buttonBg.draw(canvas);
                }
                if (pressed) {
                    pressFill.setAlpha(pressAlpha);
                    canvas.drawCircle(bx, by, brPx, pressFill);
                }
            }
            // 测33：高亮从「描边环」改为「图标本身变主题色」。选中（按下/悬停）
            // 与当前页面两种情形都让图标 tint 成主题色，不再画任何描边环。
            boolean iconHighlighted = isIconHighlighted(i, hoverIndex, activePressIndex,
                    highlightedKey, item.key);
            // 图标：沿用原版 drawable（与原主菜单一致），居中放置；按压时随按钮一起缩小
            Drawable ico = iconDrawable(i, item.iconRes);
            if (ico != null) {
                ico.setColorFilter(iconHighlighted ? filterFor(highlightColor) : null);
                int half = Math.round(BUTTON_R * s * 0.62f * localScale);
                ico.setBounds((int) bx - half, (int) by - half,
                        (int) bx + half, (int) by + half);
                ico.draw(canvas);
            }
            // 未读红点：按钮右上角，≥100 显示 99+
            if (item.badge > 0 && badgeR[i] > 0f) {
                float rr = badgeR[i], rx = badgeX[i], ry = badgeY[i];
                float desired = (item.badge > 99 ? 12f : 10f) * density;
                canvas.drawCircle(rx, ry, rr, badgeFill);
                String txt = item.badge > 99 ? "99+" : String.valueOf(item.badge);
                badgeText.setTextSize((txt.length() > 2 ? 7.5f : (txt.length() > 1 ? 8.5f : 10f)) * density * rr / desired);
                badgeText.getFontMetrics(badgeMetrics);
                canvas.drawText(txt, rx, ry - (badgeMetrics.ascent + badgeMetrics.descent) / 2f, badgeText);
            }
        }
        if (pageFading) canvas.restore(); // 结束淡入层合成
        canvas.restore(); // 结束翻页转场 save，中心关闭键保持原位不随翻页变化

        // 中心关闭键：与周围按钮完全同款（圆形底 buttonBg + 图标 drawable），只是半径更小。
        // 最外圈 CANCEL_R 仅作分割线，不参与点击；内圈 CANCEL_BUTTON_R 才是按钮。
        canvas.drawCircle(ox, cy0, CANCEL_R * s, light);
        float cancelScale = activePressCancel ? pressScale : 1f;
        float cancelR = CANCEL_BUTTON_R * s * cancelScale;
        if (buttonBg != null) {
            buttonBg.setBounds(Math.round(ox - cancelR), Math.round(cy0 - cancelR),
                    Math.round(ox + cancelR), Math.round(cy0 + cancelR));
            buttonBg.draw(canvas);
        }
        //选中态：不再用纯色圆覆盖按钮底，改为把关闭图标本身 tint 成主题色（见下方 closeIcon.setColorFilter），
        //反馈更轻量、不遮挡按钮卡片底。
        //本轮：开启常驻名称后名称已在各按钮下方显示，中心始终画关闭图标，不再显示长按悬停名
        //（用户明确「打开显示名称不会在中间显示名称」）；仅在关闭常驻名称时保留原长按中心名反馈。
        boolean centerShowName = !showLabels && hoverIndex >= 0 && !selectedLabel.isEmpty();
        if (!centerShowName) {
            if (closeIcon != null) {
                closeIcon.setColorFilter(activePressCancel ? filterFor(highlightColor) : null);
                //图标尺寸与周围按钮同一比例（按钮半径的 0.62 半宽），只随按钮半径缩放
                int half = Math.round(cancelR * 0.62f);
                closeIcon.setBounds(Math.round(ox) - half, Math.round(cy0) - half,
                        Math.round(ox) + half, Math.round(cy0) + half);
                closeIcon.draw(canvas);
            }
        } else {
            // 悬停反馈：长按时把当前按钮名称显示在中心（关闭按钮处），不跳转
            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            float base = cy0 - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(selectedLabel, ox, base, labelPaint);
        }
    }

    /** 构造一片扇形的路径：外弧顺时针、内弧逆时针，闭合后即为扇叶式按钮本体。 */
    private void buildSector(float ox, float cy0, float s, double centerAngle,
                             float innerR, float outerR) {
        sectorPath.reset();
        sectorOuter.set(ox - outerR * s, cy0 - outerR * s,
                ox + outerR * s, cy0 + outerR * s);
        sectorInner.set(ox - innerR * s, cy0 - innerR * s,
                ox + innerR * s, cy0 + innerR * s);
        float start = (float) (centerAngle - STEP_ANGLE / 2f);
        sectorPath.arcTo(sectorOuter, start, STEP_ANGLE, true);
        sectorPath.arcTo(sectorInner, start + STEP_ANGLE, -STEP_ANGLE, false);
        sectorPath.close();
    }

    /** 按槽位缓存图标 drawable；资源变化（翻页）时在 setItems 清空。 */
    private Drawable iconDrawable(int slot, int iconRes) {
        if (iconRes == 0 || slot < 0 || slot >= iconCache.length) return null;
        Drawable cached = iconCache[slot];
        if (cached == null) {
            Drawable d = ContextCompat.getDrawable(getContext(), iconRes);
            if (d == null) return null;
            cached = d.mutate();
            iconCache[slot] = cached;
        }
        return cached;
    }

    private PorterDuffColorFilter filterFor(int color) {
        if (iconFilter == null || iconFilterColor != color) {
            iconFilterColor = color;
            iconFilter = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
        return iconFilter;
    }

    /** 命中检测：返回按钮下标 0..7，中心关闭按钮返回 -2，未命中返回 -1。 */
    int hitTest(float px, float py) {
        float s = scale(), dx = px - cx(), dy = py - cy();
        float dist = (float) Math.hypot(dx, dy);
        // 外圈 CANCEL_R 只是分割线；真正可点的关闭按钮是内圈 CANCEL_BUTTON_R
        if (dist <= CANCEL_BUTTON_R * s) return -2;
        int n = Math.min(items.size(), BUTTON_COUNT);
        if (style == STYLE_FAN) {
            // 扇叶式：整片扇形都是按钮，按角度命中，不再只认圆心附近的圆形区域
            if (dist < FAN_INNER_R * s || dist > FAN_OUTER_R * s) return -1;
            double deg = Math.toDegrees(Math.atan2(dy, dx));
            int idx = slotFromAngle((float) deg, wheelRotation, BUTTON_COUNT);
            if (idx < 0 || idx >= n) return -1;
            return items.get(idx).isEmpty() ? -1 : idx;
        }
        float ring = buttonRing;
        int best = -1;
        float bestD = (BUTTON_R + 6f) * s;
        for (int i = 0; i < n; i++) {
            if (items.get(i).isEmpty()) continue; //空占位不可点
            double a = Math.toRadians(slotAngle(i, wheelRotation));
            float bx = (float) (ring * Math.cos(a)) * s;
            float by = (float) (ring * Math.sin(a)) * s;
            float d = (float) Math.hypot(dx - bx, by - dy);
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    private void resetTouch() {
        downIndex = -1;
        downOnCancel = false;
        longPressMode = false;
        movedOffDown = false;
        hoverIndex = -1;
        cancelHover = false;
        selectedLabel = "";
        pressedIndex = -1;
        pressedCancel = false;
    }

    /**
     * 按压反馈动画（单一连续）：按下从当前 pressScale 平滑缩到 PRESS_SHRINK，
     * 抬起/取消从当前 pressScale 平滑回弹到 1。只在「按压有无」状态切换时换一次目标，
     * 手指在同一按钮间移动不重启；起点永远是当前值，因此快速点击也不会闪。
     *
     * @param immediate 为 true 时直接落终态（关界面动画/脱离窗口），不走动画
     */
    private void syncPressAnimation(boolean immediate) {
        boolean pressing = pressedIndex >= 0 || pressedCancel;
        if (pressing == pressedBefore && !immediate) return;
        pressedBefore = pressing;
        if (pressAnimator != null) {
            pressAnimator.cancel();
            pressAnimator = null;
        }
        float target = pressing ? PRESS_SHRINK : 1f;
        if (immediate) {
            pressScale = target;
            invalidate();
            return;
        }
        try {
            pressAnimator = ValueAnimator.ofFloat(pressScale, target);
            //按下更快（跟手），抬起回弹略慢（更有弹性）——都从当前值起步，不会回跳。
            pressAnimator.setDuration(DesignTokens.duration(pressing ? 80 : 150));
            //抬起回弹前留一个极短驻留，让快速点击的按下缩小也能到位可见；不重置起点，故不闪。
            pressAnimator.setStartDelay(pressing ? 0 : DesignTokens.duration(60));
            pressAnimator.setInterpolator(new DecelerateInterpolator());
            pressAnimator.addUpdateListener(a -> {
                pressScale = (float) a.getAnimatedValue();
                invalidate();
            });
            pressAnimator.start();
        } catch (RuntimeException ignored) {
            pressScale = target;
            invalidate();
        }
    }

    private void syncPressAnimation() { syncPressAnimation(false); }

    @Override protected void onDetachedFromWindow() {
        syncPressAnimation(true);
        pressScale = 1f;
        pressedBefore = false;
        if (pageTurnAnimator != null) {
            pageTurnAnimator.cancel();
            pageTurnAnimator = null;
        }
        pageTurnProgress = 1f;
        cancelCrownAnimation();
        wheelRotationTarget = 0f;
        wheelRotation = 0f; // 退出归零，下次进入是初始朝向
        super.onDetachedFromWindow();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float px = e.getX(), py = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                resetTouch();
                multiTouch = false;
                int hit = hitTest(px, py);
                downIndex = hit >= 0 ? hit : -1;
                downOnCancel = (hit == -2);
                downTime = e.getEventTime();
                longPressMode = false;
                movedOffDown = false;
                hoverIndex = downIndex;
                cancelHover = downOnCancel;
                pressedIndex = downIndex;
                pressedCancel = downOnCancel;
                if (downIndex >= 0 && downIndex < items.size())
                    selectedLabel = items.get(downIndex).label;
                invalidate();
                // 立即启动缩小动画，不等 onDraw 的下一帧，保证短按也能看到按压反馈
                syncPressAnimation();
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
                multiTouch = true;
                resetTouch();
                syncPressAnimation();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (multiTouch) return true;
                //右滑不再关闭菜单（用户要求统一为中心缩小退出）；只保留按压跟随与长按悬停。
                long held = e.getEventTime() - downTime;
                int hit = hitTest(px, py);
                if (held >= LONG_PRESS_MS) longPressMode = true;
                if (downIndex >= 0 && hit != downIndex) movedOffDown = true;
                // 按压反馈跟着手指走：高亮当前命中的按钮/取消键
                pressedIndex = hit >= 0 ? hit : -1;
                pressedCancel = (hit == -2);
                // 长按/拖动：只更新悬停显示（按钮名），绝不跳转
                if (longPressMode) {
                    hoverIndex = hit >= 0 ? hit : -1;
                    cancelHover = (hit == -2);
                    selectedLabel = (hoverIndex >= 0 && hoverIndex < items.size())
                            ? items.get(hoverIndex).label : "";
                }
                syncPressAnimation();
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (multiTouch) return true;
                long held = e.getEventTime() - downTime;
                if (held >= LONG_PRESS_MS) longPressMode = true;
                int hit = hitTest(px, py);
                boolean wasLongPress = longPressMode;
                boolean wasMoved = movedOffDown || (downIndex >= 0 && hit != downIndex);
                int wasDownIndex = downIndex;
                boolean wasDownCancel = downOnCancel;
                boolean clickedItem = !wasLongPress && !wasMoved
                        && wasDownIndex >= 0 && hit == wasDownIndex && hit < items.size();
                boolean clickedCancel = !wasLongPress && !wasMoved
                        && wasDownCancel && hit == -2;
                resetTouch();
                //单一按压动画平滑回弹：按下已缩小，抬起从当前值弹回，不再起脉冲（不闪两下）
                syncPressAnimation();
                invalidate();
                // Preserve the standard menu's stationary long-press refresh; dragging never navigates.
                if (wasLongPress) {
                    if (!wasMoved && wasDownIndex >= 0 && hit == wasDownIndex && hit < items.size()
                            && listener != null && "recommend".equals(items.get(hit).key)) {
                        listener.onItemLongClick(items.get(hit).key);
                    }
                    return true;
                }
                // 只有"按下与抬起都在同一按钮、且未进入长按"才算点击 → 跳转
                if (clickedItem) {
                    if (listener != null) {
                        listener.onItemClick(items.get(hit).key);
                        listener.onSlotClick(hit, items.get(hit).key); //带位置的点击，供排序预览用
                    }
                } else if (clickedCancel) {
                    if (listener != null) listener.onCancel();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                resetTouch();
                syncPressAnimation();
                invalidate();
                return true;
            default:
                return true;
        }
    }

    /** 中心取消键处当前显示的按钮名称（悬停反馈，供测试断言）。 */
    public String getSelectedLabel() { return selectedLabel; }

    /** 是否处于长按悬停浏览态（供测试断言）。 */
    public boolean isLongPressMode() { return longPressMode; }
    /** 最近一次翻页方向（+1 下翻 / -1 上翻），供测试断言。 */
    public int getPageTurnDir() { return pageTurnDir; }
    /** 当前翻页转场进度（0..1），供测试断言。 */
    public float getPageTurnProgress() { return pageTurnProgress; }
}

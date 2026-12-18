package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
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
import android.view.animation.AccelerateDecelerateInterpolator;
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
    /** 扇叶式按钮（每一片扇形）的外半径：与径向分隔线外缘一致。 */
    public static final float FAN_OUTER_R = 167f;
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
    /** 常驻名称字号(sp)：10sp 比初版 12sp 小，避免小屏溢出。 */
    private static final float LABEL_TEXT_SP = 10f;

    /** 长按判定阈值：按下超过该时长仍未抬起即进入"悬停浏览"态，不触发跳转。 */
    private static final long LONG_PRESS_MS = 350;
    /** 右滑关闭：横向位移需明显大于纵向（1.2 倍）才算右滑，避免纵向/斜向手势误关菜单。 */
    private static final float SWIPE_DOMINANCE = 1.2f;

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
    }

    private final List<WheelItem> items = new ArrayList<>();
    private Listener listener;
    private int style = STYLE_WHEEL;

    private int hoverIndex = -1;      // 当前悬停/选中的按钮，-1=无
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
    private float pressScale = 1f;
    private ValueAnimator pressAnimator;
    private boolean pressedBefore;
    /** 点击脉冲：快速点击时也能看到一次完整的按下→回弹反馈。 */
    private static final long CLICK_PULSE_MS = 190;
    private int pulseIndex = -1;
    private boolean pulseCancel = false;
    private ValueAnimator pulseAnimator;

    // —— 右滑关闭菜单 ——
    // 本 View 处理所在菜单区域的触摸，
    // 系统窗口级 windowSwipeToDismiss 收不到事件；因此必须自己识别右滑手势并关闭菜单。
    private float swipeStartX = -1f, swipeStartY = -1f;
    private boolean swipeDismissing = false;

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

    public WheelMenuView(Context context) { super(context); init(); }
    public WheelMenuView(Context context, @Nullable AttributeSet attrs) { super(context, attrs); init(); }
    public WheelMenuView(Context context, @Nullable AttributeSet attrs, int defStyle) { super(context, attrs, defStyle); init(); }

    private void init() {
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
        buttonBg = ContextCompat.getDrawable(getContext(), R.drawable.background_menu_button);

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
        items.clear();
        if (list != null) items.addAll(list);
        for (int i = 0; i < iconCache.length; i++) iconCache[i] = null;
        resetTouch();
        invalidate();
    }

    public void setListener(Listener l) { this.listener = l; }
    public void setStyle(int s) { this.style = (s == STYLE_FAN) ? STYLE_FAN : STYLE_WHEEL; invalidate(); }

    /** 本轮：设置是否在按钮下方常驻显示名称；开启后中心取消键不再显示长按悬停名。 */
    public void setShowLabels(boolean show) {
        if (this.showLabels == show) return;
        this.showLabels = show;
        invalidate();
    }

    public boolean isShowLabels() { return showLabels; }

    /**
     * 本轮：常驻名称的绘制中心（设计域相对圆心的偏移 [dx,dy]）——沿按钮径向朝外，
     * 落在按钮外缘再往外 LABEL_GAP_OUT 处（不压图标）。纯函数供单测钉死「不压按钮/不重叠/不溢出/不压中心」几何。
     */
    static float[] labelOffset(int index, int style) {
        float ring = (style == STYLE_FAN) ? FAN_RING : BUTTON_RING;
        double a = Math.toRadians(START_ANGLE + index * STEP_ANGLE);
        float r = ring + BUTTON_R + LABEL_GAP_OUT;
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
    /** 当前是否已判定为右滑关闭手势（供测试断言）。 */
    public boolean isSwipeDismissing() { return swipeDismissing; }

    /** 设计域→像素的等比缩放与圆心（取较短边居中，含菜单放大系数）。 */
    private float scale() { return Math.min(getWidth(), getHeight()) / DESIGN * MENU_SCALE_BOOST; }
    private float cx() { return getWidth() / 2f; }
    private float cy() { return getHeight() / 2f; }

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
        float ring = (style == STYLE_FAN) ? FAN_RING : BUTTON_RING;
        // 当前需要展示按压态的按钮/取消键：真实按压优先，否则播放点击脉冲
        int activePressIndex = pressedIndex;
        boolean activePressCancel = pressedCancel;
        if (activePressIndex < 0 && !activePressCancel) {
            activePressIndex = pulseIndex;
            activePressCancel = pulseCancel;
        }
        // 按压的视觉强度 0..1，用来同步驱动缩放与高亮透明度，让动画更平滑
        float pressAmount = PRESS_SHRINK >= 1f ? 0f
                : Math.max(0f, Math.min(1f, (1f - pressScale) / (1f - PRESS_SHRINK)));
        int pressAlpha = Math.round(0x45 * pressAmount);

        if (style == STYLE_FAN) {
            // 扇叶式：每一片扇形就是按钮本体（不再是扇形里套圆形按钮）。
            // 先铺扇形底，再画径向分隔线，保证分隔线始终清晰。
            for (int i = 0; i < n; i++) {
                WheelItem item = items.get(i);
                if (item.isEmpty()) continue;
                double a = START_ANGLE + i * STEP_ANGLE;
                buildSector(ox, cy0, s, a, FAN_INNER_R, FAN_OUTER_R);
                canvas.drawPath(sectorPath, sectorFill);
                if (i == activePressIndex) {
                    pressFill.setAlpha(pressAlpha);
                    canvas.drawPath(sectorPath, pressFill);
                }
                canvas.drawPath(sectorPath, sectorStroke);
            }
            for (int i = 0; i < BUTTON_COUNT; i++) {
                double a = Math.toRadians(START_ANGLE + i * STEP_ANGLE + STEP_ANGLE / 2f);
                float ix = ox + (float) (CANCEL_R * Math.cos(a)) * s;
                float iy = cy0 + (float) (CANCEL_R * Math.sin(a)) * s;
                float ix2 = ox + (float) (R_INNER_LINE * Math.cos(a)) * s;
                float iy2 = cy0 + (float) (R_INNER_LINE * Math.sin(a)) * s;
                canvas.drawLine(ix, iy, ix2, iy2, light);
            }
        }

        for (int i = 0; i < n; i++) {
            WheelItem item = items.get(i);
            if (item.isEmpty()) continue; //空占位只占相位，不画
            double a = Math.toRadians(START_ANGLE + i * STEP_ANGLE);
            float bx = ox + (float) (ring * Math.cos(a)) * s;
            float by = cy0 + (float) (ring * Math.sin(a)) * s;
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
            if (item.badge > 0) {
                float rr = (item.badge > 99 ? 12f : 10f) * density;
                float rx = bx + brPx * 0.70f;
                float ry = by - brPx * 0.70f;
                canvas.drawCircle(rx, ry, rr, badgeFill);
                String txt = item.badge > 99 ? "99+" : String.valueOf(item.badge);
                badgeText.setTextSize((txt.length() > 2 ? 7.5f : (txt.length() > 1 ? 8.5f : 10f)) * density);
                Paint.FontMetrics bfm = badgeText.getFontMetrics();
                canvas.drawText(txt, rx, ry - (bfm.ascent + bfm.descent) / 2f, badgeText);
            }
            // 本轮：常驻名称——按钮径向外侧、居中显示；几何由 labelOffset 保证不重叠、不压中心。
            // 仅当有实际名称时绘制（空占位/无标签不画），选中态用主题色强调。
            if (showLabels && !item.label.isEmpty()) {
                float[] off = labelOffset(i, style);
                float nx = ox + off[0] * s;
                float ny = cy0 + off[1] * s;
                namePaint.setColor(iconHighlighted ? highlightColor : 0xFFFFFFFF);
                Paint.FontMetrics nfm = namePaint.getFontMetrics();
                float nbase = ny - (nfm.ascent + nfm.descent) / 2f;
                canvas.drawText(clippedLabel(item.label), nx, nbase, namePaint);
            }
        }

        // 中心关闭键：
        // 最外圈 CANCEL_R 只作分割线（与扇叶分隔线同一套轻描边），不参与点击；
        // 内圈 CANCEL_BUTTON_R 才是按钮，复用周围按钮的圆形底 + X 图标与按压缩放，风格统一。
        canvas.drawCircle(ox, cy0, CANCEL_R * s, light);
        float cancelScale = activePressCancel ? pressScale : 1f;
        float cancelR = CANCEL_BUTTON_R * s * cancelScale;
        if (buttonBg != null) {
            buttonBg.setBounds(Math.round(ox - cancelR), Math.round(cy0 - cancelR),
                    Math.round(ox + cancelR), Math.round(cy0 + cancelR));
            buttonBg.draw(canvas);
        }
        if (activePressCancel) {
            pressFill.setAlpha(pressAlpha);
            canvas.drawCircle(ox, cy0, cancelR, pressFill);
        }
        float x = CANCEL_X * s * cancelScale;
        //本轮：开启常驻名称后名称已在各按钮下方显示，中心始终画 X，不再显示长按悬停名
        //（用户明确「打开显示名称不会在中间显示名称」）；仅在关闭常驻名称时保留原长按中心名反馈。
        boolean centerShowName = !showLabels && hoverIndex >= 0 && !selectedLabel.isEmpty();
        if (!centerShowName) {
            canvas.drawLine(ox - x, cy0 - x, ox + x, cy0 + x, main);
            canvas.drawLine(ox - x, cy0 + x, ox + x, cy0 - x, main);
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
            double rel = ((deg - START_ANGLE) % 360 + 360) % 360;
            int idx = (int) Math.round(rel / STEP_ANGLE) % BUTTON_COUNT;
            if (idx >= n) return -1;
            return items.get(idx).isEmpty() ? -1 : idx;
        }
        float ring = BUTTON_RING;
        int best = -1;
        float bestD = (BUTTON_R + 6f) * s;
        for (int i = 0; i < n; i++) {
            if (items.get(i).isEmpty()) continue; //空占位不可点
            double a = Math.toRadians(START_ANGLE + i * STEP_ANGLE);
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
        swipeDismissing = false;
    }

    /**
     * 按压反馈动画：按下时按钮与图标一起缩小、抬起回弹到原尺寸。
     * 仅在「是否按压」状态切换时启动一次，手指在同一按钮间移动不重复启动；
     * 由动画逐帧 invalidate 驱动重绘，onTouchEvent 的状态逻辑完全不变。
     */
    private void syncPressAnimation() {
        boolean pressing = pressedIndex >= 0 || pressedCancel;
        if (pressing == pressedBefore) return;
        pressedBefore = pressing;
        if (pressAnimator != null) {
            pressAnimator.cancel();
            pressAnimator = null;
        }
        float target = pressing ? PRESS_SHRINK : 1f;
        try {
            pressAnimator = ValueAnimator.ofFloat(pressScale, target);
            pressAnimator.setDuration(DesignTokens.duration(pressing ? 90 : 140));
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

    /**
     * 点击脉冲：快速点击时 onDraw 往往还没画到按压帧手指就抬起了，导致「点击看不到按压动画」。
     * 抬起瞬间补一段「按下→回弹」曲线（sin 波形），保证每次点击都有完整、顺滑的反馈。
     */
    private void startClickPulse(int index, boolean cancel) {
        if (pressAnimator != null) {
            pressAnimator.cancel();
            pressAnimator = null;
        }
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
            pulseAnimator = null;
        }
        pressedBefore = false;
        pulseIndex = index;
        pulseCancel = cancel;
        try {
            pulseAnimator = ValueAnimator.ofFloat(0f, 1f);
            pulseAnimator.setDuration(DesignTokens.duration((int) CLICK_PULSE_MS));
            pulseAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
            pulseAnimator.addUpdateListener(a -> {
                float p = (float) a.getAnimatedValue();
                pressScale = 1f - (1f - PRESS_SHRINK) * (float) Math.sin(Math.PI * p);
                invalidate();
            });
            pulseAnimator.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    pulseIndex = -1;
                    pulseCancel = false;
                    pressScale = 1f;
                    pulseAnimator = null;
                    invalidate();
                }
            });
            pulseAnimator.start();
        } catch (RuntimeException ignored) {
            pulseIndex = -1;
            pulseCancel = false;
            pressScale = 1f;
            invalidate();
        }
    }

    private void cancelClickPulse(boolean resetScale) {
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
            pulseAnimator = null;
        }
        pulseIndex = -1;
        pulseCancel = false;
        if (resetScale) pressScale = 1f;
    }

    @Override protected void onDetachedFromWindow() {
        if (pressAnimator != null) {
            pressAnimator.cancel();
            pressAnimator = null;
        }
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
            pulseAnimator = null;
        }
        pulseIndex = -1;
        pulseCancel = false;
        pressScale = 1f;
        pressedBefore = false;
        super.onDetachedFromWindow();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float px = e.getX(), py = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                cancelClickPulse(true);
                if (pressAnimator != null) {
                    pressAnimator.cancel();
                    pressAnimator = null;
                }
                pressedBefore = false;
                pressScale = 1f;
                resetTouch();
                multiTouch = false;
                swipeStartX = px;
                swipeStartY = py;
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
                cancelClickPulse(true);
                resetTouch();
                syncPressAnimation();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (multiTouch) return true;
                //右滑关闭：本 View 消费菜单区域触摸，系统 windowSwipeToDismiss 收不到，
                //必须自己识别。横向右移超过阈值且明显大于纵向位移才算右滑，
                //避免与"长按悬停浏览"和"圆周按钮点击"冲突。
                if (swipeStartX >= 0f) {
                    float dx = px - swipeStartX;
                    float dy = py - swipeStartY;
                    if (dx > swipeThreshold() && dx > Math.abs(dy) * SWIPE_DOMINANCE) {
                        movedOffDown = true;
                        if (!swipeDismissing) {
                            swipeDismissing = true;
                            //右滑一旦成立，清掉按压反馈与悬停，避免误显示按钮名
                            pressedIndex = -1;
                            pressedCancel = false;
                            hoverIndex = -1;
                            cancelHover = false;
                            selectedLabel = "";
                            syncPressAnimation();
                        }
                        invalidate();
                        return true;
                    }
                }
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
                boolean wasSwipe = swipeDismissing;
                boolean wasLongPress = longPressMode;
                boolean wasMoved = movedOffDown || (downIndex >= 0 && hit != downIndex);
                int wasDownIndex = downIndex;
                boolean wasDownCancel = downOnCancel;
                boolean clickedItem = !wasSwipe && !wasLongPress && !wasMoved
                        && wasDownIndex >= 0 && hit == wasDownIndex && hit < items.size();
                boolean clickedCancel = !wasSwipe && !wasLongPress && !wasMoved
                        && wasDownCancel && hit == -2;
                resetTouch();
                if (clickedItem || clickedCancel) {
                    // 点击时补一段按压脉冲，避免“点击时看不到按压动画”
                    startClickPulse(clickedItem ? wasDownIndex : -1, clickedCancel);
                } else {
                    syncPressAnimation();
                }
                invalidate();
                //右滑优先：一旦判定为右滑关闭，触发 onSwipeBack 且不跳转
                if (wasSwipe) {
                    if (listener != null) listener.onSwipeBack();
                    return true;
                }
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
                    if (listener != null) listener.onItemClick(items.get(hit).key);
                } else if (clickedCancel) {
                    if (listener != null) listener.onCancel();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                cancelClickPulse(true);
                resetTouch();
                syncPressAnimation();
                invalidate();
                return true;
            default:
                return true;
        }
    }

    /** 右滑关闭的横向位移阈值：视图宽度的 20%（与短视频页右滑返回同一口径），最小值 48px。 */
    private float swipeThreshold() {
        return Math.max(48f, getWidth() * 0.2f);
    }

    /** 中心取消键处当前显示的按钮名称（悬停反馈，供测试断言）。 */
    public String getSelectedLabel() { return selectedLabel; }

    /** 是否处于长按悬停浏览态（供测试断言）。 */
    public boolean isLongPressMode() { return longPressMode; }
}

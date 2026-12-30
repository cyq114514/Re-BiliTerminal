package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.QookieQuickActions;

import java.util.ArrayList;
import java.util.List;

/**
 * qookie 右缘快捷面板（测37 引入，测38 打磨）：贴屏幕右边缘的圆弧扇形按钮，可沿弧滚动切换功能。
 *
 * <p>样式沿用播放器右侧「更多」弧槽：固定步距角排布、边缘渐隐、图标取主题色。
 * 测38 变化：
 * <ul>
 *   <li>滚动方向修正：手指向上滑（dy&lt;0）时 scroll 减小、按钮随之上移，所见跟随手指；</li>
 *   <li>整体圆心再右移一些，露出更多按钮；名称显示在按钮右侧且可开关；背后画一条弧形轨道背景；</li>
 *   <li>表冠（旋转编码器）滚动由宿主 Activity 转发 onCrownScroll 实现；</li>
 *   <li>测39：撤销测38加的右侧收起按钮（改为点击空白/右滑收起）；名称移到按钮右侧并可开关；</li>
 *   <li>测39补充：呼出/收起加入弹出动画（右侧滑入 + 淡入 + 放大），收起时反向淡出；</li>
 *   <li>本轮：动画改为只改 alpha/平移/缩放等渲染属性，不再每帧 layoutSlots，低配机更流畅；
 *       表冠方向按真机修正，联动按键可呼出本面板；整体水平坐标与右侧名称字号可在设置里调节。</li>
 * </ul>
 */
public class QookieQuickPanelView extends FrameLayout {

    /** 相邻槽位角度间隔（度）。 */
    static final float SLOT_STEP_DEG = 18f;
    /** 渐隐起止：|angle| <= START 全显，>= END 全隐。 */
    static final float FADE_START_DEG = 40f;
    static final float FADE_END_DEG = 58f;
    /** 同时可见的槽位数（含渐隐中的边缘位）。 */
    static final int VISIBLE_SLOTS = 5;
    /** 基准按钮直径(dp)，按 sizePercent 缩放。 */
    static final int BASE_BUTTON_DP = 48;
    /** 基准轨道半径(dp)，按 sizePercent 缩放。 */
    static final int BASE_RADIUS_DP = 150;
    /** 测38：轨道圆心相对可用宽度右移的像素除数（越小越靠右），原来是 /3。 */
    static final float ORBIT_RIGHT_DIVISOR = 2.2f;
    /** 测39：名称文字宽度(dp，右侧布局)。 */
    static final int LABEL_WIDTH_DP = 96;
    /** 测39：图标右缘与名称左缘之间的间距(dp)。 */
    static final float LABEL_GAP_DP = 4f;
    /** 名称文字默认大小(sp)，次级文字。 */
    static final float LABEL_TEXT_SP = 11f;
    /** 本轮：判定区窄条相对弧槽在四周留的余量(dp)，保证按钮与名称完整可点、不越界。 */
    static final float HIT_PAD_DP = 12f;
    /** 本轮：判定区窄条宽度下限(dp)，避免小屏上过窄难点。 */
    static final float HIT_MIN_WIDTH_DP = 120f;
    /** 整体水平偏移限幅(dp)，正右负左。开发者复核意见：原 ±240dp 会把按钮整体推出屏幕，
     *  收紧到 ±80dp，保证最大尺寸(160%)下最左槽位仍有可点击面积留在屏内。 */
    static final float OFFSET_LIMIT_DP = 80f;
    /** 本轮：名称字号限幅(sp)。 */
    static final float LABEL_SP_MIN = 8f;
    static final float LABEL_SP_MAX = 24f;

    /** 测39补充：弹出/收起动画时长。 */
    static final long POP_ANIM_DURATION_MS = 220L;
    static final long DISMISS_ANIM_DURATION_MS = 160L;
    /** 测39补充：弹出时从右侧多远的地方滑入(dp)。 */
    static final float POP_TRANSLATION_DP = 24f;
    /** 测39补充：弹出起始缩放，配合放大手感。 */
    static final float POP_SCALE_START = 0.86f;

    /** 动作描述：id + 文案 + 图标资源 + 可选未读角标（空串=不显示）。 */
    public static final class Action {
        public final String id;
        public final String label;
        public final int iconRes;
        /** 本轮：未读角标文案（如 "3" 或 "•"），null/空=不显示。 */
        public final String badge;

        public Action(String id, String label, int iconRes) {
            this(id, label, iconRes, null);
        }

        public Action(String id, String label, int iconRes, String badge) {
            this.id = id;
            this.label = label;
            this.iconRes = iconRes;
            this.badge = badge;
        }
    }

    public interface OnActionClickListener {
        /** 用户点击了某个动作（菜单动作已在回调前收起面板）。 */
        void onAction(String actionId);
        /** 点击空白区或右滑导致面板收起。 */
        void onDismiss();
    }

    private final List<Action> actions = new ArrayList<>();
    private OnActionClickListener listener;
    private int sizePercent = 100;

    private final List<ImageButton> slotButtons = new ArrayList<>();
    private final List<TextView> slotLabels = new ArrayList<>();
    private View scrollOverlay;
    /** 最近一次弧槽判定区矩形（局部坐标），供宿主判断触摸是否落在面板交互区内。 */
    private int hitLeft, hitTop, hitRight, hitBottom;
    private Paint trackPaint;
    private final RectF trackBounds = new RectF();
    private Paint badgePaint;                // 本轮：消息未读角标（红底）
    private Paint badgeTextPaint;            // 本轮：角标数字
    private boolean labelsEnabled = true;   // 测39：按钮名称是否显示，默认开
    private float horizontalOffsetDp = 0f;  // 本轮：整体水平偏移，正右负左
    private float labelTextSizeSp = LABEL_TEXT_SP;  // 本轮：右侧名称字号
    private float scroll = 0f;          // 当前居中槽位的浮点下标
    private float scrollMax = 0f;
    private boolean showing;

    //滚动手势
    private float scrollDownY = -1f;
    private float scrollDownScroll = 0f;
    private boolean scrollMoved;

    //右滑收起手势
    private float swipeDownX = -1f, swipeDownYPos = -1f;

    //测38：松手后把 scroll 平滑吸附到最近整数槽
    private ValueAnimator settleAnimator;

    //测39补充：呼出/收起的弹出动画。本轮改为 ObjectAnimator 只驱动 View 的渲染属性
    //（alpha/translationX/scaleX/scaleY），不再每帧回调 layoutSlots，低配机不掉帧。
    private ValueAnimator popAnimator;
    private boolean hasPopState;   // 首次 show 用默认起点；之后从当前状态平滑续接

    public QookieQuickPanelView(@NonNull Context context) {
        super(context);
        init();
    }

    public QookieQuickPanelView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setClipChildren(false);
        //本轮：面板自身不再全屏 clickable 收起——否则判定区仍是全屏，点击左侧空白会被吞。
        //面板不可点击后，只有右侧弧槽窄条(scrollOverlay)与弧上按钮会消费事件；
        //窄条外在面板区域内无子 View 命中，事件自然穿透到底层页面，判定区由此缩小。
        setClickable(false);

        trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(DesignTokens.dp(getContext(), 6f));

        badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        badgePaint.setColor(0xFFF44336);      // 消息未读红点
        badgePaint.setStyle(Paint.Style.FILL);
        badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        badgeTextPaint.setColor(Color.WHITE);
        badgeTextPaint.setTextAlign(Paint.Align.CENTER);
        badgeTextPaint.setTextSize(DesignTokens.dp(getContext(), 11f));

        scrollOverlay = new View(getContext());
        scrollOverlay.setBackgroundColor(Color.TRANSPARENT);
        scrollOverlay.setClickable(true);
        //本轮：判定区改为右侧弧槽窄条（MATCH_PARENT 会覆盖全屏），真实矩形在 layoutSlots 里按几何更新。
        LayoutParams overlayLp = new LayoutParams(0, 0);
        addView(scrollOverlay, overlayLp);
        scrollOverlay.setOnTouchListener(arcTouch);
        scrollOverlay.setOnClickListener(v -> dismiss());

        for (int i = 0; i < VISIBLE_SLOTS; i++) {
            ImageButton b = new ImageButton(getContext());
            b.setBackgroundResource(R.drawable.player_circle_bg);
            b.setScaleType(ImageButton.ScaleType.FIT_CENTER);
            b.setVisibility(View.GONE);
            b.setContentDescription("");
            final int slot = i;
            //弧槽按钮本身也能滚动：与播放器更多列表一致，手指在按钮上竖向滑动切换动作。
            //arcTouch 在 DOWN/未移动时返回 false，放行 onClick；真正滑动才吞掉点击。
            b.setOnTouchListener(arcTouch);
            b.setOnClickListener(v -> onSlotClick(slot));
            slotButtons.add(b);
            addView(b);

            TextView label = new TextView(getContext());
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, LABEL_TEXT_SP);
            label.setTextColor(Color.WHITE);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setVisibility(View.GONE);
            slotLabels.add(label);
            addView(label);
        }
    }

    private final OnTouchListener arcTouch = (v, event) -> onArcTouch(event);

    public void setOnActionClickListener(OnActionClickListener l) { this.listener = l; }

    /** sizePercent 限幅 60~160，100 为基准。 */
    public void setSizePercent(int percent) {
        this.sizePercent = clampSizePercent(percent);
    }

    /** 测39：是否显示按钮名称；切换后立即重排。 */
    public void setLabelsEnabled(boolean enabled) {
        if (this.labelsEnabled == enabled) return;
        this.labelsEnabled = enabled;
        layoutSlots();
    }

    public boolean isLabelsEnabled() { return labelsEnabled; }

    /** 本轮：整体水平偏移(dp)，正数右移、负数左移；立即重排。 */
    public void setHorizontalOffsetDp(float dp) {
        float next = clampHorizontalOffsetDp(dp);
        if (next == horizontalOffsetDp) return;
        horizontalOffsetDp = next;
        layoutSlots();
    }

    public float getHorizontalOffsetDp() { return horizontalOffsetDp; }

    /** 本轮：右侧名称字号(sp)；立即更新所有名称并重排。 */
    public void setLabelTextSizeSp(float sp) {
        float next = clampLabelTextSizeSp(sp);
        if (next == labelTextSizeSp) return;
        labelTextSizeSp = next;
        for (TextView label : slotLabels) {
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, labelTextSizeSp);
        }
        layoutSlots();
    }

    public float getLabelTextSizeSp() { return labelTextSizeSp; }

    public void setActions(List<Action> list) {
        actions.clear();
        if (list != null) actions.addAll(list);
        scrollMax = Math.max(0f, (float) (actions.size() - 1));
        scroll = Math.max(0f, Math.min(scroll, scrollMax));
        layoutSlots();
    }

    public boolean isShowing() { return showing; }

    /**
     * 触摸点（本 View 局部坐标）是否落在面板交互区（弧槽判定窄条内）。
     * 宿主据此区分「点在面板上」与「点面板外空白」：只有后者才由宿主收起面板，
     * 避免点按钮/滑弧槽时被宿主抢走手势。
     */
    public boolean isInInteractiveArea(float x, float y) {
        if (!showing) return false;
        // Host events are in DecorView coordinates; the arc animates using translation and scale.
        float localX = x - getLeft(), localY = y - getTop();
        if (!getMatrix().isIdentity()) {
            android.graphics.Matrix inverse = new android.graphics.Matrix();
            if (!getMatrix().invert(inverse)) return false;
            float[] point = {localX, localY};
            inverse.mapPoints(point);
            localX = point[0];
            localY = point[1];
        }
        return localX >= hitLeft && localX <= hitRight && localY >= hitTop && localY <= hitBottom;
    }

    /** 收起手势分类（纯逻辑，供宿主与单测共用）。 */
    public enum DismissGesture { NONE, TAP, SCROLL, RIGHT_SWIPE }

    /**
     * 根据一次手势的起止位移分类收起动作：
     * <ul>
     *   <li>右滑（dx 超过阈值且横向占优）→ RIGHT_SWIPE：收起面板且消费事件（不触发窗口右滑退出）；</li>
     *   <li>其它方向滑动（位移超过 slop）→ SCROLL：收起面板且放行事件（页面照常滚动）；</li>
     *   <li>几乎没移动 → TAP：点击空白收起面板；</li>
     *   <li>位移很小但非右滑 → NONE。</li>
     * </ul>
     *
     * @param dx          终点 x - 起点 x
     * @param dy          终点 y - 起点 y
     * @param slopPx      视作「移动」的最小位移
     * @param rightSwipePx 视作右滑的最小正向 x 位移
     */
    public static DismissGesture classifyDismissGesture(float dx, float dy,
                                                         float slopPx, float rightSwipePx) {
        if (dx >= slopPx && dx > Math.abs(dy) * 1.2f) {
            return dx >= rightSwipePx ? DismissGesture.RIGHT_SWIPE : DismissGesture.NONE;
        }
        if (Math.abs(dx) >= slopPx || Math.abs(dy) >= slopPx) return DismissGesture.SCROLL;
        return DismissGesture.TAP;
    }

    public void show() {
        if (showing) return;
        stopPopAnimator();
        showing = true;
        //首次呼出：从右侧外一点、透明、略缩小的状态弹入；再次呼出则从当前中断状态续接。
        float startAlpha = getAlpha();
        float startTx = getTranslationX();
        float startScale = getScaleX();
        if (!hasPopState) {
            startAlpha = 0f;
            startTx = DesignTokens.dp(getContext(), POP_TRANSLATION_DP);
            startScale = popScaleAt(0f);
            setAlpha(startAlpha);
            setTranslationX(startTx);
            setScaleX(startScale);
            setScaleY(startScale);
            hasPopState = true;
        }
        setVisibility(View.VISIBLE);
        scrollOverlay.setVisibility(View.VISIBLE);
        //测38修复：首次 addView 尚未测量(getWidth()=0)时 setActions 里的 layoutSlots 会提前
        //返回、图标停在 GONE；GONE→VISIBLE 且尺寸未变时 onSizeChanged 也不会触发。
        //这里先摆一次，再 post 到测量完成后摆一次，保证「呼出即见图标」，无需滑动。
        layoutSlots();
        post(this::layoutSlots);

        //低配优化：只改渲染属性，不触发 measure/layout/draw 重建，由合成线程直接插值。
        popAnimator = ObjectAnimator.ofPropertyValuesHolder(this,
                PropertyValuesHolder.ofFloat(View.ALPHA, startAlpha, 1f),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_X, startTx, 0f),
                PropertyValuesHolder.ofFloat(View.SCALE_X, startScale, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, startScale, 1f));
        popAnimator.setDuration(POP_ANIM_DURATION_MS);
        //低配机：动画期间提升为硬件层，缩放/平移只做合成；结束立即释放。
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        popAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                setLayerType(View.LAYER_TYPE_NONE, null);
            }
        });
        popAnimator.start();
    }

    public void dismiss() {
        if (!showing) return;
        stopPopAnimator();
        showing = false;
        stopSettle();
        final float startAlpha = getAlpha();
        final float startTx = getTranslationX();
        final float startScale = getScaleX();
        final float targetTx = DesignTokens.dp(getContext(), POP_TRANSLATION_DP);
        final float targetScale = popScaleAt(0f);
        //保持在最上层的浮层直到动画结束再 GONE；onDismiss 仍立即回调（原有契约）。
        setVisibility(View.VISIBLE);
        if (listener != null) listener.onDismiss();

        popAnimator = ObjectAnimator.ofPropertyValuesHolder(this,
                PropertyValuesHolder.ofFloat(View.ALPHA, startAlpha, 0f),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_X, startTx, targetTx),
                PropertyValuesHolder.ofFloat(View.SCALE_X, startScale, targetScale),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, startScale, targetScale));
        popAnimator.setDuration(DISMISS_ANIM_DURATION_MS);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        popAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                setLayerType(View.LAYER_TYPE_NONE, null);
                setVisibility(View.GONE);
                scrollOverlay.setVisibility(View.GONE);
            }
        });
        popAnimator.start();
    }

    /** 取消当前弹出/收起动画；先移除回调，避免 cancel 触发把 View 误隐藏。 */
    private void stopPopAnimator() {
        if (popAnimator != null) {
            popAnimator.removeAllUpdateListeners();
            popAnimator.removeAllListeners();
            popAnimator.cancel();
            popAnimator = null;
            setLayerType(View.LAYER_TYPE_NONE, null);   //被中断时也要释放硬件层
        }
    }

    private void onSlotClick(int slot) {
        if (!showing) return;   //收起动画期间不再响应动作
        int index = slotActionIndex(slot);
        if (index < 0 || index >= actions.size()) return;
        String id = actions.get(index).id;
        //菜单动作：先收起面板再回调（页面跳转/退出不能留着面板）
        if (QookieQuickActions.shouldDismissOnClick(id)) dismiss();
        if (listener != null) listener.onAction(id);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        //缩放锚点放在屏幕右缘中点：面板从边缘「长出来」，缩放时弧槽不会被拽向屏幕中心。
        setPivotX(w);
        setPivotY(h / 2f);
        layoutSlots();
    }

    /** 把每个可见槽位摆到弧线上：纯几何 + alpha，便于用纯函数钉死。 */
    private void layoutSlots() {
        if (actions.isEmpty() || getWidth() <= 0 || getHeight() <= 0) {
            for (ImageButton b : slotButtons) b.setVisibility(View.GONE);
            for (TextView l : slotLabels) l.setVisibility(View.GONE);
            return;
        }
        int buttonPx = DesignTokens.dp(getContext(), BASE_BUTTON_DP * sizePercent / 100f);
        int radiusPx = DesignTokens.dp(getContext(), BASE_RADIUS_DP * sizePercent / 100f);
        //测38：轨道圆心再往右移一些（除数从 3 → 2.2），更多按钮露进屏幕内。
        int offsetPx = DesignTokens.dp(getContext(), horizontalOffsetDp);
        int cx = orbitCenterX(getWidth(), radiusPx, offsetPx);
        int cy = getHeight() / 2;

        //本轮：判定区缩到右侧弧槽窄条，不再全屏。覆盖所有可见槽位（|angle|<=FADE_END）
        //的按钮与名称范围，四周留 HIT_PAD_DP 余量，宽度有下限保证可点。
        int pad = DesignTokens.dp(getContext(), HIT_PAD_DP);
        int minW = DesignTokens.dp(getContext(), HIT_MIN_WIDTH_DP);
        int[] bounds = overlayBounds(getWidth(), getHeight(), radiusPx, buttonPx, offsetPx, pad, minW);
        //宿主据此判断触摸是否落在面板交互区：点击/滑动面板外的空白应由宿主收起面板。
        hitLeft = bounds[0];
        hitTop = bounds[1];
        hitRight = bounds[2];
        hitBottom = bounds[3];
        FrameLayout.LayoutParams olp = (FrameLayout.LayoutParams) scrollOverlay.getLayoutParams();
        olp.width = bounds[2] - bounds[0];
        olp.height = bounds[3] - bounds[1];
        olp.leftMargin = bounds[0];
        olp.topMargin = bounds[1];
        olp.gravity = Gravity.TOP | Gravity.LEFT;
        scrollOverlay.setLayoutParams(olp);

        for (int slot = 0; slot < VISIBLE_SLOTS; slot++) {
            ImageButton b = slotButtons.get(slot);
            TextView label = slotLabels.get(slot);
            int index = slotActionIndex(slot);
            if (index < 0 || index >= actions.size()) {
                b.setVisibility(View.GONE);
                label.setVisibility(View.GONE);
                continue;
            }
            float angle = (index - scroll) * SLOT_STEP_DEG;
            float alpha = slotFadeAlpha(Math.abs(angle), FADE_START_DEG, FADE_END_DEG);
            if (alpha <= 0f) {
                b.setVisibility(View.GONE);
                label.setVisibility(View.GONE);
                continue;
            }

            Action action = actions.get(index);
            if (b.getTag() == null || !action.id.equals(b.getTag())) {
                b.setTag(action.id);
                b.setImageResource(action.iconRes);
                //本轮：图标统一改为白色（原取主题色），有未读时由 badge 叠加角标提示。
                b.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
                b.setContentDescription(action.label);
                label.setText(action.label);
            }
            int[] pos = slotPosition(angle, cx, cy, radiusPx);
            b.setVisibility(View.VISIBLE);
            b.setAlpha(alpha);
            //弧边渐隐缩放；弹出动画只改父 View 渲染属性，不在这里每帧重算。
            b.setScaleX(scaleForAlpha(alpha));
            b.setScaleY(scaleForAlpha(alpha));
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) b.getLayoutParams();
            if (lp == null) {
                lp = new FrameLayout.LayoutParams(buttonPx, buttonPx);
                b.setLayoutParams(lp);
            } else {
                if (lp.width != buttonPx || lp.height != buttonPx) {
                    lp.width = buttonPx;
                    lp.height = buttonPx;
                }
            }
            int left = pos[0] - buttonPx / 2;
            int top = pos[1] - buttonPx / 2;
            if (lp.leftMargin != left || lp.topMargin != top) {
                lp.leftMargin = left;
                lp.topMargin = top;
                lp.gravity = Gravity.TOP | Gravity.LEFT;
                b.setLayoutParams(lp);
            }

            //测39：名称显示在按钮右侧、垂直居中，受 labelsEnabled 开关控制，透明度与图标同步。
            if (!labelsEnabled) {
                label.setVisibility(View.GONE);
                continue;
            }
            //名称变粗放大时同步加宽文本区，避免提前省略号
            int labelW = DesignTokens.dp(getContext(),
                    LABEL_WIDTH_DP * labelTextSizeSp / LABEL_TEXT_SP);
            int labelH = DesignTokens.dp(getContext(), 20f);
            int gap = DesignTokens.dp(getContext(), LABEL_GAP_DP);
            label.setVisibility(View.VISIBLE);
            label.setAlpha(alpha);
            label.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            FrameLayout.LayoutParams llp = (FrameLayout.LayoutParams) label.getLayoutParams();
            if (llp == null) {
                llp = new FrameLayout.LayoutParams(labelW, labelH);
                label.setLayoutParams(llp);
            } else {
                if (llp.width != labelW || llp.height != labelH) {
                    llp.width = labelW;
                    llp.height = labelH;
                }
            }
            int[] lpos = labelPosition(pos[0], pos[1], buttonPx, labelW, labelH, gap);
            if (llp.leftMargin != lpos[0] || llp.topMargin != lpos[1]) {
                llp.leftMargin = lpos[0];
                llp.topMargin = lpos[1];
                llp.gravity = Gravity.TOP | Gravity.LEFT;
                label.setLayoutParams(llp);
            }
        }

        invalidate();   // 触发弧形轨道背景重绘
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (trackPaint == null || actions.isEmpty() || getWidth() <= 0) return;
        int buttonPx = DesignTokens.dp(getContext(), BASE_BUTTON_DP * sizePercent / 100f);
        int radiusPx = DesignTokens.dp(getContext(), BASE_RADIUS_DP * sizePercent / 100f);
        int offsetPx = DesignTokens.dp(getContext(), horizontalOffsetDp);
        int cx = orbitCenterX(getWidth(), radiusPx, offsetPx);
        int cy = getHeight() / 2;
        trackPaint.setColor(trackColor(ThemeManager.getPrimary()));
        trackBounds.set(cx - radiusPx, cy - radiusPx, cx + radiusPx, cy + radiusPx);
        //slotPosition: angle=0→圆心正左(Canvas 180°)，正角向上→Canvas 角度减小。
        //可见弧 = 槽位[-FADE_END, +FADE_END] → Canvas [180-FADE_END, 180+FADE_END]，
        //顺时针 sweep=+2*FADE_END，正好覆盖左上→正左→左下这段按钮轨道。
        float startAngle = 180f - FADE_END_DEG;
        float sweepAngle = 2f * FADE_END_DEG;
        canvas.drawArc(trackBounds, startAngle, sweepAngle, false, trackPaint);
    }

    /**
     * 本轮：在子按钮绘制完成后叠加消息未读角标（必须画在 ImageButton 之上，
     * 故用 dispatchDraw 而非 onDraw——ViewGroup 的子视图在 onDraw 之后绘制）。
     */
    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (badgePaint == null || actions.isEmpty() || getWidth() <= 0) return;
        int buttonPx = DesignTokens.dp(getContext(), BASE_BUTTON_DP * sizePercent / 100f);
        int radiusPx = DesignTokens.dp(getContext(), BASE_RADIUS_DP * sizePercent / 100f);
        int offsetPx = DesignTokens.dp(getContext(), horizontalOffsetDp);
        int cx = orbitCenterX(getWidth(), radiusPx, offsetPx);
        int cy = getHeight() / 2;
        float badgeR = DesignTokens.dp(getContext(), 10f);
        for (int slot = 0; slot < VISIBLE_SLOTS; slot++) {
            int index = slotActionIndex(slot);
            if (index < 0 || index >= actions.size()) continue;
            Action action = actions.get(index);
            if (action.badge == null || action.badge.isEmpty()) continue;
            ImageButton b = slotButtons.get(slot);
            if (b.getVisibility() != View.VISIBLE || b.getAlpha() <= 0f) continue;
            float angle = (index - scroll) * SLOT_STEP_DEG;
            float alpha = slotFadeAlpha(Math.abs(angle), FADE_START_DEG, FADE_END_DEG);
            if (alpha <= 0f) continue;
            int[] pos = slotPosition(angle, cx, cy, radiusPx);
            //角标贴在按钮右上缘
            float bx = pos[0] + buttonPx / 2f - badgeR * 0.4f;
            float by = pos[1] - buttonPx / 2f + badgeR * 0.4f;
            badgePaint.setAlpha((int) (255 * alpha));
            badgeTextPaint.setAlpha((int) (255 * alpha));
            canvas.drawCircle(bx, by, badgeR, badgePaint);
            String text = action.badge;
            android.graphics.Rect bounds = new android.graphics.Rect();
            badgeTextPaint.getTextBounds(text, 0, text.length(), bounds);
            canvas.drawText(text, bx, by - (bounds.top + bounds.bottom) / 2f, badgeTextPaint);
        }
    }

    /** 该槽位当前对应的动作下标（居中槽 = Math.round(scroll)）。 */
    int slotActionIndex(int slot) {
        return Math.round(scroll) + (slot - VISIBLE_SLOTS / 2);
    }

    /** 未读数转角标文案（纯逻辑，供单测）：<=0 不显示，>99 折叠为 99+。 */
    public static String unreadBadgeText(int unread) {
        if (unread <= 0) return null;
        return unread > 99 ? "99+" : String.valueOf(unread);
    }

    /** 沿弧滚动手势：手指向上滑(dy<0) → scroll 增大 → 后续动作跟手进入中央；同时识别右滑收起。 */
    private boolean onArcTouch(MotionEvent event) {
        int a = event.getActionMasked();
        //用系统 scaledTouchSlop 判定滑动，替代裸像素 12px（高密度屏/界面缩放下轻点易被吞）。
        final int touchSlop = Math.max(1, ViewConfiguration.get(getContext()).getScaledTouchSlop());
        switch (a) {
            case MotionEvent.ACTION_DOWN:
                stopSettle();
                scrollDownY = event.getRawY();
                scrollDownScroll = scroll;
                scrollMoved = false;
                swipeDownX = event.getRawX();
                swipeDownYPos = event.getRawY();
                return false;   // 放行，让 click 生效（点击空白收起）
            case MotionEvent.ACTION_MOVE:
                if (scrollDownY >= 0f) {
                    float dy = event.getRawY() - scrollDownY;
                    if (!scrollMoved && Math.abs(dy) < touchSlop) return false;
                    scrollMoved = true;
                    int buttonPx = DesignTokens.dp(getContext(), BASE_BUTTON_DP * sizePercent / 100f);
                    float pxPerSlot = Math.max(1f, buttonPx * 1.1f);
                    //测38：由「减」改为「加」——手指上滑(dy<0)时 scroll 减小，
                    //使 (index-scroll) 增大、角度上移，视觉跟随手指。
                    //本轮：复用纯函数（生产与单测同一份公式，避免两处漂移）。
                    scroll = dragScrollAfter(scrollDownScroll, dy, pxPerSlot, scrollMax);
                    layoutSlots();
                }
                return scrollMoved;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean wasMoved = scrollMoved;
                if (a == MotionEvent.ACTION_UP && !wasMoved
                        && swipeDownX >= 0f && swipeDownYPos >= 0f) {
                    float dx = event.getRawX() - swipeDownX;
                    float dyAbs = Math.abs(event.getRawY() - swipeDownYPos);
                    //右滑（向右且横向占优）收起
                    if (dx > DesignTokens.dp(getContext(), 60f) && dx > dyAbs * 1.2f) dismiss();
                }
                scrollDownY = -1f;
                swipeDownX = -1f;
                swipeDownYPos = -1f;
                scrollMoved = false;
                if (wasMoved && a == MotionEvent.ACTION_UP) settleToNearestSlot();
                return wasMoved;
        }
        return false;
    }

    /**
     * 表冠/步进滚动：axisValue 为本次要滚动的槽位数（宿主 Activity 已按「通用」档灵敏度
     * 折算并对鼠标式表冠爆发限速，这里不再重复乘灵敏度）；返回 true 表示已消费。
     * 落入非整槽时会在停转后吸附到最近槽位。
     */
    public boolean onCrownScroll(float axisValue) {
        if (!showing || getVisibility() != View.VISIBLE || axisValue == 0f) return false;
        stopSettle();
        float before = scroll;
        //本轮：复用纯函数（生产与单测同一份公式，避免两处漂移）。
        scroll = crownScrollAfter(scroll, axisValue, scrollMax);
        if (scroll == before) return false;   // 到头了，让事件继续给页面滚动
        layoutSlots();
        // 非整槽时停转后吸附到最近槽位（整步进下不会触发动画）
        if (Math.abs(scroll - Math.round(scroll)) > 0.01f) {
            postDelayed(crownSettle, CROWN_SETTLE_DELAY_MS);
        }
        return true;
    }

    /** 表冠一格折算的槽位数（纯常量，便于单测）。 */
    static final float CROWN_SLOTS_PER_TICK = 1f;
    /** 表冠停转后吸附最近槽位的延时（与手指松手即吸附区分，避免连续旋转时每帧起动画） */
    private static final long CROWN_SETTLE_DELAY_MS = 140L;
    private final Runnable crownSettle = this::settleToNearestSlot;

    private void settleToNearestSlot() {
        stopSettle();
        float target = Math.round(scroll);
        if (Math.abs(target - scroll) < 0.01f) return;
        settleAnimator = ValueAnimator.ofFloat(scroll, target);
        settleAnimator.setDuration(140L);
        settleAnimator.addUpdateListener(animation -> {
            scroll = (Float) animation.getAnimatedValue();
            layoutSlots();
        });
        settleAnimator.start();
    }

    private void stopSettle() {
        removeCallbacks(crownSettle);
        if (settleAnimator != null) {
            settleAnimator.cancel();
            settleAnimator = null;
        }
    }

    float clampScroll(float value) {
        return Math.max(0f, Math.min(scrollMax, value));
    }

    // ---------------- 纯几何函数（供单测钉死） ----------------

    /**
     * 本轮：判定区窄条矩形 [left, top, right, bottom]（View 局部坐标，绝对像素）。
     *
     * <p>覆盖所有可见槽位（|angle|<=FADE_END）的按钮与名称：x 最左取 angle=0 的 cx-radius，
     * 最右取屏幕右缘 width；y 取 cy±radius*sin(FADE_END)（cy=height/2），四周留 pad。
     * 宽度不足 minW 时向左补足保证可点，各边钳进 [0,width]×[0,height] 不越界。
     */
    static int[] overlayBounds(int width, int height, int radiusPx, int buttonPx,
                               int offsetPx, int pad, int minW) {
        int cx = orbitCenterX(width, radiusPx, offsetPx);
        int cy = height / 2;
        int vHalf = Math.round(radiusPx * (float) Math.sin(Math.toRadians(FADE_END_DEG)))
                + buttonPx / 2 + pad;
        int left = cx - radiusPx - buttonPx / 2 - pad;
        int right = width;                       // 判定区右缘到屏幕右缘，不越界
        if (right - left < minW) left = right - minW;
        if (left < 0) left = 0;
        if (right < left) right = left;
        int top = cy - vHalf;
        int bottom = cy + vHalf;
        if (top < 0) top = 0;
        if (bottom > height) bottom = height;
        if (bottom < top) bottom = top;
        return new int[]{left, top, right, bottom};
    }

    /** 槽位中心相对轨道圆心的坐标 [x, y]（angle=0 指向左，正角向上）。 */
    static int[] slotPosition(float angleDeg, int cx, int cy, int radius) {
        double rad = Math.toRadians(angleDeg);
        int x = Math.round(cx - radius * (float) Math.cos(rad));
        int y = Math.round(cy - radius * (float) Math.sin(rad));
        return new int[]{x, y};
    }

    /** 角度渐隐透明度：|angle|<=start 全显，>=end 全隐，中间线性。 */
    static float slotFadeAlpha(float absAngleDeg, float start, float end) {
        if (end <= start) return absAngleDeg <= start ? 1f : 0f;
        return Math.max(0f, Math.min(1f, (end - absAngleDeg) / (end - start)));
    }

    /** size 百分比限幅。 */
    static int clampSizePercent(int percent) {
        return Math.max(60, Math.min(160, percent));
    }

    /** 缩放动画系数：渐隐中的按钮略微缩小，配合透明度更像融入弧边。 */
    static float scaleForAlpha(float alpha) {
        return 0.85f + 0.15f * Math.max(0f, Math.min(1f, alpha));
    }

    /** 测39补充：弹出进度(0~1)对应的整体缩放，供单测钉死动画插值。 */
    static float popScaleAt(float progress) {
        float p = Math.max(0f, Math.min(1f, progress));
        return POP_SCALE_START + (1f - POP_SCALE_START) * p;
    }

    /** 轨道圆心 X（右缘外），除数越小越靠右。 */
    static int orbitCenterX(int width, int radius) {
        return orbitCenterX(width, radius, 0);
    }

    /** 本轮：在默认圆心上叠加水平偏移（px），正右负左。 */
    static int orbitCenterX(int width, int radius, int offsetPx) {
        return width + Math.round(radius / ORBIT_RIGHT_DIVISOR) + offsetPx;
    }

    /** 本轮：水平偏移限幅(dp)。 */
    static float clampHorizontalOffsetDp(float dp) {
        return Math.max(-OFFSET_LIMIT_DP, Math.min(OFFSET_LIMIT_DP, dp));
    }

    /** 本轮：名称字号限幅(sp)。 */
    static float clampLabelTextSizeSp(float sp) {
        return Math.max(LABEL_SP_MIN, Math.min(LABEL_SP_MAX, sp));
    }

    /** 本轮：表冠滚动后的 scroll 值（真机 axis>0 → scroll 增大，与旧假设相反）。 */
    static float crownScrollAfter(float scroll, float axisValue, float scrollMax) {
        float next = scroll + axisValue * CROWN_SLOTS_PER_TICK;
        return Math.max(0f, Math.min(scrollMax, next));
    }

    /** 手指滚动后的 scroll 值（向上滑 dy<0 → scroll 减小；表冠按真机符号单独处理）。 */
    static float dragScrollAfter(float startScroll, float dy, float pxPerSlot, float scrollMax) {
        float step = dy / Math.max(1f, pxPerSlot);
        return Math.max(0f, Math.min(scrollMax, startScroll + step));
    }

    /** 测39：名称位置 [left, top]——贴在图标右侧、与图标垂直居中对齐。 */
    static int[] labelPosition(int iconCx, int iconCy, int buttonPx, int labelW, int labelH, int gapPx) {
        int left = iconCx + buttonPx / 2 + gapPx;
        int top = iconCy - labelH / 2;
        return new int[]{left, top};
    }

    /** 测38：弧形轨道背景颜色——取主题色但压低存在感（alpha 约 22%）。纯位运算，便于纯单测。 */
    static int trackColor(int primaryArgb) {
        int a = Math.round(((primaryArgb >>> 24) & 0xFF) * 0.22f);
        int r = (primaryArgb >>> 16) & 0xFF;
        int g = (primaryArgb >>> 8) & 0xFF;
        int b = primaryArgb & 0xFF;
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}

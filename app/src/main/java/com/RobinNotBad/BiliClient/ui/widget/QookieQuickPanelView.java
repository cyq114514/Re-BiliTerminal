package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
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
 *   <li>滚动方向修正：手指向上滑（dy&lt;0）时 scroll 减小、按钮随之上移，所见跟随手指；表冠同向；</li>
 *   <li>整体圆心再右移一些，露出更多按钮；名称显示在按钮右侧且可开关；背后画一条弧形轨道背景；</li>
 *   <li>表冠（旋转编码器）滚动由宿主 Activity 转发 onCrownScroll 实现；</li>
 *   <li>测39：撤销测38加的右侧收起按钮（改为点击空白/右滑收起）；名称移到按钮右侧并可开关；</li>
 *   <li>测39补充：呼出/收起加入弹出动画（右侧滑入 + 淡入 + 放大），收起时反向淡出。</li>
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
    /** 测39：名称文字宽度(dp)。 */
    static final int LABEL_WIDTH_DP = 96;
    /** 测39：图标右缘与名称左缘之间的间距(dp)。 */
    static final float LABEL_GAP_DP = 4f;
    /** 测38：名称文字大小(sp)，次级文字。 */
    static final float LABEL_TEXT_SP = 11f;

    /** 测39补充：弹出/收起动画时长。 */
    static final long POP_ANIM_DURATION_MS = 220L;
    static final long DISMISS_ANIM_DURATION_MS = 160L;
    /** 测39补充：弹出时从右侧多远的地方滑入(dp)。 */
    static final float POP_TRANSLATION_DP = 24f;
    /** 测39补充：弹出起始缩放，配合放大手感。 */
    static final float POP_SCALE_START = 0.86f;

    /** 动作描述：id + 文案 + 图标资源。 */
    public static final class Action {
        public final String id;
        public final String label;
        public final int iconRes;

        public Action(String id, String label, int iconRes) {
            this.id = id;
            this.label = label;
            this.iconRes = iconRes;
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
    private Paint trackPaint;
    private boolean labelsEnabled = true;   // 测39：按钮名称是否显示，默认开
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

    //测39补充：呼出/收起的弹出动画；popScale 叠加在弧槽按钮本身的渐隐缩放之上。
    private ValueAnimator popAnimator;
    private float popScale = 1f;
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
        setClickable(true);                       // 空白区点击 → 收起
        setOnClickListener(v -> dismiss());

        trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(DesignTokens.dp(getContext(), 6f));

        scrollOverlay = new View(getContext());
        scrollOverlay.setBackgroundColor(Color.TRANSPARENT);
        scrollOverlay.setClickable(true);
        LayoutParams overlayLp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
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

    public void setActions(List<Action> list) {
        actions.clear();
        if (list != null) actions.addAll(list);
        scrollMax = Math.max(0f, (float) (actions.size() - 1));
        scroll = Math.max(0f, Math.min(scroll, scrollMax));
        layoutSlots();
    }

    public boolean isShowing() { return showing; }

    public void show() {
        if (showing) return;
        stopPopAnimator();
        showing = true;
        //首次呼出：从右侧外一点、透明、略缩小的状态弹入；再次呼出则从当前中断状态续接。
        if (!hasPopState) {
            setAlpha(0f);
            setTranslationX(DesignTokens.dp(getContext(), POP_TRANSLATION_DP));
            popScale = POP_SCALE_START;
            hasPopState = true;
        }
        final float startAlpha = getAlpha();
        final float startTx = getTranslationX();
        final float startScale = popScale;
        setVisibility(View.VISIBLE);
        scrollOverlay.setVisibility(View.VISIBLE);
        //测38修复：首次 addView 尚未测量(getWidth()=0)时 setActions 里的 layoutSlots 会提前
        //返回、图标停在 GONE；GONE→VISIBLE 且尺寸未变时 onSizeChanged 也不会触发。
        //这里先摆一次，再 post 到测量完成后摆一次，保证「呼出即见图标」，无需滑动。
        layoutSlots();
        post(this::layoutSlots);

        popAnimator = ValueAnimator.ofFloat(0f, 1f);
        popAnimator.setDuration(POP_ANIM_DURATION_MS);
        popAnimator.addUpdateListener(animation -> {
            float p = (Float) animation.getAnimatedValue();
            setAlpha(startAlpha + (1f - startAlpha) * p);
            setTranslationX(startTx * (1f - p));
            popScale = startScale + (1f - startScale) * p;
            layoutSlots();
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
        final float startScale = popScale;
        final float targetTx = DesignTokens.dp(getContext(), POP_TRANSLATION_DP);
        //保持在最上层的浮层直到动画结束再 GONE；onDismiss 仍立即回调（原有契约）。
        setVisibility(View.VISIBLE);
        if (listener != null) listener.onDismiss();

        popAnimator = ValueAnimator.ofFloat(0f, 1f);
        popAnimator.setDuration(DISMISS_ANIM_DURATION_MS);
        popAnimator.addUpdateListener(animation -> {
            float p = (Float) animation.getAnimatedValue();
            setAlpha(startAlpha * (1f - p));
            setTranslationX(startTx + (targetTx - startTx) * p);
            popScale = startScale + (POP_SCALE_START - startScale) * p;
            layoutSlots();
        });
        popAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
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
        int cx = getWidth() + Math.round(radiusPx / ORBIT_RIGHT_DIVISOR);
        int cy = getHeight() / 2;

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
                b.setColorFilter(ThemeManager.getPrimary(), PorterDuff.Mode.SRC_IN);
                b.setContentDescription(action.label);
                label.setText(action.label);
            }
            int[] pos = slotPosition(angle, cx, cy, radiusPx);
            b.setVisibility(View.VISIBLE);
            b.setAlpha(alpha);
            //测39补充：弹出动画的 popScale 叠加在弧边渐隐缩放之上。
            float scale = scaleForAlpha(alpha) * popScale;
            b.setScaleX(scale);
            b.setScaleY(scale);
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
            int labelW = DesignTokens.dp(getContext(), LABEL_WIDTH_DP);
            int labelH = DesignTokens.dp(getContext(), 20f);
            int gap = DesignTokens.dp(getContext(), LABEL_GAP_DP);
            label.setVisibility(View.VISIBLE);
            label.setAlpha(alpha);
            label.setScaleX(popScale);
            label.setScaleY(popScale);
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
        int cx = getWidth() + Math.round(radiusPx / ORBIT_RIGHT_DIVISOR);
        int cy = getHeight() / 2;
        trackPaint.setColor(trackColor(ThemeManager.getPrimary()));
        RectF oval = new RectF(cx - radiusPx, cy - radiusPx, cx + radiusPx, cy + radiusPx);
        //slotPosition: angle=0→圆心正左(Canvas 180°)，正角向上→Canvas 角度减小。
        //可见弧 = 槽位[-FADE_END, +FADE_END] → Canvas [180-FADE_END, 180+FADE_END]，
        //顺时针 sweep=+2*FADE_END，正好覆盖左上→正左→左下这段按钮轨道。
        float startAngle = 180f - FADE_END_DEG;
        float sweepAngle = 2f * FADE_END_DEG;
        canvas.drawArc(oval, startAngle, sweepAngle, false, trackPaint);
    }

    /** 该槽位当前对应的动作下标（居中槽 = Math.round(scroll)）。 */
    int slotActionIndex(int slot) {
        return Math.round(scroll) + (slot - VISIBLE_SLOTS / 2);
    }

    /** 沿弧滚动手势：手指向上滑(dy<0) → scroll 增大 → 后续动作跟手进入中央；同时识别右滑收起。 */
    private boolean onArcTouch(MotionEvent event) {
        int a = event.getActionMasked();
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
                    if (!scrollMoved && Math.abs(dy) < 12f) return false;
                    scrollMoved = true;
                    int buttonPx = DesignTokens.dp(getContext(), BASE_BUTTON_DP * sizePercent / 100f);
                    float pxPerSlot = Math.max(1f, buttonPx * 1.1f);
                    //测38：由「减」改为「加」——手指上滑(dy<0)时 scroll 减小，
                    //使 (index-scroll) 增大、角度上移，视觉跟随手指。
                    scroll = clampScroll(scrollDownScroll + dy / pxPerSlot);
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
     * 测38：表冠（旋转编码器）沿弧滚动，一格(axis≈±1)对应一个槽位。
     * 正轴值对应「上滚」→ 与手指上滑同向（scroll 减小）；返回 true 表示已消费。
     */
    public boolean onCrownScroll(float axisValue) {
        if (!showing || getVisibility() != View.VISIBLE || axisValue == 0f) return false;
        stopSettle();
        float before = scroll;
        scroll = clampScroll(scroll - axisValue * CROWN_SLOTS_PER_TICK);
        if (scroll == before) return false;   // 到头了，让事件继续给页面滚动
        layoutSlots();
        return true;
    }

    /** 表冠一格折算的槽位数（纯常量，便于单测）。 */
    static final float CROWN_SLOTS_PER_TICK = 1f;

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
        if (settleAnimator != null) {
            settleAnimator.cancel();
            settleAnimator = null;
        }
    }

    float clampScroll(float value) {
        return Math.max(0f, Math.min(scrollMax, value));
    }

    // ---------------- 纯几何函数（供单测钉死） ----------------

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

    /** 测38：轨道圆心 X（右缘外），除数越小越靠右。 */
    static int orbitCenterX(int width, int radius) {
        return width + Math.round(radius / ORBIT_RIGHT_DIVISOR);
    }

    /** 测38：表冠滚动后的 scroll 值（axis>0 上滚 → scroll 减小）。 */
    static float crownScrollAfter(float scroll, float axisValue, float scrollMax) {
        float next = scroll - axisValue * CROWN_SLOTS_PER_TICK;
        return Math.max(0f, Math.min(scrollMax, next));
    }

    /** 测38：手指滚动后的 scroll 值（向上滑 dy<0 → scroll 减小，与表冠同向）。 */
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

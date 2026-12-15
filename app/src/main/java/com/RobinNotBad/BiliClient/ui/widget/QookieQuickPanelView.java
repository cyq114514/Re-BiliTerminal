package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.QookieQuickActions;

import java.util.ArrayList;
import java.util.List;

/**
 * qookie 右缘快捷面板（测37）：贴屏幕右边缘的圆弧扇形按钮，可沿弧滚动切换功能。
 *
 * <p>样式沿用播放器右侧「更多」弧槽：固定步距角排布、边缘渐隐、图标取主题色。
 * 与播放器不同点：
 * <ul>
 *   <li>整屏透明根容器，只有展开时才 addView/拦截触摸，收起后完全不挡页面；</li>
 *   <li>点击空白区或右滑收起；点「打开菜单」动作先收起再回调，其余动作点击不收起；</li>
 *   <li>大小按百分比缩放（按钮直径 + 轨道半径），灵敏度由外部手势阈值控制。</li>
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

    /** 动作描述：id + 文案（无障碍/提示）+ 图标资源。 */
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
    private View scrollOverlay;
    private float scroll = 0f;          // 当前居中槽位的浮点下标
    private float scrollMax = 0f;
    private boolean showing;

    //滚动手势
    private float scrollDownY = -1f;
    private float scrollDownScroll = 0f;
    private boolean scrollMoved;

    //右滑收起手势
    private float swipeDownX = -1f, swipeDownYPos = -1f;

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
        }
    }

    private final OnTouchListener arcTouch = (v, event) -> onArcTouch(event);

    public void setOnActionClickListener(OnActionClickListener l) { this.listener = l; }

    /** sizePercent 限幅 60~160，100 为基准。 */
    public void setSizePercent(int percent) {
        this.sizePercent = Math.max(60, Math.min(160, percent));
    }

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
        showing = true;
        setVisibility(View.VISIBLE);
        scrollOverlay.setVisibility(View.VISIBLE);
    }

    public void dismiss() {
        if (!showing) return;
        showing = false;
        setVisibility(View.GONE);
        scrollOverlay.setVisibility(View.GONE);
        if (listener != null) listener.onDismiss();
    }

    private void onSlotClick(int slot) {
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
            return;
        }
        int buttonPx = DesignTokens.dp(getContext(), BASE_BUTTON_DP * sizePercent / 100f);
        int radiusPx = DesignTokens.dp(getContext(), BASE_RADIUS_DP * sizePercent / 100f);
        //轨道圆心放在右边缘外：按钮沿左向扇形排布
        int cx = getWidth() + radiusPx / 3;
        int cy = getHeight() / 2;

        for (int slot = 0; slot < VISIBLE_SLOTS; slot++) {
            ImageButton b = slotButtons.get(slot);
            int index = slotActionIndex(slot);
            if (index < 0 || index >= actions.size()) { b.setVisibility(View.GONE); continue; }
            float angle = (index - scroll) * SLOT_STEP_DEG;
            float alpha = slotFadeAlpha(Math.abs(angle), FADE_START_DEG, FADE_END_DEG);
            if (alpha <= 0f) { b.setVisibility(View.GONE); continue; }

            Action action = actions.get(index);
            if (b.getTag() == null || !action.id.equals(b.getTag())) {
                b.setTag(action.id);
                b.setImageResource(action.iconRes);
                b.setColorFilter(ThemeManager.getPrimary(), PorterDuff.Mode.SRC_IN);
                b.setContentDescription(action.label);
            }
            int[] pos = slotPosition(angle, cx, cy, radiusPx);
            b.setVisibility(View.VISIBLE);
            b.setAlpha(alpha);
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
        }
    }

    /** 该槽位当前对应的动作下标（居中槽 = Math.round(scroll)）。 */
    int slotActionIndex(int slot) {
        return Math.round(scroll) + (slot - VISIBLE_SLOTS / 2);
    }

    /** 沿弧滚动手势：像素级跟手、松手即停；同时识别右滑收起。 */
    private boolean onArcTouch(MotionEvent event) {
        int a = event.getActionMasked();
        switch (a) {
            case MotionEvent.ACTION_DOWN:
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
                    scroll = clampScroll(scrollDownScroll - dy / pxPerSlot);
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
                return wasMoved;
        }
        return false;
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
}

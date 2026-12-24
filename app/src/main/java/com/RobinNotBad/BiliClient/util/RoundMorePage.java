package com.RobinNotBad.BiliClient.util;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 圆屏「更多」页：居中滚轮列表（覆盖在播放页/歌词页上的菜单，不属于分页器）。
 *
 * <p>滚动模型：内部维护一个连续的浮点位置 {@link #scrollPos}（单位=项），
 * 每行按自己与当前位置的距离 {@code itemIndex - scrollPos} 连续计算纵向偏移、缩放、透明度与选中胶囊的浓淡。
 * 手指拖动时位置直接跟手，表冠转动时目标位置累加并由同一个动画从当前进度继续追过去；
 * 松手/停转只做一次吸附动画。因此无论连续滑还是快速转表冠，都不会出现每滚一格就重新从槽位起跳的顿挫。
 *
 * <p>尺寸：菜单整体按屏高自适应缩放（{@link #layoutScale(float)}），选中项胶囊、图标、字号都比旧版放大，
 * 相邻项只靠连续缩小与淡出区分层级，不额外做"向下缩小"的步进动画。
 *
 * <p>交互：
 * <ul>
 *   <li>表冠：每转一格目标位置 ±1，目标连续累加，动画从当前进度平滑追上；到顶/到底不循环；</li>
 *   <li>手指竖滑：上下拖动连续滚动（{@link #onTouchEvent(MotionEvent)}），松手吸附到最近一项；</li>
 *   <li>点按：点中间项执行动作；点上下可见项先把它滚到中间，再点一次才执行（防误触）；</li>
 *   <li>返回：右滑由 Activity 拦截（{@link RoundPlayerUi#swipePage}），本类只负责列表；</li>
 *   <li>非圆屏不走本页。</li>
 * </ul>
 */
public final class RoundMorePage {

    /** 一行菜单项 */
    public static final class Item {
        public final int iconRes;
        public final String label;
        public final String value;
        public final Runnable action;
        /** 排序标识（见 {@link PlayerMoreOrder}）；未指定时为空串，不参与自定义排序 */
        public final String id;

        public Item(int iconRes, String label, String value, Runnable action) {
            this("", iconRes, label, value, action);
        }

        public Item(int iconRes, String label, Runnable action) {
            this("", iconRes, label, "", action);
        }

        public Item(String id, int iconRes, String label, Runnable action) {
            this(id, iconRes, label, "", action);
        }

        public Item(String id, int iconRes, String label, String value, Runnable action) {
            this.id = id == null ? "" : id;
            this.iconRes = iconRes;
            this.label = label == null ? "" : label;
            this.value = value == null ? "" : value;
            this.action = action;
        }
    }

    /** 可见槽位数：中间 1 行 + 上下各 2 行 */
    private static final int SLOT_COUNT = 5;
    private static final int CENTER_SLOT = 2;

    /** 槽位纵向偏移（dp，按中心距离 0/1/2 插值；再远按每项 32dp 外推） */
    private static final float OFFSET_NEAR_DP = 42f;
    private static final float OFFSET_MID_DP = 32f;
    private static final float OFFSET_FAR_STEP_DP = 32f;

    /** 选中项基础尺寸（dp，会被 {@link #layoutScale(float)} 全局缩放） */
    private static final float BASE_WIDTH_DP = 176f;
    private static final float BASE_HEIGHT_DP = 44f;
    private static final float BASE_ICON_DP = 32f;
    private static final float BASE_ICON_INSET_DP = 4f;
    private static final float BASE_PAD_START_DP = 14f;
    private static final float BASE_PAD_END_DP = 14f;
    private static final float BASE_GAP_DP = 10f;
    private static final float BASE_LABEL_SP = 17f;
    private static final float BASE_VALUE_SP = 12.5f;
    /** 手指滑过多少 dp 折算一项（按全局缩放后的槽位间距，保证跟手） */
    private static final float TOUCH_ITEM_DP = 42f;

    /** 列表需要的最小可用高度（dp）：两侧各 74dp 偏移 + 选中行半高 16dp */
    private static final float BASE_SPAN_DP = 180f;
    /** 标题区 + 底部留白（dp），与 view_round_more_page.xml 的上 26 / 下 20dp 对应 */
    private static final float CHROME_DP = 46f;
    /** 手指竖滑：越过该距离才算拖动（dp），避免点按时误触发滚动 */
    private static final float TOUCH_SLOP_DP = 10f;

    private final Activity activity;
    private final View root;
    private final FrameLayout list;
    private final List<Row> rows = new ArrayList<>();
    private final List<Item> items = new ArrayList<>();
    private final float density;
    private final float baseScale;
    private int targetSelected = 0;
    private float scrollPos = 0f;
    private ValueAnimator scrollAnimator;
    private boolean touchActive;
    private boolean touchDragging;
    // Visual presence during a leave transition does not confer action ownership.
    private boolean acceptActions;
    private float touchDownX;
    private float touchDownY;
    private float dragAnchorY;
    private float dragAnchorPos;

    public RoundMorePage(Activity activity, View root) {
        this.activity = activity;
        this.root = root;
        this.density = activity.getResources().getDisplayMetrics().density > 0
                ? activity.getResources().getDisplayMetrics().density : 1f;
        this.baseScale = layoutScale(activity.getResources().getDisplayMetrics().heightPixels / density);
        this.list = root.findViewById(R.id.moreList);
        buildRows();
    }

    private void buildRows() {
        if (list == null) return;
        LayoutInflater inflater = LayoutInflater.from(activity);
        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            View view = inflater.inflate(R.layout.item_round_more_row, list, false);
            Row row = new Row(view);
            rows.add(row);
            list.addView(view);
            view.setOnClickListener(v -> onRowTap(row));
        }
        applyBaseStyle();
    }

    /** 固定每行的基础尺寸/字号（随屏幕整体缩放一次），滚动过程不再改 LayoutParams，避免每步重排 */
    private void applyBaseStyle() {
        if (rows.isEmpty()) return;
        float s = baseScale;
        float d = density;
        int rowW = Math.round(BASE_WIDTH_DP * s * d);
        int rowH = Math.round(BASE_HEIGHT_DP * s * d);
        int iconSize = Math.round(BASE_ICON_DP * s * d);
        int iconInset = Math.round(BASE_ICON_INSET_DP * s * d);
        int padStart = Math.round(BASE_PAD_START_DP * s * d);
        int padEnd = Math.round(BASE_PAD_END_DP * s * d);
        int gap = Math.round(BASE_GAP_DP * s * d);
        float labelSp = Math.max(9f, BASE_LABEL_SP * s);
        float valueSp = Math.max(9f, BASE_VALUE_SP * s);
        for (Row row : rows) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(rowW, rowH);
            lp.gravity = Gravity.CENTER;
            row.root.setLayoutParams(lp);
            row.root.setPadding(padStart, 0, padEnd, 0);

            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
            iconLp.setMarginEnd(gap);
            row.icon.setLayoutParams(iconLp);
            row.icon.setPadding(iconInset, iconInset, iconInset, iconInset);
            row.icon.setScaleType(ImageView.ScaleType.FIT_CENTER);

            LinearLayout.LayoutParams valueLp = (LinearLayout.LayoutParams) row.value.getLayoutParams();
            valueLp.setMarginStart(gap);
            row.value.setLayoutParams(valueLp);

            row.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, labelSp);
            row.label.setMaxLines(1);
            row.label.setSingleLine(true);
            row.label.setEllipsize(TextUtils.TruncateAt.END);
            row.value.setTextSize(TypedValue.COMPLEX_UNIT_SP, valueSp);
            row.value.setSingleLine(true);
        }
        refreshThemeColors();
    }

    /** 刷新选中胶囊与图标圆底的配色（换主题色后重新进入更多页时调用） */
    private void refreshThemeColors() {
        int container = ThemeManager.getPrimaryContainer();
        int border = ThemeManager.getPrimaryBorder();
        for (Row row : rows) {
            GradientDrawable pill = new GradientDrawable();
            pill.setShape(GradientDrawable.RECTANGLE);
            pill.setCornerRadius(BASE_HEIGHT_DP * baseScale * density / 2f);
            pill.setColor(container);
            pill.setStroke(Math.max(1, Math.round(0.5f * density)), border);
            pill.setAlpha(0);
            row.pill = pill;
            row.root.setBackground(pill);

            GradientDrawable iconBg = new GradientDrawable();
            iconBg.setShape(GradientDrawable.OVAL);
            iconBg.setColor(container);
            iconBg.setAlpha(0);
            row.iconBg = iconBg;
            row.icon.setBackground(iconBg);
        }
    }

    /** 替换菜单项；默认选中第一项 */
    public void setItems(List<Item> newItems) {
        setItems(newItems, 0);
    }

    /** 替换菜单项并指定初始居中项（越界自动夹取） */
    public void setItems(List<Item> newItems, int initialSelected) {
        cancelAnimation();
        items.clear();
        if (newItems != null) items.addAll(newItems);
        targetSelected = clamp(initialSelected, 0, Math.max(0, items.size() - 1));
        scrollPos = targetSelected;
        for (Row row : rows) row.itemIndex = -1;
        refreshThemeColors();
        render(scrollPos);
    }

    public List<Item> getItems() {
        return items;
    }

    public int getSelected() {
        return items.isEmpty() ? 0 : targetSelected;
    }

    /** 直接滚到指定项（带动画，不执行动作） */
    public void select(int index) {
        if (items.isEmpty()) return;
        animateTo(clamp(index, 0, items.size() - 1));
    }

    /**
     * 表冠滚动：steps 为本次整数步数（正 = 向下翻 / 看后面的项）。
     * 目标位置连续累加，动画从当前滚动进度继续追过去，连续快速转动不会逐格重启。
     *
     * @return 是否改变了目标选中项（到边界返回 false）
     */
    public boolean onCrown(int steps) {
        if (!acceptActions || steps == 0 || items.isEmpty()) return false;
        int next = clamp(targetSelected + steps, 0, items.size() - 1);
        if (next == targetSelected) return false;
        animateTo(next);
        return true;
    }

    /** 显示页面并立即落到当前选中项（不做滚动动画） */
    public void show() {
        acceptActions = true;
        if (root != null) {
            root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            root.setVisibility(View.VISIBLE);
        }
        cancelAnimation();
        targetSelected = clamp(targetSelected, 0, Math.max(0, items.size() - 1));
        scrollPos = targetSelected;
        for (Row row : rows) row.itemIndex = -1;
        refreshThemeColors();
        render(scrollPos);
    }

    public void hide() {
        deactivate();
        if (root != null) root.setVisibility(View.GONE);
    }

    /** Stop input immediately, while allowing the view to finish a visual fade-out. */
    public void deactivate() {
        acceptActions = false;
        cancelAnimation();
        cancelTouch();
        if (root != null) {
            root.cancelPendingInputEvents();
            root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
        for (Row row : rows) {
            row.root.cancelLongPress();
            row.root.setPressed(false);
        }
        if (!items.isEmpty()) {
            targetSelected = clamp(targetSelected, 0, items.size() - 1);
            scrollPos = targetSelected;
        }
    }

    /** 页面切走/动画退出时立刻清掉拖动状态，避免下一次进入还拿着旧手势 */
    public void cancelTouch() {
        touchActive = false;
        touchDragging = false;
    }

    /**
     * 手指竖滑滚动菜单：上滑看后面项、下滑回前面项。拖动时位置逐帧跟手，松手吸附到最近一项。
     *
     * <p>由 Activity 的 {@code dispatchTouchEvent} 转发进来（不含横滑返回，横滑由 Activity 先处理）。
     * 未越过触摸阈值前返回 false，让列表行正常收到点按；一旦开始拖动会给子控件补发 CANCEL，
     * 吞掉抬手点击，避免滑动时误执行菜单项。
     *
     * @return true 表示本事件已被竖滑消费
     */
    public boolean onTouchEvent(MotionEvent ev) {
        if (!acceptActions || root == null || items.isEmpty() || ev == null) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchActive = true;
                touchDragging = false;
                touchDownX = ev.getRawX();
                touchDownY = ev.getRawY();
                dragAnchorY = touchDownY;
                dragAnchorPos = scrollPos;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!touchActive) return false;
                if (ev.getPointerCount() > 1) {
                    if (touchDragging) {
                        cancelChildGesture(ev);
                        return true;
                    }
                    return false;
                }
                float y = ev.getRawY();
                if (!touchDragging) {
                    if (!startsVerticalDrag(ev.getRawX() - touchDownX, y - touchDownY, density)) return false;
                    touchDragging = true;
                    cancelAnimation();
                    // Preserve overshoot past touch slop even when a slow watch supplies only one MOVE.
                    dragAnchorY = touchDownY + Math.copySign(TOUCH_SLOP_DP * density, y - touchDownY);
                    dragAnchorPos = scrollPos;
                    cancelChildGesture(ev);
                }
                float pitch = Math.max(1f, TOUCH_ITEM_DP * baseScale * density);
                float nextPos = dragAnchorPos - (y - dragAnchorY) / pitch;
                nextPos = clampFloat(nextPos, 0f, items.size() - 1);
                scrollPos = nextPos;
                targetSelected = clamp(Math.round(nextPos), 0, items.size() - 1);
                render(scrollPos);
                return true;
            case MotionEvent.ACTION_UP:
                boolean dragged = touchDragging;
                touchActive = false;
                touchDragging = false;
                if (dragged) settle();
                return dragged;
            case MotionEvent.ACTION_CANCEL:
                boolean wasDragging = touchDragging;
                touchActive = false;
                touchDragging = false;
                if (wasDragging) settle();
                return wasDragging;
            default:
                return touchDragging;
        }
    }

    public boolean isTouchDragging() {
        return touchDragging;
    }

    /** 抬手后吸附到最近的一项 */
    private void settle() {
        if (items.isEmpty()) return;
        int target = clamp(Math.round(scrollPos), 0, items.size() - 1);
        animateTo(target);
    }

    public static boolean startsVerticalDrag(float dx, float dy, float density) {
        return Math.abs(dy) >= TOUCH_SLOP_DP * density && Math.abs(dy) > Math.abs(dx);
    }

    /** 直接向内容根节点补发 CANCEL，清掉行按钮按压态（不回到 Activity 再进手势分发） */
    private void cancelChildGesture(MotionEvent ev) {
        try {
            View content = activity.findViewById(android.R.id.content);
            if (content == null) return;
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            content.dispatchTouchEvent(cancel);
            cancel.recycle();
        } catch (Throwable ignored) {
        }
    }

    private void onRowTap(Row row) {
        if (!acceptActions) return;
        int idx = row.itemIndex;
        if (idx < 0 || idx >= items.size()) return;
        if (idx != targetSelected || Math.abs(scrollPos - idx) > 0.05f) {
            // 点上下可见项：先把它滚到中间，再点一次才执行，避免圆屏上误触
            animateTo(idx);
            return;
        }
        Item item = items.get(idx);
        if (item == null || item.action == null) return;
        try {
            item.action.run();
        } catch (Throwable t) {
            MsgUtil.err(t);
        }
    }

    /**
     * 按当前屏幕高度计算全局缩放（纯函数，便于单测）：233dp 圆屏约 1.04×，192dp 小圆屏约 0.81×，
     * 保证 5 个槽位始终落在标题与底部之间。
     */
    static float layoutScale(float screenHeightDp) {
        if (screenHeightDp <= 0f) return 1f;
        float scale = (screenHeightDp - CHROME_DP) / BASE_SPAN_DP;
        if (scale < 0.60f) scale = 0.60f;
        if (scale > 1.08f) scale = 1.08f;
        return scale;
    }

    private void cancelAnimation() {
        if (scrollAnimator != null) {
            scrollAnimator.removeAllUpdateListeners();
            scrollAnimator.removeAllListeners();
            scrollAnimator.cancel();
            scrollAnimator = null;
        }
    }

    /** 从当前滚动进度平滑追到目标项；连续调用会从当前位置继续，不会先跳回槽位 */
    private void animateTo(int target) {
        if (items.isEmpty()) {
            render(scrollPos);
            return;
        }
        target = clamp(target, 0, items.size() - 1);
        targetSelected = target;
        cancelAnimation();
        float from = scrollPos;
        float distance = Math.abs(target - from);
        if (distance < 0.001f) {
            scrollPos = target;
            render(scrollPos);
            return;
        }
        int baseDuration = Math.round(Math.min(300f, 130f + 105f * distance));
        int duration = DesignTokens.duration(baseDuration);
        if (duration <= 0) {
            scrollPos = target;
            render(scrollPos);
            return;
        }
        final float targetPos = target;
        ValueAnimator animator = ValueAnimator.ofFloat(from, targetPos);
        animator.setDuration(duration);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            scrollPos = (Float) a.getAnimatedValue();
            render(scrollPos);
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (scrollAnimator == animation) {
                    scrollAnimator = null;
                    scrollPos = targetPos;
                    render(scrollPos);
                }
            }
        });
        scrollAnimator = animator;
        animator.start();
    }

    /** 位置对应的纵向偏移（dp）：0/1/2 对应 0/42/74dp，中心距离线性插值，2 以外每项追加 32dp */
    static float offsetDpForPosition(float rel) {
        float a = Math.abs(rel);
        float dp;
        if (a <= 1f) {
            dp = OFFSET_NEAR_DP * a;
        } else if (a <= 2f) {
            dp = OFFSET_NEAR_DP + OFFSET_MID_DP * (a - 1f);
        } else {
            dp = OFFSET_NEAR_DP + OFFSET_MID_DP + OFFSET_FAR_STEP_DP * (a - 2f);
        }
        return rel < 0f ? -dp : dp;
    }

    /** 位置对应的缩放：中心 1.0、相邻 0.86、再外 0.70，最远不低于 0.62（连续函数） */
    static float scaleForPosition(float rel) {
        float a = Math.abs(rel);
        if (a <= 1f) return 1f - 0.14f * a;
        if (a <= 2f) return 0.86f - 0.16f * (a - 1f);
        return Math.max(0.62f, 0.70f - 0.16f * (a - 2f));
    }

    /** 位置对应的透明度：中心 1.0、相邻 0.90、外侧 0.55，2.6 处淡出为 0（连续函数） */
    static float alphaForPosition(float rel) {
        float a = Math.abs(rel);
        if (a <= 1f) return 1f - 0.10f * a;
        if (a <= 2f) return 0.90f - 0.35f * (a - 1f);
        if (a <= 2.6f) return 0.55f * (1f - (a - 2f) / 0.6f);
        return 0f;
    }

    /** 每帧按连续位置渲染：行内容按四舍五入的基准项分配，位置/缩放/透明度全部由浮点偏移连续算出 */
    private void render(float pos) {
        if (list == null) return;
        int base = Math.round(pos);
        int primary = ThemeManager.getPrimary();
        int onSurface = ThemeManager.getOnSurface();
        int onSurfaceVariant = ThemeManager.getOnSurfaceVariant();
        for (int slot = 0; slot < rows.size(); slot++) {
            Row row = rows.get(slot);
            int idx = base + (slot - CENTER_SLOT);
            boolean valid = idx >= 0 && idx < items.size();
            int boundIdx = valid ? idx : -1;
            if (boundIdx != row.itemIndex) rebind(row, boundIdx);

            if (!valid) {
                row.root.setVisibility(View.INVISIBLE);
                continue;
            }
            float rel = row.itemIndex - pos;
            float a = Math.abs(rel);
            if (a > 2.6f) {
                row.root.setVisibility(View.INVISIBLE);
                continue;
            }
            row.root.setVisibility(View.VISIBLE);
            row.root.setTranslationY(offsetDpForPosition(rel) * baseScale * density);
            float scale = scaleForPosition(rel);
            row.root.setScaleX(scale);
            row.root.setScaleY(scale);
            row.root.setAlpha(alphaForPosition(rel));

            //选中胶囊与图标底色随距离连续淡出，不再一档一档地切换
            float weight = clampFloat(1f - a, 0f, 1f);
            if (row.pill != null) row.pill.setAlpha(Math.round(255f * weight));
            if (row.iconBg != null) row.iconBg.setAlpha(Math.round(255f * weight));
            row.icon.setColorFilter(blendColor(onSurfaceVariant, primary, weight));
            row.label.setTextColor(onSurface);
            row.value.setTextColor(onSurfaceVariant);
            row.value.setAlpha(clampFloat(1f - a * 2f, 0f, 1f));
            boolean bold = a < 0.5f;
            if (bold != row.bold) {
                row.bold = bold;
                row.label.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        }
    }

    /** 行重新绑定菜单项内容（仅在基准项跨过该行时调用） */
    private void rebind(Row row, int idx) {
        row.itemIndex = idx;
        if (idx < 0 || idx >= items.size()) {
            row.root.setVisibility(View.INVISIBLE);
            return;
        }
        Item item = items.get(idx);
        row.icon.setImageResource(item.iconRes);
        row.label.setText(item.label);
        boolean hasValue = !TextUtils.isEmpty(item.value);
        row.value.setText(hasValue ? item.value : "");
        row.value.setVisibility(hasValue ? View.VISIBLE : View.INVISIBLE);
    }

    private static int blendColor(int from, int to, float t) {
        t = clampFloat(t, 0f, 1f);
        int a = Math.round(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t);
        int r = Math.round(((from >>> 16) & 0xFF) + (((to >>> 16) & 0xFF) - ((from >>> 16) & 0xFF)) * t);
        int g = Math.round(((from >>> 8) & 0xFF) + (((to >>> 8) & 0xFF) - ((from >>> 8) & 0xFF)) * t);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return ((a & 0xFF) << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    private static float clampFloat(float value, float min, float max) {
        if (value < min) return min;
        return Math.min(value, max);
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) return min;
        return Math.min(value, max);
    }

    private static final class Row {
        final View root;
        final ImageView icon;
        final TextView label;
        final TextView value;
        GradientDrawable pill;
        GradientDrawable iconBg;
        int itemIndex = -1;
        boolean bold;

        Row(View root) {
            this.root = root;
            this.icon = root.findViewById(R.id.moreRowIcon);
            this.label = root.findViewById(R.id.moreRowLabel);
            this.value = root.findViewById(R.id.moreRowValue);
        }
    }
}

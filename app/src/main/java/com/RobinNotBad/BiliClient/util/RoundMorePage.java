package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 圆屏「更多」页：居中滚轮列表（播放页 / 歌词页之外的第三页）。
 *
 * <p>实机反馈（OPPO 圆屏）「更多页不方便看」：原来 5 个槽位按固定 ±70/±38.5dp 摆放，
 * 在 233dp 圆屏上最外两项会压到标题/底部提示；非选中项字号小（10~11.5sp）又暗（50% 透明度），
 * 基本看不清。这里改成：
 * <ul>
 *   <li>按屏幕高度自适应缩放行距与字号，5 项都能落在标题与底部页码之间；</li>
 *   <li>行距收紧（±54/±30dp），选中项胶囊不再顶到圆弧边，相邻项字号 12.5/11sp、亮度更高。</li>
 * </ul>
 *
 * <p>交互：
 * <ul>
 *   <li>表冠：一格滚一项（{@link #onCrown(int)}），居中项固定高亮；到顶/到底不循环；</li>
 *   <li>手指竖滑：上下拖动同样滚动列表（{@link #onTouchEvent(MotionEvent)}），与表冠共用同一选中项；</li>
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

        public Item(int iconRes, String label, String value, Runnable action) {
            this.iconRes = iconRes;
            this.label = label == null ? "" : label;
            this.value = value == null ? "" : value;
            this.action = action;
        }

        public Item(int iconRes, String label, Runnable action) {
            this(iconRes, label, "", action);
        }
    }

    /** 可见槽位数：中间 1 行 + 上下各 2 行 */
    private static final int SLOT_COUNT = 5;
    private static final int CENTER_SLOT = 2;
    /**
     * 各槽位距中心的垂直偏移（dp）：±54 与 ±30。
     * 配合 34/24/20dp 行高，总高 128dp；相比原来 ±70/±38.5+40dp 行高（166dp）明显收窄，
     * 再按屏幕高度缩放后不会撞到标题或底部提示。
     */
    private static final float[] OFFSET_DP = {-54f, -30f, 0f, 30f, 54f};
    /** 列表需要的最小可用高度（dp）：128dp 行区 + 少量呼吸空间 */
    private static final float BASE_SPAN_DP = 128f;
    /** 标题区 + 底部页码区预留高度（dp），与 view_round_more_page.xml 的上 30 / 下 40dp 边距对应 */
    private static final float CHROME_DP = 70f;
    /** 手指竖滑：越过该距离才算拖动（dp），避免点按时误触发滚动 */
    private static final float TOUCH_SLOP_DP = 10f;
    /** 手指竖滑每移动多少 dp 折算一项（比表冠略省力，连续上下滑更顺手） */
    private static final float TOUCH_STEP_DP = 30f;

    private final Activity activity;
    private final View root;
    private final FrameLayout list;
    private final List<Row> rows = new ArrayList<>();
    private final List<Item> items = new ArrayList<>();
    private final float density;
    private int selected = 0;
    private boolean touchActive;
    private boolean touchDragging;
    private float touchDownX;
    private float touchDownY;
    private float touchLastY;

    public RoundMorePage(Activity activity, View root) {
        this.activity = activity;
        this.root = root;
        this.density = activity.getResources().getDisplayMetrics().density > 0
                ? activity.getResources().getDisplayMetrics().density : 1f;
        this.list = root.findViewById(R.id.moreList);
        buildRows();
    }

    private void buildRows() {
        if (list == null) return;
        LayoutInflater inflater = LayoutInflater.from(activity);
        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            View view = inflater.inflate(R.layout.item_round_more_row, list, false);
            Row row = new Row(view);
            row.distance = slot - CENTER_SLOT;
            rows.add(row);
            list.addView(view);
            view.setOnClickListener(v -> onRowTap(row));
        }
    }

    /** 替换菜单项；默认选中第一项 */
    public void setItems(List<Item> newItems) {
        setItems(newItems, 0);
    }

    /** 替换菜单项并指定初始居中项（越界自动夹取） */
    public void setItems(List<Item> newItems, int initialSelected) {
        items.clear();
        if (newItems != null) items.addAll(newItems);
        selected = clamp(initialSelected, 0, Math.max(0, items.size() - 1));
        render();
    }

    public List<Item> getItems() {
        return items;
    }

    public int getSelected() {
        return selected;
    }

    /** 直接滚到指定项（不执行动作） */
    public void select(int index) {
        if (items.isEmpty()) return;
        int next = clamp(index, 0, items.size() - 1);
        if (next == selected) return;
        selected = next;
        render();
    }

    /**
     * 表冠滚动：steps 为本次整数步数（正 = 向下翻 / 看后面的项）。
     *
     * @return 是否改变了选中项（到边界返回 false）
     */
    public boolean onCrown(int steps) {
        if (steps == 0 || items.isEmpty()) return false;
        int next = clamp(selected + steps, 0, items.size() - 1);
        if (next == selected) return false;
        selected = next;
        render();
        return true;
    }

    /** 显示页面并重绘 */
    public void show() {
        if (root != null) root.setVisibility(View.VISIBLE);
        render();
    }

    public void hide() {
        if (root != null) root.setVisibility(View.GONE);
        touchActive = false;
        touchDragging = false;
    }

    /**
     * 手指竖滑滚动菜单：上滑看后面项、下滑回前面项。
     *
     * <p>由 Activity 的 {@code dispatchTouchEvent} 转发进来（不含横滑返回，横滑由 Activity 先处理）。
     * 未越过触摸阈值前返回 false，让列表行正常收到点按；一旦开始拖动会给子控件补发 CANCEL，
     * 吞掉抬手点击，避免滑动时误执行菜单项。
     *
     * @return true 表示本事件已被竖滑消费
     */
    public boolean onTouchEvent(MotionEvent ev) {
        if (root == null || items.isEmpty() || ev == null) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchActive = true;
                touchDragging = false;
                touchDownX = ev.getRawX();
                touchDownY = ev.getRawY();
                touchLastY = touchDownY;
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
                    //从越过阈值的位置开始计步，滑动起点不额外跳一项
                    touchLastY = touchDownY + (y > touchDownY
                            ? TOUCH_SLOP_DP * density : -TOUCH_SLOP_DP * density);
                    cancelChildGesture(ev);
                }
                float stepPx = Math.max(1f, TOUCH_STEP_DP * density);
                int steps = (int) ((touchLastY - y) / stepPx);
                if (steps != 0) {
                    touchLastY -= steps * stepPx;
                    onCrown(steps);
                }
                return true;
            case MotionEvent.ACTION_UP:
                boolean dragged = touchDragging;
                touchActive = false;
                touchDragging = false;
                return dragged;
            case MotionEvent.ACTION_CANCEL:
                boolean wasDragging = touchDragging;
                touchActive = false;
                touchDragging = false;
                return wasDragging;
            default:
                return touchDragging;
        }
    }

    public boolean isTouchDragging() {
        return touchDragging;
    }

    static boolean startsVerticalDrag(float dx, float dy, float density) {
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
        int idx = row.itemIndex;
        if (idx < 0 || idx >= items.size()) return;
        if (idx != selected) {
            // 点上下可见项：先把它滚到中间，再点一次才执行，避免圆屏上误触
            selected = idx;
            render();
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
     * 按当前屏幕高度计算缩放（纯函数，便于单测）：233dp 圆屏封顶 1.10，192dp 小圆屏约 0.95，
     * 保证 5 个槽位的总高度始终落在标题与底部页码之间。
     */
    static float layoutScale(float screenHeightDp) {
        if (screenHeightDp <= 0f) return 1f;
        float scale = (screenHeightDp - CHROME_DP) / BASE_SPAN_DP;
        if (scale < 0.60f) scale = 0.60f;
        if (scale > 1.10f) scale = 1.10f;
        return scale;
    }

    private float screenScale() {
        float heightDp = activity.getResources().getDisplayMetrics().heightPixels / density;
        return layoutScale(heightDp);
    }

    private void render() {
        if (list == null) return;
        float scale = screenScale();
        for (Row row : rows) {
            int idx = selected + row.distance;
            if (idx < 0 || idx >= items.size()) {
                row.itemIndex = -1;
                row.root.setVisibility(View.INVISIBLE);
                continue;
            }
            row.itemIndex = idx;
            Item item = items.get(idx);
            int dist = Math.abs(row.distance);
            row.root.setVisibility(View.VISIBLE);
            applyStyle(row, dist, scale);
            row.root.setTranslationY(OFFSET_DP[row.distance + CENTER_SLOT] * density * scale);
            row.root.setAlpha(dist == 0 ? 1f : (dist == 1 ? 0.96f : 0.82f));
            row.root.setBackgroundResource(dist == 0 ? R.drawable.round_more_item_bg : 0);
            row.icon.setImageResource(item.iconRes);
            row.icon.setBackgroundResource(dist == 0 ? R.drawable.round_more_icon_bg : 0);
            row.label.setText(item.label);
            row.label.setTextColor(dist == 0 ? 0xFFFFFFFF : (dist == 1 ? 0xFFE8E8E8 : 0xFFC8C8C8));
            boolean showValue = dist == 0 && !TextUtils.isEmpty(item.value);
            row.value.setVisibility(showValue ? View.VISIBLE : View.GONE);
            if (showValue) row.value.setText(item.value);
        }
    }

    private void applyStyle(Row row, int dist, float scale) {
        float d = density;
        int heightDp = dist == 0 ? 34 : (dist == 1 ? 24 : 20);
        int widthDp = dist == 0 ? 148 : (dist == 1 ? 138 : 128);
        int iconDp = dist == 0 ? 22 : (dist == 1 ? 16 : 14);
        int iconPadDp = dist == 0 ? 5 : 1;
        int padStartDp = dist == 0 ? 12 : 14;
        int padEndDp = dist == 0 ? 14 : 12;
        int gapDp = dist == 0 ? 8 : 6;

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.round(widthDp * scale * d), Math.round(heightDp * scale * d));
        lp.gravity = Gravity.CENTER;
        row.root.setLayoutParams(lp);
        row.root.setPadding(Math.round(padStartDp * scale * d), 0, Math.round(padEndDp * scale * d), 0);

        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(
                Math.round(iconDp * scale * d), Math.round(iconDp * scale * d));
        iconLp.setMarginEnd(Math.round(gapDp * scale * d));
        row.icon.setLayoutParams(iconLp);
        int pad = Math.round(iconPadDp * scale * d);
        row.icon.setPadding(pad, pad, pad, pad);
        row.icon.setScaleType(ImageView.ScaleType.FIT_CENTER);

        //字号随屏幕缩放但不低于 9sp，小圆屏也能看清相邻项
        float labelSp = dist == 0 ? 14f : (dist == 1 ? 12.5f : 11f);
        row.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(9f, labelSp * scale));
        row.label.setTypeface(dist == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        row.label.setMaxLines(1);
        row.label.setSingleLine(true);
        row.label.setEllipsize(TextUtils.TruncateAt.END);
        row.value.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(9f, 11.5f * scale));
        row.value.setSingleLine(true);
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
        int distance;
        int itemIndex = -1;

        Row(View root) {
            this.root = root;
            this.icon = root.findViewById(R.id.moreRowIcon);
            this.label = root.findViewById(R.id.moreRowLabel);
            this.value = root.findViewById(R.id.moreRowValue);
        }
    }
}

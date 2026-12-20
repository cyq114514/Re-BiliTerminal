package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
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
 * <p>圆屏上方形列表弹窗四角会被切、字小且按钮太多；这里改成圆内 5 个槽位的居中列表：
 * 中间选中项是深灰胶囊（图标 + 文字 + 当前值），相邻项缩小变淡，最外层几乎隐入黑底。
 *
 * <p>交互：
 * <ul>
 *   <li>表冠：一格滚一项（{@link #onCrown(int)}），居中项固定高亮；到顶/到底不循环；</li>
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
    /** 各槽位距中心的垂直偏移（dp）：±38.5 与 ±70（按 40/32/26dp 行高与 2.5dp 间隙算） */
    private static final float[] OFFSET_DP = {-70f, -38.5f, 0f, 38.5f, 70f};

    private final Activity activity;
    private final View root;
    private final FrameLayout list;
    private final TextView hint;
    private final List<Row> rows = new ArrayList<>();
    private final List<Item> items = new ArrayList<>();
    private final float density;
    private int selected = 0;
    private String defaultHint;

    public RoundMorePage(Activity activity, View root) {
        this.activity = activity;
        this.root = root;
        this.density = activity.getResources().getDisplayMetrics().density > 0
                ? activity.getResources().getDisplayMetrics().density : 1f;
        this.list = root.findViewById(R.id.moreList);
        this.hint = root.findViewById(R.id.moreHint);
        if (hint != null) {
            defaultHint = hint.getText() == null ? "" : hint.getText().toString();
        }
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
    }

    public void setHint(String text) {
        if (hint == null) return;
        hint.setText(text == null || text.isEmpty() ? defaultHint : text);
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

    private void render() {
        if (list == null) return;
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
            applyStyle(row, dist);
            row.root.setTranslationY(OFFSET_DP[row.distance + CENTER_SLOT] * density);
            row.root.setAlpha(dist == 0 ? 1f : (dist == 1 ? 0.78f : 0.5f));
            row.root.setBackgroundResource(dist == 0 ? R.drawable.round_more_item_bg : 0);
            row.icon.setImageResource(item.iconRes);
            row.icon.setBackgroundResource(dist == 0 ? R.drawable.round_more_icon_bg : 0);
            row.label.setText(item.label);
            row.label.setTextColor(dist == 0 ? 0xFFFFFFFF : (dist == 1 ? 0xFFD2D2D2 : 0xFFC4C4C4));
            boolean showValue = dist == 0 && !TextUtils.isEmpty(item.value);
            row.value.setVisibility(showValue ? View.VISIBLE : View.GONE);
            if (showValue) row.value.setText(item.value);
        }
    }

    private void applyStyle(Row row, int dist) {
        float d = density;
        int heightDp = dist == 0 ? 40 : (dist == 1 ? 32 : 26);
        int widthDp = dist == 0 ? 176 : (dist == 1 ? 160 : 146);
        int iconDp = dist == 0 ? 24 : (dist == 1 ? 16 : 14);
        int iconPadDp = dist == 0 ? 5 : 1;
        int padStartDp = dist == 0 ? 12 : 14;
        int padEndDp = dist == 0 ? 14 : 12;
        int gapDp = dist == 0 ? 8 : 6;

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.round(widthDp * d), Math.round(heightDp * d));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        row.root.setLayoutParams(lp);
        row.root.setPadding(Math.round(padStartDp * d), 0, Math.round(padEndDp * d), 0);

        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(
                Math.round(iconDp * d), Math.round(iconDp * d));
        iconLp.setMarginEnd(Math.round(gapDp * d));
        row.icon.setLayoutParams(iconLp);
        int pad = Math.round(iconPadDp * d);
        row.icon.setPadding(pad, pad, pad, pad);
        row.icon.setScaleType(ImageView.ScaleType.FIT_CENTER);

        row.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, dist == 0 ? 14f : (dist == 1 ? 11.5f : 10f));
        row.label.setTypeface(dist == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        row.label.setMaxLines(1);
        row.label.setSingleLine(true);
        row.label.setEllipsize(TextUtils.TruncateAt.END);
        row.value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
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

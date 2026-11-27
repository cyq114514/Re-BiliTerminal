package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.StateLayer;
import com.RobinNotBad.BiliClient.ui.theme.StateLayerDrawable;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Re Glass 风格的 Segmented Button：互斥选项的分段控件。
 *
 * <p>用于「内容分类 / 播放模式 / 少数设置项」这类只能选一个、且选项都在 2~4 个的场合。
 * 视觉上仍是一块玻璃：容器 = 卡片灰底 + 发丝描边 + chip 圆角；
 * 选中槽 = 强调色 20% 填充 + 强调色文字 + 0.5dp 强调色描边（不给整块实心，避免压过页面主内容）。
 *
 * <p>为什么不用 {@code MaterialButtonToggleGroup}：它依赖 Material 的 MD3 样式链，
 * 本项目主题是 {@code Theme.MaterialComponents}（{@code material:1.9.0}），
 * 强行套 MD3 会影响所有页面的默认按钮观感。这里用纯 LinearLayout + TextView 自己实现，
 * 只吃 {@link ThemeManager} 的语义色。
 *
 * <p>交互：点击切换选中，160ms 颜色过渡；主题变化直接落终态，不播动画。
 */
public class ReSegmentedButton extends LinearLayout
        implements ThemeManager.OnThemeChangedListener {

    /** 选中项变化回调 */
    public interface OnSegmentChangedListener {
        void onSegmentChanged(ReSegmentedButton group, int index, String label);
    }

    private static final ArgbEvaluator ARGB = new ArgbEvaluator();

    private final List<String> labels = new ArrayList<>();
    private final List<SegmentItem> items = new ArrayList<>();

    private int checkedIndex = -1;
    @Nullable
    private OnSegmentChangedListener listener;

    private int radiusPx;
    private int strokePx;

    // 主题色缓存
    private int containerFill;
    private int containerStroke;
    private int itemFillSelected;
    private int itemStrokeSelected;
    private int textNormal;
    private int textSelected;

    public ReSegmentedButton(Context context) {
        this(context, null);
    }

    public ReSegmentedButton(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ReSegmentedButton(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        radiusPx = DesignTokens.dp(getContext(), DesignTokens.RADIUS_CHIP_DP);
        strokePx = Math.max(1, DesignTokens.dp(getContext(), DesignTokens.STROKE_HAIRLINE_DP));
        int pad = DesignTokens.dp(getContext(), DesignTokens.SPACE_XS_DP);
        setPadding(pad, pad, pad, pad);
        loadColors();
        setBackground(buildContainer());
    }

    // ---------------------------------------------------------------- 对外 API

    /** 设置选项并默认选中第 0 项（{@code -1} 表示全不选） */
    public void setItems(String[] newLabels) {
        setItems(newLabels, 0);
    }

    /** 设置选项并指定初始选中项（{@code -1} 表示全不选） */
    public void setItems(String[] newLabels, int selected) {
        setItems(newLabels == null ? new ArrayList<>() : Arrays.asList(newLabels), selected);
    }

    public void setItems(List<String> newLabels, int selected) {
        labels.clear();
        if (newLabels != null) labels.addAll(newLabels);
        checkedIndex = labels.isEmpty() ? -1 : Math.max(-1, Math.min(selected, labels.size() - 1));
        rebuild();
    }

    public int getCheckedIndex() {
        return checkedIndex;
    }

    /**
     * 选中指定项。
     *
     * @param animate false 时直接落终态（列表复用/初始绑定用）
     */
    public void setCheckedIndex(int index, boolean animate) {
        if (index < -1 || index >= labels.size()) return;
        if (checkedIndex == index) {
            refreshItems(false, animate);
            return;
        }
        checkedIndex = index;
        refreshItems(false, animate);
        if (listener != null && index >= 0) {
            listener.onSegmentChanged(this, index, labels.get(index));
        }
    }

    public void setCheckedIndex(int index) {
        setCheckedIndex(index, true);
    }

    public void setOnSegmentChangedListener(@Nullable OnSegmentChangedListener listener) {
        this.listener = listener;
    }

    // ---------------------------------------------------------------- 构建

    private GradientDrawable buildContainer() {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setColor(containerFill);
        shape.setCornerRadius(radiusPx);
        shape.setStroke(strokePx, containerStroke);
        return shape;
    }

    private void rebuild() {
        removeAllViews();
        items.clear();
        int gap = DesignTokens.dp(getContext(), DesignTokens.SPACE_XS_DP);
        for (int i = 0; i < labels.size(); i++) {
            SegmentItem item = new SegmentItem(getContext(), labels.get(i));
            item.index = i;
            LayoutParams lp = new LayoutParams(0, DesignTokens.dp(getContext(), DesignTokens.SEGMENT_HEIGHT_DP), 1f);
            if (i > 0) lp.setMarginStart(gap);
            addView(item.view, lp);
            items.add(item);
            item.view.setOnClickListener(v -> setCheckedIndex(item.index));
        }
        refreshItems(true, false);
    }

    private void refreshItems(boolean force, boolean animate) {
        for (SegmentItem item : items) {
            boolean selected = item.index == checkedIndex;
            if (force || item.selected != selected) {
                item.selected = selected;
                item.apply(selected, animate);
            }
        }
    }

    // ---------------------------------------------------------------- 主题

    private void loadColors() {
        //与 ReChip 同口径：跟随全局「卡片透明度」
        int percent = com.RobinNotBad.BiliClient.ui.theme.UiAlpha.percent();
        containerFill = com.RobinNotBad.BiliClient.ui.theme.UiAlpha.fade(ThemeManager.getSurfaceContainer(), percent);
        containerStroke = com.RobinNotBad.BiliClient.ui.theme.UiAlpha.fade(ThemeManager.getOutlineVariant(), percent);
        itemFillSelected = (ThemeManager.getPrimary() & 0x00FFFFFF) | 0x33000000;
        itemStrokeSelected = (ThemeManager.getPrimary() & 0x00FFFFFF) | 0x66000000;
        textNormal = ThemeManager.getOnSurfaceVariant();
        textSelected = ThemeManager.getPrimary();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ThemeManager.addListener(this);
        loadColors();
        setBackground(buildContainer());
        refreshItems(true, false);
    }

    @Override
    protected void onDetachedFromWindow() {
        ThemeManager.removeListener(this);
        super.onDetachedFromWindow();
    }

    @Override
    public void onThemeChanged() {
        loadColors();
        setBackground(buildContainer());
        refreshItems(true, false);
    }

    // ---------------------------------------------------------------- 单项

    private final class SegmentItem {
        final TextView view;
        final String label;
        int index;
        boolean selected;
        float fraction;

        @Nullable
        StateLayerDrawable background;
        @Nullable
        ValueAnimator animator;

        SegmentItem(Context context, String label) {
            this.label = label;
            view = new TextView(context);
            view.setText(label);
            view.setGravity(Gravity.CENTER);
            view.setSingleLine(true);
            view.setEllipsize(android.text.TextUtils.TruncateAt.END);
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            view.setIncludeFontPadding(false);
            // 小屏/大字号：允许缩到 10sp 以下就没意义了，这里靠 ellipsize + 最小高度兜底
            view.setMinWidth(0);
            view.setMinimumWidth(0);
            view.setClickable(true);
            view.setFocusable(true);
            background = StateLayer.pill(0x00000000, 0x00000000, strokePx, radiusPx, textNormal);
            background.setSelectedStateEnabled(false);
            background.setCheckedStateEnabled(false);
            view.setBackground(background);
            view.setTextColor(textNormal);
        }

        void apply(boolean isSelected, boolean animate) {
            float target = isSelected ? 1f : 0f;
            if (!animate) {
                cancel();
                fraction = target;
                applyVisual(fraction);
                return;
            }
            int duration = DesignTokens.duration(DesignTokens.DURATION_SELECT_MS);
            if (duration <= 0) {
                cancel();
                fraction = target;
                applyVisual(fraction);
                return;
            }
            cancel();
            final float from = fraction;
            animator = ValueAnimator.ofFloat(from, target);
            animator.setDuration(duration);
            animator.setInterpolator(DesignTokens.standard());
            animator.addUpdateListener(a -> {
                fraction = (float) a.getAnimatedValue();
                applyVisual(fraction);
            });
            animator.start();
        }

        void applyVisual(float f) {
            if (background == null) return;
            int fill = blend(0x00000000, itemFillSelected, f);
            int stroke = blend(0x00000000, itemStrokeSelected, f);
            int text = blend(textNormal, textSelected, f);
            StateLayer.setFill(background, fill);
            StateLayer.setStroke(background, strokePx, stroke);
            view.setTextColor(text);
            background.setLayerColor(f >= 0.5f ? textSelected : textNormal);
        }

        void cancel() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }
    }

    private static int blend(int from, int to, float f) {
        if (f <= 0f) return from;
        if (f >= 1f) return to;
        Integer mixed = (Integer) ARGB.evaluate(f, from, to);
        return mixed == null ? to : mixed;
    }

    /** 便于调用方按 dp 设置整体宽度上限（小屏适配） */
    public void setMaxWidthDp(float dp) {
        int max = DesignTokens.dp(getContext(), dp);
        ViewGroup.LayoutParams lp = getLayoutParams();
        if (lp != null && max > 0) {
            lp.width = Math.min(lp.width, max);
            setLayoutParams(lp);
        }
    }

    /** 供页面在 inflate 后统一设置文字大小（手表小屏可降到 11sp） */
    public void setSegmentTextSizeSp(float sp) {
        for (SegmentItem item : items) {
            item.view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        }
    }

    /** 只读：当前选项文案 */
    @Nullable
    public String getCheckedLabel() {
        if (checkedIndex < 0 || checkedIndex >= labels.size()) return null;
        return labels.get(checkedIndex);
    }

    /** 供布局预览/调试：某个 View 是否为本控件的分段项 */
    public boolean isSegmentView(View view) {
        for (SegmentItem item : items) {
            if (item.view == view) return true;
        }
        return false;
    }
}

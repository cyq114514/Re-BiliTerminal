package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.StateLayer;
import com.RobinNotBad.BiliClient.ui.theme.StateLayerDrawable;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

/**
 * Re Glass 风格的 Chip：筛选、分类、标签、收藏夹筛选用。
 *
 * <p>视觉与既有 {@code @drawable/sel_filter_chip} 完全同语言：
 * 未选中 = 玻璃卡片底 + 发丝描边 + 次要文字；选中 = 强调色实底 + 反差文字。
 * 区别只在于<b>颜色全部来自 {@link ThemeManager}</b>，自定义主题下不会停留在一个写死的粉色。
 *
 * <p>交互：
 * <ul>
 *   <li>默认点击即切换选中（可用 {@link #setToggleOnClick(boolean)} 关掉，交给调用方控制）；</li>
 *   <li>MD3 state layer 表达按下/焦点，选中切换用 160ms 颜色过渡；</li>
 *   <li>视觉高度 28dp，触摸目标自动补到 48dp（不改变视觉）。</li>
 * </ul>
 *
 * <p>不要在 XML 里写 {@code android:background}，会被本控件的状态层替换掉。
 */
public class ReChip extends androidx.appcompat.widget.AppCompatTextView
        implements ThemeManager.OnThemeChangedListener {

    /** 选中变化回调 */
    public interface OnCheckedChangeListener {
        void onCheckedChanged(ReChip chip, boolean checked);
    }

    private static final ArgbEvaluator ARGB = new ArgbEvaluator();

    private boolean checked;
    private boolean toggleOnClick = true;
    private float fraction;

    @Nullable
    private OnCheckedChangeListener listener;
    @Nullable
    private StateLayerDrawable background;
    @Nullable
    private ValueAnimator animator;

    // 主题色缓存（避免每次 apply 都读一遍 SharedPreferences）
    private int colorFill;
    private int colorStroke;
    private int colorFillSelected;
    private int colorStrokeSelected;
    private int colorText;
    private int colorTextSelected;
    private int radiusPx;
    private int strokePx;

    public ReChip(Context context) {
        this(context, null);
    }

    public ReChip(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ReChip(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        setEllipsize(android.text.TextUtils.TruncateAt.END);
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        setIncludeFontPadding(false);
        setClickable(true);
        setFocusable(true);
        radiusPx = DesignTokens.dp(getContext(), DesignTokens.RADIUS_CHIP_DP);
        strokePx = Math.max(1, DesignTokens.dp(getContext(), DesignTokens.STROKE_HAIRLINE_DP));
        int padH = DesignTokens.dp(getContext(), DesignTokens.CHIP_PADDING_H_DP);
        setPadding(padH, 0, padH, 0);
        setMinHeight(DesignTokens.dp(getContext(), DesignTokens.CHIP_HEIGHT_DP));
        setMinWidth(0);
        loadColors();
        background = buildBackground();
        setBackground(background);
        applyVisual(fraction);
    }

    // ---------------------------------------------------------------- 对外 API

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean checked) {
        setChecked(checked, true);
    }

    /**
     * @param animate false 时直接落终态（RecyclerView 复用绑定、主题切换时用）
     */
    public void setChecked(boolean checked, boolean animate) {
        if (this.checked == checked) {
            applyVisual(checked ? 1f : 0f);
            return;
        }
        this.checked = checked;
        super.setSelected(checked);
        if (animate) {
            animateTo(checked ? 1f : 0f);
        } else {
            cancelAnimator();
            fraction = checked ? 1f : 0f;
            applyVisual(fraction);
        }
        if (listener != null) listener.onCheckedChanged(this, checked);
    }

    public void toggle() {
        setChecked(!checked);
    }

    public void setToggleOnClick(boolean toggleOnClick) {
        this.toggleOnClick = toggleOnClick;
    }

    public void setOnCheckedChangeListener(@Nullable OnCheckedChangeListener listener) {
        this.listener = listener;
    }

    /** 选中态文字以外的强调用法（例如只做"当前筛选项"指示而不切换） */
    public void setAccentText(CharSequence text) {
        setText(text);
        setChecked(true);
    }

    // ---------------------------------------------------------------- 点击 / 生命周期

    @Override
    public boolean performClick() {
        if (toggleOnClick && isEnabled()) toggle();
        return super.performClick();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ThemeManager.addListener(this);
        applyVisual(checked ? 1f : 0f);
        expandTouchTarget();
    }

    @Override
    protected void onDetachedFromWindow() {
        ThemeManager.removeListener(this);
        cancelAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    public void onThemeChanged() {
        loadColors();
        // 换主题不是交互：直接落终态，不播过渡
        cancelAnimator();
        fraction = checked ? 1f : 0f;
        applyVisual(fraction);
    }

    // ---------------------------------------------------------------- 视觉

    private void loadColors() {
        //跟随全局「卡片透明度」：新组件的底是 Java 现造 Drawable，走不到 UiAlpha 的资源白名单，
        //这里在取色时直接折算 alpha（0 = 不处理）
        int percent = com.RobinNotBad.BiliClient.ui.theme.UiAlpha.percent();
        colorFill = com.RobinNotBad.BiliClient.ui.theme.UiAlpha.fade(ThemeManager.getSurfaceContainer(), percent);
        colorStroke = com.RobinNotBad.BiliClient.ui.theme.UiAlpha.fade(ThemeManager.getOutlineVariant(), percent);
        colorFillSelected = ThemeManager.getPrimary();
        colorStrokeSelected = ThemeManager.getPrimary();
        colorText = ThemeManager.getOnSurfaceVariant();
        colorTextSelected = ThemeManager.getOnPrimary();
    }

    private StateLayerDrawable buildBackground() {
        StateLayerDrawable layer = StateLayer.pill(colorFill, colorStroke, strokePx, radiusPx, colorText);
        // 选中态由填充色表达，不再叠 12% 的 selected state layer（会额外泛白）
        layer.setSelectedStateEnabled(false);
        layer.setCheckedStateEnabled(false);
        return layer;
    }

    private void applyVisual(float f) {
        if (background == null) return;
        int fill = blend(colorFill, colorFillSelected, f);
        int stroke = blend(colorStroke, colorStrokeSelected, f);
        int text = blend(colorText, colorTextSelected, f);
        StateLayer.setFill(background, fill);
        StateLayer.setStroke(background, strokePx, stroke);
        setTextColor(text);
        background.setLayerColor(f >= 0.5f ? colorTextSelected : colorText);
    }

    private void animateTo(float target) {
        cancelAnimator();
        int duration = DesignTokens.duration(DesignTokens.DURATION_SELECT_MS);
        if (duration <= 0) {
            fraction = target;
            applyVisual(fraction);
            return;
        }
        final float from = fraction;
        animator = ValueAnimator.ofFloat(from, target);
        animator.setDuration(duration);
        animator.setInterpolator(DesignTokens.standard());
        animator.addUpdateListener(anim -> {
            fraction = (float) anim.getAnimatedValue();
            applyVisual(fraction);
        });
        animator.start();
    }

    private void cancelAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private static int blend(int from, int to, float f) {
        if (f <= 0f) return from;
        if (f >= 1f) return to;
        Integer mixed = (Integer) ARGB.evaluate(f, from, to);
        return mixed == null ? to : mixed;
    }

    /**
     * 触摸目标补到 48dp：chip 视觉高度只有 28dp，手表/小屏上直接点容易点空。
     * 只在父容器还没有被别处占用 TouchDelegate 时设置，避免踩掉 BaseActivity 的「⋮」代理。
     */
    private void expandTouchTarget() {
        final int min = DesignTokens.dp(getContext(), DesignTokens.MIN_TOUCH_DP);
        post(() -> {
            if (getHeight() >= min || getWidth() <= 0) return;
            ViewParent parent = getParent();
            if (!(parent instanceof View)) return;
            View host = (View) parent;
            Rect hit = new Rect();
            getHitRect(hit);
            int expand = (min - hit.height()) / 2;
            if (expand <= 0) return;
            hit.inset(0, -expand);
            host.setTouchDelegate(new TouchDelegate(hit, this));
        });
    }
}

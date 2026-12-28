package com.RobinNotBad.BiliClient.ui.theme;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.widget.CompoundButton;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.EditText;
import com.RobinNotBad.BiliClient.ui.widget.AccentEditText;

import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;
import androidx.core.widget.CompoundButtonCompat;
import androidx.core.widget.TextViewCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.AmbientBackground;
import com.RobinNotBad.BiliClient.ui.widget.BiliCardView;

/**
 * 把布局里"写死的默认强调色"换成用户选的主题色。
 *
 * <p>为什么不在改造时把 21 处 {@code @color/bili_pink} 改成 Java 赋值：
 * 那会散落成几十处侵入式改动，且默认值一旦漏改就是视觉回归。这里保留 XML 原色作为**默认兜底**，
 * 只在用户改过主题色时做一次语义替换（方案 R1，见 docs/decisions-theme-color.md）。
 *
 * <p>判定规则是"精确值 + 白名单类型"，不是按数值无脑替换：
 * <ul>
 *   <li>只认 {@code #FE679A}（新版强调色）与它的两个派生资源（{@code card_bg_highlight}、
 *       {@code background_badge}），旧版粉 {@code #FB7299}、品牌蓝、语义色都不在白名单；</li>
 *   <li>只处理审计确认属于强调色的控件类型（TextView 文字色、按钮底、进度条、纯色/徽章底、箭头图标）。</li>
 * </ul>
 *
 * <p>默认主题下 {@link #apply(View)} 第一行就返回，零遍历、零开销，保证原版效果逐像素不变。
 *
 * <p><b>覆盖范围</b>：只覆盖"调用时已经在视图树里"的控件。RecyclerView 行、对话框、
 * Fragment 里的强调色需要在各自创建/绑定处显式调用一次 {@link #apply(View)}。
 */
public final class ThemeApplier {

    private static final int DEFAULT_PRIMARY = 0xFFFE679A;

    /** 徽章底/粉色箭头的 ConstantState 只解析一次：逐行逐控件重复解析矢量图会白烧 CPU */
    private static Drawable.ConstantState badgeState;
    private static Drawable.ConstantState arrowState;
    private static boolean refsLoaded = false;

    private ThemeApplier() {
    }

    /**
     * 递归应用主题色。
     *
     * @param root 已 inflate 完成（且已加入父容器亦无妨）的视图根
     */
    public static void apply(View root) {
        if (root == null) return;
        applyTree(root, ThemeManager.isDefault());
    }

    private static void applyTree(View view, boolean reset) {
        Accent owned = (Accent) view.getTag(R.id.theme_owned_accent);
        if (owned != null) owned.update(view, reset);
        if (!reset) applyTo(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyTree(group.getChildAt(i), reset);
            }
        }
    }

    private static void applyTo(View view) {
        //这两个组件自己盯着 ThemeManager，重复处理会把动画状态搅乱
        if (view instanceof BiliCardView || view instanceof AmbientBackground) return;

        final int primary = ThemeManager.getPrimary();
        final Context context = view.getContext();

        //开关/勾选控件：colorControlActivated 是主题属性，运行时改不了，只能逐实例补 tint。
        //挂在全树遍历里，所有页面的开关自动跟随主题色——
        //此前只有界面设置页手动调过 4 个，其余页面的开关在自定义主题下永远是默认粉
        if (view instanceof CompoundButton) {
            applySwitch((CompoundButton) view, primary);
        }

        if (view instanceof EditText && view.getTag(R.id.theme_owned_accent) == null) {
            Accent input = new Accent();
            view.setTag(R.id.theme_owned_accent, input);
            input.install((EditText) view, primary);
        }
        applyBackground(view, context, primary);

        if (view instanceof TextView) {
            TextView textView = (TextView) view;
            if (!textView.getTextColors().isStateful() && textView.getCurrentTextColor() == DEFAULT_PRIMARY) {
                textView.setTextColor(primary);
            }
            applyCompoundDrawable(textView, context, primary);
        }

        if (view instanceof ProgressBar) {
            applyProgressTint((ProgressBar) view, primary);
        }

        //MaterialButton 的底是 backgroundTint（不是 background），单独处理
        ColorStateList bgTint = ViewCompat.getBackgroundTintList(view);
        if (!(view instanceof EditText) && bgTint != null && !bgTint.isStateful() && bgTint.getColorForState(view.getDrawableState(), 0) == DEFAULT_PRIMARY) {
            ViewCompat.setBackgroundTintList(view, ColorStateList.valueOf(primary));
        }
    }

    /** 背景色：纯色底（tab 指示条/开屏短线）与粉色徽章底 */
    private static void applyBackground(View view, Context context, int primary) {
        Drawable background = view.getBackground();
        if (background == null || view.getTag(R.id.theme_owned_accent) != null) return;

        if (background instanceof ColorDrawable) {
            if (((ColorDrawable) background).getColor() == DEFAULT_PRIMARY) {
                ColorDrawable solid = (ColorDrawable) background.mutate();
                if (solid != background) view.setBackground(solid);
                Accent.shape(view, solid, DEFAULT_PRIMARY, primary);
            }
            return;
        }

        //徽章底按 drawable 身份识别（不是按颜色猜）：@drawable/background_badge 的实体色就是强调色
        if (background instanceof GradientDrawable && isBadgeBackground(background, context)) {
            GradientDrawable badge = new GradientDrawable();
            badge.setShape(GradientDrawable.RECTANGLE);
            badge.setColor(primary);
            badge.setCornerRadius(context.getResources().getDimension(R.dimen.badge_round));
            view.setBackground(badge);
            Accent.shape(view, badge, DEFAULT_PRIMARY, primary);
        } else if (Build.VERSION.SDK_INT >= 24 && background instanceof GradientDrawable
                && !background.isStateful() && !(view instanceof EditText)) {
            ColorStateList solid = ((GradientDrawable) background).getColor();
            if (solid != null && !solid.isStateful()
                    && (solid.getDefaultColor() & 0xffffff) == (DEFAULT_PRIMARY & 0xffffff)) {
                GradientDrawable shape = (GradientDrawable) background.mutate();
                if (shape != background) view.setBackground(shape);
                Accent.shape(view, shape, solid.getDefaultColor(), primary);
            }
        }
    }

    /** Per-view identity guard. A replacement tint, cursor or drawable belongs to its caller. */
    private static final class Accent {
        Drawable shape, originalCursor, cursor;
        ColorStateList underline;
        int original, last;
        boolean ownsHighlight;

        static void shape(View view, Drawable shape, int original, int primary) {
            Accent state = new Accent();
            state.shape = shape;
            state.original = original;
            view.setTag(R.id.theme_owned_accent, state);
            state.fill(primary);
        }

        void fill(int primary) {
            last = (original & 0xff000000) | (primary & 0xffffff);
            if (shape instanceof ColorDrawable) ((ColorDrawable) shape).setColor(last);
            else ((GradientDrawable) shape).setColor(last);
        }

        void install(EditText edit, int primary) {
            original = edit.getHighlightColor();
            ownsHighlight = true;
            edit.setHighlightColor(last = 0x4d000000 | (primary & 0xffffff));
            if (!(edit instanceof AccentEditText)) return;
            if (Build.VERSION.SDK_INT >= 29) {
                originalCursor = edit.getTextCursorDrawable();
                Drawable fresh = AppCompatResources.getDrawable(edit.getContext(), R.drawable.cursor_drawable);
                if (fresh != null) {
                    cursor = fresh.mutate();
                    cursor.setTint(primary);
                    edit.setTextCursorDrawable(cursor);
                }
            }
            if (((AccentEditText) edit).usesDefaultUnderline() && ViewCompat.getBackgroundTintList(edit) == null)
                tint(edit, primary);
        }

        void tint(EditText edit, int primary) {
            int normal = themeColor(edit.getContext(), androidx.appcompat.R.attr.colorControlNormal, 0xff707070);
            underline = new ColorStateList(new int[][]{
                    {-android.R.attr.state_enabled}, {android.R.attr.state_focused},
                    {android.R.attr.state_pressed}, {}
            }, new int[]{0x61000000 | (normal & 0xffffff), primary, primary, normal});
            ViewCompat.setBackgroundTintList(edit, underline);
        }

        void update(View view, boolean reset) {
            int primary = reset ? original : ThemeManager.getPrimary();
            if (shape != null) {
                if (view.getBackground() != shape) {
                    view.setTag(R.id.theme_owned_accent, null);
                    return;
                }
                if (shape instanceof ColorDrawable) {
                    if (((ColorDrawable) shape).getColor() != last) return;
                } else if (Build.VERSION.SDK_INT >= 24) {
                    ColorStateList current = ((GradientDrawable) shape).getColor();
                    if (current == null || current.isStateful() || current.getDefaultColor() != last) return;
                }
                fill(primary);
            } else {
                EditText edit = (EditText) view;
                if (ownsHighlight && edit.getHighlightColor() == last) {
                    last = reset ? original : 0x4d000000 | (primary & 0xffffff);
                    edit.setHighlightColor(last);
                } else ownsHighlight = false;
                if (Build.VERSION.SDK_INT >= 29 && cursor != null && edit.getTextCursorDrawable() == cursor) {
                    if (reset) edit.setTextCursorDrawable(originalCursor);
                    else cursor.setTint(primary);
                }
                if (underline != null && ViewCompat.getBackgroundTintList(edit) == underline) {
                    if (reset || !((AccentEditText) edit).usesDefaultUnderline())
                        ViewCompat.setBackgroundTintList(edit, null);
                    else tint(edit, primary);
                }
            }
            if (reset) view.setTag(R.id.theme_owned_accent, null);
        }
    }

    /**
     * 判断背景是不是 {@code @drawable/background_badge}。
     *
     * <p>用 ConstantState 比对而不是比较颜色：XML shape 走同一份缓存，ConstantState 是同一个实例，
     * 判定稳定；按颜色比则会把其他粉色形状误伤。
     */
    private static boolean isBadgeBackground(Drawable background, Context context) {
        Drawable.ConstantState ref = badgeState(context);
        if (ref == null) return false;
        Drawable.ConstantState cs = background.getConstantState();
        return cs != null && ref.equals(cs);
    }

    private static Drawable.ConstantState badgeState(Context context) {
        loadRefs(context);
        return badgeState;
    }

    /** 只解析一次两个参照 drawable 的 ConstantState（跨页面复用） */
    private static void loadRefs(Context context) {
        if (refsLoaded) return;
        refsLoaded = true;
        try {
            Drawable badge = AppCompatResources.getDrawable(context, R.drawable.background_badge);
            if (badge != null) badgeState = badge.getConstantState();
            Drawable arrow = AppCompatResources.getDrawable(context, R.drawable.arrow_forward_pink);
            if (arrow != null) arrowState = arrow.getConstantState();
        } catch (Throwable t) {
            //解析失败就当作"认不出来"，保持原色，不影响页面
        }
    }

    /** 复合图标里的粉色箭头（{@code arrow_forward_pink}）：按 drawable 身份识别后改色 */
    private static void applyCompoundDrawable(TextView textView, Context context, int primary) {
        //先处理 app:drawableTint 声明（`app:drawableTint="@color/bili_pink"`）：接口在 API 23 起才有
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                ColorStateList tint = TextViewCompat.getCompoundDrawableTintList(textView);
                if (tint != null && !tint.isStateful() && tint.getColorForState(textView.getDrawableState(), 0) == DEFAULT_PRIMARY) {
                    TextViewCompat.setCompoundDrawableTintList(textView, ColorStateList.valueOf(primary));
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            Drawable[] drawables = TextViewCompat.getCompoundDrawablesRelative(textView);
            if (drawables == null) return;
            loadRefs(context);
            if (arrowState == null) return;

            boolean changed = false;
            for (int i = 0; i < drawables.length; i++) {
                Drawable d = drawables[i];
                if (d == null || d.getConstantState() == null) continue;
                if (!arrowState.equals(d.getConstantState())) continue;
                Drawable tinted = DrawableCompat.wrap(d.mutate());
                DrawableCompat.setTint(tinted, primary);
                drawables[i] = tinted;
                changed = true;
            }
            if (changed) {
                TextViewCompat.setCompoundDrawablesRelative(textView, drawables[0], drawables[1], drawables[2], drawables[3]);
            }
        } catch (Throwable ignored) {
            //图标没换色不影响文字，静默跳过
        }
    }

    /** 进度条（短视频页的粉色进度）：API 21 以下没有 tint 接口，保持原样 */
    private static void applyProgressTint(ProgressBar progressBar, int primary) {
        if (Build.VERSION.SDK_INT < 21) return;
        try {
            ColorStateList tint = progressBar.getProgressTintList();
            if (tint != null && !tint.isStateful() && tint.getColorForState(progressBar.getDrawableState(), 0) == DEFAULT_PRIMARY) {
                progressBar.setProgressTintList(ColorStateList.valueOf(primary));
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 开关的激活色。Material 的 {@code colorControlActivated} 是主题属性，运行时无法改，
     * 只能给每个开关单独上 tint（{@link SwitchCompat} 的 tint 接口在 appcompat 里是全 API 可用的）。
     *
     * <p>做法是"只换 RGB、保留原有 alpha 与关态/禁用态颜色"：从主题给出的 ColorStateList 里
     * 读出选中态/常态/禁用态三个值，选中态的 RGB 换成主题色、alpha 原样保留。这样不用猜
     * Material 的轨道透明度，也不会把关态的颜色改错。
     *
     * @param button  SwitchMaterial / SwitchCompat 实例
     * @param primary 主题强调色
     */
    public static void applySwitch(android.widget.CompoundButton button, int primary) {
        if (ThemeManager.isDefault()) return;   //默认主题不动，保持主题原有渲染
        if (!(button instanceof SwitchCompat)) {
            //CheckBox/RadioButton：勾选态走 buttonTint（接口与 SwitchCompat 的 thumb/track 不同）
            applyButtonTint(button, primary);
            return;
        }
        if (button instanceof com.RobinNotBad.BiliClient.ui.widget.SettingSwitch) {
            ((com.RobinNotBad.BiliClient.ui.widget.SettingSwitch) button).onThemeChanged();
            return;
        }
        SwitchCompat sw = (SwitchCompat) button;
        try {
            ColorStateList thumb = sw.getThumbTintList();
            if (thumb != null) {
                ColorStateList rebuilt = replaceCheckedColor(thumb, primary);
                if (rebuilt != null) sw.setThumbTintList(rebuilt);
            } else {
                //本项目的 switchStyle 继承 AppCompat 基础样式，部分设备/版本上拿不到 tint 列表，
                //此时用主题里的关态色 + 主题色自己拼一份，保证开关确实跟随
                sw.setThumbTintList(buildThumbFallback(sw.getContext(), primary));
            }
            ColorStateList track = sw.getTrackTintList();
            if (track != null) {
                ColorStateList rebuilt = replaceCheckedColor(track, primary);
                if (rebuilt != null) sw.setTrackTintList(rebuilt);
            } else {
                sw.setTrackTintList(buildTrackFallback(sw.getContext(), primary));
            }
        } catch (Throwable ignored) {
            //拿不到 tint 就维持主题默认色：颜色不完全跟随，但绝不崩
        }
    }

    /** 关态/选中态三档（启用+选中 / 启用 / 禁用），与 SwitchCompat 的判定顺序一致 */
    private static final int[][] SWITCH_STATES = {
            {android.R.attr.state_enabled, android.R.attr.state_checked},
            {android.R.attr.state_enabled},
            {-android.R.attr.state_enabled}
    };

    /**
     * CheckBox/RadioButton 的勾选色：buttonTint 三态重建。
     * 已有 tint 列表时只换选中态 RGB（alpha/常态/禁用态原样保留）；没有就按主题拼一份。
     *
     * <p>必须走 {@link CompoundButtonCompat}，不能用框架的 {@code get/setButtonTintList}：
     * 后者是 API 21 起的接口，Android 4.4 上会直接 {@code NoSuchMethodError}（旧实现干脆
     * {@code return}），于是 4.4 设备的勾选框一直停在上游默认粉、不跟自定义颜色
     * （2026-11-29 反馈）。AppCompat 的 backport 在 API 19 走 {@code TintableCompoundButton}
     * 或反射 {@code mButtonDrawable}，全版本可用。
     */
    private static void applyButtonTint(android.widget.CompoundButton button, int primary) {
        try {
            ColorStateList tint = CompoundButtonCompat.getButtonTintList(button);
            ColorStateList rebuilt;
            if (tint != null) {
                rebuilt = replaceCheckedColor(tint, primary);
            } else {
                int off = themeColor(button.getContext(), androidx.appcompat.R.attr.colorControlNormal, 0xFF8C8C8C);
                int disabled = (off & 0x00FFFFFF) | 0x55000000;
                rebuilt = new ColorStateList(SWITCH_STATES, new int[]{primary, off, disabled});
            }
            if (rebuilt != null) CompoundButtonCompat.setButtonTintList(button, rebuilt);
        } catch (Throwable ignored) {
            //tint 拿不到就保持原色：颜色不完全跟随，但绝不崩
        }
    }

    /** 滑块：选中态用主题色，关态取主题里的 colorSwitchThumbNormal，禁用态同色半透明 */
    private static ColorStateList buildThumbFallback(Context context, int primary) {
        int off = themeColor(context, androidx.appcompat.R.attr.colorSwitchThumbNormal, 0xFFFFFFFF);
        int disabled = (off & 0x00FFFFFF) | 0x80000000;
        return new ColorStateList(SWITCH_STATES, new int[]{primary, off, disabled});
    }

    /** 轨道：选中态用主题色约 40% alpha（Material 开关轨道的观感），关态取 colorControlNormal */
    private static ColorStateList buildTrackFallback(Context context, int primary) {
        int off = themeColor(context, androidx.appcompat.R.attr.colorControlNormal, 0x33FFFFFF);
        int on = (primary & 0x00FFFFFF) | 0x66000000;
        return new ColorStateList(SWITCH_STATES, new int[]{on, off, 0x00000000});
    }

    /** 读主题属性的颜色；取不到就用给定的兜底值 */
    private static int themeColor(Context context, int attr, int fallback) {
        android.content.res.TypedArray ta = null;
        try {
            ta = context.obtainStyledAttributes(new int[]{attr});
            return ta.getColor(0, fallback);
        } catch (Throwable t) {
            return fallback;
        } finally {
            if (ta != null) ta.recycle();
        }
    }

    /**
     * 把 ColorStateList 里"选中态"的 RGB 换成新色，alpha 与其他态保持原值。
     * 原始列表为空（主题没给 tint）时返回 null，交由调用方保持原样。
     *
     * <p>查询必须带全 {@code state_enabled}：{@link ColorStateList} 只校验列表项里写出的位，
     * 只查 {@code {state_checked}} 会命中 {@code {-state_enabled}} 那一项，把禁用色的 alpha
     * 带到选中态上。本方法返回的新列表正是三态结构，若同一控件被二次着色（例如页面自己又补了
     * 一次 tint），旧写法会让滑块在一个来回里掉到 50% 透明，同一页出现两种观感
     * （2026-12-05 界面设置页反馈）。改成显式三态查询后重复调用结果不变。
     */
    private static ColorStateList replaceCheckedColor(ColorStateList source, int newRgb) {
        if (source == null) return null;
        int checkedColor = source.getColorForState(
                new int[]{android.R.attr.state_enabled, android.R.attr.state_checked}, 0);
        if (checkedColor == 0) {
            //兼容只有 {state_checked} 一项的极简列表（部分设备/版本的 Material 开关）
            checkedColor = source.getColorForState(new int[]{android.R.attr.state_checked}, 0);
        }
        if (checkedColor == 0) return null;
        int normalColor = source.getColorForState(new int[]{android.R.attr.state_enabled}, checkedColor);
        int disabledColor = source.getColorForState(new int[]{-android.R.attr.state_enabled}, normalColor);

        int newChecked = (checkedColor & 0xFF000000) | (newRgb & 0x00FFFFFF);
        int[][] states = {
                {android.R.attr.state_enabled, android.R.attr.state_checked},
                {android.R.attr.state_enabled},
                {-android.R.attr.state_enabled}
        };
        int[] colors = {newChecked, normalColor, disabledColor};
        return new ColorStateList(states, colors);
    }
}

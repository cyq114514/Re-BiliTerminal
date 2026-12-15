package com.RobinNotBad.BiliClient.ui.theme;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;

import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.SwitchCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.BiliCardView;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

/**
 * 卡片 / 胶囊按钮的全局背景透明度。
 *
 * <p>只改背景（MaterialCardView 的卡片底、MaterialButton 的 backgroundTint、
 * 以及排序/筛选/播放器胶囊的 drawable alpha），<b>不改文字和图标</b>——
 * 直接 View.setAlpha 会把整块内容一起变淡，标题和图标也跟着糊，不能用。
 *
 * <p>口径：0 = 当前效果，100 = 完全透明；默认 0，未开过这个设置的用户
 * 一次树遍历都不做（{@link #everApplied} 快路径）。
 *
 * <p>应用点：
 * <ul>
 *   <li>BaseActivity 内容 inflate 后 / onStart 返回页面时；</li>
 *   <li>RecyclerView 子项 attach 时（{@link #installOnLists(View)}）；</li>
 *   <li>AdaptiveDialog / ShareToMsgDialog 创建后。</li>
 * </ul>
 */
public final class UiAlpha {

    /** 排序/筛选/播放器胶囊等“胶囊底”的资源白名单；MaterialCardView 不需要列进来 */
    private static final int[] PILL_RES = {
            R.drawable.sel_filter_chip,
            R.drawable.sel_refresh_chip,
            R.drawable.player_side_pill_bg,
            R.drawable.player_pill_bg,
            R.drawable.player_accent_chip_bg,
            R.drawable.player_circle_bg,
            R.drawable.player_chrome_bg,
            R.drawable.player_panel_bg,
            R.drawable.bg_share_more,
            R.drawable.background_card_soft,
            R.drawable.background_edittext_setting,
            R.drawable.bg_episode_card,
            R.drawable.background_card_gradient_border,
            R.drawable.background_searchhistory,
            R.drawable.background_privatemsg_aux,
            R.drawable.background_menu_button,
    };

    private static Drawable.ConstantState[] pillStates;
    /** 一旦有人用过非默认外观，之后每次 apply 都要走树：否则别的页面还停留在旧设置 */
    private static boolean everApplied;
    /** 默认卡片圆角，与 {@code @dimen/card_round_new}(10dp) 一致 */
    private static final int DEFAULT_RADIUS_DP = 10;

    private UiAlpha() {
    }

    /**
     * 当前设置的卡片/胶囊透明度（0~100，已夹到合法范围）。
     *
     * <p>新组件（ReChip / ReSegmentedButton）不经过本类的树遍历（它们的底是 Java 现造的
     * Drawable，匹配不到资源 ConstantState），改为在取色时用 {@link #fade(int, int)} 直接折算。
     */
    public static int percent() {
        int percent = SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_PANEL_ALPHA, 0);
        if (percent < 0) percent = 0;
        if (percent > 100) percent = 100;
        return percent;
    }

    public static void apply(View root) {
        if (root == null) return;
        int percent = percent();
        if (isVisualDefault() && !everApplied) return;
        if (!isVisualDefault()) everApplied = true;
        applyTree(root, percent);
    }

    /**
     * 适配器在 bind 期重设卡片底色后调用：丢弃上一轮缓存，按当前底色重新套用全局外观。
     *
     * <p>{@link #applyTo} 把第一次见到的卡片底色缓存在 tag 里，幂等 key 只包含设置组合、
     * 不包含底色。同一个 holder 从「自己 / 对方」或「选中 / 未选中」切换底色时，key 不变，
     * 缓存仍是旧底色：轻则继续用旧颜色，重则跳过整次 apply，留下未折算透明度的原始底色。
     * 私信首屏部分气泡颜色/透明度不一致、滑动复用 holder 后才恢复，就是这个原因。
     *
     * <p>只对单个卡片视图做一次重算，调用方负责在有底色变化的 bind 末尾调用；
     * 默认外观下 {@link #apply} 会走快路径，几乎没有开销。
     */
    public static void refreshCard(View card) {
        if (card == null) return;
        card.setTag(R.id.ui_alpha_applied, null);
        card.setTag(R.id.ui_alpha_base_color, null);
        card.setTag(R.id.ui_alpha_base_stroke, null);
        card.setTag(R.id.ui_alpha_base_radius, null);
        card.setTag(R.id.ui_alpha_base_tint, null);
        card.setTag(R.id.ui_alpha_base_alpha, null);
        apply(card);
    }

    /** 给树里所有 RecyclerView 装“子项 attach 即应用”的监听（幂等）。 */
    public static void installOnLists(View root) {
        int percent = percent();
        if (isVisualDefault() && !everApplied) return;
        if (root instanceof RecyclerView) {
            final RecyclerView list = (RecyclerView) root;
            if (list.getTag(R.id.ui_alpha_list_installed) == null) {
                list.setTag(R.id.ui_alpha_list_installed, Boolean.TRUE);
                list.addOnChildAttachStateChangeListener(
                        new RecyclerView.OnChildAttachStateChangeListener() {
                            @Override
                            public void onChildViewAttachedToWindow(View view) {
                                apply(view);
                            }

                            @Override
                            public void onChildViewDetachedFromWindow(View view) {
                            }
                        });
            }
            for (int i = 0; i < list.getChildCount(); i++) apply(list.getChildAt(i));
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) installOnLists(group.getChildAt(i));
        }
    }

    private static void applyTree(View view, int percent) {
        applyTo(view, percent);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyTree(group.getChildAt(i), percent);
            }
        }
    }

    private static void applyTo(View view, int percent) {
        boolean isCard = view instanceof MaterialCardView;
        boolean isButton = view instanceof MaterialButton;
        if (!isCard && !isButton && !isPillBackground(view)) return;

        Long applied = (Long) view.getTag(R.id.ui_alpha_applied);
        int radiusDp = cardRadiusDp();
        int strokePercent = strokePercent();
        // 聊天消息通过发送方向表达语义，气泡底色由聊天主题提供。
        int cardColor = view.getId() == R.id.msg_type_text_card ? 0 : cardColor();
        boolean glass = glassEnabled();

        if (percent == 0 && strokePercent == 100 && radiusDp == DEFAULT_RADIUS_DP
                && cardColor == 0 && !glass) {
            if (applied != null) restore(view);
            return;
        }

        // 缓存包含完整卡片颜色；从一种自定义颜色换到另一种也必须重新计算。
        long key = ((long) percent << 56) | ((long) strokePercent << 48) | ((long) radiusDp << 40)
                | (glass ? 1L << 32 : 0) | (cardColor & 0xFFFFFFFFL);
        if (applied != null && applied == key) return;

        if (isCard) {
            MaterialCardView card = (MaterialCardView) view;
            ColorStateList base = (ColorStateList) view.getTag(R.id.ui_alpha_base_color);
            if (base == null) {
                base = card.getCardBackgroundColor();
                view.setTag(R.id.ui_alpha_base_color, base);
            }
            card.setCardBackgroundColor(cardFill(base.getDefaultColor(), cardColor, glass, percent));

            Integer stroke = (Integer) view.getTag(R.id.ui_alpha_base_stroke);
            if (stroke == null) {
                stroke = card.getStrokeColor();
                view.setTag(R.id.ui_alpha_base_stroke, stroke);
            }
            int strokeColor = scaleAlpha(stroke, strokePercent);
            if (glass) strokeColor = blendGlassStroke(strokeColor);
            card.setStrokeColor(fade(strokeColor, percent));

            //圆角只作用于 MaterialCardView；BiliCardView 的高亮动画自己改 radius，跳过以免互相覆盖
            if (!(view instanceof BiliCardView)) {
                //getRadius() 返回 float（px），tag 也用 Float，恢复时才能原样还回去
                Float baseRadius = (Float) view.getTag(R.id.ui_alpha_base_radius);
                if (baseRadius == null) {
                    baseRadius = card.getRadius();
                    view.setTag(R.id.ui_alpha_base_radius, baseRadius);
                }
                card.setRadius(dp(view, radiusDp));
            }
        } else if (isButton) {
            MaterialButton button = (MaterialButton) view;
            ColorStateList base = (ColorStateList) view.getTag(R.id.ui_alpha_base_tint);
            if (base == null) {
                base = button.getBackgroundTintList();
                view.setTag(R.id.ui_alpha_base_tint, base);
            }
            if (base != null) {
                button.setBackgroundTintList(fadeTint(base, percent));
            } else {
                fadeBackground(view, percent);
            }
        } else {
            fadeBackground(view, percent);
        }

        view.setTag(R.id.ui_alpha_applied, key);
    }

    /**
     * 卡片圆角（dp，0-24，默认 10 = {@code @dimen/card_round_new}）。
     *
     * <p>只作用于 MaterialCardView：XML drawable 的 {@code <corners>} 在绘制期就定死了，
     * 运行时覆盖不到，所以按钮底、输入框框、弹窗背景等资源型圆角不跟随本设置。
     */
    private static int cardRadiusDp() {
        int dp = SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_CARD_RADIUS, DEFAULT_RADIUS_DP);
        if (dp < 0) dp = 0;
        if (dp > 24) dp = 24;
        return dp;
    }

    /** 描边明显度：100 = 当前效果，越小越淡 */
    private static int strokePercent() {
        int percent = SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_CARD_STROKE, 100);
        if (percent < 0) percent = 0;
        if (percent > 100) percent = 100;
        return percent;
    }

    /** 与 MaterialCardView 同口径，供配色预览估算。 */
    static int effectiveCardFill(int baseColor) {
        return cardFill(baseColor, cardColor(), glassEnabled(), percent());
    }

    static int cardFill(int baseColor, int overrideColor, boolean glass, int percent) {
        int target = baseColor;
        if (overrideColor != 0) {
            // 不透明自定义色沿用原卡片透明度；显式 ARGB 自定义透明度按其原值。
            int alpha = overrideColor >>> 24;
            target = (alpha == 0xFF ? (baseColor & 0xFF000000) : (alpha << 24))
                    | (overrideColor & 0x00FFFFFF);
        }
        if (glass) {
            target = (Math.round((target >>> 24) * 0.80f) << 24)
                    | (lift((target >>> 16) & 0xFF, 8) << 16)
                    | (lift((target >>> 8) & 0xFF, 8) << 8)
                    | lift(target & 0xFF, 8);
        }
        return (Math.round((target >>> 24) * (100 - percent) / 100f) << 24)
                | (target & 0x00FFFFFF);
    }

    /** 卡片底色（ARGB），0 = 跟随默认 */
    private static int cardColor() {
        try {
            return SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_CARD_COLOR, 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 液态玻璃开关：降级实现（更透的底 + 高光描边），默认关闭 */
    private static boolean glassEnabled() {
        try {
            return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.UI_LIQUID_GLASS, false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 液态玻璃的高光描边：向白提亮 45%，alpha 至少 24% */
    private static int blendGlassStroke(int color) {
        int alpha = Math.max(Color.alpha(color), 0x3D);
        return Color.argb(alpha, lift(Color.red(color), 45), lift(Color.green(color), 45),
                lift(Color.blue(color), 45));
    }

    /** 单通道向白色插值 */
    private static int lift(int channel, int ratioPercent) {
        return Math.round(channel + (255 - channel) * ratioPercent / 100f);
    }

    /** 四项设置 + 玻璃开关是否全为默认：全默认且从未开过时整棵树都不遍历（沿用旧快路径） */
    private static boolean isVisualDefault() {
        return percent() == 0 && strokePercent() == 100
                && cardRadiusDp() == DEFAULT_RADIUS_DP && cardColor() == 0 && !glassEnabled();
    }

    private static int scaleAlpha(int color, int percent) {
        if (percent >= 100) return color;
        int alpha = Math.round(Color.alpha(color) * Math.max(0, percent) / 100f);
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int dp(View view, int dp) {
        return Math.round(dp * view.getResources().getDisplayMetrics().density);
    }

    private static void restore(View view) {
        if (view instanceof MaterialCardView) {
            MaterialCardView card = (MaterialCardView) view;
            Object base = view.getTag(R.id.ui_alpha_base_color);
            if (base instanceof ColorStateList) card.setCardBackgroundColor((ColorStateList) base);
            Object stroke = view.getTag(R.id.ui_alpha_base_stroke);
            if (stroke instanceof Integer) card.setStrokeColor((Integer) stroke);
            Object radius = view.getTag(R.id.ui_alpha_base_radius);
            if (radius instanceof Float) card.setRadius((Float) radius);
        } else if (view instanceof MaterialButton) {
            Object tint = view.getTag(R.id.ui_alpha_base_tint);
            if (tint instanceof ColorStateList) {
                ((MaterialButton) view).setBackgroundTintList((ColorStateList) tint);
            }
        }
        Object alpha = view.getTag(R.id.ui_alpha_base_alpha);
        if (alpha instanceof Integer && view.getBackground() != null) {
            view.getBackground().mutate().setAlpha((Integer) alpha);
        }
        view.setTag(R.id.ui_alpha_applied, null);
    }

    private static boolean isPillBackground(View view) {
        Drawable bg = view.getBackground();
        if (bg == null) return false;
        // A styled switch can receive a separately inflated or mutated drawable state.
        // In this theme a gradient-backed SwitchCompat is a shared settings card;
        // switches with explicit transparent backgrounds must stay untouched.
        if (bg instanceof GradientDrawable
                && (view instanceof SwitchCompat || view.getId() == R.id.ui_scale_input)) return true;
        Drawable.ConstantState state = bg.getConstantState();
        if (state == null) return false;
        if (pillStates == null) initPillStates(view.getContext());
        if (pillStates == null) return false;
        for (Drawable.ConstantState candidate : pillStates) {
            if (candidate != null && candidate == state) return true;
        }
        return false;
    }

    private static synchronized void initPillStates(Context context) {
        if (pillStates != null) return;
        Drawable.ConstantState[] states = new Drawable.ConstantState[PILL_RES.length];
        for (int i = 0; i < PILL_RES.length; i++) {
            Drawable d = AppCompatResources.getDrawable(context, PILL_RES[i]);
            if (d != null) states[i] = d.getConstantState();
        }
        pillStates = states;
    }

    private static void fadeBackground(View view, int percent) {
        Drawable bg = view.getBackground();
        if (bg == null) return;
        Integer baseAlpha = (Integer) view.getTag(R.id.ui_alpha_base_alpha);
        if (baseAlpha == null) {
            baseAlpha = bg.getAlpha();
            view.setTag(R.id.ui_alpha_base_alpha, baseAlpha);
        }
        bg.mutate().setAlpha(Math.round(baseAlpha * (100 - percent) / 100f));
    }

    /**
     * 按透明度百分比折算一个颜色（只改 alpha）。
     *
     * <p>公开给新组件复用：它们的背景是 Java 现造的 Drawable，走不到本类的资源白名单。
     */
    public static int fade(int color, int percent) {
        int alpha = Math.round(Color.alpha(color) * (100 - percent) / 100f);
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static ColorStateList fadeTint(ColorStateList base, int percent) {
        int fallback = base.getDefaultColor();
        int disabled = base.getColorForState(new int[]{-android.R.attr.state_enabled}, fallback);
        int pressed = base.getColorForState(new int[]{android.R.attr.state_pressed}, fallback);
        int[][] states = {
                new int[]{-android.R.attr.state_enabled},
                new int[]{android.R.attr.state_pressed},
                new int[0],
        };
        int[] colors = {
                fade(disabled, percent),
                fade(pressed, percent),
                fade(fallback, percent),
        };
        return new ColorStateList(states, colors);
    }
}
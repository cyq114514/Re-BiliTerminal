package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 圆屏播放器（音乐播放 / 听音频）共用交互辅助：
 * 表冠/按钮调系统媒体音量、音量弹窗、圆屏轻提示浮层。
 */
public final class RoundPlayerUi {

    /** 圆屏播放页滑动结果：退出当前播放页（返回上一页） */
    public static final int PAGE_EXIT = -1;
    /** 保留标准表冠在 100% 灵敏度下的原档位，不使用滚动像素系数。 */
    public static final float VOLUME_AXIS_PER_STEP = RoundSystemVolume.CROWN_AXIS_PER_STEP;

    public enum CrownTarget {
        LIST(45L), VOLUME(120L);

        private final long mouseStepIntervalMs;

        CrownTarget(long mouseStepIntervalMs) {
            this.mouseStepIntervalMs = mouseStepIntervalMs;
        }
    }

    /** 仅对已识别为表冠的鼠标式上报限制爆发速度。 */
    public static final class CrownSteps {
        private final float[] remainder = new float[1];
        private long lastMouseStep = -1L;

        public void reset() {
            remainder[0] = 0f;
            lastMouseStep = -1L;
        }

        int take(float axis, float sensitivity, boolean mouseStyle, long eventTimeMs,
                 CrownTarget target) {
            if (Float.isNaN(axis) || Float.isInfinite(axis)) return 0;
            float delta = axis * sensitivity;
            if (mouseStyle) delta = Math.max(-1f, Math.min(1f, delta));
            int steps = RotaryScrollHelper.takeSteps(remainder, delta, 1f);
            if (!mouseStyle || steps == 0) return steps;
            // 丢掉爆发中的额外整步，不积攒到下一次旋转再跳档。
            if (lastMouseStep >= 0L && eventTimeMs - lastMouseStep < target.mouseStepIntervalMs) {
                return 0;
            }
            lastMouseStep = eventTimeMs;
            return steps;
        }
    }

    /** 歌词页手指滑动：每滚过 24dp 推进/回退一行，不足一行的位移留到下一次事件 */
    public static final float LYRIC_SWIPE_STEP_DP = 24f;

    /** 圆屏播放页封面旋转一圈的时长：匀速慢转，暂停/恢复保留当前角度 */
    public static final long COVER_SPIN_MS = 12000L;

    /**
     * 取多行拼接文本里第 {@code lineIndex} 个逻辑行（以 '\n' 分隔）的字符区间，
     * 返回 {start, end}（end 不含换行）；越界时钳到首行/末行，空文本返回 {0, 0}。
     * 歌词页用它把聚焦行在 Layout 中的视觉中心对齐到屏幕中心。
     */
    public static int[] logicalLineRange(CharSequence text, int lineIndex) {
        if (text == null || text.length() == 0) return new int[]{0, 0};
        int len = text.length();
        int wanted = Math.max(0, lineIndex);
        int start = 0;
        int current = 0;
        for (int i = 0; i < len && current < wanted; i++) {
            if (text.charAt(i) == '\n') {
                current++;
                start = i + 1;
            }
        }
        int end = start;
        while (end < len && text.charAt(end) != '\n') end++;
        if (start >= len) return new int[]{len, len};
        return new int[]{start, Math.max(start + 1, end)};
    }

    /** 长按「更多」按钮进入排序设置的按住时长。 */
    public static final long MORE_SORT_HOLD_MS = 5000L;

    /**
     * 圆屏歌词页手指竖直滑动的行数累积器（纯逻辑，便于单测）。
     *
     * <p>与表冠共用 {@code scrollRoundLyrics} 的语义：上滑为正 = 看后续歌词，
     * 下滑为负 = 回看前面的歌词；保留不足一行的余量，慢滑也不会丢步。
     */
    public static final class LyricSwipe {
        private float remainder = 0f;

        public void reset() {
            remainder = 0f;
        }

        /** 返回本次应滚动的行数（可能为 0） */
        public int take(float dy, float density) {
            float step = LYRIC_SWIPE_STEP_DP * (density > 0 ? density : 1f);
            if (Float.isNaN(dy) || Float.isInfinite(dy) || step <= 0) return 0;
            remainder += dy;
            int steps = (int) (remainder / step);
            remainder -= steps * step;
            return steps;
        }

        public float remainder() {
            return remainder;
        }
    }

    /** 毫秒转 mm:ss，与播放器进度时间显示保持一致。 */
    public static String formatTime(int ms) {
        int totalSec = Math.max(ms, 0) / 1000;
        return String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60);
    }

    /**
     * 圆屏拖动进度条时的轻提示文案：有总时长显示「当前 / 总时长」，未知总时长只显示当前时间。
     */
    public static String seekHintText(int progressMs, int durationMs) {
        String current = formatTime(progressMs);
        return durationMs > 0 ? current + " / " + formatTime(durationMs) : current;
    }

    private RoundPlayerUi() {
    }

    /**
     * The page tabs stay outside the play column. On undersized round layouts the fixed title,
     * seek row and 40dp tab reservation can leave the media row or volume buttons entirely
     * clipped. Only then make the original rows touch-scrollable; ordinary layouts are untouched.
     * No generic-motion listener: the Activity still gives the play-page crown to system volume.
     */
    public static void keepTinyAudioControlsReachable(View play, View volume, View cover) {
        if (!(play instanceof LinearLayout) || volume == null || cover == null
                || !(volume.getParent() instanceof LinearLayout) || !(cover.getParent() instanceof View)) return;
        LinearLayout page = (LinearLayout) play, row = (LinearLayout) volume.getParent();
        View transport = (View) cover.getParent();
        if (row.getParent() != page || transport.getParent() != page || row.getChildCount() < 1) return;
        page.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                if (!page.isShown() || page.getWidth() <= 0 || page.getHeight() <= 0) return;
                page.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                float density = page.getResources().getDisplayMetrics().density;
                boolean tight = page.getHeight() < 200f * density;
                boolean clipped = row.getBottom() > page.getHeight() - page.getPaddingBottom()
                        || volume.getLeft() < 0 || row.getChildAt(row.getChildCount()-1).getRight() > row.getWidth()
                        || transport.getHeight() < Math.round(40f * density);
                if (!tight || !clipped) return;
                page.post(() -> {
                    if (row.getParent() != page || transport.getParent() != page) return;
                    LinearLayout body = new LinearLayout(page.getContext());
                    body.setOrientation(LinearLayout.VERTICAL);
                    body.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                    body.setPadding(0, page.getPaddingTop(), 0, Math.round(4f * density));
                    page.setPadding(page.getPaddingLeft(), 0, page.getPaddingRight(), page.getPaddingBottom());
                    LinearLayout.LayoutParams band = (LinearLayout.LayoutParams) transport.getLayoutParams();
                    band.weight = 0f;
                    band.height = Math.max(Math.round(44f * density), cover.getLayoutParams().height);
                    transport.setLayoutParams(band);
                    int width = page.getWidth() - page.getPaddingLeft() - page.getPaddingRight();
                    // Fixed 28dp side margins with 44dp keys otherwise leave "next" over
                    // the play button centre at 240px/1.8x. Keep all three hit boxes disjoint.
                    int slot = Math.min(Math.round(width * .80f / 3), Math.round(44f * density));
                    int inset = Math.max(0, (width - 3 * slot) / 2);
                    fitTransportKey(transport.findViewById(R.id.btnPrev), slot, inset, false);
                    fitTransportKey(transport.findViewById(R.id.btnNext), slot, inset, true);
                    View playButton = transport.findViewById(R.id.btnPlay);
                    if (playButton != null) {
                        ViewGroup.LayoutParams center = playButton.getLayoutParams();
                        center.width = Math.min(center.width, slot);
                        playButton.setLayoutParams(center);
                    }
                    LinearLayout.LayoutParams buttons = (LinearLayout.LayoutParams) row.getLayoutParams();
                    // Keep the three icon centers within the central chord, not at x<0.
                    buttons.width = Math.min(Math.round(width * .80f), row.getChildCount() * Math.round(44f * density));
                    row.setLayoutParams(buttons);
                    for (int i=0; i<row.getChildCount(); i++) {
                        View button = row.getChildAt(i);
                        LinearLayout.LayoutParams cell = (LinearLayout.LayoutParams) button.getLayoutParams();
                        cell.width = 0; cell.weight = 1f;
                        cell.setMarginStart(0); cell.setMarginEnd(0); cell.leftMargin = cell.rightMargin = 0;
                        button.setLayoutParams(cell);
                    }
                    while (page.getChildCount() != 0) {
                        View child = page.getChildAt(0);
                        page.removeViewAt(0); body.addView(child);
                    }
                    ScrollView scroll = new ScrollView(page.getContext());
                    scroll.setFillViewport(true);
                    scroll.addView(body);
                    page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
                });
            }
        });
    }

    private static void fitTransportKey(View key, int width, int inset, boolean end) {
        if (key == null || !(key.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) key.getLayoutParams();
        lp.width = width;
        lp.setMarginStart(end ? 0 : inset);
        lp.setMarginEnd(end ? inset : 0);
        key.setLayoutParams(lp);
    }

    /**
     * 圆屏播放器横滑翻页（纯函数，便于单测）。页面：0 播放页 / 1 歌词页 / 2 更多页。
     *
     * <p>用户反馈很多品牌全智能手表没有全面屏返回手势，所以统一约定：
     * <ul>
     *   <li>播放页：左滑 → 歌词页；<b>右滑（从左往右）→ 退出播放页</b>；</li>
     *   <li>歌词页：右滑 → 回播放页；左滑不响应（避免误切）；</li>
     *   <li>更多页：右滑 → 回播放页；左滑不响应。</li>
     * </ul>
     *
     * @param currentPage      当前页（0/1/2）
     * @param leftToRightSwipe true = 手指从左往右滑
     * @return 目标页；{@link #PAGE_EXIT} 表示调用方应 finish 返回上一页
     */
    public static int swipePage(int currentPage, boolean leftToRightSwipe) {
        if (currentPage == 2) return leftToRightSwipe ? 0 : 2;
        if (currentPage == 1) return leftToRightSwipe ? 0 : 1;
        return leftToRightSwipe ? PAGE_EXIT : 1;
    }

    // ---------------------------------------------------------------- 圆屏播放页动效 / 主题

    private static final AtomicInteger PAGE_ANIM_TOKEN = new AtomicInteger();

    /** 给视图盖上本次动画代际，旧动画的结束回调据此不再改动已切走的页面 */
    private static int stampPageAnim(View view) {
        int token = PAGE_ANIM_TOKEN.incrementAndGet();
        if (view != null) view.setTag(R.id.tag_round_page_anim, token);
        return token;
    }

    private static boolean isCurrentPageAnim(View view, int token) {
        if (view == null) return false;
        Object tag = view.getTag(R.id.tag_round_page_anim);
        return tag instanceof Integer && (Integer) tag == token;
    }

    private static void resetPageVisual(View view) {
        if (view == null) return;
        view.animate().cancel();
        view.setAlpha(1f);
        view.setTranslationX(0f);
        view.setTranslationY(0f);
        view.setScaleX(1f);
        view.setScaleY(1f);
    }

    /** Logical ownership is immediate even when outgoing visuals remain on screen. */
    public static void setPageActionOwner(View page, boolean active) {
        if (page == null) return;
        if (!active) page.cancelPendingInputEvents();
        page.setImportantForAccessibility(active ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    /** 两页之间的横向滑动切换（共享轴）：新页滑入、旧页滑出，结束后旧页才隐藏 */
    public static void switchPager(View incoming, View outgoing, int direction) {
        if (incoming == null) return;
        stampPageAnim(incoming);
        resetPageVisual(incoming);
        incoming.setVisibility(View.VISIBLE);
        boolean hasOutgoing = outgoing != null && outgoing != incoming
                && outgoing.getVisibility() == View.VISIBLE;
        int duration = DesignTokens.duration(190);
        if (duration <= 0) {
            resetPageVisual(incoming);
            if (hasOutgoing) {
                resetPageVisual(outgoing);
                outgoing.setVisibility(View.GONE);
            }
            return;
        }
        float density = incoming.getResources().getDisplayMetrics().density;
        float shift = 20f * density;
        incoming.setAlpha(0f);
        incoming.setTranslationX(direction == 0 ? 0f : direction * shift);
        incoming.animate().alpha(1f).translationX(0f).setDuration(duration)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (hasOutgoing) {
            int outgoingToken = stampPageAnim(outgoing);
            outgoing.animate().cancel();
            float outShift = direction == 0 ? 0f : -direction * shift;
            outgoing.animate().alpha(0f).translationX(outShift).setDuration(duration)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        if (isCurrentPageAnim(outgoing, outgoingToken)) {
                            resetPageVisual(outgoing);
                            outgoing.setVisibility(View.GONE);
                        }
                    }).start();
        }
    }

    /** 打开「更多」这类覆盖页：覆盖页自下而上滑入，底层页同时轻微缩小淡出 */
    public static void showOverlayPage(View overlay, View base) {
        if (overlay == null) return;
        stampPageAnim(overlay);
        resetPageVisual(overlay);
        overlay.setVisibility(View.VISIBLE);
        int duration = DesignTokens.duration(200);
        if (duration <= 0) {
            resetPageVisual(overlay);
            if (base != null && base != overlay) {
                resetPageVisual(base);
                base.setVisibility(View.GONE);
            }
            return;
        }
        float density = overlay.getResources().getDisplayMetrics().density;
        overlay.setAlpha(0f);
        overlay.setTranslationY(22f * density);
        overlay.animate().alpha(1f).translationY(0f).setDuration(duration)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (base != null && base != overlay && base.getVisibility() == View.VISIBLE) {
            int baseToken = stampPageAnim(base);
            base.animate().cancel();
            base.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f).setDuration(duration)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        if (isCurrentPageAnim(base, baseToken)) {
                            resetPageVisual(base);
                            base.setVisibility(View.GONE);
                        }
                    }).start();
        }
    }

    /** 关闭覆盖页并回到普通页：覆盖页下滑淡出，目标页同时淡入 */
    public static void hideOverlayPage(View overlay, View base) {
        int duration = DesignTokens.duration(180);
        if (base != null) {
            stampPageAnim(base);
            resetPageVisual(base);
            base.setVisibility(View.VISIBLE);
            if (duration <= 0) {
                resetPageVisual(base);
            } else {
                base.setAlpha(0f);
                base.setScaleX(0.97f);
                base.setScaleY(0.97f);
                base.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(duration)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
        }
        if (overlay == null) return;
        if (duration <= 0) {
            resetPageVisual(overlay);
            overlay.setVisibility(View.GONE);
            return;
        }
        float density = overlay.getResources().getDisplayMetrics().density;
        int overlayToken = stampPageAnim(overlay);
        overlay.animate().cancel();
        overlay.animate().alpha(0f).translationY(14f * density).setDuration(duration)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    if (isCurrentPageAnim(overlay, overlayToken)) {
                        resetPageVisual(overlay);
                        overlay.setVisibility(View.GONE);
                    }
                }).start();
    }

    /** 底部两页指示器：选中页全亮放大，未选中页压暗缩小 */
    public static void animateTabSelection(View selected, View unselected) {
        int duration = DesignTokens.duration(170);
        if (selected instanceof ImageView) {
            ((ImageView) selected).setColorFilter(ThemeManager.getPrimary());
        }
        if (unselected instanceof ImageView) {
            ((ImageView) unselected).setColorFilter(ThemeManager.getOnSurfaceVariant());
        }
        styleTab(selected, true, duration);
        styleTab(unselected, false, duration);
    }

    private static void styleTab(View view, boolean selected, int duration) {
        if (view == null) return;
        view.animate().cancel();
        float alpha = selected ? 1f : 0.35f;
        float scale = selected ? 1f : 0.9f;
        if (duration <= 0) {
            view.setAlpha(alpha);
            view.setScaleX(scale);
            view.setScaleY(scale);
            return;
        }
        view.animate().alpha(alpha).scaleX(scale).scaleY(scale).setDuration(duration)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** 圆屏播放键：主题强调色实心圆 + 自适应前景图标 */
    public static void styleRoundPlayButton(ImageView button) {
        if (button == null) return;
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(ThemeManager.getPrimary());
        if (Build.VERSION.SDK_INT >= 21) {
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            int rippleColor = (0x33 << 24) | (ThemeManager.getOnPrimaryText() & 0x00FFFFFF);
            button.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(rippleColor), circle, mask));
        } else {
            button.setBackground(circle);
        }
        button.setColorFilter(ThemeManager.getOnPrimaryText());
    }

    /** 圆屏进度条：已播段与滑块跟随主题强调色（API 21+） */
    public static void styleRoundSeekBar(SeekBar seekBar) {
        if (seekBar == null || Build.VERSION.SDK_INT < 21) return;
        ColorStateList accent = ColorStateList.valueOf(ThemeManager.getPrimary());
        seekBar.setProgressTintList(accent);
        seekBar.setThumbTintList(accent);
    }

    /**
     * 歌词滚动/换行时按方向轻滑入：新内容从滚动方向一侧进入，避免整块歌词硬切。
     * 单次位移最多 3 行，密集歌词也不会晃得看不清。
     */
    public static void animateLyricShift(TextView view, int lineDelta) {
        animateLyricSwap(view, null, lineDelta);
    }

    /**
     * 双层歌词滑动：旧歌词向滚动反方向滑出淡出，新歌词从滚动方向滑入，
     * 两层交叉过渡，滚动一行时不会出现整块文字瞬间替换的硬切。
     * {@code outgoing} 允许为 null（首次显示或旧层不可用）。
     */
    public static void animateLyricSwap(TextView incoming, TextView outgoing, int lineDelta) {
        if (incoming == null) return;
        int duration = DesignTokens.duration(170);
        if (duration <= 0 || lineDelta == 0) {
            incoming.animate().cancel();
            incoming.setTranslationY(0f);
            incoming.setAlpha(1f);
            if (outgoing != null) {
                outgoing.animate().cancel();
                outgoing.setVisibility(View.GONE);
                outgoing.setTranslationY(0f);
                outgoing.setAlpha(1f);
            }
            return;
        }
        float density = incoming.getResources().getDisplayMetrics().density;
        int lines = Math.min(Math.abs(lineDelta), 3);
        float shift = Math.min(34f, 18f * lines) * density;
        int direction = lineDelta > 0 ? 1 : -1;
        incoming.animate().cancel();
        incoming.setTranslationY(direction * shift);
        incoming.setAlpha(0.35f);
        incoming.animate().translationY(0f).alpha(1f).setDuration(duration)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (outgoing != null) {
            int token = stampPageAnim(outgoing);
            outgoing.animate().cancel();
            outgoing.setTranslationY(0f);
            outgoing.setAlpha(1f);
            outgoing.animate().translationY(-direction * shift).alpha(0f).setDuration(duration)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        if (isCurrentPageAnim(outgoing, token)) {
                            outgoing.setVisibility(View.GONE);
                            outgoing.setTranslationY(0f);
                            outgoing.setAlpha(1f);
                        }
                    }).start();
        }
    }

    /**
     * 圆屏系统音量：在 0~1 比例上按"系统档位"步进并夹取（纯函数，便于单测）。
     * 播放器内部固定 100%，这里算的是系统媒体音量的档位，不是软件增益。
     */
    public static float nextGain(float current, int steps) {
        return RoundSystemVolume.nextPercent(Math.round(current * 100f), steps,
                RoundSystemVolume.DEFAULT_MAX_LEVEL) / 100f;
    }

    /** 接收已经识别为表冠的事件；正轴值增大音量或指向后续歌词、菜单项。 */
    public static int takeCrownSteps(CrownSteps state, MotionEvent event, CrownTarget target) {
        boolean mouseStyle = event.isFromSource(InputDevice.SOURCE_MOUSE)
                && !event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER);
        return state.take(RotaryScrollHelper.rotaryAxisValue(event),
                RotaryScrollHelper.userScrollMultiplier(), mouseStyle, event.getEventTime(), target);
    }

    public static boolean isPageSwipe(float dx, float dy, float density, boolean verticalClaimed) {
        return !verticalClaimed && Math.abs(dx) > 44f * density
                && Math.abs(dx) > Math.abs(dy) * 1.5f;
    }

    /** 圆屏音量浮层滑块圆心 X 坐标（纯函数，便于单测）：0% 在最左、100% 在最右，端点不被裁切。 */
    public static float volumeKnobX(int widthPx, int percent, float knobRadiusPx) {
        if (widthPx <= 0) return 0f;
        float r = Math.max(0f, Math.min(knobRadiusPx, widthPx / 2f));
        int p = RoundSystemVolume.clampPercent(percent);
        return r + (widthPx - 2f * r) * (p / 100f);
    }

    /** 圆屏音量弹窗：系统媒体音量滑条，一格表冠一档，拖动即生效 */
    public static void showVolumeDialog(Activity activity, float gain,
                                        RoundSystemVolume.OnGainChanged callback) {
        if (activity == null || activity.isFinishing()) return;
        RoundSystemVolume.show(activity, "音量", gain, callback);
    }

    /**
     * 系统媒体音量调档（dir: +1 增 / -1 减）。
     *
     * @return 调整后的百分比；取不到 AudioManager 或异常时返回 -1
     */
    public static int stepVolume(Context context, int dir) {
        if (dir == 0) return -1;
        return RoundSystemVolume.stepLevels(dir);
    }

    /** 音量弹窗：一条系统媒体音量滑条，拖动即生效 */
    public static void showVolumeDialog(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        RoundSystemVolume.show(activity);
    }

    /**
     * 给「更多」按钮挂「按住 {@link #MORE_SORT_HOLD_MS} 毫秒进入排序」：
     * 短按仍走 OnClickListener（打开更多页）；按住满 5 秒触发 onHold 且不再触发短按；
     * 手指移动超出触摸阈值视为滑动/取消，停止计时。
     */
    public static void attachLongHoldForSort(final View view, final Runnable onHold) {
        if (view == null || onHold == null) return;
        final int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        final float[] down = new float[2];
        final boolean[] fired = new boolean[1];
        final Runnable trigger = () -> {
            fired[0] = true;
            view.setPressed(false);
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            onHold.run();
        };
        view.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    fired[0] = false;
                    down[0] = ev.getRawX();
                    down[1] = ev.getRawY();
                    v.removeCallbacks(trigger);
                    v.postDelayed(trigger, MORE_SORT_HOLD_MS);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (!fired[0]
                            && (Math.abs(ev.getRawX() - down[0]) > slop
                            || Math.abs(ev.getRawY() - down[1]) > slop)) {
                        v.removeCallbacks(trigger);
                    }
                    return false;
                case MotionEvent.ACTION_UP:
                    v.removeCallbacks(trigger);
                    if (fired[0]) {
                        v.cancelLongPress();
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(trigger);
                    return false;
                default:
                    return false;
            }
        });
    }

    /**
     * 圆屏轻提示（crownHint）：显示约 1.2 秒后淡出。
     * 连续调用会重置计时，只保留最后一次的隐藏任务。
     */
    public static void showHint(final TextView hint, String text) {
        if (hint == null || text == null) return;
        try {
            Object old = hint.getTag();
            if (old instanceof Runnable) hint.removeCallbacks((Runnable) old);
            hint.animate().cancel();
            hint.setText(text);
            hint.setVisibility(View.VISIBLE);
            hint.setAlpha(1f);
            final Runnable[] holder = new Runnable[1];
            Runnable hide = () -> {
                if (hint.getTag() != holder[0]) return;
                hint.animate().alpha(0f).setDuration(220).withEndAction(() -> {
                    if (hint.getTag() == holder[0]) hint.setVisibility(View.GONE);
                }).start();
            };
            holder[0] = hide;
            hint.setTag(hide);
            hint.postDelayed(hide, 1200L);
        } catch (Throwable ignored) {
        }
    }
}

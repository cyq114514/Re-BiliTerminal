package com.RobinNotBad.BiliClient.activity.player;

import android.view.View;

/**
 * 控制栏收起时「底部文字贴底」的布局决策（纯计算，不依赖 Activity，便于 JVM 单测）。
 *
 * <p><b>为什么要贴底</b>：1.4.0 把顶/底栏改成悬浮卡片后，底栏收起用 INVISIBLE 保留高度
 * （GONE 会让时间/字幕/左列瞬间失去锚点、文字「飞」到别处），代价是底栏里的文字
 * 跟着停在卡片上沿——1.3.9 的用户没见过这个位置。1.4.2 因此补了一层平移：
 * {@code fadeControls} 里按实测布局算 delta，把文字各自 translationY 贴到屏幕底。
 *
 * <p><b>1.4.4 旧版布局开关踩的坑</b>：旧版（1.3.9 的 XML）没有 {@code bottom_text_bar}
 * 这一层容器，进度/在线人数是控制根的直接子 View。贴底逻辑若只认
 * {@code bottom_text_bar}，旧版下 delta 恒为 0，文字停在保高的卡片上沿——
 * 1.4.2 修掉的「文字卡在画面中间」在旧样式下原样复现。
 * 这里把「用哪个锚点」「算多少 delta」「要不要逐个平移子项」收成三个纯函数，
 * 两套布局共用同一份判断，避免再出现「一处补了回退、一处漏了」。
 */
public final class PlayerBottomTextPolicy {

    private PlayerBottomTextPolicy() {
    }

    /**
     * 贴底锚点：新版是文字条容器 {@code bottom_text_bar}（进度/人数都装在它里面）；
     * 旧版没有它，回退到进度文字自身——旧版里 {@code text_progress} 直接锚在
     * {@code bottom_control} 上，它的底边就是卡片上沿，与新版条容器的底边同义。
     *
     * <p>与 {@code clampSeekColumnHeight()} 的锚点回退口径一致，改动时两处一起看。
     */
    public static View stickAnchor(View textBar, View progress) {
        return textBar != null ? textBar : progress;
    }

    /** 旧版没有文字条容器，进度/在线人数必须各自平移；新版由容器带着走，不必重复平移子项。 */
    public static boolean movesItemsIndividually(View textBar) {
        return textBar == null;
    }

    /**
     * 贴底位移（px）：把锚点底边推到容器底上方 {@code bottomInsetPx} 处，只向下推。
     *
     * <p>两种情况返回 0（保持锚点原位）：
     * <ul>
     *   <li>尚未完成布局（容器高或锚点底边为 0），此时算出来的 delta 没有意义；</li>
     *   <li>锚点已在目标位置以下（差值为负），不能把文字往上拽。</li>
     * </ul>
     *
     * <p>方屏、直播和原有 Qookie HUD 使用这套矩形口径。
     */
    public static float stickDelta(int containerHeight, int anchorBottom, int bottomInsetPx) {
        if (containerHeight <= 0 || anchorBottom <= 0) return 0f;
        return Math.max(0f, containerHeight - anchorBottom - bottomInsetPx);
    }

    /**
     * Largest bottom coordinate that keeps both text slots inside the round mask.
     * Left and right are the outer edges of the slots, including any shadow allowance.
     * Unlike square, the text can have to rise above its shown position to be safe.
     */
    public static float roundStickDelta(int width, int height, int anchorBottom, int bottomInset,
                                         int left, int right, int edgeGuard) {
        if (width <= 0 || height <= 0 || anchorBottom <= 0) return 0f;
        double centerX = width / 2.0;
        double radius = Math.max(0, Math.min(width, height) / 2.0 - edgeGuard);
        double dx = Math.max(Math.abs(left - centerX), Math.abs(right - centerX));
        double safeBottom = height / 2.0 + Math.sqrt(Math.max(0, radius * radius - dx * dx));
        return (float) Math.min(height - bottomInset, Math.floor(safeBottom)) - anchorBottom;
    }
}

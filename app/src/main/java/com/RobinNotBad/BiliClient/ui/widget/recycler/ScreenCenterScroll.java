package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/**
 * 列表顶部 padding 统一管理：屏幕正中滚动 + 刷新按钮预留空间。
 *
 * <p>① 屏幕正中滚动：让「从屏幕正中间开始滚动，最下方内容也能滚到屏幕正中间」。
 * 旧版 FirstLastCenterScroll 按「列表可视区高度」算，但本项目 RecyclerView 位于顶栏
 * （pageName/timeText）之下、不占满全屏，列表可视区中心 ≠ 屏幕物理中心，会偏下。
 * 本实现按屏幕物理中心算：paddingTop = 屏幕中心 - 列表顶边 - 卡片高/2，
 * paddingBottom = 列表底边 - 屏幕中心 - 卡片高/2，配合 clipToPadding=false，
 * 首项与末项中心都能精确对齐屏幕正中的 y。受
 * {@link SharedPreferencesUtil#SCREEN_CENTER_SCROLL_ENABLE} 控制，默认开。
 *
 * <p>② 刷新按钮预留：随滚动刷新 chip 是叠在列表顶部（layout_gravity=top）的悬浮层，
 * 若列表顶部无 padding，chip 会压住第一张卡片。顶部 padding 恒预留 {@link #CHIP_RESERVE_DP}，
 * 让 chip 有自己的「座位」。该预留与屏幕正中所需 padding 取较大值（不累加）：
 * 屏幕正中开时预留被更大的正中 padding 覆盖，关时至少留 chip 空间，始终不重合。
 *
 * <p>幂等：效果前的原始 padding 存 {@code R.id.screen_center_original_padding}，
 * 重复调用从原始值重算，不累加。
 */
public final class ScreenCenterScroll {

    /** 刷新 chip 高度 30dp + marginTop 4dp + 余量 8dp，保证 chip 不压卡片。 */
    private static final int CHIP_RESERVE_DP = 42;

    private ScreenCenterScroll() {
    }

    /** 屏幕正中滚动开关是否打开：默认开。 */
    public static boolean enabled() {
        return SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, true);
    }

    /**
     * 顶部 padding = 屏幕中心 y - 列表顶边 y - 卡片高/2，最小 0。纯算术，供单测钉住。
     */
    public static int computeTopPadding(int screenCenterY, int listTopY, int cardHeight) {
        if (screenCenterY <= 0 || listTopY < 0) return 0;
        int card = Math.max(0, cardHeight);
        return Math.max(0, screenCenterY - listTopY - card / 2);
    }

    /**
     * 底部 padding = 列表底边 y - 屏幕中心 y - 卡片高/2，最小 0。纯算术，供单测钉住。
     */
    public static int computeBottomPadding(int listBottomY, int screenCenterY, int cardHeight) {
        if (listBottomY <= 0 || screenCenterY <= 0) return 0;
        int card = Math.max(0, cardHeight);
        return Math.max(0, listBottomY - screenCenterY - card / 2);
    }

    /** 顶部最终 padding = max(屏幕正中所需, chip 预留)，纯算术，供单测钉住。 */
    public static int combineTopPadding(int centerPadding, int chipReservePx) {
        return Math.max(Math.max(0, centerPadding), Math.max(0, chipReservePx));
    }

    /** 卡片高度未知时的估算值：视高 40%。 */
    public static int estimateCardHeight(int viewHeight) {
        if (viewHeight <= 0) return 0;
        return Math.round(viewHeight * 0.4f);
    }

    private static int chipReservePx(RecyclerView list) {
        float density = list.getResources().getDisplayMetrics().density;
        return Math.round(CHIP_RESERVE_DP * density);
    }

    /**
     * 应用统一顶部 padding。列表尚未布局完成时 post 一次，布局好后再算。
     * 注意：即使屏幕正中开关关闭，也要保留 chip 预留空间，否则 chip 压住第一张卡片。
     */
    public static void apply(final RecyclerView list) {
        if (list == null) return;
        if (list.getWidth() <= 0 || list.getHeight() <= 0) {
            list.post(() -> applyWhenLaidOut(list));
            return;
        }
        applyWhenLaidOut(list);
    }

    private static void applyWhenLaidOut(RecyclerView list) {
        int[] original = originalPadding(list);
        int reserve = chipReservePx(list);

        int centerTop = 0;
        int centerBottom = 0;
        if (enabled()) {
            int[] location = new int[2];
            list.getLocationOnScreen(location);
            int listTopY = location[1];
            int listBottomY = listTopY + list.getHeight();
            int screenCenterY = list.getResources().getDisplayMetrics().heightPixels / 2;

            int cardHeight = firstChildHeight(list);
            if (cardHeight <= 0) cardHeight = estimateCardHeight(list.getHeight());

            centerTop = computeTopPadding(screenCenterY, listTopY, cardHeight);
            centerBottom = computeBottomPadding(listBottomY, screenCenterY, cardHeight);
        }

        int padTop = combineTopPadding(centerTop, reserve);
        list.setClipToPadding(false);
        list.setPadding(original[0], original[1] + padTop, original[2], original[3] + centerBottom);
    }

    /** 估算卡片高度：取第一个子 View 的高度；列表为空返回 0（调用方用估算值）。 */
    private static int firstChildHeight(RecyclerView list) {
        View child = list.getChildAt(0);
        return child != null ? child.getHeight() : 0;
    }

    /** 还原到进入效果前的 padding，并恢复裁剪模式。 */
    public static void restore(RecyclerView list) {
        if (list == null) return;
        int[] original = (int[]) list.getTag(R.id.screen_center_original_padding);
        if (original == null) return;
        list.setClipToPadding(true);
        list.setPadding(original[0], original[1], original[2], original[3]);
        list.setTag(R.id.screen_center_original_padding, null);
    }

    /** 读取（必要时初始化）原始 padding。 */
    private static int[] originalPadding(RecyclerView list) {
        int[] original = (int[]) list.getTag(R.id.screen_center_original_padding);
        if (original == null) {
            original = new int[]{list.getPaddingLeft(), list.getPaddingTop(),
                    list.getPaddingRight(), list.getPaddingBottom()};
            list.setTag(R.id.screen_center_original_padding, original);
        }
        return original;
    }
}

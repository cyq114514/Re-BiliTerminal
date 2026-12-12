package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/**
 * 让列表「从屏幕正中间开始滚动，最下方内容也能滚到屏幕正中间」。
 *
 * <p>与旧版 FirstLastCenterScroll 的区别：旧版按「列表可视区高度」算 padding，
 * 但本项目的 RecyclerView 位于顶栏（pageName/timeText）之下、并不占满全屏，
 * 列表可视区中心 ≠ 屏幕物理中心，卡片会停在比屏幕正中略低的位置。
 * 本实现按屏幕物理中心计算：paddingTop = 屏幕中心 - 列表顶边 - 卡片高/2，
 * paddingBottom = 列表底边 - 屏幕中心 - 卡片高/2，配合 clipToPadding=false，
 * 首项与末项中心都能精确对齐到屏幕正中间的 y 坐标。
 *
 * <p>受 {@link SharedPreferencesUtil#SCREEN_CENTER_SCROLL_ENABLE} 开关控制，默认开。
 * 幂等：进入效果前的原始 padding 存在 {@code R.id.screen_center_original_padding}，
 * 重复调用从原始值重算，不累加；关闭时无条件还原。
 */
public final class ScreenCenterScroll {

    private ScreenCenterScroll() {
    }

    /** 开关是否打开：默认开。 */
    public static boolean enabled() {
        return SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, true);
    }

    /**
     * 顶部 padding = 屏幕中心 y - 列表顶边 y - 卡片高/2，最小 0。纯算术，供单测钉住。
     *
     * @param screenCenterY 屏幕物理中心的 y 坐标
     * @param listTopY      列表顶边在屏幕上的 y 坐标
     * @param cardHeight    卡片高度（&gt;0 用实测，&lt;=0 用估算）
     */
    public static int computeTopPadding(int screenCenterY, int listTopY, int cardHeight) {
        if (screenCenterY <= 0 || listTopY < 0) return 0;
        int card = Math.max(0, cardHeight);
        return Math.max(0, screenCenterY - listTopY - card / 2);
    }

    /**
     * 底部 padding = 列表底边 y - 屏幕中心 y - 卡片高/2，最小 0。纯算术，供单测钉住。
     *
     * @param listBottomY   列表底边在屏幕上的 y 坐标
     * @param screenCenterY 屏幕物理中心的 y 坐标
     * @param cardHeight    卡片高度（&gt;0 用实测，&lt;=0 用估算）
     */
    public static int computeBottomPadding(int listBottomY, int screenCenterY, int cardHeight) {
        if (listBottomY <= 0 || screenCenterY <= 0) return 0;
        int card = Math.max(0, cardHeight);
        return Math.max(0, listBottomY - screenCenterY - card / 2);
    }

    /** 卡片高度未知时的估算值：视高 40%（与旧版 FirstLastCenterScroll 同口径）。 */
    public static int estimateCardHeight(int viewHeight) {
        if (viewHeight <= 0) return 0;
        return Math.round(viewHeight * 0.4f);
    }

    /**
     * 应用效果。列表尚未布局完成时内部 post 一次，布局好后再算 padding。
     * 关闭时立即还原原始 padding（不依赖布局完成）。
     */
    public static void apply(final RecyclerView list) {
        if (list == null) return;
        if (!enabled()) {
            restore(list);
            return;
        }
        if (list.getWidth() <= 0 || list.getHeight() <= 0) {
            list.post(() -> applyWhenLaidOut(list));
            return;
        }
        applyWhenLaidOut(list);
    }

    private static void applyWhenLaidOut(RecyclerView list) {
        if (!enabled()) {
            restore(list);
            return;
        }
        int[] original = originalPadding(list);
        //列表在屏幕上的实际顶/底边：屏幕中心是物理中心，不能用列表自身高度代替
        int[] location = new int[2];
        list.getLocationOnScreen(location);
        int listTopY = location[1];
        int listBottomY = listTopY + list.getHeight();

        int screenHeightPx = list.getResources().getDisplayMetrics().heightPixels;
        int screenCenterY = screenHeightPx / 2;

        int cardHeight = firstChildHeight(list);
        if (cardHeight <= 0) cardHeight = estimateCardHeight(list.getHeight());

        int padTop = computeTopPadding(screenCenterY, listTopY, cardHeight);
        int padBottom = computeBottomPadding(listBottomY, screenCenterY, cardHeight);

        list.setClipToPadding(false);
        list.setPadding(original[0], original[1] + padTop, original[2], original[3] + padBottom);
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

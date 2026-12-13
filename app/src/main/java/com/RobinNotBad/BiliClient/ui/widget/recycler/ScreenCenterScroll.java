package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.LinearLayoutManager;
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
 * 若列表顶部无 padding，chip 会压住第一张卡片。仅当列表同一父容器里确有 chip 时，顶部
 * padding 预留 {@link #CHIP_RESERVE_DP}，让 chip 有自己的「座位」；无 chip 的详情/设置页
 * 不预留，避免顶部空白。该预留与屏幕正中所需 padding 取较大值（不累加）。
 *
 * <p>③ 覆盖范围：三个 Refresh 基类各自 apply，其余页面由 BaseActivity 的 setContentView /
 * onStart 统一 {@link #applyFromRoot(View)}，只作用于垂直列表（横向/嵌套横滑不参与）。
 * 屏幕正中关闭且无 chip 时还原到原始 padding，开关切换即时生效。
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

    /**
     * 从整个页面根 View 找主列表 {@code R.id.recyclerView} 及主滚动容器 {@code R.id.scrollView}
     * 并应用。供 BaseActivity 的 setContentView 统一调用，覆盖所有不继承三个 Refresh 基类的
     * 页面（设置主页、视频简介、评论详情等）。列表只对垂直方向生效，横向/小列表不受影响。
     */
    public static void applyFromRoot(View root) {
        if (root == null) return;
        View list = root.findViewById(R.id.recyclerView);
        if (list instanceof RecyclerView) apply((RecyclerView) list);
        View scroll = root.findViewById(R.id.scrollView);
        if (scroll instanceof ViewGroup) applyScrollView((ViewGroup) scroll);
    }

    /** 仅当列表同一父容器里有刷新 chip 时才预留顶部空间，避免给无 chip 的页面留空白。 */
    private static int chipReservePx(RecyclerView list) {
        boolean hasChip = false;
        android.view.ViewParent p = list.getParent();
        if (p instanceof ViewGroup) {
            hasChip = ((ViewGroup) p).findViewById(R.id.scroll_refresh_chip) != null;
        }
        if (!hasChip) return 0;
        float density = list.getResources().getDisplayMetrics().density;
        return Math.round(CHIP_RESERVE_DP * density);
    }

    /** 只有垂直线性/网格列表才做屏幕正中滚动；横向列表跳过。 */
    private static boolean isVerticalList(RecyclerView list) {
        RecyclerView.LayoutManager lm = list.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return false;
        return ((LinearLayoutManager) lm).getOrientation() == LinearLayoutManager.VERTICAL;
    }

    /** 延迟重试上限：setContentView 早期调用时，等子类 setLayoutManager + 布局完成 */
    private static final int MAX_RETRY = 30;

    /**
     * 应用统一 padding：屏幕正中 +（有 chip 时）顶部预留。
     * 未布局或 LayoutManager 未就绪时 post 重试，布局好后再算。
     */
    public static void apply(final RecyclerView list) {
        if (list == null) return;
        //未布局或 LayoutManager 还没设置（异步加载页面在回调里才 setLayoutManager）：
        //post 到下一帧重试，直到就绪，否则 isVerticalList 会误判为 false 而永久跳过。
        if (list.getWidth() <= 0 || list.getHeight() <= 0 || list.getLayoutManager() == null) {
            Object tag = list.getTag(R.id.screen_center_retry_count);
            int tries = tag instanceof Integer ? (Integer) tag : 0;
            if (tries >= MAX_RETRY) return;
            final int next = tries + 1;
            list.setTag(R.id.screen_center_retry_count, next);
            list.post(() -> apply(list));
            return;
        }
        list.setTag(R.id.screen_center_retry_count, null);
        applyWhenLaidOut(list);
    }

    private static void applyWhenLaidOut(RecyclerView list) {
        //非垂直列表（横向 chips、嵌套横滑）不参与，避免被加 padding 破坏布局
        if (!isVerticalList(list)) return;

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
        //屏幕正中关且无 chip 预留：无需任何 padding，还原到原始值（开关关闭即时生效）
        if (padTop == 0 && centerBottom == 0) {
            restore(list);
            return;
        }
        list.setClipToPadding(false);
        list.setPadding(original[0], original[1] + padTop, original[2], original[3] + centerBottom);
    }

    /** 估算卡片高度：取第一个子 View 的高度；列表为空返回 0（调用方用估算值）。 */
    private static int firstChildHeight(RecyclerView list) {
        View child = list.getChildAt(0);
        return child != null ? child.getHeight() : 0;
    }

    /** 还原到进入效果前的 padding，并恢复裁剪模式。对 RecyclerView / ScrollView 通用。 */
    public static void restore(ViewGroup list) {
        if (list == null) return;
        int[] original = (int[]) list.getTag(R.id.screen_center_original_padding);
        if (original == null) return;
        list.setClipToPadding(true);
        list.setPadding(original[0], original[1], original[2], original[3]);
        list.setTag(R.id.screen_center_original_padding, null);
    }

    /** 读取（必要时初始化）原始 padding。对 RecyclerView / ScrollView 通用。 */
    private static int[] originalPadding(View list) {
        int[] original = (int[]) list.getTag(R.id.screen_center_original_padding);
        if (original == null) {
            original = new int[]{list.getPaddingLeft(), list.getPaddingTop(),
                    list.getPaddingRight(), list.getPaddingBottom()};
            list.setTag(R.id.screen_center_original_padding, original);
        }
        return original;
    }

    // ==================== ScrollView / NestedScrollView ====================

    /**
     * 对 ScrollView / NestedScrollView 应用屏幕正中滚动（设置主页、视频简介页等
     * 非 RecyclerView 页面）。原理与列表一致：顶部/底部 padding + clipToPadding=false，
     * 让首个/末个内容能滚到屏幕物理正中。延迟到布局完成后计算，幂等，开关关闭即还原。
     *
     * <p>内容高度远大于屏幕、首项高度不固定，卡片高用 {@link #estimateCardHeight} 估算。
     */
    public static void applyScrollView(final ViewGroup scroll) {
        if (!(scroll instanceof ScrollView) && !(scroll instanceof NestedScrollView)) return;
        if (scroll.getWidth() <= 0 || scroll.getHeight() <= 0) {
            Object tag = scroll.getTag(R.id.screen_center_retry_count);
            int tries = tag instanceof Integer ? (Integer) tag : 0;
            if (tries >= MAX_RETRY) return;
            scroll.setTag(R.id.screen_center_retry_count, tries + 1);
            scroll.post(() -> applyScrollView(scroll));
            return;
        }
        scroll.setTag(R.id.screen_center_retry_count, null);

        int[] original = originalPadding(scroll);
        int centerTop = 0;
        int centerBottom = 0;
        if (enabled()) {
            int[] location = new int[2];
            scroll.getLocationOnScreen(location);
            int topY = location[1];
            int bottomY = topY + scroll.getHeight();
            int screenCenterY = scroll.getResources().getDisplayMetrics().heightPixels / 2;
            int cardHeight = estimateCardHeight(scroll.getHeight());
            centerTop = computeTopPadding(screenCenterY, topY, cardHeight);
            centerBottom = computeBottomPadding(bottomY, screenCenterY, cardHeight);
        }

        if (centerTop == 0 && centerBottom == 0) {
            restore(scroll);
            return;
        }
        scroll.setClipToPadding(false);
        scroll.setPadding(original[0], original[1] + centerTop,
                original[2], original[3] + centerBottom);
    }
}

package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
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
 * 若列表顶部无 padding，chip 会压住第一张卡片。只要同一「页面内容容器」里确有 chip
 * （chips 通常是 swipeRefreshLayout 的兄弟节点，而非列表的直接兄弟），顶部就预留
 * {@link #CHIP_RESERVE_DP}，让 chip 有自己的「座位」。该预留与屏幕正中所需 padding
 * 取较大值（不累加）。
 *
 * <p>③ 覆盖范围：三个 Refresh 基类各自 apply，其余页面由 BaseActivity 的 setContentView /
 * onStart 统一 {@link #applyFromRoot(View)}，只作用于垂直列表（横向/嵌套横滑不参与）。
 * 屏幕正中关闭且无 chip 时还原到原始 padding，开关切换即时生效。
 *
 * <p>④ 自愈（测27）：数据异步加载的页面，首次布局时列表往往是空的、卡片高度只能估算，
 * 而旧版一次性算完就撤掉监听，导致「有时滚不到正中 / 刷新按钮与下方内容重合」。
 * 本版改为常驻的 OnLayoutChangeListener + AdapterDataObserver：数据到达、卡片高度稳定、
 * 顶栏布局变化后都会重算；重算以「上一次实际施加的 padding」为基准做幂等判断，
 * 值未变则不 setPadding，避免 setPadding 触发的下一次布局再次重算形成死循环。
 *
 * <p>幂等：效果前的原始 padding 存 {@code R.id.screen_center_original_padding}，
 * 原始裁剪模式存 {@code R.id.screen_center_original_clip}，重复调用从原始值重算，不累加；
 * 上一次施加值存 {@code R.id.screen_center_applied}，用于幂等短路。
 */
public final class ScreenCenterScroll {

    /** 刷新 chip 高度 30dp + marginTop 4dp + 余量 8dp，保证 chip 不压卡片。 */
    private static final int CHIP_RESERVE_DP = 42;

    /** chip 向上查找的父层级上限：覆盖「列表 → swipeRefresh → FrameLayout」结构即可。 */
    private static final int CHIP_ANCESTOR_LIMIT = 6;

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
     * 并应用。供 BaseActivity 的 setContentView / onStart 统一调用，覆盖所有不继承三个 Refresh 基类的
     * 页面（设置主页、视频简介、评论详情等）。列表只对垂直方向生效，横向/小列表不受影响。
     */
    public static void applyFromRoot(View root) {
        if (root == null) return;
        View list = root.findViewById(R.id.recyclerView);
        if (list instanceof RecyclerView) apply((RecyclerView) list);
        View scroll = root.findViewById(R.id.scrollView);
        if (scroll instanceof ViewGroup) applyScrollView((ViewGroup) scroll);
    }

    /**
     * 刷新 chip 相对列表的位置判定（纯算术桩，供单测钉住策略）：
     * 传入同一内容容器里是否存在可见 chip，决定顶部预留是否生效。
     */
    public static int chipReserve(boolean chipPresent, int chipReservePx) {
        return chipPresent ? Math.max(0, chipReservePx) : 0;
    }

    /** 仅当列表所在的页面内容容器里有刷新 chip 时才预留顶部空间，避免给无 chip 的页面留空白。 */
    private static int chipReservePx(RecyclerView list) {
        return chipReserve(hasChipNearby(list),
                Math.round(CHIP_RESERVE_DP * list.getResources().getDisplayMetrics().density));
    }

    /**
     * 沿父链向上找可见的 chip。chips 通常是 {@code swipeRefreshLayout} 的兄弟节点
     * （见 fragment_simple_refresh.xml / activity_simple_refresh.xml），不在列表的直接父容器里，
     * 旧版只看 {@code list.getParent()} 永远找不到 chip，导致预留恒为 0、刷新按钮压住下方内容。
     * 这里向上最多查 {@link #CHIP_ANCESTOR_LIMIT} 层，够覆盖「列表→swipeRefresh→FrameLayout」结构。
     *
     * <p>要求 chip 处于 VISIBLE：评论详情等页面虽带 chip 节点但从不显示（GONE），不应为其留白。
     * setShown 延迟点亮时，{@link #apply(RecyclerView)} 的下一帧重算会补上预留。
     */
    private static boolean hasChipNearby(View list) {
        ViewParent parent = list.getParent();
        for (int i = 0; i < CHIP_ANCESTOR_LIMIT && parent != null; i++) {
            if (parent instanceof ViewGroup) {
                View chip = ((ViewGroup) parent).findViewById(R.id.scroll_refresh_chip);
                if (chip != null && chip.getVisibility() == View.VISIBLE) return true;
            }
            parent = parent.getParent();
        }
        return false;
    }

    /** 只有垂直线性/网格列表才做屏幕正中滚动；横向列表跳过。 */
    private static boolean isVerticalList(RecyclerView list) {
        RecyclerView.LayoutManager lm = list.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return false;
        return ((LinearLayoutManager) lm).getOrientation() == LinearLayoutManager.VERTICAL;
    }

    /**
     * 应用统一 padding：屏幕正中 +（有 chip 时）顶部预留。
     *
     * <p>常驻布局监听为主、适配器数据变化监听为辅：数据迟到、卡片高度稳定、顶栏重排后都会重算。
     * 监听对象存 tag，非 null 即已挂，重复调用只触发一次即时重算。
     */
    public static void apply(final RecyclerView list) {
        if (list == null) return;
        installListeners(list);
        recompute(list);
        //adapter 常在 apply() 之后才 setAdapter；下一帧补挂数据观察并重算一次，
        //兜住「setAdapter 未触发布局回调」这一情形（评论详情/图文详情均为先 apply 后 setAdapter）
        list.post(() -> recompute(list));
    }

    /** 挂常驻监听（幂等）：布局变化 + 适配器数据变化都触发重算。 */
    private static void installListeners(final RecyclerView list) {
        if (list.getTag(R.id.screen_center_retry_count) instanceof Listeners) return;
        Listeners listeners = new Listeners(list);
        list.setTag(R.id.screen_center_retry_count, listeners);
        list.addOnLayoutChangeListener(listeners.layoutListener);
        attachAdapterObserver(list, listeners);
    }

    /**
     * 把数据变化监听挂到当前 adapter 上。列表在 onCreate 时常无 adapter（异步加载），
     * 因此每次重算都尝试补挂一次：adapter 换了就退订旧的、订阅新的。
     */
    private static void attachAdapterObserver(RecyclerView list, Listeners listeners) {
        RecyclerView.Adapter<?> adapter = list.getAdapter();
        if (adapter == null || adapter == listeners.observedAdapter) return;
        if (listeners.observedAdapter != null) {
            try {
                listeners.observedAdapter.unregisterAdapterDataObserver(listeners.dataObserver);
            } catch (Throwable ignored) {
            }
        }
        listeners.observedAdapter = adapter;
        try {
            adapter.registerAdapterDataObserver(listeners.dataObserver);
        } catch (Throwable ignored) {
        }
    }

    /** 持有 RecyclerView 的两类常驻监听，存进列表 tag 生命周期与列表一致，无额外泄漏。 */
    private static final class Listeners {
        final RecyclerView list;
        RecyclerView.Adapter<?> observedAdapter;
        final Runnable recomputeRunnable;

        final View.OnLayoutChangeListener layoutListener = (v, l, t, r, b, ol, ot, or, ob) ->
                recompute((RecyclerView) v);

        final RecyclerView.AdapterDataObserver dataObserver = new RecyclerView.AdapterDataObserver() {
            @Override
            public void onChanged() {
                schedule();
            }

            @Override
            public void onItemRangeInserted(int positionStart, int itemCount) {
                schedule();
            }

            @Override
            public void onItemRangeRemoved(int positionStart, int itemCount) {
                schedule();
            }

            @Override
            public void onItemRangeMoved(int fromPosition, int toPosition, int itemCount) {
                schedule();
            }
        };

        Listeners(RecyclerView list) {
            this.list = list;
            this.recomputeRunnable = () -> recompute(list);
        }

        /** 数据变化后 itemView 尚未布局，post 到下一帧再重算，拿到真实卡片高度。 */
        private void schedule() {
            if (!list.isAttachedToWindow()) return;
            list.removeCallbacks(recomputeRunnable);
            list.post(recomputeRunnable);
        }
    }

    /** 真正计算并施加 padding；以原始值为基准重算，值未变则不 setPadding（幂等、防布局死循环）。 */
    private static void recompute(RecyclerView list) {
        if (list == null || list.getWidth() <= 0 || list.getHeight() <= 0) return;
        if (list.getLayoutManager() == null) return;
        if (!isVerticalList(list)) return;

        Object tag = list.getTag(R.id.screen_center_retry_count);
        //每次重算都尝试补挂 adapter 观察：首个 apply() 时 adapter 往往还是 null（异步加载），
        //setAdapter 之后靠这次补挂才能收到 notifyDataSetChanged；换 adapter 时也能退旧订新。
        if (tag instanceof Listeners) attachAdapterObserver(list, (Listeners) tag);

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
        applyPadding(list, original, padTop, centerBottom);
    }

    /**
     * 施加目标 padding，幂等：与上一次施加值相同则直接返回，避免 setPadding 触发的布局回调
     * 再次进入本方法形成「布局→重算→setPadding→布局」死循环。
     */
    private static void applyPadding(ViewGroup list, int[] original, int padTop, int padBottom) {
        int targetLeft = original[0];
        int targetTop = original[1] + padTop;
        int targetRight = original[2];
        int targetBottom = original[3] + padBottom;

        int[] applied = (int[]) list.getTag(R.id.screen_center_applied);
        boolean alreadyApplied = applied != null
                && applied[0] == targetLeft && applied[1] == targetTop
                && applied[2] == targetRight && applied[3] == targetBottom
                && !list.getClipToPadding();

        if (padTop == 0 && padBottom == 0) {
            // 正中关闭且无 chip 预留：还原到原始值（开关关闭即时生效）
            if (applied != null) restorePaddingOnly(list, original);
            return;
        }
        if (alreadyApplied) return;

        list.setClipToPadding(false);
        list.setPadding(targetLeft, targetTop, targetRight, targetBottom);
        list.setTag(R.id.screen_center_applied,
                new int[]{targetLeft, targetTop, targetRight, targetBottom});
    }

    /** 估算卡片高度：取第一个子 View 的高度；列表为空返回 0（调用方用估算值）。 */
    private static int firstChildHeight(RecyclerView list) {
        View child = list.getChildAt(0);
        return child != null ? child.getHeight() : 0;
    }

    /** 还原到进入效果前的 padding，并恢复原裁剪模式。对 RecyclerView / ScrollView 通用。 */
    public static void restore(ViewGroup list) {
        if (list == null) return;
        int[] original = (int[]) list.getTag(R.id.screen_center_original_padding);
        if (original == null) return;
        restorePaddingOnly(list, original);
        //撤掉常驻监听：开关关闭后不再需要重算，避免空转
        Object tag = list.getTag(R.id.screen_center_retry_count);
        if (tag instanceof Listeners) {
            ((Listeners) tag).list.removeOnLayoutChangeListener(((Listeners) tag).layoutListener);
            if (((Listeners) tag).observedAdapter != null) {
                try {
                    ((Listeners) tag).observedAdapter.unregisterAdapterDataObserver(
                            ((Listeners) tag).dataObserver);
                } catch (Throwable ignored) {
                }
            }
            list.setTag(R.id.screen_center_retry_count, null);
        }
        list.setTag(R.id.screen_center_original_padding, null);
        list.setTag(R.id.screen_center_original_clip, null);
    }

    /** 只把 padding/裁剪复位，不动监听对象（重算时「正中关闭」走这条）。 */
    private static void restorePaddingOnly(ViewGroup list, int[] original) {
        Object clip = list.getTag(R.id.screen_center_original_clip);
        boolean wantClip = !(clip instanceof Boolean) || (Boolean) clip;
        if (list.getClipToPadding() != wantClip) list.setClipToPadding(wantClip);
        if (list.getPaddingLeft() != original[0] || list.getPaddingTop() != original[1]
                || list.getPaddingRight() != original[2] || list.getPaddingBottom() != original[3]) {
            list.setPadding(original[0], original[1], original[2], original[3]);
        }
        list.setTag(R.id.screen_center_applied, null);
    }

    /** 读取（必要时初始化）原始 padding 与裁剪模式。对 RecyclerView / ScrollView 通用。 */
    private static int[] originalPadding(ViewGroup list) {
        int[] original = (int[]) list.getTag(R.id.screen_center_original_padding);
        if (original == null) {
            original = new int[]{list.getPaddingLeft(), list.getPaddingTop(),
                    list.getPaddingRight(), list.getPaddingBottom()};
            list.setTag(R.id.screen_center_original_padding, original);
            list.setTag(R.id.screen_center_original_clip, list.getClipToPadding());
        }
        return original;
    }

    // ==================== ScrollView / NestedScrollView ====================

    /**
     * 对 ScrollView / NestedScrollView 应用屏幕正中滚动（设置主页、视频简介页等
     * 非 RecyclerView 页面）。原理与列表一致：顶部/底部 padding + clipToPadding=false，
     * 让首个/末个内容能滚到屏幕物理正中。常驻布局监听兜底（数据异步填充后重算），幂等，开关关闭即还原。
     *
     * <p>内容高度远大于屏幕、首项高度不固定，卡片高用 {@link #estimateCardHeight} 估算。
     */
    public static void applyScrollView(final ViewGroup scroll) {
        if (!(scroll instanceof ScrollView) && !(scroll instanceof NestedScrollView)) return;
        if (scroll.getTag(R.id.screen_center_retry_count) instanceof View.OnLayoutChangeListener) {
            recomputeScrollView(scroll);
            return;
        }
        View.OnLayoutChangeListener listener = (v, l, t, r, b, ol, ot, or, ob) ->
                recomputeScrollView((ViewGroup) v);
        scroll.setTag(R.id.screen_center_retry_count, listener);
        scroll.addOnLayoutChangeListener(listener);
        recomputeScrollView(scroll);
    }

    private static void recomputeScrollView(ViewGroup scroll) {
        if (scroll.getWidth() <= 0 || scroll.getHeight() <= 0) return;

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
        applyPadding(scroll, original, centerTop, centerBottom);
    }
}

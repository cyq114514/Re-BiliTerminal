package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ScrollView;

import androidx.annotation.RequiresApi;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.EchoTipsPicker;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/**
 * 列表顶部 padding 统一管理：屏幕正中滚动。
 *
 * <p>① 列表内缩（测32）：首页/列表上下加一个固定内缩
 * {@link #DEFAULT_INSET_DP}（由 {@link SharedPreferencesUtil#SCREEN_CENTER_GAP_DP} 覆盖），
 * 配合 clipToPadding=false，让首/末卡片能完整滚入屏幕、贴边时留一点呼吸空间，又不被
 * padding 裁切遮挡。测29 以前按「屏幕物理正中」动态算 padding（约半屏），空白过大——
 * 已废弃；旧的 computeTopPadding/computeBottomPadding 纯函数仅保留供历史测试比对，
 * 页面实际一律走 {@link #fixedInsetPadding(int)}。受
 * {@link SharedPreferencesUtil#SCREEN_CENTER_SCROLL_ENABLE} 控制，默认开。
 *
 * <p>② 覆盖范围：三个 Refresh 基类各自 apply，其余页面由 BaseActivity 的 setContentView /
 * onStart 统一 {@link #applyFromRoot(View)}，只作用于垂直列表（横向/嵌套横滑不参与）。
 * 屏幕正中关闭时还原到原始 padding，开关切换即时生效。
 *
 * <p>③ 静态内嵌（固定内缩不再等首帧布局后再补）：固定内缩与卡片高度、数据条数无关，
 * 在 apply 时直接写进 padding，首帧就按内嵌留白布局，避免 RecyclerView 布局后改 padding
 * 把新增的顶部留白吸收成滚动偏移（表现为快速滚到顶/底时内缩空白缺失或只露一部分）。
 * 只有圆屏安全区（依赖列表宽度/位置）与外部改写 padding/clip 需要校正，由布局/滚动监听兜底；
 * 重算以「上一次实际施加的 padding」为基准做幂等判断，值未变则不 setPadding，避免布局死循环。
 *
 * <p>幂等：效果前的原始 padding 存 {@code R.id.screen_center_original_padding}，
 * 原始裁剪模式存 {@code R.id.screen_center_original_clip}，重复调用从原始值重算，不累加；
 * 上一次施加值存 {@code R.id.screen_center_applied}，用于幂等短路。
 */
public final class ScreenCenterScroll {

    /** 最近展示过的 tips 文案下标（逗号分隔），用于轮换去重，避免总出现那几条。 */
    private static final String KEY_TIPS_SHOWN_INDICES = "echo_tips_shown_indices";

    private ScreenCenterScroll() {
    }

    /** 解析持久化的已展示下标串（纯逻辑，供单测）：容错非法片段、去重、保序。 */
    static int[] parseShownTipIndices(String csv) {
        if (csv == null || csv.isEmpty()) return new int[0];
        java.util.LinkedHashSet<Integer> out = new java.util.LinkedHashSet<>();
        for (String part : csv.split(",")) {
            try {
                String t = part.trim();
                if (!t.isEmpty()) out.add(Integer.parseInt(t));
            } catch (NumberFormatException ignored) {
            }
        }
        int[] arr = new int[out.size()];
        int i = 0;
        for (int v : out) arr[i++] = v;
        return arr;
    }

    /** 屏幕正中滚动开关是否打开：默认开（保留供历史调用/测试使用）。 */
    public static boolean enabled() {
        return SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, true);
    }

    /**
     * 是否真的给当前页面加上下内缩（上游复核意见）。
     *
     * <p>自动增加的文案留白仅在开启文案时生效；手动选择的列表内缩与文案无关。
     */
    public static boolean shouldInset(Context context) {
        android.content.SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        boolean explicit = prefs != null && prefs.contains(SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE);
        boolean stored = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, false);
        return shouldInset(explicit, stored, ScreenProfile.isRoundUi(context),
                SharedPreferencesUtil.pageEchoTipsEnabled());
    }

    /** 显式内缩优先；没有显式设置时，仅圆屏上的文案需要留白。 */
    public static boolean shouldInset(boolean explicit, boolean stored, boolean roundUi, boolean pageTips) {
        return explicit ? stored : roundUi && pageTips;
    }

    /**
     * 顶部 padding（边缘对齐）：让「第一个卡片的上边缘」正好落在屏幕物理中心。
     * = 屏幕中心 y - 列表顶边 y + 上下留白。与卡片高度无关，因此不会出现
     * 「卡片高时 padding 变小、下方空白过大而上方无空白」的错位。
     *
     * @param gapPx 上下留白像素（可调，见 SCREEN_CENTER_GAP_DP）；正数让边缘离中心更远
     */
    public static int computeTopPadding(int screenCenterY, int listTopY, int cardHeight, int gapPx) {
        if (screenCenterY <= 0 || listTopY < 0) return 0;
        return Math.max(0, screenCenterY - listTopY + Math.max(0, gapPx));
    }

    /** 兼容旧调用（无留白）：边缘对齐、gap=0。 */
    public static int computeTopPadding(int screenCenterY, int listTopY, int cardHeight) {
        return computeTopPadding(screenCenterY, listTopY, cardHeight, 0);
    }

    /**
     * 底部 padding（边缘对齐）：让「最后一个卡片的下边缘」正好落在屏幕物理中心。
     * = 列表底边 y - 屏幕中心 y + 上下留白。
     */
    public static int computeBottomPadding(int listBottomY, int screenCenterY, int cardHeight, int gapPx) {
        if (listBottomY <= 0 || screenCenterY <= 0) return 0;
        return Math.max(0, listBottomY - screenCenterY + Math.max(0, gapPx));
    }

    /** 兼容旧调用（无留白）：边缘对齐、gap=0。 */
    public static int computeBottomPadding(int listBottomY, int screenCenterY, int cardHeight) {
        return computeBottomPadding(listBottomY, screenCenterY, cardHeight, 0);
    }

    /**
     * 固定内缩(dp)：测32 起 padding 不再按屏幕中心动态计算，改用此固定值。
     * 40dp 既能容纳一行页眉/页尾 tips（14sp 约 20dp 行高、上下各留 10dp），
     * 又远小于旧版半屏留白——内容可完整滚入、不会有大片空白，tips 文字也不与卡片重叠。
     */
    public static final int DEFAULT_INSET_DP = 40;

    /** 读取上下内缩(dp)并换算成像素；缺省 {@link #DEFAULT_INSET_DP}，允许负数钳到 0。 */
    public static int gapPixels(android.content.res.Resources res) {
        int dp = SharedPreferencesUtil.getInt(SharedPreferencesUtil.SCREEN_CENTER_GAP_DP, DEFAULT_INSET_DP);
        return Math.round(Math.max(0, dp) * res.getDisplayMetrics().density);
    }

    /**
     * 固定内缩 padding（测32）：不再用「屏幕中心 - 列表顶边」动态算半屏留白，
     * 而是上下各留一个固定内缩值。配合 clipToPadding=false，内容能完整滚进屏幕、
     * 首尾卡片贴边时留一点呼吸空间，且不会被 padding 裁切遮挡。
     */
    public static int fixedInsetPadding(int gapPx) {
        return Math.max(0, gapPx);
    }

    /**
     * 只加底部内缩时的顶部 padding（恒为 0）。
     *
     * <p>视频详情页采用「分区内缩」：英雄区（封面/时长/标题）由页面自己的圆屏几何收口负责，
     * 不能再用 ScrollView 的顶部 padding 把整列下推——否则圆屏上标题被顶出内接圆
     * （审查反馈 videoDetailPage）。这类页面只对滚动区加底部内缩，让末行滚到底时不被
     * 圆角切掉，顶部留白交给几何收口。纯函数便于单测钉住「顶部为 0」这一约束。
     */
    public static int bottomOnlyTopPadding() {
        return 0;
    }

    /** 只加底部内缩时的底部 padding：与常规固定内缩同值。 */
    public static int bottomOnlyPadding(int gapPx) {
        return fixedInsetPadding(gapPx);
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

    /** 只有垂直线性/网格列表才做屏幕正中滚动；横向列表跳过。 */
    private static boolean isVerticalList(RecyclerView list) {
        RecyclerView.LayoutManager lm = list.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return false;
        return ((LinearLayoutManager) lm).getOrientation() == LinearLayoutManager.VERTICAL;
    }

    /**
     * 应用统一 padding：列表上下固定内缩 / 圆屏安全内缩。
     *
     * <p>固定内缩在首帧布局前就静态写入 padding；布局监听只负责圆屏宽度/位置变化与
     * 外部改写后的校正，不再观察 adapter，也不依赖首帧预绘制再补内缩。
     */
    public static void apply(final RecyclerView list) {
        if (list == null) return;
        primeFixedInset(list);
        installListeners(list);
        recompute(list);
    }

    /**
     * 在首次布局前就把固定内缩写进 RecyclerView padding（静态内嵌）。
     *
     * <p>旧流程要等到首帧布局完成后才按列表宽高/圆屏几何写 padding；RecyclerView
     * 在布局后改 padding 会锚定已有子项位置，把新增的顶部内缩吸收成滚动偏移，
     * 表现为顶部空白不显示、快速滚动到边缘时空白只出现一部分。固定内缩与列表尺寸无关，
     * 可以在列表已有 LayoutManager 时提前写入，首帧就按内嵌空白布局。
     */
    private static void primeFixedInset(RecyclerView list) {
        if (!isVerticalList(list)) return;
        if (!shouldInset(list.getContext())) return;
        int[] original = originalPadding(list);
        int gap = gapPixels(list.getResources());
        int inset = fixedInsetPadding(gap);
        applyPadding(list, original, inset, inset, inset > 0);
    }

    /** A page can require round-edge reachability even when center scrolling is switched off. */
    public static void applyWithRoundEdge(RecyclerView list, int sideMarginPx) {
        if (list == null) return;
        Listeners listeners = installListeners(list);
        listeners.roundEdgeSideMargin = Math.max(0, sideMarginPx);
        apply(list);
    }

    /** 首次布局前把 ScrollView 的固定内缩也静态写入 padding（与列表同一口径）。 */
    private static void primeFixedScrollInset(ViewGroup scroll, ScrollHolder holder) {
        if (scroll == null || holder == null || !isScrollContainer(scroll)) return;
        if (!shouldInset(scroll.getContext())) return;
        int gap = gapPixels(scroll.getResources());
        int inset = fixedInsetPadding(gap);
        int top = holder.bottomOnly ? bottomOnlyTopPadding() : inset;
        int bottom = holder.bottomOnly ? bottomOnlyPadding(gap) : inset;
        applyPadding(scroll, originalPadding(scroll), top, bottom, top > 0 || bottom > 0);
    }

    /**
     * 统一接管圆屏首尾滚动余量：RecyclerView / ScrollView 都并入同一个 padding 管理者，
     * 不再由 BaseActivity 额外挂一个 setPadding 监听器与内缩互相覆盖。
     *
     * @return true 表示该容器类型受支持并已交给统一管理；false 时调用方走旧兜底
     */
    public static boolean applyRoundEdge(ViewGroup list, int sideMarginPx) {
        if (list == null) return false;
        int side = Math.max(0, sideMarginPx);
        if (list instanceof RecyclerView) {
            RecyclerView rv = (RecyclerView) list;
            Listeners listeners = installListeners(rv);
            listeners.roundEdgeSideMargin = side;
            primeFixedInset(rv);
            recompute(rv);
            return true;
        }
        if (isScrollContainer(list)) {
            ScrollHolder holder = currentScrollHolder(list);
            if (holder == null) {
                // API 19 下按 XML 默认裁剪开始（与 detail scroller 同一口径）
                holder = installScrollHolder(list, false,
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP);
            }
            holder.roundEdgeSideMargin = side;
            primeFixedScrollInset(list, holder);
            recomputeScrollView(list, holder);
            return true;
        }
        return false;
    }

    private static boolean isScrollContainer(ViewGroup view) {
        return view instanceof ScrollView || view instanceof NestedScrollView;
    }

    static int insetWithEdgeMinimum(int original, int centerInset, int edgeMinimum) {
        return Math.max(centerInset, Math.max(0, edgeMinimum - original));
    }

    /**
     * 计算圆屏首尾圆弧所需的额外上下内边距（不含容器原始 padding）。
     *
     * <p>顶部让首项落到内接圆上边界，底部按屏幕底部安全区留白；只依赖列表顶边、宽度与屏幕尺寸，
     * 不依赖列表当前高度，避免加载更多提示条等高度变化导致内缩距离来回跳动。列表画面过矮、
     * 内缩会把可视区域压没时按比例收口，而不是把整段圆屏几何直接丢弃回退到固定内缩。
     */
    static int[] resolveRoundEdgePadding(int originalTop, int originalBottom,
                                         int fixedTop, int fixedBottom, int inset,
                                         int listTop, int listHeight) {
        int top = insetWithEdgeMinimum(originalTop, fixedTop, inset - listTop);
        int bottom = insetWithEdgeMinimum(originalBottom, fixedBottom, inset);
        int maxAdded = Math.max(0, listHeight - originalTop - originalBottom - 1);
        int total = top + bottom;
        if (total > maxAdded) {
            if (total <= 0 || maxAdded <= 0) return new int[]{0, 0};
            top = (int) ((long) top * maxAdded / total);
            bottom = maxAdded - top;
        }
        return new int[]{top, bottom};
    }

    /** 挂监听（幂等）：布局/窗口变化时校正内缩；滚动中仅在 padding/clip 被外部改写时自愈。 */
    private static Listeners installListeners(final RecyclerView list) {
        Object existing = list.getTag(R.id.screen_center_retry_count);
        if (existing instanceof Listeners) return (Listeners) existing;
        Listeners listeners = new Listeners(list);
        list.setTag(R.id.screen_center_retry_count, listeners);
        list.addOnLayoutChangeListener(listeners.layoutListener);
        list.addOnScrollListener(listeners.scrollListener);
        return listeners;
    }

    /** 持有 RecyclerView 的常驻监听，存进列表 tag 生命周期与列表一致，无额外泄漏。 */
    private static final class Listeners {
        final RecyclerView list;
        int roundEdgeSideMargin = -1;
        boolean repairPosted;
        boolean keepingBottom;

        final View.OnLayoutChangeListener layoutListener = (v, l, t, r, b, ol, ot, or, ob) -> {
            RecyclerView recyclerView = (RecyclerView) v;
            recompute(recyclerView);
            keepBottomEdgeOnHeightChange(recyclerView, ob - ot, b - t);
        };

        /** 滚动中若 padding/裁剪被外部改写，下一帧自愈，避免内缩消失后内容被裁。 */
        final RecyclerView.OnScrollListener scrollListener = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
                repairIfNeeded(recyclerView, Listeners.this);
            }
        };

        Listeners(RecyclerView list) {
            this.list = list;
        }
    }

    /**
     * 页面底部「正在加载/没有更多」状态条显隐会改变列表高度；RecyclerView 在高度变化时
     * 锚定首个可见项，原本贴底的末项会被新视口截掉一截，底部内缩空白看起来“只加载了一部分”。
     * 若变矮前正好滚在底部，变矮后把列表重新贴底，让末尾内缩空白始终完整可见。
     */
    private static void keepBottomEdgeOnHeightChange(RecyclerView list, int oldHeight, int newHeight) {
        if (oldHeight <= 0 || newHeight <= 0 || oldHeight == newHeight) return;
        Object tag = list.getTag(R.id.screen_center_retry_count);
        if (!(tag instanceof Listeners)) return;
        Listeners listeners = (Listeners) tag;
        if (listeners.keepingBottom) return;
        if (!isVerticalList(list)) return;
        RecyclerView.LayoutManager manager = list.getLayoutManager();
        if (!(manager instanceof LinearLayoutManager)
                || ((LinearLayoutManager) manager).getReverseLayout()
                || ((LinearLayoutManager) manager).getStackFromEnd()) return;
        RecyclerView.Adapter<?> adapter = list.getAdapter();
        if (adapter == null || adapter.getItemCount() == 0 || list.getChildCount() == 0) return;
        View last = list.getChildAt(list.getChildCount() - 1);
        if (list.getChildAdapterPosition(last) != adapter.getItemCount() - 1) return;
        int paddingBottom = list.getPaddingBottom();
        int targetBottom = newHeight - paddingBottom;
        int currentBottom = manager.getDecoratedBottom(last);
        if (newHeight < oldHeight && currentBottom == oldHeight - paddingBottom) {
            int dy = currentBottom - targetBottom;
            if (dy <= 0) return;
            listeners.keepingBottom = true;
            try {
                list.scrollBy(0, dy);
            } finally {
                listeners.keepingBottom = false;
            }
        }
    }

    /** 检查当前实际 padding 是否仍是已施加目标；被改写就异步补回。 */
    private static void repairIfNeeded(RecyclerView list, Listeners listeners) {
        if (listeners.repairPosted || !list.isAttachedToWindow()) return;
        int[] applied = (int[]) list.getTag(R.id.screen_center_applied);
        if (applied == null) return;
        boolean broken = list.getPaddingLeft() != applied[0]
                || list.getPaddingTop() != applied[1]
                || list.getPaddingRight() != applied[2]
                || list.getPaddingBottom() != applied[3]
                || list.getClipToPadding();
        if (!broken) return;
        listeners.repairPosted = true;
        list.post(() -> {
            listeners.repairPosted = false;
            recompute(list);
        });
    }

    /** 真正计算并施加 padding；以原始值为基准重算，值未变则不 setPadding（幂等、防布局死循环）。 */
    private static void recompute(RecyclerView list) {
        if (list == null || list.getWidth() <= 0 || list.getHeight() <= 0) return;
        if (list.getLayoutManager() == null) return;
        if (!isVerticalList(list)) return;

        Object tag = list.getTag(R.id.screen_center_retry_count);
        int[] original = originalPadding(list);

        int centerTop = 0;
        int centerBottom = 0;
        if (shouldInset(list.getContext())) {
            //测32：固定内缩，不再按屏幕中心动态算半屏留白（「空白太大」根因）。
            int gapPx = gapPixels(list.getResources());
            centerTop = fixedInsetPadding(gapPx);
            centerBottom = fixedInsetPadding(gapPx);
        }

        if (tag instanceof Listeners && ((Listeners) tag).roundEdgeSideMargin >= 0
                && ScreenProfile.isRoundUi(list.getContext())) {
            ScreenProfile.Profile profile = ScreenProfile.current(list.getContext());
            int[] location = new int[2];
            list.getLocationInWindow(location);
            int width = Math.max(0, list.getWidth() - original[0] - original[2]
                    - 2 * ((Listeners) tag).roundEdgeSideMargin);
            int inset = RoundGeometry.verticalInsetForWidth(profile.widthPx, profile.heightPx, width);
            int[] round = resolveRoundEdgePadding(original[1], original[3], centerTop, centerBottom,
                    inset, location[1], list.getHeight());
            centerTop = round[0];
            centerBottom = round[1];
        }
        boolean centerTips = centerTop > 0 || centerBottom > 0;
        applyPadding(list, original, centerTop, centerBottom, centerTips);
    }

    /**
     * 施加目标 padding，幂等：与上一次施加值相同则直接返回，避免 setPadding 触发的布局回调
     * 再次进入本方法形成「布局→重算→setPadding→布局」死循环。
     */
    private static void applyPadding(ViewGroup list, int[] original, int padTop, int padBottom) {
        applyPadding(list, original, padTop, padBottom, padTop > 0 || padBottom > 0);
    }

    private static void applyPadding(ViewGroup list, int[] original, int padTop, int padBottom,
                                     boolean centerTips) {
        int targetLeft = original[0];
        int targetTop = original[1] + padTop;
        int targetRight = original[2];
        int targetBottom = original[3] + padBottom;

        int[] applied = (int[]) list.getTag(R.id.screen_center_applied);
        boolean alreadyApplied = applied != null
                && applied[0] == targetLeft && applied[1] == targetTop
                && applied[2] == targetRight && applied[3] == targetBottom
                && list.getPaddingLeft() == targetLeft && list.getPaddingRight() == targetRight
                && list.getPaddingTop() == targetTop && list.getPaddingBottom() == targetBottom
                && !clipToPadding(list);

        if (padTop == 0 && padBottom == 0) {
            // 内缩关闭：还原到原始值（开关关闭即时生效），并撤掉 tips 装饰
            if (applied != null) restorePaddingOnly(list, original);
            detachTips(list);
            return;
        }
        if (!alreadyApplied) {
            boolean recycler = list instanceof RecyclerView;
            boolean scrollContainer = !recycler && isScrollContainer(list);
            boolean anchoredStart = false;
            boolean anchoredEnd = false;
            int oldTop = list.getPaddingTop();
            int oldBottom = list.getPaddingBottom();
            if ((recycler || scrollContainer) && list.getWidth() > 0 && list.getHeight() > 0) {
                if (recycler) {
                    RecyclerView rv = (RecyclerView) list;
                    RecyclerView.LayoutManager manager = rv.getLayoutManager();
                    if (rv.getChildCount() > 0
                            && manager instanceof LinearLayoutManager
                            && ((LinearLayoutManager) manager).getOrientation()
                            == LinearLayoutManager.VERTICAL
                            && !((LinearLayoutManager) manager).getReverseLayout()
                            && !((LinearLayoutManager) manager).getStackFromEnd()) {
                        anchoredStart = !rv.canScrollVertically(-1);
                        anchoredEnd = !rv.canScrollVertically(1);
                    }
                } else {
                    anchoredEnd = !list.canScrollVertically(1);
                }
            }
            list.setClipToPadding(false);
            list.setPadding(targetLeft, targetTop, targetRight, targetBottom);
            list.setTag(R.id.screen_center_applied,
                    new int[]{targetLeft, targetTop, targetRight, targetBottom});
            if (recycler) {
                RecyclerView rv = (RecyclerView) list;
                RecyclerView.LayoutManager manager = rv.getLayoutManager();
                if (manager instanceof LinearLayoutManager) {
                    LinearLayoutManager linear = (LinearLayoutManager) manager;
                    if (anchoredStart && targetTop != oldTop) {
                        // 贴着顶部时内缩变化：把首项重新锚到新内缩之下，否则新增留白会被滚动偏移吞掉
                        linear.scrollToPositionWithOffset(0, 0);
                    } else if (anchoredEnd && targetBottom != oldBottom) {
                        // 贴着底部时内缩变化：同步滚到新底部，末尾留白不会只露出一截
                        rv.scrollBy(0, targetBottom - oldBottom);
                    }
                }
            } else if (scrollContainer && anchoredEnd
                    && (targetTop != oldTop || targetBottom != oldBottom)) {
                // ScrollView 顶部 padding 也会整体下移内容，贴底时要把上下变化一起补进滚动量
                list.scrollBy(0, (targetTop - oldTop) + (targetBottom - oldBottom));
            }
        }
        if (centerTips) attachTipsIfNeeded(list);
        else detachTips(list);
    }

    /** 消息会话列表只加文案专用顶部留白，不使用常规的上下内缩。 */
    public static void applyMessageTips(RecyclerView list) {
        if (list == null) return;
        boolean enabled = SharedPreferencesUtil.pageEchoTipsEnabled() && shouldInset(list.getContext());
        int top = enabled ? gapPixels(list.getResources()) : 0;
        applyPadding(list, originalPadding(list), top, 0);
    }

    /**
     * 测32：tips 从「画在背景」改为 {@link CenterGapTipsDecoration} 挂在 RecyclerView 上，
     * 文字随内容滚动、不遮卡片。搜索/设置页不挂；ScrollView 无 ItemDecoration 能力，不挂。
     * 消息页的文案留白由 {@link #applyMessageTips} 单独管理。
     */
    private static void attachTipsIfNeeded(ViewGroup list) {
        if (!(list instanceof RecyclerView)) return;
        RecyclerView rv = (RecyclerView) list;
        if (!SharedPreferencesUtil.pageEchoTipsEnabled()) {
            detachTips(rv);
            return;
        }
        if (rv.getTag(R.id.screen_center_tips_decoration) != null) return; //幂等
        android.content.Context ctx = rv.getContext();
        String page = ctx == null || ctx.getClass() == null
                ? "" : ctx.getClass().getSimpleName();
        if (!CenterGapTipsDecoration.showTipsOn(page)) return;
        Activity host = CenterGapTipsDecoration.activityOf(ctx);
        float density = rv.getResources() != null
                ? rv.getResources().getDisplayMetrics().density : 1f;
        //测35：tips 文案取自回声洞，优先未看过的（egg_seen_count 之前算看过）。
        //本轮：egg_seen_count 只在回声洞页手动翻页时才推进，tips 展示从不推进它，
        //导致每次进页面都在同一批里随机、用户总看到那几条。改为持久化最近展示下标，
        //挑选时排除它们，实现真正轮换（用户反馈「tips 反复就出现那几条」）。
        String topTip = CenterGapTipsDrawable.DEFAULT_TOP_TIP;
        String bottomTip = CenterGapTipsDrawable.DEFAULT_BOTTOM_TIP;
        try {
            String[] eggs = ctx.getResources().getStringArray(
                    com.RobinNotBad.BiliClient.R.array.eggs);
            int seen = SharedPreferencesUtil.getInt("egg_seen_count", 0);
            int[] shown = parseShownTipIndices(
                    SharedPreferencesUtil.getString(KEY_TIPS_SHOWN_INDICES, ""));
            int[] picked = EchoTipsPicker.pickIndicesRotating(
                    eggs.length, seen, shown, new java.util.Random(), 2);
            if (picked.length >= 2) {
                //弹窗给全文、留白区画首行摘要（Decoration 内部会对超长文本取首行）
                topTip = eggs[picked[0]];
                bottomTip = eggs[picked[1]];
            } else if (picked.length == 1) {
                topTip = eggs[picked[0]];
            }
            //本次展示的下标并入历史（只留最近 8 条，足够轮换又不至于把小文案池耗尽）
            if (picked.length > 0) {
                SharedPreferencesUtil.putString(KEY_TIPS_SHOWN_INDICES,
                        EchoTipsPicker.updateShownHistory(shown, picked));
            }
        } catch (Throwable ignored) {
            //读不到回声洞文案时保留占位文案，装饰仍可用
        }
        CenterGapTipsDecoration deco = new CenterGapTipsDecoration(host, topTip, bottomTip, density);
        try {
            rv.addItemDecoration(deco);
            deco.attach(rv);
            rv.setTag(R.id.screen_center_tips_decoration, deco);
        } catch (Throwable ignored) {
            //装饰是增强项，失败不影响列表可用
        }
    }

    /** 关闭内缩时撤掉 tips 装饰（若有）。 */
    private static void detachTips(ViewGroup list) {
        if (!(list instanceof RecyclerView)) return;
        RecyclerView rv = (RecyclerView) list;
        Object tag = rv.getTag(R.id.screen_center_tips_decoration);
        if (!(tag instanceof CenterGapTipsDecoration)) return;
        CenterGapTipsDecoration deco = (CenterGapTipsDecoration) tag;
        try {
            //先停跑马灯、成对移除监听器，再撤装饰：否则无限动画空转、开关切换叠加监听器。
            deco.detach(rv);
        } catch (Throwable ignored) {
        }
        try {
            rv.removeItemDecoration(deco);
        } catch (Throwable ignored) {
        }
        rv.setTag(R.id.screen_center_tips_decoration, null);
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
            Listeners listeners = (Listeners) tag;
            listeners.list.removeOnLayoutChangeListener(listeners.layoutListener);
            listeners.list.removeOnScrollListener(listeners.scrollListener);
            list.setTag(R.id.screen_center_retry_count, null);
        } else if (tag instanceof ScrollHolder) {
            detachScrollHolder((ScrollHolder) tag);
            list.setTag(R.id.screen_center_retry_count, null);
        }
        list.setTag(R.id.screen_center_original_padding, null);
        list.setTag(R.id.screen_center_original_clip, null);
        detachTips(list);
    }

    /** 只把 padding/裁剪复位，不动监听对象（重算时「正中关闭」走这条）。 */
    private static void restorePaddingOnly(ViewGroup list, int[] original) {
        Object clip = list.getTag(R.id.screen_center_original_clip);
        boolean wantClip = !(clip instanceof Boolean) || (Boolean) clip;
        if (clipToPadding(list) != wantClip) list.setClipToPadding(wantClip);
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
            list.setTag(R.id.screen_center_original_clip, clipToPadding(list));
        }
        return original;
    }

    /** RecyclerView 提供自己的 getter；框架 ViewGroup 的 getter 从 Android 5 才有。 */
    private static boolean clipToPadding(ViewGroup view) {
        if (view instanceof RecyclerView) return ((RecyclerView) view).getClipToPadding();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            // On API 19 only the two opt-in detail scrollers reach this path.
            // Their XML starts clipped; the applied tag tracks when we turn clipping off.
            return view.getTag(R.id.screen_center_applied) == null;
        }
        return Api21.clipToPadding(view);
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP)
    private static final class Api21 {
        static boolean clipToPadding(ViewGroup view) {
            return view.getClipToPadding();
        }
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
        applyScrollViewImpl(scroll, false, false);
    }

    /** Detail layouts declare clipToPadding=true, so KitKat can restore it without a getter. */
    public static void applyDetailScrollView(final ViewGroup scroll) {
        applyScrollViewImpl(scroll, false, true);
    }

    /**
     * 只加底部内缩的 ScrollView 变体（视频详情页）。
     *
     * <p>与 {@link #applyScrollView} 的唯一区别：不加顶部 padding。视频详情页的英雄区
     * （封面/时长/标题）由页面自身圆屏几何收口负责，顶部 padding 会把整列下推、在圆屏上
     * 把标题顶出内接圆（审查反馈 videoDetailPage）。这里只对滚动区加底部内缩，末行滚到底
     * 不被圆角切掉——「内缩生效」与「英雄区圆内可见」两者兼得。开关关闭时内部同样自动还原。
     */
    public static void applyScrollViewBottomOnly(final ViewGroup scroll) {
        applyScrollViewImpl(scroll, true, false);
    }

    private static void applyScrollViewImpl(final ViewGroup scroll, final boolean bottomOnly,
                                            boolean startsClipped) {
        if (!isScrollContainer(scroll)) return;
        // Other KitKat scrollers have no way to report their original clip flag.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP && !startsClipped) return;
        ScrollHolder holder = installScrollHolder(scroll, bottomOnly, startsClipped);
        primeFixedScrollInset(scroll, holder);
        recomputeScrollView(scroll, holder);
    }

    private static final class ScrollHolder {
        final ViewGroup scroll;
        final boolean bottomOnly;
        int roundEdgeSideMargin = -1;
        boolean repairPosted;
        ViewTreeObserver watchedObserver;
        final View.OnLayoutChangeListener layoutListener;

        final ViewTreeObserver.OnScrollChangedListener scrollChangedListener;

        ScrollHolder(ViewGroup scroll, boolean bottomOnly) {
            this.scroll = scroll;
            this.bottomOnly = bottomOnly;
            this.scrollChangedListener = () -> repairScrollIfNeeded(this.scroll, this);
            this.layoutListener = (v, l, t, r, b, ol, ot, or, ob) -> {
                ScrollHolder current = currentScrollHolder((ViewGroup) v);
                if (current != null) recomputeScrollView((ViewGroup) v, current);
            };
        }
    }

    private static ScrollHolder currentScrollHolder(ViewGroup scroll) {
        Object tag = scroll.getTag(R.id.screen_center_retry_count);
        return tag instanceof ScrollHolder ? (ScrollHolder) tag : null;
    }

    private static void ensureScrollWatcher(ViewGroup scroll, ScrollHolder holder) {
        ViewTreeObserver observer = scroll.getViewTreeObserver();
        if (observer == null || !observer.isAlive()) return;
        if (holder.watchedObserver == observer) return;
        detachScrollWatcher(holder);
        observer.addOnScrollChangedListener(holder.scrollChangedListener);
        holder.watchedObserver = observer;
    }

    private static void detachScrollWatcher(ScrollHolder holder) {
        ViewTreeObserver observer = holder.watchedObserver;
        holder.watchedObserver = null;
        if (observer == null || !observer.isAlive()) return;
        try {
            observer.removeOnScrollChangedListener(holder.scrollChangedListener);
        } catch (Throwable ignored) {
        }
    }

    private static ScrollHolder installScrollHolder(ViewGroup scroll, boolean bottomOnly,
                                                    boolean startsClipped) {
        //模式可能切换（普通↔只底部）：摘掉旧监听再按新模式挂，最后调用者生效，避免残留旧的顶部内缩。
        Object old = scroll.getTag(R.id.screen_center_retry_count);
        int preservedRoundEdge = -1;
        if (old instanceof ScrollHolder) {
            ScrollHolder previous = (ScrollHolder) old;
            preservedRoundEdge = previous.roundEdgeSideMargin;
            detachScrollHolder(previous);
        } else if (old instanceof View.OnLayoutChangeListener) {
            scroll.removeOnLayoutChangeListener((View.OnLayoutChangeListener) old);
        }
        ScrollHolder holder = new ScrollHolder(scroll, bottomOnly);
        holder.roundEdgeSideMargin = preservedRoundEdge;
        scroll.setTag(R.id.screen_center_retry_count, holder);
        scroll.addOnLayoutChangeListener(holder.layoutListener);
        ensureScrollWatcher(scroll, holder);
        return holder;
    }

    private static void detachScrollHolder(ScrollHolder holder) {
        holder.scroll.removeOnLayoutChangeListener(holder.layoutListener);
        detachScrollWatcher(holder);
    }

    private static void repairScrollIfNeeded(ViewGroup scroll, ScrollHolder holder) {
        if (holder.repairPosted || !scroll.isAttachedToWindow()) return;
        int[] applied = (int[]) scroll.getTag(R.id.screen_center_applied);
        if (applied == null) return;
        boolean broken = scroll.getPaddingLeft() != applied[0]
                || scroll.getPaddingTop() != applied[1]
                || scroll.getPaddingRight() != applied[2]
                || scroll.getPaddingBottom() != applied[3]
                || clipToPadding(scroll);
        if (!broken) return;
        holder.repairPosted = true;
        scroll.post(() -> {
            holder.repairPosted = false;
            ScrollHolder current = currentScrollHolder(scroll);
            if (current != null) recomputeScrollView(scroll, current);
        });
    }

    private static void recomputeScrollView(ViewGroup scroll, ScrollHolder holder) {
        if (scroll.getWidth() <= 0 || scroll.getHeight() <= 0) return;
        ensureScrollWatcher(scroll, holder);

        int[] original = originalPadding(scroll);
        int centerTop = 0;
        int centerBottom = 0;
        if (shouldInset(scroll.getContext())) {
            //测32：与 RecyclerView 一致，ScrollView 也改用固定内缩，去掉半屏空白。
            int gapPx = gapPixels(scroll.getResources());
            centerTop = holder.bottomOnly ? bottomOnlyTopPadding() : fixedInsetPadding(gapPx);
            centerBottom = holder.bottomOnly ? bottomOnlyPadding(gapPx) : fixedInsetPadding(gapPx);
        }
        if (holder.roundEdgeSideMargin >= 0 && ScreenProfile.isRoundUi(scroll.getContext())) {
            ScreenProfile.Profile profile = ScreenProfile.current(scroll.getContext());
            int[] location = new int[2];
            scroll.getLocationInWindow(location);
            int width = Math.max(0, scroll.getWidth() - original[0] - original[2]
                    - 2 * holder.roundEdgeSideMargin);
            int inset = RoundGeometry.verticalInsetForWidth(profile.widthPx, profile.heightPx, width);
            int[] round = resolveRoundEdgePadding(original[1], original[3], centerTop, centerBottom,
                    inset, holder.bottomOnly ? inset : location[1], scroll.getHeight());
            centerTop = holder.bottomOnly ? centerTop : round[0];
            centerBottom = round[1];
        }
        boolean centerTips = centerTop > 0 || centerBottom > 0;
        applyPadding(scroll, original, centerTop, centerBottom, centerTips);
    }
}

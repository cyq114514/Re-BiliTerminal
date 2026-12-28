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
 * <p>③ 布局或外部 padding 变化时校正，不观察 adapter，也不从卡片高度估算。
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
        if (scroll instanceof ViewGroup) {
            Object tag = scroll.getTag(R.id.screen_center_retry_count);
            if (!(tag instanceof Insets) || !((Insets) tag).bottomOnly) applyScrollView((ViewGroup) scroll);
        }
    }

    /** 只有垂直线性/网格列表才做屏幕正中滚动；横向列表跳过。 */
    private static boolean isVerticalList(RecyclerView list) {
        RecyclerView.LayoutManager lm = list.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return false;
        return ((LinearLayoutManager) lm).getOrientation() == LinearLayoutManager.VERTICAL;
    }

    public static void apply(RecyclerView list) {
        if (list != null) owner(list).enableCenter(false);
    }

    public static void applyWithRoundEdge(RecyclerView list, int sideMarginPx) {
        if (list == null) return;
        Insets insets = owner(list);
        insets.side = Math.max(0, sideMarginPx);
        insets.enableCenter(false);
    }

    /** Edge reachability does not opt an otherwise excluded page into center tips. */
    public static boolean applyRoundEdge(ViewGroup list, int sideMarginPx) {
        if (!(list instanceof RecyclerView)) {
            if (!(list instanceof ScrollView || list instanceof NestedScrollView)) return false;
            // KitKat has no ViewGroup clip getter. Only detail pages declare the original flag.
            if (Build.VERSION.SDK_INT < 21 && !(list.getTag(R.id.screen_center_retry_count) instanceof Insets))
                return false;
        }
        Insets insets = owner(list);
        insets.side = Math.max(0, sideMarginPx);
        insets.update();
        return true;
    }

    static int insetWithEdgeMinimum(int original, int centerInset, int edgeMinimum) {
        return Math.max(centerInset, Math.max(0, edgeMinimum - original));
    }

    /** Only Refresh layouts have a transient footer competing for the same weighted space. */
    private static int viewportHeight(ViewGroup host) {
        if (host.getId() != R.id.recyclerView || !(host.getParent() instanceof View)) return host.getHeight();
        View swipe = (View) host.getParent();
        if (swipe.getId() != R.id.swipeRefreshLayout || !(swipe.getParent() instanceof View)) return host.getHeight();
        View frame = (View) swipe.getParent();
        if (!(frame.getParent() instanceof android.widget.LinearLayout)) return host.getHeight();
        android.widget.LinearLayout group = (android.widget.LinearLayout) frame.getParent();
        int next = group.indexOfChild(frame) + 1;
        if (next <= 0 || group.getOrientation() != android.widget.LinearLayout.VERTICAL || next != group.getChildCount()-1
                || group.getChildAt(next).getId() != R.id.loadMoreTip
                || group.getChildAt(next).getVisibility() == View.GONE) return host.getHeight();
        return host.getHeight() + group.getChildAt(next).getMeasuredHeight();
    }

    static int[] resolveRoundEdgePadding(int originalTop, int originalBottom, int fixedTop,
            int fixedBottom, int inset, int listTop, int viewport, int screen, int height,
            int touchRow, boolean bottomOnly) {
        int top = bottomOnly ? 0 : insetWithEdgeMinimum(originalTop, fixedTop, inset - listTop);
        int bottom = insetWithEdgeMinimum(originalBottom, fixedBottom, listTop + viewport + inset - screen);
        int available = Math.max(0, height - originalTop - originalBottom - touchRow);
        // Keep the requested fixed spacing before sharing spare room between the arcs.
        int baseTop = bottomOnly ? 0 : fixedTop;
        int baseBottom = fixedBottom;
        if ((long) baseTop + baseBottom > available) {
            top = (int) ((long) baseTop * available / ((long) baseTop + baseBottom));
            bottom = available - top;
        } else if ((long) top + bottom > available) {
            int spare = available - baseTop - baseBottom;
            top = baseTop + (int) ((long) (top - baseTop) * spare / (top - baseTop + bottom - baseBottom));
            bottom = available - top;
        }
        return new int[]{top, bottom};
    }

    private static Insets owner(ViewGroup view) {
        Object tag = view.getTag(R.id.screen_center_retry_count);
        if (tag instanceof Insets) return (Insets) tag;
        Insets insets = new Insets(view);
        view.setTag(R.id.screen_center_retry_count, insets);
        view.addOnAttachStateChangeListener(insets);
        // A ViewPager may measure and lay out a freshly inflated detail before
        // it owns any window. Listen on the view itself, never its floating tree.
        insets.watchLayout();
        if (view.isAttachedToWindow()) insets.watch();
        return insets;
    }

    // Fixed insets depend on the viewport, never on adapter data. A pre-draw comparison
    // catches external padding changes even when scrolling did not change the bounds.
    private static final class Insets implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnPreDrawListener, View.OnLayoutChangeListener {
        final ViewGroup host;
        int side = -1;
        boolean center, bottomOnly, watchingLayout, eligible, deferred;
        ViewTreeObserver observer;

        Insets(ViewGroup host) { this.host = host; }

        void enableCenter(boolean bottomOnly) {
            this.center = true;
            this.bottomOnly = bottomOnly;
            update();
        }

        void watchLayout() {
            if (watchingLayout) return;
            watchingLayout = true;
            host.addOnLayoutChangeListener(this);
        }

        void watch() {
            if (observer != null) return;
            watchLayout();
            observer = host.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
        }

        void unwatch() {
            watchingLayout = false;
            host.removeOnLayoutChangeListener(this);
            if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
            observer = null;
        }

        boolean current() { return host.getTag(R.id.screen_center_retry_count) == this; }

        @Override public void onViewAttachedToWindow(View v) {
            if (current()) { watch(); update(); }
        }

        @Override public void onViewDetachedFromWindow(View v) { unwatch(); }

        @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                             int oldL, int oldT, int oldR, int oldB) {
            if (watchingLayout && current()) update();
        }

        @Override public boolean onPreDraw() {
            if (observer == null || !current()) return true;
            int[] applied = (int[]) host.getTag(R.id.screen_center_applied);
            if (deferred || eligible != canInset() || (applied != null && (host.getPaddingLeft() != applied[0]
                    || host.getPaddingTop() != applied[1] || host.getPaddingRight() != applied[2]
                    || host.getPaddingBottom() != applied[3] || clipToPadding(host)))) update();
            return true;
        }

        boolean canInset() {
            return !(host instanceof RecyclerView) || isVerticalList((RecyclerView) host);
        }

        void update() {
            // Check orientation even when dimensions stay fixed. Do not modify decorations
            // while RecyclerView is computing layout, including on the path back to horizontal.
            deferred = host.getWidth() <= 0 || host.getHeight() <= 0
                    || (host instanceof RecyclerView && ((RecyclerView) host).isComputingLayout());
            if (deferred) return;
            eligible = canInset();
            if (!eligible) {
                if (host.getTag(R.id.screen_center_applied) != null) {
                    restorePaddingOnly(host, originalPadding(host));
                    detachTips(host);
                }
                return;
            }
            int[] original = originalPadding(host);
            int gap = center && shouldInset(host.getContext()) ? gapPixels(host.getResources()) : 0;
            int top = bottomOnly ? 0 : gap;
            int bottom = gap;
            if (side >= 0 && ScreenProfile.isRoundUi(host.getContext())) {
                ScreenProfile.Profile profile = ScreenProfile.current(host.getContext());
                int[] location = new int[2];
                host.getLocationInWindow(location);
                int width = Math.max(0, host.getWidth() - original[0] - original[2] - 2 * side);
                int inset = RoundGeometry.verticalInsetForWidth(profile.widthPx, profile.heightPx, width);
                int[] extra = resolveRoundEdgePadding(original[1], original[3], top, bottom,
                        inset, location[1], viewportHeight(host), profile.heightPx, host.getHeight(),
                        Math.max(1, Math.round(40 * host.getResources().getDisplayMetrics().density)), bottomOnly);
                top = extra[0];
                bottom = extra[1];
            }
            applyPadding(host, original, top, bottom, gap > 0);
        }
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
            list.setClipToPadding(false);
            list.setPadding(targetLeft, targetTop, targetRight, targetBottom);
            list.setTag(R.id.screen_center_applied,
                    new int[]{targetLeft, targetTop, targetRight, targetBottom});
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
        Object tag = list.getTag(R.id.screen_center_retry_count);
        if (tag instanceof Insets) {
            list.setTag(R.id.screen_center_retry_count, null);
            list.removeOnAttachStateChangeListener((Insets) tag);
            ((Insets) tag).unwatch();
        }
        if (list.getTag(R.id.screen_center_applied) != null) restorePaddingOnly(list, originalPadding(list));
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
        int[] applied = (int[]) list.getTag(R.id.screen_center_applied);
        if (original == null || applied == null) {
            original = new int[]{list.getPaddingLeft(), list.getPaddingTop(),
                    list.getPaddingRight(), list.getPaddingBottom()};
            list.setTag(R.id.screen_center_original_padding, original);
            list.setTag(R.id.screen_center_original_clip, clipToPadding(list));
        }
        // Rebase only sides replaced by the framework (e.g. system/IME insets).
        // The other sides still contain our additions and must not accumulate.
        if (applied != null) {
            if (list.getPaddingLeft() != applied[0]) original[0] = list.getPaddingLeft();
            if (list.getPaddingTop() != applied[1]) original[1] = list.getPaddingTop();
            if (list.getPaddingRight() != applied[2]) original[2] = list.getPaddingRight();
            if (list.getPaddingBottom() != applied[3]) original[3] = list.getPaddingBottom();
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
        if (!(scroll instanceof ScrollView) && !(scroll instanceof NestedScrollView)) return;
        // Other KitKat scrollers have no way to report their original clip flag.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP && !startsClipped) return;
        owner(scroll).enableCenter(bottomOnly);
    }
}

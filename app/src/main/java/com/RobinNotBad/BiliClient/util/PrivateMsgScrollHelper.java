package com.RobinNotBad.BiliClient.util;

/**
 * 私信「加载更多」触发条件的纯逻辑，便于单测钉死行为。
 *
 * <p>背景（用户反馈「只要滚动一点就显示加载更多，然后跳回来，永远滚动不上去」）：
 * 原实现在 DRAGGING 时仅用 {@code !recyclerView.canScrollVertically(-1)} 判断已到顶部。
 * 私信列表 {@code stackFromEnd=true} 且接入了屏幕正中滚动（顶部/底部加了大 padding、
 * clipToPadding=false），此时 canScrollVertically 的语义被 padding 干扰，稍微滚动就会
 * 误判为「到顶」，反复触发加载更多；加载后视口又被 stackFromEnd 顶回底部，形成死循环。
 *
 * <p>改为要求：第一个可见 item 已经是列表首项（position<=0）、且它距列表顶的距离在阈值内、
 * 且用户正在向上拖动（dy<0，向历史方向），三者同时满足才触发，避免误触发。
 */
public final class PrivateMsgScrollHelper {

    private PrivateMsgScrollHelper() {
    }

    /**
     * 是否应在本次拖动中触发「加载更多」。
     *
     * @param firstVisiblePosition 当前第一个可见 item 的位置（NO_POSITION 时为 -1）
     * @param firstVisibleTop      第一个可见 item 相对列表顶部的像素偏移
     * @param topThresholdPx       允许视为「已到顶」的像素容差（>=0）
     * @param dy                   本次纵向滚动增量，负数表示向上（向历史）拖动
     */
    public static boolean shouldLoadMoreOnDrag(int firstVisiblePosition,
                                               int firstVisibleTop,
                                               int topThresholdPx,
                                               int dy) {
        if (dy >= 0) return false;                       // 只响应用户向上翻历史
        if (firstVisiblePosition > 0) return false;       // 顶部还有未显示的旧消息
        int threshold = Math.max(0, topThresholdPx);
        return firstVisibleTop <= threshold;             // 首项已基本贴到列表顶（含 padding 容差）
    }

    /**
     * 测37：新私信到达是否因这次滚动收起输入区（输入框 / 弓形 composer）。
     *
     * <p>背景：{@code applyRefresh} 插入新消息后会 {@code smoothScrollToPosition}，
     * 程序性滚动同样触发 {@code onScrolled(dy != 0)}。旧实现无差别地把这个 dy
     * 当成「用户在翻消息」→ 收起输入框，于是正在打字时来一条新私信就把键盘/input
     * 顶掉，等于打断输入状态。这里把「程序性滚动」与「用户真实滚动」分开：
     * dy=0 或程序性滚动期间都不收起，只有用户主动滚动才收起。
     *
     * @param dy                 本次纵向滚动增量
     * @param programmaticScroll 当前滚动是否由新消息插入/自动置底触发
     */
    public static boolean shouldHideComposerOnScroll(int dy, boolean programmaticScroll) {
        return dy != 0 && !programmaticScroll;
    }

    /** The scrollbar range is estimated from visible rows; only a laid-out tail can give a pixel gap. */
    public static boolean followTail(boolean canScrollDown, int count, boolean hasTail,
                                     int tailBottom, int height, int bottomPadding, int thresholdPx) {
        if (thresholdPx <= 0 || count == 0) return !canScrollDown;
        return hasTail && height > 0 && isNearBottom(tailBottom - (height - bottomPadding), thresholdPx);
    }

    /**
     * 新私信到达时是否「在底部」并跟随跳到底部。
     *
     * <p>背景（用户反馈「新私信有时不跳底部」）：原实现用 {@code !canScrollVertically(1)}
     * 严格判断是否已在底部，但私信列表 {@code stackFromEnd=true} 且上下加了正中滚动 padding、
     * clipToPadding=false，canScrollVertically 语义被 padding 干扰——手指停在底部却仍返回 true，
     * 于是被判为「不在底部」，只显示「新消息」按钮而不跳转。改为按「距底部还有多少像素」判断，
     * 可配置阈值（dp→px）内都算在底部，容忍 padding 与一两条消息高度的误差。
     *
     * @param distanceToBottomPx 视口内容底缘距列表可滚动底部的像素距离（>=0）
     * @param thresholdPx        允许视为「在底部」的像素阈值（>=0）
     */
    public static boolean isNearBottom(int distanceToBottomPx, int thresholdPx) {
        int threshold = Math.max(0, thresholdPx);
        return Math.max(0, distanceToBottomPx) <= threshold;
    }
}

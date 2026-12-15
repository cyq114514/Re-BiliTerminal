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
}

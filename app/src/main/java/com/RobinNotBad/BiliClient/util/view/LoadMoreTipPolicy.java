package com.RobinNotBad.BiliClient.util.view;

/**
 * 列表底部加载状态条的纯策略（零 Android 依赖，JVM 可测）。
 *
 * <p>语义：
 * <ul>
 *   <li>LOADING：正在加载下一页；</li>
 *   <li>ERROR：加载失败，可点击重试；</li>
 *   <li>END：没有更多内容（一次性提示，[END_VISIBLE_MS] 后自动收起）；</li>
 *   <li>EMPTY：列表为空（由页面既有居中空态呈现，底部条不重复占位，返回 HIDDEN 渲染）；</li>
 *   <li>HIDDEN：正常状态下隐藏。</li>
 * </ul>
 */
public final class LoadMoreTipPolicy {

    public enum State {
        HIDDEN,
        LOADING,
        ERROR,
        END,
        EMPTY
    }

    /** 「没有更多了」显示多久后自动收起（毫秒）。 */
    public static final long END_VISIBLE_MS = 2000L;

    private LoadMoreTipPolicy() {
    }

    /**
     * 由调用方状态计算显示态。
     *
     * <p>优先级：加载中 &gt; 加载失败 &gt; 空列表 &gt; 到底 &gt; 隐藏。
     * 重试开始时调用方先清 failed 再置 loading，因此会自然进入 LOADING；
     * 空列表时页面用既有 emptyTip 居中展示，避免同一屏出现两处空态文案。
     */
    public static State stateOf(boolean loading, boolean failed, boolean atEnd, boolean empty) {
        if (loading) return State.LOADING;
        if (failed) return State.ERROR;
        if (empty) return State.EMPTY;
        if (atEnd) return State.END;
        return State.HIDDEN;
    }

    public enum RetryAction { NONE, FIRST, PAGE }

    /** Retry a real failure once; page one may need setup that the append path does not perform. */
    public static RetryAction retryAction(boolean failed, boolean busy, int page,
                                          boolean hasRefresh, boolean hasPage) {
        if (!failed || busy || page < 1) return RetryAction.NONE;
        if (page == 1 && hasRefresh) return RetryAction.FIRST;
        return hasPage ? RetryAction.PAGE : RetryAction.NONE;
    }

    /** 该状态是否占用底部视图（EMPTY 由居中空态呈现，不占位）。 */
    public static boolean isVisible(State state) {
        return state == State.LOADING || state == State.ERROR || state == State.END;
    }

    /** 是否到点自动收起：仅 END；LOADING/ERROR 由调用方状态驱动，不能按时间收掉。 */
    public static boolean autoHides(State state) {
        return state == State.END;
    }

    /** 是否可点击重试：仅 ERROR。 */
    public static boolean retryable(State state) {
        return state == State.ERROR;
    }
}
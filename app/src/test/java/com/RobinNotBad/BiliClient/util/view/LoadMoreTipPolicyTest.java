package com.RobinNotBad.BiliClient.util.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 列表底部加载状态条纯策略单测（不依赖 Android）。 */
public class LoadMoreTipPolicyTest {

    @Test
    public void loadingHasHighestPriority() {
        assertEquals(LoadMoreTipPolicy.State.LOADING,
                LoadMoreTipPolicy.stateOf(true, true, true, true));
        assertEquals(LoadMoreTipPolicy.State.LOADING,
                LoadMoreTipPolicy.stateOf(true, false, true, false));
        assertTrue(LoadMoreTipPolicy.isVisible(LoadMoreTipPolicy.State.LOADING));
        assertFalse(LoadMoreTipPolicy.autoHides(LoadMoreTipPolicy.State.LOADING));
        assertFalse(LoadMoreTipPolicy.retryable(LoadMoreTipPolicy.State.LOADING));
    }

    @Test
    public void failedShowsClickableRetryUntilRetried() {
        assertEquals(LoadMoreTipPolicy.State.ERROR,
                LoadMoreTipPolicy.stateOf(false, true, true, false));
        assertTrue(LoadMoreTipPolicy.isVisible(LoadMoreTipPolicy.State.ERROR));
        assertTrue(LoadMoreTipPolicy.retryable(LoadMoreTipPolicy.State.ERROR));
        assertFalse(LoadMoreTipPolicy.autoHides(LoadMoreTipPolicy.State.ERROR));
    }

    @Test
    public void emptyListUsesCenterEmptyStateInsteadOfDuplicateBottomBar() {
        assertEquals(LoadMoreTipPolicy.State.EMPTY,
                LoadMoreTipPolicy.stateOf(false, false, true, true));
        assertFalse(LoadMoreTipPolicy.isVisible(LoadMoreTipPolicy.State.EMPTY));
        assertFalse(LoadMoreTipPolicy.retryable(LoadMoreTipPolicy.State.EMPTY));
    }

    @Test
    public void endShowsOnceThenAutoHidesAndHiddenIsNormal() {
        assertEquals(LoadMoreTipPolicy.State.END,
                LoadMoreTipPolicy.stateOf(false, false, true, false));
        assertTrue(LoadMoreTipPolicy.isVisible(LoadMoreTipPolicy.State.END));
        assertTrue(LoadMoreTipPolicy.autoHides(LoadMoreTipPolicy.State.END));
        assertEquals(2000L, LoadMoreTipPolicy.END_VISIBLE_MS);

        assertEquals(LoadMoreTipPolicy.State.HIDDEN,
                LoadMoreTipPolicy.stateOf(false, false, false, false));
        assertFalse(LoadMoreTipPolicy.isVisible(LoadMoreTipPolicy.State.HIDDEN));
    }

    @Test public void retryCannotReplayCompletedPageOrAnInflightRequest() {
        assertEquals(LoadMoreTipPolicy.RetryAction.NONE, LoadMoreTipPolicy.retryAction(false, false, 2, true, true));
        assertEquals(LoadMoreTipPolicy.RetryAction.NONE, LoadMoreTipPolicy.retryAction(true, true, 2, true, true));
        assertEquals(LoadMoreTipPolicy.RetryAction.NONE, LoadMoreTipPolicy.retryAction(true, false, 0, true, true));
    }

    @Test public void firstFailureUsesInitializationWhenAvailable() {
        assertEquals(LoadMoreTipPolicy.RetryAction.FIRST, LoadMoreTipPolicy.retryAction(true, false, 1, true, true));
        assertEquals(LoadMoreTipPolicy.RetryAction.PAGE, LoadMoreTipPolicy.retryAction(true, false, 1, false, true));
    }

    @Test public void subsequentFailuresRequestOnlyTheFailedPage() {
        assertEquals(LoadMoreTipPolicy.RetryAction.PAGE, LoadMoreTipPolicy.retryAction(true, false, 2, true, true));
        assertEquals(LoadMoreTipPolicy.RetryAction.NONE, LoadMoreTipPolicy.retryAction(true, false, 2, true, false));
    }
}

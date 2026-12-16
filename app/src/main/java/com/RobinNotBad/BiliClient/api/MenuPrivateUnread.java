package com.RobinNotBad.BiliClient.api;

/** App-local private-message reminder filter, not an inbox or platform setting. */
final class MenuPrivateUnread {
    private MenuPrivateUnread() {}

    static int visibleCount(boolean quiet, int interactions, int combined) {
        return quiet ? interactions : combined;
    }

    static boolean shouldPoll(boolean quiet, long initialAccount, long currentAccount) {
        return !quiet && initialAccount > 0 && initialAccount == currentAccount;
    }
}

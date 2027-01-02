package com.RobinNotBad.BiliClient.activity.player;

/** Explicit, single-use, current-owner authorizations for the live reconnect action.
 * All calls belong to the main thread; no retries or automatic decisions live here. */
final class LiveManualResync {
    static final class Request {
        private final Object owner;
        private final long generation;
        private Request(Object owner, long generation) {
            this.owner = owner;
            this.generation = generation;
        }
    }

    private Request pending;

    static boolean supports(boolean live, boolean online, boolean thirdParty) {
        return live && online && !thirdParty;
    }

    static boolean matchesShownDialog(Object caller, Object expected, boolean shown) {
        return expected != null && expected == caller && shown;
    }

    Request begin(Object owner, long generation) {
        pending = new Request(owner, generation);
        return pending;
    }

    void cancel(Request request) {
        if (pending == request) pending = null;
    }

    void invalidate() {
        pending = null;
    }

    boolean claim(Request request, Object current, long currentGeneration, boolean eligible) {
        if (request == null || pending != request) return false;
        pending = null;
        return eligible && request.owner != null && request.owner == current
                && request.generation == currentGeneration;
    }
}

package com.RobinNotBad.BiliClient.util;

/** Main-thread state for one foreground unread request; its epoch may be checked by the worker. */
final class GlobalUnreadState {
    static final class Ticket {
        final long uid;
        final long generation;
        final long hostEpoch;

        Ticket(long uid, long generation, long hostEpoch) {
            this.uid = uid;
            this.generation = generation;
            this.hostEpoch = hostEpoch;
        }
    }

    private volatile long hostEpoch;
    private Ticket inFlight;
    private long uid;
    private long generation;
    private int lastTotal = -1;
    private long lastCheckAt = -1;

    void invalidateHost() {
        hostEpoch++;
    }

    void reset() {
        invalidateHost();
        uid = 0;
        lastTotal = -1;
        lastCheckAt = -1;
    }

    Ticket begin(long uid, long generation, long now, long interval) {
        if (uid != this.uid || generation != this.generation) {
            this.uid = uid;
            this.generation = generation;
            lastTotal = -1;
            lastCheckAt = -1;
        }
        if (uid <= 0 || inFlight != null || (lastCheckAt >= 0 && now - lastCheckAt < interval)) {
            return null;
        }
        lastCheckAt = now;
        inFlight = new Ticket(uid, generation, hostEpoch);
        return inFlight;
    }

    boolean isCurrent(Ticket ticket) {
        return ticket.hostEpoch == hostEpoch;
    }

    boolean finish(Ticket ticket, boolean validResponse, int total) {
        if (inFlight != ticket) return false;
        inFlight = null;
        if (!validResponse || !isCurrent(ticket) || ticket.uid != uid || ticket.generation != generation) {
            return false;
        }
        boolean notify = lastTotal >= 0 && total > lastTotal;
        lastTotal = total;
        return notify;
    }
}

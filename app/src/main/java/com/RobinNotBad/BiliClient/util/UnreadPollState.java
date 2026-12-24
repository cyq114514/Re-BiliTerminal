package com.RobinNotBad.BiliClient.util;

/** Main-thread state; the ticket remains occupied until its request actually returns. */
final class UnreadPollState {
    static final class Ticket {
        final long epoch, mid, accountGeneration;

        Ticket(long epoch, long mid, long accountGeneration) {
            this.epoch = epoch;
            this.mid = mid;
            this.accountGeneration = accountGeneration;
        }
    }

    private final long intervalMs;
    private long epoch;
    private long mid = Long.MIN_VALUE, accountGeneration = Long.MIN_VALUE;
    private long lastStart = Long.MIN_VALUE;
    private int lastTotal = -1;
    private Ticket pending;

    UnreadPollState(long intervalMs) {
        this.intervalMs = intervalMs;
    }

    void invalidate(boolean resetBaseline) {
        epoch++;
        if (resetBaseline) {
            lastTotal = -1;
            lastStart = Long.MIN_VALUE;
        }
    }

    Ticket begin(long now, long currentMid, long currentAccountGeneration) {
        if (mid != currentMid || accountGeneration != currentAccountGeneration) {
            invalidate(true);
            mid = currentMid;
            accountGeneration = currentAccountGeneration;
        }
        if (pending != null || (lastStart != Long.MIN_VALUE && now - lastStart < intervalMs)) return null;
        lastStart = now;
        pending = new Ticket(epoch, mid, accountGeneration);
        return pending;
    }

    static boolean isStale(boolean eligible, long capturedEpoch, long currentEpoch,
                           long capturedMid, long currentMid) {
        return !eligible || capturedEpoch != currentEpoch || capturedMid != currentMid;
    }

    enum Result { INVALID, OBSERVED, INCREASED }

    Result finishResult(Ticket ticket, boolean eligible, long currentMid, long currentAccountGeneration,
                        Integer total) {
        if (ticket == null || pending != ticket) return Result.INVALID;
        pending = null;
        if (isStale(eligible, ticket.epoch, epoch, ticket.mid, currentMid)
                || ticket.accountGeneration != currentAccountGeneration || total == null) return Result.INVALID;
        boolean increased = lastTotal >= 0 && total > lastTotal;
        lastTotal = total;
        return increased ? Result.INCREASED : Result.OBSERVED;
    }

    boolean finish(Ticket ticket, boolean eligible, long currentMid, long currentAccountGeneration,
                   Integer total) {
        return finishResult(ticket, eligible, currentMid, currentAccountGeneration, total) == Result.INCREASED;
    }
}

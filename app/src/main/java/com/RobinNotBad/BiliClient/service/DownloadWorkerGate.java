package com.RobinNotBad.BiliClient.service;

/** DownloadService guards this lease and its queue decisions with the same class lock. */
final class DownloadWorkerGate<T> {
    private T owner;
    private T waiting;

    boolean acquire(T requested) {
        if (owner != null) {
            if (owner != requested) waiting = requested;
            return false;
        }
        owner = requested;
        return true;
    }

    T owner() { return owner; }

    boolean hasSuccessor() { return waiting != null; }

    void stopWaiting(T requested) {
        if (waiting == requested) waiting = null;
    }

    T finish(T completed, boolean keepCurrent) {
        if (owner != completed) throw new IllegalStateException("Wrong download worker");
        owner = waiting != null ? waiting : keepCurrent ? completed : null;
        waiting = null;
        return owner;
    }
}

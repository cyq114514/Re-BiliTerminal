package com.RobinNotBad.BiliClient.event;

/** One-shot action scoped to the window task in which the user pressed the title. */
public final class CloseVideoDetailsEvent {
    public final int taskId;

    public CloseVideoDetailsEvent(int taskId) {
        this.taskId = taskId;
    }
}

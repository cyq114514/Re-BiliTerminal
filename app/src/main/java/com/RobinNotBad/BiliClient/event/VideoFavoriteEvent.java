package com.RobinNotBad.BiliClient.event;

/** 仅在主线程发布。预览只改图标，确认后才改计数；失败时恢复操作前的状态。 */
public final class VideoFavoriteEvent {
    private final long mid;
    private final long aid;
    public final boolean favoured;
    public final boolean pending;
    public final int countDelta;

    public VideoFavoriteEvent(long mid, long aid, boolean before, boolean after, boolean pending) {
        this.mid = mid;
        this.aid = aid;
        this.favoured = after;
        this.pending = pending;
        this.countDelta = pending || before == after ? 0 : (after ? 1 : -1);
    }

    public boolean matches(long account, long video) {
        return mid > 0 && mid == account && aid > 0 && aid == video;
    }
}

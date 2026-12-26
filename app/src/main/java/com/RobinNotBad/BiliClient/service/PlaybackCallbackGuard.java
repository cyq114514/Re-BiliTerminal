package com.RobinNotBad.BiliClient.service;

/**
 * Pure callback-ownership predicate shared by AudioPlayerService's asynchronous native callbacks.
 * A callback may touch service state only when the service is alive, the resolving generation has
 * not rotated, the emitting player is still the current player instance, and it still owns the queue item.
 */
final class PlaybackCallbackGuard {
    private PlaybackCallbackGuard() {
    }

    static boolean owns(boolean destroyed, int callbackGeneration, int currentGeneration,
                        Object callbackPlayer, Object currentPlayer, boolean ownsQueueItem) {
        return !destroyed
                && callbackGeneration == currentGeneration
                && callbackPlayer != null
                && callbackPlayer == currentPlayer
                && ownsQueueItem;
    }
}

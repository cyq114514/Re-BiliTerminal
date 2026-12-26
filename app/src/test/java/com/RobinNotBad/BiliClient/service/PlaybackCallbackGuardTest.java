package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.*;

import org.junit.Test;

public class PlaybackCallbackGuardTest {
    @Test public void requiresLiveServiceSameGenerationSamePlayerAndOwnedItem() {
        Object p1 = new Object();
        Object p2 = new Object();
        assertTrue(PlaybackCallbackGuard.owns(false, 10, 10, p1, p1, true));

        // 源已切换/代次已轮换
        assertFalse(PlaybackCallbackGuard.owns(false, 9, 10, p1, p1, true));
        // 同一代次内已经换了新播放器实例
        assertFalse(PlaybackCallbackGuard.owns(false, 10, 10, p1, p2, true));
        // 当前 player 已摘除（null）时旧回调不能复活
        assertFalse(PlaybackCallbackGuard.owns(false, 10, 10, p1, null, true));
        assertFalse(PlaybackCallbackGuard.owns(false, 10, 10, null, p1, true));
        // 队列条目所有权已失或服务已销毁
        assertFalse(PlaybackCallbackGuard.owns(false, 10, 10, p1, p1, false));
        assertFalse(PlaybackCallbackGuard.owns(true, 10, 10, p1, p1, true));
    }
}

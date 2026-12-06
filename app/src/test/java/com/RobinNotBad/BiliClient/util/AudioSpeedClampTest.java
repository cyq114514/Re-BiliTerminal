package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.service.AudioPlayerService;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 音乐倍速夹取逻辑回归：倍速写入前统一收敛到 0.25~3.0，避免面板之外的极端值
 * （历史遗留偏好、外部注入）传给 ijk 的 setSpeed 导致变速异常。
 */
public class AudioSpeedClampTest {

    @Test
    public void normalSpeedUnchanged() {
        assertEquals(1.0f, AudioPlayerService.clampSpeed(1.0f), 0.0001f);
        assertEquals(1.25f, AudioPlayerService.clampSpeed(1.25f), 0.0001f);
        assertEquals(0.75f, AudioPlayerService.clampSpeed(0.75f), 0.0001f);
    }

    @Test
    public void belowLowerBoundClamped() {
        assertEquals(0.25f, AudioPlayerService.clampSpeed(0.1f), 0.0001f);
        assertEquals(0.25f, AudioPlayerService.clampSpeed(-2f), 0.0001f);
    }

    @Test
    public void aboveUpperBoundClamped() {
        assertEquals(3.0f, AudioPlayerService.clampSpeed(4f), 0.0001f);
        assertEquals(3.0f, AudioPlayerService.clampSpeed(100f), 0.0001f);
    }

    @Test
    public void nanFallsBackToOne() {
        assertEquals(1.0f, AudioPlayerService.clampSpeed(Float.NaN), 0.0001f);
    }

    @Test
    public void boundaryValuesStable() {
        assertEquals(0.25f, AudioPlayerService.clampSpeed(0.25f), 0.0001f);
        assertEquals(3.0f, AudioPlayerService.clampSpeed(3.0f), 0.0001f);
    }
}

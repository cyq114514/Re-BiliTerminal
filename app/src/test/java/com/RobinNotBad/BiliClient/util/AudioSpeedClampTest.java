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

    @Test
    public void exactPresetKeepsFiveOptions() {
        //命中常用档时面板仍是固定 5 档，正常操作路径不变
        assertEquals(5, AudioPlayerService.speedValuesWithCurrent(1.0f).length);
        assertEquals(5, AudioPlayerService.speedValuesWithCurrent(0.75f).length);
    }

    @Test
    public void offPanelValueIsInsertedAndHighlighted() {
        //历史遗留的面板外值要作为一项插入，且高亮就落在它上面——否则按钮显示 0.50x、
        //对话框却高亮 0.75x，用户看到两个不同的倍速（本次修复的核心）。
        float[] with05 = AudioPlayerService.speedValuesWithCurrent(0.5f);
        assertEquals(6, with05.length);
        assertEquals(0.5f, with05[0], 0.0001f); //升序插到最前
        assertEquals(0, AudioPlayerService.speedCheckedIndex(with05, 0.5f));

        float[] with25 = AudioPlayerService.speedValuesWithCurrent(2.5f);
        assertEquals(6, with25.length);
        assertEquals(2.5f, with25[with25.length - 1], 0.0001f); //插到末尾
        assertEquals(with25.length - 1, AudioPlayerService.speedCheckedIndex(with25, 2.5f));
    }

    @Test
    public void checkedIndexMatchesInsertedValueInMiddle() {
        //1.1 落在 1.0 与 1.25 之间，插入后高亮下标应精确指向它
        float[] values = AudioPlayerService.speedValuesWithCurrent(1.1f);
        assertEquals(6, values.length);
        int checked = AudioPlayerService.speedCheckedIndex(values, 1.1f);
        assertEquals(1.1f, values[checked], 0.0001f);
    }

    @Test
    public void outOfRangeHistoryStillHighlightsConsistently() {
        //超界历史值（如 5.0）按 clamp 后的 3.0 插入，高亮也必须用同一口径命中，
        //否则按钮显示异常值时高亮却回落到第 0 档，又对不上
        float cur = 5.0f;
        float[] values = AudioPlayerService.speedValuesWithCurrent(cur);
        int checked = AudioPlayerService.speedCheckedIndex(values, cur);
        assertEquals("应命中插入的 3.0 档，而非回落 0 档的 0.75", 3.0f, values[checked], 0.0001f);
    }
}

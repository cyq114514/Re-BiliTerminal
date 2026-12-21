package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 圆屏播放页横滑规则（含从左往右返回 / 退出）的纯函数测试。 */
public class RoundPlayerUiTest {

    @Test
    public void playPageLeftToRightExits() {
        //播放页从左往右滑 = 返回上一页（退出播放界面）
        assertEquals(RoundPlayerUi.PAGE_EXIT, RoundPlayerUi.swipePage(0, true));
    }

    @Test
    public void playPageRightToLeftOpensLyric() {
        assertEquals(1, RoundPlayerUi.swipePage(0, false));
    }

    @Test
    public void lyricPageRightSwipeReturnsToPlay() {
        assertEquals(0, RoundPlayerUi.swipePage(1, true));
        //歌词页继续左滑不响应，避免误切
        assertEquals(1, RoundPlayerUi.swipePage(1, false));
    }

    @Test
    public void morePageRightSwipeReturnsToPlay() {
        assertEquals(0, RoundPlayerUi.swipePage(2, true));
        //更多页左滑停留在更多页
        assertEquals(2, RoundPlayerUi.swipePage(2, false));
    }

    @Test
    public void crownStepsComeFromScrollPixelsNotRawAxis() {
        //离散步进按「等效滚动 dp」累积，不再直接拿各厂商差异巨大的原始轴值当步数
        assertEquals(96f, RoundPlayerUi.VOLUME_STEP_DP, 0.001f);
        assertEquals(40f, RoundPlayerUi.LIST_STEP_DP, 0.001f);
        //一档音量需要扫过比一行歌词/菜单项更长的距离，避免小角度就走满音量
        assertEquals(true, RoundPlayerUi.VOLUME_STEP_DP > RoundPlayerUi.LIST_STEP_DP);
    }

    @Test
    public void volumeKnobFollowsPercentAndKeepsInsideTrack() {
        assertEquals(5f, RoundPlayerUi.volumeKnobX(100, 0, 5f), 0.001f);
        assertEquals(50f, RoundPlayerUi.volumeKnobX(100, 50, 5f), 0.001f);
        assertEquals(95f, RoundPlayerUi.volumeKnobX(100, 100, 5f), 0.001f);
        //越界百分比夹取；0 宽度不除零
        assertEquals(5f, RoundPlayerUi.volumeKnobX(100, -20, 5f), 0.001f);
        assertEquals(95f, RoundPlayerUi.volumeKnobX(100, 150, 5f), 0.001f);
        assertEquals(0f, RoundPlayerUi.volumeKnobX(0, 50, 5f), 0.001f);
    }

    @Test
    public void nextGainStepsByOneSystemLevelAndClamps() {
        //表冠一格 = 系统媒体音量一档（默认 15 档），不再是软件增益 1%
        assertEquals(0.6f, RoundPlayerUi.nextGain(0.5f, 1), 0.0001f);
        assertEquals(0.47f, RoundPlayerUi.nextGain(0.5f, -1), 0.0001f);
        assertEquals(1f, RoundPlayerUi.nextGain(0.99f, 5), 0.0001f);
        assertEquals(0f, RoundPlayerUi.nextGain(0.01f, -5), 0.0001f);
    }
}

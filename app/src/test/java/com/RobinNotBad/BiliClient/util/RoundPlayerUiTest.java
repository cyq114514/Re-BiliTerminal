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
    public void standardCrownKeepsOneDetentAndRetainsFractionalMotion() {
        RoundPlayerUi.CrownSteps steps = new RoundPlayerUi.CrownSteps();
        assertEquals(1, steps.take(1f, 1f, false, 0, RoundPlayerUi.CrownTarget.LIST));
        assertEquals(-1, steps.take(-1f, 1f, false, 1, RoundPlayerUi.CrownTarget.LIST));
        assertEquals(1, steps.take(1f, 1f, false, 2, RoundPlayerUi.CrownTarget.VOLUME));
        assertEquals(0, steps.take(-1f, .5f, false, 3, RoundPlayerUi.CrownTarget.VOLUME));
        assertEquals(-1, steps.take(-1f, .5f, false, 4, RoundPlayerUi.CrownTarget.VOLUME));
    }

    @Test
    public void mouseStyleBurstCannotSkipVolumeLevelsOrQueueOldSteps() {
        RoundPlayerUi.CrownSteps steps = new RoundPlayerUi.CrownSteps();
        assertEquals(1, steps.take(20f, 1f, true, 0, RoundPlayerUi.CrownTarget.VOLUME));
        for (int time = 1; time < 120; time++) {
            assertEquals(0, steps.take(1f, 1f, true, time, RoundPlayerUi.CrownTarget.VOLUME));
        }
        assertEquals(-1, steps.take(-8f, 1f, true, 120, RoundPlayerUi.CrownTarget.VOLUME));
        assertEquals(-1, steps.take(-1f, 1f, true, 300, RoundPlayerUi.CrownTarget.VOLUME));
        steps.reset();
        assertEquals(1, steps.take(1f, 1f, true, 301, RoundPlayerUi.CrownTarget.VOLUME));
    }

    @Test
    public void moreVerticalDragCannotTurnIntoHorizontalPaging() {
        assertEquals(true, RoundMorePage.startsVerticalDrag(4f, 41f, 1f));
        assertEquals(false, RoundPlayerUi.isPageSwipe(70f, 41f, 1f, true));
        assertEquals(false, RoundMorePage.startsVerticalDrag(35f, 11f, 1f));
        assertEquals(true, RoundPlayerUi.isPageSwipe(70f, 11f, 1f, false));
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

    @Test
    public void lyricSwipeAccumulatesSubLineMotionAndKeepsDirection() {
        RoundPlayerUi.LyricSwipe swipe = new RoundPlayerUi.LyricSwipe();
        float step = RoundPlayerUi.LYRIC_SWIPE_STEP_DP; //density=1 时每 24px 一行
        assertEquals(0, swipe.take(step - 1f, 1f));
        assertEquals(1, swipe.take(2f, 1f));       //余量 1px 继续累积
        assertEquals(1f, swipe.remainder(), 0.001f);
        assertEquals(0, swipe.take(-(step - 1f), 1f));
        assertEquals(-1, swipe.take(-2f, 1f));     //下滑回看前面的歌词
        assertEquals(2, swipe.take(step * 2f, 1f)); //快速大幅上滑一次多行
        swipe.reset();
        assertEquals(1, swipe.take(step, 1f));
    }

    @Test
    public void seekHintShowsCurrentTimeAndDuration() {
        assertEquals("0:00", RoundPlayerUi.formatTime(0));
        assertEquals("1:23", RoundPlayerUi.formatTime(83_000));
        assertEquals("0:00", RoundPlayerUi.formatTime(-60_000));
        assertEquals("1:23 / 3:45", RoundPlayerUi.seekHintText(83_000, 225_000));
        assertEquals("1:23", RoundPlayerUi.seekHintText(83_000, 0));
        assertEquals("1:23", RoundPlayerUi.seekHintText(83_000, -1));
    }

    @Test
    public void logicalLineRangeFindsFocusedLine() {
        CharSequence text = "第一行\n第二行\n第三行";
        int[] first = RoundPlayerUi.logicalLineRange(text, 0);
        assertEquals(0, first[0]);
        assertEquals(3, first[1]);
        int[] second = RoundPlayerUi.logicalLineRange(text, 1);
        assertEquals(4, second[0]);
        assertEquals(7, second[1]);
        int[] last = RoundPlayerUi.logicalLineRange(text, 2);
        assertEquals(8, last[0]);
        assertEquals(11, last[1]);
        //越界行钳到末行/首行，空文本返回空区间
        assertEquals(8, RoundPlayerUi.logicalLineRange(text, 9)[0]);
        assertEquals(0, RoundPlayerUi.logicalLineRange(text, -2)[0]);
        int[] empty = RoundPlayerUi.logicalLineRange("", 3);
        assertEquals(0, empty[0]);
        assertEquals(0, empty[1]);
    }

    @Test
    public void coverSpinIsSlowAndSteady() {
        //封面 12 秒转一圈，慢速匀速；改快会导致手表上眩晕、改慢失去旋转感
        assertEquals(12000L, RoundPlayerUi.COVER_SPIN_MS);
    }

    @Test
    public void moreButtonSortHoldIsFiveSeconds() {
        //长按「更多」按钮 5 秒进入排序设置
        assertEquals(5000L, RoundPlayerUi.MORE_SORT_HOLD_MS);
    }
}

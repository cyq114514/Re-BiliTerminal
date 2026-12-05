package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 搜索接口时长文本 → 秒。
 *
 * <p>搜索接口给的是 "MM:SS" / "HH:MM:SS"，进卡片前必须换成 VideoCard.duration 的秒，
 * 否则时长角标会显示成原始文本或 0；解析失败一律回 0（卡片角标隐藏）。
 */
@RunWith(RobolectricTestRunner.class)
public class SearchDurationTest {

    @Test
    public void parsesMinuteSecond() {
        assertEquals(754, SearchApi.parseDurationSeconds("12:34"));
        assertEquals(59, SearchApi.parseDurationSeconds("0:59"));
    }

    @Test
    public void parsesHourMinuteSecond() {
        assertEquals(3723, SearchApi.parseDurationSeconds("1:02:03"));
    }

    @Test
    public void parsesBareSeconds() {
        assertEquals(1234, SearchApi.parseDurationSeconds("1234"));
    }

    @Test
    public void invalidOrMissingFallsBackToZero() {
        assertEquals(0, SearchApi.parseDurationSeconds(null));
        assertEquals(0, SearchApi.parseDurationSeconds(""));
        assertEquals(0, SearchApi.parseDurationSeconds("12:ab"));
        assertEquals(0, SearchApi.parseDurationSeconds("1:2:3:4"));
    }
}
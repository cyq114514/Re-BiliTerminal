package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 弹幕/评论时间戳正则的守卫测试。
 *
 * <p><b>为什么盯字面量而不是只测行为</b>：ART 的 {@code java.util.regex} 是 ICU 实现，
 * 字符组里出现 {@code [:} 会被当成 POSIX 字符组开头并抛 {@code PatternSyntaxException}
 * （RE 项目 2026-12-04 的线上崩溃，API 34 实测）；JDK 的实现两种写法都接受，
 * 所以「解析 05:30 能出 330 秒」这种用例在 JVM 上永远抓不到回归。
 * 这里直接断言正则里不含 {@code [:}，把约束钉在源码字面量上。
 */
@RunWith(RobolectricTestRunner.class)
public class TimestampRegexGuardTest {

    @Test
    public void danmakuRegexNeverContainsPosixClassPrefix() {
        assertFalse(DanmakuTimestampUtil.TIMESTAMP_REGEX.contains("[:"));
    }

    @Test
    public void replyRegexNeverContainsPosixClassPrefix() {
        assertFalse(ReplyTimestampUtil.TIMESTAMP_REGEX.contains("[:"));
    }

    @Test
    public void danmakuTimestampStillParsesHalfAndFullWidth() {
        assertEquals(330_000L, DanmakuTimestampUtil.parseTimestampMs("空降05:30"));
        assertEquals(330_000L, DanmakuTimestampUtil.parseTimestampMs("坐标 5：30"));
        assertEquals(3_723_000L, DanmakuTimestampUtil.parseTimestampMs("1:02:03"));
        assertEquals(-1L, DanmakuTimestampUtil.parseTimestampMs("比例 90:00"));
    }

    @Test
    public void replyTimestampDecoratesOnlyValidTimes() {
        final int[] seeked = {-1};
        CharSequence text = ReplyTimestampUtil.decorate("前奏 1:23 后面", seconds -> seeked[0] = seconds);
        assertTrue(text instanceof android.text.Spanned);
        android.text.Spanned spanned = (android.text.Spanned) text;
        android.text.style.ClickableSpan[] spans =
                spanned.getSpans(0, spanned.length(), android.text.style.ClickableSpan.class);
        assertEquals(1, spans.length);

        //非法时间（秒 60）不装饰
        CharSequence invalid = ReplyTimestampUtil.decorate("比分 1:60", seconds -> seeked[0] = seconds);
        assertEquals("比分 1:60", invalid.toString());
        assertFalse(invalid instanceof android.text.Spanned);
    }
}

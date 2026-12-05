package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.text.Spanned;
import android.text.style.ClickableSpan;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 评论时间戳识别的纯逻辑回归。
 *
 * <p>规则只有一份（评论区/详情页/私信共用），所以边界必须在这里钉死：
 * 前后紧邻数字不算时间（否则「2026:12」这种年份/编号会被当成 20:26 跳走）、
 * 两段按「分:秒」、三段按「时:分:秒」、只有带回调时才可点。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReplyTimestampLinkerTest {

    private static int countClickable(CharSequence text) {
        return ((Spanned) text).getSpans(0, text.length(), ClickableSpan.class).length;
    }

    @Test
    public void minuteSecondTimestampSeeksToThatPosition() {
        final int[] seeked = {-1};
        CharSequence out = ReplyTimestampLinker.apply("看 12:34 这里", seconds -> seeked[0] = seconds);

        assertEquals("12:34 应折算成 754 秒", 1, countClickable(out));
        ClickableSpan[] spans = ((Spanned) out).getSpans(0, out.length(), ClickableSpan.class);
        spans[0].onClick(null);
        assertEquals(754, seeked[0]);
    }

    @Test
    public void hourMinuteSecondIsConvertedWithHours() {
        final int[] seeked = {-1};
        CharSequence out = ReplyTimestampLinker.apply("从 1:02:03 开始", seconds -> seeked[0] = seconds);

        assertEquals(1, countClickable(out));
        ((Spanned) out).getSpans(0, out.length(), ClickableSpan.class)[0].onClick(null);
        assertEquals("1:02:03 应折算成 3723 秒", 3723, seeked[0]);
    }

    @Test
    public void digitsGluedToTimestampAreNotTreatedAsTime() {
        //年份/编号：前后紧邻数字时必须整段不匹配，否则会被当成 20:26 跳走
        assertEquals("2026:12 不应被识别为时间", 0,
                countClickable(ReplyTimestampLinker.apply("2026:12 版本", s -> {
                })));
        assertEquals("编号 112:34 不应被识别", 0,
                countClickable(ReplyTimestampLinker.apply("112:34", s -> {
                })));
    }

    @Test
    public void withoutCallbackItOnlyHighlights() {
        CharSequence out = ReplyTimestampLinker.apply("看 12:34", null);
        assertTrue("没有跳转语义时仍要高亮", out instanceof Spanned);
        assertEquals("不该产生可点击段", 0, countClickable(out));
        assertEquals(1, ((Spanned) out).getSpans(0, out.length(),
                android.text.style.ForegroundColorSpan.class).length);
    }

    @Test
    public void emptyAndNullSourceAreReturnedAsIs() {
        assertSame(null, ReplyTimestampLinker.apply(null, seconds -> {
        }));
        CharSequence empty = "";
        assertSame("空串不该被复制成新对象", empty, ReplyTimestampLinker.apply(empty, seconds -> {
        }));
    }

    @Test
    public void sourceSpanIsNotReused() {
        //正文可能是被多处共享的 Spannable，apply 必须复制，不能把 span 写回原对象
        android.text.SpannableString original = new android.text.SpannableString("看 12:34");
        CharSequence out = ReplyTimestampLinker.apply(original, seconds -> {
        });
        assertNotNull(out);
        assertEquals("原对象不该被打上 span", 0,
                original.getSpans(0, original.length(), ClickableSpan.class).length
                        + original.getSpans(0, original.length(),
                        android.text.style.ForegroundColorSpan.class).length);
        assertEquals(1, countClickable(out));
    }
}

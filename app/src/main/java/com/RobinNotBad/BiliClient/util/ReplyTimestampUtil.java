package com.RobinNotBad.BiliClient.util;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.view.View;

import androidx.annotation.NonNull;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 评论正文里的时间戳：识别成可点击片段，点了从该时刻起播。
 *
 * <p>只在「视频评论区」启用（调用方判断内容类型），动态/专栏等没有播放上下文的评论区不装饰，
 * 行为与从前完全一致。
 *
 * <p>正则与 {@link DanmakuTimestampUtil} 同一口径：冒号字符组必须写成 {@code [：:]}——
 * ART 上的 {@code [:：]} 会被 ICU 当成 POSIX 字符组开头而抛 {@code PatternSyntaxException}。
 */
public final class ReplyTimestampUtil {

    public interface Listener {
        void onSeekToTime(int seconds);
    }

    /** 最多匹配到 24 小时，超出按普通文本处理（与弹幕时间戳的上限一致） */
    private static final int MAX_SECONDS = 24 * 3600;

    /** 分钟位放宽到 3 位：长视频的进度常写成 100:30 这种 */
    private static final String COLON = "[：:]";
    static final String TIMESTAMP_REGEX =
            "(?<![\\d:])(\\d{1,3})" + COLON + "(\\d{1,2})(?:" + COLON + "(\\d{1,2}))?(?![\\d:])";

    private static volatile Pattern pattern;
    private static volatile boolean patternReady;

    private ReplyTimestampUtil() {
    }

    /**
     * 延迟编译 + 失败兜底：正则编不过只让「时间戳不可点」失效，不能让类初始化失败
     * （detail 见 {@link DanmakuTimestampUtil}）。
     */
    private static Pattern pattern() {
        if (patternReady) return pattern;
        synchronized (ReplyTimestampUtil.class) {
            if (!patternReady) {
                try {
                    pattern = Pattern.compile(TIMESTAMP_REGEX);
                } catch (Throwable t) {
                    Logu.e("ReplyTimestampUtil", "时间戳正则编译失败：" + t);
                    pattern = null;
                }
                patternReady = true;
            }
            return pattern;
        }
    }

    /**
     * 把文本里所有合法时间点变成可点击片段。
     *
     * @param text     评论正文
     * @param listener 点击回调（秒）
     * @return 装饰后的文本；没有命中原样返回，避免无谓的 Spannable 分配
     */
    public static CharSequence decorate(CharSequence text, Listener listener) {
        if (text == null || text.length() == 0 || listener == null) return text;
        Pattern p = pattern();
        if (p == null) return text;
        String raw = text.toString();
        Matcher matcher = p.matcher(raw);
        SpannableStringBuilder builder = null;
        while (matcher.find()) {
            int seconds = toSeconds(matcher);
            if (seconds < 0) continue;
            if (builder == null) builder = new SpannableStringBuilder(raw);
            builder.setSpan(new TimestampSpan(seconds, listener), matcher.start(), matcher.end(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return builder == null ? text : builder;
    }

    /** 命中的分/秒必须合法（分秒 &le; 59）；非法返回 -1 */
    private static int toSeconds(Matcher matcher) {
        try {
            int hour;
            int minute;
            int second;
            if (matcher.group(3) != null) {
                hour = Integer.parseInt(matcher.group(1));
                minute = Integer.parseInt(matcher.group(2));
                second = Integer.parseInt(matcher.group(3));
            } else {
                hour = 0;
                minute = Integer.parseInt(matcher.group(1));
                second = Integer.parseInt(matcher.group(2));
            }
            if (minute > 59 || second > 59) return -1;
            int total = hour * 3600 + minute * 60 + second;
            if (total <= 0 || total > MAX_SECONDS) return -1;
            return total;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 时间戳样式：不加下划线、不改颜色，避免把正常评论弄成一片"链接" */
    private static final class TimestampSpan extends ClickableSpan {
        private final int seconds;
        private final Listener listener;

        TimestampSpan(int seconds, Listener listener) {
            this.seconds = seconds;
            this.listener = listener;
        }

        @Override
        public void onClick(@NonNull View widget) {
            listener.onSeekToTime(seconds);
        }

        @Override
        public void updateDrawState(@NonNull TextPaint ds) {
            //保持正文原样：只加可点区域
            ds.setUnderlineText(false);
        }
    }
}

package com.RobinNotBad.BiliClient.util;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.view.View;

import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 评论里的时间戳识别（1.4.5）：把 {@code 12:34} / {@code 1:02:03} 高亮出来，
 * 视频评论里还能点一下直接跳到对应播放位置。
 *
 * <p>为什么单独抽一个类：评论区、详情页、私信都会渲染评论正文，规则必须只有一份；
 * 正则用「前后都不是数字」做边界，避免把 {@code 2026:12} 这种年份/编号误判成时间。
 */
public final class ReplyTimestampLinker {

    /** 1:02 / 01:02:03，前后不能紧邻数字 */
    private static final Pattern TIMESTAMP = Pattern.compile("(?<!\\d)(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?!\\d)");

    private ReplyTimestampLinker() {
    }

    public interface OnSeek {
        /** @param seconds 目标播放位置（秒） */
        void onSeek(int seconds);
    }

    /**
     * 给正文加高亮与点击。不可变字符串（String）会先复制成 Spannable 再返回，
     * 已经是 Spannable 的正文同样是复制后返回——不复用原对象，避免把 span 写进调用方的共享文本。
     *
     * @param onSeek 为 null 时只高亮不可点（文章/动态评论没有"跳到视频位置"的语义）
     */
    public static CharSequence apply(CharSequence source, final OnSeek onSeek) {
        if (source == null || source.length() == 0) return source;
        final SpannableStringBuilder builder = new SpannableStringBuilder(source);
        final String plain = builder.toString();
        Matcher matcher = TIMESTAMP.matcher(plain);
        int color = ThemeManager.getPrimary();
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            if (start < 0 || end > plain.length() || start >= end) continue;
            builder.setSpan(new ForegroundColorSpan(color), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (onSeek != null) {
                final int seconds = toSeconds(matcher);
                if (seconds < 0) continue;
                builder.setSpan(new ClickableSpan() {
                    @Override
                    public void onClick(View widget) {
                        onSeek.onSeek(seconds);
                    }

                    @Override
                    public void updateDrawState(TextPaint ds) {
                        super.updateDrawState(ds);
                        ds.setUnderlineText(false);
                    }
                }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return builder;
    }

    /** 把匹配到的片段折算成秒；两段时第一段是分钟（允许 >59，如 90:00），三段是时:分:秒 */
    private static int toSeconds(Matcher matcher) {
        try {
            int first = Integer.parseInt(matcher.group(1));
            int second = Integer.parseInt(matcher.group(2));
            String thirdGroup = matcher.group(3);
            if (thirdGroup != null) {
                //时:分:秒 —— group3 是秒
                return first * 3600 + second * 60 + Integer.parseInt(thirdGroup);
            }
            //分:秒
            return first * 60 + second;
        } catch (Exception e) {
            return -1;
        }
    }
}

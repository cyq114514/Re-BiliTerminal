package com.RobinNotBad.BiliClient.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从弹幕文本里解析可跳转的时间点（「空降」类弹幕）。
 *
 * <p>弹幕里常见的写法：{@code 空降05:30}、{@code 空降成功 1:02:33}、{@code 坐标 3：20}（全角冒号）。
 * 这里只负责"这段文本里有没有一个像时间点的 mm:ss / h:mm:ss"，不问它是不是真的在说空降——
 * 用户点了才跳，点错也只是跳一次位置，不需要额外的语义判断。
 *
 * <p>两条边界：
 * <ul>
 *   <li>数字两侧不能紧邻其他数字，避免把 {@code x1:23}（倍速/比例）里的片段当时间；</li>
 *   <li>分与秒都必须 &le; 59，否则按比例/比分处理（{@code 90:00} 这种不走 mm:ss 写法）。</li>
 * </ul>
 */
public class DanmakuTimestampUtil {

    /** 允许的最大跳转目标：24 小时，防脏数据导致 seek 到一个离谱的位置 */
    private static final long MAX_SECONDS = 24 * 3600L;

    /**
     * 冒号字符组：半角 {@code :} 与全角 {@code ：}。
     *
     * <p><b>全角必须写在最前面，顺序不能反。</b> Android 的 {@code java.util.regex} 是 ICU 实现：
     * 字符组里一旦出现 {@code [:} 这组相邻字符，ICU 会把它当成 POSIX 字符组/Unicode 属性的开头，
     * 一路往后找 {@code :]} 收尾，找不到就抛 {@code PatternSyntaxException: Incorrect Unicode property}。
     * 写成 {@code [：:]} 则正常（来源：RE 项目 2026-12-04 线上崩溃，API 34 实测）。
     *
     * <p>JDK 的实现接受 {@code [:：]} 这种写法，所以编译与 JVM 单测都发现不了，
     * 只能靠 {@code DanmakuTimestampUtilTest} 盯住字面量。
     */
    private static final String COLON = "[：:]";

    /** 时间点正则；{@code (?<!\d)} / {@code (?!\d)} 保证匹配到的不是更长数字的一部分 */
    static final String TIMESTAMP_REGEX =
            "(?<!\\d)(\\d{1,2})\\s*" + COLON + "\\s*(\\d{1,2})(?:\\s*" + COLON + "\\s*(\\d{1,2}))?(?!\\d)";

    private static volatile Pattern timePattern;
    private static volatile boolean timePatternReady;

    private DanmakuTimestampUtil() {
    }

    /**
     * 取编译好的正则；编译失败返回 null。
     *
     * <p>不在静态字段初始化里直接 compile：正则只要编不过，本类就会变成 erroneous 类，
     * 第一次调用抛 {@code ExceptionInInitializerError}、之后每次访问抛 {@code NoClassDefFoundError}，
     * 整个播放页只要碰一下「点弹幕跳转」就崩。延迟 + 兜底之后，最坏情况只是时间戳不再识别。
     */
    private static Pattern timePattern() {
        if (timePatternReady) return timePattern;
        synchronized (DanmakuTimestampUtil.class) {
            if (!timePatternReady) {
                try {
                    timePattern = Pattern.compile(TIMESTAMP_REGEX);
                } catch (Throwable t) {
                    //这里必须 catch Throwable：PatternSyntaxException 之外还可能是 ICU 的其他运行时异常
                    Logu.e("DanmakuTimestampUtil", "时间戳正则编译失败：" + t);
                    timePattern = null;
                }
                timePatternReady = true;
            }
            return timePattern;
        }
    }

    /**
     * 解析弹幕文本里的第一个时间点。
     *
     * @return 毫秒位置；文本里没有合法时间点时返回 -1
     */
    public static long parseTimestampMs(String text) {
        if (text == null || text.isEmpty()) return -1;
        Pattern pattern = timePattern();
        if (pattern == null) return -1;
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            try {
                int hour = 0;
                int minute;
                int second;
                if (matcher.group(3) != null) {
                    //h:mm:ss
                    hour = Integer.parseInt(matcher.group(1));
                    minute = Integer.parseInt(matcher.group(2));
                    second = Integer.parseInt(matcher.group(3));
                } else {
                    //mm:ss
                    minute = Integer.parseInt(matcher.group(1));
                    second = Integer.parseInt(matcher.group(2));
                }
                if (minute > 59 || second > 59) continue;
                long totalSeconds = hour * 3600L + minute * 60L + second;
                if (totalSeconds <= 0 || totalSeconds > MAX_SECONDS) continue;
                return totalSeconds * 1000L;
            } catch (NumberFormatException ignored) {
                //理论上不会发生（正则已限定 1-2 位数字），保险起见继续找下一个
            }
        }
        return -1;
    }

    /** 文本里是否含可跳转的时间点 */
    public static boolean hasTimestamp(String text) {
        return parseTimestampMs(text) > 0;
    }
}

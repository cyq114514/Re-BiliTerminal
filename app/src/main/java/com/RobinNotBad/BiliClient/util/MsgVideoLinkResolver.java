package com.RobinNotBad.BiliClient.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 私信文本里的 B 站视频链接识别（用户反馈「私信的视频链接、BV号点击可跳视频详情」）。
 *
 * <p>私信文本消息里常见的视频形态：
 * <ul>
 *   <li>{@code https://www.bilibili.com/video/BV1xx411c7mD}（可带 {@code ?p=}、{@code /} 等后缀）</li>
 *   <li>{@code https://b23.tv/xxxxxx} 短链——无法离线解析出 BV/av，仍交给浏览器，不在本类处理</li>
 *   <li>裸 {@code BV1xx411c7mD} / {@code av170001}</li>
 * </ul>
 * 命中时返回 {@link Result} 供点击直接走应用内 {@code enterVideoDetailPage}，
 * 未命中返回 null，由调用方保留原来的「复制 / 浏览器跳转」对话框。
 *
 * <p>纯逻辑、不依赖 Android View，供 JVM 单测钉死。
 */
public final class MsgVideoLinkResolver {

    /** BVID：BV + 10 位字母数字（B站当前 BV 号固定 12 字符）。 */
    private static final Pattern P_BVID = Pattern.compile("(BV[0-9A-Za-z]{10})");
    /** av 号：av + 数字。 */
    private static final Pattern P_AVID = Pattern.compile("(?i)av(\\d{1,12})");

    private MsgVideoLinkResolver() { }

    public static final class Result {
        /** 视频 BV 号；null 表示用 aid 跳转。 */
        public final String bvid;
        /** 视频 aid；<=0 且 bvid 为空时为无效结果。 */
        public final long aid;

        private Result(String bvid, long aid) {
            this.bvid = bvid;
            this.aid = aid;
        }

        public boolean isBvid() { return bvid != null && !bvid.isEmpty(); }
    }

    /**
     * 从一段文本里解析出可跳转的视频目标；优先 BV 号，其次 av 号，都没有返回 null。
     * 大小写敏感：BVID 必须大写 BV 前缀（B站规范），av 号前缀大小写通吃。
     */
    public static Result resolve(String text) {
        if (text == null || text.isEmpty()) return null;
        Matcher bv = P_BVID.matcher(text);
        if (bv.find()) return new Result(bv.group(1), 0);
        Matcher av = P_AVID.matcher(text);
        if (av.find()) {
            try {
                long aid = Long.parseLong(av.group(1));
                if (aid > 0) return new Result(null, aid);
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }
}

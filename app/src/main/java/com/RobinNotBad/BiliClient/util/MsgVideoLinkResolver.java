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

    //审查修复：裸 BV/av 必须独立成词，否则 nav12345 / sav7788 / xxBV1xx411c7mD 这类
    //普通文本会被误判成视频链接高亮并跳转到无关视频。前后用字母数字否定环视夹住，
    //av 前缀大小写通吃（B站规范小写，但兼容大写输入），避免误伤又不过度收紧。
    //注意：与 PrivateMsgAdapter.URL_PATTERN 里的 BV/av 分支保持同一套边界，防止「高亮了却点不动」。
    /** BVID：BV + 10 位字母数字（B站当前 BV 号固定 12 字符），须独立成词。 */
    private static final Pattern P_BVID = Pattern.compile("(?<![A-Za-z0-9])(BV[0-9A-Za-z]{10})(?![A-Za-z0-9])");
    /** av 号：av + 数字，须独立成词。 */
    private static final Pattern P_AVID = Pattern.compile("(?<![A-Za-z0-9])(?i:av)(\\d{1,12})(?![A-Za-z0-9])");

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

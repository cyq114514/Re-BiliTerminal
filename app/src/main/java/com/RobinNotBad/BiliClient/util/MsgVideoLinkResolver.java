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

    /** 普通链接的安全提示文案：不明链接可能是钓鱼/诈骗，弹窗醒目提示。 */
    public static final String WARN_UNKNOWN_LINK = "请勿相信任何不明链接，避免上当受骗";
    /** 普通链接弹窗动作：用浏览器打开。 */
    public static final String ACTION_OPEN_BROWSER = "用浏览器打开";
    /** 视频链接弹窗动作：跳应用内视频详情。 */
    public static final String ACTION_GO_WATCH = "去看看";
    /** 两类弹窗的取消动作。 */
    public static final String ACTION_CANCEL = "取消";
    /** 视频标题请求失败时的兜底标题。 */
    public static final String VIDEO_TITLE_FALLBACK = "视频";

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

    /**
     * 是否为可离线识别的视频链接（弹窗走「显示标题 + 去看看」流程）。
     *
     * <p>判定等价于 {@link #resolve(String)} 命中：完整的 bilibili 视频 URL、裸 BV/av 号都算；
     * b23.tv 短链无法离线拿到 BV/av（需要重定向解析），归为普通链接走浏览器打开，
     * 这样既安全又避免为了显示标题而额外请求网络。纯函数供单测。
     */
    public static boolean isVideoLink(String text) {
        return resolve(text) != null;
    }

    /**
     * 私信链接文字的强调色。
     *
     * <p><b>为什么不能直接用主题强调色</b>：自己发送的气泡底色就是
     * {@code ThemeManager.getPrimary()}，正文用 {@code getOnPrimary()} 反白；若链接也用
     * primary 上色，在「自己发的消息」里链接文字与气泡底色同色，只剩一条下划线，
     * 用户反馈为「隐身」。因此链接色必须与主题强调色错开。
     *
     * <p>取三级强调色 tertiary（MD3 语义：色相相对 primary 偏移 60°、彩度折半，
     * 即「与 primary 可区分的第二类强调」）。极端自定义主题下 tertiary 若退化到与
     * primary 同色，用固定高对比亮青兜底，保证任何主题下链接都可见。
     *
     * @param primary  主题强调色（自己气泡底色）
     * @param tertiary 三级强调色
     * @return 链接文字色，恒不等于 primary
     */
    public static int pickLinkColor(int primary, int tertiary) {
        if ((primary & 0x00FFFFFF) == (tertiary & 0x00FFFFFF)) {
            return 0xFF4FC3F7; // 固定亮青兜底，避免与主题色同色而隐身
        }
        return tertiary;
    }
}

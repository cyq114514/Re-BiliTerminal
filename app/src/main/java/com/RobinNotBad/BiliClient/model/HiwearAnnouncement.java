package com.RobinNotBad.BiliClient.model;

/**
 * HiWear 论坛帖子形式的公告（解析自 ForumCopilot {@code getThread} 返回的公告楼层）。
 *
 * <p>正文约定见 {@code com.RobinNotBad.BiliClient.util.HiwearAnnouncementParser}：顶部是【公告类型】【发布时间】等字段行，
 * 末尾是「公告编号：xxx」「最后更新：xxx」，中间是正文。
 */
public class HiwearAnnouncement {

    /** 公告帖所在主题 id（anonymous getThread 的 topicId）。 */
    public long topicId;
    /** 公告楼层（帖子）id。 */
    public long postId;
    /** 公告楼层时间戳（毫秒）。 */
    public long timestamp;
    /** 楼层实际发布人的 HiWear 用户名（用于白名单过滤）。 */
    public String authorName = "";
    /** 楼层序号（1 为首楼）。 */
    public int floor;
    public int likes, attachmentCount;
    public boolean ambiguousTier, typeSeen, statusSeen;

    public final java.util.List<String> shares = new java.util.ArrayList<>();
    public final java.util.List<String> files = new java.util.ArrayList<>();

    private static boolean visibleText(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)
                    && !Character.isISOControl(c) && Character.getType(c) != Character.FORMAT) return true;
        }
        return false;
    }

    public boolean eligible(String tier) {
        return formatValid && visibleText(title) && visibleText(body) && visibleText(number)
                && !ambiguousTier && tier.equals(type)
                && (!statusSeen || "有效".equals(status)) && timestamp > 0
                && postId > 0 && floor > 0 && floor <= 10000000;
    }

    /** 是否严格匹配公告格式（含「【公告】标题」行且带「公告编号」），不匹配的不算公告。 */
    public boolean formatValid;

    /** 正文第一行的「【公告】xxx」里的 xxx；缺失时退回帖子标题。 */
    public String title = "";
    public String type = "";
    public String publishTime = "";
    public String author = "";
    public String scope = "";
    public String status = "";
    public String number = "";
    public String updatedAt = "";
    /** 已剥掉 BBCode 的正文（不含字段行）。 */
    public String body = "";
    /** 是否有可展示的内容（空帖不展示）。 */
    public boolean hasContent() {
        return (body != null && !body.isEmpty()) || (number != null && !number.isEmpty())
                || (title != null && !title.isEmpty());
    }
    /** 标题：统一前缀 + 公告标题。 */
    public String displayTitle() {
        if (title == null || title.isEmpty()) return "公告";
        return "公告 · " + title;
    }

    /** 正文自报署名，仅供阅读，不用于身份筛选。 */
    public String displayAuthor() {
        if (author != null && !author.trim().isEmpty()) return author.trim();
        return "";
    }

    /** 公告页展示文本：元数据行 + 正文 + 编号与更新时间。 */
    public String toDetailText() {
        StringBuilder sb = new StringBuilder();
        if (type != null && !type.isEmpty()) sb.append("【").append(type).append("】");
        if (scope != null && !scope.isEmpty()) {
            if (sb.length() > 0) sb.append("  ");
            sb.append("适用版本：").append(scope);
        }
        if (publishTime != null && !publishTime.isEmpty()) {
            if (sb.length() > 0) sb.append("\n");
            sb.append("发布时间：").append(publishTime);
        }
        String publisher = displayAuthor();
        if (!publisher.isEmpty()) {
            if (sb.length() > 0) sb.append("\n");
            sb.append("正文署名：").append(publisher);
        }
        if (status != null && !status.isEmpty()) {
            if (sb.length() > 0) sb.append("\n");
            sb.append("公告状态：").append(status);
        }
        if (sb.length() > 0 && body != null && !body.isEmpty()) sb.append("\n\n");
        if (body != null) sb.append(body);
        if (number != null && !number.isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("公告编号：").append(number);
        }
        if (updatedAt != null && !updatedAt.isEmpty()) {
            if (sb.length() > 0) sb.append(number != null && !number.isEmpty() ? "\n" : "\n\n");
            sb.append("最后更新：").append(updatedAt);
        }
        return sb.toString().trim();
    }
}

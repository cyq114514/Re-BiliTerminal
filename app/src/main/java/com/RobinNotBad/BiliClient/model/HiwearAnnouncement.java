package com.RobinNotBad.BiliClient.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * HiWear 论坛帖子形式的公告（解析自 ForumCopilot {@code getThread} 返回的公告楼层）。
 *
 * <p>正文约定见 {@code HiWearAnnouncementParser}：顶部是【公告类型】【发布时间】等字段行，
 * 末尾是「公告编号：xxx」「最后更新：xxx」，中间是正文。
 */
public class HiwearAnnouncement implements Serializable {
    private static final long serialVersionUID = 1L;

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

    /** 楼层点赞数（getThread 返回，游客也能看到）。 */
    public int likeCount = 0;
    /** 当前登录用户是否已点赞该楼层（未登录时恒为 false）。 */
    public boolean isLiked = false;
    /** 当前登录用户是否可点赞该楼层（未登录或无权限时为 false）。 */
    public boolean canLike = false;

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
    /** 公告附带的附件与正文里的下载链接（按出现顺序，已去重）。 */
    public final List<Attachment> attachments = new ArrayList<>();

    /** 一个公告附件：HiWear 楼层附件，或正文里提取出的可下载链接。 */
    public static class Attachment implements Serializable {
        private static final long serialVersionUID = 1L;

        /** HiWear 附件 id（链接类型为空）。 */
        public String id = "";
        /** 展示名：附件原始文件名，或链接的文件名/地址。 */
        public String name = "";
        /** 接口直接给出的下载地址（游客可能为空）。 */
        public String url = "";
        /** 图片缩略图地址（游客可见，用作图片类附件的兜底下载地址）。 */
        public String thumbnailUrl = "";
        /** 字节数；0 表示未知。 */
        public long size = 0L;
        public boolean isImage = false;
        /** 是否是从正文中提取的链接（而非 HiWear 楼层附件）。 */
        public boolean isLink = false;

        /** 实际下载地址：优先接口 url，其次图片缩略图，最后按附件 id 拼 XenForo 直链。 */
        public String downloadUrl() {
            if (url != null && !url.trim().isEmpty()) return url.trim();
            if (isImage && thumbnailUrl != null && !thumbnailUrl.trim().isEmpty()) {
                return thumbnailUrl.trim();
            }
            if (id != null && !id.trim().isEmpty()) {
                return "https://bbs.hiwear.net/attachments/" + id.trim() + "/";
            }
            return "";
        }

        public String displayName() {
            if (name != null && !name.trim().isEmpty()) return name.trim();
            String link = downloadUrl();
            if (link.isEmpty()) return "附件";
            int slash = link.lastIndexOf('/');
            String tail = slash >= 0 ? link.substring(slash + 1) : link;
            return tail.isEmpty() ? link : tail;
        }

        public String displaySize() {
            if (size <= 0) return "";
            if (size < 1024) return size + " B";
            double kb = size / 1024.0;
            if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb);
            return String.format(java.util.Locale.US, "%.1f MB", kb / 1024.0);
        }
    }

    /**
     * 去重键：同一份公告只弹一次。优先用公告编号，缺编号时退回主题 + 正文/更新时间的指纹。
     */
    public String readKey() {
        if (number != null && !number.isEmpty()) return "n:" + number;
        return "h:" + topicId + ":" + (updatedAt == null ? "" : updatedAt)
                + ":" + (body == null ? 0 : body.hashCode());
    }

    /** 状态为「已结束 / 失效 / 过期 / 作废」时不再自动弹窗（手动查看仍展示）。 */
    public boolean isEnded() {
        if (status == null) return false;
        String s = status.replace(" ", "");
        // 精确匹配常见状态词，避免「尚未失效」「未过期」被 contains 误判为已结束
        return s.contains("已结束") || s.equals("结束")
                || s.contains("已失效") || s.equals("失效")
                || s.contains("已过期") || s.equals("过期")
                || s.contains("已作废") || s.equals("作废");
    }

    /** 是否有可展示的内容（全是空字段的空帖不弹）。 */
    public boolean hasContent() {
        return (body != null && !body.isEmpty()) || (number != null && !number.isEmpty())
                || (title != null && !title.isEmpty());
    }

    /** 公告在 HiWear 论坛的原文地址：优先按楼层直达，缺楼层 id 时退回主题页。 */
    public String originalUrl() {
        if (postId > 0) return "https://bbs.hiwear.net/posts/" + postId + "/";
        if (topicId > 0) return "https://bbs.hiwear.net/threads/" + topicId + "/";
        return "";
    }

    /** 弹窗标题：统一前缀 + 公告标题。 */
    public String displayTitle() {
        if (title == null || title.isEmpty()) return "公告";
        return "公告 · " + title;
    }

    /** 列表/详情展示的发布人：优先正文里的【发布人】，没写时退回楼层实际作者。 */
    public String displayAuthor() {
        if (author != null && !author.trim().isEmpty()) return author.trim();
        return authorName == null ? "" : authorName.trim();
    }

    /** 弹窗 / 公告页展示文本：元数据行 + 正文 + 编号与更新时间。 */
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
            sb.append("发布人：").append(publisher);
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
        if (!attachments.isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("附件：");
            for (Attachment attachment : attachments) {
                if (attachment == null) continue;
                sb.append("\n· ").append(attachment.displayName());
                String sizeText = attachment.displaySize();
                if (!sizeText.isEmpty()) sb.append("（").append(sizeText).append("）");
            }
        }
        if (updatedAt != null && !updatedAt.isEmpty()) {
            if (sb.length() > 0) sb.append(number != null && !number.isEmpty() ? "\n" : "\n\n");
            sb.append("最后更新：").append(updatedAt);
        }
        return sb.toString().trim();
    }
}

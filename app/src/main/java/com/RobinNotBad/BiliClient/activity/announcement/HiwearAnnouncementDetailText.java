package com.RobinNotBad.BiliClient.activity.announcement;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AlignmentSpan;
import android.text.style.StyleSpan;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

/**
 * 公告详情正文排版：公告类型单独成行并居中，其余元数据与正文左对齐。
 * 附件已由详情页的附件区（预览图 + 下载按钮）呈现，这里不再重复列出文本清单。
 */
public final class HiwearAnnouncementDetailText {
    private HiwearAnnouncementDetailText() {
    }

    public static CharSequence format(HiwearAnnouncement announcement) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (announcement == null) return sb;

        String type = announcement.type == null ? "" : announcement.type.trim();
        if (!type.isEmpty()) {
            int start = sb.length();
            sb.append("【").append(type).append("】").append("\n");
            int end = sb.length();
            sb.setSpan(new AlignmentSpan.Standard(android.text.Layout.Alignment.ALIGN_CENTER),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new StyleSpan(android.graphics.Typeface.BOLD),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        appendLine(sb, "适用版本：", announcement.scope);
        appendLine(sb, "发布时间：", announcement.publishTime);
        appendLine(sb, "发布人：", announcement.displayAuthor());
        appendLine(sb, "公告状态：", announcement.status);

        if (announcement.body != null && !announcement.body.isEmpty()) {
            if (sb.length() > 0 && !endsWithBlankLine(sb)) sb.append("\n");
            sb.append(announcement.body);
        }

        if (announcement.number != null && !announcement.number.isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("公告编号：").append(announcement.number);
        }
        if (announcement.updatedAt != null && !announcement.updatedAt.isEmpty()) {
            if (sb.length() > 0) sb.append("\n");
            sb.append("最后更新：").append(announcement.updatedAt);
        }
        return sb;
    }

    private static void appendLine(SpannableStringBuilder sb, String label, String value) {
        if (value == null || value.trim().isEmpty()) return;
        if (sb.length() > 0) sb.append("\n");
        sb.append(label).append(value.trim());
    }

    private static boolean endsWithBlankLine(CharSequence text) {
        return text.length() >= 2
                && text.charAt(text.length() - 1) == '\n'
                && text.charAt(text.length() - 2) == '\n';
    }
}

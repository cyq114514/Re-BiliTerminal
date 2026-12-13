package com.RobinNotBad.BiliClient.activity.message;

import com.RobinNotBad.BiliClient.model.PrivateMsgSession;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** A read-only snapshot of explicit official entries from an already-loaded inbox batch. */
final class OfficialSessionPreview {
    final String title;
    final String text;

    private OfficialSessionPreview(String title, String text) {
        this.title = title;
        this.text = text;
    }

    static List<OfficialSessionPreview> from(List<PrivateMsgSession> sessions) {
        List<OfficialSessionPreview> notices = new ArrayList<>();
        for (PrivateMsgSession session : sessions) {
            if (session == null) continue;
            String category = categoryFor(session.systemMsgType);
            if (category == null) continue;
            notices.add(new OfficialSessionPreview(category, previewText(session.content)));
        }
        return notices;
    }

    static String categoryFor(int systemType) {
        switch (systemType) {
            case 1: return "主播小助手";
            case 5: return "系统通知";
            case 7: return "UP 主小助手";
            case 8: return "客服";
            case 9: return "支付小助手";
            default: return null; // Unknown and ordinary sessions keep their existing inbox behavior.
        }
    }

    private static String previewText(JSONObject content) {
        if (content == null) return "此条消息没有可预览的文字";
        for (String field : new String[]{"content", "title", "reply_content"}) {
            Object value = content.opt(field);
            if (!(value instanceof String)) continue;
            String text = ((String) value).trim();
            if (text.isEmpty()) continue;
            int length = Math.min(1000, text.length());
            if (length < text.length() && Character.isHighSurrogate(text.charAt(length - 1))) length--;
            return length == text.length() ? text : text.substring(0, length) + "…";
        }
        return "此条消息没有可预览的文字";
    }
}

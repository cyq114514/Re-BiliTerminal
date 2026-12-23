package com.RobinNotBad.BiliClient.api;

/** Only for /x/v2/reply/add. Keep the code first on narrow screens. */
final class ReplySendError {
    private ReplySendError() {}

    static String format(int code, Object message, Object msg) {
        if (code == 0) return "";
        String reason = knownReason(code);
        if (reason == null) reason = safeHint(message);
        if (reason == null) reason = safeHint(msg);
        String title = "评论发送失败（" + code + "）";
        return reason == null ? title : title + "\n" + reason;
    }

    // Only short, plain Chinese hints. Reject markup, addresses, credentials,
    // control characters and arbitrary JSON instead of echoing the response.
    private static String safeHint(Object value) {
        if (!(value instanceof String)) return null;
        String text = (String) value;
        if (text.length() > 40 || !text.matches("[一-鿿 ，。！？、]+")) return null;
        text = text.trim();
        return text.matches(".*[一-鿿].*") ? text : null;
    }

    private static String knownReason(int code) {
        switch (code) {
            case -101: return "登录已失效，请重新登录";
            case -102: return "账号已被封禁";
            case -111: return "登录校验失败，请重新登录";
            case -400: return "评论请求参数有误";
            case -404: return "未找到要评论的内容";
            case -509: return "操作过于频繁，请稍后再试";
            case 12001: return "评论主题已存在";
            case 12002:
            case 12052: return "评论区已关闭";
            case 12003: return "此处禁止回复";
            case 12006: return "要回复的评论已不存在";
            case 12009: return "评论对象类型有误";
            case 12015: return "发表评论需要验证码";
            case 12016: return "评论包含敏感内容";
            case 12025: return "评论字数过多，请精简后再发";
            case 12035: return "你已被 UP 主加入评论黑名单";
            case 12045: return "该内容需要购买后才能发表评论";
            case 12051: return "请勿重复发送相同评论";
            default: return null;
        }
    }
}

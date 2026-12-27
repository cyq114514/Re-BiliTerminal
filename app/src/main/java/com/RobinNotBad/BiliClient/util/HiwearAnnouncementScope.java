package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.util.ArrayList;
import java.util.List;

/** 公告「适用版本」的匹配与过滤。未填写版本范围的旧公告继续对所有版本可见。 */
public final class HiwearAnnouncementScope {
    private HiwearAnnouncementScope() {
    }

    public static boolean matchesInstalledVersion(HiwearAnnouncement announcement) {
        return announcement != null && matches(announcement.scope, BuildConfig.VERSION_NAME);
    }

    /**
     * 支持全部版本、精确版本、以上/以下、大于/小于、闭区间及逗号分隔的多个范围。
     * 非空但无法识别的范围不展示，避免把限定公告误发给不匹配的版本。
     */
    public static boolean matches(String scope, String installedVersion) {
        String normalized = normalize(scope);
        if (normalized.isEmpty() || isAll(normalized)) return true;
        long installed = VersionNameUtil.parse(installedVersion);
        if (installed < 0) return false;
        // [1.5.2,1.6.1] / (1.5.2,1.6.1) 这类区间写法在按逗号拆多范围前先转成 ~ 闭区间。
        normalized = normalized.replaceAll(
                "[\\[（(]([^\\]）)]+?)[,，]([^\\]）)]+?)[\\]）)]", "$1~$2");
        for (String alternative : normalized.split("[,，;；、\\n]+")) {
            if (matchesAlternative(alternative.trim(), installed)) return true;
        }
        return false;
    }

    public static List<HiwearAnnouncement> filterInstalled(List<HiwearAnnouncement> source) {
        List<HiwearAnnouncement> result = new ArrayList<>();
        if (source == null) return result;
        for (HiwearAnnouncement item : source) {
            if (matchesInstalledVersion(item)) result.add(item);
        }
        return result;
    }

    private static final java.util.regex.Pattern HYPHEN_RANGE =
            java.util.regex.Pattern.compile("^(\\d+(?:\\.\\d+)*)-(\\d+(?:\\.\\d+)*)$");

    private static boolean matchesAlternative(String rawExpression, long installed) {
        String expression = rawExpression == null ? "" : rawExpression.trim();
        if (expression.endsWith("版本")) {
            expression = expression.substring(0, expression.length() - 2).trim();
        }
        if (expression.isEmpty()) return false;
        if (isAll(expression)) return true;

        String range = expression.replace("到", "~").replace("至", "~")
                .replace("～", "~").replace("—", "~").replace("–", "~");
        int separator = range.indexOf('~');
        if (separator > 0) {
            Long minimum = parseEndpoint(range.substring(0, separator));
            Long maximum = parseEndpoint(range.substring(separator + 1));
            return minimum != null && maximum != null && installed >= minimum && installed <= maximum;
        }
        java.util.regex.Matcher hyphen = HYPHEN_RANGE.matcher(expression);
        if (hyphen.matches()) {
            Long minimum = parseEndpoint(hyphen.group(1));
            Long maximum = parseEndpoint(hyphen.group(2));
            return minimum != null && maximum != null && installed >= minimum && installed <= maximum;
        }

        if (expression.startsWith("大于等于")) {
            Long minimum = parseEndpoint(expression.substring(4));
            return minimum != null && installed >= minimum;
        }
        if (expression.startsWith("小于等于")) {
            Long maximum = parseEndpoint(expression.substring(4));
            return maximum != null && installed <= maximum;
        }
        if (expression.startsWith(">=") || expression.startsWith("≥")) {
            Long minimum = parseEndpoint(expression.substring(expression.startsWith(">=") ? 2 : 1));
            return minimum != null && installed >= minimum;
        }
        if (expression.startsWith("<=") || expression.startsWith("≤")) {
            Long maximum = parseEndpoint(expression.substring(expression.startsWith("<=") ? 2 : 1));
            return maximum != null && installed <= maximum;
        }
        if (expression.startsWith(">")) {
            Long minimum = parseEndpoint(expression.substring(1));
            return minimum != null && installed > minimum;
        }
        if (expression.startsWith("<")) {
            Long maximum = parseEndpoint(expression.substring(1));
            return maximum != null && installed < maximum;
        }
        if (expression.endsWith("及以上") || expression.endsWith("以上")
                || expression.endsWith("及以后") || expression.endsWith("以后")
                || expression.endsWith("起") || expression.endsWith("+")) {
            Long minimum = parseEndpoint(stripSuffix(expression,
                    "及以上", "以上", "及以后", "以后", "起", "+"));
            return minimum != null && installed >= minimum;
        }
        if (expression.endsWith("及以下") || expression.endsWith("以下")
                || expression.endsWith("以内")) {
            Long maximum = parseEndpoint(stripSuffix(expression, "及以下", "以下", "以内"));
            return maximum != null && installed <= maximum;
        }
        if (expression.startsWith("大于")) {
            Long minimum = parseEndpoint(expression.substring(2));
            return minimum != null && installed > minimum;
        }
        if (expression.startsWith("小于")) {
            Long maximum = parseEndpoint(expression.substring(2));
            return maximum != null && installed < maximum;
        }

        // 也接受常见的数学区间写法：[1.5.2,1.6.1] 已在分流前按逗号拆开，故这里只处理闭区间/精确版本。
        Long exact = parseEndpoint(expression);
        return exact != null && installed == exact;
    }

    private static Long parseEndpoint(String value) {
        if (value == null) return null;
        String endpoint = value.trim().replace("版本", "").trim();
        // 支持数学区间写法 [1.5.2,1.6.1] / (1.5.2,1.6.1] 在按逗号拆分后的端点。
        while (endpoint.startsWith("[") || endpoint.startsWith("(") || endpoint.startsWith("（")) {
            endpoint = endpoint.substring(1).trim();
        }
        while (endpoint.endsWith("]") || endpoint.endsWith(")") || endpoint.endsWith("）")) {
            endpoint = endpoint.substring(0, endpoint.length() - 1).trim();
        }
        long parsed = VersionNameUtil.parse(endpoint);
        return parsed < 0 ? null : parsed;
    }

    private static String stripSuffix(String value, String... suffixes) {
        for (String suffix : suffixes) {
            if (value.endsWith(suffix)) return value.substring(0, value.length() - suffix.length());
        }
        return value;
    }

    private static String normalize(String scope) {
        if (scope == null) return "";
        return scope.trim().replace(" ", "").replace("　", "");
    }

    private static boolean isAll(String scope) {
        return "全部版本".equals(scope) || "所有版本".equals(scope)
                || "全版本".equals(scope) || "任意版本".equals(scope)
                || "不限版本".equals(scope) || "不限".equals(scope)
                || "全平台".equals(scope) || "全部平台".equals(scope) || "所有平台".equals(scope)
                || "通用".equals(scope)
                || "全部".equals(scope) || "所有".equals(scope) || "全".equals(scope)
                || "*".equals(scope);
    }
}

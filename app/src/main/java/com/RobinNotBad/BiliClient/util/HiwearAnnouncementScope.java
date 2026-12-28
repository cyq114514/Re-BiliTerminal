package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Version restrictions on public announcements. Invalid expressions have no audience. */
public final class HiwearAnnouncementScope {
    private HiwearAnnouncementScope() {}

    // Keep the same numeric limits and qualifier ordering as the application updater.
    private static final String VERSION = "[vV]?[0-9]{1,2}(?:[.][0-9]{1,2}(?:[.][0-9]{1,3})?)?"
            + "(?:-?(?i:beta|rc|pre|fix|hotfix)[0-9]{0,4})?";
    private static final Pattern POINT = Pattern.compile("(" + VERSION + ")");
    private static final Pattern RANGE = Pattern.compile("(" + VERSION + ") *[-~到至～—–] *(" + VERSION + ")");
    private static final Pattern INTERVAL = Pattern.compile("([\\[(]) *(" + VERSION + ") *, *(" + VERSION + ") *([\\])])");
    private static final Pattern PREFIX = Pattern.compile("(大于等于|小于等于|大于|小于|>=|<=|≥|≤|>|<) *(" + VERSION + ")");
    private static final Pattern SUFFIX = Pattern.compile("(" + VERSION + ") *(及以上|以上|及以后|以后|起|[+]|及以下|以下|以内)");
    private static final Pattern ALL = Pattern.compile("全部版本|所有版本|全版本|任意版本|不限版本|不限|全平台|全部平台|所有平台|通用|全部|所有|全|[*]");

    public static boolean matchesInstalledVersion(HiwearAnnouncement item) {
        return item != null && matches(item.scope, BuildConfig.VERSION_NAME);
    }

    static boolean matches(String scope, String installedVersion) {
        if (scope == null) return true;
        if (scope.length() > 256) return false;
        String s = scope.replace('　', ' ').replace('，', ',').replace('（','(').replace('）',')').trim();
        if (s.isEmpty() || ALL.matcher(s).matches()) return true;
        if (installedVersion == null || installedVersion.length() > 32 || !POINT.matcher(installedVersion).matches())
            return false;
        long installed = VersionNameUtil.parse(installedVersion);
        if (installed < 0) return false;
        int start = 0, terms = 0;
        boolean inside = false, matched = false;
        for (int i = 0; i <= s.length(); i++) {
            char c = i == s.length() ? ';' : s.charAt(i);
            if (c == '[' || c == '(') {
                if (inside) return false;
                inside = true;
            } else if (c == ']' || c == ')') {
                if (!inside) return false;
                inside = false;
            } else if (!inside && ",;；、\n".indexOf(c) >= 0) {
                if (++terms > 16) return false;
                Boolean result = term(s.substring(start, i).trim(), installed);
                if (result == null) return false; // validate even after an earlier match
                matched |= result;
                start = i + 1;
            }
        }
        return !inside && matched;
    }

    private static Boolean term(String s, long v) {
        if (s.endsWith("版本")) s = s.substring(0, s.length()-2).trim();
        if (POINT.matcher(s).matches()) return VersionNameUtil.parse(s) == v;
        Matcher m = INTERVAL.matcher(s);
        if (m.matches()) {
            long a = VersionNameUtil.parse(m.group(2)), b = VersionNameUtil.parse(m.group(3));
            if (a > b) return null;
            return ("[".equals(m.group(1)) ? v >= a : v > a)
                    && ("]".equals(m.group(4)) ? v <= b : v < b);
        }
        m = RANGE.matcher(s);
        if (m.matches()) {
            long a = VersionNameUtil.parse(m.group(1)), b = VersionNameUtil.parse(m.group(2));
            if (a > b) return null;
            return a <= v && v <= b;
        }
        m = PREFIX.matcher(s);
        if (m.matches()) {
            long limit = VersionNameUtil.parse(m.group(2));
            switch (m.group(1)) {
                case ">": case "大于": return v > limit;
                case "<": case "小于": return v < limit;
                case ">=": case "≥": case "大于等于": return v >= limit;
                default: return v <= limit;
            }
        }
        m = SUFFIX.matcher(s);
        if (!m.matches()) return null;
        long limit = VersionNameUtil.parse(m.group(1));
        return m.group(2).endsWith("以下") || m.group(2).equals("以内") ? v <= limit : v >= limit;
    }
}

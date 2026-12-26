package com.RobinNotBad.BiliClient.hiwear;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;

/** Anonymous downloads only. A suffix, substring or arbitrary subdomain never grants access. */
public final class NoticeLinks {
    private static final Pattern LINK = Pattern.compile("(?i)(?:^|[\\s\\[=\\]：:（(])[\"']?(https://[^\\s\\[\\]<>\"']+)");
    private static final Pattern RELEASE = Pattern.compile(
            "/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/releases/download/[^/]+/[^/]+");

    public static List<String> extract(String raw) {
        LinkedHashSet<String> links = new LinkedHashSet<>();
        Matcher m = LINK.matcher(raw);
        while (links.size() < 8 && m.find()) {
            String url = m.group(1).replaceAll("[，。！？；、）),.;!]+$", "").replace("&amp;", "&");
            if (source(url) != null) links.add(url);
        }
        return new ArrayList<>(links);
    }

    static HttpUrl source(String raw) {
        if (raw == null || raw.length() > 2048 || !raw.matches(
                "(?i)https://(github\\.com|gitee\\.com|bbs\\.hiwear\\.net)(:443)?/[^?#\\\\\\s]+")) return null;
        HttpUrl u = HttpUrl.parse(raw);
        if (!safe(u)) return null;
        if ("bbs.hiwear.net".equals(u.host())) {
            if (u.pathSize() < 2) return null;
            String leaf = u.pathSegments().get(1);
            try {
                long id = Long.parseLong(leaf.substring(leaf.lastIndexOf('.') + 1));
                return id > 0 && HiwearAttachmentTransfer.permitted(u, id) ? u : null;
            } catch (NumberFormatException bad) { return null; }
        }
        return RELEASE.matcher(u.encodedPath()).matches() ? u : null;
    }

    private static boolean safe(HttpUrl u) {
        if (u == null || !u.isHttps() || u.port() != 443 || u.fragment() != null
                || !u.username().isEmpty() || !u.password().isEmpty()) return false;
        for (String part : u.pathSegments())
            if (part.matches("(?s).*[\\p{Cc}\\p{Cf}/\\\\].*")) return false;
        return true;
    }

    static boolean redirect(HttpUrl origin, HttpUrl next) {
        if (!safe(next)) return false;
        if (origin.host().equals(next.host())) return origin.encodedPath().equals(next.encodedPath());
        return "github.com".equals(origin.host()) &&
                ("release-assets.githubusercontent.com".equals(next.host())
                        || "objects.githubusercontent.com".equals(next.host()))
                && next.encodedPath().startsWith("/github-production-release-asset/");
    }

    public static String label(String raw) {
        HttpUrl u = source(raw);
        if (u == null) return "";
        return u.host() + " · " + filename(u);
    }

    static String filename(HttpUrl u) {
        List<String> path = u.pathSegments();
        return HiwearAttachmentTransfer.filename(path.get(path.size()-1).isEmpty()
                ? path.get(path.size()-2) : path.get(path.size()-1), "notice.download");
    }
}

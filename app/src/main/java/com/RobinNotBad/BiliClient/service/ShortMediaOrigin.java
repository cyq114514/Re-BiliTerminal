package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.util.ArrayList;
import java.util.List;
import okhttp3.HttpUrl;

/** Only the existing official video CDNs. A playurl alternative cannot authorize another origin. */
final class ShortMediaOrigin {
    private ShortMediaOrigin() {}

    private static boolean allowed(HttpUrl url) {
        if (url == null || !url.isHttps() || !url.username().isEmpty() || !url.password().isEmpty()
                || url.fragment() != null || !NetWorkUtil.isBilibiliHost(url.host())) return false;
        String host = url.host();
        for (String label : host.split("\\.", -1))
            if (!label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) return false;
        if (url.port() == 8082) return host.endsWith(".mcdn.bilivideo.cn");
        return url.port() == 443 && (host.endsWith(".bilivideo.com") || host.endsWith(".bilivideo.cn")
                || host.equals("upos-sz-mirrorakam.akamaized.net") || host.equals("upos-hz-mirrorakam.akamaized.net"));
    }

    private static boolean clean(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > 8192 || raw.indexOf('\\') >= 0
                || raw.indexOf('#') >= 0 || raw.matches("(?i).*%(?:00|0a|0d).*")) return false;
        for (int i = 0; i < raw.length(); i++)
            if (raw.charAt(i) <= 32 || raw.charAt(i) >= 127) return false;
        int query = raw.indexOf('?');
        String path = query < 0 ? raw : raw.substring(0, query);
        return path.indexOf('@') < 0 && !path.startsWith("//");
    }

    static HttpUrl redirect(HttpUrl from, String raw) {
        if (!allowed(from) || !clean(raw)) return null;
        HttpUrl next = from.resolve(raw);
        return allowed(next) ? next : null;
    }

    static List<HttpUrl> candidates(String primary, List<String> backups) {
        List<HttpUrl> urls = new ArrayList<>();
        add(urls, primary);
        if (backups != null) {
            int examined = 0;
            for (String raw : backups) {
                if (++examined > 16 || urls.size() >= 8) break;
                add(urls, raw);
            }
        }
        return urls;
    }

    private static void add(List<HttpUrl> urls, String raw) {
        if (!clean(raw)) return;
        HttpUrl url = HttpUrl.parse(raw);
        if (url != null && !url.isHttps()) url = url.newBuilder().scheme("https").build();
        if (allowed(url) && !urls.contains(url)) urls.add(url);
    }
}

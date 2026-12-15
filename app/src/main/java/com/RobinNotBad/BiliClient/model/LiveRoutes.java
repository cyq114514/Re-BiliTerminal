package com.RobinNotBad.BiliClient.model;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Keep one server-ranked protocol/format/codec group: each entry is a CDN route for the same stream. */
public final class LiveRoutes {
    private LiveRoutes() {}

    public static ArrayList<String> from(LivePlayInfo info) {
        if (info == null || info.playUrl == null || info.playUrl.stream == null) return new ArrayList<>();
        for (LivePlayInfo.ProtocolInfo protocol : info.playUrl.stream) {
            if (protocol == null || protocol.format == null) continue;
            for (LivePlayInfo.Format format : protocol.format) {
                if (format == null || format.codec == null) continue;
                for (LivePlayInfo.Codec codec : format.codec) {
                    if (codec == null || codec.url_info == null || codec.base_url == null
                            || !codec.base_url.startsWith("/") || codec.base_url.startsWith("//")) continue;
                    LinkedHashSet<String> group = new LinkedHashSet<>();
                    for (LivePlayInfo.UrlInfo route : codec.url_info) {
                        if (route == null) continue;
                        String url = combine(route.host, codec.base_url, route.extra);
                        if (url != null) group.add(url);
                    }
                    if (!group.isEmpty()) return new ArrayList<>(group);
                }
            }
        }
        return new ArrayList<>();
    }

    /** The explicitly selected URL is always first; other choices follow in server order. */
    public static ArrayList<String> selectedFirst(List<String> routes, int selected) {
        ArrayList<String> ordered = new ArrayList<>(routes.size());
        if (selected < 0 || selected >= routes.size()) return ordered;
        ordered.add(routes.get(selected));
        for (int i = 0; i < routes.size(); i++) if (i != selected) ordered.add(routes.get(i));
        return ordered;
    }

    private static String combine(String host, String base, String extra) {
        if (host == null) return null;
        String prefix = host.endsWith("/") ? host.substring(0, host.length() - 1) : host;
        String suffix = extra == null ? "" : extra;
        try {
            URI origin = new URI(prefix);
            if (!http(origin) || origin.getRawQuery() != null || origin.getRawFragment() != null
                    || !origin.getRawPath().isEmpty()) return null;
            String url = prefix + base + suffix;
            URI parsed = new URI(url);
            return http(parsed) && origin.getRawAuthority().equals(parsed.getRawAuthority())
                    && parsed.getRawFragment() == null ? url : null;
        } catch (URISyntaxException ignored) {
            return null;
        }
    }

    private static boolean http(URI uri) {
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getRawUserInfo() == null;
    }
}

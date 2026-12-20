package com.RobinNotBad.BiliClient.model;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Keep the first group in server order; expose equivalent alternative transports as later routes. */
public final class LiveRoutes {
    private LiveRoutes() {}

    public static ArrayList<String> from(LivePlayInfo info) {
        if (info == null || info.playUrl == null || info.playUrl.stream == null) return new ArrayList<>();
        LinkedHashSet<String> result = new LinkedHashSet<>();
        LivePlayInfo.Codec primary = null;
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
                    if (group.isEmpty()) continue;
                    if (primary == null) {
                        primary = codec;
                        result.addAll(group);
                    } else if (primary.current_qn > 0 && primary.current_qn == codec.current_qn
                            && primary.codec_name != null && !primary.codec_name.isEmpty()
                            && primary.codec_name.equalsIgnoreCase(codec.codec_name)
                            && primary.hdr_qn == codec.hdr_qn && primary.dolby_type == codec.dolby_type
                            && (primary.attr_name == null ? codec.attr_name == null
                                : primary.attr_name.equals(codec.attr_name))) {
                        // Do not silently change picture quality, codec, HDR or Dolby on retry.
                        // Never expand the selection to cleartext transport. PlayerActivity additionally
                        // restricts automated retries to the existing trusted HTTPS domain set.
                        for (String url : group)
                            if (url.regionMatches(true, 0, "https://", 0, 8)) result.add(url);
                    }
                }
            }
        }
        return new ArrayList<>(result);
    }

    public interface TrustedHost {
        boolean contains(String host);
    }

    /** Prefer the first trusted HTTPS backup; keep the original order and displayed route numbers. */
    public static int defaultIndex(List<String> routes, TrustedHost trustedHost) {
        for (int i = 1; i < routes.size(); i++) {
            String candidate = routes.get(i);
            if (candidate == null || candidate.equals(routes.get(0))) continue;
            try {
                URI route = new URI(candidate);
                if ("https".equalsIgnoreCase(route.getScheme()) && http(route)
                        && route.getRawFragment() == null && trustedHost.contains(route.getHost())) return i;
            } catch (URISyntaxException ignored) { }
        }
        return 0;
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

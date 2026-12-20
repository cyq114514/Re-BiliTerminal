package com.RobinNotBad.BiliClient.activity.player;

import java.util.List;
import okhttp3.HttpUrl;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

/** Only alternate URLs for the same durl[0], never a new representation, segment or entitlement. */
final class LegacyUgcMirror {
    private String primary, pending, selected;
    void bind(String current, List<String> candidates) {
        primary = current;
        selected = null;
        pending = approvedAlternate(current, candidates);
    }
    boolean isMirror(String url) { return selected != null && selected.equals(url); }

    String take(String current) {
        if (pending == null || primary == null || !primary.equals(current)) return null;
        selected = pending;
        pending = null;
        return selected;
    }

    private static String approvedAlternate(String current, List<String> candidates) {
        if (current == null || candidates == null || candidates.isEmpty()
                || !current.equals(candidates.get(0))) return null;
        for (int i = 1; i < candidates.size(); i++) {
            String raw = candidates.get(i);
            if (raw == null || raw.equals(current)) continue;
            HttpUrl url = HttpUrl.parse(raw);
            if (url == null || !url.isHttps() || !url.username().isEmpty() || !url.password().isEmpty()
                    || url.fragment() != null || !NetWorkUtil.isBilibiliHost(url.host())) continue;
            // Keep the original signed string byte for byte; HttpUrl is only used for validation.
            return raw;
        }
        return null;
    }
}

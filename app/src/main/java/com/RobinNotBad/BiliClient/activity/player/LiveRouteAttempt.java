package com.RobinNotBad.BiliClient.activity.player;

import com.RobinNotBad.BiliClient.source.play.LiveHttpsRelay;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.List;

/** Keep the first server-ordered backup. After two same-family native open failures, only a quick second failure
 * permits one final equivalent opposite-family URL. */
final class LiveRouteAttempt {
    private final LinkedHashSet<String> trustedAlternates;
    private int retries;
    private String firstKind;
    private boolean firstNativeFailure;
    private String javaRoute;

    LiveRouteAttempt(List<String> trustedAlternates) {
        this.trustedAlternates = new LinkedHashSet<>(trustedAlternates);
    }

    String takeAlternate(String current, boolean prepared, boolean nativeFailure, long elapsedMs) {
        if (prepared || retries >= 2 || javaRoute != null) return null;
        String kind = mediaKind(current);
        for (String url : trustedAlternates) {
            if (url.equals(current)) continue;
            if (retries == 0) {
                firstKind = kind;
                firstNativeFailure = nativeFailure;
            } else {
                // Preserve the existing single retry for slow timeouts, unrecognised paths,
                // same-kind-only rooms, and when the first retry already changed transport.
                if (!firstNativeFailure || !nativeFailure || !isFastOpen(elapsedMs) || "unknown".equals(kind)
                        || !kind.equals(firstKind)) return null;
                String other = mediaKind(url);
                if ("unknown".equals(other) || kind.equals(other)) continue;
            }
            retries++;
            return url;
        }
        return null;
    }

    static boolean isFastOpen(long elapsedMs) {
        return elapsedMs >= 0 && elapsedMs <= 3000;
    }

    // Classification is only an ordering hint. Never inspect signed query strings,
    // modify a media URL or assume a stream is HLS/FLV when the path is ambiguous.
    static String mediaKind(String url) {
        if (url == null) return "unknown";
        try {
            String path = new URI(url).getRawPath();
            if (path != null) {
                path = path.toLowerCase(Locale.ROOT);
                if (path.endsWith(".m3u8")) return "hls";
                if (path.endsWith(".flv")) return "flv";
            }
        } catch (URISyntaxException ignored) { }
        return "unknown";
    }

    String routeSummary(String current) {
        int index = 0;
        for (String url : trustedAlternates) {
            index++;
            if (url.equals(current)) break;
        }
        boolean listed = trustedAlternates.contains(current);
        return "attempt=" + (retries + 1) + " trustedIndex=" + (listed ? index : 0)
                + "/" + trustedAlternates.size() + " host=" + (listed ? "trusted" : "unlisted")
                + " kind=" + mediaKind(current);
    }

    static boolean isNativeOpenFailure(int what, int extra) {
        return what == -10000 || extra == -10000;
    }

    /** Only called after existing alternate selection is exhausted; never substitute a different URL. */
    boolean claimJava(String current, boolean prepared, boolean nativeIoBeforeStatus) {
        if (prepared || !nativeIoBeforeStatus || javaRoute != null || !trustedAlternates.contains(current)
                || !LiveHttpsRelay.supports(current)) return false;
        javaRoute = current;
        return true;
    }

    boolean usesJava(String current) { return javaRoute != null && javaRoute.equals(current); }

    void resetForManualRetry() {
        retries = 0;
        firstKind = null;
        firstNativeFailure = false;
        javaRoute = null;
    }
}

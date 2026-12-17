package tv.biliclassic;

import java.util.UUID;

/**
 * Random per-listener path. Loopback is device-wide, not per-application.
 * Remote API URLs and credentials never form any part of the local path.
 */
public final class ClassicLocalPath {
    private final String prefix = "/" + UUID.randomUUID();
    public String prefix() { return prefix; }

    /** Return the original upstream request line or null; do not URL-decode a path. */
    public String original(String request) {
        if (request == null || request.length() > 2048) return null;
        int method = request.indexOf(' ');
        if (method < 1) return null;
        String verb = request.substring(0, method);
        if (!verb.equals("GET") && !verb.equals("HEAD")) return null;
        int start = method + 1;
        if (!request.startsWith(prefix + "/", start)) return null;
        int end = request.indexOf(' ', start);
        if (end < 0) return null;
        String version = request.substring(end + 1);
        if (!version.equals("HTTP/1.0") && !version.equals("HTTP/1.1")) return null;
        String target = request.substring(start + prefix.length(), end);
        int query = target.indexOf('?');
        String path = query < 0 ? target : target.substring(0, query);
        if (!path.equals("/manifest.mpd") && !path.equals("/video")
                && !path.equals("/audio") && !path.equals("/stream")) return null;
        return verb + " " + target + " " + version;
    }
}

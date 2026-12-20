package com.RobinNotBad.BiliClient.source.play;

import com.RobinNotBad.BiliClient.source.net.UrlGuard;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;

/** Parse each playlist using its actual response URL. No unknown URI is left for native I/O. */
final class PreparedHlsManifest {
    enum Kind { PLAYLIST, MAP, KEY, SEGMENT }
    interface Routes { String add(String url, Kind kind) throws IOException; }
    static final int MAX_LINES = 32000, MAX_REFERENCES = 8192;
    private static final Pattern URI = Pattern.compile("(?:^|[:,])\\s*URI\\s*=\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANY_URI = Pattern.compile("(?i)(?:^|[:,])\\s*(?:[A-Z0-9-]+-)?URI\\s*=");
    static final class Rejected extends IOException {
        final String reason;
        Rejected(String reason) { super(reason); this.reason = reason; }
    }
    // Fixed counts only; never retain or print a URL, header, playlist line, or key.
    static final class Summary {
        int segments, variants, keys, maps, unknownSuffixSegments;
        boolean range;
        @Override public String toString() {
            return "segments=" + segments + " variants=" + variants + " keys=" + keys + " maps=" + maps
                    + " unknown_suffix_segments=" + unknownSuffixSegments + " range=" + range;
        }
    }
    static String convert(String body, String base, Routes routes) throws IOException {
        return convert(body, base, routes, new Summary());
    }
    static String convert(String body, String base, Routes routes, Summary summary) throws IOException {
        if (body == null || body.length() > HlsPayload.MAX_PLAYLIST) throw new Rejected("resource_limit");
        BufferedReader lines = new BufferedReader(new StringReader(body));
        String first = lines.readLine();
        if (!"#EXTM3U".equals(first) && !"\uFEFF#EXTM3U".equals(first)) throw new Rejected("invalid_playlist");
        StringBuilder out = new StringBuilder("#EXTM3U\n");
        boolean variant = false;
        int references = 0, playable = 0, count = 1;
        String line;
        while ((line = lines.readLine()) != null) {
            if (++count > MAX_LINES || line.length() > 16384) throw new Rejected("resource_limit");
            String value = line.trim();
            if (value.startsWith("#EXT-X-BYTERANGE:") || (value.startsWith("#EXT-X-MAP:")
                    && value.contains("BYTERANGE="))) summary.range = true;
            if (value.startsWith("#EXT-X-STREAM-INF:")) variant = true;
            if (value.startsWith("#EXT-X-CONTENT-STEERING:") || value.startsWith("#EXT-X-DEFINE:")
                    || value.startsWith("#EXT-X-PART:") || value.startsWith("#EXT-X-PRELOAD-HINT:")
                    || value.startsWith("#EXT-X-RENDITION-REPORT:")) throw new Rejected("unsupported_media");
            if (value.startsWith("#EXT-X-KEY:") || value.startsWith("#EXT-X-SESSION-KEY:")) {
                summary.keys++;
                String declaration = value.substring(value.indexOf(':') + 1);
                if (!declaration.matches("(?i)(?:.*?,)?METHOD=(?:AES-128|NONE)(?:,.*)?") ||
                        (declaration.toUpperCase(Locale.US).contains("KEYFORMAT=") &&
                         !declaration.matches("(?i)(?:.*?,)?KEYFORMAT=\"identity\"(?:,.*)?")))
                    throw new Rejected("unsupported_media");
            }
            if (value.startsWith("#EXT") && ANY_URI.matcher(value).find()) {
                Kind kind;
                if (value.startsWith("#EXT-X-MEDIA:") || value.startsWith("#EXT-X-I-FRAME-STREAM-INF:")) kind = Kind.PLAYLIST;
                else if (value.startsWith("#EXT-X-MAP:")) kind = Kind.MAP;
                else if (value.startsWith("#EXT-X-KEY:") || value.startsWith("#EXT-X-SESSION-KEY:")) kind = Kind.KEY;
                else throw new Rejected("unsupported_media");
                Matcher m = URI.matcher(value);
                if (!m.find()) throw new Rejected("invalid_playlist");
                if (kind == Kind.MAP) summary.maps++;
                if (kind == Kind.PLAYLIST) summary.variants++;
                String path = m.group(1);
                int from = m.start(1), to = m.end(1);
                if (m.find() || ANY_URI.matcher(value.substring(to+1)).find()) throw new Rejected("invalid_playlist");
                if (++references > MAX_REFERENCES) throw new Rejected("resource_limit");
                out.append(value, 0, from).append(routes.add(resolve(base, path), kind)).append(value.substring(to));
            } else if (!value.isEmpty() && !value.startsWith("#")) {
                if (++references > MAX_REFERENCES) throw new Rejected("resource_limit");
                if (variant) summary.variants++;
                else summary.segments++;
                out.append(routes.add(resolve(base, value), variant ? Kind.PLAYLIST : Kind.SEGMENT));
                playable++; variant = false;
            } else out.append(value);
            out.append('\n');
        }
        if (playable == 0 || variant) throw new Rejected("invalid_playlist");
        return out.toString();
    }
    private static String resolve(String base, String value) throws Rejected {
        if (value.indexOf("{$") >= 0 || value.indexOf('\\') >= 0) throw new Rejected("unsupported_media");
        String url = UrlGuard.resolveFromDirectory(base, value);
        HttpUrl parsed = HttpUrl.parse(url);
        if ((base.regionMatches(true,0,"https:",0,6) && !url.regionMatches(true,0,"https:",0,6)) || !UrlGuard.isAllowed(url) || parsed == null || !parsed.username().isEmpty() || !parsed.password().isEmpty())
            throw new Rejected("denied");
        return url;
    }
    static String mediaSuffix(String url) {
        HttpUrl parsed = HttpUrl.parse(url);
        String path = parsed == null ? "" : parsed.encodedPath().toLowerCase(Locale.US);
        for (String ext : new String[]{".ts",".mpegts",".mpg",".mpeg",".m4s",".mp4",".m4a",".aac",".mp3",".ac3",".eac3",".cmfv",".cmfa",".fmp4",".webvtt",".vtt"})
            if (path.endsWith(ext)) return ext;
        return "";
    }
    // A single 0x47 byte or a MIME type alone is not transport-stream evidence.
    static boolean transportStream(byte[] p, int length) {
        if (length < 380) return false;
        for (int i : new int[]{0,188,376}) {
            if ((p[i] & 255) != 0x47 || (p[i+1] & 128) != 0 || (p[i+3] & 48) == 0) return false;
        }
        return true;
    }
}

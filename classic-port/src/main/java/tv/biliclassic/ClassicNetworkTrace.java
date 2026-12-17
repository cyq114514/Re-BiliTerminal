package tv.biliclassic;

import android.os.SystemClock;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** A one-way projection: never forward bodies, headers, URLs, query strings or IDs of users/content. */
public final class ClassicNetworkTrace {
    private ClassicNetworkTrace() {}
    private static final AtomicInteger sequence = new AtomicInteger();
    private static final Pattern RANGE = Pattern.compile("bytes=([0-9]{1,18})-([0-9]{0,18})");
    private static boolean off() { return ClassicSession.id() == null || ClassicSession.id().isEmpty(); }
    public static void nav(JSONObject envelope) {
        if (off()) return;
        JSONObject data = envelope.optJSONObject("data");
        if (data == null || !data.has("isLogin")) return;
        boolean login = data.optBoolean("isLogin");
        JSONObject vip = data.optJSONObject("vip");
        ClassicSession.note("auth", "phase", "nav", "login", login, "cookie_valid", login,
                "vip", data.has("vipStatus") ? Boolean.valueOf(data.optInt("vipStatus") == 1)
                  : vip != null && vip.has("status") ? Boolean.valueOf(vip.optInt("status") == 1) : null);
    }
    public static void playurl(int requested, int fnval, boolean pgc, boolean pc) {
        if (off()) return;
        ClassicSession.note("playurl", "phase", "request", "route", pgc ? "pgc_playurl" : "ugc_playurl",
                "requested_qn", requested, "fnval", fnval, "fnver", pgc ? null : Integer.valueOf(0),
                "fourk", true, "platform_pc", pc, "voice_balance", !pgc, "gaia_avoided", !pgc,
                "sign_wbi", !pgc, "dash", ClassicSession.dash());
    }
    public static void project(JSONObject data, int requested) {
        if (off()) return;
        JSONObject dash = data.optJSONObject("dash");
        JSONArray video = dash == null ? null : dash.optJSONArray("video");
        JSONArray audio = dash == null ? null : dash.optJSONArray("audio");
        JSONArray durl = data.optJSONArray("durl");
        int returned = data.optInt("quality", -1);
        ClassicSession.note("api_response", "phase", "playurl", "requested_qn", requested,
                "returned_qn", returned > 0 ? Integer.valueOf(returned) : null,
                "duration_ms", data.optLong("timelength"), "video_count", count(video), "audio_count", count(audio),
                "dash", dash != null, "has_video", count(video) > 0, "has_audio", count(audio) > 0);
        JSONArray accepted = data.optJSONArray("accept_quality");
        for (int i = 0; i < Math.min(count(accepted), 64); ++i) {
            int qn = accepted.optInt(i);
            if (qn > 0) ClassicSession.note("quality", "phase", "response", "qn", qn, "available", true);
        }
        for (int i = 0; i < Math.min(count(video), 128); ++i) track(video.optJSONObject(i), "video", false);
        for (int i = 0; i < Math.min(count(audio), 64); ++i) track(audio.optJSONObject(i), "audio", false);
        for (int i = 0; i < Math.min(count(durl), 32); ++i) {
            JSONObject item = durl.optJSONObject(i);
            if (item != null) ClassicSession.note("track", "track", "video", "format", "durl",
                    "size", item.optLong("size"), "duration_ms", item.optLong("length"));
        }
    }
    private static int count(JSONArray array) { return array == null ? 0 : array.length(); }
    public static void selected(JSONArray entries, JSONObject chosen, int requested) {
        if (off() || chosen == null) return;
        int selected = chosen.optInt("id");
        ClassicSession.note("selection", "phase", "selection", "track", "video",
                "requested_qn", requested, "selected_qn", selected, "downgraded", selected < requested,
                "reason", selected == requested ? "preferred" : (selected < requested ? "lower" : "fallback"));
        track(chosen, "video", true);
        for (int i = 0; i < Math.min(count(entries), 128); ++i) {
            JSONObject item = entries.optJSONObject(i);
            if (item != null && item != chosen) ClassicSession.note("quality", "phase", "filter", "selected", false,
                    "qn", item.optInt("id"), "codecid", item.optInt("codecid"),
                    "reason", item.optInt("id") == selected ? "codec_mismatch" : "quality");
        }
    }
    public static void track(JSONObject item, String kind, boolean selected) {
        if (off() || item == null) return;
        JSONArray backup = item.optJSONArray("backupUrl");
        if (backup == null) backup = item.optJSONArray("backup_url");
        String fps = item.optString("frameRate", item.optString("frame_rate", ""));
        Double frames = null;
        if (fps.matches("[0-9]{1,6}([.][0-9]{1,6}|/[0-9]{1,6})?")) {
            String[] parts = fps.split("/");
            frames = Double.valueOf(parts[0]) / (parts.length == 2 ? Double.parseDouble(parts[1]) : 1);
        }
        ClassicSession.note(selected ? "selection" : "track", "track", kind, "format", "dash",
                "track_id", item.optInt("id"), "codecid", item.optInt("codecid"), "codec", item.optString("codecs"),
                "width", item.optInt("width"), "height", item.optInt("height"), "fps", frames,
                "bandwidth", item.optLong("bandwidth"), "candidate_count", count(backup) + 1,
                "selected", selected ? Boolean.TRUE : null);
    }
    public static void candidate(String url, String track) {
        if (off() || url == null || url.isEmpty()) return;
        try { ClassicSession.note("cdn", "host", new URL(url).getHost(), "track", track, "selected", true); }
        catch (IOException ignored) {}
    }
    public static void request(HttpURLConnection conn, String verb) {
        if (off()) return;
        URL u = conn.getURL();
        ClassicSession.note("api_request", "endpoint", u.getPath(), "host", u.getHost(), "method", verb,
                "secure", "https".equals(u.getProtocol()), "has_cookie", conn.getRequestProperty("Cookie") != null,
                "has_ua", conn.getRequestProperty("User-Agent") != null,
                "has_referer", conn.getRequestProperty("Referer") != null,
                "has_origin", conn.getRequestProperty("Origin") != null);
    }
    public static int headers(HttpURLConnection conn) throws IOException {
        if (off()) { conn.connect(); return conn.getResponseCode(); }
        long t = SystemClock.elapsedRealtime();
        try {
            conn.connect();
            long ready = SystemClock.elapsedRealtime();
            int code = conn.getResponseCode();
            ClassicSession.note("http", "phase", "api", "endpoint", conn.getURL().getPath(), "status", code,
                    "connect_ms", ready - t, "header_ms", SystemClock.elapsedRealtime() - t);
            return code;
        } catch (IOException failure) {
            ClassicSession.error("api", failure);
            throw failure;
        }
    }

    public static final class Transfer {
        private final String session;
        final String track;
        final int serial;
        private long started, last, bytes, previous;
        private boolean finished;

        public Transfer(String kind, String range) {
            session = ClassicSession.id();
            track = kind;
            serial = sequence.incrementAndGet();
            started = last = SystemClock.elapsedRealtime();
            if (session == null || session.isEmpty()) return;
            Matcher m = RANGE.matcher(range == null ? "" : range);
            if (m.matches()) {
                ClassicSession.noteFor(session, "range", "track", track, "request_id", serial,
                        "range_start", Long.parseLong(m.group(1)), "range_end", m.group(2).isEmpty() ? null : Long.valueOf(m.group(2)));
            } else ClassicSession.noteFor(session, "range", "track", track, "request_id", serial, "ranged", range != null);
        }
        public InputStream watch(InputStream input) {
            if (session == null || session.isEmpty()) return input;
            return new FilterInputStream(input) {
                @Override public int read() throws IOException {
                    int value = in.read();
                    tick(value < 0 ? -1 : 1);
                    return value;
                }
                @Override public int read(byte[] buf, int off, int len) throws IOException {
                    int value = in.read(buf, off, len);
                    tick(value);
                    return value;
                }
                @Override public void close() throws IOException {
                    try { in.close(); } finally { tick(-1); }
                }
            };
        }
        private void tick(int count) {
            if (finished) return;
            long now = SystemClock.elapsedRealtime();
            if (count > 0 && bytes == 0) ClassicSession.noteFor(session, "network", "phase", "first",
                    "track", track, "request_id", serial, "ttfb_ms", now - started);
            bytes += Math.max(0, count);
            if (count < 0 || now - last >= 500) {
                long window = now - last;
                ClassicSession.noteFor(session, "network", "phase", count < 0 ? "end" : "read",
                        "track", track, "request_id", serial, "bytes", bytes,
                        "speed_bps", window > 0 ? Long.valueOf((bytes - previous) * 1000L / window) : null,
                        "read_ms", window, "duration_ms", now - started, "source", "proxy");
                previous = bytes;
                last = now;
                if (count < 0) finished = true;
            }
        }
    }
}

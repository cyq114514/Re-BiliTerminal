package com.RobinNotBad.BiliClient.util;

import java.util.ArrayDeque;
import java.util.Locale;

/** Bounded, local-only trace. No URLs, headers, exceptions or media/account IDs are accepted. */
public final class PlaybackStartupDiagnostics {
    public enum Track { FILE, VIDEO, AUDIO }
    public enum Stage { DATA_SOURCE, PREPARE_ASYNC, PREPARED, FIRST_FRAME, BUFFER_START, BUFFER_END, SEEK, ERROR,
        HISTORY_SEEK, AUDIO_FIRST_FRAME, AUDIO_SEEK_FRAME, VIDEO_SEEK_FRAME, ACCURATE_SEEK_COMPLETE,
        DASH_INDEX_PROBE, DASH_INDEX_READY, DASH_INDEX_FALLBACK, DASH_INDEX_PREFETCH,
        DASH_INDEX_PREFETCH_HIT, DASH_INDEX_RETRY, DASH_LEGACY_AUDIO_WARM, DASH_LEGACY_AUDIO_HIT, DASH_LEGACY_AUDIO_MISS }
    public enum IndexEvent { INDEX, MANIFEST, WARM }
    public enum Result { METADATA_MISSING, METADATA_INVALID, PAIR_UNAVAILABLE, CACHE_HIT,
        IN_FLIGHT, AVAILABLE, TIMELINE_MISMATCH, HTTP_STATUS, RANGE_MISMATCH,
        BODY_MISMATCH, SIDX_REJECTED, VALID, TIMEOUT, CANCELLED, IO, BYTE_LIMIT }
    public interface Clock { long nowMs(); }

    private static final int MAX_EVENTS = 96;
    private static final long CAPTURE_MS = 35_000;
    private final Clock clock;
    private final long start;
    private final String header;
    private final ArrayDeque<String> events = new ArrayDeque<>();
    private final ArrayDeque<String> samples = new ArrayDeque<>();
    private final long[][] totals = new long[3][4];
    private final long[][] previous = new long[3][4];
    private int nextRequest;

    public PlaybackStartupDiagnostics(Clock clock, boolean dash, int requested, int actual, int audioId,
                                      int codecId, boolean hardware, int sdk) {
        this.clock = clock;
        start = clock.nowMs();
        header = "Re DASH startup diag v3 mode=" + (dash ? "DASH" : "MP4")
                + " requested_qn=" + requested + " actual_qn=" + actual
                + " audio_id=" + audioId + " codecid=" + codecId + " hw_requested=" + hardware + " sdk=" + sdk;
    }

    public long elapsed() { return Math.max(0, clock.nowMs() - start); }

    public boolean active() { return elapsed() <= CAPTURE_MS; }

    private void add(ArrayDeque<String> target, String message, int limit) {
        if (target.size() >= limit) target.removeFirst();
        target.addLast("t=" + elapsed() + "ms " + message);
    }

    public synchronized void stage(Stage value, int number) {
        if (active()) add(events, value + " value=" + number, MAX_EVENTS);
    }

    public synchronized void indexProbe(Track track, IndexEvent event, Result result, int status,
                                        long headersMs, long durationMs, int size, String detail) {
        if (active()) add(events, "dash_index track=" + track + " phase=" + event + " result=" + result
                + " http=" + status + " headers_ms=" + headersMs + " total_ms=" + durationMs
                + " bytes=" + size + (detail == null || !detail.matches("[A-Z_]{1,24}") ? "" : " detail=" + detail), MAX_EVENTS);
    }

    public synchronized void routePreference(Track track, int from, long primaryMs, long chosenMs) {
        if (active()) add(events, "dash_route track=" + track + " promoted_candidate=" + from
                + " primary_observed_ms=" + primaryMs + " chosen_observed_ms=" + chosenMs, MAX_EVENTS);
    }

    public synchronized void routeSample(int request, Track track, long firstByteMs) {
        if (request != 0 && active()) add(events, "request=" + request + " dash_route_track=" + track
                + " target_first_byte_ms=" + firstByteMs, MAX_EVENTS);
    }

    public synchronized int request(Track track, String range, int sockets) {
        if (!active()) return 0;
        int id = ++nextRequest;
        String safeRange = range != null && range.length() <= 32 && range.matches("bytes=[0-9]+-[0-9]*")
                ? range : "-";
        add(events, "request=" + id + " track=" + track + " range=" + safeRange + " sockets=" + sockets, MAX_EVENTS);
        return id;
    }

    public synchronized void response(int request, int candidate, int hop, String hostname, int status,
                                      int protocol, long headersMs, long firstByteMs) {
        if (request == 0 || !active()) return;
        add(events, "request=" + request + " candidate=" + candidate + " hop=" + hop + " host=" + safeHost(hostname)
                + " http=" + status + " protocol=" + protocol + " headers_ms=" + headersMs
                + " first_byte_ms=" + firstByteMs, MAX_EVENTS);
    }

    static String safeHost(String input) {
        if (input == null || input.length() > 120 || !input.matches("[A-Za-z0-9.-]+")) return "other";
        String host = input.toLowerCase(Locale.ROOT);
        for (String suffix : new String[]{".bilivideo.com", ".bilivideo.cn", ".akamaized.net", ".edge.mountaintoys.cn"}) {
            if (host.endsWith(suffix)) return host;
        }
        return "other";
    }

    // Call immediately after upstream read or loopback write; if either blocks its counter stops.
    public synchronized void upstream(Track track, int bytes, long waitingMs) {
        long[] t = totals[track.ordinal()];
        t[0] += bytes;
        t[2] += waitingMs;
    }

    public synchronized void loopback(Track track, int bytes, long waitingMs) {
        long[] t = totals[track.ordinal()];
        t[1] += bytes;
        t[3] += waitingMs;
    }

    public synchronized void hedge(int request, int winner) {
        if (request != 0 && active()) add(events, "request=" + request
                + (winner < 0 ? " hedge=backup_started" : " hedge_winner=" + winner), MAX_EVENTS);
    }

    public synchronized void finish(int request, boolean eof) {
        if (request != 0 && active()) add(events, "request=" + request + " end=" + (eof ? "eof" : "stopped"), MAX_EVENTS);
    }

    public synchronized void sample(long nativeBytesPerSecond, int playbackPositionMs) {
        if (!active()) return;
        StringBuilder line = new StringBuilder("ijk_read_Bps=").append(nativeBytesPerSecond)
                .append(" position_ms=").append(playbackPositionMs);
        for (Track track : Track.values()) {
            long[] t = totals[track.ordinal()];
            long[] p = previous[track.ordinal()];
            line.append(' ').append(track).append("[in_B,out_B,read_ms,write_ms]=");
            for (int i = 0; i < t.length; i++) {
                if (i != 0) line.append(',');
                line.append(t[i] - p[i]);
                p[i] = t[i];
            }
        }
        add(samples, line.toString(), 72);
    }

    public synchronized String snapshot() {
        StringBuilder report = new StringBuilder(header).append('\n');
        for (String event : events) report.append(event).append('\n');
        for (String sample : samples) report.append(sample).append('\n');
        for (Track t : Track.values()) {
            long[] a = totals[t.ordinal()];
            report.append(t).append(" total_in_B=").append(a[0]).append(" total_out_B=").append(a[1]).append('\n');
        }
        return report.toString();
    }
}

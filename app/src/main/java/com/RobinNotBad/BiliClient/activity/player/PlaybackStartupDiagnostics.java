package com.RobinNotBad.BiliClient.activity.player;

import java.util.UUID;
import java.util.regex.Pattern;

/** Only relative timings, fixed event names and numbers. Never export general player logs. */
final class PlaybackStartupDiagnostics {
    interface Clock { long now(); }
    enum Stage {
        SOURCE, PREPARE_ASYNC, PREPARED, HISTORY_SEEK, EXPLICIT_SEEK, MANUAL_SEEK,
        BUFFER_START, BUFFER_END, VIDEO_FRAME, VIDEO_SEEK_FRAME, AUDIO_FRAME, AUDIO_SEEK_FRAME,
        ACCURATE_SEEK, ERROR, TIMEOUT, RETIRED, IJK_BPS
    }

    static final long WINDOW_MS = 45_000;
    private static final String NUMBER = "(?:-1|[0-9]{1,19})";
    private static final Pattern PROXY_EVENT = Pattern.compile(
            "event=(?:arm|disarm|opening|range|warm|adopt|miss|expire|start|headers|reject|fail|ready|hedge|win|fallback)"
            + " track=(?:video|audio|both) offset=" + NUMBER + " total=" + NUMBER
            + " route=" + NUMBER + " code=" + NUMBER + " ms=" + NUMBER);

    final String id = UUID.randomUUID().toString();
    private final Clock clock;
    private final long startMs;
    private final StringBuilder log = new StringBuilder();
    private int stages, samples, routes, queued;

    PlaybackStartupDiagnostics(Clock clock, long startMs, boolean dash, int requested, int actual) {
        this.clock = clock;
        this.startMs = startMs;
        log.append("origin=setDisplay unit=ms mode=").append(dash ? "DASH" : "MP4")
                .append(" requested_qn=").append(requested).append(" actual_qn=").append(actual).append('\n');
    }

    synchronized void stage(Stage stage, long value) {
        long t = clock.now() - startMs;
        if (t < 0 || t > WINDOW_MS) return;
        if (stage == Stage.IJK_BPS) {
            if (samples++ >= 64) return;
        } else if (stages++ >= 64) return;
        log.append(t).append(' ').append(stage.name()).append('=').append(value).append('\n');
    }

    synchronized void route(String line) {
        long t = clock.now() - startMs;
        if (t < 0 || t > WINDOW_MS || routes >= 96 || line == null || line.length() > 192
                || !PROXY_EVENT.matcher(line).matches()) return;
        routes++;
        log.append(t).append(' ').append(line).append('\n');
    }

    synchronized String nextSnapshot() {
        if (queued == log.length()) return null;
        queued = log.length();
        return log.toString();
    }

    synchronized void allowRetry() { queued = 0; }
}

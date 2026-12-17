package tv.biliclassic;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** One observer per player activity. No network calls or payloads, no seek or buffer decisions. */
public final class PlaybackTrace implements Runnable {
    private static final String[] FIELDS = {"seek_epoch", "audio_pts_us", "audio_dts_us", "video_pts_us",
            "video_dts_us", "rendered_pts_us", "audio_clock_us", "video_clock_us", "packet_count", "demux_error"};
    private final Handler timer = new Handler(Looper.getMainLooper());
    private String session;
    private long click, opened, seeking, buffering;
    private int sequence, frames, lastDecoder = -1;
    private boolean enabled, seen, prepared, warned, trace, available;
    private IMediaPlayer current;

    public void bind(Intent intent) {
        session = intent.getStringExtra(ClassicPlayback.SESSION);
        enabled = session != null && !session.isEmpty();
        click = intent.getLongExtra(ClassicPlayback.CLICK, now());
        ClassicSession.bind(session);
        event("lifecycle", "phase", "activity", "state", "created");
    }
    public void event(String event, Object... values) {
        if (enabled) ClassicSession.noteFor(session, event, values);
    }
    public void route(String source, boolean dash, int decoder) {
        if (!enabled) return;
        event("open", "route", source, "dash", dash, "decoder_id", decoder, "hardware_requested", decoder == 1);
    }
    public void option(IjkMediaPlayer player, int category, String key, long value) {
        player.setOption(category, key, value);
        event("option", "option", key, "code", category, "value", value);
    }
    public void option(IjkMediaPlayer player, int category, String key, String value) {
        player.setOption(category, key, value);
        // Header values, UA and user input never cross the diagnostics boundary.
        String summary = "flush_packets".equals(value) ? "flush_packets" : "aac_fixed".equals(value)
                ? "aac_fixed" : "fcc-_es2".equals(value) ? "fcc-_es2" : "enabled";
        event("option", "option", key, "code", category, "state", summary);
    }
    private static long now() { return SystemClock.elapsedRealtime(); }
    public void opening(IMediaPlayer mp) {
        if (!enabled) return;
        timer.removeCallbacks(this);
        current = mp;
        frames = 0;
        lastDecoder = -1;
        prepared = warned = seen = available = trace = false;
        opened = now();
        seeking = buffering = 0;
        try {
            if (mp instanceof IjkMediaPlayer) trace = ((IjkMediaPlayer) mp).classicTrace(true);
        } catch (RuntimeException | LinkageError failure) {
            ClassicSession.error("native", failure);
        }
        event("start", "phase", "prepare", "sequence", ++sequence, "decoder", mp instanceof IjkMediaPlayer ? "ijk" : "system");
        if (!trace) event("native", "native_trace", false, "reason", "trace_unavailable");
        timer.postDelayed(this, 500);
    }
    public void ready(IMediaPlayer mp) {
        if (mp != current) return;
        prepared = true;
        event("prepared", "stage_ms", now() - opened, "width", mp.getVideoWidth(), "height", mp.getVideoHeight());
    }
    public void info(IMediaPlayer mp, int what, int extra, int qn) {
        if (mp != current) return;
        long elapsed = now() - opened;
        event("native", "what", what, "extra", extra, "stage_ms", elapsed);
        switch (what) {
            case IMediaPlayer.MEDIA_INFO_BUFFERING_START:
                buffering = now();
                event("buffer_start", "buffering", true);
                break;
            case IMediaPlayer.MEDIA_INFO_BUFFERING_END:
                if (buffering > 0) event("buffer_end", "buffer_ms", now() - buffering, "buffering", false);
                else event("buffer_end", "buffering", false);
                buffering = 0;
                break;
            case IMediaPlayer.MEDIA_INFO_OPEN_INPUT:
                event("open", "phase", "input", "stage_ms", elapsed);
                break;
            case IMediaPlayer.MEDIA_INFO_FIND_STREAM_INFO:
                event("native", "phase", "demux", "demux_ms", elapsed);
                break;
            case IMediaPlayer.MEDIA_INFO_COMPONENT_OPEN:
                event("decoder", "phase", "open", "stage_ms", elapsed);
                break;
            case IMediaPlayer.MEDIA_INFO_AUDIO_DECODED_START:
            case IMediaPlayer.MEDIA_INFO_VIDEO_DECODED_START:
                event("decoder", "phase", "decode", "track", what == 10003 ? "audio" : "video", "decode_ms", elapsed);
                break;
            case IMediaPlayer.MEDIA_INFO_AUDIO_RENDERING_START:
                event("frame", "phase", "first_audio", "first_audio_ms", now() - click);
                break;
            case IMediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START:
                if (!seen) event("first_frame", "first_frame_ms", now() - click, "stage_ms", elapsed,
                        "selected_qn", qn, "actual_width", mp.getVideoWidth(), "actual_height", mp.getVideoHeight(),
                        "sequence", sequence);
                seen = true;
                break;
            case IMediaPlayer.MEDIA_INFO_VIDEO_SEEK_RENDERING_START:
            case IMediaPlayer.MEDIA_INFO_AUDIO_SEEK_RENDERING_START:
                if (seeking > 0) event("frame", "phase", what == 10008 ? "seek_first_video" : "first_audio",
                        "track", what == 10008 ? "video" : "audio", "post_seek_ms", now() - seeking);
                break;
            default:
                break;
        }
    }
    public void seek(long target) {
        seeking = now();
        event("seek", "target_ms", target);
    }
    public void seekComplete() {
        // Demux seek completion is not proof that audio and video have recovered.
        if (seeking > 0) event("seek_end", "phase", "demux", "seek_ms", now() - seeking);
    }
    public void texture() {
        if (enabled && ++frames == 1) event("frame", "phase", "texture", "frame_ms", now() - click);
    }
    @Override public void run() {
        IMediaPlayer player = current;
        if (!enabled || player == null) return;
        try {
            if (!seen && !warned && now() - opened >= 10000L) {
                warned = true;
                event("black_screen", "reason", "no_frame", "stage_ms", now() - opened);
            }
            if (player instanceof IjkMediaPlayer) {
                IjkMediaPlayer ijk = (IjkMediaPlayer)player;
                snapshot(ijk);
                if (prepared) {
                    int decoder = ijk.getVideoDecoder();
                    if (lastDecoder != decoder) {
                        event("decoder", "decoder_id", decoder, "phase", lastDecoder < 0 ? "open" : "switched",
                                "hardware", decoder == 2);
                        lastDecoder = decoder;
                    }
                    event("sample", "position_ms", ijk.getCurrentPosition(), "playing", ijk.isPlaying(),
                            "buffering", buffering > 0, "frames", frames, "video_fps", ijk.getVideoOutputFramesPerSecond(),
                            "decode_fps", ijk.getVideoDecodeFramesPerSecond(), "drop_rate", ijk.getDropFrameRate(),
                            "width", ijk.getVideoWidth(), "height", ijk.getVideoHeight(),
                            "video_ms", ijk.getVideoCachedDuration(), "audio_ms", ijk.getAudioCachedDuration(),
                            "video_packets", ijk.getVideoCachedPackets(), "audio_packets", ijk.getAudioCachedPackets(),
                            "video_bytes", ijk.getVideoCachedBytes(), "audio_bytes", ijk.getAudioCachedBytes(),
                            "traffic_bytes", ijk.getTrafficStatisticByteCount(), "bitrate", ijk.getBitRate(),
                            "speed_bps", ijk.getTcpSpeed(), "source", "ijk", "seek_load_ms", ijk.getSeekLoadDuration(),
                            "av_diff_ms", ijk.getVideoAudioClockDifferenceSeconds() * 1000f);
                }
            } else if (prepared) {
                event("sample", "position_ms", player.getCurrentPosition(), "playing", player.isPlaying(),
                        "width", player.getVideoWidth(), "height", player.getVideoHeight(), "frames", frames, "source", "system");
            }
        } catch (RuntimeException | LinkageError failure) {
            ClassicSession.error("native", failure);
        }
        if (current == player) timer.postDelayed(this, 500);
    }
    private void snapshot(IjkMediaPlayer ijk) {
        if (!trace || ijk.classicMetric(83101) != 1) return;
        ArrayList<Object> items = new ArrayList<>();
        for (int i = 0; i < FIELDS.length; i++) {
            long value = ijk.classicMetric(83102 + i);
            if (value == Long.MIN_VALUE) continue;
            items.add(FIELDS[i]);
            items.add(value);
        }
        if (items.isEmpty()) return;
        if (!available) {
            available = true;
            event("native", "native_trace", true, "phase", "demux_render");
        }
        items.add("phase"); items.add("demux_render");
        items.add("native_trace"); items.add(true);
        event("sync", items.toArray());
    }
    public void release() {
        timer.removeCallbacks(this);
        if (current != null) {
            event("release", "sequence", sequence, "stage_ms", now() - opened);
            current = null;
        }
    }
    public void finish() {
        release();
        event("lifecycle", "state", "destroyed");
        ClassicSession.end(session, "destroy");
        enabled = false;
    }
}

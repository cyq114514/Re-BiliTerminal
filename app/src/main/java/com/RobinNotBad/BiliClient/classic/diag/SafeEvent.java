package com.RobinNotBad.BiliClient.classic.diag;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Like PlaybackStartupDiagnostics, persist typed measurements rather than trying to
 * redact arbitrary logs. No raw API JSON, URL, message, account, Throwable.toString(),
 * cookie, header or signed query is a valid input to the output schema.
 */
final class SafeEvent {
    private SafeEvent() {}
    static Set<String> words(String words) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(words.split(" "))));
    }

    static final Set<String> EVENTS = words(
            "click api_request api_response auth quality track selection cdn retry dns connect tls http range proxy " +
            "buffer_start buffer_end sample prepared first_frame frame drop seek seek_end sync native decoder " +
            "option surface black_screen timeout error release pause resume focus start stop lifecycle network " +
            "fallback open playurl");
    private static final Set<String> NUMBERS = words(
            "qn quality requested_qn returned_qn actual_qn selected_qn id codecid bandwidth bitrate width height " +
            "fps codec_id track_id status attempt code offset size bytes start end duration_ms elapsed_ms " +
            "dns_ms connect_ms tls_ms ttfb_ms speed_bps video_bytes audio_bytes video_ms audio_ms buffer_ms " +
            "buffer_count position_ms target_ms clock_ms delta_ms audio_pts_us video_pts_us audio_dts_us " +
            "video_dts_us av_delta_ms dropped frames fnval fnver first_frame_ms video_fps decode_fps " +
            "drop_rate video_packets audio_packets traffic_bytes seek_load_ms decoder_id buffer_limit what " +
            "extra value audio_id stage_ms actual_width actual_height av_diff_ms video_buffer_ms " +
            "audio_buffer_ms read_ms demux_ms decode_ms request_ms retry_count video_speed_bps " +
            "audio_speed_bps candidate candidate_count duration_us connect_count expected_bytes " +
            "frame_ms first_audio_ms post_seek_ms sequence request_id level rotation sdk api_code " +
            "api_status buffer_percent stream_count track_count video_count audio_count seek_ms " +
            "start_ms end_ms range_start range_end header_ms retry_ms http_code status_code " +
            "seek_epoch audio_clock_us video_clock_us rendered_pts_us packet_count demux_error");
    private static final Set<String> FLAGS = words(
            "hardware login vip valid authenticated cookie_valid fourk platform_web dash fallback success " +
            "retry available selected supported secure ranged full_response direct simulated stereo hdr " +
            "licensed can_play has_cookie has_video has_audio hw auth_ok downgraded is_vip playing buffering " +
            "resumed surface_ready hardware_requested has_referer has_origin has_ua has_range valid_auth " +
            "sign_wbi cookie_present platform_pc voice_balance gaia_avoided audio_selected video_selected native_trace");
    private static final Set<String> CATEGORIES = words(
            "codec route phase track reason kind decoder option format mode method endpoint protocol state " +
            "source result action transport network mime native_level tag event_name direction error_type");
    private static final Set<String> TOKENS = words(
            "unknown other ugc pgc video audio bangumi episode multipart part live local test fixture injected " +
            "none enabled disabled auto manual online offline current completed complete finish exit destroy " +
            "stop stopped release cancelled replaced paused resumed pause resume start activity app caller " +
            "retry error failure fail eof mismatch unsupported unavailable unauthorized denied invalid missing " +
            "ok success timeout slow timeout_read timeout_connect disconnect http_error interrupted closed " +
            "black_screen no_frame no_audio no_video first_frame hardware software hardware_fallback " +
            "media_codec mediacodec ffmpeg ijk ijkplayer platform surface surfaceview textureview system " +
            "set_display data_source decoder default direct proxy local_proxy local_stream dash_ts ts " +
            "dash mp4 durl flv hls mpd m4s fmp4 avc h264 h265 hevc av1 vp9 vp8 aac flac eac3 ac3 " +
            "dolby hdr hdr10 hz60 hdr_vivid video/avc video/hevc video/av01 video/mp4 audio/mp4 " +
            "api wbi playurl pgc_playurl ugc_playurl view detail season nav auth " +
            "get post head http https http/1.1 h2 http/2 https_only android web mobile " +
            "primary backup backup_url first second selected fallback lower quality permission vip " +
            "video_only audio_only no_stream no_dash no_durl no_matching_track codec_mismatch " +
            "range segment index sidx metadata manifest init open read write close prepare prepared " +
            "buffering buffer_end buffer_start play playing seek seeking seek_end render decode demux " +
            "first_audio first_video created changed destroyed attached detached visible hidden " +
            "warning info warn fatal debug trace normal basic detailed verbose high medium low " +
            "player codec format audio_track video_track request response connect dns tls timeout " +
            "online_video series vod trial end ready block begin abort redirect " +
            "media cached cache preferred standard premium standalone proxy_error input option_set warmup " +
            "demux_render trace_unavailable retry_limit texture surface_changed first_video_packet first_audio_packet seek_first_video " +
            "filter no_matching_epoch selection switched connection base_url progress stalled recovered " +
            "release_start release_end foreground background click zero legacy overlay-format " +
            "mediacodec-all-videos mediacodec-handle-resolution-change mediacodec-timeout audiotrack-buffer " +
            "mediacodec-reorder max-fps video-pictq-size vn an skip_loop_filter skip_frame aac_fixed threads " +
            "audio-codec video-preroll-frames opensles opensles-buffer dns_cache_clear flush_packets " +
            "user_agent headers fcc-_es2 " +
            "packet-buffering max-buffer-size seek-at-start start-on-prepared fflags framedrop " +
            "probesize analyzeduration mediacodec-hevc mediacodec-avc mediacodec-auto-rotate " +
            "reconnect accurate-seek-timeout enable-accurate-seek min-frames soundtouch");
    private static final Set<String> ENDPOINTS = words(
            "/x/player/playurl /x/player/wbi/playurl /x/web-interface/view /x/web-interface/nav " +
            "/pgc/player/web/playurl /pgc/player/web/v2/playurl /pgc/view/web/season /x/player/pagelist");
    private static final Set<String> HOSTS = words("api.bilibili.com www.bilibili.com api.biliapi.net");
    private static final String[] CDN = {".bilivideo.com", ".bilivideo.cn", ".biliapi.net",
            ".akamaized.net", ".mcdn.bilivideo.cn", ".mountaintoys.cn"};
    private static final Pattern CODEC = Pattern.compile(
            "(?:avc[13]|hev1|hvc1|av01|vp09|mp4a)(?:[.][a-f0-9]{1,8}){1,5}");
    private static final Pattern EXTENDED_CODEC = Pattern.compile(
            "(?:hev1|hvc1)\\.[abc]?[0-9]{1,3}\\.[0-9a-f]{1,8}\\.[lh][0-9]{1,3}(?:\\.[0-9a-f]{1,2}){0,6}" +
            "|av01\\.[0-2]\\.[0-9]{2}[mh]\\.(?:08|10|12)(?:\\.[0-9]{1,3}){0,6}" +
            "|(?:dvhe|dvh1)\\.[0-9]{2}\\.[0-9]{2}");
    private static final Pattern FRAME = Pattern.compile("[a-zA-Z0-9_$<>.]{1,180}");
    private static final Pattern SESSION = Pattern.compile("[0-9]{13}-[a-f0-9]{16}");

    static boolean validId(String id) { return id != null && SESSION.matcher(id).matches(); }

    static String token(String raw) {
        if (raw == null || raw.length() > 64) return "unknown";
        String value = raw.toLowerCase(Locale.ROOT);
        return TOKENS.contains(value) || EVENTS.contains(value) ? value : "other";
    }

    // A signed token can also hide in a hostname. Only disclose the service family, not node labels.
    private static String host(String raw) {
        if (raw.length() > 255) return "other";
        String h = raw.toLowerCase(Locale.ROOT);
        if (HOSTS.contains(h)) return h;
        if ("127.0.0.1".equals(h) || "localhost".equals(h)) return "loopback";
        for (String suffix : CDN) if (h.endsWith(suffix)) return "*" + suffix;
        return "other";
    }

    // Normal logging retains one-shot milestones, not a frame-by-frame burst.
    static boolean frameMilestone(Object[] attrs) {
        if (attrs == null) return false;
        for (int i = 0; i + 1 < Math.min(96, attrs.length); i += 2) {
            if ("post_seek_ms".equals(attrs[i]) || "first_audio_ms".equals(attrs[i]) ||
                    "frame_ms".equals(attrs[i])) return true;
        }
        return false;
    }

    static Map<String, Object> clean(Object[] attrs) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (attrs == null) return out;
        for (int i = 0; i + 1 < Math.min(96, attrs.length); i += 2) {
            if (!(attrs[i] instanceof String)) continue;
            String k = (String) attrs[i];
            if (k.length() > 40) continue;
            Object v = attrs[i + 1];
            if ((FLAGS.contains(k) || "demux_error".equals(k)) && v instanceof Boolean) {
                out.put(k, v);
            } else if ((NUMBERS.contains(k) || FLAGS.contains(k)) &&
                    (v instanceof Integer || v instanceof Long || v instanceof Float ||
                            v instanceof Double || v instanceof Short || v instanceof Byte)) {
                // Native property ABI uses INT64_MIN for missing PTS/DTS or clocks. Zero is valid.
                if (v instanceof Long && (Long) v == Long.MIN_VALUE) continue;
                double n = ((Number) v).doubleValue();
                if (Double.isNaN(n) || Double.isInfinite(n)) continue;
                if (FLAGS.contains(k)) {
                    if (n == 0 || n == 1) out.put(k, n == 1);
                } else out.put(k, v);
            } else if (v instanceof String) {
                String s = (String) v;
                if ("host".equals(k)) out.put(k, host(s));
                if (!CATEGORIES.contains(k) || s.length() > 96) continue;
                if ("endpoint".equals(k) && ENDPOINTS.contains(s)) out.put(k, s);
                else if ("codec".equals(k) && (CODEC.matcher(s.toLowerCase(Locale.ROOT)).matches()
                        || EXTENDED_CODEC.matcher(s.toLowerCase(Locale.ROOT)).matches())) out.put(k, s);
                else out.put(k, token(s));
            }
        }
        return out;
    }

    static Map<String, Object> failure(String phase, Throwable error) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("phase", token(phase));
        List<String> stack = new ArrayList<>();
        for (int cause = 0; cause < 3 && error != null; cause++, error = error.getCause()) {
            // Never stringify the exception: messages may contain a full request or response.
            String type = error.getClass().getName();
            stack.add(FRAME.matcher(type).matches() ? type : "Throwable");
            StackTraceElement[] trace = error.getStackTrace();
            for (int n = 0; n < Math.min(24, trace.length); n++) {
                StackTraceElement f = trace[n];
                String c = f.getClassName();
                String m = f.getMethodName();
                if (FRAME.matcher(c).matches() && FRAME.matcher(m).matches() &&
                        (c.startsWith("com.RobinNotBad.") || c.startsWith("tv.") ||
                        c.startsWith("java.") || c.startsWith("android.") ||
                        c.startsWith("okhttp3.") || c.startsWith("okio.") || c.length() <= 10)) {
                    stack.add(c + "#" + m + ":" + f.getLineNumber());
                }
            }
        }
        out.put("stack", stack);
        return out;
    }
}

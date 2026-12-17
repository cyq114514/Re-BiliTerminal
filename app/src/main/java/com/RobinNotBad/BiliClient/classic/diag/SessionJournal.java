package com.RobinNotBad.BiliClient.classic.diag;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Single-writer session ledger. No Android dependency: crash/rotation/privacy are JVM-tested. */
final class SessionJournal implements Closeable {
    static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    static final String[] STREAMS = {"timeline.jsonl", "api_requests.jsonl", "player.log",
            "native.log", "performance.csv", "av_sync.csv", "crash.log"};
    static final String[] SNAPSHOTS = {"device_info.json", "dash_streams.json", "summary.json"};
    static final String[] COMMON = {"session_id", "event_id", "utc_ms", "elapsed_ms", "event"};
    static final String[] PERFORMANCE = ("position_ms speed_bps video_speed_bps audio_speed_bps " +
            "video_ms audio_ms buffer_ms video_buffer_ms audio_buffer_ms video_bytes audio_bytes " +
            "video_packets audio_packets traffic_bytes video_fps decode_fps drop_rate dropped frames " +
            "dns_ms connect_ms tls_ms ttfb_ms stage_ms seek_load_ms first_frame_ms buffer_percent " +
            "decoder_id actual_width actual_height operation_ms request_id header_ms read_ms demux_ms " +
            "decode_ms request_ms retry_count range_start range_end source track phase bytes duration_ms " +
            "first_audio_ms frame_ms post_seek_ms seek_ms bitrate status sequence").split(" ");
    static final String[] SYNC = ("position_ms target_ms clock_ms audio_pts_us video_pts_us " +
            "audio_dts_us video_dts_us delta_ms av_delta_ms av_diff_ms post_seek_ms seek_load_ms " +
            "video_ms audio_ms seek_epoch audio_clock_us video_clock_us rendered_pts_us packet_count " +
            "demux_error native_trace seek_clock_recovery_ms").split(" ");
    static final Set<String> NETWORK = SafeEvent.words(
            "api_request api_response auth playurl dns connect tls http range proxy network cdn retry timeout");
    static final Set<String> NATIVE = SafeEvent.words("native option decoder drop frame first_frame prepared");
    static final Set<String> DASH = SafeEvent.words("playurl quality track selection fallback");
    static final Set<String> METRICS = SafeEvent.words("sample first_frame prepared buffer_start buffer_end seek_end " +
            "api_response dns connect tls http range proxy network frame decoder open");
    static final Set<String> TIMING = SafeEvent.words("sync sample seek seek_end");
    static final Set<String> FAULTS = SafeEvent.words("error timeout black_screen interrupted fatal");
    static final Set<String> CRITICAL = SafeEvent.words(
            "click end fatal error seek seek_end first_frame timeout black_screen interrupted selection");
    static final int MAX_SESSIONS = 20;

    private final File dir;
    private final String id;
    private final long originNanos;
    private final long originWall;
    private final Map<String, Object> summary = new LinkedHashMap<>();
    private final List<Map<String, Object>> inventory = new ArrayList<>();
    private final Map<String, Stream> files = new LinkedHashMap<>();
    private long serial, lastMs;
    private int errors, stalls, rotations, omitted;
    private long stallSince = -1, buffered, seekSince = -1;
    private boolean dirty, closed, inventoryDirty = true;
    private long lastEpoch = -1, beforeSeekEpoch = -1, syncPendingSince = -1, lastClockMs = -1;
    private long stableEpoch = -1, stableRender = Long.MIN_VALUE, stableAudio = Long.MIN_VALUE;

    SessionJournal(File root, String id, String kind, long wall, long now,
                   Map<String,Object> device, long perFileBytes) throws IOException {
        if (!SafeEvent.validId(id)) throw new IOException("bad session");
        this.id = id;
        this.originNanos = now;
        this.originWall = wall;
        this.dir = new File(root, id);
        if (!dir.mkdirs()) throw new IOException("session create failed");
        try {
            Map<String, Object> environment = base("device", 0, 0);
            environment.put("device", device);
            replace(dir, "device_info.json", environment);
            summary.put("session_id", id);
            summary.put("started_utc_ms", wall);
            summary.put("kind", SafeEvent.token(kind));
            summary.put("state", "open");
            summary.put("schema_version", 1);
            summary.put("timing", "elapsed_ms: monotonic relative to playback request");
            summary.put("native_scope", "structured IJK callbacks and available counters; no raw Logcat");
            summary.put("packet_pts_dts", "not observed; blank CSV cells mean unavailable");
            for (String name : STREAMS) {
                String[] cols = name.equals("performance.csv") ? PERFORMANCE :
                        name.equals("av_sync.csv") ? SYNC : null;
                files.put(name, new Stream(dir, name, cols, perFileBytes));
            }
            append("click", now, SafeEvent.clean(new Object[]{"kind", kind}));
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    void updateDevice(Map<String,Object> device) throws IOException {
        Map<String, Object> environment = base("device", 0, 0);
        environment.put("device", device);
        replace(dir, "device_info.json", environment);
    }

    private Map<String, Object> base(String type, long number, long at) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("session_id", id);
        m.put("event_id", number);
        m.put("utc_ms", originWall + at);
        m.put("elapsed_ms", at);
        m.put("event", type);
        return m;
    }

    void append(String type, long nanos, Map<String, Object> attrs) throws IOException {
        if (closed || (!SafeEvent.EVENTS.contains(type) && !"end".equals(type) && !"fatal".equals(type))) return;
        long ms = Math.max(0, (nanos - originNanos) / 1_000_000L);
        lastMs = Math.max(lastMs, ms);
        Map<String, Object> row = base(type, ++serial, ms);
        // Source-provided per-operation duration is separate from the common session clock.
        if (attrs.containsKey("elapsed_ms")) row.put("operation_ms", attrs.get("elapsed_ms"));
        for (Map.Entry<String,Object> e : attrs.entrySet()) if (!row.containsKey(e.getKey())) row.put(e.getKey(),e.getValue());
        observeClocks(type, ms, row);
        byte[] line = bytes(JSON.toJson(row) + "\n");
        appendLine("timeline.jsonl", line);
        if (NETWORK.contains(type)) appendLine("api_requests.jsonl", line);
        if (NATIVE.contains(type) || attrs.containsKey("native_trace") || attrs.containsKey("demux_error")) {
            appendLine("native.log", line);
        }
        if (FAULTS.contains(type)) { appendLine("crash.log", line); errors++; }
        if (!"sample".equals(type) && !"frame".equals(type) && !"sync".equals(type)) appendLine("player.log", line);
        if (METRICS.contains(type) || attrs.containsKey("demux_ms") || attrs.containsKey("decode_ms")) {
            appendLine("performance.csv", csv(row, PERFORMANCE));
        }
        if (TIMING.contains(type) || attrs.containsKey("native_trace") || attrs.containsKey("post_seek_ms")) {
            appendLine("av_sync.csv", csv(row, SYNC));
        }
        if (DASH.contains(type)) {
            if (inventory.size() >= 80) { inventory.remove(0); omitted++; }
            inventory.add(row);
            inventoryDirty = true;
        }
        if ("buffer_start".equals(type) && stallSince < 0) { stallSince = ms; stalls++; }
        if ("buffer_end".equals(type) && stallSince >= 0) {
            buffered += Math.max(0, ms - stallSince);
            stallSince = -1;
        }
        if ("seek".equals(type)) seekSince = ms;
        if ("seek_end".equals(type) && seekSince >= 0) {
            summary.put("last_seek_callback_ms", Math.max(0, ms - seekSince));
            seekSince = -1;
        }
        if (("first_frame".equals(type) || "prepared".equals(type)) && !summary.containsKey(type + "_ms")) {
            summary.put(type + "_ms", ms);
        }
        for (String k : new String[]{"requested_qn", "returned_qn", "actual_qn", "selected_qn",
                "actual_width", "actual_height", "decoder_id", "simulated", "dash"}) {
            if (attrs.containsKey(k)) summary.put(k, attrs.get(k));
        }
        if (attrs.containsKey("native_trace")) {
            summary.put("native_trace", attrs.get("native_trace"));
            if (Boolean.TRUE.equals(attrs.get("native_trace")) &&
                    (attrs.containsKey("audio_pts_us") || attrs.containsKey("video_pts_us") ||
                    attrs.containsKey("audio_dts_us") || attrs.containsKey("video_dts_us"))) {
                summary.put("packet_pts_dts", "sampled last demux packet, not every decoded or displayed frame");
            }
        }
        if (attrs.get("speed_bps") instanceof Number) {
            long rate = ((Number) attrs.get("speed_bps")).longValue();
            // IJK reads from the local proxy in DASH mode. Never compare that 2 s sampler
            // as if it were a per-track upstream transfer or a measure of available Wi-Fi.
            String key = null;
            if ("ijk".equals(attrs.get("source"))) key = "peak_ijk_read_bps";
            else if ("proxy".equals(attrs.get("source"))) {
                if ("video".equals(attrs.get("track"))) key = "peak_proxy_video_bps";
                if ("audio".equals(attrs.get("track"))) key = "peak_proxy_audio_bps";
            }
            if (key != null) {
                Number previous = (Number) summary.get(key);
                if (rate >= 0 && (previous == null || rate > previous.longValue())) summary.put(key, rate);
            }
        }
        if (row.get("av_delta_ms") instanceof Number) {
            double delta = Math.abs(((Number) row.get("av_delta_ms")).doubleValue());
            Number previous = (Number) summary.get("peak_abs_av_delta_ms");
            if (previous == null || delta > previous.doubleValue()) summary.put("peak_abs_av_delta_ms", delta);
        }
        if ("end".equals(type)) {
            summary.put("state", "closed");
            summary.put("reason", attrs.get("reason"));
        } else if ("fatal".equals(type)) summary.put("state", "crash");
        dirty = true;
        if (CRITICAL.contains(type)) flush();
    }

    /**
     * Measure only observed render-clock convergence, never infer sync from a seek callback,
     * decoder readiness or demux PTS. Require a known change of native seek generation,
     * followed by two distinct advancing frames with advancing audio in the same generation.
     * At the sampler cadence this is an upper bound, not a perceptual sync guarantee.
     */
    private void observeClocks(String type, long ms, Map<String,Object> row) {
        if ("seek".equals(type)) {
            beforeSeekEpoch = lastEpoch;
            syncPendingSince = ms;
            stableEpoch = -1;
            summary.remove("seek_clock_recovery_ms");
            summary.put("seek_clock_observation",
                    "unconfirmed: need a new epoch and two advancing render/audio samples within 80 ms");
        }
        if (!Boolean.TRUE.equals(row.get("native_trace")) || !(row.get("seek_epoch") instanceof Number)) return;
        long epoch = ((Number) row.get("seek_epoch")).longValue();
        if (epoch < 0 || ms < lastClockMs) return;
        lastClockMs = ms;
        lastEpoch = epoch;
        if (!(row.get("audio_clock_us") instanceof Number) || !(row.get("video_clock_us") instanceof Number)
                || !(row.get("rendered_pts_us") instanceof Number)) {
            stableEpoch = -1;
            return;
        }
        long audio = ((Number) row.get("audio_clock_us")).longValue();
        long video = ((Number) row.get("video_clock_us")).longValue();
        long rendered = ((Number) row.get("rendered_pts_us")).longValue();
        double difference = ((double) audio - (double) video) / 1000d;
        row.put("av_delta_ms", difference);
        if (syncPendingSince < 0 || ms < syncPendingSince || beforeSeekEpoch < 0 || epoch <= beforeSeekEpoch) return;
        if (Math.abs(difference) > 80) {
            stableEpoch = -1;
            return;
        }
        if (stableEpoch == epoch && rendered > stableRender && audio > stableAudio) {
            long elapsed = ms - syncPendingSince;
            row.put("seek_clock_recovery_ms", elapsed);
            summary.put("seek_clock_recovery_ms", elapsed);
            summary.put("seek_clock_observation", "two advancing render/audio samples within 80 ms, not perceptual sync");
            syncPendingSince = -1;
        }
        stableEpoch = epoch;
        stableRender = rendered;
        stableAudio = audio;
    }

    void recordLoss(int count) {
        if (count <= 0) return;
        omitted += count;
        dirty = true;
    }

    void resize(long newBudget) throws IOException {
        for (Stream stream : files.values()) {
            if (stream.resize(newBudget)) { rotations++; dirty = true; }
        }
        flush();
    }

    private void appendLine(String name, byte[] data) throws IOException {
        if (files.get(name).line(data)) rotations++;
    }

    void flush() throws IOException {
        if (!dirty || closed) return;
        for (Stream stream : files.values()) stream.out.flush();
        summary.put("event_id", serial);
        summary.put("elapsed_ms", lastMs);
        summary.put("utc_ms", originWall + lastMs);
        summary.put("errors", errors);
        summary.put("buffer_count", stalls);
        summary.put("buffer_total_ms", buffered + (stallSince < 0 ? 0 : Math.max(0, lastMs - stallSince)));
        summary.put("rotations", rotations);
        summary.put("omitted", omitted);
        if (inventoryDirty) {
            Map<String, Object> inventoryFile = base("streams", serial, lastMs);
            inventoryFile.put("events", inventory);
            replace(dir, "dash_streams.json", inventoryFile);
            inventoryDirty = false;
        }
        replace(dir, "summary.json", summary);
        dirty = false;
    }

    @Override public void close() throws IOException {
        if (closed) return;
        try { flush(); }
        finally {
            closed = true;
            IOException error = null;
            for (Stream stream : files.values()) {
                try { stream.close(); } catch (IOException e) { error = e; }
            }
            if (error != null) throw error;
        }
    }

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static byte[] csv(Map<String, Object> row, String[] fields) {
        StringBuilder out = new StringBuilder();
        for (String k : COMMON) out.append(row == null ? k : row.get(k)).append(',');
        for (String k : fields) {
            Object value = row == null ? k : row.get(k);
            if (value != null) out.append(value);
            out.append(',');
        }
        out.setCharAt(out.length() - 1, '\n');
        return bytes(out.toString());
    }

    private static void replace(File dir, String name, Object data) throws IOException {
        File temp = new File(dir, name + ".new");
        try (FileOutputStream output = new FileOutputStream(temp)) {
            output.write(bytes(JSON.toJson(data) + "\n"));
        }
        if (!temp.renameTo(new File(dir, name))) throw new IOException("atomic file replace failed");
    }

    private static final class Stream implements Closeable {
        final File file;
        long budget;
        final byte[] header;
        OutputStream out;
        long written;
        Stream(File dir, String name, String[] fields, long budget) throws IOException {
            file = new File(dir, name);
            this.budget = budget;
            header = fields == null ? new byte[0] : csv(null, fields);
            open();
        }
        private void open() throws IOException {
            out = new BufferedOutputStream(new FileOutputStream(file), 4096);
            out.write(header);
            written = header.length;
        }
        boolean line(byte[] line) throws IOException {
            boolean rotate = written + line.length > budget && written > header.length;
            if (rotate) {
                out.close();
                if (!file.renameTo(new File(file.getParentFile(), file.getName() + ".prev"))) {
                    throw new IOException("history rotation failed");
                }
                open();
            }
            out.write(line);
            written += line.length;
            return rotate;
        }
        /** Keep complete recent rows and any CSV header when reducing a live quota.
         * Replacing, rather than truncating, preserves descriptors already pinned for export. */
        boolean resize(long cap) throws IOException {
            budget = cap;
            File previous = new File(file.getParentFile(), file.getName() + ".prev");
            boolean removed = previous.length() > cap;
            if (removed && !previous.delete()) throw new IOException("old segment unavailable");
            if (written <= cap) return removed;
            out.flush();
            File replacement = new File(file.getParentFile(), file.getName() + ".new");
            try (RandomAccessFile old = new RandomAccessFile(file, "r");
                 FileOutputStream target = new FileOutputStream(replacement)) {
                target.write(header);
                old.seek(Math.max(0, old.length() - cap + header.length - 1));
                int b;
                while ((b = old.read()) >= 0 && b != '\n') { /* Skip the torn first row. */ }
                byte[] buffer = new byte[8192];
                int n;
                while ((n = old.read(buffer)) >= 0) target.write(buffer, 0, n);
            }
            if (!replacement.renameTo(file)) throw new IOException("resize failed");
            out.close();
            out = new BufferedOutputStream(new FileOutputStream(file, true), 4096);
            written = file.length();
            return true;
        }
        @Override public void close() throws IOException { out.close(); }
    }

    static List<File> list(File root) {
        List<File> dirs = new ArrayList<>();
        File[] files = root.listFiles();
        if (files != null) for (File file : files) {
            if (SafeEvent.validId(file.getName()) && file.isDirectory()) dirs.add(file);
        }
        Collections.sort(dirs, (a, b) -> b.getName().compareTo(a.getName()));
        return dirs;
    }

    static long bytesIn(File dir) {
        long bytes = 0;
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) if (f.isFile()) bytes += f.length();
        return bytes;
    }

    static void prune(File root, Set<String> active, long bytes, boolean clear) {
        long total = 0;
        int kept = 0;
        List<File> dirs = list(root);
        for (File d : dirs) if (active.contains(d.getName())) { total += bytesIn(d); kept++; }
        for (File d : dirs) {
            if (active.contains(d.getName())) continue;
            long size = bytesIn(d);
            if (!clear && total + size <= bytes && kept < MAX_SESSIONS) {
                total += size;
                kept++;
                continue;
            }
            File[] files = d.listFiles();
            if (files != null) for (File f : files) if (f.isFile()) f.delete();
            d.delete();
        }
    }

    /** Trim only an incomplete final line after a process kill. Never invent missing crashes. */
    static void recover(File root) {
        for (File d : list(root)) {
            try {
                JsonObject s = readJson(new File(d, "summary.json"));
                if (s.has("state") && !"open".equals(s.get("state").getAsString())) continue;
                for (String name : STREAMS) {
                    File f = new File(d, name);
                    if (!f.exists()) {
                        String[] fields = "performance.csv".equals(name) ? PERFORMANCE :
                                "av_sync.csv".equals(name) ? SYNC : null;
                        try (Stream stream = new Stream(d, name, fields, 65536)) { stream.out.flush(); }
                    }
                    try (RandomAccessFile file = new RandomAccessFile(f, "rw")) {
                        long n = file.length();
                        while (n > 0) {
                            file.seek(n-1);
                            if (file.read() == '\n') break;
                            n--;
                        }
                        if (n != file.length()) file.setLength(n);
                        if (n == 0 && ("performance.csv".equals(name) || "av_sync.csv".equals(name))) {
                            file.seek(0);
                            file.write(csv(null, "performance.csv".equals(name) ? PERFORMANCE : SYNC));
                        }
                    }
                }
                String id = d.getName();
                long wall = Long.parseLong(id.substring(0, 13));
                long elapsed = s.has("elapsed_ms") ? s.get("elapsed_ms").getAsLong() : 0;
                long serial = s.has("event_id") ? s.get("event_id").getAsLong() : 0;
                File timeline = new File(d, "timeline.jsonl");
                // A late periodic flush may have written more events than the last JSON snapshot.
                try (RandomAccessFile file = new RandomAccessFile(timeline, "r")) {
                    if (file.length() > 1) {
                        long pos = file.length()-2;
                        while (pos >= 0 && file.length()-pos <= 65536) {
                            file.seek(pos);
                            if (file.read() == '\n') break;
                            pos--;
                        }
                        file.seek(pos+1);
                        String last = file.readLine();
                        if (last != null && !last.isEmpty()) {
                            try {
                                JsonObject event = new JsonParser().parse(last).getAsJsonObject();
                                serial = Math.max(serial, event.get("event_id").getAsLong());
                                elapsed = Math.max(elapsed, event.get("elapsed_ms").getAsLong());
                            } catch (RuntimeException ignored) { /* Preserve the previous snapshot. */ }
                        }
                    }
                }
                Map<String,Object> marker = new LinkedHashMap<>();
                marker.put("session_id", id);
                marker.put("event_id", serial + 1);
                marker.put("utc_ms", wall + elapsed);
                marker.put("elapsed_ms", elapsed);
                marker.put("event", "interrupted");
                marker.put("recovered_utc_ms", System.currentTimeMillis());
                byte[] line = bytes(JSON.toJson(marker) + "\n");
                for (String name : new String[]{"timeline.jsonl","crash.log","player.log"}) {
                    try (FileOutputStream o = new FileOutputStream(new File(d, name), true)) { o.write(line); }
                }
                s.addProperty("session_id", id);
                s.addProperty("event_id", serial + 1);
                s.addProperty("started_utc_ms", wall);
                s.addProperty("utc_ms", wall + elapsed);
                s.addProperty("elapsed_ms", elapsed);
                s.addProperty("state","interrupted");
                s.addProperty("reason","process ended without session close; not proof of crash");
                for (String name : new String[]{"device_info.json", "dash_streams.json"}) {
                    if (!new File(d, name).isFile()) replace(d, name, marker);
                }
                replace(d,"summary.json",s);
            } catch (IOException | RuntimeException ignored) { /* Other sessions remain usable. */ }
        }
    }

    private static JsonObject readJson(File file) throws IOException {
        if (!file.isFile() || file.length() > 128 * 1024) return new JsonObject();
        try (FileInputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[2048];
            int n;
            while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
            return new JsonParser().parse(new String(out.toByteArray(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException malformed) {
            return new JsonObject();
        }
    }

    static String state(File dir) {
        try {
            JsonObject s = readJson(new File(dir, "summary.json"));
            return s.has("state") ? s.get("state").getAsString() : "interrupted";
        } catch (IOException | RuntimeException ignored) { return "unavailable"; }
    }

    /**
     * Open a bounded point-in-time snapshot on the writer, then compress on another executor.
     * Each open descriptor pins its old file even when the writer rotates it. Length is fixed
     * at the barrier so no partial line or later session is mixed into the export.
     */
    static final class Snapshot implements Closeable {
        private final List<Part> parts = new ArrayList<>();
        Snapshot(File root, boolean all) throws IOException {
            try {
                List<File> dirs = list(root);
                if (dirs.isEmpty()) throw new IOException("no sessions");
                for (File d : dirs) {
                    for (String file : SNAPSHOTS) add(d, file);
                    for (String file : STREAMS) {
                        if (new File(d, file + ".prev").isFile()) add(d, file + ".prev");
                        add(d, file);
                    }
                    if (!all) break;
                }
            } catch (IOException | RuntimeException e) {
                close();
                throw e;
            }
        }
        private void add(File d, String name) throws IOException {
            File f = new File(d, name);
            if (!new File(d.getParentFile().getCanonicalFile(), d.getName()).equals(d.getCanonicalFile()) ||
                    !new File(d.getCanonicalFile(), name).equals(f.getCanonicalFile())) throw new IOException("unexpected path");
            parts.add(new Part(f, d.getName() + "/" + name));
        }
        void zip(OutputStream destination) throws IOException {
            try (ZipOutputStream zip = new ZipOutputStream(destination)) {
                zip.setLevel(2);
                zip.putNextEntry(new ZipEntry("README.txt"));
                zip.write(bytes("Classic Lab / local diagnostics v1\n" +
                        "Session prefix = UTC milliseconds. Join session_id + event_id; elapsed_ms is monotonic.\n" +
                        "Read rotated *.prev first. Check summary.json omissions and rotations. " +
                        "Closing during a live export leaves state=open; interrupted != proven crash.\n" +
                        "api_requests includes only structured fields. No authorization or signed URLs. " +
                        "native.log contains safe native callbacks, never unfiltered Logcat.\n" +
                        "speed_bps and peak_*_bps are BYTES/s. source=ijk: local read sampler. " +
                        "source=proxy: upstream bytes read per track/request window, including read pauses. " +
                        "Neither is link capacity. Track peaks are not concurrent; do not sum them.\n" +
                        "Connect includes DNS+TLS with URLConnection; no inferred phase split. " +
                        "Unreported / blank fields are unknown, not zero. With native_trace=true the optional " +
                        "source build samples last demux PTS/DTS separately from audio/video clocks and render PTS. " +
                        "Stock IJK and system decoding may not expose these counters. " +
                        "A seek completion callback alone is not proof of perceptual A/V sync.\n" +
                        "av_delta_ms = audio minus video clock when both are exposed. seek_clock_recovery_ms " +
                        "requires two advancing sampled output clocks within 80 ms after a verified epoch change.\n" +
                        "Simulated faults are marked simulated=true. This file stays local until you share it.\n"));
                zip.closeEntry();
                byte[] buffer = new byte[16384];
                for (Part p : parts) {
                    zip.putNextEntry(new ZipEntry(p.path));
                    long remaining = p.size;
                    while (remaining > 0) {
                        int n = p.in.read(buffer, 0, (int)Math.min(remaining, buffer.length));
                        if (n < 0) throw new IOException("diagnostic snapshot truncated");
                        zip.write(buffer,0,n);
                        remaining -= n;
                    }
                    zip.closeEntry();
                }
            }
        }
        @Override public void close() {
            for (Part p : parts) try { p.in.close(); } catch (IOException ignored) {}
            parts.clear();
        }
        private static final class Part {
            final String path;
            final FileInputStream in;
            final long size;
            Part(File f, String path) throws IOException {
                this.path = path;
                size = f.length();
                in = new FileInputStream(f);
            }
        }
    }
}

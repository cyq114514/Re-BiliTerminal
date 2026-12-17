package com.RobinNotBad.BiliClient.util;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One local, bounded report; automatic checkpoints replace the same page's section. */
public final class PlaybackDiagnosticsLog {
    public static final String FILE_NAME = "dash-redirect-lab.txt";
    private static final String HEADER = "Re DASH redirect lab report v1\n";
    private static final String PREFIX = "=== session ";
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_SESSIONS = 8;
    // Do not keep a worker alive after the experiment or queue unbounded snapshots on slow storage.
    private static final ExecutorService DISK = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), r -> new Thread(r, "dash-report"));

    private PlaybackDiagnosticsLog() {}

    public static void save(File directory, String id, String trace, Runnable onFailure) {
        Runnable task = () -> {
            try {
                write(directory, id, trace);
            } catch (IOException | RuntimeException failed) {
                if (onFailure != null) onFailure.run();
            }
        };
        try {
            DISK.execute(task);
        } catch (RejectedExecutionException busy) {
            if (onFailure != null) onFailure.run();
        }
    }

    static void write(File directory, String id, String trace) throws IOException {
        if (!id.matches("[0-9a-f-]{36}")) throw new IOException("Invalid session");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Download directory not writable");
        }
        File target = new File(directory, FILE_NAME);
        String report = merge(readBounded(target), id, trace);
        File partial = File.createTempFile(".dash-redirect-lab-", ".tmp", directory);
        try {
            try (FileOutputStream stream = new FileOutputStream(partial)) {
                stream.write(report.getBytes(StandardCharsets.UTF_8));
            }
            // Same-directory rename: never truncate the last complete report on a failed write.
            if (!partial.renameTo(target)) throw new IOException("Cannot replace diagnostic report");
        } finally {
            if (partial.exists()) partial.delete();
        }
    }

    private static String readBounded(File target) throws IOException {
        if (!target.isFile() || target.length() > MAX_BYTES) return "";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(target)) {
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) != -1;) {
                if (bytes.size() + n > MAX_BYTES) return "";
                bytes.write(buffer, 0, n);
            }
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    static String merge(String existing, String id, String trace) {
        String key = PREFIX + id + " ===\n";
        ArrayDeque<String> sections = new ArrayDeque<>();
        if (existing.startsWith(HEADER)) {
            for (String section : existing.substring(HEADER.length()).split("(?m)(?=^=== session )")) {
                if (section.startsWith(PREFIX) && !section.startsWith(key)) sections.addLast(section);
            }
        }
        int maxChars = Math.min(trace.length(), 48_000); // multi-byte text still fits in the report alone
        sections.addLast(key + trace.substring(0, maxChars) + "\n");
        int size = HEADER.length();
        for (String s : sections) size += s.getBytes(StandardCharsets.UTF_8).length;
        while (sections.size() > MAX_SESSIONS || (size > MAX_BYTES && sections.size() > 1)) {
            size -= sections.removeFirst().getBytes(StandardCharsets.UTF_8).length;
        }
        StringBuilder result = new StringBuilder(HEADER);
        for (String section : sections) result.append(section);
        return result.toString();
    }
}

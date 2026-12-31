package com.RobinNotBad.BiliClient.util;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Separates new downloads by content identity; older title-only caches stay readable. */
public final class DownloadDestination {
    private static final String MARKER = ".bili-cache-identity-v1";
    private static final Pattern GENERATED_NAME = Pattern.compile(
            "(.+) \\[~(?:av[0-9]+(?:-[0-9]+)?|ep[0-9]+|src-[0-9a-f]{32}|p[0-9]+)(?:-a)?\\]");

    private DownloadDestination() {}

    public static void mark(File directory) {
        mark(directory, null);
    }

    public static void mark(File directory, AudioCacheWriteBoundary boundary) {
        if (directory == null || !GENERATED_NAME.matcher(directory.getName()).matches()) return;
        try {
            File marker = new File(directory, MARKER);
            if (boundary != null) {
                AudioCacheWriteBoundary.BoundFile bound = boundary.bind(marker);
                if (bound == null || !bound.current()) return;
                marker = bound.target();
            }
            marker.createNewFile();
        } catch (IOException | SecurityException ignored) {
            // No display metadata is safer than blocking a valid download.
        }
    }

    public static String label(File directory) {
        String physicalName = directory.getName();
        Matcher matcher = GENERATED_NAME.matcher(physicalName);
        if (matcher.matches() && new File(directory, MARKER).isFile()) return matcher.group(1);
        return physicalName;
    }

    public static File media(File root, String title, String child, long aid, long cid,
                             long epid, boolean audio, String sourceUrl) {
        boolean multipart = child != null && !child.isEmpty();
        String workId;
        if (sourceUrl != null && !sourceUrl.isEmpty()) {
            workId = "src-" + fingerprint(sourceUrl);
        } else if (multipart && aid > 0) {
            workId = "av" + aid;
        } else {
            workId = epid > 0 ? "ep" + epid : ("av" + aid + "-" + cid);
        }
        if (audio) workId += "-a";
        File work = new File(root, name(title, workId));
        return multipart ? new File(work, name(child, "p" + cid)) : work;
    }

    private static String name(String label, String id) {
        String safe = FileUtil.stringToFile(label == null ? "" : label);
        // Leave room for the identity suffix in a 255-byte filesystem component.
        int end = safe.offsetByCodePoints(0, Math.min(55, safe.codePointCount(0, safe.length())));
        String prefix = safe.substring(0, end);
        return (prefix.isEmpty() ? "下载" : prefix) + " [~" + id + "]";
    }

    private static String fingerprint(String source) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                result.append(Character.forDigit((hash[i] >>> 4) & 15, 16));
                result.append(Character.forDigit(hash[i] & 15, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}

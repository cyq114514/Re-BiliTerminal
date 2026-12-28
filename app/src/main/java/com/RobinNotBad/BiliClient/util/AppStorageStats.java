package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/** A bounded, read-only estimate of configured storage directories; not a deletion inventory. */
public final class AppStorageStats {
    public long videoBytes;
    public long pictureBytes;
    /** Application cache excluding cached APK files. */
    public long cacheBytes;
    public long imageBytes;
    public long audioBytes;
    public long otherBytes;
    public long apkBytes;
    public long availableBytes;
    public long totalBytes;
    public boolean spaceAvailable;
    public boolean partial;
    public boolean cancelled;

    // One budget for all roots, including directories. File.list() on API 19 is one
    // synchronous OS call; these are cooperative bounds between filesystem operations.
    static final int MAX_DEPTH = 8;
    static final int MAX_ENTRIES = 4096;
    static final long MAX_NANOS = 2_000_000_000L;

    public interface CancelCheck { boolean cancelled(); }
    interface Clock { long now(); }
    private static final int CACHE = 0, VIDEO = 1, PICTURE = 2;

    private AppStorageStats() {}

    public static AppStorageStats collect(Context context) {
        return collect(context, () -> false);
    }

    public static AppStorageStats collect(Context context, CancelCheck cancel) {
        AppStorageStats result = new AppStorageStats();
        Scanner scan = new Scanner(result, cancel, System::nanoTime, MAX_DEPTH, MAX_ENTRIES, MAX_NANOS);
        if (context == null) {
            result.partial = true;
            return result;
        }
        // Context.getCacheDir()/getExternalCacheDir() may create their directories.
        // Derive the existing standard app-private cache paths instead, and never call
        // FileUtil.getVideoDownloadPath(), which maintains .nomedia.
        File internal = null, external = null, video = null, pictures = null;
        try {
            File data = new File(context.getApplicationInfo().dataDir).getCanonicalFile();
            internal = safeChild(data, new File(data, "cache"), scan);
        } catch (IOException | RuntimeException failure) {
            result.partial = true;
        }
        if (!scan.stopped()) {
            try {
                String state = Environment.getExternalStorageState();
                if (Environment.MEDIA_MOUNTED.equals(state) || Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) {
                    File shared = Environment.getExternalStorageDirectory();
                    File root = shared.getCanonicalFile();
                    if (root.getParentFile() == null) throw new IOException("invalid shared storage root");
                    String pkg = context.getPackageName();
                    external = safeChild(root, new File(root, "Android/data/" + pkg + "/cache"), scan);
                    video = configuredRoot(shared, root, FileUtil.configuredVideoPath(context), pkg);
                    pictures = configuredRoot(shared, root, FileUtil.getPicturePath(), pkg);
                    if (video == null || pictures == null) result.partial = true;
                } else {
                    result.partial = true;
                }
            } catch (IOException | RuntimeException failure) {
                result.partial = true;
            }
        }
        scanRoots(scan, internal, external, video, pictures);
        if (!cancel.cancelled()) {
            try {
                StatFs statFs = new StatFs(Environment.getDataDirectory().getAbsolutePath());
                result.availableBytes = statFs.getAvailableBytes();
                result.totalBytes = statFs.getTotalBytes();
                result.spaceAvailable = true;
            } catch (RuntimeException failure) {
                // Device capacity is independent of the directory estimate.
                result.spaceAvailable = false;
            }
        }
        return result;
    }

    /** A configured shared directory may be a platform storage alias, but not a symlink
     * within that storage, its root, another app's Android directory, or a broad system
     * directory. Unsupported custom paths are reported as partial rather than scanned. */
    static File configuredRoot(File shared, File root, File path, String pkg) throws IOException {
        if (path == null || !path.isAbsolute()) return null;
        File raw = path.getAbsoluteFile();
        File alias = shared.getAbsoluteFile();
        if (!inside(alias, raw) && !inside(root, raw)) {
            for (String name : new String[]{"/sdcard", "/mnt/sdcard"}) {
                File candidate = new File(name);
                if (inside(candidate, raw) && root.equals(candidate.getCanonicalFile())) {
                    alias = candidate;
                    break;
                }
            }
        }
        File expected = raw;
        if (inside(alias, raw)) {
            expected = new File(root, raw.getPath().substring(alias.getPath().length() + 1));
        }
        if (!inside(root, expected) || !expected.equals(raw.getCanonicalFile())) {
            return null;
        }
        String relative = expected.getPath().substring(root.getPath().length() + 1);
        if (relative.indexOf('/') < 0 && relative.matches("(?i)Android|DCIM|Pictures|Download|Downloads|Documents|Movies|Music|Podcasts|Ringtones|Notifications|Alarms|Audiobooks|Recordings")) {
            return null;
        }
        if (relative.regionMatches(true, 0, "Android/", 0, 8)) {
            String media = "Android/media/" + pkg;
            String files = "Android/data/" + pkg + "/files";
            if (!relative.equals(media) && !relative.startsWith(media + "/")
                    && !relative.equals(files) && !relative.startsWith(files + "/")) {
                    return null;
            }
        }
        return expected;
    }

    private static File safeChild(File parent, File child, Scanner scan) throws IOException {
        if (!inside(parent, child) || !child.equals(child.getCanonicalFile())) {
            scan.result.partial = true;
            return null;
        }
        return child;
    }

    private static boolean inside(File parent, File child) {
        return parent != null && child != null && !parent.equals(child)
                && child.getPath().startsWith(parent.getPath() + File.separator);
    }

    private static boolean overlaps(File a, File b) {
        return a != null && b != null && (a.equals(b) || inside(a, b) || inside(b, a));
    }

    /** Pure filesystem entry point used by deterministic synthetic-fixture tests. */
    static AppStorageStats scan(File internal, File external, File video, File pictures,
                                CancelCheck cancel, Clock clock, int depth, int entries, long nanos) {
        AppStorageStats stats = new AppStorageStats();
        Scanner scanner = new Scanner(stats, cancel, clock, depth, entries, nanos);
        scanRoots(scanner, internal, external, video, pictures);
        return stats;
    }

    private static void scanRoots(Scanner scan, File internal, File external, File video, File pictures) {
        // Scan each physical directory at most once; never attribute a custom path
        // overlapping cache or another download path to two categories.
        boolean badVideo = overlaps(video, internal) || overlaps(video, external) || overlaps(video, pictures);
        boolean badPicture = overlaps(pictures, internal) || overlaps(pictures, external) || overlaps(pictures, video);
        if (overlaps(internal, external)) {
            if (!internal.equals(external)) scan.result.partial = true;
            external = null;
        }
        if (badVideo || badPicture) scan.result.partial = true;
        scan.root(internal, CACHE, true);
        scan.root(external, CACHE, false);
        if (!badVideo) scan.root(video, VIDEO, false);
        if (!badPicture) scan.root(pictures, PICTURE, false);
    }

    private static final class Scanner {
        final AppStorageStats result;
        final CancelCheck cancel;
        final Clock clock;
        final long started, budget;
        final int maxDepth;
        int remaining;
        boolean exhausted;

        Scanner(AppStorageStats result, CancelCheck cancel, Clock clock, int maxDepth, int entries, long budget) {
            this.result = result;
            this.cancel = cancel;
            this.clock = clock;
            this.started = clock.now();
            this.budget = budget;
            this.maxDepth = maxDepth;
            this.remaining = entries;
        }

        boolean stopped() {
            if (cancel.cancelled()) {
                result.cancelled = true;
                result.partial = true;
                return true;
            }
            if (exhausted || clock.now() - started >= budget) {
                result.partial = true;
                exhausted = true;
                return true;
            }
            return false;
        }

        void root(File root, int category, boolean internal) {
            if (root == null || stopped()) return;
            try {
                File absolute = root.getAbsoluteFile();
                if (!absolute.equals(absolute.getCanonicalFile())) { result.partial = true; return; }
                if (!absolute.exists()) {
                    // A not-yet-created directory is empty, unless its existing parent
                    // is inaccessible. Do not create it to make the measurement succeed.
                    File parent = absolute.getParentFile();
                    while (parent != null && !parent.exists() && !stopped()) parent = parent.getParentFile();
                    if (parent == null || !parent.isDirectory() || !parent.canRead()) result.partial = true;
                    return;
                }
                if (!absolute.isDirectory() || !absolute.canRead()) { result.partial = true; return; }
                visit(absolute, category, internal, 0, "");
            } catch (IOException | RuntimeException failure) {
                result.partial = true;
            }
        }

        void visit(File file, int category, boolean internal, int depth, String top) {
            if (stopped()) return;
            if (remaining <= 0) { result.partial = true; exhausted = true; return; }
            remaining--;
            try {
                // Never follow directory or file symlinks. Recheck after listing because
                // the directory may change while stats are being read. No content is opened.
                if (!file.equals(file.getCanonicalFile())) { result.partial = true; return; }
                if (file.isFile()) {
                    long length = file.length();
                    if (stopped()) return;
                    if (!file.equals(file.getCanonicalFile()) || !file.isFile()) { result.partial = true; return; }
                    add(category, internal && depth > 1, top, file.getName(), Math.max(0, length));
                    return;
                }
                if (!file.isDirectory() || !file.canRead()) { result.partial = true; return; }
                if (depth >= maxDepth) { result.partial = true; return; }
                String[] names;
                try {
                    names = file.list();
                } catch (OutOfMemoryError listingTooLarge) {
                    // Legacy File.list materializes one directory. Stop rather than retry.
                    result.partial = true;
                    exhausted = true;
                    return;
                }
                if (names == null || !file.equals(file.getCanonicalFile())) { result.partial = true; return; }
                for (String name : names) {
                    if (stopped()) return;
                    if (remaining <= 0) { result.partial = true; exhausted = true; return; }
                    visit(new File(file, name), category, internal, depth + 1, depth == 0 ? name : top);
                }
            } catch (IOException | RuntimeException failure) {
                result.partial = true;
            }
        }

        long sum(long a, long b) {
            if (Long.MAX_VALUE - a < b) { result.partial = true; return Long.MAX_VALUE; }
            return a + b;
        }

        void add(int category, boolean internal, String top, String name, long bytes) {
            if (category == VIDEO) result.videoBytes = sum(result.videoBytes, bytes);
            else if (category == PICTURE) result.pictureBytes = sum(result.pictureBytes, bytes);
            else if (name.toLowerCase(Locale.US).endsWith(".apk")) result.apkBytes = sum(result.apkBytes, bytes);
            else {
                result.cacheBytes = sum(result.cacheBytes, bytes);
                if (internal && "image_manager_disk_cache".equals(top)) result.imageBytes = sum(result.imageBytes, bytes);
                else if (internal && "audio_cache_v2".equals(top)) result.audioBytes = sum(result.audioBytes, bytes);
                else result.otherBytes = sum(result.otherBytes, bytes);
            }
        }
    }

    /** Human-readable logical file lengths, not allocated blocks on disk. */
    public static String formatBytes(long bytes) {
        if (bytes <= 0) return "0B";
        if (bytes < 1024) return bytes + "B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.CHINA, "%.0fKB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.CHINA, "%.1fMB", mb);
        return String.format(Locale.CHINA, "%.2fGB", mb / 1024.0);
    }
}

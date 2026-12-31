package com.RobinNotBad.BiliClient.util;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One local, bounded report; automatic checkpoints replace the same page's section. */
public final class DashCoreDiagnosticsLog {
    public static final String FILE_NAME = "dash-core.txt";
    private static final String EXPORT_DIRECTORY = "dash-export";
    private static final String OWNER_FILE = ".rebili-dash-export-owner";
    private static final String OWNER_MAGIC = "Re DASH diagnostic export owner v1";
    private static final int MAX_EXPORTS = 3;
    private static final long EXPORT_TTL_MS = 24 * 60 * 60 * 1000L;
    private static final Object EXPORT_FILES = new Object();
    private static final String HEADER = "Re DASH playback report v1\n";
    private static final String PREFIX = "=== session ";
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_SESSIONS = 8;
    // Do not keep a worker alive after playback or queue unbounded snapshots on slow storage.
    private static final ExecutorService DISK = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), r -> new Thread(r, "dash-report"));
    private static final ExecutorService EXPORT = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), r -> new Thread(r, "dash-export"));
    // At most one coalesced disk task and the latest eight bounded session snapshots.
    // Preserve the most recent snapshot even when scheduling or writing fails.
    private static final LinkedHashMap<String, Snapshot> LATEST = new LinkedHashMap<>();
    private static boolean drainScheduled;

    private static final class Snapshot {
        final File directory;
        final String id, trace;
        final Runnable onFailure;
        boolean dirty = true;
        Snapshot(File directory, String id, String trace, Runnable onFailure) {
            this.directory = directory;
            this.id = id;
            this.trace = trace.substring(0, Math.min(trace.length(), 48_000));
            this.onFailure = onFailure;
        }
    }

    private DashCoreDiagnosticsLog() {}

    public static void save(File directory, String id, String trace, Runnable onFailure) {
        if (id == null || !id.matches("[0-9a-f-]{36}") || trace == null) {
            fail(onFailure);
            return;
        }
        Snapshot snapshot = new Snapshot(directory.getAbsoluteFile(), id, trace, onFailure);
        String key = snapshot.directory.getPath() + "\n" + id;
        boolean rejected = false;
        synchronized (LATEST) {
            LATEST.remove(key);
            LATEST.put(key, snapshot);
            while (LATEST.size() > MAX_SESSIONS)
                LATEST.remove(LATEST.keySet().iterator().next());
            if (!drainScheduled) {
                drainScheduled = true;
                try {
                    DISK.execute(DashCoreDiagnosticsLog::drain);
                } catch (RejectedExecutionException busy) {
                    drainScheduled = false;
                    // No data loss: exporter reads LATEST directly, not the queued task.
                    rejected = true;
                }
            }
        }
        if (rejected) fail(onFailure);
    }

    private static void fail(Runnable callback) {
        if (callback != null) try { callback.run(); } catch (RuntimeException ignored) {}
    }

    private static void drain() {
        for (;;) {
            Snapshot update = null;
            synchronized (LATEST) {
                for (Snapshot candidate : LATEST.values()) {
                    if (candidate.dirty) {
                        update = candidate;
                        update.dirty = false;
                        break;
                    }
                }
                if (update == null) {
                    drainScheduled = false;
                    return;
                }
            }
            try {
                write(update.directory, update.id, update.trace);
            } catch (IOException | RuntimeException failed) {
                // No infinite disk retry. The in-memory witness remains available to export.
                fail(update.onFailure);
            }
        }
    }

    /** The explicit Settings action takes a separate bounded snapshot on a background worker.
     *  It does not wait behind periodic checkpoints or share the live report that they replace. */
    public interface ExportCallback { void finished(File snapshot, boolean failed); }

    public static void prepareExport(File directory, ExportCallback callback) {
        try {
            EXPORT.execute(() -> {
                File result;
                try {
                    result = snapshotForExport(directory);
                } catch (IOException | RuntimeException failed) {
                    callback.finished(null, true);
                    return;
                }
                callback.finished(result, false);
            });
        } catch (RejectedExecutionException busy) {
            callback.finished(null, true);
        }
    }

    static File snapshotForExport(File directory) throws IOException {
        File requested = directory.getAbsoluteFile();
        File location = exactLocation(requested);
        // Atomic writer renames mean a concurrent read observes one complete disk version.
        File live = exactChild(location, FILE_NAME);
        boolean livePresent = live.exists();
        if (livePresent && (!live.isFile() || live.length() > MAX_BYTES))
            throw new IOException("Invalid diagnostic report");
        // If the first writer creates the file concurrently, the already-registered
        // memory snapshot below is sufficient, rather than mistaking absence for corruption.
        String report = livePresent ? readBounded(live) : "";
        if (livePresent && !report.startsWith(HEADER))
            throw new IOException("Invalid diagnostic report header");
        List<Snapshot> memory = new ArrayList<>();
        synchronized (LATEST) {
            for (Snapshot snapshot : LATEST.values())
                if (requested.equals(snapshot.directory)) memory.add(snapshot);
        }
        for (Snapshot snapshot : memory)
            report = merge(report, snapshot.id, snapshot.trace);
        if (!report.startsWith(HEADER) || report.length() == HEADER.length()) return null;
        // Keep the share filename and FileProvider's existing terminal-tree grant.
        // Never reuse the path: an external receiver may open an older URI after the next export.
        synchronized (EXPORT_FILES) {
            File exportDirectory = exactChild(location, EXPORT_DIRECTORY);
            ensureDirectory(exportDirectory);
            requireExportRoot(location, exportDirectory);
            // An invalid UUID-shaped slot is not ours. Do not delete it, and do not
            // allocate another slot while ownership or a previous failed removal is uncertain.
            if (ownedSlots(location, exportDirectory).size() > MAX_EXPORTS)
                pruneExports(location, exportDirectory, null);
            File slot = exactChild(exportDirectory, "snapshot-" + UUID.randomUUID().toString());
            requireExportRoot(location, exportDirectory);
            if (!slot.mkdir()) throw new IOException("Cannot create diagnostic export snapshot");
            List<File> newlyCreated = new ArrayList<>();
            File exported = exactChild(slot, FILE_NAME);
            try {
                byte[] bytes = report.getBytes(StandardCharsets.UTF_8);
                requireExportRoot(location, exportDirectory);
                writeNew(location, exportDirectory, slot, exported, bytes, newlyCreated);
                File marker = exactChild(slot, OWNER_FILE);
                requireExportRoot(location, exportDirectory);
                writeNew(location, exportDirectory, slot, marker,
                        markerBytes(slot, bytes.length, digest(bytes)), newlyCreated);
                if (!ownedSlot(location, exportDirectory, slot))
                    throw new IOException("Diagnostic export ownership verification failed");
                pruneExports(location, exportDirectory, slot);
                return exported; // no subsequent writer updates this path
            } catch (IOException | RuntimeException failed) {
                // The only incomplete slot we may remove is the one we created in this
                // invocation, with an exact list of files we successfully created ourselves.
                try { cleanupNewSlot(location, exportDirectory, slot, newlyCreated); }
                catch (IOException ignored) { /* preserve unknown entries and refuse the export */ }
                throw failed;
            }
        }
    }

    /** The Android files directory may have a platform alias. Its terminal child and
     *  the export namespace may not. API19 File canonical checks avoid following an
     *  app-private symlink into another namespace. No new filesystem permissions. */
    private static File exactLocation(File directory) throws IOException {
        File absolute = directory.getAbsoluteFile();
        File parent = absolute.getParentFile();
        if (parent == null) throw new IOException("Invalid diagnostic directory");
        return exactChild(parent.getCanonicalFile(), absolute.getName());
    }

    private static File exactChild(File parent, String name) throws IOException {
        File expected = new File(parent.getCanonicalFile(), name).getAbsoluteFile();
        if (!expected.equals(expected.getCanonicalFile()))
            throw new IOException("Diagnostic path aliases another location");
        return expected;
    }

    private static void requireExportRoot(File location, File root) throws IOException {
        if (!exactLocation(location).equals(location)
                || !exactChild(location, EXPORT_DIRECTORY).equals(root)
                || !root.isDirectory())
            throw new IOException("Unowned diagnostic export root");
    }

    private static boolean slotName(String name) {
        return name.matches("snapshot-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    }

    private static File requireSlot(File location, File parent, File slot) throws IOException {
        requireExportRoot(location, parent);
        if (!slotName(slot.getName()) || !exactChild(parent,slot.getName()).equals(slot)
                || !slot.isDirectory()) throw new IOException("Unowned diagnostic export slot");
        return slot;
    }

    private static MessageDigest sha256() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException unavailable) { throw new IOException("SHA-256 unavailable", unavailable); }
    }

    private static String hex(byte[] bytes) {
        final String alphabet = "0123456789abcdef";
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(alphabet.charAt((b & 255) >>> 4)).append(alphabet.charAt(b & 15));
        return out.toString();
    }

    private static String digest(byte[] bytes) throws IOException {
        return hex(sha256().digest(bytes));
    }

    private static byte[] markerBytes(File slot, long size, String digest) throws IOException {
        // Bind the marker to this exact private namespace without storing or sharing its raw path.
        String rootDigest = digest(slot.getParentFile().getCanonicalPath().getBytes(StandardCharsets.UTF_8));
        return (OWNER_MAGIC + "\n" + slot.getName() + "\n" + rootDigest + "\n" + size + "\n" + digest + "\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] readOwnedBytes(File file, int max) throws IOException {
        if (!file.isFile() || file.length() > max) throw new IOException("Invalid diagnostic export file");
        long size = file.length();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) != -1;) {
                if (out.size() + n > max) throw new IOException("Diagnostic export exceeds bound");
                out.write(b,0,n);
            }
        }
        if (out.size() != size) throw new IOException("Diagnostic export changed while reading");
        return out.toByteArray();
    }

    private static boolean ownedSlot(File location, File parent, File slot) throws IOException {
        requireSlot(location,parent,slot);
        File artifact = exactChild(slot,FILE_NAME), marker = exactChild(slot,OWNER_FILE);
        File[] entries = slot.listFiles();
        if (entries == null || entries.length != 2 || !artifact.isFile() || !marker.isFile()) return false;
        for (File entry : entries) if (!entry.equals(artifact) && !entry.equals(marker)) return false;
        byte[] bytes = readOwnedBytes(artifact,MAX_BYTES);
        byte[] ownership = readOwnedBytes(marker,256);
        return Arrays.equals(ownership,markerBytes(slot,bytes.length,digest(bytes)));
    }

    private static void writeNew(File location, File parent, File slot, File target,
                                 byte[] bytes, List<File> created) throws IOException {
        requireSlot(location,parent,slot);
        if (!target.equals(exactChild(slot,target.getName())))
            throw new IOException("Diagnostic export file aliases another location");
        // Never rename over a pre-existing name, even a dangling symlink.
        if (!target.createNewFile()) throw new IOException("Diagnostic export file already exists");
        created.add(target);
        requireSlot(location,parent,slot);
        if (!target.equals(exactChild(slot,target.getName())))
            throw new IOException("Diagnostic export file aliases another location");
        try (FileOutputStream stream = new FileOutputStream(target)) { stream.write(bytes); }
        requireSlot(location,parent,slot);
        if (!target.equals(exactChild(slot,target.getName())))
            throw new IOException("Diagnostic export file aliases another location");
    }

    private static void cleanupNewSlot(File location, File parent, File slot, List<File> created) throws IOException {
        requireSlot(location,parent,slot);
        File[] entries = slot.listFiles();
        if (entries == null || entries.length != created.size())
            throw new IOException("New diagnostic slot contains unexpected files");
        for (File entry : entries) {
            if (!created.contains(entry) || !entry.isFile()
                    || !exactChild(slot,entry.getName()).equals(entry))
                throw new IOException("New diagnostic slot contains unexpected files");
        }
        for (File entry : entries) {
            requireSlot(location,parent,slot);
            if (!exactChild(slot,entry.getName()).equals(entry) || !entry.delete())
                throw new IOException("Cannot remove incomplete new diagnostic artifact");
        }
        requireSlot(location,parent,slot);
        if (!slot.delete()) throw new IOException("Cannot remove incomplete new diagnostic slot");
    }

    private static void deleteOwnedSlot(File location, File parent, File slot) throws IOException {
        if (!ownedSlot(location,parent,slot))
            throw new IOException("Diagnostic export ownership is not verified");
        File artifact = exactChild(slot,FILE_NAME), marker = exactChild(slot,OWNER_FILE);
        // Verify the complete owned layout immediately before removing either file.
        requireSlot(location,parent,slot);
        if (!artifact.equals(exactChild(slot,FILE_NAME)) || !artifact.delete())
            throw new IOException("Diagnostic export retention blocked");
        requireSlot(location,parent,slot);
        if (!exactChild(slot,OWNER_FILE).equals(marker) || !marker.delete())
            throw new IOException("Diagnostic export retention blocked");
        requireSlot(location,parent,slot);
        if (!slot.delete()) throw new IOException("Diagnostic export retention blocked");
    }

    private static List<File> ownedSlots(File location, File parent) throws IOException {
        requireExportRoot(location,parent);
        File[] children = parent.listFiles();
        if (children == null) throw new IOException("Cannot inspect diagnostic exports");
        List<File> slots = new ArrayList<>();
        for (File child : children) {
            if (!slotName(child.getName())) continue;
            if (!ownedSlot(location,parent,child))
                throw new IOException("Diagnostic export slot has unknown provenance");
            slots.add(child);
        }
        return slots;
    }

    private static void pruneExports(File location, File parent, File keep) throws IOException {
        List<File> slots = ownedSlots(location,parent);
        Collections.sort(slots, (a,b) -> {
            long x = a.lastModified(), y = b.lastModified();
            int time = x < y ? -1 : x == y ? 0 : 1;
            return time != 0 ? time : a.getName().compareTo(b.getName());
        });
        long now = System.currentTimeMillis();
        // Expiry is opportunistic on the next explicit export; no background cleanup service.
        for (int i=0; i<slots.size();) {
            File slot = slots.get(i);
            boolean expired = slot.lastModified() > 0 && now - slot.lastModified() > EXPORT_TTL_MS;
            if (!slot.equals(keep) && (expired || slots.size() > MAX_EXPORTS)) {
                deleteOwnedSlot(location,parent,slot);
                slots.remove(i);
            } else i++;
        }
    }

    private static void ensureDirectory(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("Download directory not writable");
    }

    static void write(File directory, String id, String trace) throws IOException {
        if (!id.matches("[0-9a-f-]{36}")) throw new IOException("Invalid session");
        File location = exactLocation(directory);
        ensureDirectory(location);
        File target = exactChild(location, FILE_NAME);
        if (target.exists() && (!target.isFile() || target.length() > MAX_BYTES))
            throw new IOException("Invalid diagnostic report");
        String previous = readBounded(target);
        if (target.exists() && !previous.startsWith(HEADER))
            throw new IOException("Invalid diagnostic report header");
        String report = merge(previous, id, trace);
        if (!exactLocation(location).equals(location) || !exactChild(location,FILE_NAME).equals(target))
            throw new IOException("Unowned diagnostic report");
        writeAtomic(location, target, report);
    }

    private static void writeAtomic(File directory, File target, String report) throws IOException {
        File partial = File.createTempFile(".dash-core-", ".tmp", directory);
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

package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Opt-in cleanup of LyricProvider's private, TTL-bound network lyric cache only.
 * The persistent lyrics.json beside downloaded media is not a network cache.
 * No audio, danmaku, temporary (.tmp/.part), imported, or other file is eligible.
 */
public final class CacheJanitor {
    private static final String TAG = "cache-janitor";
    private static final long DAY_MS = 24L * 60 * 60 * 1000;
    /** LyricProvider expires reads after 24h. Keep seven days before deletion. */
    static final long LYRICS_MAX_AGE_MS = 7 * DAY_MS;

    // Exact canonical network-cache file identities, including pending owners.
    // Never hold this registry monitor during disk I/O or while waiting on a lease.
    private static final Map<String, Owners> OWNERS = new HashMap<>();
    private static long writeEpoch;

    private static final class Owners {
        final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
        int references;
        boolean cleaning;
    }

    static final class IoLease implements AutoCloseable {
        final ReentrantReadWriteLock lock;
        private final String path;
        private final Owners owners;
        private final Lock acquired;
        private final boolean producerWrite;
        private final boolean cleanup;
        private IoLease(String path, Owners owners, Lock acquired, boolean producerWrite, boolean cleanup) {
            this.path = path;
            this.owners = owners;
            this.lock = owners.lock;
            this.acquired = acquired;
            this.producerWrite = producerWrite;
            this.cleanup = cleanup;
        }
        @Override public void close() {
            if (cleanup) {
                // All deletion I/O is over. Admit new readers before giving a
                // queued producer its write lock, so a newly published cache
                // never inherits the old cleanup reservation.
                releaseReference(path, owners, false, true);
                acquired.unlock();
            } else {
                if (acquired != null) acquired.unlock();
                releaseReference(path, owners, producerWrite, false);
            }
        }
    }

    private static void releaseReference(String path, Owners owners, boolean producerWrite, boolean cleanup) {
        synchronized (OWNERS) {
            if (producerWrite) writeEpoch++;
            if (cleanup) owners.cleaning = false;
            if (--owners.references == 0) OWNERS.remove(path);
        }
    }

    /** Reads reserve the path against deletion, without waiting on ordinary producers.
     * Network producers publish a complete replacement atomically; an existing valid
     * file remains readable while the replacement is prepared. Only an already
     * expired file in an active cleanup reservation is treated as a miss.
     */
    static IoLease tryRead(File f) throws IOException {
        return acquireProducer(f, false);
    }

    /** Background producer holds the lease through the final close. */
    static IoLease beginWrite(File f) throws IOException {
        return acquireProducer(f, true);
    }

    private static IoLease acquireProducer(File f, boolean writer) throws IOException {
        String path = f.getCanonicalPath();
        Owners owners;
        synchronized (OWNERS) {
            owners = OWNERS.get(path);
            if (owners == null) {
                owners = new Owners();
                OWNERS.put(path, owners);
            }
            if (!writer && owners.cleaning) return null;
            owners.references++;
            if (writer) writeEpoch++;
        }
        // Writer serialization and cleanup exclusion are separate from reader
        // reservation. Readers never acquire or wait for a producer write lock.
        Lock lock = writer ? owners.lock.writeLock() : null;
        if (lock != null) lock.lock();
        return new IoLease(path, owners, lock, writer, false);
    }

    private static long producerWriteEpoch() {
        synchronized (OWNERS) {
            return writeEpoch;
        }
    }

    private static IoLease tryCleanup(File f, long observedEpoch) throws IOException {
        String path = f.getCanonicalPath();
        synchronized (OWNERS) {
            // A producer may have completed between the age check and acquiring
            // ownership, even if its filesystem timestamp happened not to change.
            if (writeEpoch != observedEpoch || OWNERS.containsKey(path)) return null;
            Owners owners = new Owners();
            Lock lock = owners.lock.writeLock();
            if (!lock.tryLock()) return null;
            owners.references = 1;
            owners.cleaning = true;
            OWNERS.put(path, owners);
            return new IoLease(path, owners, lock, false, true);
        }
    }

    private CacheJanitor() {}

    /** Require an actual saved boolean, not legacy string coercion. */
    public static long runIfEnabled(Context context) {
        if (context == null) return 0;
        try {
            SharedPreferences preferences = SharedPreferencesUtil.getSharedPreferences();
            if (preferences == null || !preferences.getBoolean(SharedPreferencesUtil.CACHE_AUTO_CLEAN, false)) return 0;
            Context app = context.getApplicationContext();
            return purgeExpired((app == null ? context : app).getCacheDir(), System.currentTimeMillis());
        } catch (Throwable t) {
            Log.w(TAG, "自动清理过期歌词缓存失败", t);
            return 0;
        }
    }

    /** Never recurse, create directories, follow links, or delete a directory. */
    static long purgeExpired(File cacheDir, long now) {
        if (cacheDir == null || now <= 0 || Thread.currentThread().isInterrupted()) return 0;
        File root = cacheDir.getAbsoluteFile();
        return purgeDirectory(root, new File(root, "lyrics"), now, null)
                + purgeDirectory(root, root, now, null);
    }

    // Optional *additional* filter for focused host tests; it cannot admit another name,
    // directory, or TTL. Production always passes null.
    interface NameFilter { boolean accept(String name); }

    static long purgeDirectory(File root, File dir, long now, NameFilter extraFilter) {
        if (root == null || dir == null || now <= 0 || Thread.currentThread().isInterrupted()) return 0;
        long freed = 0;
        try {
            root = root.getAbsoluteFile();
            dir = dir.getAbsoluteFile();
            boolean rootFallback = dir.equals(root);
            if (!rootFallback && !dir.equals(new File(root, "lyrics"))) return 0;
            if (!isRealDirectory(root, dir)) return 0;
            File[] entries = dir.listFiles();
            if (entries == null) return 0;
            for (File entry : entries) {
                if (Thread.currentThread().isInterrupted()) break;
                if (!matchesLyricName(entry.getName(), rootFallback)) continue;
                try {
                    long observedEpoch = producerWriteEpoch();
                    if (Thread.currentThread().isInterrupted() || !isRealDirectory(root, dir)
                            || !entry.isFile() || !entry.getAbsoluteFile().equals(new File(dir, entry.getName()))
                            || !entry.getCanonicalFile().equals(entry.getAbsoluteFile())) continue;
                    long modified = entry.lastModified();
                    long cutoffNow = Math.min(now, System.currentTimeMillis());
                    if (modified <= 0 || modified >= cutoffNow
                            || cutoffNow - modified <= LYRICS_MAX_AGE_MS) continue;
                    // Claim only an already-expired exact path, not another cid or the
                    // alternate fallback path. A producer which changed anything since
                    // this stat makes this candidate uncertain and conservatively skipped.
                    if (extraFilter != null && !extraFilter.accept(entry.getName())) continue;
                    if (Thread.currentThread().isInterrupted()) break;
                    try (IoLease lease = tryCleanup(entry, observedEpoch)) {
                        if (lease == null) continue;
                        long length = entry.length();
                        cutoffNow = Math.min(now, System.currentTimeMillis());
                        if (Thread.currentThread().isInterrupted() || !isRealDirectory(root, dir)
                                || !entry.isFile() || !entry.getCanonicalFile().equals(entry.getAbsoluteFile())
                                || entry.lastModified() != modified || entry.length() != length
                                || cutoffNow - modified <= LYRICS_MAX_AGE_MS) continue;
                        if (entry.delete()) freed += length;
                    }
                } catch (IOException | SecurityException ignored) {
                    // Unverified entry: keep it, continue with the next one.
                }
            }
        } catch (IOException | SecurityException ignored) {
            // Missing/unreadable/aliased directory: keep all entries.
        }
        return freed;
    }

    private static boolean isRealDirectory(File root, File dir) throws IOException {
        // This is deliberately fail-closed even on platform path aliases. On a device
        // where context's private cache path is not canonical, this maintenance is a no-op.
        return root.isDirectory() && root.getCanonicalFile().equals(root)
                && dir.isDirectory() && dir.getCanonicalFile().equals(dir);
    }

    /** Exact decimal positive long cid, emitted by LyricProvider.cacheFile . */
    private static boolean matchesLyricName(String name, boolean rootFallback) {
        if (name == null || !name.endsWith(".json")) return false;
        String stem = name.substring(0, name.length() - 5);
        if (rootFallback) {
            if (!stem.startsWith("lyrics_")) return false;
            stem = stem.substring(7);
        }
        if (stem.isEmpty() || stem.length() > 19 || stem.charAt(0) < '1' || stem.charAt(0) > '9') return false;
        for (int i = 1; i < stem.length(); i++) {
            if (stem.charAt(i) < '0' || stem.charAt(i) > '9') return false;
        }
        try {
            return Long.parseLong(stem) > 0;
        } catch (NumberFormatException overflow) {
            return false;
        }
    }
}

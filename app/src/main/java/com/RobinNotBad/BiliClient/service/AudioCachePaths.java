package com.RobinNotBad.BiliClient.service;

import java.io.File;
import java.io.IOException;

/** Metadata-only ownership checks for the fixed app-private audio cache. API 19 compatible. */
final class AudioCachePaths {
    static final String DIRECTORY = "audio_cache_v2";

    private AudioCachePaths() {}

    static boolean ownedDirectory(File appData, File dir) {
        try {
            if (appData == null || dir == null || !appData.isAbsolute() || !dir.isAbsolute()
                    || !DIRECTORY.equals(dir.getName())) return false;
            File cache = dir.getParentFile();
            File data = cache == null ? null : cache.getParentFile();
            if (data == null || !"cache".equals(cache.getName())) return false;

            // ApplicationInfo.dataDir can legitimately use an OS-provided /data/user
            // alias. Only that ancestor may alias; neither cache nor its child may.
            File actualData = appData.getCanonicalFile();
            File actualCache = new File(actualData, "cache");
            if (!actualData.isDirectory() || !data.getCanonicalFile().equals(actualData)
                    || !cache.getCanonicalFile().equals(actualCache) || !cache.isDirectory()
                    || !dir.getCanonicalFile().equals(new File(actualCache, DIRECTORY))) return false;
            return dir.isDirectory() || !dir.exists() && absentEntry(cache, DIRECTORY);
        } catch (IOException | RuntimeException | OutOfMemoryError invalid) {
            return false;
        }
    }

    static boolean ownedFile(File appData, File dir, File file, long cid, boolean allowMissing) {
        try {
            if (cid <= 0 || file == null || !ownedDirectory(appData, dir) || !dir.isDirectory()
                    || !dir.equals(file.getParentFile()) || !file.getName().equals(cid + ".m4s")
                    || !file.getCanonicalFile().equals(new File(dir.getCanonicalFile(), cid + ".m4s")))
                return false;
            // Directories, FIFOs, device files and symlinks are not audio cache bytes.
            if (file.isFile()) return true;
            return allowMissing && !file.exists() && absentEntry(dir, file.getName());
        } catch (IOException | RuntimeException | OutOfMemoryError invalid) {
            return false;
        }
    }

    private static boolean absentEntry(File parent, String name) {
        // On older libcore, a dangling symlink can look nonexistent and may not
        // resolve canonically. Require a searchable parent listing proving absence.
        // Never use this check to authorize a deletion; it is for cache creation only.
        if (!parent.isDirectory() || !parent.canRead() || !parent.canExecute()) return false;
        String[] matches = parent.list((directory, entry) -> name.equals(entry));
        return matches != null && matches.length == 0;
    }
}

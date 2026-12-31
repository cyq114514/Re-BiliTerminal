package com.RobinNotBad.BiliClient.util;

import java.io.File;
import java.io.IOException;

/**
 * Prevent DownloadActivity from publishing files into the private audio proxy namespace,
 * even when its destination was captured before a settings change. Metadata checks only:
 * no file ownership inference, cache scan, migration or deletion. API 19 File checks
 * are not an atomic defense against arbitrary concurrent renames by the same UID.
 */
public final class AudioCacheWriteBoundary {
    private static final String AUDIO = "audio_cache_v2";
    private final File applicationData;

    public AudioCacheWriteBoundary(File applicationData) {
        this.applicationData = applicationData;
    }

    /** Check a proposed root before any mkdir or metadata write. */
    public File directory(File requested) {
        try {
            if (applicationData == null || !applicationData.isAbsolute()
                    || requested == null || !requested.isAbsolute()) return null;
            File physicalData = applicationData.getCanonicalFile();
            if (!physicalData.isDirectory()) return null;
            File reserved = new File(new File(physicalData, "cache"), AUDIO);
            File alias = new File(new File(applicationData, "cache"), AUDIO);
            // Protect both the fixed lexical namespace and any resolved private-root alias.
            File actualReserved = resolve(reserved);
            File actual = resolve(requested);
            if (actual == null || actualReserved == null
                    || (requested.exists() && !requested.isDirectory())
                    || overlaps(normalized(requested), normalized(alias))
                    || overlaps(normalized(requested), reserved)
                    || overlaps(actual, reserved)
                    || overlaps(actual, actualReserved)) return null;
            return actual;
        } catch (IOException | RuntimeException | OutOfMemoryError invalid) {
            return null;
        }
    }

    /** A concurrently created ordinary directory is success, but must be rechecked. */
    public File prepareDirectory(File requested) {
        File physical = directory(requested);
        try {
            if (physical == null || !physical.equals(directory(physical))
                    || !ensureDirectory(physical) || !physical.equals(directory(physical))
                    || !physical.equals(directory(requested))) return null;
            return physical;
        } catch (RuntimeException failure) {
            return null;
        }
    }

    static boolean ensureDirectory(File directory) {
        if (!directory.isDirectory()) directory.mkdirs();
        return directory.isDirectory();
    }

    /** Capture the actual parent and name; subsequent checks do not reread preferences. */
    public BoundFile bind(File requested) {
        try {
            if (requested == null || !requested.isAbsolute()) return null;
            File parent = directory(requested.getParentFile());
            if (parent == null || !parent.isDirectory()
                    || ".".equals(requested.getName()) || "..".equals(requested.getName())) return null;
            BoundFile bound = new BoundFile(requested, parent);
            return bound.current() ? bound : null;
        } catch (RuntimeException failure) {
            return null;
        }
    }

    public final class BoundFile {
        private final File requested;
        private final File parent;
        private final File target;

        private BoundFile(File requested, File parent) {
            this.requested = requested;
            this.parent = parent;
            target = new File(parent, requested.getName());
        }

        public File target() { return target; }

        public boolean current() {
            try {
                return parent.equals(directory(requested.getParentFile()))
                        && parent.equals(directory(parent))
                        && parent.isDirectory()
                        && target.equals(requested.getCanonicalFile())
                        && target.equals(target.getCanonicalFile())
                        && (target.isFile() || (!target.exists() && absent(parent, target.getName())));
            } catch (IOException | RuntimeException | OutOfMemoryError invalid) {
                return false;
            }
        }

        public File createStage(String prefix) throws IOException {
            if (!current()) throw new IOException("下载目录边界已变化");
            return File.createTempFile(prefix, ".part", parent);
        }

        public boolean mayUseStage(File stage) {
            try {
                return current() && stage != null && parent.equals(stage.getParentFile())
                        && stage.equals(stage.getCanonicalFile()) && stage.isFile();
            } catch (IOException | RuntimeException | OutOfMemoryError invalid) {
                return false;
            }
        }
    }

    /** Resolve a missing path only when the nearest existing parent proves absence. */
    private static File resolve(File path) throws IOException {
        if (path.exists()) return path.getCanonicalFile();
        File missing = path;
        File parent = missing.getParentFile();
        while (parent != null && !parent.exists()) {
            // Parent segments must be ordinary names, not implicit traversal.
            if (".".equals(missing.getName()) || "..".equals(missing.getName())) return null;
            missing = parent;
            parent = parent.getParentFile();
        }
        if (parent == null || ".".equals(missing.getName()) || "..".equals(missing.getName())
                || !absent(parent, missing.getName())) {
            // Another normal mkdir may have completed while we inspected the parent.
            return path.exists() ? path.getCanonicalFile() : null;
        }
        return path.getCanonicalFile();
    }

    private static boolean absent(File parent, String name) {
        // Older libcore can report dangling symlinks as nonexistent. Require the
        // actual searchable directory to prove no entry with this exact name.
        if (!parent.isDirectory() || !parent.canRead() || !parent.canExecute()) return false;
        String[] entries = parent.list((directory, entry) -> entry.equals(name));
        return entries != null && entries.length == 0;
    }

    private static File normalized(File file) {
        // Lexical dot/parent handling independent of symlink resolution (API 19).
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (File p = file; p != null && p.getParentFile() != null; p = p.getParentFile())
            names.add(p.getName());
        File result = new File(File.separator);
        for (int i = names.size() - 1; i >= 0; i--) {
            String name = names.get(i);
            if (".".equals(name) || name.isEmpty()) continue;
            if ("..".equals(name)) {
                File parent = result.getParentFile();
                if (parent != null) result = parent;
            } else result = new File(result, name);
        }
        return result;
    }

    private static boolean overlaps(File a, File b) {
        return contains(a, b) || contains(b, a);
    }

    private static boolean contains(File root, File descendant) {
        for (File p = descendant; p != null; p = p.getParentFile())
            if (root.equals(p)) return true;
        return false;
    }
}

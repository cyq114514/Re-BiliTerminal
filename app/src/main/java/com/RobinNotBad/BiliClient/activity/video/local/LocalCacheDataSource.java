package com.RobinNotBad.BiliClient.activity.video.local;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

import tv.danmaku.ijk.media.player.misc.IMediaDataSource;

/**
 * Same seekable Java data-source contract as imported playback, but for existing cache media:
 * do not apply the import size cap or force MOV (third-party cache can contain MPEG-TS).
 * Native gets a datasource capability, never an absolute cache path or a filesystem protocol.
 */
public final class LocalCacheDataSource implements IMediaDataSource {
    private final RandomAccessFile file;
    private final long size;
    private boolean closed;

    private LocalCacheDataSource(RandomAccessFile file, long size) {
        this.file = file;
        this.size = size;
    }

    /** Open/revalidate on the player's retirement FIFO, never on the UI thread. */
    public static LocalCacheDataSource open(File root, String path) throws IOException {
        RandomAccessFile opened = null;
        try {
            File canonical = LocalFeedItems.checkedReadableVideo(root, path);
            opened = new RandomAccessFile(canonical, "r");
            long length = opened.length();
            // The cache may be deleted/replaced or a download may start during open.
            // Revalidate the same canonical path, not an untrusted alias or a newly resolved item.
            if (length <= 0 || !canonical.equals(LocalFeedItems.checkedReadableVideo(root, path))
                    || canonical.length() != length
                    || (android.os.Build.VERSION.SDK_INT >= 21 && !Identity21.sameFile(opened, canonical))) {
                throw new IOException("Cache changed during open");
            }
            LocalCacheDataSource source = new LocalCacheDataSource(opened, length);
            opened = null;
            return source;
        } catch (IOException | SecurityException unavailable) {
            // RandomAccessFile/FileNotFoundException messages can contain the real cache path.
            throw new IOException("Cache media unavailable");
        } finally {
            if (opened != null) {
                try { opened.close(); } catch (IOException ignored) { }
            }
        }
    }

    /** Compare the opened descriptor against the revalidated canonical entry on API21+.
     * API19 still uses the same already-open, fixed-length descriptor and before/after canonical
     * checks; it has no public android.system fstat API, so do not use hidden reflection. */
    @androidx.annotation.RequiresApi(21)
    private static final class Identity21 {
        static boolean sameFile(RandomAccessFile opened, File canonical) throws IOException {
            try {
                android.system.StructStat fd=android.system.Os.fstat(opened.getFD());
                android.system.StructStat entry=android.system.Os.stat(canonical.getPath());
                return fd.st_dev==entry.st_dev && fd.st_ino==entry.st_ino
                        && android.system.OsConstants.S_ISREG(fd.st_mode);
            } catch (android.system.ErrnoException denied) {
                throw new IOException("Cache media identity unavailable");
            }
        }
    }

    @Override public synchronized int readAt(long position, byte[] target, int offset, int length)
            throws IOException {
        if (closed || position < 0) return -1;
        if (length == 0) return 0;
        if (position >= size) return -1;
        try {
            file.seek(position);
            return file.read(target, offset, (int) Math.min(length, size - position));
        } catch (IOException failure) {
            throw new IOException("Cache media read failed");
        }
    }

    @Override public synchronized long getSize() { return size; }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        try { file.close(); } catch (IOException failure) {
            throw new IOException("Cache media close failed");
        }
    }
}

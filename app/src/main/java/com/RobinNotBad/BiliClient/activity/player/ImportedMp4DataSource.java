package com.RobinNotBad.BiliClient.activity.player;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

import tv.danmaku.ijk.media.player.misc.IMediaDataSource;

/** Private, bounded seekable source. Native code never sees a caller-controlled path or URI. */
final class ImportedMp4DataSource implements IMediaDataSource {
    private final RandomAccessFile file;
    private final long length;
    private boolean closed;

    ImportedMp4DataSource(File source) throws IOException {
        RandomAccessFile opened = new RandomAccessFile(source, "r");
        try {
            length = opened.length();
            if (length < IncomingMp4Copy.HEADER_SIZE || length > IncomingVideoCache.MAX_FILE_BYTES) {
                throw new IOException("Invalid import size");
            }
        } catch (IOException failure) {
            opened.close();
            throw failure;
        }
        file = opened;
    }

    @Override public synchronized int readAt(long position, byte[] target, int offset, int length)
            throws IOException {
        if (closed || position < 0 || position >= this.length) return -1;
        if (length == 0) return 0;
        file.seek(position);
        return file.read(target, offset, (int) Math.min(length, this.length - position));
    }

    @Override public synchronized long getSize() {
        return length;
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        file.close();
    }
}

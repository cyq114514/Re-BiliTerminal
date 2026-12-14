package com.RobinNotBad.BiliClient.activity.player;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Format and exact byte-range checks, separate from Android/provider plumbing. */
final class IncomingMp4Copy {
    static final int HEADER_SIZE = 16;

    interface CancelCheck {
        boolean cancelled();
    }

    private IncomingMp4Copy() {}

    static boolean hasFileTypeBox(byte[] bytes, long fileSize) {
        if (bytes.length < HEADER_SIZE || fileSize < HEADER_SIZE) return false;
        long boxSize = ((bytes[0] & 255L) << 24) | ((bytes[1] & 255L) << 16)
                | ((bytes[2] & 255L) << 8) | (bytes[3] & 255L);
        return boxSize >= HEADER_SIZE && boxSize <= fileSize
                && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p';
    }

    static void copy(InputStream in, OutputStream out, long declaredSize, long maxBytes,
                     CancelCheck cancel) throws IOException {
        if (declaredSize < HEADER_SIZE || declaredSize > maxBytes) throw new IOException("File size");
        byte[] header = new byte[HEADER_SIZE];
        int read = 0;
        while (read < header.length) {
            if (cancel.cancelled()) throw new IOException("Cancelled");
            int count = in.read(header, read, header.length - read);
            if (count <= 0) throw new IOException("File header");
            read += count;
        }
        if (!hasFileTypeBox(header, declaredSize)) throw new IOException("Not an MP4 file");
        out.write(header);
        byte[] buffer = new byte[64 * 1024];
        long remaining = declaredSize - header.length;
        while (remaining > 0) {
            if (cancel.cancelled()) throw new IOException("Cancelled");
            int count = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (count <= 0) throw new IOException("Truncated file");
            out.write(buffer, 0, count);
            remaining -= count;
        }
    }
}

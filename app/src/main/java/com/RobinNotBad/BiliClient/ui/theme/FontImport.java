package com.RobinNotBad.BiliClient.ui.theme;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** A single bounded pass, including header validation, over a provider-owned stream. */
public final class FontImport {
    public static final long MAX_BYTES = 32L * 1024 * 1024;

    private FontImport() {}

    public static void copy(InputStream src, OutputStream dest, long limit) throws IOException {
        int magic = 0;
        for (int i = 0; i < 4; i++) {
            int b = src.read();
            if (b < 0) throw new EOFException();
            magic = (magic << 8) | b;
        }
        if (limit < 4 || !supported(magic)) throw new IOException("Unsupported font header");
        for (int shift = 24; shift >= 0; shift -= 8) dest.write((magic >> shift) & 0xff);
        long remaining = limit - 4;
        byte[] buffer = new byte[8192];
        while (true) {
            if (remaining == 0) {
                if (src.read() != -1) throw new IOException("Font exceeds the size limit");
                return;
            }
            int n = src.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (n < 0) return;
            // A provider stream should not return zero but can be buggy; ensure progress.
            if (n == 0) {
                int b = src.read();
                if (b < 0) return;
                dest.write(b);
                remaining--;
            } else {
                dest.write(buffer, 0, n);
                remaining -= n;
            }
        }
    }

    private static boolean supported(int magic) {
        return magic == 0x00010000  // TrueType
                || magic == 0x4f54544f // OpenType/CFF
                || magic == 0x74746366 // TrueType collection
                || magic == 0x74727565; // older Apple TrueType tag
    }
}

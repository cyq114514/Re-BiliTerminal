package com.RobinNotBad.BiliClient.activity.player;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.InflaterInputStream;

/** A WS message may contain multiple packets; zlib payloads contain the same framing. */
final class LiveDanmuFrames {
    static final int LIMIT = 1024 * 1024;
    static final int PROTOCOL = 2; // zlib can be decoded incrementally on API 19, with a hard bound.
    private static final int MAX_BODY = 64 * 1024;

    interface Receiver { void receive(int operation, String body); }

    static void read(byte[] data, Receiver receiver) throws IOException {
        if (data == null || data.length > LIMIT) throw new IOException("frame size");
        read(data, receiver, false, new int[]{LIMIT});
    }

    private static void read(byte[] data, Receiver receiver, boolean nested, int[] remaining)
            throws IOException {
        if (data.length < 16) throw new IOException("short frame");
        ByteBuffer buffer = ByteBuffer.wrap(data);
        for (int start = 0; start < data.length;) {
            if (data.length - start < 16) throw new IOException("short header");
            int length = buffer.getInt(start), header = buffer.getShort(start + 4) & 0xffff;
            int version = buffer.getShort(start + 6) & 0xffff, operation = buffer.getInt(start + 8);
            if (header < 16 || length < header || length > data.length - start)
                throw new IOException("invalid length");
            int offset = start + header, size = length - header;
            start += length;
            if (operation == 5 && version == PROTOCOL) {
                if (nested || size == 0) throw new IOException("bad compressed frame");
                try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(data, offset, size))) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] chunk = new byte[4096];
                    int n;
                    while ((n = in.read(chunk)) != -1) {
                        if (n > remaining[0]) throw new IOException("inflated size");
                        remaining[0] -= n;
                        out.write(chunk, 0, n);
                    }
                    read(out.toByteArray(), receiver, true, remaining);
                }
            } else if (version <= 1 && operation == 3 && size >= 4) {
                receiver.receive(3, "");
            } else if (version <= 1 && (operation == 5 || operation == 8) && size <= MAX_BODY) {
                receiver.receive(operation, new String(data, offset, size, StandardCharsets.UTF_8));
            } // Skip unknown operations or unnegotiated encodings at their declared boundary.
        }
    }
}

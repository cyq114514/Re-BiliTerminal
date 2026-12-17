package com.RobinNotBad.BiliClient.service;

import java.nio.ByteBuffer;

/**
 * Observe only the opening bytes of one audio response. Predict a MOV demuxer
 * seek, never a playback timestamp: the real Range and a matching, validated
 * response must still agree before the proxy may reuse a speculative read.
 * Nothing here rewrites the manifest, SIDX, tfdt or the edit list.
 */
final class DashAudioSeekHint {
    private static final int MAX_PREFIX = 96 * 1024;
    private static final int MAX_SIDX = 32 * 1024;
    private static final long UINT32 = 0xffffffffL;
    private final ByteBuffer header = ByteBuffer.allocate(16);
    private int cursor, skip, boxes;
    private boolean ftyp, moov, done;
    private ByteBuffer index;

    /** Contiguous bytes starting at file offset zero, before forwarding to IJK. */
    synchronized void feed(byte[] bytes, int n) {
        if (done) return;
        if (bytes == null || n < 0 || n > bytes.length) {
            index = null;
            done = true;
            return;
        }
        int pos = 0;
        while (pos < n && !done) {
            if (skip > 0) {
                int take = Math.min(skip, n - pos);
                pos += take;
                cursor += take;
                skip -= take;
            } else if (index != null) {
                int take = Math.min(index.remaining(), n - pos);
                index.put(bytes, pos, take);
                pos += take;
                cursor += take;
                done = !index.hasRemaining();
            } else {
                int need = (header.position() < 8 ? 8 : 16) - header.position();
                int take = Math.min(need, n - pos);
                header.put(bytes, pos, take);
                pos += take;
                cursor += take;
                if (take < need) return;
                long size = header.getInt(0) & UINT32;
                if (size == 1) {
                    if (header.position() < 16) continue;
                    size = header.getLong(8);
                }
                long payload = size - header.position();
                if (++boxes > 16 || size < header.position() || payload > MAX_PREFIX - cursor) {
                    done = true;
                    return;
                }
                switch (header.getInt(4)) {
                    case 0x66747970: // ftyp
                        if (ftyp || payload < 8) done = true;
                        ftyp = true;
                        break;
                    case 0x6d6f6f76: // moov
                        if (!ftyp || moov || payload < 8) done = true;
                        moov = true;
                        break;
                    case 0x66726565: // free
                    case 0x736b6970: // skip
                    case 0x73747970: // styp
                        break;
                    case 0x73696478: // sidx
                        if (!moov || payload < 24 || size > MAX_SIDX) done = true;
                        else index = ByteBuffer.allocate((int) payload);
                        break;
                    default:
                        done = true; // never scan inside media, metadata, or unknown boxes
                }
                if (index == null) skip = (int) payload;
                ((java.nio.Buffer) header).clear(); // API 19: avoid covariant ByteBuffer.clear()
            }
        }
    }

    /** -1 means play normally. Exact byte identity, not this estimate, decides reuse. */
    synchronized long offset(long positionMs, long durationMs, long fileLength) {
        if (!done || index == null || index.hasRemaining() || fileLength <= cursor
                || positionMs <= 0 || positionMs >= durationMs) return -1;
        ByteBuffer b = ByteBuffer.wrap(index.array());
        int full = b.getInt();
        if (full != 0 && full != 0x01000000) return -1;
        if (b.getInt() == 0) return -1; // reference_ID
        long scale = b.getInt() & UINT32;
        if (scale == 0 || scale > Integer.MAX_VALUE || b.remaining() < (full == 0 ? 12 : 20)) return -1;
        long origin = full == 0 ? b.getInt() & UINT32 : b.getLong();
        long firstOffset = full == 0 ? b.getInt() & UINT32 : b.getLong();
        if (origin < 0 || firstOffset < 0 || firstOffset > fileLength - cursor
                || b.getShort() != 0) return -1;
        int count = b.getShort() & 0xffff;
        if (count < 2 || count > 2048 || b.remaining() != count * 12
                || positionMs > Long.MAX_VALUE / scale) return -1;
        // Match MOV's search for the last SIDX start <= target. Do not normalize
        // a nonzero origin or require video SAP flags on audio fragments.
        long ticks = positionMs * scale / 1000;
        long start = origin;
        long offset = cursor + firstOffset;
        long guess = -1;
        for (int i = 0; i < count; i++) {
            int size = b.getInt(); // high bit: nested reference, not media
            long duration = b.getInt() & UINT32;
            b.getInt(); // SAP does not select the fragment in mov_read_sidx
            if (size <= 0 || size > fileLength - offset || duration == 0
                    || start > Long.MAX_VALUE - duration) return -1;
            if (start <= ticks) guess = offset;
            offset += size;
            start += duration;
        }
        // Fragmented MP4 can have a small trailing mfra, not indexed media.
        if (fileLength - offset > MAX_PREFIX || ticks >= start
                || Math.abs((start - origin) * 1000 / scale - durationMs) > 2000) return -1;
        return guess;
    }
}

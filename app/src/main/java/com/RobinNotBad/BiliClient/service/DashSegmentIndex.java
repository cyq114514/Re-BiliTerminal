package com.RobinNotBad.BiliClient.service;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Strict, bounded, opt-in conversion of a flat ISO-BMFF SIDX to a DASH SegmentList. */
final class DashSegmentIndex {
    static final int MAX_INDEX_BYTES = 32 * 1024;
    static final int MAX_PREFIX_BYTES = MAX_INDEX_BYTES + 64 * 1024;
    static final int MAX_ENTRIES = 2048;
    static final long MAX_INIT_BYTES = 64 * 1024;
    private static final long UINT32 = 0xffffffffL;
    private static final int SIDX = 0x73696478;

    final long initLast, scale, endTime, fileLength;
    final long[] offsets, sizes, starts, durations;

    private DashSegmentIndex(long initLast, long scale, long endTime, long fileLength,
                             long[] offsets, long[] sizes, long[] starts, long[] durations) {
        this.initLast = initLast;
        this.scale = scale;
        this.endTime = endTime;
        this.fileLength = fileLength;
        this.offsets = offsets;
        this.sizes = sizes;
        this.starts = starts;
        this.durations = durations;
    }

    static DashSegmentIndex parse(byte[] raw, long indexStart, long initLast, long fileLength) {
        if (raw == null || raw.length < 32 || raw.length > MAX_INDEX_BYTES || initLast < 15
                || initLast >= MAX_INIT_BYTES || indexStart <= initLast
                || indexStart >= fileLength || raw.length > fileLength - indexStart) return null;
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        long length = b.getInt() & UINT32;
        if (b.getInt() != SIDX) return null;
        if (length == 1) {
            if (raw.length < 40) return null;
            length = b.getLong();
        }
        if (length != raw.length || b.remaining() < 24) return null;
        int full = b.getInt();
        int version = full >>> 24;
        if (version > 1 || (full & 0x00ffffff) != 0 || b.remaining() < (version == 1 ? 28 : 20))
            return null;
        b.getInt(); // reference_ID
        long scale = b.getInt() & UINT32;
        if (scale == 0) return null;
        long time = version == 0 ? b.getInt() & UINT32 : b.getLong();
        long firstOffset = version == 0 ? b.getInt() & UINT32 : b.getLong();
        // A non-zero timeline origin or indirect index needs separate offset handling.
        if (time != 0 || firstOffset < 0) return null;
        int reserved = b.getShort() & 0xffff;
        int count = b.getShort() & 0xffff;
        if (reserved != 0 || count < 2 || count > MAX_ENTRIES || b.remaining() != count * 12) return null;
        long offset = indexStart + raw.length;
        if (firstOffset > fileLength - offset) return null;
        offset += firstOffset;
        long[] offsets = new long[count], sizes = new long[count], starts = new long[count], durations = new long[count];
        for (int i = 0; i < count; i++) {
            int ref = b.getInt();
            long duration = b.getInt() & UINT32;
            int sap = b.getInt();
            // Reject indirect refs, zero/overflow ranges and entries not starting at a SAP.
            if (ref <= 0 || ref > fileLength - offset || duration == 0
                    || (sap & 0x80000000) == 0 || (sap & 0x0fffffff) != 0) return null;
            offsets[i] = offset;
            sizes[i] = ref;
            starts[i] = time;
            durations[i] = duration;
            // Maximum total here is <= 2048 * (2^32-1), safe also after multiplying by 1000.
            offset += ref;
            time += duration;
        }
        return new DashSegmentIndex(initLast, scale, time, fileLength, offsets, sizes, starts, durations);
    }

    /** Scan only complete, top-level ISO-BMFF boxes in a validated range starting at zero. */
    static DashSegmentIndex parsePrefix(byte[] prefix, long fileLength) {
        if (prefix == null || prefix.length > MAX_PREFIX_BYTES || prefix.length > fileLength) return null;
        ByteBuffer b = ByteBuffer.wrap(prefix).order(ByteOrder.BIG_ENDIAN);
        boolean ftyp = false, moov = false;
        for (int boxes = 0; boxes < 16 && b.remaining() >= 8; boxes++) {
            int start = b.position();
            long size = b.getInt() & UINT32;
            int type = b.getInt();
            if (size == 1 && b.remaining() >= 8) size = b.getLong();
            if (size < b.position() - start || size > prefix.length - start) return null;
            if (type == SIDX) {
                if (!ftyp || !moov || size > MAX_INDEX_BYTES || start == 0 || start > MAX_INIT_BYTES) return null;
                return parse(Arrays.copyOfRange(prefix, start, start + (int) size), start, start - 1, fileLength);
            }
            if (type == 0x66747970) ftyp = true;
            else if (type == 0x6d6f6f76) moov = true;
            else if (type != 0x66726565 && type != 0x736b6970 && type != 0x73747970) return null;
            ((java.nio.Buffer) b).position(start + (int) size);
        }
        return null;
    }

    String rangeFor(long positionMs) {
        if (positionMs < 0 || positionMs >= endTime * 1000 / scale) return null;
        long time = positionMs * scale / 1000;
        int index = Arrays.binarySearch(starts, time);
        if (index < 0) index = -index - 2;
        return "bytes=" + offsets[index] + "-" + (offsets[index] + sizes[index] - 1);
    }

    static String build(String base, long durationMs, long targetMs, DashSegmentIndex video,
                        DashSegmentIndex audio, long videoBandwidth, long audioBandwidth) {
        if (video == null || audio == null || !video.contains(targetMs, durationMs)
                || !audio.contains(targetMs, durationMs)) return null;
        StringBuilder out = new StringBuilder(1024);
        out.append("<?xml version='1.0' encoding='UTF-8'?>")
                .append("<MPD xmlns='urn:mpeg:dash:schema:mpd:2011' type='static' minBufferTime='PT1S'")
                .append(" profiles='urn:mpeg:dash:profile:isoff-on-demand:2011' mediaPresentationDuration='PT")
                .append(durationMs / 1000.0).append("S'><Period id='0'>");
        video.appendAdaptation(out, false, base + "video.mp4", videoBandwidth);
        audio.appendAdaptation(out, true, base + "audio.m4a", audioBandwidth);
        return out.append("</Period></MPD>").toString();
    }

    boolean contains(long targetMs, long durationMs) {
        if (targetMs <= 0 || targetMs >= durationMs) return false;
        long actual = endTime * 1000 / scale;
        return targetMs < actual && Math.abs(actual - durationMs) <= 2000;
    }

    /** URL must be a local, simple endpoint from the proxy, not an untrusted media URL. */
    void appendAdaptation(StringBuilder out, boolean isAudio, String localUrl, long bandwidth) {
        String kind = isAudio ? "audio" : "video";
        out.append("<AdaptationSet contentType='").append(kind).append("' mimeType='").append(kind)
                .append("/mp4'><SegmentList startNumber='0' timescale='").append(scale).append("'><SegmentTimeline>");
        for (int i = 0; i < starts.length; i++)
            out.append("<S t='").append(starts[i]).append("' d='").append(durations[i]).append("'/>");
        out.append("</SegmentTimeline></SegmentList><Representation id='").append(kind)
                .append("' bandwidth='").append(Math.max(1, bandwidth)).append("'><BaseURL>")
                .append(localUrl.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                .append("</BaseURL><SegmentList><Initialization range='0-").append(initLast).append("'/>");
        for (int i = 0; i < starts.length; i++)
            out.append("<SegmentURL mediaRange='").append(offsets[i]).append('-')
                    .append(offsets[i] + sizes[i] - 1).append("'/>");
        out.append("</SegmentList></Representation></AdaptationSet>");
    }
}
